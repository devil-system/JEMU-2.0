/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements NES mapper 34 cartridge mapping and bank selection.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESMapper;

/**
 * NES Mapper 34 - BNROM / NINA-001
 *
 * <p>Used by: Deadly Towers, Impossible Mission II, etc.
 */
public class NESMapperBNROM extends NESMapper {

    private int prgBank = 0;
    private int chrBank0 = 0;
    private int chrBank1 = 0;
    private boolean isNINA = false;

    public NESMapperBNROM(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        prgBank = 0;
        chrBank0 = 0;
        chrBank1 = 0;
        // NINA-001 has CHR-ROM, BNROM has CHR-RAM
        isNINA = (chrROM != null && chrROMSize > 0);

        System.out.println("=== Mapper 34 (" + (isNINA ? "NINA-001" : "BNROM") + ") Reset ===");
        System.out.println("PRG ROM: " + prgROMSize + " bytes");
        System.out.println("=============================================");
    }

    @Override
    public int readCPU(int address) {
        if (address >= 0x6000 && address < 0x8000) {
            if (prgRAM != null) {
                return prgRAM[address & 0x1FFF] & 0xFF;
            }
            return 0xFF;
        }

        if (address >= 0x8000) {
            int numBanks = prgROMSize / 32768;
            int bank = prgBank % numBanks;
            int offset = (bank * 32768) + (address & 0x7FFF);
            return prgROM[offset] & 0xFF;
        }

        return 0xFF;
    }

    @Override
    public void writeCPU(int address, int value) {
        if (address >= 0x6000 && address < 0x8000) {
            if (isNINA && prgRAM != null) {
                // NINA-001 register writes
                if (address == 0x7FFD) {
                    prgBank = value & 0x01;
                } else if (address == 0x7FFE) {
                    chrBank0 = value & 0x0F;
                } else if (address == 0x7FFF) {
                    chrBank1 = value & 0x0F;
                } else {
                    prgRAM[address & 0x1FFF] = (byte) value;
                }
            } else if (prgRAM != null) {
                prgRAM[address & 0x1FFF] = (byte) value;
            }
            return;
        }

        if (address >= 0x8000) {
            // BNROM: simple bank switch
            prgBank = value & 0x03;
        }
    }

    @Override
    public int readCHR(int address) {
        if (isNINA && chrROM != null) {
            int bank = (address < 0x1000) ? chrBank0 : chrBank1;
            int offset = (bank * 4096) + (address & 0x0FFF);
            return chrROM[offset % chrROMSize] & 0xFF;
        }
        return super.readCHR(address);
    }
}
