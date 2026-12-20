// SPDX-License-Identifier: GPL-3.0-or-later

package android.content;

import android.net.Uri;
import java.util.ArrayList;

public class Intent {
    public static final String ACTION_SEND = "android.intent.action.SEND";
    public static final String ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE";
    public static final String EXTRA_TEXT = "android.intent.extra.TEXT";
    public static final String EXTRA_STREAM = "android.intent.extra.STREAM";
    public static final int FLAG_GRANT_READ_URI_PERMISSION = 1;

    private final String action;

    public Intent(String action) { this.action = action; }
    public Intent(Intent other) { this.action = other.action; }
    public Intent setPackage(String pkg) { return this; }
    public Intent setType(String type) { return this; }
    public Intent setClipData(ClipData clip) { return this; }
    public Intent addFlags(int flags) { return this; }
    public Intent putExtra(String name, String value) { return this; }
    public Intent putExtra(String name, Uri value) { return this; }
    public Intent putParcelableArrayListExtra(String name, ArrayList<Uri> value) { return this; }
    public static Intent createChooser(Intent target, CharSequence title) { return target; }
}
