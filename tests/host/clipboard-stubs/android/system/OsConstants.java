// SPDX-License-Identifier: GPL-3.0-or-later

package android.system;

public final class OsConstants {
    public static final int ENOENT = 2;
    public static final int ENXIO = 6;
    public static final int EIO = 5;
    public static final int O_WRONLY = 1;
    public static final int O_NONBLOCK = 2048;
    public static final int O_NOFOLLOW = 131072;
    public static final int O_CLOEXEC = 524288;
    public static final int S_IFIFO = 0010000;
    public static final int S_IFREG = 0100000;
    public static final int S_IFMT = 0170000;

    public static boolean S_ISFIFO(int mode) {
        return (mode & S_IFMT) == S_IFIFO;
    }
}
