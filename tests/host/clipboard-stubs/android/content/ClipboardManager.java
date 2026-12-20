// SPDX-License-Identifier: GPL-3.0-or-later

package android.content;

public class ClipboardManager {
    public ClipData primaryClip;
    public boolean focused = true;
    public int getDescCalls;
    public int getClipCalls;
    public Runnable onGetDesc;

    public ClipDescription getPrimaryClipDescription() {
        getDescCalls++;
        if (onGetDesc != null) onGetDesc.run();
        return focused && primaryClip != null ? primaryClip.getDescription() : null;
    }

    public ClipData getPrimaryClip() {
        getClipCalls++;
        return focused ? primaryClip : null;
    }
}
