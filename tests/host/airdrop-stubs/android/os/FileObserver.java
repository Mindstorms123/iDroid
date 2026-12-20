// SPDX-License-Identifier: GPL-3.0-or-later

package android.os;

public abstract class FileObserver {
    public static final int MOVED_TO = 0x80;
    public FileObserver(String path, int mask) {}
    public void startWatching() {}
    public abstract void onEvent(int event, String path);
}
