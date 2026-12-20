// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.FileObserver;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PersistableBundle;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * One clipboard for Android and the iPhone, where its switch in Settings is on: what is copied on
 * one side can be pasted on the other, with nothing to tap. iOS's side, and the files between the
 * two, are guest/clipboard/idroid-clipboard.m's.
 *
 * Android lets an app read the clipboard only while it has the focus, so Android's is looked at
 * when iDroid comes to the front, and while it is there at each change. It is read only when it
 * changed, because Android tells the user of each read. iOS's is taken over as soon as it
 * changes; Android lets an app set the clipboard from the background too.
 */
final class GuestClipboardSync {
    static final String ENABLED = "clipboard-sync";  // in the preferences "panel"; off until switched on
    private static final String TAG = "iDroid";
    private static final String FROM_IOS = "dev.idroid.panel.from-ios";  // marks our own clips
    private static final String SENSITIVE = "android.content.extra.IS_SENSITIVE";  // ClipDescription's, Android 13
    private static final String TO_ANDROID = "to-android", TO_IOS = "to-ios", ON = "on";
    private static final String TAKEN = ".from-ios";  // to-android while it is read
    private static GuestClipboardSync instance;
    private static Handler handler;  // one for all: an old instance has cleaned up before the next begins

    private final Context context;
    private final ClipboardManager manager;
    private final File dir;
    private FileObserver watch;
    private Object watched;  // the directory that watch looks at: a new system has its own
    private boolean listening;
    private volatile boolean stopped;
    private long seen = -1;  // the timestamp of the clip iOS has

    private GuestClipboardSync(Context c, File dir) {
        context = c;
        this.dir = dir;
        manager = c.getSystemService(ClipboardManager.class);
        if (handler != null) return;
        HandlerThread t = new HandlerThread("clipboard-sync");
        t.start();
        handler = new Handler(t.getLooper());
    }

    static boolean enabled(Context c) {
        return c.getSharedPreferences("panel", Context.MODE_PRIVATE).getBoolean(ENABLED, false);
    }

    /**
     * Starts or stops it as the switch says: with every boot, whenever the panel finds iOS
     * running, and when it is switched. A system installed anew is taken up here too.
     */
    static synchronized void apply(Context c) {
        Context app = c.getApplicationContext();
        boolean on = Device.current(app) == Device.PHONE && enabled(app) && Kernel.hasFirmware(app);
        if (!on && instance == null) return;
        if (on && instance != null) {
            handler.post(instance::begin);
        } else if (on) {
            instance = new GuestClipboardSync(app, new File(Device.PHONE.home(app),
                    "root/private/var/mobile/Library/Caches/dev.idroid.clipboard"));
            handler.post(instance::begin);
        } else {
            instance.stop();
            instance = null;
        }
    }

    static synchronized void onFocus() {
        if (instance != null) handler.post(instance::toGuest);
    }

    private final ClipboardManager.OnPrimaryClipChangedListener changed = this::toGuestSoon;

    private void toGuestSoon() {
        handler.post(this::toGuest);
    }

    @SuppressWarnings("deprecation")  // FileObserver(File, int) is Android 10's
    private void begin() {
        if (stopped || watch != null && watched != null && watched.equals(key())) return;
        unwatch();
        // Before iOS's first start its daemon has not made the directory yet. "on" lets it work.
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no directory");
            write(new File(dir, ON), new byte[0]);
        } catch (IOException e) {
            Log.w(TAG, "clipboard: " + e);
            return;
        }
        watch = new FileObserver(dir.getPath(),
                FileObserver.MOVED_TO | FileObserver.DELETE_SELF | FileObserver.MOVE_SELF) {
            @Override
            public void onEvent(int event, String path) {
                if ((event & (FileObserver.DELETE_SELF | FileObserver.MOVE_SELF)) != 0)
                    handler.post(() -> gone(this));
                else if (TO_ANDROID.equals(path)) handler.post(GuestClipboardSync.this::fromGuest);
            }
        };
        watch.startWatching();
        watched = key();
        seen = -1;  // this iOS has nothing of Android's yet
        if (!listening) manager.addPrimaryClipChangedListener(changed);
        listening = true;
        fromGuest();
        toGuest();
    }

    /** The directory went, with its system: the next boot begins with the new one. */
    private void gone(FileObserver of) {
        if (watch == of) unwatch();
    }

    private void unwatch() {
        if (watch != null) watch.stopWatching();
        watch = null;
        watched = null;
    }

    private Object key() {
        try {
            return Files.readAttributes(dir.toPath(), BasicFileAttributes.class).fileKey();
        } catch (IOException e) {
            return null;
        }
    }

    /** Not through a symbolic link: iOS can write to the directory too. */
    private static void write(File f, byte[] data) throws IOException {
        try (OutputStream out = Files.newOutputStream(f.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
            out.write(data);
        }
    }

    private void stop() {
        stopped = true;
        handler.post(() -> {
            manager.removePrimaryClipChangedListener(changed);
            unwatch();
            for (String name : new String[] {ON, TO_IOS, ".to-ios", TO_ANDROID, TAKEN}) new File(dir, name).delete();
        });
    }

    private void toGuest() {
        if (stopped) return;
        try {
            ClipDescription d = manager.getPrimaryClipDescription();  // null without the focus
            if (d == null || d.getTimestamp() == seen) return;
            PersistableBundle extras = d.getExtras();
            if (extras != null && extras.getBoolean(FROM_IOS)) {
                seen = d.getTimestamp();
                return;
            }
            ClipData clip = manager.getPrimaryClip();
            if (clip == null) return;
            seen = d.getTimestamp();
            ClipWire out = new ClipWire(extras != null && extras.getBoolean(SENSITIVE), parts(clip));
            if (out.parts.isEmpty()) return;
            File temp = new File(dir, ".to-ios");
            write(temp, out.encode());
            Os.rename(temp.getPath(), new File(dir, TO_IOS).getPath());
            wake();
        } catch (IOException | ErrnoException | RuntimeException e) {
            Log.w(TAG, "clipboard to iOS: " + e);
        }
    }

    /** iOS's daemon, if it runs; otherwise it finds the file when it starts. */
    private void wake() throws ErrnoException {
        FileDescriptor fd;
        try {
            fd = Os.open(new File(dir, "wake").getPath(), OsConstants.O_WRONLY | OsConstants.O_NONBLOCK
                    | OsConstants.O_NOFOLLOW | OsConstants.O_CLOEXEC, 0);
        } catch (ErrnoException e) {
            if (e.errno == OsConstants.ENOENT || e.errno == OsConstants.ENXIO) return;
            throw e;
        }
        try {
            if (OsConstants.S_ISFIFO(Os.fstat(fd).st_mode)) Os.write(fd, new byte[] {1}, 0, 1);
        } catch (java.io.InterruptedIOException e) {
            Log.w(TAG, "clipboard to iOS: " + e);
        } finally {
            Os.close(fd);
        }
    }

    private List<ClipWire.Part> parts(ClipData clip) {
        List<ClipWire.Part> parts = new ArrayList<>();
        int item = 0;
        for (int i = 0; i < clip.getItemCount() && item < 32; i++) {
            ClipData.Item it = clip.getItemAt(i);
            int before = parts.size();
            Uri uri = it.getUri();
            if (uri != null && ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
                ClipWire.Part file = file(item, uri);
                if (file != null) parts.add(file);
            } else if (uri != null && ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))) {
                parts.add(new ClipWire.Part(item, ClipWire.URL, uri.toString()));
                if (it.getText() == null) parts.add(new ClipWire.Part(item, ClipWire.TEXT, uri.toString()));
            }
            CharSequence text = it.getText();
            if (text != null && text.length() > 0) parts.add(new ClipWire.Part(item, ClipWire.TEXT, text.toString()));
            if (it.getHtmlText() != null) parts.add(new ClipWire.Part(item, ClipWire.HTML, it.getHtmlText()));
            if (parts.size() > before) item++;
        }
        return parts;
    }

    private ClipWire.Part file(int item, Uri uri) {
        ContentResolver resolver = context.getContentResolver();
        try (InputStream in = resolver.openInputStream(uri)) {
            String uti = ClipWire.utiOfMime(resolver.getType(uri));
            if (in == null || uti == null) return null;
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) {
                all.write(buf, 0, n);
                if (all.size() > ClipWire.MAX_BYTES - 65536) return null;  // the rest of the clip still fits
            }
            return new ClipWire.Part(item, uti, all.toByteArray());
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "clipboard to iOS: cannot read a file: " + e.getClass().getSimpleName());
            return null;
        }
    }

    private void fromGuest() {
        File made = new File(dir, TO_ANDROID), in = new File(dir, TAKEN);
        // Taken away first: what iOS writes while this is read is a file of its own.
        if (stopped || !made.isFile() || !made.renameTo(in)) return;
        try {
            if (!Files.isRegularFile(in.toPath(), LinkOption.NOFOLLOW_LINKS) || in.length() > ClipWire.MAX_BYTES + 8192L)
                return;
            ClipWire wire = ClipWire.decode(Files.readAllBytes(in.toPath()));
            Set<String> mimes = new LinkedHashSet<>();
            List<ClipData.Item> items = new ArrayList<>();
            File store = ClipboardProvider.dir(context);
            List<File> files = new ArrayList<>();
            int count = wire.parts.isEmpty() ? 0 : wire.parts.get(wire.parts.size() - 1).item + 1;
            for (int i = 0; i < count; i++) {
                String text = null, html = null, url = null;
                Uri uri = null;
                for (ClipWire.Part p : wire.parts) {
                    if (p.item != i) continue;
                    String extension = ClipWire.extension(p.type);
                    if (ClipWire.TEXT.equals(p.type)) text = p.text();
                    else if (ClipWire.HTML.equals(p.type)) html = p.text();
                    else if (ClipWire.URL.equals(p.type)) url = p.text();
                    else if (extension != null) {
                        if (!store.isDirectory() && !store.mkdirs()) throw new IOException("no " + store);
                        File f = new File(store, "iOS-" + System.currentTimeMillis() + "-" + i + "." + extension);
                        files.add(f);
                        try (FileOutputStream o = new FileOutputStream(f)) {
                            o.write(p.data);
                        }
                        uri = ClipboardProvider.uri(f);
                        mimes.add(ClipWire.mimeOfName(f.getName()));
                    }
                }
                if (text == null) text = url;
                if (text == null && html != null) text = android.text.Html.fromHtml(html, 0).toString();
                if (text == null && uri == null) continue;
                if (html != null) mimes.add(ClipDescription.MIMETYPE_TEXT_HTML);
                if (text != null) mimes.add(ClipDescription.MIMETYPE_TEXT_PLAIN);
                items.add(new ClipData.Item(text, html, null, uri));
            }
            if (items.isEmpty()) return;
            ClipDescription d = new ClipDescription("iOS", mimes.toArray(new String[0]));
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean(FROM_IOS, true);
            if (wire.sensitive) extras.putBoolean(SENSITIVE, true);
            d.setExtras(extras);
            ClipData clip = new ClipData(d, items.get(0));
            for (int i = 1; i < items.size(); i++) clip.addItem(items.get(i));
            manager.setPrimaryClip(clip);
            // The clip before this one is gone, and its files with it.
            File[] old = store.listFiles();
            if (old != null) for (File f : old) if (!files.contains(f)) f.delete();
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "clipboard from iOS: " + e);
        } finally {
            in.delete();
        }
    }
}
