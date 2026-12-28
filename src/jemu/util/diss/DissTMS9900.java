/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Disassembler for the Texas Instruments TMS9900.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.diss;

import jemu.core.Util;
import jemu.core.device.memory.Memory;

/**
 * Disassembler for the Texas Instruments TMS9900.
 *
 * <p>The TMS9900 fetches aligned 16-bit, big-endian words from its byte-addressed bus. Consequently
 * this disassembler advances the supplied address by two for the opcode and for every word-sized
 * extension, while still allowing the common {@link Disassembler} wrapper to print the consumed
 * bytes.
 */
public class DissTMS9900 extends Disassembler {
    private static final String[] BRANCHES = {
        "JMP", "JLT", "JLE", "JEQ", "JHE", "JGT", "JNE", "JNC",
        "JOC", "JNO", "JL", "JH", "JOP", "SBO", "SBZ", "TB"
    };

    private static final String[] TWO_WORD = {"SZC", "S", "C", "A", "MOV", "SOC"};

    public DissTMS9900() {
        addrMask = 0xffff;
    }

    @Override
    public String disassemble(Memory memory, int[] address) {
        int opcode = nextWord(memory, address);
        int top = opcode & 0xf000;

        if (top == 0x0000) return decodeZero(memory, address, opcode);
        if (top == 0x1000) return decodeBranch(memory, address, opcode);
        if (top == 0x2000) return decodeFormatIII(memory, address, opcode);
        if (top == 0x3000) return decodeFormatIV(memory, address, opcode);
        if (top >= 0x4000) return decodeFormatI(memory, address, opcode);
        return data(opcode);
    }

    /** Decode opcodes in the 0000-0FFF range. */
    private String decodeZero(Memory memory, int[] address, int opcode) {
        int group = (opcode >>> 8) & 0x0f;
        switch (group) {
            case 0x02:
                return decodeImmediate(memory, address, opcode);
            case 0x03:
                return decodeSpecial(memory, address, opcode);
            case 0x04:
                return decodeSingle(
                        memory, address, opcode, new String[] {"BLWP", "B", "X", "CLR"});
            case 0x05:
                return decodeSingle(
                        memory, address, opcode, new String[] {"NEG", "INV", "INC", "INCT"});
            case 0x06:
                return decodeSingle(
                        memory, address, opcode, new String[] {"DEC", "DECT", "BL", "SWPB"});
            case 0x07:
                return decodeSingle(
                        memory, address, opcode, new String[] {"SETO", "ABS", null, null});
            case 0x08:
                return decodeShift(opcode, "SRA");
            case 0x09:
                return decodeShift(opcode, "SRL");
            case 0x0a:
                return decodeShift(opcode, "SLA");
            case 0x0b:
                return decodeShift(opcode, "SRC");
            default:
                return data(opcode);
        }
    }

    private String decodeImmediate(Memory memory, int[] address, int opcode) {
        int sub = (opcode >>> 5) & 7;
        int reg = opcode & 15;
        switch (sub) {
            case 0:
                return "LI R" + reg + "," + word(memory, address);
            case 1:
                return "AI " + word(memory, address) + ",R" + reg;
            case 2:
                return "ANDI " + word(memory, address) + ",R" + reg;
            case 3:
                return "ORI " + word(memory, address) + ",R" + reg;
            case 4:
                return "CI " + word(memory, address) + ",R" + reg;
            case 5:
                return "STWP R" + reg;
            case 6:
                return "STST R" + reg;
            case 7:
                return "LWPI " + word(memory, address);
            default:
                return data(opcode);
        }
    }

    private String decodeSpecial(Memory memory, int[] address, int opcode) {
        int sub = (opcode >>> 5) & 7;
        switch (sub) {
            case 0:
                return "LIMI " + word(memory, address);
            case 2:
                return "IDLE";
            case 3:
                return "RSET";
            case 4:
                return "RTWP";
            case 5:
                return "CKON";
            case 6:
                return "CKOF";
            case 7:
                return "LREX";
            default:
                return data(opcode);
        }
    }

    /** Decode the single-operand and shift groups in 0400-0BFF. */
    private String decodeSingle(Memory memory, int[] address, int opcode, String[] mnemonics) {
        int sub = (opcode >>> 6) & 3;
        String mnemonic = mnemonics[sub];
        if (mnemonic == null) return data(opcode);
        return mnemonic + " " + operand(memory, address, opcode & 0x3f, false);
    }

    private String decodeShift(int opcode, String mnemonic) {
        int count = (opcode >>> 4) & 15;
        int reg = opcode & 15;
        return mnemonic + " R" + reg + "," + count;
    }

    /** Decode conditional branches and single-bit CRU operations. */
    private String decodeBranch(Memory memory, int[] address, int opcode) {
        int condition = (opcode >>> 8) & 15;
        int displacement = (byte) (opcode & 0xff);
        String mnemonic = BRANCHES[condition];
        if (condition >= 13) {
            return mnemonic + " " + displacement;
        }
        int target = (address[0] + displacement * 2) & 0xfffe;
        return mnemonic + " " + addressLiteral(target);
    }

    /** Decode COC, CZC, XOR and XOP. */
    private String decodeFormatIII(Memory memory, int[] address, int opcode) {
        int group = (opcode >>> 10) & 3;
        String source = operand(memory, address, opcode & 0x3f, false);
        switch (group) {
            case 0:
                return "COC " + source + ",R" + ((opcode >>> 6) & 15);
            case 1:
                return "CZC " + source + ",R" + ((opcode >>> 6) & 15);
            case 2:
                return "XOR " + source + ",R" + ((opcode >>> 6) & 15);
            case 3:
                return "XOP " + source + "," + ((opcode >>> 6) & 15);
            default:
                return data(opcode);
        }
    }

    /** Decode LDCR, STCR, MPY and DIV. */
    private String decodeFormatIV(Memory memory, int[] address, int opcode) {
        int group = (opcode >>> 10) & 3;
        int countOrRegister = (opcode >>> 6) & 15;
        int count = countOrRegister == 0 ? 16 : countOrRegister;
        boolean byteOperation = group < 2 && count < 9;
        String source = operand(memory, address, opcode & 0x3f, byteOperation);
        switch (group) {
            case 0:
                return "LDCR " + source + "," + count;
            case 1:
                return "STCR " + source + "," + count;
            case 2:
                return "MPY " + source + ",R" + countOrRegister;
            case 3:
                return "DIV " + source + ",R" + countOrRegister;
            default:
                return data(opcode);
        }
    }

    /** Decode SZC/S, C, A, MOV and SOC, including their byte forms. */
    private String decodeFormatI(Memory memory, int[] address, int opcode) {
        int group = (opcode >>> 12) & 15;
        boolean byteOperation = (opcode & 0x1000) != 0;
        int operation = (group - 4) >>> 1;
        String mnemonic = TWO_WORD[operation];
        if (byteOperation) mnemonic += "B";

        int sourceCode = (((opcode >>> 4) & 3) << 4) | (opcode & 15);
        int destinationCode = ((((opcode >>> 10) & 3) << 4) | ((opcode >>> 6) & 15));
        String source = operand(memory, address, sourceCode, byteOperation);
        String destination = operand(memory, address, destinationCode, byteOperation);
        return mnemonic + " " + source + "," + destination;
    }

    /**
     * Decodes one source/destination operand. The six-bit field is encoded as mode in bits 5-4 and
     * register in bits 3-0; destination fields use the same layout after being shifted into the low
     * six bits.
     */
    private String operand(Memory memory, int[] address, int encoded, boolean byteOperation) {
        int mode = (encoded >>> 4) & 3;
        int reg = encoded & 15;
        switch (mode) {
            case 0:
                return "R" + reg;
            case 1:
                return "*R" + reg;
            case 2:
                int index = nextWord(memory, address);
                if (reg == 0) return "@" + addressLiteral(index);
                return "@" + addressLiteral(index) + "(R" + reg + ")";
            case 3:
                return "*R" + reg + "+";
            default:
                return "?";
        }
    }

    private int nextWord(Memory memory, int[] address) {
        int a = address[0] & addrMask;
        int high = memory.readByte(a, config) & 0xff;
        int low = memory.readByte((a + 1) & addrMask, config) & 0xff;
        address[0] = (a + 2) & addrMask;
        return (high << 8) | low;
    }

    private String word(Memory memory, int[] address) {
        return wordLiteral(nextWord(memory, address));
    }

    private String wordLiteral(int value) {
        return addressLiteral(value);
    }

    private String addressLiteral(int value) {
        return ">" + Util.hex((short) value);
    }

    private String data(int opcode) {
        return "DATA " + addressLiteral(opcode);
    }
}
