package dev.ldlab.zedex.media;

import java.nio.ByteBuffer;

/**
 * Turns palette indices into the YUV an encoder takes.
 *
 * Apart from {@link Mp4Recording}, and given bare buffers rather than an
 * Image, so that a JVM test can hand it the layouts real phones use: an
 * emulator's encoder is planar and never takes the interleaved path.
 */
final class YuvFrame {

    /** Encode at twice the machine's resolution, replicating pixels. The
        chroma plane then has exactly one sample per source pixel, so a
        black letter on a yellow field gets its own chroma instead of
        borrowing a neighbour's, which shows as blue fringing. */
    static final int SCALE = 2;

    private final byte[] luma = new byte[16];
    private final byte[] blue = new byte[16];
    private final byte[] red = new byte[16];

    private byte[] rowLuma;
    private byte[] rowBlue;
    private byte[] rowRed;

    YuvFrame(int[] palette) {
        for (int i = 0; i < 16; i++) {
            int colour = palette[i];                          // 0xAABBGGRR
            int r = colour & 0xff;
            int g = (colour >> 8) & 0xff;
            int b = (colour >> 16) & 0xff;

            // BT.601, which is what an encoder assumes at this size.
            luma[i] = clamp(((66 * r + 129 * g + 25 * b + 128) >> 8) + 16);
            blue[i] = clamp(((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128);
            red[i] = clamp(((112 * r - 94 * g - 18 * b + 128) >> 8) + 128);
        }
    }

    private static byte clamp(int value) {
        return (byte) Math.max(0, Math.min(255, value));
    }

    /**
     * Writes one frame into the encoder's own buffers, each source pixel
     * becoming a 2x2 block.
     *
     * The planes are asked where they want their bytes rather than assumed:
     * chroma may be planar or interleaved depending on the device, and the
     * rows are often wider than the picture. Interleaved chroma is one run
     * of memory seen through two buffers that start a byte apart, so each
     * half is written through its own and neither touches the other. Do not
     * write pairs through one of them to save time: either may come first,
     * and each ends a byte short of the run, so the last row overflows.
     */
    void fill(ByteBuffer y, int yRow, int yPixel,
              ByteBuffer u, ByteBuffer v, int uvRow, int uvPixel,
              byte[] pixels, int sourceWidth, int sourceHeight, int stride) {
        if (rowLuma == null || rowLuma.length < sourceWidth * SCALE) {
            rowLuma = new byte[sourceWidth * SCALE];
            rowBlue = new byte[sourceWidth];
            rowRed = new byte[sourceWidth];
        }

        for (int row = 0; row < sourceHeight; row++) {
            int source = row * stride;

            for (int column = 0; column < sourceWidth; column++) {
                byte value = luma[pixels[source + column] & 0x0f];
                rowLuma[column * SCALE] = value;
                rowLuma[column * SCALE + 1] = value;
            }

            if (yPixel == 1) {
                y.position(row * SCALE * yRow);
                y.put(rowLuma, 0, sourceWidth * SCALE);
                y.position(row * SCALE * yRow + yRow);
                y.put(rowLuma, 0, sourceWidth * SCALE);
            } else {
                int target = row * SCALE * yRow;
                for (int column = 0; column < sourceWidth; column++) {
                    int at = target + column * SCALE * yPixel;
                    y.put(at, rowLuma[column * SCALE]);
                    y.put(at + yPixel, rowLuma[column * SCALE + 1]);
                    y.put(at + yRow, rowLuma[column * SCALE]);
                    y.put(at + yRow + yPixel, rowLuma[column * SCALE + 1]);
                }
            }
        }

        // One chroma sample per source pixel, since the picture is doubled.
        for (int row = 0; row < sourceHeight; row++) {
            int source = row * stride;

            for (int column = 0; column < sourceWidth; column++) {
                int index = pixels[source + column] & 0x0f;
                rowBlue[column] = blue[index];
                rowRed[column] = red[index];
            }

            if (uvPixel == 1) {
                u.position(row * uvRow);
                u.put(rowBlue, 0, sourceWidth);
                v.position(row * uvRow);
                v.put(rowRed, 0, sourceWidth);
            } else {
                int target = row * uvRow;
                for (int column = 0; column < sourceWidth; column++) {
                    u.put(target + column * uvPixel, rowBlue[column]);
                    v.put(target + column * uvPixel, rowRed[column]);
                }
            }
        }
    }
}
