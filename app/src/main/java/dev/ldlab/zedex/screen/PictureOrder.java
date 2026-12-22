package dev.ldlab.zedex.screen;

import dev.ldlab.zedex.R;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The order a game's details show its pictures in - the in-game screenshot
 * before the box, say. Every folder stays in the list; only where it stands
 * changes, so there is nothing to tick.
 *
 * Arrows rather than drag, for the reasons {@link ScraperOrder} gives: they
 * are reachable by a pad and by a screen reader, which drag is not. Its two
 * descriptions are borrowed for the same reason - they say "up" and "down",
 * which is all either list means by them.
 */
final class PictureOrder {

    private PictureOrder() {
    }

    /** What a folder is called on screen; the folder's own name if unknown. */
    static String label(Activity activity, String folder) {
        String[] folders = activity.getResources().getStringArray(R.array.library_picture_folders);
        String[] names = activity.getResources().getStringArray(R.array.library_picture_names);

        for (int i = 0; i < folders.length && i < names.length; i++) {
            if (folders[i].equals(folder)) return names[i];
        }
        return folder;
    }

    static void show(Activity activity, List<String> current, Consumer<List<String>> onSave) {
        List<String> order = new ArrayList<>(current);

        LinearLayout rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);

        int padding = Math.round(16 * activity.getResources().getDisplayMetrics().density);
        rows.setPadding(padding, padding, padding, padding);

        draw(activity, rows, order);

        // A dozen rows of arrows are taller than a landscape phone; scroll them.
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        scroll.addView(rows);

        new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.settings_library_picture_order)
                .setView(scroll)
                .setPositiveButton(android.R.string.ok,
                        (dialog, which) -> onSave.accept(new ArrayList<>(order)))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static void draw(Activity activity, LinearLayout rows, List<String> order) {
        rows.removeAllViews();

        for (int at = 0; at < order.size(); at++) {
            final int position = at;

            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            TextView name = new TextView(activity);
            name.setText(label(activity, order.get(at)));
            name.setTextSize(16);
            name.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(name);

            row.addView(arrow(activity, "▲", R.string.settings_scrapers_up, position > 0,
                              () -> move(activity, rows, order, position, position - 1)));
            row.addView(arrow(activity, "▼", R.string.settings_scrapers_down,
                              position < order.size() - 1,
                              () -> move(activity, rows, order, position, position + 1)));

            rows.addView(row);
        }
    }

    /** Disabled rather than hidden at the ends, so nothing shifts under a finger. */
    private static Button arrow(Activity activity, String glyph, int description,
                                boolean usable, Runnable move) {
        Button button = new Button(activity);
        button.setText(glyph);
        button.setContentDescription(activity.getString(description));
        button.setEnabled(usable);
        button.setOnClickListener(view -> move.run());
        return button;
    }

    private static void move(Activity activity, LinearLayout rows, List<String> order,
                             int from, int to) {
        order.add(to, order.remove(from));
        draw(activity, rows, order);
    }
}
