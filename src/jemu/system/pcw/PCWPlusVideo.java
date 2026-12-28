/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      ColorIN-compatible PCW Plus video registers and pixel decoding.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw;

import java.util.Arrays;

/** ColorIN-compatible PCW Plus video registers and pixel decoding. */
final class PCWPlusVideo {
    private static final int[] RGB_LEVELS = {0, 36, 73, 109, 146, 182, 219, 255};
    private static final int[] EGA = {
        0x000000, 0x0000aa, 0x00aa00, 0x00aaaa, 0xaa0000, 0xaa00aa, 0xaa5500, 0xaaaaaa,
        0x555555, 0x5555ff, 0x55ff55, 0x55ffff, 0xff5555, 0xff55ff, 0xffff55, 0xffffff
    };
    private static final int[] CGA = {
        0x000000, 0x00aa00, 0xaa0000, 0xaa5500, 0x000000, 0x55ff55, 0xff5555, 0xffff55,
        0x000000, 0x00aaaa, 0xaa00aa, 0xaaaaaa, 0x000000, 0x55ffff, 0xff55ff, 0xffffff
    };

    private final int[] palette = new int[16];
    private int mode;
    private int selector;
    private int data;
    private int index;
    private int component;
    private int rgb;

    void reset() {
        mode = selector = data = index = component = 0;
        resetPalette();
    }

    private void resetPalette() {
        System.arraycopy(mode == 1 ? CGA : EGA, 0, palette, 0, palette.length);
    }

    int mode() {
        return mode;
    }

    int read(int port) {
        return port == 0x80 ? selector : data;
    }

    void write(int port, int value) {
        value &= 255;
        if (port == 0x80) {
            selector = value;
            index = value & 15;
            component = rgb = 0;
            return;
        }
        data = value;
        switch (selector >>> 4) {
            case 0:
                mode = value & 127;
                if (mode > 3) {
                    mode = 0;
                }
                if ((value & 128) == 0) {
                    resetPalette();
                }
                break;
            case 1:
                rgb |= value << (component * 8);
                if (++component == 3) {
                    palette[index] = rgb;
                    index = (index + 1) & 15;
                    component = rgb = 0;
                }
                break;
            case 2:
                palette[index] = rgb332(value);
                index = (index + 1) & 15;
                break;
            default:
                break;
        }
    }

    private static int rgb332(int value) {
        int blue = (value & 3) << 1;
        if (blue != 0) {
            blue |= 1;
        }
        return (RGB_LEVELS[value >>> 5] << 16)
                | (RGB_LEVELS[(value >>> 2) & 7] << 8)
                | RGB_LEVELS[blue];
    }

    void drawRow(PCWMemory memory, int address, int[] pixels, int offset, boolean inverse) {
        int invertMask = inverse ? 255 : 0;
        if (mode == 3) {
            for (int x = 0; x < PCWVideo.WIDTH; x += 16) {
                int attribute = memory.readPhysical((address + x) & 0x3ffff);
                int bitmap = memory.readPhysical((address + x + 8) & 0x3ffff) ^ invertMask;
                for (int bit = 0; bit < 8; bit++) {
                    int color =
                            palette[
                                    ((bitmap & (128 >>> bit)) != 0)
                                            ? attribute & 15
                                            : attribute >>> 4];
                    int destination = offset + x + bit * 2;
                    pixels[destination] = pixels[destination + 1] = 0xff000000 | color;
                }
            }
            return;
        }
        int bits = mode == 1 ? 2 : 4;
        int mask = (1 << bits) - 1;
        for (int x = 0; x < PCWVideo.WIDTH; x += 8) {
            int bitmap = memory.readPhysical((address + x) & 0x3ffff) ^ invertMask;
            for (int bit = 0; bit < 8; bit += bits) {
                int color = palette[(bitmap >>> (8 - bits - bit)) & mask];
                Arrays.fill(pixels, offset + x + bit, offset + x + bit + bits, 0xff000000 | color);
            }
        }
    }
}
