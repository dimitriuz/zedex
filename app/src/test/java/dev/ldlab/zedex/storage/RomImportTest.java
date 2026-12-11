package dev.ldlab.zedex.storage;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;

/**
 * What {@link RomImport#settle} does to files it does not know, and the bit
 * reversal it applies to the one it does.
 *
 * The recognition itself is by SHA-256 of three real ROM images, none of which
 * the repository may carry - so that half is checked on a device with the
 * images in hand, not here. What is checked here is everything that must hold
 * whatever the images are: an unknown file is never touched, renamed or
 * deleted, and the reversal is the one the SP0256 needs.
 */
public class RomImportTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void reversesEveryBitOfEveryByte() {
        byte[] image = { 0x01, (byte) 0x80, 0x0f, (byte) 0xf0, 0x12, 0x00, (byte) 0xff };
        RomImport.reverseBits(image);
        assertArrayEquals(new byte[] { (byte) 0x80, 0x01, (byte) 0xf0, 0x0f, 0x48, 0x00,
                                       (byte) 0xff }, image);
    }

    @Test
    public void reversingTwiceGivesBackTheImage() {
        byte[] image = new byte[256];
        for (int i = 0; i < image.length; i++) image[i] = (byte) i;
        byte[] copy = image.clone();

        RomImport.reverseBits(copy);
        RomImport.reverseBits(copy);

        assertArrayEquals(image, copy);
    }

    /** The length the known ROMs have, holding nothing any of them is. */
    @Test
    public void anUnknownRomOfTheKnownLengthIsLeftAlone() throws Exception {
        File rom = folder.newFile("mine.rom");
        byte[] image = new byte[2048];
        for (int i = 0; i < image.length; i++) image[i] = (byte) (i * 7);
        Files.write(rom.toPath(), image);

        RomImport.settle(rom);

        assertTrue(rom.isFile());
        assertArrayEquals(image, Files.readAllBytes(rom.toPath()));
        assertEquals(1, folder.getRoot().list().length);
    }

    @Test
    public void aFileOfAnotherLengthIsNotEvenRead() throws Exception {
        File rom = folder.newFile("48.rom");
        byte[] image = new byte[16384];
        Files.write(rom.toPath(), image);

        RomImport.settleAll(folder.getRoot());

        assertArrayEquals(image, Files.readAllBytes(rom.toPath()));
        assertEquals(1, folder.getRoot().list().length);
    }
}
