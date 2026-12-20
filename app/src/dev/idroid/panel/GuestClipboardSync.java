// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.PersistableBundle;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Text copied in Android, to iOS's clipboard, where the switch for it in Settings is on: when
 * iDroid gets the focus, which Android asks for to read the clipboard. Only a clip iOS has not
 * had yet is read, and none that is marked as sensitive. The other way stays a command of the
 * user's (GuestClipboard).
 *
 * The text goes into a file of the installer's inbox, and idroid-installd, woken with a 'T',
 * has a helper process put it into iOS's clipboard (guest/installer/idroid-installd.m).
 */
final class GuestClipboardSync {
    static final String ENABLED = "clipboard-sync";  // in the preferences "panel"; off until switched on
    private static final String TAG = "iDroid";
    private static final String TEXT = ".clipboard-text";
    private static final int LIMIT = 1 << 20;  // bytes, idroid-installd's kClipboardLimit
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static long sent = -1;  // the timestamp of the clip iOS has; only on the worker

    static boolean enabled(Context c) {
        return c.getSharedPreferences("panel", Context.MODE_PRIVATE).getBoolean(ENABLED, false);
    }

    /** iDroid got the focus, or iOS is up while it has it. */
    static void onFocus(Activity a) {
        if (Device.current(a) != Device.PHONE || !enabled(a)) return;
        Context c = a.getApplicationContext();
        worker.execute(() -> {
            try {
                send(c);
            } catch (IOException | ErrnoException | RuntimeException e) {
                Log.w(TAG, "clipboard to iOS: " + e);
            }
        });
    }

    private static void send(Context c) throws IOException, ErrnoException {
        ClipboardManager manager = c.getSystemService(ClipboardManager.class);
        ClipDescription d = manager.getPrimaryClipDescription();  // null without the focus
        if (d == null || d.getTimestamp() == sent || !d.hasMimeType("text/*")) return;
        PersistableBundle extras = d.getExtras();
        if (extras != null && extras.getBoolean("android.content.extra.IS_SENSITIVE")) return;  // Android 13's
        File inbox = new InstallJobs(Device.PHONE.home(c)).inbox;
        FileDescriptor wake;
        try {
            wake = Os.open(new File(inbox, ".wake").getPath(), OsConstants.O_WRONLY | OsConstants.O_NONBLOCK
                    | OsConstants.O_NOFOLLOW | OsConstants.O_CLOEXEC, 0);
        } catch (ErrnoException e) {
            if (e.errno == OsConstants.ENOENT || e.errno == OsConstants.ENXIO) return;  // iOS is not running
            throw e;
        }
        try {
            if (!OsConstants.S_ISFIFO(Os.fstat(wake).st_mode)) return;
            ClipData clip = manager.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return;
            CharSequence text = clip.getItemAt(0).getText();
            byte[] bytes = text == null ? new byte[0] : text.toString().getBytes(StandardCharsets.UTF_8);
            if (bytes.length > 0 && bytes.length <= LIMIT) {
                File part = new File(inbox, TEXT + ".part");
                // Not through a symbolic link: iOS can write to the inbox too.
                try (OutputStream out = Files.newOutputStream(part.toPath(), StandardOpenOption.CREATE,
                        StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
                    out.write(bytes);
                }
                File whole = new File(inbox, TEXT);
                Os.rename(part.getPath(), whole.getPath());
                try {
                    Os.write(wake, new byte[]{'T'}, 0, 1);
                } catch (IOException | ErrnoException e) {
                    whole.delete();  // nobody comes for it
                    throw e;
                }
            }
            sent = clip.getDescription().getTimestamp();
        } finally {
            Os.close(wake);
        }
    }
}
