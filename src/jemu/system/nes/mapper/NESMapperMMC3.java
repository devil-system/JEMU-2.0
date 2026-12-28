/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the NES Mapper MMC3 hardware component for Nintendo Entertainment
 *               System.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESCartridge;
import jemu.system.nes.NESMapper;
import jemu.system.nes.NESPPU;

public class NESMapperMMC3 extends NESMapper {

    protected int bankSelect = 0;
    protected int[] banks = new int[8];
    protected boolean prgMode = false;
    protected boolean chrMode = false;

    protected int irqLatch = 0;
    protected int irqCounter = 0;
    protected boolean irqEnabled = false;
    protected boolean irqReload = false;
    protected boolean irqPending = false;

    protected int lastClockScanline = -1;

    public NESMapperMMC3(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        bankSelect = 0;
        prgMode = false;
        chrMode = false;

        banks[0] = 0;
        banks[1] = 2;
        banks[2] = 4;
        banks[3] = 5;
        banks[4] = 6;
        banks[5] = 7;
        banks[6] = 0;
        banks[7] = 1;

        irqLatch = 0;
        irqCounter = 0;
        irqEnabled = false;
        irqReload = false;
        irqPending = false;
        lastClockScanline = -1;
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
            int numBanks = prgROMSize / 8192;

            if (address < 0xA000) {
                bank = prgMode ? (numBanks - 2) : (banks[6] & 0x3F);
            } else if (address < 0xC000) {
                bank = banks[7] & 0x3F;
            } else if (address < 0xE000) {
                bank = prgMode ? (banks[6] & 0x3F) : (numBanks - 2);
            } else {
                bank = numBanks - 1;
            }

            // Bank-Nummer begrenzen
            bank = bank % numBanks;

            int offset = (bank * 8192) + (address & 0x1FFF);
            int value = prgROM[offset] & 0xFF;

            return value;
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
            int reg = ((address >> 12) & 0x6) | (address & 1);

            switch (reg) {
                case 0:
                    bankSelect = value & 0x07;
                    prgMode = (value & 0x40) != 0;
                    chrMode = (value & 0x80) != 0;
                    break;
                case 1:
                    banks[bankSelect] = value;
                    break;
                case 2:
                    setMirroring(
                            (value & 0x01) != 0
                                    ? NESCartridge.MIRROR_HORIZONTAL
                                    : NESCartridge.MIRROR_VERTICAL);
                    break;
                case 3:
                    break;
                case 4:
                    irqLatch = value & 0xFF;
                    break;
                case 5:
                    irqReload = true;
                    irqCounter = 0;
                    break;
                case 6:
                    irqEnabled = false;
                    irqPending = false;
                    break;
                case 7:
                    irqEnabled = true;
                    break;
            }
        }
    }

    @Override
    public int readCHR(int address) {
        if (hasCHRRAM) {
            return chrRAM[address & 0x1FFF] & 0xFF;
        }

        int bank;
        int offset;

        if (!chrMode) {
            if (address < 0x1000) {
                if (address < 0x0800) {
                    bank = banks[0] & 0xFE;
                    offset = (bank * 1024) + (address & 0x07FF);
                } else {
                    bank = banks[1] & 0xFE;
                    offset = (bank * 1024) + (address & 0x07FF);
                }
            } else {
                int subBank = (address - 0x1000) >> 10;
                bank = banks[2 + subBank];
                offset = (bank * 1024) + (address & 0x03FF);
            }
        } else {
            if (address < 0x1000) {
                int subBank = address >> 10;
                bank = banks[2 + subBank];
                offset = (bank * 1024) + (address & 0x03FF);
            } else {
                if (address < 0x1800) {
                    bank = banks[0] & 0xFE;
                    offset = (bank * 1024) + (address & 0x07FF);
                } else {
                    bank = banks[1] & 0xFE;
                    offset = (bank * 1024) + (address & 0x07FF);
                }
            }
        }

        return chrROM[offset % chrROMSize] & 0xFF;
    }

    @Override
    public void writeCHR(int address, int value) {
        if (hasCHRRAM) {
            chrRAM[address & 0x1FFF] = (byte) value;
        }
    }

    @Override
    public void ppuCycle() {
        if (nes == null || nes.getPPU() == null) return;

        NESPPU ppu = nes.getPPU();
        int scanline = ppu.getScanline();
        int cycle = ppu.getCycle();

        if ((ppu.getPpuMask() & 0x18) == 0) {
            return;
        }

        int prerenderScanline = ppu.isPAL() ? 311 : 261;
        if (scanline > 239 && scanline != prerenderScanline) {
            if (scanline == 240 && cycle == 0) {
                lastClockScanline = -1;
            }
            return;
        }

        int bgPatternTable = (ppu.getPpuCtrl() & 0x10) != 0 ? 0x1000 : 0;
        int cyclePos = (bgPatternTable == 0) ? 260 : 324;

        if (cycle == cyclePos && scanline != lastClockScanline) {
            lastClockScanline = scanline;
            clockIRQ();
        }
    }

    @Override
    public void cycle() {}

    protected void clockIRQ() {
        if (irqCounter == 0 || irqReload) {
            irqCounter = irqLatch;
            irqReload = false;
        } else {
            irqCounter--;
        }

        if (irqCounter == 0 && irqEnabled) {
            irqPending = true;
        }
    }

    @Override
    public boolean isIRQActive() {
        return irqPending;
    }
}
