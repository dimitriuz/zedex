package dev.ldlab.zedex.media;

import dev.ldlab.zedex.work.Work;
import dev.ldlab.zedex.FuseNative;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/**
 * Screenshots and recordings, taken from the frames Fuse draws.
 *
 * Everything starts on the emulation thread, in a callback Fuse makes at the
 * end of a frame, and that thread must not be kept waiting: it is the thread
 * the machine runs on, and anything slow there is heard as a stutter. So the
 * callback does nothing but copy the pixels into a spare buffer and hand them
 * over; a thread of its own does the encoding.
 *
 * When there is no buffer spare the frame is dropped rather than waited for.
 * A recording that skips a frame is better than a machine that hesitates.
 */
public final class Recorder {

    private static final String TAG = "Zedex";

    /** Deep enough to ride out a slow write, shallow enough to stay current. */
    private static final int SPARE_FRAMES = 8;

    /** Sound batches are smaller than a picture and arrive more often, so
        they get a deeper pool of their own. A dropped batch is a hole in
        the sound, so this is deeper still than the picture pool: the encode
        thread must fall about a sixth of a second behind before sound is
        lost rather than merely late. */
    private static final int SPARE_AUDIO = 32;

    /** What a recording is written as. */
    public enum Format {
        GIF("gif", GifRecording.INTERVAL),
        MP4("mp4", 0);

        public final String extension;

        /** Frames closer together than this are not worth keeping. */
        final long minimumIntervalNanos;

        Format(String extension, long minimumIntervalNanos) {
            this.extension = extension;
            this.minimumIntervalNanos = minimumIntervalNanos;
        }
    }

    /** Told when a file is finished, on the main thread. */
    public interface Listener {
        void finished(File file, String error);
    }

    private Recorder() {
    }

    private static final Handler main = new Handler(Looper.getMainLooper());

    // --- what the emulation thread reads ---------------------------------

    private static ByteBuffer pixels;
    private static int stride;

    private static volatile boolean recording;
    private static long lastFrameAt;
    private static long minimumInterval;
    /** Set on the emulation thread when a sound batch arrives, before it
        is queued - so the encoder thread knows sound is coming even if
        every batch up to then was dropped for want of a spare buffer. */
    private static volatile boolean sawAudio;

    /**
     * Where the next screenshot goes and who to tell, as one thing.
     *
     * Two volatile fields were two: volatile gives visibility, not atomicity,
     * and the pair was read and cleared in four separate steps. Ask twice
     * inside one frame - a double tap is well under twenty milliseconds - and
     * a second request landing between the emulation thread's read and its
     * clear was erased before it was ever seen: no file, and its listener
     * never fired, so anything waiting on that listener waited for ever. A
     * narrower interleaving paired one request's file with the other's
     * listener. getAndSet takes both, or neither.
     */
    private static final java.util.concurrent.atomic.AtomicReference<Shot>
            pendingShot = new java.util.concurrent.atomic.AtomicReference<>();

    /** A screenshot that has been asked for and not yet taken. */
    private static final class Shot {
        final File file;
        final Listener whenDone;

        Shot(File file, Listener whenDone) {
            this.file = file;
            this.whenDone = whenDone;
        }
    }

    // --- the encoding thread ---------------------------------------------

    private static final BlockingQueue<Frame> spare =
            new ArrayBlockingQueue<>(SPARE_FRAMES);
    private static final BlockingQueue<Frame> audioSpare =
            new ArrayBlockingQueue<>(SPARE_AUDIO);
    // Separate queues, not one shared FIFO: a backlog of pictures must not
    // hold sound batches behind it. The encode loop drains every sound
    // batch it can see before taking the next picture.
    private static final BlockingQueue<Frame> videoQueued =
            new ArrayBlockingQueue<>(SPARE_FRAMES);
    private static final BlockingQueue<Frame> audioQueued =
            new ArrayBlockingQueue<>(SPARE_AUDIO);

    private static Thread worker;
    private static File target;
    private static Format format;
    private static Listener listener;
    private static int dropped;

    private static final class Frame {
        byte[] pixels;
        int[] palette;
        int width;
        int height;
        int stride;
        long at;
        boolean last;
        // Audio batches travel through the same queue, in the order they
        // were produced, so the encoder sees sound and picture interleaved
        // as the machine made them. A batch has no pixels.
        boolean audio;
        short[] samples;
        // How many of `samples` this batch actually holds. The buffer is
        // grown to the largest batch seen and reused, so its length is a
        // capacity, not a count - encoding the whole array would splice a
        // stale tail from an earlier batch into the sound.
        int sampleCount;
        int sampleRate;
        int channels;
    }

    // --- starting and stopping -------------------------------------------

    public static boolean isRecording() {
        return recording;
    }

    /**
     * Begins a recording. The encoder is not built until the first frame
     * arrives, because that is when the machine's size and palette are known.
     */
    public static synchronized boolean start(File file, Format chosen, Listener whenDone) {
        // The previous recording's file is not finished until its thread is.
        if (recording || (worker != null && worker.isAlive())) return false;

        target = file;
        format = chosen;
        listener = whenDone;
        dropped = 0;
        lastFrameAt = 0;
        sawAudio = false;
        minimumInterval = chosen.minimumIntervalNanos;

        videoQueued.clear();
        audioQueued.clear();
        spare.clear();
        audioSpare.clear();
        for (int i = 0; i < SPARE_FRAMES; i++) spare.offer(new Frame());
        for (int i = 0; i < SPARE_AUDIO; i++) audioSpare.offer(new Frame());

        // Its own thread rather than dev.ldlab.zedex.work.Work: this one
        // runs for the whole length of a recording, draining a queue until it
        // is told to stop, and a task like that in a bounded pool holds a
        // lane for minutes while everything short queues behind it. Kept as a
        // field because stopping is done by joining it.
        worker = new Thread(Recorder::encode, "fuse-recorder");
        worker.start();

        recording = true;
        FuseNative.setRecording(true);
        // Only an MP4 has a track for sound; asking for it for a GIF would
        // only fill the queue with batches nobody reads.
        FuseNative.setAudioRecording(chosen == Format.MP4);

        return true;
    }

    /** Ends it, and reports the finished file once it is really written. */
    public static synchronized void stop() {
        if (!recording) return;

        recording = false;
        FuseNative.setRecording(false);
        FuseNative.setAudioRecording(false);

        Frame end = new Frame();
        end.last = true;

        // The queue is bounded and the encoder may be behind, so make room
        // rather than block the caller, which is the UI thread.
        for (int i = 0; i <= SPARE_FRAMES && !videoQueued.offer(end); i++) {
            videoQueued.poll();
        }
    }

    /**
     * Waits for the encoder to close the file, for as long as it is given.
     *
     * Only for shutting down. {@link #stop} deliberately does not wait - it runs
     * on the UI thread - but a process about to exit has to, or the film it was
     * writing ends mid-frame. Returns whether the encoder actually finished.
     */
    public static boolean waitForFile(long milliseconds) {
        Thread encoder;

        synchronized (Recorder.class) {
            encoder = worker;
        }

        if (encoder == null) return true;

        try {
            encoder.join(milliseconds);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        return !encoder.isAlive();
    }

    // --- called on the emulation thread ----------------------------------

    /** One frame, straight from {@code uidisplay_frame_end}. */
    public static void frame(int width, int height) {
        if (!recording) return;

        long now = System.nanoTime();
        if (lastFrameAt != 0 && now - lastFrameAt < minimumInterval) return;

        Frame frame = spare.poll();
        if (frame == null) {
            dropped++;
            return;
        }

        read(frame, width, height, now);

        if (!videoQueued.offer(frame)) {
            dropped++;
            spare.offer(frame);
            return;
        }

        lastFrameAt = now;
    }

    /**
     * One batch of sound, straight from {@code sound_lowlevel_frame}.
     *
     * As with {@link #frame}: copy into a spare buffer and hand over, or
     * drop it when none is spare. A recording with a gap in the sound is
     * better than a machine that hesitates.
     */
    public static void audio(short[] samples, int sampleRate, int channels) {
        if (!recording || format != Format.MP4 || samples == null
                || samples.length == 0 || sampleRate <= 0 || channels <= 0) return;

        sawAudio = true;

        Frame batch = audioSpare.poll();
        if (batch == null) {
            dropped++;
            return;
        }

        if (batch.samples == null || batch.samples.length < samples.length) {
            batch.samples = new short[samples.length];
        }
        System.arraycopy(samples, 0, batch.samples, 0, samples.length);

        batch.sampleCount = samples.length;
        batch.audio = true;
        batch.sampleRate = sampleRate;
        batch.channels = channels;
        batch.at = System.nanoTime();

        if (!audioQueued.offer(batch)) {
            dropped++;
            audioSpare.offer(batch);
        }
    }

    /** The frame a screenshot was asked for. */
    public static void screenshot(int width, int height) {
        Shot shot = pendingShot.getAndSet(null);
        if (shot == null) return;

        Frame frame = new Frame();
        read(frame, width, height, System.nanoTime());

        // Encoding a PNG of a whole frame and writing it: short, but not so
        // short that it belongs on the emulation thread that produced it.
        Work.run("screenshot", () -> writePng(frame, shot.file, shot.whenDone));
    }

    /** Copies the frame out while the emulation thread is held in the callback. */
    private static void read(Frame frame, int width, int height, long now) {
        if (pixels == null) {
            pixels = FuseNative.frameBuffer();
            stride = FuseNative.frameStride();
        }

        int length = height * stride;
        if (frame.pixels == null || frame.pixels.length < length) {
            frame.pixels = new byte[length];
        }

        pixels.position(0);
        pixels.get(frame.pixels, 0, length);

        frame.palette = FuseNative.palette();
        frame.width = width;
        frame.height = height;
        frame.stride = stride;
        frame.at = now;
        frame.last = false;
    }

    /** Asks for the next frame to be written as a PNG. */
    public static void screenshotTo(File file, Listener whenDone) {
        pendingShot.set(new Shot(file, whenDone));
        FuseNative.captureScreenshot();
    }

    /**
     * Drops a screenshot that was asked for and never answered.
     *
     * {@link #screenshot} clears both fields when the frame arrives, and the
     * frame usually does. When it does not - the machine paused between the
     * ask and the next frame, or the surface went away - the Listener stays in
     * a static field, and a Listener is {@code Capture::report}, which holds
     * the Activity. Called from {@code EmulatorActivity.onDestroy} so that a
     * screenshot nobody will ever answer does not outlive the screen that
     * asked for it.
     */
    public static void forgetPendingScreenshot() {
        pendingShot.set(null);
    }

    // --- encoding ---------------------------------------------------------

    private static void encode() {
        File file = target;
        Listener whenDone = listener;

        // Let go of it now the local copy has it. A Listener here is
        // Capture::report, and Capture holds the Activity - so a static field
        // still pointing at one after the recording finishes pins
        // EmulatorActivity, EmulatorLayout, every keyboard plate and every
        // cached bitmap for the life of the process.
        //
        // Invisible in the ordinary case, because that activity is
        // process-lifetime anyway. Not invisible when it is recreated, which
        // it deliberately is on a language change - record something, change
        // the language, and the whole old view tree is unreclaimable.
        //
        // Safe to clear here rather than at the end: start() refuses while the
        // worker is alive, so nothing can have written a new listener between
        // that copy and this.
        listener = null;
        target = null;

        Recording out = null;
        String failure = null;

        try {
            while (true) {
                // Sound first, whatever is waiting: a batch of sound is
                // small, and letting pictures queue ahead of it is how a
                // slow encode thread turns into holes in the sound. But
                // only one batch at a time - draining every batch that is
                // waiting before taking a picture starves the pictures
                // entirely when sound arrives continuously, and then no
                // picture is ever encoded and the file has no video track.
                Frame frame = audioQueued.poll();
                if (frame != null) {
                    out = handle(out, file, frame);
                    continue;
                }

                frame = videoQueued.take();
                if (frame.last) break;

                out = handle(out, file, frame);
            }

            // The last picture is not the last sound: batches produced
            // with the final frame are still queued behind it.
            Frame frame;
            while ((frame = audioQueued.poll()) != null) {
                out = handle(out, file, frame);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            Log.w(TAG, "recording " + file, e);
            failure = e.getMessage();
        }

        try {
            if (out != null) out.close();
            else if (failure == null) failure = "nothing was recorded";
        } catch (Exception e) {
            Log.w(TAG, "finishing " + file, e);
            if (failure == null) failure = e.getMessage();
        }

        if (failure != null) file.delete();
        else if (dropped > 0) Log.i(TAG, dropped + " frames dropped while recording");

        report(whenDone, file, failure);
    }

    /** Hands one queued batch to the recording, opening it on the first. */
    private static Recording handle(Recording out, File file, Frame frame)
            throws Exception {
        try {
            // Built on the first batch of either kind, not only on the
            // first picture: sound batches are produced during a frame,
            // before the picture is handed over, and the MP4's muxer must
            // not start before the audio encoder has had its chance to
            // declare a track. The palette table is a static lookup,
            // unlike the pixel buffer read() copies on the emulation thread.
            if (out == null) {
                out = open(file, frame.audio ? FuseNative.palette()
                                             : frame.palette);
            }
            if (frame.audio) {
                out.audio(frame.sampleRate, frame.channels,
                          java.util.Arrays.copyOf(frame.samples,
                                                  frame.sampleCount),
                          frame.at);
            } else {
                out.frame(frame.pixels, frame.width, frame.height,
                          frame.stride, frame.at);
            }
            return out;
        } finally {
            (frame.audio ? audioSpare : spare).offer(frame);
        }
    }

    private static Recording open(File file, int[] palette) throws IOException {
        return format == Format.GIF ? new GifRecording(file, palette)
                                    : new Mp4Recording(file, palette, sawAudio);
    }

    private static void writePng(Frame frame, File file, Listener whenDone) {
        String failure = null;

        try {
            int[] colours = new int[frame.width * frame.height];

            for (int y = 0; y < frame.height; y++) {
                int source = y * frame.stride;
                int target = y * frame.width;

                for (int x = 0; x < frame.width; x++) {
                    colours[target + x] = argb(
                            frame.palette[frame.pixels[source + x] & 0x0f]);
                }
            }

            Bitmap bitmap = Bitmap.createBitmap(colours, frame.width, frame.height,
                                                Bitmap.Config.ARGB_8888);

            try (OutputStream out =
                         new BufferedOutputStream(new FileOutputStream(file))) {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw new IOException("the image could not be encoded");
                }
            } finally {
                bitmap.recycle();
            }
        } catch (Exception e) {
            Log.w(TAG, "screenshot " + file, e);
            failure = e.getMessage();
            file.delete();
        }

        report(whenDone, file, failure);
    }

    /** The renderer's colours are 0xAABBGGRR; a Bitmap wants 0xAARRGGBB. */
    private static int argb(int rgba) {
        return (rgba & 0xff00ff00)
             | ((rgba & 0xff) << 16)
             | ((rgba >> 16) & 0xff);
    }

    private static void report(Listener whenDone, File file, String error) {
        if (whenDone == null) return;
        main.post(() -> whenDone.finished(file, error));
    }
}
