// SPDX-License-Identifier: GPL-3.0-or-later

// IpaBox guest daemon: replaces idroid-installd with single-shot direct app launch,
// foreground exit/crash monitoring, and uninstall control over
// /private/var/mobile/Media/IpaBoxControl while preserving IPA inbox installation.
//
// Written in pure C99 + global blocks against Objective-C / C runtime symbols so it
// cross-compiles cleanly from Linux/WSL using Clang + ld64.lld as well as macOS Xcode.

#include <stdarg.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

// Darwin arm64 ABI constants (verified against iDroid kernel/darwin.h).
#define DARWIN_O_RDONLY 0
#define DARWIN_O_WRONLY 1
#define DARWIN_O_RDWR 2
#define DARWIN_O_APPEND 0x8
#define DARWIN_O_CREAT 0x200
#define DARWIN_O_TRUNC 0x400
#define DARWIN_O_CLOEXEC 0x1000000
#define DARWIN_F_OK 0
#define DARWIN_EINTR 4
#define DARWIN_RTLD_LAZY 1
#define DARWIN_RTLD_NOW 2
#define DARWIN_RTLD_DEFAULT ((void*)(intptr_t)-2)
#define DARWIN_WNOHANG 1
#define DARWIN_SIGKILL 9
#define DARWIN_WSTATUS(x) ((x) & 0177)
#define DARWIN_WIFEXITED(x) (DARWIN_WSTATUS(x) == 0)
#define DARWIN_WEXITSTATUS(x) (((x) >> 8) & 0xff)
#define DARWIN_QOS_CLASS_USER_INITIATED 0x19
#define DARWIN_CLOCK_MONOTONIC 6
#define DARWIN_DISPATCH_TIME_NOW 0ULL
#define NS_DATA_READING_MAPPED_IF_SAFE 1u
#define CF_STRING_ENCODING_UTF8 0x08000100u

// Mach-O definitions.
#define MH_MAGIC_64_VAL 0xfeedfacfu
#define FAT_CIGAM_VAL 0xbebafecau
#define CPU_TYPE_ARM64_VAL 0x0100000c
#define LC_ENCRYPTION_INFO_64_VAL 0x2cu

struct macho_header_64 {
  uint32_t magic;
  int32_t cputype;
  int32_t cpusubtype;
  uint32_t filetype;
  uint32_t ncmds;
  uint32_t sizeofcmds;
  uint32_t flags;
  uint32_t reserved;
};

struct fat_hdr {
  uint32_t magic;
  uint32_t nfat_arch;
};

struct fat_arch_entry {
  int32_t cputype;
  int32_t cpusubtype;
  uint32_t offset;
  uint32_t size;
  uint32_t align;
};

struct load_cmd {
  uint32_t cmd;
  uint32_t cmdsize;
};

struct enc_info_cmd_64 {
  uint32_t cmd;
  uint32_t cmdsize;
  uint32_t cryptoff;
  uint32_t cryptsize;
  uint32_t cryptid;
  uint32_t pad;
};

// libSystem C / POSIX / dispatch / notify / dyld declarations.
extern int access(const char* path, int amode);
extern int chmod(const char* path, uint16_t mode);
extern int close(int fd);
extern void* dlopen(const char* path, int mode);
extern void* dlsym(void* handle, const char* symbol);
extern int* __error(void);
extern void free(void* ptr);
extern void* malloc(size_t size);
extern int memcmp(const void* s1, const void* s2, size_t n);
extern void* memcpy(void* dst, const void* src, size_t n);
extern void* memset(void* b, int c, size_t len);
extern int mkdir(const char* path, uint16_t mode);
extern int mkfifo(const char* path, uint16_t mode);
extern int open(const char* path, int oflag, ...);
extern long read(int fd, void* buf, size_t nbyte);
extern int rename(const char* oldpath, const char* newpath);
extern unsigned int sleep(unsigned int seconds);
extern int snprintf(char* str, size_t size, const char* format, ...);
extern int strcmp(const char* s1, const char* s2);
extern char* strerror(int errnum);
extern size_t strlen(const char* s);
extern int strncmp(const char* s1, const char* s2, size_t n);
extern int unlink(const char* path);
extern int usleep(unsigned int useconds);
extern int vsnprintf(char* str, size_t size, const char* format, va_list ap);
extern long write(int fd, const void* buf, size_t nbyte);

#define IPABOX_DARWIN_LIBC_DECLARED 1
#include "adhoc_sign_freestanding.h"

struct darwin_timespec {
  long tv_sec;
  long tv_nsec;
};

extern void* dispatch_get_global_queue(long identifier, unsigned long flags);
extern void* dispatch_queue_create(const char* label, void* attr);
extern void dispatch_async_f(void* queue, void* context, void (*work)(void*));
extern void* dispatch_semaphore_create(long value);
extern long dispatch_semaphore_signal(void* dsema);
extern long dispatch_semaphore_wait(void* dsema, uint64_t timeout);
extern uint64_t dispatch_time(uint64_t when, int64_t delta);
extern int clock_gettime(int clk_id, struct darwin_timespec* tp);
extern uint32_t notify_register_dispatch(const char* name, int* out_token, void* queue,
                                         void (^handler)(int token));
extern int posix_spawn(int* pid, const char* path, const void* file_actions, const void* attrp,
                       char* const argv[], char* const envp[]);
extern int waitpid(int pid, int* stat_loc, int options);
extern int kill(int pid, int sig);
extern char*** _NSGetEnviron(void);

// libobjc declarations.
extern void* objc_getClass(const char* name);
extern void* sel_registerName(const char* name);
extern void objc_msgSend(void);  // Always cast to exact function pointer before calling!
extern void* objc_autoreleasePoolPush(void);
extern void objc_autoreleasePoolPop(void* pool);
extern unsigned char objc_opt_isKindOfClass(void* obj, void* cls);

// CoreFoundation / Foundation declarations.
extern void* CFStringCreateWithCString(const void* alloc, const char* cStr, uint32_t encoding);
extern unsigned char CFStringGetCString(const void* theString, char* buffer, long bufferSize,
                                        uint32_t encoding);
extern void CFRelease(const void* cf);
extern int32_t CFUserNotificationDisplayNotice(double timeout, unsigned long flags,
                                             const void* iconURL, const void* soundURL,
                                             const void* localizationURL, const void* alertHeader,
                                             const void* alertMessage, const void* defaultButtonTitle);
extern void* NSClassFromString(void* aClassName);

static const char kInboxPath[] = "/private/var/mobile/Media/iDroidInbox";
static const char kInboxWake[] = "/private/var/mobile/Media/iDroidInbox/.wake";
static const char kPhotoInboxPath[] = "/private/var/mobile/Media/IpaBoxPhotoInbox";
static const char kControlDir[] = "/private/var/mobile/Media/IpaBoxControl";
static const char kControlWake[] = "/private/var/mobile/Media/IpaBoxControl/.wake";
static const char kLastLaunchPath[] = "/private/var/mobile/Media/IpaBoxControl/.last-launch";
static const char kLastLaunchPart[] = "/private/var/mobile/Media/IpaBoxControl/.last-launch.part";
static const char kForegroundPath[] = "/private/var/mobile/Media/IpaBoxControl/.foreground";
static const char kForegroundPart[] = "/private/var/mobile/Media/IpaBoxControl/.foreground.part";
static const char kPhotoResultPath[] = "/private/var/mobile/Media/IpaBoxControl/.photo-import";
static const char kPhotoResultPart[] = "/private/var/mobile/Media/IpaBoxControl/.photo-import.part";
static const char kHomeDir[] = "/private/var/idroid";
static const char kHomeReady[] = "/private/var/idroid/home-ready";
static const char kHomeReadyPart[] = "/private/var/idroid/home-ready.part";
static const char kDaemonLogPath[] = "/private/var/mobile/Media/IpaBoxControl/.daemon.log";
static const char kSelf[] = "/usr/libexec/idroid-installd";
static const char kOrientationHelper[] = "--orientation-lock";
static const char kOrientationLockDev[] = "/dev/idroid-orientation-lock";

static volatile int g_home_ready = 0;
static void* g_orient_queue = NULL;
static bool g_springboard_ready = false;
static int g_last_orientation_lock = -1;
static volatile int g_fbs_done = 0;
static volatile int g_fbs_ok = 0;
static char g_fbs_err[160];
static void* g_fbs_sem = NULL;
static void* g_layout_sem = NULL;

static volatile uint32_t g_watch_gen = 0;
static volatile int g_fbs_init_lock = 0;
static volatile int g_fbs_call_lock = 0;
static volatile int g_inbox_lock = 0;
static volatile int g_known_lock = 0;
static char g_known_bundles[32][128];
static unsigned int g_known_cursor = 0;
static void* g_fbs_monitor = NULL;
static void* g_photo_queue = NULL;
static void* g_photo_pending_url = NULL;
static int g_photo_pending_is_video = 0;

struct watch_ctx {
  uint32_t gen;
  char bundle[256];
};

static void log_msg(const char* fmt, ...) {
  char buf[1024];
  int off = snprintf(buf, sizeof buf, "[ipabox-daemon] ");
  if (off < 0) off = 0;
  va_list ap;
  va_start(ap, fmt);
  int n = vsnprintf(buf + off, sizeof buf - (size_t)off - 2, fmt, ap);
  va_end(ap);
  int total = off + (n > 0 ? n : 0);
  if (total > (int)(sizeof buf - 2)) total = (int)(sizeof buf - 2);
  buf[total++] = '\n';
  (void)write(2, buf, (size_t)total);
  int lfd = open(kDaemonLogPath, DARWIN_O_WRONLY | DARWIN_O_CREAT | DARWIN_O_APPEND | DARWIN_O_CLOEXEC,
                 0644);
  if (lfd >= 0) {
    (void)write(lfd, buf, (size_t)total);
    close(lfd);
  }
}

static inline void* sel(const char* name) { return sel_registerName(name); }

static inline void* msg0(void* obj, const char* s) {
  return obj ? ((void* (*)(void*, void*))objc_msgSend)(obj, sel(s)) : NULL;
}

static inline void* msg1(void* obj, const char* s, void* a) {
  return obj ? ((void* (*)(void*, void*, void*))objc_msgSend)(obj, sel(s), a) : NULL;
}

static inline void* msg2(void* obj, const char* s, void* a, void* b) {
  return obj ? ((void* (*)(void*, void*, void*, void*))objc_msgSend)(obj, sel(s), a, b) : NULL;
}

static inline bool msg_bool0(void* obj, const char* s) {
  return obj && (((unsigned char (*)(void*, void*))objc_msgSend)(obj, sel(s)) != 0);
}

static inline bool msg_bool1(void* obj, const char* s, void* a) {
  return obj && (((unsigned char (*)(void*, void*, void*))objc_msgSend)(obj, sel(s), a) != 0);
}

static inline uintptr_t msg_uint0(void* obj, const char* s) {
  return obj ? ((uintptr_t (*)(void*, void*))objc_msgSend)(obj, sel(s)) : 0;
}

static inline void* msg_at(void* obj, uintptr_t idx) {
  return obj ? ((void* (*)(void*, void*, uintptr_t))objc_msgSend)(obj, sel("objectAtIndex:"), idx)
             : NULL;
}

static void* ns_str(const char* cstr) {
  if (!cstr) return NULL;
  void* cls = objc_getClass("NSString");
  return ((void* (*)(void*, void*, const char*))objc_msgSend)(cls, sel("stringWithUTF8String:"),
                                                               cstr);
}

static const char* ns_utf8(void* ns) {
  if (!ns) return NULL;
  return ((const char* (*)(void*, void*))objc_msgSend)(ns, sel("UTF8String"));
}

static const char* ns_fs_path(void* ns) {
  if (!ns) return NULL;
  return ((const char* (*)(void*, void*))objc_msgSend)(ns, sel("fileSystemRepresentation"));
}

static void* cls_named(const char* name) {
  void* c = NSClassFromString(ns_str(name));
  return c ? c : objc_getClass(name);
}

static void* load_fbs_framework(void) {
  static void* handle = NULL;
  static int tried = 0;
  if (!tried) {
    handle = dlopen("/System/Library/PrivateFrameworks/FrontBoardServices.framework/FrontBoardServices",
                    DARWIN_RTLD_NOW);
    tried = 1;
  }
  return handle;
}

static int open_wake_fifo(const char* wake_path) {
  unlink(wake_path);
  if (mkfifo(wake_path, 0666) != 0) {
    log_msg("mkfifo %s failed: %s", wake_path, strerror(*__error()));
  }
  chmod(wake_path, 0666);
  int fd = open(wake_path, DARWIN_O_RDWR | DARWIN_O_CLOEXEC);
  if (fd < 0) {
    log_msg("open wake fifo %s failed: %s", wake_path, strerror(*__error()));
  }
  return fd;
}

static void alert_notice(const char* title, const char* message) {
  log_msg("%s: %s", title ? title : "", message ? message : "");
  const void* cf_title = CFStringCreateWithCString(NULL, title ? title : "IpaBox", CF_STRING_ENCODING_UTF8);
  const void* cf_msg = CFStringCreateWithCString(NULL, message ? message : "", CF_STRING_ENCODING_UTF8);
  const void* cf_ok = CFStringCreateWithCString(NULL, "OK", CF_STRING_ENCODING_UTF8);
  CFUserNotificationDisplayNotice(0.0, 0, NULL, NULL, NULL, cf_title, cf_msg, cf_ok);
  if (cf_title) CFRelease(cf_title);
  if (cf_msg) CFRelease(cf_msg);
  if (cf_ok) CFRelease(cf_ok);
}

static void* ax_springboard_server(void) {
  static int loaded = 0;
  if (!loaded) {
    loaded = 1;
    dlopen("/System/Library/PrivateFrameworks/AccessibilityUtilities.framework/AccessibilityUtilities",
           DARWIN_RTLD_LAZY);
  }
  void* cls = cls_named("AXSpringBoardServer");
  return msg_bool1(cls, "respondsToSelector:", sel("server")) ? msg0(cls, "server") : NULL;
}

static void* orientation_lock_queue(void) {
  if (!g_orient_queue) {
    void* q = dispatch_queue_create("dev.idroid.orientation-lock", NULL);
    if (!__sync_bool_compare_and_swap(&g_orient_queue, NULL, q)) {
      // Another thread already set g_orient_queue; no-op.
    }
  }
  return g_orient_queue;
}

static int orientation_lock_helper(const char* what) {
  void* server = ax_springboard_server();
  if (!msg_bool1(server, "respondsToSelector:", sel("isOrientationLocked"))) return 2;
  if (strcmp(what, "query") != 0) {
    bool want = strcmp(what, "lock") == 0;
    if (!msg_bool1(server, "respondsToSelector:", sel("setOrientationLocked:"))) return 2;
    if (msg_bool0(server, "isOrientationLocked") != want) {
      ((void (*)(void*, void*, unsigned char))objc_msgSend)(server, sel("setOrientationLocked:"),
                                                            want ? 1 : 0);
      for (int i = 0; i < 20 && msg_bool0(server, "isOrientationLocked") != want; ++i) {
        usleep(50000);
      }
    }
  }
  return msg_bool0(server, "isOrientationLocked") ? 1 : 0;
}

static int run_orientation_helper(const char* what) {
  char* argv[] = {(char*)kSelf, (char*)kOrientationHelper, (char*)what, NULL};
  int pid = 0;
  int err = posix_spawn(&pid, kSelf, NULL, NULL, argv, *_NSGetEnviron());
  if (err != 0) {
    log_msg("orientation-lock helper: %s", strerror(err));
    return -1;
  }
  int status = 0;
  for (int waited = 0;; waited += 20) {
    int r = waitpid(pid, &status, DARWIN_WNOHANG);
    if (r == pid) break;
    if (r < 0 && *__error() != DARWIN_EINTR) return -1;
    if (waited >= 5000) {
      kill(pid, DARWIN_SIGKILL);
      while (waitpid(pid, &status, 0) < 0 && *__error() == DARWIN_EINTR) {}
      log_msg("orientation-lock helper: no answer");
      return -1;
    }
    usleep(20000);
  }
  return DARWIN_WIFEXITED(status) && DARWIN_WEXITSTATUS(status) <= 1 ? DARWIN_WEXITSTATUS(status)
                                                                    : -1;
}

static void report_orientation_lock(bool locked) {
  int fd = open(kOrientationLockDev, DARWIN_O_WRONLY | DARWIN_O_CLOEXEC);
  if (fd < 0) {
    log_msg("orientation-lock: %s", strerror(*__error()));
    return;
  }
  const char* val = locked ? "1\n" : "0\n";
  long n = write(fd, val, 2);
  int err = *__error();
  close(fd);
  if (n != 2) {
    log_msg("orientation-lock write: %s", strerror(err));
    return;
  }
  g_last_orientation_lock = locked ? 1 : 0;
}

static void publish_orientation_lock(bool force) {
  if (!g_springboard_ready) return;
  int locked = run_orientation_helper("query");
  if (locked >= 0 && (force || g_last_orientation_lock != locked)) {
    report_orientation_lock(locked == 1);
  }
}

static void orient_init_work(void* ctx) {
  (void)ctx;
  if (access(kHomeReady, DARWIN_F_OK) == 0) {
    g_springboard_ready = true;
    publish_orientation_lock(true);
  }
}

static void home_ready_orient_work(void* ctx) {
  (void)ctx;
  g_springboard_ready = true;
  publish_orientation_lock(true);
}

static void set_orient_lock_work(void* ctx) {
  const char* what = (const char*)ctx;
  void* pool = objc_autoreleasePoolPush();
  int locked = run_orientation_helper(what);
  if (locked >= 0) report_orientation_lock(locked == 1);
  objc_autoreleasePoolPop(pool);
}

static void (^const kOrientLockBlock)(int) = ^(int token) {
  (void)token;
  publish_orientation_lock(false);
};

static void watch_orientation_lock(void) {
  void* q = orientation_lock_queue();
  if (!q) return;
  dispatch_async_f(q, NULL, orient_init_work);
  static int token;
  notify_register_dispatch("com.apple.backboardd.orientationlock", &token, q, kOrientLockBlock);
}

static void write_home_ready(int token) {
  (void)token;
  mkdir(kHomeDir, 0755);
  int fd = open(kHomeReadyPart, DARWIN_O_WRONLY | DARWIN_O_CREAT | DARWIN_O_TRUNC | DARWIN_O_CLOEXEC,
                0644);
  bool written = fd >= 0 && write(fd, "1\n", 2) == 2;
  if (fd >= 0 && close(fd) != 0) written = false;
  if (!written || rename(kHomeReadyPart, kHomeReady) != 0) {
    log_msg("%s failed: %s", kHomeReady, strerror(*__error()));
  } else {
    g_home_ready = 1;
    log_msg("Home Screen is ready");
    void* q = orientation_lock_queue();
    if (q) dispatch_async_f(q, NULL, home_ready_orient_work);
  }
}

static void (^const kHomeReadyBlock)(int) = ^(int token) { write_home_ready(token); };

static void watch_home(void) {
  static int token;
  void* q = dispatch_get_global_queue(DARWIN_QOS_CLASS_USER_INITIATED, 0);
  notify_register_dispatch("com.apple.springboard.finishedstartup", &token, q, kHomeReadyBlock);
}

static const char* executable_problem(void* exe_ns_path) {
  void* nsdata_cls = cls_named("NSData");
  void* d = ((void* (*)(void*, void*, void*, uintptr_t, void**))objc_msgSend)(
      nsdata_cls, sel("dataWithContentsOfFile:options:error:"), exe_ns_path,
      NS_DATA_READING_MAPPED_IF_SAFE, NULL);
  if (!d) return "Its executable is missing.";
  uintptr_t len = msg_uint0(d, "length");
  if (len < sizeof(struct macho_header_64)) return "Its executable is missing.";
  const uint8_t* base = (const uint8_t*)msg0(d, "bytes");
  if (!base) return "Its executable is missing.";

  uint64_t slice_offsets[8];
  int slice_count = 0;
  uint32_t magic = 0;
  memcpy(&magic, base, 4);

  if (magic == FAT_CIGAM_VAL) {
    struct fat_hdr fh;
    memcpy(&fh, base, sizeof fh);
    uint32_t n = __builtin_bswap32(fh.nfat_arch);
    for (uint32_t i = 0; i < n && slice_count < 8; ++i) {
      size_t off = sizeof(struct fat_hdr) + (size_t)i * sizeof(struct fat_arch_entry);
      if (off + sizeof(struct fat_arch_entry) > len) break;
      struct fat_arch_entry fa;
      memcpy(&fa, base + off, sizeof fa);
      if ((int32_t)__builtin_bswap32((uint32_t)fa.cputype) == CPU_TYPE_ARM64_VAL) {
        slice_offsets[slice_count++] = (uint64_t)__builtin_bswap32(fa.offset);
      }
    }
  } else if (magic == MH_MAGIC_64_VAL) {
    struct macho_header_64 mh;
    memcpy(&mh, base, sizeof mh);
    if (mh.cputype == CPU_TYPE_ARM64_VAL) slice_offsets[slice_count++] = 0;
  }

  if (slice_count == 0) return "It has no 64-bit ARM code.";

  for (int s = 0; s < slice_count; ++s) {
    uint64_t at = slice_offsets[s];
    if (at + sizeof(struct macho_header_64) > len) return "Its executable is cut short.";
    struct macho_header_64 mh;
    memcpy(&mh, base + at, sizeof mh);
    uint64_t end = at + sizeof mh + mh.sizeofcmds;
    if (end > len) return "Its executable is cut short.";
    at += sizeof mh;
    for (uint32_t i = 0; i < mh.ncmds && at + sizeof(struct load_cmd) <= end; ++i) {
      struct load_cmd lc;
      memcpy(&lc, base + at, sizeof lc);
      if (lc.cmdsize < sizeof lc) break;
      if (lc.cmd == LC_ENCRYPTION_INFO_64_VAL &&
          at + sizeof(struct enc_info_cmd_64) <= end) {
        struct enc_info_cmd_64 ec;
        memcpy(&ec, base + at, sizeof ec);
        if (ec.cryptid != 0) {
          return "It is encrypted by the App Store. Only decrypted IPA files can be installed.";
        }
      }
      at += lc.cmdsize;
    }
  }
  return NULL;
}

static void* container_url(const char* cls_name, void* bundle_id_ns, void** err) {
  void* cls = cls_named(cls_name);
  if (!cls) return NULL;
  unsigned char existed = 0;
  void* c = ((void* (*)(void*, void*, void*, unsigned char, unsigned char*, void**))objc_msgSend)(
      cls, sel("containerWithIdentifier:createIfNecessary:existed:error:"), bundle_id_ns, 1,
      &existed, err);
  return msg0(c, "url");
}

static bool register_app_group(const char* ident, uint64_t data_class, const char* parent_id,
                               const char* group_id) {
  static uint64_t (*set_cs)(const char*, void*, void*) = NULL;
  static void* (*cf_to_xpc)(const void*) = NULL;
  static void (*xpc_rel)(void*) = NULL;
  if (!set_cs) {
    set_cs = (uint64_t (*)(const char*, void*, void*))dlsym(
        DARWIN_RTLD_DEFAULT, "container_set_code_signing_info_for_identifier");
    cf_to_xpc = (void* (*)(const void*))dlsym(DARWIN_RTLD_DEFAULT,
                                              "_CFXPCCreateXPCObjectFromCFObject");
    xpc_rel = (void (*)(void*))dlsym(DARWIN_RTLD_DEFAULT, "xpc_release");
  }
  if (!set_cs || !cf_to_xpc || !xpc_rel) return false;

  void* nsdict_cls = cls_named("NSDictionary");
  void* nsarray_cls = cls_named("NSArray");
  void* nsmut_cls = cls_named("NSMutableDictionary");
  void* nsnum_cls = cls_named("NSNumber");
  void* groups = msg1(nsarray_cls, "arrayWithObject:", ns_str(group_id));
  void* ents = ((void* (*)(void*, void*, void*, void*))objc_msgSend)(
      nsdict_cls, sel("dictionaryWithObject:forKey:"), groups,
      ns_str("com.apple.security.application-groups"));
  void* cs_info = ((void* (*)(void*, void*, void*, void*))objc_msgSend)(
      nsdict_cls, sel("dictionaryWithObject:forKey:"), ents,
      ns_str("com.apple.MobileContainerManager.Entitlements"));
  void* dc_num = ((void* (*)(void*, void*, uint64_t))objc_msgSend)(
      nsnum_cls, sel("numberWithUnsignedLongLong:"), data_class);
  void* opts = ((void* (*)(void*, void*, void*, void*))objc_msgSend)(
      nsmut_cls, sel("dictionaryWithObject:forKey:"), dc_num,
      ns_str("com.apple.MobileContainerManager.DataContainerClass"));
  if (parent_id) {
    msg2(opts, "setObject:forKey:", ns_str(parent_id),
         ns_str("com.apple.MobileContainerManager.ParentBundleID"));
  }
  void* x_info = cf_to_xpc(cs_info);
  void* x_opts = cf_to_xpc(opts);
  if (!x_info || !x_opts) {
    if (x_info) xpc_rel(x_info);
    if (x_opts) xpc_rel(x_opts);
    return false;
  }
  uint64_t status = set_cs(ident, x_info, x_opts);
  xpc_rel(x_info);
  xpc_rel(x_opts);
  if (status != 1) {
    log_msg("container_set_code_signing_info_for_identifier(%s) failed: %llu", ident,
            (unsigned long long)status);
  }
  return status == 1;
}

static const char kSideloadTeam[] = "IDROIDAPPS";

static void* bundle_info_for_dir(void* dir_ns, void* info_cache) {
  void* nsdict_cls = cls_named("NSDictionary");
  void* cached = msg1(info_cache, "objectForKey:", dir_ns);
  if (cached) {
    return objc_opt_isKindOfClass(cached, nsdict_cls) ? cached : NULL;
  }
  void* plist_ns = msg1(dir_ns, "stringByAppendingPathComponent:", ns_str("Info.plist"));
  void* data = ((void* (*)(void*, void*, void*, uintptr_t, void**))objc_msgSend)(
      cls_named("NSData"), sel("dataWithContentsOfFile:options:error:"), plist_ns, 0, NULL);
  void* info = data
      ? ((void* (*)(void*, void*, void*, uintptr_t, uintptr_t*, void**))objc_msgSend)(
            cls_named("NSPropertyListSerialization"),
            sel("propertyListWithData:options:format:error:"), data, 0, NULL, NULL)
      : NULL;
  void* nsstr_cls = cls_named("NSString");
  void* bid = objc_opt_isKindOfClass(info, nsdict_cls)
      ? msg1(info, "objectForKey:", ns_str("CFBundleIdentifier"))
      : NULL;
  bool ok = objc_opt_isKindOfClass(bid, nsstr_cls) && ns_utf8(bid) && ns_utf8(bid)[0] != '\0';
  void* sentinel = ok ? info : msg0(cls_named("NSNull"), "null");
  if (sentinel) msg2(info_cache, "setObject:forKey:", sentinel, dir_ns);
  return ok ? info : NULL;
}

static enum AdhocSignResult sign_bundle_macho(void* fm, void* path_ns, void* info_cache) {
  void* attrs = msg2(fm, "attributesOfItemAtPath:error:", path_ns, NULL);
  if (!attrs) return ADHOC_SIGN_SKIPPED;
  const char* ftype = ns_utf8(msg1(attrs, "objectForKey:", ns_str("NSFileType")));
  if (!ftype || strcmp(ftype, "NSFileTypeRegular") != 0) return ADHOC_SIGN_SKIPPED;

  void* dir_ns = msg0(path_ns, "stringByDeletingLastPathComponent");
  void* last_ns = msg0(path_ns, "lastPathComponent");
  void* info = bundle_info_for_dir(dir_ns, info_cache);
  void* nsstr_cls = cls_named("NSString");
  void* ident_ns = info ? msg1(info, "objectForKey:", ns_str("CFBundleIdentifier")) : last_ns;
  const char* ident = ns_utf8(ident_ns);
  if (!ident || !ident[0]) return ADHOC_SIGN_SKIPPED;

  void* exe = info ? msg1(info, "objectForKey:", ns_str("CFBundleExecutable")) : NULL;
  const char* dir_ext = ns_utf8(msg0(dir_ns, "pathExtension"));
  bool is_bundle = dir_ext && (strcmp(dir_ext, "app") == 0 || strcmp(dir_ext, "appex") == 0);
  bool is_main = is_bundle && objc_opt_isKindOfClass(exe, nsstr_cls) &&
                 msg_bool1(exe, "isEqualToString:", last_ns);

  struct AdhocSignInfo sign = {ident, kSideloadTeam, NULL, 0, NULL, 0};
  uint8_t* xml = NULL;
  uint8_t* der = NULL;
  if (is_main &&
      !adhoc_app_entitlements(kSideloadTeam, ident, &xml, &sign.ents_xml_len, &der,
                              &sign.ents_der_len)) {
    return ADHOC_SIGN_ERROR;
  }
  sign.ents_xml = xml;
  sign.ents_der = der;

  const char* cpath = ns_fs_path(path_ns);
  enum AdhocSignResult sr = cpath ? adhoc_sign_file_info(cpath, &sign) : ADHOC_SIGN_ERROR;
  free(xml);
  free(der);
  if (is_main && sr == ADHOC_SIGN_SIGNED) {
    const char* lname = ns_utf8(last_ns);
    log_msg("%s: signed with keychain access group %s.%s", lname ? lname : ident, kSideloadTeam,
            ident);
  }
  return sr;
}

static const char* ns_err_desc(void* err) {
  if (!err) return "unknown error";
  const char* s = ns_utf8(msg0(err, "localizedDescription"));
  return s ? s : "unknown error";
}

static bool install_entry(const char* entry_name, char* display_buf, size_t display_cap,
                          char* err_buf, size_t err_cap) {
  snprintf(display_buf, display_cap, "%s", entry_name);
  void* fm = msg0(cls_named("NSFileManager"), "defaultManager");
  void* entry_ns = msg1(ns_str(kInboxPath), "stringByAppendingPathComponent:", ns_str(entry_name));
  void* payload_ns = msg1(entry_ns, "stringByAppendingPathComponent:", ns_str("Payload"));
  void* contents = msg2(fm, "contentsOfDirectoryAtPath:error:", payload_ns, NULL);
  uintptr_t count = msg_uint0(contents, "count");

  void* app_name_ns = NULL;
  int app_count = 0;
  for (uintptr_t i = 0; i < count; ++i) {
    void* item = msg_at(contents, i);
    if (msg_bool1(item, "hasSuffix:", ns_str(".app"))) {
      app_name_ns = item;
      app_count++;
    }
  }
  if (app_count != 1 || !app_name_ns) {
    snprintf(err_buf, err_cap, "The IPA file does not have one app in it.");
    return false;
  }

  void* app_ns = msg1(payload_ns, "stringByAppendingPathComponent:", app_name_ns);
  const char* stem = ns_utf8(msg0(app_name_ns, "stringByDeletingPathExtension"));
  if (stem && stem[0]) snprintf(display_buf, display_cap, "%s", stem);

  void* plist_ns = msg1(app_ns, "stringByAppendingPathComponent:", ns_str("Info.plist"));
  void* plist_err = NULL;
  void* plist_data = ((void* (*)(void*, void*, void*, uintptr_t, void**))objc_msgSend)(
      cls_named("NSData"), sel("dataWithContentsOfFile:options:error:"), plist_ns, 0, &plist_err);
  void* info = plist_data
      ? ((void* (*)(void*, void*, void*, uintptr_t, uintptr_t*, void**))objc_msgSend)(
            cls_named("NSPropertyListSerialization"),
            sel("propertyListWithData:options:format:error:"), plist_data, 0, NULL, &plist_err)
      : NULL;
  if (!objc_opt_isKindOfClass(info, cls_named("NSDictionary"))) {
    snprintf(err_buf, err_cap, "Its Info.plist cannot be read (%s).",
             plist_err ? ns_err_desc(plist_err) : "it is not a dictionary");
    return false;
  }
  void* nsstr_cls = cls_named("NSString");
  void* bundle_id_ns = msg1(info, "objectForKey:", ns_str("CFBundleIdentifier"));
  void* exe_ns = msg1(info, "objectForKey:", ns_str("CFBundleExecutable"));
  if (!objc_opt_isKindOfClass(bundle_id_ns, nsstr_cls) ||
      !objc_opt_isKindOfClass(exe_ns, nsstr_cls)) {
    snprintf(err_buf, err_cap, "Its Info.plist has no bundle identifier or executable.");
    return false;
  }

  void* shown = msg1(info, "objectForKey:", ns_str("CFBundleDisplayName"));
  if (!objc_opt_isKindOfClass(shown, nsstr_cls)) {
    shown = msg1(info, "objectForKey:", ns_str("CFBundleName"));
  }
  if (objc_opt_isKindOfClass(shown, nsstr_cls)) {
    const char* s = ns_utf8(shown);
    if (s && s[0]) snprintf(display_buf, display_cap, "%s", s);
  }

  void* exe_pool = objc_autoreleasePoolPush();
  void* exe_path_ns = msg1(app_ns, "stringByAppendingPathComponent:", exe_ns);
  const char* problem = executable_problem(exe_path_ns);
  if (problem) {
    snprintf(err_buf, err_cap, "%s", problem);
    objc_autoreleasePoolPop(exe_pool);
    return false;
  }
  objc_autoreleasePoolPop(exe_pool);

  const char* app_cpath = ns_fs_path(app_ns);
  if (app_cpath) chmod(app_cpath, 0755);
  void* info_cache = msg0(cls_named("NSMutableDictionary"), "dictionary");
  if (info_cache) msg2(info_cache, "setObject:forKey:", info, app_ns);
  void* enumerator = msg1(fm, "enumeratorAtPath:", app_ns);
  unsigned signed_count = 0;
  for (;;) {
    void* rel_pool = objc_autoreleasePoolPush();
    void* rel = msg0(enumerator, "nextObject");
    if (!rel) {
      objc_autoreleasePoolPop(rel_pool);
      break;
    }
    void* full = msg1(app_ns, "stringByAppendingPathComponent:", rel);
    const char* p = ns_fs_path(full);
    if (p) chmod(p, 0755);
    enum AdhocSignResult sr = sign_bundle_macho(fm, full, info_cache);
    if (sr == ADHOC_SIGN_SIGNED) {
      ++signed_count;
    } else if (sr == ADHOC_SIGN_ERROR) {
      const char* rel_c = ns_utf8(rel);
      log_msg("failed to ad-hoc sign %s", rel_c ? rel_c : "?");
      snprintf(err_buf, err_cap, "Could not ad-hoc sign %s.", rel_c ? rel_c : "binary");
      objc_autoreleasePoolPop(rel_pool);
      return false;
    }
    objc_autoreleasePoolPop(rel_pool);
  }
  if (signed_count > 0) {
    const char* bid_early = ns_utf8(bundle_id_ns);
    log_msg("%s: ad-hoc signed %u Mach-O binaries", bid_early ? bid_early : "?", signed_count);
  }

  void* err = NULL;
  void* bundle_url = container_url("MCMAppContainer", bundle_id_ns, &err);
  void* data_url = bundle_url ? container_url("MCMAppDataContainer", bundle_id_ns, &err) : NULL;
  if (!bundle_url || !data_url) {
    snprintf(err_buf, err_cap, "No container for it: %s", ns_err_desc(err));
    return false;
  }
  const char* bid_str = ns_utf8(bundle_id_ns);
  if (bid_str && strcmp(bid_str, "dev.idroid.install") == 0) {
    const char* group_id = "group.dev.idroid.install.folder";
    const char* ext_id = "dev.idroid.install.folder";
    void* gerr = NULL;
    void* group_url = container_url("MCMSharedDataContainer", ns_str(group_id), &gerr);
    if (!group_url) {
      log_msg("Cannot create Android folder group: %s", ns_err_desc(gerr));
    } else if (!container_url("MCMPluginKitPluginDataContainer", ns_str(ext_id), &gerr)) {
      log_msg("Cannot create Android folder extension container: %s", ns_err_desc(gerr));
    } else if (!register_app_group(bid_str, 2, NULL, group_id) ||
               !register_app_group(ext_id, 4, bid_str, group_id)) {
      log_msg("Cannot register Android folder group with ContainerManager");
    }
  }

  void* bundle_path = msg0(bundle_url, "path");
  void* old_items = msg2(fm, "contentsOfDirectoryAtPath:error:", bundle_path, NULL);
  uintptr_t old_count = msg_uint0(old_items, "count");
  for (uintptr_t i = 0; i < old_count; ++i) {
    void* old = msg_at(old_items, i);
    if (msg_bool1(old, "hasSuffix:", ns_str(".app"))) {
      msg2(fm, "removeItemAtPath:error:",
           msg1(bundle_path, "stringByAppendingPathComponent:", old), NULL);
    }
  }

  void* dst_path = msg1(bundle_path, "stringByAppendingPathComponent:", app_name_ns);
  bool moved = ((unsigned char (*)(void*, void*, void*, void*, void**))objc_msgSend)(
                   fm, sel("moveItemAtPath:toPath:error:"), app_ns, dst_path, &err) != 0;
  if (!moved) {
    snprintf(err_buf, err_cap, "%s", ns_err_desc(err));
    return false;
  }

  void* ws = msg0(cls_named("LSApplicationWorkspace"), "defaultWorkspace");
  ((unsigned char (*)(void*, void*, unsigned char, unsigned char, unsigned char))objc_msgSend)(
      ws, sel("_LSPrivateRebuildApplicationDatabasesForSystemApps:internal:user:"), 1, 0, 0);
  const char* bid = ns_utf8(bundle_id_ns);
  bool registered = msg_bool1(ws, "applicationIsInstalled:", bundle_id_ns);
  log_msg("installed %s, LaunchServices registered=%d", bid ? bid : "?", registered ? 1 : 0);
  if (!registered) {
    snprintf(err_buf, err_cap, "LaunchServices did not register it.");
    return false;
  }
  if (bid && bid[0] && strlen(bid) < sizeof g_known_bundles[0]) {
    while (__sync_lock_test_and_set(&g_known_lock, 1) != 0) {}
    bool seen = false;
    for (unsigned int i = 0; i < 32; ++i) {
      if (strcmp(g_known_bundles[i], bid) == 0) {
        seen = true;
        break;
      }
    }
    if (!seen) {
      snprintf(g_known_bundles[g_known_cursor % 32], sizeof g_known_bundles[0], "%s", bid);
      g_known_cursor++;
    }
    __sync_lock_release(&g_known_lock);
  }
  return true;
}

static void scan_inbox(void) {
  while (__sync_lock_test_and_set(&g_inbox_lock, 1) != 0) {
    usleep(20000);
  }
  void* pool = objc_autoreleasePoolPush();
  void* fm = msg0(cls_named("NSFileManager"), "defaultManager");
  void* names = msg2(fm, "contentsOfDirectoryAtPath:error:", ns_str(kInboxPath), NULL);
  void* sorted = msg1(names, "sortedArrayUsingSelector:", sel("compare:"));
  uintptr_t count = msg_uint0(sorted, "count");
  for (uintptr_t i = 0; i < count; ++i) {
    void* entry_pool = objc_autoreleasePoolPush();
    void* name_ns = msg_at(sorted, i);
    const char* name = ns_utf8(name_ns);
    if (name && name[0] != '.' && !msg_bool1(name_ns, "hasSuffix:", ns_str(".part"))) {
      char disp[256];
      char err_msg[512];
      err_msg[0] = '\0';
      bool ok = install_entry(name, disp, sizeof disp, err_msg, sizeof err_msg);
      msg2(fm, "removeItemAtPath:error:",
           msg1(ns_str(kInboxPath), "stringByAppendingPathComponent:", name_ns), NULL);
      if (!ok) {
        char title[320];
        snprintf(title, sizeof title, "Cannot install \"%s\"", disp);
        alert_notice(title, err_msg);
      }
    }
    objc_autoreleasePoolPop(entry_pool);
  }
  objc_autoreleasePoolPop(pool);
  __sync_lock_release(&g_inbox_lock);
}

static void write_status_file(const char* part_path, const char* final_path, const char* status,
                              const char* bundle_id, const char* detail) {
  char line[512];
  int n = snprintf(line, sizeof line, "%s %s %s\n", status, bundle_id, detail ? detail : "");
  if (n <= 0) return;
  if (n > (int)(sizeof line - 1)) n = (int)(sizeof line - 1);
  int fd = open(part_path, DARWIN_O_WRONLY | DARWIN_O_CREAT | DARWIN_O_TRUNC | DARWIN_O_CLOEXEC,
                0644);
  if (fd >= 0) {
    (void)write(fd, line, (size_t)n);
    close(fd);
    rename(part_path, final_path);
  }
}

static void write_last_launch(const char* status, const char* bundle_id, const char* detail) {
  write_status_file(kLastLaunchPart, kLastLaunchPath, status, bundle_id, detail);
}

static void write_foreground(const char* status, const char* bundle_id, const char* detail) {
  write_status_file(kForegroundPart, kForegroundPath, status, bundle_id, detail);
}

// Queries frontmost iOS UI application bundle ID.
// Returns:
//   1: a non-SpringBoard app is frontmost (`out` holds its bundle ID)
//   0: SpringBoard / Home Screen is frontmost
//  -1: monitor APIs unavailable
static bool try_open_with_ls(const char* bundle_id);
static bool try_open_with_fbs(const char* bundle_id, int* fbs_avail);

static bool is_springboard_bundle(const char* bid) {
  static const char kSb[] = "com.apple.springboard";
  if (!bid || !bid[0]) return true;
  for (size_t i = 0; kSb[i] != '\0'; ++i) {
    char c = bid[i];
    if (c >= 'A' && c <= 'Z') c = (char)(c + ('a' - 'A'));
    if (c != kSb[i]) return false;
  }
  char next = bid[sizeof(kSb) - 1];
  return next == '\0' || next == '.';
}

static bool is_known_bundle(const char* bid) {
  if (!bid || !bid[0]) return false;
  while (__sync_lock_test_and_set(&g_known_lock, 1) != 0) {}
  bool found = false;
  for (unsigned int i = 0; i < 32; ++i) {
    if (strcmp(g_known_bundles[i], bid) == 0) {
      found = true;
      break;
    }
  }
  __sync_lock_release(&g_known_lock);
  return found;
}

static int64_t monotonic_ms(void) {
  struct darwin_timespec ts;
  ts.tv_sec = 0;
  ts.tv_nsec = 0;
  clock_gettime(DARWIN_CLOCK_MONOTONIC, &ts);
  return (int64_t)ts.tv_sec * 1000LL + (int64_t)(ts.tv_nsec / 1000000L);
}

static void* ensure_semaphore(void* volatile* slot) {
  void* s = *slot;
  if (!s) {
    void* created = dispatch_semaphore_create(0);
    if (created && !__sync_bool_compare_and_swap(slot, NULL, created)) {
      // Another thread stored first; keep the winner.
    }
    s = *slot;
  }
  return s;
}

static void (^const kLayoutTransition)(void*, void*, void*) =
    ^(void* monitor, void* layout, void* transition) {
      (void)monitor;
      (void)layout;
      (void)transition;
      void* s = g_layout_sem;
      if (s) dispatch_semaphore_signal(s);
    };

static int query_frontmost_bundle(char* out, size_t cap) {
  if (cap > 0) out[0] = '\0';
  load_fbs_framework();
  ensure_semaphore(&g_layout_sem);
  if (!g_fbs_monitor) {
    while (__sync_lock_test_and_set(&g_fbs_init_lock, 1) != 0) {
      usleep(1000);
    }
    if (!g_fbs_monitor) {
      void* mon_cls = cls_named("FBSDisplayLayoutMonitor");
      void* cfg_cls = cls_named("FBSDisplayLayoutMonitorConfiguration");
      if (mon_cls && cfg_cls) {
        void* cfg = msg0(cfg_cls, "configurationForDefaultMainDisplayMonitor");
        if (cfg) {
          if (msg_bool1(cfg, "respondsToSelector:", sel("setTransitionHandler:"))) {
            msg1(cfg, "setTransitionHandler:", (void*)kLayoutTransition);
          }
          void* mon = msg1(mon_cls, "monitorWithConfiguration:", cfg);
          if (mon) {
            msg0(mon, "retain");
            g_fbs_monitor = mon;
          }
        }
      }
    }
    __sync_lock_release(&g_fbs_init_lock);
  }
  if (g_fbs_monitor) {
    void* layout = msg0(g_fbs_monitor, "currentLayout");
    if (layout) {
      void* elements = msg0(layout, "elements");
      uintptr_t count = msg_uint0(elements, "count");
      void* sel_is_app = sel("isUIApplicationElement");
      void* sel_bid = sel("bundleIdentifier");
      for (uintptr_t i = 0; i < count; ++i) {
        void* el = msg_at(elements, i);
        if (!el) continue;
        if (!msg_bool1(el, "respondsToSelector:", sel_is_app) ||
            !msg_bool1(el, "respondsToSelector:", sel_bid)) {
          continue;
        }
        if (!msg_bool0(el, "isUIApplicationElement")) continue;
        const char* bid = ns_utf8(msg0(el, "bundleIdentifier"));
        if (bid && bid[0] && !is_springboard_bundle(bid)) {
          snprintf(out, cap, "%s", bid);
          return 1;
        }
      }
      return 0;
    }
  }

  typedef const void* (*sbs_frontmost_fn)(void);
  static sbs_frontmost_fn sbs_frontmost = NULL;
  static int sbs_tried = 0;
  if (!sbs_tried) {
    void* h = dlopen("/System/Library/PrivateFrameworks/SpringBoardServices.framework/SpringBoardServices",
                     DARWIN_RTLD_NOW);
    if (h) sbs_frontmost = (sbs_frontmost_fn)dlsym(h, "SBSCopyFrontmostApplicationDisplayIdentifier");
    sbs_tried = 1;
  }
  if (sbs_frontmost) {
    const void* cf_bid = sbs_frontmost();
    if (!cf_bid) return 0;
    bool got = CFStringGetCString(cf_bid, out, (long)cap, CF_STRING_ENCODING_UTF8) != 0;
    CFRelease(cf_bid);
    if (!got || !out[0] || is_springboard_bundle(out)) return 0;
    return 1;
  }
  return -1;
}

static void foreground_watch_work(void* ctx) {
  struct watch_ctx* w = (struct watch_ctx*)ctx;
  uint32_t my_gen = w ? w->gen : 0;
  char target[256];
  if (w) {
    snprintf(target, sizeof target, "%s", w->bundle);
    free(w);
  } else {
    target[0] = '\0';
  }
  if (!target[0]) return;

  int64_t started_ms = monotonic_ms();
  int64_t last_sb_ms = 0;
  int64_t last_switch_ms = 0;
  long elapsed_ms = 0;
  int seen_fg = 0;
  int sb_streak = 0;
  int switch_streak = 0;
  int unknown_streak = 0;
  int retried_open = 0;
  char switch_bundle[256];
  switch_bundle[0] = '\0';
  void* lsem = ensure_semaphore(&g_layout_sem);

  for (;;) {
    if (g_watch_gen != my_gen) return;

    void* pool = objc_autoreleasePoolPush();
    char front[256];
    int rc = query_frontmost_bundle(front, sizeof front);
    objc_autoreleasePoolPop(pool);

    if (g_watch_gen != my_gen) return;
    int64_t now_ms = monotonic_ms();
    elapsed_ms = (long)(now_ms - started_ms);

    if (rc == 1 && strcmp(front, target) == 0) {
      if (!seen_fg) {
        seen_fg = 1;
        write_foreground("ACTIVE", target, "fg");
        log_msg("app foreground: %s (%ld ms)", target, elapsed_ms);
      }
      sb_streak = 0;
      last_sb_ms = 0;
      switch_streak = 0;
      switch_bundle[0] = '\0';
      last_switch_ms = 0;
      unknown_streak = 0;
    } else if (seen_fg && rc == 1 && front[0] && strcmp(front, target) != 0) {
      sb_streak = 0;
      last_sb_ms = 0;
      unknown_streak = 0;
      if (strcmp(switch_bundle, front) != 0) {
        snprintf(switch_bundle, sizeof switch_bundle, "%s", front);
        switch_streak = 1;
        last_switch_ms = now_ms;
      } else if ((now_ms - last_switch_ms) >= 100) {
        switch_streak++;
        last_switch_ms = now_ms;
      }
      if (switch_streak >= 2) {
        if (g_watch_gen != my_gen) return;
        log_msg("app switched in iOS: %s -> %s (%ld ms)", target, switch_bundle, elapsed_ms);
        snprintf(target, sizeof target, "%s", switch_bundle);
        started_ms = now_ms;
        switch_bundle[0] = '\0';
        switch_streak = 0;
        last_switch_ms = 0;
        write_foreground("ACTIVE", target, "ios_switch");
      }
    } else if (rc == 0) {
      switch_streak = 0;
      switch_bundle[0] = '\0';
      last_switch_ms = 0;
      if (last_sb_ms == 0 || (now_ms - last_sb_ms) >= 120) {
        sb_streak++;
        last_sb_ms = now_ms;
      }
      unknown_streak = 0;
      if (seen_fg && sb_streak >= 2) {
        char ms_buf[32];
        snprintf(ms_buf, sizeof ms_buf, "%ld", elapsed_ms);
        log_msg("app exited to SpringBoard: %s (%ld ms)", target, elapsed_ms);
        write_foreground("EXITED", target, ms_buf);
        return;
      }
      if (!seen_fg && !retried_open && elapsed_ms >= 1800 && sb_streak >= 3) {
        retried_open = 1;
        log_msg("retrying launch while still on SpringBoard: %s (%ld ms)", target, elapsed_ms);
        if (g_watch_gen != my_gen) return;
        if (!try_open_with_ls(target)) {
          int fbs_avail = 0;
          try_open_with_fbs(target, &fbs_avail);
        }
        if (g_watch_gen != my_gen) return;
        sb_streak = 0;
        last_sb_ms = 0;
      } else if (!seen_fg && elapsed_ms >= 9000 && sb_streak >= 3) {
        char ms_buf[32];
        snprintf(ms_buf, sizeof ms_buf, "%ld", elapsed_ms);
        log_msg("app failed to enter foreground: %s (%ld ms)", target, elapsed_ms);
        write_foreground("CRASHED", target, ms_buf);
        return;
      }
    } else if (rc == -1) {
      unknown_streak++;
      if (unknown_streak >= 15) {
        log_msg("foreground monitor unavailable for %s", target);
        return;
      }
    }

    int64_t wait_ms = (seen_fg && switch_streak == 0) ? 350LL : 40LL;
    if (lsem) {
      if (dispatch_semaphore_wait(lsem, dispatch_time(DARWIN_DISPATCH_TIME_NOW, wait_ms * 1000000LL)) == 0) {
        while (dispatch_semaphore_wait(lsem, DARWIN_DISPATCH_TIME_NOW) == 0) {}
        if (!seen_fg) usleep(15000);
      }
    } else {
      usleep((unsigned int)(wait_ms * 1000LL));
    }
  }
}

static void start_foreground_watch(const char* bundle_id) {
  uint32_t gen = ++g_watch_gen;
  struct watch_ctx* w = (struct watch_ctx*)malloc(sizeof *w);
  if (!w) return;
  w->gen = gen;
  snprintf(w->bundle, sizeof w->bundle, "%s", bundle_id);
  write_foreground("LAUNCHING", bundle_id, "0");
  void* q = dispatch_get_global_queue(DARWIN_QOS_CLASS_USER_INITIATED, 0);
  dispatch_async_f(q, w, foreground_watch_work);
}

static void (^const kFbsCompletion)(void*, void*) = ^(void* process, void* error) {
  void* pool = objc_autoreleasePoolPush();
  (void)process;
  g_fbs_ok = (error == NULL) ? 1 : 0;
  if (error) {
    const char* desc = ns_err_desc(error);
    snprintf(g_fbs_err, sizeof g_fbs_err, "%s", desc ? desc : "fbs_error");
    log_msg("FBSOpenApplicationService error: %s", g_fbs_err);
  } else {
    g_fbs_err[0] = '\0';
  }
  objc_autoreleasePoolPop(pool);
  g_fbs_done = 1;
  void* sem = g_fbs_sem;
  if (sem) dispatch_semaphore_signal(sem);
};

static bool try_open_with_ls(const char* bundle_id) {
  void* ws = msg0(cls_named("LSApplicationWorkspace"), "defaultWorkspace");
  if (!ws) return false;
  bool ok = msg_bool1(ws, "openApplicationWithBundleID:", ns_str(bundle_id));
  log_msg("LSApplicationWorkspace openApplicationWithBundleID(%s) -> %d", bundle_id, ok ? 1 : 0);
  return ok;
}

static bool try_open_with_fbs(const char* bundle_id, int* fbs_avail) {
  *fbs_avail = 0;
  load_fbs_framework();
  void* cls = cls_named("FBSOpenApplicationService");
  if (!cls) return false;
  void* svc = msg0(cls, "serviceWithDefaultShellEndpoint");
  if (!svc) return false;
  *fbs_avail = 1;
  while (__sync_lock_test_and_set(&g_fbs_call_lock, 1) != 0) {
    usleep(1000);
  }
  g_fbs_done = 0;
  g_fbs_ok = 0;
  snprintf(g_fbs_err, sizeof g_fbs_err, "fbs_timeout");
  void* bid_ns = ns_str(bundle_id);
  void* sem = ensure_semaphore(&g_fbs_sem);
  if (sem) {
    while (dispatch_semaphore_wait(sem, DARWIN_DISPATCH_TIME_NOW) == 0) {}
  }
  ((void (*)(void*, void*, void*, void*, void (^)(void*, void*)))objc_msgSend)(
      svc, sel("openApplication:withOptions:completion:"), bid_ns, NULL, kFbsCompletion);
  if (sem) {
    dispatch_semaphore_wait(sem, dispatch_time(DARWIN_DISPATCH_TIME_NOW, 3000000000LL));
  } else {
    for (int i = 0; i < 60 && !g_fbs_done; ++i) usleep(50000);
  }
  bool ok = (g_fbs_done && g_fbs_ok);
  log_msg("FBSOpenApplicationService(%s) -> done=%d ok=%d", bundle_id, g_fbs_done, g_fbs_ok);
  __sync_lock_release(&g_fbs_call_lock);
  return ok;
}

static bool try_open_with_sbs(const char* bundle_id) {
  typedef int (*sbs_launch_fn)(const void* bundle_id_cf, unsigned char suspended);
  static sbs_launch_fn fn = NULL;
  static int tried = 0;
  if (!tried) {
    void* h = dlopen("/System/Library/PrivateFrameworks/SpringBoardServices.framework/SpringBoardServices",
                     DARWIN_RTLD_NOW);
    if (h) fn = (sbs_launch_fn)dlsym(h, "SBSLaunchApplicationWithIdentifier");
    tried = 1;
  }
  if (!fn) return false;
  const void* cf_bid = CFStringCreateWithCString(NULL, bundle_id, CF_STRING_ENCODING_UTF8);
  if (!cf_bid) return false;
  int rc = fn(cf_bid, 0);
  CFRelease(cf_bid);
  log_msg("SBSLaunchApplicationWithIdentifier(%s) -> %d", bundle_id, rc);
  return rc == 0;
}

static void launch_bundle_id(const char* bundle_id) {
  for (int i = 0; i < 600 && !g_home_ready && access(kHomeReady, DARWIN_F_OK) != 0; ++i) {
    usleep(100000);
  }
  void* ws = msg0(cls_named("LSApplicationWorkspace"), "defaultWorkspace");
  if (ws && !msg_bool1(ws, "applicationIsInstalled:", ns_str(bundle_id))) {
    if (!is_known_bundle(bundle_id)) {
      log_msg("%s not registered yet; waiting for inbox install", bundle_id);
      scan_inbox();
    }
    for (int wait = 0; wait < 10 && !msg_bool1(ws, "applicationIsInstalled:", ns_str(bundle_id)); ++wait) {
      usleep(250000);
    }
  }

  // Start layout watch before synchronous open calls so ACTIVE reports as soon as
  // the app reaches frontmost without waiting for lsd/FBS completion replies.
  start_foreground_watch(bundle_id);

  for (int attempt = 0; attempt < 2; ++attempt) {
    if (attempt > 0) usleep(200000);
    if (try_open_with_ls(bundle_id)) {
      write_last_launch("OK", bundle_id, "ls");
      return;
    }
    int fbs_avail = 0;
    if (try_open_with_fbs(bundle_id, &fbs_avail)) {
      write_last_launch("OK", bundle_id, "fbs");
      return;
    }
    if (fbs_avail && attempt == 1) {
      ++g_watch_gen;
      write_last_launch("FAIL", bundle_id, g_fbs_err[0] ? g_fbs_err : "fbs_failed");
      return;
    }
  }

  if (try_open_with_sbs(bundle_id)) {
    write_last_launch("OK", bundle_id, "sbs");
    return;
  }
  ++g_watch_gen;
  write_last_launch("FAIL", bundle_id, "open_failed");
}

static void uninstall_bundle_id(const char* bundle_id) {
  void* cls = cls_named("MCMAppContainer");
  if (!cls) return;
  void* err = NULL;
  unsigned char existed = 0;
  void* c = ((void* (*)(void*, void*, void*, unsigned char, unsigned char*, void**))objc_msgSend)(
      cls, sel("containerWithIdentifier:createIfNecessary:existed:error:"), ns_str(bundle_id), 0,
      &existed, &err);
  void* url = msg0(c, "url");
  if (url) {
    void* fm = msg0(cls_named("NSFileManager"), "defaultManager");
    msg2(fm, "removeItemAtURL:error:", url, &err);
    void* ws = msg0(cls_named("LSApplicationWorkspace"), "defaultWorkspace");
    ((unsigned char (*)(void*, void*, unsigned char, unsigned char, unsigned char))objc_msgSend)(
        ws, sel("_LSPrivateRebuildApplicationDatabasesForSystemApps:internal:user:"), 1, 0, 0);
    log_msg("uninstalled %s", bundle_id);
  }
}

static bool parse_control_text(const char* raw, char* verb_out, size_t verb_cap,
                               char* bid_out, size_t bid_cap) {
  verb_out[0] = '\0';
  bid_out[0] = '\0';
  if (!raw) return false;
  const char* p = raw;
  while (*p == ' ' || *p == '\t' || *p == '\r' || *p == '\n') ++p;
  if (!*p) return false;

  size_t vi = 0;
  while (*p && *p != ' ' && *p != '\t' && *p != '\r' && *p != '\n') {
    if (vi + 1 < verb_cap) verb_out[vi++] = *p;
    ++p;
  }
  verb_out[vi] = '\0';

  while (*p == ' ' || *p == '\t') ++p;
  size_t bi = 0;
  while (*p && *p != ' ' && *p != '\t' && *p != '\r' && *p != '\n') {
    if (bi + 1 < bid_cap) bid_out[bi++] = *p;
    ++p;
  }
  bid_out[bi] = '\0';
  return verb_out[0] != '\0' && bid_out[0] != '\0';
}

static bool has_suffix_ci(const char* name, const char* suffix) {
  if (!name || !suffix) return false;
  size_t nlen = strlen(name);
  size_t slen = strlen(suffix);
  if (nlen < slen) return false;
  const char* a = name + (nlen - slen);
  for (size_t i = 0; i < slen; ++i) {
    char ca = a[i];
    char cb = suffix[i];
    if (ca >= 'A' && ca <= 'Z') ca = (char)(ca + ('a' - 'A'));
    if (cb >= 'A' && cb <= 'Z') cb = (char)(cb + ('a' - 'A'));
    if (ca != cb) return false;
  }
  return true;
}

static bool is_video_filename(const char* name) {
  static const char* const kVideoExts[] = {".mp4", ".mov", ".m4v", ".3gp", ".mkv", ".avi", ".webm"};
  for (size_t i = 0; i < sizeof kVideoExts / sizeof kVideoExts[0]; ++i) {
    if (has_suffix_ci(name, kVideoExts[i])) return true;
  }
  return false;
}

static void* load_photos_framework(void) {
  static void* handle = NULL;
  static int tried = 0;
  if (!tried) {
    handle = dlopen("/System/Library/Frameworks/Photos.framework/Photos", DARWIN_RTLD_NOW);
    tried = 1;
  }
  return handle;
}

static void write_photo_result(const char* status, int ok_count, int fail_count, const char* detail) {
  char line[512];
  int n = snprintf(line, sizeof line, "%s %d %d %s\n", status, ok_count, fail_count,
                   detail && detail[0] ? detail : "ok");
  if (n <= 0) return;
  if (n > (int)(sizeof line - 1)) n = (int)(sizeof line - 1);
  int fd = open(kPhotoResultPart, DARWIN_O_WRONLY | DARWIN_O_CREAT | DARWIN_O_TRUNC | DARWIN_O_CLOEXEC,
                0644);
  if (fd >= 0) {
    (void)write(fd, line, (size_t)n);
    close(fd);
    rename(kPhotoResultPart, kPhotoResultPath);
  }
}

static void (^const kPhotoChangeBlock)(void) = ^(void) {
  void* req_cls = cls_named("PHAssetChangeRequest");
  if (!req_cls || !g_photo_pending_url) return;
  if (g_photo_pending_is_video) {
    msg1(req_cls, "creationRequestForAssetFromVideoAtFileURL:", g_photo_pending_url);
  } else {
    msg1(req_cls, "creationRequestForAssetFromImageAtFileURL:", g_photo_pending_url);
  }
};

static bool import_single_photo_file(void* lib, const char* cpath, const char* name,
                                     char* err_out, size_t err_cap) {
  void* url_cls = cls_named("NSURL");
  void* path_ns = ns_str(cpath);
  void* url = url_cls && path_ns ? msg1(url_cls, "fileURLWithPath:", path_ns) : NULL;
  if (!url) {
    snprintf(err_out, err_cap, "invalid_file_url");
    return false;
  }
  for (int attempt = 0; attempt < 2; ++attempt) {
    if (attempt > 0) usleep(1500000);
    g_photo_pending_url = url;
    g_photo_pending_is_video = is_video_filename(name) ? 1 : 0;
    void* err = NULL;
    unsigned char ok = ((unsigned char (*)(void*, void*, void (^)(void), void**))objc_msgSend)(
        lib, sel("performChangesAndWait:error:"), kPhotoChangeBlock, &err);
    g_photo_pending_url = NULL;
    if (ok != 0) return true;
    const char* desc = err ? ns_err_desc(err) : "performChanges_failed";
    snprintf(err_out, err_cap, "%s", desc ? desc : "performChanges_failed");
  }
  return false;
}

static void photo_inbox_work(void* ctx) {
  (void)ctx;
  void* pool = objc_autoreleasePoolPush();
  void* fm = msg0(cls_named("NSFileManager"), "defaultManager");
  void* names = fm ? msg2(fm, "contentsOfDirectoryAtPath:error:", ns_str(kPhotoInboxPath), NULL) : NULL;
  void* sorted = names ? msg1(names, "sortedArrayUsingSelector:", sel("compare:")) : NULL;
  uintptr_t count = sorted ? msg_uint0(sorted, "count") : 0;

  uintptr_t queued = 0;
  for (uintptr_t i = 0; i < count; ++i) {
    void* name_ns = msg_at(sorted, i);
    const char* name = ns_utf8(name_ns);
    if (name && name[0] != '.' && !msg_bool1(name_ns, "hasSuffix:", ns_str(".part"))) {
      queued++;
    }
  }
  if (queued == 0) {
    objc_autoreleasePoolPop(pool);
    return;
  }

  for (int i = 0; i < 600 && !g_home_ready && access(kHomeReady, DARWIN_F_OK) != 0; ++i) {
    usleep(100000);
  }

  load_photos_framework();
  void* lib_cls = cls_named("PHPhotoLibrary");
  void* lib = lib_cls ? msg0(lib_cls, "sharedPhotoLibrary") : NULL;
  if (!lib) {
    log_msg("PHPhotoLibrary unavailable (%lu files pending)", (unsigned long)queued);
    write_photo_result("FAIL", 0, (int)queued, "photos_framework_unavailable");
    objc_autoreleasePoolPop(pool);
    return;
  }

  int ok_count = 0;
  int fail_count = 0;
  char last_err[256];
  last_err[0] = '\0';

  for (uintptr_t i = 0; i < count; ++i) {
    void* item_pool = objc_autoreleasePoolPush();
    void* name_ns = msg_at(sorted, i);
    const char* name = ns_utf8(name_ns);
    if (name && name[0] != '.' && !msg_bool1(name_ns, "hasSuffix:", ns_str(".part"))) {
      void* full_ns = msg1(ns_str(kPhotoInboxPath), "stringByAppendingPathComponent:", name_ns);
      const char* cpath = ns_fs_path(full_ns);
      if (cpath) {
        char err_buf[256];
        err_buf[0] = '\0';
        if (import_single_photo_file(lib, cpath, name, err_buf, sizeof err_buf)) {
          ok_count++;
          log_msg("imported into iOS Photos: %s", name);
        } else {
          fail_count++;
          snprintf(last_err, sizeof last_err, "%s", err_buf[0] ? err_buf : "import_failed");
          log_msg("failed to import %s into iOS Photos: %s", name, last_err);
        }
        unlink(cpath);
      }
    }
    objc_autoreleasePoolPop(item_pool);
  }

  write_photo_result(fail_count == 0 ? "OK" : "FAIL", ok_count, fail_count,
                     fail_count == 0 ? "ok" : last_err);
  objc_autoreleasePoolPop(pool);
}

static void schedule_photo_inbox_scan(void) {
  if (!g_photo_queue) {
    void* q = dispatch_queue_create("dev.ipabox.photo-import", NULL);
    if (q && !__sync_bool_compare_and_swap(&g_photo_queue, NULL, q)) {
      // Another thread initialized g_photo_queue first.
    }
  }
  if (g_photo_queue) dispatch_async_f(g_photo_queue, NULL, photo_inbox_work);
}

static void scan_control(void) {
  void* pool = objc_autoreleasePoolPush();
  void* fm = msg0(cls_named("NSFileManager"), "defaultManager");
  void* names = msg2(fm, "contentsOfDirectoryAtPath:error:", ns_str(kControlDir), NULL);
  void* sorted = msg1(names, "sortedArrayUsingSelector:", sel("compare:"));
  uintptr_t count = msg_uint0(sorted, "count");

  char pending_launch[256];
  pending_launch[0] = '\0';
  int skipped_launches = 0;

  for (uintptr_t i = 0; i < count; ++i) {
    void* item_pool = objc_autoreleasePoolPush();
    void* name_ns = msg_at(sorted, i);
    const char* name = ns_utf8(name_ns);
    if (name && name[0] != '.' && !msg_bool1(name_ns, "hasSuffix:", ns_str(".part"))) {
      void* path_ns = msg1(ns_str(kControlDir), "stringByAppendingPathComponent:", name_ns);
      const char* cpath = ns_utf8(path_ns);
      char text[512];
      text[0] = '\0';
      if (cpath) {
        int fd = open(cpath, DARWIN_O_RDONLY | DARWIN_O_CLOEXEC);
        if (fd >= 0) {
          long nr = read(fd, text, sizeof text - 1);
          if (nr > 0) text[nr] = '\0';
          close(fd);
        }
        if (unlink(cpath) != 0) {
          log_msg("unlink %s failed: %s", cpath, strerror(*__error()));
        }
      }
      char verb[32];
      char bid[256];
      if (parse_control_text(text, verb, sizeof verb, bid, sizeof bid)) {
        if (strcmp(verb, "uninstall") == 0) {
          uninstall_bundle_id(bid);
        } else if (strcmp(verb, "launch") == 0) {
          if (pending_launch[0] != '\0') skipped_launches++;
          snprintf(pending_launch, sizeof pending_launch, "%s", bid);
        } else if (strcmp(verb, "orient_lock") == 0) {
          void* q = orientation_lock_queue();
          if (q) {
            dispatch_async_f(q, (void*)((bid[0] == '1') ? "lock" : "unlock"), set_orient_lock_work);
          }
        } else if (strcmp(verb, "import_photos") == 0) {
          schedule_photo_inbox_scan();
        }
      }
    }
    objc_autoreleasePoolPop(item_pool);
  }

  if (skipped_launches > 0) {
    log_msg("coalesced %d duplicate/stale launch commands -> %s", skipped_launches, pending_launch);
  }
  if (pending_launch[0] != '\0') {
    launch_bundle_id(pending_launch);
  }
  objc_autoreleasePoolPop(pool);
}

static void control_watcher_work(void* ctx) {
  (void)ctx;
  int cfd = open_wake_fifo(kControlWake);
  for (;;) {
    scan_control();
    char buf[64];
    if (cfd < 0) {
      sleep(2);
      cfd = open_wake_fifo(kControlWake);
    } else {
      long nr = read(cfd, buf, sizeof buf);
      if (nr <= 0 && (nr == 0 || *__error() != DARWIN_EINTR)) {
        close(cfd);
        sleep(1);
        cfd = open_wake_fifo(kControlWake);
      }
    }
  }
}

static void start_control_watcher(void) {
  mkdir("/private/var/mobile", 0755);
  mkdir("/private/var/mobile/Media", 0755);
  mkdir(kControlDir, 0777);
  chmod(kControlDir, 0777);
  void* q = dispatch_get_global_queue(DARWIN_QOS_CLASS_USER_INITIATED, 0);
  dispatch_async_f(q, NULL, control_watcher_work);
}

int main(int argc, char** argv) {
  if (argc == 3 && strcmp(argv[1], kOrientationHelper) == 0) {
    void* pool = objc_autoreleasePoolPush();
    int rc = orientation_lock_helper(argv[2]);
    objc_autoreleasePoolPop(pool);
    return rc;
  }
  void* pool = objc_autoreleasePoolPush();
  watch_home();
  watch_orientation_lock();
  dlopen("/System/Library/PrivateFrameworks/MobileContainerManager.framework/MobileContainerManager",
         DARWIN_RTLD_NOW);
  dlopen("/System/Library/Frameworks/MobileCoreServices.framework/MobileCoreServices",
         DARWIN_RTLD_NOW);

  void* fm = msg0(cls_named("NSFileManager"), "defaultManager");
  ((unsigned char (*)(void*, void*, void*, unsigned char, void*, void**))objc_msgSend)(
      fm, sel("createDirectoryAtPath:withIntermediateDirectories:attributes:error:"),
      ns_str(kInboxPath), 1, NULL, NULL);
  ((unsigned char (*)(void*, void*, void*, unsigned char, void*, void**))objc_msgSend)(
      fm, sel("createDirectoryAtPath:withIntermediateDirectories:attributes:error:"),
      ns_str(kControlDir), 1, NULL, NULL);
  mkdir("/private/var/mobile", 0755);
  mkdir("/private/var/mobile/Media", 0755);
  mkdir(kPhotoInboxPath, 0777);
  chmod(kPhotoInboxPath, 0777);
  int lfd = open(kDaemonLogPath, DARWIN_O_WRONLY | DARWIN_O_CREAT | DARWIN_O_TRUNC | DARWIN_O_CLOEXEC,
                 0644);
  if (lfd >= 0) close(lfd);
  log_msg("starting guest daemon");

  start_control_watcher();
  schedule_photo_inbox_scan();

  int fd = open_wake_fifo(kInboxWake);
  for (;;) {
    scan_inbox();
    char buf[64];
    if (fd < 0) {
      sleep(10);
    } else if (read(fd, buf, sizeof buf) < 0 && *__error() != DARWIN_EINTR) {
      objc_autoreleasePoolPop(pool);
      return 1;
    }
  }
}
