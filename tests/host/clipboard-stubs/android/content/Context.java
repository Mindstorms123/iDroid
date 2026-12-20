// SPDX-License-Identifier: GPL-3.0-or-later

package android.content;

import java.io.File;

public class Context {
    public static final int MODE_PRIVATE = 0;

    private final File cacheDir;
    public final SharedPreferences prefs = new SharedPreferences();
    public final ClipboardManager clipboard = new ClipboardManager();
    public final ContentResolver resolver = new ContentResolver();

    public Context(File cacheDir) {
        this.cacheDir = cacheDir;
    }

    public File getCacheDir() { return cacheDir; }
    public Context getApplicationContext() { return this; }
    public SharedPreferences getSharedPreferences(String name, int mode) { return prefs; }

    @SuppressWarnings("unchecked")
    public <T> T getSystemService(Class<T> serviceClass) {
        if (serviceClass == ClipboardManager.class) return (T) clipboard;
        return null;
    }

    public ContentResolver getContentResolver() { return resolver; }
}
