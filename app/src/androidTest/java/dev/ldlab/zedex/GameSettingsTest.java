package dev.ldlab.zedex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;
import static org.junit.Assume.assumeTrue;

import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import dev.ldlab.zedex.library.meta.Meta;
import dev.ldlab.zedex.library.meta.Metadata;
import dev.ldlab.zedex.machine.GameSettings;
import dev.ldlab.zedex.storage.Prefs;
import dev.ldlab.zedex.storage.Storage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.function.BooleanSupplier;

/**
 * Two games, one of them with settings of its own, opened in turn.
 *
 * Each paints the border its own colour, and that is what says a game is
 * really running: changing the machine throws away what is loaded, so a game
 * that was not opened again afterwards leaves the right settings on an empty
 * machine and every other assertion here content.
 */
@RunWith(AndroidJUnit4.class)
public class GameSettingsTest {

    private static final String OWN = "uitest-own.tap";
    private static final String OTHER = "uitest-other.tap";

    private static final int GREEN = 4;
    private static final int RED = 2;

    private static final String USUAL_AY = "80";
    private static final String QUIET_AY = "25";

    private static final long LOADS = 40 * Emulator.SECOND;

    private final Emulator emulator = new Emulator();

    private Context context;
    private Uri own, other;
    private File store, answers;
    private byte[] theirStore, theirAnswers;
    private String theirAy;

    @Before
    public void setUp() throws IOException {
        emulator.useDataFolder();
        emulator.launch();
        assumeFalse("no ROMs in " + emulator.romFolder(), emulator.needsRoms());

        context = emulator.context();

        File root = Storage.root(context);
        assumeTrue("the data folder is not usable on this device: " + root,
                   root.isDirectory() && Storage.isWritable(root));

        store = new File(Storage.libraryDirectory(context), "metadata.json");
        answers = new File(root, "setup.json");
        theirStore = store.isFile() ? Files.readAllBytes(store.toPath()) : null;
        theirAnswers = answers.isFile() ? Files.readAllBytes(answers.toPath()) : null;
        answers.delete();

        // Names and nothing else: a record that named a machine would ask.
        write(store, ("{\"version\":1,\"linked\":0,\"games\":{"
                + record(OWN) + "," + record(OTHER) + "}}")
                .getBytes(StandardCharsets.UTF_8));
        Metadata.refresh(context);

        GameSettings.endSession(preferences());
        theirAy = preferences().getString(Prefs.KEY_AY_VOLUME, null);
        preferences().edit().putString(Prefs.KEY_AY_VOLUME, USUAL_AY)
                     .putString(Prefs.KEY_MACHINE, "128").commit();

        own = publish(OWN, GREEN);
        other = publish(OTHER, RED);
    }

    @After
    public void putItBack() throws IOException {
        if (context == null) return;

        for (Uri uri : new Uri[] { own, other }) {
            if (uri != null) context.getContentResolver().delete(uri, null, null);
        }
        if (store == null) return;

        restore(store, theirStore);
        restore(answers, theirAnswers);
        Metadata.refresh(context);

        GameSettings.endSession(preferences());
        SharedPreferences.Editor editor = preferences().edit();
        if (theirAy == null) editor.remove(Prefs.KEY_AY_VOLUME);
        else editor.putString(Prefs.KEY_AY_VOLUME, theirAy);
        editor.commit();
    }

    @Test
    public void aGameKeepsItsSettingsAndTheNextOneDoesNotGetThem() {
        open(own, GREEN);

        // As somebody would: change things, then save.
        choose("48");
        preferences().edit().putString(Prefs.KEY_AY_VOLUME, QUIET_AY).commit();
        emulator.menu("States", "Save game settings");
        emulator.idle(Emulator.SECOND);

        // The other one: the usual settings, on the usual machine, and loaded.
        open(other, RED);
        await("the usual machine", () -> "128".equals(running()));
        assertEquals("the quiet AY followed into the next game",
                     USUAL_AY, ay());
        await("the other game, still there after the machine changed",
              () -> emulator.borderColour() == RED);

        // And back.
        open(own, GREEN);
        await("the saved machine", () -> "48".equals(running()));
        assertEquals(QUIET_AY, ay());
        await("the first game, still there after the machine changed",
              () -> emulator.borderColour() == GREEN);

        // Forgotten: nothing changes until it is opened again.
        emulator.menu("States", "Forget game settings");
        open(other, RED);
        await("the usual machine", () -> "128".equals(running()));
        open(own, GREEN);
        emulator.idle(2 * Emulator.SECOND);
        assertEquals("the settings were not forgotten", USUAL_AY, ay());
        assertEquals("128", running());
    }

    /** Hardware on the same machine: plugging it in resets, so the game has to
     *  be opened again for that alone. */
    @Test
    public void anAddOnComesAndGoesWithItsGame() {
        comesAndGoes(Prefs.KEY_MELODIK);
    }

    /** The one that was asked for, which needs two ROMs we may not ship. */
    @Test
    public void theSpeechUnitComesAndGoesWithItsGame() {
        for (String rom : new String[] { "uspeech.rom", "sp0256-al2.rom" }) {
            File file = new File(emulator.romFolder(), rom);
            assumeTrue("no " + file, file.length() > 0);
        }
        comesAndGoes(Prefs.KEY_USPEECH);
    }

    private void comesAndGoes(String key) {
        boolean theirs = preferences().getBoolean(key, false);
        preferences().edit().putBoolean(key, false).commit();

        try {
            open(own, GREEN);
            preferences().edit().putBoolean(key, true).commit();
            emulator.menu("States", "Save game settings");

            open(other, RED);
            assertEquals(false, preferences().getBoolean(key, true));

            open(own, GREEN);
            assertEquals(true, preferences().getBoolean(key, false));
        } finally {
            GameSettings.endSession(preferences());
            preferences().edit().putBoolean(key, theirs).commit();
        }
    }

    // --- odds and ends -------------------------------------------------------

    private String ay() {
        return preferences().getString(Prefs.KEY_AY_VOLUME, null);
    }

    private static String running() {
        String[] ids = FuseNative.machineIds();
        int current = FuseNative.currentMachine();
        return current >= 0 && current < ids.length ? ids[current] : null;
    }

    /** The menu's own way, which opens the game again on the new machine. */
    private void choose(String id) {
        int index = Arrays.asList(FuseNative.machineIds()).indexOf(id);

        emulator.menu("Machine", "Change machine", FuseNative.machineNames()[index]);
        await("the " + id, () -> id.equals(running()));
        await("the game again", () -> emulator.borderColour() == GREEN);
        emulator.idle(2 * Emulator.SECOND);
    }

    private void open(Uri uri, int colour) {
        context.startActivity(new Intent(Intent.ACTION_VIEW, uri)
                .setPackage(context.getPackageName())
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_ACTIVITY_NEW_TASK), Screen.here());

        await("the game to run", () -> emulator.borderColour() == colour);

        // Past the point where a second opening would begin.
        emulator.idle(4 * Emulator.SECOND);
        await("the game to run still", () -> emulator.borderColour() == colour);
    }

    private void await(String what, BooleanSupplier happened) {
        for (long waited = 0; waited < LOADS; waited += 500) {
            if (happened.getAsBoolean()) return;
            emulator.idle(500);
        }
        assertTrue("never saw " + what + "; running " + running()
                   + ", border " + emulator.borderColour(), happened.getAsBoolean());
    }

    private static String record(String name) {
        return "\"./" + name + "\":{\"name\":\"" + name + "\",\"source\":\""
                + Meta.ESDE + "\"}";
    }

    /** See {@code SetupDialogTest}, which explains the trick. */
    private Uri publish(String name, int colour) throws IOException {
        Uri downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI;

        try (Cursor stale = context.getContentResolver().query(downloads,
                new String[] { MediaStore.MediaColumns._ID },
                MediaStore.MediaColumns.DISPLAY_NAME + " = ?",
                new String[] { name }, null)) {
            while (stale != null && stale.moveToNext()) {
                context.getContentResolver().delete(ContentUris.withAppendedId(
                        downloads, stale.getLong(0)), null, null);
            }
        }

        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                   Environment.DIRECTORY_DOWNLOADS);

        Uri uri = context.getContentResolver().insert(downloads, values);
        assertNotNull("MediaStore would not take the file", uri);

        File tape = new File(context.getCacheDir(), name);
        new TapeProgram().line(10, "BORDER " + colour).line(20, "PAUSE 0")
                .line(30, "GO TO 20").startingAt(10).writeTo(tape, "settings");

        try (InputStream in = new FileInputStream(tape);
             OutputStream out = context.getContentResolver().openOutputStream(uri)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        }

        return uri;
    }

    private static void restore(File file, byte[] theirs) throws IOException {
        if (theirs == null) file.delete();
        else write(file, theirs);
    }

    private static void write(File file, byte[] bytes) throws IOException {
        file.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(bytes);
        }
    }

    private SharedPreferences preferences() {
        return emulator.context().getSharedPreferences(
                Prefs.PREFS, Context.MODE_PRIVATE);
    }
}
