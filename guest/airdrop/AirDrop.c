// SPDX-License-Identifier: GPL-3.0-or-later

// AirDrop's button in iOS's share sheet, sent by Android's Quick Share. iOS has no AWDL here, so
// its AirDrop never finds anyone; Android's Quick Share reaches AirDrop devices on phones that
// support it. This library is loaded into the AirDrop window's process only (guest_env,
// kernel/proc.cpp). It lets the window collect what is shared the way it does for a person
// tapped in it, puts that into DIR for the app (GuestAirDrop.java), and closes the window once
// the app says that Quick Share opened.
//
// C, with no Objective-C syntax or block literals: it then builds for arm64 too, where a
// compiler signs none of the pointers the system expects signed in an arm64e process.
//
// The classes and methods named here are AirDrop.appex's own, in iOS 27.2.1 (24B156); without
// any one of them, or with another signature, the window stays as it is (start).
#include <dispatch/dispatch.h>
#include <errno.h>
#include <objc/message.h>
#include <objc/runtime.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#define DIR "/private/var/mobile/Library/Caches/dev.idroid.airdrop"

typedef struct { double x, y, w, h; } Rect;

#define SEND(type, ...) ((type(*)(id, SEL, ##__VA_ARGS__))objc_msgSend)
#define S(name) sel_registerName(name)
#define C(name) ((id)objc_getClass(name))

static void* strip(void* p) {
  register void* x asm("x16") = p;
  asm(".arch_extension pauth\n\txpaci %0" : "+r"(x));
  return x;
}
// A compiler for arm64e signs functions' addresses itself. One for arm64 does not, and the
// system's code in this process takes only signed ones.
#if __has_feature(ptrauth_calls)
static void* fn(void* p) { return p; }
static void* plain(void* p) { return p; }
#else
static void* fn(void* p) {
  register void* x asm("x16") = p;
  asm(".arch_extension pauth\n\tpaciza %0" : "+r"(x));
  return x;
}
static void* plain(void* p) { return strip(p); }
#endif

static void release(id o) { if (o) SEND(void)(o, S("release")); }
static id msg(id o, const char* s) { return SEND(id)(o, S(s)); }
static id str(const char* s) { return SEND(id, const char*)(C("NSString"), S("stringWithUTF8String:"), s); }
static const char* utf8(id s) { return s ? SEND(const char*)(s, S("UTF8String")) : NULL; }
static bool is(id o, const char* cls) { return o && SEND(bool, id)(o, S("isKindOfClass:"), C(cls)); }

// A block on the heap that runs f(context, object) for the block's first argument. The caller
// has the one reference to it, for _Block_release.
struct Block {
  void* isa;
  int32_t flags, reserved;
  void* invoke;
  const void* descriptor;
  void (*f)(void* context, id object);
  void* context;
};
static const struct { unsigned long reserved, size; } kDescriptor = {0, sizeof(struct Block)};
extern void* _NSConcreteMallocBlock[];
extern void _Block_release(const void* block);

static void invoke(struct Block* b, id object) { b->f(b->context, object); }

static id block(void (*f)(void*, id), void* context) {
  struct Block* b = calloc(1, sizeof *b);
  register void* isa asm("x16") = strip(_NSConcreteMallocBlock);
  register uint64_t salt asm("x17") = ((uint64_t)b & 0x0000ffffffffffffull) | 0x6ae1ull << 48;
  asm(".arch_extension pauth\n\tpacda %0, %1" : "+r"(isa) : "r"(salt));
  b->isa = isa;
  b->flags = 1 << 24 | 2;  // on the heap, one reference: a copy is another reference, so its address, which signs it, stays
  register void* code asm("x16") = strip((void*)invoke);
  register void** at asm("x17") = &b->invoke;
  asm(".arch_extension pauth\n\tpacia %0, %1" : "+r"(code) : "r"(at));
  b->invoke = code;
  b->descriptor = &kDescriptor;
  b->f = f;
  b->context = context;
  return (id)b;
}

// ---- What is shared, into a directory that is renamed into place when complete ---------------

// One tap on AirDrop. The process may stay for the next one, so each has its own. The window's
// own (gShare), every item not yet done and the wait for the app's answer hold it.
struct Share {
  id nav, browser, label;
  char part[256], done[256];
  pthread_mutex_t staging;  // one item at a time into part; never taken on the main queue
  int files;                // under staging until the last item has arrived
  _Atomic bool cancelled;   // the next tap came
  int refs, pending;  // on the main queue, like the rest
  bool failed;        // an item gave nothing
  bool collected, sent;
  int tries;
};
static struct Share* gShare;

static void finish(struct Share* s);

static void drop(struct Share* s) {
  if (--s->refs) return;
  release(s->label);
  release(s->browser);
  release(s->nav);
  pthread_mutex_destroy(&s->staging);
  free(s);
}

static void discard(const char* path) {
  SEND(bool, id, void*)(msg(C("NSFileManager"), "defaultManager"), S("removeItemAtPath:error:"), str(path), NULL);
}

static void target(struct Share* s, char* out, size_t cap, const char* name) {
  const char* slash = name ? strrchr(name, '/') : NULL;
  if (slash) name = slash + 1;
  if (!name || !*name || *name == '.') name = "AirDrop";
  snprintf(out, cap, "%s/%s", s->part, name);
  for (int i = 2; access(out, F_OK) == 0 && i < 1000; ++i) {
    const char* dot = strrchr(name, '.');
    int stem = dot ? (int)(dot - name) : (int)strlen(name);
    snprintf(out, cap, "%s/%.*s %d%s", s->part, stem, name, i, dot ? dot : "");
  }
}

static bool addText(struct Share* s, id text) {
  const char* t = is(text, "NSString") ? utf8(text) : NULL;
  if (!t || !*t) return false;
  char path[300];
  snprintf(path, sizeof path, "%s/.text", s->part);
  struct stat before;
  const off_t size = lstat(path, &before) == 0 ? before.st_size : 0;
  FILE* f = fopen(path, "a");
  if (!f) return false;
  bool written = fprintf(f, "%s%s", size ? "\n" : "", t) >= 0;  // nothing added to a single text
  if (fclose(f)) written = false;
  if (!written) truncate(path, size);
  s->files += written;
  return written;
}

static bool addFile(struct Share* s, id url) {
  char out[1400];
  target(s, out, sizeof out, utf8(msg(url, "lastPathComponent")));
  if (access(out, F_OK) == 0) return false;  // no name left for it
  bool scoped = SEND(bool)(url, S("startAccessingSecurityScopedResource"));
  id to = SEND(id, id)(C("NSURL"), S("fileURLWithPath:"), str(out));
  bool copied = SEND(bool, id, id, void*)(msg(C("NSFileManager"), "defaultManager"), S("copyItemAtURL:toURL:error:"), url, to, NULL);
  if (scoped) SEND(void)(url, S("stopAccessingSecurityScopedResource"));
  struct stat st;
  if (!copied || lstat(out, &st) || !S_ISREG(st.st_mode)) {  // Android sends files, not a directory or a link
    discard(out);
    return false;
  }
  ++s->files;
  return true;
}

static bool addURL(struct Share* s, id url) {
  return SEND(bool)(url, S("isFileURL")) ? addFile(s, url) : addText(s, msg(url, "absoluteString"));
}

// An attachment, asked for in one way after another until one gives something: as an address (a
// file's or a link), as text where it has no other form, and as a file of its first type.
struct Item {
  struct Share* share;
  id provider, type;  // type: of the file
  int way;
  bool got;
};
enum { kURL, kString, kFile, kNone };

static void ask(void* item);

static void done(struct Item* it) {
  struct Share* s = it->share;
  if (!it->got) s->failed = true;
  --s->pending;
  release(it->provider);
  release(it->type);
  free(it);
  finish(s);
  drop(s);
}

static void asked(void* context) {
  struct Item* it = context;
  if (it->got || it->share->cancelled) done(it);
  else ask(it);
}

// On a queue of the provider's. A file it made is gone when this returns.
static void arrived(void* context, id object) {
  struct Item* it = context;
  pthread_mutex_lock(&it->share->staging);
  if (it->share->cancelled) object = NULL;
  if (is(object, "NSURL")) it->got = it->way == kFile ? addFile(it->share, object) : addURL(it->share, object);
  else if (object) it->got = addText(it->share, object);
  pthread_mutex_unlock(&it->share->staging);
  dispatch_async_f(dispatch_get_main_queue(), it, fn(asked));
}

static bool loads(id provider, const char* cls) {
  return SEND(bool, id)(provider, S("canLoadObjectOfClass:"), C(cls));
}

static void ask(void* context) {
  struct Item* it = context;
  id p = it->provider;
  for (++it->way; it->way < kNone; ++it->way) {
    if (it->way == kFile ? it->type != NULL : loads(p, it->way == kURL ? "NSURL" : "NSString")) break;
  }
  if (it->way >= kNone) return done(it);  // nothing in it for Android
  id b = block(arrived, it);
  if (it->way == kFile) {
    SEND(id, id, id)(p, S("loadFileRepresentationForTypeIdentifier:completionHandler:"), it->type, b);
  } else {
    SEND(id, id, id)(p, S("loadObjectOfClass:completionHandler:"), C(it->way == kURL ? "NSURL" : "NSString"), b);
  }
  _Block_release(b);
}

static bool conforms(id type, const char* to) {
  id t = type ? SEND(id, id)(C("UTType"), S("typeWithIdentifier:"), type) : NULL;
  return t && SEND(bool, id)(t, S("conformsToType:"), SEND(id, id)(C("UTType"), S("typeWithIdentifier:"), str(to)));
}

static bool gotProvider(id self, SEL _cmd, id provider, id type, id name, id description, id image) {
  struct Share* s = gShare;
  if (!s || s->browser != self || !provider) return false;
  struct Item* it = calloc(1, sizeof *it);
  it->share = s;
  ++s->refs;
  it->provider = msg(provider, "retain");
  it->way = kURL - 1;
  id types = msg(provider, "registeredTypeIdentifiers");
  unsigned long n = types ? SEND(unsigned long)(types, S("count")) : 0;
  for (unsigned long i = 0; i < n && !it->type; ++i) {
    id t = SEND(id, unsigned long)(types, S("objectAtIndex:"), i);
    const char* u = utf8(t);
    if (u && strcmp(u, "public.file-url") && strcmp(u, "public.url")) it->type = msg(t, "retain");
  }
  // A file first, unless it is a link (a page's comes with more than its address) or plain text.
  const bool media = conforms(it->type, "public.image") || conforms(it->type, "public.audiovisual-content") ||
                     conforms(it->type, "com.adobe.pdf");
  const bool link = types && SEND(bool, id)(types, S("containsObject:"), str("public.url"));
  if (media || (it->type && !link && !conforms(it->type, "public.plain-text"))) it->way = kString;
  ++s->pending;
  ask(it);
  return true;
}

// ---- The window ------------------------------------------------------------------------------

static bool german(void) {
  id languages = msg(C("NSLocale"), "preferredLanguages");
  const char* l = languages ? utf8(msg(languages, "firstObject")) : NULL;
  return l && strncmp(l, "de", 2) == 0;
}

static void say(struct Share* s, const char* de, const char* en) {
  if (s->label) SEND(void, id)(s->label, S("setText:"), str(german() ? de : en));
}

static void sayNotOpened(struct Share* s) {
  say(s, "Quick Share konnte nicht geöffnet werden.", "Quick Share could not be opened.");
}

// The app's answer to a share: an empty file beside it, taken away here.
static bool answered(struct Share* s, const char* how) {
  char path[300];
  snprintf(path, sizeof path, "%s.%s", s->done, how);
  return unlink(path) == 0;
}

static void await(void* share) {
  struct Share* s = share;
  if (answered(s, "opened")) {  // over iOS
    if (!s->cancelled) SEND(void)(s->nav, S("airDropViewServiceDidRequestDismissal"));
  } else if (!answered(s, "failed") && !s->cancelled && ++s->tries <= (access(s->done, F_OK) == 0 ? 40 : 150)) {
    // Longer once the app has taken it: Quick Share may be slow to start.
    return dispatch_after_f(dispatch_time(DISPATCH_TIME_NOW, 200 * NSEC_PER_MSEC), dispatch_get_main_queue(), s, fn(await));
  } else {
    // Taken back first if the app did not take it: it must not open later.
    if (rename(s->done, s->part) == 0) discard(s->part);
    sayNotOpened(s);
  }
  drop(s);
}

static void finish(struct Share* s) {
  if (s->pending || s->sent || !(s->collected || s->cancelled)) return;
  s->sent = true;
  if (s->cancelled || !msg(msg(s->nav, "view"), "window")) {  // closed meanwhile
    discard(s->part);
  } else if (!s->files) {
    discard(s->part);
    say(s, "Dieser Inhalt lässt sich nicht senden.", "This content cannot be sent.");
  } else if (s->failed) {  // all of it or nothing
    discard(s->part);
    say(s, "Ein Teil davon lässt sich nicht senden. Es wurde nichts gesendet.", "Part of this cannot be sent. Nothing was sent.");
  } else if (rename(s->part, s->done) == 0) {
    ++s->refs;
    await(s);
  } else {
    discard(s->part);
    sayNotOpened(s);
  }
}

static void collected(void* browser) {
  struct Share* s = gShare;
  if (s && s->browser == browser) {
    s->collected = true;
    finish(s);
  }
  release(browser);
}

static void performActivity(id self, SEL _cmd) {  // every gotProvider of the share is behind it
  id browser = msg(self, "airDropViewController");
  if (browser) dispatch_async_f(dispatch_get_main_queue(), msg(browser, "retain"), fn(collected));
}

static void cover(struct Share* s) {
  id nav = s->nav, view = msg(nav, "view");
  Rect bounds = SEND(Rect)(view, S("bounds"));
  id bar = msg(nav, "navigationBar");
  Rect top = SEND(Rect)(bar, S("frame"));
  double y = top.y + top.h;
  Rect body = {0, y, bounds.w, bounds.h - y};
  id box = SEND(id, Rect)(msg(C("UIView"), "alloc"), S("initWithFrame:"), body);
  SEND(void, unsigned long)(box, S("setAutoresizingMask:"), 2 | 16);
  SEND(void, id)(box, S("setBackgroundColor:"), msg(C("UIColor"), "systemBackgroundColor"));
  Rect wheel = {body.w / 2 - 20, body.h / 2 - 60, 40, 40};
  id spinner = SEND(id, long)(msg(C("UIActivityIndicatorView"), "alloc"), S("initWithActivityIndicatorStyle:"), 101);
  SEND(void, Rect)(spinner, S("setFrame:"), wheel);
  SEND(void, unsigned long)(spinner, S("setAutoresizingMask:"), 1 | 4 | 8 | 32);
  msg(spinner, "startAnimating");
  SEND(void, id)(box, S("addSubview:"), spinner);
  Rect line = {24, body.h / 2 - 8, body.w - 48, 60};
  s->label = SEND(id, Rect)(msg(C("UILabel"), "alloc"), S("initWithFrame:"), line);
  SEND(void, unsigned long)(s->label, S("setAutoresizingMask:"), 2 | 8 | 32);
  SEND(void, long)(s->label, S("setNumberOfLines:"), 0);
  SEND(void, long)(s->label, S("setTextAlignment:"), 1);
  SEND(void, id)(s->label, S("setTextColor:"), msg(C("UIColor"), "secondaryLabelColor"));
  SEND(void, id)(box, S("addSubview:"), s->label);
  SEND(void, id)(view, S("addSubview:"), box);
  release(spinner);
  release(box);
  say(s, "Geräte in der Nähe werden gesucht …", "Looking for devices nearby …");
}

static void appeared(id self, SEL _cmd, bool animated) {
  Class super = class_getSuperclass(objc_getClass("AirDrop.AirDropNavigationController"));
  ((void (*)(id, SEL, bool))plain((void*)class_getMethodImplementation(super, _cmd)))(self, _cmd, animated);
  struct Share* last = gShare;
  if (last && last->nav == self) return;
  static int number;
  struct Share* s = gShare = calloc(1, sizeof *s);
  if (last) {
    last->cancelled = true;  // a copy under way ends by itself, behind this
    finish(last);
    drop(last);
  }
  s->refs = 1;
  pthread_mutex_init(&s->staging, NULL);
  s->nav = msg(self, "retain");
  cover(s);
  mkdir(DIR, 0700);
  long now = (long)time(NULL);
  snprintf(s->part, sizeof s->part, DIR "/.part-%d-%ld-%d", getpid(), now, ++number);
  snprintf(s->done, sizeof s->done, DIR "/send-%d-%ld-%d", getpid(), now, number);
  if (mkdir(s->part, 0700)) return sayNotOpened(s);
  // The window's own code for collecting the items, in an instance that is not shown.
  s->browser = SEND(id, id, id)(msg(C("AirDropBrowserViewController"), "alloc"), S("initWithNibName:bundle:"), NULL, NULL);
  SEND(void, id)(s->browser, S("setAirDropDelegate:"), self);
  SEND(void, id, id)(s->browser, S("requestingSharedItemsWithOptions:completionHandler:"), NULL, NULL);
}

static const char kAdd[] = "addItemProvider:withDataType:attachmentName:description:previewImage:";  // of every attachment

static bool has(Class c, const char* name, const char* types) {
  Method m = c ? class_getInstanceMethod(c, S(name)) : NULL;
  const char* t = m ? method_getTypeEncoding(m) : NULL;
  return t && strcmp(t, types) == 0;
}

__attribute__((constructor)) static void start(void) {
  Class nav = objc_getClass("AirDrop.AirDropNavigationController");
  Class browser = objc_getClass("AirDropBrowserViewController"), activity = objc_getClass("AirDropExtensionActivity");
  // Another iOS: leave its AirDrop as it is.
  if (!has(activity, "performActivity", "v16@0:8") || !has(activity, "airDropViewController", "@16@0:8") ||
      !has(browser, "initWithNibName:bundle:", "@32@0:8@16@24") || !has(browser, "setAirDropDelegate:", "v24@0:8@16") ||
      !has(browser, "requestingSharedItemsWithOptions:completionHandler:", "v32@0:8@16@?24") ||
      !has(browser, kAdd, "B56@0:8@16@24@32@40@48") ||
      !has(nav, "airDropViewServiceDidRequestDismissal", "v16@0:8")) return;
  if (!class_addMethod(nav, S("viewDidAppear:"), (IMP)fn(appeared), "v20@0:8B16")) return;
  class_replaceMethod(browser, S(kAdd), (IMP)fn(gotProvider), "B56@0:8@16@24@32@40@48");
  class_replaceMethod(activity, S("performActivity"), (IMP)fn(performActivity), "v16@0:8");
}
