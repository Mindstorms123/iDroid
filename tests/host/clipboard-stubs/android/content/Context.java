// SPDX-License-Identifier: GPL-3.0-or-later

package android.content;

import java.io.File;

public class Context {
    public static final int MODE_PRIVATE = 0;

    private final File home;
    public final SharedPreferences prefs = new SharedPreferences();
    public final ClipboardManager clipboard = new ClipboardManager();

    public Context(File home) { this.home = home; }
    public File getHome() { return home; }
    public Context getApplicationContext() { return this; }
    public SharedPreferences getSharedPreferences(String name, int mode) { return prefs; }

    @SuppressWarnings("unchecked")
    public <T> T getSystemService(Class<T> serviceClass) {
        if (serviceClass == ClipboardManager.class) return (T) clipboard;
        return null;
    }
}
