// SPDX-License-Identifier: GPL-3.0-or-later

package android.content;

import android.os.PersistableBundle;

public class ClipDescription {
    private final String[] mimeTypes;
    public long timestamp;
    private PersistableBundle extras;

    public ClipDescription(String... mimeTypes) {
        this.mimeTypes = mimeTypes;
    }

    public long getTimestamp() { return timestamp; }
    public PersistableBundle getExtras() { return extras; }
    public void setExtras(PersistableBundle extras) { this.extras = extras; }

    public boolean hasMimeType(String mimeType) {
        if (mimeTypes == null) return false;
        for (String m : mimeTypes) {
            if (m == null) continue;
            if (mimeType.endsWith("/*")) {
                String prefix = mimeType.substring(0, mimeType.length() - 1);
                if (m.startsWith(prefix)) return true;
            } else if (mimeType.equals(m)) {
                return true;
            }
        }
        return false;
    }
}
