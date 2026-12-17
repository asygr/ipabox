// SPDX-License-Identifier: GPL-3.0-or-later
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif

// IpaBox Android panel display link (dev.ipabox.app.DisplayLink): receives zero-copy
// AHardwareBuffers from gpu-host and presents them on an ASurfaceControl layer with
// Android 12+ frame-rate locking, single-thread ADPF, and scroll pacing.
#include <android/data_space.h>
#include <android/hardware_buffer.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <android/surface_control.h>
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <poll.h>
#include <pthread.h>
#include <sched.h>
#include <stdatomic.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>

#include "display_link.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "IpaBox", __VA_ARGS__)

enum { kBuffers = 16 };
struct Buffer {
  uint64_t id;
  AHardwareBuffer* buffer;
  uint32_t width, height;
};

struct Layer {
  ASurfaceControl* control;
  int holds;
};

static void layer_drop(struct Layer* layer) {
  if (--layer->holds) return;
  ASurfaceControl_release(layer->control);
  free(layer);
}

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_mutex_t g_client_lock = PTHREAD_MUTEX_INITIALIZER;
static ANativeWindow* g_window;
static ASurfaceControl* g_parent;
static int g_parent_owned;
static struct Layer* g_layer;
static int g_left, g_top, g_width, g_height;
static int32_t g_transform = ANATIVEWINDOW_TRANSFORM_IDENTITY;
static int g_shown = 1;
static int g_has_surface;
static float g_alpha = 0;
static int64_t g_frames;
static int g_client = -1;
static uint32_t g_generation;
static int g_on_screen;
static int g_layer_shown;
static uint32_t g_on_screen_seq;
static uint32_t g_frame_width, g_frame_height;
static int g_size_changed;
static struct Buffer g_buffers[kBuffers];
static int g_started;
static float g_rate;
static float g_rate_set;
static int g_rate_active;

static JavaVM* g_vm;
static jclass g_display_link;
static jmethodID g_on_frame_size;
static jmethodID g_on_layer_shown;

static int32_t transform_for_quarter_turns(int q) {
  switch (q & 3) {
    case 1:
      return ANATIVEWINDOW_TRANSFORM_ROTATE_270;
    case 2:
      return ANATIVEWINDOW_TRANSFORM_ROTATE_180;
    case 3:
      return ANATIVEWINDOW_TRANSFORM_ROTATE_90;
    default:
      return ANATIVEWINDOW_TRANSFORM_IDENTITY;
  }
}

// Android ADPF (API 33+): resolved dynamically so this library stays compatible with older APIs.
typedef struct APerformanceHintManager APerformanceHintManager;
typedef struct APerformanceHintSession APerformanceHintSession;
static APerformanceHintManager* (*g_hint_mgr)(void);
static APerformanceHintSession* (*g_hint_create)(APerformanceHintManager*, const int32_t*, size_t, int64_t);
static int (*g_hint_update_target)(APerformanceHintSession*, int64_t);
static int (*g_hint_report_work)(APerformanceHintSession*, int64_t);
static APerformanceHintSession* g_hint_session;
static int64_t g_hint_target_ns = 8333333LL;  // 120 Hz default until iOS reports its rate (g_lock)
static int64_t g_hint_applied_ns;             // the target the session was told (listener thread)
static _Atomic float g_display_rate;          // live presented display refresh rate in Hz (0: unset)

enum { kIdleVrrMs = 1000 };

static int64_t mono_ns(void) {
  struct timespec ts;
  clock_gettime(CLOCK_MONOTONIC, &ts);
  return (int64_t)ts.tv_sec * 1000000000LL + ts.tv_nsec;
}

static void hint_init_for_tid(int32_t tid) {  // g_lock held
  static int looked;
  if (!looked) {
    looked = 1;
    g_hint_mgr = (APerformanceHintManager* (*)(void))dlsym(RTLD_DEFAULT, "APerformanceHint_getManager");
    g_hint_create = (APerformanceHintSession* (*)(APerformanceHintManager*, const int32_t*, size_t, int64_t))
        dlsym(RTLD_DEFAULT, "APerformanceHint_createSession");
    g_hint_update_target = (int (*)(APerformanceHintSession*, int64_t))
        dlsym(RTLD_DEFAULT, "APerformanceHint_updateTargetWorkDuration");
    g_hint_report_work = (int (*)(APerformanceHintSession*, int64_t))
        dlsym(RTLD_DEFAULT, "APerformanceHint_reportActualWorkDuration");
  }
  if (!g_hint_mgr || !g_hint_create || g_hint_session) return;
  APerformanceHintManager* mgr = g_hint_mgr();
  if (!mgr) return;
  int64_t target = g_rate > 10.0f ? (int64_t)(1000000000.0 / g_rate) : g_hint_target_ns;
  g_hint_target_ns = target;
  int64_t initial = display_clamp_period_ns(
      target, display_refresh_period_ns(atomic_load_explicit(&g_display_rate, memory_order_relaxed)));
  g_hint_session = g_hint_create(mgr, &tid, 1, initial);
  if (g_hint_session) {
    g_hint_applied_ns = initial;
    LOGI("display link: ADPF hint session active (target %lld ns)", (long long)initial);
  } else {
    // A rate of -1: the power HAL has no hint sessions, for this process or any other.
    int64_t (*rate)(APerformanceHintManager*) = (int64_t (*)(APerformanceHintManager*))
        dlsym(RTLD_DEFAULT, "APerformanceHint_getPreferredUpdateRateNanos");
    LOGI("display link: ADPF hint session refused (preferred rate %lld ns)",
         rate ? (long long)rate(mgr) : 0LL);
  }
}

static void set_rate(ASurfaceTransaction* t) {
  static void (*set_strategy)(ASurfaceTransaction*, ASurfaceControl*, float, int8_t, int8_t);
  static void (*set_compat)(ASurfaceTransaction*, ASurfaceControl*, float, int8_t);
  static int looked;
  if (!looked) {
    looked = 1;
    set_strategy = (void (*)(ASurfaceTransaction*, ASurfaceControl*, float, int8_t, int8_t))
        dlsym(RTLD_DEFAULT, "ASurfaceTransaction_setFrameRateWithChangeStrategy");
    set_compat = (void (*)(ASurfaceTransaction*, ASurfaceControl*, float, int8_t))
        dlsym(RTLD_DEFAULT, "ASurfaceTransaction_setFrameRate");
  }
  float target = (g_rate_active && g_shown) ? g_rate : 0.0f;
  if (!g_layer || target == g_rate_set) return;
  if (set_strategy) {
    set_strategy(t, g_layer->control, target, 0 /* ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_DEFAULT */,
                 1 /* ANATIVEWINDOW_CHANGE_FRAME_RATE_ALWAYS */);
    g_rate_set = target;
  } else if (set_compat) {
    set_compat(t, g_layer->control, target, 0 /* ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_DEFAULT */);
    g_rate_set = target;
  }
}

static int send_released(int fd, uint32_t seq, int fence) {
  struct DisplayPacket p = {kDisplayReleased, seq, fence >= 0 ? kDisplayReleaseFence : 0, 0, 0};
  struct iovec iov = {&p, sizeof p};
  struct msghdr msg = {.msg_iov = &iov, .msg_iovlen = 1};
  _Alignas(struct cmsghdr) char control[CMSG_SPACE(sizeof(int))] = {0};
  if (fence >= 0) {
    msg.msg_control = control;
    msg.msg_controllen = sizeof control;
    struct cmsghdr* c = CMSG_FIRSTHDR(&msg);
    c->cmsg_level = SOL_SOCKET;
    c->cmsg_type = SCM_RIGHTS;
    c->cmsg_len = CMSG_LEN(sizeof(int));
    memcpy(CMSG_DATA(c), &fence, sizeof fence);
  }
  ssize_t sent;
  do sent = sendmsg(fd, &msg, MSG_NOSIGNAL | MSG_DONTWAIT);
  while (sent < 0 && errno == EINTR);
  if (sent < 0) return errno;
  return sent == (ssize_t)sizeof p ? 0 : EIO;
}

typedef void (*BufferReleaseCallback)(void* context, int release_fence_fd);
typedef void (*SetBufferWithRelease)(ASurfaceTransaction*, ASurfaceControl*, AHardwareBuffer*, int,
                                     void*, BufferReleaseCallback);

static SetBufferWithRelease buffer_release_api(void) {  // g_lock held
  static SetBufferWithRelease set;
  static int looked;
  if (!looked) {
    looked = 1;
    set = (SetBufferWithRelease)dlsym(RTLD_DEFAULT, "ASurfaceTransaction_setBufferWithRelease");
  }
  return set;
}

static void send_showing(void) {  // g_lock held
  if (g_client < 0) return;
  const uint32_t flags = (!g_layer && !g_has_surface) ? kDisplayShowingHidden : 0u;
  struct DisplayPacket p = {kDisplayShowing, g_layer != NULL, buffer_release_api() != NULL, kDisplayVersion, flags};
  ssize_t sent;
  do sent = send(g_client, &p, sizeof p, MSG_NOSIGNAL | MSG_DONTWAIT);
  while (sent < 0 && errno == EINTR);
  if (sent != (ssize_t)sizeof p) shutdown(g_client, SHUT_RDWR);
}

enum { kFlowFrames = 6 };
static struct DisplayRefreshState g_display_state;  // active display refresh selection state (g_client_lock)
static int64_t g_display_sent_ns;                   // last kDisplayRefresh period sent on g_client (g_client_lock)
static int64_t g_frame_times[kFlowFrames];          // recent frame arrival timestamps (g_client_lock)
static int g_frame_idx;                             // next slot in g_frame_times (g_client_lock)

// True when frames are arriving continuously (>= kFlowFrames in 250 ms, newest within 100 ms).
static int frames_flowing_locked(int64_t now_ns) {  // g_client_lock held
  const int64_t newest = g_frame_times[(g_frame_idx + kFlowFrames - 1) % kFlowFrames];
  const int64_t oldest = g_frame_times[g_frame_idx];
  return oldest > 0 && (now_ns - newest) <= 100000000LL && (now_ns - oldest) <= 250000000LL;
}

static void send_display_refresh_locked(void) {  // g_client_lock held
  const int64_t period_ns = display_refresh_period_ns(atomic_load_explicit(&g_display_rate, memory_order_relaxed));
  if (g_client < 0 || period_ns <= 0 || period_ns == g_display_sent_ns) return;
  struct DisplayPacket p = display_make_refresh_packet(period_ns);
  ssize_t sent;
  do sent = send(g_client, &p, sizeof p, MSG_NOSIGNAL | MSG_DONTWAIT);
  while (sent < 0 && errno == EINTR);
  if (sent == (ssize_t)sizeof p) {
    g_display_sent_ns = period_ns;
  } else if (!(sent < 0 && errno == EAGAIN)) {
    shutdown(g_client, SHUT_RDWR);
  }
}

static void send_display_refresh(void) {
  pthread_mutex_lock(&g_client_lock);
  send_display_refresh_locked();
  pthread_mutex_unlock(&g_client_lock);
}

struct FrameRelease {
  uint32_t generation, seq;
  int forward_fence;
  int fence;
};

static int acknowledge(const struct FrameRelease* frame, int fence) {
  int error = 0;
  pthread_mutex_lock(&g_client_lock);
  if (frame->generation == g_generation && g_client >= 0) {
    error = send_released(g_client, frame->seq, fence);
    if (error && error != EAGAIN && !(fence >= 0 && error == ETOOMANYREFS))
      shutdown(g_client, SHUT_RDWR);
  }
  pthread_mutex_unlock(&g_client_lock);
  return error;
}

static void abort_release(const struct FrameRelease* frame) {
  pthread_mutex_lock(&g_client_lock);
  if (frame->generation == g_generation && g_client >= 0) shutdown(g_client, SHUT_RDWR);
  pthread_mutex_unlock(&g_client_lock);
}

static void free_release(struct FrameRelease* frame) {
  if (frame->fence >= 0) close(frame->fence);
  free(frame);
}

static void* release_after_fence(void* context) {
  struct FrameRelease* frame = context;
  int fd = -1;
  pthread_mutex_lock(&g_client_lock);
  if (frame->generation == g_generation && g_client >= 0) {
    fd = fcntl(g_client, F_DUPFD_CLOEXEC, 0);
    if (fd < 0) shutdown(g_client, SHUT_RDWR);
  }
  pthread_mutex_unlock(&g_client_lock);
  if (fd >= 0) {
    const short closed = POLLRDHUP | POLLHUP | POLLERR | POLLNVAL;
    struct pollfd p[] = {{fd, POLLRDHUP, 0}, {frame->fence, POLLIN, 0}};
    if (frame->fence < 0) p[0].events |= POLLOUT;
    for (;;) {
      int ready;
      do ready = poll(p, 2, -1);
      while (ready < 0 && errno == EINTR);
      if (p[0].revents & closed) break;
      if (ready < 0 || (p[1].revents & (POLLERR | POLLHUP | POLLNVAL))) {
        abort_release(frame);
        break;
      }
      if (!(p[1].revents & POLLIN) && !(p[0].revents & POLLOUT)) continue;
      if (acknowledge(frame, -1) != EAGAIN) break;
      p[1].fd = -1;
      p[0].events |= POLLOUT;
    }
    close(fd);
  }
  free_release(frame);
  return NULL;
}

// A successful or terminal ACK has nothing left for a worker to do.
static int release_now(const struct FrameRelease* frame) {
  const int fence = frame->fence;
  if (fence >= 0 && !frame->forward_fence) return 0;
  const int error = acknowledge(frame, fence);
  return error != EAGAIN && !(fence >= 0 && error == ETOOMANYREFS);
}

// Takes ownership of both the heap context and the frame's release fence.
static void defer_release(struct FrameRelease* frame) {
  pthread_t worker;
  if (pthread_create(&worker, NULL, release_after_fence, frame) == 0) {
    pthread_detach(worker);
    return;
  }
  abort_release(frame);
  free_release(frame);
}

static void on_buffer_release(void* context, int fence) {
  struct FrameRelease* frame = context;
  if (!frame) {
    if (fence >= 0) close(fence);
    return;
  }
  frame->fence = fence;
  if (release_now(frame)) free_release(frame);
  else defer_release(frame);
}

// A skipped frame or a legacy transaction already has its fence. Allocate
// only if it must outlive this call, not for a synchronous acknowledgement.
static void release_frame(uint32_t generation, uint32_t seq, int fence, int forward) {
  const struct FrameRelease request = {.generation = generation, .seq = seq,
                                       .forward_fence = forward, .fence = fence};
  if (release_now(&request)) {
    if (fence >= 0) close(fence);
    return;
  }
  struct FrameRelease* frame = malloc(sizeof *frame);
  if (!frame) {
    abort_release(&request);
    if (fence >= 0) close(fence);
    return;
  }
  *frame = request;
  defer_release(frame);
}

static void tell_java(jmethodID method) {
  JNIEnv* env = NULL;
  if (!g_vm || !g_display_link || !method) return;
  if ((*g_vm)->GetEnv(g_vm, (void**)&env, JNI_VERSION_1_6) != JNI_OK) {
    if ((*g_vm)->AttachCurrentThread(g_vm, &env, NULL) != JNI_OK) return;
    (*env)->CallStaticVoidMethod(env, g_display_link, method);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    (*g_vm)->DetachCurrentThread(g_vm);
    return;
  }
  (*env)->CallStaticVoidMethod(env, g_display_link, method);
  if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
}

struct Shown {
  uint32_t generation;
  uint32_t replaced_seq;
  int replaced;
  struct Layer* layer;
};

static void on_complete(void* context, ASurfaceTransactionStats* stats) {
  struct Shown* shown = context;
  if (shown->replaced) {
    int fence = ASurfaceTransactionStats_getPreviousReleaseFenceFd(stats, shown->layer->control);
    release_frame(shown->generation, shown->replaced_seq, fence, 0);
  }
  int notify_shown = 0;
  pthread_mutex_lock(&g_lock);
  if (shown->layer == g_layer && shown->generation == g_generation && g_on_screen && !g_layer_shown) {
    g_layer_shown = 1;
    notify_shown = 1;
  }
  layer_drop(shown->layer);
  pthread_mutex_unlock(&g_lock);
  free(shown);
  if (notify_shown) tell_java(g_on_layer_shown);
}

typedef void (*CommitCallback)(void* context, ASurfaceTransactionStats* stats);
static pthread_mutex_t g_pace = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_committed = PTHREAD_COND_INITIALIZER;
static int64_t g_pace_end, g_wait_ns, g_commit_deadline;
static int g_drag, g_matched;
static uintptr_t g_ticket, g_pending;
static void (*g_on_commit)(ASurfaceTransaction*, void*, CommitCallback);

static void pace(int64_t period_ns, int64_t duration_ns, int drag) {
  pthread_mutex_lock(&g_pace);
  const int64_t now = mono_ns();
  // A flick at the same rate continues the live drag, including its pending commit.
  const int lift = !drag && g_drag && now < g_pace_end && period_ns == g_wait_ns;
  const int matched = (drag && period_ns) || lift;
  const int64_t wait_ns = matched ? period_ns : period_ns / 2;
  if (!wait_ns || matched != g_matched || wait_ns != g_wait_ns || now >= g_pace_end) {
    g_pending = 0;
    pthread_cond_signal(&g_committed);
  }
  g_drag = drag && period_ns;
  g_matched = matched;
  g_wait_ns = wait_ns;
  g_pace_end = wait_ns ? now + duration_ns : 0;
  pthread_mutex_unlock(&g_pace);
}

static void on_commit(void* context, ASurfaceTransactionStats* stats) {
  (void)stats;
  pthread_mutex_lock(&g_pace);
  if (g_pending == (uintptr_t)context) {
    g_pending = 0;
    pthread_cond_signal(&g_committed);
  }
  pthread_mutex_unlock(&g_pace);
}

static int next_is_frame(int fd) {
  struct DisplayPacket next;
  return recv(fd, &next, sizeof next, MSG_PEEK | MSG_DONTWAIT) == sizeof next &&
         next.magic == kDisplayFrame;
}

static int superseded(int fd) {
  pthread_mutex_lock(&g_pace);
  if (!g_pace_end) {
    pthread_mutex_unlock(&g_pace);
    return 0;
  }
  const int64_t now = mono_ns();
  const int matched = g_matched;
  const int queued = matched && next_is_frame(fd);
  if (g_pending && now < g_pace_end) {
    // Charge time spent drawing the next frame against the wait. A slow page transition
    // must not start a fresh refresh-long timeout after the previous frame's deadline.
    int64_t limit = g_commit_deadline < g_pace_end ? g_commit_deadline : g_pace_end;
    if (now >= limit) g_pending = 0;
    struct timespec until = {limit / 1000000000, limit % 1000000000};
    while (g_pending) {
      if (pthread_cond_timedwait_monotonic_np(&g_committed, &g_pace, &until) != 0) {
        g_pending = 0;
        break;
      }
    }
  }
  if (mono_ns() >= g_pace_end) g_pace_end = 0;
  int pacing = g_pace_end != 0;
  pthread_mutex_unlock(&g_pace);
  return pacing && (matched ? queued : next_is_frame(fd));
}

static void set_shown(ASurfaceTransaction* t) {
  int visible = g_shown && g_on_screen && g_alpha > 0;
  ASurfaceTransaction_setVisibility(t, g_layer->control,
                                    visible ? ASURFACE_TRANSACTION_VISIBILITY_SHOW : ASURFACE_TRANSACTION_VISIBILITY_HIDE);
  if (visible) ASurfaceTransaction_setBufferAlpha(t, g_layer->control, g_alpha);
}

static void apply(AHardwareBuffer* buffer, uint32_t width, uint32_t height, int fence, uint32_t seq,
                  uint32_t flags) {
  if (!g_layer) return;
  ASurfaceTransaction* t = ASurfaceTransaction_create();
  if (buffer) {
    pthread_mutex_lock(&g_pace);
    const int64_t now = g_pace_end ? mono_ns() : 0;
    uintptr_t ticket = now < g_pace_end ? ++g_ticket : 0;
    if (ticket) g_commit_deadline = now + g_wait_ns;
    g_pending = ticket;
    pthread_mutex_unlock(&g_pace);
    if (ticket && g_on_commit) g_on_commit(t, (void*)ticket, on_commit);
    SetBufferWithRelease set = buffer_release_api();
    if (set) {
      struct FrameRelease* frame = malloc(sizeof *frame);
      *frame = (struct FrameRelease){.generation = g_generation, .seq = seq,
                                     .forward_fence = (flags & kDisplayReleaseFences) != 0,
                                     .fence = -1};
      set(t, g_layer->control, buffer, fence, frame, on_buffer_release);
      if (!g_on_screen) {
        struct Shown* shown = calloc(1, sizeof *shown);
        if (shown) {
          shown->generation = g_generation;
          shown->layer = g_layer;
          ++g_layer->holds;
          ASurfaceTransaction_setOnComplete(t, shown, on_complete);
        }
      }
    } else {
      ASurfaceTransaction_setBuffer(t, g_layer->control, buffer, fence);
      struct Shown* shown = calloc(1, sizeof *shown);
      shown->generation = g_generation;
      shown->replaced = g_on_screen;
      shown->replaced_seq = g_on_screen_seq;
      shown->layer = g_layer;
      ++g_layer->holds;
      ASurfaceTransaction_setOnComplete(t, shown, on_complete);
    }
    ASurfaceTransaction_setBufferTransparency(t, g_layer->control, ASURFACE_TRANSACTION_TRANSPARENCY_OPAQUE);
    ASurfaceTransaction_setBufferDataSpace(t, g_layer->control, ADATASPACE_SRGB);
    ARect source = {0, 0, (int32_t)width, (int32_t)height};
    ARect dest = {g_left, g_top, g_left + g_width, g_top + g_height};
    if (g_width > 0 && g_height > 0)
      ASurfaceTransaction_setGeometry(t, g_layer->control, &source, &dest, g_transform);
    g_on_screen = 1;
    g_on_screen_seq = seq;
    if (width != g_frame_width || height != g_frame_height) g_size_changed = 1;
    g_frame_width = width, g_frame_height = height;
    g_rate_active = 1;
  }
  set_shown(t);
  ASurfaceTransaction_setZOrder(t, g_layer->control, 1);
  set_rate(t);
  ASurfaceTransaction_apply(t);
  ASurfaceTransaction_delete(t);
}

static void forget_buffers(void) {
  for (int i = 0; i < kBuffers; ++i) {
    if (g_buffers[i].buffer) AHardwareBuffer_release(g_buffers[i].buffer);
    g_buffers[i].buffer = NULL;
  }
}

static void serve(int fd) {
  pthread_mutex_lock(&g_lock);
  pthread_mutex_lock(&g_client_lock);
  g_client = fd;
  ++g_generation;
  g_display_sent_ns = 0;
  memset(g_frame_times, 0, sizeof g_frame_times);
  g_frame_idx = 0;
  pthread_mutex_unlock(&g_client_lock);
  g_on_screen = 0;
  g_layer_shown = 0;
  send_showing();
  send_display_refresh();
  pthread_mutex_unlock(&g_lock);
  LOGI("display link: the host is here");
  for (;;) {
    pthread_mutex_lock(&g_lock);
    int watch_idle = g_rate_active && g_shown && g_rate > 0.0f && g_layer != NULL;
    pthread_mutex_unlock(&g_lock);
    if (watch_idle) {
      struct pollfd pfd = {fd, POLLIN, 0};
      int pr = poll(&pfd, 1, kIdleVrrMs);
      if (pr < 0 && errno == EINTR) continue;
      if (pr == 0) {
        pthread_mutex_lock(&g_lock);
        if (g_rate_active) {
          g_rate_active = 0;
          if (g_layer && g_rate_set != 0.0f) {
            ASurfaceTransaction* t = ASurfaceTransaction_create();
            set_rate(t);
            ASurfaceTransaction_apply(t);
            ASurfaceTransaction_delete(t);
          }
        }
        pthread_mutex_unlock(&g_lock);
        continue;
      }
    }
    struct DisplayPacket p;
    _Alignas(struct cmsghdr) char control[CMSG_SPACE(sizeof(int) * 4)];
    struct iovec iov = {&p, sizeof p};
    struct msghdr msg = {0};
    msg.msg_iov = &iov;
    msg.msg_iovlen = 1;
    msg.msg_control = control;
    msg.msg_controllen = sizeof control;
    ssize_t n = recvmsg(fd, &msg, MSG_CMSG_CLOEXEC);
    if (n < 0 && errno == EINTR) continue;
    if (n <= 0) break;
    int fence = -1;
    size_t descriptors = 0;
    for (struct cmsghdr* c = CMSG_FIRSTHDR(&msg); c; c = CMSG_NXTHDR(&msg, c)) {
      if (c->cmsg_level != SOL_SOCKET || c->cmsg_type != SCM_RIGHTS) continue;
      int count = (int)((c->cmsg_len - CMSG_LEN(0)) / sizeof(int));
      descriptors += count;
      for (int i = 0; i < count; ++i) {
        int got;
        memcpy(&got, CMSG_DATA(c) + i * sizeof(int), sizeof got);
        if (fence < 0) fence = got; else close(got);
      }
    }
    if (n != (ssize_t)sizeof p || (msg.msg_flags & (MSG_TRUNC | MSG_CTRUNC))) {
      if (fence >= 0) close(fence);
      break;
    }
    uint64_t id = (uint64_t)p.b << 32 | p.a;
    if (p.magic == kDisplayBuffer) {
      if (fence >= 0) close(fence);
      AHardwareBuffer* buffer = NULL;
      if (AHardwareBuffer_recvHandleFromUnixSocket(fd, &buffer) != 0 || !buffer) break;
      pthread_mutex_lock(&g_lock);
      int slot = -1;
      for (int i = 0; i < kBuffers; ++i)
        if (g_buffers[i].buffer && g_buffers[i].id == id) slot = i;
      for (int i = 0; slot < 0 && i < kBuffers; ++i)
        if (!g_buffers[i].buffer) slot = i;
      if (slot < 0) slot = (int)(id % kBuffers);
      if (g_buffers[slot].buffer && g_buffers[slot].id == id) {
        // Keep the held handle when the host resends an already-known buffer id so SurfaceFlinger's
        // layer buffer cache does not lose the id ("invalid buffer id").
        AHardwareBuffer_release(buffer);
        g_buffers[slot].width = p.c, g_buffers[slot].height = p.d;
      } else {
        if (g_buffers[slot].buffer) AHardwareBuffer_release(g_buffers[slot].buffer);
        g_buffers[slot] = (struct Buffer){id, buffer, p.c, p.d};
      }
      pthread_mutex_unlock(&g_lock);
    } else if (p.magic == kDisplayFrame) {
      if (descriptors != ((p.d & kDisplayAcquireFence) != 0)) {
        if (fence >= 0) close(fence);
        break;
      }
      int skip = superseded(fd);
      int64_t t0 = mono_ns();
      pthread_mutex_lock(&g_lock);
      struct Buffer* b = NULL;
      for (int i = 0; i < kBuffers; ++i)
        if (g_buffers[i].buffer && g_buffers[i].id == id) b = &g_buffers[i];
      int resized = 0;
      const int had_frame = b && g_layer;
      if (had_frame) ++g_frames;
      if (had_frame && !skip) {
        apply(b->buffer, b->width, b->height, fence, p.c, p.d);
        resized = g_size_changed;
        g_size_changed = 0;
        pthread_mutex_unlock(&g_lock);
      } else {
        uint32_t generation = g_generation;
        pthread_mutex_unlock(&g_lock);
        release_frame(generation, p.c, fence, (p.d & kDisplayReleaseFences) != 0);
      }
      // ADPF calls stay single-threaded on the listener thread to avoid Android 13 sample vector races.
      pthread_mutex_lock(&g_lock);
      int64_t want = display_clamp_period_ns(
          g_hint_target_ns,
          display_refresh_period_ns(atomic_load_explicit(&g_display_rate, memory_order_relaxed)));
      pthread_mutex_unlock(&g_lock);
      // Record active frame flow and retry any EAGAIN-deferred kDisplayRefresh once the socket drains.
      pthread_mutex_lock(&g_client_lock);
      if (had_frame) {
        g_frame_times[g_frame_idx] = t0;
        g_frame_idx = (g_frame_idx + 1) % kFlowFrames;
      }
      send_display_refresh_locked();
      pthread_mutex_unlock(&g_client_lock);
      if (g_hint_session && want != g_hint_applied_ns && g_hint_update_target &&
          g_hint_update_target(g_hint_session, want) == 0) {
        g_hint_applied_ns = want;
      }
      if (g_hint_session && g_hint_report_work) {
        int64_t dt = mono_ns() - t0;
        if (dt > 0) g_hint_report_work(g_hint_session, dt);
      }
      if (resized) tell_java(g_on_frame_size);
    } else {
      if (fence >= 0) close(fence);
      break;
    }
  }
  pthread_mutex_lock(&g_lock);
  pthread_mutex_lock(&g_client_lock);
  g_client = -1;
  ++g_generation;
  g_display_sent_ns = 0;
  memset(g_frame_times, 0, sizeof g_frame_times);
  g_frame_idx = 0;
  shutdown(fd, SHUT_RDWR);
  pthread_mutex_unlock(&g_client_lock);
  pace(0, 0, 0);
  if (g_layer && g_on_screen) {
    SetBufferWithRelease set = buffer_release_api();
    if (set) {
      ASurfaceTransaction* t = ASurfaceTransaction_create();
      set(t, g_layer->control, NULL, -1, NULL, on_buffer_release);
      ASurfaceTransaction_apply(t);
      ASurfaceTransaction_delete(t);
    }
  }
  g_on_screen = 0;
  g_layer_shown = 0;
  g_rate_active = 0;
  g_size_changed = 1;
  forget_buffers();
  apply(NULL, 0, 0, -1, 0, 0);
  pthread_mutex_unlock(&g_lock);
  close(fd);
  LOGI("display link: the host is gone");
}

static void pin_to_perf_cores(void) {
  struct { long khz; cpu_set_t mask; } pols[16];
  int npol = 0;
  long min_khz = 0, max_khz = 0;
  DIR* d = opendir("/sys/devices/system/cpu/cpufreq");
  if (!d) return;
  struct dirent* e;
  while ((e = readdir(d)) != NULL && npol < 16) {
    if (strncmp(e->d_name, "policy", 6) != 0) continue;
    char path[256], buf[256];
    snprintf(path, sizeof path, "/sys/devices/system/cpu/cpufreq/%s/cpuinfo_max_freq", e->d_name);
    FILE* f = fopen(path, "r");
    if (!f) continue;
    long khz = 0;
    if (fscanf(f, "%ld", &khz) != 1) khz = 0;
    fclose(f);
    if (khz <= 0) continue;
    snprintf(path, sizeof path, "/sys/devices/system/cpu/cpufreq/%s/related_cpus", e->d_name);
    f = fopen(path, "r");
    if (!f) continue;
    size_t n = fread(buf, 1, sizeof buf - 1, f);
    fclose(f);
    buf[n] = '\0';
    pols[npol].khz = khz;
    CPU_ZERO(&pols[npol].mask);
    const char* p = buf;
    while (*p) {
      while (*p == ' ' || *p == ',' || *p == '\t' || *p == '\n' || *p == '\r') ++p;
      if (!*p) break;
      char* end = NULL;
      long a = strtol(p, &end, 10);
      if (end == p) break;
      p = end;
      long b = (*p == '-') ? strtol(p + 1, &end, 10) : a;
      if (end > p) p = end;
      for (long c = a; c <= b && c >= 0 && c < CPU_SETSIZE; ++c) CPU_SET((int)c, &pols[npol].mask);
    }
    if (CPU_COUNT(&pols[npol].mask) == 0) continue;
    if (min_khz == 0 || khz < min_khz) min_khz = khz;
    if (khz > max_khz) max_khz = khz;
    ++npol;
  }
  closedir(d);
  if (npol < 2 || max_khz <= min_khz + min_khz / 10) return;
  cpu_set_t want;
  CPU_ZERO(&want);
  for (int i = 0; i < npol; ++i)
    if (pols[i].khz > min_khz + min_khz / 20) CPU_OR(&want, &want, &pols[i].mask);
  if (CPU_COUNT(&want) < 4) return;
  cpu_set_t cur, eff;
  if (sched_getaffinity(0, sizeof cur, &cur) != 0) return;
  CPU_AND(&eff, &want, &cur);
  if (CPU_COUNT(&eff) > 0) sched_setaffinity(0, sizeof eff, &eff);
}

static void* listen_main(void* arg) {
  (void)arg;
  setpriority(PRIO_PROCESS, 0, -8);
  pin_to_perf_cores();
  pthread_mutex_lock(&g_lock);
  hint_init_for_tid((int32_t)syscall(SYS_gettid));
  pthread_mutex_unlock(&g_lock);
  struct sockaddr_un sa = {0};
  sa.sun_family = AF_UNIX;
  const size_t n = strlen(IPABOX_DISPLAY_LINK_NAME);
  memcpy(sa.sun_path + 1, IPABOX_DISPLAY_LINK_NAME, n);
  int ls = socket(AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC, 0);
  if (ls < 0 || bind(ls, (struct sockaddr*)&sa, (socklen_t)(offsetof(struct sockaddr_un, sun_path) + 1 + n)) != 0 ||
      listen(ls, 1) != 0) {
    LOGI("display link: cannot listen: %s", strerror(errno));
    if (ls >= 0) close(ls);
    return NULL;
  }
  for (;;) {
    int fd = accept4(ls, NULL, NULL, SOCK_CLOEXEC);
    if (fd < 0) {
      if (errno == EINTR) continue;
      break;
    }
    serve(fd);
  }
  close(ls);
  return NULL;
}

JNIEXPORT void JNICALL Java_dev_ipabox_app_DisplayLink_setSurface(JNIEnv* env, jclass cls, jobject surface,
                                                                   jobject parent) {
  if (g_vm == NULL) (*env)->GetJavaVM(env, &g_vm);
  if (g_display_link == NULL) g_display_link = (jclass)(*env)->NewGlobalRef(env, cls);
  if (g_on_frame_size == NULL) {
    g_on_frame_size = (*env)->GetStaticMethodID(env, cls, "onFrameSize", "()V");
    if (g_on_frame_size == NULL) (*env)->ExceptionClear(env);
  }
  if (g_on_layer_shown == NULL) {
    g_on_layer_shown = (*env)->GetStaticMethodID(env, cls, "onLayerShown", "()V");
    if (g_on_layer_shown == NULL) (*env)->ExceptionClear(env);
  }
  pthread_mutex_lock(&g_lock);
  ANativeWindow* new_window = NULL;
  ASurfaceControl* new_parent = NULL;
  int new_owned = 0;
  if (surface) {
    if (parent) {
      ASurfaceControl* (*from_java)(JNIEnv*, jobject) = dlsym(RTLD_DEFAULT, "ASurfaceControl_fromJava");
      if (from_java) new_parent = from_java(env, parent);
    }
    if (!new_parent) {
      new_window = ANativeWindow_fromSurface(env, surface);
      if (new_window) new_parent = ASurfaceControl_createFromWindow(new_window, "IpaBox panel host");
      if (new_parent) new_owned = 1;
      else if (new_window) { ANativeWindow_release(new_window); new_window = NULL; }
    }
  }
  if (g_layer && new_parent) {
    ASurfaceTransaction* t = ASurfaceTransaction_create();
    if (new_owned) {
      ASurfaceTransaction_setVisibility(t, new_parent, ASURFACE_TRANSACTION_VISIBILITY_SHOW);
      ASurfaceTransaction_setZOrder(t, new_parent, 1);
    }
    ASurfaceTransaction_reparent(t, g_layer->control, new_parent);
    if (g_parent && g_parent_owned) ASurfaceTransaction_reparent(t, g_parent, NULL);
    g_rate_set = 0;
    set_shown(t);
    set_rate(t);
    ASurfaceTransaction_apply(t);
    ASurfaceTransaction_delete(t);
    if (g_parent) ASurfaceControl_release(g_parent);
    if (g_window) ANativeWindow_release(g_window);
    g_parent = new_parent;
    g_window = new_window;
    g_parent_owned = new_owned;
  } else {
    if (g_layer) {
      ASurfaceTransaction* t = ASurfaceTransaction_create();
      SetBufferWithRelease set = buffer_release_api();
      if (set && g_on_screen) set(t, g_layer->control, NULL, -1, NULL, on_buffer_release);
      ASurfaceTransaction_reparent(t, g_layer->control, NULL);
      if (g_parent && g_parent_owned) ASurfaceTransaction_reparent(t, g_parent, NULL);
      if (!set && g_on_screen && g_client >= 0) {
        struct Shown* shown = malloc(sizeof *shown);
        *shown = (struct Shown){g_generation, g_on_screen_seq, 1, g_layer};
        ++g_layer->holds;
        ASurfaceTransaction_setOnComplete(t, shown, on_complete);
      }
      ASurfaceTransaction_apply(t);
      ASurfaceTransaction_delete(t);
      layer_drop(g_layer);
      g_layer = NULL;
    } else if (g_parent && g_parent_owned) {
      ASurfaceTransaction* t = ASurfaceTransaction_create();
      ASurfaceTransaction_reparent(t, g_parent, NULL);
      ASurfaceTransaction_apply(t);
      ASurfaceTransaction_delete(t);
    }
    if (g_parent) {
      ASurfaceControl_release(g_parent);
      g_parent = NULL;
    }
    if (g_window) {
      ANativeWindow_release(g_window);
      g_window = NULL;
    }
    g_parent_owned = 0;
    g_on_screen = 0;
    g_layer_shown = 0;
    if (new_parent) {
      ASurfaceControl* control = ASurfaceControl_create(new_parent, "IpaBox container");
      if (control) {
        g_layer = calloc(1, sizeof *g_layer);
        g_layer->control = control;
        g_layer->holds = 1;
        g_parent = new_parent;
        g_window = new_window;
        g_parent_owned = new_owned;
        if (new_owned) {
          ASurfaceTransaction* t = ASurfaceTransaction_create();
          ASurfaceTransaction_setVisibility(t, g_parent, ASURFACE_TRANSACTION_VISIBILITY_SHOW);
          ASurfaceTransaction_setZOrder(t, g_parent, 1);
          ASurfaceTransaction_apply(t);
          ASurfaceTransaction_delete(t);
        }
      } else {
        ASurfaceControl_release(new_parent);
        if (new_window) ANativeWindow_release(new_window);
      }
    } else if (new_window) {
      ANativeWindow_release(new_window);
    }
    g_rate_set = 0;
  }
  g_has_surface = (surface != NULL);
  g_rate_active = 0;
  pace(0, 0, 0);
  send_showing();
  if (!g_started) {
    g_on_commit = (void (*)(ASurfaceTransaction*, void*, CommitCallback))
        dlsym(RTLD_DEFAULT, "ASurfaceTransaction_setOnCommit");
    g_started = 1;
    pthread_t t;
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
    pthread_create(&t, &attr, listen_main, NULL);
    pthread_attr_destroy(&attr);
  }
  pthread_mutex_unlock(&g_lock);
}

JNIEXPORT void JNICALL Java_dev_ipabox_app_DisplayLink_setPacing(JNIEnv* env, jclass cls, jlong period_ns,
                                                                   jlong duration_ns, jboolean drag) {
  (void)env;
  (void)cls;
  if (g_on_commit) pace(period_ns, duration_ns, drag);
}

JNIEXPORT void JNICALL Java_dev_ipabox_app_DisplayLink_setFrameRate(JNIEnv* env, jclass cls, jfloat hz,
                                                                      jboolean force) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_lock);
  g_rate = hz;
  // Listener thread applies updated target before reporting work duration.
  if (hz > 10.0f) g_hint_target_ns = (int64_t)(1000000000.0 / hz);
  if (force) g_rate_set = -1.0f;
  float target = (g_rate_active && g_shown) ? g_rate : 0.0f;
  if (g_layer && target != g_rate_set) {
    ASurfaceTransaction* t = ASurfaceTransaction_create();
    set_rate(t);
    ASurfaceTransaction_apply(t);
    ASurfaceTransaction_delete(t);
  }
  pthread_mutex_unlock(&g_lock);
}

JNIEXPORT void JNICALL Java_dev_ipabox_app_DisplayLink_setPanel(JNIEnv* env, jclass cls, jint left, jint top,
                                                                 jint width, jint height, jint quarter_turns,
                                                                 jboolean on) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_lock);
  g_left = left, g_top = top, g_width = width, g_height = height;
  g_transform = transform_for_quarter_turns(quarter_turns);
  g_shown = on;
  if (!on) pace(0, 0, 0);
  if (g_layer) {
    ASurfaceTransaction* t = ASurfaceTransaction_create();
    if (g_on_screen && g_width > 0 && g_height > 0) {
      ARect source = {0, 0, (int32_t)g_frame_width, (int32_t)g_frame_height};
      ARect dest = {g_left, g_top, g_left + g_width, g_top + g_height};
      ASurfaceTransaction_setGeometry(t, g_layer->control, &source, &dest, g_transform);
    }
    set_shown(t);
    set_rate(t);
    ASurfaceTransaction_apply(t);
    ASurfaceTransaction_delete(t);
  }
  pthread_mutex_unlock(&g_lock);
}

JNIEXPORT void JNICALL Java_dev_ipabox_app_DisplayLink_setAlpha(JNIEnv* env, jclass cls, jfloat alpha) {
  (void)env;
  (void)cls;
  if (alpha < 0) alpha = 0;
  if (alpha > 1) alpha = 1;
  pthread_mutex_lock(&g_lock);
  if (alpha != g_alpha) {
    g_alpha = alpha;
    if (g_layer) {
      ASurfaceTransaction* t = ASurfaceTransaction_create();
      set_shown(t);
      ASurfaceTransaction_apply(t);
      ASurfaceTransaction_delete(t);
    }
  }
  pthread_mutex_unlock(&g_lock);
}

JNIEXPORT jlong JNICALL Java_dev_ipabox_app_DisplayLink_frameCount(JNIEnv* env, jclass cls) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_lock);
  int64_t n = g_frames;
  pthread_mutex_unlock(&g_lock);
  return n;
}

JNIEXPORT jlong JNICALL Java_dev_ipabox_app_DisplayLink_frameSizeNative(JNIEnv* env, jclass cls) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_lock);
  jlong size = ((jlong)(uint32_t)g_frame_width << 32) | (jlong)(uint32_t)g_frame_height;
  pthread_mutex_unlock(&g_lock);
  return size;
}

JNIEXPORT jboolean JNICALL Java_dev_ipabox_app_DisplayLink_onScreenNative(JNIEnv* env, jclass cls) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_lock);
  jboolean shown = g_layer_shown ? JNI_TRUE : JNI_FALSE;
  pthread_mutex_unlock(&g_lock);
  return shown;
}

// Whether a system listens at the panel link's socket (Kernel.panelAnswers): it takes the
// connection, or its queue is full (EAGAIN: a nonblocking connect to a Unix socket never
// waits for one). The socket is in the app's private directory; a peer that answers is
// checked to be this app's user all the same.
JNIEXPORT jboolean JNICALL Java_dev_ipabox_app_DisplayLink_listeningNative(JNIEnv* env, jclass cls,
                                                                            jstring path) {
  (void)cls;
  struct sockaddr_un addr = {.sun_family = AF_UNIX};
  const char* chars = (*env)->GetStringUTFChars(env, path, NULL);
  if (!chars) return JNI_FALSE;
  const size_t n = strlen(chars);
  const int fits = n < sizeof addr.sun_path;
  if (fits) memcpy(addr.sun_path, chars, n + 1);
  (*env)->ReleaseStringUTFChars(env, path, chars);
  if (!fits) return JNI_FALSE;
  int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC | SOCK_NONBLOCK, 0);
  if (fd < 0) return JNI_FALSE;
  jboolean answers = JNI_FALSE;
  if (connect(fd, (struct sockaddr*)&addr, sizeof addr) == 0) {
    struct ucred peer;
    socklen_t len = sizeof peer;
    if (getsockopt(fd, SOL_SOCKET, SO_PEERCRED, &peer, &len) == 0 && peer.uid == getuid()) answers = JNI_TRUE;
  } else if (errno == EAGAIN) {
    answers = JNI_TRUE;
  }
  close(fd);
  return answers;
}

// Live presented refresh rate of the physical Android display (bounded by its active mode),
// used to relax ADPF targets under thermal or power caps without reacting to idle LTPO dips.
JNIEXPORT void JNICALL Java_dev_ipabox_app_DisplayLink_setDisplayRefreshRate(
    JNIEnv* env, jclass cls, jint display_id, jfloat mode_hz, jfloat live_hz, jboolean capped) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_client_lock);
  int switched = 0;
  const float hz = display_update_refresh_state(&g_display_state, display_id, mode_hz, live_hz,
                                                capped ? 1 : 0, frames_flowing_locked(mono_ns()),
                                                &switched);
  if (switched) {
    memset(g_frame_times, 0, sizeof g_frame_times);
    g_frame_idx = 0;
  }
  if (display_refresh_period_ns(hz) > 0) {
    atomic_store_explicit(&g_display_rate, hz, memory_order_relaxed);
    send_display_refresh_locked();
  }
  pthread_mutex_unlock(&g_client_lock);
}
