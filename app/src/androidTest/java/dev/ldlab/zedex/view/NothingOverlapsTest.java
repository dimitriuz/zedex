package dev.ldlab.zedex.view;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.view.View;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import dev.ldlab.zedex.FuseNative;
import dev.ldlab.zedex.R;
import dev.ldlab.zedex.input.ControlProfiles;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * No control lies over another, whatever the window and whatever is switched on.
 *
 * Every control is placed by a rule of its own, and each rule is right about the
 * things it knows of. The button that brings the keyboard back went above the
 * pad, which had kept clear of the lamps by less than the height of a button -
 * so it sat on the tape lamp, on a common phone, until somebody sent a picture.
 * No rule was wrong; nothing asked about the two of them together. This does.
 *
 * The real layout holding the real views, laid out in windows this device does
 * not have. No machine and no activity, so a thousand arrangements take seconds:
 * <b>a control added to {@link EmulatorLayout} is added to {@link #controls}</b>,
 * and a shape of screen somebody reports is a line in {@link #WINDOWS}.
 *
 * What may overlap is what is meant to, and it is all here: anything over the
 * picture; the overlay keyboard over the controls, where there is no room beside
 * them; the bar in fullscreen, which is over everything until it fades; and the
 * one lamp fullscreen keeps, which is hardly ever lit.
 */
@RunWith(AndroidJUnit4.class)
public class NothingOverlapsTest {

    /** Width, height and density in dpi: each is tried both ways up. */
    private static final int[][] WINDOWS = {
        { 1080, 2400, 440 },   // the phone in the report
        { 1080, 2400, 420 },
        { 1080, 2340, 480 },
        { 1440, 3120, 560 },
        { 1080, 1920, 480 },
        { 720, 1280, 320 },
        { 720, 1600, 280 },
        { 640, 1136, 320 },
        { 1080, 1240, 420 },   // nearly square handhelds
        { 1080, 1240, 320 },
        { 1080, 1920, 320 },
        { 1768, 2208, 420 },   // unfolded
        { 800, 1280, 213 },    // tablets
        { 1200, 1920, 320 },
        { 1600, 2560, 320 },
    };

    /** A control: its name, where it is, and whether it is a disc. */
    private static final class Control {
        final String name;
        final Rect box;
        final boolean round;

        Control(String name, View view, boolean round) {
            this.name = name;
            this.box = new Rect(view.getLeft(), view.getTop(),
                                view.getRight(), view.getBottom());
            this.round = round;
        }

        /** Discs are compared as discs: the arc of buttons round fire is
         *  packed closer than the squares they are drawn in. */
        boolean touches(Control other) {
            if (!Rect.intersects(box, other.box)) return false;
            if (!round && !other.round) return true;

            float reach = (round ? box.width() / 2f : 0)
                        + (other.round ? other.box.width() / 2f : 0);
            float dx, dy;

            if (round && other.round) {
                dx = box.exactCenterX() - other.box.exactCenterX();
                dy = box.exactCenterY() - other.box.exactCenterY();
            } else {
                Rect disc = round ? box : other.box, flat = round ? other.box : box;
                dx = disc.exactCenterX() - Math.max(flat.left,
                        Math.min(disc.exactCenterX(), flat.right));
                dy = disc.exactCenterY() - Math.max(flat.top,
                        Math.min(disc.exactCenterY(), flat.bottom));
            }

            // A pixel of rounding is not an overlap.
            return Math.hypot(dx, dy) < reach - 1;
        }
    }

    /** One of everything the emulator's window holds. */
    private static final class Window {
        final EmulatorLayout layout;
        final EmulatorLayout.Children views = new EmulatorLayout.Children();
        final int width, height, safeTop, safeLeft;

        Window(int width, int height, int dpi) {
            Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
            Configuration config = new Configuration(app.getResources().getConfiguration());
            config.densityDpi = dpi;
            config.orientation = width > height ? Configuration.ORIENTATION_LANDSCAPE
                                                : Configuration.ORIENTATION_PORTRAIT;
            config.screenWidthDp = width * 160 / dpi;
            config.screenHeightDp = height * 160 / dpi;
            Context context = app.createConfigurationContext(config);
            assertEquals(dpi, context.getResources().getDisplayMetrics().densityDpi);

            this.width = width;
            this.height = height;

            views.screen = new View(context);
            views.keyboard = new SpectrumKeyboardView(context);
            views.system = new SystemKeyboardView(context);
            views.pad = new JoystickView(context, JoystickView.Part.PAD);
            views.fire = new JoystickView(context, JoystickView.Part.FIRE);
            views.keys = new JoystickView[] {
                new JoystickView(context, ControlProfiles.BUTTON_1),
                new JoystickView(context, ControlProfiles.BUTTON_2),
                new JoystickView(context, ControlProfiles.BUTTON_3),
            };
            views.overlay = new SpectrumKeyboardView(context);
            views.overlayOpen = new View(context);
            views.overlayClose = new View(context);
            views.lights = new ActivityLights(context);
            views.play = new View(context);
            views.play.setVisibility(View.GONE);
            views.panel = new View(context);
            views.panel.setVisibility(View.GONE);
            views.drawer = new View(context);
            views.drawer.setVisibility(View.GONE);
            views.bar = new QuickBar(context);
            for (int i = 0; i < 10; i++) {
                views.bar.addAction(R.drawable.ic_folder, "icon " + i, () -> { });
            }

            layout = new EmulatorLayout(context);
            layout.setChildren(views);

            float density = context.getResources().getDisplayMetrics().density;
            // A camera hole on the short side and a gesture bar at the foot.
            int hole = Math.round(30 * density);
            safeTop = height > width ? hole : 0;
            safeLeft = height > width ? 0 : hole;
            layout.setInsets(0, Math.round(16 * density), safeLeft, safeTop, 0, 0);

            // What the layout does for itself, with this device's width.
            views.bar.setCompact(layout.barRoom(width));
        }

        void arrange() {
            int w = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY);
            int h = View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY);

            // Twice: which way up it is is learned by the first pass.
            for (int pass = 0; pass < 2; pass++) {
                layout.forceLayout();
                layout.measure(w, h);
                layout.layout(0, 0, width, height);
            }
        }

        List<Control> controls(boolean fullscreen) {
            List<Control> all = new ArrayList<>();

            add(all, "show keys", views.overlayOpen, true);
            add(all, "hide keys", views.overlayClose, true);
            add(all, "pad", views.pad, true);
            add(all, "fire", views.fire, true);
            for (int i = 0; i < views.keys.length; i++) {
                add(all, "button " + (i + 1), views.keys[i], true);
            }
            add(all, "keyboard", views.keyboard, false);
            add(all, "overlay keyboard", views.overlay, false);
            if (!fullscreen) {
                add(all, "lamps", views.lights, false);
                add(all, "bar", views.bar, false);
            }

            return all;
        }

        private static void add(List<Control> all, String name, View view, boolean round) {
            if (view.getVisibility() != View.VISIBLE
                    || view.getWidth() <= 0 || view.getHeight() <= 0) return;
            all.add(new Control(name, view, round));
        }
    }

    /** The overlay keyboard covers the controls where nothing else will fit;
     *  the button that puts it away is the one it may never cover. */
    private static boolean meant(Control a, Control b) {
        boolean keys = a.name.equals("overlay keyboard") || b.name.equals("overlay keyboard");
        boolean away = a.name.equals("hide keys") || b.name.equals("hide keys");

        return keys && !away;
    }

    @Test
    public void noControlLiesOverAnother() {
        Map<String, List<String>> wrong = new TreeMap<>();
        int[] tried = { 0 };

        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            for (int[] window : WINDOWS) {
                sweep(new Window(window[0], window[1], window[2]), window[2], wrong, tried);
                sweep(new Window(window[1], window[0], window[2]), window[2], wrong, tried);
            }
        });

        StringBuilder said = new StringBuilder();
        for (Map.Entry<String, List<String>> each : wrong.entrySet()) {
            List<String> where = each.getValue();
            said.append('\n').append(each.getKey()).append(" (").append(where.size())
                .append("), such as ").append(where.get(0));
        }

        assertTrue("only " + tried[0] + " arrangements", tried[0] > 1000);
        assertTrue("of " + tried[0] + " arrangements:" + said, wrong.isEmpty());
    }

    private static void sweep(Window window, int dpi,
                              Map<String, List<String>> wrong, int[] tried) {
        for (boolean fullscreen : new boolean[] { false, true })
        for (boolean keyboard : new boolean[] { true, false })
        for (boolean overlay : new boolean[] { false, true })
        for (boolean joystick : new boolean[] { true, false })
        for (boolean lamps : new boolean[] { true, false })
        for (int size = 0; size < 3; size++)
        for (int scale : new int[] { FuseNative.SCALE_FIT, 2, 3 }) {
            EmulatorLayout layout = window.layout;

            layout.setFullscreen(fullscreen);
            layout.setKeyboardVisible(keyboard);
            layout.setOverlayShown(false);
            layout.setOverlayShown(overlay);
            layout.setJoystickVisible(joystick);
            layout.setLightsVisible(lamps);
            layout.setKeyboardSize(size);
            layout.setScale(scale, scale);
            window.arrange();
            tried[0]++;

            String where = window.width + "x" + window.height + "@" + dpi
                    + (fullscreen ? " fullscreen" : "") + (keyboard ? " keyboard" : "")
                    + (overlay ? " overlay" : "") + (joystick ? " joystick" : "")
                    + (lamps ? " lamps" : "") + " size " + size + " scale " + scale;

            List<Control> all = window.controls(fullscreen);
            Rect usable = new Rect(window.safeLeft, window.safeTop,
                                   window.width, window.height);

            // Clear of everything and too small to read is not a way to pass.
            if (lamps && !fullscreen) {
                int thick = Math.min(window.views.lights.getWidth(),
                                     window.views.lights.getHeight());
                if (thick < 14 * dpi / 160) {
                    note(wrong, "lamps too small", where + " " + thick * 160 / dpi + "dp");
                }
            }

            for (int i = 0; i < all.size(); i++) {
                Control a = all.get(i);

                if (!usable.contains(a.box)) {
                    note(wrong, a.name + " off the window", where + " " + a.box);
                }
                for (int j = i + 1; j < all.size(); j++) {
                    Control b = all.get(j);
                    if (meant(a, b) || !a.touches(b)) continue;
                    note(wrong, a.name + " over " + b.name,
                         where + " " + a.box + " " + b.box);
                }
            }
        }
    }

    private static void note(Map<String, List<String>> wrong, String what, String where) {
        wrong.computeIfAbsent(what, key -> new ArrayList<>()).add(where);
    }
}
