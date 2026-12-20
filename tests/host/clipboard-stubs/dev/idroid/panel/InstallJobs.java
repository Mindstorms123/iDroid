// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.io.File;

final class InstallJobs {
    final File inbox;

    InstallJobs(File home) {
        inbox = new File(home, "inbox");
    }
}
