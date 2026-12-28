/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements NES mapper 10 cartridge mapping and bank selection.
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
 * NES Mapper 10 - MMC4 (FxROM)
 *
 * <p>Used by: Fire Emblem, Fire Emblem Gaiden (Japan only)
 *
 * <p>Similar to MMC2 but with 16KB PRG banks
 */
public class NESMapperMMC4 extends NESMapper {

    private int prgBank = 0;
    private int[] chrBanks = new int[4];
    private boolean[] latch = new boolean[2];
    private int numPrgBanks;

    public NESMapperMMC4(NES nes) {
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
        numPrgBanks = prgROMSize / 16384;

        System.out.println("=== Mapper 10 (MMC4) Reset ===");
        System.out.println("PRG ROM: " + prgROMSize + " bytes (" + numPrgBanks + " x 16KB banks)");
        System.out.println("CHR ROM: " + chrROMSize + " bytes");
        System.out.println("==============================");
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

            if (address < 0xC000) {
                // $8000-$BFFF: Switchable
                bank = prgBank % numPrgBanks;
            } else {
                // $C000-$FFFF: Fixed to last bank
                bank = numPrgBanks - 1;
            }

            int offset = (bank * 16384) + (address & 0x3FFF);
            return prgROM[offset] & 0xFF;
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
            prgBank = value & 0x0F;
        } else if (address >= 0xB000 && address < 0xC000) {
            chrBanks[0] = value & 0x1F;
        } else if (address >= 0xC000 && address < 0xD000) {
            chrBanks[1] = value & 0x1F;
        } else if (address >= 0xD000 && address < 0xE000) {
            chrBanks[2] = value & 0x1F;
        } else if (address >= 0xE000 && address < 0xF000) {
            chrBanks[3] = value & 0x1F;
        } else if (address >= 0xF000) {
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
            bank = latch[0] ? chrBanks[1] : chrBanks[0];
        } else {
            bank = latch[1] ? chrBanks[3] : chrBanks[2];
        }

        int offset = (bank * 4096) + (address & 0x0FFF);
        int value = chrROM[offset % chrROMSize] & 0xFF;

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
