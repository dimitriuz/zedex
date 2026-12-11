package dev.ldlab.zedex.view;

import dev.ldlab.zedex.storage.Prefs;
import dev.ldlab.zedex.R;
import dev.ldlab.zedex.FuseNative;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.SparseArray;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.Button;

import java.util.ArrayList;
import java.util.List;

/**
 * The ZX Spectrum keyboard.
 *
 * Every legend a Spectrum key has — the BASIC keyword, the symbol-shift
 * character, the colour, the extended-mode token — is on it, which is what
 * makes typing Spectrum BASIC possible at all. A {@link Plate} draws one and
 * supplies the table of key rectangles in the space it drew them in, which this
 * scales to wherever the picture lands. Nothing here knows which machine's
 * keyboard it is showing.
 *
 * Keys are reported as Android keycodes and travel the same path as a physical
 * keyboard: {@link FuseNative#key} queues them and Fuse's keysym table turns
 * them into Spectrum keys. Caps Shift is SHIFT_LEFT and Symbol Shift is
 * CTRL_LEFT, both of which Fuse already maps.
 *
 * Presses are real presses, so two fingers give you a genuine shifted key.
 * Because that is awkward one-handed, holding either shift latches it until it
 * is tapped again.
 */
public class SpectrumKeyboardView extends View {

    /**
     * Which machine's keyboard is shown, and how much of it.
     *
     * A plate and the table of key rectangles it draws them at: everything else
     * - the presses, the latching, the accessibility nodes, the scaling - is the
     * same code for all of them, which is what makes another one cheap.
     *
     * A slim one is the same keys without the BASIC printed on them, in rows
     * short enough to leave the picture some room.
     */
    public enum Skin {
        RUBBER("rubber", R.string.skin_rubber, RubberPlate.ASPECT),
        RUBBER_SLIM("rubber-slim", R.string.skin_rubber_slim, RubberPlate.SLIM_ASPECT),
        PLUS("plus", R.string.skin_plus, PlusPlate.ASPECT),
        PLUS_SLIM("plus-slim", R.string.skin_plus_slim, PlusPlate.SLIM_ASPECT),

        /**
         * Not a keyboard of ours at all: the device's own input method types
         * instead, and nothing is drawn here. It is in the same list because it
         * is the same choice - which keyboard you use - and it has no key table
         * because it has no keys of its own.
         */
        SYSTEM("system", R.string.skin_system, RubberPlate.ASPECT);

        public final String value;             /* as stored in the preferences */

        /** What this skin is called, for a list or a summary. A resource and
         *  not a literal: "slim" and "Android keyboard" are this app's own
         *  words rather than Fuse's, so they are ten files like any other
         *  string - and a literal here is one check-strings.py can never
         *  see, because it never reaches strings.xml. */
        public final int title;
        final float aspect;             /* before a plate has been built */

        Skin(String value, int title, float aspect) {
            this.value = value;
            this.title = title;
            this.aspect = aspect;
        }

        /** Whether this one appears here rather than being Android's own. */
        boolean drawn() {
            return this != SYSTEM;
        }

        Plate plate() {
            switch (this) {
                case RUBBER:      return new RubberPlate(false);
                case RUBBER_SLIM: return new RubberPlate(true);
                case PLUS:        return new PlusPlate(false);
                case PLUS_SLIM:   return new PlusPlate(true);
                default:          return null;
            }
        }

        public static Skin of(String stored) {
            for (Skin skin : values()) {
                if (skin.value.equals(stored)) return skin;
            }
            // The 128K slim: the keyboard most machines in the list actually
            // had, and the flattest drawing of it - so the first thing anybody
            // sees costs the picture a fifth of a landscape window rather than
            // a third. Anything else is one tap away.
            return PLUS_SLIM;
        }
    }

    private Skin skin = Skin.PLUS_SLIM;
    private Row[] rows = NO_KEYS;

    /** The space the current table's rectangles are measured in. */
    private int sourceWidth = 1040, sourceHeight = 386;

    /** The 48K's shape, for before a keyboard has been built. */
    public static final float NATURAL_ASPECT = RubberPlate.ASPECT;

    /** How long a shift must be held before it latches. */
    private static final long LATCH_MS = 400;

    static final class Key {
        final Rect image = new Rect();       // as drawn, in image pixels
        final Rect touch = new Rect();       // expanded to swallow the gaps
        final int keycode;

        /**
         * Held down with it, or zero. The 128K's plate has keys the machine
         * does not: TRUE VIDEO is CAPS SHIFT and 3, GRAPH is CAPS SHIFT and 9.
         * Most of the rest turn out to be single keycodes Fuse already maps -
         * Escape is EDIT, Caps Lock is CAPS LOCK, Backspace is DELETE, and the
         * arrows and the punctuation are what Fuse does with a PC keyboard.
         * The exceptions are the ones a PC has no key for: the shift
         * combinations above, and the plate's {@code "}, which on the machine
         * is SYMBOL SHIFT and P and so cannot be a keycode of its own -
         * Fuse's apostrophe is SYMBOL SHIFT and 7, an apostrophe.
         */
        final int modifier;

        final String name;
        final boolean canLatch;
        boolean pressed;
        boolean latched;

        Key(RectF box, int keycode, int modifier, String name) {
            this.image.set(Math.round(box.left), Math.round(box.top),
                           Math.round(box.right), Math.round(box.bottom));
            this.keycode = keycode;
            this.modifier = modifier;
            // Required rather than defaulted. Every Face passes one, and the
            // fallback that used to be here derived a name from the keycode
            // through keyCodeToString - which answers a bare number for
            // anything it does not know, and the substring that stripped
            // "KEYCODE_" off that threw. An unreachable branch that would
            // crash if reached is worse than saying what is required.
            this.name = java.util.Objects.requireNonNull(
                    name, "a key needs a name the Spectrum would recognise");

            // A shift that is part of a combination is not a shift being
            // pressed: EXTEND MODE is CAPS SHIFT and SYMBOL SHIFT together,
            // and latching it would leave the machine in extended mode.
            this.canLatch = modifier == 0
                         && ( keycode == KeyEvent.KEYCODE_SHIFT_LEFT
                           || keycode == KeyEvent.KEYCODE_CTRL_LEFT );
        }
    }

    static final class Row {
        final int top, bottom;
        final Key[] keys;

        Row(int top, int bottom, Key... keys) {
            this.top = top;
            this.bottom = bottom;
            this.keys = keys;
        }
    }

    /** Android's own keyboard has no keys of ours. */
    private static final Row[] NO_KEYS = new Row[0];

    private final SparseArray<Key> pointers = new SparseArray<>();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Paint pressedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint latchedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private Plate plate;
    private Bitmap picture;                  // it, at the size it is shown

    private final Rect destination = new Rect();
    private final RectF highlight = new RectF();
    private float scale = 1f;        // across; the smaller of the two
    private float scaleX = 1f;
    private float scaleY = 1f;

    /**
     * How far the keys may be pulled out of the machine's own shape to fill
     * their box, as the larger scale over the smaller: 1 keeps the shape and
     * letterboxes, as it always did. Set by the layout from the keyboard size
     * setting. A box much flatter or taller than the keyboard would otherwise
     * leave it small in the middle of it - a nearly square handheld sideways,
     * any phone upright - and a key a little wider than it was drawn is still
     * the key it was, where one a quarter the size is not. Capped, because
     * past about one and a half the legends stop reading as letters.
     */
    private float stretch = 1f;

    public void setStretch(float most) {
        if (most < 1f) most = 1f;
        if (stretch == most) return;

        stretch = most;
        fit(getWidth(), getHeight());
        invalidate();
    }

    public SpectrumKeyboardView(Context context) {
        this(context, null);
    }

    public SpectrumKeyboardView(Context context, AttributeSet attrs) {
        super(context, attrs);

        pressedPaint.setColor(0x9900b0c8);
        latchedPaint.setColor(0x99ffb000);

        // Read here rather than pushed in, so that every keyboard in the app
        // is the same one: the emulator's, and the profile editor's.
        setSkin(Skin.of(context.getSharedPreferences(Prefs.PREFS,
                                                     Context.MODE_PRIVATE)
                        .getString(Prefs.KEY_KEYBOARD_SKIN, null)));

        setBackgroundColor(0xff1b1b1b);
    }

    /**
     * Draws a different machine's keyboard.
     *
     * The picture and the key table go together and neither means anything
     * without the other, so they change in one step - and the aspect changes
     * with them, which is why this asks for a layout and not just a redraw.
     */
    public void setSkin(Skin wanted) {
        releaseEverything();

        skin = wanted;
        plate = wanted.plate();
        picture = null;

        // The flattened list is what the accessibility nodes are numbered by,
        // and it belongs to the table that has just been replaced.
        flat.clear();

        rows = plate != null ? plate.rows() : NO_KEYS;

        if (plate != null) {
            sourceWidth = plate.width();
            sourceHeight = plate.height();
        }

        computeTouchAreas();
        fit(getWidth(), getHeight());
        requestLayout();
        invalidate();

        // Every key is a virtual accessibility node, and they have all just
        // moved or changed their names, so say so. Once when a skin changes,
        // which is nothing like the continuous churn that once took the whole
        // instrumentation suite down.
        //
        // Worth knowing: this is enough for a screen reader and not enough for
        // UI Automator, which caches a window's tree and went on reporting the
        // other skin's keys until the app was relaunched. Nothing the app can
        // say clears that cache - a blunter attempt at it, removing this view
        // from the tree and putting it back, made no difference either.
        if (getParent() != null) {
            getParent().notifySubtreeAccessibilityStateChanged(
                    this, this, AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE);
        }

    }

    public Skin skin() {
        return skin;
    }

    /** Everything up, for when the keys under the fingers are about to change. */
    private void releaseEverything() {
        for (Row row : rows) {
            for (Key key : row.keys) {
                if (key.pressed || key.latched) {
                    key.latched = false;
                    key.pressed = false;
                    send(key, false);
                }
            }
        }
        pointers.clear();
    }

    /**
     * Grows each key to meet its neighbours, so the gaps between them are not
     * dead. Fingers are wider than the gutters in either keyboard.
     */
    private void computeTouchAreas() {
        for (int r = 0; r < rows.length; r++) {
            Row row = rows[r];
            int top = r == 0 ? 0 : (rows[r - 1].bottom + row.top) / 2;
            int bottom = r == rows.length - 1 ? sourceHeight
                                              : (row.bottom + rows[r + 1].top) / 2;

            for (int k = 0; k < row.keys.length; k++) {
                Key key = row.keys[k];
                key.touch.top = top;
                key.touch.bottom = bottom;
                key.touch.left = k == 0 ? 0
                        : (row.keys[k - 1].image.right + key.image.left) / 2;
                key.touch.right = k == row.keys.length - 1 ? sourceWidth
                        : (key.image.right + row.keys[k + 1].image.left) / 2;
            }
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);

        // An exact height is a box the parent has already decided on - a
        // template capping the keyboard, say - and is taken as given. Only
        // when left to choose does the natural aspect apply, and then a
        // landscape window would otherwise hand the keyboard four fifths of
        // the height.
        int mode = MeasureSpec.getMode(heightMeasureSpec);
        int given = MeasureSpec.getSize(heightMeasureSpec);
        int natural = Math.round(width / aspect());

        // A limit is still a limit: asked to wrap inside a box shorter than the
        // natural shape - a second screen's panel, say - the keys have to fit
        // in it rather than run off the bottom of it.
        int height = mode == MeasureSpec.EXACTLY ? given
                   : mode == MeasureSpec.AT_MOST ? Math.min(natural, given)
                   : natural;

        setMeasuredDimension(width, height);
    }

    /** Width over height of the keyboard, so a parent can shape its box. */
    public float aspect() {
        if (sourceHeight == 0) return skin.aspect;
        return sourceWidth / (float) sourceHeight;
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        fit(width, height);
    }

    /**
     * Where the artwork lands in the view, and by how much it is scaled.
     *
     * Called on a size change and <b>also when the skin changes</b>, which is not
     * the same event: sideways the keyboard's box is capped at a fraction of the
     * window and is therefore the same size for either skin, so nothing resized
     * and this was left holding the other artwork's scale. The 128K's picture was
     * then stretched to the 48K's shape, every hit test was off by the difference,
     * and the highlight landed between the keys. Portrait hid it, because there
     * the box follows the skin's aspect and a switch really does resize it.
     */
    private void fit(int width, int height) {
        if (!skin.drawn() || width <= 0 || height <= 0) return;

        // Each way as far as the box goes, then the longer pulled back until
        // the two are no further apart than the stretch allows. At 1 that is
        // the old uniform fit exactly.
        scaleX = width / (float) sourceWidth;
        scaleY = height / (float) sourceHeight;
        if (scaleX > scaleY * stretch) scaleX = scaleY * stretch;
        if (scaleY > scaleX * stretch) scaleY = scaleX * stretch;
        scale = Math.min(scaleX, scaleY);

        int drawWidth = Math.round(sourceWidth * scaleX);
        int drawHeight = Math.round(sourceHeight * scaleY);
        int top = bottom ? height - drawHeight : (height - drawHeight) / 2;

        destination.set((width - drawWidth) / 2, top,
                        (width + drawWidth) / 2, top + drawHeight);
    }

    /**
     * Where the keys sit in a box taller than they need.
     *
     * Centred everywhere the box is cut to fit them anyway, and against the
     * foot of it on a second screen, where the room left over is the panel's
     * and keys halfway up it are keys away from the thumbs holding it.
     */
    private boolean bottom;

    public void setBottomAligned(boolean against) {
        if (bottom == against) return;

        bottom = against;
        fit(getWidth(), getHeight());
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (plate == null) return;

        // A box with no room in it draws nothing. fit() leaves the destination
        // empty rather than dividing by a zero size, and a bitmap of that size
        // is not an empty picture but an IllegalArgumentException - which is
        // how a layout that squeezed the keyboard out took the whole app down
        // on the next invalidate.
        if (destination.isEmpty()) return;

        canvas.drawBitmap(rendered(), destination.left, destination.top, null);

        // The keys are rounded, so square corners on the highlight hang over
        // the edge of one.
        float corner = 10f * scale;

        for (Row row : rows) {
            for (Key key : row.keys) {
                if (!key.pressed && !key.latched) continue;

                highlight.set(destination.left + key.image.left * scaleX,
                              destination.top + key.image.top * scaleY,
                              destination.left + key.image.right * scaleX,
                              destination.top + key.image.bottom * scaleY);
                canvas.drawRoundRect(highlight, corner, corner,
                                     key.latched ? latchedPaint : pressedPaint);
            }
        }
    }

    /**
     * The keyboard, drawn once and kept at the size it is shown at.
     *
     * Drawing it again on every invalidate would be forty keys and a hundred
     * and fifty legends for each key press, and a press only puts a highlight
     * over a picture that has not changed.
     */
    private Bitmap rendered() {
        if (picture != null && picture.getWidth() == destination.width()
                            && picture.getHeight() == destination.height()) {
            return picture;
        }

        picture = Bitmap.createBitmap(destination.width(), destination.height(),
                                      Bitmap.Config.ARGB_8888);
        Canvas into = new Canvas(picture);
        into.scale(destination.width() / (float) sourceWidth,
                   destination.height() / (float) sourceHeight);
        plate.draw(into);
        return picture;
    }

    private Key keyAt(float x, float y) {
        if (!skin.drawn() || scale <= 0) return null;

        int imageX = Math.round((x - destination.left) / scaleX);
        int imageY = Math.round((y - destination.top) / scaleY);

        for (Row row : rows) {
            for (Key key : row.keys) {
                if (key.touch.contains(imageX, imageY)) return key;
            }
        }
        return null;
    }

    /**
     * Told which key was tapped, instead of the machine being told.
     *
     * The profile editor needs a way to say "that key", and this keyboard
     * already knows where every one of the forty is and what it is called.
     * Pointing at a picture of the real thing beats choosing SYMBOL SHIFT off a
     * list of forty names.
     */
    public interface Picker {
        void picked(int keycode);
    }

    private Picker picker;

    public void setPicker(Picker picker) {
        this.picker = picker;
    }

    private void send(Key key, boolean pressed) {
        if (picker != null) {
            // On the press, not the release: the highlight is already showing
            // and waiting for the finger to lift would feel slow.
            if (pressed) picker.picked(key.keycode);
            return;
        }

        // The modifier first going down and last coming up, so the machine
        // never sees the key without its shift.
        if (key.modifier != 0 && pressed) FuseNative.key(key.modifier, true);

        FuseNative.key(key.keycode, pressed);

        if (key.modifier != 0 && !pressed && !isLatched(key.modifier)) {
            FuseNative.key(key.modifier, false);
        }
    }

    /**
     * Whether a shift is being held by its own key.
     *
     * A latched CAPS SHIFT and then GRAPH, which is CAPS SHIFT and 9, would
     * otherwise let go of the latch on the way out: the combination would
     * release a shift the user is still holding.
     */
    private boolean isLatched(int keycode) {
        for (Row row : rows) {
            for (Key key : row.keys) {
                if (key.keycode == keycode && key.modifier == 0 && key.latched) {
                    return true;
                }
            }
        }
        return false;
    }

    private void press(int pointerId, Key key) {
        if (key == null) return;

        // Tapping a latched shift is how you let it go again.
        if (key.latched) {
            key.latched = false;
            key.pressed = false;
            send(key, false);
            invalidate();
            announce(key);
            return;
        }

        pointers.put(pointerId, key);
        key.pressed = true;
        send(key, true);
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        invalidate();

        // Nothing to latch a shift for while picking one: it is being named,
        // not used, and a latched shift would stay lit after the tap.
        if (key.canLatch && picker == null) {
            handler.postDelayed(() -> latch(pointerId, key), LATCH_MS);
        }
    }

    private void latch(int pointerId, Key key) {
        // Only if that same press is still being held.
        if (pointers.get(pointerId) != key || key.latched) return;

        key.latched = true;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        invalidate();
        announce(key);
    }

    private void release(int pointerId) {
        Key key = pointers.get(pointerId);
        if (key == null) return;

        pointers.remove(pointerId);

        // A latched shift stays down until it is tapped again.
        if (key.latched) return;

        key.pressed = false;
        send(key, false);
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int index = event.getActionIndex();
        int pointerId = event.getPointerId(index);

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                press(pointerId, keyAt(event.getX(index), event.getY(index)));
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                release(pointerId);
                return true;

            case MotionEvent.ACTION_CANCEL:
                for (int i = pointers.size() - 1; i >= 0; i--) {
                    release(pointers.keyAt(i));
                }
                return true;

            default:
                return true;
        }
    }

    // --- accessibility ----------------------------------------------------

    /*
     * The keyboard is one bitmap, so without this it is a single unnamed
     * View: nothing can say which key it means, and a test would be reduced
     * to tapping coordinates measured off the artwork. Each key is published
     * as a virtual node instead, named the way the Spectrum names it, so
     * both a screen reader and UI Automator can address "ENTER" or "CAPS
     * SHIFT" and land on the right pixels.
     */

    private final List<Key> flat = new ArrayList<>();

    private List<Key> keys() {
        if (flat.isEmpty()) {
            for (Row row : rows) {
                for (Key key : row.keys) flat.add(key);
            }
        }
        return flat;
    }

    /** Where a key is on the screen, which is what the node has to report. */
    private void screenBounds(Key key, Rect out) {
        int[] location = new int[2];
        getLocationOnScreen(location);

        int x = location[0] + destination.left;
        int y = location[1] + destination.top;

        out.set(x + Math.round(key.image.left * scaleX),
                y + Math.round(key.image.top * scaleY),
                x + Math.round(key.image.right * scaleX),
                y + Math.round(key.image.bottom * scaleY));
    }

    private final AccessibilityNodeProvider provider = new AccessibilityNodeProvider() {

        @Override
        public AccessibilityNodeInfo createAccessibilityNodeInfo(int virtualViewId) {
            if (virtualViewId == HOST_VIEW_ID) {
                AccessibilityNodeInfo host =
                        AccessibilityNodeInfo.obtain(SpectrumKeyboardView.this);
                onInitializeAccessibilityNodeInfo(host);

                for (int i = 0; i < keys().size(); i++) {
                    host.addChild(SpectrumKeyboardView.this, i);
                }
                return host;
            }

            if (virtualViewId < 0 || virtualViewId >= keys().size()) return null;
            Key key = keys().get(virtualViewId);

            AccessibilityNodeInfo node = AccessibilityNodeInfo.obtain(
                    SpectrumKeyboardView.this, virtualViewId);

            Rect bounds = new Rect();
            screenBounds(key, bounds);

            node.setPackageName(getContext().getPackageName());
            node.setClassName(Button.class.getName());
            node.setContentDescription(key.name);
            node.setText(key.name);
            node.setParent(SpectrumKeyboardView.this);
            node.setBoundsInScreen(bounds);
            node.setEnabled(true);
            node.setVisibleToUser(true);
            node.setFocusable(true);
            node.setClickable(true);
            node.setCheckable(key.canLatch);
            node.setChecked(key.latched);
            node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);

            if (key.canLatch) {
                node.setLongClickable(true);
                node.addAction(
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK);
            }

            return node;
        }

        @Override
        public List<AccessibilityNodeInfo> findAccessibilityNodeInfosByText(
                String text, int virtualViewId) {

            List<AccessibilityNodeInfo> found = new ArrayList<>();
            if (text == null) return found;

            for (int i = 0; i < keys().size(); i++) {
                if (keys().get(i).name.equalsIgnoreCase(text.trim())) {
                    found.add(createAccessibilityNodeInfo(i));
                }
            }
            return found;
        }

        @Override
        public boolean performAction(int virtualViewId, int action, Bundle arguments) {
            if (virtualViewId < 0 || virtualViewId >= keys().size()) return false;
            Key key = keys().get(virtualViewId);

            // A tap through accessibility is a press and a release; Fuse
            // reads the keyboard once a frame and the release is held back
            // until the next one, so the machine still sees them apart.
            if (action == AccessibilityNodeInfo.ACTION_CLICK) {
                press(ACCESSIBILITY_POINTER, key);
                release(ACCESSIBILITY_POINTER);
                return true;
            }

            if (action == AccessibilityNodeInfo.ACTION_LONG_CLICK && key.canLatch) {
                press(ACCESSIBILITY_POINTER, key);
                latch(ACCESSIBILITY_POINTER, key);
                pointers.remove(ACCESSIBILITY_POINTER);
                return true;
            }

            return false;
        }
    };

    /** No real pointer will ever have this id. */
    private static final int ACCESSIBILITY_POINTER = -42;

    @Override
    public AccessibilityNodeProvider getAccessibilityNodeProvider() {
        return provider;
    }

    /**
     * Keeps a latched shift's node in step with the highlight.
     *
     * Only when something is listening: sending an event with accessibility
     * switched off throws, and off is the normal case.
     */
    private void announce(Key key) {
        AccessibilityManager manager = (AccessibilityManager)
                getContext().getSystemService(Context.ACCESSIBILITY_SERVICE);
        if (manager == null || !manager.isEnabled()) return;

        ViewParent parent = getParent();
        if (parent == null) return;

        int id = keys().indexOf(key);
        if (id < 0) return;

        AccessibilityEvent event = AccessibilityEvent.obtain(
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        event.setPackageName(getContext().getPackageName());
        event.setSource(this, id);
        parent.requestSendAccessibilityEvent(this, event);
    }
}
