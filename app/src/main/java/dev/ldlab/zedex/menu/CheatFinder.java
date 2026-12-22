package dev.ldlab.zedex.menu;

import dev.ldlab.zedex.FuseNative;
import dev.ldlab.zedex.R;
import dev.ldlab.zedex.cheats.CheatSearch;
import dev.ldlab.zedex.cheats.Pokes;
import dev.ldlab.zedex.storage.Storage;
import dev.ldlab.zedex.view.MenuDrawer;
import dev.ldlab.zedex.work.Work;

import android.app.Activity;
import android.content.SharedPreferences;
import android.text.InputType;
import android.widget.EditText;

import java.util.List;

/**
 * Finding a cheat nobody has published: say how many lives there are, lose one,
 * say again, until one address is left.
 *
 * The search outlives the sheet, because playing on between two searches is the
 * whole of how it works. A search therefore closes the sheet and says how many
 * places are left, and opens it again only when there are few enough to list.
 */
final class CheatFinder {

    /** Few enough to read, and to try one after another. */
    private static final int SHOWN = 10;

    private final Activity activity;
    private final SharedPreferences preferences;
    private final PokesUi.Host host;

    /** Only ever touched on the main thread. */
    private final CheatSearch search = new CheatSearch();

    /** What to call a cheat that is kept: the game, which the caller knows. */
    private final java.util.function.Supplier<String> gameName;

    CheatFinder(Activity activity, SharedPreferences preferences,
                PokesUi.Host host, java.util.function.Supplier<String> gameName) {
        this.activity = activity;
        this.preferences = preferences;
        this.host = host;
        this.gameName = gameName;
    }

    /** Another game: what was found out about the last one says nothing. */
    void forget() {
        search.forget();
    }

    void fill(MenuDrawer page) {
        if (search.started()) {
            page.addNote(left());
        } else {
            page.addNote(text(R.string.cheat_explain));
        }

        EditText number = page.addField(text(R.string.cheat_number), "",
                                        InputType.TYPE_CLASS_NUMBER);

        page.addItem(text(R.string.poke_search_go), R.drawable.ic_poke, () -> {
            int value = Pokes.number(number.getText().toString(), 0xff);

            if (value < 0) {
                host.note(R.string.cheat_number);
                return;
            }

            withMemory(ram -> {
                search.keep(ram, value);
                report();
            });
        });

        if (!search.started()) {
            page.addItem(text(R.string.cheat_unknown), R.drawable.ic_poke,
                         () -> withMemory(ram -> {
                search.start(ram);
                host.note(R.string.cheat_started);
            }));
            page.addNote(text(R.string.cheat_unknown_why));
            return;
        }

        addChange(page, R.string.cheat_less, CheatSearch.Change.WENT_DOWN);
        addChange(page, R.string.cheat_more, CheatSearch.Change.WENT_UP);
        addChange(page, R.string.cheat_same, CheatSearch.Change.SAME);

        if (search.count() <= SHOWN) {
            page.addRule();
            page.addSection(text(R.string.cheat_found));

            for (Pokes.Poke poke : search.found(SHOWN)) {
                page.addSubmenu(poke.numbers(), R.drawable.ic_poke,
                                chosen -> fillFound(chosen, poke));
            }
        }

        page.addRule();
        page.addSubmenu(text(R.string.cheat_restart), text(R.string.cheat_find),
                        R.drawable.ic_reset, again -> {
            search.forget();
            fill(again);
        });
    }

    private void addChange(MenuDrawer page, int label, CheatSearch.Change change) {
        page.addItem(text(label), R.drawable.ic_poke, () -> withMemory(ram -> {
            if (search.keep(ram, change)) {
                report();
                return;
            }

            // A different machine from the one the search was started on.
            search.forget();
            host.note(R.string.cheat_none);
        }));
    }

    private void report() {
        int count = search.count();

        if (count == 0) {
            search.forget();
            host.note(R.string.cheat_none);
        } else if (count <= SHOWN) {
            host.sheet().go(text(R.string.cheat_find), this::fill);
        } else {
            host.noteText(left() + "\n" + text(R.string.cheat_play_on));
        }
    }

    /** One place: try a value in it, hold it there, and keep either. */
    private void fillFound(MenuDrawer page, Pokes.Poke found) {
        EditText value = page.addField(text(R.string.poke_value), "",
                                       InputType.TYPE_CLASS_NUMBER);

        page.addItem(text(R.string.cheat_set), R.drawable.ic_poke, () ->
                with(found, value, false, "", poke -> {
            FuseNative.pokeBank(poke.where(), poke.value);
            host.note(R.string.poke_done, poke.numbers());
        }));
        page.addItem(text(R.string.cheat_hold), R.drawable.ic_poke, () ->
                with(found, value, true, "", this::hold));

        page.addRule();
        EditText name = page.addField(text(R.string.poke_name), gameName.get(), 0);

        page.addItem(text(R.string.cheat_save_set), R.drawable.ic_plus, () ->
                with(found, value, false, name.getText().toString(), this::keep));
        page.addItem(text(R.string.cheat_save_hold), R.drawable.ic_plus, () ->
                with(found, value, true, name.getText().toString(), this::keep));
    }

    private interface Use {
        void of(Pokes.Poke poke);
    }

    private void with(Pokes.Poke found, EditText field, boolean held,
                      String name, Use use) {
        int value = Pokes.number(field.getText().toString(), 0xff);

        if (value < 0) {
            host.note(R.string.poke_value);
            return;
        }

        use.of(Pokes.Poke.inBank(name, found.bank, found.address % CheatSearch.BANK,
                                 value, held));
    }

    private void keep(Pokes.Poke poke) {
        String called = Storage.sanitise(poke.name);
        if (called.isEmpty()) called = text(R.string.poke_unnamed);

        Pokes.add(preferences, poke.called(called));
        host.note(R.string.poke_stored_one, called);
    }

    // --- holding -------------------------------------------------------------

    void hold(Pokes.Poke poke) {
        FuseNative.hold(poke.where(), poke.value);
        host.note(R.string.cheat_holding, poke.numbers());
    }

    void letGo(Pokes.Poke poke) {
        FuseNative.hold(poke.where(), -1);
        host.note(R.string.cheat_let_go, poke.numbers());
    }

    /** What is held now, each a row that lets it go. Nothing when nothing is. */
    void fillHeld(MenuDrawer sheet) {
        int[] held = FuseNative.heldBytes();
        if (held == null || held.length == 0) return;

        sheet.addSection(text(R.string.cheat_held));

        for (int i = 0; i + 1 < held.length; i += 2) {
            Pokes.Poke poke = Pokes.Poke.inBank("", held[i] / CheatSearch.BANK,
                    held[i] % CheatSearch.BANK, held[i + 1], true);

            sheet.addItem(poke.numbers(), R.drawable.ic_poke, () -> letGo(poke));
        }

        sheet.addNote(text(R.string.cheat_held_hint));
        sheet.addRule();
    }

    static boolean isHeld(Pokes.Poke poke) {
        int[] held = FuseNative.heldBytes();
        if (held == null) return false;

        for (int i = 0; i + 1 < held.length; i += 2) {
            if (held[i] == poke.where() && held[i + 1] == poke.value) return true;
        }

        return false;
    }

    // --- odds and ends -------------------------------------------------------

    private interface Reader {
        void read(byte[] ram);
    }

    /**
     * Copies the machine's memory and hands it over on the main thread.
     *
     * Off it for the copying: Fuse answers at the end of its frame, and one
     * that is busy can take a good deal longer.
     */
    private void withMemory(Reader reader) {
        Work.run("cheat-search", () -> {
            byte[] ram = FuseNative.copyRam();

            Work.onMain(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;

                if (ram == null || ram.length == 0) {
                    host.note(R.string.cheat_no_answer);
                } else {
                    reader.read(ram);
                }
            });
        });
    }

    private String left() {
        int count = search.count();
        return activity.getResources().getQuantityString(R.plurals.cheat_left,
                                                         count, count);
    }

    private String text(int message) {
        return activity.getString(message);
    }
}
