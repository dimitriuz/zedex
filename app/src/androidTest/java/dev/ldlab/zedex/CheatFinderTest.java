package dev.ldlab.zedex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.EditText;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiObject2;

import dev.ldlab.zedex.cheats.CheatSearch;
import dev.ldlab.zedex.cheats.Pokes;
import dev.ldlab.zedex.storage.Prefs;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.util.List;

/**
 * Finding a cheat by searching memory, and holding it.
 *
 * The game is a BASIC program with its lives at LIVES, copied there from
 * WANTED on every turn - so the test can take a life by poking WANTED, and a
 * value poked into LIVES once is gone a moment later. Green means the program
 * found HELD there after waiting some frames, which only a hold can manage.
 */
@RunWith(AndroidJUnit4.class)
public class CheatFinderTest {

    private static final int LIVES = 32768;
    private static final int WANTED = 32769;
    private static final int HELD = 99;

    private static final int GREEN = 4;
    private static final int RED = 2;

    private static final TapeProgram GAME = new TapeProgram()
            .line(10, "CLEAR 32767")
            .line(20, "POKE " + WANTED + ",77")
            .line(30, "POKE " + LIVES + ",PEEK " + WANTED)
            .line(40, "PAUSE 5")
            .line(50, "IF PEEK " + LIVES + "=" + HELD + " THEN BORDER 4")
            .line(60, "IF PEEK " + LIVES + "<>" + HELD + " THEN BORDER 2")
            .line(70, "GO TO 30")
            .startingAt(10);

    private final Emulator emulator = new Emulator();

    @Before
    public void setUp() {
        emulator.useDataFolder();
        emulator.launch();
        assumeFalse("no ROMs in " + emulator.romFolder(), emulator.needsRoms());
        forgetStoredPokes();
    }

    @After
    public void tearDown() {
        forgetStoredPokes();
        for (int i = 0, held[] = FuseNative.heldBytes(); i < held.length; i += 2) {
            FuseNative.hold(held[i], -1);
        }
    }

    /** The whole of it: search, lose a life, search, hold what is left, save
     *  it, and have a reset let go. */
    @Test
    public void aSearchFindsTheLivesAndAHoldKeepsThem() {
        runTheGame();
        assertEquals("nothing is held yet", RED, emulator.borderColour());

        searchFor(77);
        FuseNative.poke(WANTED, 76);
        emulator.idle(Emulator.SECOND);
        searchFor(76);

        String found = LIVES + ", 76";
        assertTrue("the lives were not found", emulator.isShowing(found));

        emulator.tap(found);
        fillIn(0, String.valueOf(HELD));
        emulator.tap("Hold it there");
        emulator.idle(Emulator.SECOND);

        assertEquals("the value was not held", GREEN, emulator.borderColour());

        // It is on the first page, and that is where it is let go.
        emulator.menu("Pokes", LIVES + ", " + HELD);
        emulator.idle(Emulator.SECOND);
        assertEquals("nothing should be held", 0, FuseNative.heldBytes().length);
        assertEquals("the game did not get its lives back",
                     RED, emulator.borderColour());

        // Kept, this time. The search is still where it was.
        emulator.menu("Pokes", "Find a cheat", found);
        fillIn(0, String.valueOf(HELD));
        fillIn(1, "uitest");
        emulator.tap("Save, to hold it");

        List<Pokes.Poke> stored = Pokes.all(preferences());
        assertEquals("the cheat was not stored", 1, stored.size());
        assertEquals(LIVES, stored.get(0).address);
        assertEquals(HELD, stored.get(0).value);
        assertTrue("it was not stored as a hold", stored.get(0).held);
        assertEquals("saving alone should apply nothing",
                     0, FuseNative.heldBytes().length);

        emulator.menu("Pokes", "uitest");
        emulator.idle(Emulator.SECOND);
        assertEquals("the stored cheat did not hold",
                     GREEN, emulator.borderColour());

        emulator.menu("Machine", "Reset", "Reset");
        emulator.idle(Emulator.SECOND);
        assertEquals("a reset did not let go",
                     0, FuseNative.heldBytes().length);
    }

    /** A bank is written whether or not it is paged in, and a copy has every
     *  bank the machine has - 5 included, which on a 48K is not among the
     *  first three. */
    @Test
    public void theCopyHasWhatWasWrittenToEachBank() {
        byte[] before = FuseNative.copyRam();
        assertNotNull("the machine did not answer", before);

        int record = CheatSearch.BANK + 1;
        int banks = before.length / record;
        assertEquals(0, before.length % record);
        assertTrue("only " + banks + " banks", banks >= 3);

        // An offset near the top of a bank, and only the banks that are not
        // the ones BASIC keeps its workspace in.
        boolean five = false;
        for (int i = 0; i < banks; i++) {
            int bank = before[i * record];
            five |= bank == 5;
            if (bank != 5) FuseNative.pokeBank(bank * CheatSearch.BANK + 8000,
                                               100 + bank);
        }
        assertTrue("bank 5 is missing", five);

        byte[] after = FuseNative.copyRam();
        for (int i = 0; i < banks; i++) {
            int bank = after[i * record];
            if (bank != 5) assertEquals("bank " + bank, 100 + bank,
                                        after[i * record + 1 + 8000]);
        }
    }

    /** A 48K's three banks are 5, 2 and 0. Fuse's own finder looks at the first
     *  three by number and so never sees 16384 to 32767. */
    @Test
    public void a48KIsCopiedWhole() {
        String[] ids = FuseNative.machineIds();
        int before = FuseNative.currentMachine();
        int wanted = java.util.Arrays.asList(ids).indexOf("48");
        assertTrue("Fuse has no 48K", wanted >= 0);

        try {
            select(wanted);

            byte[] ram = FuseNative.copyRam();
            assertNotNull("the machine did not answer", ram);

            int record = CheatSearch.BANK + 1;
            assertEquals(3 * record, ram.length);
            assertEquals(0, ram[0]);
            assertEquals(2, ram[record]);
            assertEquals(5, ram[2 * record]);
        } finally {
            select(before);
        }
    }

    private void select(int machine) {
        FuseNative.selectMachine(machine);
        for (int waited = 0; waited < 10 * Emulator.SECOND; waited += 250) {
            emulator.idle(250);
            if (FuseNative.currentMachine() == machine) return;
        }
        throw new AssertionError("the machine never changed to " + machine);
    }

    /** Pausing is how somebody stops to count, so a search has to work then. */
    @Test
    public void aPausedMachineStillAnswers() {
        FuseNative.setPaused(true);
        try {
            emulator.idle(500);
            assertNotNull(FuseNative.copyRam());
        } finally {
            FuseNative.setPaused(false);
        }
    }

    // --- odds and ends -------------------------------------------------------

    private void searchFor(int value) {
        emulator.menu("Pokes", "Find a cheat");
        fillIn(0, String.valueOf(value));
        emulator.tap("Search");
        emulator.idle(Emulator.SECOND);
    }

    private void fillIn(int index, String text) {
        List<UiObject2> fields =
                emulator.device().findObjects(By.clazz(EditText.class));

        assertTrue("expected at least " + (index + 1) + " fields, found "
                   + fields.size(), fields.size() > index);
        fields.get(index).setText(text);
    }

    private void runTheGame() {
        emulator.menu("Machine", "Reset", "Reset");
        emulator.idle(Emulator.BOOT);

        File tape = new File(emulator.context().getCacheDir(), "lives.tap");
        try {
            GAME.writeTo(tape, "lives");
        } catch (IOException e) {
            throw new AssertionError("could not write " + tape, e);
        }

        emulator.open(tape);
        emulator.idle(4 * Emulator.SECOND);
    }

    private SharedPreferences preferences() {
        return emulator.context().getSharedPreferences(
                Prefs.PREFS, Context.MODE_PRIVATE);
    }

    private void forgetStoredPokes() {
        preferences().edit().remove(Pokes.KEY_POKES).commit();
    }
}
