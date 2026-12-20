// SPDX-License-Identifier: GPL-3.0-or-later

package android.content;

import java.util.ArrayList;
import java.util.List;

public class ClipData {
    public static class Item {
        private final CharSequence text;

        public Item(CharSequence text) { this.text = text; }
        public CharSequence getText() { return text; }
    }

    private final ClipDescription description;
    private final List<Item> items = new ArrayList<>();

    public ClipData(ClipDescription description, Item item) {
        this.description = description;
        items.add(item);
    }

    public ClipDescription getDescription() { return description; }
    public int getItemCount() { return items.size(); }
    public Item getItemAt(int index) { return items.get(index); }
}
