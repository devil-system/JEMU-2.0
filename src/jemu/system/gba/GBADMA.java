/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements direct-memory-access transfers for Game Boy Advance.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gba;

import jemu.core.cpu.ARM7TDMI;
import jemu.core.device.Device;

public class GBADMA extends Device
        implements jemu.core.device.RegisterBusActivity.Source,
                jemu.core.device.VideoBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();
    private final transient jemu.core.device.VideoBusActivity boardMemory =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }
    /** Byte counts on the mapped memory bus, including FIFO destinations. */
    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return boardMemory;
    }

    // DMA enable type flags per channel, matching reference:
    // DMA0: [1, 2, 4, 64]   - immediate, vblank, hblank, (special=64 unused for ch0)
    // DMA1: [1, 2, 4, 8]    - immediate, vblank, hblank, FIFO_A
    // DMA2: [1, 2, 4, 16]   - immediate, vblank, hblank, FIFO_B
    // DMA3: [1, 2, 4, 32]   - immediate, vblank, hblank, video capture
    private static final int[][] DMA_ENABLE_TYPE = {
        {1, 2, 4, 64}, // DMA0
        {1, 2, 4, 8}, // DMA1
        {1, 2, 4, 16}, // DMA2
        {1, 2, 4, 32}, // DMA3
    };

    // Source address masks per channel
    // DMA0: 27-bit (0x07FFFFFF), DMA1-3: 28-bit (0x0FFFFFFF)
    private static final int[] SRC_MASK = {0x07FFFFFF, 0x0FFFFFFF, 0x0FFFFFFF, 0x0FFFFFFF};
    // Destination address masks per channel
    // DMA0-2: 27-bit (0x07FFFFFF), DMA3: 28-bit (0x0FFFFFFF)
    private static final int[] DST_MASK = {0x07FFFFFF, 0x07FFFFFF, 0x07FFFFFF, 0x0FFFFFFF};
    // Word count masks per channel
    // DMA0-2: 14-bit (0x3FFF), DMA3: 16-bit (0xFFFF)
    private static final int[] CNT_MASK = {0x3FFF, 0x3FFF, 0x3FFF, 0xFFFF};

    private GBAMemory memory;
    private ARM7TDMI cpu;

    // Per-channel state
    private int[] source = new int[4]; // Programmed source address
    private int[] sourceShadow = new int[4]; // Running source address
    private int[] destination = new int[4]; // Programmed destination address
    private int[] destinationShadow = new int[4]; // Running destination address
    private int[] wordCount = new int[4]; // Programmed word count
    private int[] wordCountShadow = new int[4]; // Running word count

    private int[] enabled = new int[4]; // Enable flag (uses DMA_ENABLE_TYPE values)
    private int[] pending = new int[4]; // Pending trigger flag

    private int[] irqFlagging = new int[4]; // IRQ on completion flag
    private int[] dmaType = new int[4]; // Timing mode (0-3)
    private int[] is32Bit = new int[4]; // Transfer size flag (0=16bit, 4=32bit)
    private int[] repeat = new int[4]; // Repeat flag
    private int[] sourceControl = new int[4]; // Source address control (0-3)
    private int[] destinationControl = new int[4]; // Destination address control (0-3)

    // DMA3-specific: video capture display sync
    private int displaySyncEnableDelay = 0;

    // DMA fetch value for open bus emulation
    private int currentFetchValue = 0;
    private boolean dmaRunning = false;

    public GBADMA(GBAMemory memory) {
        super("GBA DMA");
        this.memory = memory;
    }

    public void setMemory(GBAMemory m) {
        this.memory = m;
    }

    public void setCPU(ARM7TDMI c) {
        this.cpu = c;
    }

    @Override
    public void reset() {
        for (int i = 0; i < 4; i++) {
            source[i] = 0;
            sourceShadow[i] = 0;
            destination[i] = 0;
            destinationShadow[i] = 0;
            wordCount[i] = 0;
            wordCountShadow[i] = 0;
            enabled[i] = 0;
            pending[i] = 0;
            irqFlagging[i] = 0;
            dmaType[i] = 0;
            is32Bit[i] = 0;
            repeat[i] = 0;
            sourceControl[i] = 0;
            destinationControl[i] = 0;
        }
        displaySyncEnableDelay = 0;
        currentFetchValue = 0;
    }

    public int getCurrentFetchValue() {
        return currentFetchValue;
    }

    public void updateFetch(int value) {
        currentFetchValue = value;
    }

    // ==================== SOURCE ADDRESS WRITES ====================

    /**
     * Validate and set source address for a channel. Reference: DMA0 requires source >= 0x2000000
     * and not in 0x8000000-0xDFFFFFF range DMA1-3 require source >= 0x2000000 For simplicity, we
     * validate source >= 0x2000000 for all channels.
     */
    private void validateDMASource(int ch, int addr) {
        // Reference: source must be >= 0x2000000
        // DMA0 additionally blocks 0x8000000-0xDFFFFFF, but for ch1-3 all >= 0x2000000 is valid
        if (ch == 0) {
            if (addr >= 0x02000000 && (addr <= 0x07FFFFFF || addr >= 0x0E000000)) {
                source[ch] = addr;
            }
        } else {
            if (addr >= 0x02000000) {
                source[ch] = addr;
            }
        }
    }

    /**
     * Validate and set destination address for a channel. DMA0-2: destination must be <= 0x07FFFFFF
     * DMA3: destination can be up to 0x0FFFFFFF (no validation needed beyond mask)
     */
    private void validateDMADestination(int ch, int addr) {
        if (ch < 3) {
            if (addr <= 0x07FFFFFF) {
                destination[ch] = addr;
            }
        } else {
            // DMA3: no upper bound validation (28-bit mask applied at write)
            destination[ch] = addr;
        }
    }

    public void writeDMASource(int ch, int value) {
        boardRegisters.transfer(-1);
        int masked = value & SRC_MASK[ch];
        validateDMASource(ch, masked);
    }

    public void writeDMADestination(int ch, int value) {
        boardRegisters.transfer(-1);
        int masked = value & DST_MASK[ch];
        validateDMADestination(ch, masked);
    }

    public void writeDMAWordCount(int ch, int value) {
        boardRegisters.transfer(-1);
        wordCount[ch] = value & CNT_MASK[ch];
    }

    // ==================== CONTROL REGISTER WRITES ====================

    /**
     * Write the DMA control register for a channel. Reference bit layout (16-bit DMACNT_H): Bits
     * 5-6: Destination control Bits 7-8: Source control Bit 9: Repeat Bit 10: Transfer type
     * (0=16bit, 1=32bit) Bit 11: Game Pak DRQ (DMA3 only) Bits 12-13: Start timing Bit 14: IRQ on
     * end Bit 15: DMA Enable
     */
    public void writeDMAControl(int ch, int value) {
        boardRegisters.transfer(-1);
        destinationControl[ch] = (value >> 5) & 3;
        sourceControl[ch] = (value >> 7) & 3;
        repeat[ch] = (value >> 9) & 1;
        is32Bit[ch] = (value >> 10) & 1;
        dmaType[ch] = (value >> 12) & 3;
        irqFlagging[ch] = (value >> 14) & 1;

        boolean enableBit = (value & 0x8000) != 0;
        enableDMAChannel(ch, enableBit);
    }

    public int readDMAControl(int ch) {
        boardRegisters.transfer(1);
        int data = (destinationControl[ch] & 3) << 5;
        data |= (sourceControl[ch] & 3) << 7;
        data |= (repeat[ch] & 1) << 9;
        data |= (is32Bit[ch] & 1) << 10;
        data |= (dmaType[ch] & 3) << 12;
        data |= (irqFlagging[ch] & 1) << 14;
        if (enabled[ch] != 0) {
            data |= 0x8000;
        }
        return data;
    }

    // ==================== ENABLE/DISABLE ====================

    private void enableDMAChannel(int ch, boolean enable) {
        if (enable) {
            boolean wasDisabled = (enabled[ch] == 0);

            enabled[ch] = DMA_ENABLE_TYPE[ch][dmaType[ch]];

            if (wasDisabled) {
                // First time enabling: latch shadow registers
                sourceShadow[ch] = source[ch];
                destinationShadow[ch] = destination[ch];

                if (dmaType[ch] == 3 && (ch == 1 || ch == 2)) {
                    // FIFO DMA: always 4 words
                    wordCountShadow[ch] = 4;
                } else if (dmaType[ch] == 3 && ch == 3) {
                    // Video capture DMA
                    displaySyncEnableDelay = 2;
                    wordCountShadow[ch] = wordCount[ch];
                } else {
                    wordCountShadow[ch] = wordCount[ch];
                }

                if (dmaType[ch] == 0) {
                    // Immediate: trigger now
                    pending[ch] = enabled[ch];
                } else if (dmaType[ch] == 3 && (ch == 1 || ch == 2)) {
                    // FIFO: check if FIFO already needs data
                    if (memory != null
                            && memory.apu != null
                            && memory.apu.isFifoRequestingDMA(ch - 1)) {
                        pending[ch] = enabled[ch];
                    }
                }
            }
        } else {
            enabled[ch] = 0;
            pending[ch] = 0;
        }

        update();
    }

    public void onChannelDisabled(int ch) {
        enabled[ch] = 0;
        update();
    }

    // ==================== DMA TRIGGERS ====================

    public void onVBlank() {
        for (int ch = 0; ch < 4; ch++) {
            requestDMA(ch, 2); // VBlank type = 2
        }
    }

    public void onHBlank() {
        for (int ch = 0; ch < 4; ch++) {
            requestDMA(ch, 4); // HBlank type = 4
        }

        // DMA3 video capture check
        if (enabled[3] == 32) {
            gfxDisplaySyncRequest();
        }
    }

    /** Sound FIFO A request (triggers DMA1) */
    public void onFIFOARequest() {
        requestDMA(1, 8); // FIFO_A type = 8
    }

    /** Sound FIFO B request (triggers DMA2) */
    public void onFIFOBRequest() {
        requestDMA(2, 16); // FIFO_B type = 16
    }

    /** Legacy FIFO request by index */
    public void onFIFORequest(int fifoIdx) {
        if (fifoIdx == 0) {
            onFIFOARequest();
        } else {
            onFIFOBRequest();
        }
    }

    /** DMA3 video capture display sync request */
    private void gfxDisplaySyncRequest() {
        requestDMA(3, 32 ^ displaySyncEnableDelay);
    }

    /**
     * Request DMA on a channel with a specific type flag. Only triggers if the channel is enabled
     * for that type.
     */
    private void requestDMA(int ch, int type) {
        if ((enabled[ch] & type) != 0) {
            pending[ch] = type;
            update();
        }
    }

    // ==================== DMA EXECUTION ====================

    /**
     * Check all channels for pending work and execute highest-priority pending channel. DMA0 has
     * highest priority, DMA3 has lowest.
     */
    public void update() {
        if (dmaRunning) {
            return;
        }
        for (int ch = 0; ch < 4; ch++) {
            if (getMatchStatus(ch) != 0) {
                runChannel(ch);
                return; // Only one channel runs at a time; highest priority first
            }
        }
    }

    private int getMatchStatus(int ch) {
        return enabled[ch] & pending[ch];
    }

    private void runChannel(int ch) {
        if (dmaRunning) {
            return;
        }
        dmaRunning = true;
        try {
            boolean isSoundDMA = (ch == 1 && enabled[ch] == 8) || (ch == 2 && enabled[ch] == 16);

            if (isSoundDMA) {
                runSoundDMA(ch);
            } else {
                runNormalDMA(ch);
            }
        } finally {
            dmaRunning = false;
        }
        update();
    }

    /**
     * Execute a normal (non-FIFO) DMA transfer, one unit at a time. Reference processes DMA one
     * word at a time with handleDMACopy being called per word. For efficiency we batch the entire
     * transfer here.
     */
    private void runNormalDMA(int ch) {
        int src = sourceShadow[ch];
        int dst = destinationShadow[ch];
        int startSrc = src;
        int startDst = dst;
        boolean use32 = (is32Bit[ch] != 0);
        int unitSize = use32 ? 4 : 2;
        int count = wordCountShadow[ch];

        // If count is 0, it wraps to max
        if (count == 0) {
            count = CNT_MASK[ch] + 1;
        }

        // Align addresses to transfer size
        if (use32) {
            src &= ~3;
            dst &= ~3;
        } else {
            src &= ~1;
            dst &= ~1;
        }

        for (int i = 0; i < count; i++) {
            if (use32) {
                int val = memory.readInt(src);
                boardMemory.transfer(4);
                memory.writeInt(dst, val);
                boardMemory.transfer(-4);
                currentFetchValue = val;
            } else {
                int val = memory.readShort(src) & 0xFFFF;
                boardMemory.transfer(2);
                memory.writeShort(dst, val);
                boardMemory.transfer(-2);
                currentFetchValue = val | (val << 16);
            }

            // Advance source
            src = advanceAddress(src, unitSize, sourceControl[ch]);
            // Advance destination (control 3 = increment, reload happens later)
            dst = advanceAddress(dst, unitSize, destinationControl[ch]);
        }

        sourceShadow[ch] = src;
        destinationShadow[ch] = dst;
        stallBus(startSrc, startDst, count, use32);

        // Finalize
        pending[ch] = 0;

        if (repeat[ch] != 0 && dmaType[ch] != 0) {
            // Repeat: reload word count
            wordCountShadow[ch] = wordCount[ch];
            // Destination control 3 = reload destination from latch
            if (destinationControl[ch] == 3) {
                destinationShadow[ch] = destination[ch];
            }
        } else {
            // Disable channel
            enabled[ch] = 0;
        }

        // Check IRQ
        if (irqFlagging[ch] != 0) {
            memory.requestInterrupt(GBAMemory.INT_DMA0 << ch);
        }
    }

    private int advanceAddress(int addr, int unitSize, int control) {
        switch (control) {
            case 0:
            case 3:
                return addr + unitSize; // Increment (3 = increment/reload)
            case 1:
                return addr - unitSize; // Decrement
            case 2:
                return addr; // Fixed
            default:
                return addr;
        }
    }
    /**
     * Execute a sound FIFO DMA transfer (DMA1 for FIFO A, DMA2 for FIFO B). Always transfers 4
     * words of 32 bits, destination is fixed (FIFO address).
     */
    private void runSoundDMA(int ch) {
        int src = sourceShadow[ch] & ~3; // Force word-aligned
        int fifoAddr = (ch == 1) ? 0x040000A0 : 0x040000A4;

        // Sound FIFO DMA: always exactly 4 x 32-bit transfers
        for (int i = 0; i < 4; i++) {
            int val = memory.readInt(src);
            boardMemory.transfer(4);
            memory.writeInt(fifoAddr, val);
            boardMemory.transfer(-4);
            currentFetchValue = val;

            // Advance source based on source control
            switch (sourceControl[ch]) {
                case 0:
                case 3:
                    src += 4;
                    break;
                case 1:
                    src -= 4;
                    break;
                case 2:
                    // Fixed source
                    break;
            }
        }

        sourceShadow[ch] = src;
        // Destination stays fixed at FIFO address

        // Clear pending — will be re-triggered by next FIFO request
        pending[ch] = 0;

        // Sound DMA stays enabled (repeat is implicit for FIFO DMA)
        // Only disable if repeat is explicitly off
        if (repeat[ch] == 0) {
            enabled[ch] = 0;
        }

        // Check IRQ
        if (irqFlagging[ch] != 0) {
            memory.requestInterrupt(GBAMemory.INT_DMA0 << ch);
        }

        // Stall CPU for the transfer
        if (cpu != null) {
            int cycles =
                    4 * (dmaAccessCycles(sourceShadow[ch], true) + dmaAccessCycles(fifoAddr, true));
            cpu.stallCycles(Math.max(4, cycles));
        }
    }

    private void stallBus(int src, int dst, int units, boolean use32) {
        if (cpu == null || units <= 0) {
            return;
        }
        int perUnit = dmaAccessCycles(src, use32) + dmaAccessCycles(dst, use32);
        long cycles = (long) units * Math.max(1, perUnit);
        cpu.stallCycles(cycles > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) cycles);
    }

    private int dmaAccessCycles(int address, boolean use32) {
        int region = (address >>> 24) & 0x0F;
        switch (region) {
            case 0x02:
                return use32 ? 6 : 3;
            case 0x08:
            case 0x09:
                return romAccessCycles(0, use32);
            case 0x0A:
            case 0x0B:
                return romAccessCycles(1, use32);
            case 0x0C:
            case 0x0D:
                return romAccessCycles(2, use32);
            case 0x0E:
            case 0x0F:
                return sramAccessCycles();
            default:
                return use32 ? 2 : 1;
        }
    }

    private int sramAccessCycles() {
        int waitcnt = memory != null ? memory.getIO().waitcnt : 0;
        int data = waitcnt & 3;
        return data < 3 ? 5 - data : 9;
    }

    private int romAccessCycles(int waitState, boolean use32) {
        int waitcnt = memory != null ? memory.getIO().waitcnt : 0;
        int data;
        switch (waitState) {
            case 0:
                data = (waitcnt >> 2) & 7;
                break;
            case 1:
                data = (waitcnt >> 5) & 7;
                break;
            default:
                data = (waitcnt >> 8) & 7;
                break;
        }
        int first = (data & 3) < 3 ? 5 - (data & 3) : 9;
        int second = (data & 4) == 0 ? (2 << waitState) + 1 : 2;
        return use32 ? first + second : first;
    }

    // ==================== ADDRESS INCREMENT HELPERS ====================

    /** Increment source address. Source control 3 = increment (same as 0). */
    private int incrementSource(int src, int unitSize, int srcCtl) {
        switch (srcCtl) {
            case 0:
            case 3:
                return src + unitSize;
            case 1:
                return src - unitSize;
            case 2:
                return src; // Fixed
        }
        return src;
    }

    /**
     * Increment destination during transfer (not final word). Destination control 3 =
     * increment/reload (increments during transfer, reloads on repeat).
     */
    private int incrementDestination(int dst, int unitSize, int dstCtl, boolean isFinal) {
        switch (dstCtl) {
            case 0:
            case 3:
                return dst + unitSize; // Increment
            case 1:
                return dst - unitSize; // Decrement
            case 2:
                return dst; // Fixed
        }
        return dst;
    }

    /**
     * Final destination address update after last word. Destination control 3 does NOT increment on
     * the final word (it will be reloaded from the latch on repeat). Reference: finalDMAAddresses
     * uses dst control 3 -> reload from destination register.
     */
    private int finalDestination(int dst, int unitSize, int dstCtl, int ch) {
        switch (dstCtl) {
            case 0:
                return dst + unitSize;
            case 1:
                return dst - unitSize;
            case 2:
                return dst; // Fixed
            case 3:
                return destination[ch]; // Reload
        }
        return dst;
    }

    // ==================== IO REGISTER READ/WRITE HELPERS ====================

    /** Called from GBAIORegisters when DMACNT_H is written. */
    public void onControlWrite(int ch, int value) {
        writeDMAControl(ch, value);
    }

    /** Called from GBAIORegisters when DMA source address is written (32-bit). */
    public void onSourceWrite(int ch, int value) {
        writeDMASource(ch, value);
    }

    /** Called from GBAIORegisters when DMA destination address is written (32-bit). */
    public void onDestinationWrite(int ch, int value) {
        writeDMADestination(ch, value);
    }

    /** Called from GBAIORegisters when DMA word count is written. */
    public void onWordCountWrite(int ch, int value) {
        writeDMAWordCount(ch, value);
    }
}
