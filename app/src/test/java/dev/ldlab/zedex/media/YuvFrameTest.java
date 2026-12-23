package dev.ldlab.zedex.media;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.ByteBuffer;

/**
 * The layouts an encoder may ask for. The interleaved ones are what phones
 * return and no emulator does, so nothing on the device tier reaches them.
 *
 * Interleaved chroma is one run of memory seen through two buffers a byte
 * apart, and each ends at its own last sample - so each is one byte short of
 * the whole run. Writing a full row of pairs through one of them overflows
 * on the last row.
 */
public class YuvFrameTest {

    private static final int WIDTH = 6;
    private static final int HEIGHT = 4;
    private static final int STRIDE = 10;           // wider than the picture

    @Test
    public void planar() {
        check(ByteBuffer.allocateDirect(8 * HEIGHT),
              ByteBuffer.allocateDirect(8 * HEIGHT), 8, 1);
    }

    @Test
    public void interleavedBlueFirst() {
        interleaved(12, 0, 1);
    }

    @Test
    public void interleavedRedFirst() {
        interleaved(12, 1, 0);
    }

    @Test
    public void interleavedWithPaddedRows() {
        interleaved(16, 0, 1);
        interleaved(16, 1, 0);
    }

    private static void interleaved(int row, int uAt, int vAt) {
        int whole = row * (HEIGHT - 1) + WIDTH * 2;  // no padding on the last
        ByteBuffer chroma = ByteBuffer.allocateDirect(whole);
        check(from(chroma, uAt, whole - 1), from(chroma, vAt, whole - 1), row, 2);
    }

    private static ByteBuffer from(ByteBuffer whole, int at, int length) {
        ByteBuffer view = whole.duplicate();
        view.position(at);
        view.limit(at + length);
        return view.slice();
    }

    private static void check(ByteBuffer u, ByteBuffer v, int uvRow, int uvPixel) {
        // Every entry a different grey-free colour, so no two agree by luck.
        int[] palette = new int[16];
        for (int i = 0; i < 16; i++) {
            palette[i] = 0xff000000 | (i * 16) << 16 | (255 - i * 9) << 8 | i * 5;
        }

        byte[] pixels = new byte[STRIDE * HEIGHT];
        for (int i = 0; i < pixels.length; i++) pixels[i] = (byte) (i * 7 & 0x0f);

        int yRow = 14;
        ByteBuffer y = ByteBuffer.allocateDirect(yRow * HEIGHT * 2);

        new YuvFrame(palette).fill(y, yRow, 1, u, v, uvRow, uvPixel,
                                   pixels, WIDTH, HEIGHT, STRIDE);

        for (int row = 0; row < HEIGHT; row++) {
            for (int column = 0; column < WIDTH; column++) {
                int colour = palette[pixels[row * STRIDE + column]];
                int r = colour & 0xff;
                int g = colour >> 8 & 0xff;
                int b = colour >> 16 & 0xff;
                String at = " at " + column + "," + row;

                int luma = (66 * r + 129 * g + 25 * b + 128 >> 8) + 16;
                for (int i = 0; i < 4; i++) {
                    assertEquals("luma" + at, luma, y.get((row * 2 + i / 2) * yRow
                            + column * 2 + i % 2) & 0xff);
                }

                int target = row * uvRow + column * uvPixel;
                assertEquals("blue" + at,
                        (-38 * r - 74 * g + 112 * b + 128 >> 8) + 128,
                        u.get(target) & 0xff);
                assertEquals("red" + at,
                        (112 * r - 94 * g - 18 * b + 128 >> 8) + 128,
                        v.get(target) & 0xff);
            }
        }
    }
}
