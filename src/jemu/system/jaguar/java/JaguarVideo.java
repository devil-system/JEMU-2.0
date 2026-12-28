/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TOM object processor: bitmap/scaled/branch/GPU/stop objects and line scanout.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

/* SPDX-License-Identifier: GPL-3.0-or-later
 * Object list and line buffer port, based on Virtual Jaguar (Underground Software).
 */
package jemu.system.jaguar.java;

import java.util.Arrays;

/** TOM object processor: bitmap/scaled/branch/GPU/stop objects and line scanout. */
final class JaguarVideo {
    final int[] pixels = new int[352 * 240];
    private final JavaJaguarCore b;
    private long obfWrites;

    void releaseObjectProcessor() {
        obfWrites++;
    }

    JaguarVideo(JavaJaguarCore board) {
        b = board;
    }

    void reset() {
        Arrays.fill(pixels, 0xff000000);
    }

    private long phrase(int at) {
        return ((long) b.read(at, 4) << 32) | (b.read(at + 4, 4) & 0xffffffffL);
    }

    private void phrase(int at, long value) {
        b.write(at, (int) (value >>> 32), 4);
        b.write(at + 4, (int) value, 4);
    }

    private int linearHC(int value) {
        return (value & 1023) + ((value & 1024) != 0 ? (b.tw(0x2e) & 1023) + 1 : 0);
    }

    private int sourceWidth() {
        int pwidth = ((b.tw(0x28) >>> 9) & 7) + 1;
        int width = (linearHC(b.tw(0x3c)) - linearHC(b.tw(0x38))) / pwidth;
        return width < 64 ? 320 : Math.min(720, width);
    }

    int width() {
        return Math.min(352, sourceWidth());
    }

    int[] snapshot() {
        int w = width();
        int[] out = new int[w * 240];
        for (int y = 0; y < 240; y++) System.arraycopy(pixels, y * 352, out, y * w, w);
        return out;
    }

    void line(int vc) {
        int vdb = b.tw(0x46) & 2047, vde = b.tw(0x48) & 2047;
        if (vc < vdb || vc >= vde) return;
        int y = (vc - vdb) / 2;
        if (y < 0 || y >= 240) return;
        int mode = b.tw(0x28), bg = b.tw(0x58);
        if ((mode & 0x80) != 0)
            for (int i = 0; i < 720; i++) JavaJaguarCore.put(b.tom, 0x1800 + i * 2, bg, 2);
        int raw = b.tl(0x20), at = ((raw << 16) | (raw >>> 16)) & 0x3ffff8;
        for (int guard = 0; at != 0 && guard < 4096; guard++) {
            long p0 = phrase(at);
            int type = (int) p0 & 7;
            int link = (int) (p0 >>> 21) & 0x3ffff8;
            if (type == 4) {
                if ((p0 & 8) != 0) b.interrupt(2);
                break;
            }
            if (type == 3) {
                int ypos = (int) (p0 >>> 3) & 2047, cc = (int) (p0 >>> 14) & 7;
                boolean take =
                        cc == 0
                                ? (vc == ypos || ypos == 2047)
                                : cc == 1
                                        ? vc < ypos
                                        : cc == 2
                                                ? vc > ypos
                                                : cc == 3
                                                        ? (b.tw(0x26) & 1) != 0
                                                        : cc == 4 ? (b.tw(4) & 0x400) != 0 : false;
                at = take ? link : at + 8;
                continue;
            }
            if (type == 2) {
                phrase(0xf00010, p0);
                long release = obfWrites;
                b.gpu.irq(3);
                // OBF is a write strobe, not a value to poll. A write of zero
                // releases the OP too. Match the reference's bounded IRQ wait.
                for (int cycles = 0;
                        cycles < 4000
                                && obfWrites == release
                                && b.gpu.running()
                                && (b.gpu.flags() & 0x80) != 0;
                        cycles += 16) b.gpu.run(16);
                if (obfWrites == release) break;
                at += 8;
                continue;
            }
            if (type != 0 && type != 1) break;
            int ypos = (int) (p0 >>> 3) & 2047, height = (int) (p0 >>> 14) & 1023;
            if (vc >= ypos && height > 0) {
                long p1 = phrase(at + 8), p2 = type == 1 ? phrase(at + 16) : 0;
                draw(p0, p1, p2, type == 1);
                int source = (int) (p0 >>> 40) & 0xfffff8, step = (int) (p1 >>> 15) & 0x1ff8;
                if (type == 0) {
                    height--;
                    source += step;
                } else {
                    int rem = (int) (p2 >>> 16) & 255, scale = (int) (p2 >>> 8) & 255;
                    if (scale == 0) scale = 32;
                    while (rem < 32) {
                        rem += scale;
                        if (height > 0) height--;
                        source += step;
                    }
                    rem -= 32;
                    p2 = (p2 & ~0xff0000L) | ((long) rem << 16);
                    phrase(at + 16, p2);
                }
                p0 =
                        (p0 & ~0xfffff80000ffc000L)
                                | ((long) height << 14)
                                | ((long) (source & 0xfffff8) << 40);
                phrase(at, p0);
            }
            at = link;
        }
        int modeId = (mode >>> 1) & 3, pwidth = ((mode >>> 9) & 7) + 1;
        int sourceWidth = sourceWidth(), outputWidth = Math.min(352, sourceWidth);
        int[] lut = modeId == 3 ? JaguarColor.RGB : JaguarColor.CRY;
        for (int x = 0; x < outputWidth; x++) {
            int sx = sourceWidth <= 352 ? x : x * sourceWidth / outputWidth, color;
            if (modeId == 1) {
                int p = 0x1800 + sx * 4;
                color =
                        0xff000000
                                | ((b.tom[p + 1] & 255) << 16)
                                | ((b.tom[p] & 255) << 8)
                                | (b.tom[p + 3] & 255);
            } else {
                int v = JavaJaguarCore.get(b.tom, 0x1800 + sx * 2, 2);
                color = ((mode & 0x100) != 0 && (v & 1) != 0 ? JaguarColor.RGB : lut)[v];
            }
            pixels[y * 352 + x] = (mode & 1) != 0 ? color : 0xff000000;
        }
    }

    private void draw(long p0, long p1, long p2, boolean scaled) {
        int depth = (int) (p1 >>> 12) & 7;
        if (depth > 5) return;
        int bits = 1 << depth, pp = 64 / bits;
        int x = ((int) p1 << 20) >> 20, phrases = (int) (p1 >>> 28) & 1023;
        if (phrases == 0) phrases = 1;
        int pitch = ((int) (p1 >>> 15) & 7) * 8;
        int data = (int) (p0 >>> 40) & 0xfffff8,
                first = ((int) (p1 >>> 49) & 63) & (scaled ? 63 : 62);
        int flags = (int) (p1 >>> 45) & 7, index = (int) (p1 >>> 37) & 254;
        boolean reflect = (flags & 1) != 0, rmw = (flags & 2) != 0, transparent = (flags & 4) != 0;
        int hscale = scaled && depth != 5 ? (int) p2 & 255 : 32;
        if (hscale == 0) return;
        int count = phrases * pp - first / bits;
        int outputs = Math.min(65536, (count * hscale + 31) / 32);
        long cached = 0;
        int lastPhrase = -1;
        for (int i = 0; i < outputs; i++) {
            int bit = first + (i * 32 / hscale) * bits, ph = bit / 64;
            if (ph >= phrases) break;
            if (ph != lastPhrase) {
                cached = phrase(data + ph * pitch);
                lastPhrase = ph;
            }
            int shift = 64 - bits - (bit & 63);
            if (shift < 0) continue;
            int v = (int) (cached >>> shift) & (bits == 32 ? -1 : (1 << bits) - 1);
            int dx = x + (reflect ? -i : i) * (depth == 5 ? 2 : 1);
            if (dx < 0 || dx >= (depth == 5 ? 719 : 720) || transparent && v == 0) continue;
            int off = 0x1800 + dx * 2;
            if (depth <= 3) {
                int clut = depth == 3 ? v : ((index & ~((1 << bits) - 1)) | v);
                v = JavaJaguarCore.get(b.tom, 0x400 + (clut & 255) * 2, 2);
            }
            if (rmw && depth != 5) {
                int old = JavaJaguarCore.get(b.tom, off, 2), yy = (old & 255) + (byte) v;
                int cr = ((old >>> 8) & 15) + (((v >>> 8) & 15) << 28 >> 28),
                        cy = (old >>> 12) + ((v >>> 12) << 28 >> 28);
                v =
                        (Math.max(0, Math.min(15, cy)) << 12)
                                | (Math.max(0, Math.min(15, cr)) << 8)
                                | Math.max(0, Math.min(255, yy));
            }
            JavaJaguarCore.put(b.tom, off, v, depth == 5 ? 4 : 2);
        }
    }
}
