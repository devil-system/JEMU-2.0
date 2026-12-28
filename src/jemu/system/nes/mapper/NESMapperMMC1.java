/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements mapper 1: MMC1 (SxROM) Bank switching via serial shift register.
 *               cartridge mapping and bank selection.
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
 * Mapper 1: MMC1 (SxROM)
 *
 * <p>Bank switching via serial shift register. - PRG-ROM: Up to 256KB - CHR-ROM/RAM: Up to 128KB
 */
public class NESMapperMMC1 extends NESMapper {

    // Shift register
    protected int shiftRegister = 0x10;
    protected int shiftCount = 0;

    // Control register
    protected int control = 0x0C;

    // CHR banks
    protected int chrBank0 = 0;
    protected int chrBank1 = 0;

    // PRG bank
    protected int prgBank = 0;
    protected boolean prgRAMEnabled = true;

    public NESMapperMMC1(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        shiftRegister = 0x10;
        shiftCount = 0;
        control = 0x0C;
        chrBank0 = 0;
        chrBank1 = 0;
        prgBank = 0;
        prgRAMEnabled = true;
    }

    @Override
    public int readCPU(int address) {
        // PRG-RAM ($6000-$7FFF)
        if (address >= 0x6000 && address < 0x8000) {
            if (prgRAMEnabled && prgRAM != null) {
                return prgRAM[address & 0x1FFF] & 0xFF;
            }
            return 0xFF;
        }

        // PRG-ROM ($8000-$FFFF)
        if (address >= 0x8000) {
            int prgMode = (control >> 2) & 0x03;
            int bank;

            if (prgMode < 2) {
                // 32KB mode
                bank = (prgBank & 0x0E) << 14;
                return prgROM[(bank + (address & 0x7FFF)) % prgROMSize] & 0xFF;
            } else if (prgMode == 2) {
                // Fix first bank, switch second
                if (address < 0xC000) {
                    return prgROM[address & 0x3FFF] & 0xFF;
                } else {
                    bank = (prgBank & 0x0F) << 14;
                    return prgROM[(bank + (address & 0x3FFF)) % prgROMSize] & 0xFF;
                }
            } else {
                // Switch first bank, fix last
                if (address < 0xC000) {
                    bank = (prgBank & 0x0F) << 14;
                    return prgROM[(bank + (address & 0x3FFF)) % prgROMSize] & 0xFF;
                } else {
                    return prgROM[(prgROMSize - 0x4000 + (address & 0x3FFF)) % prgROMSize] & 0xFF;
                }
            }
        }

        return 0xFF;
    }

    @Override
    public void writeCPU(int address, int value) {
        // PRG-RAM ($6000-$7FFF)
        if (address >= 0x6000 && address < 0x8000) {
            if (prgRAMEnabled && prgRAM != null) {
                prgRAM[address & 0x1FFF] = (byte) value;
            }
            return;
        }

        // Register write ($8000-$FFFF)
        if (address >= 0x8000) {
            if ((value & 0x80) != 0) {
                // Reset shift register
                shiftRegister = 0x10;
                shiftCount = 0;
                control |= 0x0C;
            } else {
                // Shift in bit
                shiftRegister = (shiftRegister >> 1) | ((value & 0x01) << 4);
                shiftCount++;

                if (shiftCount == 5) {
                    // Write complete
                    int reg = (address >> 13) & 0x03;
                    writeRegister(reg, shiftRegister);
                    shiftRegister = 0x10;
                    shiftCount = 0;
                }
            }
        }
    }

    protected void writeRegister(int reg, int value) {
        switch (reg) {
            case 0: // Control ($8000-$9FFF)
                control = value;
                int mirror = value & 0x03;
                switch (mirror) {
                    case 0:
                        setMirroring(NESCartridge.MIRROR_ONESCREEN_LO);
                        break;
                    case 1:
                        setMirroring(NESCartridge.MIRROR_ONESCREEN_HI);
                        break;
                    case 2:
                        setMirroring(NESCartridge.MIRROR_VERTICAL);
                        break;
                    case 3:
                        setMirroring(NESCartridge.MIRROR_HORIZONTAL);
                        break;
                }
                break;

            case 1: // CHR bank 0 ($A000-$BFFF)
                chrBank0 = value;
                break;

            case 2: // CHR bank 1 ($C000-$DFFF)
                chrBank1 = value;
                break;

            case 3: // PRG bank ($E000-$FFFF)
                prgBank = value & 0x0F;
                prgRAMEnabled = (value & 0x10) == 0;
                break;
        }
    }

    @Override
    public int readCHR(int address) {
        if (hasCHRRAM) {
            return chrRAM[address & 0x1FFF] & 0xFF;
        }

        int chrMode = (control >> 4) & 0x01;
        int bank;

        if (chrMode == 0) {
            // 8KB mode
            bank = (chrBank0 & 0x1E) << 12;
            return chrROM[(bank + (address & 0x1FFF)) % chrROMSize] & 0xFF;
        } else {
            // 4KB mode
            if (address < 0x1000) {
                bank = chrBank0 << 12;
            } else {
                bank = chrBank1 << 12;
            }
            return chrROM[(bank + (address & 0x0FFF)) % chrROMSize] & 0xFF;
        }
    }

    @Override
    public void writeCHR(int address, int value) {
        if (hasCHRRAM) {
            chrRAM[address & 0x1FFF] = (byte) value;
        }
    }
}
