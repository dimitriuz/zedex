package dev.ldlab.zedex.cheats;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Pokes worth keeping: a name, an address and a value.
 *
 * A poke is one byte written into the machine's memory, and the ones people
 * collect are cheats — infinite lives, no collisions, a level to start on. They
 * are worth a list because a poke is useless unless you can find it again a week
 * later, and worth a *name* because "44676, 0" is not something anyone remembers.
 *
 * Nothing is applied by being on the list. A stored poke is a thing to press, so
 * loading a game and pressing it is the whole flow, and the same poke can be
 * applied again after a reset without typing it out.
 *
 * Stored as JSON in the preferences, like the key profiles and the hotkeys —
 * {@code org.json} comes with the framework, so it costs no dependency.
 */
public final class Pokes {

    private Pokes() {
    }

    public static final String KEY_POKES = "pokes";

    /** One poke. Immutable; the list is rewritten rather than edited. */
    public static final class Poke {
        public final String name;
        public final int address;
        public final int value;

        /** The RAM bank it belongs in, or -1 for one typed as an address, which
         *  goes wherever that address points when it is used. */
        public final int bank;

        /** Kept at the value rather than set to it once. Only with a bank. */
        public final boolean held;

        public Poke(String name, int address, int value) {
            this(name, address, value, -1, false);
        }

        private Poke(String name, int address, int value, int bank, boolean held) {
            this.name = name;
            this.address = address;
            this.value = value;
            this.bank = bank;
            this.held = held;
        }

        /** One in a bank, with the address that bank is normally seen at: 5 and
         *  2 have places of their own, and the rest take turns at the top. */
        public static Poke inBank(String name, int bank, int offset, int value,
                                  boolean held) {
            int base = bank == 5 ? 0x4000 : bank == 2 ? 0x8000 : 0xc000;

            return new Poke(name, base + offset, value, bank, held);
        }

        public Poke called(String name) {
            return new Poke(name, address, value, bank, held);
        }

        /** What FuseNative's bank calls take; only for one that has a bank. */
        public int where() {
            return bank * CheatSearch.BANK + address % CheatSearch.BANK;
        }

        /** "44676, 0" — the two numbers as every poke list in the world has
         *  them, and "3:49152, 0" for a bank the address alone does not say. */
        public String numbers() {
            boolean plain = bank < 0 || bank == 5 || bank == 2 || bank == 0;

            return (plain ? "" : bank + ":") + address + ", " + value;
        }
    }

    /** Every stored poke, oldest first; never null. */
    public static List<Poke> all(SharedPreferences preferences) {
        List<Poke> pokes = new ArrayList<>();
        String stored = preferences.getString(KEY_POKES, null);

        if (stored == null) return pokes;

        try {
            JSONArray array = new JSONArray(stored);

            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.getJSONObject(i);

                pokes.add(new Poke(object.optString("name", "?"),
                                   object.optInt("address", -1),
                                   object.optInt("value", -1),
                                   object.optInt("bank", -1),
                                   object.optBoolean("held", false)));
            }
        } catch (JSONException e) {
            // A list that will not parse is a list nobody can fix from here; an
            // empty one at least lets a poke be added again.
            pokes.clear();
        }

        return pokes;
    }

    public static void add(SharedPreferences preferences, String name,
                    int address, int value) {
        add(preferences, new Poke(name, address, value));
    }

    public static void add(SharedPreferences preferences, Poke poke) {
        List<Poke> pokes = all(preferences);

        pokes.add(poke);
        store(preferences, pokes);
    }

    public static void remove(SharedPreferences preferences, int index) {
        List<Poke> pokes = all(preferences);

        if (index < 0 || index >= pokes.size()) return;

        pokes.remove(index);
        store(preferences, pokes);
    }

    private static void store(SharedPreferences preferences, List<Poke> pokes) {
        JSONArray array = new JSONArray();

        try {
            for (Poke poke : pokes) {
                JSONObject object = new JSONObject();

                object.put("name", poke.name);
                object.put("address", poke.address);
                object.put("value", poke.value);
                if (poke.bank >= 0) object.put("bank", poke.bank);
                if (poke.held) object.put("held", true);
                array.put(object);
            }
        } catch (JSONException e) {
            // put() only throws on a NaN, and there are no doubles here.
            return;
        }

        preferences.edit().putString(KEY_POKES, array.toString()).apply();
    }

    /**
     * A number as a poke list writes them: decimal, or hexadecimal behind
     * {@code 0x}, {@code $} or {@code #}. Returns -1 for anything else, which is
     * every empty field and every typo.
     */
    public static int number(String text, int most) {
        if (text == null) return -1;

        String trimmed = text.trim();
        int radix = 10;

        if (trimmed.startsWith("0x") || trimmed.startsWith("0X")) {
            trimmed = trimmed.substring(2);
            radix = 16;
        } else if (trimmed.startsWith("$") || trimmed.startsWith("#")) {
            trimmed = trimmed.substring(1);
            radix = 16;
        }

        try {
            int value = Integer.parseInt(trimmed, radix);
            return value >= 0 && value <= most ? value : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
