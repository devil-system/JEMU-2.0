/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      GBA PSG Channel 3: Wave output (2 banks Ã— 16 bytes).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gba;

/** GBA PSG Channel 3: Wave output (2 banks Ã— 16 bytes). */
public class GBAPSGWave {
    private byte[][] waveRAM = new byte[2][16];
    private int bankSelect = 0, bankMode = 0;
    private boolean dacEnabled = false, enabled = false;
    private int volumeCode = 0;
    private int freqLo = 0, freqHi = 0, frequency = 0, timerLoad = 0, timer = 0;
    private int lengthLoad = 0, lengthCounter = 0;
    private boolean lengthEnabled = false;
    private int sampleIdx = 0, outputSample = 0;
    private boolean forceVolume = false;

    private static final int[] VOL_LUT = {0, 4, 2, 1};

    public void reset() {
        enabled = false;
        dacEnabled = false;
        sampleIdx = 0;
        outputSample = 0;
        timer = 0;
    }

    public void writeDACEnable(int v) {
        dacEnabled = (v & 0x80) != 0;
        bankMode = (v >> 5) & 1;
        bankSelect = (v >> 6) & 1;
        if (!dacEnabled) enabled = false;
    }

    public void writeLength(int v) {
        lengthLoad = v & 0xFF;
        lengthCounter = 256 - lengthLoad;
    }

    public void writeVolume(int v) {
        forceVolume = (v & 0x80) != 0;
        volumeCode = (v >> 5) & 3;
    }

    public void writeFreqLo(int v) {
        freqLo = v & 0xFF;
    }

    public void writeFreqHiCtl(int v) {
        freqHi = v & 7;
        lengthEnabled = (v & 0x40) != 0;
        frequency = freqLo | (freqHi << 8);
        timerLoad = (2048 - frequency) * 2;
        if ((v & 0x80) != 0) {
            if (!dacEnabled) return;
            enabled = true;
            if (lengthCounter == 0) lengthCounter = 256;
            timer = timerLoad;
            sampleIdx = 0;
        }
    }

    public void writeWaveRAM(int bank, int offset, int v) {
        waveRAM[bank][offset] = (byte) v;
    }

    public void clockTimer() {
        clockTimer(1);
    }

    public void clockTimer(int cycles) {
        if (timerLoad <= 0) return;
        timer -= cycles * 4;
        while (timer <= 0) {
            timer += timerLoad;
            sampleIdx = (sampleIdx + 1) & 31;
            int b = waveRAM[bankSelect][sampleIdx >> 1] & 0xFF;
            outputSample = (sampleIdx & 1) != 0 ? (b & 0xF) : (b >> 4);
            if (bankMode == 1 && sampleIdx == 0) bankSelect ^= 1;
        }
    }

    public void clockLength() {
        if (lengthEnabled && lengthCounter > 0 && --lengthCounter == 0) enabled = false;
    }

    public int getOutput() {
        if (!enabled || !dacEnabled) return 0;
        int s = outputSample - 8;
        return forceVolume ? s * 3 : s * VOL_LUT[volumeCode];
    }

    public boolean isEnabled() {
        return enabled && dacEnabled;
    }
}
