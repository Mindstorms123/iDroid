// SPDX-License-Identifier: GPL-3.0-or-later

package android.content;

import android.net.Uri;
import java.io.InputStream;

public class ContentResolver {
    public static final String SCHEME_CONTENT = "content";

    public String getType(Uri uri) { return null; }
    public InputStream openInputStream(Uri uri) { return null; }
}
