/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements NES mapper 9 cartridge mapping and bank selection.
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
 * NES Mapper 9 - MMC2 (PxROM)
 *
 * <p>Used by: Punch-Out!!
 *
 * <p>Features: CHR bank switching triggered by PPU reads (tile $FD/$FE)
 */
public class NESMapperMMC2 extends NESMapper {

    private int prgBank = 0;
    private int[] chrBanks = new int[4]; // 0: 0/FD, 1: 0/FE, 2: 1/FD, 3: 1/FE
    private boolean[] latch = new boolean[2]; // false=FD, true=FE
    private int numPrgBanks;

    public NESMapperMMC2(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        prgBank = 0;
        chrBanks[0] = 0;
        chrBanks[1] = 0;
        chrBanks[2] = 0;
        chrBanks[3] = 0;
        latch[0] = false;
        latch[1] = false;
        numPrgBanks = prgROMSize / 8192;

        System.out.println("=== Mapper 9 (MMC2) Reset ===");
        System.out.println("PRG ROM: " + prgROMSize + " bytes (" + numPrgBanks + " x 8KB banks)");
        System.out.println("CHR ROM: " + chrROMSize + " bytes");
        System.out.println("=============================");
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
            int bank;

            if (address < 0xA000) {
                // $8000-$9FFF: Switchable
                bank = prgBank;
            } else {
                // $A000-$FFFF: Fixed to last 3 banks
                int offset = (address - 0xA000) / 8192;
                bank = numPrgBanks - 3 + offset;
            }

            int offset = (bank * 8192) + (address & 0x1FFF);
            return prgROM[offset % prgROMSize] & 0xFF;
        }

        return 0xFF;
    }

    @Override
    public void writeCPU(int address, int value) {
        if (address >= 0x6000 && address < 0x8000) {
            if (prgRAM != null) {
                prgRAM[address & 0x1FFF] = (byte) value;
            }
            return;
        }

        if (address >= 0xA000 && address < 0xB000) {
            // PRG bank select
            prgBank = value & 0x0F;
        } else if (address >= 0xB000 && address < 0xC000) {
            // CHR bank 0 select (FD)
            chrBanks[0] = value & 0x1F;
        } else if (address >= 0xC000 && address < 0xD000) {
            // CHR bank 0 select (FE)
            chrBanks[1] = value & 0x1F;
        } else if (address >= 0xD000 && address < 0xE000) {
            // CHR bank 1 select (FD)
            chrBanks[2] = value & 0x1F;
        } else if (address >= 0xE000 && address < 0xF000) {
            // CHR bank 1 select (FE)
            chrBanks[3] = value & 0x1F;
        } else if (address >= 0xF000) {
            // Mirroring
            setMirroring(
                    (value & 0x01) != 0
                            ? NESCartridge.MIRROR_HORIZONTAL
                            : NESCartridge.MIRROR_VERTICAL);
        }
    }

    @Override
    public int readCHR(int address) {
        int bank;

        if (address < 0x1000) {
            // CHR bank 0
            bank = latch[0] ? chrBanks[1] : chrBanks[0];
        } else {
            // CHR bank 1
            bank = latch[1] ? chrBanks[3] : chrBanks[2];
        }

        int offset = (bank * 4096) + (address & 0x0FFF);
        int value = chrROM[offset % chrROMSize] & 0xFF;

        // Update latch based on tile fetch
        // Latch switches when reading tile $FD or $FE
        int tile = (address >> 4) & 0xFF;
        if (address < 0x1000) {
            if (tile == 0xFD) latch[0] = false;
            else if (tile == 0xFE) latch[0] = true;
        } else {
            if (tile == 0xFD) latch[1] = false;
            else if (tile == 0xFE) latch[1] = true;
        }

        return value;
    }
}
