// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.FileObserver;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;

/**
 * AirDrop in iOS's share sheet, sent by Android's Quick Share, which reaches AirDrop devices on
 * phones that support it. iOS's side (guest/airdrop/AirDrop.c) puts each share into a directory
 * "send-…" that it renames into place: the files, and links and text in ".text". Taking the
 * directory away tells it that Quick Share opens.
 */
final class GuestAirDrop {
    private static final String TAG = "iDroid";
    private static final String QUICK_SHARE = "com.google.android.gms";
    private static final long KEEP_MS = 60 * 60_000L;  // a transfer still reads its files after the sheet is gone
    private static GuestAirDrop instance;

    private final Context context;
    private final File dir;
    private final Handler handler;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private FileObserver watch;

    private GuestAirDrop(Context c, File dir) {
        context = c;
        this.dir = dir;
        HandlerThread t = new HandlerThread("airdrop");
        t.start();
        handler = new Handler(t.getLooper());
    }

    /** Once for the app's process, which the running iOS belongs to. */
    static synchronized void start(Context c) {
        if (instance != null) return;
        Context app = c.getApplicationContext();
        instance = new GuestAirDrop(app, new File(Device.PHONE.home(app),
                "root/private/var/mobile/Library/Caches/dev.idroid.airdrop"));
        instance.handler.post(instance::begin);
    }

    @SuppressWarnings("deprecation")  // FileObserver(File, int) is Android 10's
    private void begin() {
        FirmwareInstall.deleteTree(dir);  // what an earlier run left
        if (!dir.mkdirs()) Log.w(TAG, "no directory for AirDrop");
        watch = new FileObserver(dir.getPath(), FileObserver.MOVED_TO) {
            @Override
            public void onEvent(int event, String path) {
                if (path != null && path.startsWith("send-")) handler.post(() -> send(path));
            }
        };
        watch.startWatching();
    }

    private void send(String name) {
        File store = AirDropProvider.dir(context), share = new File(store, name);
        File[] old = store.listFiles();
        if (old != null) for (File f : old)
            if (System.currentTimeMillis() - f.lastModified() > KEEP_MS) FirmwareInstall.deleteTree(f);
        Activity panel = MainActivity.shown();
        if (panel == null) return;  // iOS says that it could not be opened
        if (!store.isDirectory() && !store.mkdirs() || !new File(dir, name).renameTo(share)) {
            Log.w(TAG, "cannot take what AirDrop shares");
            return;
        }
        try {
            Intent intent = intent(share);
            if (intent != null) ui.post(() -> open(panel, intent));
        } catch (IOException e) {
            Log.w(TAG, "AirDrop: " + e);
        }
    }

    private static Intent intent(File share) throws IOException {
        if (Files.isSymbolicLink(share.toPath())) return null;
        File text = new File(share, ".text");
        if (Files.isSymbolicLink(text.toPath())) return null;
        ArrayList<Uri> uris = new ArrayList<>();
        String type = null;
        File[] files = share.listFiles();
        if (files != null) for (File f : files) {
            if (!f.isFile() || Files.isSymbolicLink(f.toPath()) || f.getName().startsWith(".")) continue;
            uris.add(AirDropProvider.uri(f));
            type = common(type, AirDropProvider.mime(f.getName()));
        }
        Intent intent = new Intent(uris.size() > 1 ? Intent.ACTION_SEND_MULTIPLE : Intent.ACTION_SEND);
        if (text.isFile())
            intent.putExtra(Intent.EXTRA_TEXT, new String(Files.readAllBytes(text.toPath()), StandardCharsets.UTF_8).trim());
        if (uris.isEmpty()) return text.isFile() ? intent.setType("text/plain") : null;
        if (uris.size() > 1) intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        else intent.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        ClipData clip = ClipData.newRawUri(null, uris.get(0));
        for (int i = 1; i < uris.size(); i++) clip.addItem(new ClipData.Item(uris.get(i)));
        intent.setClipData(clip);
        return intent.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    /** The type that takes in both: image/*, or any. */
    static String common(String a, String b) {
        if (a == null || a.equals(b)) return b;
        String major = a.substring(0, a.indexOf('/') + 1);
        return b.startsWith(major) ? major + "*" : "*/*";
    }

    private static void open(Activity panel, Intent intent) {
        if (panel.isFinishing() || panel.isDestroyed()) return;
        try {
            panel.startActivity(new Intent(intent).setPackage(QUICK_SHARE));
        } catch (ActivityNotFoundException | SecurityException e) {  // a phone without Quick Share
            panel.startActivity(Intent.createChooser(intent, null));
        }
    }
}
