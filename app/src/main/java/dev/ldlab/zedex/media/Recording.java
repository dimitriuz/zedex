package dev.ldlab.zedex.media;

import java.io.File;
import java.io.IOException;

/**
 * Somewhere frames are being written, for as long as the recording lasts.
 *
 * Implementations are only ever touched from {@link Recorder}'s own thread,
 * so none of them needs to be thread safe.
 */
public interface Recording {

    /**
     * One frame, as palette indices.
     *
     * @param pixels    indices into the palette the recording was made with
     * @param width     what the machine is drawing, which can change
     * @param height    likewise
     * @param stride    how far apart the rows are, which is not the width
     * @param timestampNanos when the frame was drawn, on a monotonic clock
     */
    void frame(byte[] pixels, int width, int height, int stride, long timestampNanos)
            throws IOException;

    /**
     * One batch of sound samples, interleaved by channel.
     *
     * Only an MP4 recording has a track for sound; other formats ignore
     * this. The encoder is built from the first batch, because that is when
     * the device's sample rate and channel count are known.
     *
     * @param samples       signed 16-bit samples, channel-interleaved
     * @param sampleRate    frames a second the samples were produced at
     * @param channels      channels in each frame of {@code samples}
     * @param timestampNanos when the batch was produced, on the same clock
     *                      as {@link #frame}'s, so the two tracks stay in sync
     */
    default void audio(int sampleRate, int channels, short[] samples,
                       long timestampNanos) throws IOException {
    }

    /** Frames closer together than this are dropped, or 0 to take them all. */
    long minimumIntervalNanos();

    /** Finishes the file. Throws if there is nothing worth keeping. */
    void close() throws IOException;

    File file();
}
