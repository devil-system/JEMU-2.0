/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Mapper 66: GxROM Simple PRG and CHR bank switching.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESMapper;

/**
 * Mapper 66: GxROM
 *
 * <p>Simple PRG and CHR bank switching.
 */
public class NESMapperGxROM extends NESMapper {

    protected int prgBank = 0;
    protected int chrBank = 0;

    public NESMapperGxROM(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        prgBank = 0;
        chrBank = 0;
    }

    @Override
    public int readCPU(int address) {
        if (address >= 0x8000) {
            int offset = (prgBank << 15) + (address & 0x7FFF);
            return prgROM[offset % prgROMSize] & 0xFF;
        }
        return 0xFF;
    }

    @Override
    public void writeCPU(int address, int value) {
        if (address >= 0x8000) {
            prgBank = (value >> 4) & 0x03;
            chrBank = value & 0x03;
        }
    }

    @Override
    public int readCHR(int address) {
        if (chrROM != null && chrROMSize > 0) {
            int offset = (chrBank << 13) + (address & 0x1FFF);
            return chrROM[offset % chrROMSize] & 0xFF;
        } else if (hasCHRRAM && chrRAM != null) {
            return chrRAM[address & 0x1FFF] & 0xFF;
        }
        return 0;
    }

    @Override
    public void writeCHR(int address, int value) {
        if (hasCHRRAM && chrRAM != null) {
            chrRAM[address & 0x1FFF] = (byte) value;
        }
    }
}
