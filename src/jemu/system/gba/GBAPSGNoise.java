/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      GBA PSG Channel 4: Noise (LFSR).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gba;

/** GBA PSG Channel 4: Noise (LFSR). */
public class GBAPSGNoise {
    private static final int[] DIVISORS = {8, 16, 32, 48, 64, 80, 96, 112};
    private boolean enabled = false, dacEnabled = false;
    private int envInitial = 0;
    private boolean envAdd = false;
    private int envPeriod = 0, envTimer = 0, volume = 0;
    private int lengthLoad = 0, lengthCounter = 0;
    private boolean lengthEnabled = false;
    private int clockShift = 0;
    private boolean narrowMode = false;
    private int divisorCode = 0;
    private int timer = 0;
    private int lfsr = 0x7FFF;

    public void reset() {
        enabled = false;
        dacEnabled = false;
        lfsr = 0x7FFF;
        timer = 0;
        volume = 0;
    }

    public void writeLength(int v) {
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

    public void writePolynomial(int v) {
        clockShift = (v >> 4) & 0xF;
        narrowMode = (v & 8) != 0;
        divisorCode = v & 7;
    }

    public void writeControl(int v) {
        lengthEnabled = (v & 0x40) != 0;
        if ((v & 0x80) != 0) {
            if (!dacEnabled) return;
            enabled = true;
            if (lengthCounter == 0) lengthCounter = 64;
            lfsr = narrowMode ? 0x40 : 0x4000;
            volume = envInitial;
            envTimer = envPeriod;
            int divisor = DIVISORS[divisorCode];
            timer = divisor << clockShift;
        }
    }

    public void clockTimer() {
        clockTimer(1);
    }

    public void clockTimer(int cycles) {
        timer -= cycles;
        while (timer <= 0) {
            int div = DIVISORS[divisorCode];
            timer += div << clockShift;
            int feedback = (lfsr ^ (lfsr >> 1)) & 1;
            lfsr >>= 1;
            lfsr |= feedback << 14;
            if (narrowMode) {
                lfsr = (lfsr & ~0x40) | (feedback << 6);
            }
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
        return ((~lfsr) & 1) * volume;
    }

    public boolean isEnabled() {
        return enabled && dacEnabled;
    }
}
