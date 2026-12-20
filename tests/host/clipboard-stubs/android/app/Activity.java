// SPDX-License-Identifier: GPL-3.0-or-later

package android.app;

import android.content.Context;
import java.io.File;

public class Activity extends Context {
    public Activity(File home) {
        super(home);
    }
}
