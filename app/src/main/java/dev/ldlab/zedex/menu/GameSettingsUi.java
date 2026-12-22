package dev.ldlab.zedex.menu;

import dev.ldlab.zedex.FuseNative;
import dev.ldlab.zedex.R;
import dev.ldlab.zedex.library.Setup;
import dev.ldlab.zedex.machine.FuseSettings;
import dev.ldlab.zedex.machine.GameSettings;
import dev.ldlab.zedex.machine.Machine;
import dev.ldlab.zedex.storage.Prefs;
import dev.ldlab.zedex.view.EmulatorLayout;
import dev.ldlab.zedex.view.Rows;

import android.app.Activity;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.Arrays;
import java.util.Set;

/**
 * A game's own settings: the rows that save and forget them, and making them
 * happen when the game is opened. {@link GameSettings} is which values are
 * whose; {@link Setup} is the file they are kept in.
 *
 * <b>Opening the game again is part of it.</b> The file is already loading by
 * the time anybody knows which game it is, and a machine or a speech unit is
 * changed by a reset, which throws that away - the same bargain {@link SetupUi}
 * makes, and for the same reason.
 */
public final class GameSettingsUi {

    /** A machine change settling; see {@link SetupUi}, which waits the same. */
    private static final long SETTLE_MS = 600;

    /** Plugged in and pulled out by a reset. */
    private static final String[] HARDWARE = {
        Prefs.KEY_USPEECH, Prefs.KEY_FULLER, Prefs.KEY_MELODIK,
    };

    public interface Host {
        void note(int message, Object... arguments);

        /** Open the game that is loaded, again, without asking anything. */
        void reopenCurrentGame();

        /** The size of the picture and the keyboard, which the screen owns. */
        void applyScale();
    }

    private final Activity activity;
    private final SharedPreferences preferences;
    private final Machine machine;
    private final ControlsUi controls;
    private final EmulatorLayout layout;
    private final Host host;
    private final GameSettings settings;

    public GameSettingsUi(Activity activity, SharedPreferences preferences,
                          Machine machine, ControlsUi controls,
                          EmulatorLayout layout, Host host) {
        this.activity = activity;
        this.preferences = preferences;
        this.machine = machine;
        this.controls = controls;
        this.layout = layout;
        this.host = host;
        this.settings = new GameSettings(preferences);
    }

    /** @param path the game loaded, or null for one that cannot be told again
     *              the next time it is opened, which has nothing to offer */
    public void fill(Rows rows, String path) {
        if (path == null) return;

        rows.rule();
        rows.item(R.drawable.ic_save, activity.getString(R.string.game_settings_save),
                  () -> save(path));

        if (Setup.settings(activity, path) != null) {
            rows.item(R.drawable.ic_trash,
                      activity.getString(R.string.game_settings_forget),
                      () -> forget(path));
        }
    }

    private void save(String path) {
        // What is running, which is not always what was chosen: a disk brings
        // its own machine. Set aside first, so that writing it down does not
        // make this game's machine the usual one.
        settings.claim();
        machine.remember();

        Setup.rememberSettings(activity, path, settings.save());
        host.note(R.string.game_settings_saved);
    }

    private void forget(String path) {
        Setup.rememberSettings(activity, path, null);
        host.note(R.string.game_settings_forgotten);
    }

    /** What is changed from here on is this game's; see {@link SetupUi}. */
    public void claim() {
        settings.claim();
    }

    /**
     * A game has been opened: the last one's settings go and its own come.
     *
     * Not to be told about one of the app's own reopens, which is the same
     * game with whatever has been changed since.
     *
     * @return whether the game is about to be opened again
     */
    public boolean opened(String path) {
        boolean leaving = settings.active();
        JSONObject own = Setup.settings(activity, path);
        Set<String> changed = settings.opened(own);

        for (String key : changed) FuseSettings.push(preferences, key);
        if (!changed.isEmpty()) applyToTheScreen();

        if (own != null) host.note(R.string.game_settings_applied);

        // A game with nothing of its own keeps whatever machine it brought or
        // found, as it always has - unless it found the last game's.
        boolean again = (own != null || leaving) && selectMachine();

        for (String key : HARDWARE) again |= changed.contains(key);

        if (again) {
            activity.getWindow().getDecorView().postDelayed(
                    host::reopenCurrentGame, SETTLE_MS);
        }
        return again;
    }

    private boolean selectMachine() {
        int wanted = Arrays.asList(FuseNative.machineIds())
                .indexOf(Machine.chosen(preferences));

        if (wanted < 0 || wanted == FuseNative.currentMachine()) return false;

        FuseNative.selectMachine(wanted);
        return true;
    }

    /** The half Fuse does not hold. */
    private void applyToTheScreen() {
        controls.chooseJoystickType(controls.joystickType());
        controls.applyKeyboard();
        controls.applyMouse();

        layout.setJoystickVisible(preferences.getBoolean(Prefs.KEY_JOYSTICK, true));
        layout.setKeyboardVisible(preferences.getBoolean(Prefs.KEY_KEYBOARD, true));
        host.applyScale();
        layout.post(controls::applySystemKeyboard);
    }
}
