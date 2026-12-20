// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;

final class Kernel {
    static boolean hasFirmware = true;

    static boolean hasFirmware(Context c) { return hasFirmware; }
}
