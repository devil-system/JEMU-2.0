/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Cobra.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cobra2;

/** 64K physical DRAM and the three maps from TS specification section 2.7. */
public final class Cobra2Memory extends jemu.system.spectrum.Memory {
    private final byte[] ram = new byte[65536];
    private final byte[] eeprom = new byte[16384];
    private boolean eepromEnabled = true, spectrumMode;
    private int outputLatch;

    public boolean isSpectrumMode() {
        return spectrumMode;
    }

    public boolean isEEPROMEnabled() {
        return eepromEnabled;
    }

    public boolean isDRAMRead(int address) {
        return !eepromEnabled || (address & 0xffff) >= 0x4000;
    }

    public int getOutputLatch() {
        return outputLatch;
    }

    public int readPhysical(int address) {
        return ram[address & 0xffff] & 255;
    }

    private int physical(int address) {
        return (address & 0xffff) ^ (spectrumMode ? 0 : 0x8000);
    }

    @Override
    public int readByte(int address) {
        address &= 0xffff;
        return eepromEnabled && address < 0x4000
                ? eeprom[address] & 255
                : ram[physical(address)] & 255;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xffff;
        if (address >= 0x4000 || (!eepromEnabled && !spectrumMode)) {
            ram[physical(address)] = (byte) value;
            mem[address] = (byte) value;
        }
        return value & 255;
    }

    @Override
    public void setROM(byte[] data) {
        if (data.length != 16384) throw new IllegalArgumentException("CoBra-2 EEPROM must be 16K");
        System.arraycopy(data, 0, eeprom, 0, 16384);
        refreshView();
    }

    public void resetMapping() {
        outputLatch = 0;
        eepromEnabled = true;
        spectrumMode = false;
        refreshView();
    }

    public void output(int value) {
        outputLatch = value & 255;
    }
    /** Any IN clocks CE/SM; OUT only changes the input latch. SM is reset-only. */
    public void input() {
        if (spectrumMode) return;
        boolean nextSpectrum = (outputLatch & 0x40) != 0;
        boolean nextEEPROM = !nextSpectrum && (outputLatch & 0x20) == 0;
        if (nextSpectrum != spectrumMode || nextEEPROM != eepromEnabled) {
            spectrumMode = nextSpectrum;
            eepromEnabled = nextEEPROM;
            refreshView();
        }
    }

    private void refreshView() {
        for (int a = 0; a < 65536; a++) mem[a] = (byte) readByte(a);
    }
    /** Spectrum snapshot readers fill the CPU-view array directly. */
    public void importSnapshotRAM() {
        System.arraycopy(mem, 0x4000, ram, 0x4000, 0xc000);
    }

    public void selectSpectrum(byte[] basic) {
        System.arraycopy(basic, 0, ram, 0, 16384);
        spectrumMode = true;
        eepromEnabled = false;
        refreshView();
    }
}
