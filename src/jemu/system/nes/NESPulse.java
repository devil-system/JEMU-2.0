/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the NES Pulse hardware component for Nintendo Entertainment System.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes;

/** NES APU Pulse Channel */
public class NESPulse {

    // Length counter lookup
    protected static final int[] LENGTH_TABLE = {
        10, 254, 20, 2, 40, 4, 80, 6, 160, 8, 60, 10, 14, 12, 26, 14,
        12, 16, 24, 18, 48, 20, 96, 22, 192, 24, 72, 26, 16, 28, 32, 30
    };

    // Duty sequences
    protected static final int[][] DUTY_TABLE = {
        {0, 1, 0, 0, 0, 0, 0, 0},
        {0, 1, 1, 0, 0, 0, 0, 0},
        {0, 1, 1, 1, 1, 0, 0, 0},
        {1, 0, 0, 1, 1, 1, 1, 1}
    };

    // Configuration
    protected boolean isPulse1;
    protected boolean enabled = false;

    // Duty
    protected int duty = 0;
    protected int dutyPosition = 0;

    // Timer
    protected int timerPeriod = 0;
    protected int timerValue = 0;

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

    // Sweep
    protected boolean sweepEnabled = false;
    protected int sweepPeriod = 0;
    protected boolean sweepNegate = false;
    protected int sweepShift = 0;
    protected int sweepDivider = 0;
    protected boolean sweepReload = false;

    public NESPulse(boolean isPulse1) {
        this.isPulse1 = isPulse1;
    }

    public void reset() {
        enabled = false;
        duty = 0;
        dutyPosition = 0;
        timerPeriod = 0;
        timerValue = 0;
        lengthCounter = 0;
        lengthHalt = false;
        envelopeLoop = false;
        envelopeConstant = false;
        envelopeVolume = 0;
        envelopeDecay = 15;
        envelopeDivider = 0;
        envelopeStart = false;
        sweepEnabled = false;
        sweepPeriod = 0;
        sweepNegate = false;
        sweepShift = 0;
        sweepDivider = 0;
        sweepReload = false;
    }

    public void writeRegister(int reg, int value) {
        switch (reg) {
            case 0: // $4000/$4004
                duty = (value >> 6) & 0x03;
                lengthHalt = (value & 0x20) != 0;
                envelopeLoop = lengthHalt;
                envelopeConstant = (value & 0x10) != 0;
                envelopeVolume = value & 0x0F;
                break;

            case 1: // $4001/$4005
                sweepEnabled = (value & 0x80) != 0;
                sweepPeriod = (value >> 4) & 0x07;
                sweepNegate = (value & 0x08) != 0;
                sweepShift = value & 0x07;
                sweepReload = true;
                break;

            case 2: // $4002/$4006
                timerPeriod = (timerPeriod & 0x700) | value;
                break;

            case 3: // $4003/$4007
                timerPeriod = (timerPeriod & 0x0FF) | ((value & 0x07) << 8);
                if (enabled) {
                    lengthCounter = LENGTH_TABLE[(value >> 3) & 0x1F];
                }
                dutyPosition = 0;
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
            dutyPosition = (dutyPosition + 1) & 0x07;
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

    public void clockSweep() {
        // Calculate target period
        int changeAmount = timerPeriod >> sweepShift;
        int targetPeriod;
        if (sweepNegate) {
            targetPeriod = timerPeriod - changeAmount;
            if (isPulse1) {
                targetPeriod--; // Pulse 1 uses one's complement
            }
        } else {
            targetPeriod = timerPeriod + changeAmount;
        }

        // Check muting
        boolean muting = timerPeriod < 8 || targetPeriod > 0x7FF;

        // Clock divider
        if (sweepDivider == 0 && sweepEnabled && !muting && sweepShift > 0) {
            timerPeriod = targetPeriod;
        }

        if (sweepDivider == 0 || sweepReload) {
            sweepDivider = sweepPeriod;
            sweepReload = false;
        } else {
            sweepDivider--;
        }
    }

    public int output() {
        if (!enabled) return 0;
        if (lengthCounter == 0) return 0;
        if (timerPeriod < 8) return 0;
        if (DUTY_TABLE[duty][dutyPosition] == 0) return 0;

        // Check sweep muting
        int changeAmount = timerPeriod >> sweepShift;
        int targetPeriod =
                sweepNegate
                        ? timerPeriod - changeAmount - (isPulse1 ? 1 : 0)
                        : timerPeriod + changeAmount;
        if (targetPeriod > 0x7FF) return 0;

        return envelopeConstant ? envelopeVolume : envelopeDecay;
    }

    public int getLengthCounter() {
        return lengthCounter;
    }
}
