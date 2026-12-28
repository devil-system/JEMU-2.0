/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      GBA PSG Channel 1: Square wave with sweep + envelope.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gba;

/** GBA PSG Channel 1: Square wave with sweep + envelope. */
public class GBAPSGToneAndSweep {
    private static final int[][] DUTY = {
        {0, 0, 0, 0, 0, 0, 0, 1}, {1, 0, 0, 0, 0, 0, 0, 1},
        {1, 0, 0, 0, 1, 1, 0, 1}, {0, 1, 1, 1, 1, 1, 1, 0}
    };

    private final boolean hasSweep;
    private int duty = 2, dutyPos = 0;
    private int freqLo = 0, freqHi = 0, frequency = 0;
    private int timerLoad = 0, timer = 0;
    private int envInitial = 0;
    private boolean envAdd = false;
    private int envPeriod = 0, envTimer = 0, volume = 0;
    private int lengthLoad = 0, lengthCounter = 0;
    private boolean lengthEnabled = false;
    private int sweepPeriod = 0;
    private boolean sweepNeg = false;
    private int sweepShift = 0;
    private int sweepTimer = 0, sweepFreq = 0;
    private boolean sweepEnabled = false;
    private boolean dacEnabled = false, enabled = false;
    private int sweepReg = 0;

    public GBAPSGToneAndSweep(boolean hasSweep) {
        this.hasSweep = hasSweep;
        reset();
    }

    public void reset() {
        enabled = false;
        dacEnabled = false;
        dutyPos = 0;
        timer = 0;
        freqLo = 0;
        freqHi = 0;
        frequency = 0;
        duty = 2;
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
    }

    public void writeSweep(int v) {
        sweepReg = v;
        sweepPeriod = (v >> 4) & 7;
        sweepNeg = (v & 8) != 0;
        sweepShift = v & 7;
    }

    public void writeLengthDuty(int v) {
        duty = (v >> 6) & 3;
        lengthLoad = v & 0x3F;
        lengthCounter = 64 - lengthLoad;
    }

    public void writeEnvelope(int v) {
        envInitial = (v >> 4) & 0xF;
        envAdd = (v & 8) != 0;
        envPeriod = v & 7;
        dacEnabled = (v & 0xF8) != 0;
        if (!dacEnabled) enabled = false;
    }

    public void writeFreqLo(int v) {
        freqLo = v & 0xFF;
    }

    public void writeFreqHiCtl(int v) {
        freqHi = v & 7;
        lengthEnabled = (v & 0x40) != 0;
        frequency = freqLo | (freqHi << 8);
        timerLoad = (2048 - frequency) * 4;
        if ((v & 0x80) != 0) trigger();
    }

    private void trigger() {
        if (!dacEnabled) return;
        enabled = true;
        if (lengthCounter == 0) lengthCounter = 64;
        timer = timerLoad;
        volume = envInitial;
        envTimer = envPeriod;
        dutyPos = 0;
        if (hasSweep) {
            sweepFreq = frequency;
            sweepTimer = sweepPeriod > 0 ? sweepPeriod : 8;
            sweepEnabled = (sweepPeriod > 0) || (sweepShift > 0);
            if (sweepShift > 0) calcSweep();
        }
    }

    private int calcSweep() {
        int shifted = sweepFreq >> sweepShift;
        int nf = sweepNeg ? sweepFreq - shifted : sweepFreq + shifted;
        if (nf > 2047) enabled = false;
        return nf;
    }

    public void clockTimer() {
        clockTimer(1);
    }

    public void clockTimer(int cycles) {
        if (timerLoad <= 0) return;
        timer -= cycles;
        while (timer <= 0) {
            timer += timerLoad;
            dutyPos = (dutyPos + 1) & 7;
        }
    }

    public void clockLength() {
        if (lengthEnabled && lengthCounter > 0 && --lengthCounter == 0) enabled = false;
    }

    public void clockEnvelope() {
        if (envPeriod == 0) return;
        if (--envTimer <= 0) {
            envTimer = envPeriod;
            if (envAdd && volume < 15) volume++;
            else if (!envAdd && volume > 0) volume--;
        }
    }

    public void clockSweep() {
        if (!hasSweep) return;
        if (--sweepTimer <= 0) {
            sweepTimer = sweepPeriod > 0 ? sweepPeriod : 8;
            if (sweepEnabled && sweepPeriod > 0) {
                int nf = calcSweep();
                if (nf <= 2047 && sweepShift > 0) {
                    sweepFreq = nf;
                    frequency = nf;
                    freqLo = nf & 0xFF;
                    freqHi = (nf >> 8) & 7;
                    timerLoad = (2048 - frequency) * 4;
                    calcSweep();
                }
            }
        }
    }

    public int getOutput() {
        if (!enabled || !dacEnabled) return 0;
        return DUTY[duty][dutyPos] * volume;
    }

    public boolean isEnabled() {
        return enabled && dacEnabled;
    }
}
