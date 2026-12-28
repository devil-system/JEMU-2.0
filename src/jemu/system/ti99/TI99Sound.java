/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TI-99/4A TMS9919 sound generator.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ti99;

import jemu.core.device.sound.SoundDevice;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.sound.SoundUtil;

/**
 * TI-99/4A TMS9919 sound generator.
 *
 * <p>This is a cycle-driven Java port of the SN76489 model used by Old-Js99er. The TI version is
 * not interchangeable with the SMS PSG: in particular it uses the TI 15-bit periodic-noise tap and
 * the TI logarithmic output table.
 */
public class TI99Sound extends SoundDevice {
    private static final int CPU_CLOCK = 3_000_000;
    private static final int CHIP_CLOCK = 3_579_545;
    private static final int SAMPLE_RATE = 44_100;
    private static final int SCALE = 8;
    private static final int NO_ANTIALIAS = Integer.MIN_VALUE;
    private static final int PERIODIC_NOISE_CYCLE = 15;
    private static final int FEEDBACK_PATTERN = 0x9;

    /* Old-Js99er/TMS9919 PSG_VOLUME table. Index 0 is loudest. */
    private static final int[] PSG_VOLUME = {
        25, 20, 16, 13, 10, 8, 6, 5,
        4, 3, 3, 2, 2, 1, 1, 0
    };

    /* TMS9919 register order: tone0, volume0, tone1, volume1,
    tone2, volume2, noise, volume3. */
    private final int[] reg = new int[8];
    private final int[] freqCounter = new int[4];
    private final int[] freqPolarity = new int[4];
    private final int[] freqPos = new int[3];
    private int noiseFreq;
    private int noiseShiftReg;
    private int regLatch;
    private int clockFrac;
    private int chipClock = CHIP_CLOCK;
    private long sampleAccumulator;
    private long writes;
    private TI99Speech speech;
    private boolean muted;

    public TI99Sound() {
        super("TMS9919 Sound");
        player = SoundUtil.getSoundPlayer(false);
        if (player != null) player.setFormat(SoundUtil.UPCM8);
        reset();
    }

    public void setSpeech(TI99Speech value) {
        speech = value;
    }

    public void setMuted(boolean value) {
        muted = value;
    }

    @Override
    public void reset() {
        initialisePsg(chipClock);
        sampleAccumulator = 0;
        writes = 0;
        if (player != null) player.resync();
    }

    /**
     * Match the F18A's GROM-clock controlled PSG clock divider. Old-Js99er treats D6 as the
     * un-divided 3.579545 MHz clock and all other values as a divider relative to 112.
     */
    public void setGROMClock(int gromClock) {
        gromClock &= 0xff;
        chipClock =
                gromClock == 0xd6
                        ? CHIP_CLOCK
                        : (int) Math.round(CHIP_CLOCK * 112.0 / Math.max(1, gromClock));
        initialisePsg(chipClock);
        clockFrac = 0;
    }

    private void initialisePsg(int clockSpeed) {
        for (int i = 0; i < reg.length; i++) reg[i] = 0;
        for (int i = 0; i < 4; i++) {
            reg[i << 1] = 1;
            reg[(i << 1) + 1] = 0x0f;
            freqCounter[i] = 0;
            freqPolarity[i] = 1;
            if (i < 3) freqPos[i] = NO_ANTIALIAS;
        }
        regLatch = 0;
        clockFrac = 0;
        noiseFreq = 0x10;
        noiseShiftReg = 0x8000;
    }

    /** Advance the PSG using TI CPU cycles and emit 44.1 kHz samples. */
    public void cycle(int cycles) {
        if (cycles <= 0) return;
        sampleAccumulator += (long) SAMPLE_RATE * cycles;
        while (sampleAccumulator >= CPU_CLOCK) {
            sampleAccumulator -= CPU_CLOCK;
            writeAudio();
        }
    }

    @Override
    public void cycle() {
        cycle(1);
    }

    /** Write one TMS9919 latch/data byte. */
    public void write(int value) {
        value &= 0xff;
        writes++;
        if ((value & 0x80) != 0) {
            regLatch = (value >>> 4) & 7;
            reg[regLatch] = (reg[regLatch] & 0x3f0) | (value & 0x0f);
        } else if (regLatch == 0 || regLatch == 2 || regLatch == 4) {
            reg[regLatch] = (reg[regLatch] & 0x0f) | ((value & 0x3f) << 4);
        } else {
            reg[regLatch] = value & 0x0f;
        }

        switch (regLatch) {
            case 0:
            case 2:
            case 4:
                if (reg[regLatch] == 0) reg[regLatch] = 1;
                break;
            case 6:
                noiseFreq = 0x10 << (reg[6] & 3);
                noiseShiftReg = 0x8000;
                break;
            default:
                break;
        }
    }

    /** Generate one signed sample using the Old-Js99er PSG algorithm. */
    private int generateSample() {
        int sample = 0;
        int clock = (int) (((long) chipClock << SCALE) / 16 / SAMPLE_RATE);

        for (int i = 0; i < 3; i++) {
            int amplitude = PSG_VOLUME[reg[(i << 1) + 1] & 0x0f];
            if (freqPos[i] != NO_ANTIALIAS) {
                sample += (amplitude * freqPos[i]) >> SCALE;
            } else {
                sample += amplitude * freqPolarity[i];
            }
        }

        int noiseAmplitude = PSG_VOLUME[reg[7] & 0x0f];
        sample += (noiseAmplitude * (noiseShiftReg & 1)) << 1;

        clockFrac += clock;
        int clockCycles = clockFrac >> SCALE;
        int clockCyclesScaled = clockCycles << SCALE;
        clockFrac -= clockCyclesScaled;

        freqCounter[0] -= clockCycles;
        freqCounter[1] -= clockCycles;
        freqCounter[2] -= clockCycles;
        if (noiseFreq == 0x80) freqCounter[3] = freqCounter[2];
        else freqCounter[3] -= clockCycles;

        for (int i = 0; i < 3; i++) {
            int counter = freqCounter[i];
            if (counter <= 0) {
                int tone = Math.max(1, reg[i << 1]);
                if (tone > 6) {
                    long numerator =
                            ((long) clockCyclesScaled - clockFrac + (2L << SCALE) * counter)
                                    << SCALE;
                    long denominator = Math.max(1, (long) clockCyclesScaled + clockFrac);
                    freqPos[i] = (int) Math.floorDiv(numerator * freqPolarity[i], denominator);
                    freqPolarity[i] = -freqPolarity[i];
                } else {
                    freqPolarity[i] = 1;
                    freqPos[i] = NO_ANTIALIAS;
                }
                freqCounter[i] += tone * (clockCycles / tone + 1);
            } else {
                freqPos[i] = NO_ANTIALIAS;
            }
        }

        if (freqCounter[3] <= 0) {
            freqPolarity[3] = -freqPolarity[3];
            if (noiseFreq != 0x80) {
                freqCounter[3] += noiseFreq * (clockCycles / noiseFreq + 1);
            }
            if (freqPolarity[3] == 1) {
                if ((reg[6] & 0x04) != 0) {
                    int feedback =
                            ((noiseShiftReg & FEEDBACK_PATTERN) != 0
                                            && ((noiseShiftReg & FEEDBACK_PATTERN)
                                                            ^ FEEDBACK_PATTERN)
                                                    != 0)
                                    ? 1
                                    : 0;
                    noiseShiftReg = (noiseShiftReg >>> 1) | (feedback << 15);
                } else {
                    int feedback = noiseShiftReg & 1;
                    noiseShiftReg =
                            (noiseShiftReg >>> 1) | (feedback << (PERIODIC_NOISE_CYCLE - 1));
                }
            }
        }
        return Math.max(-128, Math.min(127, sample));
    }

    private void writeAudio() {
        if (player == null) return;
        int sample = generateSample();
        if (speech != null) sample += speech.getOutput() / 256;
        int output = muted ? 128 : Math.max(0, Math.min(255, 128 + sample));
        player.writeMono(output);
    }

    public int getTone(int channel) {
        return reg[(channel % 3) << 1];
    }
    /** Returns the raw, inverted TMS9919 volume latch (0=loudest, 15=off). */
    public int getVolume(int channel) {
        return reg[(channel & 3) << 1 | 1];
    }

    public int getNoise() {
        return reg[6] & 7;
    }

    public long getWrites() {
        return writes;
    }

    public SoundPlayer getSoundPlayer() {
        return player;
    }

    public void dispose() {
        if (player != null) {
            player.stop();
            player.dispose();
        }
    }
}
