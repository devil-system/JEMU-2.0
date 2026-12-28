/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Sharp LR35902 (Game Boy CPU) Disassembler Unterstützt alle Opcodes inkl.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.diss;

import jemu.core.*;
import jemu.core.device.memory.*;

/** Sharp LR35902 (Game Boy CPU) Disassembler Unterstützt alle Opcodes inkl. CB-Prefix */
public class DissLR35902 extends Disassembler {

    // 8-bit Register
    protected static final String[] r = {"B", "C", "D", "E", "H", "L", "(HL)", "A"};

    // 16-bit Register-Paare
    protected static final String[] rp = {"BC", "DE", "HL", "SP"};
    protected static final String[] rp2 = {"BC", "DE", "HL", "AF"};

    // Bedingungen
    protected static final String[] cc = {"NZ", "Z", "NC", "C"};

    // ALU-Operationen
    protected static final String[] alu = {
        "ADD A,", "ADC A,", "SUB ", "SBC A,", "AND ", "XOR ", "OR ", "CP "
    };

    // CB Rotations/Shift-Operationen
    protected static final String[] cbOp = {"RLC", "RRC", "RL", "RR", "SLA", "SRA", "SWAP", "SRL"};

    // RST Vektoren
    protected static final String[] rstVec = {"00", "08", "10", "18", "20", "28", "30", "38"};

    @Override
    public String disassemble(Memory memory, int[] address) {
        int opcode = memory.readByte(nextAddress(address), config) & 0xFF;
        return decodeMain(memory, address, opcode);
    }

    /** Hauptdekodierung */
    protected String decodeMain(Memory memory, int[] address, int opcode) {
        // LD r,r' Block (0x40-0x7F)
        if (opcode >= 0x40 && opcode <= 0x7F) {
            if (opcode == 0x76) {
                return "HALT";
            }
            int dst = (opcode >> 3) & 7;
            int src = opcode & 7;
            return "LD " + r[dst] + "," + r[src];
        }

        // ALU A,r Block (0x80-0xBF)
        if (opcode >= 0x80 && opcode <= 0xBF) {
            int op = (opcode >> 3) & 7;
            int src = opcode & 7;
            return alu[op] + r[src];
        }

        switch (opcode) {
                // ========== NOP / STOP / HALT ==========
            case 0x00:
                return "NOP";
            case 0x10:
                nextAddress(address);
                return "STOP";
            case 0x76:
                return "HALT";

                // ========== LD r,imm8 ==========
            case 0x06:
                return "LD B," + n(memory, address);
            case 0x0E:
                return "LD C," + n(memory, address);
            case 0x16:
                return "LD D," + n(memory, address);
            case 0x1E:
                return "LD E," + n(memory, address);
            case 0x26:
                return "LD H," + n(memory, address);
            case 0x2E:
                return "LD L," + n(memory, address);
            case 0x36:
                return "LD (HL)," + n(memory, address);
            case 0x3E:
                return "LD A," + n(memory, address);

                // ========== LD A,(rr) / LD (rr),A ==========
            case 0x0A:
                return "LD A,(BC)";
            case 0x1A:
                return "LD A,(DE)";
            case 0x02:
                return "LD (BC),A";
            case 0x12:
                return "LD (DE),A";

                // ========== LD A,(HL+/-) / LD (HL+/-),A ==========
            case 0x2A:
                return "LD A,(HL+)";
            case 0x3A:
                return "LD A,(HL-)";
            case 0x22:
                return "LD (HL+),A";
            case 0x32:
                return "LD (HL-),A";

                // ========== LD A,(a16) / LD (a16),A ==========
            case 0xFA:
                return "LD A,(" + nn(memory, address) + ")";
            case 0xEA:
                return "LD (" + nn(memory, address) + "),A";

                // ========== LDH ==========
            case 0xE0:
                return "LDH (" + nAddr(memory, address) + "),A";
            case 0xF0:
                return "LDH A,(" + nAddr(memory, address) + ")";
            case 0xE2:
                return "LDH (C),A";
            case 0xF2:
                return "LDH A,(C)";

                // ========== LD rr,imm16 ==========
            case 0x01:
                return "LD BC," + nn(memory, address);
            case 0x11:
                return "LD DE," + nn(memory, address);
            case 0x21:
                return "LD HL," + nn(memory, address);
            case 0x31:
                return "LD SP," + nn(memory, address);

                // ========== LD (a16),SP ==========
            case 0x08:
                return "LD (" + nn(memory, address) + "),SP";

                // ========== LD SP,HL ==========
            case 0xF9:
                return "LD SP,HL";

                // ========== LD HL,SP+e ==========
            case 0xF8:
                return "LD HL,SP+" + sn(memory, address);

                // ========== PUSH / POP ==========
            case 0xC5:
                return "PUSH BC";
            case 0xD5:
                return "PUSH DE";
            case 0xE5:
                return "PUSH HL";
            case 0xF5:
                return "PUSH AF";
            case 0xC1:
                return "POP BC";
            case 0xD1:
                return "POP DE";
            case 0xE1:
                return "POP HL";
            case 0xF1:
                return "POP AF";

                // ========== ALU A,imm8 ==========
            case 0xC6:
                return "ADD A," + n(memory, address);
            case 0xCE:
                return "ADC A," + n(memory, address);
            case 0xD6:
                return "SUB " + n(memory, address);
            case 0xDE:
                return "SBC A," + n(memory, address);
            case 0xE6:
                return "AND " + n(memory, address);
            case 0xEE:
                return "XOR " + n(memory, address);
            case 0xF6:
                return "OR " + n(memory, address);
            case 0xFE:
                return "CP " + n(memory, address);

                // ========== INC/DEC r8 ==========
            case 0x04:
                return "INC B";
            case 0x0C:
                return "INC C";
            case 0x14:
                return "INC D";
            case 0x1C:
                return "INC E";
            case 0x24:
                return "INC H";
            case 0x2C:
                return "INC L";
            case 0x34:
                return "INC (HL)";
            case 0x3C:
                return "INC A";
            case 0x05:
                return "DEC B";
            case 0x0D:
                return "DEC C";
            case 0x15:
                return "DEC D";
            case 0x1D:
                return "DEC E";
            case 0x25:
                return "DEC H";
            case 0x2D:
                return "DEC L";
            case 0x35:
                return "DEC (HL)";
            case 0x3D:
                return "DEC A";

                // ========== ADD HL,rr ==========
            case 0x09:
                return "ADD HL,BC";
            case 0x19:
                return "ADD HL,DE";
            case 0x29:
                return "ADD HL,HL";
            case 0x39:
                return "ADD HL,SP";

                // ========== ADD SP,e8 ==========
            case 0xE8:
                return "ADD SP," + sn(memory, address);

                // ========== INC/DEC rr ==========
            case 0x03:
                return "INC BC";
            case 0x13:
                return "INC DE";
            case 0x23:
                return "INC HL";
            case 0x33:
                return "INC SP";
            case 0x0B:
                return "DEC BC";
            case 0x1B:
                return "DEC DE";
            case 0x2B:
                return "DEC HL";
            case 0x3B:
                return "DEC SP";

                // ========== Rotates (Accumulator) ==========
            case 0x07:
                return "RLCA";
            case 0x0F:
                return "RRCA";
            case 0x17:
                return "RLA";
            case 0x1F:
                return "RRA";

                // ========== Misc ==========
            case 0x27:
                return "DAA";
            case 0x2F:
                return "CPL";
            case 0x37:
                return "SCF";
            case 0x3F:
                return "CCF";

                // ========== JP ==========
            case 0xC3:
                return "JP " + nn(memory, address);
            case 0xE9:
                return "JP (HL)";

                // ========== JP cc ==========
            case 0xC2:
                return "JP NZ," + nn(memory, address);
            case 0xCA:
                return "JP Z," + nn(memory, address);
            case 0xD2:
                return "JP NC," + nn(memory, address);
            case 0xDA:
                return "JP C," + nn(memory, address);

                // ========== JR ==========
            case 0x18:
                return "JR " + e(memory, address);
            case 0x20:
                return "JR NZ," + e(memory, address);
            case 0x28:
                return "JR Z," + e(memory, address);
            case 0x30:
                return "JR NC," + e(memory, address);
            case 0x38:
                return "JR C," + e(memory, address);

                // ========== CALL ==========
            case 0xCD:
                return "CALL " + nn(memory, address);
            case 0xC4:
                return "CALL NZ," + nn(memory, address);
            case 0xCC:
                return "CALL Z," + nn(memory, address);
            case 0xD4:
                return "CALL NC," + nn(memory, address);
            case 0xDC:
                return "CALL C," + nn(memory, address);

                // ========== RST ==========
            case 0xC7:
                return "RST #00";
            case 0xCF:
                return "RST #08";
            case 0xD7:
                return "RST #10";
            case 0xDF:
                return "RST #18";
            case 0xE7:
                return "RST #20";
            case 0xEF:
                return "RST #28";
            case 0xF7:
                return "RST #30";
            case 0xFF:
                return "RST #38";

                // ========== RET ==========
            case 0xC9:
                return "RET";
            case 0xC0:
                return "RET NZ";
            case 0xC8:
                return "RET Z";
            case 0xD0:
                return "RET NC";
            case 0xD8:
                return "RET C";

                // ========== RETI ==========
            case 0xD9:
                return "RETI";

                // ========== DI / EI ==========
            case 0xF3:
                return "DI";
            case 0xFB:
                return "EI";

                // ========== CB Prefix ==========
            case 0xCB:
                return decodeCB(memory, address);

                // ========== Illegal / Undefined ==========
            case 0xD3:
                return "DB #D3 ;ILLEGAL";
            case 0xDB:
                return "DB #DB ;ILLEGAL";
            case 0xDD:
                return "DB #DD ;ILLEGAL";
            case 0xE3:
                return "DB #E3 ;ILLEGAL";
            case 0xE4:
                return "DB #E4 ;ILLEGAL";
            case 0xEB:
                return "DB #EB ;ILLEGAL";
            case 0xEC:
                return "DB #EC ;ILLEGAL";
            case 0xED:
                return "DB #ED ;ILLEGAL";
            case 0xF4:
                return "DB #F4 ;ILLEGAL";
            case 0xFC:
                return "DB #FC ;ILLEGAL";
            case 0xFD:
                return "DB #FD ;ILLEGAL";

            default:
                return "DB #" + Util.hex((byte) opcode);
        }
    }

    /** CB-Prefix Dekodierung */
    protected String decodeCB(Memory memory, int[] address) {
        int opcode = memory.readByte(nextAddress(address), config) & 0xFF;
        int x = (opcode >> 6) & 3;
        int y = (opcode >> 3) & 7;
        int z = opcode & 7;

        switch (x) {
            case 0: // Rotations/Shift
                return cbOp[y] + " " + r[z];
            case 1: // BIT
                return "BIT " + y + "," + r[z];
            case 2: // RES
                return "RES " + y + "," + r[z];
            case 3: // SET
                return "SET " + y + "," + r[z];
        }
        return "???";
    }

    // ==================== Hilfsmethoden ====================

    /** 16-bit Immediate */
    protected String nn(Memory memory, int[] address) {
        int lsb = memory.readByte(nextAddress(address), config) & 0xFF;
        int msb = memory.readByte(nextAddress(address), config) & 0xFF;
        return "#" + Util.hex((short) (lsb | (msb << 8)));
    }

    /** 8-bit Immediate (unsigned) */
    protected String n(Memory memory, int[] address) {
        return "#" + Util.hex((byte) memory.readByte(nextAddress(address), config));
    }

    /** 8-bit signed Immediate (für ADD SP,e und LD HL,SP+e) */
    protected String sn(Memory memory, int[] address) {
        int val = (byte) memory.readByte(nextAddress(address), config);
        if (val >= 0) {
            return "#" + Util.hex((byte) val);
        } else {
            return "-#" + Util.hex((byte) -val);
        }
    }

    /** 8-bit Immediate als FF00+n Adresse (für LDH) */
    protected String nAddr(Memory memory, int[] address) {
        int val = memory.readByte(nextAddress(address), config) & 0xFF;
        return "#FF" + Util.hex((byte) val);
    }

    /** Relative Adresse (für JR) */
    protected String e(Memory memory, int[] address) {
        int current = address[0];
        int offset = (byte) memory.readByte(nextAddress(address), config);
        int target = (current + 1 + offset) & 0xFFFF;
        return "#" + Util.hex((short) target);
    }
}
