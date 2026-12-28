/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      GDP64K: four 512x256 monochrome pages and EF9366 command/register engine.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nkc;

import java.util.Arrays;

/**
 * GDP64K: four 512x256 monochrome pages and EF9366 command/register engine. Behaviour references:
 * Torsten Evers/NKCEmu and MAME EF936x (see NKC-NOTICE). Host drawing is immediate; the busy/ready
 * interval is clocked in guest time.
 */
final class NKCGDP {
    final byte[][] pages = new byte[4][16384];
    final int[] regs = new int[16];
    final NKC machine;
    int page, irqFlags, readback;
    long readyAt;
    boolean wasBusy;
    final StringBuilder text = new StringBuilder();
    private static final int[] DX = {1, 1, 0, -1, 0, 1, -1, -1}, DY = {0, 1, 1, 1, -1, -1, 0, -1};
    private static final int[] STYLE = {0xffff, 0xcccc, 0xf0f0, 0xffcc};

    NKCGDP(NKC machine) {
        this.machine = machine;
        reset();
    }

    void reset() {
        Arrays.fill(regs, 0);
        regs[3] = 0x11;
        page = irqFlags = readback = 0;
        readyAt = 0;
        wasBusy = false;
        for (byte[] p : pages) Arrays.fill(p, (byte) 0);
        text.setLength(0);
    }

    int x() {
        return (regs[8] << 8) | regs[9];
    }

    int y() {
        return (regs[10] << 8) | regs[11];
    }

    void xy(int x, int y) {
        x &= 4095;
        y &= 4095;
        regs[8] = x >>> 8;
        regs[9] = x & 255;
        regs[10] = y >>> 8;
        regs[11] = y & 255;
    }

    boolean busy() {
        return machine.ticks < readyAt;
    }

    boolean irq() {
        return (irqFlags & regs[1] & 0x70) != 0;
    }

    void tick() {
        if (wasBusy && !busy()) {
            wasBusy = false;
            irqFlags |= 0x40;
        }
    }

    void vsync() {
        irqFlags |= 0x20;
    }

    int read(int port) {
        int r = port & 15;
        if (r == 0) {
            int flags = irqFlags & regs[1] & 0x70;
            int result =
                    (busy() ? 0 : 4)
                            | (machine.framePhase < 8000 ? 2 : 0)
                            | ((x() >= 512 || y() >= 256) ? 8 : 0)
                            | flags
                            | (flags != 0 ? 128 : 0);
            irqFlags = 0;
            return result;
        }
        if (r == 1) return regs[1] & 127;
        if (r == 2) return regs[2] & 15;
        if (r == 4 || r == 6 || r >= 14) return 255;
        return regs[r];
    }

    void write(int port, int value) {
        int r = port & 15;
        value &= 255;
        if (r == 0) {
            command(value);
            return;
        }
        if (r == 1) value &= 127;
        if (r == 2) value &= 15;
        if (r == 8 || r == 10) value &= 15;
        if (r != 4 && r != 6) regs[r] = value;
    }

    void plot(int px, int py) {
        if ((regs[1] & 1) == 0 || px < 0 || py < 0 || px >= 512 || py >= 256) return;
        int n = (255 - py) * 64 + (px >>> 3), mask = 128 >> (px & 7), p = page >>> 6 & 3;
        int old = pages[p][n] & 255;
        pages[p][n] = (byte) ((regs[1] & 2) != 0 ? old | mask : old & ~mask);
    }

    int pixel(int px, int py) {
        if ((regs[1] & 4) != 0) return 0;
        int b = pages[page >>> 4 & 3][py * 64 + (px >>> 3)] & 255;
        return (b & (128 >> (px & 7))) != 0 ? 1 : 0;
    }

    int line(int dx, int dy) {
        int x0 = x(), y0 = y(), x1 = x0 + dx, y1 = y0 + dy;
        int ax = Math.abs(dx),
                ay = Math.abs(dy),
                sx = dx < 0 ? -1 : 1,
                sy = dy < 0 ? -1 : 1,
                err = ax - ay,
                n = 0;
        for (; ; ) {
            if ((STYLE[regs[2] & 3] & (0x8000 >> (n & 15))) != 0) plot(x0, y0);
            n++;
            if (x0 == x1 && y0 == y1) break;
            int e = err * 2;
            if (e > -ay) {
                err -= ay;
                x0 += sx;
            }
            if (e < ax) {
                err += ax;
                y0 += sy;
            }
        }
        xy(x1, y1);
        return n;
    }

    int glyph(int c, int width, int height, boolean block) {
        int px = x(), py = y(), p = regs[3] >>> 4, q = regs[3] & 15;
        if (p == 0) p = 16;
        if (q == 0) q = 16;
        boolean vertical = (regs[2] & 8) != 0, oblique = (regs[2] & 4) != 0;
        for (int col = 0; col < width; col++)
            for (int row = 0; row < height; row++) {
                if (!block && (NKCCharset.DATA[(c - 32) * 5 + col] & (1 << row)) == 0) continue;
                int up = height - 1 - row;
                for (int a = 0; a < p; a++)
                    for (int b = 0; b < q; b++) {
                        int cx = col * p + a, cy = up * q + b;
                        if (!vertical) plot(px + cx + (oblique ? cy : 0), py + cy);
                        else plot(px - cy, py + cx - (oblique ? (row * q + q - b) : 0));
                    }
            }
        if (vertical) xy(px, py + (width + 1) * p);
        else xy(px + (width + 1) * p, py);
        return (width + 1) * p * height * q;
    }

    void command(int c) {
        if (busy()) return;
        int cost = 4;
        if (c >= 32 && c <= 127) {
            cost = glyph(c, 5, 8, false);
            if ((regs[1] & 3) == 3) {
                text.append((char) c);
                if (text.length() > 16384) text.delete(0, 8192);
            }
        } else if (c >= 128) {
            int dir = c & 7;
            cost = line(((c >>> 5) & 3) * DX[dir], ((c >>> 3) & 3) * DY[dir]);
        } else if (c >= 16 && c <= 31) {
            int dir = c & 7;
            int dx = regs[5], dy = (c & 8) != 0 ? regs[5] : regs[7];
            cost = line(dx * DX[dir], dy * DY[dir]);
        } else
            switch (c) {
                case 0:
                    regs[1] |= 2;
                    break;
                case 1:
                    regs[1] &= ~2;
                    break;
                case 2:
                    regs[1] |= 1;
                    break;
                case 3:
                    regs[1] &= ~1;
                    break;
                case 4:
                    Arrays.fill(pages[page >>> 6 & 3], (byte) 0);
                    cost = 131072;
                    break;
                case 5:
                    xy(0, 0);
                    break;
                case 6:
                    Arrays.fill(pages[page >>> 6 & 3], (byte) 0);
                    xy(0, 0);
                    cost = 131072;
                    break;
                case 7:
                    Arrays.fill(pages[page >>> 6 & 3], (byte) 0);
                    Arrays.fill(regs, 0);
                    regs[3] = 0x11;
                    xy(0, 0);
                    irqFlags = 0;
                    cost = 131072;
                    break;
                case 8:
                case 9:
                    regs[12] = regs[13] = 0;
                    break;
                case 10:
                    cost = glyph(32, 5, 8, true);
                    break;
                case 11:
                    cost = glyph(32, 4, 4, true);
                    break;
                case 12:
                    Arrays.fill(pages[page >>> 6 & 3], (byte) ((regs[1] & 2) != 0 ? 255 : 0));
                    cost = 131072;
                    break;
                case 13:
                    xy(0, y());
                    break;
                case 14:
                    xy(x(), 0);
                    break;
                case 15:
                    int n = (255 - (y() & 255)) * 64 + ((x() & 511) >>> 3);
                    readback = pages[page >>> 6 & 3][n] & 255;
                    cost = 64;
                    break;
                default:
                    break;
            }
        readyAt = machine.ticks + Math.max(4, cost * 2L);
        wasBusy = true;
    }
}
