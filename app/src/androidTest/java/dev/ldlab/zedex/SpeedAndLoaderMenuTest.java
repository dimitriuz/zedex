package dev.ldlab.zedex;

import dev.ldlab.zedex.storage.Prefs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeFalse;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Speed, fast loading and the two controls settings, reached from ☰ rather
 * than Settings.
 *
 * Each asserts the stored setting, which Settings reads too - so a pass here is
 * the two screens agreeing about one value, not merely a row that was tapped.
 * What is on the rows is the stored value of that moment, asserted through the
 * rows' own words so a label that stopped following the setting fails here.
 */
@RunWith(AndroidJUnit4.class)
public class SpeedAndLoaderMenuTest {

    private final Emulator emulator = new Emulator();
    private SharedPreferences preferences;
    private String speed;
    private String loader;
    private String hide;
    private String size;
    private String fastForward;
    private boolean mouse;

    @Before
    public void setUp() {
        emulator.useDataFolder();
        preferences = emulator.context().getSharedPreferences(Prefs.PREFS, Context.MODE_PRIVATE);

        speed = preferences.getString(Prefs.KEY_SPEED, null);
        loader = preferences.getString(Prefs.KEY_LOADER, null);
        hide = preferences.getString(Prefs.KEY_HIDE_CONTROLS, null);
        size = preferences.getString(Prefs.KEY_KEYBOARD_SIZE, null);
        fastForward = preferences.getString(Prefs.KEY_FAST_FORWARD, null);
        mouse = preferences.getBoolean(Prefs.KEY_MOUSE, false);

        // Known starting points, written before the launch so the rows read them.
        preferences.edit()
                .putString(Prefs.KEY_SPEED, "100")
                .putString(Prefs.KEY_LOADER, "turbo")
                .putString(Prefs.KEY_HIDE_CONTROLS, "0")
                .putString(Prefs.KEY_KEYBOARD_SIZE, "0")
                .putString(Prefs.KEY_FAST_FORWARD, "500")
                .putBoolean(Prefs.KEY_MOUSE, false)
                .commit();

        emulator.launch();
        assumeFalse("no ROMs in " + emulator.romFolder(), emulator.needsRoms());
    }

    @After
    public void putItBack() {
        SharedPreferences.Editor edit = preferences.edit();

        put(edit, Prefs.KEY_SPEED, speed);
        put(edit, Prefs.KEY_LOADER, loader);
        put(edit, Prefs.KEY_HIDE_CONTROLS, hide);
        put(edit, Prefs.KEY_KEYBOARD_SIZE, size);
        put(edit, Prefs.KEY_FAST_FORWARD, fastForward);
        edit.putBoolean(Prefs.KEY_MOUSE, mouse);
        edit.commit();
    }

    private static void put(SharedPreferences.Editor edit, String key, String value) {
        if (value == null) edit.remove(key); else edit.putString(key, value);
    }

    @Test
    public void aSpeedFromTheListIsStoredAndTheRowFollowsIt() {
        emulator.menu("Machine", "Speed: 100%", "150%");
        assertEquals("150", preferences.getString(Prefs.KEY_SPEED, null));

        // The label is the setting, not what it was when the menu was built.
        emulator.menu("Machine");
        emulator.tap("Speed: 150%");
    }

    /** The reason the request was made: 200 is too fast and 100 too slow. */
    @Test
    public void aSpeedTypedInIsStoredAsTyped() {
        emulator.menu("Machine", "Speed: 100%");
        emulator.enterText("120");
        emulator.tap("Set this speed");

        assertEquals("120", preferences.getString(Prefs.KEY_SPEED, null));
    }

    @Test
    public void aSpeedOutOfRangeIsRefusedAndNothingIsStored() {
        emulator.menu("Machine", "Speed: 100%");
        emulator.enterText("5000");
        emulator.tap("Set this speed");

        assertEquals("100", preferences.getString(Prefs.KEY_SPEED, null));
    }

    @Test
    public void theLoaderCanBeTurnedOffAndBackWithoutLeavingTheGame() {
        emulator.menu("Machine", "Fast loading: Turbo", "Off");
        assertEquals("off", preferences.getString(Prefs.KEY_LOADER, null));

        emulator.menu("Machine", "Fast loading: Off", "Safe");
        assertEquals("safe", preferences.getString(Prefs.KEY_LOADER, null));
    }

    @Test
    public void controlsHasTheTwoSettingsThatWereOnlyInSettings() {
        emulator.menu("Controls", "Joystick", "Hide when idle: Never", "After 5 seconds");
        assertEquals("5", preferences.getString(Prefs.KEY_HIDE_CONTROLS, null));

        emulator.menu("Controls", "Keyboard", "Keyboard size: Standard", "Large");
        assertEquals("1", preferences.getString(Prefs.KEY_KEYBOARD_SIZE, null));
    }

    /** Fast forward was a fixed 500; now it is a setting, reachable from here. */
    @Test
    public void fastForwardSpeedCanBeChosenFromTheMenu() {
        emulator.menu("Machine", "Fast forward: 500%", "200%");
        assertEquals("200", preferences.getString(Prefs.KEY_FAST_FORWARD, null));

        emulator.menu("Machine");
        emulator.tap("Fast forward: 200%");
    }

    /**
     * The mouse used to be switchable only from the machine's own menus, so a
     * machine that would not start left no way to turn it off. Settings has the
     * switch now, and it writes the same key the menu does.
     */
    @Test
    public void theMouseCanBeSwitchedOnFromSettings() {
        emulator.menu("Settings");
        emulator.tap("Controls");
        emulator.tap("Kempston mouse");

        assertEquals(true, preferences.getBoolean(Prefs.KEY_MOUSE, false));
    }
}
