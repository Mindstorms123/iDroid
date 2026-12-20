// SPDX-License-Identifier: GPL-3.0-or-later

package android.system;

public class ErrnoException extends Exception {
    public final int errno;

    public ErrnoException(String functionName, int errno) {
        super(functionName + ": errno " + errno);
        this.errno = errno;
    }
}
