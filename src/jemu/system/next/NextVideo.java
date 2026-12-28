/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Scanline compositor: ULA, Layer2, LoRes, tilemap and 128 hardware sprites.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.next;

import java.awt.Dimension;
import java.util.Arrays;
import jemu.system.spectrum128k.VideoULA128k;

/** Scanline compositor: ULA, Layer2, LoRes, tilemap and 128 hardware sprites. */
public final class NextVideo extends VideoULA128k {
    private final SpectrumNext next;
    private int tick, raster, frame;
    private final int[] spriteLine = new int[320];
    private final boolean[] covered = new boolean[320];
    private final int[] resolvedSprite = new int[5], emptyAnchor = new int[5];

    public NextVideo(SpectrumNext next) {
        super(next);
        this.next = next;
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return new Dimension(320, 256);
    }

    @Override
    public void reset() {
        super.reset();
        tick = raster = frame = 0;
    }

    public int rasterLine() {
        return raster;
    }

    @Override
    public void cycle() {
        next.copperTick(raster, tick);
        // ULA INT lasts 32 base-clock T states, not two scanlines.
        if (raster == 0 && tick == 7) next.clearFrameInterrupt();
        if (++tick < 57) return;
        tick = 0;
        int y = raster - 31;
        if (rendering && pixels != null && y >= 0 && y < 256) renderLine(y);
        if (++raster == 311) {
            raster = 0;
            frame++;
            next.copperFrame();
            next.nextVSync();
        }
        int irq = ((next.regs[0x22] & 1) << 8) | next.regs[0x23];
        if ((next.regs[0x22] & 2) != 0 && raster == irq) next.z80Interrupt();
    }

    public void renderLine(int y) {
        int[] r = next.regs;
        drawSprites(y);
        int order = (r[0x15] >>> 2) & 7;
        for (int x = 0; x < 320; x++) {
            int ula = ulaPixel(x - 32, y - 32),
                    l2 = layerPixel(x, y),
                    tile = tilePixel(x, y),
                    spr = spriteLine[x];
            if (tile >= 0) ula = tile;
            int c = next.fallbackColor();
            // Six hardware layer permutations, highest layer last.
            switch (order) {
                case 1:
                    c = over(over(over(c, ula), spr), l2);
                    break;
                case 2:
                    c = over(over(over(c, l2), ula), spr);
                    break;
                case 3:
                    c = over(over(over(c, spr), ula), l2);
                    break;
                case 4:
                    c = over(over(over(c, l2), spr), ula);
                    break;
                case 5:
                    c = over(over(over(c, spr), l2), ula);
                    break;
                default:
                    c = over(over(over(c, ula), l2), spr);
                    break;
            }
            pixels[y * 320 + x] = c;
        }
    }

    private static int over(int bg, int fg) {
        return fg < 0 ? bg : fg;
    }

    private boolean inside(int which, int x, int y) {
        int[] c = next.clip[which];
        return x >= c[0] && x <= c[1] && y >= c[2] && y <= c[3];
    }

    private boolean transparent(int color) {
        int key = next.regs[0x14], rgb = SpectrumNext.rgb9(key << 1);
        return (color & 0xffff00) == (rgb & 0xffff00)
                && (((color & 255) * 7 + 127) / 255 >>> 1) == (key & 3);
    }

    private int ulaPixel(int x, int y) {
        if ((next.regs[0x68] & 128) != 0) return -1;
        if (x < 0 || x >= 256 || y < 0 || y >= 192) return next.borderColor();
        if (!inside(2, x, y)) return -1;
        int bank = screenBank * 16384;
        if ((next.regs[0x15] & 128) != 0) {
            int xx = ((x + (next.regs[0x32] << 1)) & 255) >>> 1,
                    yy = ((y + (next.regs[0x33] << 1)) % 192) >>> 1;
            int v = next.nextMemory.physical(bank + (yy < 48 ? 0 : 8192) + (yy % 48) * 128 + xx);
            return next.color(0, v);
        }
        x = (x + next.regs[0x26]) & 255;
        y = (y + next.regs[0x27]) % 192;
        int p =
                next.nextMemory.physical(
                        bank + ((y & 192) << 5) + ((y & 7) << 8) + ((y & 56) << 2) + (x >>> 3));
        int a = next.nextMemory.physical(bank + 6144 + (y >>> 3) * 32 + (x >>> 3));
        boolean ink = (p & (128 >>> (x & 7))) != 0;
        int idx;
        if ((next.regs[0x43] & 1) != 0) {
            // ULANext repurposes BRIGHT/FLASH as attribute colour bits.
            int mask = next.regs[0x42];
            if (ink) idx = a & mask;
            else if (mask == 0 || mask == 255 || (mask & (mask + 1)) != 0)
                return next.fallbackColor();
            else idx = 128 + (a >>> Integer.bitCount(mask));
        } else {
            if ((a & 128) != 0 && (frame & 16) != 0) ink = !ink;
            // Classic INK and PAPER use separate halves of the ULA palette.
            idx = (ink ? a & 7 : 16 + ((a >>> 3) & 7)) | ((a & 64) >>> 3);
        }
        int c = next.color(0, idx);
        return transparent(c) ? -1 : c;
    }

    private int layerPixel(int x, int y) {
        int[] r = next.regs;
        if ((r[0x69] & 128) == 0 && (next.readPort(0x123b) & 2) == 0) return -1;
        int mode = (r[0x70] >>> 4) & 3, xx = x, yy = y, w = 320;
        if (mode == 0) {
            xx -= 32;
            yy -= 32;
            w = 256;
            if (xx < 0 || xx >= 256 || yy < 0 || yy >= 192) return -1;
        }
        int cx = mode == 0 ? xx : xx >>> 1;
        if (!inside(0, cx, yy)) return -1;
        xx = (xx + r[0x16] + ((r[0x71] & 1) << 8)) % w;
        yy = (yy + r[0x17]) % (mode == 0 ? 192 : 256);
        int off = mode == 0 ? yy * 256 + xx : xx * 256 + yy;
        int v = next.nextMemory.physical((r[0x12] << 14) + off);
        // 640-wide 4bpp is sampled at the JEMU logical 320-wide canvas.
        if (mode == 2) v >>>= 4;
        v = (v & 15) | ((((v >>> 4) + (r[0x70] & 15)) & 15) << 4);
        int c = next.color(1, v);
        return transparent(c) ? -1 : c;
    }

    private int tilePixel(int x, int y) {
        int[] r = next.regs;
        int control = r[0x6b];
        if ((control & 128) == 0) return -1;
        int[] c = next.clip[3];
        if (x < c[0] * 2 || x > c[1] * 2 + 1 || y < c[2] || y > c[3]) return -1;
        int width = (control & 64) != 0 ? 640 : 320;
        int xx = (x * (width / 320) + (r[0x2f] & 3) * 256 + r[0x30]) % width,
                yy = (y + r[0x31]) & 255;
        int cell = (yy >>> 3) * (width >>> 3) + (xx >>> 3),
                base = ((r[0x6e] & 128) != 0 ? 7 : 5) * 16384 + ((r[0x6e] & 63) << 8);
        boolean strip = (control & 32) != 0;
        int tile = next.nextMemory.physical(base + cell * (strip ? 1 : 2)),
                attr = strip ? r[0x6c] : next.nextMemory.physical(base + cell * 2 + 1);
        if ((control & 2) != 0) tile |= (attr & 1) << 8;
        int px = xx & 7, py = yy & 7;
        if ((attr & 8) != 0) px = 7 - px;
        if ((attr & 4) != 0) py = 7 - py;
        if ((attr & 2) != 0) {
            int t = px;
            px = py;
            py = 7 - t;
        }
        base = ((r[0x6f] & 128) != 0 ? 7 : 5) * 16384 + ((r[0x6f] & 63) << 8);
        int idx;
        if ((control & 8) != 0) {
            int bits = next.nextMemory.physical(base + tile * 8 + py);
            idx = ((bits & (128 >>> px)) != 0 ? 1 : 0) | (attr & 0xfe);
        } else {
            int v = next.nextMemory.physical(base + tile * 32 + py * 4 + (px >>> 1));
            idx = ((px & 1) == 0 ? v >>> 4 : v & 15) | (attr & 240);
        }
        if ((idx & 15) == (r[0x4c] & 15) && (control & 1) == 0) return -1;
        return next.palette[6 + ((control >>> 4) & 1)][idx & 255];
    }

    private void drawSprites(int y) {
        Arrays.fill(spriteLine, -1);
        Arrays.fill(covered, false);
        int[] r = next.regs;
        if ((r[0x15] & 1) == 0) return;
        boolean overBorder = (r[0x15] & 2) != 0, zeroTop = (r[0x15] & 64) != 0;
        int[] anchor = emptyAnchor;
        for (int i = 0; i < 128; i++) {
            int[] a = next.sprites[i];
            boolean extended = (a[3] & 64) != 0;
            if (extended && (a[4] & 192) == 64) {
                resolveRelative(a, anchor, resolvedSprite);
                a = resolvedSprite;
            } else anchor = a;
            int b4 = extended ? a[4] : 0,
                    sx = a[0] | ((a[2] & 1) << 8),
                    sy = a[1] | ((b4 & 1) << 8),
                    pattern = a[3] & 63;
            if ((a[3] & 128) == 0) continue;
            int scaleX = 1 << ((b4 >>> 3) & 3), scaleY = 1 << ((b4 >>> 1) & 3);
            int row = (y - sy) & 511;
            if (row >= 16 * scaleY) continue;
            row /= scaleY;
            boolean four = (b4 & 128) != 0;
            for (int col = 0; col < 16 * scaleX; col++) {
                int x = (sx + col) & 511;
                if (x >= 320 || (!overBorder && (x < 32 || x >= 288 || y < 32 || y >= 224)))
                    continue;
                int cx = x - 32, cy = y - 32;
                if (!overBorder && !inside(1, cx, cy)) continue;
                int px = col / scaleX, py = row;
                if ((a[2] & 8) != 0) px = 15 - px;
                if ((a[2] & 4) != 0) py = 15 - py;
                if ((a[2] & 2) != 0) {
                    int t = px;
                    px = py;
                    py = 15 - t;
                }
                int offset =
                        pattern * 256
                                + py * (four ? 8 : 16)
                                + (four ? px >>> 1 : px)
                                + (four && (b4 & 64) != 0 ? 128 : 0);
                int v = next.patterns[offset & 16383] & 255;
                if (four) v = (px & 1) == 0 ? v >>> 4 : v & 15;
                if (four ? v == (r[0x4b] & 15) : v == r[0x4b]) continue;
                v = (v + ((a[2] & 240))) & 255;
                if (covered[x]) next.collision();
                covered[x] = true;
                if (!zeroTop || spriteLine[x] < 0) spriteLine[x] = next.color(2, v);
            }
        }
    }
    /**
     * Resolve composite/unified children before decoding their depth or N6. Relative byte4 bit6 is
     * a marker, NOT the pattern-half bit; depth comes from the anchor and N6 instead comes from
     * relative byte4 bit5.
     */
    static void resolveRelative(int[] raw, int[] anchor, int[] out) {
        int ab4 = (anchor[3] & 64) != 0 ? anchor[4] : 0;
        boolean unified = (ab4 & 32) != 0, four = (ab4 & 128) != 0;
        boolean ar = unified && (anchor[2] & 2) != 0,
                ax = unified && (anchor[2] & 8) != 0,
                ay = unified && (anchor[2] & 4) != 0;
        int xs = unified ? (ab4 >>> 3) & 3 : 0, ys = unified ? (ab4 >>> 1) & 3 : 0;
        int rx = (byte) raw[0], ry = (byte) raw[1];
        if (ar) {
            int t = rx;
            rx = ry;
            ry = t;
        }
        if (ar ^ ax) rx = -rx;
        if (ay) ry = -ry;
        int x = ((anchor[0] | ((anchor[2] & 1) << 8)) + (rx << xs)) & 511;
        int y = ((anchor[1] | ((ab4 & 1) << 8)) + (ry << ys)) & 511;
        int pal = raw[2] & 240;
        if ((raw[2] & 1) != 0) pal = (pal + (anchor[2] & 240)) & 240;
        int pat = (raw[3] & 63) | (four && (raw[4] & 32) != 0 ? 64 : 0);
        if ((raw[4] & 1) != 0) pat = (pat + (anchor[3] & 63) + ((ab4 & 64) != 0 ? 64 : 0)) & 127;
        int transform = raw[2] & 14, scale = raw[4] & 30;
        if (unified) {
            boolean rr = (raw[2] & 2) != 0, xx = (raw[2] & 8) != 0, yy = (raw[2] & 4) != 0;
            if (ar) {
                boolean t = xx;
                xx = yy ^ rr;
                yy = t ^ rr;
            }
            transform = ((ax ^ xx) ? 8 : 0) | ((ay ^ yy) ? 4 : 0) | ((ar ^ rr) ? 2 : 0);
            scale = (xs << 3) | (ys << 1);
        }
        out[0] = x & 255;
        out[1] = y & 255;
        out[2] = pal | transform | (x >>> 8);
        out[3] = ((raw[3] & anchor[3]) & 128) | 64 | (pat & 63);
        out[4] = (four ? 128 : 0) | ((pat & 64) != 0 ? 64 : 0) | scale | (y >>> 8);
    }
}
