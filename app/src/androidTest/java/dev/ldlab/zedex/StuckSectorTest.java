package dev.ldlab.zedex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;

import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * A +3 loader that will not take a bad sector for an answer, and the question
 * that lets somebody past it.
 *
 * Found on <em>Rescate Atl&aacute;ntida</em>, whose dump has one worn sector
 * and whose loader retries it for ever. The disk here is made up to do the
 * same: a boot sector that reads track 1 sector 1 until the controller says it
 * came clean, then says what it got in the border.
 *
 * <ul>
 * <li>green - the sector read, and every byte is from the first copy stored
 * <li>red - it read, but with something else in it
 * <li>cyan - the loader gave up
 * </ul>
 */
@RunWith(AndroidJUnit4.class)
public class StuckSectorTest {

    private static final int GREEN = 4;
    private static final int CYAN = 5;

    private static final int TRACKS = 40;
    private static final int SECTORS = 9;
    private static final int SIZE = 512;

    /** Tries before the loader gives up, or 0 for never. */
    private static final int FOR_EVER = 0;
    private static final int LIKE_A_PROTECTION = 6;

    /** Where in the boot sector that number goes, and where its code starts. */
    private static final int TRIES_AT = 0xd5;
    private static final int CODE_AT = 0x10;

    /** The jump out when the tries are used up, in the code. */
    private static final int GIVE_UP_AT = 23;

    /**
     * Runs at 0xfe10, in the all-RAM paging the +3 boots a disk with. Motor
     * on and a wait for it; then, until the tries run out: recalibrate, seek
     * to 1, READ DATA of sector 1 alone, and round again unless ST1 has its
     * top bit - end of cylinder, which on a +3 is what a good read ends with.
     * Then 512 bytes compared with 0xa5.
     */
    private static final String CODE =
            "f33100fe01fd1f3e0fed791100001b7ab320fb21d5fe35ca"
          + "7afe21c6fe0602cd80fecd93fe21c8fe0603cd80fecd93fe"
          + "21cbfe0609cd80fe210080cda9fe210090cda9fe3a019087"
          + "d223fe2100803ea50600bec275fe2310f9bec275fe2310f9"
          + "3e04c37cfe3e02c37cfe3e05d3fe18fec501fd2fed788730"
          + "fb063f7eed7923c110eec921d4fe0601cd80fe211090cda9"
          + "fe3a1090e62028ebc901fd2fed788730fbf0e64057063fed"
          + "787723062fed78e62007ba28e4c907000f00014600010001"
          + "02012aff0800";

    private final Emulator emulator = new Emulator();

    private String title;
    private String ignore;
    private String keep;
    private File image;

    @Before
    public void setUp() {
        emulator.useDataFolder();
        emulator.launch();
        assumeFalse("no ROMs in " + emulator.romFolder(), emulator.needsRoms());

        title = emulator.context().getString(R.string.disk_stuck_title);
        ignore = emulator.context().getString(R.string.disk_stuck_ignore);
        keep = emulator.context().getString(R.string.disk_stuck_keep);
    }

    /** The disk is what holds the answer, so it must not outlive the test. */
    @After
    public void takeTheDiskOut() {
        emulator.tapIfPresent(keep);

        for (int id : FuseNative.driveIds()) FuseNative.ejectDisk(id >> 8, id & 0xff);
        if (image != null) image.delete();
    }

    @Test
    public void ignoringTheErrorLoadsTheFirstCopy() throws IOException {
        open(FOR_EVER);
        awaitQuestion();

        emulator.tap(ignore);

        assertTrue("the loader never got its sector", awaitBorder(GREEN));
        assertEquals("still stuck", 0, FuseNative.stuckSector());
    }

    @Test
    public void keepTryingIsAskedOnceAndChangesNothing() throws IOException {
        open(FOR_EVER);
        awaitQuestion();

        emulator.tap(keep);
        SystemClock.sleep(12 * Emulator.SECOND);   // many more than twenty tries

        assertEquals("asked again about the same disk", 0, FuseNative.stuckSector());
        assertFalse("the dialog came back", emulator.tapIfPresent(keep));
        assertFalse("a sector left failing read", emulator.borderColour() == GREEN);
    }

    /** A protection reads its bad sector a few times and expects it bad. */
    @Test
    public void aLoaderThatGivesUpIsNeverAskedAbout() throws IOException {
        open(LIKE_A_PROTECTION);

        assertTrue("the loader never gave up", awaitBorder(CYAN));
        assertEquals(0, FuseNative.stuckSector());
        assertFalse("asked about a protection", emulator.tapIfPresent(keep));
    }

    private void awaitQuestion() {
        long until = SystemClock.uptimeMillis() + 60 * Emulator.SECOND;
        int stuck = 0;

        while (stuck == 0 && SystemClock.uptimeMillis() < until) {
            SystemClock.sleep(100);
            stuck = FuseNative.stuckSector();
        }

        assertEquals("track", 1, FuseNative.stuckTrack(stuck));
        assertEquals("sector", 1, FuseNative.stuckId(stuck));
        assertTrue("no dialog titled " + title, emulator.isShowing(title));
    }

    private boolean awaitBorder(int colour) {
        long until = SystemClock.uptimeMillis() + 45 * Emulator.SECOND;

        while (SystemClock.uptimeMillis() < until) {
            if (emulator.borderColour() == colour) return true;
            SystemClock.sleep(250);
        }
        return false;
    }

    private void open(int tries) throws IOException {
        image = new File(emulator.context().getCacheDir(), "uitest-stuck.dsk");
        Files.write(image.toPath(), disk(tries));
        emulator.open(image);
    }

    /** An extended CPC image, track 1 sector 1 stored as three reads that
     *  disagree - which is how a dump records a sector it could not get. */
    private static byte[] disk(int tries) throws IOException {
        byte[] header = new byte[256];
        put(header, 0, "EXTENDED CPC DSK File\r\nDisk-Info\r\n");
        header[0x30] = TRACKS;
        header[0x31] = 1;

        ByteArrayOutputStream tracks = new ByteArrayOutputStream();
        for (int track = 0; track < TRACKS; track++) {
            byte[] made = track(track, tries);
            header[0x34 + track] = (byte) (made.length >> 8);
            tracks.write(made);
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(header);
        tracks.writeTo(out);
        return out.toByteArray();
    }

    private static byte[] track(int track, int tries) throws IOException {
        byte[] header = new byte[256];
        put(header, 0, "Track-Info\r\n");
        header[0x10] = (byte) track;
        header[0x14] = 2;
        header[0x15] = SECTORS;
        header[0x16] = 0x2a;
        header[0x17] = (byte) 0xe5;

        ByteArrayOutputStream data = new ByteArrayOutputStream();
        for (int sector = 0; sector < SECTORS; sector++) {
            boolean bad = track == 1 && sector == 0;
            int length = bad ? 3 * SIZE : SIZE;
            int at = 0x18 + 8 * sector;

            header[at] = (byte) track;
            header[at + 2] = (byte) (sector + 1);
            header[at + 3] = 2;
            header[at + 4] = (byte) (bad ? 0x20 : 0);   // ST1: data error
            header[at + 5] = (byte) (bad ? 0x20 : 0);   // ST2: in the data
            header[at + 7] = (byte) (length >> 8);

            if (bad) {
                data.write(filled(0xa5));
                data.write(filled(0x5a));
                data.write(filled(0x3c));
            } else if (track == 0 && sector == 0) {
                data.write(boot(tries));
            } else {
                data.write(filled(0xe5));
            }
        }

        // A track is a whole number of 256 byte pages, its header included.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(header);
        data.writeTo(out);
        return out.toByteArray();
    }

    /** The disk's own description, the code, and the byte that brings the
     *  whole sector to 3 modulo 256 - which is what makes it bootable. */
    private static byte[] boot(int tries) {
        byte[] sector = filled(0xe5);
        byte[] about = { 0, 0, TRACKS, SECTORS, 2, 1, 3, 2, 0x2a, 0x52,
                         0, 0, 0, 0, 0, 0 };
        System.arraycopy(about, 0, sector, 0, about.length);

        for (int i = 0; i < CODE.length() / 2; i++) {
            sector[CODE_AT + i] =
                    (byte) Integer.parseInt(CODE.substring(2 * i, 2 * i + 2), 16);
        }
        sector[TRIES_AT] = (byte) tries;

        // Never means never. A count of 256 is gone in five seconds, since a
        // try here does not wait for the disk to turn, and the dialog can be up
        // for longer than that before anything taps it.
        if (tries == FOR_EVER) {
            Arrays.fill(sector, CODE_AT + GIVE_UP_AT, CODE_AT + GIVE_UP_AT + 3, (byte) 0);
        }

        int sum = 0;
        for (byte b : sector) sum += b;
        sector[15] = (byte) (3 - sum);
        return sector;
    }

    private static byte[] filled(int value) {
        byte[] sector = new byte[SIZE];
        Arrays.fill(sector, (byte) value);
        return sector;
    }

    private static void put(byte[] into, int at, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(bytes, 0, into, at, bytes.length);
    }
}
