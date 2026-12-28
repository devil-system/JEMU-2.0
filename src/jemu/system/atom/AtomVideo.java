/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Scanline MC6847: text, SG6 wiring and all eight bitmap modes.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atom;

import java.util.Arrays;

/** Scanline MC6847: text, SG6 wiring and all eight bitmap modes. */
public final class AtomVideo {
    public static final int WIDTH = 320, HEIGHT = 240;
    private static final int[] COL = {
        0x00e020, 0xffff20, 0x3030ff, 0xff3030, 0xfff0d0, 0x00ffff, 0xff30ff, 0xff8020
    };
    private static final int[] REPEAT = {12, 3, 12, 3, 12, 3, 12, 2, 12, 2, 12, 1, 12, 1, 12, 1};
    private static final int[] BYTES = {
        32, 16, 32, 16, 32, 32, 32, 16, 32, 32, 32, 16, 32, 32, 32, 32
    };
    private int address = 0x8000;
    private boolean colour = true;

    public void setColour(boolean on) {
        colour = on;
    }

    public boolean isColour() {
        return colour;
    }

    private int rgb(int value) {
        if (colour) return value;
        int y = (((value >> 16) & 255) * 30 + ((value >> 8) & 255) * 59 + (value & 255) * 11) / 100;
        return y * 0x010101;
    }

    public void beginFrame() {
        address = 0x8000;
    }

    public void line(int y, int[] pixels, AtomMemory memory, int mode, int css) {
        int pos = y * WIDTH;
        Arrays.fill(pixels, pos, pos + WIDTH, 0);
        int row = y - 24;
        if (row < 0 || row >= 192) return;
        int repeat = REPEAT[mode], bytes = BYTES[mode];
        // Sample mode at each line; address continuity permits mixed raster modes.
        if (row % repeat != 0) address -= bytes;
        address &= ~(bytes - 1);
        pos += 32;
        if ((mode & 1) == 0) {
            for (int col = 0; col < 32; col++) {
                int ch = memory.readByte((address + col) & 0x9fff), bits;
                if ((ch & 64) != 0) {
                    int pair = (ch >> (4 - (row % 12 / 4) * 2)) & 3;
                    int ink = rgb(COL[((ch >>> 6) | (css << 2)) & 7]);
                    for (int x = 0; x < 8; x++)
                        pixels[pos++] = (pair & (x < 4 ? 2 : 1)) != 0 ? ink : 0;
                } else {
                    bits = AtomFont.DATA[(ch & 63) * 12 + (row % 12)];
                    if ((ch & 128) != 0) bits ^= 255;
                    int ink = rgb(COL[css == 0 ? 0 : 7]);
                    for (int bit = 7; bit >= 0; bit--)
                        pixels[pos++] = (bits & (1 << bit)) != 0 ? ink : 0;
                }
            }
        } else {
            boolean four = (mode & 2) == 0;
            int samples = four ? 4 : 8, scale = 256 / (bytes * samples);
            for (int b = 0; b < bytes; b++) {
                int data = memory.readByte((address + b) & 0x9fff);
                for (int s = 0; s < samples; s++) {
                    int ink =
                            four
                                    ? COL[((data >>> (6 - 2 * s)) & 3) + (css << 2)]
                                    : ((data & (128 >>> s)) != 0 ? COL[css == 0 ? 0 : 4] : 0);
                    ink = rgb(ink);
                    for (int x = 0; x < scale; x++) pixels[pos++] = ink;
                }
            }
        }
        address += bytes;
    }
}
