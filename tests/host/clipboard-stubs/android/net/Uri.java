// SPDX-License-Identifier: GPL-3.0-or-later

package android.net;

public class Uri {
    private final String scheme;
    private final String raw;

    public Uri(String scheme, String raw) {
        this.scheme = scheme;
        this.raw = raw;
    }

    public String getScheme() { return scheme; }

    @Override
    public String toString() { return raw; }
}
