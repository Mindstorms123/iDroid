// SPDX-License-Identifier: GPL-3.0-or-later

package android.content;

import java.util.ArrayList;
import java.util.List;

public class ClipboardManager {
    public interface OnPrimaryClipChangedListener {
        void onPrimaryClipChanged();
    }

    public final List<OnPrimaryClipChangedListener> listeners = new ArrayList<>();
    public ClipData primaryClip;
    public boolean focused = true;
    public boolean notifyOnSet;
    public RuntimeException setPrimaryClipError;
    public int setCalls;
    public int getCalls;
    public int addListenerCalls;
    public int removeListenerCalls;

    public void addPrimaryClipChangedListener(OnPrimaryClipChangedListener l) {
        addListenerCalls++;
        listeners.add(l);
    }

    public void removePrimaryClipChangedListener(OnPrimaryClipChangedListener l) {
        removeListenerCalls++;
        listeners.remove(l);
    }

    public ClipDescription getPrimaryClipDescription() {
        return focused && primaryClip != null ? primaryClip.getDescription() : null;
    }

    public ClipData getPrimaryClip() {
        getCalls++;
        return focused ? primaryClip : null;
    }

    public void setPrimaryClip(ClipData clip) {
        if (setPrimaryClipError != null) throw setPrimaryClipError;
        primaryClip = clip;
        setCalls++;
        if (notifyOnSet) {
            for (OnPrimaryClipChangedListener l : new ArrayList<>(listeners)) l.onPrimaryClipChanged();
        }
    }

    public void fireChanged() {
        for (OnPrimaryClipChangedListener l : new ArrayList<>(listeners)) l.onPrimaryClipChanged();
    }
}
