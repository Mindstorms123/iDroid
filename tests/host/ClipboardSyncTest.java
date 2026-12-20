// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.Context;
import android.os.FileObserver;
import android.os.PersistableBundle;
import android.system.Os;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Comparator;

/**
 * Host JVM test for GuestClipboardSync using minimal Android stubs in
 * tests/host/clipboard-stubs/.
 */
public final class ClipboardSyncTest {
    private static final String FROM_IOS = "dev.idroid.panel.from-ios";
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

    private static ClipData textClip(String text, long timestamp, boolean sensitive) {
        ClipDescription d = new ClipDescription("android", new String[] {ClipDescription.MIMETYPE_TEXT_PLAIN});
        d.timestamp = timestamp;
        if (sensitive) {
            PersistableBundle b = new PersistableBundle();
            b.putBoolean(SENSITIVE, true);
            d.setExtras(b);
        }
        return new ClipData(d, new ClipData.Item(text));
    }

    private static void writeWire(File target, boolean sensitive, String text) throws IOException {
        byte[] bytes = new ClipWire(sensitive,
                Collections.singletonList(new ClipWire.Part(0, ClipWire.TEXT, text))).encode();
        Files.write(target.toPath(), bytes);
    }

    private static File replaceDir(File dir, File backup) throws IOException {
        if (!dir.renameTo(backup)) throw new IOException("rename dir failed: " + dir);
        if (!dir.mkdirs()) throw new IOException("recreate dir failed: " + dir);
        return dir;
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("clipboard-sync-test-");
        try {
            File cache = tmp.resolve("cache").toFile();
            Context ctx = new Context(cache);
            File dir = new File(cache, "root/private/var/mobile/Library/Caches/dev.idroid.clipboard");
            File onFile = new File(dir, "on");
            File toIos = new File(dir, "to-ios");
            File dotToIos = new File(dir, ".to-ios");
            File toAndroid = new File(dir, "to-android");
            File taken = new File(dir, ".from-ios");

            // 1) Off by default, non-phone, or no firmware -> nothing created or listened to.
            check("enabled() false by default", !GuestClipboardSync.enabled(ctx));
            GuestClipboardSync.apply(ctx);
            GuestClipboardSync.onFocus();
            check("default off creates no observer and no dir",
                    FileObserver.CREATED.isEmpty() && !dir.exists() && ctx.clipboard.addListenerCalls == 0);

            ctx.prefs.bools.put(GuestClipboardSync.ENABLED, true);
            Device.current = Device.PAD;
            GuestClipboardSync.apply(ctx);
            check("non-phone stays off", FileObserver.CREATED.isEmpty() && !dir.exists());
            Device.current = Device.PHONE;

            Kernel.hasFirmware = false;
            GuestClipboardSync.apply(ctx);
            check("missing firmware stays off", FileObserver.CREATED.isEmpty() && !dir.exists());
            Kernel.hasFirmware = true;

            // 2) Turn ON -> creates on, one observer, one listener.
            GuestClipboardSync.apply(ctx);
            check("on creates directory and 'on' file", dir.isDirectory() && onFile.isFile());
            check("on creates one observer with MOVED_TO|DELETE_SELF|MOVE_SELF",
                    FileObserver.CREATED.size() == 1
                            && FileObserver.CREATED.get(0).watching
                            && (FileObserver.CREATED.get(0).mask & FileObserver.MOVED_TO) != 0
                            && (FileObserver.CREATED.get(0).mask & FileObserver.DELETE_SELF) != 0
                            && (FileObserver.CREATED.get(0).mask & FileObserver.MOVE_SELF) != 0);
            FileObserver o1 = FileObserver.CREATED.get(0);
            check("clipboard listener registered once on start",
                    ctx.clipboard.addListenerCalls == 1 && ctx.clipboard.listeners.size() == 1);

            // Repeated apply() without dir change keeps same observer and same single listener.
            GuestClipboardSync.apply(ctx);
            check("repeated apply keeps single observer and listener",
                    FileObserver.CREATED.size() == 1 && o1.watching && o1.stops == 0
                            && ctx.clipboard.addListenerCalls == 1);

            // 3) Android -> iOS text, wake FIFO, unchanged timestamp not re-read.
            Os.wakeExists = true;
            Os.writeCalls = 0;
            ctx.clipboard.primaryClip = textClip("Grüße from Android 🎉", 100L, false);
            GuestClipboardSync.onFocus();
            check("Android->iOS writes to-ios and wakes FIFO", toIos.isFile() && Os.writeCalls == 1);
            ClipWire fromAnd = ClipWire.decode(Files.readAllBytes(toIos.toPath()));
            check("Android->iOS payload exact and not sensitive",
                    !fromAnd.sensitive && fromAnd.parts.size() == 1
                            && "Grüße from Android 🎉".equals(fromAnd.parts.get(0).text()));
            int getsBefore = ctx.clipboard.getCalls;
            GuestClipboardSync.onFocus();
            check("unchanged timestamp does not re-read clipboard", ctx.clipboard.getCalls == getsBefore);
            toIos.delete();

            // 4) Android -> iOS sensitive flag preserved.
            ctx.clipboard.primaryClip = textClip("top-secret", 200L, true);
            ctx.clipboard.fireChanged();
            ClipWire sensWire = ClipWire.decode(Files.readAllBytes(toIos.toPath()));
            check("Android->iOS preserves sensitive flag",
                    sensWire.sensitive && "top-secret".equals(sensWire.parts.get(0).text()));
            toIos.delete();

            // 5) iOS -> Android text, FROM_IOS does not echo back, sensitive preserved.
            ctx.clipboard.notifyOnSet = true;
            writeWire(toAndroid, true, "from-iOS-secret");
            o1.onEvent(FileObserver.MOVED_TO, "to-android");
            ClipData got = ctx.clipboard.primaryClip;
            check("iOS->Android sets clip with FROM_IOS and SENSITIVE extras",
                    got != null && "from-iOS-secret".equals(got.getItemAt(0).getText().toString())
                            && got.getDescription().getExtras() != null
                            && got.getDescription().getExtras().getBoolean(FROM_IOS)
                            && got.getDescription().getExtras().getBoolean(SENSITIVE)
                            && !toAndroid.exists() && !taken.exists());
            check("FROM_IOS clip does not echo back to iOS on listener", !toIos.exists());
            GuestClipboardSync.onFocus();
            check("FROM_IOS clip does not echo back to iOS on focus", !toIos.exists());
            ctx.clipboard.notifyOnSet = false;

            // 6) setPrimaryClip throws RuntimeException -> no crash, .from-ios removed.
            ctx.clipboard.setPrimaryClipError = new IllegalStateException("background denied");
            writeWire(toAndroid, false, "boom");
            o1.onEvent(FileObserver.MOVED_TO, "to-android");
            check("setPrimaryClip RuntimeException caught and temp removed",
                    !toAndroid.exists() && !taken.exists());
            ctx.clipboard.setPrimaryClipError = null;

            // 7) Symlink at .to-ios must not write outside dir.
            File outToIos = tmp.resolve("outside-to-ios").toFile();
            Files.write(outToIos.toPath(), "keep-ios".getBytes(StandardCharsets.UTF_8));
            Files.createSymbolicLink(dotToIos.toPath(), outToIos.toPath());
            ctx.clipboard.primaryClip = textClip("should-not-escape", 300L, false);
            GuestClipboardSync.onFocus();
            check("symlink at .to-ios does not overwrite outside file",
                    "keep-ios".equals(new String(Files.readAllBytes(outToIos.toPath()), StandardCharsets.UTF_8))
                            && !toIos.exists());
            dotToIos.delete();

            // 8) Symlink at to-android must not be read from outside dir.
            File outToAnd = tmp.resolve("outside-to-android").toFile();
            writeWire(outToAnd, false, "outside-secret");
            Files.createSymbolicLink(toAndroid.toPath(), outToAnd.toPath());
            int setsBefore = ctx.clipboard.setCalls;
            o1.onEvent(FileObserver.MOVED_TO, "to-android");
            check("symlink at to-android is not read or applied",
                    ctx.clipboard.setCalls == setsBefore && outToAnd.isFile());
            toAndroid.delete();

            // 9) New dir WITH DELETE_SELF -> old stopped, new watches, listener still registered only once.
            o1.onEvent(FileObserver.DELETE_SELF, null);
            check("DELETE_SELF stops old observer", !o1.watching && o1.stops == 1);
            replaceDir(dir, new File(cache, "old-clip-1"));
            GuestClipboardSync.apply(ctx);
            check("apply after DELETE_SELF creates second observer with single listener",
                    FileObserver.CREATED.size() == 2 && FileObserver.CREATED.get(1).watching
                            && ctx.clipboard.addListenerCalls == 1 && ctx.clipboard.listeners.size() == 1);
            FileObserver o2 = FileObserver.CREATED.get(1);

            // 10) New dir WITHOUT DELETE_SELF (fileKey changed) -> old stopped, new watches, seen reset.
            replaceDir(dir, new File(cache, "old-clip-2"));
            ctx.clipboard.primaryClip = textClip("after-reinstall", 300L, false);
            GuestClipboardSync.apply(ctx);
            check("apply detects replaced dir without DELETE_SELF and stops o2",
                    FileObserver.CREATED.size() == 3 && !o2.watching && o2.stops == 1
                            && FileObserver.CREATED.get(2).watching
                            && ctx.clipboard.addListenerCalls == 1);
            FileObserver o3 = FileObserver.CREATED.get(2);
            check("replaced dir resets seen and sends clip to new iOS",
                    toIos.isFile() && "after-reinstall".equals(
                            ClipWire.decode(Files.readAllBytes(toIos.toPath())).parts.get(0).text()));
            toIos.delete();

            // 11) Late DELETE_SELF / MOVE_SELF from old observers do not stop o3.
            o1.onEvent(FileObserver.DELETE_SELF, null);
            o2.onEvent(FileObserver.DELETE_SELF, null);
            o2.onEvent(FileObserver.MOVE_SELF, null);
            check("late events from old observers leave active observer watching",
                    o3.watching && o3.stops == 0);

            // 12) MOVE_SELF stops active observer; next apply creates o4.
            o3.onEvent(FileObserver.MOVE_SELF, null);
            check("MOVE_SELF stops active observer", !o3.watching && o3.stops == 1);
            GuestClipboardSync.apply(ctx);
            check("apply after MOVE_SELF creates new observer with single listener",
                    FileObserver.CREATED.size() == 4 && FileObserver.CREATED.get(3).watching
                            && ctx.clipboard.addListenerCalls == 1);
            FileObserver o4 = FileObserver.CREATED.get(3);

            // 13) Turn OFF -> listener removed, observer stopped, control/transfer files deleted.
            writeWire(toIos, false, "leftover");
            writeWire(dotToIos, false, "leftover");
            writeWire(toAndroid, false, "leftover");
            writeWire(taken, false, "leftover");
            ctx.prefs.bools.put(GuestClipboardSync.ENABLED, false);
            GuestClipboardSync.apply(ctx);
            check("off removes listener, stops observer, deletes files",
                    ctx.clipboard.listeners.isEmpty() && !o4.watching
                            && !onFile.exists() && !toIos.exists() && !dotToIos.exists()
                            && !toAndroid.exists() && !taken.exists());
            int getsOff = ctx.clipboard.getCalls;
            GuestClipboardSync.onFocus();
            check("onFocus while off does not touch clipboard", ctx.clipboard.getCalls == getsOff);

            // 14) Symlink at 'on' must not overwrite outside file when turning ON again.
            File outOn = tmp.resolve("outside-on").toFile();
            Files.write(outOn.toPath(), "keep-on".getBytes(StandardCharsets.UTF_8));
            Files.createSymbolicLink(onFile.toPath(), outOn.toPath());
            ctx.prefs.bools.put(GuestClipboardSync.ENABLED, true);
            GuestClipboardSync.apply(ctx);
            check("symlink at 'on' does not overwrite outside file and starts no observer",
                    "keep-on".equals(new String(Files.readAllBytes(outOn.toPath()), StandardCharsets.UTF_8))
                            && FileObserver.CREATED.size() == 4);

            if (failures > 0) {
                System.err.println(failures + " checks failed");
                System.exit(1);
            }
            System.out.println("ClipboardSyncTest: ok");
        } finally {
            deleteRec(tmp);
        }
    }
}
