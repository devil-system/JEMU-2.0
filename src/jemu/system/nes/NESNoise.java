/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the NES Noise hardware component for Nintendo Entertainment System.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes;

/** NES APU Noise Channel */
public class NESNoise {

    protected static final int[] LENGTH_TABLE = {
        10, 254, 20, 2, 40, 4, 80, 6, 160, 8, 60, 10, 14, 12, 26, 14,
        12, 16, 24, 18, 48, 20, 96, 22, 192, 24, 72, 26, 16, 28, 32, 30
    };

    protected static final int[] NOISE_TABLE = {
        4, 8, 16, 32, 64, 96, 128, 160, 202, 254, 380, 508, 762, 1016, 2034, 4068
    };

    protected boolean enabled = false;

    // Timer
    protected int timerPeriod = 0;
    protected int timerValue = 0;

    // Shift register
    protected int shiftRegister = 1;
    protected boolean mode = false;

    // Length counter
    protected int lengthCounter = 0;
    protected boolean lengthHalt = false;

    // Envelope
    protected boolean envelopeLoop = false;
    protected boolean envelopeConstant = false;
    protected int envelopeVolume = 0;
    protected int envelopeDecay = 0;
    protected int envelopeDivider = 0;
    protected boolean envelopeStart = false;

    public void reset() {
        enabled = false;
        timerPeriod = 0;
        timerValue = 0;
        shiftRegister = 1;
        mode = false;
        lengthCounter = 0;
        lengthHalt = false;
        envelopeLoop = false;
        envelopeConstant = false;
        envelopeVolume = 0;
        envelopeDecay = 15;
        envelopeDivider = 0;
        envelopeStart = false;
    }

    public void writeRegister(int reg, int value) {
        switch (reg) {
            case 0: // $400C
                lengthHalt = (value & 0x20) != 0;
                envelopeLoop = lengthHalt;
                envelopeConstant = (value & 0x10) != 0;
                envelopeVolume = value & 0x0F;
                break;

            case 2: // $400E
                mode = (value & 0x80) != 0;
                timerPeriod = NOISE_TABLE[value & 0x0F];
                break;

            case 3: // $400F
                if (enabled) {
                    lengthCounter = LENGTH_TABLE[(value >> 3) & 0x1F];
                }
                envelopeStart = true;
                break;
        }
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) {
            lengthCounter = 0;
        }
    }

    public void clockTimer() {
        if (timerValue == 0) {
            timerValue = timerPeriod;

            // Clock shift register
            int feedback;
            if (mode) {
                feedback = ((shiftRegister & 0x01) ^ ((shiftRegister >> 6) & 0x01));
            } else {
                feedback = ((shiftRegister & 0x01) ^ ((shiftRegister >> 1) & 0x01));
            }
            shiftRegister = (shiftRegister >> 1) | (feedback << 14);
        } else {
            timerValue--;
        }
    }

    public void clockEnvelope() {
        if (envelopeStart) {
            envelopeStart = false;
            envelopeDecay = 15;
            envelopeDivider = envelopeVolume;
        } else {
            if (envelopeDivider == 0) {
                envelopeDivider = envelopeVolume;
                if (envelopeDecay > 0) {
                    envelopeDecay--;
                } else if (envelopeLoop) {
                    envelopeDecay = 15;
                }
            } else {
                envelopeDivider--;
            }
        }
    }

    public void clockLengthCounter() {
        if (!lengthHalt && lengthCounter > 0) {
            lengthCounter--;
        }
    }

    public int output() {
        if (!enabled) return 0;
        if (lengthCounter == 0) return 0;
        if ((shiftRegister & 0x01) != 0) return 0;

        return envelopeConstant ? envelopeVolume : envelopeDecay;
    }

    public int getLengthCounter() {
        return lengthCounter;
    }
}
