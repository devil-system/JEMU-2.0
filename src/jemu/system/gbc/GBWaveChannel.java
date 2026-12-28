/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the GB Wave Channel hardware component for Game Boy/Game Boy Color.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gbc;

public class GBWaveChannel {

    protected byte[] waveRAM = new byte[16];
    protected int sampleIdx = 0;

    protected boolean dacEnabled = false;
    protected boolean enabled = false;
    protected int volumeCode = 0;

    protected int freqLo = 0;
    protected int freqHi = 0;
    protected int frequency = 0;
    protected int timerLoad = 0;
    protected int timer = 0;

    protected int lengthLoad = 0;
    protected int lengthCounter = 0;
    protected boolean lengthEnabled = false;

    protected int outputSample = 0;

    protected int regDac = 0;
    protected int regVol = 0;
    protected int regFreqHi = 0;

    public void reset() {
        dacEnabled = false;
        enabled = false;
        volumeCode = 0;
        freqLo = 0;
        freqHi = 0;
        frequency = 0;
        timer = 0;
        timerLoad = 0;
        lengthLoad = 0;
        lengthCounter = 0;
        lengthEnabled = false;
        sampleIdx = 0;
        outputSample = 0;
    }

    public void writeDACEnable(int v) {
        regDac = v;
        dacEnabled = (v & 0x80) != 0;
        if (!dacEnabled) enabled = false;
    }

    public void writeLength(int v) {
        lengthLoad = v & 0xFF;
        lengthCounter = 256 - lengthLoad;
    }

    public void writeVolume(int v) {
        regVol = v;
        volumeCode = (v >> 5) & 0x03;
    }

    public void writeFreqLo(int v) {
        freqLo = v & 0xFF;
    }

    public void writeFreqHi(int v) {
        regFreqHi = v;
        freqHi = v & 0x07;
        lengthEnabled = (v & 0x40) != 0;
        frequency = freqLo | (freqHi << 8);
        timerLoad = (2048 - frequency) * 2;
        if ((v & 0x80) != 0) trigger();
    }

    protected void trigger() {
        if (!dacEnabled) return;
        enabled = true;
        if (lengthCounter == 0) lengthCounter = 256;
        timer = timerLoad;
        sampleIdx = 0;
    }

    /**
     * Called every T-cycle. Wave channel timer period is (2048 - frequency) * 2 T-cycles. Each time
     * the timer expires, it advances to the next sample (0-31).
     */
    public void clockTimer() {
        if (timer > 0) timer--;
        if (timer == 0) {
            timer = timerLoad;
            if (timer == 0) timer = 4096; // prevent infinite loop
            sampleIdx = (sampleIdx + 1) & 31;
            int byteIdx = sampleIdx >> 1;
            int nibble =
                    (sampleIdx & 1) == 0 ? (waveRAM[byteIdx] >> 4) & 0x0F : waveRAM[byteIdx] & 0x0F;
            outputSample = nibble;
        }
    }

    public void clockLength() {
        if (lengthEnabled && lengthCounter > 0) {
            if (--lengthCounter == 0) enabled = false;
        }
    }

    public int getOutput() {
        if (!enabled || !dacEnabled) return 0;
        switch (volumeCode) {
            case 0:
                return 0;
            case 1:
                return outputSample;
            case 2:
                return outputSample >> 1;
            case 3:
                return outputSample >> 2;
            default:
                return 0;
        }
    }

    public boolean isEnabled() {
        return enabled && dacEnabled;
    }

    public void writeWaveRAM(int idx, int v) {
        waveRAM[idx & 15] = (byte) v;
    }

    public int readWaveRAM(int idx) {
        return waveRAM[idx & 15] & 0xFF;
    }

    public int getDACReg() {
        return regDac;
    }

    public int getVolReg() {
        return regVol;
    }

    public int getFreqHiReg() {
        return regFreqHi;
    }
}
