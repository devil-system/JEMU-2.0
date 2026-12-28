/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements NES mapper 78 cartridge mapping and bank selection.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESCartridge;
import jemu.system.nes.NESMapper;

/**
 * NES Mapper 78 - Irem 74HC161/32
 *
 * <p>Used by: Holy Diver, Uchuusen - Cosmo Carrier
 */
public class NESMapperIrem extends NESMapper {

    private int prgBank = 0;
    private int chrBank = 0;

    public NESMapperIrem(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        prgBank = 0;
        chrBank = 0;

        System.out.println("=== Mapper 78 (Irem) Reset ===");
        System.out.println("PRG ROM: " + prgROMSize + " bytes");
        System.out.println("CHR ROM: " + chrROMSize + " bytes");
        System.out.println("==============================");
    }

    @Override
    public int readCPU(int address) {
        if (address >= 0x8000) {
            int numBanks = prgROMSize / 16384;
            int bank;

            if (address < 0xC000) {
                bank = prgBank % numBanks;
            } else {
                bank = numBanks - 1;
            }

            int offset = (bank * 16384) + (address & 0x3FFF);
            return prgROM[offset] & 0xFF;
        }
        return 0xFF;
    }

    @Override
    public void writeCPU(int address, int value) {
        if (address >= 0x8000) {
            prgBank = value & 0x07;
            chrBank = (value >> 4) & 0x0F;

            // Bit 3: Mirroring (variant dependent)
            int mirror =
                    ((value >> 3) & 0x01) != 0
                            ? NESCartridge.MIRROR_ONESCREEN_HI
                            : NESCartridge.MIRROR_ONESCREEN_LO;
            setMirroring(mirror);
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
