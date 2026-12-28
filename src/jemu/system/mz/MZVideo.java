/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      GDG graphics register and pixel-plane implementation, independent of host
 *               scaling.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.mz;

import java.util.Arrays;
/** GDG graphics register and pixel-plane implementation, independent of host scaling. */
final class MZVideo {
    final MZ machine;
    final byte[][] pixels = {new byte[131072], new byte[131072]};
    final int[] palette = new int[4], scroll = new int[8];
    int dmd = 8, wf, rf, paletteBank;
    boolean expanded;
    private int oldOffset;
    static final int[] RGB = {
        0x000000, 0x0000c0, 0xc00000, 0xc000c0, 0x00c000, 0x00c0c0, 0xc0c000, 0xc0c0c0, 0x555555,
        0x0000ff, 0xff0000, 0xff00ff, 0x00ff00, 0x00ffff, 0xffff00, 0xffffff
    };

    MZVideo(MZ m) {
        machine = m;
        reset();
    }

    boolean legacy() {
        return (dmd & 8) != 0;
    }

    boolean hires() {
        return (dmd & 4) != 0;
    }

    int lineBytes() {
        return hires() ? 80 : 40;
    }

    void reset() {
        dmd = 8;
        wf = rf = paletteBank = oldOffset = 0;
        Arrays.fill(palette, 0);
        Arrays.fill(scroll, 0);
        scroll[3] = scroll[5] = 125;
    }

    void mode(int value) {
        dmd = value & 15;
    }

    void palette(int value) {
        if ((value & 64) != 0) paletteBank = value & 3;
        else palette[value >> 4 & 3] = value & 15;
    }

    int colorMask() {
        return (dmd & 2) != 0 ? (hires() ? 3 : 15) : (hires() ? 1 : 3);
    }

    int bank(int format, boolean write) {
        if ((dmd & 2) != 0) return 0;
        return (write && (format & 128) == 0)
                ? ((format & 12) != 0 ? 1 : 0)
                : ((format & 16) != 0 ? 1 : 0);
    }

    int planes(int format, boolean write) {
        if ((dmd & 2) != 0) return hires() ? (format & 1) | ((format >> 1) & 2) : format & 15;
        return (bank(format, write) == 1 ? format >> 2 : format) & colorMask();
    }

    void write(int addr, int value) {
        int bank = bank(wf, true),
                mask = colorMask(),
                color = planes(wf, true),
                offset = (addr & (hires() ? 16383 : 8191)) * 8,
                mode = wf >> 5;
        if (!expanded && (dmd & 2) != 0) mask = hires() ? 1 : 3;
        for (int bit = 0; bit < 8; bit++) {
            int old = pixels[bank][offset + bit] & 15, result = old;
            boolean set = (value & (1 << bit)) != 0;
            switch (mode) {
                case 0:
                    result = set ? old | color : old & ~color;
                    break;
                case 1:
                    if (set) result = old ^ color;
                    break;
                case 2:
                    if (set) result = old | color;
                    break;
                case 3:
                    if (set) result = old & ~color;
                    break;
                case 4:
                case 5:
                    result = (old & ~mask) | (set ? color : 0);
                    break;
                case 6:
                case 7:
                    if (set) result = (old & ~mask) | color;
                    break;
            }
            pixels[bank][offset + bit] = (byte) (result & 15);
        }
    }

    int read(int addr) {
        int bank = bank(rf, false),
                color = planes(rf, false),
                mask = colorMask(),
                offset = (addr & (hires() ? 16383 : 8191)) * 8,
                result = 0;
        for (int bit = 0; bit < 8; bit++) {
            int pixel = pixels[bank][offset + bit] & mask;
            if ((rf & 128) != 0 ? pixel == color : (pixel & color) != 0) result |= 1 << bit;
        }
        return result;
    }

    void scroll(int index, int value) {
        if (index > 7) return;
        scroll[index] = value & 255;
        if (index == 1 || index == 2) {
            oldOffset = (scroll[1] | ((scroll[2] & 7) << 8));
        }
    }

    int pixel(int x, int y) {
        MZMemory mem = machine.memory;
        if (legacy()) {
            int col = x >> 3,
                    row = y >> 3,
                    address = row * 40 + col,
                    ch = mem.text[address] & 255,
                    attr = mem.text[0x800 + address] & 255;
            ch |= (attr & 128) << 1;
            byte[] glyph = machine.enhanced ? mem.pcg : mem.font;
            int bits = glyph[((ch << 3) | (y & 7)) & 4095] & 255;
            int color = (bits & (1 << (x & 7))) != 0 ? (attr >> 4) & 7 : attr & 7;
            return RGB[color == 0 ? 0 : 8 + color];
        }
        int width = hires() ? 640 : 320,
                bank = (dmd & 2) == 0 ? (dmd & 1) : 0,
                offset = y * width + x;
        int start = scroll[4] * 64,
                end = scroll[5] * 64,
                length = end - start,
                byteAddr = offset / 8;
        if (length > 0 && byteAddr >= start && byteAddr < end)
            offset = ((byteAddr - start + oldOffset) % length + start) * 8 + (x & 7);
        int color = pixels[bank][offset & (pixels[bank].length - 1)] & colorMask();
        if ((dmd & 2) == 0) return RGB[palette[color & 3] & 15];
        return RGB[(color >> 2) == paletteBank ? palette[color & 3] & 15 : color & 15];
    }

    int border() {
        return RGB[scroll[6] & 15];
    }
}
