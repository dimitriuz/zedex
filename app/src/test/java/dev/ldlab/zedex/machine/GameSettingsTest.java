package dev.ldlab.zedex.machine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.ldlab.zedex.FakePreferences;
import dev.ldlab.zedex.input.ControlProfiles;
import dev.ldlab.zedex.storage.Prefs;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Whose value is whose, as games come and go. */
public class GameSettingsTest {

    private FakePreferences preferences;
    private GameSettings settings;

    /** Somebody who has changed a few things: the types are the real ones, a
     *  volume being a string and a joystick an int. */
    @Before
    public void setUp() {
        preferences = new FakePreferences()
                .with(Prefs.KEY_AY_VOLUME, "80")
                .with(Prefs.KEY_JOYSTICK_TYPE, 2)
                .with(Prefs.KEY_BORDER, "slim");
        GameSettings.endSession(preferences);
        settings = new GameSettings(preferences);
    }

    private String ay() {
        return preferences.getString(Prefs.KEY_AY_VOLUME, null);
    }

    private void turnTheAyDown() {
        preferences.edit().putString(Prefs.KEY_AY_VOLUME, "25").apply();
    }

    /** What was changed before pressing save belongs to the game as well:
     *  that is the order anybody does it in. */
    @Test
    public void whatWasChangedBeforeSavingDoesNotBecomeTheUsual() {
        settings.opened(null);
        turnTheAyDown();
        JSONObject own = settings.save();

        settings.opened(null);
        assertEquals("80", ay());
        assertFalse(settings.active());

        assertTrue(settings.opened(own).contains(Prefs.KEY_AY_VOLUME));
        assertEquals("25", ay());
        assertEquals(2, preferences.getInt(Prefs.KEY_JOYSTICK_TYPE, -1));
    }

    @Test
    public void aChangeMadeInAGameWithSettingsGoesWithIt() {
        settings.opened(null);
        JSONObject own = settings.save();
        settings.opened(own);

        turnTheAyDown();
        settings.opened(null);
        assertEquals("80", ay());
    }

    /** Without settings of its own a game is as it has always been. */
    @Test
    public void aChangeMadeInAnyOtherGameStays() {
        settings.opened(null);
        turnTheAyDown();
        assertTrue(settings.opened(null).isEmpty());
        assertEquals("25", ay());
    }

    /** From one game with settings straight to another. */
    @Test
    public void theUsualIsNeverAnotherGames() {
        settings.opened(null);
        turnTheAyDown();
        JSONObject quiet = settings.save();

        settings.opened(null);
        JSONObject plain = settings.save();

        settings.opened(quiet);
        settings.opened(plain);
        assertEquals("80", ay());
        settings.opened(null);
        assertEquals("80", ay());
    }

    /** A setting never touched has no value, and must go back to having none
     *  rather than to a copy of today's default. */
    @Test
    public void whatWasNeverSetIsUnsetAgain() {
        settings.opened(null);
        preferences.edit().putBoolean(Prefs.KEY_USPEECH, true).apply();
        settings.save();

        settings.opened(null);
        assertFalse(preferences.contains(Prefs.KEY_USPEECH));
    }

    @Test
    public void aKilledProcessComesBackToTheUsual() {
        settings.opened(null);
        turnTheAyDown();
        settings.save();

        GameSettings.endSession(preferences);
        assertEquals("80", ay());
        assertFalse(preferences.contains(GameSettings.KEY_USUAL));
    }

    @Test
    public void thePictureIsNobodysButYours() {
        settings.opened(null);
        settings.save();
        preferences.edit().putString(Prefs.KEY_BORDER, "full").apply();

        settings.opened(null);
        assertEquals("full", preferences.getString(Prefs.KEY_BORDER, null));
    }

    /** The list moves between one game and the next; the name does not. */
    @Test
    public void theKeyProfileIsFoundByName() {
        List<ControlProfiles.Profile> profiles =
                new ArrayList<>(ControlProfiles.all(preferences));
        String third = profiles.get(2).name;

        settings.opened(null);
        ControlProfiles.store(preferences, profiles, 2);
        JSONObject own = settings.save();
        settings.opened(null);
        assertEquals(0, ControlProfiles.currentIndex(preferences));

        profiles.remove(1);
        ControlProfiles.store(preferences, profiles, 0);
        settings.opened(own);
        assertEquals(third, ControlProfiles.current(preferences).name);
    }
}
