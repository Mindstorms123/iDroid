// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/**
 * Host JVM test for AirDropProvider and GuestAirDrop.common using minimal Android stubs in
 * tests/host/airdrop-stubs/.
 */
public final class AirDropProviderTest {
    private static int failures;

    private static void check(String what, boolean ok) {
        if (ok) {
            System.out.println("ok   " + what);
        } else {
            System.err.println("FAIL " + what);
            failures++;
        }
    }

    private static void deleteRec(Path root) throws IOException {
        if (!Files.exists(root)) return;
        Files.walk(root).sorted(Comparator.reverseOrder()).forEach(p -> {
            try { Files.deleteIfExists(p); } catch (IOException ignored) {}
        });
    }

    private static boolean openRejected(AirDropProvider p, Uri uri, String mode) {
        try (ParcelFileDescriptor fd = p.openFile(uri, mode)) {
            return false;
        } catch (FileNotFoundException | SecurityException e) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean openDeniedAsReadOnly(AirDropProvider p, Uri uri, String mode) {
        try (ParcelFileDescriptor fd = p.openFile(uri, mode)) {
            return false;
        } catch (SecurityException e) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean openMissing(AirDropProvider p, Uri uri) {
        try (ParcelFileDescriptor fd = p.openFile(uri, "r")) {
            return false;
        } catch (FileNotFoundException e) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("airdrop-provider-test-");
        try {
            File cache = tmp.resolve("cache").toFile();
            Context ctx = new Context(cache);
            File base = AirDropProvider.dir(ctx);
            File share = new File(base, "send-1-100-1");
            if (!share.mkdirs()) throw new IOException("mkdirs failed: " + share);

            byte[] photoBytes = "fake-jpeg-data".getBytes(StandardCharsets.UTF_8);
            File photo = new File(share, "Urlaubsgröße Bild.JPG");
            Files.write(photo.toPath(), photoBytes);

            File hidden = new File(share, ".text");
            Files.write(hidden.toPath(), "secret".getBytes(StandardCharsets.UTF_8));

            File outside = tmp.resolve("outside.txt").toFile();
            Files.write(outside.toPath(), "outside".getBytes(StandardCharsets.UTF_8));

            File sub = new File(share, "sub");
            if (!sub.mkdirs()) throw new IOException("mkdirs sub failed");
            File nested = new File(sub, "deep.txt");
            Files.write(nested.toPath(), "deep".getBytes(StandardCharsets.UTF_8));

            File symlink = new File(share, "escape.txt");
            Files.createSymbolicLink(symlink.toPath(), outside.toPath());

            AirDropProvider p = new AirDropProvider();
            p.attachInfo(ctx);

            // Valid file with umlauts, spaces, and uppercase extension.
            Uri valid = AirDropProvider.uri(photo);
            check("uri uses content scheme and airdrop authority",
                    valid.toString().startsWith("content://dev.idroid.panel.airdrop/send-1-100-1/"));
            check("mime resolves case-insensitively", "image/jpeg".equals(p.getType(valid)));
            check("mime falls back to octet-stream",
                    "application/octet-stream".equals(AirDropProvider.mime("archive.unknownext")));
            check("mime handles file without extension",
                    "application/octet-stream".equals(AirDropProvider.mime("README")));
            check("mime handles trailing dot",
                    "application/octet-stream".equals(AirDropProvider.mime("photo.")));

            try (ParcelFileDescriptor fd = p.openFile(valid, "r")) {
                check("openFile read-only succeeds for valid file",
                        fd != null && fd.getFile().equals(photo));
            }
            Cursor c = p.query(valid, null, null, null, null);
            check("query returns 1 row with umlaut name and exact byte size",
                    c != null && c.getCount() == 1 && c.moveToFirst()
                            && photo.getName().equals(c.getString(c.getColumnIndex(OpenableColumns.DISPLAY_NAME)))
                            && c.getLong(c.getColumnIndex(OpenableColumns.SIZE)) == photoBytes.length);
            if (c != null) c.close();

            Cursor c2 = p.query(valid, new String[] {OpenableColumns.SIZE, "other"}, null, null, null);
            check("query honors explicit projection and fills unknown column with null",
                    c2 != null && c2.moveToFirst()
                            && c2.getLong(0) == photoBytes.length
                            && c2.isNull(1));
            if (c2 != null) c2.close();

            // Write modes must be rejected with SecurityException.
            for (String mode : new String[] {"w", "rw", "rwt", "wt", "wa", "r ", "", null}) {
                check("reject mode " + mode, openDeniedAsReadOnly(p, valid, mode));
            }

            // Invalid paths must be rejected by openFile and return null from query.
            String auth = "content://dev.idroid.panel.airdrop";
            String[] badUris = {
                auth,
                auth + "/send-1-100-1",
                auth + "/send-1-100-1/sub/deep.txt",
                auth + "/send-1-100-1/..",
                auth + "/send-1-100-1/%2e%2e",
                auth + "/../outside.txt",
                auth + "/%2e%2e/outside.txt",
                auth + "/send-1-100-1/.text",
                auth + "/.hidden/file.txt",
                auth + "/send-1-100-1/a%2Fb",
                auth + "/send-1-100-1/",
                auth + "/send-1-100-1/missing.txt",
            };
            for (String raw : badUris) {
                Uri u = Uri.parse(raw);
                check("openFile rejects " + raw, openMissing(p, u));
                check("query returns null for " + raw, p.query(u, null, null, null, null) == null);
            }

            // Directory itself is not a file.
            check("openFile rejects directory", openRejected(p, Uri.parse(auth + "/send-1-100-1/sub"), "r"));

            // Check symlink escaping cache/airdrop (reported separately if accepted).
            Uri symUri = AirDropProvider.uri(symlink);
            boolean symRejected = openMissing(p, symUri);
            System.out.println("info symlink escape rejected: " + symRejected);

            // Mutating ContentProvider methods must fail.
            boolean insertThrew = false, deleteThrew = false, updateThrew = false;
            try { p.insert(valid, null); } catch (UnsupportedOperationException e) { insertThrew = true; }
            try { p.delete(valid, null, null); } catch (UnsupportedOperationException e) { deleteThrew = true; }
            try { p.update(valid, null, null, null); } catch (UnsupportedOperationException e) { updateThrew = true; }
            check("insert/delete/update throw UnsupportedOperationException",
                    insertThrew && deleteThrew && updateThrew);

            // GuestAirDrop.common() combines MIME types.
            check("common(null, image/jpeg) == image/jpeg",
                    "image/jpeg".equals(GuestAirDrop.common(null, "image/jpeg")));
            check("common(image/jpeg, image/jpeg) == image/jpeg",
                    "image/jpeg".equals(GuestAirDrop.common("image/jpeg", "image/jpeg")));
            check("common(image/jpeg, image/png) == image/*",
                    "image/*".equals(GuestAirDrop.common("image/jpeg", "image/png")));
            check("common(image/*, image/heic) == image/*",
                    "image/*".equals(GuestAirDrop.common("image/*", "image/heic")));
            check("common(video/mp4, video/quicktime) == video/*",
                    "video/*".equals(GuestAirDrop.common("video/mp4", "video/quicktime")));
            check("common(image/jpeg, video/mp4) == */*",
                    "*/*".equals(GuestAirDrop.common("image/jpeg", "video/mp4")));
            check("common(image/*, application/pdf) == */*",
                    "*/*".equals(GuestAirDrop.common("image/*", "application/pdf")));
            check("common(*/*, image/jpeg) == */*",
                    "*/*".equals(GuestAirDrop.common("*/*", "image/jpeg")));

            if (failures > 0) {
                System.err.println(failures + " checks failed");
                System.exit(1);
            }
            System.out.println("AirDropProviderTest: ok");
        } finally {
            deleteRec(tmp);
        }
    }
}
