/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the NES Mapper211 hardware component for Nintendo Entertainment
 *               System.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESMapper;
import jemu.system.nes.NESPPU;

/**
 * NES Mapper 211 - J.Y. Company Type C
 *
 * <p>Nametable handling via handlesNametables() / readNametable() / writeNametable() so the PPU
 * delegates $2000-$2FFF access to this mapper.
 */
public class NESMapper211 extends NESMapper {

    private int prgMode = 0;
    private boolean lastBankSwitch = false;
    private int chrMode = 0;
    private boolean romNTAll = false; // D000 bit 6
    private boolean prgAt6000 = false;

    private int d002 = 0;
    private int outerBank = 0;
    private boolean mmc4Mode = false;

    private final int[] prgBanks = new int[4];
    private int prgMask8k;

    private final int[] chrBankLo = new int[8];
    private final int[] chrBankHi = new int[8];
    private int chrMask1k;

    private final int[] ntBankLo = new int[4];
    private final int[] ntBankHi = new int[4];

    private boolean irqEnabled = false;
    private boolean irqPending = false;
    private int irqSource = 0;
    private int irqDirection = 0;
    private int irqPrescalerMask = 0xFF;
    private int irqPrescaler = 0;
    private int irqCounter = 0;
    private int irqXor = 0;

    private int mulA = 0;
    private int mulB = 0;
    private int accumulator = 0;
    private int testReg = 0;

    private int lastIRQScanline = -1;
    private final int[] mmc4Latch = new int[2];

    // 2KB CIRAM for nametables
    private final byte[] ciram = new byte[2048];

    public NESMapper211(NES nes) {
        super(nes);
    }

    // =========================================================
    //  Tell the PPU we handle nametables ourselves
    // =========================================================
    @Override
    public boolean handlesNametables() {
        return true;
    }

    @Override
    protected void onCartridgeLoaded() {
        prgMask8k = Math.max((prgROMSize / 8192) - 1, 0);
        chrMask1k = (chrROMSize > 0) ? (chrROMSize / 1024) - 1 : 0;
        reset();
    }

    @Override
    public void reset() {
        prgMode = 3;
        lastBankSwitch = false;
        chrMode = 0;
        romNTAll = false;
        prgAt6000 = false;

        d002 = 0;
        outerBank = 0;
        mmc4Mode = false;

        for (int i = 0; i < 4; i++) {
            prgBanks[i] = prgMask8k;
            ntBankLo[i] = 0;
            ntBankHi[i] = 0;
        }

        for (int i = 0; i < 8; i++) {
            chrBankLo[i] = 0;
            chrBankHi[i] = 0;
        }

        irqEnabled = false;
        irqPending = false;
        irqSource = 0;
        irqDirection = 0;
        irqPrescalerMask = 0xFF;
        irqPrescaler = 0;
        irqCounter = 0;
        irqXor = 0;
        lastIRQScanline = -1;

        mulA = 0;
        mulB = 0;
        accumulator = 0;
        testReg = 0;
        mmc4Latch[0] = 0;
        mmc4Latch[1] = 0;

        for (int i = 0; i < ciram.length; i++) ciram[i] = 0;
    }

    // =========================================================
    //  CPU READ
    // =========================================================
    @Override
    public int readCPU(int address) {
        if ((address & 0xF000) == 0x5000 && address < 0x5800) return 0x00;

        if (address >= 0x5800 && address < 0x6000) {
            switch (address & 0xF803) {
                case 0x5800:
                    return (mulA * mulB) & 0xFF;
                case 0x5801:
                    return ((mulA * mulB) >> 8) & 0xFF;
                case 0x5802:
                    return accumulator & 0xFF;
                case 0x5803:
                    return testReg & 0xFF;
                default:
                    return 0xFF;
            }
        }

        if (address >= 0x6000 && address < 0x8000) {
            if (prgAt6000) {
                int bank = get6000Bank() & prgMask8k;
                int offset = (bank * 8192) + (address & 0x1FFF);
                if (offset >= 0 && offset < prgROMSize) return prgROM[offset] & 0xFF;
                return 0xFF;
            }
            if (prgRAM != null) return prgRAM[address & 0x1FFF] & 0xFF;
            return 0xFF;
        }

        if (address >= 0x8000) {
            int bank = resolvePRGBank(address);
            int offset = (bank * 8192) + (address & 0x1FFF);
            if (offset >= 0 && offset < prgROMSize) return prgROM[offset] & 0xFF;
            return 0xFF;
        }

        return 0xFF;
    }

    // =========================================================
    //  CPU WRITE
    // =========================================================
    @Override
    public void writeCPU(int address, int value) {
        if (address >= 0x5800 && address < 0x6000) {
            switch (address & 0xF803) {
                case 0x5800:
                    mulA = value & 0xFF;
                    break;
                case 0x5801:
                    mulB = value & 0xFF;
                    break;
                case 0x5802:
                    accumulator = (accumulator + (value & 0xFF)) & 0xFF;
                    break;
                case 0x5803:
                    accumulator = 0;
                    testReg = value & 0xFF;
                    break;
            }
            return;
        }

        if (address >= 0x6000 && address < 0x8000) {
            if (!prgAt6000 && prgRAM != null) prgRAM[address & 0x1FFF] = (byte) value;
            return;
        }

        if (address >= 0x8000) {
            int reg = (address >> 12) & 0x0F;
            if ((address & 0x0800) == 0 || reg == 0xC) {
                switch (reg) {
                    case 0x8:
                        prgBanks[address & 0x03] = value & 0x7F;
                        break;
                    case 0x9:
                        chrBankLo[address & 0x07] = value & 0xFF;
                        break;
                    case 0xA:
                        chrBankHi[address & 0x07] = value & 0xFF;
                        break;
                    case 0xB:
                        if ((address & 0x04) == 0) ntBankLo[address & 0x03] = value & 0xFF;
                        else ntBankHi[address & 0x03] = value & 0xFF;
                        break;
                    case 0xC:
                        writeIRQ(address, value);
                        break;
                    case 0xD:
                        writeMode(address, value);
                        break;
                }
            }
        }
    }

    // =========================================================
    //  Mode registers ($D000-$D003)
    // =========================================================
    private void writeMode(int address, int value) {
        switch (address & 0x03) {
            case 0:
                prgMode = value & 0x03;
                lastBankSwitch = (value & 0x04) != 0;
                chrMode = (value >> 3) & 0x03;
                romNTAll = (value & 0x40) != 0;
                prgAt6000 = (value & 0x80) != 0;
                break;
            case 1:
                // Mapper 211: nametables always handled via $B000-$B007
                // No setMirroring() call needed
                break;
            case 2:
                d002 = value;
                break;
            case 3:
                outerBank = value & 0x7F;
                mmc4Mode = (value & 0x80) != 0;
                break;
        }
    }

    // =========================================================
    //  PRG Banking
    // =========================================================
    private int resolvePRGBank(int address) {
        int slot = (address >> 13) & 0x03;
        int outerPRG = ((outerBank >> 1) & 0x03) << 5;

        switch (prgMode) {
            case 0:
                {
                    int bankNum = lastBankSwitch ? (prgBanks[3] & 0x1F) : (prgMask8k >> 2);
                    return (outerPRG | ((bankNum << 2) + slot)) & prgMask8k;
                }
            case 1:
                {
                    int bank16 =
                            (slot < 2)
                                    ? (prgBanks[1] & 0x3F)
                                    : (lastBankSwitch ? (prgBanks[3] & 0x3F) : (prgMask8k >> 1));
                    return (outerPRG | ((bank16 << 1) + (slot & 1))) & prgMask8k;
                }
            case 2:
                if (slot == 3 && !lastBankSwitch) return prgMask8k;
                return (outerPRG | (prgBanks[slot] & 0x7F)) & prgMask8k;
            case 3:
            default:
                if (slot == 3 && !lastBankSwitch) return prgMask8k;
                int v = prgBanks[slot] & 0x7F;
                int r = 0;
                for (int i = 0; i < 7; i++) r |= ((v >> i) & 1) << (6 - i);
                return (outerPRG | r) & prgMask8k;
        }
    }

    private int get6000Bank() {
        int v = prgBanks[3] & 0x7F;
        switch (prgMode) {
            case 0:
                return (v << 2) | 3;
            case 1:
                return (v << 1) | 1;
            case 2:
                return v;
            case 3:
                int r = 0;
                for (int i = 0; i < 7; i++) r |= ((v >> i) & 1) << (6 - i);
                return r;
            default:
                return v;
        }
    }

    // =========================================================
    //  CHR Pattern Table ($0000-$1FFF) — via readCHR/writeCHR
    // =========================================================
    @Override
    public int readCHR(int address) {
        address &= 0x1FFF;

        if (hasCHRRAM) {
            return chrRAM[address & (chrRAM.length - 1)] & 0xFF;
        }
        if (chrROM == null || chrROMSize == 0) return 0;

        int slot = (address >> 10) & 0x07;
        int innerBank;

        switch (chrMode) {
            case 0:
                innerBank = (getCHRBankFull(0) << 3) | slot;
                break;
            case 1:
                {
                    int regIdx = (slot < 4) ? 0 : 4;
                    if (mmc4Mode) {
                        int half = (address >> 12) & 1;
                        regIdx = (half * 4) + (mmc4Latch[half] * 2);
                        int tileAddr = address & 0x0FF8;
                        if (tileAddr == 0x0FD8 || tileAddr == 0x1FD8) mmc4Latch[half] = 0;
                        else if (tileAddr == 0x0FE8 || tileAddr == 0x1FE8) mmc4Latch[half] = 1;
                    }
                    innerBank = (getCHRBankFull(regIdx) << 2) | (slot & 3);
                    break;
                }
            case 2:
                {
                    int r2 = slot & 0x06;
                    innerBank = (getCHRBankFull(r2) << 1) | (slot & 1);
                    break;
                }
            case 3:
            default:
                innerBank = getCHRBankFull(slot);
                break;
        }

        int outerCHRBig = (outerBank >> 3) & 0x03;
        boolean largeOuter = (outerBank & 0x20) != 0;
        int finalBank;

        if (largeOuter) {
            finalBank = (outerCHRBig << 9) | (innerBank & 0x1FF);
        } else {
            int c = outerBank & 0x01;
            finalBank = (((outerCHRBig << 1) | c) << 8) | (innerBank & 0xFF);
        }

        return chrROM[((finalBank & chrMask1k) * 1024) + (address & 0x3FF)] & 0xFF;
    }

    @Override
    public void writeCHR(int address, int value) {
        address &= 0x1FFF;
        if (hasCHRRAM && chrRAM != null) {
            chrRAM[address & (chrRAM.length - 1)] = (byte) value;
        }
    }

    private int getCHRBankFull(int index) {
        return ((chrBankHi[index] & 0xFF) << 8) | (chrBankLo[index] & 0xFF);
    }

    // =========================================================
    //  Nametable ($2000-$2FFF) — via readNametable/writeNametable
    //  Called by PPU because handlesNametables() returns true
    // =========================================================
    @Override
    public int readNametable(int address) {
        int ntAddr = address & 0x0FFF;
        int ntSlot = (ntAddr >> 10) & 0x03;
        int offset = ntAddr & 0x03FF;

        int fullNmtBank = ((ntBankHi[ntSlot] & 0xFF) << 8) | (ntBankLo[ntSlot] & 0xFF);

        // Nestopia JY logic for Mapper 211:
        // Use CHR-ROM when D000 bit6 set, or (B00x bit7 XOR D002 bit7) == 1
        boolean useChrRom = romNTAll || (((fullNmtBank ^ d002) & 0x80) != 0);

        if (useChrRom) {
            if (chrROM != null && chrROMSize > 0) {
                int bank = fullNmtBank & chrMask1k;
                return chrROM[(bank * 1024) + offset] & 0xFF;
            }
            return 0;
        }

        int ciramPage = fullNmtBank & 0x01;
        return ciram[(ciramPage * 1024) + offset] & 0xFF;
    }

    @Override
    public void writeNametable(int address, int value) {
        int ntAddr = address & 0x0FFF;
        int ntSlot = (ntAddr >> 10) & 0x03;
        int offset = ntAddr & 0x03FF;

        int fullNmtBank = ((ntBankHi[ntSlot] & 0xFF) << 8) | (ntBankLo[ntSlot] & 0xFF);

        boolean useChrRom = romNTAll || (((fullNmtBank ^ d002) & 0x80) != 0);

        // CHR-ROM is read-only
        if (!useChrRom) {
            int ciramPage = fullNmtBank & 0x01;
            ciram[(ciramPage * 1024) + offset] = (byte) value;
        }
    }

    // =========================================================
    //  IRQ
    // =========================================================
    private void writeIRQ(int address, int value) {
        switch (address & 0xF007) {
            case 0xC000:
                irqEnabled = (value & 0x01) != 0;
                if (!irqEnabled) {
                    irqPending = false;
                    irqPrescaler = 0;
                }
                break;
            case 0xC001:
                irqSource = value & 0x03;
                irqPrescalerMask = (value & 0x04) != 0 ? 0x07 : 0xFF;
                irqDirection = (value >> 6) & 0x03;
                break;
            case 0xC002:
                irqEnabled = false;
                irqPending = false;
                irqPrescaler = 0;
                break;
            case 0xC003:
                irqEnabled = true;
                break;
            case 0xC004:
                irqPrescaler = (value ^ irqXor) & 0xFF;
                break;
            case 0xC005:
                irqCounter = (value ^ irqXor) & 0xFF;
                break;
            case 0xC006:
                irqXor = value & 0xFF;
                break;
        }
    }

    @Override
    public void ppuCycle() {
        if (!irqEnabled || irqDirection == 0 || irqDirection == 3) return;

        if (irqSource == 1) {
            if (nes == null || nes.getPPU() == null) return;
            NESPPU ppu = nes.getPPU();
            if ((ppu.getPpuMask() & 0x18) == 0) return;

            int scanline = ppu.getScanline();
            int cycle = ppu.getCycle();
            int prerender = ppu.isPAL() ? 311 : 261;

            if (scanline > 239 && scanline != prerender) {
                if (scanline == 240 && cycle == 0) lastIRQScanline = -1;
                return;
            }
            if (cycle == 260 && scanline != lastIRQScanline) {
                lastIRQScanline = scanline;
                for (int i = 0; i < 8; i++) clockPrescaler();
            }
        } else if (irqSource == 2) {
            clockPrescaler();
        }
    }

    @Override
    public void cycle() {
        if (!irqEnabled || irqDirection == 0 || irqDirection == 3) return;
        if (irqSource == 0) clockPrescaler();
    }

    private void clockPrescaler() {
        if (irqDirection == 1) {
            irqPrescaler = (irqPrescaler + 1) & 0xFF;
            if ((irqPrescaler & irqPrescalerMask) == 0) clockCounter();
        } else if (irqDirection == 2) {
            irqPrescaler = (irqPrescaler - 1) & 0xFF;
            if ((irqPrescaler & irqPrescalerMask) == irqPrescalerMask) clockCounter();
        }
    }

    private void clockCounter() {
        if (irqDirection == 1) {
            irqCounter = (irqCounter + 1) & 0xFF;
            if (irqCounter == 0) irqPending = true;
        } else if (irqDirection == 2) {
            irqCounter = (irqCounter - 1) & 0xFF;
            if (irqCounter == 0xFF) irqPending = true;
        }
    }

    @Override
    public boolean isIRQActive() {
        return irqPending;
    }
}
