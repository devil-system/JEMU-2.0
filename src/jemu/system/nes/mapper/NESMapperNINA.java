/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements NES mapper 79 cartridge mapping and bank selection.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESMapper;

/**
 * NES Mapper 79 - NINA-03 / NINA-06 (American Video Entertainment)
 *
 * <p>Used by: Tiles of Fate, Krazy Kreatures, Puzzle, etc.
 */
public class NESMapperNINA extends NESMapper {

    private int prgBank = 0;
    private int chrBank = 0;

    public NESMapperNINA(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        prgBank = 0;
        chrBank = 0;

        System.out.println("=== Mapper 79 (NINA-03/06) Reset ===");
        System.out.println("PRG ROM: " + prgROMSize + " bytes");
        System.out.println("CHR ROM: " + chrROMSize + " bytes");
        System.out.println("====================================");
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
        // Register at $41xx (directly addresses accent on low byte)
        if ((address & 0x4100) == 0x4100) {
            prgBank = (value >> 3) & 0x01;
            chrBank = value & 0x07;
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
