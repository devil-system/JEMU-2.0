/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Scalar blitter with validated BIOS Gouraud/source-shading paths; Z buffering
 *               remains incomplete.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

/* SPDX-License-Identifier: GPL-3.0-or-later
 * Java scalar address generators and LFU, following Virtual Jaguar's register model.
 */
package jemu.system.jaguar.java;

import java.util.Arrays;

/**
 * Scalar blitter with validated BIOS Gouraud/source-shading paths; Z buffering remains incomplete.
 */
final class JaguarBlitter {
    private static final boolean TRACE = Boolean.getBoolean("jemu.jaguar.java.trace");
    private static final int[] PITCH = {1, 2, 4, 3};
    private final int[] shadeColour = new int[4], shadeIntensity = new int[4];
    final byte[] regs = new byte[0xa0];
    private final JavaJaguarCore b;
    private boolean busy;
    boolean fastPatternFills = true;

    JaguarBlitter(JavaJaguarCore b) {
        this.b = b;
    }

    void reset() {
        Arrays.fill(regs, (byte) 0);
        busy = false;
    }

    int read(int off, int size) {
        int value = 0;
        for (int i = 0; i < size; i++) {
            int at = off + i, v;
            if (at >= 0x38 && at < 0x3c) v = (busy ? 0 : 0x805) >>> ((0x3b - at) * 8);
            else {
                if (at >= 4 && at < 8) at += 8;
                else if (at >= 0x2c && at < 0x30) at += 4;
                v = regs[at];
            }
            value = (value << 8) | (v & 255);
        }
        return value;
    }

    void write(int off, int v, int size) {
        for (int i = 0; i < size; i++) {
            int at = off + i, value = v >>> ((size - i - 1) * 8), lane, part, dest = at;
            if (at >= 0x7c && at <= 0x8b) {
                lane = (at - 0x7c) / 4;
                part = at & 3;
                if (part == 0) continue;
                dest = part == 1 ? 0x6f - lane * 2 : 0x46 - lane * 2 + part - 2;
            } else if (at >= 0x8c && at <= 0x9b) {
                lane = (at - 0x8c) / 4;
                part = at & 3;
                dest = (part < 2 ? 0x5e : 0x66) - lane * 2 + (part & 1);
            } else if (at >= 0x40 && at <= 0x6f) dest = at ^ 4;
            regs[dest] = (byte) value;
        }
        if ((off == 0x38 && size == 4) || (off == 0x3a && size == 2)) execute();
    }

    private int r(int off) {
        return JavaJaguarCore.get(regs, off, 4);
    }

    private void r(int off, int value) {
        JavaJaguarCore.put(regs, off, value, 4);
    }

    private final class Address {
        int flags, base, bits, width, pitch, mode;
        long x, y, xi, yi, xstep, ystep;
        final long xmask, ymask;
        int pixelReg, fracReg;

        Address(boolean a1) {
            int o = a1 ? 0 : 0x24;
            flags = r(o + 4);
            base = r(o) & ~7;
            bits = 1 << ((flags >>> 3) & 7);
            if (bits > 32) throw new IllegalStateException("Reserved blitter pixel size");
            width = ((4 | ((flags >>> 9) & 3)) << ((flags >>> 11) & 15)) >>> 2;
            pitch = PITCH[flags & 3];
            mode = (flags >>> 16) & 3;
            pixelReg = a1 ? 12 : 0x30;
            fracReg = a1 ? 24 : -1;
            int p = r(pixelReg), f = a1 ? r(24) : 0;
            x = ((long) (short) p << 16) | (f & 65535);
            y = ((long) (short) (p >>> 16) << 16) | (f >>> 16);
            int inc = a1 ? r(28) : 0, finc = a1 ? r(32) : 0;
            xi =
                    mode == 2
                            ? 0
                            : mode == 3
                                    ? a1 ? ((long) (short) inc << 16) | (finc & 65535) : 0
                                    : 65536;
            yi = (flags & 0x40000) != 0 ? 65536 : 0;
            if (mode == 3 && a1) yi = ((long) (short) (inc >>> 16) << 16) | (finc >>> 16);
            if ((flags & 0x80000) != 0) xi = -xi;
            if ((flags & 0x100000) != 0) yi = -yi;
            int s = r(a1 ? 16 : 0x34), fs = a1 ? r(20) : 0;
            xstep = ((long) (short) s << 16) | (fs & 65535);
            ystep = ((long) (short) (s >>> 16) << 16) | (fs >>> 16);
            if (!a1 && (flags & 0x8000) != 0) {
                int mask = r(0x2c);
                xmask = ((long) (mask & 65535) << 16) | 65535L;
                ymask = ((long) (mask >>> 16) << 16) | 65535L;
            } else {
                xmask = ymask = -1L;
            }
        }
        // A2_MASK gates generated addresses, not the stored X/Y counters.
        // In particular outer-loop steps must wrap the very first pixel too.
        long bit() {
            long pixel = ((y & ymask) >> 16) * width + ((x & xmask) >> 16);
            int per = 64 / bits;
            return (pixel / per) * 64 * pitch + (pixel % per) * bits;
        }

        int value() {
            long bit = bit();
            int address = base + (int) (bit >> 3), shift = 8 - bits - ((int) bit & 7);
            return bits < 8
                    ? (b.read(address, 1) >>> shift) & ((1 << bits) - 1)
                    : b.read(address, bits / 8);
        }

        void value(int v) {
            long bit = bit();
            int address = base + (int) (bit >> 3);
            if (bits < 8) {
                int shift = 8 - bits - ((int) bit & 7), mask = ((1 << bits) - 1) << shift;
                b.write(address, (b.read(address, 1) & ~mask) | ((v << shift) & mask), 1);
            } else b.write(address, v, bits / 8);
        }

        void next() {
            x += xi;
            y += yi;
        }

        void endLine(boolean step, boolean frac) {
            if (mode == 0) {
                int pp = 64 / bits;
                x = ((x + ((long) (pp - 1) << 16)) & ~(((long) pp << 16) - 1)) | (x & 65535);
            }
            if (step || frac) {
                x += xstep & ~65535L;
                y += ystep & ~65535L;
            }
            if (frac) {
                x += xstep & 65535;
                y += ystep & 65535;
            }
        }

        void commit() {
            r(pixelReg, ((int) (y >> 16) << 16) | ((int) (x >> 16) & 65535));
            if (fracReg >= 0) r(fracReg, ((int) y << 16) | ((int) x & 65535));
        }
    }

    private int regPixel(int offset, Address a) {
        long phrase = ((long) r(offset) << 32) | (r(offset + 4) & 0xffffffffL);
        if (a.mode != 0) return r(offset + 4) & (a.bits == 32 ? -1 : (1 << a.bits) - 1);
        int bit = ((int) (a.x >> 16) * a.bits) & 63;
        return (int) (phrase >>> (64 - a.bits - bit)) & (a.bits == 32 ? -1 : (1 << a.bits) - 1);
    }
    /**
     * A phrase source also consumes the destination's leading phrase offset. Apply this before
     * rounding and the programmed outer-loop step; otherwise unaligned sprites start each following
     * source row too early.
     */
    private static void alignPhraseSource(Address src, Address dest, long start) {
        if (src.mode == 0 && dest.mode == 0) src.x += ((start >> 16) & (64 / src.bits - 1)) << 16;
    }
    /** Bulk writes are safe only for ordinary, contiguous DRAM without read-side effects. */
    private boolean patternFill(int cmd, int lines, int cols, Address a1, Address a2) {
        if (!fastPatternFills
                || (cmd & 0x10000) == 0
                || (cmd & ~0x10600) != 0
                || a1.bits < 8
                || a1.pitch != 1
                || a1.mode > 1
                || a1.xi != 65536
                || a1.yi != 0
                || a2.xmask != -1L
                || a2.ymask != -1L) return false;
        byte value = regs[0x68];
        for (int i = 1; i < 8; i++) if (regs[0x68 + i] != value) return false;
        int bytes = a1.bits / 8, x = (int) (a1.x >> 16), y = (int) (a1.y >> 16), per = 64 / a1.bits;
        // Validate every row before touching RAM, including the final step.
        for (int row = 0; row < lines; row++) {
            long address = (long) a1.base + ((long) y * a1.width + x) * bytes;
            if (x < 0
                    || y < 0
                    || (long) x + cols > a1.width
                    || address < 0
                    || address + (long) cols * bytes > b.ram.length) return false;
            x += cols;
            if (a1.mode == 0) x = (x + per - 1) & ~(per - 1);
            if ((cmd & 0x200) != 0) {
                x += (int) (a1.xstep >> 16);
                y += (int) (a1.ystep >> 16);
            }
        }
        for (int row = 0; row < lines; row++) {
            long destinationStart = a1.x;
            int address = a1.base + ((int) (a1.y >> 16) * a1.width + (int) (a1.x >> 16)) * bytes;
            Arrays.fill(b.ram, address, address + cols * bytes, value);
            a1.x += a1.xi * cols;
            a2.x += a2.xi * cols;
            a2.y += a2.yi * cols;
            alignPhraseSource(a2, a1, destinationStart);
            a1.endLine((cmd & 0x200) != 0, false);
            a2.endLine((cmd & 0x400) != 0, false);
        }
        return true;
    }

    private static int colourAdvance(int value, int step) {
        int cStep = step >> 4, rStep = (step << 28) >> 28;
        return ((((value >>> 4) + cStep) & 15) << 4) | ((value + rStep) & 15);
    }

    private void execute() {
        if (busy) throw new IllegalStateException("Recursive Jaguar blitter launch");
        busy = true;
        try {
            int cmd = r(0x38), count = r(0x3c), lines = count >>> 16, cols = count & 65535;
            if (TRACE)
                System.err.printf(
                        "BLIT cmd=%08x count=%08x a1=%08x flags=%08x pixel=%08x a2=%08x flags=%08x pixel=%08x pattern=%08x%08x%n",
                        cmd, count, r(0), r(4), r(12), r(0x24), r(0x28), r(0x30), r(0x68), r(0x6c));
            if (lines == 0) lines = 65536;
            if ((long) lines * cols > 0x1000000)
                throw new IllegalStateException("Unbounded Jaguar blit: " + lines + " x " + cols);
            Address a1 = new Address(true),
                    a2 = new Address(false),
                    dest = (cmd & 0x800) != 0 ? a2 : a1,
                    src = dest == a1 ? a2 : a1;
            // INNER.NET terminates on the first unsigned-to-negative count
            // transition. Zero therefore performs one destination write, not
            // 65536 pixels (phrase mode writes the remainder of one phrase).
            if (cols == 0)
                cols =
                        dest.mode == 0
                                ? 64 / dest.bits - ((int) (dest.x >> 16) & (64 / dest.bits - 1))
                                : 1;
            if (patternFill(cmd, lines, cols, a1, a2)) {
                a1.commit();
                a2.commit();
                return;
            }
            boolean gouraud = (cmd & 0x1000) != 0;
            int[] colour = gouraud ? shadeColour : null,
                    intensity = gouraud ? shadeIntensity : null;
            int intensityStep = (r(0x70) << 8) >> 8, colourStep = r(0x70) >> 24;
            if (gouraud)
                for (int lane = 0; lane < 4; lane++) {
                    int off = 6 - lane * 2;
                    colour[lane] = regs[0x68 + off] & 255;
                    intensity[lane] =
                            ((regs[0x69 + off] & 255) << 16)
                                    | ((regs[0x40 + off] & 255) << 8)
                                    | (regs[0x41 + off] & 255);
                }
            int clip = r(8), cw = clip & 32767, ch = (clip >>> 16) & 32767;
            for (int y = 0; y < lines; y++) {
                long destinationStart = dest.x;
                for (int x = 0; x < cols; x++) {
                    int s = (cmd & 1) != 0 ? src.value() : regPixel(0x40, src),
                            d = (cmd & 8) != 0 ? dest.value() : regPixel(0x48, dest);
                    int sourceCompare = s;
                    if ((dest.bits != 8 || dest.mode != 0 || ((dest.x >> 16) & 1) != 0)
                            && (cmd & 0x40002000) == 0x40002000) {
                        int shade = ((r(0x70) << 8) >> 24), level = (s & 255) + shade;
                        if ((cmd & 0x4000) == 0) level = Math.max(0, Math.min(255, level));
                        s = (s & ~255) | (level & 255);
                    }
                    int pattern = regPixel(0x68, dest), v = 0;
                    if ((cmd & 0x10000) != 0) v = pattern;
                    else if ((cmd & 0x20000) != 0) v = s + d;
                    else {
                        if ((cmd & 0x200000) != 0) v |= ~s & ~d;
                        if ((cmd & 0x400000) != 0) v |= ~s & d;
                        if ((cmd & 0x800000) != 0) v |= s & ~d;
                        if ((cmd & 0x1000000) != 0) v |= s & d;
                    }
                    int lane = dest.mode == 0 ? 3 - ((int) (dest.x >> 16) & 3) : 0;
                    if (gouraud) v = (colour[lane] << 8) | (intensity[lane] >>> 16);
                    boolean inhibit = false;
                    if ((cmd & 0x8000000) != 0)
                        inhibit =
                                (cmd & 0x2000000) != 0
                                        ? d == pattern
                                        : sourceCompare == 0 || sourceCompare == pattern;
                    if ((cmd & 0x40) != 0
                            && (a1.x < 0 || a1.y < 0 || (a1.x >> 16) >= cw || (a1.y >> 16) >= ch))
                        inhibit = true;
                    if (!inhibit || (cmd & 0x10000000) != 0) dest.value(inhibit ? d : v);
                    long phraseBefore = dest.x >> 18;
                    a1.next();
                    a2.next();
                    if (gouraud) {
                        if (dest.mode != 0) {
                            intensity[0] =
                                    Math.max(0, Math.min(0xffffff, intensity[0] + intensityStep));
                            colour[0] = colourAdvance(colour[0], colourStep);
                        } else if (x == cols - 1 || (dest.x >> 18) != phraseBefore)
                            for (int l = 0; l < 4; l++) {
                                intensity[l] =
                                        Math.max(
                                                0,
                                                Math.min(0xffffff, intensity[l] + intensityStep));
                                colour[l] = colourAdvance(colour[l], colourStep);
                            }
                    }
                }
                alignPhraseSource(src, dest, destinationStart);
                a1.endLine((cmd & 0x200) != 0, (cmd & 0x100) != 0);
                a2.endLine((cmd & 0x400) != 0, false);
            }
            a1.commit();
            a2.commit();
        } finally {
            busy = false;
        }
    }
}
