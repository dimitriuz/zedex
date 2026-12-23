package dev.ldlab.zedex.media;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.Image;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Writes frames as H.264 and sound as AAC in an MP4, through the device's
 * own encoders.
 *
 * The video encoder wants YUV and the machine produces palette indices, but
 * there are only sixteen colours in play: converting the palette once a
 * recording turns every pixel into three table lookups, which is what makes
 * this cheap enough to do on every frame of a 50Hz machine.
 *
 * The size is fixed when the first frame arrives, because that is when the
 * machine's resolution is known. The audio encoder is likewise fixed by the
 * first batch of sound, because that is when the device's sample rate and
 * channel count are known. Both tracks share one timestamp epoch - the
 * first of picture or sound to arrive - so they stay in sync.
 */
public final class Mp4Recording implements Recording {

    private static final String CODEC = MediaFormat.MIMETYPE_VIDEO_AVC;
    private static final String AUDIO_CODEC = MediaFormat.MIMETYPE_AUDIO_AAC;

    /** Sixteen flat colours at 640x480 need very little. */
    private static final int BIT_RATE = 6_000_000;
    private static final int FRAME_RATE = 50;
    private static final int KEYFRAME_SECONDS = 1;

    private static final int SCALE = YuvFrame.SCALE;

    /** The machine's sound is square waves and a beeper; 128 kbps is ample. */
    private static final int AUDIO_BIT_RATE = 128_000;

    private static final long DEQUEUE_TIMEOUT = 10_000;       // microseconds

    private final File file;
    private final YuvFrame yuv;

    private MediaCodec codec;
    private MediaCodec audioCodec;
    private MediaMuxer muxer;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

    private int track = -1;
    private int audioTrack = -1;
    private boolean muxing;
    private boolean audioStarted;
    /** Whether sound batches were seen before this recording opened, so
        the muxer waits for an audio track instead of starting picture-only. */
    private final boolean audioExpected;
    private int width;
    private int height;
    private long firstFrameAt = -1;
    private long frames;

    Mp4Recording(File file, int[] palette, boolean audioExpected) {
        this.file = file;
        this.audioExpected = audioExpected;
        yuv = new YuvFrame(palette);

        // Created here, not in start(): the audio encoder can declare its
        // format before the first picture arrives, and drain() adds tracks
        // to this as soon as either encoder does.
        try {
            muxer = new MediaMuxer(file.getAbsolutePath(),
                                   MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        } catch (IOException e) {
            // start() is the first call that can report a failure; keep the
            // constructor's signature and let it surface there.
            muxerFailed = e;
        }
    }

    @Override
    public File file() {
        return file;
    }

    @Override
    public long minimumIntervalNanos() {
        return 0;                                             // every frame
    }

    @Override
    public void frame(byte[] pixels, int frameWidth, int frameHeight, int stride,
                      long timestampNanos) throws IOException {

        if (codec == null) {
            width = frameWidth * SCALE;
            height = frameHeight * SCALE;
            start();
        }

        // H.264 is fixed size for the life of a stream, so a resolution
        // change part way through - a Timex hi-res mode - is skipped.
        if (frameWidth * SCALE != width || frameHeight * SCALE != height) return;

        if (firstFrameAt < 0) firstFrameAt = timestampNanos;

        int index = codec.dequeueInputBuffer(DEQUEUE_TIMEOUT);
        if (index >= 0) {
            Image.Plane[] planes = codec.getInputImage(index).getPlanes();
            yuv.fill(planes[0].getBuffer(), planes[0].getRowStride(),
                     planes[0].getPixelStride(),
                     planes[1].getBuffer(), planes[2].getBuffer(),
                     planes[1].getRowStride(), planes[1].getPixelStride(),
                     pixels, frameWidth, frameHeight, stride);
            codec.queueInputBuffer(index, 0, width * height * 3 / 2,
                                   (timestampNanos - firstFrameAt) / 1000, 0);
            frames++;
        }

        drain(codec, false, false);
    }

    @Override
    public void audio(int sampleRate, int channels, short[] samples,
                      long timestampNanos) throws IOException {

        // The muxer is already running without an audio track - sound was
        // off, or every batch up to here was dropped - and addTrack cannot
        // join it now. Better a silent film than a crashed recording.
        if (!audioStarted && muxing) return;
        if (!audioStarted) startAudio(sampleRate, channels);
        // A device that changes rate or channel count mid-recording would
        // need a new encoder; the rate is fixed for the life of the stream,
        // so batches at anything else are dropped rather than mislabelled.
        if (sampleRate != audioSampleRate || channels != audioChannels) return;

        if (firstFrameAt < 0) firstFrameAt = timestampNanos;

        int index = audioCodec.dequeueInputBuffer(DEQUEUE_TIMEOUT);
        if (index < 0) return;

        ByteBuffer buffer = audioCodec.getInputBuffer(index);
        buffer.clear();
        buffer.order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (short sample : samples) buffer.putShort(sample);
        audioCodec.queueInputBuffer(index, 0, samples.length * 2,
                                    (timestampNanos - firstFrameAt) / 1000, 0);

        drain(audioCodec, false, true);
    }

    private int audioSampleRate;
    private int audioChannels;

    /** Encoded samples held until the muxer can take them. */
    private final Deque<Pending> pending = new ArrayDeque<>();

    private static final class Pending {
        final byte[] data;
        final MediaCodec.BufferInfo info;
        final boolean audio;

        Pending(byte[] data, MediaCodec.BufferInfo info, boolean audio) {
            this.data = data;
            this.info = info;
            this.audio = audio;
        }
    }

    private void startAudio(int sampleRate, int channels) throws IOException {
        MediaFormat format =
                MediaFormat.createAudioFormat(AUDIO_CODEC, sampleRate, channels);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        format.setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BIT_RATE);
        format.setInteger(MediaFormat.KEY_CHANNEL_MASK,
                channels == 2 ? AudioFormat.CHANNEL_IN_STEREO
                              : AudioFormat.CHANNEL_IN_MONO);

        audioCodec = MediaCodec.createEncoderByType(AUDIO_CODEC);
        audioCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        audioCodec.start();

        audioSampleRate = sampleRate;
        audioChannels = channels;
        audioStarted = true;
    }

    private IOException muxerFailed;

    private void start() throws IOException {
        if (muxerFailed != null) throw muxerFailed;

        MediaFormat format = MediaFormat.createVideoFormat(CODEC, width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        format.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, KEYFRAME_SECONDS);

        codec = MediaCodec.createEncoderByType(CODEC);
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        codec.start();
    }

    private void drain(MediaCodec codec, boolean finishing, boolean audio)
            throws IOException {
        while (true) {
            int index = codec.dequeueOutputBuffer(info, finishing ? DEQUEUE_TIMEOUT : 0);

            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!finishing) return;
                continue;
            }

            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                int added = muxer.addTrack(codec.getOutputFormat());
                if (audio) audioTrack = added; else track = added;

                // addTrack must precede start(), and the audio encoder is
                // not built until the first batch of sound - so the muxer
                // waits until every track it will ever have is known. With
                // sound off there is only ever the picture, and the muxer
                // starts as soon as it is. audioExpected covers the batches
                // Recorder saw but the queue dropped before we were opened.
                if (!muxing && track >= 0 && (!audioExpected || audioTrack >= 0)) {
                    muxer.start();
                    muxing = true;
                    flushPending();
                }
                continue;
            }

            if (index < 0) continue;                          // deprecated codes

            ByteBuffer encoded = codec.getOutputBuffer(index);

            // The codec-specific data is handed over as a buffer of its own;
            // the muxer takes it from the format instead, so it is dropped.
            if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0;

            if (info.size > 0 && encoded != null) {
                if (muxing) {
                    int track = audio ? audioTrack : this.track;
                    if (track >= 0) {
                        encoded.position(info.offset);
                        encoded.limit(info.offset + info.size);
                        muxer.writeSampleData(track, encoded, info);
                    }
                } else {
                    byte[] copy = new byte[info.size];
                    encoded.position(info.offset);
                    encoded.get(copy);
                    MediaCodec.BufferInfo held = new MediaCodec.BufferInfo();
                    held.offset = 0;
                    held.size = info.size;
                    held.presentationTimeUs = info.presentationTimeUs;
                    held.flags = info.flags;
                    pending.offer(new Pending(copy, held, audio));
                }
            }

            codec.releaseOutputBuffer(index, false);

            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
        }
    }

    private void flushPending() throws IOException {
        Pending held;
        while ((held = pending.poll()) != null) {
            int track = held.audio ? audioTrack : this.track;
            if (track < 0) continue;
            ByteBuffer buffer = ByteBuffer.wrap(held.data);
            muxer.writeSampleData(track, buffer, held.info);
        }
    }

    private static void signalEnd(MediaCodec codec) {
        if (codec == null) return;
        int index = codec.dequeueInputBuffer(DEQUEUE_TIMEOUT);
        if (index >= 0) {
            codec.queueInputBuffer(index, 0, 0, 0,
                                   MediaCodec.BUFFER_FLAG_END_OF_STREAM);
        }
    }

    @Override
    public void close() throws IOException {
        try {
            // Sound was expected but every batch was dropped on the way in,
            // so no audio encoder was ever built: start picture-only rather
            // than write nothing at all. If an encoder was built but has not
            // declared its track yet, its own drain below starts the muxer.
            if (muxer != null && !muxing && !audioStarted && track >= 0
                    && audioExpected && audioTrack < 0) {
                muxer.start();
                muxing = true;
                flushPending();
            }
            if (frames > 0) {
                signalEnd(codec);
                drain(codec, true, false);
            }
            if (audioStarted) {
                signalEnd(audioCodec);
                drain(audioCodec, true, true);
            }
        } finally {
            if (codec != null) {
                codec.stop();
                codec.release();
            }
            if (audioCodec != null) {
                audioCodec.stop();
                audioCodec.release();
            }
            if (muxer != null) {
                if (muxing) muxer.stop();
                muxer.release();
            }
        }

        if (frames == 0) throw new IOException("nothing was recorded");
    }
}
