/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Native Java Suzy implementation; functional SCB renderer, not a dot-clock
 *               pipeline.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atarilynx;

import java.util.Arrays;
/** Native Java Suzy implementation; functional SCB renderer, not a dot-clock pipeline. */
final class Suzy {
    final AtariLynx owner;
    final LynxMemory mem;
    final int[] r = new int[256], pens = new int[16], line = new int[4096];
    int mathTicks, spriteTicks, mathFlags, buttons, pause;
    long sprites, pixels;
    private int signCD = 1, signAB = 1;
    private int collision;
    private boolean visible;

    Suzy(AtariLynx o, LynxMemory m) {
        owner = o;
        mem = m;
        reset();
    }

    void reset() {
        Arrays.fill(r, 0);
        for (int i = 0; i < 16; i++) pens[i] = i;
        r[0x28] = r[0x2a] = 127;
        mathTicks = spriteTicks = mathFlags = buttons = pause = 0;
        signCD = signAB = 1;
        sprites = pixels = 0;
    }

    private int alias(int a) {
        return a >= 0x40 && a < 0x70 ? a - 0x40 : a;
    }

    int w(int a) {
        a = alias(a);
        return r[a] | r[a + 1] << 8;
    }

    void w(int a, int v) {
        a = alias(a);
        r[a] = v & 255;
        r[a + 1] = (v >>> 8) & 255;
    }

    long d(int a) {
        return (long) w(a) | ((long) w(a + 2) << 16);
    }

    void d(int a, long v) {
        w(a, (int) v);
        w(a + 2, (int) (v >>> 16));
    }

    int read(int a) {
        if (a == 0x88) return 1;
        if (a == 0x92)
            return (r[a] & 0x1a)
                    | mathFlags
                    | (mathTicks > 0 ? 128 : 0)
                    | (spriteTicks > 0 ? 1 : 0);
        if (a == 0xb0) {
            int b = buttons;
            if ((r[0x92] & 8) == 0)
                b =
                        (b & 15)
                                | ((b & 128) >>> 1)
                                | ((b & 64) << 1)
                                | ((b & 32) >>> 1)
                                | ((b & 16) << 1);
            return b;
        }
        if (a == 0xb1) return pause;
        if (a == 0xb2 || a == 0xb3) return owner.cart.read(a & 1);
        return r[alias(a)];
    }

    void write(int a, int v) {
        int target = alias(a);
        r[target] = v;
        if ((a < 0x30 || (a >= 0x52 && a <= 0x6e)) && (a & 1) == 0) r[target + 1] = 0;
        if (a == 0x6c) mathFlags &= ~64;
        if ((a == 0x53 || a == 0x55) && (r[0x92] & 128) != 0) {
            int addr = a - 1, value = w(addr), sign = ((value - 1) & 0x8000) != 0 ? -1 : 1;
            if (sign < 0) w(addr, (-value) & 65535);
            if (a == 0x53) signCD = sign;
            else signAB = sign;
        }
        if (a == 0x55) {
            long x = w(0x54), y = w(0x52), product = x * y;
            if ((r[0x92] & 128) != 0) product *= signCD * signAB;
            d(0x60, product);
            mathFlags = 4 | ((product & 0x80000000L) != 0 ? 32 : 0);
            if ((r[0x92] & 64) != 0) {
                long sum = d(0x6c) + (product & 0xffffffffL);
                d(0x6c, sum);
                if (sum > 0xffffffffL) mathFlags |= 96;
            }
            mathTicks = (r[0x92] & 0xc0) != 0 ? 54 : 44;
        }
        if (a == 0x63) {
            long n = d(0x60);
            int divisor = w(0x56);
            mathFlags = 4 | (divisor == 0 ? 96 : ((n % divisor) != 0 ? 32 : 0));
            d(0x52, divisor == 0 ? 0xffffffffL : n / divisor);
            d(0x6c, divisor == 0 ? 0 : n % divisor);
            mathTicks =
                    divisor == 0 ? 400 : 176 + 14 * (Integer.numberOfLeadingZeros(divisor) - 16);
        }
        if (a == 0x91) {
            spriteTicks = 0;
            if ((v & 1) != 0 && (r[0x90] & 1) != 0) {
                spriteTicks = 1;
            }
        }
    }

    void grantBus() {
        if (spriteTicks == 1) {
            spriteTicks = Math.max(16, render());
        }
    }

    void tick(int n) {
        if (mathTicks > 0) mathTicks = Math.max(0, mathTicks - n);
        if (spriteTicks > 1) {
            spriteTicks -= n;
            if (spriteTicks <= 0) {
                spriteTicks = 0;
                r[0x91] &= ~1;
                owner.cpu.wake();
            }
        }
    }

    private int signed(int a) {
        int v = a & 511;
        return v >= 256 ? v - 512 : v;
    }

    int render() {
        int scb = w(0x10), budget = 0;
        boolean[] visited = new boolean[65536];
        for (int count = 0; (scb & 0xff00) != 0 && count < 4096 && !visited[scb]; count++) {
            visited[scb] = true;
            w(0x2c, scb);
            int ctl = mem.get(scb),
                    c1 = mem.get(scb + 1),
                    coll = mem.get(scb + 2),
                    next = mem.word(scb + 3);
            r[0x80] = ctl;
            r[0x81] = c1;
            r[0x82] = coll;
            w(0x10, next);
            budget += 30;
            if ((c1 & 4) == 0) {
                int data = mem.word(scb + 5),
                        x = signed(mem.word(scb + 7) - w(4)),
                        y = signed(mem.word(scb + 9) - w(6)),
                        pos = scb + 11,
                        depth = (c1 >> 4) & 3;
                if (depth > 0) {
                    w(0x18, mem.word(pos));
                    w(0x1a, mem.word(pos + 2));
                    pos += 4;
                    w(0x1c, 0);
                    w(0x1e, 0);
                }
                if (depth > 1) {
                    w(0x1c, mem.word(pos));
                    pos += 2;
                }
                if (depth > 2) {
                    w(0x1e, mem.word(pos));
                    pos += 2;
                }
                if ((c1 & 8) == 0) {
                    for (int i = 0; i < 8; i++) {
                        int v = mem.get(pos + i);
                        pens[i * 2] = v >> 4;
                        pens[i * 2 + 1] = v & 15;
                    }
                    pos += 8;
                }
                collision = 0;
                visible = false;
                int bpp = (ctl >>> 6) + 1,
                        quad = new int[] {0, 3, 1, 2}[c1 & 3],
                        hsize = w(0x18),
                        vsize = w(0x1a),
                        stretch = (short) w(0x1c),
                        tilt = (short) w(0x1e);
                int dx = ((quad == 2 || quad == 3) ? -1 : 1) * ((ctl & 32) != 0 ? -1 : 1),
                        dy = ((quad == 1 || quad == 2) ? -1 : 1) * ((ctl & 16) != 0 ? -1 : 1),
                        vy = dy > 0 ? w(0x2a) : 0,
                        tiltAccum = 0,
                        yy = y,
                        xx = x;
                int firstDX = dx, firstDY = dy;
                for (int rows = 0; rows < 4096; rows++) {
                    int len = mem.get(data);
                    if (len == 0) break;
                    if (len == 1) {
                        data = (data + 1) & 65535;
                        quad = (quad + 1) & 3;
                        dx = ((quad >= 2) ? -1 : 1) * ((ctl & 32) != 0 ? -1 : 1);
                        dy = ((quad == 1 || quad == 2) ? -1 : 1) * ((ctl & 16) != 0 ? -1 : 1);
                        yy = y + (dy != firstDY ? dy : 0);
                        xx = x + (dx != firstDX ? dx : 0);
                        vy = dy > 0 ? w(0x2a) : 0;
                        tiltAccum = 0;
                        continue;
                    }
                    int n = decode(data + 1, len - 1, bpp, (c1 & 128) != 0);
                    data = (data + len) & 65535;
                    vy += vsize;
                    int repeat = vy >>> 8;
                    vy &= 255;
                    budget += len * 3;
                    for (int sy = 0; sy < repeat; sy++) {
                        int hx = dx > 0 ? w(0x28) : 0, xpos = xx;
                        for (int i = 0; i < n; i++) {
                            hx += hsize;
                            int width = hx >>> 8;
                            hx &= 255;
                            int pen = pens[line[i]];
                            if (yy >= 0 && yy < 102) {
                                int lo = dx > 0 ? xpos : xpos - width + 1,
                                        hi = dx > 0 ? xpos + width - 1 : xpos;
                                for (int z = Math.max(0, lo); z <= Math.min(159, hi); z++) {
                                    paint(z, yy, pen, ctl & 7, coll);
                                    budget += 3;
                                }
                            }
                            xpos += dx * width;
                        }
                        yy += dy;
                        hsize = (hsize + stretch) & 65535;
                        tiltAccum += tilt;
                        xx += tiltAccum >> 8;
                        tiltAccum &= 255;
                    }
                    if ((r[0x92] & 16) != 0) vsize = (vsize + stretch * repeat) & 65535;
                }
                int type = ctl & 7;
                boolean enabled = (r[0x92] & 32) == 0 && (coll & 32) == 0;
                int addr = (scb + w(0x24)) & 65535;
                if (enabled && type != 0 && type != 1 && type != 5) mem.put(addr, collision);
                if ((r[0x91] & 4) != 0) mem.put(addr, (mem.get(addr) & 127) | (!visible ? 128 : 0));
                sprites++;
            }
            scb = next;
            if ((r[0x92] & 2) != 0) break;
        }
        return Math.min(16000000, budget);
    }

    private int decode(int addr, int bytes, int bpp, boolean literal) {
        int bits = bytes * 8, at = 0, n = 0;
        while (at + bpp < bits && n < line.length) {
            if (literal) {
                line[n++] = bits(addr, at, bpp);
                at += bpp;
            } else {
                if (at + 5 > bits) break;
                int header = bits(addr, at, 5);
                at += 5;
                if (header == 0) break;
                int count = (header & 15) + 1;
                if ((header & 16) != 0) {
                    for (int i = 0; i < count && at + bpp <= bits && n < line.length; i++) {
                        line[n++] = bits(addr, at, bpp);
                        at += bpp;
                    }
                } else {
                    if (at + bpp > bits) break;
                    int pen = bits(addr, at, bpp);
                    at += bpp;
                    for (int i = 0; i < count && n < line.length; i++) line[n++] = pen;
                }
            }
        }
        return n;
    }

    private int bits(int addr, int at, int n) {
        int v = 0;
        for (int i = 0; i < n; i++) {
            int bit = at + i;
            v = (v << 1) | ((mem.get(addr + (bit >> 3)) >> (7 - (bit & 7))) & 1);
        }
        return v;
    }

    private void paint(int x, int y, int pen, int type, int coll) {
        boolean draw = type <= 1 || pen != 0;
        boolean collide = type == 0 || pen != 0;
        boolean access = type != 1 && type != 5;
        if ((type == 2 || type == 3) && pen == 15) draw = false;
        if (type == 2 && pen == 14) draw = false;
        if ((type == 0 || type == 2 || type == 6 || type == 7) && pen == 14) collide = false;
        int index = y * 80 + (x >> 1), shift = (x & 1) == 0 ? 4 : 0, addr = (w(8) + index) & 65535;
        if (draw) {
            int old = mem.get(addr), value = type == 6 ? ((old >> shift) & 15) ^ pen : pen;
            mem.put(addr, (old & ~(15 << shift)) | (value << shift));
            visible = true;
            pixels++;
        }
        if (access && collide && (r[0x92] & 32) == 0 && (coll & 32) == 0) {
            int ca = (w(10) + index) & 65535, old = mem.get(ca);
            if (type != 0) collision = Math.max(collision, (old >> shift) & 15);
            mem.put(ca, (old & ~(15 << shift)) | ((coll & 15) << shift));
        }
    }
}
