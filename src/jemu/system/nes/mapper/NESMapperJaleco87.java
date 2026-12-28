/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements NES mapper 87 cartridge mapping and bank selection.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESMapper;

/**
 * NES Mapper 87 - Jaleco/Konami
 *
 * <p>Used by: Argus, City Connection, Ninja Jajamaru-kun, etc.
 */
public class NESMapperJaleco87 extends NESMapper {

    private int chrBank = 0;

    public NESMapperJaleco87(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        chrBank = 0;

        System.out.println("=== Mapper 87 (Jaleco) Reset ===");
        System.out.println("PRG ROM: " + prgROMSize + " bytes");
        System.out.println("CHR ROM: " + chrROMSize + " bytes");
        System.out.println("================================");
    }

    @Override
    public int readCPU(int address) {
        if (address >= 0x8000) {
            // Fixed 16KB or 32KB PRG ROM
            return prgROM[address & (prgROMSize - 1)] & 0xFF;
        }
        return 0xFF;
    }

    @Override
    public void writeCPU(int address, int value) {
        if (address >= 0x6000 && address < 0x8000) {
            // CHR bank select - bits are swapped!
            // D0 -> CHR A14, D1 -> CHR A13
            chrBank = ((value & 0x01) << 1) | ((value & 0x02) >> 1);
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
