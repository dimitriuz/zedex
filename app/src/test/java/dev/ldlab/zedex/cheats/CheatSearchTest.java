package dev.ldlab.zedex.cheats;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.ldlab.zedex.FakePreferences;

import org.junit.Test;

import java.util.List;

/** Narrowing memory down to one byte, and keeping what was found. */
public class CheatSearchTest {

    private static final int RECORD = CheatSearch.BANK + 1;

    /** A 48K's three banks, in the order copyRam finds them. */
    private static byte[] ram48() {
        return ram(0, 2, 5);
    }

    private static byte[] ram(int... banks) {
        byte[] ram = new byte[banks.length * RECORD];
        for (int i = 0; i < banks.length; i++) ram[i * RECORD] = (byte) banks[i];
        return ram;
    }

    private static byte[] with(byte[] ram, int record, int offset, int value) {
        byte[] copy = ram.clone();
        copy[record * RECORD + 1 + offset] = (byte) value;
        return copy;
    }

    @Test
    public void countingLivesDownLeavesTheOneThatFollowed() {
        CheatSearch search = new CheatSearch();
        byte[] ram = with(with(ram48(), 1, 100, 3), 2, 7, 3);

        search.keep(ram, 3);
        assertEquals(2, search.count());

        search.keep(with(ram, 1, 100, 2), 2);
        List<Pokes.Poke> found = search.found(10);
        assertEquals(1, found.size());
        assertEquals(2, found.get(0).bank);
        assertEquals(32768 + 100, found.get(0).address);
        assertEquals(2, found.get(0).value);
    }

    /** The bank numbers are in the copy and must never be answers: bank 5's
     *  own number is a 5, and a search for five lives must not find it. */
    @Test
    public void aBankNumberIsNotMemory() {
        CheatSearch search = new CheatSearch();

        search.start(ram48());
        assertEquals(3 * CheatSearch.BANK, search.count());

        search.keep(ram48(), 5);
        assertEquals(0, search.count());
    }

    /** Bytes above 127 are negative in Java and are not less than 1. */
    @Test
    public void directionIsUnsigned() {
        byte[] low = with(ram48(), 0, 0, 1);
        byte[] high = with(ram48(), 0, 0, 200);
        CheatSearch search = new CheatSearch();

        search.start(low);
        assertTrue(search.keep(high, CheatSearch.Change.WENT_UP));
        assertEquals(1, search.count());
        assertEquals(200, search.found(1).get(0).value);

        assertTrue(search.keep(low, CheatSearch.Change.WENT_DOWN));
        assertEquals(1, search.count());
    }

    /** After an exact search too: the comparison is with the last copy, which
     *  is what Fuse's own finder gets wrong. */
    @Test
    public void unchangedComparesWithTheLastSearch() {
        CheatSearch search = new CheatSearch();
        byte[] three = with(ram48(), 0, 9, 3);
        byte[] two = with(ram48(), 0, 9, 2);

        search.start(three);
        search.keep(two, 2);
        assertTrue(search.keep(two, CheatSearch.Change.SAME));
        assertEquals(1, search.count());
    }

    @Test
    public void anotherMachineIsNotComparedWith() {
        CheatSearch search = new CheatSearch();

        assertFalse(search.keep(ram48(), CheatSearch.Change.SAME));

        search.start(ram48());
        assertFalse(search.keep(ram(0, 1, 2, 3, 4, 5, 6, 7),
                                CheatSearch.Change.SAME));
        assertFalse(search.keep(ram(0, 1, 2), CheatSearch.Change.SAME));

        search.keep(with(ram(0, 1, 2), 1, 4, 9), 9);
        assertEquals(1, search.count());
        assertEquals("1:49156, 9", search.found(1).get(0).numbers());
    }

    @Test
    public void aFoundCheatKeepsItsBankAndItsHold() {
        FakePreferences preferences = new FakePreferences();

        Pokes.add(preferences, Pokes.Poke.inBank("Lives", 3, 5, 9, true));
        Pokes.add(preferences, "Typed", 40000, 0);

        Pokes.Poke lives = Pokes.all(preferences).get(0);
        assertEquals(3, lives.bank);
        assertEquals(49157, lives.address);
        assertEquals(3 * CheatSearch.BANK + 5, lives.where());
        assertTrue(lives.held);

        Pokes.Poke typed = Pokes.all(preferences).get(1);
        assertEquals(-1, typed.bank);
        assertFalse(typed.held);
    }

    /** What 1.12 and earlier wrote. */
    @Test
    public void aListFromBeforeBanksStillReads() {
        FakePreferences preferences = new FakePreferences();
        preferences.edit().putString(Pokes.KEY_POKES,
                "[{\"name\":\"Old\",\"address\":44676,\"value\":0}]").apply();

        Pokes.Poke old = Pokes.all(preferences).get(0);
        assertEquals("44676, 0", old.numbers());
        assertEquals(-1, old.bank);
        assertFalse(old.held);
    }
}
