/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the SDD1 hardware component for Super Nintendo.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// ============================================================================
//  SDD1.java
//
//  Super Nintendo Entertainment System (SNES) - S-DD1 Memory Mapper / Decompressor
//
//  Emulates the S-DD1 (Super Decompressor Drive 1) custom chip used in a small
//  number of SNES cartridges (most notably Star Ocean and Street Fighter Alpha 2).
//
//  The S-DD1 combines two distinct functions:
//
//  1. Memory Map Controller (MMC)
//     Maps four 1 MB ROM banks into the SNES address space via four 20-bit base
//     address registers. Reads from $C0-$FF can be remapped on-the-fly, allowing
//     games to switch large blocks of ROM data without CPU intervention.
//
//  2. Real-time Graphics Decompressor
//     Intercepts DMA transfers from ROM and decompresses the source data on the
//     fly using a proprietary entropy coding scheme. The algorithm is essentially
//     a context-modelling adaptive arithmetic coder operating on individual
//     bitplanes of SNES tile graphics, consisting of the following stages:
//
//       IM  — Input Manager: serial bit reader from the MMC-mapped ROM stream
//       GCD — Golomb Code Decoder: decodes run-length counts for each code group
//       BG  — Bits Generator: produces individual MPS/LPS bits from run counts
//       PEM — Probability Estimation Module: maintains 32 adaptive contexts
//       CM  — Context Model: selects the correct PEM context per bitplane bit
//       OL  — Output Layer: assembles decoded bits into output bytes
//
//  Register map (accessed via SNESMemory at $4800-$4807):
//    $4800  SDD1ENL — enable mask for decompression channels
//    $4801  SDD1ENH — DMA transfer enable mask
//    $4804  MMC bank 0 select (bits 2-0 = 1 MB page, maps $C0-$CF)
//    $4805  MMC bank 1 select (maps $D0-$DF)
//    $4806  MMC bank 2 select (maps $E0-$EF)
//    $4807  MMC bank 3 select (maps $F0-$FF)
//
//  DMA registers at $43x2-$43x6 are mirrored internally so the S-DD1 can
//  record the source address and transfer size for each of the 8 DMA channels.
//
//  Reference: MAME sdd1.cpp / sdd1emu.cpp, anomie's S-DD1 documentation
//
//  @author Devil-System
// ============================================================================

package jemu.system.snes;

public class SDD1 {

    // Reference to the parent SNES system (used for open-bus reads)
    protected SNES snes;
    protected SNESMemory memory;

    // ROM data and its size in bytes
    protected byte[] rom;
    protected int romSize;

    // $4800: which channels have S-DD1 decompression enabled
    protected int sdd1Enable = 0;
    // $4801: which DMA channels are currently active/transferring
    protected int xferEnable = 0;

    // MMC bank registers — each entry is a 20-bit base address added to the
    // low 20 bits of an incoming ROM address to produce the final ROM offset
    protected int[] mmc = new int[4];

    // Per-channel DMA source address and transfer size (mirrored from $43xx)
    protected int[] dmaAddr = new int[8];
    protected int[] dmaSize = new int[8];

    // Internal decompression output buffer — holds one full DMA transfer
    protected byte[] bufData = new byte[0x10000];
    protected int bufOffset = 0; // current read position within the buffer
    protected int bufSize = 0; // number of valid bytes in the buffer
    protected boolean bufReady = false;
    protected int activeDmaChannel = -1;

    // ========================================================================
    //  Constructor
    // ========================================================================
    public SDD1(SNES snes, SNESMemory memory) {
        this.snes = snes;
        this.memory = memory;
        reset();
    }

    // ========================================================================
    //  Reset — restores all registers and state to power-on defaults.
    //  The four MMC banks default to mapping 1 MB pages 0-3 in order.
    // ========================================================================
    public void reset() {
        sdd1Enable = 0;
        xferEnable = 0;
        mmc[0] = 0 << 20;
        mmc[1] = 1 << 20;
        mmc[2] = 2 << 20;
        mmc[3] = 3 << 20;
        for (int i = 0; i < 8; i++) {
            dmaAddr[i] = 0;
            dmaSize[i] = 0;
        }
        bufReady = false;
        activeDmaChannel = -1;
    }

    // Supplies the ROM image to the chip after cartridge loading
    public void setROM(byte[] rom, int romSize) {
        this.rom = rom;
        this.romSize = romSize;
    }

    // ========================================================================
    //  Internal MMC-mapped ROM read.
    //  The upper 2 bits of addr select one of the 4 MMC bank registers;
    //  the lower 20 bits are the offset within that 1 MB page.
    // ========================================================================
    protected int romRead(int addr) {
        int romAddr = mmc[(addr >> 20) & 3] + (addr & 0x0FFFFF);
        if (romAddr >= 0 && romAddr < romSize) return rom[romAddr] & 0xFF;
        return 0;
    }

    // ========================================================================
    //  Register read ($4804-$4807) — returns the current MMC bank page index
    // ========================================================================
    public int readRegister(int addr) {
        switch (addr & 0xFFFF) {
            case 0x4800:
                return sdd1Enable;
            case 0x4801:
                return xferEnable;
            case 0x4802:
            case 0x4803:
                return 0;
            case 0x4804:
                return (mmc[0] >> 20) & 7;
            case 0x4805:
                return (mmc[1] >> 20) & 7;
            case 0x4806:
                return (mmc[2] >> 20) & 7;
            case 0x4807:
                return (mmc[3] >> 20) & 7;
        }
        return snes.getOpenBus();
    }

    // ========================================================================
    //  Register write — handles both the S-DD1 control registers ($4800/$4801,
    //  $4804-$4807) and the DMA source/size mirror registers ($43x2-$43x6).
    // ========================================================================
    public void writeRegister(int addr, int value) {
        value &= 0xFF;
        int a = addr & 0xFFFF;

        // DMA channel mirror registers ($43x2-$43x6) — the S-DD1 snoops the
        // SNES DMA registers so it knows where each channel transfers from
        if ((a & 0xFF80) == 0x4300) {
            int channel = (a >> 4) & 7;
            switch (a & 0xF) {
                case 2:
                    dmaAddr[channel] = (dmaAddr[channel] & 0xFFFF00) | (value);
                    break;
                case 3:
                    dmaAddr[channel] = (dmaAddr[channel] & 0xFF00FF) | (value << 8);
                    break;
                case 4:
                    dmaAddr[channel] = (dmaAddr[channel] & 0x00FFFF) | (value << 16);
                    break;
                case 5:
                    dmaSize[channel] = (dmaSize[channel] & 0xFF00) | (value);
                    break;
                case 6:
                    dmaSize[channel] = (dmaSize[channel] & 0x00FF) | (value << 8);
                    break;
            }
            return;
        }

        // S-DD1 control and MMC bank registers
        switch (a) {
            case 0x4800:
                sdd1Enable = value;
                break; // decompression channel enables
            case 0x4801:
                xferEnable = value;
                break; // DMA transfer enables
            case 0x4804:
                mmc[0] = value << 20;
                break; // MMC bank 0 page select
            case 0x4805:
                mmc[1] = value << 20;
                break; // MMC bank 1 page select
            case 0x4806:
                mmc[2] = value << 20;
                break; // MMC bank 2 page select
            case 0x4807:
                mmc[3] = value << 20;
                break; // MMC bank 3 page select
        }
    }

    // ========================================================================
    //  Address translation helpers — convert a (bank, offset) pair into a
    //  linear ROM offset, respecting the MMC bank mapping.
    // ========================================================================

    /** Maps a full bank/offset address through the MMC to a ROM offset */
    public int mapBankToROM(int bank, int offset) {
        if (bank < 0xC0) return calculateLoROM(bank, offset);
        int rawAddr = ((bank - 0xC0) << 16) | offset;
        return mmc[(rawAddr >> 20) & 3] + (rawAddr & 0x0FFFFF);
    }

    /** Calculates a LoROM-style linear address for banks below $C0 */
    protected int calculateLoROM(int bank, int offset) {
        int eb = bank & 0x7F;
        if (offset >= 0x8000) return (eb << 15) | (offset & 0x7FFF);
        if (eb >= 0x40) return ((eb - 0x40) << 16) | offset;
        return -1; // address not in ROM range
    }

    // ========================================================================
    //  Direct ROM read (bypasses decompression) — used by the memory mapper
    //  for normal non-DMA ROM accesses.
    // ========================================================================
    public int readROM(int bank, int offset) {
        if (rom == null || romSize == 0) return 0;
        if (bank >= 0xC0) {
            int rawAddr = ((bank - 0xC0) << 16) | offset;
            int addr = mmc[(rawAddr >> 20) & 3] + (rawAddr & 0x0FFFFF);
            if (addr < 0 || addr >= romSize) return 0;
            return rom[addr] & 0xFF;
        }
        int addr = calculateLoROM(bank, offset);
        if (addr < 0 || addr >= romSize) return 0;
        return rom[addr] & 0xFF;
    }

    // ========================================================================
    //  DMA interception — called by the SNES DMA engine before it starts a
    //  transfer. If the source is an S-DD1 compressed region, the chip
    //  decompresses the entire transfer into the internal buffer up front.
    // ========================================================================

    /**
     * Decompresses data for a DMA transfer if the source bank/channel is controlled by this chip.
     * The output fills bufData[] and bufReady is set.
     */
    public void dmaBegin(int channel, int srcBank, int srcAddr, int transferSize) {
        if ((sdd1Enable & xferEnable & (1 << channel)) == 0) return;
        int sourceAddress = (srcBank << 16) | (srcAddr & 0xFFFF);
        if (mapCompressedAddress(sourceAddress) < 0) return;

        bufOffset = 0;
        bufSize = (transferSize == 0) ? 65536 : transferSize;
        activeDmaChannel = channel;

        // Hardware clears DMA enable 2 as soon as it accepts the transfer;
        // it must not be used as the condition for subsequent output reads.
        xferEnable &= ~(1 << channel);

        SDD1Decompressor decoder = new SDD1Decompressor(this, sourceAddress);
        for (int i = 0; i < bufSize; i++) {
            bufData[i] = (byte) decoder.nextByte();
        }
        bufReady = true;
    }

    /**
     * Returns the next decompressed byte for the given DMA channel. Returns -1 if the buffer is not
     * ready or the channel is inactive. Automatically disables the channel when the buffer is
     * exhausted.
     */
    public int dmaRead(int channel) {
        if (!bufReady || channel != activeDmaChannel) return -1;

        int data = bufData[bufOffset++] & 0xFF;
        if (bufOffset >= bufSize) {
            bufReady = false;
            activeDmaChannel = -1;
        }
        return data;
    }

    /** Called when a DMA transfer completes — clears channel state */
    public void dmaEnd(int channel) {
        if (channel == activeDmaChannel) {
            bufReady = false;
            activeDmaChannel = -1;
        }
    }

    /** Returns true if the given DMA channel is currently serving decompressed data */
    public boolean isDMAIntercepted(int channel) {
        return bufReady && channel == activeDmaChannel;
    }

    /** Returns true if any channel currently has decompression active */
    public boolean isEnabled() {
        return (sdd1Enable & xferEnable) != 0;
    }

    /** Read the compressed input stream through the exact S-DD1 MMC map. */
    int readCompressedByte(int address) {
        int mapped = mapCompressedAddress(address);
        return mapped >= 0 && mapped < romSize ? rom[mapped] & 0xFF : 0;
    }

    private int mapCompressedAddress(int address) {
        int bank = (address >>> 16) & 0xFF;
        int offset = address & 0xFFFF;
        if (bank >= 0xC0) {
            int raw = ((bank - 0xC0) << 16) | offset;
            return mmc[(raw >>> 20) & 3] | (raw & 0x0FFFFF);
        }
        if ((bank <= 0x3F || (bank >= 0x80 && bank <= 0xBF)) && offset >= 0x8000) {
            return SNESMemory.mirrorAddr((bank & 0x3F) * 0x8000 + (offset & 0x7FFF), romSize);
        }
        return -1;
    }

    // ========================================================================
    //  SDD1Emu — exact Java port of the MAME sdd1emu.cpp decompression engine
    //
    //  Implements the S-DD1 proprietary entropy coder in six sequential stages:
    //
    //    IM  Input Manager      — serial bit stream reader from MMC-mapped ROM
    //    GCD Golomb Code Decoder— decodes variable-length run counts per code group
    //    BG  Bits Generator     — converts run counts into individual MPS/LPS bits
    //    PEM Probability Estimator— 32 adaptive contexts with state-machine evolution
    //    CM  Context Model      — selects PEM context based on bitplane history
    //    OL  Output Layer       — assembles decoded bits into output bytes
    // ========================================================================
    protected static final class SDD1Emu {

        // ====================================================================
        //  IM — Input Manager
        //  Reads a serial bit stream from the MMC-mapped ROM. The stream is
        //  read byte-by-byte with a sub-byte bit offset tracked in imBitCount.
        // ====================================================================
        private static int imBytePtr;
        private static int imBitCount; // sub-byte bit position (0-7)

        /** Initialises the input stream at the given ROM byte offset */
        static void imPrepare(int inBuf) {
            imBytePtr = inBuf;
            imBitCount = 4; // header byte consumes the first 4 bits
        }

        /**
         * Reads one Golomb codeword of the specified code length from the bit stream. A leading '1'
         * bit indicates an LPS codeword; '0' is an MPS run. Ported directly from MAME
         * IM_getCodeword().
         */
        static int imGetCodeword(byte[] rom, int[] mmc, int romSize, int codeLen) {
            // Shift the current ROM byte left by the current bit offset (uint8 result)
            int codeword = (romRead(rom, mmc, romSize, imBytePtr) << imBitCount) & 0xFF;

            imBitCount = (imBitCount + 1) & 0xFF;

            if ((codeword & 0x80) != 0) {
                // MSB set — LPS codeword: append bits from the next byte
                int next = romRead(rom, mmc, romSize, imBytePtr + 1);
                codeword = (codeword | (next >> (9 - imBitCount))) & 0xFF;
                imBitCount = (imBitCount + codeLen) & 0xFF;
            }

            // When the bit offset overflows a byte boundary, advance the byte pointer
            if ((imBitCount & 0x08) != 0) {
                imBytePtr++;
                imBitCount &= 0x07;
            }

            return codeword & 0xFF;
        }

        // ====================================================================
        //  GCD — Golomb Code Decoder run-count look-up table (256 entries)
        //  Maps a decoded codeword byte to the number of MPS symbols in the run.
        // ====================================================================
        private static final int[] RUN_COUNT = {
            0x00, 0x00, 0x01, 0x00, 0x03, 0x01, 0x02, 0x00,
            0x07, 0x03, 0x05, 0x01, 0x06, 0x02, 0x04, 0x00,
            0x0f, 0x07, 0x0b, 0x03, 0x0d, 0x05, 0x09, 0x01,
            0x0e, 0x06, 0x0a, 0x02, 0x0c, 0x04, 0x08, 0x00,
            0x1f, 0x0f, 0x17, 0x07, 0x1b, 0x0b, 0x13, 0x03,
            0x1d, 0x0d, 0x15, 0x05, 0x19, 0x09, 0x11, 0x01,
            0x1e, 0x0e, 0x16, 0x06, 0x1a, 0x0a, 0x12, 0x02,
            0x1c, 0x0c, 0x14, 0x04, 0x18, 0x08, 0x10, 0x00,
            0x3f, 0x1f, 0x2f, 0x0f, 0x37, 0x17, 0x27, 0x07,
            0x3b, 0x1b, 0x2b, 0x0b, 0x33, 0x13, 0x23, 0x03,
            0x3d, 0x1d, 0x2d, 0x0d, 0x35, 0x15, 0x25, 0x05,
            0x39, 0x19, 0x29, 0x09, 0x31, 0x11, 0x21, 0x01,
            0x3e, 0x1e, 0x2e, 0x0e, 0x36, 0x16, 0x26, 0x06,
            0x3a, 0x1a, 0x2a, 0x0a, 0x32, 0x12, 0x22, 0x02,
            0x3c, 0x1c, 0x2c, 0x0c, 0x34, 0x14, 0x24, 0x04,
            0x38, 0x18, 0x28, 0x08, 0x30, 0x10, 0x20, 0x00,
            0x7f, 0x3f, 0x5f, 0x1f, 0x6f, 0x2f, 0x4f, 0x0f,
            0x77, 0x37, 0x57, 0x17, 0x67, 0x27, 0x47, 0x07,
            0x7b, 0x3b, 0x5b, 0x1b, 0x6b, 0x2b, 0x4b, 0x0b,
            0x73, 0x33, 0x53, 0x13, 0x63, 0x23, 0x43, 0x03,
            0x7d, 0x3d, 0x5d, 0x1d, 0x6d, 0x2d, 0x4d, 0x0d,
            0x75, 0x35, 0x55, 0x15, 0x65, 0x25, 0x45, 0x05,
            0x79, 0x39, 0x59, 0x19, 0x69, 0x29, 0x49, 0x09,
            0x71, 0x31, 0x51, 0x11, 0x61, 0x21, 0x41, 0x01,
            0x7e, 0x3e, 0x5e, 0x1e, 0x6e, 0x2e, 0x4e, 0x0e,
            0x76, 0x36, 0x56, 0x16, 0x66, 0x26, 0x46, 0x06,
            0x7a, 0x3a, 0x5a, 0x1a, 0x6a, 0x2a, 0x4a, 0x0a,
            0x72, 0x32, 0x52, 0x12, 0x62, 0x22, 0x42, 0x02,
            0x7c, 0x3c, 0x5c, 0x1c, 0x6c, 0x2c, 0x4c, 0x0c,
            0x74, 0x34, 0x54, 0x14, 0x64, 0x24, 0x44, 0x04,
            0x78, 0x38, 0x58, 0x18, 0x68, 0x28, 0x48, 0x08,
            0x70, 0x30, 0x50, 0x10, 0x60, 0x20, 0x40, 0x00,
        };

        // ====================================================================
        //  BG — Bits Generator
        //  Maintains one run counter per code group (0-7). Each group tracks
        //  how many MPS symbols remain in the current run (bgMPScount) and
        //  whether an LPS symbol is pending (bgLPSind).
        // ====================================================================
        private static final int[] bgMPScount = new int[8];
        private static final int[] bgLPSind = new int[8];

        /** Resets all BG run counters — called once per decompression */
        static void bgPrepareAll() {
            for (int i = 0; i < 8; i++) {
                bgMPScount[i] = 0;
                bgLPSind[i] = 0;
            }
        }

        /**
         * Decodes one Golomb codeword for the given code group and loads the resulting run count
         * and LPS indicator into the BG state arrays. Corresponds to MAME GCD_getRunCount().
         */
        static void gcdGetRunCount(byte[] rom, int[] mmc, int romSize, int codeNum) {
            int codeword = imGetCodeword(rom, mmc, romSize, codeNum) & 0xFF;

            if ((codeword & 0x80) != 0) {
                // LPS codeword — look up the run count from the table
                bgLPSind[codeNum] = 1;
                bgMPScount[codeNum] = RUN_COUNT[codeword >> (codeNum ^ 0x07)] & 0xFF;
            } else {
                // MPS codeword — run length is 2^codeNum
                bgLPSind[codeNum] = 0;
                bgMPScount[codeNum] = (1 << codeNum) & 0xFF;
            }
        }

        /**
         * Returns the next decoded bit for the given code group. MPS bits (0) are returned while
         * the run count is non-zero; the LPS bit (1) is returned at the end of a run. endOfRun[0]
         * is set to 1 when the current run is fully consumed.
         */
        static int bgGetBit(byte[] rom, int[] mmc, int romSize, int codeNum, int[] endOfRun) {
            int bit;

            // Fetch a new run if both counters are exhausted
            if (bgMPScount[codeNum] == 0 && bgLPSind[codeNum] == 0) {
                gcdGetRunCount(rom, mmc, romSize, codeNum);
            }

            if (bgMPScount[codeNum] != 0) {
                // Still within an MPS run — emit 0 and decrement
                bit = 0;
                bgMPScount[codeNum] = (bgMPScount[codeNum] - 1) & 0xFF;
            } else {
                // Run exhausted — emit the LPS symbol (1)
                bit = 1;
                bgLPSind[codeNum] = 0;
            }

            // Signal end-of-run when nothing more is pending
            endOfRun[0] = (bgMPScount[codeNum] != 0 || bgLPSind[codeNum] != 0) ? 0 : 1;

            return bit;
        }

        // ====================================================================
        //  PEM — Probability Estimation Module
        //
        //  Maintains 32 adaptive probability contexts. Each context has a
        //  status index into the state-machine tables below and an MPS polarity
        //  bit. On each end-of-run event the state evolves towards or away from
        //  the current bit value, and the MPS sense can be flipped for very low
        //  probability states (status 0 or 1).
        // ====================================================================

        // Maps PEM status index to the BG code group to use for that state
        private static final int[] PEM_CODE_NUM = {
            0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 0, 1, 2, 3,
            4, 5, 6, 7
        };
        // Next state when the MPS symbol ends a run
        private static final int[] PEM_NEXT_IF_MPS = {
            25, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24,
            24, 26, 27, 28, 29, 30, 31, 32, 24
        };
        // Next state when an LPS symbol is encountered
        private static final int[] PEM_NEXT_IF_LPS = {
            25, 1, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22,
            23, 1, 2, 4, 8, 12, 16, 18, 22
        };

        // Current state index and MPS polarity for each of the 32 contexts
        private static final int[] pemStatus = new int[32];
        private static final int[] pemMPS = new int[32];

        /** Resets all PEM contexts to state 0 with MPS=0 */
        static void pemPrepare() {
            for (int i = 0; i < 32; i++) {
                pemStatus[i] = 0;
                pemMPS[i] = 0;
            }
        }

        /**
         * Returns the next decoded bit for the given context, and evolves the context state on run
         * boundaries. The raw BG bit is XOR-ed with the current MPS polarity so that 0 always means
         * "most probable".
         */
        static int pemGetBit(byte[] rom, int[] mmc, int romSize, int context) {
            int[] endOfRun = new int[1];

            int currStatus = pemStatus[context] & 0xFF;
            int codeNum = PEM_CODE_NUM[currStatus];
            int currentMPS = pemMPS[context] & 0xFF;

            int bit = bgGetBit(rom, mmc, romSize, codeNum, endOfRun);

            // Evolve the state machine at the end of each run
            if (endOfRun[0] != 0) {
                if (bit != 0) {
                    // LPS — possibly flip the MPS sense at the lowest states
                    if ((currStatus & 0xFE) == 0) {
                        pemMPS[context] = (pemMPS[context] ^ 0x01) & 0xFF;
                    }
                    pemStatus[context] = PEM_NEXT_IF_LPS[currStatus] & 0xFF;
                } else {
                    // MPS run end — move toward higher-probability state
                    pemStatus[context] = PEM_NEXT_IF_MPS[currStatus] & 0xFF;
                }
            }

            // XOR with MPS polarity to produce the actual output bit
            return (bit ^ currentMPS) & 0xFF;
        }

        // ====================================================================
        //  CM — Context Model
        //
        //  Selects the correct PEM context for each decoded bit based on:
        //    - The current bitplane index (determined by the bitplanes mode)
        //    - A sliding history window of recently decoded bits per bitplane
        //    - The context bits mode (how many history bits feed into the context)
        //
        //  The header byte at the start of each compressed block encodes:
        //    bits 7-6  bitplanesInfo   — 2bpp/4bpp/8bpp interleave order
        //    bits 5-4  contextBitsInfo — number of history bits used
        // ====================================================================
        private static int cmBitplanesInfo;
        private static int cmContextBitsInfo;
        private static int cmBitNumber; // counts bits decoded so far (uint8)
        private static int cmCurrBitplane; // which bitplane is being decoded
        private static final int[] cmPrevBits = new int[8]; // 16-bit shift register per bitplane

        /**
         * Reads the compressed block header and initialises the context model. The header byte is
         * consumed from the input stream before decompression begins.
         */
        static void cmPrepare(byte[] rom, int[] mmc, int romSize, int firstByte) {
            int header = romRead(rom, mmc, romSize, firstByte) & 0xFF;
            cmBitplanesInfo = header & 0xC0;
            cmContextBitsInfo = header & 0x30;
            cmBitNumber = 0;
            for (int i = 0; i < 8; i++) cmPrevBits[i] = 0;

            // Set the starting bitplane based on the interleave mode
            switch (cmBitplanesInfo) {
                case 0x00:
                    cmCurrBitplane = 1;
                    break; // 2bpp: starts at plane 1
                case 0x40:
                    cmCurrBitplane = 7;
                    break; // 4bpp: starts at plane 7
                case 0x80:
                    cmCurrBitplane = 3;
                    break; // 4bpp alt: starts at plane 3
                case 0xC0:
                    cmCurrBitplane = 0;
                    break; // 8bpp: starts at plane 0
            }
        }

        /**
         * Returns the next decoded bit, automatically advancing the bitplane selector and context
         * computation as defined by the header flags.
         */
        static int cmGetBit(byte[] rom, int[] mmc, int romSize) {
            // --- Step 1: advance the current bitplane index ---
            switch (cmBitplanesInfo) {
                case 0x00:
                    // 2bpp: toggle between planes 0 and 1
                    cmCurrBitplane ^= 0x01;
                    break;
                case 0x40:
                    // 4bpp: toggle low bit; every 128 bits advance to the next pair
                    cmCurrBitplane ^= 0x01;
                    if ((cmBitNumber & 0x7F) == 0) cmCurrBitplane = (cmCurrBitplane + 2) & 0x07;
                    break;
                case 0x80:
                    // 4bpp alt: toggle low bit; every 128 bits toggle bit 1
                    cmCurrBitplane ^= 0x01;
                    if ((cmBitNumber & 0x7F) == 0) cmCurrBitplane ^= 0x02;
                    break;
                case 0xC0:
                    // 8bpp: bitplane cycles through 0-7 per bit
                    cmCurrBitplane = cmBitNumber & 0x07;
                    break;
            }

            // --- Step 2: build the PEM context from bitplane index and history ---
            int cb = cmPrevBits[cmCurrBitplane] & 0xFFFF;
            int currContext = (cmCurrBitplane & 0x01) << 4; // bit 4 = bitplane LSB

            switch (cmContextBitsInfo) {
                case 0x00:
                    currContext |= ((cb & 0x01C0) >> 5) | (cb & 0x0001);
                    break; // 4 history bits
                case 0x10:
                    currContext |= ((cb & 0x0180) >> 5) | (cb & 0x0001);
                    break; // 3 history bits
                case 0x20:
                    currContext |= ((cb & 0x00C0) >> 5) | (cb & 0x0001);
                    break; // 2 history bits
                case 0x30:
                    currContext |= ((cb & 0x0180) >> 5) | (cb & 0x0003);
                    break; // 3+1 history bits
            }

            // --- Step 3: decode the next bit from the selected PEM context ---
            int bit = pemGetBit(rom, mmc, romSize, currContext & 0x1F);

            // --- Step 4: shift the decoded bit into the bitplane history register ---
            cmPrevBits[cmCurrBitplane] = ((cmPrevBits[cmCurrBitplane] << 1) | bit) & 0xFFFF;

            // --- Step 5: advance the bit counter (wraps at 256) ---
            cmBitNumber = (cmBitNumber + 1) & 0xFF;

            return bit;
        }

        // ====================================================================
        //  OL — Output Layer
        //
        //  Assembles individual decoded bits into output bytes. The assembly
        //  order depends on the bitplanes mode:
        //
        //  0x00/0x40/0x80 (2bpp/4bpp):
        //    Bits for two bitplanes are decoded in parallel — 8 bits from
        //    plane A and 8 bits from plane B per pair. Plane A is written
        //    first, then plane B on the next call iteration.
        //    The local variable 'i' is reused as both a control flag and a
        //    rotating bit mask — this matches the exact MAME C behaviour.
        //
        //  0xC0 (8bpp):
        //    One byte per iteration, bits decoded LSB-first.
        // ====================================================================

        /**
         * Produces 'length' decompressed bytes into outBuf[], consuming bits from the CM stage in
         * the interleave order encoded in bitplanesInfo.
         *
         * <p>For the 2bpp/4bpp modes (cases 0x00/0x40/0x80) the local variable 'i' serves a dual
         * purpose: when non-zero it acts as a rotating bit mask driving the inner decode loop; when
         * zero it signals that a previously decoded second-bitplane byte should be flushed to
         * output. This is an exact port of the MAME OL_launch() C logic.
         */
        static void olLaunch(
                byte[] rom, int[] mmc, int romSize, int bitplanesInfo, int length, byte[] outBuf) {
            int outPos = 0;

            switch (bitplanesInfo) {
                case 0x00:
                case 0x40:
                case 0x80:
                    {
                        // i starts non-zero to trigger the decode branch on the first iteration
                        int i = 1;
                        int register2 = 0;

                        do {
                            if (i == 0) {
                                // Flush the second bitplane byte decoded in the previous pair
                                outBuf[outPos++] = (byte) register2;
                                i = (~0) & 0xFF; // 0xFF — non-zero, triggers decode next time
                            } else {
                                // Decode one pair: 8 bits for plane A (register1) and plane B
                                // (register2)
                                int register1 = 0;
                                register2 = 0;
                                for (i = 0x80; i != 0; i = (i >> 1) & 0xFF) {
                                    if (cmGetBit(rom, mmc, romSize) != 0) register1 |= i;
                                    if (cmGetBit(rom, mmc, romSize) != 0) register2 |= i;
                                }
                                // i == 0 after the loop — signals "flush register2 next iteration"
                                outBuf[outPos++] = (byte) register1;
                            }
                        } while (--length != 0);
                        break;
                    }

                case 0xC0:
                    {
                        // 8bpp — decode one byte at a time, LSB first
                        do {
                            int register1 = 0;
                            for (int bit = 0x01; (bit & 0xFF) != 0; bit = (bit << 1) & 0xFF) {
                                if (cmGetBit(rom, mmc, romSize) != 0) register1 |= bit;
                            }
                            outBuf[outPos++] = (byte) register1;
                        } while (--length != 0);
                        break;
                    }
            }
        }

        // ====================================================================
        //  Internal ROM read via the MMC bank registers
        // ====================================================================
        static int romRead(byte[] rom, int[] mmc, int romSize, int addr) {
            int romAddr = mmc[(addr >> 20) & 3] + (addr & 0x0FFFFF);
            if (romAddr >= 0 && romAddr < romSize) return rom[romAddr] & 0xFF;
            return 0;
        }

        // ====================================================================
        //  decompress — top-level entry point for the S-DD1 decompressor.
        //
        //  Initialises all six stages in sequence (IM ? BG ? PEM ? CM ? OL)
        //  and writes 'outLen' decompressed bytes into outBuf[].
        //  The first byte at inBuf is the header byte consumed by CM; the
        //  actual compressed bit stream begins at inBuf (with the first 4
        //  bits skipped by IM to account for the header nibble).
        // ====================================================================
        public static void decompress(
                byte[] rom, int[] mmc, int romSize, int inBuf, int outLen, byte[] outBuf) {
            imPrepare(inBuf); // set up serial bit reader
            bgPrepareAll(); // clear all 8 BG run counters
            pemPrepare(); // reset all 32 PEM contexts
            cmPrepare(rom, mmc, romSize, inBuf); // read header, init bitplane tracking

            // Extract the bitplanes mode from the header for the output layer
            int bitplanesInfo = romRead(rom, mmc, romSize, inBuf) & 0xC0;

            olLaunch(rom, mmc, romSize, bitplanesInfo, outLen, outBuf);
        }
    }
}
