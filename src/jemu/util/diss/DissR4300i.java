/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Disassembler for the Nintendo 64's big-endian NEC VR4300 (MIPS III) CPU.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.diss;

import jemu.core.device.memory.Memory;

/** Disassembler for the Nintendo 64's big-endian NEC VR4300 (MIPS III) CPU. */
public final class DissR4300i extends Disassembler {
    private static final String[] GPR = {
        "$zero", "$at", "$v0", "$v1", "$a0", "$a1", "$a2", "$a3",
        "$t0", "$t1", "$t2", "$t3", "$t4", "$t5", "$t6", "$t7",
        "$s0", "$s1", "$s2", "$s3", "$s4", "$s5", "$s6", "$s7",
        "$t8", "$t9", "$k0", "$k1", "$gp", "$sp", "$fp", "$ra"
    };
    private static final String[] COP0 = {
        "Index", "Random", "EntryLo0", "EntryLo1", "Context", "PageMask", "Wired", "Reserved7",
        "BadVAddr", "Count", "EntryHi", "Compare", "Status", "Cause", "EPC", "PRId",
        "Config", "LLAddr", "WatchLo", "WatchHi", "XContext", "Reserved21", "Reserved22",
                "Reserved23",
        "Reserved24", "Reserved25", "PErr", "CacheErr", "TagLo", "TagHi", "ErrorEPC", "Reserved31"
    };
    private static final String[] FMT = {"S", "D", "?18", "?19", "W", "L"};

    public DissR4300i() {
        addrMask = 0xffffffff;
    }

    @Override
    public String disassemble(Memory memory, int[] address) {
        int pc = address[0],
                op =
                        ((memory.readByte(pc, config) & 255) << 24)
                                | ((memory.readByte(pc + 1, config) & 255) << 16)
                                | ((memory.readByte(pc + 2, config) & 255) << 8)
                                | (memory.readByte(pc + 3, config) & 255);
        address[0] = pc + 4;
        return decode(op, pc);
    }

    /** Decodes an already fetched instruction; useful for CPU/RSP diagnostic logs. */
    public static String decode(int op, int pc) {
        int p = op >>> 26,
                rs = (op >>> 21) & 31,
                rt = (op >>> 16) & 31,
                rd = (op >>> 11) & 31,
                sa = (op >>> 6) & 31;
        switch (p) {
            case 0:
                return special(op, rs, rt, rd, sa);
            case 1:
                return regimm(op, pc, rs, rt);
            case 2:
                return "J " + target((pc + 4) & 0xf0000000 | ((op & 0x03ffffff) << 2));
            case 3:
                return "JAL " + target((pc + 4) & 0xf0000000 | ((op & 0x03ffffff) << 2));
            case 4:
                return branch("BEQ", rs, rt, op, pc);
            case 5:
                return branch("BNE", rs, rt, op, pc);
            case 6:
                return branch1("BLEZ", rs, op, pc);
            case 7:
                return branch1("BGTZ", rs, op, pc);
            case 8:
                return iop("ADDI", rt, rs, (short) op);
            case 9:
                return iop("ADDIU", rt, rs, (short) op);
            case 10:
                return iop("SLTI", rt, rs, (short) op);
            case 11:
                return iop("SLTIU", rt, rs, (short) op);
            case 12:
                return iuop("ANDI", rt, rs, op);
            case 13:
                return iuop("ORI", rt, rs, op);
            case 14:
                return iuop("XORI", rt, rs, op);
            case 15:
                return "LUI " + GPR[rt] + ",0x" + hex4(op);
            case 16:
                return cop0(op, rs, rt, rd);
            case 17:
                return cop1(op, pc, rs, rt, rd, sa);
            case 18:
                return copMove("COP2", op, rs, rt, rd);
            case 20:
                return branch("BEQL", rs, rt, op, pc);
            case 21:
                return branch("BNEL", rs, rt, op, pc);
            case 22:
                return branch1("BLEZL", rs, op, pc);
            case 23:
                return branch1("BGTZL", rs, op, pc);
            case 24:
                return iop("DADDI", rt, rs, (short) op);
            case 25:
                return iop("DADDIU", rt, rs, (short) op);
            case 26:
                return mem("LDL", rt, rs, op);
            case 27:
                return mem("LDR", rt, rs, op);
            case 32:
                return mem("LB", rt, rs, op);
            case 33:
                return mem("LH", rt, rs, op);
            case 34:
                return mem("LWL", rt, rs, op);
            case 35:
                return mem("LW", rt, rs, op);
            case 36:
                return mem("LBU", rt, rs, op);
            case 37:
                return mem("LHU", rt, rs, op);
            case 38:
                return mem("LWR", rt, rs, op);
            case 39:
                return mem("LWU", rt, rs, op);
            case 40:
                return mem("SB", rt, rs, op);
            case 41:
                return mem("SH", rt, rs, op);
            case 42:
                return mem("SWL", rt, rs, op);
            case 43:
                return mem("SW", rt, rs, op);
            case 44:
                return mem("SDL", rt, rs, op);
            case 45:
                return mem("SDR", rt, rs, op);
            case 46:
                return mem("SWR", rt, rs, op);
            case 47:
                return mem("CACHE " + rt, rt, rs, op, true);
            case 48:
                return mem("LL", rt, rs, op);
            case 49:
                return fmem("LWC1", rt, rs, op);
            case 50:
                return mem("LWC2", rt, rs, op);
            case 52:
                return mem("LLD", rt, rs, op);
            case 53:
                return fmem("LDC1", rt, rs, op);
            case 54:
                return mem("LDC2", rt, rs, op);
            case 55:
                return mem("LD", rt, rs, op);
            case 56:
                return mem("SC", rt, rs, op);
            case 57:
                return fmem("SWC1", rt, rs, op);
            case 58:
                return mem("SWC2", rt, rs, op);
            case 60:
                return mem("SCD", rt, rs, op);
            case 61:
                return fmem("SDC1", rt, rs, op);
            case 62:
                return mem("SDC2", rt, rs, op);
            case 63:
                return mem("SD", rt, rs, op);
            default:
                return word(op);
        }
    }

    private static String special(int op, int rs, int rt, int rd, int sa) {
        int fn = op & 63;
        if (op == 0) return "NOP";
        switch (fn) {
            case 0:
                return shift("SLL", rd, rt, sa);
            case 2:
                return shift("SRL", rd, rt, sa);
            case 3:
                return shift("SRA", rd, rt, sa);
            case 4:
                return three("SLLV", rd, rt, rs);
            case 6:
                return three("SRLV", rd, rt, rs);
            case 7:
                return three("SRAV", rd, rt, rs);
            case 8:
                return "JR " + GPR[rs];
            case 9:
                return "JALR " + GPR[rd] + "," + GPR[rs];
            case 12:
                return "SYSCALL 0x" + hex5(op >>> 6);
            case 13:
                return "BREAK 0x" + hex5(op >>> 6);
            case 15:
                return "SYNC " + sa;
            case 16:
                return "MFHI " + GPR[rd];
            case 17:
                return "MTHI " + GPR[rs];
            case 18:
                return "MFLO " + GPR[rd];
            case 19:
                return "MTLO " + GPR[rs];
            case 20:
                return three("DSLLV", rd, rt, rs);
            case 22:
                return three("DSRLV", rd, rt, rs);
            case 23:
                return three("DSRAV", rd, rt, rs);
            case 24:
                return two("MULT", rs, rt);
            case 25:
                return two("MULTU", rs, rt);
            case 26:
                return two("DIV", rs, rt);
            case 27:
                return two("DIVU", rs, rt);
            case 28:
                return two("DMULT", rs, rt);
            case 29:
                return two("DMULTU", rs, rt);
            case 30:
                return two("DDIV", rs, rt);
            case 31:
                return two("DDIVU", rs, rt);
            case 32:
                return three("ADD", rd, rs, rt);
            case 33:
                return three("ADDU", rd, rs, rt);
            case 34:
                return three("SUB", rd, rs, rt);
            case 35:
                return three("SUBU", rd, rs, rt);
            case 36:
                return three("AND", rd, rs, rt);
            case 37:
                return three("OR", rd, rs, rt);
            case 38:
                return three("XOR", rd, rs, rt);
            case 39:
                return three("NOR", rd, rs, rt);
            case 42:
                return three("SLT", rd, rs, rt);
            case 43:
                return three("SLTU", rd, rs, rt);
            case 44:
                return three("DADD", rd, rs, rt);
            case 45:
                return three("DADDU", rd, rs, rt);
            case 46:
                return three("DSUB", rd, rs, rt);
            case 47:
                return three("DSUBU", rd, rs, rt);
            case 48:
                return two("TGE", rs, rt);
            case 49:
                return two("TGEU", rs, rt);
            case 50:
                return two("TLT", rs, rt);
            case 51:
                return two("TLTU", rs, rt);
            case 52:
                return two("TEQ", rs, rt);
            case 54:
                return two("TNE", rs, rt);
            case 56:
                return shift("DSLL", rd, rt, sa);
            case 58:
                return shift("DSRL", rd, rt, sa);
            case 59:
                return shift("DSRA", rd, rt, sa);
            case 60:
                return shift("DSLL32", rd, rt, sa);
            case 62:
                return shift("DSRL32", rd, rt, sa);
            case 63:
                return shift("DSRA32", rd, rt, sa);
            default:
                return word(op);
        }
    }

    private static String regimm(int op, int pc, int rs, int rt) {
        String n;
        switch (rt) {
            case 0:
                n = "BLTZ";
                break;
            case 1:
                n = "BGEZ";
                break;
            case 2:
                n = "BLTZL";
                break;
            case 3:
                n = "BGEZL";
                break;
            case 8:
                n = "TGEI";
                break;
            case 9:
                n = "TGEIU";
                break;
            case 10:
                n = "TLTI";
                break;
            case 11:
                n = "TLTIU";
                break;
            case 12:
                n = "TEQI";
                break;
            case 14:
                n = "TNEI";
                break;
            case 16:
                n = "BLTZAL";
                break;
            case 17:
                n = "BGEZAL";
                break;
            case 18:
                n = "BLTZALL";
                break;
            case 19:
                n = "BGEZALL";
                break;
            default:
                return word(op);
        }
        if (rt >= 8 && rt <= 14) return n + " " + GPR[rs] + "," + (short) op;
        return branch1(n, rs, op, pc);
    }

    private static String cop0(int op, int rs, int rt, int rd) {
        switch (rs) {
            case 0:
                return "MFC0 " + GPR[rt] + "," + c0(rd, op);
            case 1:
                return "DMFC0 " + GPR[rt] + "," + c0(rd, op);
            case 4:
                return "MTC0 " + GPR[rt] + "," + c0(rd, op);
            case 5:
                return "DMTC0 " + GPR[rt] + "," + c0(rd, op);
            case 16:
                switch (op & 63) {
                    case 1:
                        return "TLBR";
                    case 2:
                        return "TLBWI";
                    case 6:
                        return "TLBWR";
                    case 8:
                        return "TLBP";
                    case 24:
                        return "ERET";
                    default:
                        return "COP0 0x" + hex7(op & 0x1ffffff);
                }
            default:
                return copMove("COP0", op, rs, rt, rd);
        }
    }

    private static String cop1(int op, int pc, int fmt, int rt, int fs, int fd) {
        switch (fmt) {
            case 0:
                return "MFC1 " + GPR[rt] + ",$f" + fs;
            case 1:
                return "DMFC1 " + GPR[rt] + ",$f" + fs;
            case 2:
                return "CFC1 " + GPR[rt] + ",$fcr" + fs;
            case 4:
                return "MTC1 " + GPR[rt] + ",$f" + fs;
            case 5:
                return "DMTC1 " + GPR[rt] + ",$f" + fs;
            case 6:
                return "CTC1 " + GPR[rt] + ",$fcr" + fs;
            case 8:
                {
                    String n = (rt & 1) != 0 ? "BC1T" : "BC1F";
                    if ((rt & 2) != 0) n += "L";
                    return n + " " + target(pc + 4 + ((short) op << 2));
                }
        }
        String suffix = fmtName(fmt);
        if (suffix == null) return word(op);
        int fn = op & 63;
        switch (fn) {
            case 0:
                return f3("ADD", suffix, fd, fs, rt);
            case 1:
                return f3("SUB", suffix, fd, fs, rt);
            case 2:
                return f3("MUL", suffix, fd, fs, rt);
            case 3:
                return f3("DIV", suffix, fd, fs, rt);
            case 4:
                return f2("SQRT", suffix, fd, fs);
            case 5:
                return f2("ABS", suffix, fd, fs);
            case 6:
                return f2("MOV", suffix, fd, fs);
            case 7:
                return f2("NEG", suffix, fd, fs);
            case 8:
                return f2("ROUND.L", suffix, fd, fs);
            case 9:
                return f2("TRUNC.L", suffix, fd, fs);
            case 10:
                return f2("CEIL.L", suffix, fd, fs);
            case 11:
                return f2("FLOOR.L", suffix, fd, fs);
            case 12:
                return f2("ROUND.W", suffix, fd, fs);
            case 13:
                return f2("TRUNC.W", suffix, fd, fs);
            case 14:
                return f2("CEIL.W", suffix, fd, fs);
            case 15:
                return f2("FLOOR.W", suffix, fd, fs);
            case 32:
                return f2("CVT.S", suffix, fd, fs);
            case 33:
                return f2("CVT.D", suffix, fd, fs);
            case 36:
                return f2("CVT.W", suffix, fd, fs);
            case 37:
                return f2("CVT.L", suffix, fd, fs);
            default:
                if ((fn & 0x30) == 0x30) {
                    String[] c = {
                        "F", "UN", "EQ", "UEQ", "OLT", "ULT", "OLE", "ULE", "SF", "NGLE", "SEQ",
                        "NGL", "LT", "NGE", "LE", "NGT"
                    };
                    return "C." + c[fn & 15] + "." + suffix + " $f" + fs + ",$f" + rt;
                }
                return word(op);
        }
    }

    private static String copMove(String cop, int op, int rs, int rt, int rd) {
        return cop + "[" + rs + "] " + GPR[rt] + ",$" + rd + " ; 0x" + hex8(op);
    }

    private static String c0(int rd, int op) {
        int sel = op & 7;
        return "$" + COP0[rd] + (sel == 0 ? "" : "," + sel);
    }

    private static String fmtName(int fmt) {
        return fmt >= 16 && fmt <= 21 && fmt != 18 && fmt != 19 ? FMT[fmt - 16] : null;
    }

    private static String f3(String n, String s, int d, int a, int b) {
        return n + "." + s + " $f" + d + ",$f" + a + ",$f" + b;
    }

    private static String f2(String n, String s, int d, int a) {
        return n + "." + s + " $f" + d + ",$f" + a;
    }

    private static String shift(String n, int d, int t, int s) {
        return n + " " + GPR[d] + "," + GPR[t] + "," + s;
    }

    private static String three(String n, int d, int s, int t) {
        return n + " " + GPR[d] + "," + GPR[s] + "," + GPR[t];
    }

    private static String two(String n, int s, int t) {
        return n + " " + GPR[s] + "," + GPR[t];
    }

    private static String iop(String n, int t, int s, int imm) {
        return n + " " + GPR[t] + "," + GPR[s] + "," + imm;
    }

    private static String iuop(String n, int t, int s, int op) {
        return n + " " + GPR[t] + "," + GPR[s] + ",0x" + hex4(op);
    }

    private static String branch(String n, int s, int t, int op, int pc) {
        return n + " " + GPR[s] + "," + GPR[t] + "," + target(pc + 4 + ((short) op << 2));
    }

    private static String branch1(String n, int s, int op, int pc) {
        return n + " " + GPR[s] + "," + target(pc + 4 + ((short) op << 2));
    }

    private static String mem(String n, int t, int s, int op) {
        return mem(n, t, s, op, false);
    }

    private static String mem(String n, int t, int s, int op, boolean noReg) {
        return n + " " + (noReg ? "" : GPR[t] + ",") + (short) op + "(" + GPR[s] + ")";
    }

    private static String fmem(String n, int t, int s, int op) {
        return n + " $f" + t + "," + (short) op + "(" + GPR[s] + ")";
    }

    private static String target(int address) {
        return "0x" + hex8(address);
    }

    private static String word(int op) {
        return ".WORD 0x" + hex8(op);
    }

    private static String hex4(int v) {
        return String.format("%04X", v & 0xffff);
    }

    private static String hex5(int v) {
        return String.format("%05X", v & 0xfffff);
    }

    private static String hex7(int v) {
        return String.format("%07X", v & 0x0fffffff);
    }

    private static String hex8(int v) {
        return String.format("%08X", v);
    }
}
