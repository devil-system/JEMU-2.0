/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Sam Saa hardware component for SAM Coupe.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.samcoupe;

/**
 * Philips SAA1099, 1:1 port of zx84's src/cores/saa1099.ts (which itself follows MAME
 * sound/saa1099.cpp and the Philips datasheet): six tone channels with independent L/R amplitude,
 * two noise LFSRs and two envelope generators, chip clock 8 MHz on the SAM (24/3).
 *
 * <p>Register map: 0x00-0x05 amplitude ch0-5 (bits 3-0 left, 7-4 right) 0x08-0x0D frequency ch0-5
 * 0x10-0x12 octaves, two channels per byte 0x14 tone enable, 0x15 noise enable, 0x16 noise rates
 * 0x18/0x19 envelope control, 0x1C enable(bit0)/sync(bit1)
 */
final class SamSaa implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    static final int CHIP_CLOCK = 8_000_000;

    private static final int NOISE_TAP_A = 0x20000;
    private static final int NOISE_TAP_B = 0x00400;
    private static final int ENV_STEPS = 16;

    private static final int[][] ENVELOPE_SHAPES = buildShapes();

    private static int[][] buildShapes() {
        int[] down = new int[16],
                up = new int[16],
                zero = new int[16],
                max = new int[16],
                tri = new int[16];
        for (int i = 0; i < 16; i++) {
            down[i] = 15 - i;
            up[i] = i;
            max[i] = 15;
        }
        int[] ud = new int[32];
        System.arraycopy(up, 0, ud, 0, 16);
        System.arraycopy(down, 0, ud, 16, 16);
        for (int i = 0; i < 16; i++) {
            tri[i] = ud[2 * i];
        }
        return new int[][] {zero, max, down, down, tri, tri, up, up};
    }

    private static final boolean[] SINGLE_SHOT = {
        false, false, true, false, true, false, true, false
    };

    /* per-channel state */
    private final int[] frequency = new int[6];
    private final int[] octave = new int[6];
    private final boolean[] toneEnabled = new boolean[6];
    private final boolean[] noiseEnabled = new boolean[6];
    private final int[] ampL = new int[6];
    private final int[] ampR = new int[6];
    private final int[] counter = new int[6];
    private final int[] level = new int[6];

    /* noise generators */
    private final int[] nCounter = new int[2];
    private final int[] nPeriod = {256, 256};
    private final int[] nSlaved = {-1, -1};
    private final int[] lfsr = {0xFFFFFFFF, 0xFFFFFFFF};

    /* envelopes */
    private final boolean[] envEnabled = new boolean[2];
    private final int[] envShape = new int[2];
    private final boolean[] env3Bit = new boolean[2];
    private final boolean[] envExternal = new boolean[2];
    private final boolean[] envReverse = new boolean[2];
    private final int[] envStep = new int[2];
    private final boolean[] envFinished = new boolean[2];

    private boolean soundEnabled;
    private int address;

    private double ticksPerSample;
    private double dcAlpha;
    private double dcPrevL, dcPrevR, dcOutL, dcOutR;

    SamSaa(int sampleRate) {
        setSampleRate(sampleRate);
        reset();
    }

    void setSampleRate(int sampleRate) {
        ticksPerSample = (double) CHIP_CLOCK / sampleRate;
        dcAlpha = 1 - (2 * Math.PI * 20 / sampleRate);
    }

    void reset() {
        for (int i = 0; i < 6; i++) {
            frequency[i] = 0;
            octave[i] = 0;
            toneEnabled[i] = false;
            noiseEnabled[i] = false;
            ampL[i] = 0;
            ampR[i] = 0;
            counter[i] = 0;
            level[i] = 0;
        }
        for (int i = 0; i < 2; i++) {
            nCounter[i] = 0;
            nPeriod[i] = 256;
            nSlaved[i] = -1;
            lfsr[i] = 0xFFFFFFFF;
            envEnabled[i] = false;
            envShape[i] = 0;
            env3Bit[i] = false;
            envExternal[i] = false;
            envReverse[i] = false;
            envStep[i] = 0;
            envFinished[i] = false;
        }
        soundEnabled = false;
        address = 0;
        dcPrevL = dcPrevR = dcOutL = dcOutR = 0;
    }

    void writeAddress(int value) {
        boardRegisters.transfer(-1);
        address = value & 0x1f;
        if ((address == 0x18 || address == 0x19) && envExternal[address - 0x18]) {
            stepEnvelope(address - 0x18);
        }
    }

    void writeData(int value) {
        writeRegister(address, value);
    }

    void writeRegister(int reg, int value) {
        boardRegisters.transfer(-1);
        int v = value & 0xff;
        switch (reg & 0x1f) {
            case 0x00:
            case 0x01:
            case 0x02:
            case 0x03:
            case 0x04:
            case 0x05:
                ampL[reg] = v & 0x0f;
                ampR[reg] = (v >> 4) & 0x0f;
                return;
            case 0x08:
            case 0x09:
            case 0x0a:
            case 0x0b:
            case 0x0c:
            case 0x0d:
                frequency[reg - 0x08] = v;
                return;
            case 0x10:
            case 0x11:
            case 0x12:
                {
                    int base = (reg - 0x10) * 2;
                    octave[base] = v & 0x07;
                    octave[base + 1] = (v >> 4) & 0x07;
                    return;
                }
            case 0x14:
                for (int i = 0; i < 6; i++) {
                    toneEnabled[i] = (v & (1 << i)) != 0;
                }
                return;
            case 0x15:
                for (int i = 0; i < 6; i++) {
                    noiseEnabled[i] = (v & (1 << i)) != 0;
                }
                return;
            case 0x16:
                setNoiseRate(0, v & 0x03);
                setNoiseRate(1, (v >> 4) & 0x03);
                return;
            case 0x18:
            case 0x19:
                {
                    int g = reg - 0x18;
                    boolean was = envEnabled[g];
                    envReverse[g] = (v & 0x01) != 0;
                    envShape[g] = (v >> 1) & 0x07;
                    env3Bit[g] = (v & 0x10) != 0;
                    envExternal[g] = (v & 0x20) != 0;
                    envEnabled[g] = (v & 0x80) != 0;
                    if (!was || !envExternal[g]) {
                        envStep[g] = 0;
                        envFinished[g] = false;
                    }
                    return;
                }
            case 0x1c:
                soundEnabled = (v & 0x01) != 0;
                if ((v & 0x02) != 0) {
                    for (int i = 0; i < 6; i++) {
                        counter[i] = 0;
                        level[i] = 0;
                    }
                    for (int i = 0; i < 2; i++) {
                        nCounter[i] = 0;
                        lfsr[i] = 0xFFFFFFFF;
                        envStep[i] = 0;
                        envFinished[i] = false;
                    }
                }
                return;
            default:
                return;
        }
    }

    private void setNoiseRate(int gen, int rate) {
        if (rate == 3) {
            nPeriod[gen] = -1;
            nSlaved[gen] = gen * 3;
        } else {
            nPeriod[gen] = 256 << rate;
            nSlaved[gen] = -1;
        }
    }

    private int divisor(int ch) {
        return (511 - frequency[ch]) << (8 - octave[ch]);
    }

    private void stepEnvelope(int g) {
        if (!envEnabled[g] || envFinished[g]) {
            return;
        }
        envStep[g]++;
        if (envStep[g] >= ENV_STEPS) {
            if (SINGLE_SHOT[envShape[g]]) {
                envStep[g] = ENV_STEPS - 1;
                envFinished[g] = true;
            } else {
                envStep[g] = 0;
            }
        }
    }

    private int envelopeFactor(int g, boolean right) {
        if (!envEnabled[g]) {
            return 15;
        }
        int step = envStep[g];
        if (env3Bit[g]) {
            step &= ~1;
        }
        int lv = ENVELOPE_SHAPES[envShape[g]][step];
        if (envFinished[g] && SINGLE_SHOT[envShape[g]]) {
            lv = 0;
        }
        if (right && envReverse[g]) {
            lv = 15 - lv;
        }
        return lv;
    }

    private void clock(double ticks) {
        for (int i = 0; i < 6; i++) {
            int div = divisor(i);
            counter[i] -= ticks;
            while (counter[i] <= 0) {
                counter[i] += div;
                level[i] ^= 1;
                if (i == 1 && !envExternal[0]) {
                    stepEnvelope(0);
                }
                if (i == 4 && !envExternal[1]) {
                    stepEnvelope(1);
                }
            }
        }
        for (int g = 0; g < 2; g++) {
            int period = nPeriod[g] > 0 ? nPeriod[g] : divisor(nSlaved[g]);
            nCounter[g] -= ticks;
            while (nCounter[g] <= 0) {
                nCounter[g] += period;
                boolean feedback = ((lfsr[g] & NOISE_TAP_A) == 0) != ((lfsr[g] & NOISE_TAP_B) == 0);
                lfsr[g] = (lfsr[g] << 1) | (feedback ? 1 : 0);
            }
        }
    }

    /** One stereo sample as UPCM8 pair (128 = silence). */
    void sample(int[] out) {
        clock(ticksPerSample);
        double left = 0, right = 0;
        if (soundEnabled) {
            for (int i = 0; i < 6; i++) {
                int gen = i < 3 ? 0 : 1;
                // SAA mixer: tone+noise is half amplitude when noise is high.
                // Envelope outputs invert this gate; with neither source
                // enabled they provide the DC amplitude used by sample players.
                double gate;
                if (toneEnabled[i] && noiseEnabled[i]) {
                    gate = level[i] * (2 - (lfsr[gen] & 1)) * 0.5;
                } else if (toneEnabled[i]) {
                    gate = level[i];
                } else if (noiseEnabled[i]) {
                    gate = lfsr[gen] & 1;
                } else {
                    gate = 0;
                }
                if ((i == 2 || i == 5) && envEnabled[gen]) gate = 1 - gate;
                int facL = (i == 2 || i == 5) ? envelopeFactor(gen, false) : 15;
                int facR = (i == 2 || i == 5) ? envelopeFactor(gen, true) : 15;
                left += gate * (ampL[i] * facL) / 15;
                right += gate * (ampR[i] * facR) / 15;
            }
            left /= 6 * 15;
            right /= 6 * 15;
        }
        double oL = dcAlpha * (dcOutL + left - dcPrevL);
        double oR = dcAlpha * (dcOutR + right - dcPrevR);
        dcPrevL = left;
        dcPrevR = right;
        dcOutL = oL;
        dcOutR = oR;
        int il = 128 + (int) Math.round(oL * 120);
        int ir = 128 + (int) Math.round(oR * 120);
        out[0] = il < 0 ? 0 : (il > 255 ? 255 : il);
        out[1] = ir < 0 ? 0 : (ir > 255 ? 255 : ir);
    }
}
