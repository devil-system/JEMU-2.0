/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Motorola 6809 Disassembler Unterstützt alle offiziellen 6809 Opcodes inkl.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.diss;

import jemu.core.*;
import jemu.core.device.memory.*;

/**
 * Motorola 6809 Disassembler Unterstützt alle offiziellen 6809 Opcodes inkl. Page 2 (10) und Page 3
 * (11)
 *
 * @author Based on MC6809 instruction set
 */
public class Diss6809 extends Disassembler {

    // 8-bit Register für TFR/EXG
    protected static final String[] tfr16 = {"D", "X", "Y", "U", "S", "PC", "?", "?"};
    protected static final String[] tfr8 = {"A", "B", "CC", "DP", "?", "?", "?", "?"};

    // Index-Register
    protected static final String[] indexRegs = {"X", "Y", "U", "S"};

    // Condition Codes für Branches
    protected static final String[] branchCC = {
        "RA", "RN", "HI", "LS", "CC", "CS", "NE", "EQ",
        "VC", "VS", "PL", "MI", "GE", "LT", "GT", "LE"
    };

    // Stack Register-Namen für PSH/PUL
    protected static final String[] sRegs = {"CC", "A", "B", "DP", "X", "Y", "U", "PC"};
    protected static final String[] uRegs = {"CC", "A", "B", "DP", "X", "Y", "S", "PC"};

    @Override
    public String disassemble(Memory memory, int[] address) {
        int opcode = memory.readByte(nextAddress(address), config);

        switch (opcode) {
            case 0x10:
                return disassemblePage2(memory, address);
            case 0x11:
                return disassemblePage3(memory, address);
            default:
                return disassemblePage1(memory, address, opcode);
        }
    }

    // ========================================================================
    // Page 1 (kein Prefix)
    // ========================================================================
    protected String disassemblePage1(Memory memory, int[] address, int opcode) {
        switch (opcode) {
                // ---- 0x00..0x0F: Direct Memory ----
            case 0x00:
                return "NEG " + direct(memory, address);
            case 0x03:
                return "COM " + direct(memory, address);
            case 0x04:
                return "LSR " + direct(memory, address);
            case 0x06:
                return "ROR " + direct(memory, address);
            case 0x07:
                return "ASR " + direct(memory, address);
            case 0x08:
                return "ASL " + direct(memory, address);
            case 0x09:
                return "ROL " + direct(memory, address);
            case 0x0A:
                return "DEC " + direct(memory, address);
            case 0x0C:
                return "INC " + direct(memory, address);
            case 0x0D:
                return "TST " + direct(memory, address);
            case 0x0E:
                return "JMP " + direct(memory, address);
            case 0x0F:
                return "CLR " + direct(memory, address);

                // ---- 0x12..0x1F: Misc ----
            case 0x12:
                return "NOP";
            case 0x13:
                return "SYNC";
            case 0x16:
                return "LBRA " + lrel(memory, address);
            case 0x17:
                return "LBSR " + lrel(memory, address);
            case 0x19:
                return "DAA";
            case 0x1A:
                return "ORCC #" + imm8(memory, address);
            case 0x1C:
                return "ANDCC #" + imm8(memory, address);
            case 0x1D:
                return "SEX";
            case 0x1E:
                return "EXG " + tfrRegs(memory, address);
            case 0x1F:
                return "TFR " + tfrRegs(memory, address);

                // ---- 0x20..0x2F: Short Branches ----
            case 0x20:
            case 0x21:
            case 0x22:
            case 0x23:
            case 0x24:
            case 0x25:
            case 0x26:
            case 0x27:
            case 0x28:
            case 0x29:
            case 0x2A:
            case 0x2B:
            case 0x2C:
            case 0x2D:
            case 0x2E:
            case 0x2F:
                return "B" + branchCC[opcode & 0x0F] + " " + rel(memory, address);

                // ---- 0x30..0x3F: Misc ----
            case 0x30:
                return "LEAX " + indexed(memory, address);
            case 0x31:
                return "LEAY " + indexed(memory, address);
            case 0x32:
                return "LEAS " + indexed(memory, address);
            case 0x33:
                return "LEAU " + indexed(memory, address);
            case 0x34:
                return "PSHS " + regList(memory, address, sRegs);
            case 0x35:
                return "PULS " + regList(memory, address, sRegs);
            case 0x36:
                return "PSHU " + regList(memory, address, uRegs);
            case 0x37:
                return "PULU " + regList(memory, address, uRegs);
            case 0x39:
                return "RTS";
            case 0x3A:
                return "ABX";
            case 0x3B:
                return "RTI";
            case 0x3C:
                return "CWAI #" + imm8(memory, address);
            case 0x3D:
                return "MUL";
            case 0x3F:
                return "SWI";

                // ---- 0x40..0x4F: Inherent A ----
            case 0x40:
                return "NEGA";
            case 0x43:
                return "COMA";
            case 0x44:
                return "LSRA";
            case 0x46:
                return "RORA";
            case 0x47:
                return "ASRA";
            case 0x48:
                return "ASLA";
            case 0x49:
                return "ROLA";
            case 0x4A:
                return "DECA";
            case 0x4C:
                return "INCA";
            case 0x4D:
                return "TSTA";
            case 0x4F:
                return "CLRA";

                // ---- 0x50..0x5F: Inherent B ----
            case 0x50:
                return "NEGB";
            case 0x53:
                return "COMB";
            case 0x54:
                return "LSRB";
            case 0x56:
                return "RORB";
            case 0x57:
                return "ASRB";
            case 0x58:
                return "ASLB";
            case 0x59:
                return "ROLB";
            case 0x5A:
                return "DECB";
            case 0x5C:
                return "INCB";
            case 0x5D:
                return "TSTB";
            case 0x5F:
                return "CLRB";

                // ---- 0x60..0x6F: Indexed ----
            case 0x60:
                return "NEG " + indexed(memory, address);
            case 0x63:
                return "COM " + indexed(memory, address);
            case 0x64:
                return "LSR " + indexed(memory, address);
            case 0x66:
                return "ROR " + indexed(memory, address);
            case 0x67:
                return "ASR " + indexed(memory, address);
            case 0x68:
                return "ASL " + indexed(memory, address);
            case 0x69:
                return "ROL " + indexed(memory, address);
            case 0x6A:
                return "DEC " + indexed(memory, address);
            case 0x6C:
                return "INC " + indexed(memory, address);
            case 0x6D:
                return "TST " + indexed(memory, address);
            case 0x6E:
                return "JMP " + indexed(memory, address);
            case 0x6F:
                return "CLR " + indexed(memory, address);

                // ---- 0x70..0x7F: Extended ----
            case 0x70:
                return "NEG " + extended(memory, address);
            case 0x73:
                return "COM " + extended(memory, address);
            case 0x74:
                return "LSR " + extended(memory, address);
            case 0x76:
                return "ROR " + extended(memory, address);
            case 0x77:
                return "ASR " + extended(memory, address);
            case 0x78:
                return "ASL " + extended(memory, address);
            case 0x79:
                return "ROL " + extended(memory, address);
            case 0x7A:
                return "DEC " + extended(memory, address);
            case 0x7C:
                return "INC " + extended(memory, address);
            case 0x7D:
                return "TST " + extended(memory, address);
            case 0x7E:
                return "JMP " + extended(memory, address);
            case 0x7F:
                return "CLR " + extended(memory, address);

                // ---- 0x80..0xBF: A-register ops ----
            case 0x80:
                return "SUBA #" + imm8(memory, address);
            case 0x81:
                return "CMPA #" + imm8(memory, address);
            case 0x82:
                return "SBCA #" + imm8(memory, address);
            case 0x83:
                return "SUBD #" + imm16(memory, address);
            case 0x84:
                return "ANDA #" + imm8(memory, address);
            case 0x85:
                return "BITA #" + imm8(memory, address);
            case 0x86:
                return "LDA #" + imm8(memory, address);
            case 0x88:
                return "EORA #" + imm8(memory, address);
            case 0x89:
                return "ADCA #" + imm8(memory, address);
            case 0x8A:
                return "ORA #" + imm8(memory, address);
            case 0x8B:
                return "ADDA #" + imm8(memory, address);
            case 0x8C:
                return "CMPX #" + imm16(memory, address);
            case 0x8D:
                return "BSR " + rel(memory, address);
            case 0x8E:
                return "LDX #" + imm16(memory, address);

            case 0x90:
                return "SUBA " + direct(memory, address);
            case 0x91:
                return "CMPA " + direct(memory, address);
            case 0x92:
                return "SBCA " + direct(memory, address);
            case 0x93:
                return "SUBD " + direct(memory, address);
            case 0x94:
                return "ANDA " + direct(memory, address);
            case 0x95:
                return "BITA " + direct(memory, address);
            case 0x96:
                return "LDA " + direct(memory, address);
            case 0x97:
                return "STA " + direct(memory, address);
            case 0x98:
                return "EORA " + direct(memory, address);
            case 0x99:
                return "ADCA " + direct(memory, address);
            case 0x9A:
                return "ORA " + direct(memory, address);
            case 0x9B:
                return "ADDA " + direct(memory, address);
            case 0x9C:
                return "CMPX " + direct(memory, address);
            case 0x9D:
                return "JSR " + direct(memory, address);
            case 0x9E:
                return "LDX " + direct(memory, address);
            case 0x9F:
                return "STX " + direct(memory, address);

            case 0xA0:
                return "SUBA " + indexed(memory, address);
            case 0xA1:
                return "CMPA " + indexed(memory, address);
            case 0xA2:
                return "SBCA " + indexed(memory, address);
            case 0xA3:
                return "SUBD " + indexed(memory, address);
            case 0xA4:
                return "ANDA " + indexed(memory, address);
            case 0xA5:
                return "BITA " + indexed(memory, address);
            case 0xA6:
                return "LDA " + indexed(memory, address);
            case 0xA7:
                return "STA " + indexed(memory, address);
            case 0xA8:
                return "EORA " + indexed(memory, address);
            case 0xA9:
                return "ADCA " + indexed(memory, address);
            case 0xAA:
                return "ORA " + indexed(memory, address);
            case 0xAB:
                return "ADDA " + indexed(memory, address);
            case 0xAC:
                return "CMPX " + indexed(memory, address);
            case 0xAD:
                return "JSR " + indexed(memory, address);
            case 0xAE:
                return "LDX " + indexed(memory, address);
            case 0xAF:
                return "STX " + indexed(memory, address);

            case 0xB0:
                return "SUBA " + extended(memory, address);
            case 0xB1:
                return "CMPA " + extended(memory, address);
            case 0xB2:
                return "SBCA " + extended(memory, address);
            case 0xB3:
                return "SUBD " + extended(memory, address);
            case 0xB4:
                return "ANDA " + extended(memory, address);
            case 0xB5:
                return "BITA " + extended(memory, address);
            case 0xB6:
                return "LDA " + extended(memory, address);
            case 0xB7:
                return "STA " + extended(memory, address);
            case 0xB8:
                return "EORA " + extended(memory, address);
            case 0xB9:
                return "ADCA " + extended(memory, address);
            case 0xBA:
                return "ORA " + extended(memory, address);
            case 0xBB:
                return "ADDA " + extended(memory, address);
            case 0xBC:
                return "CMPX " + extended(memory, address);
            case 0xBD:
                return "JSR " + extended(memory, address);
            case 0xBE:
                return "LDX " + extended(memory, address);
            case 0xBF:
                return "STX " + extended(memory, address);

                // ---- 0xC0..0xFF: B-register and 16-bit ops ----
            case 0xC0:
                return "SUBB #" + imm8(memory, address);
            case 0xC1:
                return "CMPB #" + imm8(memory, address);
            case 0xC2:
                return "SBCB #" + imm8(memory, address);
            case 0xC3:
                return "ADDD #" + imm16(memory, address);
            case 0xC4:
                return "ANDB #" + imm8(memory, address);
            case 0xC5:
                return "BITB #" + imm8(memory, address);
            case 0xC6:
                return "LDB #" + imm8(memory, address);
            case 0xC8:
                return "EORB #" + imm8(memory, address);
            case 0xC9:
                return "ADCB #" + imm8(memory, address);
            case 0xCA:
                return "ORB #" + imm8(memory, address);
            case 0xCB:
                return "ADDB #" + imm8(memory, address);
            case 0xCC:
                return "LDD #" + imm16(memory, address);
            case 0xCE:
                return "LDU #" + imm16(memory, address);

            case 0xD0:
                return "SUBB " + direct(memory, address);
            case 0xD1:
                return "CMPB " + direct(memory, address);
            case 0xD2:
                return "SBCB " + direct(memory, address);
            case 0xD3:
                return "ADDD " + direct(memory, address);
            case 0xD4:
                return "ANDB " + direct(memory, address);
            case 0xD5:
                return "BITB " + direct(memory, address);
            case 0xD6:
                return "LDB " + direct(memory, address);
            case 0xD7:
                return "STB " + direct(memory, address);
            case 0xD8:
                return "EORB " + direct(memory, address);
            case 0xD9:
                return "ADCB " + direct(memory, address);
            case 0xDA:
                return "ORB " + direct(memory, address);
            case 0xDB:
                return "ADDB " + direct(memory, address);
            case 0xDC:
                return "LDD " + direct(memory, address);
            case 0xDD:
                return "STD " + direct(memory, address);
            case 0xDE:
                return "LDU " + direct(memory, address);
            case 0xDF:
                return "STU " + direct(memory, address);

            case 0xE0:
                return "SUBB " + indexed(memory, address);
            case 0xE1:
                return "CMPB " + indexed(memory, address);
            case 0xE2:
                return "SBCB " + indexed(memory, address);
            case 0xE3:
                return "ADDD " + indexed(memory, address);
            case 0xE4:
                return "ANDB " + indexed(memory, address);
            case 0xE5:
                return "BITB " + indexed(memory, address);
            case 0xE6:
                return "LDB " + indexed(memory, address);
            case 0xE7:
                return "STB " + indexed(memory, address);
            case 0xE8:
                return "EORB " + indexed(memory, address);
            case 0xE9:
                return "ADCB " + indexed(memory, address);
            case 0xEA:
                return "ORB " + indexed(memory, address);
            case 0xEB:
                return "ADDB " + indexed(memory, address);
            case 0xEC:
                return "LDD " + indexed(memory, address);
            case 0xED:
                return "STD " + indexed(memory, address);
            case 0xEE:
                return "LDU " + indexed(memory, address);
            case 0xEF:
                return "STU " + indexed(memory, address);

            case 0xF0:
                return "SUBB " + extended(memory, address);
            case 0xF1:
                return "CMPB " + extended(memory, address);
            case 0xF2:
                return "SBCB " + extended(memory, address);
            case 0xF3:
                return "ADDD " + extended(memory, address);
            case 0xF4:
                return "ANDB " + extended(memory, address);
            case 0xF5:
                return "BITB " + extended(memory, address);
            case 0xF6:
                return "LDB " + extended(memory, address);
            case 0xF7:
                return "STB " + extended(memory, address);
            case 0xF8:
                return "EORB " + extended(memory, address);
            case 0xF9:
                return "ADCB " + extended(memory, address);
            case 0xFA:
                return "ORB " + extended(memory, address);
            case 0xFB:
                return "ADDB " + extended(memory, address);
            case 0xFC:
                return "LDD " + extended(memory, address);
            case 0xFD:
                return "STD " + extended(memory, address);
            case 0xFE:
                return "LDU " + extended(memory, address);
            case 0xFF:
                return "STU " + extended(memory, address);

            default:
                return "???";
        }
    }

    // ========================================================================
    // Page 2 (Prefix 0x10)
    // ========================================================================
    protected String disassemblePage2(Memory memory, int[] address) {
        int opcode = memory.readByte(nextAddress(address), config);

        switch (opcode) {
                // Long branches
            case 0x21:
                return "LBRN " + lrel(memory, address);
            case 0x22:
                return "LBHI " + lrel(memory, address);
            case 0x23:
                return "LBLS " + lrel(memory, address);
            case 0x24:
                return "LBCC " + lrel(memory, address);
            case 0x25:
                return "LBCS " + lrel(memory, address);
            case 0x26:
                return "LBNE " + lrel(memory, address);
            case 0x27:
                return "LBEQ " + lrel(memory, address);
            case 0x28:
                return "LBVC " + lrel(memory, address);
            case 0x29:
                return "LBVS " + lrel(memory, address);
            case 0x2A:
                return "LBPL " + lrel(memory, address);
            case 0x2B:
                return "LBMI " + lrel(memory, address);
            case 0x2C:
                return "LBGE " + lrel(memory, address);
            case 0x2D:
                return "LBLT " + lrel(memory, address);
            case 0x2E:
                return "LBGT " + lrel(memory, address);
            case 0x2F:
                return "LBLE " + lrel(memory, address);

                // SWI2
            case 0x3F:
                return "SWI2";

                // CMPD
            case 0x83:
                return "CMPD #" + imm16(memory, address);
            case 0x93:
                return "CMPD " + direct(memory, address);
            case 0xA3:
                return "CMPD " + indexed(memory, address);
            case 0xB3:
                return "CMPD " + extended(memory, address);

                // CMPY
            case 0x8C:
                return "CMPY #" + imm16(memory, address);
            case 0x9C:
                return "CMPY " + direct(memory, address);
            case 0xAC:
                return "CMPY " + indexed(memory, address);
            case 0xBC:
                return "CMPY " + extended(memory, address);

                // LDY
            case 0x8E:
                return "LDY #" + imm16(memory, address);
            case 0x9E:
                return "LDY " + direct(memory, address);
            case 0xAE:
                return "LDY " + indexed(memory, address);
            case 0xBE:
                return "LDY " + extended(memory, address);

                // STY
            case 0x9F:
                return "STY " + direct(memory, address);
            case 0xAF:
                return "STY " + indexed(memory, address);
            case 0xBF:
                return "STY " + extended(memory, address);

                // LDS
            case 0xCE:
                return "LDS #" + imm16(memory, address);
            case 0xDE:
                return "LDS " + direct(memory, address);
            case 0xEE:
                return "LDS " + indexed(memory, address);
            case 0xFE:
                return "LDS " + extended(memory, address);

                // STS
            case 0xDF:
                return "STS " + direct(memory, address);
            case 0xEF:
                return "STS " + indexed(memory, address);
            case 0xFF:
                return "STS " + extended(memory, address);

            default:
                return "???";
        }
    }

    // ========================================================================
    // Page 3 (Prefix 0x11)
    // ========================================================================
    protected String disassemblePage3(Memory memory, int[] address) {
        int opcode = memory.readByte(nextAddress(address), config);

        switch (opcode) {
                // SWI3
            case 0x3F:
                return "SWI3";

                // CMPU
            case 0x83:
                return "CMPU #" + imm16(memory, address);
            case 0x93:
                return "CMPU " + direct(memory, address);
            case 0xA3:
                return "CMPU " + indexed(memory, address);
            case 0xB3:
                return "CMPU " + extended(memory, address);

                // CMPS
            case 0x8C:
                return "CMPS #" + imm16(memory, address);
            case 0x9C:
                return "CMPS " + direct(memory, address);
            case 0xAC:
                return "CMPS " + indexed(memory, address);
            case 0xBC:
                return "CMPS " + extended(memory, address);

            default:
                return "???";
        }
    }

    // ========================================================================
    // Addressing Mode Helpers
    // ========================================================================

    /** Direct addressing: DP:offset */
    protected String direct(Memory memory, int[] address) {
        int offset = memory.readByte(nextAddress(address), config);
        return "<$" + Util.hex((byte) offset);
    }

    /** Extended addressing: 16-bit absolute */
    protected String extended(Memory memory, int[] address) {
        int msb = memory.readByte(nextAddress(address), config);
        int lsb = memory.readByte(nextAddress(address), config);
        return "$" + Util.hex((short) ((msb << 8) | lsb));
    }

    /** 8-bit immediate */
    protected String imm8(Memory memory, int[] address) {
        return "$" + Util.hex((byte) memory.readByte(nextAddress(address), config));
    }

    /** 16-bit immediate */
    protected String imm16(Memory memory, int[] address) {
        int msb = memory.readByte(nextAddress(address), config);
        int lsb = memory.readByte(nextAddress(address), config);
        return "$" + Util.hex((short) ((msb << 8) | lsb));
    }

    /** 8-bit relative branch */
    protected String rel(Memory memory, int[] address) {
        int offset = (byte) memory.readByte(nextAddress(address), config);
        int target = (address[0] + offset) & 0xFFFF;
        return "$" + Util.hex((short) target);
    }

    /** 16-bit relative branch */
    protected String lrel(Memory memory, int[] address) {
        int msb = memory.readByte(nextAddress(address), config);
        int lsb = memory.readByte(nextAddress(address), config);
        int offset = (short) ((msb << 8) | lsb);
        int target = (address[0] + offset) & 0xFFFF;
        return "$" + Util.hex((short) target);
    }

    /** TFR/EXG register pair */
    protected String tfrRegs(Memory memory, int[] address) {
        int postbyte = memory.readByte(nextAddress(address), config);
        int r1 = (postbyte >> 4) & 0x0F;
        int r2 = postbyte & 0x0F;
        return tfrReg(r1) + "," + tfrReg(r2);
    }

    protected String tfrReg(int code) {
        if (code < 6) return tfr16[code];
        if (code >= 8 && code < 12) return tfr8[code - 8];
        return "?";
    }

    /** PSH/PUL register list */
    protected String regList(Memory memory, int[] address, String[] regs) {
        int postbyte = memory.readByte(nextAddress(address), config);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            if ((postbyte & (1 << i)) != 0) {
                if (sb.length() > 0) sb.append(",");
                sb.append(regs[i]);
            }
        }
        return sb.length() > 0 ? sb.toString() : "???";
    }

    /** Indexed addressing - all 6809 modes */
    protected String indexed(Memory memory, int[] address) {
        int postbyte = memory.readByte(nextAddress(address), config);
        String reg = indexRegs[(postbyte >> 5) & 0x03];

        // 5-bit offset (non-indirect)
        if ((postbyte & 0x80) == 0) {
            int offset = postbyte & 0x1F;
            if ((offset & 0x10) != 0) offset -= 32;
            if (offset == 0) return "," + reg;
            return formatOffset(offset) + "," + reg;
        }

        boolean indirect = (postbyte & 0x10) != 0;
        String result;

        switch (postbyte & 0x0F) {
            case 0x00: // ,R+
                result = "," + reg + "+";
                break;
            case 0x01: // ,R++
                result = "," + reg + "++";
                break;
            case 0x02: // ,-R
                result = ",-" + reg;
                break;
            case 0x03: // ,--R
                result = ",--" + reg;
                break;
            case 0x04: // ,R (no offset)
                result = "," + reg;
                break;
            case 0x05: // B,R
                result = "B," + reg;
                break;
            case 0x06: // A,R
                result = "A," + reg;
                break;
            case 0x08:
                { // 8-bit offset,R
                    int offset = (byte) memory.readByte(nextAddress(address), config);
                    result = formatOffset(offset) + "," + reg;
                    break;
                }
            case 0x09:
                { // 16-bit offset,R
                    int msb = memory.readByte(nextAddress(address), config);
                    int lsb = memory.readByte(nextAddress(address), config);
                    int offset = (short) ((msb << 8) | lsb);
                    result = formatOffset(offset) + "," + reg;
                    break;
                }
            case 0x0B: // D,R
                result = "D," + reg;
                break;
            case 0x0C:
                { // 8-bit offset,PC
                    int offset = (byte) memory.readByte(nextAddress(address), config);
                    result = formatOffset(offset) + ",PCR";
                    break;
                }
            case 0x0D:
                { // 16-bit offset,PC
                    int msb = memory.readByte(nextAddress(address), config);
                    int lsb = memory.readByte(nextAddress(address), config);
                    int offset = (short) ((msb << 8) | lsb);
                    result = formatOffset(offset) + ",PCR";
                    break;
                }
            case 0x0F: // Extended indirect (only with indirect bit)
                {
                    int msb = memory.readByte(nextAddress(address), config);
                    int lsb = memory.readByte(nextAddress(address), config);
                    return "[$" + Util.hex((short) ((msb << 8) | lsb)) + "]";
                }
            default:
                return "???";
        }

        if (indirect) {
            return "[" + result + "]";
        }
        return result;
    }

    /** Format signed offset */
    protected String formatOffset(int offset) {
        if (offset >= 0) {
            return "$" + Util.hex((byte) offset);
        } else {
            return "-$" + Util.hex((byte) (-offset));
        }
    }
}
