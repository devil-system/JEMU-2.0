/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the NES Mapper hardware component for Nintendo Entertainment System.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// ===== NESMapper.java - ppuCycle() hinzufügen =====
package jemu.system.nes;

public abstract class NESMapper {

    protected NES nes;
    protected NESCartridge cartridge;

    protected byte[] prgROM;
    protected byte[] prgRAM;
    protected int prgROMSize;
    protected int prgRAMSize;

    protected byte[] chrROM;
    protected byte[] chrRAM;
    protected int chrROMSize;
    protected boolean hasCHRRAM;

    protected int mirroring;

    public NESMapper(NES nes) {
        this.nes = nes;
    }

    public void setCartridge(NESCartridge cartridge) {
        this.cartridge = cartridge;

        this.prgROM = cartridge.getPRGROM();
        this.prgRAM = cartridge.getPRGRAM();
        this.prgROMSize = prgROM != null ? prgROM.length : 0;
        this.prgRAMSize = prgRAM != null ? prgRAM.length : 0;

        this.chrROM = cartridge.getCHRROM();
        this.chrRAM = cartridge.getCHRRAM();
        this.chrROMSize = chrROM != null ? chrROM.length : 0;
        this.hasCHRRAM = cartridge.hasCHRRAM();

        this.mirroring = cartridge.getMirroring();

        onCartridgeLoaded();
    }

    protected void onCartridgeLoaded() {
        reset();
    }

    public abstract void reset();

    public abstract int readCPU(int address);

    public abstract void writeCPU(int address, int value);

    public int readCHR(int address) {
        if (hasCHRRAM) {
            return chrRAM[address & (chrRAM.length - 1)] & 0xFF;
        } else if (chrROM != null) {
            return chrROM[address & (chrROMSize - 1)] & 0xFF;
        }
        return 0;
    }

    public void writeCHR(int address, int value) {
        if (hasCHRRAM && chrRAM != null) {
            chrRAM[address & (chrRAM.length - 1)] = (byte) value;
        }
    }

    /** Called every CPU cycle */
    public void cycle() {}

    /** Called every PPU cycle (3x per CPU cycle). Used by MMC3 for accurate scanline counting. */
    public void ppuCycle() {}

    public boolean isIRQActive() {
        return false;
    }

    /**
     * Returns true if this mapper handles nametable reads/writes itself. Override in mappers that
     * need per-quadrant nametable control (e.g. JY Company).
     */
    public boolean handlesNametables() {
        return false;
    }

    /**
     * Read a nametable byte. Only called if handlesNametables() returns true.
     *
     * @param address PPU address in range $2000-$2FFF
     */
    public int readNametable(int address) {
        return 0;
    }

    /**
     * Write a nametable byte. Only called if handlesNametables() returns true.
     *
     * @param address PPU address in range $2000-$2FFF
     */
    public void writeNametable(int address, int value) {}

    protected void setMirroring(int mode) {
        this.mirroring = mode;
        if (nes != null && nes.getPPU() != null) {
            nes.getPPU().setMirroring(mode);
        }
    }

    public int getMirroring() {
        return mirroring;
    }
}
