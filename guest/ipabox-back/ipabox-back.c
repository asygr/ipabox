// SPDX-License-Identifier: GPL-3.0-or-later
// ipabox-back.dylib: bridges Android system back gesture / button into iOS apps, syncs
// plain-text / URL clipboard bidirectionally with Android over /private/var/idroid/, and
// defaults Flutter iOS apps to 8-bit sRGB rendering unless Info.plist explicitly sets
// FLTEnableWideGamut.
// Ported and adapted from IpaEngine (GPL-3.0-or-later) using zero-capture global blocks.
//
// Back navigation order:
//   1. Dismiss visible on-screen keyboard
//   2. Trigger Cancel action on UIAlertController
//   3. WKWebView goBack (when allowsBackForwardNavigationGestures is enabled)
//   4. FlutterViewController popRoute (waits up to 400ms for SystemNavigator.pop fallback)
//   5. Compose Multiplatform left-edge gesture recognizer (answers kSwipe so host sends swipe)
//   6. Active UISearchController dismissal
//   7. UINavigationController popViewControllerAnimated:
//   8. Modal / sheet dismissViewControllerAnimated: (respecting isModalInPresentation & delegate)
//   9. Any remaining WKWebView goBack

typedef void *id;
typedef void *SEL;
typedef void *Class;
typedef void *Method;
typedef void (*IMP)(void);
typedef signed char BOOL;
typedef long ssize_t;
typedef unsigned long size_t;
typedef unsigned long uint64_t;
typedef unsigned char uint8_t;

extern int gettimeofday(void *tv, void *tz);
extern void *dlsym(void *handle, const char *symbol);
extern unsigned notify_post(const char *name);
extern unsigned notify_register_check(const char *name, int *token);
extern unsigned notify_register_dispatch(const char *name, int *token, void *queue, void *handler);
extern unsigned notify_set_state(int token, unsigned long state);
extern unsigned long dispatch_time(unsigned long when, long delta);
extern void dispatch_after_f(unsigned long when, void *queue, void *arg, void (*fn)(void *));
extern void *dispatch_get_global_queue(long priority, unsigned long flags);
extern char _dispatch_main_q[];

extern int open(const char *path, int oflag, ...);
extern ssize_t read(int fd, void *buf, size_t nbyte);
extern ssize_t write(int fd, const void *buf, size_t nbyte);
extern int close(int fd);
extern int rename(const char *oldpath, const char *newpath);
extern int unlink(const char *path);
extern int access(const char *path, int mode);
extern void *malloc(size_t size);
extern void free(void *ptr);
extern void *memcpy(void *dst, const void *src, size_t n);
extern int memcmp(const void *s1, const void *s2, size_t n);
extern size_t strlen(const char *s);

#define RTLD_DEFAULT ((void *)-2)
#define IPABOX_O_RDONLY 0
#define IPABOX_O_WRONLY 1
#define IPABOX_O_CREAT 0x0200
#define IPABOX_O_TRUNC 0x0400
#define IPABOX_F_OK 0
#define CLIP_MAX_BYTES 524288UL
#define CLIP_HEADER_BYTES 17UL

static const char kAsk[] = "dev.ipabox.back";
static const char kDone[] = "dev.ipabox.back.done";
static const char kSwipe[] = "dev.ipabox.back.swipe";
static const char kNone[] = "dev.ipabox.back.none";

static const char kNoBack[] = "/private/var/idroid/no-back-bridge";
static const char kNoClip[] = "/private/var/idroid/no-clipboard-sync";
static const char kClipToIos[] = "/private/var/idroid/clip-to-ios";
static const char kClipFromIos[] = "/private/var/idroid/clip-from-ios";
static const char kClipFromIosTmp[] = "/private/var/idroid/clip-from-ios.tmp";

static id (*getClass)(const char *);
static Class (*getObjectClass)(id);
static SEL (*selector)(const char *);
static void *msgSend;
static Method (*instanceMethod)(Class, SEL);
static IMP (*setImplementation)(Method, IMP);
static IMP (*implementation)(Method);
static Class g_nsStringClass;

#define M0(R, o, s) ((R(*)(id, SEL))msgSend)((id)(o), selector(s))
#define M1(R, o, s, T1, a) ((R(*)(id, SEL, T1))msgSend)((id)(o), selector(s), a)
#define M2(R, o, s, T1, a, T2, b) ((R(*)(id, SEL, T1, T2))msgSend)((id)(o), selector(s), a, b)
#define M3(R, o, s, T1, a, T2, b, T3, c) \
  ((R(*)(id, SEL, T1, T2, T3))msgSend)((id)(o), selector(s), a, b, c)

static int can(id o, const char *s) {
  return o && M1(BOOL, o, "respondsToSelector:", SEL, selector(s));
}

static int is(id o, const char *cls) {
  id c = getClass(cls);
  return o && c && M1(BOOL, o, "isKindOfClass:", id, c);
}

static id get(id o, const char *s) { return can(o, s) ? M0(id, o, s) : 0; }
static long count(id array) { return array ? M0(long, array, "count") : 0; }
static id at(id array, long i) { return M1(id, array, "objectAtIndex:", long, i); }

static volatile BOOL g_keyboard;

static int same(const char *a, const char *b) {
  if (!a || !b) return 0;
  while (*a && *a == *b) ++a, ++b;
  return *a == *b;
}

static id keyWindow(id app) {
  id scenes = M0(id, M0(id, app, "connectedScenes"), "allObjects"), found = 0;
  for (long i = 0; i < count(scenes); i++) {
    id scene = at(scenes, i);
    if (!is(scene, "UIWindowScene")) continue;
    id w = get(scene, "keyWindow");
    if (w && M0(id, w, "rootViewController")) return w;
    id all = M0(id, scene, "windows");
    for (long j = 0; j < count(all) && !found; j++) {
      w = at(all, j);
      if (!M0(BOOL, w, "isHidden") && M0(double, w, "windowLevel") == 0 &&
          M0(id, w, "rootViewController")) {
        found = w;
      }
    }
  }
  return found;
}

static id topOf(id vc) {
  for (int i = 0; vc && i < 32; i++) {
    id next = M0(id, vc, "presentedViewController");
    if (!next || next == vc || M0(BOOL, next, "isBeingDismissed") || is(next, "UISearchController"))
      break;
    vc = next;
  }
  return vc;
}

static int shown(id vc) {
  if (!M0(BOOL, vc, "isViewLoaded")) return 0;
  id view = M0(id, vc, "view");
  return M0(id, view, "window") && !M0(BOOL, view, "isHidden");
}

static id findController(id vc, int (*fits)(id), int depth) {
  id children = M0(id, vc, "childViewControllers");
  for (long i = count(children); depth < 64 && i-- > 0;) {
    id child = at(children, i);
    id found = shown(child) ? findController(child, fits, depth + 1) : 0;
    if (found) return found;
  }
  return fits(vc) ? vc : 0;
}

static id findView(id view, int (*fits)(id), int depth) {
  if (!view || M0(BOOL, view, "isHidden")) return 0;
  id children = M0(id, view, "subviews");
  for (long i = count(children); depth < 128 && i-- > 0;) {
    id found = findView(at(children, i), fits, depth + 1);
    if (found) return found;
  }
  return fits(view) ? view : 0;
}

static int isFlutter(id vc) { return is(vc, "FlutterViewController") && can(vc, "popRoute"); }

static id activeSearch(id nav) {
  id search = get(get(M0(id, nav, "topViewController"), "navigationItem"), "searchController");
  return search && M0(BOOL, search, "isActive") ? search : 0;
}

static int hasBack(id vc) {
  return is(vc, "UINavigationController") &&
         (count(M0(id, vc, "viewControllers")) > 1 || activeSearch(vc));
}

static int isWebWithBack(id view) { return is(view, "WKWebView") && M0(BOOL, view, "canGoBack"); }

static int isSwipedWeb(id view) {
  return isWebWithBack(view) && M0(BOOL, view, "allowsBackForwardNavigationGestures");
}

static int hasComposeBack(id view) {
  id all = M0(id, view, "gestureRecognizers");
  for (long i = 0; i < count(all); i++) {
    id g = at(all, i);
    if (is(g, "CMPScreenEdgePanGestureRecognizer") && M0(BOOL, g, "isEnabled") &&
        (M0(unsigned long, g, "edges") & 2 /*UIRectEdgeLeft*/))
      return 1;
  }
  return 0;
}

static void cancelAlert(id alert) {
  id actions = M0(id, alert, "actions");
  for (long i = 0; i < count(actions); i++) {
    id action = at(actions, i);
    if (M0(long, action, "style") != 1 /*UIAlertActionStyleCancel*/) continue;
    if (can(alert, "_dismissAnimated:triggeringAction:")) {
      M2(void, alert, "_dismissAnimated:triggeringAction:", BOOL, 1, id, action);
      return;
    }
    struct {
      void *isa;
      int flags, reserved;
      void (*invoke)(void *, id);
    } *handler = get(action, "handler");
    id presenter = M0(id, alert, "presentingViewController");
    if (presenter)
      M2(void, presenter, "dismissViewControllerAnimated:completion:", BOOL, 1, id, 0);
    if (handler) handler->invoke(handler, action);
    return;
  }
}

static void pop(id nav) {
  id search = activeSearch(nav);
  if (search) {
    M1(void, search, "setActive:", BOOL, 0);
    return;
  }
  id gesture = M0(id, nav, "interactivePopGestureRecognizer");
  id item = M0(id, M0(id, nav, "topViewController"), "navigationItem");
  if (gesture && !M0(BOOL, gesture, "isEnabled") && item && M0(BOOL, item, "hidesBackButton"))
    return;
  M1(id, nav, "popViewControllerAnimated:", BOOL, 1);
}

static void dismiss(id vc) {
  if (M0(BOOL, vc, "isModalInPresentation")) return;
  id presentation = M0(id, vc, "presentationController");
  id delegate = presentation ? M0(id, presentation, "delegate") : 0;
  if (can(delegate, "presentationControllerShouldDismiss:") &&
      !M1(BOOL, delegate, "presentationControllerShouldDismiss:", id, presentation)) {
    if (can(delegate, "presentationControllerDidAttemptToDismiss:"))
      M1(void, delegate, "presentationControllerDidAttemptToDismiss:", id, presentation);
    return;
  }
  if (can(delegate, "presentationControllerWillDismiss:"))
    M1(void, delegate, "presentationControllerWillDismiss:", id, presentation);
  id presenter = M0(id, vc, "presentingViewController");
  if (presenter)
    M2(void, presenter, "dismissViewControllerAnimated:completion:", BOOL, 1, id, 0);
  if (can(delegate, "presentationControllerDidDismiss:"))
    M1(void, delegate, "presentationControllerDidDismiss:", id, presentation);
}

static const char *goNative(id root, id top) {
  id nav = findController(top, hasBack, 0);
  if (nav) {
    pop(nav);
    return kDone;
  }
  if (top != root) {
    dismiss(top);
    return kDone;
  }
  id web = findView(M0(id, top, "view"), isWebWithBack, 0);
  if (web) {
    M0(id, web, "goBack");
    return kDone;
  }
  return kNone;
}

enum { kFlutterMs = 400 };
static long g_flutter;
static void (*g_popSystemNavigator)(id, SEL, BOOL);

static id appWindow(void) {
  id cls = getClass("UIApplication");
  id app = cls ? M0(id, cls, "sharedApplication") : 0;
  return app ? keyWindow(app) : 0;
}

static void popSystemNavigator(id self, SEL cmd, BOOL animated) {
  if (!g_flutter) {
    g_popSystemNavigator(self, cmd, animated);
    return;
  }
  g_flutter = 0;
  id window = appWindow(), root = window ? M0(id, window, "rootViewController") : 0;
  notify_post(root ? goNative(root, topOf(root)) : kNone);
}

static void flutterTook(void *arg) {
  if (g_flutter != (long)arg) return;
  g_flutter = 0;
  notify_post(kDone);
}

static int askFlutter(id vc) {
  if (!g_popSystemNavigator) {
    Class c = getClass("FlutterPlatformPlugin");
    Method method = c ? instanceMethod(c, selector("popSystemNavigator:")) : 0;
    if (!method) return 0;
    g_popSystemNavigator = (void (*)(id, SEL, BOOL))setImplementation(method, (IMP)popSystemNavigator);
  }
  static long backs;
  g_flutter = ++backs;
  M0(void, vc, "popRoute");
  dispatch_after_f(dispatch_time(0, kFlutterMs * 1000000L), _dispatch_main_q, (void *)g_flutter,
                   flutterTook);
  return 1;
}

static const char *goBack(void) {
  id window = appWindow(), root = window ? M0(id, window, "rootViewController") : 0;
  if (!root) return kNone;
  if (g_keyboard && M1(BOOL, window, "endEditing:", BOOL, 1)) {
    g_keyboard = 0;
    return kDone;
  }
  id top = topOf(root);
  if (M0(BOOL, top, "isBeingPresented") || M0(id, top, "transitionCoordinator")) return kDone;
  if (is(top, "UIAlertController")) {
    cancelAlert(top);
    return kDone;
  }
  id in = top == root ? window : M0(id, top, "view");
  id web = findView(in, isSwipedWeb, 0);
  if (web) {
    M0(id, web, "goBack");
    return kDone;
  }
  id flutter = findController(top, isFlutter, 0);
  if (flutter && askFlutter(flutter)) return 0;
  if (findView(in, hasComposeBack, 0)) return kSwipe;
  return goNative(root, top);
}

static long nowMs(void) {
  struct {
    long sec;
    int usec;
  } tv;
  gettimeofday(&tv, 0);
  return tv.sec * 1000 + tv.usec / 1000;
}

enum { kLateMs = 1000 };
static void asked(void *arg) {
  if (nowMs() - (long)arg > kLateMs) return;
  id cls = getClass("UIApplication");
  id app = cls ? M0(id, cls, "sharedApplication") : 0;
  if (!app || M0(long, app, "applicationState") == 2 /*background*/ || g_flutter) return;
  const char *answer = goBack();
  if (answer) notify_post(answer);
}

static void observeKeyboard(void) {
  id center = M0(id, getClass("NSNotificationCenter"), "defaultCenter");
  id strCls = getClass("NSString");
  if (!center || !strCls) return;
  id showName = M1(id, strCls, "stringWithUTF8String:", const char *, "UIKeyboardWillShowNotification");
  id hideName = M1(id, strCls, "stringWithUTF8String:", const char *, "UIKeyboardWillHideNotification");
  ((id(*)(id, SEL, id, id, id, id))msgSend)(
      center, selector("addObserverForName:object:queue:usingBlock:"), showName, 0, 0,
      (id)^(id note) {
        (void)note;
        g_keyboard = 1;
      });
  ((id(*)(id, SEL, id, id, id, id))msgSend)(
      center, selector("addObserverForName:object:queue:usingBlock:"), hideName, 0, 0,
      (id)^(id note) {
        (void)note;
        g_keyboard = 0;
      });
}

static const char kTurns[] = "dev.ipabox.turns";
static void sayTurns(void *arg) {
  (void)arg;
  static int token;
  static unsigned long said;
  id window = appWindow();
  id scene = window ? get(window, "windowScene") : 0;
  if (!can(scene, "_currentlySupportedInterfaceOrientations")) return;
  unsigned long mask = M0(unsigned long, scene, "_currentlySupportedInterfaceOrientations") & 0x1eUL;
  if (!mask || mask == said || (!said && notify_register_check(kTurns, &token))) return;
  said = mask;
  notify_set_state(token, mask);
  notify_post(kTurns);
}

static void (*g_updateTurns)(id, SEL, BOOL);
static void turnsChanged(id self, SEL cmd, BOOL animated) {
  g_updateTurns(self, cmd, animated);
  dispatch_after_f(dispatch_time(0, 20 * 1000000L), _dispatch_main_q, 0, sayTurns);
  dispatch_after_f(dispatch_time(0, 700 * 1000000L), _dispatch_main_q, 0, sayTurns);
}

/* ==================== Bidirectional Clipboard Bridge ==================== */

static volatile int g_clip_lock;
static volatile int g_clip_applying;
static volatile int g_has_clip_hash;
static uint64_t g_last_clip_hash;

static id (*g_pbGetString)(id, SEL);
static id (*g_pbGetStrings)(id, SEL);
static BOOL (*g_pbHasStrings)(id, SEL);
static id (*g_pbGetURL)(id, SEL);
static id (*g_pbGetURLs)(id, SEL);
static BOOL (*g_pbHasURLs)(id, SEL);
static id (*g_pbGetItems)(id, SEL);
static id (*g_pbGetItemProviders)(id, SEL);
static id (*g_pbGetTypes)(id, SEL);
static long (*g_pbGetChangeCount)(id, SEL);
static long (*g_pbGetNumberOfItems)(id, SEL);
static id (*g_pbValueForType)(id, SEL, id);
static id (*g_pbDataForType)(id, SEL, id);
static BOOL (*g_pbContainsTypes)(id, SEL, id);
static BOOL (*g_pbContainsTypesInSet)(id, SEL, id, id);
static id (*g_pbValuesForTypeInSet)(id, SEL, id, id);
static id (*g_pbDataForTypeInSet)(id, SEL, id, id);
static id (*g_pbItemCollection)(id, SEL);
static id (*g_pbPrivItemCollection)(id, SEL);

static void (*g_pbSetString)(id, SEL, id);
static void (*g_pbSetStrings)(id, SEL, id);
static void (*g_pbSetURL)(id, SEL, id);
static void (*g_pbSetURLs)(id, SEL, id);
static void (*g_pbSetValueForType)(id, SEL, id, id);
static void (*g_pbSetDataForType)(id, SEL, id, id);
static void (*g_pbSetItems)(id, SEL, id);
static void (*g_pbSetItemsOpts)(id, SEL, id, id);

static uint64_t clipHash(const char *data, size_t len) {
  uint64_t h = 0xcbf29ce484222325ULL;
  for (size_t i = 0; i < len; i++) {
    h ^= (uint8_t)data[i];
    h *= 0x100000001b3ULL;
  }
  return h;
}

static void formatHex64(uint64_t h, char out[16]) {
  static const char hex[] = "0123456789abcdef";
  for (int i = 15; i >= 0; i--) {
    out[i] = hex[h & 0xfU];
    h >>= 4;
  }
}

static int parseHex64(const char in[17], uint64_t *out) {
  if (in[16] != '\n') return 0;
  uint64_t v = 0;
  for (int i = 0; i < 16; i++) {
    char c = in[i];
    uint64_t d;
    if (c >= '0' && c <= '9') d = (uint64_t)(c - '0');
    else if (c >= 'a' && c <= 'f') d = (uint64_t)(c - 'a' + 10);
    else if (c >= 'A' && c <= 'F') d = (uint64_t)(c - 'A' + 10);
    else return 0;
    v = (v << 4) | d;
  }
  *out = v;
  return 1;
}

static int clipEnabled(void) { return access(kNoClip, IPABOX_F_OK) != 0; }

static int isGeneralPasteboard(id self) {
  if (!self) return 0;
  Class cls = getClass("UIPasteboard");
  if (!cls) return 0;
  id gen = M0(id, (id)cls, "generalPasteboard");
  return gen && self == gen;
}

static int writeAllFd(int fd, const char *buf, size_t len) {
  size_t off = 0;
  while (off < len) {
    ssize_t n = write(fd, buf + off, len - off);
    if (n <= 0) return 0;
    off += (size_t)n;
  }
  return 1;
}

static void pullHostClipboard(id pb) {
  if (!pb || !g_pbSetString || g_clip_applying || !clipEnabled() || !isGeneralPasteboard(pb))
    return;
  int fd = open(kClipToIos, IPABOX_O_RDONLY, 0);
  if (fd < 0) return;
  if (__sync_lock_test_and_set(&g_clip_lock, 1) != 0) {
    close(fd);
    return;
  }
  size_t cap = CLIP_HEADER_BYTES + CLIP_MAX_BYTES + 1;
  char *buf = (char *)malloc(cap);
  if (!buf) {
    close(fd);
    __sync_lock_release(&g_clip_lock);
    return;
  }
  size_t total = 0;
  while (total < cap) {
    ssize_t n = read(fd, buf + total, cap - total);
    if (n <= 0) break;
    total += (size_t)n;
  }
  close(fd);
  unlink(kClipToIos);

  uint64_t h = 0;
  if (total > CLIP_HEADER_BYTES && total <= CLIP_HEADER_BYTES + CLIP_MAX_BYTES &&
      parseHex64(buf, &h)) {
    const char *text = buf + CLIP_HEADER_BYTES;
    size_t textLen = total - CLIP_HEADER_BYTES;
    if ((!g_has_clip_hash || h != g_last_clip_hash) && g_nsStringClass) {
      id rawStr = M0(id, (id)g_nsStringClass, "alloc");
      id nsStr = rawStr
                     ? M3(id, rawStr, "initWithBytes:length:encoding:", const void *, text,
                          size_t, textLen, unsigned long, 4UL /*NSUTF8StringEncoding*/)
                     : 0;
      if (nsStr) {
        g_clip_applying = 1;
        if (g_pbSetString) {
          g_pbSetString(pb, selector("setString:"), nsStr);
        } else {
          M1(void, pb, "setString:", id, nsStr);
        }
        g_last_clip_hash = h;
        g_has_clip_hash = 1;
        g_clip_applying = 0;
        M0(void, nsStr, "release");
      }
    }
  }
  free(buf);
  __sync_lock_release(&g_clip_lock);
}

static void pushGuestText(const char *utf8, size_t len) {
  if (!utf8 || len == 0 || len > CLIP_MAX_BYTES || g_clip_applying || !clipEnabled()) return;
  uint64_t h = clipHash(utf8, len);
  if (__sync_lock_test_and_set(&g_clip_lock, 1) != 0) return;
  if (g_has_clip_hash && h == g_last_clip_hash) {
    __sync_lock_release(&g_clip_lock);
    return;
  }
  unlink(kClipToIos);
  char header[CLIP_HEADER_BYTES];
  formatHex64(h, header);
  header[16] = '\n';
  int fd = open(kClipFromIosTmp, IPABOX_O_WRONLY | IPABOX_O_CREAT | IPABOX_O_TRUNC, 0644);
  if (fd >= 0) {
    int ok = writeAllFd(fd, header, CLIP_HEADER_BYTES) && writeAllFd(fd, utf8, len);
    close(fd);
    if (ok) {
      rename(kClipFromIosTmp, kClipFromIos);
      g_last_clip_hash = h;
      g_has_clip_hash = 1;
    } else {
      unlink(kClipFromIosTmp);
    }
  }
  __sync_lock_release(&g_clip_lock);
}

static void pushNSString(id s) {
  if (!s || !g_nsStringClass || !M1(BOOL, s, "isKindOfClass:", id, (id)g_nsStringClass)) return;
  const char *utf8 = M0(const char *, s, "UTF8String");
  if (!utf8) return;
  size_t len = strlen(utf8);
  pushGuestText(utf8, len);
}

static void pushNSURL(id u) {
  if (!u || !is(u, "NSURL")) return;
  id abs = get(u, "absoluteString");
  if (abs) pushNSString(abs);
}

static int isTextPasteboardType(const char *t) {
  return t && (same(t, "public.utf8-plain-text") || same(t, "public.plain-text") ||
               same(t, "public.text") || same(t, "public.url") ||
               same(t, "NSStringPboardType") || same(t, "kUTTypeUTF8PlainText"));
}

static int pushValueIfText(id val, id typeStr) {
  if (!val || !typeStr || !g_nsStringClass ||
      !M1(BOOL, typeStr, "isKindOfClass:", id, (id)g_nsStringClass))
    return 0;
  const char *t = M0(const char *, typeStr, "UTF8String");
  if (!isTextPasteboardType(t)) return 0;
  if (M1(BOOL, val, "isKindOfClass:", id, (id)g_nsStringClass)) {
    pushNSString(val);
    return 1;
  }
  if (is(val, "NSURL")) {
    pushNSURL(val);
    return 1;
  }
  if (is(val, "NSData")) {
    size_t len = (size_t)M0(unsigned long, val, "length");
    const char *bytes = (const char *)M0(const void *, val, "bytes");
    if (bytes && len > 0 && len <= CLIP_MAX_BYTES) {
      pushGuestText(bytes, len);
      return 1;
    }
  }
  return 0;
}

static void pushItemsArray(id items) {
  if (!items || count(items) <= 0) return;
  id first = at(items, 0);
  if (!first || !is(first, "NSDictionary")) return;
  static const char *const kPreferred[] = {
      "public.utf8-plain-text", "public.plain-text", "public.text",
      "public.url", "NSStringPboardType", 0};
  if (g_nsStringClass) {
    for (int i = 0; kPreferred[i]; i++) {
      id key = M1(id, (id)g_nsStringClass, "stringWithUTF8String:", const char *, kPreferred[i]);
      if (!key) continue;
      id val = M1(id, first, "objectForKey:", id, key);
      if (val && pushValueIfText(val, key)) return;
    }
  }
  id keys = get(first, "allKeys");
  long n = count(keys);
  for (long i = 0; i < n; i++) {
    id key = at(keys, i);
    id val = M1(id, first, "objectForKey:", id, key);
    if (val && pushValueIfText(val, key)) return;
  }
}

static id pbGetString(id self, SEL cmd) {
  pullHostClipboard(self);
  return g_pbGetString(self, cmd);
}

static id pbGetStrings(id self, SEL cmd) {
  pullHostClipboard(self);
  return g_pbGetStrings(self, cmd);
}

static BOOL pbHasStrings(id self, SEL cmd) {
  pullHostClipboard(self);
  return g_pbHasStrings(self, cmd);
}

static id pbGetURL(id self, SEL cmd) {
  pullHostClipboard(self);
  return g_pbGetURL(self, cmd);
}

static id pbGetURLs(id self, SEL cmd) {
  pullHostClipboard(self);
  return g_pbGetURLs(self, cmd);
}

static BOOL pbHasURLs(id self, SEL cmd) {
  pullHostClipboard(self);
  return g_pbHasURLs(self, cmd);
}

static id pbGetItems(id self, SEL cmd) {
  pullHostClipboard(self);
  return g_pbGetItems(self, cmd);
}

static id pbGetItemProviders(id self, SEL cmd) {
  pullHostClipboard(self);
  return g_pbGetItemProviders(self, cmd);
}

static id pbGetTypes(id self, SEL cmd) {
  pullHostClipboard(self);
  return g_pbGetTypes(self, cmd);
}

static long pbGetChangeCount(id self, SEL cmd) {
  pullHostClipboard(self);
  return g_pbGetChangeCount(self, cmd);
}

static id pbValueForType(id self, SEL cmd, id typeStr) {
  pullHostClipboard(self);
  return g_pbValueForType(self, cmd, typeStr);
}

static id pbDataForType(id self, SEL cmd, id typeStr) {
  pullHostClipboard(self);
  return g_pbDataForType(self, cmd, typeStr);
}

static long pbGetNumberOfItems(id self, SEL cmd) {
  pullHostClipboard(self);
  return g_pbGetNumberOfItems(self, cmd);
}

static BOOL pbContainsTypes(id self, SEL cmd, id types) {
  pullHostClipboard(self);
  return g_pbContainsTypes(self, cmd, types);
}

static BOOL pbContainsTypesInSet(id self, SEL cmd, id types, id itemSet) {
  pullHostClipboard(self);
  return g_pbContainsTypesInSet(self, cmd, types, itemSet);
}

static id pbValuesForTypeInSet(id self, SEL cmd, id typeStr, id itemSet) {
  pullHostClipboard(self);
  return g_pbValuesForTypeInSet(self, cmd, typeStr, itemSet);
}

static id pbDataForTypeInSet(id self, SEL cmd, id typeStr, id itemSet) {
  pullHostClipboard(self);
  return g_pbDataForTypeInSet(self, cmd, typeStr, itemSet);
}

static id pbItemCollection(id self, SEL cmd) {
  pullHostClipboard(self);
  return g_pbItemCollection(self, cmd);
}

static id pbPrivItemCollection(id self, SEL cmd) {
  pullHostClipboard(self);
  return g_pbPrivItemCollection(self, cmd);
}

static void pbSetString(id self, SEL cmd, id str) {
  g_pbSetString(self, cmd, str);
  if (!g_clip_applying && isGeneralPasteboard(self)) pushNSString(str);
}

static void pbSetStrings(id self, SEL cmd, id arr) {
  g_pbSetStrings(self, cmd, arr);
  if (!g_clip_applying && isGeneralPasteboard(self) && arr && count(arr) > 0)
    pushNSString(at(arr, 0));
}

static void pbSetURL(id self, SEL cmd, id url) {
  g_pbSetURL(self, cmd, url);
  if (!g_clip_applying && isGeneralPasteboard(self)) pushNSURL(url);
}

static void pbSetURLs(id self, SEL cmd, id arr) {
  g_pbSetURLs(self, cmd, arr);
  if (!g_clip_applying && isGeneralPasteboard(self) && arr && count(arr) > 0)
    pushNSURL(at(arr, 0));
}

static void pbSetValueForType(id self, SEL cmd, id val, id typeStr) {
  g_pbSetValueForType(self, cmd, val, typeStr);
  if (!g_clip_applying && isGeneralPasteboard(self)) pushValueIfText(val, typeStr);
}

static void pbSetDataForType(id self, SEL cmd, id data, id typeStr) {
  g_pbSetDataForType(self, cmd, data, typeStr);
  if (!g_clip_applying && isGeneralPasteboard(self)) pushValueIfText(data, typeStr);
}

static void pbSetItems(id self, SEL cmd, id items) {
  g_pbSetItems(self, cmd, items);
  if (!g_clip_applying && isGeneralPasteboard(self)) pushItemsArray(items);
}

static void pbSetItemsOpts(id self, SEL cmd, id items, id options) {
  g_pbSetItemsOpts(self, cmd, items, options);
  if (!g_clip_applying && isGeneralPasteboard(self)) pushItemsArray(items);
}

static void hookPB(Class cls, const char *selName, IMP replacement, IMP *origOut) {
  Method m = instanceMethod(cls, selector(selName));
  if (!m) return;
  IMP orig = implementation(m);
  if (!orig || orig == replacement) return;
  *origOut = orig;
  setImplementation(m, replacement);
}

static void installClipboardHooks(void) {
  static int installed;
  if (installed) return;
  Class base = getClass("UIPasteboard");
  if (!base) return;
  id gen = M0(id, (id)base, "generalPasteboard");
  Class pb = (gen && getObjectClass) ? getObjectClass(gen) : 0;
  if (!pb) pb = getClass("_UIConcretePasteboard");
  if (!pb) pb = base;
  installed = 1;
  hookPB(pb, "setString:", (IMP)pbSetString, (IMP *)&g_pbSetString);
  hookPB(pb, "setStrings:", (IMP)pbSetStrings, (IMP *)&g_pbSetStrings);
  hookPB(pb, "setURL:", (IMP)pbSetURL, (IMP *)&g_pbSetURL);
  hookPB(pb, "setURLs:", (IMP)pbSetURLs, (IMP *)&g_pbSetURLs);
  hookPB(pb, "setValue:forPasteboardType:", (IMP)pbSetValueForType, (IMP *)&g_pbSetValueForType);
  hookPB(pb, "setData:forPasteboardType:", (IMP)pbSetDataForType, (IMP *)&g_pbSetDataForType);
  hookPB(pb, "setItems:", (IMP)pbSetItems, (IMP *)&g_pbSetItems);
  hookPB(pb, "setItems:options:", (IMP)pbSetItemsOpts, (IMP *)&g_pbSetItemsOpts);

  hookPB(pb, "string", (IMP)pbGetString, (IMP *)&g_pbGetString);
  hookPB(pb, "strings", (IMP)pbGetStrings, (IMP *)&g_pbGetStrings);
  hookPB(pb, "hasStrings", (IMP)pbHasStrings, (IMP *)&g_pbHasStrings);
  hookPB(pb, "URL", (IMP)pbGetURL, (IMP *)&g_pbGetURL);
  hookPB(pb, "URLs", (IMP)pbGetURLs, (IMP *)&g_pbGetURLs);
  hookPB(pb, "hasURLs", (IMP)pbHasURLs, (IMP *)&g_pbHasURLs);
  hookPB(pb, "items", (IMP)pbGetItems, (IMP *)&g_pbGetItems);
  hookPB(pb, "itemProviders", (IMP)pbGetItemProviders, (IMP *)&g_pbGetItemProviders);
  hookPB(pb, "pasteboardTypes", (IMP)pbGetTypes, (IMP *)&g_pbGetTypes);
  hookPB(pb, "changeCount", (IMP)pbGetChangeCount, (IMP *)&g_pbGetChangeCount);
  hookPB(pb, "numberOfItems", (IMP)pbGetNumberOfItems, (IMP *)&g_pbGetNumberOfItems);
  hookPB(pb, "valueForPasteboardType:", (IMP)pbValueForType, (IMP *)&g_pbValueForType);
  hookPB(pb, "dataForPasteboardType:", (IMP)pbDataForType, (IMP *)&g_pbDataForType);
  hookPB(pb, "containsPasteboardTypes:", (IMP)pbContainsTypes, (IMP *)&g_pbContainsTypes);
  hookPB(pb, "containsPasteboardTypes:inItemSet:", (IMP)pbContainsTypesInSet, (IMP *)&g_pbContainsTypesInSet);
  hookPB(pb, "valuesForPasteboardType:inItemSet:", (IMP)pbValuesForTypeInSet, (IMP *)&g_pbValuesForTypeInSet);
  hookPB(pb, "dataForPasteboardType:inItemSet:", (IMP)pbDataForTypeInSet, (IMP *)&g_pbDataForTypeInSet);
  hookPB(pb, "itemCollection", (IMP)pbItemCollection, (IMP *)&g_pbItemCollection);
  hookPB(pb, "_itemCollection", (IMP)pbPrivItemCollection, (IMP *)&g_pbPrivItemCollection);

  if (gen && g_nsStringClass) {
    id center = M0(id, getClass("NSNotificationCenter"), "defaultCenter");
    id changedName = M1(id, (id)g_nsStringClass, "stringWithUTF8String:", const char *,
                        "UIPasteboardChangedNotification");
    if (center && changedName) {
      ((id(*)(id, SEL, id, id, id, id))msgSend)(
          center, selector("addObserverForName:object:queue:usingBlock:"), changedName, gen, 0,
          (id)^(id note) {
            (void)note;
            if (g_clip_applying || !clipEnabled()) return;
            id appCls = getClass("UIApplication");
            id app = appCls ? M0(id, appCls, "sharedApplication") : 0;
            if (!app || M0(long, app, "applicationState") != 0 /*UIApplicationStateActive*/) return;
            Class pbCls = getClass("UIPasteboard");
            id board = pbCls ? M0(id, (id)pbCls, "generalPasteboard") : 0;
            if (!board) return;
            g_clip_applying = 1;
            id text = g_pbGetString ? g_pbGetString(board, selector("string")) : get(board, "string");
            if (!text) {
              id url = g_pbGetURL ? g_pbGetURL(board, selector("URL")) : get(board, "URL");
              text = url ? get(url, "absoluteString") : 0;
            }
            g_clip_applying = 0;
            if (text) pushNSString(text);
          });
    }
  }
}

static void startBackObserver(void *arg) {
  (void)arg;
  if (!getClass("UIApplication") || !getClass("NSNotificationCenter")) return;
  installClipboardHooks();
  observeKeyboard();
  Class windowCls = getClass("UIWindow");
  Method turnMethod = windowCls ? instanceMethod(windowCls, selector("_updateOrientationPreferencesAnimated:")) : 0;
  if (turnMethod) {
    g_updateTurns = (void (*)(id, SEL, BOOL))implementation(turnMethod);
    setImplementation(turnMethod, (IMP)turnsChanged);
  }
  dispatch_after_f(dispatch_time(0, 700 * 1000000L), _dispatch_main_q, 0, sayTurns);
  if (access(kNoBack, IPABOX_F_OK) != 0) {
    int token = 0;
    notify_register_dispatch(kAsk, &token, dispatch_get_global_queue(0, 0), ^(int t) {
      (void)t;
      dispatch_after_f(dispatch_time(0, 0), _dispatch_main_q, (void *)nowMs(), asked);
    });
  }
}

static id (*g_infoValue)(id, SEL, id);

static id infoValue(id self, SEL cmd, id key) {
  id value = g_infoValue(self, cmd, key);
  if (value || !key) return value;
  if (g_nsStringClass && !M1(BOOL, key, "isKindOfClass:", id, (id)g_nsStringClass)) return 0;
  const char *name = M0(const char *, key, "UTF8String");
  if (!name || !same(name, "FLTEnableWideGamut")) return 0;
  Class numCls = getClass("NSNumber");
  return numCls ? M1(id, (id)numCls, "numberWithBool:", BOOL, 0) : 0;
}

__attribute__((constructor)) static void initIpaBoxBack(void) {
  getClass = (id(*)(const char *))dlsym(RTLD_DEFAULT, "objc_getClass");
  getObjectClass = (Class(*)(id))dlsym(RTLD_DEFAULT, "object_getClass");
  selector = (SEL(*)(const char *))dlsym(RTLD_DEFAULT, "sel_registerName");
  msgSend = dlsym(RTLD_DEFAULT, "objc_msgSend");
  instanceMethod = (Method(*)(Class, SEL))dlsym(RTLD_DEFAULT, "class_getInstanceMethod");
  setImplementation = (IMP(*)(Method, IMP))dlsym(RTLD_DEFAULT, "method_setImplementation");
  implementation = (IMP(*)(Method))dlsym(RTLD_DEFAULT, "method_getImplementation");
  if (!getClass || !selector || !msgSend || !instanceMethod || !setImplementation || !implementation)
    return;
  g_nsStringClass = getClass("NSString");
  Class bundle = getClass("NSBundle");
  Method method = bundle ? instanceMethod(bundle, selector("objectForInfoDictionaryKey:")) : 0;
  if (method) {
    g_infoValue = (id(*)(id, SEL, id))implementation(method);
    setImplementation(method, (IMP)infoValue);
  }
  dispatch_after_f(dispatch_time(0, 0), _dispatch_main_q, 0, startBackObserver);
}
