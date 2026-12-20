// SPDX-License-Identifier: GPL-3.0-or-later

package android.content;

import java.util.HashMap;
import java.util.Map;

public class SharedPreferences {
    public final Map<String, Boolean> bools = new HashMap<>();

    public boolean getBoolean(String key, boolean defValue) {
        Boolean v = bools.get(key);
        return v != null ? v : defValue;
    }
}
