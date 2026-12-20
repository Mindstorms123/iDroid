// SPDX-License-Identifier: GPL-3.0-or-later

// One clipboard with Android: what is copied in iOS goes to Android, and the other way, with
// nothing to tap. The app's side is GuestClipboardSync.java.
//
// Both directions are a file in DIR, written beside its place and renamed into it by its
// writer, and removed by its reader. Android watches the directory; iOS is woken through the
// FIFO "wake", which the app writes a byte to. The format is the same in both directions:
// "IDC1", a flags byte (1: sensitive), then for every representation its item's number, the
// length of its type (a UTI), the length of its data (big-endian 32-bit), the type, the data.
//
// The file "on" is there while the switch in the app's settings is. Without it nothing is read
// from iOS's clipboard or written to it, and what is copied then is not sent later either.
//
// Nothing of the clipboard's content is logged.
#import <UIKit/UIKit.h>

#include <errno.h>
#include <fcntl.h>
#include <notify.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#define DIR "/private/var/mobile/Library/Caches/dev.idroid.clipboard"
#define MAX_BYTES (32u << 20)

static NSInteger gSeen;  // the change count that is dealt with: Android's own, or sent already
static NSString* const kConcealed = @"org.nspasteboard.ConcealedType";

static void put32(NSMutableData* d, uint32_t v) {
  uint8_t b[4] = {v >> 24, v >> 16, v >> 8, v};
  [d appendBytes:b length:4];
}

static uint32_t get32(const uint8_t* p) {
  return (uint32_t)p[0] << 24 | (uint32_t)p[1] << 16 | (uint32_t)p[2] << 8 | p[3];
}

static void add(NSMutableData* out, uint32_t item, NSString* type, NSData* data) {
  NSData* name = [type dataUsingEncoding:NSUTF8StringEncoding];
  if (!data.length || data.length > MAX_BYTES || out.length + 12 + name.length + data.length > MAX_BYTES) return;
  put32(out, item);
  put32(out, (uint32_t)name.length);
  put32(out, (uint32_t)data.length);
  [out appendData:name];
  [out appendData:data];
}

static NSData* dataOf(id value) {
  if ([value isKindOfClass:[NSData class]]) return value;
  if ([value isKindOfClass:[NSString class]]) return [value dataUsingEncoding:NSUTF8StringEncoding];
  if ([value isKindOfClass:[NSURL class]]) return [[value absoluteString] dataUsingEncoding:NSUTF8StringEncoding];
  return nil;
}

static BOOL on(void) { return access(DIR "/on", F_OK) == 0; }

static void toAndroid(void) {
  UIPasteboard* board = [UIPasteboard generalPasteboard];
  NSInteger count = board.changeCount;
  if (count == gSeen) return;
  gSeen = count;
  if (!on()) return;
  NSArray* kinds = @[ @"public.png", @"public.jpeg", @"public.heic", @"com.compuserve.gif", @"org.webmproject.webp",
                      @"com.adobe.pdf" ];
  NSMutableData* out = [NSMutableData dataWithBytes:"IDC1\0" length:5];
  NSInteger n = MIN(board.numberOfItems, 32);
  for (NSInteger i = 0; i < n; ++i) {
    NSIndexSet* one = [NSIndexSet indexSetWithIndex:(NSUInteger)i];
    NSArray* types = [board pasteboardTypesForItemSet:one].firstObject;
    if ([types containsObject:kConcealed]) ((uint8_t*)out.mutableBytes)[4] |= 1;
    for (NSString* type in @[ @"public.utf8-plain-text", @"public.text", @"public.html", @"public.url" ]) {
      BOOL has = [types containsObject:type];
      if ([type isEqualToString:@"public.text"])
        has = ![types containsObject:@"public.utf8-plain-text"] &&
              ([types containsObject:type] || [types containsObject:@"public.plain-text"] ||
               [types containsObject:@"public.utf16-plain-text"] || [types containsObject:@"public.rtf"] ||
               [types containsObject:@"com.apple.flat-rtfd"]);
      if (!has) continue;
      if ([type isEqualToString:@"public.text"]) {  // only another encoding or rich text: UIKit converts it
        NSArray* all = board.strings;
        if (i < (NSInteger)all.count) add(out, (uint32_t)i, @"public.utf8-plain-text", dataOf(all[i]));
      } else {
        id v = [board valuesForPasteboardType:type inItemSet:one].firstObject;
        add(out, (uint32_t)i, type, dataOf(v) ?: [board dataForPasteboardType:type inItemSet:one].firstObject);
      }
    }
    BOOL binary = NO;
    for (NSString* type in kinds) {
      if (binary || ![types containsObject:type]) continue;
      NSData* data = [board dataForPasteboardType:type inItemSet:one].firstObject;
      if (!data.length) continue;
      add(out, (uint32_t)i, type, data);
      binary = YES;
    }
    if (!binary && [types containsObject:@"com.apple.uikit.image"]) {
      NSArray* images = board.images;
      if (i < (NSInteger)images.count) add(out, (uint32_t)i, @"public.png", UIImagePNGRepresentation(images[i]));
    }
  }
  if (out.length == 5) return;  // cleared, or of a kind Android has no use for
  if (board.changeCount != count) return;  // copied again meanwhile: its notification follows
  int fd = open(DIR "/.to-android", O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC | O_NOFOLLOW, 0600);
  if (fd < 0) return;
  const uint8_t* p = out.bytes;
  size_t left = out.length;
  while (left) {
    ssize_t w = write(fd, p, left);
    if (w < 0 && errno == EINTR) continue;
    if (w <= 0) break;
    p += w;
    left -= (size_t)w;
  }
  close(fd);
  if (left || !on() || rename(DIR "/.to-android", DIR "/to-android")) unlink(DIR "/.to-android");
  else NSLog(@"idroid-clipboard: to Android, %lu bytes", (unsigned long)out.length);
}

// What is in the file at path: a plain file of at most max bytes, or nil.
static NSData* contents(const char* path, size_t max) {
  int fd = open(path, O_RDONLY | O_NONBLOCK | O_CLOEXEC | O_NOFOLLOW);
  if (fd < 0) return nil;
  struct stat st;
  NSMutableData* data = nil;
  if (fstat(fd, &st) == 0 && S_ISREG(st.st_mode) && st.st_size >= 0 && (uint64_t)st.st_size <= max)
    data = [NSMutableData dataWithLength:(NSUInteger)st.st_size];
  for (size_t at = 0; data && at < data.length;) {
    ssize_t n = read(fd, (uint8_t*)data.mutableBytes + at, data.length - at);
    if (n < 0 && errno == EINTR) continue;
    if (n <= 0) data = nil;
    else at += (size_t)n;
  }
  close(fd);
  return data;
}

static void fromAndroid(void) {
  if (!on()) return;
  // Taken away first: what Android writes while this is read is a file of its own.
  if (rename(DIR "/to-ios", DIR "/.from-android")) return;
  NSData* in = contents(DIR "/.from-android", MAX_BYTES + 4096);
  unlink(DIR "/.from-android");
  const uint8_t* p = in.bytes;
  size_t len = in.length;
  if (len < 5 || memcmp(p, "IDC1", 4)) return;
  NSMutableArray* items = [NSMutableArray array];
  for (size_t at = 5; at < len;) {
    if (len - at < 12) return;
    uint32_t item = get32(p + at), name = get32(p + at + 4), size = get32(p + at + 8);
    at += 12;
    if (item > items.count || item >= 32 || name > len - at || size > len - at - name) return;
    NSString* type = [[NSString alloc] initWithBytes:p + at length:name encoding:NSUTF8StringEncoding];
    if (!type.length) return;
    NSData* data = [NSData dataWithBytes:p + at + name length:size];
    if (item == items.count) [items addObject:[NSMutableDictionary dictionary]];
    id value = data;
    if ([type isEqualToString:@"public.utf8-plain-text"])
      value = [[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding];
    else if ([type isEqualToString:@"public.url"]) {
      NSString* url = [[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding];
      value = url.length ? [NSURL URLWithString:url] : nil;
    }
    if (value) items[item][type] = value;
    at += name + size;
  }
  if (!items.count) return;
  if (p[4] & 1) items[0][kConcealed] = [NSData data];
  UIPasteboard* board = [UIPasteboard generalPasteboard];
  NSInteger before = board.changeCount;
  board.items = items;
  gSeen = board.changeCount;
  NSLog(@"idroid-clipboard: from Android, %lu bytes: %@", (unsigned long)len, gSeen != before ? @"set" : @"refused");
}

int main(void) {
  @autoreleasepool {
    mkdir("/private/var/mobile/Library/Caches", 0755);
    if (mkdir(DIR, 0700) && (errno != EEXIST || chmod(DIR, 0700))) return 1;  // the app may have made it
    unlink(DIR "/to-android");
    if (mkfifo(DIR "/wake", 0600) && errno != EEXIST) return 1;
    // Read and write: the FIFO then never reads as ended when the app closes its side.
    int wake = open(DIR "/wake", O_RDWR | O_CLOEXEC | O_NOFOLLOW);
    struct stat st;
    if (wake < 0 || fstat(wake, &st) || !S_ISFIFO(st.st_mode)) return 1;

    // What iOS's clipboard held before is not news to Android.
    gSeen = [UIPasteboard generalPasteboard].changeCount;

    // All on the main queue, with the main thread in its run loop: UIKit learns of a change made
    // by another process there, and answers with the old change count until it has.
    dispatch_queue_t q = dispatch_get_main_queue();
    void (^look)(void) = ^{
      @autoreleasepool {
        @try { toAndroid(); } @catch (NSException* e) { NSLog(@"idroid-clipboard: %@", e.name); }
      }
    };
    // Again a little later: the count may still be the old one when the notification comes.
    void (^changed)(int) = ^(int t) {
      look();
      dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 300 * NSEC_PER_MSEC), q, look);
    };
    // The same change may come under both names; the change count tells them apart.
    int token;
    notify_register_dispatch("com.apple.pasteboard.notify.changed", &token, q, changed);
    notify_register_dispatch("com.apple.pasteboard.changed", &token, q, changed);

    dispatch_queue_t reader = dispatch_queue_create("dev.idroid.clipboard.wake", NULL);
    dispatch_async(reader, ^{
      for (;;) {
        dispatch_async(q, ^{  // and once at the start: Android may have written before this ran
          @autoreleasepool {
            @try { fromAndroid(); } @catch (NSException* e) { NSLog(@"idroid-clipboard: %@", e.name); }
          }
        });
        char b[64];
        ssize_t n;
        do n = read(wake, b, sizeof b);
        while (n < 0 && errno == EINTR);
        if (n <= 0) _exit(1);  // launchd starts it again
      }
    });
    CFRunLoopRun();
  }
  return 1;
}
