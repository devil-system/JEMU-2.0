/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements NES mapper 140 cartridge mapping and bank selection.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESMapper;

/**
 * NES Mapper 140 - Jaleco JF-11 / JF-14
 *
 * <p>Used by: Bio Senshi Dan, Mississippi Satsujin Jiken
 */
public class NESMapperJaleco140 extends NESMapper {

    private int prgBank = 0;
    private int chrBank = 0;

    public NESMapperJaleco140(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        prgBank = 0;
        chrBank = 0;

        System.out.println("=== Mapper 140 (Jaleco JF-11/14) Reset ===");
        System.out.println("PRG ROM: " + prgROMSize + " bytes");
        System.out.println("CHR ROM: " + chrROMSize + " bytes");
        System.out.println("==========================================");
    }

    @Override
    public int readCPU(int address) {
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
            prgBank = (value >> 4) & 0x03;
            chrBank = value & 0x0F;
        }
    }

    @Override
    public int readCHR(int address) {
        if (chrROM != null && chrROMSize > 0) {
            int numBanks = chrROMSize / 8192;
            int bank = chrBank % numBanks;
            int offset = (bank * 8192) + (address & 0x1FFF);
            return chrROM[offset] & 0xFF;
        }
        return super.readCHR(address);
    }
}
