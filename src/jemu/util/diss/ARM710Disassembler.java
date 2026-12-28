/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      ARMv3 instruction display for JEMU's debugger.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.diss;

import jemu.core.device.memory.Memory;
import jemu.util.diss.Disassembler;

/** ARMv3 instruction display for JEMU's debugger. */
public final class ARM710Disassembler extends Disassembler {
    private static final String[] CC = {
        "EQ", "NE", "CS", "CC", "MI", "PL", "VS", "VC", "HI", "LS", "GE", "LT", "GT", "LE", "", "NV"
    };
    private static final String[] DP = {
        "AND", "EOR", "SUB", "RSB", "ADD", "ADC", "SBC", "RSC", "TST", "TEQ", "CMP", "CMN", "ORR",
        "MOV", "BIC", "MVN"
    };

    public ARM710Disassembler() {
        addrMask = -1;
    }

    public String disassemble(Memory memory, int[] address) {
        int at = address[0] & ~3;
        address[0] = (at + 4) & ~3;
        int op;
        try {
            op = 0;
            for (int i = 0; i < 4; i++) op |= memory.readByte(at + i, null) << (i * 8);
        } catch (jemu.core.cpu.ARM2.Abort e) {
            return "<unmapped>";
        }
        String cc = CC[op >>> 28];
        int rn = (op >>> 16) & 15, rd = (op >>> 12) & 15;
        if ((op & 0x0fbf0fff) == 0x010f0000)
            return "MRS" + cc + " R" + rd + "," + ((op & 0x400000) != 0 ? "SPSR" : "CPSR");
        if ((op & 0x0db0f000) == 0x0120f000)
            return "MSR"
                    + cc
                    + " "
                    + ((op & 0x400000) != 0 ? "SPSR" : "CPSR")
                    + ", "
                    + ((op & 0x2000000) != 0
                            ? String.format(
                                    "#&%X", Integer.rotateRight(op & 255, ((op >>> 8) & 15) * 2))
                            : "R" + (op & 15));
        if ((op & 0x0f000010) == 0x0e000010)
            return ((op & 0x100000) != 0 ? "MRC" : "MCR")
                    + cc
                    + " p"
                    + ((op >>> 8) & 15)
                    + ", "
                    + ((op >>> 21) & 7)
                    + ", R"
                    + rd
                    + ", c"
                    + rn
                    + ", c"
                    + (op & 15)
                    + ", "
                    + ((op >>> 5) & 7);
        if ((op & 0x0f000000) == 0x0f000000)
            return "SWI" + cc + String.format(" &%06X", op & 0xffffff);
        if ((op & 0x0e000000) == 0x0a000000)
            return "B"
                    + ((op & 0x01000000) != 0 ? "L" : "")
                    + cc
                    + String.format(" &%08X", (at + 8 + ((op << 8) >> 6)) & ~3);
        if ((op & 0x0fc000f0) == 0x90)
            return ((op & 0x200000) != 0 ? "MLA" : "MUL")
                    + cc
                    + " R"
                    + rn
                    + ",R"
                    + (op & 15)
                    + ",R"
                    + ((op >>> 8) & 15)
                    + ((op & 0x200000) != 0 ? ",R" + rd : "");
        if ((op & 0x0c000000) == 0) {
            int code = (op >>> 21) & 15;
            boolean test = code >= 8 && code <= 11;
            String rhs =
                    (op & 0x2000000) != 0
                            ? String.format(
                                    "#&%X", Integer.rotateRight(op & 255, ((op >>> 8) & 15) * 2))
                            : "R" + (op & 15) + shift(op);
            return DP[code]
                    + cc
                    + ((op & 0x100000) != 0 && !test ? "S" : "")
                    + " "
                    + (test ? "R" + rn : code == 13 || code == 15 ? "R" + rd : "R" + rd + ",R" + rn)
                    + ","
                    + rhs;
        }
        if ((op & 0x0c000000) == 0x04000000) {
            String offset = (op & 0x2000000) != 0 ? "R" + (op & 15) + shift(op) : "#" + (op & 4095);
            if ((op & 0x800000) == 0) offset = "-" + offset;
            boolean pre = (op & 0x1000000) != 0;
            return ((op & 0x100000) != 0 ? "LDR" : "STR")
                    + cc
                    + ((op & 0x400000) != 0 ? "B" : "")
                    + " R"
                    + rd
                    + ",[R"
                    + rn
                    + (pre ? "," + offset + K(op) : "]," + offset);
        }
        if ((op & 0x0e000000) == 0x08000000)
            return ((op & 0x100000) != 0 ? "LDM" : "STM")
                    + cc
                    + ((op & 0x800000) != 0 ? "I" : "D")
                    + ((op & 0x1000000) != 0 ? "B" : "A")
                    + " R"
                    + rn
                    + ((op & 0x200000) != 0 ? "!" : "")
                    + String.format(",{&%04X}", op & 65535)
                    + ((op & 0x400000) != 0 ? "^" : "");
        return String.format("DCD &%08X", op);
    }

    private String K(int op) {
        return "]" + ((op & 0x200000) != 0 ? "!" : "");
    }

    private String shift(int op) {
        if ((op & 0xff0) == 0) return "";
        String[] type = {"LSL", "LSR", "ASR", "ROR"};
        return ","
                + type[(op >>> 5) & 3]
                + " "
                + ((op & 16) != 0 ? "R" + ((op >>> 8) & 15) : "#" + ((op >>> 7) & 31));
    }
}
