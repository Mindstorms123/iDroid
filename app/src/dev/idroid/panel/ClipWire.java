// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The shared clipboard's file format, as guest/clipboard/idroid-clipboard.m has it: "IDC1", a
 * flags byte (1: sensitive), then for every representation its item's number, the length of its
 * type (a UTI), the length of its data (big-endian 32-bit), the type, the data. Items are
 * numbered from 0, in order.
 */
final class ClipWire {
    static final String TEXT = "public.utf8-plain-text", HTML = "public.html", URL = "public.url";
    static final int MAX_BYTES = 32 << 20;
    private static final int MAGIC = 0x49444331, MAX_ITEMS = 32;  // "IDC1"
    private static final String[][] BINARY = {  // UTI, MIME type, file name extension
            {"public.png", "image/png", "png"},
            {"public.jpeg", "image/jpeg", "jpg"},
            {"public.heic", "image/heic", "heic"},
            {"com.compuserve.gif", "image/gif", "gif"},
            {"org.webmproject.webp", "image/webp", "webp"},
            {"com.adobe.pdf", "application/pdf", "pdf"},
    };

    static final class Part {
        final int item;
        final String type;
        final byte[] data;

        Part(int item, String type, byte[] data) {
            this.item = item;
            this.type = type;
            this.data = data;
        }

        Part(int item, String type, String text) {
            this(item, type, text.getBytes(StandardCharsets.UTF_8));
        }

        String text() {
            return new String(data, StandardCharsets.UTF_8);
        }
    }

    final boolean sensitive;
    final List<Part> parts;

    ClipWire(boolean sensitive, List<Part> parts) {
        this.sensitive = sensitive;
        this.parts = parts;
    }

    /** The UTI of a MIME type that is carried as a file, or null. */
    static String utiOfMime(String mime) {
        for (String[] t : BINARY) if (t[1].equals(mime)) return t[0];
        return null;
    }

    /** The file name extension of a UTI that is carried as a file, or null. */
    static String extension(String uti) {
        for (String[] t : BINARY) if (t[0].equals(uti)) return t[2];
        return null;
    }

    static String mimeOfName(String name) {
        for (String[] t : BINARY) if (name != null && name.endsWith("." + t[2])) return t[1];
        return "application/octet-stream";
    }

    byte[] encode() throws IOException {
        long size = 5;
        List<byte[]> types = new ArrayList<>();
        for (Part p : parts) {
            byte[] type = p.type.getBytes(StandardCharsets.UTF_8);
            types.add(type);
            size += 12L + type.length + p.data.length;
        }
        if (size > MAX_BYTES) throw new IOException("clipboard too large");
        ByteBuffer b = ByteBuffer.allocate((int) size).putInt(MAGIC).put((byte) (sensitive ? 1 : 0));
        for (int i = 0; i < parts.size(); i++) {
            Part p = parts.get(i);
            b.putInt(p.item).putInt(types.get(i).length).putInt(p.data.length).put(types.get(i)).put(p.data);
        }
        return b.array();
    }

    static ClipWire decode(byte[] bytes) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(bytes);
        if (b.remaining() < 5 || b.getInt() != MAGIC) throw new IOException("not a clipboard file");
        boolean sensitive = (b.get() & 1) != 0;
        List<Part> parts = new ArrayList<>();
        int last = 0;
        while (b.hasRemaining()) {
            if (b.remaining() < 12) throw new IOException("truncated");
            int item = b.getInt(), type = b.getInt(), size = b.getInt();
            if (item < last || item >= MAX_ITEMS || type <= 0 || size < 0 || (long) type + size > b.remaining())
                throw new IOException("malformed");
            last = item;
            byte[] name = new byte[type], data = new byte[size];
            b.get(name).get(data);
            parts.add(new Part(item, new String(name, StandardCharsets.UTF_8), data));
        }
        return new ClipWire(sensitive, parts);
    }
}
