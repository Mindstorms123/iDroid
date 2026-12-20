// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.os.PersistableBundle;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Host JVM test for GuestClipboardSync using minimal Android stubs in
 * tests/host/clipboard-stubs/.
 */
public final class ClipboardSyncTest {
    private static final int LIMIT = 1 << 20;
    private static final String SENSITIVE = "android.content.extra.IS_SENSITIVE";
    private static int failures;

    private static void check(String what, boolean ok) {
        if (ok) {
            System.out.println("ok   " + what);
        } else {
            System.err.println("FAIL " + what);
            failures++;
        }
    }

    private static void deleteRec(Path root) throws IOException {
        if (!Files.exists(root)) return;
        Files.walk(root).sorted(Comparator.reverseOrder()).forEach(p -> {
            try { Files.deleteIfExists(p); } catch (IOException ignored) {}
        });
    }

    private static ClipData clip(String mime, String text, long timestamp, boolean sensitive) {
        ClipDescription d = new ClipDescription(mime);
        d.timestamp = timestamp;
        if (sensitive) {
            PersistableBundle b = new PersistableBundle();
            b.putBoolean(SENSITIVE, true);
            d.setExtras(b);
        }
        return new ClipData(d, new ClipData.Item(text));
    }

    private static String repeat(char ch, int count) {
        char[] buf = new char[count];
        Arrays.fill(buf, ch);
        return new String(buf);
    }

    /** Wait until all tasks already submitted to GuestClipboardSync's single-thread executor finished. */
    private static void flush(File home) throws InterruptedException {
        Activity barrier = new Activity(home);
        barrier.prefs.bools.put(GuestClipboardSync.ENABLED, true);
        barrier.clipboard.focused = false;
        CountDownLatch done = new CountDownLatch(1);
        barrier.clipboard.onGetDesc = done::countDown;
        Device prev = Device.current;
        Device.current = Device.PHONE;
        try {
            GuestClipboardSync.onFocus(barrier);
            if (!done.await(5, TimeUnit.SECONDS)) throw new AssertionError("worker timed out");
        } finally {
            Device.current = prev;
        }
    }

    private static void syncSend(Activity a) throws InterruptedException {
        GuestClipboardSync.onFocus(a);
        flush(a.getHome());
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("clipboard-sync-test-");
        try {
            File home = tmp.resolve("home").toFile();
            File inbox = new InstallJobs(home).inbox;
            if (!inbox.mkdirs()) throw new IOException("mkdirs inbox failed");
            File textFile = new File(inbox, ".clipboard-text");
            File partFile = new File(inbox, ".clipboard-text.part");

            Activity a = new Activity(home);
            a.clipboard.primaryClip = clip("text/plain", "hello", 1L, false);

            // 1) Off by default.
            check("enabled() false by default", !GuestClipboardSync.enabled(a));
            syncSend(a);
            check("default off does not read clipboard",
                    a.clipboard.getDescCalls == 0 && a.clipboard.getClipCalls == 0 && !textFile.exists());

            a.prefs.bools.put(GuestClipboardSync.ENABLED, true);

            // 2) Phone only.
            Device.current = Device.PAD;
            syncSend(a);
            check("non-phone does not read clipboard",
                    a.clipboard.getDescCalls == 0 && a.clipboard.getClipCalls == 0 && !textFile.exists());
            Device.current = Device.PHONE;

            // 3) Without focus (getPrimaryClipDescription returns null).
            Os.reset();
            a.clipboard.focused = false;
            syncSend(a);
            check("unfocused does not call getPrimaryClip or write",
                    a.clipboard.getClipCalls == 0 && Os.writeCalls == 0 && !textFile.exists());
            a.clipboard.focused = true;

            // 4) Non-text MIME ignored.
            Os.reset();
            a.clipboard.primaryClip = clip("image/png", "ignored", 2L, false);
            syncSend(a);
            check("non-text MIME ignored",
                    a.clipboard.getClipCalls == 0 && Os.writeCalls == 0 && !textFile.exists());

            // 5) Sensitive clip is NEVER read (getPrimaryClip not called).
            Os.reset();
            a.clipboard.primaryClip = clip("text/plain", "secret", 3L, true);
            syncSend(a);
            check("sensitive clip never calls getPrimaryClip or writes",
                    a.clipboard.getClipCalls == 0 && Os.writeCalls == 0 && !textFile.exists());

            // 6) iOS not running (ENOENT / ENXIO): clip not read, sent not set, sent later.
            for (int errno : new int[] {OsConstants.ENOENT, OsConstants.ENXIO}) {
                Os.reset();
                Os.openErrno = errno;
                a.clipboard.primaryClip = clip("text/plain", "deferred", 4L, false);
                syncSend(a);
                check("errno " + errno + " does not read clip or write",
                        a.clipboard.getClipCalls == 0 && Os.writeCalls == 0 && !textFile.exists());
            }
            Os.reset();
            a.clipboard.primaryClip = clip("text/plain", "deferred", 4L, false);
            syncSend(a);
            check("deferred clip sent once iOS is running",
                    textFile.isFile() && Os.writeCalls == 1 && Os.closeCalls == 1
                            && (Os.lastOpenFlags & OsConstants.O_NOFOLLOW) != 0
                            && "deferred".equals(new String(Files.readAllBytes(textFile.toPath()), StandardCharsets.UTF_8)));

            // 7) Same timestamp is not re-read.
            int clipsBefore = a.clipboard.getClipCalls;
            Os.reset();
            textFile.delete();
            syncSend(a);
            check("same timestamp is not re-read",
                    a.clipboard.getClipCalls == clipsBefore && Os.writeCalls == 0 && !textFile.exists());

            // 8) .wake not a FIFO: clip not read, nothing written, fd closed.
            Os.reset();
            Os.wakeMode = OsConstants.S_IFREG;
            a.clipboard.primaryClip = clip("text/plain", "not-fifo", 5L, false);
            int clipsBeforeFifo = a.clipboard.getClipCalls;
            syncSend(a);
            check("non-FIFO .wake skips read and closes fd",
                    a.clipboard.getClipCalls == clipsBeforeFifo && Os.writeCalls == 0
                            && Os.closeCalls == 1 && !textFile.exists());

            // 9) Umlauts / Emoji + file is fully in place before 'T' is written.
            Os.reset();
            String unicode = "ÄÖÜäöüß — Grüße! 🎉🚀👨‍👩‍👧‍👦";
            byte[] unicodeBytes = unicode.getBytes(StandardCharsets.UTF_8);
            AtomicBoolean readyBeforeWake = new AtomicBoolean(false);
            Os.onWrite = () -> {
                try {
                    readyBeforeWake.set(textFile.isFile() && !partFile.exists()
                            && Arrays.equals(unicodeBytes, Files.readAllBytes(textFile.toPath())));
                } catch (IOException ignored) {}
            };
            a.clipboard.primaryClip = clip("text/html", unicode, 6L, false);
            syncSend(a);
            check("text/html with umlauts/emoji written completely before 'T'",
                    readyBeforeWake.get() && Os.writeCalls == 1
                            && Arrays.equals(new byte[] {'T'}, Os.lastWakeBytes));

            // 10) Exact 1 MiB succeeds.
            Os.reset();
            String exact = repeat('a', LIMIT);
            a.clipboard.primaryClip = clip("text/plain", exact, 7L, false);
            syncSend(a);
            check("exact 1 MiB text sent",
                    textFile.isFile() && textFile.length() == LIMIT && Os.writeCalls == 1);

            // 11) 1 MiB + 1 byte does NOT write or wake.
            Os.reset();
            textFile.delete();
            a.clipboard.primaryClip = clip("text/plain", exact + "b", 8L, false);
            syncSend(a);
            check("1 MiB + 1 byte not written or woken",
                    !textFile.exists() && Os.writeCalls == 0 && Os.closeCalls == 1);

            // 12) Empty text does NOT write or wake.
            Os.reset();
            a.clipboard.primaryClip = clip("text/plain", "", 9L, false);
            syncSend(a);
            check("empty text not written or woken",
                    !textFile.exists() && Os.writeCalls == 0 && Os.closeCalls == 1);

            // 13) Symlink at .clipboard-text.part must not overwrite outside file; sent not set.
            File outPart = tmp.resolve("outside-part").toFile();
            Files.write(outPart.toPath(), "keep-part".getBytes(StandardCharsets.UTF_8));
            partFile.delete();
            Files.createSymbolicLink(partFile.toPath(), outPart.toPath());
            Os.reset();
            a.clipboard.primaryClip = clip("text/plain", "escape-part", 10L, false);
            syncSend(a);
            check("symlink at .clipboard-text.part does not overwrite outside file",
                    "keep-part".equals(new String(Files.readAllBytes(outPart.toPath()), StandardCharsets.UTF_8))
                            && !textFile.exists() && Os.writeCalls == 0 && Os.closeCalls == 1);
            partFile.delete();
            // Since sent was not updated, the same timestamp 10L succeeds now.
            Os.reset();
            syncSend(a);
            check("after symlink failure, same timestamp is retried and sent",
                    textFile.isFile() && Os.writeCalls == 1
                            && "escape-part".equals(new String(Files.readAllBytes(textFile.toPath()), StandardCharsets.UTF_8)));

            // 14) Symlink at .clipboard-text is replaced safely without overwriting outside file.
            File outText = tmp.resolve("outside-text").toFile();
            Files.write(outText.toPath(), "keep-text".getBytes(StandardCharsets.UTF_8));
            textFile.delete();
            Files.createSymbolicLink(textFile.toPath(), outText.toPath());
            Os.reset();
            a.clipboard.primaryClip = clip("text/plain", "escape-text", 11L, false);
            syncSend(a);
            check("symlink at .clipboard-text does not overwrite outside file",
                    "keep-text".equals(new String(Files.readAllBytes(outText.toPath()), StandardCharsets.UTF_8))
                            && !Files.isSymbolicLink(textFile.toPath())
                            && "escape-text".equals(new String(Files.readAllBytes(textFile.toPath()), StandardCharsets.UTF_8))
                            && Os.writeCalls == 1);

            // 15) Write error on wake: no crash, fd closed, sent not set, retried next focus.
            Os.reset();
            Os.writeError = new ErrnoException("write", OsConstants.EIO);
            a.clipboard.primaryClip = clip("text/plain", "retry-me", 12L, false);
            syncSend(a);
            check("wake write error does not crash and closes fd",
                    Os.writeCalls == 1 && Os.closeCalls == 1);
            Os.reset();
            syncSend(a);
            check("after wake write error, same timestamp is retried",
                    Os.writeCalls == 1 && Os.closeCalls == 1
                            && "retry-me".equals(new String(Files.readAllBytes(textFile.toPath()), StandardCharsets.UTF_8)));

            if (failures > 0) {
                System.err.println(failures + " checks failed");
                System.exit(1);
            }
            System.out.println("ClipboardSyncTest: ok");
        } finally {
            deleteRec(tmp);
        }
        System.exit(0);
    }
}
