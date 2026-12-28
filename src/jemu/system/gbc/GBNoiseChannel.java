/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the GB Noise Channel hardware component for Game Boy/Game Boy Color.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gbc;

public class GBNoiseChannel {

    protected static final int[] DIVISORS = {8, 16, 32, 48, 64, 80, 96, 112};

    protected boolean enabled = false;
    protected boolean dacEnabled = false;

    protected int envInitial = 0;
    protected boolean envAdd = false;
    protected int envPeriod = 0;
    protected int envTimer = 0;
    protected int volume = 0;

    protected int lengthLoad = 0;
    protected int lengthCounter = 0;
    protected boolean lengthEnabled = false;

    protected int clockShift = 0;
    protected boolean narrowMode = false;
    protected int divisorCode = 0;

    protected int timer = 0;
    protected int lfsr = 0x7FFF;

    protected int regEnv = 0;
    protected int regPoly = 0;
    protected int regCtrl = 0;

    public void reset() {
        enabled = false;
        dacEnabled = false;
        envInitial = 0;
        envAdd = false;
        envPeriod = 0;
        envTimer = 0;
        volume = 0;
        lengthLoad = 0;
        lengthCounter = 0;
        lengthEnabled = false;
        clockShift = 0;
        narrowMode = false;
        divisorCode = 0;
        timer = 0;
        lfsr = 0x7FFF;
    }

    public void writeLength(int v) {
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

    public void writePolynomial(int v) {
        regPoly = v;
        clockShift = (v >> 4) & 0x0F;
        narrowMode = (v & 0x08) != 0;
        divisorCode = v & 0x07;
    }

    public void writeControl(int v) {
        regCtrl = v;
        lengthEnabled = (v & 0x40) != 0;
        if ((v & 0x80) != 0) trigger();
    }

    protected void trigger() {
        if (!dacEnabled) return;
        enabled = true;
        if (lengthCounter == 0) lengthCounter = 64;
        int divisor = DIVISORS[divisorCode];
        timer = divisor << clockShift;
        lfsr = 0x7FFF;
        volume = envInitial;
        envTimer = envPeriod;
    }

    /** Called every T-cycle. Timer period is DIVISORS[divisorCode] << clockShift T-cycles. */
    public void clockTimer() {
        if (timer > 0) timer--;
        if (timer == 0) {
            int divisor = DIVISORS[divisorCode];
            timer = divisor << clockShift;
            if (timer == 0) timer = 8; // prevent infinite loop

            int xor = (lfsr & 0x01) ^ ((lfsr >> 1) & 0x01);
            lfsr >>= 1;
            lfsr |= xor << 14;
            if (narrowMode) {
                lfsr = (lfsr & ~0x40) | (xor << 6);
            }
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

    public int getOutput() {
        if (!enabled || !dacEnabled) return 0;
        return ((~lfsr) & 0x01) * volume;
    }

    public boolean isEnabled() {
        return enabled && dacEnabled;
    }

    public int getEnvReg() {
        return regEnv;
    }

    public int getPolyReg() {
        return regPoly;
    }

    public int getCtrlReg() {
        return regCtrl;
    }
}
