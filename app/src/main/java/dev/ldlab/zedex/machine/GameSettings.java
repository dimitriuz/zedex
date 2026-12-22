package dev.ldlab.zedex.machine;

import dev.ldlab.zedex.input.ControlProfiles;
import dev.ldlab.zedex.storage.Prefs;

import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * The settings while a game that has its own is loaded.
 *
 * There is one set of preferences and everything reads it: the menus, the
 * settings screen, Fuse's command line. So a game's own settings are put
 * <em>into</em> it, and the user's usual ones are set aside under
 * {@link #KEY_USUAL} until another game is opened. Whatever is changed in the
 * meantime belongs to that game and goes when it does, unless it is saved.
 *
 * <b>{@link #KEY_USUAL} being there is what says so</b>, and it is written in
 * the same edit as the values it makes room for. The process can be killed at
 * any moment, and the next one starts with no game loaded: {@link #endSession}
 * finds the key and puts everything back before anything has read it.
 *
 * Main thread only.
 */
public final class GameSettings {

    /** The user's own, while a game's are in their place. */
    public static final String KEY_USUAL = "usualSettings";

    /** The key profile by name: the preference is an index into a list that
     *  can be added to and removed from between one game and the next. */
    private static final String PROFILE = "profileName";

    /**
     * What a game can have of its own: how the machine runs, sounds and is
     * played. Not the picture, which is about the screen in front of you, and
     * not the DivMMC, which is a card shared by everything on it.
     */
    private static final String[] KEYS = {
        Prefs.KEY_MACHINE, Prefs.KEY_ISSUE2, Prefs.KEY_TURBO,
        Prefs.KEY_SPEED, Prefs.KEY_FAST_FORWARD,
        Prefs.KEY_LOADER, Prefs.KEY_FAST_TAPE, Prefs.KEY_DETECT_LOADER,
        Prefs.KEY_TAPE_SOUND, Prefs.KEY_AUTOLOAD,
        Prefs.KEY_SOUND, Prefs.KEY_AY_VOLUME, Prefs.KEY_AY_STEREO,
        Prefs.KEY_BEEPER_VOLUME, Prefs.KEY_TURBOSOUND,
        Prefs.KEY_USPEECH, Prefs.KEY_USPEECH_VOLUME,
        Prefs.KEY_FULLER, Prefs.KEY_MELODIK,
        Prefs.KEY_JOYSTICK, Prefs.KEY_JOYSTICK_TYPE,
        Prefs.KEY_KEYBOARD, Prefs.KEY_KEYBOARD_SKIN, Prefs.KEY_KEYBOARD_SIZE,
        Prefs.KEY_MOUSE, Prefs.KEY_MOUSE_SENSITIVITY,
    };

    private final SharedPreferences preferences;

    /**
     * How things were when this game was opened, which is what a save sets
     * aside. Not how they are when it is pressed: turning the AY down and then
     * saving is the whole idea, and the quieter AY must not become the usual.
     *
     * Static because the screen can be rebuilt - for a language - with the
     * same game still running.
     */
    private static JSONObject atOpen;

    public GameSettings(SharedPreferences preferences) {
        this.preferences = preferences;
    }

    /** For the start of a process: there is no game loaded, whatever the last
     *  one was doing when it was killed. */
    public static void endSession(SharedPreferences preferences) {
        atOpen = null;
        if (preferences.contains(KEY_USUAL)) {
            new GameSettings(preferences).write(usual(preferences), null);
        }
    }

    /** Whether what is in the preferences now belongs to the game. */
    public boolean active() {
        return preferences.contains(KEY_USUAL);
    }

    /**
     * Another game: the last one's settings go, and this one's come, if it has
     * any.
     *
     * @param own what was saved for it, or null
     * @return the keys whose values are different now
     */
    public Set<String> opened(JSONObject own) {
        JSONObject before = values();

        if (active()) write(usual(preferences), null);
        atOpen = values();
        if (own != null) write(own, atOpen);

        return different(before, values());
    }

    /** From here on what is changed is this game's, and is undone when it is
     *  left. For an answer that is remembered for a game, as well as a save. */
    public void claim() {
        if (active()) return;

        JSONObject usual = atOpen == null ? values() : atOpen;
        preferences.edit().putString(KEY_USUAL, usual.toString()).apply();
    }

    /** What to keep for this game: everything as it is now. */
    public JSONObject save() {
        claim();
        return values();
    }

    // --- in and out of the preferences ---------------------------------------

    private static JSONObject usual(SharedPreferences preferences) {
        try {
            return new JSONObject(preferences.getString(KEY_USUAL, "{}"));
        } catch (JSONException e) {
            // Nothing to go back to. An empty one would reset every setting
            // to its default, so what is there now is the better answer.
            return new GameSettings(preferences).values();
        }
    }

    /**
     * Each value as whatever type it was stored as. The type is not guessed
     * from the key: some numbers here are strings and some are ints, and the
     * wrong getter throws.
     */
    private JSONObject values() {
        Map<String, ?> all = preferences.getAll();
        JSONObject values = new JSONObject();

        try {
            for (String key : KEYS) {
                Object value = all.get(key);
                if (value instanceof Boolean || value instanceof Integer
                        || value instanceof String) {
                    values.put(key, value);
                }
            }
            values.put(PROFILE, ControlProfiles.current(preferences).name);
        } catch (JSONException e) {
            // put() only throws on a NaN.
        }

        return values;
    }

    /** Makes the preferences say this - and removes what it does not mention,
     *  which is a setting nobody had touched. */
    private void write(JSONObject values, JSONObject usual) {
        SharedPreferences.Editor editor = preferences.edit();

        for (String key : KEYS) {
            Object value = values.opt(key);

            if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof String) editor.putString(key, (String) value);
            else editor.remove(key);
        }

        int profile = profileCalled(values.optString(PROFILE, null));
        if (profile >= 0) editor.putInt(ControlProfiles.KEY_CURRENT, profile);

        if (usual == null) editor.remove(KEY_USUAL);
        else editor.putString(KEY_USUAL, usual.toString());

        editor.apply();
    }

    /** -1 for one that has been deleted since, which leaves the choice alone. */
    private int profileCalled(String name) {
        List<ControlProfiles.Profile> profiles = ControlProfiles.all(preferences);

        // The one in use first: two can share a name.
        if (ControlProfiles.current(preferences).name.equals(name)) {
            return ControlProfiles.currentIndex(preferences);
        }
        for (int i = 0; i < profiles.size(); i++) {
            if (profiles.get(i).name.equals(name)) return i;
        }
        return -1;
    }

    private static Set<String> different(JSONObject before, JSONObject after) {
        Set<String> keys = new TreeSet<>();

        for (JSONObject each : new JSONObject[] { before, after }) {
            for (Iterator<String> i = each.keys(); i.hasNext(); ) {
                String key = i.next();
                if (!Objects.equals(before.opt(key), after.opt(key))) keys.add(key);
            }
        }

        return keys;
    }
}
