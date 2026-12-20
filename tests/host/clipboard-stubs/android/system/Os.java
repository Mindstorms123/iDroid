// SPDX-License-Identifier: GPL-3.0-or-later

package android.system;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

public final class Os {
    public static int openCalls;
    public static int writeCalls;
    public static int closeCalls;
    public static boolean wakeExists;
    public static int wakeMode = OsConstants.S_IFIFO;

    public static void rename(String oldPath, String newPath) throws ErrnoException {
        try {
            Files.move(Paths.get(oldPath), Paths.get(newPath), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new ErrnoException("rename", OsConstants.ENOENT);
        }
    }

    public static FileDescriptor open(String path, int flags, int mode) throws ErrnoException {
        openCalls++;
        if (!wakeExists && !new File(path).exists()) throw new ErrnoException("open", OsConstants.ENOENT);
        return new FileDescriptor();
    }

    public static StructStat fstat(FileDescriptor fd) {
        return new StructStat(wakeMode);
    }

    public static int write(FileDescriptor fd, byte[] bytes, int byteOffset, int byteCount)
            throws ErrnoException, InterruptedIOException {
        writeCalls++;
        return byteCount;
    }

    public static void close(FileDescriptor fd) {
        closeCalls++;
    }
}
