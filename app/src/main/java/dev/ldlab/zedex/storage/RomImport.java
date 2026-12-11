package dev.ldlab.zedex.storage;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Copies ROMs the user brings into the ROM folder, where Fuse looks first.
 *
 * Two screens ask for this: the ROMs panel, when a machine cannot start, and
 * Settings, for the ROMs nothing is missing without - a peripheral's, or the
 * user's own copy of one the app ships. A file of the same name is replaced,
 * which is the point: {@link Storage#installRoms} never overwrites a readable
 * ROM, so whatever arrives here is what Fuse uses from then on.
 *
 * Through the picker rather than a file manager because under scoped storage a
 * file another app writes into this app's folder is invisible to it.
 *
 * Each file is synced before it counts. A ROM is a file nothing rewrites, so
 * one left in the page cache when the phone dies is a zero-byte ROM for good -
 * measured: an emulator killed within a minute of an import came back with
 * both µSpeech ROMs empty, and Fuse refusing them.
 */
public final class RomImport {

    private static final String TAG = "Zedex";
    private static final String ROM_SUFFIX = ".rom";
    private static final String ZIP_SUFFIX = ".zip";

    private RomImport() {
    }

    /** Whether a picked name is worth looking at: a ROM, or a zip of them. */
    public static boolean looksLikeRoms(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(ROM_SUFFIX) || lower.endsWith(ZIP_SUFFIX);
    }

    /**
     * Copies each document in. A zip is unpacked - a set downloaded from
     * archive.org is one, and nobody should need an extractor first - taking
     * its {@code .rom} entries only.
     *
     * @return how many ROMs arrived; one that fails is logged and skipped, and
     *         the rest still come.
     */
    public static int copy(Context context, List<Uri> sources) {
        File directory = Storage.romsDirectory(context);
        directory.mkdirs();

        int copied = 0;
        for (Uri source : sources) {
            String name = Storage.displayName(context, source);

            if (name.toLowerCase(Locale.ROOT).endsWith(ZIP_SUFFIX)) {
                int[] count = { 0 };
                try (InputStream in = context.getContentResolver().openInputStream(source)) {
                    if (in != null) unpack(in, directory, count);
                } catch (IOException | SecurityException e) {
                    // Whatever landed before this stays: a half-unpacked set
                    // is still worth more than none.
                    Log.e(TAG, "cannot unpack " + source, e);
                }
                copied += count[0];
                continue;
            }

            // The last component only, for the same reason as a zip entry's.
            File target = new File(directory, new File(name).getName());

            try (InputStream in = context.getContentResolver().openInputStream(source);
                 FileOutputStream out = new FileOutputStream(target)) {
                if (in == null) continue;

                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                out.getFD().sync();
                copied++;
            } catch (IOException | SecurityException e) {
                Log.e(TAG, "cannot import " + source, e);
                continue;
            }

            settle(target);
        }

        return copied;
    }

    /** What a known ROM is called where Fuse looks for it. */
    private static final String USPEECH = "uspeech.rom";
    private static final String SP0256 = "sp0256-al2.rom";

    /** Every ROM this recognises is exactly this long. */
    private static final int KNOWN_LENGTH = 2048;

    /** The Currah µSpeech's ROM, also passed round as currah.rom. */
    private static final String USPEECH_SHA256 =
            "26d6d54f85925b1bf53121ba49fe99feac494d8189e98c08e377198e081db387";

    /** The SP0256-AL2's allophones as Fuse reads them. */
    private static final String SP0256_SHA256 =
            "98c280fd082169c54081e503dfe7d7d9a6fd46d4ffcc973e199ea0e1d9bc1ac9";

    /**
     * The same allophones with every byte's bits the other way round - the
     * MAME and jzIntv image, which is the one a search finds first, usually as
     * al2.bin. Fuse plays it as a roar that never stops: measured, the output
     * pinned at full scale in both directions for as long as anybody listened,
     * where the right image speaks for a second and goes quiet. Fuse's own bug
     * #506 is somebody meeting exactly this.
     */
    private static final String SP0256_REVERSED_SHA256 =
            "6a4c0cd4aa9ae472ce28109b650680c76f76a53e6d6fd63af6b9bfde801a9e48";

    /**
     * Puts a ROM this recognises by its contents where Fuse will find it, in
     * the form Fuse reads: renamed to the name Fuse asks for, and the reversed
     * SP0256 image turned the right way round. Anything else is left as it
     * arrived. By contents because the names these travel under are nobody's
     * standard, and the bytes are.
     */
    static void settle(File file) {
        if (file.length() != KNOWN_LENGTH) return;

        byte[] image;
        try {
            image = java.nio.file.Files.readAllBytes(file.toPath());
        } catch (IOException e) {
            Log.w(TAG, "cannot read " + file + " back", e);
            return;
        }

        String sha = sha256(image);
        String name;

        if (USPEECH_SHA256.equals(sha)) {
            name = USPEECH;
        } else if (SP0256_SHA256.equals(sha)) {
            name = SP0256;
        } else if (SP0256_REVERSED_SHA256.equals(sha)) {
            name = SP0256;
            reverseBits(image);
            Log.i(TAG, file.getName() + " is the SP0256 image with its bits reversed;"
                       + " turning it round for Fuse");
        } else {
            return;
        }

        File target = new File(file.getParentFile(), name);
        if (target.equals(file) && !SP0256_REVERSED_SHA256.equals(sha)) return;

        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(image);
            out.getFD().sync();
        } catch (IOException e) {
            Log.w(TAG, "cannot write " + target, e);
            return;
        }

        if (!target.equals(file) && !file.delete()) {
            Log.w(TAG, "cannot remove " + file + " after recognising it");
        }
    }

    /**
     * Settles every ROM already in the folder, for the ones that arrived
     * without coming through here - copied in by hand on a build with All
     * files access, or imported before this knew about them.
     */
    public static void settleAll(File directory) {
        File[] files = directory.listFiles();
        if (files == null) return;

        for (File file : files) {
            if (file.isFile()) settle(file);
        }
    }

    /** Turns every byte's bits the other way round, in place: 0x01 is 0x80. */
    static void reverseBits(byte[] image) {
        for (int i = 0; i < image.length; i++) {
            image[i] = (byte) (Integer.reverse(image[i] & 0xff) >>> 24);
        }
    }

    private static String sha256(byte[] data) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            // Every Android has SHA-256; without it nothing is recognised,
            // which is the same as nothing being known.
            return "";
        }
    }

    /**
     * Takes the ROMs out of a zip and ignores everything else in it.
     *
     * {@code copied[0]} counts as it goes rather than being returned, so a
     * caller that catches out of here still knows how many arrived.
     */
    public static void unpack(InputStream source, File directory, int[] copied)
            throws IOException {

        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(source))) {
            ZipEntry entry;

            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;

                // The last component only. Entries carry directories, and a
                // crafted one can carry ../ as easily.
                String name = new File(entry.getName()).getName();
                if (!name.toLowerCase(Locale.ROOT).endsWith(ROM_SUFFIX)) continue;

                File target = new File(directory, name);
                try (FileOutputStream out = new FileOutputStream(target)) {
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = zip.read(buffer)) != -1) out.write(buffer, 0, read);
                    out.getFD().sync();
                }
                copied[0]++;
                settle(target);
            }
        }
    }
}
