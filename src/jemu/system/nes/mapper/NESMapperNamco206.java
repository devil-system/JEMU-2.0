/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements NES mapper 206 cartridge mapping and bank selection.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESMapper;

/**
 * NES Mapper 206 - DxROM / Namco 108 / MIMIC-1
 *
 * <p>Used by: Gauntlet, Sky Kid, Dragon Spirit, etc.
 *
 * <p>Simplified MMC3 without IRQ
 */
public class NESMapperNamco206 extends NESMapper {

    private int bankSelect = 0;
    private int[] chrBanks = new int[6];
    private int[] prgBanks = new int[2];

    public NESMapperNamco206(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        bankSelect = 0;
        for (int i = 0; i < 6; i++) chrBanks[i] = 0;
        prgBanks[0] = 0;
        prgBanks[1] = 1;

        System.out.println("=== Mapper 206 (Namco 108) Reset ===");
        System.out.println("PRG ROM: " + prgROMSize + " bytes");
        System.out.println("CHR ROM: " + chrROMSize + " bytes");
        System.out.println("====================================");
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
            int numBanks = prgROMSize / 8192;
            int bank;

            if (address < 0xA000) {
                bank = prgBanks[0] % numBanks;
            } else if (address < 0xC000) {
                bank = prgBanks[1] % numBanks;
            } else if (address < 0xE000) {
                bank = (numBanks - 2) % numBanks;
            } else {
                bank = (numBanks - 1) % numBanks;
            }

            int offset = (bank * 8192) + (address & 0x1FFF);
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

        if (address >= 0x8000) {
            if ((address & 0x01) == 0) {
                bankSelect = value & 0x07;
            } else {
                switch (bankSelect) {
                    case 0:
                        chrBanks[0] = value & 0x3F;
                        break;
                    case 1:
                        chrBanks[1] = value & 0x3F;
                        break;
                    case 2:
                        chrBanks[2] = value & 0x3F;
                        break;
                    case 3:
                        chrBanks[3] = value & 0x3F;
                        break;
                    case 4:
                        chrBanks[4] = value & 0x3F;
                        break;
                    case 5:
                        chrBanks[5] = value & 0x3F;
                        break;
                    case 6:
                        prgBanks[0] = value & 0x0F;
                        break;
                    case 7:
                        prgBanks[1] = value & 0x0F;
                        break;
                }
            }
        }
    }

    @Override
    public int readCHR(int address) {
        if (chrROM == null || chrROMSize == 0) {
            return super.readCHR(address);
        }

        int bank;
        int numBanks = chrROMSize / 1024;

        if (address < 0x0800) {
            bank = (chrBanks[0] & 0x3E);
            bank += (address >> 10) & 1;
        } else if (address < 0x1000) {
            bank = (chrBanks[1] & 0x3E);
            bank += ((address - 0x0800) >> 10) & 1;
        } else if (address < 0x1400) {
            bank = chrBanks[2];
        } else if (address < 0x1800) {
            bank = chrBanks[3];
        } else if (address < 0x1C00) {
            bank = chrBanks[4];
        } else {
            bank = chrBanks[5];
        }

        bank = bank % numBanks;
        int offset = (bank * 1024) + (address & 0x03FF);
        return chrROM[offset] & 0xFF;
    }
}
