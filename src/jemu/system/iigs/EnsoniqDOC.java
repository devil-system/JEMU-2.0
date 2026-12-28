/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Ensoniq 5503 DOC (Digital Oscillator Chip) Sound Synthesizer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iigs;

import jemu.core.device.sound.SoundPlayer;

/**
 * Ensoniq 5503 DOC (Digital Oscillator Chip) Sound Synthesizer.
 *
 * <p>Features: - 32 wavetable oscillators - 64KB sound RAM - 8-bit samples - Various modes:
 * free-run, one-shot, sync, swap
 */
public class EnsoniqDOC implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    protected static final int NUM_OSCILLATORS = 32;
    protected static final int RAM_SIZE = 65536;

    // Sound RAM
    protected byte[] soundRAM = new byte[RAM_SIZE];

    // Oscillator registers
    protected int[] oscFrequency = new int[NUM_OSCILLATORS];
    protected int[] oscVolume = new int[NUM_OSCILLATORS];
    protected int[] oscWavePtr = new int[NUM_OSCILLATORS];
    protected int[] oscWaveSize = new int[NUM_OSCILLATORS];
    protected int[] oscControl = new int[NUM_OSCILLATORS];
    protected int[] oscPosition = new int[NUM_OSCILLATORS]; // Current position (fractional)

    // Global registers
    protected int addressLow = 0;
    protected int addressHigh = 0;
    protected int controlReg = 0;
    protected int masterVolume = 15;

    // Sound output
    protected SoundPlayer player;

    public EnsoniqDOC(SoundPlayer player) {
        this.player = player;
        reset();
    }

    public void reset() {
        for (int i = 0; i < NUM_OSCILLATORS; i++) {
            oscFrequency[i] = 0;
            oscVolume[i] = 0;
            oscWavePtr[i] = 0;
            oscWaveSize[i] = 0;
            oscControl[i] = 0;
            oscPosition[i] = 0;
        }

        addressLow = 0;
        addressHigh = 0;
        controlReg = 0;
        masterVolume = 15;

        for (int i = 0; i < RAM_SIZE; i++) {
            soundRAM[i] = 0;
        }
    }

    // === Register Access ===

    public int readControl() {
        boardRegisters.transfer(1);
        return controlReg;
    }

    public void writeControl(int value) {
        boardRegisters.transfer(-1);
        controlReg = value & 0xFF;
    }

    public int readData() {
        boardRegisters.transfer(1);
        int addr = getAddress();

        // Check if reading oscillator registers or RAM
        if ((controlReg & 0x40) != 0) {
            // Read from oscillator registers
            return readOscillatorRegister(addr);
        } else {
            // Read from sound RAM
            return soundRAM[addr & 0xFFFF] & 0xFF;
        }
    }

    public void writeData(int value) {
        boardRegisters.transfer(-1);
        int addr = getAddress();

        if ((controlReg & 0x40) != 0) {
            // Write to oscillator registers
            writeOscillatorRegister(addr, value);
        } else {
            // Write to sound RAM
            soundRAM[addr & 0xFFFF] = (byte) value;
        }

        // Auto-increment if enabled
        if ((controlReg & 0x20) != 0) {
            incrementAddress();
        }
    }

    protected int getAddress() {
        return (addressHigh << 8) | addressLow;
    }

    protected void incrementAddress() {
        int addr = getAddress() + 1;
        addressLow = addr & 0xFF;
        addressHigh = (addr >> 8) & 0xFF;
    }

    public int getAddressLow() {
        return addressLow;
    }

    public void setAddressLow(int value) {
        addressLow = value & 0xFF;
    }

    public int getAddressHigh() {
        return addressHigh;
    }

    public void setAddressHigh(int value) {
        addressHigh = value & 0xFF;
    }

    public int getVolume() {
        return masterVolume;
    }

    public void setVolume(int vol) {
        masterVolume = vol & 0x0F;
    }

    // === Oscillator Registers ===

    protected int readOscillatorRegister(int addr) {
        int osc = (addr >> 5) & 0x1F;
        int reg = addr & 0x1F;

        switch (reg) {
            case 0x00:
                return oscFrequency[osc] & 0xFF;
            case 0x01:
                return (oscFrequency[osc] >> 8) & 0xFF;
            case 0x02:
                return oscVolume[osc];
            case 0x03:
                return oscWavePtr[osc] & 0xFF;
            case 0x04:
                return (oscWavePtr[osc] >> 8) & 0xFF;
            case 0x05:
                return oscWaveSize[osc];
            case 0x06:
                return oscControl[osc];
            default:
                return 0;
        }
    }

    protected void writeOscillatorRegister(int addr, int value) {
        int osc = (addr >> 5) & 0x1F;
        int reg = addr & 0x1F;

        switch (reg) {
            case 0x00:
                oscFrequency[osc] = (oscFrequency[osc] & 0xFF00) | (value & 0xFF);
                break;
            case 0x01:
                oscFrequency[osc] = (oscFrequency[osc] & 0x00FF) | ((value & 0xFF) << 8);
                break;
            case 0x02:
                oscVolume[osc] = value & 0xFF;
                break;
            case 0x03:
                oscWavePtr[osc] = (oscWavePtr[osc] & 0xFF00) | (value & 0xFF);
                break;
            case 0x04:
                oscWavePtr[osc] = (oscWavePtr[osc] & 0x00FF) | ((value & 0xFF) << 8);
                break;
            case 0x05:
                oscWaveSize[osc] = value & 0xFF;
                break;
            case 0x06:
                oscControl[osc] = value & 0xFF;
                break;
        }
    }

    // === Sound Generation ===

    public int generateSample() {
        int output = 0;
        int activeOscillators = 0;

        for (int osc = 0; osc < NUM_OSCILLATORS; osc++) {
            // Check if oscillator is running
            if ((oscControl[osc] & 0x01) == 0) {
                continue; // Oscillator halted
            }

            // Get wave size (2^(n+8) samples)
            int sizeShift = (oscWaveSize[osc] & 0x07) + 8;
            int sizeMask = (1 << sizeShift) - 1;

            // Update position
            oscPosition[osc] += oscFrequency[osc];
            int pos = (oscPosition[osc] >> 8) & sizeMask;

            // Get sample from sound RAM
            int sampleAddr = (oscWavePtr[osc] << 8) + pos;
            int sample = soundRAM[sampleAddr & 0xFFFF];

            // Apply volume
            sample = (sample * oscVolume[osc]) >> 8;

            output += sample;
            activeOscillators++;
        }

        // Average and apply master volume
        if (activeOscillators > 0) {
            output /= activeOscillators;
        }
        output = (output * masterVolume) / 15;

        // Clamp to 8-bit range
        if (output > 127) output = 127;
        if (output < -128) output = -128;

        return output;
    }
}
