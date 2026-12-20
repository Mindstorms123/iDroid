// SPDX-License-Identifier: GPL-3.0-or-later

package android.os;

import java.util.HashMap;
import java.util.Map;

public class PersistableBundle {
    private final Map<String, Boolean> bools = new HashMap<>();

    public void putBoolean(String key, boolean value) { bools.put(key, value); }

    public boolean getBoolean(String key) {
        Boolean v = bools.get(key);
        return v != null && v;
    }
}
