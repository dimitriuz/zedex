package dev.ldlab.zedex.view;

import dev.ldlab.zedex.FuseNative;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

/**
 * How far an RZX recording has played, as a thin bar along the foot of the
 * picture.
 *
 * A bar rather than a number: a percentage over the picture is something to
 * read, and a recording is something to watch. The count comes from
 * {@link FuseNative#rzxProgress}, which counts frames as Fuse plays them.
 *
 * Always laid out, and simply draws nothing while no recording is playing -
 * the same choice the fullscreen disk lamp makes in {@link ActivityLights}.
 * Showing and hiding it would be a layout pass each time, and this sits over
 * the picture.
 *
 * Kept out of the accessibility tree. What it says changes every poll, and a
 * view whose description never settles keeps the tree from settling too,
 * which is how the activity lamps once took the whole UI Automator suite down.
 */
public final class RzxProgress extends View {

    /** Five times a second: the bar moves by a pixel every few seconds anyway. */
    private static final long POLL_MS = 200;

    /** The keyboard's pressed-key blue, which the lamps use for "reading". */
    private static final int FILL = 0xff00b0c8;

    private final Paint backing = new Paint();
    private final Paint fill = new Paint();

    /** Thousandths played, or -1 for nothing playing. */
    private int progress = -1;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            int now = FuseNative.rzxProgress();
            if (now != progress) {
                progress = now;
                invalidate();
            }
            handler.postDelayed(this, POLL_MS);
        }
    };

    public RzxProgress(Context context) {
        super(context);

        backing.setColor(Palette.SCRIM);
        fill.setColor(FILL);

        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setClickable(false);
        setFocusable(false);
    }

    /** How tall the bar is, for the layout that places it. */
    public static int thickness(Context context) {
        return Math.max(2, Math.round(4 * context.getResources()
                                              .getDisplayMetrics().density));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (progress < 0) return;

        int width = getWidth();
        int height = getHeight();
        int done = (int) ((long) width * progress / 1000);

        canvas.drawRect(done, 0, width, height, backing);
        canvas.drawRect(0, 0, done, height, fill);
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
