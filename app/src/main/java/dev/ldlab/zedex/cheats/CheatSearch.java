package dev.ldlab.zedex.cheats;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/**
 * Which byte of memory is the number of lives.
 *
 * Every place in RAM starts out possible. Each search takes a fresh copy of the
 * machine's memory and strikes out the places that do not fit what was said
 * about it: it is this number, it went down, it went up, it has not changed.
 *
 * The copy is what {@code FuseNative.copyRam} answers with - for each bank its
 * number in one byte, then its 16384 bytes. Nothing here touches Fuse, so all
 * of it is tested without a machine.
 */
public final class CheatSearch {

    public static final int BANK = 0x4000;
    private static final int RECORD = BANK + 1;

    /** What has happened to the value since the last search. */
    public enum Change { WENT_DOWN, WENT_UP, SAME }

    /** The memory the last search saw; null before the first. */
    private byte[] last;
    private BitSet possible = new BitSet();

    public boolean started() {
        return last != null;
    }

    public void forget() {
        last = null;
        possible = new BitSet();
    }

    /** Everything is possible: for a number that is not known. */
    public void start(byte[] ram) {
        last = ram;
        possible = new BitSet(ram.length);
        possible.set(0, ram.length);

        // The bank numbers are among the bytes and are not memory.
        for (int at = 0; at < ram.length; at += RECORD) possible.clear(at);
    }

    /** Only the places that hold this number now. Starts a search if there is
     *  not one, or if the machine is no longer the one it was started on. */
    public void keep(byte[] ram, int value) {
        if (!sameMachine(ram)) start(ram);

        for (int at = possible.nextSetBit(0); at >= 0;
                 at = possible.nextSetBit(at + 1)) {
            if ((ram[at] & 0xff) != value) possible.clear(at);
        }

        last = ram;
    }

    /**
     * Only the places whose value moved this way since the last search.
     *
     * Answers false, having changed nothing, when there is nothing to compare
     * with: no search yet, or a machine with other banks than last time.
     */
    public boolean keep(byte[] ram, Change change) {
        if (!sameMachine(ram)) return false;

        for (int at = possible.nextSetBit(0); at >= 0;
                 at = possible.nextSetBit(at + 1)) {
            int by = (ram[at] & 0xff) - (last[at] & 0xff);

            boolean fits = change == Change.WENT_DOWN ? by < 0
                         : change == Change.WENT_UP   ? by > 0
                         : by == 0;

            if (!fits) possible.clear(at);
        }

        last = ram;
        return true;
    }

    public int count() {
        return possible.cardinality();
    }

    /** The first few places left, with the value each held at the last search. */
    public List<Pokes.Poke> found(int most) {
        List<Pokes.Poke> found = new ArrayList<>();

        for (int at = possible.nextSetBit(0); at >= 0 && found.size() < most;
                 at = possible.nextSetBit(at + 1)) {
            int bank = last[at - at % RECORD] & 0xff;

            found.add(Pokes.Poke.inBank("", bank, at % RECORD - 1,
                                        last[at] & 0xff, false));
        }

        return found;
    }

    private boolean sameMachine(byte[] ram) {
        if (last == null || last.length != ram.length) return false;

        for (int at = 0; at < ram.length; at += RECORD) {
            if (ram[at] != last[at]) return false;
        }

        return true;
    }
}
