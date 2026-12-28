/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      The Oric 64 K address space.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.oric;

import jemu.core.device.memory.Memory;

/**
 * The Oric 64 K address space.
 *
 * <p>Layout (Oric-1/Atmos):
 *
 * <pre>
 *   $0000-$02FF  RAM (page zero, stack, page 2)
 *   $0300-$030F  6522 VIA
 *   $0310-$031B  Microdisc FDC (WD1793)
 *   $031C-$03FF  6522 VIA (mirror)
 *   $0400-$BFFF  RAM (BASIC, hires/text screens, character sets)
 *   $C000-$DFFF  BASIC ROM (or RAM when the ROM is switched out)
 *   $E000-$FFFF  BASIC ROM / Microdisc ROM / RAM (ROM select)
 * </pre>
 *
 * <p>Reads and writes in the I/O region are routed to the VIA and the Microdisc, while the rest
 * goes to RAM/ROM. The raw RAM array is exposed to the ULA, which reads the screen and character
 * data straight out of it.
 */
public class OricMemory extends Memory {

    protected final int[] ram = new int[0x10000];
    protected int[] basicRom;
    protected int[] microdiscRom = null;

    protected boolean basicRomDisabled;
    protected boolean diskRomEnabled;

    protected OricVia via;
    protected OricDisk disk;
    protected OricRomType romType = OricRomType.CUSTOM;

    public OricMemory() {
        super("Oric Memory", 0x10000);
        resetRamToPowerOnPattern();
    }

    /**
     * Restores the RAM pattern seen by a newly powered-on Oric. In particular, Sedoric expects
     * overlay RAM not to be uniformly zero when it probes it. This is a cold-start operation for
     * loading a new program, not part of the normal RESET-button path (real RAM survives a warm
     * reset).
     */
    public void resetRamToPowerOnPattern() {
        for (int i = 0; i < ram.length; i++) {
            ram[i] = ((i & 0x80) != 0) ? 0xFF : 0x00;
        }
    }

    public void setVia(OricVia via) {
        this.via = via;
    }

    public void setDisk(OricDisk disk) {
        this.disk = disk;
    }

    public void setBasicRom(byte[] rom) {
        basicRom = new int[0x4000];
        int n = Math.min(rom.length, 0x4000);
        for (int i = 0; i < n; i++) basicRom[i] = rom[i] & 0xFF;
        detectRomType(rom);
    }

    public void loadCustomRom(byte[] romData) {
        int n = Math.min(romData.length, 0x4000);
        basicRom = new int[n];
        for (int i = 0; i < n; i++) basicRom[i] = romData[i] & 0xFF;
    }

    public void setMicrodiscRom(byte[] rom) {
        if (rom == null) {
            microdiscRom = null;
            return;
        }
        int n = Math.min(rom.length, 0x2000);
        microdiscRom = new int[n];
        for (int i = 0; i < n; i++) microdiscRom[i] = rom[i] & 0xFF;
    }

    public void setBasicRomDisabled(boolean disabled) {
        this.basicRomDisabled = disabled;
    }

    public void setDiskRomEnabled(boolean enabled) {
        this.diskRomEnabled = enabled;
    }

    public OricRomType getRomType() {
        return romType;
    }

    public int[] getData() {
        return ram;
    }

    private void detectRomType(byte[] rom) {
        int reset = (rom[0x3FFC] & 0xFF) | (((rom[0x3FFD] & 0xFF) << 8) & 0xFF00);
        if (reset == 0xF88F) romType = OricRomType.ATMOS;
        else if (reset == 0xF42D) romType = OricRomType.ORIC1;
        else romType = OricRomType.CUSTOM;
    }

    // ------------------------------------------------------------------
    // CPU bus access
    // ------------------------------------------------------------------
    @Override
    public int readByte(int address) {
        address &= 0xFFFF;
        if (address < 0x0300) return ram[address]; // $0000-$02FF
        if (address <= 0x03FF) { // I/O $0300-$03FF
            if (address <= 0x030F) return via != null ? via.readRegister(address) : 0xFF;
            if (address <= 0x031B) return disk != null ? disk.readRegister(address) : 0xFF;
            return via != null ? via.readRegister(address) : 0xFF;
        }
        if (address < 0xC000) return ram[address]; // $0400-$BFFF RAM
        if (address < 0xE000) {
            if (basicRomDisabled) return ram[address];
            return basicRom != null ? basicRom[address - 0xC000] : ram[address];
        }
        // $E000-$FFFF
        if (basicRomDisabled) {
            if (diskRomEnabled && microdiscRom != null) return microdiscRom[address - 0xE000];
            return ram[address];
        }
        return basicRom != null ? basicRom[address - 0xC000] : ram[address];
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;
        if (address < 0x0300) {
            ram[address] = value;
            return value;
        }
        if (address <= 0x03FF) { // I/O $0300-$03FF
            if (address <= 0x030F) {
                if (via != null) via.writeRegister(address, value);
                return value;
            }
            if (address <= 0x031B) {
                if (disk != null) disk.writeRegister(address, value);
                return value;
            }
            if (via != null) via.writeRegister(address, value);
            return value;
        }
        if (address < 0xC000) {
            ram[address] = value;
            return value;
        }
        // $C000-$FFFF is ROM unless switched out to RAM.
        if (basicRomDisabled) {
            if (address >= 0xE000 && diskRomEnabled) return value; // microdisc ROM: write ignored
            ram[address] = value;
        }
        // ROM enabled -> writes ignored.
        return value;
    }

    /** Force a write even into ROM areas (used by emulation traps / loaders). */
    public void forceWrite(int address, int value) {
        ram[address & 0xFFFF] = value & 0xFF;
    }
}
