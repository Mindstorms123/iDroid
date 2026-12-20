// SPDX-License-Identifier: GPL-3.0-or-later

// Host test of consuming com.apple.sandbox.container tokens (kernel/bsd.cpp calls 5 and 6):
// the first token assigns a process's own container; a second valid token for another app's
// container keeps the original own container, acts only as a sandbox extension, and leaves a
// third container denied.
//   scripts/test-host.sh
#include <unistd.h>

#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>

#include "../../kernel/proc.h"
#include "../../kernel/sandbox.h"
#include "../../kernel/shm.h"
#include "../../kernel/trap.h"

namespace idroid {
uint32_t g_log_mask = 0;
char g_exe_path[1024];
void logf(const char* fmt, ...) {
  va_list ap;
  va_start(ap, fmt);
  vfprintf(stderr, fmt, ap);
  va_end(ap);
  fputc('\n', stderr);
}
[[noreturn]] void fatal(const char* fmt, ...) {
  va_list ap;
  va_start(ap, fmt);
  vfprintf(stderr, fmt, ap);
  va_end(ap);
  fputc('\n', stderr);
  abort();
}
}  // namespace idroid

namespace idroid::trap {
bool entitlement(const char*, const char*, char*, size_t) { return false; }
}  // namespace idroid::trap

using namespace idroid;

static int failures;

static void check(bool ok, const char* what) {
  if (!ok) {
    fprintf(stderr, "FAIL %s\n", what);
    ++failures;
  } else {
    printf("ok   %s\n", what);
  }
}

static bool issue_and_consume_container(int32_t pid, const char* path, int64_t* handle_out) {
  char tok[sandbox::kMaxTokenLen];
  if (sandbox::issue_extension("com.apple.sandbox.container", 0, path, 0, pid, tok, sizeof tok)) {
    return false;
  }
  proc::issue_container(pid, path);
  char cpath[512] = {};
  if (sandbox::consume_extension(tok, strlen(tok) + 1, handle_out, cpath, sizeof cpath)) {
    return false;
  }
  if (cpath[0]) proc::consume_container(cpath);
  return true;
}

int main() {
  static constexpr char kAppA[] = "/private/var/mobile/Containers/Data/Application/UUID-A";
  static constexpr char kAppB[] = "/private/var/mobile/Containers/Data/Application/UUID-B";
  static constexpr char kAppC[] = "/private/var/mobile/Containers/Data/Application/UUID-C";
  static constexpr char kFileA[] =
      "/private/var/mobile/Containers/Data/Application/UUID-A/Documents/a";
  static constexpr char kFileB[] =
      "/private/var/mobile/Containers/Data/Application/UUID-B/Documents/b";
  static constexpr char kFileC[] =
      "/private/var/mobile/Containers/Data/Application/UUID-C/Documents/c";

  shm::init();
  sandbox::init();
  proc::init_first(getpid());
  const int32_t pid = proc::self_pid();
  char got[sandbox::kMaxPathLen] = {};

  check(!proc::has_container(), "process starts without a container");

  // First container token assigns the process's own container.
  int64_t h_a = -1;
  check(issue_and_consume_container(pid, kAppA, &h_a) && h_a > 0,
        "issue and consume first container token (A)");
  check(proc::has_container() && proc::self_container(got, sizeof got) && strcmp(got, kAppA) == 0,
        "first container token sets own container to A");

  // Check access policy as non-root mobile user (UID 501).
  check(proc::assume_identity(501, 501) == 0, "assume mobile identity (UID 501)");
  check(!sandbox::guest_path_denied(kFileA, true), "own container A is allowed");
  check(sandbox::guest_path_denied(kFileB, false), "container B is denied before token");
  check(sandbox::guest_path_denied(kFileC, false), "container C is denied before token");

  // Switch back to root only to issue the second token, matching containermanagerd.
  check(proc::assume_identity(proc::kAuthIdNone, proc::kAuthIdNone) == 0,
        "restore root identity to issue second token");
  int64_t h_b = -1;
  check(issue_and_consume_container(pid, kAppB, &h_b) && h_b > 0,
        "issue and consume second container token (B)");
  check(proc::self_container(got, sizeof got) && strcmp(got, kAppA) == 0,
        "second container token keeps own container as A");

  check(proc::assume_identity(501, 501) == 0, "re-assume mobile identity (UID 501)");
  check(!sandbox::guest_path_denied(kFileA, true), "own container A stays allowed");
  check(!sandbox::guest_path_denied(kFileB, false), "second container B read allowed as extension");
  check(!sandbox::guest_path_denied(kFileB, true), "second container B write allowed as extension");
  check(sandbox::guest_path_denied(kFileC, false), "third container C remains denied (read)");
  check(sandbox::guest_path_denied(kFileC, true), "third container C remains denied (write)");

  check(sandbox::release_extension(h_b) == 0, "release second container extension");
  check(!sandbox::guest_path_denied(kFileA, true), "own container A remains allowed after release");
  check(sandbox::guest_path_denied(kFileB, false), "container B is denied after releasing extension");
  check(sandbox::guest_path_denied(kFileC, false), "third container C stays denied after release");

  if (failures) {
    printf("%d checks failed\n", failures);
    return 1;
  }
  printf("done\n");
  return 0;
}
