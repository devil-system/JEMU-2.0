/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Big-endian N64 bus: RDRAM, SP/PIF memory, cartridge, MMIO and DMA engines.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.n64;

import java.util.Arrays;
import jemu.core.device.memory.Memory;

/** Big-endian N64 bus: RDRAM, SP/PIF memory, cartridge, MMIO and DMA engines. */
public final class N64Memory extends Memory {
    private final transient jemu.core.device.VideoBusActivity boardSP =
            new jemu.core.device.VideoBusActivity();
    /** SP DMA bytes: positive RDRAM-to-SP, negative SP-to-RDRAM. */
    public jemu.core.device.VideoBusActivity getBoardSPActivity() {
        return boardSP;
    }

    private static final boolean INSTANT_DP = Boolean.getBoolean("jemu.n64.instantDP");
    public static final int RDRAM_SIZE = 8 * MB;
    public static final int MI_SP = 1, MI_SI = 2, MI_AI = 4, MI_VI = 8, MI_PI = 16, MI_DP = 32;
    private final byte[] rdram = new byte[RDRAM_SIZE],
            spMem = new byte[0x2000],
            pifRam = new byte[0x40];
    private final int[] spInstructions = new int[1024];
    private final byte[] sram = new byte[0x8000], eeprom = new byte[0x800];
    private final int[] vi = new int[14],
            sp = new int[8],
            dp = new int[8],
            ai = new int[6],
            pi = new int[13],
            si = new int[7];
    private final long[] aiWriteCount = new long[6];
    private final int[] aiLastNonzero = new int[6];
    private final int[][] rdramRegs = new int[4][10];
    private final int[] ri = new int[8];
    private final int[] pifTx = new int[5],
            pifRx = new int[5],
            pifTxLength = new int[5],
            pifRxLength = new int[5];
    private byte[] rom = new byte[0], pifRom = new byte[0];
    private int eepromSize = 0x200;
    private int miMode, miInterrupt, miMask;
    private boolean saveDirty;
    private volatile long siReadCount, siWriteCount, pifCommandCount, piDmaCount;
    private volatile long piCartReadCount, piCartWriteCount;
    private int piLastDram, piLastCart, piLastLength;
    private boolean piLastCartToRam;
    private volatile long aiDmaCount, aiCompletedCount;
    private int aiCurrentAddress, aiCurrentLength, aiCurrentCycles, aiCurrentTotalCycles;
    private int aiQueuedAddress, aiQueuedLength, aiQueuedCycles;
    private int dpInterruptCycles;
    private int aiFrequency = 33600;
    private boolean pal;
    private int dmaWriteContext, lastLowWriteContext, lastLowWriteAddress, lastLowWriteValue;
    private long lowWriteCount;
    private N64Controller controller;
    private N64RDP rdp;
    private N64RSP rsp;

    public N64Memory() {
        super("N64 memory", 32);
        Arrays.fill(sram, (byte) 0xff);
        Arrays.fill(eeprom, (byte) 0xff);
    }

    public void setController(N64Controller c) {
        controller = c;
    }

    public void setRDP(N64RDP value) {
        rdp = value;
    }

    public void setRSP(N64RSP value) {
        rsp = value;
    }

    public void setROM(byte[] image) {
        rom = normalizeROM(image);
    }

    public byte[] getROM() {
        return rom;
    }

    public void setPifROM(byte[] image) {
        pifRom = image == null ? new byte[0] : image.clone();
    }

    public byte[] getPifROM() {
        return pifRom;
    }

    public byte[] getRDRAM() {
        return rdram;
    }

    public byte[] getPifRam() {
        return pifRam;
    }

    byte[] getSPMemory() {
        return spMem;
    }

    int[] getSPInstructions() {
        return spInstructions;
    }

    private void updateSPInstruction(int a) {
        a = 0x1000 | (a & 0xffc);
        spInstructions[(a & 0xfff) >>> 2] =
                ((spMem[a] & 255) << 24)
                        | ((spMem[a + 1] & 255) << 16)
                        | ((spMem[a + 2] & 255) << 8)
                        | (spMem[a + 3] & 255);
    }

    public byte[] getSRAM() {
        return sram;
    }

    public byte[] getEEPROM() {
        return eeprom;
    }

    public boolean isSaveDirty() {
        return saveDirty;
    }

    public void clearSaveDirty() {
        saveDirty = false;
    }

    public void setEEPROMSize(int size) {
        if (size != 0x200 && size != 0x800)
            throw new IllegalArgumentException("N64 EEPROM must be 4 or 16 Kbit");
        eepromSize = size;
    }

    public int getEEPROMSize() {
        return eepromSize;
    }

    public void loadSRAM(byte[] data) {
        System.arraycopy(data, 0, sram, 0, Math.min(data.length, sram.length));
    }

    public void loadEEPROM(byte[] data) {
        System.arraycopy(data, 0, eeprom, 0, Math.min(data.length, eeprom.length));
    }

    public void setCicSeed(int seed) {
        int word = ((seed & 255) << 8) | 0x3f;
        pifRam[0x24] = (byte) (word >>> 24);
        pifRam[0x25] = (byte) (word >>> 16);
        pifRam[0x26] = (byte) (word >>> 8);
        pifRam[0x27] = (byte) word;
    }

    public int getVI(int i) {
        return i >= 0 && i < vi.length ? vi[i] : 0;
    }

    public void setVICurrent(int line) {
        vi[4] = line & 0x3ff;
    }

    int getRdpCoverage16(int address) {
        return rdp == null ? 7 : rdp.coverage16(address);
    }

    public int getPI(int i) {
        return i >= 0 && i < pi.length ? pi[i] : 0;
    }

    public long getPIDmaCount() {
        return piDmaCount;
    }

    public long getPICartReadCount() {
        return piCartReadCount;
    }

    public long getPICartWriteCount() {
        return piCartWriteCount;
    }

    public int getPILastDram() {
        return piLastDram;
    }

    public int getPILastCart() {
        return piLastCart;
    }

    public int getPILastLength() {
        return piLastLength;
    }

    public boolean isPILastCartToRam() {
        return piLastCartToRam;
    }

    public int getAI(int i) {
        return i >= 0 && i < ai.length ? ai[i] : 0;
    }

    public long getAIDmaCount() {
        return aiDmaCount;
    }

    public long getAICompletedCount() {
        return aiCompletedCount;
    }

    public long getAIWriteCount(int i) {
        return i >= 0 && i < aiWriteCount.length ? aiWriteCount[i] : 0;
    }

    public int getAILastNonzero(int i) {
        return i >= 0 && i < aiLastNonzero.length ? aiLastNonzero[i] : 0;
    }

    public int getAIFrequency() {
        return aiFrequency;
    }

    public int getCyclesUntilAIEvent() {
        return aiCurrentCycles > 0 ? aiCurrentCycles : Integer.MAX_VALUE;
    }

    public int getCyclesUntilDPEvent() {
        return dpInterruptCycles > 0 ? dpInterruptCycles : Integer.MAX_VALUE;
    }

    public int getAIPlaybackAddress() {
        if ((ai[3] & 0x40000000) == 0 || aiCurrentLength < 4 || aiCurrentTotalCycles <= 0)
            return -1;
        long elapsed = aiCurrentTotalCycles - aiCurrentCycles,
                offset = ((long) aiCurrentLength * elapsed / aiCurrentTotalCycles) & ~3L;
        if (offset > aiCurrentLength - 4L) offset = aiCurrentLength - 4L;
        return (aiCurrentAddress + (int) offset) & 0x007ffffc;
    }

    public int getSP(int i) {
        return i >= 0 && i < sp.length ? sp[i] : 0;
    }

    public int getDP(int i) {
        return i >= 0 && i < dp.length ? dp[i] : 0;
    }

    public int getSI(int i) {
        return i >= 0 && i < si.length ? si[i] : 0;
    }

    public long getSIReadCount() {
        return siReadCount;
    }

    public long getSIWriteCount() {
        return siWriteCount;
    }

    public long getPifCommandCount() {
        return pifCommandCount;
    }

    public int getMIInterrupt() {
        return miInterrupt;
    }

    public int getMIMask() {
        return miMask;
    }

    public long getLowWriteCount() {
        return lowWriteCount;
    }

    public int getLastLowWriteContext() {
        return lastLowWriteContext;
    }

    public int getLastLowWriteAddress() {
        return lastLowWriteAddress;
    }

    public int getLastLowWriteValue() {
        return lastLowWriteValue;
    }

    public boolean isInterruptPending() {
        return (miInterrupt & miMask) != 0;
    }

    public void raiseInterrupt(int bit) {
        miInterrupt |= bit;
    }

    public void clearInterrupt(int bit) {
        miInterrupt &= ~bit;
    }

    void scheduleDPInterrupt(int cycles) {
        if (INSTANT_DP) {
            raiseInterrupt(MI_DP);
            return;
        }
        dpInterruptCycles = Math.max(1, cycles);
        // GCLK, PIPE_BUSY and CMD_BUSY stay asserted until the DP event.
        dp[3] |= 0x68;
        dp[6] = 0x00ffffff;
    }

    public void setPAL(boolean value) {
        pal = value;
    }

    @Override
    public void reset() {
        Arrays.fill(rdram, (byte) 0);
        Arrays.fill(spMem, (byte) 0);
        Arrays.fill(spInstructions, 0);
        Arrays.fill(pifRam, (byte) 0);
        Arrays.fill(vi, 0);
        Arrays.fill(sp, 0);
        Arrays.fill(dp, 0);
        Arrays.fill(ai, 0);
        Arrays.fill(aiWriteCount, 0);
        Arrays.fill(aiLastNonzero, 0);
        Arrays.fill(pi, 0);
        Arrays.fill(si, 0);
        Arrays.fill(pifTx, -1);
        Arrays.fill(pifRx, -1);
        Arrays.fill(pifTxLength, 0);
        Arrays.fill(pifRxLength, 0);
        for (int[] chip : rdramRegs) Arrays.fill(chip, 0);
        Arrays.fill(ri, 0);
        miMode = miInterrupt = miMask = 0;
        piCartReadCount =
                piCartWriteCount =
                        siReadCount =
                                siWriteCount =
                                        pifCommandCount =
                                                piDmaCount =
                                                        aiDmaCount =
                                                                aiCompletedCount =
                                                                        lowWriteCount = 0;
        piLastDram = piLastCart = piLastLength = 0;
        piLastCartToRam = false;
        dmaWriteContext = lastLowWriteContext = lastLowWriteAddress = lastLowWriteValue = 0;
        aiCurrentAddress =
                aiCurrentLength =
                        aiCurrentCycles =
                                aiCurrentTotalCycles =
                                        aiQueuedAddress =
                                                aiQueuedLength =
                                                        aiQueuedCycles = dpInterruptCycles = 0;
        aiFrequency = 33600;
        sp[4] = 1;
        dp[3] = 0xa8;
        dp[6] = 0x00ffffff;
        ri[0] = 0x0e;
        ri[1] = 0x40;
        putRdramWord(0x318, RDRAM_SIZE);
        putRdramWord(0x3f0, RDRAM_SIZE);
    }

    private void recordLowWrite(int address, int value) {
        if (address < 0x40) {
            lowWriteCount++;
            lastLowWriteContext = dmaWriteContext;
            lastLowWriteAddress = address;
            lastLowWriteValue = value;
        }
    }

    private void putRdramWord(int address, int value) {
        rdram[address] = (byte) (value >>> 24);
        rdram[address + 1] = (byte) (value >>> 16);
        rdram[address + 2] = (byte) (value >>> 8);
        rdram[address + 3] = (byte) value;
    }

    private static int physical(int a) {
        return a & 0x1fffffff;
    }

    @Override
    public int readByte(int address) {
        int a = physical(address);
        if (a < rdram.length) return rdram[a] & 255;
        if (a >= 0x03f00000 && a < 0x04000000) return readRegisterByte(a);
        if (a >= 0x04000000 && a < 0x04002000) return spMem[a - 0x04000000] & 255;
        if (a >= 0x04040000 && a < 0x04900000) return readRegisterByte(a);
        if (a >= 0x08000000 && a < 0x08008000) return sram[a - 0x08000000] & 255;
        if (a >= 0x10000000 && a - 0x10000000 < rom.length) return rom[a - 0x10000000] & 255;
        if (a >= 0x1fc00000 && a - 0x1fc00000 < pifRom.length) return pifRom[a - 0x1fc00000] & 255;
        if (a >= 0x1fc007c0 && a < 0x1fc00800) return pifRam[a - 0x1fc007c0] & 255;
        return 0;
    }

    @Override
    public int writeByte(int address, int value) {
        int a = physical(address);
        value &= 255;
        if (a < rdram.length) {
            recordLowWrite(a, value);
            rdram[a] = (byte) value;
        } else if (a >= 0x03f00000 && a < 0x04000000) writeRegisterByte(a, value);
        else if (a >= 0x04000000 && a < 0x04002000) writeSPByte(a, value);
        else if (a >= 0x04040000 && a < 0x04900000) writeRegisterByte(a, value);
        else if (a >= 0x08000000 && a < 0x08008000) {
            sram[a - 0x08000000] = (byte) value;
            saveDirty = true;
        } else if (a >= 0x1fc007c0 && a < 0x1fc00800) {
            int pifIndex = a - 0x1fc007c0;
            pifRam[pifIndex] = (byte) value;
            if (pifIndex == 63) processPifCommands();
        }
        return value;
    }

    private int readRegisterByte(int a) {
        int v = readRegister32(a & ~3);
        return (v >>> ((3 - (a & 3)) * 8)) & 255;
    }

    private void writeRegisterByte(int a, int value) {
        int base = a & ~3, old = readRegister32(base), sh = (3 - (a & 3)) * 8;
        writeRegister32(base, (old & ~(255 << sh)) | (value << sh));
    }

    public int readRegister32(int a) {
        if (a >= 0x03f00000 && a < 0x04000000) {
            int chip = (a >>> 13) & 3, index = (a & 0x3ff) >>> 2;
            if (index == 0x80) return 0;
            return index < 10 ? rdramRegs[chip][index] : 0;
        }
        int block = a & 0xffff0000, i = (a & 0xffff) >>> 2;
        switch (block) {
            case 0x04040000:
                if (i == 7) {
                    int value = sp[7];
                    sp[7] = 1;
                    return value;
                }
                return i < sp.length ? sp[i] : 0;
            case 0x04080000:
                return i == 0 && rsp != null ? rsp.getPC() : 0;
            case 0x04100000:
                if (i == 4) return 0x00ffffff;
                return i < dp.length ? dp[i] : 0;
            case 0x04300000:
                if (i == 0) return miMode;
                if (i == 1) return 0x02020102;
                if (i == 2) return miInterrupt;
                if (i == 3) return miMask;
                return 0;
            case 0x04400000:
                return i < vi.length ? vi[i] : 0;
            case 0x04500000:
                if (i == 1) return aiRemainingLength();
                return i < ai.length ? ai[i] : 0;
            case 0x04600000:
                if (i == 0) return pi[0] & 0x00fffffe;
                if (i == 1) return pi[1] & 0xfffffffe;
                if (i == 2 || i == 3) return 0x7f;
                return i < pi.length ? pi[i] : 0;
            case 0x04700000:
                if (i == 3) return 0x14;
                if (i == 4) return 0x00063634;
                return i < ri.length ? ri[i] : 0;
            case 0x04800000:
                return i < si.length ? si[i] : 0;
            default:
                return 0;
        }
    }

    public void writeRegister32(int a, int v) {
        if (a >= 0x03f00000 && a < 0x04000000) {
            int chip = (a >>> 13) & 3, index = (a & 0x3ff) >>> 2;
            if (index < 10) rdramRegs[chip][index] = v;
            return;
        }
        int block = a & 0xffff0000, i = (a & 0xffff) >>> 2;
        switch (block) {
            case 0x04040000:
                if (i < sp.length) {
                    if (i == 4) spStatus(v);
                    else if (i == 7) sp[7] = 0;
                    else {
                        sp[i] = v;
                        if (i == 2) spDma(true);
                        else if (i == 3) spDma(false);
                    }
                }
                break;
            case 0x04080000:
                if (i == 0 && rsp != null) rsp.setPC(v);
                break;
            case 0x04100000:
                if (i < dp.length) {
                    if (i == 3) dpStatus(v);
                    else if (i == 0) {
                        if ((dp[3] & 0x400) == 0) dp[0] = v & 0x00fffff8;
                        dp[3] |= 0x400;
                    } else if (i == 1) {
                        dp[1] = v & 0x00fffff8;
                        if ((dp[3] & 0x400) != 0) {
                            dp[2] = dp[0];
                            dp[3] &= ~0x400;
                        }
                        if ((dp[3] & 2) == 0 && rdp != null) dp[2] = rdp.process(dp[2], dp[1]);
                    }
                }
                break;
            case 0x04300000:
                if (i == 0) writeMIMode(v);
                else if (i == 3) writeMIMask(v);
                break;
            case 0x04400000:
                if (i < vi.length) {
                    if (i == 4) clearInterrupt(MI_VI);
                    else vi[i] = v;
                }
                break;
            case 0x04500000:
                if (i < ai.length) writeAI(i, v);
                break;
            case 0x04600000:
                if (i < pi.length) {
                    if (i == 4) piStatus(v);
                    else {
                        pi[i] = v;
                        if (i == 2) piDma(false, v);
                        else if (i == 3) piDma(true, v);
                    }
                }
                break;
            case 0x04700000:
                if (i < ri.length) ri[i] = v;
                break;
            case 0x04800000:
                if (i < si.length) {
                    if (i == 6) {
                        si[6] &= ~0x1000;
                        clearInterrupt(MI_SI);
                    } else {
                        si[i] = v;
                        if (i == 1) siDma(true);
                        else if (i == 4) siDma(false);
                    }
                }
                break;
            default:
                break;
        }
    }

    private void writeMIMode(int v) {
        miMode = (miMode & ~0x7f) | (v & 0x7f);
        if ((v & 0x80) != 0) miMode &= ~0x80;
        if ((v & 0x100) != 0) miMode |= 0x80;
        if ((v & 0x200) != 0) miMode &= ~0x100;
        if ((v & 0x400) != 0) miMode |= 0x100;
        if ((v & 0x800) != 0) clearInterrupt(MI_DP);
        if ((v & 0x1000) != 0) miMode &= ~0x200;
        if ((v & 0x2000) != 0) miMode |= 0x200;
    }

    private void writeMIMask(int v) {
        for (int bit = 0; bit < 6; bit++) {
            int clear = 1 << (bit * 2), set = 2 << (bit * 2);
            if ((v & clear) != 0) miMask &= ~(1 << bit);
            if ((v & set) != 0) miMask |= 1 << bit;
        }
    }

    private void dpStatus(int v) {
        if ((v & 1) != 0) dp[3] &= ~1;
        if ((v & 2) != 0) dp[3] |= 1;
        if ((v & 4) != 0) {
            dp[3] &= ~2;
            if (dp[2] < dp[1] && rdp != null) dp[2] = rdp.process(dp[2], dp[1]);
        }
        if ((v & 8) != 0) dp[3] |= 2;
        if ((v & 16) != 0) dp[3] &= ~4;
        if ((v & 32) != 0) dp[3] |= 4;
        if ((v & 64) != 0) {
            dp[3] &= ~0x10;
            dp[7] = 0;
        }
        if ((v & 128) != 0) {
            dp[3] &= ~0x20;
            dp[6] = 0;
        }
        if ((v & 256) != 0) {
            dp[3] &= ~0x40;
            dp[5] = 0;
        }
        if ((v & 512) != 0) dp[4] = 0;
    }

    private void spStatus(int v) {
        if ((v & 1) != 0) {
            sp[4] &= ~1;
            if (rsp != null) rsp.setHalted(false);
        }
        if ((v & 2) != 0) {
            sp[4] |= 1;
            if (rsp != null) rsp.setHalted(true);
        }
        if ((v & 4) != 0) sp[4] &= ~2;
        if ((v & 8) != 0) clearInterrupt(MI_SP);
        if ((v & 16) != 0) raiseInterrupt(MI_SP);
        if ((v & 32) != 0) sp[4] &= ~0x20;
        if ((v & 64) != 0) sp[4] |= 0x20;
        if ((v & 128) != 0) sp[4] &= ~0x40;
        if ((v & 256) != 0) sp[4] |= 0x40;
        for (int n = 0; n < 8; n++) {
            int clear = 1 << (9 + n * 2), set = 1 << (10 + n * 2), flag = 1 << (7 + n);
            if ((v & clear) != 0) sp[4] &= ~flag;
            if ((v & set) != 0) sp[4] |= flag;
        }
    }

    public int readSPByte(int address) {
        return spMem[address & 0x1fff] & 255;
    }

    public void writeSPByte(int address, int value) {
        spMem[address & 0x1fff] = (byte) value;
        if ((address & 0x1000) != 0) updateSPInstruction(address);
    }

    public int readSPWord(int address) {
        return (readSPByte(address) << 24)
                | (readSPByte(address + 1) << 16)
                | (readSPByte(address + 2) << 8)
                | readSPByte(address + 3);
    }

    public int readRSPRegister(int index) {
        return index == 7
                ? readRegister32(0x0404001c)
                : index < 8 ? sp[index] : index < 16 ? dp[index - 8] : 0;
    }

    public void writeRSPRegister(int index, int value) {
        if (index < 8) writeRegister32(0x04040000 + (index << 2), value);
        else if (index < 16) writeRegister32(0x04100000 + ((index - 8) << 2), value);
    }

    public void rspBreak() {
        sp[4] |= 3;
        if ((sp[4] & 0x40) != 0) raiseInterrupt(MI_SP);
    }

    private void spDma(boolean toSp) {
        int reg = sp[toSp ? 2 : 3],
                bank = sp[0] & 0x1000,
                mem = sp[0] & 0xff8,
                dram = sp[1] & 0x7ffff8;
        int len = ((reg & 0xfff) | 7) + 1,
                count = ((reg >>> 12) & 0xff) + 1,
                skip = (reg >>> 20) & 0xff8;
        sp[4] |= 4;
        sp[6] = 1;
        int initialDram = dram;
        int oldContext = dmaWriteContext;
        if (!toSp) dmaWriteContext = 2;
        for (int row = 0; row < count; row++) {
            int rowDram = (initialDram + row * (len + skip)) & 0x7fffff;
            for (int n = 0; n < len; n++) {
                int spAddress = bank | ((mem + row * len + n) & 0xfff);
                if (toSp) spMem[spAddress] = (byte) readByte(rowDram + n);
                else writeByte(rowDram + n, spMem[spAddress]);
            }
        }
        if (toSp && bank != 0)
            for (int row = 0; row < count; row++)
                for (int n = 0; n < len; n += 4) updateSPInstruction(mem + row * len + n);
        dmaWriteContext = oldContext;
        boardSP.transfer(toSp ? count * len : -count * len);
        mem = (mem + count * len) & 0xfff;
        dram = (initialDram + count * (len + skip)) & 0x7fffff;
        sp[0] = bank | mem;
        sp[1] = dram;
        sp[2] = sp[3] = 0xff8;
        sp[4] &= ~4;
        sp[6] = 0;
        sp[4] &= ~4;
    }

    private void piStatus(int value) {
        if ((value & 1) != 0) pi[4] = 0;
        if ((value & 2) != 0) {
            pi[4] &= ~8;
            clearInterrupt(MI_PI);
        }
    }

    private void writeAI(int index, int value) {
        aiWriteCount[index]++;
        if (value != 0) aiLastNonzero[index] = value;
        if (index == 0) {
            ai[0] = value & 0x00fffff8;
            return;
        }
        if (index == 1) {
            ai[1] = value & 0x0003fff8;
            if (ai[1] != 0) pushAI();
            return;
        }
        if (index == 2) {
            ai[2] = value & 1;
            return;
        }
        if (index == 3) {
            clearInterrupt(MI_AI);
            return;
        }
        if (index == 4) {
            ai[4] = value & 0x3fff;
            long viClock = pal ? 49_656_530L : 48_681_812L;
            aiFrequency = (int) (viClock / (1L + ai[4]));
            return;
        }
        if (index == 5) ai[5] = value & 15;
    }

    private int aiDuration(int length) {
        long rate = Math.max(1, aiFrequency), cycles = (length * R4300i.CLOCK) / (rate * 4L);
        return (int) Math.max(1, Math.min(Integer.MAX_VALUE, cycles));
    }

    private void pushAI() {
        int address = ai[0] & 0x00fffff8, length = ai[1] & 0x0003fff8, cycles = aiDuration(length);
        if ((ai[3] & 0x40000000) == 0) {
            aiCurrentAddress = address;
            aiCurrentLength = length;
            aiCurrentCycles = aiCurrentTotalCycles = cycles;
            ai[3] |= 0x40000000;
            aiDmaCount++;
            raiseInterrupt(MI_AI);
        } else if ((ai[3] & 0x80000000) == 0) {
            aiQueuedAddress = address;
            aiQueuedLength = length;
            aiQueuedCycles = cycles;
            ai[3] |= 0x80000000;
            aiDmaCount++;
        }
    }

    private int aiRemainingLength() {
        if ((ai[3] & 0x40000000) == 0 || aiCurrentTotalCycles <= 0) return 0;
        return (int) (((long) aiCurrentLength * aiCurrentCycles / aiCurrentTotalCycles) & ~7L);
    }

    public void tick() {
        // A single cycle can finish at most one DMA. Retain AI-before-DP order.
        if (aiCurrentCycles > 0 && --aiCurrentCycles == 0) completeAI();
        if (dpInterruptCycles > 0) advanceDP(1);
    }

    public void tick(int cycles) {
        if (cycles <= 0) return;
        advanceAI(cycles);
        advanceDP(cycles);
    }

    private void advanceAI(int cycles) {
        while (cycles > 0 && aiCurrentCycles > 0) {
            int advance = Math.min(cycles, aiCurrentCycles);
            aiCurrentCycles -= advance;
            cycles -= advance;
            if (aiCurrentCycles == 0) completeAI();
        }
    }

    private void advanceDP(int cycles) {
        if (dpInterruptCycles <= 0) return;
        dpInterruptCycles -= Math.min(cycles, dpInterruptCycles);
        if (dpInterruptCycles == 0) {
            dp[3] &= ~0x68;
            dp[6] = 0;
            raiseInterrupt(MI_DP);
        }
    }

    private void completeAI() {
        aiCompletedCount++;
        if ((ai[3] & 0x80000000) != 0) {
            aiCurrentAddress = aiQueuedAddress;
            aiCurrentLength = aiQueuedLength;
            aiCurrentCycles = aiCurrentTotalCycles = aiQueuedCycles;
            aiQueuedAddress = aiQueuedLength = aiQueuedCycles = 0;
            ai[3] &= ~0x80000000;
            raiseInterrupt(MI_AI);
        } else {
            aiCurrentAddress = aiCurrentLength = aiCurrentTotalCycles = 0;
            ai[3] &= ~0x40000000;
        }
    }

    private void piDma(boolean cartToRam, int lengthValue) {
        int dram = pi[0] & 0x7ffffe,
                cart = pi[1] & 0x1ffffffe,
                len = (lengthValue & 0x00ffffff) + 1;
        if (len >= 0x7f && (len & 1) != 0) len++;
        if (cartToRam && len <= 0x80) len -= dram & 7;
        piDmaCount++;
        if (cartToRam) piCartReadCount++;
        else piCartWriteCount++;
        piLastDram = dram;
        piLastCart = cart;
        piLastLength = len;
        piLastCartToRam = cartToRam;
        int oldContext = dmaWriteContext;
        dmaWriteContext = 3;
        if (cartToRam) {
            for (int n = 0; n < len; n++) writeByte(dram + n, readByte(cart + n));
        } else {
            for (int n = 0; n < len; n++) writeByte(cart + n, readByte(dram + n));
        }
        dmaWriteContext = oldContext;
        pi[0] = (dram + len + 7) & ~7;
        pi[1] = (cart + len + 1) & ~1;
        pi[4] = (pi[4] & ~3) | 8;
        raiseInterrupt(MI_PI);
    }

    private void siDma(boolean pifToRam) {
        int dram = si[0] & 0x7ffff8;
        if (pifToRam) {
            siReadCount++;
            updatePifChannels();
            int oldContext = dmaWriteContext;
            dmaWriteContext = 4;
            for (int i = 0; i < 64; i++) writeByte(dram + i, pifRam[i]);
            dmaWriteContext = oldContext;
        } else {
            siWriteCount++;
            for (int i = 0; i < 64; i++) pifRam[i] = (byte) readByte(dram + i);
            processPifCommands();
        }
        si[6] = (si[6] & ~3) | 0x1000;
        raiseInterrupt(MI_SI);
    }

    private void processPifCommands() {
        int command = pifRam[63] & 255;
        if ((command & 1) != 0) {
            setupPifChannels();
            command &= ~1;
        }
        if ((command & 2) != 0) {
            Arrays.fill(pifTx, -1);
            Arrays.fill(pifRx, -1);
            command &= ~2;
        }
        if ((command & 8) != 0) command &= ~8;
        if ((command & 0x20) != 0) command = 0x80;
        pifRam[63] = (byte) command;
    }

    private void setupPifChannels() {
        Arrays.fill(pifTx, -1);
        Arrays.fill(pifRx, -1);
        int pos = 0, channel = 0;
        while (pos < 63 && channel < 5) {
            int marker = pifRam[pos] & 255;
            if (marker == 0) {
                pos++;
                channel++;
                continue;
            }
            if (marker == 0xff) {
                pos++;
                continue;
            }
            if (marker == 0xfe) break;
            if (marker == 0xfd) {
                pos++;
                channel++;
                continue;
            }
            // A few retail PIF command blocks contain a stray descriptor byte
            // directly in front of the end marker (notably Indiana Jones).  The
            // PIF skips that byte; treating it as a channel corrupts all following
            // channel offsets and leaves the game waiting for controller setup.
            if (pos + 1 < 64 && (pifRam[pos + 1] & 255) == 0xfe) {
                pos++;
                continue;
            }
            if (pos + 1 >= 63) break;
            int tx = marker & 0x3f,
                    rx = pifRam[pos + 1] & 0x3f,
                    txStart = pos + 2,
                    rxStart = txStart + tx;
            if (rxStart > 63 || rxStart + rx > 64) break;
            pifTx[channel] = txStart;
            pifRx[channel] = rxStart;
            pifTxLength[channel] = tx;
            pifRxLength[channel] = rx;
            pos = rxStart + rx;
            channel++;
        }
    }

    private void updatePifChannels() {
        for (int channel = 0; channel < 5; channel++) {
            int txStart = pifTx[channel], rxStart = pifRx[channel];
            if (txStart < 0 || rxStart < 0) continue;
            int descriptor = txStart - 2;
            pifRam[descriptor] &= 0x3f;
            pifRam[descriptor + 1] &= 0x3f;
            if (channel == 0 && pifTxLength[channel] > 0 && controller != null) {
                pifCommandCount++;
                controller.command(
                        pifRam, pifRam[txStart] & 255, txStart, rxStart, pifRxLength[channel]);
            } else if (channel == 4 && pifTxLength[channel] > 0) {
                pifCommandCount++;
                processCartridgeJoybus(txStart, rxStart, pifRxLength[channel]);
            } else pifRam[descriptor + 1] |= (byte) 0x80;
        }
    }

    private void processCartridgeJoybus(int txStart, int rxStart, int rxLength) {
        int cmd = pifRam[txStart] & 255;
        if (cmd == 0 || cmd == 0xff) {
            putPif(rxStart, 0);
            putPif(rxStart + 1, eepromSize == 0x800 ? 0xc0 : 0x80);
            putPif(rxStart + 2, 0);
        } else if (cmd == 4 && txStart + 1 < pifRam.length) {
            int block = pifRam[txStart + 1] & 255, base = (block * 8) & (eepromSize - 1);
            for (int i = 0; i < 8 && i < rxLength; i++) putPif(rxStart + i, eeprom[base + i]);
        } else if (cmd == 5 && txStart + 9 < pifRam.length) {
            int block = pifRam[txStart + 1] & 255, base = (block * 8) & (eepromSize - 1);
            for (int i = 0; i < 8; i++) eeprom[base + i] = pifRam[txStart + 2 + i];
            saveDirty = true;
            putPif(rxStart, 0);
        }
    }

    private void putPif(int index, int value) {
        if (index >= 0 && index < pifRam.length) pifRam[index] = (byte) value;
    }

    public int read16(int a) {
        int p = physical(a);
        if (p >= 0 && p + 1 < rdram.length) return ((rdram[p] & 255) << 8) | (rdram[p + 1] & 255);
        return (readByte(a) << 8) | readByte(a + 1);
    }

    public int read32(int a) {
        int p = physical(a);
        if (p >= 0 && p + 3 < rdram.length)
            return ((rdram[p] & 255) << 24)
                    | ((rdram[p + 1] & 255) << 16)
                    | ((rdram[p + 2] & 255) << 8)
                    | (rdram[p + 3] & 255);
        if ((p >= 0x03f00000 && p < 0x04000000) || (p >= 0x04040000 && p < 0x04900000))
            return readRegister32(p & ~3);
        return (readByte(a) << 24)
                | (readByte(a + 1) << 16)
                | (readByte(a + 2) << 8)
                | readByte(a + 3);
    }

    public long read64(int a) {
        int p = physical(a);
        if (p >= 0 && p + 7 < rdram.length)
            return ((long)
                                    (((rdram[p] & 255) << 24)
                                            | ((rdram[p + 1] & 255) << 16)
                                            | ((rdram[p + 2] & 255) << 8)
                                            | (rdram[p + 3] & 255))
                            << 32)
                    | ((((long) (rdram[p + 4] & 255)) << 24)
                            | ((rdram[p + 5] & 255L) << 16)
                            | ((rdram[p + 6] & 255L) << 8)
                            | (rdram[p + 7] & 255L));
        return ((long) read32(a) << 32) | (read32(a + 4) & 0xffffffffL);
    }

    public void write16(int a, int v) {
        int p = physical(a);
        if (p >= 0 && p + 1 < rdram.length) {
            recordLowWrite(p, v);
            rdram[p] = (byte) (v >>> 8);
            rdram[p + 1] = (byte) v;
            return;
        }
        writeByte(a, v >>> 8);
        writeByte(a + 1, v);
    }

    public void write32(int a, int v) {
        int p = physical(a);
        if (p >= 0 && p + 3 < rdram.length) {
            recordLowWrite(p, v);
            rdram[p] = (byte) (v >>> 24);
            rdram[p + 1] = (byte) (v >>> 16);
            rdram[p + 2] = (byte) (v >>> 8);
            rdram[p + 3] = (byte) v;
            return;
        }
        if ((p & 0xffff0000) >= 0x04040000 && (p & 0xffff0000) < 0x04900000) {
            writeRegister32(p, v);
            return;
        }
        writeByte(a, v >>> 24);
        writeByte(a + 1, v >>> 16);
        writeByte(a + 2, v >>> 8);
        writeByte(a + 3, v);
    }

    public void write64(int a, long v) {
        write32(a, (int) (v >>> 32));
        write32(a + 4, (int) v);
    }

    @Override
    public byte[] getDirectMemoryArray(int a, int len) {
        a = physical(a);
        return a >= 0 && len >= 0 && a <= rdram.length - len ? rdram : null;
    }

    @Override
    public int getDirectMemoryOffset(int a, int len) {
        return getDirectMemoryArray(a, len) == null ? -1 : physical(a);
    }

    public static byte[] normalizeROM(byte[] source) {
        if (source == null || source.length < 4)
            throw new IllegalArgumentException("N64 ROM is too small");
        byte[] out = source.clone();
        int magic =
                ((out[0] & 255) << 24)
                        | ((out[1] & 255) << 16)
                        | ((out[2] & 255) << 8)
                        | (out[3] & 255);
        if (magic == 0x37804012) {
            for (int i = 0; i + 1 < out.length; i += 2) {
                byte t = out[i];
                out[i] = out[i + 1];
                out[i + 1] = t;
            }
        } else if (magic == 0x40123780) {
            for (int i = 0; i + 3 < out.length; i += 4) {
                byte x = out[i], y = out[i + 1];
                out[i] = out[i + 3];
                out[i + 1] = out[i + 2];
                out[i + 2] = y;
                out[i + 3] = x;
            }
        } else if (magic != 0x80371240)
            throw new IllegalArgumentException(
                    "Unknown N64 ROM byte order: 0x" + Integer.toHexString(magic));
        return out;
    }
}
