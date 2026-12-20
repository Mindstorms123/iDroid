// SPDX-License-Identifier: GPL-3.0-or-later

package android.content;

import android.net.Uri;
import java.util.ArrayList;
import java.util.List;

public class ClipData {
    public static class Item {
        private final CharSequence text;
        private final String htmlText;
        private final Uri uri;

        public Item(CharSequence text) {
            this(text, null, null, null);
        }

        public Item(CharSequence text, String htmlText, Object intent, Uri uri) {
            this.text = text;
            this.htmlText = htmlText;
            this.uri = uri;
        }

        public CharSequence getText() { return text; }
        public String getHtmlText() { return htmlText; }
        public Uri getUri() { return uri; }
    }

    private final ClipDescription description;
    private final List<Item> items = new ArrayList<>();

    public ClipData(ClipDescription description, Item item) {
        this.description = description;
        items.add(item);
    }

    public void addItem(Item item) { items.add(item); }
    public ClipDescription getDescription() { return description; }
    public int getItemCount() { return items.size(); }
    public Item getItemAt(int index) { return items.get(index); }
}
