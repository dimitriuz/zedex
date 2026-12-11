package dev.ldlab.zedex.view;

import dev.ldlab.zedex.FuseNative;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/**
 * Where an RZX recording has got to: a pause button, the time played and the
 * time in all, and under them a thin bar that a touch can seek along.
 *
 * Always laid out, and simply draws nothing - and takes no touch - while no
 * recording is playing, the same choice the fullscreen disk lamp makes in
 * {@link ActivityLights}. Showing and hiding it would be a layout pass each
 * time, and this sits over the picture.
 *
 * <b>The row fades, the bar does not.</b> The pause button and the time are
 * controls, and go with the others when they are set to fade for want of a
 * touch ({@link #setRowAlpha}); the bar is an indicator, and a recording with
 * nothing to say how far it has to go is the thing that was asked for in the
 * first place. A faded row takes no touch, so the press that wakes it is the
 * layout's and nothing else's.
 *
 * <b>A seek is a press and a lift.</b> Dragging only moves what is shown, so
 * the picture is not replayed once for every pixel; the machine is asked once,
 * on the lift. See {@link FuseNative#rzxSeek} for what that costs.
 *
 * Kept out of the accessibility tree. What it says changes every poll, and a
 * view whose description never settles keeps the tree from settling too,
 * which is how the activity lamps once took the whole UI Automator suite down.
 * Pause is in the ☰ menu and the quick bar for anyone who cannot see this.
 */
public final class RzxProgress extends View {

    /** Five times a second: the bar moves by a pixel every few seconds anyway. */
    private static final long POLL_MS = 200;

    /** The keyboard's pressed-key blue, which the lamps use for "reading". */
    private static final int FILL = 0xff00b0c8;

    private static final float ROW_DP = 32;
    private static final float BAR_DP = 4;

    private final Paint backing = new Paint();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path();

    private final float density;

    /** Frames played, in all, and a thousand times the frames a second; null: not playing. */
    private int[] frames;

    /** Where a finger is, as a fraction of the way along, or -1 for none. */
    private float dragging = -1f;
    private boolean onButton;

    private boolean paused;
    private float rowAlpha = 1f;

    private Runnable onTogglePause;
    private Runnable onSeek;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            int[] now = FuseNative.rzxFrames();
            if (!same(now, frames)) {
                frames = now;
                invalidate();
            }
            handler.postDelayed(this, POLL_MS);
        }
    };

    public RzxProgress(Context context) {
        super(context);

        density = context.getResources().getDisplayMetrics().density;

        backing.setColor(Palette.SCRIM);
        fill.setColor(FILL);
        glyph.setColor(0xffffffff);
        text.setColor(0xffffffff);
        text.setTextSize(12 * context.getResources().getDisplayMetrics().scaledDensity);
        text.setTypeface(android.graphics.Typeface.MONOSPACE);

        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setFocusable(false);
    }

    /** How tall the strip is, for the layout that places it. */
    public static int height(Context context) {
        return Math.round((ROW_DP + BAR_DP) * context.getResources()
                                                      .getDisplayMetrics().density);
    }

    /** What pressing the button does; the activity owns pausing. */
    public void setOnTogglePause(Runnable toggle) {
        onTogglePause = toggle;
    }

    /** Called just before a seek, so the machine can be running for it. */
    public void setOnSeek(Runnable before) {
        onSeek = before;
    }

    /** Which glyph the button shows: play while paused, pause otherwise. */
    public void setPaused(boolean now) {
        if (paused == now) return;

        paused = now;
        invalidate();
    }

    /** How much of the row shows, 0 to 1; the layout's fade for want of a touch. */
    public void setRowAlpha(float alpha) {
        if (rowAlpha == alpha) return;

        rowAlpha = alpha;
        invalidate();
    }

    private static boolean same(int[] a, int[] b) {
        if (a == null || b == null) return a == b;
        return a[0] == b[0] && a[1] == b[1] && a[2] == b[2];
    }

    private float rowHeight() {
        return ROW_DP * density;
    }

    /** m:ss, or h:mm:ss once it is an hour long. */
    private static String clock(long seconds) {
        if (seconds < 0) seconds = 0;
        long hours = seconds / 3600;
        long minutes = seconds / 60 % 60;
        long secs = seconds % 60;

        return hours > 0
                ? String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, secs)
                : String.format(Locale.ROOT, "%d:%02d", minutes, secs);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (frames == null) return;

        int width = getWidth();
        int height = getHeight();
        float bar = BAR_DP * density;
        float row = rowHeight();

        long total = frames[1];
        float fraction = dragging >= 0 ? dragging
                       : total > 0 ? Math.min(1f, frames[0] / (float) total) : 0f;
        float done = width * fraction;

        // The bar, always.
        canvas.drawRect(done, height - bar, width, height, backing);
        canvas.drawRect(0, height - bar, done, height, fill);

        if (rowAlpha <= 0.01f) return;

        // The row, over the foot of the picture.
        int scrim = Palette.SCRIM;
        backing.setAlpha(Math.round((scrim >>> 24) * rowAlpha));
        canvas.drawRect(0, height - bar - row, width, height - bar, backing);
        backing.setColor(scrim);

        glyph.setAlpha(Math.round(255 * rowAlpha));
        text.setAlpha(Math.round(255 * rowAlpha));

        // The button: two bars, or a triangle.
        float top = height - bar - row;
        float size = row * 0.3f;
        float cx = row / 2f;
        float cy = top + row / 2f;

        shape.reset();
        if (paused) {
            shape.moveTo(cx - size * 0.6f, cy - size);
            shape.lineTo(cx + size * 0.9f, cy);
            shape.lineTo(cx - size * 0.6f, cy + size);
            shape.close();
            canvas.drawPath(shape, glyph);
        } else {
            canvas.drawRect(cx - size * 0.8f, cy - size, cx - size * 0.2f, cy + size, glyph);
            canvas.drawRect(cx + size * 0.2f, cy - size, cx + size * 0.8f, cy + size, glyph);
        }

        // The time, from frames and the frame rate. Without a rate there is
        // nothing honest to say, so the button and the bar stand alone.
        if (frames[2] > 0) {
            long shown = dragging >= 0 ? Math.round(total * dragging) : frames[0];
            String line = clock(shown * 1000L / frames[2]) + " / "
                        + clock(total * 1000L / frames[2]);

            float baseline = cy - (text.ascent() + text.descent()) / 2f;
            canvas.drawText(line, row + 4 * density, baseline, text);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // Nothing playing, or the row faded away: not ours, and the press goes
        // on to whatever is under it - which is how it wakes the controls.
        if (frames == null || rowAlpha < 0.5f) return false;

        float x = event.getX();
        float fraction = Math.max(0f, Math.min(1f, x / Math.max(1, getWidth())));

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                onButton = x < rowHeight() && event.getY() < getHeight() - BAR_DP * density;
                if (!onButton) dragging = fraction;

                getParent().requestDisallowInterceptTouchEvent(true);
                invalidate();
                return true;

            case MotionEvent.ACTION_MOVE:
                if (!onButton) {
                    dragging = fraction;
                    invalidate();
                }
                return true;

            case MotionEvent.ACTION_UP:
                if (onButton) {
                    if (x < rowHeight() && onTogglePause != null) onTogglePause.run();
                } else if (frames != null && frames[1] > 0) {
                    if (onSeek != null) onSeek.run();
                    FuseNative.rzxSeek(Math.round(frames[1] * fraction));
                }
                dragging = -1f;
                onButton = false;
                invalidate();
                return true;

            case MotionEvent.ACTION_CANCEL:
                dragging = -1f;
                onButton = false;
                invalidate();
                return true;

            default:
                return true;
        }
    }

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
}
