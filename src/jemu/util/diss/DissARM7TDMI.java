/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides Diss ARM7 TDMI support for emulator tools and utilities.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.diss;

import jemu.core.*;
import jemu.core.device.memory.*;

/**
 * ARM7TDMI Disassembler — unterstützt ARM (32-bit) und Thumb (16-bit).
 *
 * <p>Erkennt den aktuellen Modus anhand des T-Bits im CPSR (falls gesetzt) oder kann manuell
 * umgeschaltet werden.
 */
public class DissARM7TDMI extends Disassembler {

    // ---- Modus ----
    protected boolean thumbMode = false;

    // ---- ARM Condition Codes ----
    private static final String[] COND = {
        "EQ", "NE", "CS", "CC", "MI", "PL", "VS", "VC",
        "HI", "LS", "GE", "LT", "GT", "LE", "", "NV"
    };

    // ---- ARM Register-Namen ----
    private static final String[] REG = {
        "R0", "R1", "R2", "R3", "R4", "R5", "R6", "R7",
        "R8", "R9", "R10", "R11", "R12", "SP", "LR", "PC"
    };

    // ---- ALU-Operationen ----
    private static final String[] ALU_OPS = {
        "AND", "EOR", "SUB", "RSB", "ADD", "ADC", "SBC", "RSC",
        "TST", "TEQ", "CMP", "CMN", "ORR", "MOV", "BIC", "MVN"
    };

    // ---- Shift-Typen ----
    private static final String[] SHIFT = {"LSL", "LSR", "ASR", "ROR"};

    // ---- Thumb ALU-Operationen ----
    private static final String[] THUMB_ALU = {
        "AND", "EOR", "LSL", "LSR", "ASR", "ADC", "SBC", "ROR",
        "TST", "NEG", "CMP", "CMN", "ORR", "MUL", "BIC", "MVN"
    };

    // ========================================================================
    // Konstruktor
    // ========================================================================

    public DissARM7TDMI() {
        super();
        addrMask = 0xFFFFFFFF;
    }

    public void setThumbMode(boolean thumb) {
        this.thumbMode = thumb;
    }

    public boolean isThumbMode() {
        return thumbMode;
    }

    // ========================================================================
    // Disassembler-Interface
    // ========================================================================

    @Override
    public String disassemble(Memory memory, int[] address) {
        if (thumbMode) {
            return disassembleThumb(memory, address);
        } else {
            return disassembleARM(memory, address);
        }
    }

    @Override
    protected int nextAddress(int[] address) {
        int result = address[0];
        if (thumbMode) {
            address[0] = (result + 2) & 0xFFFFFFFF;
        } else {
            address[0] = (result + 4) & 0xFFFFFFFF;
        }
        return result;
    }

    // ========================================================================
    // ARM 32-Bit Disassembler
    // ========================================================================

    private String disassembleARM(Memory memory, int[] address) {
        int addr = address[0];
        // 4-Byte Little-Endian lesen
        int op = readWord32(memory, address);
        return decodeARM(op, addr);
    }

    private int readWord32(Memory memory, int[] address) {
        int addr = address[0];
        int b0 = memory.readByte(addr, config) & 0xFF;
        int b1 = memory.readByte(addr + 1, config) & 0xFF;
        int b2 = memory.readByte(addr + 2, config) & 0xFF;
        int b3 = memory.readByte(addr + 3, config) & 0xFF;
        address[0] = addr + 4;
        return b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
    }

    private int readWord16(Memory memory, int[] address) {
        int addr = address[0];
        int b0 = memory.readByte(addr, config) & 0xFF;
        int b1 = memory.readByte(addr + 1, config) & 0xFF;
        address[0] = addr + 2;
        return b0 | (b1 << 8);
    }

    private String decodeARM(int op, int pc) {
        int cond = (op >>> 28) & 0xF;
        String cs = COND[cond];

        // ---- SWI ----
        if ((op >>> 24) == 0xEF || (op & 0x0F000000) == 0x0F000000) {
            int comment = op & 0x00FFFFFF;
            return "SWI" + cs + " #0x" + hex6(comment);
        }

        // ---- Branch / BX ----
        if ((op & 0x0FFFFFF0) == 0x012FFF10) {
            int rm = op & 0xF;
            return "BX" + cs + " " + REG[rm];
        }
        if ((op & 0x0FFFFFF0) == 0x012FFF30) {
            int rm = op & 0xF;
            return "BLX" + cs + " " + REG[rm];
        }
        if ((op & 0x0E000000) == 0x0A000000) {
            boolean link = (op & 0x01000000) != 0;
            int offset = (op & 0x00FFFFFF) << 8;
            offset = (offset >> 6) + 8; // sign-extend, ×4, +8 (pipeline)
            int target = (pc + offset) & 0xFFFFFFFF;
            return (link ? "BL" : "B") + cs + " 0x" + hex8(target);
        }

        // ---- MRS ----
        if ((op & 0x0FBF0FFF) == 0x010F0000) {
            int rd = (op >> 12) & 0xF;
            boolean ps = (op & 0x00400000) != 0;
            return "MRS" + cs + " " + REG[rd] + "," + (ps ? "SPSR" : "CPSR");
        }

        // ---- MSR ----
        if ((op & 0x0FB0F000) == 0x0320F000) {
            boolean ps = (op & 0x00400000) != 0;
            String fields = msrFields(op);
            if ((op & 0x02000000) != 0) {
                // Immediate
                int rotate = ((op >> 8) & 0xF) * 2;
                int imm = op & 0xFF;
                imm = rotateRight(imm, rotate);
                return "MSR" + cs + " " + (ps ? "SPSR" : "CPSR") + fields + ",#0x" + hex8(imm);
            } else {
                int rm = op & 0xF;
                return "MSR" + cs + " " + (ps ? "SPSR" : "CPSR") + fields + "," + REG[rm];
            }
        }

        // ---- Multiply ----
        if ((op & 0x0FC000F0) == 0x00000090) {
            return decodeMultiply(op, cs);
        }

        // ---- Multiply Long ----
        if ((op & 0x0F8000F0) == 0x00800090) {
            return decodeMultiplyLong(op, cs);
        }

        // ---- SWP / SWPB ----
        if ((op & 0x0FB00FF0) == 0x01000090) {
            boolean byte_ = (op & 0x00400000) != 0;
            int rd = (op >> 12) & 0xF;
            int rn = (op >> 16) & 0xF;
            int rm = op & 0xF;
            return "SWP"
                    + cs
                    + (byte_ ? "B" : "")
                    + " "
                    + REG[rd]
                    + ","
                    + REG[rm]
                    + ",["
                    + REG[rn]
                    + "]";
        }

        // ---- Halfword / Signed Transfers ----
        if ((op & 0x0E000090) == 0x00000090 && (op & 0x60) != 0) {
            return decodeHalfwordTransfer(op, cs, pc);
        }

        // ---- Data Processing ----
        if ((op & 0x0C000000) == 0x00000000) {
            return decodeDataProcessing(op, cs, pc);
        }

        // ---- Single Data Transfer (LDR/STR) ----
        if ((op & 0x0C000000) == 0x04000000) {
            return decodeSingleTransfer(op, cs, pc);
        }

        // ---- Block Data Transfer (LDM/STM) ----
        if ((op & 0x0E000000) == 0x08000000) {
            return decodeBlockTransfer(op, cs);
        }

        // ---- Coprocessor / undefined ----
        return "DCD 0x" + hex8(op) + " ; undefined";
    }

    // ---- Multiply ----
    private String decodeMultiply(int op, String cs) {
        int mulOp = (op >> 21) & 0xF;
        boolean s = (op & 0x00100000) != 0;
        int rd = (op >> 16) & 0xF;
        int rn = (op >> 12) & 0xF;
        int rs = (op >> 8) & 0xF;
        int rm = op & 0xF;
        String sf = s ? "S" : "";
        switch (mulOp & 3) {
            case 0:
                return "MUL" + cs + sf + " " + REG[rd] + "," + REG[rm] + "," + REG[rs];
            case 1:
                return "MLA" + cs + sf + " " + REG[rd] + "," + REG[rm] + "," + REG[rs] + ","
                        + REG[rn];
            default:
                return "DCD 0x" + hex8(op);
        }
    }

    private String decodeMultiplyLong(int op, String cs) {
        int mulOp = (op >> 21) & 0x7;
        boolean s = (op & 0x00100000) != 0;
        int rdHi = (op >> 16) & 0xF;
        int rdLo = (op >> 12) & 0xF;
        int rs = (op >> 8) & 0xF;
        int rm = op & 0xF;
        String sf = s ? "S" : "";
        String mnem;
        switch (mulOp) {
            case 4:
                mnem = "UMULL";
                break;
            case 5:
                mnem = "UMLAL";
                break;
            case 6:
                mnem = "SMULL";
                break;
            case 7:
                mnem = "SMLAL";
                break;
            default:
                return "DCD 0x" + hex8(op);
        }
        return mnem + cs + sf + " " + REG[rdLo] + "," + REG[rdHi] + "," + REG[rm] + "," + REG[rs];
    }

    // ---- Halfword / Signed Transfer ----
    private String decodeHalfwordTransfer(int op, String cs, int pc) {
        boolean load = (op & 0x00100000) != 0;
        boolean pre = (op & 0x01000000) != 0;
        boolean up = (op & 0x00800000) != 0;
        boolean wb = (op & 0x00200000) != 0;
        boolean imm = (op & 0x00400000) != 0;
        int sh = (op >> 5) & 3;
        int rd = (op >> 12) & 0xF;
        int rn = (op >> 16) & 0xF;

        String mnem;
        switch (sh) {
            case 1:
                mnem = load ? "LDRH" : "STRH";
                break;
            case 2:
                mnem = load ? "LDRSB" : "???";
                break;
            case 3:
                mnem = load ? "LDRSH" : "???";
                break;
            default:
                return "DCD 0x" + hex8(op);
        }

        String offset;
        if (imm) {
            int immVal = ((op >> 4) & 0xF0) | (op & 0xF);
            offset = "#" + (up ? "" : "-") + immVal;
        } else {
            int rm = op & 0xF;
            offset = (up ? "" : "-") + REG[rm];
        }

        return mnem + cs + " " + REG[rd] + "," + addressMode2or3(rn, offset, pre, wb, pc);
    }

    // ---- Data Processing ----
    private String decodeDataProcessing(int op, String cs, int pc) {
        boolean imm = (op & 0x02000000) != 0;
        int aluOp = (op >> 21) & 0xF;
        boolean s = (op & 0x00100000) != 0;
        int rn = (op >> 16) & 0xF;
        int rd = (op >> 12) & 0xF;
        String sf = s ? "S" : "";

        String op2 = imm ? decodeImmRotate(op) : decodeShifterOperand(op);

        String mnem = ALU_OPS[aluOp] + cs + sf;

        // Keine-Dest-Operationen: TST/TEQ/CMP/CMN (schreiben nur Flags)
        boolean noDst = (aluOp >= 8 && aluOp <= 11);
        // Kein-Src: MOV/MVN
        boolean noSrc = (aluOp == 13 || aluOp == 15);

        if (noDst) {
            return mnem + " " + REG[rn] + "," + op2;
        } else if (noSrc) {
            return mnem + " " + REG[rd] + "," + op2;
        } else {
            return mnem + " " + REG[rd] + "," + REG[rn] + "," + op2;
        }
    }

    private String decodeImmRotate(int op) {
        int rotate = ((op >> 8) & 0xF) * 2;
        int imm = op & 0xFF;
        int value = rotateRight(imm, rotate);
        return "#0x" + hex8(value);
    }

    private String decodeShifterOperand(int op) {
        int rm = op & 0xF;
        int shift = (op >> 4) & 0xFF;
        int type = (shift >> 1) & 3;

        if (shift == 0) {
            return REG[rm];
        }

        if ((shift & 1) != 0) {
            // Register shift
            int rs = (shift >> 4) & 0xF;
            return REG[rm] + "," + SHIFT[type] + " " + REG[rs];
        } else {
            // Immediate shift
            int amount = (shift >> 3) & 0x1F;
            if (amount == 0) {
                if (type == 1) return REG[rm] + ",LSR #32";
                if (type == 2) return REG[rm] + ",ASR #32";
                if (type == 3) return REG[rm] + ",RRX";
                return REG[rm];
            }
            return REG[rm] + "," + SHIFT[type] + " #" + amount;
        }
    }

    // ---- Single Data Transfer ----
    private String decodeSingleTransfer(int op, String cs, int pc) {
        boolean reg = (op & 0x02000000) != 0;
        boolean pre = (op & 0x01000000) != 0;
        boolean up = (op & 0x00800000) != 0;
        boolean byte_ = (op & 0x00400000) != 0;
        boolean wb = (op & 0x00200000) != 0;
        boolean load = (op & 0x00100000) != 0;
        int rn = (op >> 16) & 0xF;
        int rd = (op >> 12) & 0xF;

        String mnem = (load ? "LDR" : "STR") + cs + (byte_ ? "B" : "");

        String offset;
        if (!reg) {
            int imm = op & 0xFFF;
            if (pre && rn == 15) {
                // PC-relative: zeige absolute Adresse
                int target = (pc + 8 + (up ? imm : -imm)) & 0xFFFFFFFF;
                return mnem
                        + " "
                        + REG[rd]
                        + ",[PC,#"
                        + (up ? "" : "-")
                        + imm
                        + "] ; =0x"
                        + hex8(target);
            }
            offset = "#" + (up ? "" : "-") + imm;
        } else {
            offset = (up ? "" : "-") + decodeShifterOperand(op & 0xFFF);
        }

        // T-Bit bei Post-Index + WB
        String tBit = (!pre && wb) ? "T" : "";

        return mnem + tBit + " " + REG[rd] + "," + addressMode2or3(rn, offset, pre, wb && pre, pc);
    }

    // ---- Block Data Transfer ----
    private String decodeBlockTransfer(int op, String cs) {
        boolean load = (op & 0x00100000) != 0;
        boolean up = (op & 0x00800000) != 0;
        boolean pre = (op & 0x01000000) != 0;
        boolean wb = (op & 0x00200000) != 0;
        boolean s = (op & 0x00400000) != 0;
        int rn = (op >> 16) & 0xF;
        int regList = op & 0xFFFF;

        String suffix;
        if (load) {
            suffix = up ? (pre ? "ED" : "FD") : (pre ? "IB" : "IA");
            // Übliche Mnemoniken für LDM
            suffix = up ? (pre ? "IB" : "IA") : (pre ? "DB" : "DA");
        } else {
            suffix = up ? (pre ? "IB" : "IA") : (pre ? "DB" : "DA");
        }

        // Eingebürgerte Mnemoniken (PUSH/POP Äquivalente)
        String mnem = (load ? "LDM" : "STM") + suffix + cs;

        StringBuilder regs = new StringBuilder("{");
        boolean first = true;
        for (int i = 0; i < 16; i++) {
            if ((regList & (1 << i)) != 0) {
                if (!first) regs.append(",");
                regs.append(REG[i]);
                first = false;
            }
        }
        regs.append("}");
        if (s) regs.append("^");

        return mnem + " " + REG[rn] + (wb ? "!" : "") + "," + regs;
    }

    // ---- Adressierungs-Hilfe ----
    private String addressMode2or3(int rn, String offset, boolean pre, boolean wb, int pc) {
        if (pre) {
            String wb_ = wb ? "!" : "";
            return "[" + REG[rn] + "," + offset + "]" + wb_;
        } else {
            return "[" + REG[rn] + "]," + offset;
        }
    }

    private String msrFields(int op) {
        StringBuilder sb = new StringBuilder("_");
        if ((op & 0x00010000) != 0) sb.append("c");
        if ((op & 0x00020000) != 0) sb.append("x");
        if ((op & 0x00040000) != 0) sb.append("s");
        if ((op & 0x00080000) != 0) sb.append("f");
        return sb.toString();
    }

    // ========================================================================
    // Thumb 16-Bit Disassembler
    // ========================================================================

    private String disassembleThumb(Memory memory, int[] address) {
        int addr = address[0];
        int op = readWord16(memory, address);
        return decodeThumb(op, addr);
    }

    private String decodeThumb(int op, int pc) {
        int group = (op >> 12) & 0xF;

        switch (group) {
            case 0x0:
            case 0x1:
                return decodeThumbShiftAddSub(op, pc);
            case 0x2:
            case 0x3:
                return decodeThumbDataImm(op);
            case 0x4:
                if ((op & 0x0800) == 0) {
                    if ((op & 0x0400) == 0) return decodeThumbALU(op);
                    else return decodeThumbHiReg(op, pc);
                } else {
                    return decodeThumbPCLoad(op, pc);
                }
            case 0x5:
                if ((op & 0x0200) == 0) return decodeThumbLoadStoreReg(op);
                else return decodeThumbLoadStoreSigned(op);
            case 0x6:
            case 0x7:
                return decodeThumbLoadStoreImm(op);
            case 0x8:
                return decodeThumbLoadStoreHalf(op);
            case 0x9:
                return decodeThumbSPRelLS(op);
            case 0xA:
                return decodeThumbLoadAddr(op, pc);
            case 0xB:
                return decodeThumbMisc(op);
            case 0xC:
                return decodeThumbLDMSTM(op);
            case 0xD:
                return decodeThumbCondBranch(op, pc);
            case 0xE:
                return decodeThumbBranch(op, pc);
            case 0xF:
                return decodeThumbBL(op, pc);
            default:
                return "DCD 0x" + hex4(op);
        }
    }

    private String decodeThumbShiftAddSub(int op, int pc) {
        int subOp = (op >> 11) & 0x3;
        int rd = op & 7;
        int rs = (op >> 3) & 7;
        int imm = (op >> 6) & 0x1F;

        switch (subOp) {
            case 0: // LSL Rd,Rs,#imm
                if (imm == 0) return "MOV R" + rd + ",R" + rs;
                return "LSL R" + rd + ",R" + rs + ",#" + imm;
            case 1: // LSR
                return "LSR R" + rd + ",R" + rs + ",#" + (imm == 0 ? 32 : imm);
            case 2: // ASR
                return "ASR R" + rd + ",R" + rs + ",#" + (imm == 0 ? 32 : imm);
            case 3:
                {
                    int sub = (op >> 9) & 3;
                    int rnimm = (op >> 6) & 7;
                    rs = (op >> 3) & 7;
                    rd = op & 7;
                    switch (sub) {
                        case 0:
                            return "ADD R" + rd + ",R" + rs + ",R" + rnimm;
                        case 1:
                            return "SUB R" + rd + ",R" + rs + ",R" + rnimm;
                        case 2:
                            return "ADD R" + rd + ",R" + rs + ",#" + rnimm;
                        case 3:
                            return "SUB R" + rd + ",R" + rs + ",#" + rnimm;
                    }
                }
        }
        return "DCD 0x" + hex4(op);
    }

    private String decodeThumbDataImm(int op) {
        int opcode = (op >> 11) & 3;
        int rd = (op >> 8) & 7;
        int imm = op & 0xFF;
        switch (opcode) {
            case 0:
                return "MOV R" + rd + ",#" + imm;
            case 1:
                return "CMP R" + rd + ",#" + imm;
            case 2:
                return "ADD R" + rd + ",#" + imm;
            case 3:
                return "SUB R" + rd + ",#" + imm;
        }
        return "DCD 0x" + hex4(op);
    }

    private String decodeThumbALU(int op) {
        int aluOp = (op >> 6) & 0xF;
        int rs = (op >> 3) & 7;
        int rd = op & 7;
        return THUMB_ALU[aluOp] + " R" + rd + ",R" + rs;
    }

    private String decodeThumbHiReg(int op, int pc) {
        int subOp = (op >> 8) & 3;
        int rd = (op & 7) | ((op & 0x80) >> 4);
        int rm = (op >> 3) & 0xF;
        switch (subOp) {
            case 0:
                return "ADD " + REG[rd] + "," + REG[rm];
            case 1:
                return "CMP " + REG[rd] + "," + REG[rm];
            case 2:
                return "MOV " + REG[rd] + "," + REG[rm];
            case 3:
                {
                    // BX / BLX
                    boolean blx = (op & 0x80) != 0;
                    return (blx ? "BLX " : "BX ") + REG[rm];
                }
        }
        return "DCD 0x" + hex4(op);
    }

    private String decodeThumbPCLoad(int op, int pc) {
        int rd = (op >> 8) & 7;
        int offset = (op & 0xFF) << 2;
        int target = ((pc + 4) & 0xFFFFFFFC) + offset;
        return "LDR R" + rd + ",[PC,#" + offset + "] ; =0x" + hex8(target);
    }

    private String decodeThumbLoadStoreReg(int op) {
        int ro = (op >> 6) & 7;
        int rb = (op >> 3) & 7;
        int rd = op & 7;
        int sub = (op >> 10) & 3;
        switch (sub) {
            case 0:
                return "STR R" + rd + ",[R" + rb + ",R" + ro + "]";
            case 1:
                return "STRB R" + rd + ",[R" + rb + ",R" + ro + "]";
            case 2:
                return "LDR R" + rd + ",[R" + rb + ",R" + ro + "]";
            case 3:
                return "LDRB R" + rd + ",[R" + rb + ",R" + ro + "]";
        }
        return "DCD 0x" + hex4(op);
    }

    private String decodeThumbLoadStoreSigned(int op) {
        int ro = (op >> 6) & 7;
        int rb = (op >> 3) & 7;
        int rd = op & 7;
        int sub = (op >> 10) & 3;
        switch (sub) {
            case 0:
                return "STRH R" + rd + ",[R" + rb + ",R" + ro + "]";
            case 1:
                return "LDRSB R" + rd + ",[R" + rb + ",R" + ro + "]";
            case 2:
                return "LDRH R" + rd + ",[R" + rb + ",R" + ro + "]";
            case 3:
                return "LDRSH R" + rd + ",[R" + rb + ",R" + ro + "]";
        }
        return "DCD 0x" + hex4(op);
    }

    private String decodeThumbLoadStoreImm(int op) {
        int rd = op & 7;
        int rb = (op >> 3) & 7;
        int offset = (op >> 6) & 0x1F;
        boolean load = (op & 0x0800) != 0;
        boolean byte_ = (op & 0x1000) != 0;
        int off = byte_ ? offset : offset << 2;
        String mnem = load ? (byte_ ? "LDRB" : "LDR") : (byte_ ? "STRB" : "STR");
        return mnem + " R" + rd + ",[R" + rb + ",#" + off + "]";
    }

    private String decodeThumbLoadStoreHalf(int op) {
        int rd = op & 7;
        int rb = (op >> 3) & 7;
        int offset = ((op >> 6) & 0x1F) << 1;
        boolean load = (op & 0x0800) != 0;
        return (load ? "LDRH" : "STRH") + " R" + rd + ",[R" + rb + ",#" + offset + "]";
    }

    private String decodeThumbSPRelLS(int op) {
        int rd = (op >> 8) & 7;
        int offset = (op & 0xFF) << 2;
        boolean load = (op & 0x0800) != 0;
        return (load ? "LDR" : "STR") + " R" + rd + ",[SP,#" + offset + "]";
    }

    private String decodeThumbLoadAddr(int op, int pc) {
        int rd = (op >> 8) & 7;
        int offset = (op & 0xFF) << 2;
        boolean sp = (op & 0x0800) != 0;
        if (sp) {
            return "ADD R" + rd + ",SP,#" + offset;
        } else {
            int target = ((pc + 4) & 0xFFFFFFFC) + offset;
            return "ADD R" + rd + ",PC,#" + offset + " ; =0x" + hex8(target);
        }
    }

    private String decodeThumbMisc(int op) {
        int subOp = (op >> 8) & 0xF;
        switch (subOp) {
            case 0x0:
                if ((op & 0x80) != 0) {
                    return "SUB SP,#" + ((op & 0x7F) << 2);
                } else {
                    return "ADD SP,#" + ((op & 0x7F) << 2);
                }
            case 0x4:
            case 0x5:
                {
                    boolean lr = (subOp & 1) != 0;
                    int regList = op & 0xFF;
                    String regs = thumbRegList(regList) + (lr ? ",LR" : "");
                    return "PUSH {" + regs + "}";
                }
            case 0xC:
            case 0xD:
                {
                    boolean pc = (subOp & 1) != 0;
                    int regList = op & 0xFF;
                    String regs = thumbRegList(regList) + (pc ? ",PC" : "");
                    return "POP {" + regs + "}";
                }
            case 0xE:
                return "BKPT #" + (op & 0xFF);
            default:
                return "DCD 0x" + hex4(op) + " ; misc";
        }
    }

    private String decodeThumbLDMSTM(int op) {
        int rb = (op >> 8) & 7;
        int regList = op & 0xFF;
        boolean load = (op & 0x0800) != 0;
        String regs = thumbRegList(regList);
        return (load ? "LDMIA" : "STMIA") + " R" + rb + "!,{" + regs + "}";
    }

    private String decodeThumbCondBranch(int op, int pc) {
        int cond = (op >> 8) & 0xF;
        if (cond == 0xF) {
            return "SWI #" + (op & 0xFF);
        }
        if (cond == 0xE) {
            return "BAL (undef)";
        }
        int offset = (byte) (op & 0xFF);
        int target = (pc + 4 + (offset << 1)) & 0xFFFFFFFF;
        return "B" + COND[cond] + " 0x" + hex8(target);
    }

    private String decodeThumbBranch(int op, int pc) {
        int offset = (op & 0x7FF) << 1;
        if ((op & 0x0400) != 0) offset |= 0xFFFFF000; // sign extend
        else offset = (offset << 20) >> 20;
        int target = (pc + 4 + offset) & 0xFFFFFFFF;
        return "B 0x" + hex8(target);
    }

    private String decodeThumbBL(int op, int pc) {
        boolean second = (op & 0x0800) != 0;
        if (!second) {
            // Erste Hälfte: LR = PC + 4 + (imm << 12)
            int hi = (op & 0x7FF) << 1;
            if ((hi & 0x800) != 0) hi |= 0xFFFFF000;
            return "BL/BLX (1) LR=PC+4+0x" + hex8(hi << 11);
        } else {
            // Zweite Hälfte
            int lo = (op & 0x7FF) << 1;
            return "BL/BLX (2) PC=LR+0x" + hex4(lo);
        }
    }

    // ========================================================================
    // Hilfsmethoden
    // ========================================================================

    private String thumbRegList(int list) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (int i = 0; i < 8; i++) {
            if ((list & (1 << i)) != 0) {
                if (!first) sb.append(",");
                sb.append("R").append(i);
                first = false;
            }
        }
        return sb.toString();
    }

    private static int rotateRight(int value, int amount) {
        amount &= 31;
        if (amount == 0) return value;
        return (value >>> amount) | (value << (32 - amount));
    }

    private static String hex8(int value) {
        return String.format("%08X", value);
    }

    private static String hex6(int value) {
        return String.format("%06X", value & 0xFFFFFF);
    }

    private static String hex4(int value) {
        return String.format("%04X", value & 0xFFFF);
    }

    // ========================================================================
    // Längenberechnung (für Debugger-Schnittstelle)
    // ========================================================================

    /**
     * Gibt die Länge der Instruktion an der Adresse zurück. Wird vom Disassembler-Framework
     * benötigt.
     */
    public int getInstructionLength(int opcode, boolean thumb) {
        return thumb ? 2 : 4;
    }
}
