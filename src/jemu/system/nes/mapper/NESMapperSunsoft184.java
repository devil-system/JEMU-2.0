/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements NES mapper 184 cartridge mapping and bank selection.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESMapper;

/**
 * NES Mapper 184 - Sunsoft-1
 *
 * <p>Used by: Wing of Madoola, Atlantis no Nazo
 */
public class NESMapperSunsoft184 extends NESMapper {

    private int chrBank0 = 0;
    private int chrBank1 = 0;

    public NESMapperSunsoft184(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        chrBank0 = 0;
        chrBank1 = 0;

        System.out.println("=== Mapper 184 (Sunsoft-1) Reset ===");
        System.out.println("PRG ROM: " + prgROMSize + " bytes");
        System.out.println("CHR ROM: " + chrROMSize + " bytes");
        System.out.println("====================================");
    }

    @Override
    public int readCPU(int address) {
        if (address >= 0x8000) {
            return prgROM[address & (prgROMSize - 1)] & 0xFF;
        }
        return 0xFF;
    }

    @Override
    public void writeCPU(int address, int value) {
        if (address >= 0x6000 && address < 0x8000) {
            chrBank0 = value & 0x07;
            chrBank1 = ((value >> 4) & 0x07) | 0x04; // High bit set for bank 1
        }
    }

    @Override
    public int readCHR(int address) {
        if (chrROM != null && chrROMSize > 0) {
            int bank = (address < 0x1000) ? chrBank0 : chrBank1;
            int numBanks = chrROMSize / 4096;
            bank = bank % numBanks;
            int offset = (bank * 4096) + (address & 0x0FFF);
            return chrROM[offset] & 0xFF;
        }
        return super.readCHR(address);
    }
}
