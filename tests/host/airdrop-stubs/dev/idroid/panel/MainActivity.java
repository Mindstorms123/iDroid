// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;

final class MainActivity {
    static Activity current;
    static Activity shown() { return current; }
}
