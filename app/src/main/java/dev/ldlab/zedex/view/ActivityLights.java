package dev.ldlab.zedex.view;

import dev.ldlab.zedex.FuseNative;
import dev.ldlab.zedex.R;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;

/**
 * Seven lamps saying what the machine is busy with.
 *
 * A Spectrum gives almost nothing away. A tape that is not running looks like
 * a tape that is, a game that has stopped reading the keyboard looks like one
 * that never did, and a game waiting for a Kempston joystick when Cursor is
 * selected looks simply broken. Each of those is one bit of state the emulator
 * already has, and each of them is the difference between "it does not work"
 * and "it wants something else".
 *
 * Colour says which way the data is going, where anybody can tell. Reading is
 * the cool blue the keyboard uses for a pressed key; writing is amber, because
 * writing is the direction that changes something. Most of the lamps only ever
 * show one of the two, and that is the emulator's limit rather than the
 * display's: a keyboard is only ever read, what the AY does is sound on its way
 * out, and a disk will not say at all — Fuse reports the motor turning and not
 * which way the head is pointing. The tape can say, because the moment its save
 * trap appends a block is visible, and that moment is held for a fifth of a
 * second so it can be seen.
 *
 * Laid out along whichever axis there is room for: a row under the picture in
 * portrait, a column beside it in landscape. The view decides that from the
 * configuration rather than being told, so nothing has to keep the two in step.
 *
 * The state is polled rather than pushed. It changes at 50Hz, which is far
 * faster than an eye reads a lamp and far too fast to be worth a callback and
 * a thread hop each time; a look every {@link #POLL_MS} redraws only when
 * something has actually changed.
 */
public final class ActivityLights extends View {

    /** Long enough to see a flicker, slow enough to cost nothing. */
    private static final long POLL_MS = 100;

    /** One lamp: what it watches, what it looks like, and what it is called. */
    private static final class Lamp {
        final int bit;
        final int icon;
        final int name;
        Drawable image;

        Lamp(int bit, int icon, int name) {
            this.bit = bit;
            this.icon = icon;
            this.name = name;
        }
    }

    /** An icon of 0 means the lamp draws itself; only the AY meter does. */
    private static final int METER = 0;

    private final Lamp[] lamps = {
        new Lamp(FuseNative.ACTIVITY_TAPE, R.drawable.ic_tape, R.string.lamp_tape),
        new Lamp(FuseNative.ACTIVITY_DISK, R.drawable.ic_disk, R.string.lamp_disk),
        // Beside the disk lamp, because it is the same question - where is this
        // machine's storage busy. The only lamp whose two colours really are
        // read and write: an MMC card is driven a sector at a time and the
        // command says which way. Blue is esxDOS reading the card, amber is
        // something on its way onto it - and amber is the one to watch, because
        // that is what has to reach the file.
        new Lamp(FuseNative.ACTIVITY_CARD, R.drawable.ic_card,
                 R.string.lamp_card),
        new Lamp(FuseNative.ACTIVITY_AY, METER, R.string.lamp_ay),
        new Lamp(FuseNative.ACTIVITY_KEYBOARD, R.drawable.ic_keyboard,
                 R.string.lamp_keyboard),
        new Lamp(FuseNative.ACTIVITY_JOYSTICK, R.drawable.ic_joystick,
                 R.string.lamp_joystick),
        // Lit when the machine reads the Kempston mouse's ports, whether or not
        // the mouse is plugged in - which makes it the answer to "does this game
        // use the mouse?", and the moment to go and turn it on.
        new Lamp(FuseNative.ACTIVITY_MOUSE, R.drawable.ic_mouse,
                 R.string.lamp_mouse),
    };

    /** Dark enough to read against any Spectrum screen, like the quick bar. */

    /** Off, taking something in, and putting something out. */
    private static final int IDLE = 0x59ededf2;
    private static final int READING = 0xff00b0c8;

    /**
     * Amber: something going out, and on the mouse lamp something else - the
     * machine asking for a mouse that is not plugged in. Both are "look at
     * this", which is what the colour is for.
     */
    private static final int WRITING = 0xffffb000;

    private static final int ICON_DP = 18;
    private static final int PAD_DP = 5;
    private static final int GAP_DP = 4;

    private final Paint backing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pill = new RectF();
    private final RectF stick = new RectF();

    private final int icon;
    private final int pad;
    private final int gap;

    /** The last published words, so a redraw only happens on a change. */
    private int state;
    private int levels;

    /** Told what the machine is waiting for that somebody has to see to. */
    public interface Wants {
        /** It is reading a mouse that is not plugged in. */
        void mouse();

        /** It is stuck on a disk sector; see {@link FuseNative#stuckSector}. */
        void sector(int sector);
    }

    private Wants wants;

    public void setWants(Wants listener) {
        wants = listener;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            int now = FuseNative.activity();
            int loudness = FuseNative.ayLevels();

            /*
             * Only the disk's own bits are worth a repaint while the disk is all
             * that is drawn. The AY meter's levels change on every poll for as
             * long as anything is playing, and this view is over the picture in
             * fullscreen - so without this it would recomposite the game ten
             * times a second to draw nothing at all.
             */
            boolean changed = diskOnly
                    ? ((now ^ state) & diskBits()) != 0
                    : now != state || loudness != levels;

            // Recorded either way: diskBusy() reads this, not the poll's local.
            state = now;
            levels = loudness;

            if (changed) invalidate();

            // The mouse lamp's amber means the machine is reading the mouse's
            // ports with no mouse plugged in; the activity says what to do about
            // it, once.
            if (wants != null
                    && (now & (FuseNative.ACTIVITY_MOUSE
                               << FuseNative.ACTIVITY_WRITING)) != 0) {
                wants.mouse();
            }

            int stuck = FuseNative.stuckSector();
            if (wants != null && stuck != 0) wants.sector(stuck);

            handler.postDelayed(this, POLL_MS);
        }
    };

    public ActivityLights(Context context) {
        super(context);

        float density = getResources().getDisplayMetrics().density;

        icon = Math.round(ICON_DP * density);
        pad = Math.round(PAD_DP * density);
        gap = Math.round(GAP_DP * density);

        backing.setColor(Palette.SCRIM);

        bar.setColor(WRITING);

        for (Lamp lamp : lamps) {
            if (lamp.icon == METER) continue;

            Drawable image = context.getDrawable(lamp.icon);
            if (image != null) {
                image = image.mutate();
                image.setBounds(0, 0, icon, icon);
            }
            lamp.image = image;
        }

        describe();
    }

    /**
     * Which way the lamps run when the window is not the one to ask: on a second
     * screen they are a strip of their own rather than something beside a
     * picture, and that screen has a shape of its own. Null follows the window.
     */
    private Boolean forced;

    public void setHorizontal(Boolean row) {
        if (forced == null ? row == null : forced.equals(row)) return;

        forced = row;
        requestLayout();
        invalidate();
    }

    /**
     * Whether this is the whole strip or the one lamp fullscreen keeps.
     *
     * Fullscreen gives the picture the strip the lamps were taking, and that is
     * the point of it — but a disk being written to is the one thing worth
     * interrupting it for, because the answer to "can I close this now" is on
     * that lamp and nowhere else. So fullscreen keeps the disk and drops the
     * other six.
     *
     * The lamp that is kept draws nothing at all while the disk is idle, rather
     * than the view being hidden and shown as the motor turns. Hiding it would
     * mean a layout pass every time a drive was touched — and this sits over the
     * picture, so a layout pass is the picture moving. Nothing to see and
     * nothing to lay out again is the same thing to look at and much less to go
     * wrong.
     */
    private boolean diskOnly;

    public void setDiskOnly(boolean only) {
        if (diskOnly == only) return;

        diskOnly = only;
        requestLayout();   // one lamp is not the size of seven
        invalidate();
    }

    /** Whether this is the one lamp, which decides where the box goes. */
    public boolean diskOnly() {
        return diskOnly;
    }

    /** The disk lamp, which is the only one {@link #diskOnly} draws. */
    private Lamp diskLamp() {
        for (Lamp lamp : lamps) {
            if (lamp.bit == FuseNative.ACTIVITY_DISK) return lamp;
        }
        return null;
    }

    /** Lit and writing together: the two bits the disk lamp is made of. */
    private static int diskBits() {
        return FuseNative.ACTIVITY_DISK
             | (FuseNative.ACTIVITY_DISK << FuseNative.ACTIVITY_WRITING);
    }

    /** Whether a drive is doing something this instant. */
    private boolean diskBusy() {
        return (state & diskBits()) != 0;
    }

    /** A row in portrait, a column in landscape; see the class comment. */
    private boolean horizontal() {
        if (forced != null) return forced;

        return getResources().getConfiguration().orientation
                != Configuration.ORIENTATION_LANDSCAPE;
    }

    // --- size ---------------------------------------------------------------

    /** A lamp is its icon with room around it, and so square. */
    private int lampSize() {
        return icon + pad * 2;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int one = lampSize();
        int count = diskOnly ? 1 : lamps.length;
        int total = one * count + gap * (count - 1);
        int length = resolveSize(total, horizontal() ? widthMeasureSpec : heightMeasureSpec);

        // Given less than its length the strip is drawn smaller, all of it:
        // cut short, it lost the lamps at its end and said nothing.
        shrink = Math.min(1f, length / (float) total);
        int across = Math.round(one * shrink);

        setMeasuredDimension(
                horizontal() ? length : resolveSize(across, widthMeasureSpec),
                horizontal() ? resolveSize(across, heightMeasureSpec) : length);
    }

    /** How much smaller than itself the strip is drawn, to fit its length. */
    private float shrink = 1f;

    // --- drawing ------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        boolean row = horizontal();
        int one = lampSize();
        float radius = one / 2f;

        canvas.scale(shrink, shrink);

        if (diskOnly) {
            // Nothing at all while the drives are quiet: no backing pill, no
            // idle lamp. Over a game, an indicator with nothing to indicate is
            // just something in the way.
            if (!diskBusy()) return;

            Lamp disk = diskLamp();
            if (disk == null || disk.image == null) return;

            pill.set(0, 0, one, one);
            canvas.drawRoundRect(pill, radius, radius, backing);

            boolean writing = (state & (disk.bit << FuseNative.ACTIVITY_WRITING)) != 0;
            disk.image.setTint(writing ? WRITING : READING);

            canvas.save();
            canvas.translate(pill.centerX() - icon / 2f, pill.centerY() - icon / 2f);
            disk.image.draw(canvas);
            canvas.restore();
            return;
        }

        for (int i = 0; i < lamps.length; i++) {
            Lamp lamp = lamps[i];
            int start = i * (one + gap);

            if (row) {
                pill.set(start, 0, start + one, one);
            } else {
                pill.set(0, start, one, start + one);
            }

            canvas.drawRoundRect(pill, radius, radius, backing);

            if (lamp.icon == METER) {
                drawMeter(canvas);
                continue;
            }

            if (lamp.image == null) continue;

            boolean lit = (state & lamp.bit) != 0;
            boolean writing = (state & (lamp.bit << FuseNative.ACTIVITY_WRITING)) != 0;

            lamp.image.setTint(!lit ? IDLE : writing ? WRITING : READING);

            canvas.save();
            canvas.translate(pill.centerX() - icon / 2f, pill.centerY() - icon / 2f);
            lamp.image.draw(canvas);
            canvas.restore();
        }
    }

    /**
     * The AY as three bars rather than one lamp, because it is three
     * independent channels and a chip using one of them is doing something
     * quite different from a chip using all three. The height is the channel's
     * amplitude, so this is a level meter and not three more lamps.
     *
     * A faint full-height track behind each bar keeps it recognisable as a
     * meter while the chip is silent; without it the lamp simply vanishes.
     */
    private void drawMeter(Canvas canvas) {
        float wide = icon / 5f;
        float step = icon / 3f;
        float radius = wide / 2f;

        for (int channel = 0; channel < 3; channel++) {
            int level = (levels >> (channel * 8)) & 0xff;
            float left = pill.centerX() - icon / 2f + channel * step
                       + (step - wide) / 2f;
            float bottom = pill.centerY() + icon / 2f;

            bar.setColor(IDLE);
            stick.set(left, pill.centerY() - icon / 2f, left + wide, bottom);
            canvas.drawRoundRect(stick, radius, radius, bar);

            if (level <= 0) continue;

            // Never shorter than it is wide, so the quietest channel is still
            // a bar and not a dot.
            float tall = Math.max(wide, icon * Math.min(level, 15) / 15f);

            bar.setColor(WRITING);
            stick.set(left, bottom - tall, left + wide, bottom);
            canvas.drawRoundRect(stick, radius, radius, bar);
        }
    }

    // --- accessibility ------------------------------------------------------

    /**
     * One description for the strip, set once and never changed.
     *
     * It is tempting to say what is happening — "tape reading, AY writing" —
     * and that was the first attempt. It made the app untestable and would have
     * made it unusable with a screen reader, for the same reason: a
     * contentDescription that changes ten times a second is ten
     * window-content-changed events a second, the accessibility tree never
     * settles, and anything waiting for it to settle waits for ever. UI
     * Automator could not find the ☰ button any more.
     *
     * So what a screen reader gets is what the strip is, not what it is
     * momentarily doing. Nothing is lost that was ever any use: these are
     * lamps, and a lamp read aloud on every flicker is noise.
     */
    private void describe() {
        setContentDescription(getContext().getString(R.string.lights_name));
    }

    /**
     * A node per lamp, so a screen reader can be told what each one says.
     *
     * The strings for these have existed, and been translated into eight
     * languages, since the lamps were written - {@code lamp_tape},
     * {@code lamp_disk} and the rest, under a comment in {@code strings.xml}
     * promising that "a screen reader gets these". Nothing read them: the names
     * went into {@link Lamp#name} and stopped there, and the only description
     * this view had was the one word above for the whole strip. Sixty-three
     * translated strings reaching nothing.
     *
     * This is not in tension with {@link #describe}'s reasoning, which is
     * right and stands. That is about *events*: a contentDescription rewritten
     * ten times a second is ten window-content-changed events a second and an
     * accessibility tree that never settles, which is what once made the whole
     * suite fail to find the ☰ button. A node provider is asked; it does not
     * announce. Nothing here calls sendAccessibilityEvent or
     * notifyViewAccessibilityStateChanged, so the tree is as quiet as it was -
     * the state is simply current whenever somebody looks.
     *
     * It matters most in fullscreen, where {@link #diskOnly} leaves the disk
     * lamp as the only thing on screen and the design's own answer to "is it
     * safe to close this yet". Sighted, that is one small pill; without this it
     * was nothing at all.
     */
    @Override
    public AccessibilityNodeProvider getAccessibilityNodeProvider() {
        if (provider == null) provider = new Lanterns();
        return provider;
    }

    private Lanterns provider;

    private final class Lanterns extends AccessibilityNodeProvider {

        @Override
        public AccessibilityNodeInfo createAccessibilityNodeInfo(int id) {
            if (id == AccessibilityNodeProvider.HOST_VIEW_ID) {
                AccessibilityNodeInfo host = AccessibilityNodeInfo.obtain(ActivityLights.this);
                onInitializeAccessibilityNodeInfo(host);

                for (int i = 0; i < lamps.length; i++) {
                    if (shows(i)) host.addChild(ActivityLights.this, i);
                }

                return host;
            }

            if (id < 0 || id >= lamps.length || !shows(id)) return null;

            Lamp lamp = lamps[id];
            AccessibilityNodeInfo node =
                    AccessibilityNodeInfo.obtain(ActivityLights.this, id);

            node.setPackageName(getContext().getPackageName());
            node.setClassName(ActivityLights.class.getName());
            node.setParent(ActivityLights.this);
            node.setContentDescription(getContext().getString(lamp.name));
            node.setStateDescription(getContext().getString(stateOf(lamp)));

            // Reachable by touch exploration, but not something to activate:
            // a lamp reports, it does not do.
            node.setFocusable(true);
            node.setClickable(false);
            node.setEnabled(true);
            node.setVisibleToUser(true);

            Rect bounds = new Rect();
            boundsOf(id, bounds);
            node.setBoundsInParent(bounds);

            int[] offset = new int[2];
            getLocationOnScreen(offset);
            bounds.offset(offset[0], offset[1]);
            node.setBoundsInScreen(bounds);

            return node;
        }

        @Override
        public boolean performAction(int id, int action, Bundle arguments) {
            return false;   // nothing here is actionable
        }
    }

    /** Which of {@code lamp_idle}, {@code lamp_reading}, {@code lamp_writing}. */
    private int stateOf(Lamp lamp) {
        if ((state & lamp.bit) == 0) return R.string.lamp_idle;

        return (state & (lamp.bit << FuseNative.ACTIVITY_WRITING)) != 0
                ? R.string.lamp_writing : R.string.lamp_reading;
    }

    /** Whether lamp {@code i} is on screen at all right now. */
    private boolean shows(int i) {
        if (i < 0 || i >= lamps.length) return false;
        if (!diskOnly) return true;

        // Fullscreen shows the disk lamp and only while it is busy; see onDraw.
        return diskBusy() && lamps[i] == diskLamp();
    }

    /**
     * The same arithmetic onDraw uses to place the pill, for one lamp.
     *
     * {@code lampSize()} and {@code horizontal()} rather than fields, because
     * onDraw takes them from those too - two copies of the geometry that could
     * disagree would put a screen reader's focus ring somewhere the lamp is not.
     */
    private void boundsOf(int i, Rect into) {
        int one = lampSize();

        if (diskOnly) {
            into.set(0, 0, one, one);
            return;
        }

        int start = i * (one + gap);

        if (horizontal()) into.set(start, 0, start + one, one);
        else into.set(0, start, one, start + one);

        into.set(Math.round(into.left * shrink), Math.round(into.top * shrink),
                 Math.round(into.right * shrink), Math.round(into.bottom * shrink));
    }

    // --- polling ------------------------------------------------------------

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        handler.post(poll);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        handler.removeCallbacks(poll);
    }

    @Override
    protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);

        // Nothing to look at, nothing to ask about.
        handler.removeCallbacks(poll);
        if (visibility == VISIBLE && isAttachedToWindow()) handler.post(poll);
    }
}
