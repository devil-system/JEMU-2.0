/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      VIDC20 palette, packed-pixel DMA and hardware cursor.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.riscpc;

import jemu.core.renderer.Renderer;
import java.awt.Dimension;
import java.util.Arrays;
/** VIDC20 palette, packed-pixel DMA and hardware cursor. */
final class RiscPCVideo extends Renderer
        implements jemu.core.device.RegisterBusActivity.Source,
                jemu.core.device.VideoBusActivity.Source {
    private final transient jemu.core.device.VideoBusActivity boardMemory =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return boardMemory;
    }

    private int boardPhysicalByte(int address) {
        boardMemory.transfer(1);
        return mem.physicalByte(address);
    }

    private byte boardReadArray(byte[] source, int address) {
        boardMemory.transfer(1);
        return source[address];
    }

    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    private final RiscPCMemory mem;
    final int[] palette = new int[256], cursor = new int[4], reg = new int[256];
    private int index, dmaStart, dmaEnd;
    int depth;
    volatile int width = 640, height = 256;
    private volatile boolean resizePending;
    private int outputWidth = 640, outputHeight = 512;
    private boolean displayConfigured;

    /** Native output columns mapped to source byte/bit positions (rebuilt when w/depth change). */
    private final int[] xByte = new int[2048], xShift = new int[2048];

    private int mapWidth = -1, mapBits = -1;
    /** 5-bit to 8-bit expansion for the 16 bpp direct colour path. */
    private static final int[] EXPAND5 = new int[32];

    static {
        for (int i = 0; i < 32; i++) EXPAND5[i] = i * 255 / 31;
    }

    RiscPCVideo(RiscPCMemory m) {
        super("VIDC20");
        mem = m;
    }

    public void reset() {
        Arrays.fill(reg, 0);
        Arrays.fill(palette, 0);
        Arrays.fill(cursor, 0);
        index = depth = 0;
        mapWidth = -1;
    }

    void write(int v) {
        boardRegisters.transfer(-1);
        mem.sound.vidc(v);
        int r = v >>> 24;
        reg[r] = v & 0xffffff;
        if (r == 0xb0) mem.iomd.soundPeriod = (v & 255) + 2;
        switch (v >>> 28) {
            case 0:
                palette[index++ & 255] = rgb(v);
                break;
            case 1:
                index = v & 255;
                break;
            case 5:
            case 6:
            case 7:
                cursor[(v >>> 28) - 4] = rgb(v);
                break;
            case 14:
                depth = (v >>> 5) & 7;
                break;
        }
    }

    private int rgb(int n) {
        return ((n & 255) << 16) | (n & 0xff00) | ((n >>> 16) & 255);
    }

    private int dmaByte(int p) {
        int length = dmaEnd - dmaStart;
        if (length > 0 && p >= dmaEnd) p = dmaStart + (p - dmaEnd) % length;
        return boardPhysicalByte(p);
    }

    public Dimension getDisplayScale() {
        return jemu.ui.Display.SCALE_1;
    }

    public Dimension getDisplaySize() {
        return new Dimension(outputWidth, outputHeight);
    }

    /** Rebuilds the horizontal sample map for the current source width and depth. */
    private void map(int w, int bits) {
        if (w == mapWidth && bits == mapBits) return;
        mapWidth = w;
        mapBits = bits;
        for (int x = 0; x < Math.max(640, w); x++) {
            int sx = x * w / Math.max(640, w);
            xByte[x] = sx * bits / 8;
            xShift[x] = (sx * bits) & 7;
        }
    }

    /**
     * Resolves the source window once per frame. When the whole DMA window lives in one physical
     * memory array the inner loop can index it directly instead of going through physicalByte() for
     * every pixel.
     */
    private byte[] srcArray(int start) {
        int region = (dmaStart & 0x1f000000);
        if (region != ((dmaEnd & 0x1f000000))) return null;
        byte[] t =
                region >= 0x10000000 && region < 0x14000000
                        ? mem.ram
                        : region == 0x02000000 ? mem.vram : region == 0 ? mem.romBytes() : null;
        return t;
    }

    /** Never block the CPU while the EDT may be stopping emulation. */
    private boolean ensureSize(final int w, final int h) {
        final jemu.ui.Display target = display;
        final int ow = Math.max(640, w), oh = Math.max(512, h);
        if (target == null) {
            width = w;
            height = h;
            outputWidth = ow;
            outputHeight = oh;
            if (pixels == null || pixels.length != ow * oh) pixels = new int[ow * oh];
            return true;
        }
        if (displayConfigured
                && outputWidth == ow
                && outputHeight == oh
                && pixels != null
                && pixels.length == ow * oh) {
            width = w;
            height = h;
            return true;
        }
        resizePending = true;
        javax.swing.SwingUtilities.invokeLater(
                new Runnable() {
                    public void run() {
                        try {
                            if (display != target) return;
                            target.reconfigureImageSize(
                                    new Dimension(ow, oh), jemu.ui.Display.SCALE_1, false);
                            java.awt.Window window =
                                    javax.swing.SwingUtilities.getWindowAncestor(target);
                            if (window != null && !target.isFullscreen())
                                window.setSize(window.getPreferredSize());
                            pixels = target.getPixels();
                            width = w;
                            height = h;
                            outputWidth = ow;
                            outputHeight = oh;
                            displayConfigured = true;
                        } finally {
                            resizePending = false;
                        }
                    }
                });
        return false;
    }

    void render() {
        if (resizePending) return;
        final int w = (reg[0x84] & 0x3ffe) - (reg[0x83] & 0x3ffe),
                h = (reg[0x94] & 0x1fff) - (reg[0x93] & 0x1fff);
        if (w < 64 || w > 2048 || h < 64 || h > 1536) {
            if (pixels != null) Arrays.fill(pixels, rgb(reg[0x40]));
            return;
        }
        if (!ensureSize(w, h)) return;
        final int[] px = pixels;
        final int ow = outputWidth, oh = outputHeight;
        final int bits = 1 << Math.min(depth, 5),
                start = mem.iomd.regs[0x1dc >> 2],
                stride = (w * bits + 7) >> 3;
        dmaStart = mem.iomd.regs[0x1d8 >> 2] & 0x1ffffff0;
        dmaEnd = (mem.iomd.regs[0x1d4 >> 2] & 0x1ffffff0) + ((start & 0x10000000) != 0 ? 16 : 2048);
        map(w, bits);
        final byte[] src = srcArray(start);
        final int srcMask =
                src == mem.ram
                        ? mem.ram.length - 1
                        : src == mem.vram
                                ? mem.vram.length - 1
                                : src == mem.romBytes() ? mem.romBytes().length - 1 : 0;
        final int length = dmaEnd - dmaStart;
        final int[] pal = palette, map = xByte, shf = xShift;

        for (int y = 0; y < oh; y++) {
            final int sy = y * h / oh;
            int row = start + sy * stride;
            if (length > 0 && row >= dmaEnd) row = dmaStart + (row - dmaEnd) % length;
            final int dst = y * ow;
            // Fast path: source array known and this whole scanline inside the DMA window.
            if (src != null && (length <= 0 || row + stride <= dmaEnd)) {
                switch (bits) {
                    case 8:
                        for (int x = 0; x < ow; x++)
                            px[dst + x] = pal[boardReadArray(src, (row + map[x]) & srcMask) & 255];
                        break;
                    case 4:
                        for (int x = 0; x < ow; x++)
                            px[dst + x] =
                                    pal[
                                            (boardReadArray(src, (row + map[x]) & srcMask)
                                                            >> shf[x])
                                                    & 15];
                        break;
                    case 2:
                        for (int x = 0; x < ow; x++)
                            px[dst + x] =
                                    pal[
                                            (boardReadArray(src, (row + map[x]) & srcMask)
                                                            >> shf[x])
                                                    & 3];
                        break;
                    case 1:
                        for (int x = 0; x < ow; x++)
                            px[dst + x] =
                                    pal[
                                            (boardReadArray(src, (row + map[x]) & srcMask)
                                                            >> shf[x])
                                                    & 1];
                        break;
                    case 16:
                        for (int x = 0; x < ow; x++) {
                            int o = (row + map[x]) & srcMask;
                            int n =
                                    (boardReadArray(src, o) & 255)
                                            | ((boardReadArray(src, (o + 1) & srcMask) & 255) << 8);
                            px[dst + x] =
                                    (EXPAND5[n & 31] << 16)
                                            | (EXPAND5[(n >>> 5) & 31] << 8)
                                            | EXPAND5[(n >>> 10) & 31];
                        }
                        break;
                    default:
                        for (int x = 0; x < ow; x++) {
                            int o = (row + map[x]) & srcMask;
                            px[dst + x] =
                                    rgb(
                                            (boardReadArray(src, o) & 255)
                                                    | ((boardReadArray(src, (o + 1) & srcMask)
                                                                    & 255)
                                                            << 8)
                                                    | ((boardReadArray(src, (o + 2) & srcMask)
                                                                    & 255)
                                                            << 16));
                        }
                        break;
                }
                continue;
            }
            // Generic path: per-pixel DMA wrapping and/or I/O regions.
            for (int x = 0; x < ow; x++) {
                int colour;
                if (bits <= 8) {
                    int n = (dmaByte(row + map[x]) >>> shf[x]) & ((1 << bits) - 1);
                    colour = pal[n];
                } else if (bits == 16) {
                    int n = dmaByte(row + map[x]) | (dmaByte(row + map[x] + 1) << 8);
                    colour =
                            (EXPAND5[n & 31] << 16)
                                    | (EXPAND5[(n >>> 5) & 31] << 8)
                                    | EXPAND5[(n >>> 10) & 31];
                } else
                    colour =
                            rgb(
                                    dmaByte(row + map[x])
                                            | (dmaByte(row + map[x] + 1) << 8)
                                            | (dmaByte(row + map[x] + 2) << 16));
                px[dst + x] = colour;
            }
        }
        // Hardware cursor: 32 pixels wide, two bits per pixel, 8 bytes per line.
        final int cx = (reg[0x86] & 0x3fff) - (reg[0x83] & 0x3ffe),
                cy = (reg[0x96] & 0x1fff) - (reg[0x93] & 0x1fff),
                ch = Math.min(256, (reg[0x97] & 0x1fff) - (reg[0x96] & 0x1fff)),
                addr = mem.iomd.regs[0x1c4 >> 2];
        int py0 = Math.max(0, (int) Math.ceil((double) cy * oh / h)),
                py1 = Math.min(oh, (int) Math.ceil((double) (cy + ch) * oh / h));
        int px0 = Math.max(0, (int) Math.ceil((double) cx * ow / w)),
                px1 = Math.min(ow, (int) Math.ceil((double) (cx + 32) * ow / w));
        for (int py = py0; py < py1; py++) {
            int y = py * h / oh - cy, dst = py * ow;
            for (int pxx = px0; pxx < px1; pxx++) {
                int x = pxx * w / ow - cx;
                int n = (boardPhysicalByte(addr + y * 8 + x / 4) >>> ((x & 3) * 2)) & 3;
                if (n != 0) px[dst + pxx] = cursor[n];
            }
        }
    }
}
