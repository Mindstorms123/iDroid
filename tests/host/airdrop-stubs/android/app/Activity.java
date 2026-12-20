// SPDX-License-Identifier: GPL-3.0-or-later

package android.app;

import android.content.Intent;

public class Activity {
    public boolean isFinishing() { return false; }
    public boolean isDestroyed() { return false; }
    public void startActivity(Intent intent) {}
}
