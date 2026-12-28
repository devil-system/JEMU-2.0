/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the GB Square Channel hardware component for Game Boy/Game Boy Color.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gbc;

public class GBSquareChannel {

    protected static final int[][] DUTY_TABLE = {
        {0, 0, 0, 0, 0, 0, 0, 1}, // 12.5%
        {1, 0, 0, 0, 0, 0, 0, 1}, // 25%
        {1, 0, 0, 0, 0, 1, 1, 1}, // 50%
        {0, 1, 1, 1, 1, 1, 1, 0}, // 75%
    };

    protected final boolean hasSweep;

    protected int freqLo = 0;
    protected int freqHi = 0;
    protected int frequency = 0;
    protected int timerLoad = 0;
    protected int timer = 0;
    protected int duty = 2;
    protected int dutyPos = 0;

    protected int envInitial = 0;
    protected boolean envAdd = false;
    protected int envPeriod = 0;
    protected int envTimer = 0;
    protected int volume = 0;

    protected int lengthLoad = 0;
    protected int lengthCounter = 0;
    protected boolean lengthEnabled = false;

    protected int sweepPeriod = 0;
    protected boolean sweepNeg = false;
    protected int sweepShift = 0;
    protected int sweepTimer = 0;
    protected int sweepFreq = 0;
    protected boolean sweepEnabled = false;
    protected boolean sweepNegUsed = false;

    protected boolean dacEnabled = false;
    protected boolean enabled = false;

    protected int regSweep = 0;
    protected int regLength = 0;
    protected int regEnv = 0;
    protected int regFreqHi = 0;

    public GBSquareChannel(boolean hasSweep) {
        this.hasSweep = hasSweep;
    }

    public void reset() {
        freqLo = 0;
        freqHi = 0;
        frequency = 0;
        timerLoad = 0;
        timer = 0;
        duty = 2;
        dutyPos = 0;
        envInitial = 0;
        envAdd = false;
        envPeriod = 0;
        envTimer = 0;
        volume = 0;
        lengthLoad = 0;
        lengthCounter = 0;
        lengthEnabled = false;
        sweepPeriod = 0;
        sweepNeg = false;
        sweepShift = 0;
        sweepTimer = 0;
        sweepFreq = 0;
        sweepEnabled = false;
        sweepNegUsed = false;
        dacEnabled = false;
        enabled = false;
    }

    public void writeSweep(int v) {
        regSweep = v;
        sweepPeriod = (v >> 4) & 0x07;
        boolean wasNeg = sweepNeg;
        sweepNeg = (v & 0x08) != 0;
        sweepShift = v & 0x07;
        // If negate mode was used and is now cleared, disable the channel
        if (sweepNegUsed && !sweepNeg) {
            enabled = false;
        }
    }

    public void writeLength(int v) {
        regLength = v;
        duty = (v >> 6) & 0x03;
        lengthLoad = v & 0x3F;
        lengthCounter = 64 - lengthLoad;
    }

    public void writeEnvelope(int v) {
        regEnv = v;
        envInitial = (v >> 4) & 0x0F;
        envAdd = (v & 0x08) != 0;
        envPeriod = v & 0x07;
        dacEnabled = (v & 0xF8) != 0;
        if (!dacEnabled) enabled = false;
    }

    public void writeFreqLo(int v) {
        freqLo = v & 0xFF;
    }

    public void writeFreqHi(int v) {
        regFreqHi = v;
        freqHi = v & 0x07;
        lengthEnabled = (v & 0x40) != 0;
        frequency = freqLo | (freqHi << 8);
        timerLoad = (2048 - frequency) * 4;
        if ((v & 0x80) != 0) trigger();
    }

    protected void trigger() {
        if (!dacEnabled) return;
        enabled = true;
        if (lengthCounter == 0) lengthCounter = 64;
        timer = timerLoad;
        volume = envInitial;
        envTimer = envPeriod;
        dutyPos = 0;

        if (hasSweep) {
            sweepFreq = frequency;
            sweepTimer = (sweepPeriod > 0) ? sweepPeriod : 8;
            sweepEnabled = (sweepPeriod > 0) || (sweepShift > 0);
            sweepNegUsed = false;
            if (sweepShift > 0) calculateSweep();
        }
    }

    /**
     * Called every T-cycle. Timer counts down by 1 each T-cycle. Period is (2048 - frequency) * 4
     * T-cycles.
     */
    public void clockTimer() {
        if (timer > 0) timer--;
        if (timer == 0) {
            timer = timerLoad;
            if (timer == 0) timer = 8192; // prevent infinite loop for freq=2048
            dutyPos = (dutyPos + 1) & 7;
        }
    }

    public void clockLength() {
        if (lengthEnabled && lengthCounter > 0) {
            if (--lengthCounter == 0) enabled = false;
        }
    }

    public void clockEnvelope() {
        if (envPeriod == 0) return;
        if (envTimer > 0) envTimer--;
        if (envTimer == 0) {
            envTimer = envPeriod;
            if (envAdd && volume < 15) volume++;
            else if (!envAdd && volume > 0) volume--;
        }
    }

    public void clockSweep() {
        if (!hasSweep) return;
        if (sweepTimer > 0) sweepTimer--;
        if (sweepTimer == 0) {
            sweepTimer = (sweepPeriod > 0) ? sweepPeriod : 8;
            if (sweepEnabled && sweepPeriod > 0) {
                int newFreq = calculateSweep();
                if (newFreq <= 2047 && sweepShift > 0) {
                    sweepFreq = newFreq;
                    frequency = newFreq;
                    freqLo = newFreq & 0xFF;
                    freqHi = (newFreq >> 8) & 0x07;
                    timerLoad = (2048 - frequency) * 4;
                    calculateSweep(); // overflow check
                }
            }
        }
    }

    protected int calculateSweep() {
        int shifted = sweepFreq >> sweepShift;
        int newFreq;
        if (sweepNeg) {
            newFreq = sweepFreq - shifted;
            sweepNegUsed = true;
        } else {
            newFreq = sweepFreq + shifted;
        }
        if (newFreq > 2047) enabled = false;
        return newFreq;
    }

    public int getOutput() {
        if (!enabled || !dacEnabled) return 0;
        return DUTY_TABLE[duty][dutyPos] * volume;
    }

    public boolean isEnabled() {
        return enabled && dacEnabled;
    }

    public int getSweepReg() {
        return regSweep;
    }

    public int getLengthReg() {
        return regLength;
    }

    public int getEnvReg() {
        return regEnv;
    }

    public int getFreqHiReg() {
        return regFreqHi;
    }
}
