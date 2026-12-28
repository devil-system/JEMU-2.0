/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Timer-driven LCD DMA and four polynomial audio channels.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atarilynx;

import java.util.Arrays;
/** Timer-driven LCD DMA and four polynomial audio channels. */
final class Mikey {
    final AtariLynx owner;
    final LynxMemory mem;
    final int[] r = new int[256], phase = new int[12], screen = new int[160 * 102];
    final boolean[] borrow = new boolean[12];
    int irq, quarter, line, dma, scan, sampleClock, uartTicks;
    long frames;

    Mikey(AtariLynx o, LynxMemory m) {
        owner = o;
        mem = m;
        reset();
    }

    void reset() {
        Arrays.fill(r, 0);
        Arrays.fill(phase, 0);
        Arrays.fill(screen, 0);
        Arrays.fill(borrow, false);
        irq = quarter = line = dma = scan = sampleClock = uartTicks = 0;
        r[0x87] = 2;
        for (int i = 0; i < 4; i++) r[0x40 + i] = 255;
        owner.cpu.clearInterrupt(1);
    }

    void preset() {
        r[0] = r[2] = 158;
        r[1] = 0x18;
        r[8] = r[10] = 104;
        r[9] = 0x1f;
        r[0x92] = 13;
        r[0x8a] = 8;
        r[0x8b] = 8;
    }

    int read(int a) {
        if (a == 0x80 || a == 0x81) return irq;
        if (a == 0x88) return 1;
        if (a == 0x8b) return (r[a] & r[0x8a]) | (~r[0x8a] & 0x15);
        if (a == 0x8c) return uartTicks == 0 ? 0xa0 : 0;
        if (a == 0x8d) return 0;
        return r[a];
    }

    void write(int a, int v) {
        if (a == 0x80) {
            irq &= ~v;
            updateIRQ();
            return;
        }
        if (a == 0x81) {
            irq |= v;
            updateIRQ();
            return;
        }
        r[a] = a >= 0xa0 && a < 0xb0 ? v & 15 : v;
        if (a < 32 && (a & 3) == 1 && (v & 64) != 0) r[a + 2] &= ~8;
        if (a >= 0x20 && a < 0x40 && (a & 7) == 5 && (v & 64) != 0) r[a + 2] &= ~8;
        if (a >= 0x20 && a < 0x40 && (a & 7) == 7 && (v & 2) != 0) {
            int base = a - 7;
            r[base + 6] = (r[base + 6] - 1) & 255;
            r[a] &= ~2;
        }
        if (a == 0x87) owner.cart.strobe((v & 1) != 0);
        if (a == 0x8b) owner.cart.data = (v & 2) != 0;
        if (a == 0x8d) uartTicks = 11;
        if (a == 0x91) {
            if (owner.suzy.spriteTicks > 0) {
                owner.suzy.grantBus();
                owner.cpu.sleep();
            }
        }
        if (a == 0x9e && (v & 1) != 0) dma = r[0x94] | (r[0x95] << 8);
    }

    void updateIRQ() {
        if (irq != 0) {
            owner.cpu.wake();
            owner.cpu.setInterrupt(1);
        } else owner.cpu.clearInterrupt(1);
    }

    void tick() {
        owner.suzy.tick(4);
        if (++quarter == 4) {
            quarter = 0;
            microsecond();
        }
        sampleClock += owner.player.getSampleRate();
        if (sampleClock >= 4000000) {
            sampleClock -= 4000000;
            int left = 0, right = 0;
            for (int i = 0; i < 4; i++) {
                int out = (byte) r[0x22 + i * 8];
                if ((r[0x50] & (1 << (i + 4))) == 0)
                    left += (r[0x44] & (1 << (i + 4))) != 0 ? out * (r[0x40 + i] >> 4) / 15 : out;
                if ((r[0x50] & (1 << i)) == 0)
                    right += (r[0x44] & (1 << i)) != 0 ? out * (r[0x40 + i] & 15) / 15 : out;
            }
            owner.player.writeStereo(
                    128 + Math.max(-128, Math.min(127, left / 4)),
                    128 + Math.max(-128, Math.min(127, right / 4)));
        }
    }

    private void microsecond() {
        // Linked timers consume only the borrow pulse generated in this microsecond.
        boolean ring = borrow[11];
        Arrays.fill(borrow, false);
        timer(0, false);
        timer(2, borrow[0]);
        timer(4, borrow[2]);
        timer(6, false);
        timer(1, ring);
        timer(3, borrow[1]);
        timer(5, borrow[3]);
        timer(7, borrow[5]);
        for (int i = 0; i < 4; i++) audio(i, borrow[i == 0 ? 7 : 7 + i]);
    }

    private boolean count(int id, int backup, int ctl, int count, int status, boolean linked) {
        int c = r[ctl];
        r[status] &= ~3;
        if ((c & 64) != 0) r[status] &= ~8;
        if ((c & 8) == 0 || ((c & 16) == 0 && (r[status] & 8) != 0)) return false;
        boolean pulse;
        if ((c & 7) == 7) pulse = linked;
        else {
            phase[id]++;
            int div = 1 << (c & 7);
            pulse = phase[id] >= div;
            if (pulse) phase[id] = 0;
        }
        if (!pulse) return false;
        r[status] |= 2;
        if (r[count] > 0) {
            r[count]--;
            return false;
        }
        r[count] = (c & 16) != 0 ? r[backup] : 0;
        r[status] |= 9;
        return true;
    }

    private void timer(int i, boolean linked) {
        int a = i * 4;
        if (!count(i, a, a + 1, a + 2, a + 3, linked)) return;
        borrow[i] = true;
        if ((r[a + 1] & 128) != 0 && i != 4) {
            irq |= 1 << i;
            updateIRQ();
        }
        if (i == 0) lcdLine();
        if (i == 2) {
            frames++;
            line = 0;
            owner.frame();
        }
        if (i == 4 && uartTicks > 0 && --uartTicks == 0 && (r[0x8c] & 128) != 0) {
            irq |= 16;
            updateIRQ();
        }
    }

    private void audio(int i, boolean linked) {
        int a = 0x20 + i * 8;
        if (!count(8 + i, a + 4, a + 5, a + 6, a + 7, linked)) return;
        borrow[8 + i] = true;
        int sh = r[a + 3] | ((r[a + 7] & 0xf0) << 4),
                fb = r[a + 1],
                mask = (fb & 63) | ((fb & 64) << 4) | ((fb & 128) << 4) | ((r[a + 5] & 128));
        int bit = (Integer.bitCount(sh & mask) & 1) ^ 1;
        sh = ((sh << 1) | bit) & 4095;
        r[a + 3] = sh & 255;
        r[a + 7] = (r[a + 7] & 15) | ((sh >> 4) & 240);
        int v = (byte) r[a];
        if (bit == 0) v = -v;
        if ((r[a + 5] & 32) != 0) v = Math.max(-128, Math.min(127, (byte) r[a + 2] + v));
        r[a + 2] = v & 255;
    }

    private void lcdLine() {
        if (line == 3) {
            dma = (r[0x94] | r[0x95] << 8) & 0xfffc;
            if ((r[0x92] & 2) != 0) dma += 3;
            scan = 0;
        }
        if (line >= 3 && scan < 102) {
            if ((r[0x92] & 1) != 0) {
                boolean flip = (r[0x92] & 2) != 0;
                int out = scan * 160;
                for (int x = 0; x < 160; x += 2) {
                    int b = mem.get(dma);
                    dma = (dma + (flip ? -1 : 1)) & 65535;
                    screen[out + x] = color(flip ? b & 15 : b >> 4);
                    screen[out + x + 1] = color(flip ? b >> 4 : b & 15);
                }
            } else Arrays.fill(screen, scan * 160, (scan + 1) * 160, 0);
            scan++;
        }
        line++;
    }

    int color(int p) {
        int br = r[0xb0 + p];
        return ((br & 15) * 17 << 16) | ((r[0xa0 + p] & 15) * 17 << 8) | ((br >> 4) * 17);
    }
}
