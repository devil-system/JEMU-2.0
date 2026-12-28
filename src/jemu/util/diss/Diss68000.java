/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Disassembler for the Motorola 68000 CPU.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.diss;

import jemu.core.*;
import jemu.core.device.memory.*;

/**
 * Disassembler for the Motorola 68000 CPU.
 *
 * <p>Supports all standard 68000 instructions including: - Data movement (MOVE, MOVEM, MOVEP,
 * MOVEQ, LEA, PEA, EXG, SWAP) - Arithmetic (ADD, SUB, MUL, DIV, NEG, CMP, CLR, EXT) - Logic (AND,
 * OR, EOR, NOT, TST) - Shift/Rotate (ASL, ASR, LSL, LSR, ROL, ROR, ROXL, ROXR) - Bit manipulation
 * (BTST, BSET, BCLR, BCHG) - BCD (ABCD, SBCD, NBCD) - Program control (BRA, BSR, Bcc, DBcc, JMP,
 * JSR, RTS, RTE, RTR) - System control (TRAP, CHK, STOP, RESET, NOP, etc.)
 *
 * <p>All 68000 addressing modes are supported: - Data/Address register direct - Address register
 * indirect (with post-increment, pre-decrement, displacement, index) - Absolute short/long -
 * PC-relative (with displacement, index) - Immediate
 *
 * @author Markus
 */
public class Diss68000 extends Disassembler {

    // ========================================================================
    // Size constants (matching CPU)
    // ========================================================================
    protected static final int SIZE_BYTE = 0;
    protected static final int SIZE_WORD = 1;
    protected static final int SIZE_LONG = 2;

    // ========================================================================
    // Condition code names
    // ========================================================================
    protected static final String[] CONDITION_CODES = {
        "T", "F", "HI", "LS", "CC", "CS", "NE", "EQ",
        "VC", "VS", "PL", "MI", "GE", "LT", "GT", "LE"
    };

    // ========================================================================
    // Size suffix characters
    // ========================================================================
    protected static final String[] SIZE_SUFFIX = {".B", ".W", ".L"};

    public Diss68000() {
        super();
        addrMask = 0x00FFFFFF; // 24-bit address space
    }

    // ========================================================================
    // Address advancement
    // ========================================================================
    @Override
    protected int nextAddress(int[] address) {
        int result = address[0];
        address[0] = (result + 1) & addrMask;
        return result;
    }

    // ========================================================================
    // Big-endian word/long read helpers
    // ========================================================================
    protected int readWord(Memory memory, int[] address) {
        int hi = memory.readByte(nextAddress(address), config) & 0xFF;
        int lo = memory.readByte(nextAddress(address), config) & 0xFF;
        return (hi << 8) | lo;
    }

    protected int readLong(Memory memory, int[] address) {
        int hi = readWord(memory, address);
        int lo = readWord(memory, address);
        return (hi << 16) | (lo & 0xFFFF);
    }

    /** Peek a word at the given address without advancing the pointer. */
    protected int peekWord(Memory memory, int addr) {
        int hi = memory.readByte(addr & addrMask, config) & 0xFF;
        int lo = memory.readByte((addr + 1) & addrMask, config) & 0xFF;
        return (hi << 8) | lo;
    }

    // ========================================================================
    // Main disassembly entry point
    // ========================================================================
    @Override
    public String disassemble(Memory memory, int[] address) {
        int startAddr = address[0];
        int opcode = readWord(memory, address);
        return decodeOpcode(memory, address, startAddr, opcode);
    }

    /** Disassemble with address display and optional hex dump. */
    @Override
    public String disassemble(Memory memory, int[] address, boolean showAddr, int dataPos) {
        int start = address[0];
        String result = "";

        if (showAddr) {
            result = String.format("%06X  ", start & 0x00FFFFFF);
        }

        result += disassemble(memory, address);

        if (dataPos != 0) {
            while (result.length() < dataPos) result += " ";
            for (int i = start; i != address[0]; i = (i + 1) & addrMask) {
                if (i != start && ((i - start) & 1) == 0) result += " ";
                result += Util.hex((byte) memory.readByte(i, config));
            }
        }
        return result;
    }

    // ========================================================================
    // Top-level opcode decoder
    // ========================================================================
    protected String decodeOpcode(Memory memory, int[] address, int startAddr, int opcode) {
        int top4 = (opcode >> 12) & 0xF;

        switch (top4) {
            case 0x0:
                return decode0(memory, address, startAddr, opcode);
            case 0x1:
                return decodeMOVE(memory, address, startAddr, opcode, SIZE_BYTE);
            case 0x2:
                return decodeMOVE(memory, address, startAddr, opcode, SIZE_LONG);
            case 0x3:
                return decodeMOVE(memory, address, startAddr, opcode, SIZE_WORD);
            case 0x4:
                return decode4(memory, address, startAddr, opcode);
            case 0x5:
                return decode5(memory, address, startAddr, opcode);
            case 0x6:
                return decode6(memory, address, startAddr, opcode);
            case 0x7:
                return decode7(opcode);
            case 0x8:
                return decode8(memory, address, startAddr, opcode);
            case 0x9:
                return decode9(memory, address, startAddr, opcode);
            case 0xA:
                return "DC.W    $" + Util.hex((short) opcode) + "  ; Line-A";
            case 0xB:
                return decodeB(memory, address, startAddr, opcode);
            case 0xC:
                return decodeC(memory, address, startAddr, opcode);
            case 0xD:
                return decodeD(memory, address, startAddr, opcode);
            case 0xE:
                return decodeE(memory, address, startAddr, opcode);
            case 0xF:
                return "DC.W    $" + Util.hex((short) opcode) + "  ; Line-F";
            default:
                return "DC.W    $" + Util.hex((short) opcode);
        }
    }

    // ========================================================================
    // Effective Address formatting
    // ========================================================================

    /**
     * Format an effective address given mode (3 bits) and register (3 bits). Reads extension words
     * from memory as needed.
     *
     * @param memory Memory to read extension words from
     * @param address Current address pointer (advanced as words are read)
     * @param mode EA mode field (bits 5-3 of relevant opcode portion)
     * @param reg EA register field (bits 2-0)
     * @param size Operation size (for immediate mode display)
     * @param pcBase PC value at start of extension words (for PC-relative)
     * @return Formatted EA string
     */
    protected String formatEA(
            Memory memory, int[] address, int mode, int reg, int size, int pcBase) {
        switch (mode) {
            case 0: // Dn
                return "D" + reg;

            case 1: // An
                return "A" + reg;

            case 2: // (An)
                return "(A" + reg + ")";

            case 3: // (An)+
                return "(A" + reg + ")+";

            case 4: // -(An)
                return "-(A" + reg + ")";

            case 5:
                { // d16(An)
                    int disp = readWord(memory, address);
                    return formatSignedDisp16(disp) + "(A" + reg + ")";
                }

            case 6:
                { // d8(An,Xn.s)
                    int ext = readWord(memory, address);
                    return formatIndexed("A" + reg, ext);
                }

            case 7:
                { // Absolute / PC-relative / Immediate
                    switch (reg) {
                        case 0:
                            { // (xxx).W - Absolute short
                                int addr = readWord(memory, address);
                                // Sign-extend to show as 24-bit
                                int extended = (short) addr;
                                return "$" + Util.hex((short) addr) + ".W";
                            }
                        case 1:
                            { // (xxx).L - Absolute long
                                int addr = readLong(memory, address);
                                return "$" + String.format("%08X", addr) + ".L";
                            }
                        case 2:
                            { // d16(PC) - PC relative with displacement
                                int base = address[0]; // PC of extension word
                                int disp = readWord(memory, address);
                                int target = (base + (short) disp) & addrMask;
                                return formatSignedDisp16(disp)
                                        + "(PC)"
                                        + "  {$"
                                        + String.format("%06X", target)
                                        + "}";
                            }
                        case 3:
                            { // d8(PC,Xn.s) - PC relative with index
                                int base = address[0]; // PC of extension word
                                int ext = readWord(memory, address);
                                return formatIndexedPC(ext, base);
                            }
                        case 4:
                            { // #imm - Immediate
                                return formatImmediate(memory, address, size);
                            }
                        default:
                            return "???";
                    }
                }

            default:
                return "???";
        }
    }

    /** Format EA using the standard 6-bit EA field from the opcode. */
    protected String formatEA(Memory memory, int[] address, int opcode, int size) {
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;
        return formatEA(memory, address, mode, reg, size, address[0]);
    }

    /** Format a signed 16-bit displacement. */
    protected String formatSignedDisp16(int disp) {
        short s = (short) disp;
        if (s < 0) {
            return "-$" + Util.hex((short) (-s));
        } else {
            return "$" + Util.hex((short) s);
        }
    }

    /** Format indexed addressing: d8(An/PC,Xn.W/L) */
    protected String formatIndexed(String baseReg, int ext) {
        int disp = (byte) (ext & 0xFF);
        int xn = (ext >> 12) & 7;
        boolean isAddr = (ext & 0x8000) != 0;
        boolean isLong = (ext & 0x0800) != 0;

        String xreg = (isAddr ? "A" : "D") + xn;
        String xsize = isLong ? ".L" : ".W";

        String dispStr;
        if (disp < 0) {
            dispStr = "-$" + Util.hex((byte) (-disp));
        } else {
            dispStr = "$" + Util.hex((byte) disp);
        }

        return dispStr + "(" + baseReg + "," + xreg + xsize + ")";
    }

    /** Format PC-relative indexed addressing. */
    protected String formatIndexedPC(int ext, int pcBase) {
        int disp = (byte) (ext & 0xFF);
        int xn = (ext >> 12) & 7;
        boolean isAddr = (ext & 0x8000) != 0;
        boolean isLong = (ext & 0x0800) != 0;

        String xreg = (isAddr ? "A" : "D") + xn;
        String xsize = isLong ? ".L" : ".W";

        String dispStr;
        if (disp < 0) {
            dispStr = "-$" + Util.hex((byte) (-disp));
        } else {
            dispStr = "$" + Util.hex((byte) disp);
        }

        return dispStr + "(PC," + xreg + xsize + ")";
    }

    /** Format an immediate value based on operation size. */
    protected String formatImmediate(Memory memory, int[] address, int size) {
        switch (size) {
            case SIZE_BYTE:
                {
                    int val = readWord(memory, address) & 0xFF;
                    return "#$" + Util.hex((byte) val);
                }
            case SIZE_WORD:
                {
                    int val = readWord(memory, address);
                    return "#$" + Util.hex((short) val);
                }
            case SIZE_LONG:
                {
                    int val = readLong(memory, address);
                    return "#$" + String.format("%08X", val);
                }
            default:
                return "#???";
        }
    }

    // ========================================================================
    // Register list formatting (for MOVEM)
    // ========================================================================

    /**
     * Format a register list mask for MOVEM.
     *
     * @param mask 16-bit register mask
     * @param reverse true for predecrement mode (reversed bit order)
     */
    protected String formatRegList(int mask, boolean reverse) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;

        if (reverse) {
            // Predecrement: bit 0 = A7, bit 15 = D0
            int reversed = 0;
            for (int i = 0; i < 16; i++) {
                if ((mask & (1 << i)) != 0) {
                    reversed |= (1 << (15 - i));
                }
            }
            mask = reversed;
        }

        // Format D registers (bits 0-7)
        first = formatRegRange(sb, mask, 0, 7, "D", first);
        // Format A registers (bits 8-15)
        formatRegRange(sb, mask, 8, 15, "A", first);

        return sb.toString();
    }

    /** Helper to format a range of registers, collapsing consecutive runs. */
    protected boolean formatRegRange(
            StringBuilder sb, int mask, int startBit, int endBit, String prefix, boolean first) {
        int i = startBit;
        while (i <= endBit) {
            if ((mask & (1 << i)) != 0) {
                if (!first) sb.append("/");
                first = false;

                int rangeStart = i;
                while (i + 1 <= endBit && (mask & (1 << (i + 1))) != 0) {
                    i++;
                }
                int rangeEnd = i;

                sb.append(prefix).append(rangeStart - startBit);
                if (rangeEnd > rangeStart + 1) {
                    sb.append("-").append(prefix).append(rangeEnd - startBit);
                } else if (rangeEnd == rangeStart + 1) {
                    sb.append("/").append(prefix).append(rangeEnd - startBit);
                }
            }
            i++;
        }
        return first;
    }

    // ========================================================================
    // 0x0 - Bit manipulation / Immediate / MOVEP
    // ========================================================================
    protected String decode0(Memory memory, int[] address, int startAddr, int opcode) {
        int srcMode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;

        // Dynamic bit operations (register specified)
        if ((opcode & 0x0100) != 0) {
            int bitReg = (opcode >> 9) & 7;

            // Check for MOVEP
            if (srcMode == 1) {
                return decodeMOVEP(memory, address, opcode);
            }

            String ea =
                    formatEA(
                            memory,
                            address,
                            srcMode,
                            srcReg,
                            srcMode == 0 ? SIZE_LONG : SIZE_BYTE,
                            address[0]);

            switch ((opcode >> 6) & 3) {
                case 0:
                    return pad("BTST") + "D" + bitReg + "," + ea;
                case 1:
                    return pad("BCHG") + "D" + bitReg + "," + ea;
                case 2:
                    return pad("BCLR") + "D" + bitReg + "," + ea;
                case 3:
                    return pad("BSET") + "D" + bitReg + "," + ea;
            }
        }

        // Static bit operations (immediate bit number)
        if ((opcode & 0x0F00) == 0x0800) {
            int bit = readWord(memory, address) & 0xFF;
            String bitStr = "#" + bit;
            String ea =
                    formatEA(
                            memory,
                            address,
                            srcMode,
                            srcReg,
                            srcMode == 0 ? SIZE_LONG : SIZE_BYTE,
                            address[0]);

            switch ((opcode >> 6) & 3) {
                case 0:
                    return pad("BTST") + bitStr + "," + ea;
                case 1:
                    return pad("BCHG") + bitStr + "," + ea;
                case 2:
                    return pad("BCLR") + bitStr + "," + ea;
                case 3:
                    return pad("BSET") + bitStr + "," + ea;
            }
        }

        // Immediate operations
        int size = (opcode >> 6) & 3;
        if (size == 3) {
            return "DC.W    $" + Util.hex((short) opcode);
        }

        String sizeSuffix = SIZE_SUFFIX[size];

        switch ((opcode >> 9) & 7) {
            case 0:
                { // ORI
                    String imm = formatImmediate(memory, address, size);
                    if (srcMode == 7 && srcReg == 4) {
                        if (size == SIZE_BYTE) return pad("ORI") + imm + ",CCR";
                        else if (size == SIZE_WORD) return pad("ORI") + imm + ",SR";
                    }
                    String ea = formatEA(memory, address, srcMode, srcReg, size, address[0]);
                    return pad("ORI" + sizeSuffix) + imm + "," + ea;
                }
            case 1:
                { // ANDI
                    String imm = formatImmediate(memory, address, size);
                    if (srcMode == 7 && srcReg == 4) {
                        if (size == SIZE_BYTE) return pad("ANDI") + imm + ",CCR";
                        else if (size == SIZE_WORD) return pad("ANDI") + imm + ",SR";
                    }
                    String ea = formatEA(memory, address, srcMode, srcReg, size, address[0]);
                    return pad("ANDI" + sizeSuffix) + imm + "," + ea;
                }
            case 2:
                { // SUBI
                    String imm = formatImmediate(memory, address, size);
                    String ea = formatEA(memory, address, srcMode, srcReg, size, address[0]);
                    return pad("SUBI" + sizeSuffix) + imm + "," + ea;
                }
            case 3:
                { // ADDI
                    String imm = formatImmediate(memory, address, size);
                    String ea = formatEA(memory, address, srcMode, srcReg, size, address[0]);
                    return pad("ADDI" + sizeSuffix) + imm + "," + ea;
                }
            case 5:
                { // EORI
                    String imm = formatImmediate(memory, address, size);
                    if (srcMode == 7 && srcReg == 4) {
                        if (size == SIZE_BYTE) return pad("EORI") + imm + ",CCR";
                        else if (size == SIZE_WORD) return pad("EORI") + imm + ",SR";
                    }
                    String ea = formatEA(memory, address, srcMode, srcReg, size, address[0]);
                    return pad("EORI" + sizeSuffix) + imm + "," + ea;
                }
            case 6:
                { // CMPI
                    String imm = formatImmediate(memory, address, size);
                    String ea = formatEA(memory, address, srcMode, srcReg, size, address[0]);
                    return pad("CMPI" + sizeSuffix) + imm + "," + ea;
                }
            default:
                return "DC.W    $" + Util.hex((short) opcode);
        }
    }

    // ========================================================================
    // MOVEP
    // ========================================================================
    protected String decodeMOVEP(Memory memory, int[] address, int opcode) {
        int dataReg = (opcode >> 9) & 7;
        int addrReg = opcode & 7;
        int disp = readWord(memory, address);
        String dispStr = formatSignedDisp16(disp);

        switch ((opcode >> 6) & 3) {
            case 0: // MOVEP.W d(An),Dn
                return pad("MOVEP.W") + dispStr + "(A" + addrReg + "),D" + dataReg;
            case 1: // MOVEP.L d(An),Dn
                return pad("MOVEP.L") + dispStr + "(A" + addrReg + "),D" + dataReg;
            case 2: // MOVEP.W Dn,d(An)
                return pad("MOVEP.W") + "D" + dataReg + "," + dispStr + "(A" + addrReg + ")";
            case 3: // MOVEP.L Dn,d(An)
                return pad("MOVEP.L") + "D" + dataReg + "," + dispStr + "(A" + addrReg + ")";
            default:
                return "DC.W    $" + Util.hex((short) opcode);
        }
    }

    // ========================================================================
    // MOVE (0x1, 0x2, 0x3)
    // ========================================================================
    protected String decodeMOVE(Memory memory, int[] address, int startAddr, int opcode, int size) {
        int srcMode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;
        int dstReg = (opcode >> 9) & 7;
        int dstMode = (opcode >> 6) & 7;

        String src = formatEA(memory, address, srcMode, srcReg, size, address[0]);
        String dst;

        if (dstMode == EA_AN_MODE(1)) {
            // MOVEA
            dst = formatEA(memory, address, dstMode, dstReg, size, address[0]);
            return pad("MOVEA" + SIZE_SUFFIX[size]) + src + "," + dst;
        }

        dst = formatEA(memory, address, dstMode, dstReg, size, address[0]);
        return pad("MOVE" + SIZE_SUFFIX[size]) + src + "," + dst;
    }

    /**
     * Helper to check for address register mode in MOVE destination encoding. MOVE destination
     * encoding: mode is bits 8-6, reg is bits 11-9. Mode 1 = address register = MOVEA.
     */
    private int EA_AN_MODE(int m) {
        return m;
    }

    // ========================================================================
    // 0x4 - Miscellaneous
    // ========================================================================
    protected String decode4(Memory memory, int[] address, int startAddr, int opcode) {
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;

        // MOVE from SR
        if ((opcode & 0xFFC0) == 0x40C0) {
            String ea = formatEA(memory, address, mode, reg, SIZE_WORD, address[0]);
            return pad("MOVE.W") + "SR," + ea;
        }

        // NEGX
        if ((opcode & 0xFF00) == 0x4000) {
            int size = (opcode >> 6) & 3;
            if (size == 3) return "DC.W    $" + Util.hex((short) opcode);
            String ea = formatEA(memory, address, mode, reg, size, address[0]);
            return pad("NEGX" + SIZE_SUFFIX[size]) + ea;
        }

        // MOVE to CCR
        if ((opcode & 0xFFC0) == 0x44C0) {
            String ea = formatEA(memory, address, mode, reg, SIZE_WORD, address[0]);
            return pad("MOVE.W") + ea + ",CCR";
        }

        // NEG
        if ((opcode & 0xFF00) == 0x4400) {
            int size = (opcode >> 6) & 3;
            if (size == 3) return "DC.W    $" + Util.hex((short) opcode);
            String ea = formatEA(memory, address, mode, reg, size, address[0]);
            return pad("NEG" + SIZE_SUFFIX[size]) + ea;
        }

        // MOVE to SR
        if ((opcode & 0xFFC0) == 0x46C0) {
            String ea = formatEA(memory, address, mode, reg, SIZE_WORD, address[0]);
            return pad("MOVE.W") + ea + ",SR";
        }

        // NOT
        if ((opcode & 0xFF00) == 0x4600) {
            int size = (opcode >> 6) & 3;
            if (size == 3) return "DC.W    $" + Util.hex((short) opcode);
            String ea = formatEA(memory, address, mode, reg, size, address[0]);
            return pad("NOT" + SIZE_SUFFIX[size]) + ea;
        }

        // EXT.W
        if ((opcode & 0xFFF8) == 0x4880) {
            return pad("EXT.W") + "D" + reg;
        }

        // EXT.L
        if ((opcode & 0xFFF8) == 0x48C0) {
            return pad("EXT.L") + "D" + reg;
        }

        // SWAP
        if ((opcode & 0xFFF8) == 0x4840) {
            return pad("SWAP") + "D" + reg;
        }

        // PEA (mode != 0, otherwise it would be SWAP)
        if ((opcode & 0xFFC0) == 0x4840 && mode != 0) {
            String ea = formatEA(memory, address, mode, reg, SIZE_LONG, address[0]);
            return pad("PEA") + ea;
        }

        // NBCD
        if ((opcode & 0xFFC0) == 0x4800) {
            String ea = formatEA(memory, address, mode, reg, SIZE_BYTE, address[0]);
            return pad("NBCD") + ea;
        }

        // ILLEGAL
        if (opcode == 0x4AFC) {
            return "ILLEGAL";
        }

        // TST / TAS
        if ((opcode & 0xFF00) == 0x4A00) {
            int size = (opcode >> 6) & 3;
            if (size == 3) {
                String ea = formatEA(memory, address, mode, reg, SIZE_BYTE, address[0]);
                return pad("TAS") + ea;
            }
            String ea = formatEA(memory, address, mode, reg, size, address[0]);
            return pad("TST" + SIZE_SUFFIX[size]) + ea;
        }

        // CLR
        if ((opcode & 0xFF00) == 0x4200) {
            int size = (opcode >> 6) & 3;
            if (size == 3) return "DC.W    $" + Util.hex((short) opcode);
            String ea = formatEA(memory, address, mode, reg, size, address[0]);
            return pad("CLR" + SIZE_SUFFIX[size]) + ea;
        }

        // TRAP
        if ((opcode & 0xFFF0) == 0x4E40) {
            return pad("TRAP") + "#" + (opcode & 0xF);
        }

        // LINK
        if ((opcode & 0xFFF8) == 0x4E50) {
            int disp = readWord(memory, address);
            return pad("LINK") + "A" + reg + ",#" + formatSignedDisp16(disp);
        }

        // UNLK
        if ((opcode & 0xFFF8) == 0x4E58) {
            return pad("UNLK") + "A" + reg;
        }

        // MOVE An,USP
        if ((opcode & 0xFFF8) == 0x4E60) {
            return pad("MOVE") + "A" + reg + ",USP";
        }

        // MOVE USP,An
        if ((opcode & 0xFFF8) == 0x4E68) {
            return pad("MOVE") + "USP,A" + reg;
        }

        // Special opcodes
        if (opcode == 0x4E70) return "RESET";
        if (opcode == 0x4E71) return "NOP";
        if (opcode == 0x4E72) {
            int imm = readWord(memory, address);
            return pad("STOP") + "#$" + Util.hex((short) imm);
        }
        if (opcode == 0x4E73) return "RTE";
        if (opcode == 0x4E75) return "RTS";
        if (opcode == 0x4E76) return "TRAPV";
        if (opcode == 0x4E77) return "RTR";

        // JSR
        if ((opcode & 0xFFC0) == 0x4E80) {
            String ea = formatEA(memory, address, mode, reg, SIZE_LONG, address[0]);
            return pad("JSR") + ea;
        }

        // JMP
        if ((opcode & 0xFFC0) == 0x4EC0) {
            String ea = formatEA(memory, address, mode, reg, SIZE_LONG, address[0]);
            return pad("JMP") + ea;
        }

        // LEA
        if ((opcode & 0xF1C0) == 0x41C0) {
            int dstReg = (opcode >> 9) & 7;
            String ea = formatEA(memory, address, mode, reg, SIZE_LONG, address[0]);
            return pad("LEA") + ea + ",A" + dstReg;
        }

        // CHK
        if ((opcode & 0xF1C0) == 0x4180) {
            int dstReg = (opcode >> 9) & 7;
            String ea = formatEA(memory, address, mode, reg, SIZE_WORD, address[0]);
            return pad("CHK") + ea + ",D" + dstReg;
        }

        // MOVEM
        if ((opcode & 0xFB80) == 0x4880) {
            return decodeMOVEM(memory, address, opcode);
        }

        return "DC.W    $" + Util.hex((short) opcode);
    }

    // ========================================================================
    // MOVEM
    // ========================================================================
    protected String decodeMOVEM(Memory memory, int[] address, int opcode) {
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;
        int size = ((opcode >> 6) & 1) == 0 ? SIZE_WORD : SIZE_LONG;
        boolean toReg = (opcode & 0x0400) != 0;

        int mask = readWord(memory, address);
        String regList = formatRegList(mask, mode == 4); // reverse for predecrement

        String ea = formatEA(memory, address, mode, reg, size, address[0]);

        if (toReg) {
            return pad("MOVEM" + SIZE_SUFFIX[size]) + ea + "," + regList;
        } else {
            return pad("MOVEM" + SIZE_SUFFIX[size]) + regList + "," + ea;
        }
    }

    // ========================================================================
    // 0x5 - ADDQ / SUBQ / Scc / DBcc
    // ========================================================================
    protected String decode5(Memory memory, int[] address, int startAddr, int opcode) {
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;
        int size = (opcode >> 6) & 3;

        if (size == 3) {
            int cond = (opcode >> 8) & 0xF;
            String cc = CONDITION_CODES[cond];

            if (mode == 1) {
                // DBcc
                int basePC = address[0];
                int disp = readWord(memory, address);
                int target = (basePC + (short) disp) & addrMask;
                return pad("DB" + cc) + "D" + reg + ",$" + String.format("%06X", target);
            } else {
                // Scc
                String ea = formatEA(memory, address, mode, reg, SIZE_BYTE, address[0]);
                return pad("S" + cc) + ea;
            }
        } else {
            int data = (opcode >> 9) & 7;
            if (data == 0) data = 8;
            String sizeSuffix = SIZE_SUFFIX[size];

            if ((opcode & 0x0100) == 0) {
                // ADDQ
                if (mode == 1) {
                    return pad("ADDQ" + sizeSuffix) + "#" + data + ",A" + reg;
                }
                String ea = formatEA(memory, address, mode, reg, size, address[0]);
                return pad("ADDQ" + sizeSuffix) + "#" + data + "," + ea;
            } else {
                // SUBQ
                if (mode == 1) {
                    return pad("SUBQ" + sizeSuffix) + "#" + data + ",A" + reg;
                }
                String ea = formatEA(memory, address, mode, reg, size, address[0]);
                return pad("SUBQ" + sizeSuffix) + "#" + data + "," + ea;
            }
        }
    }

    // ========================================================================
    // 0x6 - Bcc / BSR / BRA
    // ========================================================================
    protected String decode6(Memory memory, int[] address, int startAddr, int opcode) {
        int cond = (opcode >> 8) & 0xF;
        int disp8 = opcode & 0xFF;
        int basePC = address[0]; // PC after opcode word (= startAddr + 2)
        int target;

        if (disp8 == 0) {
            // 16-bit displacement follows
            int disp16 = readWord(memory, address);
            target = (basePC + (short) disp16) & addrMask;
        } else {
            target = (basePC + (byte) disp8) & addrMask;
        }

        String targetStr = "$" + String.format("%06X", target);
        String sizeHint = (disp8 == 0) ? ".W" : ".S";

        if (cond == 0) {
            return pad("BRA" + sizeHint) + targetStr;
        } else if (cond == 1) {
            return pad("BSR" + sizeHint) + targetStr;
        } else {
            return pad("B" + CONDITION_CODES[cond] + sizeHint) + targetStr;
        }
    }

    // ========================================================================
    // 0x7 - MOVEQ
    // ========================================================================
    protected String decode7(int opcode) {
        if ((opcode & 0x0100) != 0) {
            return "DC.W    $" + Util.hex((short) opcode);
        }
        int reg = (opcode >> 9) & 7;
        int data = (byte) (opcode & 0xFF);
        if (data < 0) {
            return pad("MOVEQ") + "#-$" + Util.hex((byte) (-data)) + ",D" + reg;
        } else {
            return pad("MOVEQ") + "#$" + Util.hex((byte) data) + ",D" + reg;
        }
    }

    // ========================================================================
    // 0x8 - OR / DIVU / DIVS / SBCD
    // ========================================================================
    protected String decode8(Memory memory, int[] address, int startAddr, int opcode) {
        int dstReg = (opcode >> 9) & 7;
        int mode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;
        int size = (opcode >> 6) & 3;

        // SBCD
        if ((opcode & 0xF1F0) == 0x8100) {
            if ((opcode & 0x08) == 0) {
                return pad("SBCD") + "D" + srcReg + ",D" + dstReg;
            } else {
                return pad("SBCD") + "-(A" + srcReg + "),-(A" + dstReg + ")";
            }
        }

        // DIVU
        if ((opcode & 0xF1C0) == 0x80C0) {
            String ea = formatEA(memory, address, mode, srcReg, SIZE_WORD, address[0]);
            return pad("DIVU") + ea + ",D" + dstReg;
        }

        // DIVS
        if ((opcode & 0xF1C0) == 0x81C0) {
            String ea = formatEA(memory, address, mode, srcReg, SIZE_WORD, address[0]);
            return pad("DIVS") + ea + ",D" + dstReg;
        }

        // OR
        if (size > 2) return "DC.W    $" + Util.hex((short) opcode);
        String sizeSuffix = SIZE_SUFFIX[size];

        if ((opcode & 0x0100) == 0) {
            // OR <ea>,Dn
            String ea = formatEA(memory, address, mode, srcReg, size, address[0]);
            return pad("OR" + sizeSuffix) + ea + ",D" + dstReg;
        } else {
            // OR Dn,<ea>
            String ea = formatEA(memory, address, mode, srcReg, size, address[0]);
            return pad("OR" + sizeSuffix) + "D" + dstReg + "," + ea;
        }
    }

    // ========================================================================
    // 0x9 - SUB / SUBA / SUBX
    // ========================================================================
    protected String decode9(Memory memory, int[] address, int startAddr, int opcode) {
        int dstReg = (opcode >> 9) & 7;
        int mode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;
        int size = (opcode >> 6) & 3;

        // SUBA
        if (size == 3) {
            int eaSize = ((opcode & 0x0100) != 0) ? SIZE_LONG : SIZE_WORD;
            String ea = formatEA(memory, address, mode, srcReg, eaSize, address[0]);
            return pad("SUBA" + SIZE_SUFFIX[eaSize]) + ea + ",A" + dstReg;
        }

        // SUBX
        if ((opcode & 0x0130) == 0x0100 && mode <= 1) {
            String sizeSuffix = SIZE_SUFFIX[size];
            if ((opcode & 0x08) == 0) {
                return pad("SUBX" + sizeSuffix) + "D" + srcReg + ",D" + dstReg;
            } else {
                return pad("SUBX" + sizeSuffix) + "-(A" + srcReg + "),-(A" + dstReg + ")";
            }
        }

        // SUB
        String sizeSuffix = SIZE_SUFFIX[size];
        if ((opcode & 0x0100) == 0) {
            // SUB <ea>,Dn
            String ea = formatEA(memory, address, mode, srcReg, size, address[0]);
            return pad("SUB" + sizeSuffix) + ea + ",D" + dstReg;
        } else {
            // SUB Dn,<ea>
            String ea = formatEA(memory, address, mode, srcReg, size, address[0]);
            return pad("SUB" + sizeSuffix) + "D" + dstReg + "," + ea;
        }
    }

    // ========================================================================
    // 0xB - CMP / CMPA / CMPM / EOR
    // ========================================================================
    protected String decodeB(Memory memory, int[] address, int startAddr, int opcode) {
        int dstReg = (opcode >> 9) & 7;
        int mode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;
        int size = (opcode >> 6) & 3;

        // CMPA
        if (size == 3) {
            int eaSize = ((opcode & 0x0100) != 0) ? SIZE_LONG : SIZE_WORD;
            String ea = formatEA(memory, address, mode, srcReg, eaSize, address[0]);
            return pad("CMPA" + SIZE_SUFFIX[eaSize]) + ea + ",A" + dstReg;
        }

        // CMPM
        if ((opcode & 0x0100) != 0 && mode == 3) { // mode 3 = (An)+
            String sizeSuffix = SIZE_SUFFIX[size];
            return pad("CMPM" + sizeSuffix) + "(A" + srcReg + ")+,(A" + dstReg + ")+";
        }

        // EOR Dn,<ea>
        if ((opcode & 0x0100) != 0) {
            String sizeSuffix = SIZE_SUFFIX[size];
            String ea = formatEA(memory, address, mode, srcReg, size, address[0]);
            return pad("EOR" + sizeSuffix) + "D" + dstReg + "," + ea;
        }

        // CMP <ea>,Dn
        String sizeSuffix = SIZE_SUFFIX[size];
        String ea = formatEA(memory, address, mode, srcReg, size, address[0]);
        return pad("CMP" + sizeSuffix) + ea + ",D" + dstReg;
    }

    // ========================================================================
    // 0xC - AND / MULU / MULS / ABCD / EXG
    // ========================================================================
    protected String decodeC(Memory memory, int[] address, int startAddr, int opcode) {
        int dstReg = (opcode >> 9) & 7;
        int mode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;
        int size = (opcode >> 6) & 3;

        // ABCD
        if ((opcode & 0xF1F0) == 0xC100) {
            if ((opcode & 0x08) == 0) {
                return pad("ABCD") + "D" + srcReg + ",D" + dstReg;
            } else {
                return pad("ABCD") + "-(A" + srcReg + "),-(A" + dstReg + ")";
            }
        }

        // EXG Dn,Dn
        if ((opcode & 0xF1F8) == 0xC140) {
            return pad("EXG") + "D" + dstReg + ",D" + srcReg;
        }

        // EXG An,An
        if ((opcode & 0xF1F8) == 0xC148) {
            return pad("EXG") + "A" + dstReg + ",A" + srcReg;
        }

        // EXG Dn,An
        if ((opcode & 0xF1F8) == 0xC188) {
            return pad("EXG") + "D" + dstReg + ",A" + srcReg;
        }

        // MULU
        if ((opcode & 0xF1C0) == 0xC0C0) {
            String ea = formatEA(memory, address, mode, srcReg, SIZE_WORD, address[0]);
            return pad("MULU") + ea + ",D" + dstReg;
        }

        // MULS
        if ((opcode & 0xF1C0) == 0xC1C0) {
            String ea = formatEA(memory, address, mode, srcReg, SIZE_WORD, address[0]);
            return pad("MULS") + ea + ",D" + dstReg;
        }

        // AND
        if (size > 2) return "DC.W    $" + Util.hex((short) opcode);
        String sizeSuffix = SIZE_SUFFIX[size];

        if ((opcode & 0x0100) == 0) {
            // AND <ea>,Dn
            String ea = formatEA(memory, address, mode, srcReg, size, address[0]);
            return pad("AND" + sizeSuffix) + ea + ",D" + dstReg;
        } else {
            // AND Dn,<ea>
            String ea = formatEA(memory, address, mode, srcReg, size, address[0]);
            return pad("AND" + sizeSuffix) + "D" + dstReg + "," + ea;
        }
    }

    // ========================================================================
    // 0xD - ADD / ADDA / ADDX
    // ========================================================================
    protected String decodeD(Memory memory, int[] address, int startAddr, int opcode) {
        int dstReg = (opcode >> 9) & 7;
        int mode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;
        int size = (opcode >> 6) & 3;

        // ADDA
        if (size == 3) {
            int eaSize = ((opcode & 0x0100) != 0) ? SIZE_LONG : SIZE_WORD;
            String ea = formatEA(memory, address, mode, srcReg, eaSize, address[0]);
            return pad("ADDA" + SIZE_SUFFIX[eaSize]) + ea + ",A" + dstReg;
        }

        // ADDX
        if ((opcode & 0x0130) == 0x0100 && mode <= 1) {
            String sizeSuffix = SIZE_SUFFIX[size];
            if ((opcode & 0x08) == 0) {
                return pad("ADDX" + sizeSuffix) + "D" + srcReg + ",D" + dstReg;
            } else {
                return pad("ADDX" + sizeSuffix) + "-(A" + srcReg + "),-(A" + dstReg + ")";
            }
        }

        // ADD
        String sizeSuffix = SIZE_SUFFIX[size];
        if ((opcode & 0x0100) == 0) {
            // ADD <ea>,Dn
            String ea = formatEA(memory, address, mode, srcReg, size, address[0]);
            return pad("ADD" + sizeSuffix) + ea + ",D" + dstReg;
        } else {
            // ADD Dn,<ea>
            String ea = formatEA(memory, address, mode, srcReg, size, address[0]);
            return pad("ADD" + sizeSuffix) + "D" + dstReg + "," + ea;
        }
    }

    // ========================================================================
    // 0xE - Shift / Rotate
    // ========================================================================
    protected String decodeE(Memory memory, int[] address, int startAddr, int opcode) {
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;

        // Memory shift/rotate (word only)
        if ((opcode & 0xC0) == 0xC0) {
            int type = (opcode >> 9) & 3;
            int direction = (opcode >> 8) & 1;

            String mnemonic = getShiftMnemonic(type, direction);
            String ea = formatEA(memory, address, mode, reg, SIZE_WORD, address[0]);
            return pad(mnemonic + ".W") + ea;
        }

        // Register shift/rotate
        int size = (opcode >> 6) & 3;
        int type = (opcode >> 3) & 3;
        int direction = (opcode >> 8) & 1;
        String mnemonic = getShiftMnemonic(type, direction);
        String sizeSuffix = SIZE_SUFFIX[size];

        if ((opcode & 0x20) != 0) {
            // Count from register
            int countReg = (opcode >> 9) & 7;
            return pad(mnemonic + sizeSuffix) + "D" + countReg + ",D" + reg;
        } else {
            // Immediate count
            int count = (opcode >> 9) & 7;
            if (count == 0) count = 8;
            return pad(mnemonic + sizeSuffix) + "#" + count + ",D" + reg;
        }
    }

    /**
     * Get the shift/rotate mnemonic based on type and direction.
     *
     * @param type 0=AS, 1=LS, 2=ROX, 3=RO
     * @param direction 0=right, 1=left
     */
    protected String getShiftMnemonic(int type, int direction) {
        String[] rightMnemonics = {"ASR", "LSR", "ROXR", "ROR"};
        String[] leftMnemonics = {"ASL", "LSL", "ROXL", "ROL"};

        if (direction == 0) {
            return rightMnemonics[type];
        } else {
            return leftMnemonics[type];
        }
    }

    // ========================================================================
    // Formatting helpers
    // ========================================================================

    /** Pad a mnemonic to a fixed width for consistent formatting. */
    protected String pad(String mnemonic) {
        StringBuilder sb = new StringBuilder(mnemonic);
        while (sb.length() < 8) {
            sb.append(' ');
        }
        return sb.toString();
    }

    // ========================================================================
    // Instruction length calculation (useful for step-over, etc.)
    // ========================================================================

    /**
     * Calculate the length of an instruction at the given address. This is done by disassembling
     * and measuring address advancement.
     */
    public int getInstructionLength(Memory memory, int addr) {
        int[] address = {addr & addrMask};
        disassemble(memory, address);
        int end = address[0];
        if (end >= addr) {
            return end - addr;
        } else {
            return (end + addrMask + 1) - addr;
        }
    }

    /**
     * Get the mnemonic for a given opcode word (first word only, simplified). For full decoding,
     * use disassemble().
     */
    public String getMnemonic(Memory memory, int addr) {
        int[] address = {addr & addrMask};
        String full = disassemble(memory, address);
        // Extract just the mnemonic (first token)
        int space = full.indexOf(' ');
        if (space > 0) {
            return full.substring(0, space).trim();
        }
        return full.trim();
    }
}
