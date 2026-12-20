// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import java.io.File;

enum Device {
    PHONE,
    PAD;

    static Device current = PHONE;

    static Device current(Context c) { return current; }

    File home(Context c) { return c.getCacheDir(); }
}
