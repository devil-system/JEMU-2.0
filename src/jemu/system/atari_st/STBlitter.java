/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the ST Blitter hardware component for Atari ST.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atari_st;

import jemu.core.device.*;

/**
 * Atari ST / Mega ST Blitter (BLiTTER – Block Transfer Processor)
 *
 * <p>Register map at 0xFF8A00-0xFF8A3F:
 *
 * <p>$FF8A00-$FF8A1E Halftone RAM (16 × word) $FF8A20 Source X increment (signed word) $FF8A22
 * Source Y increment (signed word) $FF8A24 Source address (long – bits 23-1 used) $FF8A28 End-mask
 * 1 (word – first word of line) $FF8A2A End-mask 2 (word – middle words) $FF8A2C End-mask 3 (word –
 * last word of line) $FF8A2E Dest X increment (signed word) $FF8A30 Dest Y increment (signed word)
 * $FF8A32 Dest address (long) $FF8A36 X count (word) $FF8A38 Y count (word) $FF8A3A HOP (byte)
 * $FF8A3B LOP (byte) $FF8A3C Control / status (byte) $FF8A3D Skew (byte)
 */
public class STBlitter extends Device
        implements jemu.core.device.RegisterBusActivity.Source,
                jemu.core.device.VideoBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();
    private final transient jemu.core.device.VideoBusActivity boardMemory =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return boardMemory;
    }

    protected STMemory memory;

    // Registers
    protected int[] halftone = new int[16]; // 16-bit each
    protected int srcXInc, srcYInc; // signed 16-bit
    protected int srcAddr; // 23-bit
    protected int endMask1, endMask2, endMask3;
    protected int dstXInc, dstYInc; // signed 16-bit
    protected int dstAddr; // 23-bit
    protected int xCount, yCount; // 16-bit unsigned
    protected int hop;
    protected int lop;
    protected int control;
    protected int skew;

    // Internal
    protected int xCountReset;
    protected boolean busy = false;

    public STBlitter(STMemory memory) {
        super("ST Blitter");
        this.memory = memory;
        reset();
    }

    @Override
    public void reset() {
        for (int i = 0; i < 16; i++) halftone[i] = 0;
        srcXInc = srcYInc = 0;
        srcAddr = 0;
        endMask1 = endMask2 = endMask3 = 0xFFFF;
        dstXInc = dstYInc = 0;
        dstAddr = 0;
        xCount = yCount = 0;
        hop = 0;
        lop = 0;
        control = 0;
        skew = 0;
        xCountReset = 0;
        busy = false;
    }

    // ------------------------------------------------------------------
    // Register read
    // ------------------------------------------------------------------

    public int readRegister(int address) {
        boardRegisters.transfer(1);

        // Halftone RAM: $FF8A00-$FF8A1F (16 words)
        if (address >= 0xFF8A00 && address <= 0xFF8A1F) {
            int idx = (address - 0xFF8A00) >> 1;
            return ((address & 1) == 0) ? (halftone[idx] >> 8) & 0xFF : halftone[idx] & 0xFF;
        }

        switch (address) {
                // Source X/Y increment
            case 0xFF8A20:
                return (srcXInc >> 8) & 0xFF;
            case 0xFF8A21:
                return srcXInc & 0xFF;
            case 0xFF8A22:
                return (srcYInc >> 8) & 0xFF;
            case 0xFF8A23:
                return srcYInc & 0xFF;
                // Source address (bits 23-1; bit 0 always 0)
            case 0xFF8A24:
                return 0x00;
            case 0xFF8A25:
                return (srcAddr >> 16) & 0xFF;
            case 0xFF8A26:
                return (srcAddr >> 8) & 0xFF;
            case 0xFF8A27:
                return srcAddr & 0xFF;
                // End masks
            case 0xFF8A28:
                return (endMask1 >> 8) & 0xFF;
            case 0xFF8A29:
                return endMask1 & 0xFF;
            case 0xFF8A2A:
                return (endMask2 >> 8) & 0xFF;
            case 0xFF8A2B:
                return endMask2 & 0xFF;
            case 0xFF8A2C:
                return (endMask3 >> 8) & 0xFF;
            case 0xFF8A2D:
                return endMask3 & 0xFF;
                // Dest X/Y increment
            case 0xFF8A2E:
                return (dstXInc >> 8) & 0xFF;
            case 0xFF8A2F:
                return dstXInc & 0xFF;
            case 0xFF8A30:
                return (dstYInc >> 8) & 0xFF;
            case 0xFF8A31:
                return dstYInc & 0xFF;
                // Dest address
            case 0xFF8A32:
                return 0x00;
            case 0xFF8A33:
                return (dstAddr >> 16) & 0xFF;
            case 0xFF8A34:
                return (dstAddr >> 8) & 0xFF;
            case 0xFF8A35:
                return dstAddr & 0xFF;
                // Counts
            case 0xFF8A36:
                return (xCount >> 8) & 0xFF;
            case 0xFF8A37:
                return xCount & 0xFF;
            case 0xFF8A38:
                return (yCount >> 8) & 0xFF;
            case 0xFF8A39:
                return yCount & 0xFF;
                // Operation bytes
            case 0xFF8A3A:
                return hop;
            case 0xFF8A3B:
                return lop;
                // Control: bit 7 = BUSY
            case 0xFF8A3C:
                return control | (busy ? 0x80 : 0x00);
            case 0xFF8A3D:
                return skew;
            default:
                return 0xFF;
        }
    }

    // ------------------------------------------------------------------
    // Register write
    // ------------------------------------------------------------------

    public void writeRegister(int address, int value) {
        boardRegisters.transfer(-1);
        value &= 0xFF;

        // Halftone RAM
        if (address >= 0xFF8A00 && address <= 0xFF8A1F) {
            int idx = (address - 0xFF8A00) >> 1;
            if ((address & 1) == 0) halftone[idx] = (halftone[idx] & 0x00FF) | (value << 8);
            else halftone[idx] = (halftone[idx] & 0xFF00) | value;
            return;
        }

        switch (address) {
                // Source X increment (signed 16-bit)
            case 0xFF8A20:
                srcXInc = signExtWord((srcXInc & 0x00FF) | (value << 8));
                break;
            case 0xFF8A21:
                srcXInc = signExtWord((srcXInc & 0xFF00) | value);
                break;
                // Source Y increment
            case 0xFF8A22:
                srcYInc = signExtWord((srcYInc & 0x00FF) | (value << 8));
                break;
            case 0xFF8A23:
                srcYInc = signExtWord((srcYInc & 0xFF00) | value);
                break;
                // Source address (bits 23-1; bit 0 ignored)
            case 0xFF8A24:
                break; // always 0
            case 0xFF8A25:
                srcAddr = (srcAddr & 0x00FFFF) | ((value & 0x3F) << 16);
                break;
            case 0xFF8A26:
                srcAddr = (srcAddr & 0xFF00FF) | (value << 8);
                break;
            case 0xFF8A27:
                srcAddr = (srcAddr & 0xFFFF00) | (value & 0xFE);
                break;
                // End masks
            case 0xFF8A28:
                endMask1 = (endMask1 & 0x00FF) | (value << 8);
                break;
            case 0xFF8A29:
                endMask1 = (endMask1 & 0xFF00) | value;
                break;
            case 0xFF8A2A:
                endMask2 = (endMask2 & 0x00FF) | (value << 8);
                break;
            case 0xFF8A2B:
                endMask2 = (endMask2 & 0xFF00) | value;
                break;
            case 0xFF8A2C:
                endMask3 = (endMask3 & 0x00FF) | (value << 8);
                break;
            case 0xFF8A2D:
                endMask3 = (endMask3 & 0xFF00) | value;
                break;
                // Dest X/Y increment
            case 0xFF8A2E:
                dstXInc = signExtWord((dstXInc & 0x00FF) | (value << 8));
                break;
            case 0xFF8A2F:
                dstXInc = signExtWord((dstXInc & 0xFF00) | value);
                break;
            case 0xFF8A30:
                dstYInc = signExtWord((dstYInc & 0x00FF) | (value << 8));
                break;
            case 0xFF8A31:
                dstYInc = signExtWord((dstYInc & 0xFF00) | value);
                break;
                // Dest address
            case 0xFF8A32:
                break;
            case 0xFF8A33:
                dstAddr = (dstAddr & 0x00FFFF) | ((value & 0x3F) << 16);
                break;
            case 0xFF8A34:
                dstAddr = (dstAddr & 0xFF00FF) | (value << 8);
                break;
            case 0xFF8A35:
                dstAddr = (dstAddr & 0xFFFF00) | (value & 0xFE);
                break;
                // X/Y count
            case 0xFF8A36:
                xCount = (xCount & 0x00FF) | (value << 8);
                break;
            case 0xFF8A37:
                xCount = (xCount & 0xFF00) | value;
                break;
            case 0xFF8A38:
                yCount = (yCount & 0x00FF) | (value << 8);
                break;
            case 0xFF8A39:
                yCount = (yCount & 0xFF00) | value;
                break;
                // HOP / LOP
            case 0xFF8A3A:
                hop = value & 0x03;
                break;
            case 0xFF8A3B:
                lop = value & 0x0F;
                break;
                // Control: writing bit 7 = 1 starts the blit
            case 0xFF8A3C:
                control = value & 0x7F; // store without busy bit
                if ((value & 0x80) != 0 && yCount > 0) {
                    xCountReset = (xCount == 0) ? 65536 : xCount;
                    executeBlit();
                }
                break;
                // Skew
            case 0xFF8A3D:
                skew = value;
                break;
        }
    }

    // ------------------------------------------------------------------
    // Sign-extend a 16-bit value to a Java int
    // ------------------------------------------------------------------

    protected int signExtWord(int value) {
        value &= 0xFFFF;
        return (value & 0x8000) != 0 ? (value | 0xFFFF0000) : value;
    }

    // ------------------------------------------------------------------
    // Blit execution
    // ------------------------------------------------------------------

    protected void executeBlit() {
        busy = true;

        final int skewVal = skew & 0x0F;
        final boolean fxsr = (skew & 0x80) != 0; // extra source read
        final boolean nfsr = (skew & 0x40) != 0; // no final source read
        final boolean smudge = (control & 0x20) != 0;
        int halftoneLineNum = control & 0x0F;

        final byte[] ram = memory.getRAM();
        final int ramSize = memory.getRAMSize();

        int localXCount = xCountReset;
        int localYCount = (yCount == 0) ? 65536 : yCount;

        // Shift pipeline register (holds two consecutive source words)
        int srcPipeline = 0;

        while (localYCount > 0) {

            int xc = localXCount;
            boolean first = true;

            // Optional extra source read at the start of a line (FXSR)
            if (fxsr) {
                srcPipeline = readWordMem(ram, ramSize, srcAddr) << 16;
                srcAddr = (srcAddr + srcXInc) & 0xFFFFFF;
            }

            while (xc > 0) {

                // ---- Determine end mask for this word ----
                int endMask;
                if (localXCount == 1) {
                    // Single word on this line: combine first + last mask
                    endMask = endMask1 & endMask3;
                } else if (first) {
                    endMask = endMask1;
                } else if (xc == 1) {
                    endMask = endMask3;
                } else {
                    endMask = endMask2;
                }

                // ---- Source read (skip final read if NFSR + last word) ----
                if (!nfsr || xc > 1) {
                    int srcWord = readWordMem(ram, ramSize, srcAddr);
                    srcPipeline = (srcPipeline << 16) | srcWord;
                    srcAddr = (srcAddr + srcXInc) & 0xFFFFFF;
                } else {
                    srcPipeline <<= 16;
                }

                // ---- Skew shift ----
                int shifted = (srcPipeline >>> (32 - 16 - skewVal)) & 0xFFFF;

                // ---- Halftone pattern ----
                int htWord = smudge ? halftone[shifted & 0x0F] : halftone[halftoneLineNum];

                // ---- HOP (halftone operation) ----
                int hopResult;
                switch (hop) {
                    case 0:
                        hopResult = 0xFFFF;
                        break;
                    case 1:
                        hopResult = htWord;
                        break;
                    case 2:
                        hopResult = shifted;
                        break;
                    default:
                        hopResult = shifted & htWord;
                        break; // 3
                }

                // ---- Read destination ----
                int dstWord = readWordMem(ram, ramSize, dstAddr);

                // ---- LOP (16 minterm logical operations) ----
                int lopResult;
                switch (lop) {
                    case 0:
                        lopResult = 0;
                        break;
                    case 1:
                        lopResult = hopResult & dstWord;
                        break;
                    case 2:
                        lopResult = hopResult & ~dstWord;
                        break;
                    case 3:
                        lopResult = hopResult;
                        break;
                    case 4:
                        lopResult = ~hopResult & dstWord;
                        break;
                    case 5:
                        lopResult = dstWord;
                        break;
                    case 6:
                        lopResult = hopResult ^ dstWord;
                        break;
                    case 7:
                        lopResult = hopResult | dstWord;
                        break;
                    case 8:
                        lopResult = ~hopResult & ~dstWord;
                        break;
                    case 9:
                        lopResult = ~hopResult ^ dstWord;
                        break;
                    case 10:
                        lopResult = ~dstWord;
                        break;
                    case 11:
                        lopResult = hopResult | ~dstWord;
                        break;
                    case 12:
                        lopResult = ~hopResult;
                        break;
                    case 13:
                        lopResult = ~hopResult | dstWord;
                        break;
                    case 14:
                        lopResult = ~hopResult | ~dstWord;
                        break;
                    default:
                        lopResult = 0xFFFF;
                        break; // 15
                }

                // ---- Apply end mask and write destination ----
                int result = (lopResult & endMask) | (dstWord & ~endMask);
                writeWordMem(ram, ramSize, dstAddr, result);

                // ---- Advance destination pointer ----
                if (xc == 1) {
                    // End of line: apply Y increment
                    dstAddr = (dstAddr + dstYInc) & 0xFFFFFF;
                } else {
                    dstAddr = (dstAddr + dstXInc) & 0xFFFFFF;
                }

                first = false;
                xc--;
            }

            // End of line: apply source Y increment
            // (srcAddr already advanced word-by-word; srcYInc is
            //  relative to the start of the *next* line)
            srcAddr = (srcAddr + srcYInc) & 0xFFFFFF;

            // Advance halftone line counter
            halftoneLineNum = (halftoneLineNum + 1) & 0x0F;

            localYCount--;
        }

        // Blit complete
        yCount = 0;
        control &= 0x0F; // preserve halftone-line counter, clear flags
        busy = false;
    }

    // ------------------------------------------------------------------
    // Memory helpers (direct RAM access for speed)
    // ------------------------------------------------------------------

    protected int readWordMem(byte[] ram, int size, int addr) {
        addr &= 0xFFFFFF;
        if (addr + 1 < size) {
            boardMemory.transfer(2);
            return ((ram[addr] & 0xFF) << 8) | (ram[addr + 1] & 0xFF);
        }
        return 0;
    }

    protected void writeWordMem(byte[] ram, int size, int addr, int value) {
        addr &= 0xFFFFFF;
        if (addr + 1 < size) {
            boardMemory.transfer(-2);
            ram[addr] = (byte) ((value >> 8) & 0xFF);
            ram[addr + 1] = (byte) (value & 0xFF);
        }
    }
}
