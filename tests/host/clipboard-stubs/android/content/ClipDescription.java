// SPDX-License-Identifier: GPL-3.0-or-later

package android.content;

import android.os.PersistableBundle;

public class ClipDescription {
    public static final String MIMETYPE_TEXT_PLAIN = "text/plain";
    public static final String MIMETYPE_TEXT_HTML = "text/html";

    public final CharSequence label;
    public final String[] mimeTypes;
    public long timestamp;
    private PersistableBundle extras;

    public ClipDescription(CharSequence label, String[] mimeTypes) {
        this.label = label;
        this.mimeTypes = mimeTypes;
    }

    public long getTimestamp() { return timestamp; }
    public PersistableBundle getExtras() { return extras; }
    public void setExtras(PersistableBundle extras) { this.extras = extras; }
}
