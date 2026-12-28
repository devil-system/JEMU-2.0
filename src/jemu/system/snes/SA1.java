/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Nintendo SA-1: a second 65C816, its ROM mapper and the cartridge-side
 *               I-RAM/BW-RAM bus.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.snes;

import jemu.core.cpu.W65C816;
import jemu.core.device.memory.Memory;

/**
 * Nintendo SA-1: a second 65C816, its ROM mapper and the cartridge-side I-RAM/BW-RAM bus. This
 * deliberately keeps the processor on a separate bus: routing it through SNESMemory would expose
 * PPU/CPU registers that the SA-1 cannot access and would recursively re-enter the cartridge
 * mapper.
 */
final class SA1 {
    private static final int IRAM_SIZE = 0x800;

    private final SNESMemory memory;
    private final W65C816 cpu;
    private final SA1Bus bus;
    private final byte[] iram = new byte[IRAM_SIZE];

    // CCNT / SCNT communication state.
    private boolean resetAsserted;
    private boolean waitAsserted;
    private boolean sa1IrqPending;
    private boolean sa1DmaIrqPending;
    private boolean sa1NmiPending;
    private boolean sa1IrqEnabled;
    private boolean sa1DmaIrqEnabled;
    private boolean sa1TimerIrqEnabled;
    private boolean sa1NmiEnabled;
    private boolean snesIrqPending;
    private boolean snesIrqEnabled;
    private boolean snesCcdmaIrqEnabled;
    private int messageToSa1;
    private int messageToSnes;
    private int sa1ResetVector;
    private int sa1NmiVector;
    private int sa1IrqVector;
    private int snesNmiVector;
    private int snesIrqVector;
    private boolean snesNmiVectorFromIo;
    private boolean snesIrqVectorFromIo;

    // SA-1 MMC registers. Each base describes a 1 MiB ROM area.
    private final int[] hiromBase = {0, 0x100000, 0x200000, 0x300000};
    private final int[] loromBase = {0, 0x100000, 0x200000, 0x300000};
    private int snesBwramBase;
    private int sa1BwramBase;
    private boolean sa1BwramBitmap;
    private boolean bwramBitmapTwoBit;
    // SBWE ($2226) controls SNES-side BW-RAM writes, while CBWE ($2227)
    // controls writes performed by the SA-1 CPU.  They are independent
    // hardware latches; sharing one flag makes a CBWE write accidentally
    // revoke the SNES CPU's access.
    private boolean snesBwramWriteEnabled;
    private boolean sa1BwramWriteEnabled;
    private int bwramWriteProtectedSize;
    // The SNES timing loop can split a master-clock interval at an odd
    // boundary (for an IRQ, HDMA, or dot event).  SA-1 runs at MCLK / 2, so
    // retain that one master clock rather than silently dropping it.
    private int sa1MasterClockRemainder;
    private int sa1CyclesRemainder;
    private int bwramWaitCycles;
    private final boolean[] snesIramWriteEnabled = new boolean[8];
    private final boolean[] sa1IramWriteEnabled = new boolean[8];

    // SA-1 H/V timer ($2210-$2215, $2302-$2305).
    private int timerHTicks, timerV;
    private int timerMode, timerIrqMode;
    private int timerHCompare, timerVCompare;
    private int timerLatchedH, timerLatchedV;
    private boolean timerIrqPending;

    // Normal SA-1 DMA ($2230-$2239).  RPG uses this path for its worker and
    // graphics buffers even before it needs character conversion DMA.
    private int dmaControl;
    private int dmaSourceAddress;
    private int dmaDestinationAddress;
    private int dmaCount;
    private boolean dmaActive;
    private boolean dmaWaitCycle;

    // Character-conversion DMA.  Type 1 supplies converted tiles through an
    // SNES DMA read from banks $40-$4F; type 2 accepts bitmap rows via BRF.
    private int ccdmaBitplanes;
    private int ccdmaWidthTiles;
    private final int[] bitmapPixels = new int[16];
    private int ccdmaState; // 0=idle, 1=type1-delay, 2=type1-active, 3=type2
    private int ccdmaBufferIndex, ccdmaRowsCopied, ccdmaBytesRemaining, ccdmaNextTile;
    private boolean ccdmaTransferInProgress;
    private boolean characterConversionIrqPending;

    // Variable-length bit-data reader ($2258-$225B / $230C-$230D).
    private int varlenBitStartAddress;
    private int varlenBitData;
    private int varlenBitsRemaining;

    // SA-1 arithmetic unit ($2250-$2254 / $2306-$230B).
    private int arithmeticControl;
    private int arithmeticA;
    private int arithmeticB;
    private long arithmeticResult;
    private boolean arithmeticOverflow;

    SA1(SNESMemory memory) {
        this.memory = memory;
        bus = new SA1Bus();
        cpu = new W65C816(10_738_636);
        cpu.setMemoryDevice(bus);
        reset();
    }

    void reset() {
        for (int i = 0; i < iram.length; i++) iram[i] = 0;
        resetAsserted = true;
        waitAsserted = false;
        sa1IrqPending = sa1DmaIrqPending = sa1NmiPending = false;
        sa1IrqEnabled = sa1DmaIrqEnabled = sa1TimerIrqEnabled = sa1NmiEnabled = false;
        snesIrqPending = snesIrqEnabled = snesCcdmaIrqEnabled = false;
        messageToSa1 = messageToSnes = 0;
        sa1ResetVector = sa1NmiVector = sa1IrqVector = 0;
        snesNmiVector = snesIrqVector = 0;
        snesNmiVectorFromIo = snesIrqVectorFromIo = false;
        hiromBase[0] = loromBase[0] = 0;
        hiromBase[1] = loromBase[1] = 0x100000;
        hiromBase[2] = loromBase[2] = 0x200000;
        hiromBase[3] = loromBase[3] = 0x300000;
        snesBwramBase = sa1BwramBase = 0;
        sa1BwramBitmap = false;
        bwramBitmapTwoBit = false;
        snesBwramWriteEnabled = sa1BwramWriteEnabled = false;
        bwramWriteProtectedSize = 1 << 23;
        sa1MasterClockRemainder = 0;
        sa1CyclesRemainder = 0;
        bwramWaitCycles = 0;
        for (int i = 0; i < 8; i++) snesIramWriteEnabled[i] = sa1IramWriteEnabled[i] = false;
        timerHTicks = timerV = timerMode = timerIrqMode = 0;
        timerHCompare = timerVCompare = timerLatchedH = timerLatchedV = 0;
        timerIrqPending = false;
        dmaControl = dmaSourceAddress = dmaDestinationAddress = dmaCount = 0;
        dmaActive = dmaWaitCycle = false;
        ccdmaBitplanes = 8;
        ccdmaWidthTiles = 1;
        ccdmaState = ccdmaBufferIndex = ccdmaRowsCopied = ccdmaBytesRemaining = ccdmaNextTile = 0;
        ccdmaTransferInProgress = characterConversionIrqPending = false;
        for (int i = 0; i < bitmapPixels.length; i++) bitmapPixels[i] = 0;
        varlenBitStartAddress = varlenBitData = varlenBitsRemaining = 0;
        arithmeticControl = arithmeticA = arithmeticB = 0;
        arithmeticResult = 0;
        arithmeticOverflow = false;
        cpu.reset();
        cpu.setIRQ(false);
    }

    /** Run the SA-1 at MCLK/2. Called from the SNES master-clock path. */
    void tick(int masterCycles) {
        int accumulatedMasterCycles = Math.max(0, masterCycles) + sa1MasterClockRemainder;
        int sa1Cycles = accumulatedMasterCycles >>> 1;
        sa1MasterClockRemainder = accumulatedMasterCycles & 1;
        int spentWaitCycles = Math.min(sa1Cycles, bwramWaitCycles);
        bwramWaitCycles -= spentWaitCycles;
        int budget = (sa1Cycles - spentWaitCycles) + sa1CyclesRemainder;
        sa1CyclesRemainder = 0;
        tickTimer(sa1Cycles);
        if (budget <= 0) {
            tickDma(sa1Cycles);
            sa1CyclesRemainder = budget;
            return;
        }
        if (resetAsserted || waitAsserted || cpuHaltedForDma()) {
            tickDma(sa1Cycles);
            return;
        }

        cpu.setIRQ(
                (sa1IrqEnabled && sa1IrqPending)
                        || (sa1TimerIrqEnabled && timerIrqPending)
                        || (sa1DmaIrqEnabled && sa1DmaIrqPending));
        if (sa1NmiEnabled && sa1NmiPending) {
            cpu.triggerNMI();
            sa1NmiPending = false;
        }
        while (budget > 0) {
            long before = cpu.getCycles();
            cpu.execute();
            int used = (int) Math.max(1, cpu.getCycles() - before);
            budget -= used;
        }
        tickDma(sa1Cycles);
        // Do not throw a partial instruction away.  Its overshoot is carried
        // into the following master-clock slice just like the reference's
        // CPU clock budget.
        if (budget < 0) sa1CyclesRemainder = budget;
    }

    /**
     * A normal SA-1 DMA owns the coprocessor bus when either DMA priority is selected or the source
     * is ROM. This matches the SA-1 DMA arbitration used by JGenesis.
     */
    private boolean cpuHaltedForDma() {
        return dmaActive && (((dmaControl & 0x40) != 0) || (dmaControl & 0x03) == 0);
    }

    boolean snesIrq() {
        return (snesIrqEnabled && snesIrqPending)
                || (snesCcdmaIrqEnabled && characterConversionIrqPending);
    }

    W65C816 getCPU() {
        return cpu;
    }

    /**
     * Immediately after reset the SA-1 firmware waits for the SNES to place its first command in
     * shared I-RAM. Delivering an edge-triggered SNES NMI in that narrow interval can enter a
     * BW-RAM task table before the bootstrap code has installed it (notably in Daisenryaku Expert
     * WWII).
     */
    boolean isWaitingForBootstrapCommand() {
        return !resetAsserted && !waitAsserted && (iram[0] & 0xFF) == 0;
    }

    int snesRead(int bank, int offset) {
        int eb = bank & 0xFF;
        if (((eb <= 0x3F) || (eb >= 0x80 && eb <= 0xBF)) && offset == 0x2300) {
            return (snesIrqPending ? 0x80 : 0)
                    | (snesIrqVectorFromIo ? 0x40 : 0)
                    | (characterConversionIrqPending ? 0x20 : 0)
                    | (snesNmiVectorFromIo ? 0x10 : 0)
                    | (messageToSnes & 0x0F);
        }
        if (((eb <= 0x3F) || (eb >= 0x80 && eb <= 0xBF)) && offset >= 0x3000 && offset <= 0x37FF) {
            return iram[offset & 0x7FF] & 0xFF;
        }
        if (((eb <= 0x3F) || (eb >= 0x80 && eb <= 0xBF)) && offset >= 0x6000 && offset <= 0x7FFF) {
            return readBwram(snesBwramBase | (offset & 0x1FFF));
        }
        if (eb >= 0x40 && eb <= 0x4F) {
            if (ccdmaTransferInProgress) return nextCcdmaByte();
            return readBwram((eb << 16) | offset);
        }
        if (isRomAddress(eb, offset)) {
            if (eb == 0x00 && offset == 0xFFEA && snesNmiVectorFromIo) return snesNmiVector & 0xFF;
            if (eb == 0x00 && offset == 0xFFEB && snesNmiVectorFromIo) return snesNmiVector >>> 8;
            if (eb == 0x00 && offset == 0xFFEE && snesIrqVectorFromIo) return snesIrqVector & 0xFF;
            if (eb == 0x00 && offset == 0xFFEF && snesIrqVectorFromIo) return snesIrqVector >>> 8;
            return readRom(mapRom(eb, offset));
        }
        return -1;
    }

    boolean snesWrite(int bank, int offset, int value) {
        int eb = bank & 0xFF;
        value &= 0xFF;
        if (((eb <= 0x3F) || (eb >= 0x80 && eb <= 0xBF)) && offset >= 0x2200 && offset <= 0x22FF) {
            writeSnesRegister(offset, value);
            return true;
        }
        if (((eb <= 0x3F) || (eb >= 0x80 && eb <= 0xBF)) && offset >= 0x3000 && offset <= 0x37FF) {
            int iramAddress = offset & 0x7FF;
            if (snesIramWriteEnabled[iramAddress >>> 8]) iram[iramAddress] = (byte) value;
            return true;
        }
        if (((eb <= 0x3F) || (eb >= 0x80 && eb <= 0xBF)) && offset >= 0x6000 && offset <= 0x7FFF) {
            writeSnesBwram(snesBwramBase | (offset & 0x1FFF), value);
            return true;
        }
        if (eb >= 0x40 && eb <= 0x4F) {
            writeSnesBwram((eb << 16) | offset, value);
            return true;
        }
        return false;
    }

    private void writeSnesRegister(int offset, int value) {
        switch (offset) {
            case 0x2200:
                {
                    boolean oldReset = resetAsserted;
                    if ((value & 0x80) != 0) sa1IrqPending = true;
                    if ((value & 0x10) != 0) sa1NmiPending = true;
                    waitAsserted = (value & 0x40) != 0;
                    resetAsserted = (value & 0x20) != 0;
                    messageToSa1 = value & 0x0F;
                    if (oldReset && !resetAsserted) cpu.reset();
                    break;
                }
            case 0x2201:
                snesIrqEnabled = (value & 0x80) != 0;
                snesCcdmaIrqEnabled = (value & 0x20) != 0;
                break;
            case 0x2202:
                if ((value & 0x80) != 0) snesIrqPending = false;
                if ((value & 0x20) != 0) characterConversionIrqPending = false;
                break;
            case 0x2203:
                sa1ResetVector = (sa1ResetVector & 0xFF00) | value;
                break;
            case 0x2204:
                sa1ResetVector = (sa1ResetVector & 0x00FF) | (value << 8);
                break;
            case 0x2205:
                sa1NmiVector = (sa1NmiVector & 0xFF00) | value;
                break;
            case 0x2206:
                sa1NmiVector = (sa1NmiVector & 0x00FF) | (value << 8);
                break;
            case 0x2207:
                sa1IrqVector = (sa1IrqVector & 0xFF00) | value;
                break;
            case 0x2208:
                sa1IrqVector = (sa1IrqVector & 0x00FF) | (value << 8);
                break;
            case 0x2220:
                setRomBank(0, value);
                break;
            case 0x2221:
                setRomBank(1, value);
                break;
            case 0x2222:
                setRomBank(2, value);
                break;
            case 0x2223:
                setRomBank(3, value);
                break;
            case 0x2224:
                snesBwramBase = (value & 0x1F) << 13;
                break;
            case 0x2226:
                snesBwramWriteEnabled = (value & 0x80) != 0;
                break;
            case 0x2228:
                bwramWriteProtectedSize = 1 << (8 + (value & 0x0F));
                break;
            case 0x2229:
                for (int i = 0; i < 8; i++) snesIramWriteEnabled[i] = (value & (1 << i)) != 0;
                break;
            case 0x2231:
                writeCdma(value);
                break;
            case 0x2230:
            case 0x2232:
            case 0x2233:
            case 0x2234:
            case 0x2235:
            case 0x2236:
            case 0x2237:
            case 0x2238:
            case 0x2239:
                writeDmaRegister(offset, value);
                break;
            default:
                break;
        }
    }

    private void startDma() {
        if ((dmaControl & 0x20) != 0) {
            startCcdma();
            return;
        }
        if (dmaCount == 0) dmaCount = 0x10000;
        dmaActive = true;
        dmaWaitCycle = false;
    }

    private void writeDmaRegister(int offset, int value) {
        switch (offset) {
            case 0x2230:
                dmaControl = value;
                break;
            case 0x2232:
                dmaSourceAddress = (dmaSourceAddress & 0xFFFF00) | value;
                break;
            case 0x2233:
                dmaSourceAddress = (dmaSourceAddress & 0xFF00FF) | (value << 8);
                break;
            case 0x2234:
                dmaSourceAddress = (dmaSourceAddress & 0x00FFFF) | (value << 16);
                break;
            case 0x2235:
                dmaDestinationAddress = (dmaDestinationAddress & 0xFFFF00) | value;
                break;
            case 0x2236:
                dmaDestinationAddress = (dmaDestinationAddress & 0xFF00FF) | (value << 8);
                if ((dmaControl & 0x80) != 0
                        && ((dmaControl & 0x20) != 0 || (dmaControl & 0x04) == 0)) startDma();
                break;
            case 0x2237:
                dmaDestinationAddress = (dmaDestinationAddress & 0x00FFFF) | (value << 16);
                if ((dmaControl & 0x80) != 0 && (dmaControl & 0x24) == 0x04) startDma();
                break;
            case 0x2238:
                dmaCount = (dmaCount & 0xFF00) | value;
                break;
            case 0x2239:
                dmaCount = (dmaCount & 0x00FF) | (value << 8);
                break;
            default:
                break;
        }
    }

    private void tickDma(int cycles) {
        while (cycles-- > 0) {
            if (dmaActive) tickNormalDma();
            if (ccdmaState == 1 && --ccdmaBytesRemaining == 0) startCcdmaType1();
        }
    }

    private void tickNormalDma() {
        if (dmaWaitCycle) {
            dmaWaitCycle = false;
            return;
        }
        int sourceDevice = dmaControl & 3;
        int value;
        switch (sourceDevice) {
            case 1:
                value = readBwram(dmaSourceAddress);
                break;
            case 2:
                value = iram[dmaSourceAddress & 0x7FF] & 0xFF;
                break;
            case 0:
            default:
                value =
                        readRom(
                                mapRom(
                                        (dmaSourceAddress >>> 16) & 0xFF,
                                        dmaSourceAddress & 0xFFFF));
                break;
        }
        if ((dmaControl & 0x04) == 0) {
            iram[dmaDestinationAddress & 0x7FF] = (byte) value;
        } else {
            // SA-1 DMA writes directly to BW-RAM.  It is not subject to the
            // CPU-side CBWE/BWPA protection gate (JGenesis' DMA path also
            // writes the backing RAM directly).
            writeBwramDma(dmaDestinationAddress, value);
        }
        dmaSourceAddress = (dmaSourceAddress + 1) & 0xFFFFFF;
        dmaDestinationAddress = (dmaDestinationAddress + 1) & 0xFFFFFF;
        if (--dmaCount == 0) {
            dmaActive = false;
            sa1DmaIrqPending = true;
        } else if (sourceDevice != 0 || (dmaControl & 0x04) != 0) {
            dmaWaitCycle = true;
        }
    }

    private void writeCdma(int value) {
        switch (value & 3) {
            case 1:
                ccdmaBitplanes = 4;
                break;
            case 2:
            case 3:
                ccdmaBitplanes = 2;
                break;
            default:
                ccdmaBitplanes = 8;
                break;
        }
        ccdmaWidthTiles = Math.min(32, 1 << ((value >>> 2) & 7));
        if ((value & 0x80) != 0 && ccdmaState != 0) ccdmaState = 0;
    }

    private int ccdmaTileSize() {
        return ccdmaBitplanes << 3;
    }

    private void startCcdma() {
        if ((dmaControl & 0x10) == 0) {
            ccdmaState = 3;
            ccdmaBufferIndex = ccdmaRowsCopied = 0;
        } else {
            ccdmaState = 1;
            ccdmaBytesRemaining = ccdmaTileSize();
        }
    }

    private void startCcdmaType1() {
        copyCcdmaType1Tile(0, 0);
        ccdmaState = 2;
        ccdmaBufferIndex = 0;
        ccdmaBytesRemaining = ccdmaTileSize();
        ccdmaNextTile = 1;
        characterConversionIrqPending = true;
    }

    private int nextCcdmaByte() {
        if (ccdmaState != 2) return 0;
        int tileSize = ccdmaTileSize();
        int base = (dmaDestinationAddress & ccdmaDestinationMask()) + ccdmaBufferIndex * tileSize;
        int value = iram[(base + tileSize - ccdmaBytesRemaining) & 0x7FF] & 0xFF;
        if (--ccdmaBytesRemaining == 0) {
            ccdmaBufferIndex = 1 - ccdmaBufferIndex;
            copyCcdmaType1Tile(ccdmaBufferIndex, ccdmaNextTile++);
            ccdmaBytesRemaining = tileSize;
        }
        return value;
    }

    private void copyCcdmaType1Tile(int bufferIndex, int tileNumber) {
        int bitplanes = ccdmaBitplanes;
        int pixelsPerByte = 8 / bitplanes;
        int pixelMask = bitplanes == 8 ? 0xFF : (1 << bitplanes) - 1;
        int sourceBase = (dmaSourceAddress & memory.sramMask & ccdmaSourceMask());
        int destinationBase =
                (dmaDestinationAddress & ccdmaDestinationMask()) + bufferIndex * ccdmaTileSize();
        int sourceTile =
                sourceBase
                        + (tileNumber & (ccdmaWidthTiles - 1)) * bitplanes
                        + (tileNumber / ccdmaWidthTiles) * ccdmaTileSize() * ccdmaWidthTiles;
        for (int line = 0; line < 8; line++) {
            int sourceLine = sourceTile + line * bitplanes * ccdmaWidthTiles;
            int destinationLine = destinationBase + 2 * line;
            for (int pixel = 0; pixel < 8; pixel++) {
                int packed = readBwram(sourceLine + pixel / pixelsPerByte);
                int shift = bitplanes == 2 ? 2 * (pixel & 3) : bitplanes == 4 ? 4 * (pixel & 1) : 0;
                int colour = (packed >>> shift) & pixelMask;
                int outShift = 7 - pixel;
                for (int plane = 0; plane < bitplanes; plane += 2) {
                    int a = (destinationLine + 8 * plane) & 0x7FF;
                    int b = (a + 1) & 0x7FF;
                    iram[a] =
                            (byte)
                                    ((iram[a] & ~(1 << outShift))
                                            | (((colour >>> plane) & 1) << outShift));
                    iram[b] =
                            (byte)
                                    ((iram[b] & ~(1 << outShift))
                                            | (((colour >>> (plane + 1)) & 1) << outShift));
                }
            }
        }
    }

    private int ccdmaSourceMask() {
        int shift =
                Integer.numberOfTrailingZeros(ccdmaBitplanes)
                        + Integer.numberOfTrailingZeros(ccdmaWidthTiles)
                        + 3;
        return ~((1 << shift) - 1);
    }

    private int ccdmaDestinationMask() {
        return ~((1 << (Integer.numberOfTrailingZeros(ccdmaBitplanes) + 4)) - 1);
    }

    private void writeBrf(int offset, int value) {
        int index = offset & 15;
        bitmapPixels[index] = value & (ccdmaBitplanes == 2 ? 3 : ccdmaBitplanes == 4 ? 15 : 255);
        if ((index & 7) == 7 && ccdmaState == 3) convertCcdmaType2(index & 8);
    }

    private void convertCcdmaType2(int baseIndex) {
        int base =
                (dmaDestinationAddress & 0x7FF)
                        + ccdmaBufferIndex * ccdmaTileSize()
                        + 2 * ccdmaRowsCopied;
        for (int pixel = 0; pixel < 8; pixel++) {
            int colour = bitmapPixels[baseIndex + pixel];
            int shift = 7 - pixel;
            for (int plane = 0; plane < ccdmaBitplanes; plane += 2) {
                int a = (base + 8 * plane) & 0x7FF;
                int b = (a + 1) & 0x7FF;
                iram[a] = (byte) ((iram[a] & ~(1 << shift)) | (((colour >>> plane) & 1) << shift));
                iram[b] =
                        (byte)
                                ((iram[b] & ~(1 << shift))
                                        | (((colour >>> (plane + 1)) & 1) << shift));
            }
        }
        ccdmaRowsCopied = (ccdmaRowsCopied + 1) & 7;
        if (ccdmaRowsCopied == 0) ccdmaBufferIndex = 1 - ccdmaBufferIndex;
    }

    private void startVarlen() {
        int address = mapRom((varlenBitStartAddress >>> 16) & 0xFF, varlenBitStartAddress & 0xFFFF);
        varlenBitData = readRom(address) | (readRom(address + 1) << 8);
        varlenBitStartAddress = (varlenBitStartAddress + 2) & 0xFFFFFF;
        varlenBitsRemaining = 16;
    }

    private void advanceVarlen(int value) {
        if (varlenBitsRemaining == 0) return;
        int shift = (value & 15) == 0 ? 16 : value & 15;
        varlenBitData >>>= shift;
        varlenBitsRemaining -= shift;
        if (varlenBitsRemaining < 16) {
            int address =
                    mapRom((varlenBitStartAddress >>> 16) & 0xFF, varlenBitStartAddress & 0xFFFF);
            varlenBitData |=
                    (readRom(address) | (readRom(address + 1) << 8)) << varlenBitsRemaining;
            varlenBitStartAddress = (varlenBitStartAddress + 2) & 0xFFFFFF;
            varlenBitsRemaining += 16;
        }
    }

    void notifySnesDmaStart(int sourceAddress) {
        ccdmaTransferInProgress =
                ccdmaState == 2 && sourceAddress >= 0x400000 && sourceAddress < 0x500000;
    }

    void notifySnesDmaEnd() {
        ccdmaTransferInProgress = false;
    }

    private void setRomBank(int index, int value) {
        int base = (value & 7) << 20;
        hiromBase[index] = base;
        loromBase[index] = (value & 0x80) != 0 ? base : (index << 20);
    }

    private boolean isRomAddress(int bank, int offset) {
        return offset >= 0x8000 && ((bank <= 0x3F) || (bank >= 0x80 && bank <= 0xBF))
                || bank >= 0xC0;
    }

    private int mapRom(int bank, int offset) {
        if (bank <= 0x1F) return loromBase[0] | (offset & 0x7FFF) | ((bank & 0x1F) << 15);
        if (bank <= 0x3F) return loromBase[1] | (offset & 0x7FFF) | ((bank & 0x1F) << 15);
        if (bank >= 0x80 && bank <= 0x9F)
            return loromBase[2] | (offset & 0x7FFF) | ((bank & 0x1F) << 15);
        if (bank >= 0xA0 && bank <= 0xBF)
            return loromBase[3] | (offset & 0x7FFF) | ((bank & 0x1F) << 15);
        int group = (bank - 0xC0) >>> 4;
        return hiromBase[group & 3] | (((bank & 0x0F) << 16) | offset);
    }

    private int readRom(int address) {
        if (memory.rom == null || memory.romSize == 0) return 0;
        return memory.rom[SNESMemory.mirrorAddr(address, memory.romSize)] & 0xFF;
    }

    private int readBwram(int address) {
        if (memory.sramSize == 0) return 0;
        return memory.sram[address & memory.sramMask] & 0xFF;
    }

    private void writeSnesBwram(int address, int value) {
        if (memory.sramSize == 0) return;
        int a = address & memory.sramMask;
        if (snesBwramWriteEnabled || a >= bwramWriteProtectedSize) {
            memory.sram[a] = (byte) value;
            memory.sramDirty = true;
        }
    }

    /** SA-1's 8 KB BMAP window; CBWE/BWPA apply to this projected view. */
    private void writeSa1BwramMapped(int address, int value) {
        if (memory.sramSize == 0) return;
        int a = address & memory.sramMask;
        if (sa1BwramWriteEnabled || a >= bwramWriteProtectedSize) {
            memory.sram[a] = (byte) value;
            memory.sramDirty = true;
        }
    }

    /**
     * Banks $40-$4F are the SA-1's direct full BW-RAM view. Kirby uses this view for the protected
     * worker tables while CBWE is clear; CBWE controls the projected BMAP window, not this direct
     * bus mapping.
     */
    private void writeSa1BwramFull(int address, int value) {
        if (memory.sramSize == 0) return;
        memory.sram[address & memory.sramMask] = (byte) value;
        memory.sramDirty = true;
    }

    private void writeBwramDma(int address, int value) {
        if (memory.sramSize == 0) return;
        memory.sram[address & memory.sramMask] = (byte) value;
        memory.sramDirty = true;
    }

    private final class SA1Bus extends Memory {
        SA1Bus() {
            super("SA-1 bus", 0x1000000);
        }

        @Override
        public int readByte(int address) {
            int bank = (address >>> 16) & 0xFF;
            int offset = address & 0xFFFF;
            if (isRomAddress(bank, offset)) {
                if (bank == 0 && offset == 0xFFFC) return sa1ResetVector & 0xFF;
                if (bank == 0 && offset == 0xFFFD) return sa1ResetVector >>> 8;
                if (bank == 0 && offset == 0xFFEA) return sa1NmiVector & 0xFF;
                if (bank == 0 && offset == 0xFFEB) return sa1NmiVector >>> 8;
                if (bank == 0 && offset == 0xFFEE) return sa1IrqVector & 0xFF;
                if (bank == 0 && offset == 0xFFEF) return sa1IrqVector >>> 8;
                return readRom(mapRom(bank, offset));
            }
            if (((bank <= 0x3F) || (bank >= 0x80 && bank <= 0xBF))
                    && (offset < 0x0800 || (offset >= 0x3000 && offset <= 0x37FF))) {
                return iram[offset & 0x7FF] & 0xFF;
            }
            if (((bank <= 0x3F) || (bank >= 0x80 && bank <= 0xBF))
                    && offset >= 0x2300
                    && offset <= 0x230F) {
                return readSa1Register(offset);
            }
            if (((bank <= 0x3F) || (bank >= 0x80 && bank <= 0xBF))
                    && offset >= 0x6000
                    && offset <= 0x7FFF) {
                bwramWaitCycles++;
                int bwramAddress = sa1BwramBase | (offset & 0x1FFF);
                return sa1BwramBitmap
                        ? readBwramBitmap(bwramAddress)
                        : readBwram((sa1BwramBase & 0x3E000) | (offset & 0x1FFF));
            }
            if (bank >= 0x40 && bank <= 0x4F) {
                bwramWaitCycles++;
                return readBwram((bank << 16) | offset);
            }
            if (bank >= 0x60 && bank <= 0x6F) {
                bwramWaitCycles++;
                return readBwramBitmap((bank << 16) | offset);
            }
            return 0;
        }

        @Override
        public int writeByte(int address, int value) {
            int bank = (address >>> 16) & 0xFF;
            int offset = address & 0xFFFF;
            value &= 0xFF;
            if (((bank <= 0x3F) || (bank >= 0x80 && bank <= 0xBF))
                    && offset >= 0x2200
                    && offset <= 0x22FF) {
                writeSa1Register(offset, value);
            } else if (((bank <= 0x3F) || (bank >= 0x80 && bank <= 0xBF))
                    && (offset < 0x0800 || (offset >= 0x3000 && offset <= 0x37FF))) {
                int iramAddress = offset & 0x7FF;
                if (sa1IramWriteEnabled[iramAddress >>> 8]) iram[iramAddress] = (byte) value;
            } else if (((bank <= 0x3F) || (bank >= 0x80 && bank <= 0xBF))
                    && offset >= 0x6000
                    && offset <= 0x7FFF) {
                bwramWaitCycles++;
                int bwramAddress = sa1BwramBase | (offset & 0x1FFF);
                if (sa1BwramBitmap) writeBwramBitmap(bwramAddress, value);
                else writeSa1BwramMapped((sa1BwramBase & 0x3E000) | (offset & 0x1FFF), value);
            } else if (bank >= 0x40 && bank <= 0x4F) {
                bwramWaitCycles++;
                writeSa1BwramFull((bank << 16) | offset, value);
            } else if (bank >= 0x60 && bank <= 0x6F) {
                bwramWaitCycles++;
                writeBwramBitmap((bank << 16) | offset, value);
            }
            return value;
        }
    }

    private int readSa1Register(int offset) {
        switch (offset) {
            case 0x2301:
                return (sa1IrqPending ? 0x80 : 0)
                        | (timerIrqPending ? 0x40 : 0)
                        | (sa1DmaIrqPending ? 0x20 : 0)
                        | (sa1NmiPending ? 0x10 : 0)
                        | messageToSa1;
            case 0x2302:
                timerLatchedH = timerHTicks >>> 1;
                timerLatchedV = timerV;
                return timerLatchedH & 0xFF;
            case 0x2303:
                return (timerLatchedH >>> 8) & 0xFF;
            case 0x2304:
                return timerLatchedV & 0xFF;
            case 0x2305:
                return (timerLatchedV >>> 8) & 0xFF;
            case 0x2306:
                return (int) arithmeticResult & 0xFF;
            case 0x2307:
                return (int) (arithmeticResult >>> 8) & 0xFF;
            case 0x2308:
                return (int) (arithmeticResult >>> 16) & 0xFF;
            case 0x2309:
                return (int) (arithmeticResult >>> 24) & 0xFF;
            case 0x230A:
                return (int) (arithmeticResult >>> 32) & 0xFF;
            case 0x230B:
                return arithmeticOverflow ? 0x80 : 0;
            case 0x230C:
                return varlenBitData & 0xFF;
            case 0x230D:
                return (varlenBitData >>> 8) & 0xFF;
            default:
                return 0;
        }
    }

    private void writeSa1Register(int offset, int value) {
        switch (offset) {
            case 0x2209:
                if ((value & 0x80) != 0) snesIrqPending = true;
                snesIrqVectorFromIo = (value & 0x40) != 0;
                snesNmiVectorFromIo = (value & 0x10) != 0;
                messageToSnes = value & 0x0F;
                break;
            case 0x220A:
                sa1IrqEnabled = (value & 0x80) != 0;
                sa1TimerIrqEnabled = (value & 0x40) != 0;
                sa1DmaIrqEnabled = (value & 0x20) != 0;
                sa1NmiEnabled = (value & 0x10) != 0;
                break;
            case 0x220B:
                if ((value & 0x80) != 0) sa1IrqPending = false;
                if ((value & 0x40) != 0) timerIrqPending = false;
                if ((value & 0x20) != 0) sa1DmaIrqPending = false;
                if ((value & 0x10) != 0) sa1NmiPending = false;
                break;
            case 0x220C:
                snesNmiVector = (snesNmiVector & 0xFF00) | value;
                break;
            case 0x220D:
                snesNmiVector = (snesNmiVector & 0x00FF) | (value << 8);
                break;
            case 0x220E:
                snesIrqVector = (snesIrqVector & 0xFF00) | value;
                break;
            case 0x220F:
                snesIrqVector = (snesIrqVector & 0x00FF) | (value << 8);
                break;
            case 0x2225:
                sa1BwramBase = (value & 0x7F) << 13;
                sa1BwramBitmap = (value & 0x80) != 0;
                break;
            case 0x223F:
                bwramBitmapTwoBit = (value & 0x80) != 0;
                break;
            case 0x2210:
                timerMode = (value >>> 7) & 1;
                timerIrqMode = value & 3;
                if (timerIrqMode == 0) timerIrqPending = false;
                break;
            case 0x2211:
                timerHTicks = timerV = 0;
                break;
            case 0x2212:
                timerHCompare = (timerHCompare & 0x100) | value;
                break;
            case 0x2213:
                timerHCompare = (timerHCompare & 0x0FF) | ((value & 1) << 8);
                break;
            case 0x2214:
                timerVCompare = (timerVCompare & 0x100) | value;
                break;
            case 0x2215:
                timerVCompare = (timerVCompare & 0x0FF) | ((value & 1) << 8);
                break;
            case 0x2227:
                sa1BwramWriteEnabled = (value & 0x80) != 0;
                break;
            case 0x222A:
                for (int i = 0; i < 8; i++) sa1IramWriteEnabled[i] = (value & (1 << i)) != 0;
                break;
            case 0x2230:
            case 0x2232:
            case 0x2233:
            case 0x2234:
            case 0x2235:
            case 0x2236:
            case 0x2237:
            case 0x2238:
            case 0x2239:
                writeDmaRegister(offset, value);
                break;
            case 0x2231:
                writeCdma(value);
                break;
            case 0x2240:
            case 0x2241:
            case 0x2242:
            case 0x2243:
            case 0x2244:
            case 0x2245:
            case 0x2246:
            case 0x2247:
            case 0x2248:
            case 0x2249:
            case 0x224A:
            case 0x224B:
            case 0x224C:
            case 0x224D:
            case 0x224E:
            case 0x224F:
                writeBrf(offset, value);
                break;
            case 0x2250:
                arithmeticControl = value & 3;
                if (arithmeticControl >= 2) {
                    arithmeticResult = 0;
                    arithmeticOverflow = false;
                }
                break;
            case 0x2251:
                arithmeticA = (arithmeticA & 0xFF00) | value;
                break;
            case 0x2252:
                arithmeticA = (arithmeticA & 0x00FF) | (value << 8);
                break;
            case 0x2253:
                arithmeticB = (arithmeticB & 0xFF00) | value;
                break;
            case 0x2254:
                arithmeticB = (arithmeticB & 0x00FF) | (value << 8);
                executeArithmetic();
                break;
            case 0x2258:
                advanceVarlen(value);
                break;
            case 0x2259:
                varlenBitStartAddress = (varlenBitStartAddress & 0xFFFF00) | value;
                break;
            case 0x225A:
                varlenBitStartAddress = (varlenBitStartAddress & 0xFF00FF) | (value << 8);
                break;
            case 0x225B:
                varlenBitStartAddress = (varlenBitStartAddress & 0x00FFFF) | (value << 16);
                startVarlen();
                break;
            default:
                break;
        }
    }

    private void executeArithmetic() {
        int a = (short) arithmeticA;
        int bSigned = (short) arithmeticB;
        int bUnsigned = arithmeticB & 0xFFFF;
        if (arithmeticControl == 1) {
            int quotient;
            int remainder;
            if (bUnsigned == 0) {
                quotient = a < 0 ? 1 : -1;
                remainder = a;
            } else {
                // The SA-1 treats the dividend as signed and the divisor as
                // unsigned.  Its quotient/remainder pair is Euclidean (the
                // remainder is always non-negative), as in JGenesis; Java's
                // / and % would instead truncate toward zero for negatives.
                quotient = Math.floorDiv(a, bUnsigned);
                remainder = Math.floorMod(a, bUnsigned);
            }
            arithmeticResult = ((long) (remainder & 0xFFFF) << 16) | (quotient & 0xFFFFL);
            arithmeticA = 0;
        } else {
            long product = (long) a * bSigned;
            if (arithmeticControl >= 2) {
                long signedResult = signExtend40(arithmeticResult) + product;
                arithmeticOverflow = signedResult < -(1L << 39) || signedResult >= (1L << 39);
                arithmeticResult = signedResult & ((1L << 40) - 1);
            } else {
                arithmeticResult = product & ((1L << 40) - 1);
            }
        }
        arithmeticB = 0;
    }

    private static long signExtend40(long value) {
        value &= (1L << 40) - 1;
        return (value & (1L << 39)) != 0 ? value | ~((1L << 40) - 1) : value;
    }

    private void tickTimer(int cycles) {
        int maxH = timerMode == 0 ? 682 : 1024;
        int maxV = timerMode == 0 ? 262 : 512;
        while (cycles-- > 0) {
            if (++timerHTicks >= maxH) {
                timerHTicks -= maxH;
                if (++timerV >= maxV) timerV = 0;
                if (timerIrqMode == 2 && timerV == timerVCompare) timerIrqPending = true;
            }
            if (timerIrqMode == 1 && timerHTicks == (timerHCompare << 1)) timerIrqPending = true;
            if (timerIrqMode == 3 && timerHTicks == (timerHCompare << 1) && timerV == timerVCompare)
                timerIrqPending = true;
        }
    }

    private int readBwramBitmap(int address) {
        if (memory.sramSize == 0) return 0;
        int a = bwramBitmapTwoBit ? (address & 0xFFFFF) : (address & 0x7FFFF);
        int shift = bwramBitmapTwoBit ? 2 * (a & 3) : 4 * (a & 1);
        return (memory.sram[(a >>> (bwramBitmapTwoBit ? 2 : 1)) & memory.sramMask] >>> shift)
                & (bwramBitmapTwoBit ? 3 : 15);
    }

    private void writeBwramBitmap(int address, int value) {
        if (memory.sramSize == 0) return;
        int a = bwramBitmapTwoBit ? (address & 0xFFFFF) : (address & 0x7FFFF);
        int shift = bwramBitmapTwoBit ? 2 * (a & 3) : 4 * (a & 1);
        int index = (a >>> (bwramBitmapTwoBit ? 2 : 1)) & memory.sramMask;
        int mask = bwramBitmapTwoBit ? 3 : 15;
        memory.sram[index] =
                (byte) ((memory.sram[index] & ~(mask << shift)) | ((value & mask) << shift));
        memory.sramDirty = true;
    }
}
