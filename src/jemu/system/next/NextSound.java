/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Three Next PSGs and the four Soundrive DAC latches.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.next;

import java.util.Arrays;

/** Three Next PSGs and the four Soundrive DAC latches. No host audio devices. */
final class NextSound {
    private static final int[] AY = {
        0, 3, 4, 6, 10, 15, 21, 34, 40, 65, 91, 114, 144, 181, 215, 255
    };
    private static final int[] YM = {
        0, 1, 1, 2, 2, 3, 3, 4, 6, 7, 9, 10, 12, 14, 17, 19, 23, 27, 32, 37, 44, 53, 62, 71, 84,
        102, 119, 136, 161, 192, 224, 255
    };
    private final Chip[] chips = {new Chip(), new Chip(), new Chip()};
    private final int[] dac = new int[4];
    private final int[] routing = {3, 3, 3};
    private int selected, divider, beeper, left, right;
    private long sumLeft, sumRight, sampleClocks;

    void reset() {
        for (Chip c : chips) c.reset();
        Arrays.fill(dac, 128);
        Arrays.fill(routing, 3);
        selected = divider = beeper = 0;
        left = right = 0;
        sumLeft = sumRight = sampleClocks = 0;
    }

    NextSound() {
        reset();
    }

    void importLegacy(int[] values, int register, int[] regs) {
        reset();
        for (int i = 0; i < 16; i++) {
            chips[0].selected = i;
            chips[0].write(values[i]);
        }
        chips[0].selected = register & 15;
        update(regs);
    }

    int readPort(int port, int[] regs) {
        if (port == 0xbff5) return ((3 - selected) << 6) | chips[selected].selected;
        if ((port & 1) != 0 && ((port & 0xc002) == 0xc000 || (port & 0xc002) == 0x8000))
            return (regs[0x84] & 1) != 0 ? chips[selected].read() : 255;
        return -1;
    }

    boolean writePort(int port, int value, int[] regs) {
        int mask = port & 0xc002;
        if ((port & 1) != 0 && (mask == 0xc000 || mask == 0x8000)) {
            if ((regs[0x84] & 1) != 0) {
                if (mask == 0xc000) {
                    if ((value & 0xf0) == 0) chips[selected].selected = value & 15;
                    else if ((regs[8] & 2) != 0 && (value & 0x9c) == 0x9c && (value & 3) != 0) {
                        selected = 3 - (value & 3);
                        routing[selected] = (value >>> 5) & 3;
                    }
                } else if ((regs[6] & 3) != 3) chips[selected].write(value);
            }
            update(regs);
            return true;
        }
        int p = port & 255, en = regs[0x84];
        if ((regs[8] & 8) == 0) return false;
        boolean ad = (p == 0xdf && (en & 128) != 0) || (p == 0xfb && (en & 32) != 0),
                bc = p == 0xb3 && (en & 64) != 0,
                hit = false;
        if (ad
                || (p == 0x1f && (en & 2) != 0)
                || (p == 0xf1 && (en & 4) != 0)
                || (p == 0x3f && (en & 8) != 0)) {
            dac[0] = value;
            hit = true;
        }
        if (bc || (p == 0x0f && (en & 18) != 0) || (p == 0xf3 && (en & 4) != 0)) {
            dac[1] = value;
            hit = true;
        }
        if (bc || (p == 0x4f && (en & 18) != 0) || (p == 0xf9 && (en & 4) != 0)) {
            dac[2] = value;
            hit = true;
        }
        if (ad || (p == 0x5f && (en & 10) != 0) || (p == 0xfb && (en & 4) != 0)) {
            dac[3] = value;
            hit = true;
        }
        if (hit) update(regs);
        return hit;
    }

    void nextReg(int r, int value, int[] regs) {
        switch (r) {
            case 6:
                if ((value & 3) == 3) for (Chip c : chips) c.reset();
                break;
            case 0x2c:
                dac[1] = value;
                break;
            case 0x2d:
                dac[0] = dac[3] = value;
                break;
            case 0x2e:
                dac[2] = value;
                break;
            default:
                break;
        }
        if (r == 6 || r == 8 || r == 9 || r == 0x84 || (r >= 0x2c && r <= 0x2e)) update(regs);
    }

    void clock(int[] regs, int speaker) {
        if (++divider == 16) {
            divider = 0;
            if ((regs[6] & 3) != 3) for (Chip c : chips) c.tick();
            update(regs);
        }
        if (beeper != speaker) {
            beeper = speaker;
            update(regs);
        }
        sumLeft += left;
        sumRight += right;
        sampleClocks++;
    }

    int sample() {
        int l = sampleClocks == 0 ? left : (int) (sumLeft / sampleClocks),
                r = sampleClocks == 0 ? right : (int) (sumRight / sampleClocks);
        sumLeft = sumRight = sampleClocks = 0;
        l = outputLevel(l);
        r = outputLevel(r);
        return (l << 16) | (r & 65535);
    }
    // Fixed +12 dB output gain; a continuous soft knee bounds dense mixes
    // without changing gain as voices start/stop or wrapping PCM16 samples.
    private static int outputLevel(int sample) {
        int value = sample * 4, magnitude = Math.abs(value);
        if (magnitude > 24576) {
            int excess = magnitude - 24576;
            magnitude = 24576 + (int) (8191L * excess / (8191 + excess));
        }
        return value < 0 ? -magnitude : magnitude;
    }

    private void update(int[] regs) {
        int l = beeper * 4, r = l;
        if ((regs[6] & 3) != 3)
            for (int i = 0; i < 3; i++) {
                Chip c = chips[i];
                boolean ay = (regs[6] & 3) == 1;
                int a = c.output(0, ay), b = c.output(1, ay), d = c.output(2, ay), cl, cr;
                if ((regs[9] & (32 << i)) != 0) cl = cr = a + b + d;
                else if ((regs[8] & 32) != 0) {
                    cl = a + d;
                    cr = d + b;
                } else {
                    cl = a + b;
                    cr = b + d;
                }
                if ((routing[i] & 2) != 0) l += cl;
                if ((routing[i] & 1) != 0) r += cr;
            }
        // DACs are unsigned samples centred at $80; the PSG mixer has enough
        // internal headroom for nine voices; output gain/limiting follows averaging.
        l += (dac[0] + dac[1] - 256) * 4;
        r += (dac[2] + dac[3] - 256) * 4;
        left = Math.max(-32768, Math.min(32767, l * 8));
        right = Math.max(-32768, Math.min(32767, r * 8));
    }

    private static final class Chip {
        private static final int[] MASK = {
            255, 15, 255, 15, 255, 15, 31, 255, 31, 31, 31, 255, 255, 15, 255, 255
        };
        private final int[] regs = new int[16], count = new int[3], tone = new int[3];
        private int selected,
                noiseCount,
                noiseLfsr,
                noiseOutput,
                noiseHalf,
                envCount,
                envStep,
                attack;
        private boolean holding, primed;

        void reset() {
            Arrays.fill(regs, 0);
            Arrays.fill(count, 0);
            Arrays.fill(tone, 0);
            regs[7] = 63;
            selected = noiseCount = noiseLfsr = noiseOutput = noiseHalf = envCount = attack = 0;
            envStep = 31;
            holding = primed = false;
        }

        int read() {
            if (selected >= 14 && (regs[7] & (64 << (selected - 14))) == 0) return 255;
            return regs[selected];
        }

        void write(int value) {
            regs[selected] = value & MASK[selected];
            if (selected == 13) {
                envStep = 31;
                attack = (value & 4) != 0 ? 31 : 0;
                holding = false;
                envCount = 0;
                primed = true;
            }
        }

        void tick() {
            for (int i = 0; i < 3; i++) {
                int period = regs[i * 2] | (regs[i * 2 + 1] << 8);
                if (++count[i] >= Math.max(1, period)) {
                    count[i] = 0;
                    tone[i] ^= 1;
                }
            }
            noiseHalf ^= 1;
            if (noiseHalf == 0 && ++noiseCount >= Math.max(1, regs[6])) {
                noiseCount = 0;
                int bit = (noiseLfsr ^ (noiseLfsr >>> 2) ^ (noiseLfsr == 0 ? 1 : 0)) & 1;
                noiseLfsr = (noiseLfsr >>> 1) | (bit << 16);
                noiseOutput = noiseLfsr & 1;
            }
            int period = regs[11] | (regs[12] << 8);
            boolean fired = ++envCount >= Math.max(1, period);
            if (fired) envCount = 0;
            if (primed) {
                envelope();
                primed = false;
            }
            if (fired) envelope();
        }

        private void envelope() {
            if (holding) return;
            if (--envStep < 0) {
                int shape = regs[13];
                if ((shape & 8) == 0) {
                    envStep = attack = 0;
                    holding = true;
                } else if ((shape & 1) != 0) {
                    if ((shape & 2) != 0) attack ^= 31;
                    envStep = 0;
                    holding = true;
                } else {
                    if ((shape & 2) != 0) attack ^= 31;
                    envStep = 31;
                }
            }
        }

        int output(int channel, boolean ay) {
            int mixer = regs[7];
            if (((tone[channel] | ((mixer >>> channel) & 1))
                            & (noiseOutput | ((mixer >>> (channel + 3)) & 1)))
                    == 0) return 0;
            int v = regs[8 + channel],
                    index =
                            (v & 16) != 0
                                    ? envStep ^ attack
                                    : (v & 15) == 0 ? 0 : ((v & 15) << 1) | 1;
            return ay ? AY[index >>> 1] : YM[index];
        }
    }
}
