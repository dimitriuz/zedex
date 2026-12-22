package dev.ldlab.zedex.machine;

import dev.ldlab.zedex.storage.Prefs;
import dev.ldlab.zedex.FuseNative;
import dev.ldlab.zedex.R;
import dev.ldlab.zedex.input.Controls;
import dev.ldlab.zedex.media.Media;
import dev.ldlab.zedex.media.Recorder;
import dev.ldlab.zedex.screen.Quit;
import dev.ldlab.zedex.storage.Storage;
import dev.ldlab.zedex.view.MenuDrawer;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The emulated Spectrum: starting it, changing it, its speed, ending it.
 *
 * Everything here goes one way, into Fuse. What comes back is read from
 * {@link FuseNative}'s snapshots, because the command queue has nowhere to put a
 * reply.
 *
 * Two rules, both about time. Options go on Fuse's <b>command line</b> so they
 * are in force before it finishes starting — a file from an intent can be loading
 * before the queue is first drained. Everything after that is <b>queued</b>, which
 * is safe before Fuse exists because the commands wait.
 */
public final class Machine {

    private static final String TAG = "Zedex";

    /**
     * Where Fuse's own data files go, and how it is told to find them.
     *
     * {@code compat_get_next_path()} tries the working directory, then a
     * directory beside the program named in argv[0] — {@code lib}, {@code roms}
     * or {@code ui/widget}, by what kind of file is wanted — and only then the
     * FUSEDATADIR baked in at compile time. Everything the app ships is read as a
     * widget file, {@code fuse.font} included, so {@code ui/widget} is where they
     * go.
     *
     * argv[0] is never run; naming it inside our own files is what makes the
     * second place land here, and that frees the app from the third. FUSEDATADIR
     * is an absolute path with the package name in it and could only ever be
     * right for one build.
     */
    private static final String DATA_DIR = "fuse";
    private static final String LIB_DIR = DATA_DIR + "/ui/widget";
    private static final String PROGRAM = DATA_DIR + "/fuse";

    public static final String PREF_MACHINE = Prefs.KEY_MACHINE;
    private static final String DEFAULT_MACHINE = "128";

    /**
     * How long Fuse gets to publish a machine before its start is called
     * failed. Generous: this only runs while the screen is black anyway.
     */
    private static final long START_TIMEOUT_MS = 6000;
    private static final long START_POLL_MS = 500;

    /** How long a machine change gets to take effect before it is checked. */
    private static final long SETTLE_MS = 500;

    /** What holding fast forward runs at, in per cent of a real Spectrum. */
    private static final int FAST_FORWARD = 500;

    /** The fastest the hold may be set to, however it was written. */
    private static final int FAST_FORWARD_MAX = 5000;

    /**
     * How long to let the recorder finish its file before going anyway.
     *
     * {@link Recorder#stop} does not block - it cannot, being called from the UI
     * thread - so the encoder is still writing when it returns, and a process
     * that exits underneath it leaves a truncated film. A second is far more
     * than the queue takes to drain, and quitting is not the moment to be exact.
     */
    private static final long RECORDER_GRACE_MS = 1000;

    /** What the machine's side of the app has to lend this one. */
    public interface Host {
        void note(int message, Object... arguments);

        /** The sheet, for the two questions here that have to be asked. */
        MenuDrawer sheet();

        /** Nothing is loaded any more, so states stop being named after it. */
        void forgetMedia();

        /** The drives with changes nothing has written back, or null. */
        String modifiedDisks();

        /** Which interface the on-screen pad comes out as, for the start line. */
        int joystickType();

        /** Fuse never started: the ROMs are unusable and the panel says so. */
        void startFailed();
    }

    private final Activity activity;
    private final SharedPreferences preferences;
    private final Host host;

    private boolean fastForwarding;

    public Machine(Activity activity, SharedPreferences preferences, Host host) {
        this.activity = activity;
        this.preferences = preferences;
        this.host = host;
    }

    // --- before anything starts ----------------------------------------------

    /**
     * Puts Fuse's data files where it can open them and points its environment
     * at writable directories.
     *
     * Static, and called before the machine exists: Fuse opens these with plain
     * stdio so they cannot stay inside the APK, and it resolves its config
     * through $XDG_CONFIG_HOME and $HOME and writes temporary files to $TMPDIR -
     * none of the Unix defaults are writable on Android.
     */
    public static void prepare(Activity activity) {
        File files = activity.getFilesDir();

        try {
            installAssets(activity, DATA_DIR, new File(files, LIB_DIR));
        } catch (IOException e) {
            Log.e(TAG, "failed to unpack Fuse data files", e);
        }

        try {
            Os.setenv("HOME", files.getAbsolutePath(), true);
            Os.setenv("XDG_CONFIG_HOME", files.getAbsolutePath(), true);
            Os.setenv("TMPDIR", activity.getCacheDir().getAbsolutePath(), true);
        } catch (ErrnoException e) {
            Log.e(TAG, "failed to set up environment", e);
        }
    }

    /** Copies an assets directory into internal storage, skipping what is there. */
    private static void installAssets(Context context, String assetDir, File target)
            throws IOException {
        String[] entries = context.getAssets().list(assetDir);
        if (entries == null || entries.length == 0) return;

        if (!target.isDirectory() && !target.mkdirs()) {
            throw new IOException("cannot create " + target);
        }

        for (String entry : entries) {
            String assetPath = assetDir + "/" + entry;
            File out = new File(target, entry);

            String[] children = context.getAssets().list(assetPath);
            if (children != null && children.length > 0) {
                installAssets(context, assetPath, out);
                continue;
            }

            // Data files are read-only and versioned with the APK, so an
            // existing copy of the right size is always up to date.
            try (InputStream in = context.getAssets().open(assetPath)) {
                if (out.exists() && out.length() == in.available()) continue;
            }

            try (InputStream in = context.getAssets().open(assetPath);
                 OutputStream os = new FileOutputStream(out)) {
                byte[] buffer = new byte[16 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) os.write(buffer, 0, read);
            }
        }
    }

    // --- starting ------------------------------------------------------------

    /** Hands Fuse its command line and lets it go. */
    public void start() {
        // Fuse searches the working directory for a ROM before anywhere else,
        // which is how it finds the user's.
        FuseNative.setWorkingDirectory(
                Storage.romsDirectory(activity).getAbsolutePath());
        FuseNative.start(arguments());
        watchForFailure(0);

        // Not Fuse's settings, so they cannot ride in on its command line: the
        // renderer has to be told.
        FuseSettings.applyFilter(preferences);
        Picture.applyScale(activity, preferences);
        startDivmmc();
        // The command line plugged it in already; this tells the bridge it is
        // wanted, so a snapshot that unplugs it does not unplug it for good.
        if (preferences.getBoolean(Prefs.KEY_USPEECH, false)) FuseNative.setUspeech(true);
        if (preferences.getBoolean(Prefs.KEY_FULLER, false)) FuseNative.setFuller(true);
        if (preferences.getBoolean(Prefs.KEY_MELODIK, false)) FuseNative.setMelodik(true);
    }

    private String[] arguments() {
        List<String> arguments = new ArrayList<>();

        // Not the word "fuse": Fuse looks for its font in lib beside whatever
        // argv[0] names, and this is how it is pointed at ours.
        arguments.add(new File(activity.getFilesDir(), PROGRAM).getAbsolutePath());
        arguments.add("--machine");
        arguments.add(chosen(preferences));

        // Three of Fuse's settings in three combinations; see
        // OPTION_LOADER_ACCELERATION in android_bridge.c for why these three.
        // Every setting Fuse takes as an argument, from the one list that
        // also says how each is pushed into a Fuse already running - so the
        // command line and the live push can no longer disagree about which
        // settings exist. See FuseSettings.
        FuseSettings.appendArguments(preferences, arguments);

        int joystick = host.joystickType();
        if (joystick == Controls.JOYSTICK_KEYBOARD) joystick = Controls.JOYSTICK_NONE;

        arguments.add("--joystick-1-output");
        arguments.add(String.valueOf(joystick));
        arguments.add(joystick == Controls.JOYSTICK_KEMPSTON ? "--kempston"
                                                             : "--no-kempston");

        return arguments.toArray(new String[0]);
    }

    /** Fuse generates --x / --no-x for every boolean setting. */
    private void flag(List<String> arguments, String key, boolean fallback,
                      String option) {
        boolean on = preferences.getBoolean(key, fallback);
        arguments.add(on ? "--" + option : "--no-" + option);
    }

    private void value(List<String> arguments, String key, int fallback,
                       String option) {
        arguments.add("--" + option);
        arguments.add(preferences.getString(key, String.valueOf(fallback)));
    }

    /**
     * Fuse publishes a machine as soon as one is running, so no machine long
     * after the emulation thread should have got there means {@code main()}
     * returned instead - which is what an unusable ROM does. Nothing is drawn
     * in that case, so without this the screen simply stays black.
     */
    private void watchForFailure(long waited) {
        if (FuseNative.currentMachine() >= 0) return;

        if (waited >= START_TIMEOUT_MS) {
            Log.w(TAG, "no machine after " + waited + "ms; ROMs are unusable");
            host.startFailed();
            return;
        }

        activity.getWindow().getDecorView().postDelayed(
                () -> watchForFailure(waited + START_POLL_MS), START_POLL_MS);
    }

    /**
     * The DivMMC, in the order it has to happen: the firmware, then the
     * interface, then whatever card was in it.
     *
     * Queued rather than passed on the command line, and deliberately so.
     * {@code --divmmc} would have Fuse plug the interface in during its own
     * startup, before anything here could put firmware in the EPROM, and a
     * DivMMC with a blank EPROM pages itself into the machine's reset and hangs
     * it - a black screen before the first frame. The queue keeps these three in
     * order, so the firmware is always in place first.
     */
    private void startDivmmc() {
        File firmware = Storage.divmmcFirmware(activity);
        if (!firmware.isFile()) return;

        FuseNative.loadDivmmcFirmware(firmware.getAbsolutePath());

        if (!preferences.getBoolean(Prefs.KEY_DIVMMC, false)) return;

        FuseNative.setDivmmc(true);

        String card = preferences.getString(Media.PREF_CARD, null);
        if (card != null && new File(card).isFile()) FuseNative.insertCard(card);
    }

    // --- which machine -------------------------------------------------------

    /**
     * What the machine calls itself, or null before there is one.
     *
     * Asked of Fuse rather than read from the setting, because the two can
     * disagree: media brings its own machine with it - a .dsk switches to a +3 -
     * and Fuse falls back to 48K when the ROMs for the one that was asked for
     * are not there. What is running is the only answer worth showing.
     */
    public String name() {
        int current = FuseNative.currentMachine();
        String[] names = FuseNative.machineNames();

        return current >= 0 && current < names.length ? names[current] : null;
    }

    /** A menu label with the machine under it, where there is one. */
    public String withName(int label) {
        String name = name();

        return name == null ? activity.getString(label)
                            : activity.getString(label) + "\n" + name;
    }

    /** The machine the settings ask for, by Fuse's id. */
    public static String chosen(SharedPreferences preferences) {
        return preferences.getString(PREF_MACHINE, DEFAULT_MACHINE);
    }

    /** Persists whichever machine is really running, for the next launch. */
    public void remember() {
        int current = FuseNative.currentMachine();
        String[] ids = FuseNative.machineIds();

        if (current >= 0 && current < ids.length) {
            preferences.edit().putString(PREF_MACHINE, ids[current]).apply();
        }
    }

    /**
     * @param changed what to do once a change has actually happened, or null.
     *                A parameter rather than a seventh method on {@link Host},
     *                which is already wider than it should be - and the right
     *                home for it anyway: putting the loaded game back is the
     *                screen's business, not the machine's. Not run for a
     *                change that failed, since there is nothing to put it on.
     */
    public void showChooser(Runnable changed) {
        String[] names = FuseNative.machineNames();
        if (names.length == 0) return;   // Fuse has not finished starting

        int current = FuseNative.currentMachine();

        host.sheet().go(activity.getString(R.string.machine_title), page -> {
            for (int i = 0; i < names.length; i++) {
                int which = i;
                page.addChoice(names[which], which == current,
                               () -> select(which, changed));
            }
        });
    }

    private void select(int index, Runnable changed) {
        String[] names = FuseNative.machineNames();

        FuseNative.selectMachine(index);
        host.forgetMedia();

        // The change happens on the emulation thread, and it can fail: Fuse
        // falls back to 48K when a machine's ROMs are missing. Check what
        // actually ended up running rather than assuming we got it.
        activity.getWindow().getDecorView().postDelayed(() -> {
            if (index >= names.length) return;

            if (FuseNative.currentMachine() != index) {
                Toast.makeText(activity,
                        activity.getString(R.string.machine_unavailable,
                                           names[index]),
                        Toast.LENGTH_LONG).show();
            } else {
                host.note(R.string.machine_selected, names[index]);

                // After the check and not before it: a machine that would not
                // start has nothing worth loading a game onto, and the file
                // is safer where it is than opened into a fallback 48K.
                if (changed != null) changed.run();
            }

            remember();
        }, SETTLE_MS);
    }

    /** Reset asks first: it throws away everything the machine is holding. */
    public MenuDrawer.Page resetPage() {
        return page -> {
            page.addNote(activity.getString(R.string.reset_confirm));
            page.addItem(activity.getString(R.string.menu_reset),
                         R.drawable.ic_reset, () -> {
                FuseNative.reset();
                host.forgetMedia();
                host.note(R.string.reset_done);
            });
        };
    }

    /** The magic button of the real hardware; what it does is the machine's. */
    public void nmi() {
        FuseNative.nmi();
        host.note(R.string.nmi_done);
    }

    // --- speed ---------------------------------------------------------------

    /**
     * Five hundred per cent while it is held, and back to the setting when it is
     * let go.
     *
     * The setting is not written to: this is a thing being done, not a preference
     * being changed, and a loading screen skipped at speed should not leave the
     * machine fast for the game afterwards.
     *
     * Guarded against being told the same thing twice, because it arrives from a
     * finger, a controller's trigger and that trigger's axis, and on some pads
     * two of those at once.
     */
    public void fastForward(boolean on) {
        if (fastForwarding == on) return;
        fastForwarding = on;

        FuseNative.setSpeed(on ? fastForwardSpeed() : speed());
    }

    /**
     * The next speed up or down the settings' own list.
     *
     * By value and not by position: a custom 140% sits between two entries of
     * the list, and "the entry it equals, else the first" sent the next press
     * up from 140 back to 25.
     */
    public void stepSpeed(int direction) {
        String[] values = activity.getResources()
                .getStringArray(R.array.speed_values);
        int current = speed();
        int next = -1;

        for (String text : values) {
            int value = Integer.parseInt(text);

            if (direction > 0 && value > current && (next < 0 || value < next)) next = value;
            if (direction < 0 && value < current && (next < 0 || value > next)) next = value;
        }
        if (next < 0) return;

        setSpeed(next);
    }

    /** The slowest and fastest a person may ask for; 500 is fast forward's own. */
    public static final int SPEED_MIN = 10;
    public static final int SPEED_MAX = 1000;

    /**
     * Sets the speed, as the setting and as the machine runs now.
     *
     * Written as a string because the settings page's list stores one and
     * {@code Prefs.number} reads one; a custom value is therefore just a value
     * the list happens not to name. While fast forward is held the machine
     * stays at its own speed and the setting is what it returns to.
     */
    public void setSpeed(int percent) {
        int speed = Math.max(SPEED_MIN, Math.min(SPEED_MAX, percent));

        preferences.edit().putString(Prefs.KEY_SPEED, String.valueOf(speed)).apply();
        if (!fastForwarding) FuseNative.setSpeed(speed);

        host.note(R.string.hotkey_speed, String.valueOf(speed));
    }

    /** How fast the hold runs: the setting, 500 until somebody changes it. */
    public int fastForwardSpeed() {
        int stored = Prefs.number(preferences, Prefs.KEY_FAST_FORWARD, FAST_FORWARD);

        return Math.max(SPEED_MIN, Math.min(FAST_FORWARD_MAX, stored));
    }

    /**
     * The list Settings has, as a page. Takes effect at the next hold - a
     * speed changed under a finger that is already down would be a surprise.
     */
    public MenuDrawer.Page fastForwardPage() {
        return page -> {
            String[] names = activity.getResources().getStringArray(R.array.fast_forward_names);
            String[] values = activity.getResources().getStringArray(R.array.fast_forward_values);
            int now = fastForwardSpeed();

            for (int i = 0; i < values.length; i++) {
                String value = values[i];

                page.addChoice(names[i], Integer.parseInt(value) == now, () -> {
                    preferences.edit().putString(Prefs.KEY_FAST_FORWARD, value).apply();
                    host.note(R.string.quick_fast_forward, value);
                });
            }
        };
    }

    /** What the speed is now, for a row that says so. */
    public int currentSpeed() {
        return speed();
    }

    /**
     * Choosing a speed: the list's own entries, then one of your own.
     *
     * A page rather than a dialog for the reason every choice here is: it is
     * part of the sheet and appears wherever the sheet is, second screen
     * included. The custom line is for what the list leaves out - an RZX that
     * plays a little slow wants 120, not a choice between 100 and 200.
     */
    public MenuDrawer.Page speedPage() {
        return page -> {
            String[] names = activity.getResources().getStringArray(R.array.speed_names);
            String[] values = activity.getResources().getStringArray(R.array.speed_values);
            int now = speed();

            for (int i = 0; i < values.length; i++) {
                int value = Integer.parseInt(values[i]);

                page.addChoice(names[i], value == now, () -> setSpeed(value));
            }

            page.addRule();

            android.widget.EditText input = page.addField(
                    activity.getString(R.string.speed_custom_hint, SPEED_MIN, SPEED_MAX),
                    "", android.text.InputType.TYPE_CLASS_NUMBER);

            page.addItem(activity.getString(R.string.speed_custom_apply),
                         R.drawable.ic_fast_forward, () -> {
                int value;

                try {
                    value = Integer.parseInt(input.getText().toString().trim());
                } catch (NumberFormatException e) {
                    value = -1;
                }

                if (value < SPEED_MIN || value > SPEED_MAX) {
                    host.note(R.string.speed_custom_bad, SPEED_MIN, SPEED_MAX);
                    return;
                }

                setSpeed(value);
            });
        };
    }

    private int speed() {
        return Prefs.number(
                preferences, Prefs.KEY_SPEED, 100);
    }

    // --- fast loading --------------------------------------------------------

    /** The loader setting in one or two words, for a row. */
    public String loaderName() {
        switch (Loader.levelOf(preferences)) {
            case 0:  return activity.getString(R.string.loader_short_off);
            case 1:  return activity.getString(R.string.loader_short_safe);
            default: return activity.getString(R.string.loader_short_turbo);
        }
    }

    /**
     * Off, safe or turbo, without going to Settings.
     *
     * Settings pushes the same value into Fuse the same way, so the two cannot
     * disagree; this is for the moment of watching a particular loader at its
     * own pace and putting it back afterwards.
     */
    public MenuDrawer.Page loaderPage() {
        return page -> {
            String[] names = activity.getResources().getStringArray(R.array.loader_names);
            int now = Loader.levelOf(preferences);

            for (int level = 0; level < Loader.levels() && level < names.length; level++) {
                int chosen = level;

                page.addChoice(names[level], level == now, () -> {
                    Loader.store(preferences, chosen);
                    FuseNative.setLoaderAcceleration(chosen);
                    host.note(R.string.quick_loader, loaderName());
                });
            }
        };
    }

    // --- ending it -----------------------------------------------------------

    /**
     * Closes the app rather than leaving it in the background.
     *
     * Back and Home only put a Spectrum away - the emulator pauses itself and
     * waits, which is what an emulator should do. This is for meaning it, and it
     * ends the <em>process</em>, not just the activity: the emulation thread is a
     * plain pthread inside Fuse's main loop, Fuse's globals cannot be initialised
     * twice, and the next launch has to be able to start it again. See
     * {@code Java_dev_ldlab_zedex_FuseNative_start}.
     *
     * Two things are worth a moment on the way out - a recording being written,
     * and a disk with changes nothing has written back - because both are work
     * the machine cannot get back for you.
     */
    public void quit() {
        String unsaved = host.modifiedDisks();

        if (unsaved == null) {
            quitNow();
            return;
        }

        host.sheet().go(activity.getString(R.string.quit_unsaved_title), page -> {
            page.addNote(activity.getString(R.string.quit_unsaved, unsaved));
            page.addItem(activity.getString(R.string.menu_quit),
                         R.drawable.ic_quit, this::quitNow);
        });
    }

    private void quitNow() {
        remember();

        if (Recorder.isRecording()) {
            Recorder.stop();
            Recorder.waitForFile(RECORDER_GRACE_MS);
        }

        // Every task of ours, not only this one - see Quit, and the reason
        // this used to leave the library standing: a singleInstance activity
        // is always alone in its own task, so finishing this one left the
        // library's for Android to restart the app and draw.
        Quit.everything(activity);
    }
}
