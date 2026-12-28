/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      GBA PSG Channel 2: Square wave (no sweep).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gba;

/** GBA PSG Channel 2: Square wave (no sweep). */
public class GBAPSGTone {
    private static final int[][] DUTY = {
        {0, 0, 0, 0, 0, 0, 0, 1},
        {1, 0, 0, 0, 0, 0, 0, 1},
        {1, 0, 0, 0, 1, 1, 0, 1},
        {0, 1, 1, 1, 1, 1, 1, 0}
    };
    private int duty = 2, dutyPos = 0;
    private int freqLo = 0, freqHi = 0, frequency = 0, timerLoad = 0, timer = 0;
    private int envInitial = 0;
    private boolean envAdd = false;
    private int envPeriod = 0, envTimer = 0, volume = 0;
    private int lengthLoad = 0, lengthCounter = 0;
    private boolean lengthEnabled = false;
    private boolean dacEnabled = false, enabled = false;

    public void reset() {
        enabled = false;
        dacEnabled = false;
        dutyPos = 0;
        timer = 0;
        volume = 0;
        lengthCounter = 0;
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
        if ((v & 0x80) != 0) {
            if (!dacEnabled) return;
            enabled = true;
            if (lengthCounter == 0) lengthCounter = 64;
            timer = timerLoad;
            volume = envInitial;
            envTimer = envPeriod;
            dutyPos = 0;
        }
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

    public int getOutput() {
        if (!enabled || !dacEnabled) return 0;
        return DUTY[duty][dutyPos] * volume;
    }

    public boolean isEnabled() {
        return enabled && dacEnabled;
    }
}
