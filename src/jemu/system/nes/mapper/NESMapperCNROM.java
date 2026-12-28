/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements mapper 3: CNROM Simple CHR bank switching. cartridge mapping and bank
 *               selection.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESMapper;

/**
 * Mapper 3: CNROM
 *
 * <p>Simple CHR bank switching. - PRG-ROM: 16KB or 32KB - CHR-ROM: Up to 32KB (4 x 8KB banks)
 */
public class NESMapperCNROM extends NESMapper {

    protected int chrBank = 0;

    public NESMapperCNROM(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        chrBank = 0;
    }

    @Override
    public int readCPU(int address) {
        if (address >= 0x8000) {
            if (prgROMSize <= 16384) {
                return prgROM[(address - 0x8000) & 0x3FFF] & 0xFF;
            } else {
                return prgROM[(address - 0x8000) & 0x7FFF] & 0xFF;
            }
        }
        return 0xFF;
    }

    @Override
    public void writeCPU(int address, int value) {
        if (address >= 0x8000) {
            chrBank = value & 0x03;
        }
    }

    @Override
    public int readCHR(int address) {
        if (chrROM != null) {
            int offset = (chrBank << 13) + (address & 0x1FFF);
            return chrROM[offset % chrROMSize] & 0xFF;
        }
        return 0;
    }
}
