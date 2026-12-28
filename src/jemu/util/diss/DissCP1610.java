/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides Diss CP1610 support for emulator tools and utilities.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.diss;

import jemu.core.Util;
import jemu.core.device.memory.Memory;

public class DissCP1610 extends Disassembler {
    private static final String[] REGS = {"R0", "R1", "R2", "R3", "R4", "R5", "R6", "R7"};
    private static final String[] BRANCHES = {
        "B", "BC", "BOV", "BPL", "BEQ", "BLT", "BLE", "BUSC",
        "NOPP", "BNC", "BNOV", "BMI", "BNEQ", "BGE", "BGT", "BESC"
    };

    public DissCP1610() {
        addrMask = 0xffff;
    }

    @Override
    public String disassemble(Memory memory, int[] address) {
        int pc = nextAddress(address);
        int op = memory.readByte(pc, config) & 0xffff;
        return decode(memory, address, pc, op, false);
    }

    protected String decode(Memory memory, int[] address, int pc, int op, boolean sdbd) {
        int op10 = op & 0x03ff;
        String prefix = sdbd ? "SDBD " : "";

        if (op10 < 0x040) {
            return prefix + decodeControl(memory, address, pc, op10);
        } else if (op10 < 0x080) {
            return prefix + decodeShift(op10);
        } else if (op10 < 0x200) {
            return prefix + decodeRegister(op10);
        } else if (op10 < 0x240) {
            return prefix + decodeBranch(memory, address, pc, op10);
        } else {
            return prefix + decodeMemory(memory, address, op10);
        }
    }

    private String decodeControl(Memory memory, int[] address, int pc, int op) {
        int d = op & 7;
        switch (op >>> 3) {
            case 0:
                switch (d) {
                    case 0:
                        return "HLT";
                    case 1:
                        {
                            int nextPc = nextAddress(address);
                            int nextOp = memory.readByte(nextPc, config) & 0xffff;
                            return decode(memory, address, nextPc, nextOp, true);
                        }
                    case 2:
                        return "EIS";
                    case 3:
                        return "DIS";
                    case 4:
                        return decodeJump(memory, address);
                    case 5:
                        return "TCI";
                    case 6:
                        return "CLRC";
                    case 7:
                        return "SETC";
                }
                break;
            case 1:
                return "INCR " + REGS[d];
            case 2:
                return "DECR " + REGS[d];
            case 3:
                return "COMR " + REGS[d];
            case 4:
                return "NEGR " + REGS[d];
            case 5:
                return "ADCR " + REGS[d];
            case 6:
                return d < 4 ? "GSWD " + REGS[d] : "NOP";
            case 7:
                return "RSWD " + REGS[d];
        }
        return "WORD $" + Util.hex((short) op);
    }

    private String decodeJump(Memory memory, int[] address) {
        int arg1 = memory.readByte(nextAddress(address), config) & 0xffff;
        int arg2 = memory.readByte(nextAddress(address), config) & 0xffff;
        int type = arg1 & 0x303;
        int target = ((arg1 & 0x0fc) << 8) | (arg2 & 0x3ff);
        int linkGroup = (type >>> 8) & 3;
        int mode = type & 3;
        String mnem;
        if (linkGroup < 3) {
            mnem = mode == 1 ? "JSRI" : (mode == 2 ? "JSRD" : "JSR");
            return mnem + " " + REGS[4 + linkGroup] + ", $" + Util.hex((short) target);
        } else {
            mnem = mode == 1 ? "JI" : (mode == 2 ? "JD" : "J");
            return mnem + " $" + Util.hex((short) target);
        }
    }

    private String decodeShift(int op) {
        int kind = (op - 0x40) >>> 3;
        int reg = op & 3;
        int count = (op & 4) != 0 ? 2 : 1;
        String r = REGS[reg];
        switch (kind) {
            case 0:
                return count == 1 ? "SWAP " + r : "DSWAP " + r;
            case 1:
                return "SLL " + r + ", " + count;
            case 2:
                return "RLC " + r + ", " + count;
            case 3:
                return "SLLC " + r + ", " + count;
            case 4:
                return "SLR " + r + ", " + count;
            case 5:
                return "SAR " + r + ", " + count;
            case 6:
                return "RRC " + r + ", " + count;
            case 7:
                return "SARC " + r + ", " + count;
        }
        return "WORD $" + Util.hex((short) op);
    }

    private String decodeRegister(int op) {
        int group = (op >>> 6) & 7;
        int src = (op >>> 3) & 7;
        int dst = op & 7;
        switch (group) {
            case 2:
                return src == dst ? "TSTR " + REGS[dst] : "MOVR " + REGS[src] + ", " + REGS[dst];
            case 3:
                return "ADDR " + REGS[src] + ", " + REGS[dst];
            case 4:
                return "SUBR " + REGS[src] + ", " + REGS[dst];
            case 5:
                return "CMPR " + REGS[src] + ", " + REGS[dst];
            case 6:
                return "ANDR " + REGS[src] + ", " + REGS[dst];
            case 7:
                return src == dst ? "CLRR " + REGS[dst] : "XORR " + REGS[src] + ", " + REGS[dst];
        }
        return "WORD $" + Util.hex((short) op);
    }

    private String decodeBranch(Memory memory, int[] address, int pc, int op) {
        int disp = memory.readByte(nextAddress(address), config) & 0xffff;
        boolean reverse = (op & 0x20) != 0;
        int dir = reverse ? 0xffff : 0;
        int pcAfter = address[0];
        int target = (pcAfter + (disp ^ dir)) & 0xffff;
        boolean bext = (op & 0x10) != 0;
        int cond = op & 0x0f;
        if (bext) {
            return "BEXT " + cond + ", $" + Util.hex((short) target);
        } else {
            return BRANCHES[cond] + " $" + Util.hex((short) target);
        }
    }

    private String decodeMemory(Memory memory, int[] address, int op) {
        int operation = (op >>> 6) & 7; // 1=MVO, 2=MVI ... 7=XOR
        int mode = (op >>> 3) & 7;
        int d = op & 7;
        String r = REGS[d];

        if (operation == 1) { // MVO
            if (mode == 0) {
                int target = memory.readByte(nextAddress(address), config) & 0xffff;
                return "MVO " + r + ", $" + Util.hex((short) target);
            } else if (mode == 7) {
                return "MVO " + r + ", @R7";
            } else if (mode == 6) {
                return d == 7 ? "PSHR R7" : "MVO " + r + ", @R6";
            } else if (mode == 4 || mode == 5) {
                return "MVO " + r + ", @" + REGS[mode];
            } else {
                return "MVO " + r + ", @" + REGS[mode];
            }
        }

        String opName;
        switch (operation) {
            case 2:
                opName = "MVI";
                break;
            case 3:
                opName = "ADD";
                break;
            case 4:
                opName = "SUB";
                break;
            case 5:
                opName = "CMP";
                break;
            case 6:
                opName = "AND";
                break;
            case 7:
                opName = "XOR";
                break;
            default:
                return "WORD $" + Util.hex((short) op);
        }

        if (mode == 0) {
            int target = memory.readByte(nextAddress(address), config) & 0xffff;
            return opName + " $" + Util.hex((short) target) + ", " + r;
        } else if (mode == 7) {
            int imm = memory.readByte(nextAddress(address), config) & 0xffff;
            return opName + "I #$" + Util.hex((short) imm) + ", " + r;
        } else if (mode == 6) {
            return (operation == 2) ? "PULR " + r : opName + " @R6, " + r;
        } else {
            return opName + " @" + REGS[mode] + ", " + r;
        }
    }

    @Override
    public String disassemble(Memory memory, int[] address, boolean showAddr, int dataPos) {
        int start = address[0];
        String addressText = Util.hex((short) start);
        String result = (showAddr ? addressText + ": " : "") + disassemble(memory, address);

        if (dataPos != 0) {
            int wordsConsumed = (address[0] - start) & addrMask;
            if (wordsConsumed == 0 || wordsConsumed > MAX_INSTRUCTION_LENGTH) {
                wordsConsumed =
                        Math.min(wordsConsumed == 0 ? 1 : wordsConsumed, MAX_INSTRUCTION_LENGTH);
            }
            StringBuilder sb = new StringBuilder(result);
            while (sb.length() < dataPos) {
                sb.append(" ");
            }
            for (int i = 0; i < wordsConsumed; i++) {
                if (i > 0) sb.append(" ");
                int addr = (start + i) & addrMask;
                int word = memory.readByte(addr, config) & 0xffff;
                sb.append(Util.hex((short) word));
            }
            result = sb.toString();
        }
        return result;
    }
}
