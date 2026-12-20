// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.net.Uri;
import java.io.File;

final class ClipboardProvider {
    static File dir(Context c) {
        return new File(c.getCacheDir(), "clipboard");
    }

    static Uri uri(File f) {
        return new Uri("content", "content://dev.idroid.panel.clipboard/" + f.getName());
    }
}
