// SPDX-License-Identifier: GPL-3.0-or-later

package android.system;

import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

public final class Os {
    public static int openErrno;
    public static int wakeMode = OsConstants.S_IFIFO;
    public static int writeCalls;
    public static int closeCalls;
    public static int lastOpenFlags;
    public static byte[] lastWakeBytes;
    public static ErrnoException writeError;
    public static Runnable onWrite;

    public static void reset() {
        openErrno = 0;
        wakeMode = OsConstants.S_IFIFO;
        writeCalls = 0;
        closeCalls = 0;
        lastOpenFlags = 0;
        lastWakeBytes = null;
        writeError = null;
        onWrite = null;
    }

    public static FileDescriptor open(String path, int flags, int mode) throws ErrnoException {
        lastOpenFlags = flags;
        if (openErrno != 0) throw new ErrnoException("open", openErrno);
        return new FileDescriptor();
    }

    public static StructStat fstat(FileDescriptor fd) {
        return new StructStat(wakeMode);
    }

    public static void rename(String oldPath, String newPath) throws ErrnoException {
        try {
            Files.move(Paths.get(oldPath), Paths.get(newPath), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new ErrnoException("rename", OsConstants.ENOENT);
        }
    }

    public static int write(FileDescriptor fd, byte[] bytes, int byteOffset, int byteCount)
            throws ErrnoException, InterruptedIOException {
        writeCalls++;
        lastWakeBytes = new byte[byteCount];
        System.arraycopy(bytes, byteOffset, lastWakeBytes, 0, byteCount);
        if (onWrite != null) onWrite.run();
        if (writeError != null) throw writeError;
        return byteCount;
    }

    public static void close(FileDescriptor fd) {
        closeCalls++;
    }
}
