/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Generates emulated sound for Commodore 16.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// =============================================================================
// FILE: jemu/system/c16/TEDSound.java
// =============================================================================
package jemu.system.c16;

/**
 * TED Sound Generator.
 *
 * <p>Two voices: Voice 0: Square wave, 10-bit frequency Voice 1: Square wave or noise, 10-bit
 * frequency
 *
 * <p>Plus: 4-bit volume, digital/DA mode.
 *
 * <p>Based on VICE ted-sound.c and SDL-YAPE.
 */
public class TEDSound {

    // Register data
    protected int voice0FreqLo = 0;
    protected int voice1FreqLo = 0;
    protected int voice1FreqHi = 0;
    protected int voice0FreqHi = 0;
    protected int controlReg = 0;

    // Oscillator state
    protected int voice0Reload = 0;
    protected int voice1Reload = 0;
    protected int voice0Accu = 0;
    protected int voice1Accu = 0;
    protected int voice0Sign = 0;
    protected int voice1Sign = 0;

    protected boolean voice0Enabled = false;
    protected boolean voice1Enabled = false;
    protected boolean noiseEnabled = false;
    protected boolean digitalMode = false;
    protected int volume = 0;

    // Noise LFSR
    protected int noiseSR = 0xff;

    // Sample generation
    protected static final int PRECISION = 12;
    protected static final int OSC_RELOAD = 0x400 << PRECISION;

    protected int sampleRate = 44100;
    protected int clockRate = 886724;
    protected int samplePosInt = 0;
    protected int samplePosRem = 0;
    protected int sampleLenInt;
    protected int sampleLenRem;
    protected int oscStep;

    // Cached output values
    protected int voice0Cached = 0;
    protected int voice1Cached = 0;
    protected int digitalCached = 0;

    // Volume table (from YAPE)
    protected static final int[] VOL_TABLE = {
        0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000,
        0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000,
        0x0000, 0x024a, 0x064a, 0x0a4a, 0x0e4a, 0x124a, 0x164a, 0x1a4a,
        0x1e4a, 0x1e4a, 0x1e4a, 0x1e4a, 0x1e4a, 0x1e4a, 0x1e4a, 0x1e4a,
        0x0000, 0x024a, 0x064a, 0x0a4a, 0x0e4a, 0x124a, 0x164a, 0x1a4a,
        0x1e4a, 0x1e4a, 0x1e4a, 0x1e4a, 0x1e4a, 0x1e4a, 0x1e4a, 0x1e4a,
        0x0000, 0x0494, 0x0cd4, 0x1596, 0x1f30, 0x29a2, 0x34ec, 0x410e,
        0x4e08, 0x4e08, 0x4e08, 0x4e08, 0x4e08, 0x4e08, 0x4e08, 0x4e08
    };

    public TEDSound() {
        sampleLenInt = clockRate / sampleRate;
        sampleLenRem = clockRate % sampleRate;
        oscStep = (int) (((clockRate / 8.0) * (1 << PRECISION)) / sampleRate + 0.5);
    }

    public void reset() {
        voice0FreqLo = voice0FreqHi = 0;
        voice1FreqLo = voice1FreqHi = 0;
        controlReg = 0;
        voice0Accu = voice1Accu = 0;
        voice0Sign = voice1Sign = 0;
        voice0Reload = voice1Reload = 0;
        voice0Enabled = voice1Enabled = false;
        noiseEnabled = digitalMode = false;
        volume = 0;
        noiseSR = 0xff;
        samplePosInt = samplePosRem = 0;
        voice0Cached = voice1Cached = digitalCached = 0;
    }

    public void writeRegister(int addr, int value) {
        value &= 0xff;
        int freq;

        switch (addr) {
            case 0x0e:
                voice0FreqLo = value;
                freq = voice0FreqLo | (voice0FreqHi << 8);
                if (freq == 0x3fe) {
                    voice0Sign = 0x10;
                    voice0Cached = volume | (voice0Enabled ? 0x10 : 0);
                }
                voice0Reload = ((freq + 1) & 0x3ff) << PRECISION;
                break;

            case 0x0f:
                voice1FreqLo = value;
                freq = voice1FreqLo | (voice1FreqHi << 8);
                if (freq == 0x3fe) {
                    voice1Sign = 0x20;
                    updateVoice1Cached();
                }
                voice1Reload = ((freq + 1) & 0x3ff) << PRECISION;
                break;

            case 0x10:
                voice1FreqHi = value & 0x03;
                freq = voice1FreqLo | (voice1FreqHi << 8);
                if (freq == 0x3fe) {
                    voice1Sign = 0x20;
                    updateVoice1Cached();
                }
                voice1Reload = ((freq + 1) & 0x3ff) << PRECISION;
                break;

            case 0x11:
                controlReg = value;
                volume = value & 0x0f;
                voice0Enabled = (value & 0x10) != 0;
                voice1Enabled = (value & 0x20) != 0;
                noiseEnabled = (value & 0x60) == 0x40;
                digitalMode = (value & 0x80) != 0;

                if (digitalMode) {
                    voice0Sign = 0x10;
                    voice0Accu = voice0Reload;
                    voice1Sign = 0x20;
                    voice1Accu = voice1Reload;
                    noiseSR = 0xff;
                    digitalCached = VOL_TABLE[Math.min(value & 0x3f, VOL_TABLE.length - 1)];
                }

                voice0Cached = volume | ((voice0Sign != 0 && voice0Enabled) ? 0x10 : 0);
                updateVoice1Cached();
                break;

            case 0x12:
                voice0FreqHi = value & 0x03;
                freq = voice0FreqLo | (voice0FreqHi << 8);
                if (freq == 0x3fe) {
                    voice0Sign = 0x10;
                    voice0Cached = volume | (voice0Enabled ? 0x10 : 0);
                }
                voice0Reload = ((freq + 1) & 0x3ff) << PRECISION;
                break;
        }
    }

    protected void updateVoice1Cached() {
        voice1Cached =
                volume
                        | ((voice1Sign != 0 && voice1Enabled) ? 0x20 : 0)
                        | (((noiseSR & 1) != 0 && noiseEnabled) ? 0x20 : 0);
    }

    public int readRegister(int addr) {
        switch (addr) {
            case 0x0e:
                return voice0FreqLo;
            case 0x0f:
                return voice1FreqLo;
            case 0x10:
                return voice1FreqHi | 0xc0;
            case 0x11:
                return controlReg;
            case 0x12:
                return voice0FreqHi;
        }
        return 0;
    }

    protected void clockNoise() {
        noiseSR =
                ((noiseSR << 1)
                                | (((noiseSR >> 7)
                                                ^ (noiseSR >> 5)
                                                ^ (noiseSR >> 4)
                                                ^ (noiseSR >> 1))
                                        & 1))
                        & 0xff;
    }

    /** Generate one audio sample. Returns 16-bit signed value. */
    public int generateSample() {
        if (digitalMode) {
            return digitalCached;
        }

        samplePosRem += sampleLenRem;
        if (samplePosRem >= sampleRate) {
            samplePosRem -= sampleRate;
            samplePosInt++;
        }
        samplePosInt += sampleLenInt;

        if (samplePosInt >= 8) {
            // Voice 0
            if ((voice0Reload & (0x3ff << PRECISION)) != (0x3ff << PRECISION)) {
                voice0Accu += oscStep;
                if (voice0Accu >= OSC_RELOAD) {
                    voice0Sign ^= 0x10;
                    voice0Cached = volume | ((voice0Sign != 0 && voice0Enabled) ? 0x10 : 0);
                    voice0Accu = voice0Reload + (voice0Accu - OSC_RELOAD);
                }
            }

            // Voice 1
            if ((voice1Reload & (0x3ff << PRECISION)) != (0x3ff << PRECISION)) {
                voice1Accu += oscStep;
                if (voice1Accu >= OSC_RELOAD) {
                    voice1Sign ^= 0x20;
                    updateVoice1Cached();
                    clockNoise();
                    voice1Accu = voice1Reload + (voice1Accu - OSC_RELOAD);
                }
            }
        }
        samplePosInt &= 7;

        int idx = voice0Cached | voice1Cached;
        if (idx >= VOL_TABLE.length) idx = VOL_TABLE.length - 1;
        return VOL_TABLE[idx];
    }
}
