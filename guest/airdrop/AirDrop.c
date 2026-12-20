// SPDX-License-Identifier: GPL-3.0-or-later

// AirDrop's button in iOS's share sheet, sent by Android's Quick Share. iOS has no AWDL here, so
// its AirDrop never finds anyone; Android's Quick Share reaches AirDrop devices on phones that
// support it. This library is loaded into the AirDrop window's process only (guest_env,
// kernel/proc.cpp). It lets the window collect what is shared the way it does for a person
// tapped in it, puts that into DIR for the app (GuestAirDrop.java), and closes the window.
//
// C, with no Objective-C syntax or block literals: it then builds for arm64 too, where a
// compiler signs none of the pointers the system expects signed in an arm64e process.
//
// The classes and methods named here are AirDrop.appex's own, in iOS 27.2.1 (24B156); without
// any one of them the window stays as it is (start).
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

static id msg(id o, const char* s) { return SEND(id)(o, S(s)); }
static id str(const char* s) { return SEND(id, const char*)(C("NSString"), S("stringWithUTF8String:"), s); }
static const char* utf8(id s) { return s ? SEND(const char*)(s, S("UTF8String")) : NULL; }
static bool is(id o, const char* cls) { return o && SEND(bool, id)(o, S("isKindOfClass:"), C(cls)); }

// A block that runs f(context, object) for the block's first argument. Never freed: one a share.
struct Block {
  void* isa;
  int32_t flags, reserved;
  void* invoke;
  const void* descriptor;
  void (*f)(void* context, id object);
  void* context;
};
static const struct { unsigned long reserved, size; } kDescriptor = {0, sizeof(struct Block)};
extern void* _NSConcreteGlobalBlock[];

static void invoke(struct Block* b, id object) { b->f(b->context, object); }

static id block(void (*f)(void*, id), void* context) {
  struct Block* b = calloc(1, sizeof *b);
  register void* isa asm("x16") = strip(_NSConcreteGlobalBlock);
  register uint64_t salt asm("x17") = ((uint64_t)b & 0x0000ffffffffffffull) | 0x6ae1ull << 48;
  asm(".arch_extension pauth\n\tpacda %0, %1" : "+r"(isa) : "r"(salt));
  b->isa = isa;
  b->flags = 1 << 28;  // global: never copied, so its address, which signs it, stays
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

// One tap on AirDrop. The process may stay for the next one, so each has its own; never freed,
// since an item may still arrive.
struct Share {
  id nav, browser, label;
  char part[256], done[256];
  int files;    // under gLock until the last item has arrived
  int pending;  // on the main queue, like the rest
  bool collected, sent;
  int tries;
};
static struct Share* gShare;
static pthread_mutex_t gLock = PTHREAD_MUTEX_INITIALIZER;

static void finish(struct Share* s);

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
  FILE* f = fopen(path, "a");
  if (!f) return false;
  bool written = fprintf(f, "%s\n", t) >= 0;
  if (fclose(f)) written = false;
  s->files += written;
  return written;
}

static bool addFile(struct Share* s, id url) {
  char out[1400];
  target(s, out, sizeof out, utf8(msg(url, "lastPathComponent")));
  bool scoped = SEND(bool)(url, S("startAccessingSecurityScopedResource"));
  id to = SEND(id, id)(C("NSURL"), S("fileURLWithPath:"), str(out));
  bool copied = SEND(bool, id, id, void*)(msg(C("NSFileManager"), "defaultManager"), S("copyItemAtURL:toURL:error:"), url, to, NULL);
  if (scoped) msg(url, "stopAccessingSecurityScopedResource");
  s->files += copied;
  return copied;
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

static void asked(void* context) {
  struct Item* it = context;
  if (!it->got) return ask(it);
  --it->share->pending;
  finish(it->share);
}

// On a queue of the provider's. A file it made is gone when this returns.
static void arrived(void* context, id object) {
  struct Item* it = context;
  pthread_mutex_lock(&gLock);
  if (is(object, "NSURL")) it->got = it->way == kFile ? addFile(it->share, object) : addURL(it->share, object);
  else if (object) it->got = addText(it->share, object);
  pthread_mutex_unlock(&gLock);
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
  if (it->way == kFile) {
    SEND(id, id, id)(p, S("loadFileRepresentationForTypeIdentifier:completionHandler:"), it->type, block(arrived, it));
  } else if (it->way < kFile) {
    SEND(id, id, id)(p, S("loadObjectOfClass:completionHandler:"), C(it->way == kURL ? "NSURL" : "NSString"), block(arrived, it));
  } else {  // nothing in it for Android
    it->got = true;
    asked(it);
  }
}

static bool conforms(id type, const char* to) {
  id t = type ? SEND(id, id)(C("UTType"), S("typeWithIdentifier:"), type) : NULL;
  return t && SEND(bool, id)(t, S("conformsToType:"), SEND(id, id)(C("UTType"), S("typeWithIdentifier:"), str(to)));
}

static void gotProvider(id self, SEL _cmd, id provider, id type, id name, id description, id image) {
  struct Share* s = gShare;
  if (!s || s->browser != self || !provider) return;
  struct Item* it = calloc(1, sizeof *it);
  it->share = s;
  it->provider = msg(provider, "retain");
  it->way = kURL - 1;
  id types = msg(provider, "registeredTypeIdentifiers");
  unsigned long n = types ? SEND(unsigned long)(types, S("count")) : 0;
  for (unsigned long i = 0; i < n && !it->type; ++i) {
    id t = SEND(id, unsigned long)(types, S("objectAtIndex:"), i);
    if (strcmp(utf8(t), "public.file-url") && strcmp(utf8(t), "public.url")) it->type = msg(t, "retain");
  }
  // A file first, unless it is a link (a page's comes with more than its address) or plain text.
  const bool media = conforms(it->type, "public.image") || conforms(it->type, "public.audiovisual-content") ||
                     conforms(it->type, "com.adobe.pdf");
  const bool link = types && SEND(bool, id)(types, S("containsObject:"), str("public.url"));
  if (media || (it->type && !link && !conforms(it->type, "public.plain-text"))) it->way = kString;
  ++s->pending;
  ask(it);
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

static void taken(void* share) {
  struct Share* s = share;
  if (access(s->done, F_OK) != 0) {  // the app has it: Quick Share opens over iOS
    msg(s->nav, "airDropViewServiceDidRequestDismissal");
  } else if (++s->tries > 40) {
    say(s, "Quick Share konnte nicht geöffnet werden.", "Quick Share could not be opened.");
  } else {
    dispatch_after_f(dispatch_time(DISPATCH_TIME_NOW, 200 * NSEC_PER_MSEC), dispatch_get_main_queue(), s, fn(taken));
  }
}

static void finish(struct Share* s) {
  if (!s->collected || s->pending || s->sent) return;
  s->sent = true;
  if (!s->files) {
    rmdir(s->part);
    say(s, "Dieser Inhalt lässt sich nicht senden.", "This content cannot be sent.");
  } else if (rename(s->part, s->done) == 0) {
    taken(s);
  } else {
    say(s, "Quick Share konnte nicht geöffnet werden.", "Quick Share could not be opened.");
  }
}

static void collected(void* share) {
  ((struct Share*)share)->collected = true;
  finish(share);
}

static void performActivity(id self, SEL _cmd) {  // every gotProvider of the share is behind it
  struct Share* s = gShare;
  if (s && msg(self, "airDropViewController") == s->browser) dispatch_async_f(dispatch_get_main_queue(), s, fn(collected));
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
  say(s, "Geräte in der Nähe werden gesucht …", "Looking for devices nearby …");
}

static void appeared(id self, SEL _cmd, bool animated) {
  Class super = class_getSuperclass(objc_getClass("AirDrop.AirDropNavigationController"));
  ((void (*)(id, SEL, bool))plain((void*)class_getMethodImplementation(super, _cmd)))(self, _cmd, animated);
  if (gShare && gShare->nav == self) return;
  static int number;
  struct Share* s = gShare = calloc(1, sizeof *s);
  s->nav = msg(self, "retain");
  cover(s);
  mkdir(DIR, 0700);
  long now = (long)time(NULL);
  snprintf(s->part, sizeof s->part, DIR "/.part-%d-%ld-%d", getpid(), now, ++number);
  snprintf(s->done, sizeof s->done, DIR "/send-%d-%ld-%d", getpid(), now, number);
  if (mkdir(s->part, 0700)) return say(s, "Quick Share konnte nicht geöffnet werden.", "Quick Share could not be opened.");
  // The window's own code for collecting the items, in an instance that is not shown.
  s->browser = SEND(id, id, id)(msg(C("AirDropBrowserViewController"), "alloc"), S("initWithNibName:bundle:"), NULL, NULL);
  SEND(void, id)(s->browser, S("setAirDropDelegate:"), self);
  SEND(void, id, id)(s->browser, S("requestingSharedItemsWithOptions:completionHandler:"), NULL, NULL);
}

static const char kAdd[] = "addItemProvider:withDataType:attachmentName:description:previewImage:";  // of every attachment

__attribute__((constructor)) static void start(void) {
  Class nav = objc_getClass("AirDrop.AirDropNavigationController");
  Class browser = objc_getClass("AirDropBrowserViewController"), activity = objc_getClass("AirDropExtensionActivity");
  // Another iOS: leave its AirDrop as it is.
  if (!nav || !browser || !activity || !class_getInstanceMethod(activity, S("performActivity")) ||
      !class_getInstanceMethod(activity, S("airDropViewController")) ||
      !class_getInstanceMethod(browser, S("requestingSharedItemsWithOptions:completionHandler:")) ||
      !class_getInstanceMethod(browser, S(kAdd)) ||
      !class_getInstanceMethod(nav, S("airDropViewServiceDidRequestDismissal"))) return;
  if (!class_addMethod(nav, S("viewDidAppear:"), (IMP)fn(appeared), "v20@0:8B16")) return;
  class_replaceMethod(browser, S(kAdd), (IMP)fn(gotProvider), "v56@0:8@16@24@32@40@48");
  class_replaceMethod(activity, S("performActivity"), (IMP)fn(performActivity), "v16@0:8");
}
