/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements mapper 0: NROM Simple mapper with no bank switching. cartridge
 *               mapping and bank selection.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESMapper;

/**
 * Mapper 0: NROM
 *
 * <p>Simple mapper with no bank switching. - PRG-ROM: 16KB or 32KB - CHR-ROM: 8KB
 */
public class NESMapperNROM extends NESMapper {

    public NESMapperNROM(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        // Nothing to reset
    }

    @Override
    public int readCPU(int address) {
        // PRG-RAM ($6000-$7FFF)
        if (address >= 0x6000 && address < 0x8000) {
            if (prgRAM != null) {
                return prgRAM[address & 0x1FFF] & 0xFF;
            }
            return 0xFF;
        }

        // PRG-ROM ($8000-$FFFF)
        if (address >= 0x8000) {
            if (prgROMSize <= 16384) {
                // 16KB ROM mirrored
                return prgROM[(address - 0x8000) & 0x3FFF] & 0xFF;
            } else {
                // 32KB ROM
                return prgROM[(address - 0x8000) & 0x7FFF] & 0xFF;
            }
        }

        return 0xFF;
    }

    @Override
    public void writeCPU(int address, int value) {
        // PRG-RAM ($6000-$7FFF)
        if (address >= 0x6000 && address < 0x8000) {
            if (prgRAM != null) {
                prgRAM[address & 0x1FFF] = (byte) value;
            }
        }
        // ROM writes ignored
    }
}
