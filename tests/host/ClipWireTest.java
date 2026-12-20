// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class ClipWireTest {
    private static int failed = 0;

    private static void check(String name, boolean ok) {
        if (!ok) {
            System.err.println("FAIL: " + name);
            failed++;
        }
    }

    private static void checkEquals(String name, Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            System.err.println("FAIL: " + name + " expected=" + expected + " actual=" + actual);
            failed++;
        }
    }

    private static void expectDecodeFails(String name, byte[] bytes) {
        try {
            ClipWire.decode(bytes);
            System.err.println("FAIL: " + name + " (expected IOException)");
            failed++;
        } catch (IOException expected) {
            // ok
        }
    }

    private static void expectEncodeFails(String name, ClipWire wire) {
        try {
            wire.encode();
            System.err.println("FAIL: " + name + " (expected IOException)");
            failed++;
        } catch (IOException expected) {
            // ok
        }
    }

    private static byte[] rawRecord(int flags, int item, byte[] type, byte[] data, int claimedType, int claimedSize) {
        ByteBuffer b = ByteBuffer.allocate(5 + 12 + type.length + data.length);
        b.put(new byte[] {'I', 'D', 'C', '1', (byte) flags});
        b.putInt(item).putInt(claimedType).putInt(claimedSize);
        b.put(type).put(data);
        return b.array();
    }

    private static void roundTripAndWireFormat() throws IOException {
        byte[] bin = new byte[] {0x00, 0x01, 0x7f, (byte) 0x80, (byte) 0xfe, (byte) 0xff};
        List<ClipWire.Part> parts = new ArrayList<>();
        parts.add(new ClipWire.Part(0, ClipWire.TEXT, "hello"));
        parts.add(new ClipWire.Part(0, ClipWire.HTML, "<b>hello</b>"));
        parts.add(new ClipWire.Part(1, ClipWire.URL, "https://example.org/a?b=1"));
        parts.add(new ClipWire.Part(1, ClipWire.TEXT, "https://example.org/a?b=1"));
        parts.add(new ClipWire.Part(2, "public.png", bin));
        parts.add(new ClipWire.Part(3, "com.adobe.pdf", new byte[] {'%', 'P', 'D', 'F'}));

        byte[] encoded = new ClipWire(false, parts).encode();
        check("magic IDC1", encoded[0] == 'I' && encoded[1] == 'D' && encoded[2] == 'C' && encoded[3] == '1');
        checkEquals("flags false", (byte) 0, encoded[4]);
        ByteBuffer eb = ByteBuffer.wrap(encoded, 5, encoded.length - 5);
        for (ClipWire.Part p : parts) {
            byte[] tb = p.type.getBytes(StandardCharsets.UTF_8);
            checkEquals("wire item", p.item, eb.getInt());
            checkEquals("wire type len", tb.length, eb.getInt());
            checkEquals("wire data len", p.data.length, eb.getInt());
            byte[] gotT = new byte[tb.length], gotD = new byte[p.data.length];
            eb.get(gotT).get(gotD);
            check("wire type bytes", Arrays.equals(tb, gotT));
            check("wire data bytes", Arrays.equals(p.data, gotD));
        }
        check("no trailing bytes in encoded output", !eb.hasRemaining());

        ClipWire decoded = ClipWire.decode(encoded);
        check("decoded not sensitive", !decoded.sensitive);
        checkEquals("part count", parts.size(), decoded.parts.size());
        for (int i = 0; i < parts.size(); i++) {
            ClipWire.Part want = parts.get(i), got = decoded.parts.get(i);
            checkEquals("part " + i + " item", want.item, got.item);
            checkEquals("part " + i + " type", want.type, got.type);
            check("part " + i + " data", Arrays.equals(want.data, got.data));
        }
    }

    private static void unicodeAndEmoji() throws IOException {
        String text = "ÄÖÜäöüß — Grüße aus Zürich! 🎉🚀👨‍👩‍👧‍👦 日本語";
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        check("UTF-8 byte length differs from UTF-16 char length", utf8.length > text.length());
        ClipWire wire = new ClipWire(false, Collections.singletonList(new ClipWire.Part(0, ClipWire.TEXT, text)));
        byte[] encoded = wire.encode();
        checkEquals("encoded byte length uses UTF-8 bytes",
                5 + 12 + ClipWire.TEXT.length() + utf8.length, encoded.length);
        ClipWire decoded = ClipWire.decode(encoded);
        checkEquals("unicode text round-trip", text, decoded.parts.get(0).text());
        check("unicode raw bytes equal", Arrays.equals(utf8, decoded.parts.get(0).data));
    }

    private static void sensitiveFlag() throws IOException {
        ClipWire sens = new ClipWire(true, Collections.singletonList(new ClipWire.Part(0, ClipWire.TEXT, "s3cr3t")));
        byte[] encoded = sens.encode();
        checkEquals("flags byte for sensitive", (byte) 1, encoded[4]);
        ClipWire decoded = ClipWire.decode(encoded);
        check("sensitive preserved", decoded.sensitive);
        checkEquals("sensitive text", "s3cr3t", decoded.parts.get(0).text());

        // Upper flag bits are ignored; only bit 0 determines sensitivity.
        byte[] bit1Only = new byte[] {'I', 'D', 'C', '1', 0x02};
        check("flag 0x02 is not sensitive", !ClipWire.decode(bit1Only).sensitive);
        byte[] bit0And1 = new byte[] {'I', 'D', 'C', '1', 0x03};
        check("flag 0x03 is sensitive", ClipWire.decode(bit0And1).sensitive);
    }

    private static void emptyCases() throws IOException {
        byte[] empty = new ClipWire(false, Collections.emptyList()).encode();
        checkEquals("empty non-sensitive length", 5, empty.length);
        ClipWire decEmpty = ClipWire.decode(empty);
        check("empty not sensitive", !decEmpty.sensitive);
        check("empty parts", decEmpty.parts.isEmpty());

        byte[] emptySens = new ClipWire(true, Collections.emptyList()).encode();
        checkEquals("empty sensitive length", 5, emptySens.length);
        ClipWire decEmptySens = ClipWire.decode(emptySens);
        check("empty sensitive", decEmptySens.sensitive);
        check("empty sensitive parts", decEmptySens.parts.isEmpty());

        ClipWire emptyData = new ClipWire(false,
                Collections.singletonList(new ClipWire.Part(0, ClipWire.TEXT, new byte[0])));
        ClipWire decEmptyData = ClipWire.decode(emptyData.encode());
        checkEquals("empty data part count", 1, decEmptyData.parts.size());
        checkEquals("empty data length", 0, decEmptyData.parts.get(0).data.length);
        checkEquals("empty data text", "", decEmptyData.parts.get(0).text());
    }

    private static void truncatedAndMalformed() throws IOException {
        expectDecodeFails("empty byte array", new byte[0]);
        for (int n = 1; n <= 4; n++) {
            expectDecodeFails("short header len=" + n, new byte[n]);
        }
        expectDecodeFails("bad magic IDC2", new byte[] {'I', 'D', 'C', '2', 0});
        expectDecodeFails("bad magic lowercase", new byte[] {'i', 'd', 'c', '1', 0});

        byte[] valid = new ClipWire(false,
                Collections.singletonList(new ClipWire.Part(0, ClipWire.TEXT, "abc"))).encode();
        for (int cut = 6; cut < valid.length; cut++) {
            expectDecodeFails("truncated at " + cut, Arrays.copyOf(valid, cut));
        }
        byte[] trailing = Arrays.copyOf(valid, valid.length + 1);
        expectDecodeFails("trailing byte", trailing);

        byte[] uti = ClipWire.TEXT.getBytes(StandardCharsets.UTF_8);
        byte[] data = new byte[] {'x'};
        expectDecodeFails("typeLen=0", rawRecord(0, 0, new byte[0], data, 0, data.length));
        expectDecodeFails("typeLen=-1", rawRecord(0, 0, uti, data, -1, data.length));
        expectDecodeFails("typeLen=MIN_VALUE", rawRecord(0, 0, uti, data, Integer.MIN_VALUE, data.length));
        expectDecodeFails("typeLen=MAX_VALUE", rawRecord(0, 0, uti, data, Integer.MAX_VALUE, data.length));
        expectDecodeFails("dataLen=-1", rawRecord(0, 0, uti, data, uti.length, -1));
        expectDecodeFails("dataLen=MIN_VALUE", rawRecord(0, 0, uti, data, uti.length, Integer.MIN_VALUE));
        expectDecodeFails("dataLen=MAX_VALUE", rawRecord(0, 0, uti, data, uti.length, Integer.MAX_VALUE));
        expectDecodeFails("typeLen+dataLen int32 overflow",
                rawRecord(0, 0, uti, data, 0x40000001, 0x40000000));
        expectDecodeFails("item=-1", rawRecord(0, -1, uti, data, uti.length, data.length));
        expectDecodeFails("item=MIN_VALUE", rawRecord(0, Integer.MIN_VALUE, uti, data, uti.length, data.length));
        expectDecodeFails("item=32 (MAX_ITEMS)", rawRecord(0, 32, uti, data, uti.length, data.length));
        expectDecodeFails("item=MAX_VALUE", rawRecord(0, Integer.MAX_VALUE, uti, data, uti.length, data.length));

        // Out-of-order item numbers must be rejected.
        List<ClipWire.Part> back = Arrays.asList(
                new ClipWire.Part(1, ClipWire.TEXT, "b"),
                new ClipWire.Part(0, ClipWire.TEXT, "a"));
        expectDecodeFails("decreasing item order", new ClipWire(false, back).encode());

        // Maximum allowed item index (31) is accepted.
        byte[] item31 = rawRecord(0, 31, uti, data, uti.length, data.length);
        checkEquals("item 31 accepted", 31, ClipWire.decode(item31).parts.get(0).item);
    }

    private static void maxBytesLimit() throws IOException {
        byte[] type = "public.data".getBytes(StandardCharsets.UTF_8);
        int overhead = 5 + 12 + type.length;
        int exactPayload = ClipWire.MAX_BYTES - overhead;
        byte[] payload = new byte[exactPayload];
        payload[0] = 0x12;
        payload[exactPayload - 1] = 0x34;
        ClipWire exact = new ClipWire(false,
                Collections.singletonList(new ClipWire.Part(0, "public.data", payload)));
        byte[] encoded = exact.encode();
        checkEquals("exact MAX_BYTES encoded length", ClipWire.MAX_BYTES, encoded.length);
        ClipWire decoded = ClipWire.decode(encoded);
        checkEquals("exact MAX_BYTES decoded length", exactPayload, decoded.parts.get(0).data.length);
        checkEquals("exact MAX_BYTES first byte", (byte) 0x12, decoded.parts.get(0).data[0]);
        checkEquals("exact MAX_BYTES last byte", (byte) 0x34, decoded.parts.get(0).data[exactPayload - 1]);

        ClipWire oneOver = new ClipWire(false,
                Collections.singletonList(new ClipWire.Part(0, "public.data", new byte[exactPayload + 1])));
        expectEncodeFails("MAX_BYTES + 1 rejected", oneOver);

        byte[] half = new byte[ClipWire.MAX_BYTES / 2];
        ClipWire twoHalves = new ClipWire(false, Arrays.asList(
                new ClipWire.Part(0, "public.data", half),
                new ClipWire.Part(1, "public.data", half)));
        expectEncodeFails("two half-MAX_BYTES parts exceed limit with headers", twoHalves);
    }

    private static void typeMappings() {
        String[][] cases = {
            {"public.png", "image/png", "png"},
            {"public.jpeg", "image/jpeg", "jpg"},
            {"public.heic", "image/heic", "heic"},
            {"com.compuserve.gif", "image/gif", "gif"},
            {"org.webmproject.webp", "image/webp", "webp"},
            {"com.adobe.pdf", "application/pdf", "pdf"},
        };
        for (String[] row : cases) {
            checkEquals("utiOfMime " + row[1], row[0], ClipWire.utiOfMime(row[1]));
            checkEquals("extension " + row[0], row[2], ClipWire.extension(row[0]));
            checkEquals("mimeOfName ." + row[2], row[1], ClipWire.mimeOfName("clip." + row[2]));
            checkEquals("mimeOfName nested ." + row[2], row[1], ClipWire.mimeOfName("a.b." + row[2]));
        }
        checkEquals("utiOfMime unknown", null, ClipWire.utiOfMime("text/plain"));
        checkEquals("utiOfMime null", null, ClipWire.utiOfMime(null));
        checkEquals("extension unknown", null, ClipWire.extension(ClipWire.TEXT));
        checkEquals("extension null", null, ClipWire.extension(null));
        checkEquals("mimeOfName unknown", "application/octet-stream", ClipWire.mimeOfName("file.bin"));
        checkEquals("mimeOfName no ext", "application/octet-stream", ClipWire.mimeOfName("file"));
        checkEquals("mimeOfName null", "application/octet-stream", ClipWire.mimeOfName(null));
        checkEquals("mimeOfName uppercase", "application/octet-stream", ClipWire.mimeOfName("file.PNG"));
        checkEquals("mimeOfName jpeg vs jpg", "application/octet-stream", ClipWire.mimeOfName("file.jpeg"));
    }

    public static void main(String[] args) throws IOException {
        roundTripAndWireFormat();
        unicodeAndEmoji();
        sensitiveFlag();
        emptyCases();
        truncatedAndMalformed();
        maxBytesLimit();
        typeMappings();
        if (failed != 0) {
            System.err.println(failed + " failed");
            System.exit(1);
        }
        System.out.println("ClipWireTest OK");
    }
}
