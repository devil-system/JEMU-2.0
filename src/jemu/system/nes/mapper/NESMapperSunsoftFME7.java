/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the NES Mapper Sunsoft FME7 hardware component for Nintendo
 *               Entertainment System.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESCartridge;
import jemu.system.nes.NESMapper;

public class NESMapperSunsoftFME7 extends NESMapper {

    private int commandRegister;
    private int[] chrBank = new int[8];
    private int[] prgBank = new int[4];
    private boolean prgRamEnabled;
    private boolean prgRamAtBank0;

    private boolean irqEnabled;
    private boolean irqCounterEnabled;
    private int irqCounter;
    private boolean irqPending;

    private int prgBankCount;
    private int chrBankCount;

    // Debug

    public NESMapperSunsoftFME7(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        prgBankCount = prgROMSize / 8192;
        chrBankCount = chrROMSize > 0 ? chrROMSize / 1024 : 8;

        commandRegister = 0;
        prgRamEnabled = false;
        prgRamAtBank0 = false;

        prgBank[0] = 0;
        prgBank[1] = 0;
        prgBank[2] = 1;
        prgBank[3] = Math.max(0, prgBankCount - 2);

        for (int i = 0; i < 8; i++) {
            chrBank[i] = i;
        }

        irqEnabled = false;
        irqCounterEnabled = false;
        irqCounter = 0xFFFF;
        irqPending = false;

        // Debug: Reset-Vektor ausgeben
        if (prgROM != null && prgBankCount > 0) {
            int lastBankOffset = (prgBankCount - 1) * 8192;
            int resetLo = prgROM[lastBankOffset + 0x1FFC] & 0xFF;
            int resetHi = prgROM[lastBankOffset + 0x1FFD] & 0xFF;
            int resetVector = resetLo | (resetHi << 8);
            System.out.printf(
                    "Reset Vector: $%04X (from bank %d)%n", resetVector, prgBankCount - 1);
        }
    }

    @Override
    public int readCPU(int address) {

        int value = 0;

        if (address >= 0x6000 && address <= 0x7FFF) {
            value = readPrgBank0(address);
        } else if (address >= 0x8000 && address <= 0x9FFF) {
            value = readPrgROM(prgBank[1], address - 0x8000);
        } else if (address >= 0xA000 && address <= 0xBFFF) {
            value = readPrgROM(prgBank[2], address - 0xA000);
        } else if (address >= 0xC000 && address <= 0xDFFF) {
            value = readPrgROM(prgBank[3], address - 0xC000);
        } else if (address >= 0xE000 && address <= 0xFFFF) {
            value = readPrgROM(prgBankCount - 1, address - 0xE000);
        }

        return value;
    }

    private int readPrgBank0(int address) {
        int offset = address - 0x6000;
        if (prgRamAtBank0) {
            if (prgRamEnabled && prgRAM != null && prgRAMSize > 0) {
                return prgRAM[offset % prgRAMSize] & 0xFF;
            }
            return 0;
        }
        return readPrgROM(prgBank[0], offset);
    }

    private int readPrgROM(int bank, int offset) {
        if (prgROM == null || prgBankCount == 0) return 0;
        int effectiveBank = bank % prgBankCount;
        int addr = effectiveBank * 8192 + offset;
        if (addr >= 0 && addr < prgROMSize) {
            return prgROM[addr] & 0xFF;
        }
        return 0;
    }

    @Override
    public void writeCPU(int address, int value) {
        if (address >= 0x6000 && address <= 0x7FFF) {
            if (prgRamAtBank0 && prgRamEnabled && prgRAM != null) {
                prgRAM[(address - 0x6000) % prgRAMSize] = (byte) value;
            }
            return;
        }

        if (address >= 0x8000 && address <= 0x9FFF) {
            commandRegister = value & 0x0F;
            return;
        }

        if (address >= 0xA000 && address <= 0xBFFF) {
            writeParameter(value);
            return;
        }

        if (address >= 0xC000 && address <= 0xDFFF) {
            commandRegister = value & 0x0F;
            return;
        }

        if (address >= 0xE000 && address <= 0xFFFF) {
            writeParameter(value);
        }
    }

    private void writeParameter(int value) {

        switch (commandRegister) {
            case 0:
            case 1:
            case 2:
            case 3:
            case 4:
            case 5:
            case 6:
            case 7:
                chrBank[commandRegister] = value;
                break;

            case 8:
                prgRamAtBank0 = (value & 0x40) != 0;
                prgRamEnabled = (value & 0x80) != 0;
                prgBank[0] = value & 0x3F;
                break;

            case 9:
                prgBank[1] = value & 0x3F;
                break;

            case 0xA:
                prgBank[2] = value & 0x3F;
                break;

            case 0xB:
                prgBank[3] = value & 0x3F;
                break;

            case 0xC:
                int mirror = value & 0x03;
                switch (mirror) {
                    case 0:
                        setMirroring(NESCartridge.MIRROR_VERTICAL);
                        break;
                    case 1:
                        setMirroring(NESCartridge.MIRROR_HORIZONTAL);
                        break;
                    case 2:
                        setMirroring(NESCartridge.MIRROR_ONESCREEN_LO);
                        break;
                    case 3:
                        setMirroring(NESCartridge.MIRROR_ONESCREEN_HI);
                        break;
                }
                break;

            case 0xD:
                irqEnabled = (value & 0x01) != 0;
                irqCounterEnabled = (value & 0x80) != 0;
                irqPending = false;
                break;

            case 0xE:
                irqCounter = (irqCounter & 0xFF00) | (value & 0xFF);
                break;

            case 0xF:
                irqCounter = (irqCounter & 0x00FF) | ((value & 0xFF) << 8);
                break;
        }
    }

    @Override
    public int readCHR(int address) {
        if (address >= 0x2000) return 0;

        int bank = address >> 10;
        int offset = address & 0x3FF;

        if (hasCHRRAM && chrRAM != null) {
            int chrAddr = (chrBank[bank] * 1024 + offset) & (chrRAM.length - 1);
            return chrRAM[chrAddr] & 0xFF;
        } else if (chrROM != null && chrROMSize > 0) {
            int effectiveBank = chrBank[bank] % chrBankCount;
            int chrAddr = effectiveBank * 1024 + offset;
            if (chrAddr < chrROMSize) {
                return chrROM[chrAddr] & 0xFF;
            }
        }
        return 0;
    }

    @Override
    public void writeCHR(int address, int value) {
        if (address >= 0x2000) return;

        if (hasCHRRAM && chrRAM != null) {
            int bank = address >> 10;
            int offset = address & 0x3FF;
            int chrAddr = (chrBank[bank] * 1024 + offset) & (chrRAM.length - 1);
            chrRAM[chrAddr] = (byte) value;
        }
    }

    @Override
    public void cycle() {
        if (irqCounterEnabled) {
            irqCounter = (irqCounter - 1) & 0xFFFF;
            if (irqCounter == 0xFFFF && irqEnabled) {
                irqPending = true;
            }
        }
    }

    @Override
    public boolean isIRQActive() {
        return irqPending;
    }
}
