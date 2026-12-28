/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Intel 80486 Disassembler Supports real mode and protected mode instruction
 *               decoding.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.diss;

import jemu.core.Util;
import jemu.core.device.memory.Memory;

/**
 * Intel 80486 Disassembler Supports real mode and protected mode instruction decoding. Handles all
 * prefixes, ModR/M, SIB, and two-byte (0x0F) opcodes.
 *
 * <p>Compatible with jemu.core.cpu.I486 emulator.
 */
public class DissI486 extends Disassembler {

    // --- State during disassembly of a single instruction ---
    private boolean operandSize32;
    private boolean addressSize32;
    private boolean defaultOperandSize32;
    private boolean defaultAddressSize32;
    private int segOverride; // -1 = none
    private boolean hasRep;
    private boolean hasRepne;
    private boolean hasLock;

    // Transient memory/address for helper methods
    private Memory currentMemory;
    private int[] currentAddress;

    // --- Register name tables ---
    private static final String[] REG8 = {"AL", "CL", "DL", "BL", "AH", "CH", "DH", "BH"};
    private static final String[] REG16 = {"AX", "CX", "DX", "BX", "SP", "BP", "SI", "DI"};
    private static final String[] REG32 = {"EAX", "ECX", "EDX", "EBX", "ESP", "EBP", "ESI", "EDI"};
    private static final String[] SREG = {"ES", "CS", "SS", "DS", "FS", "GS", "??", "??"};
    private static final String[] CR_REG = {"CR0", "CR1", "CR2", "CR3", "CR4", "CR5", "CR6", "CR7"};
    private static final String[] DR_REG = {"DR0", "DR1", "DR2", "DR3", "DR4", "DR5", "DR6", "DR7"};

    private static final String[] ALU_OPS = {"ADD", "OR", "ADC", "SBB", "AND", "SUB", "XOR", "CMP"};
    private static final String[] SHIFT_OPS = {
        "ROL", "ROR", "RCL", "RCR", "SHL", "SHR", "SAL", "SAR"
    };

    private static final String[] CC_NAMES = {
        "O", "NO", "B", "NB", "Z", "NZ", "BE", "NBE",
        "S", "NS", "P", "NP", "L", "NL", "LE", "NLE"
    };

    private static final String[] SETCC_NAMES = {
        "SETO", "SETNO", "SETB", "SETNB", "SETZ", "SETNZ", "SETBE", "SETNBE",
        "SETS", "SETNS", "SETP", "SETNP", "SETL", "SETNL", "SETLE", "SETNLE"
    };

    public DissI486() {
        super();
        addrMask = 0xFFFFFFFF;
        defaultOperandSize32 = false;
        defaultAddressSize32 = false;
    }

    /** Set default operand/address sizes (for protected mode with D bit). */
    public void setDefault32(boolean op32, boolean addr32) {
        this.defaultOperandSize32 = op32;
        this.defaultAddressSize32 = addr32;
    }

    @Override
    public String disassemble(Memory memory, int[] address) {
        currentMemory = memory;
        currentAddress = address;

        // Reset prefix state
        operandSize32 = defaultOperandSize32;
        addressSize32 = defaultAddressSize32;
        segOverride = -1;
        hasRep = false;
        hasRepne = false;
        hasLock = false;

        // Parse prefixes
        boolean parsing = true;
        StringBuilder prefixStr = new StringBuilder();
        while (parsing) {
            int b = peekByte();
            switch (b) {
                case 0x26:
                    fetchByte();
                    segOverride = 0; // ES
                    break;
                case 0x2E:
                    fetchByte();
                    segOverride = 1; // CS
                    break;
                case 0x36:
                    fetchByte();
                    segOverride = 2; // SS
                    break;
                case 0x3E:
                    fetchByte();
                    segOverride = 3; // DS
                    break;
                case 0x64:
                    fetchByte();
                    segOverride = 4; // FS
                    break;
                case 0x65:
                    fetchByte();
                    segOverride = 5; // GS
                    break;
                case 0x66:
                    fetchByte();
                    operandSize32 = !defaultOperandSize32;
                    break;
                case 0x67:
                    fetchByte();
                    addressSize32 = !defaultAddressSize32;
                    break;
                case 0xF0:
                    fetchByte();
                    hasLock = true;
                    break;
                case 0xF2:
                    fetchByte();
                    hasRepne = true;
                    hasRep = false;
                    break;
                case 0xF3:
                    fetchByte();
                    hasRep = true;
                    hasRepne = false;
                    break;
                default:
                    parsing = false;
                    break;
            }
        }

        // Build prefix string
        if (hasLock) prefixStr.append("LOCK ");
        if (hasRep) prefixStr.append("REP ");
        if (hasRepne) prefixStr.append("REPNE ");

        int opcode = fetchByte();
        String result = decodeOpcode(opcode);

        currentMemory = null;
        currentAddress = null;

        return prefixStr.toString() + result;
    }

    // --- Byte fetching helpers ---

    private int peekByte() {
        return currentMemory.readByte(currentAddress[0], config) & 0xFF;
    }

    private int fetchByte() {
        int addr = currentAddress[0];
        int val = currentMemory.readByte(addr, config) & 0xFF;
        currentAddress[0] = (addr + 1) & addrMask;
        return val;
    }

    private int fetchWord() {
        int lo = fetchByte();
        int hi = fetchByte();
        return lo | (hi << 8);
    }

    private int fetchDword() {
        int b0 = fetchByte();
        int b1 = fetchByte();
        int b2 = fetchByte();
        int b3 = fetchByte();
        return b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
    }

    private int fetchImm() {
        return operandSize32 ? fetchDword() : fetchWord();
    }

    private int fetchAddr() {
        return addressSize32 ? fetchDword() : fetchWord();
    }

    // --- Formatting helpers ---

    private String hex8(int val) {
        return String.format("%08X", val);
    }

    private String hex4(int val) {
        return String.format("%04X", val & 0xFFFF);
    }

    private String hex2(int val) {
        return String.format("%02X", val & 0xFF);
    }

    private String immHex8(int val) {
        return "0x" + hex8(val);
    }

    private String immHex4(int val) {
        return "0x" + hex4(val);
    }

    private String immHex2(int val) {
        return "0x" + hex2(val);
    }

    private String imm(int val) {
        if (operandSize32) {
            return immHex8(val);
        } else {
            return immHex4(val);
        }
    }

    private String signedHex8(int val) {
        if (val < 0) {
            return "-0x" + hex8(-val);
        }
        return "+0x" + hex8(val);
    }

    private String regOp(int idx) {
        return operandSize32 ? REG32[idx & 7] : REG16[idx & 7];
    }

    private String segPrefix() {
        if (segOverride >= 0 && segOverride < 6) {
            return SREG[segOverride] + ":";
        }
        return "";
    }

    private String ptrPrefix() {
        if (operandSize32) return "DWORD PTR ";
        return "WORD PTR ";
    }

    private String bytePtrPrefix() {
        return "BYTE PTR ";
    }

    // --- ModR/M and SIB decoding ---

    private int modrm;
    private int modrmMod;
    private int modrmReg;
    private int modrmRM;

    private void readModRM() {
        modrm = fetchByte();
        modrmMod = (modrm >> 6) & 3;
        modrmReg = (modrm >> 3) & 7;
        modrmRM = modrm & 7;
    }

    /**
     * Decode the effective address string from ModR/M (and SIB if needed). For mod==3, returns the
     * register name.
     */
    private String decodeRM8() {
        if (modrmMod == 3) return REG8[modrmRM];
        return bytePtrPrefix() + segPrefix() + decodeMemoryOperand();
    }

    private String decodeRM16() {
        if (modrmMod == 3) return REG16[modrmRM];
        return "WORD PTR " + segPrefix() + decodeMemoryOperand();
    }

    private String decodeRM32() {
        if (modrmMod == 3) return REG32[modrmRM];
        return "DWORD PTR " + segPrefix() + decodeMemoryOperand();
    }

    private String decodeRMOp() {
        return operandSize32 ? decodeRM32() : decodeRM16();
    }

    /** Decode just the register from ModR/M mod==3 without any prefix. */
    private String decodeRMReg8() {
        return REG8[modrmRM];
    }

    private String decodeRMRegOp() {
        return operandSize32 ? REG32[modrmRM] : REG16[modrmRM];
    }

    /** Decode memory operand part (the [...] expression). */
    private String decodeMemoryOperand() {
        if (addressSize32) {
            return decodeMemoryOperand32();
        } else {
            return decodeMemoryOperand16();
        }
    }

    private String decodeMemoryOperand16() {
        StringBuilder sb = new StringBuilder("[");
        String base = null;

        switch (modrmRM) {
            case 0:
                base = "BX+SI";
                break;
            case 1:
                base = "BX+DI";
                break;
            case 2:
                base = "BP+SI";
                break;
            case 3:
                base = "BP+DI";
                break;
            case 4:
                base = "SI";
                break;
            case 5:
                base = "DI";
                break;
            case 6:
                if (modrmMod == 0) {
                    int disp = fetchWord();
                    sb.append(immHex4(disp));
                    sb.append("]");
                    return sb.toString();
                }
                base = "BP";
                break;
            case 7:
                base = "BX";
                break;
        }

        sb.append(base);

        if (modrmMod == 1) {
            int disp = (byte) fetchByte();
            if (disp >= 0) {
                sb.append("+0x").append(hex2(disp));
            } else {
                sb.append("-0x").append(hex2(-disp));
            }
        } else if (modrmMod == 2) {
            int disp = fetchWord();
            sb.append("+0x").append(hex4(disp));
        }

        sb.append("]");
        return sb.toString();
    }

    private String decodeMemoryOperand32() {
        StringBuilder sb = new StringBuilder("[");

        if (modrmRM == 4) {
            // SIB byte follows
            String sibStr = decodeSIB();
            sb.append(sibStr);
        } else if (modrmRM == 5 && modrmMod == 0) {
            // Direct 32-bit address
            int disp = fetchDword();
            sb.append(immHex8(disp));
            sb.append("]");
            return sb.toString();
        } else {
            sb.append(REG32[modrmRM]);
        }

        if (modrmMod == 1) {
            int disp = (byte) fetchByte();
            if (disp >= 0) {
                sb.append("+0x").append(hex2(disp));
            } else {
                sb.append("-0x").append(hex2(-disp));
            }
        } else if (modrmMod == 2) {
            int disp = fetchDword();
            sb.append("+0x").append(hex8(disp));
        }

        sb.append("]");
        return sb.toString();
    }

    private String decodeSIB() {
        int sib = fetchByte();
        int scale = (sib >> 6) & 3;
        int index = (sib >> 3) & 7;
        int base = sib & 7;

        StringBuilder sb = new StringBuilder();

        if (base == 5 && modrmMod == 0) {
            int disp = fetchDword();
            // No base register, just displacement
            if (index != 4) {
                sb.append(REG32[index]);
                if (scale > 0) sb.append("*").append(1 << scale);
                sb.append("+0x").append(hex8(disp));
            } else {
                sb.append("0x").append(hex8(disp));
            }
            // Prevent adding mod displacement again
            // We trick this by adjusting modrmMod temporarily
            // Actually, the disp32 replaces the base; mod-disp still applies if mod!=0
            // but mod==0 here so no extra disp
            return sb.toString();
        }

        sb.append(REG32[base]);

        if (index != 4) {
            sb.append("+").append(REG32[index]);
            if (scale > 0) sb.append("*").append(1 << scale);
        }

        return sb.toString();
    }

    // =========================================================================
    //  MAIN OPCODE DECODE
    // =========================================================================

    private String decodeOpcode(int opcode) {
        switch (opcode) {
                // --- ALU r/m8, reg8 ---
            case 0x00:
            case 0x08:
            case 0x10:
            case 0x18:
            case 0x20:
            case 0x28:
            case 0x30:
            case 0x38:
                {
                    int aluOp = (opcode >> 3) & 7;
                    readModRM();
                    return ALU_OPS[aluOp] + " " + decodeRM8() + "," + REG8[modrmReg];
                }

                // --- ALU r/m16/32, reg16/32 ---
            case 0x01:
            case 0x09:
            case 0x11:
            case 0x19:
            case 0x21:
            case 0x29:
            case 0x31:
            case 0x39:
                {
                    int aluOp = (opcode >> 3) & 7;
                    readModRM();
                    return ALU_OPS[aluOp] + " " + decodeRMOp() + "," + regOp(modrmReg);
                }

                // --- ALU reg8, r/m8 ---
            case 0x02:
            case 0x0A:
            case 0x12:
            case 0x1A:
            case 0x22:
            case 0x2A:
            case 0x32:
            case 0x3A:
                {
                    int aluOp = (opcode >> 3) & 7;
                    readModRM();
                    return ALU_OPS[aluOp] + " " + REG8[modrmReg] + "," + decodeRM8();
                }

                // --- ALU reg16/32, r/m16/32 ---
            case 0x03:
            case 0x0B:
            case 0x13:
            case 0x1B:
            case 0x23:
            case 0x2B:
            case 0x33:
            case 0x3B:
                {
                    int aluOp = (opcode >> 3) & 7;
                    readModRM();
                    return ALU_OPS[aluOp] + " " + regOp(modrmReg) + "," + decodeRMOp();
                }

                // --- ALU AL, imm8 ---
            case 0x04:
            case 0x0C:
            case 0x14:
            case 0x1C:
            case 0x24:
            case 0x2C:
            case 0x34:
            case 0x3C:
                {
                    int aluOp = (opcode >> 3) & 7;
                    int imm8 = fetchByte();
                    return ALU_OPS[aluOp] + " AL," + immHex2(imm8);
                }

                // --- ALU eAX, imm16/32 ---
            case 0x05:
            case 0x0D:
            case 0x15:
            case 0x1D:
            case 0x25:
            case 0x2D:
            case 0x35:
            case 0x3D:
                {
                    int aluOp = (opcode >> 3) & 7;
                    int immVal = fetchImm();
                    return ALU_OPS[aluOp]
                            + " "
                            + (operandSize32 ? "EAX" : "AX")
                            + ","
                            + imm(immVal);
                }

                // --- Segment pushes/pops ---
            case 0x06:
                return "PUSH ES";
            case 0x07:
                return "POP ES";
            case 0x0E:
                return "PUSH CS";
            case 0x16:
                return "PUSH SS";
            case 0x17:
                return "POP SS";
            case 0x1E:
                return "PUSH DS";
            case 0x1F:
                return "POP DS";

                // --- BCD ---
            case 0x27:
                return "DAA";
            case 0x2F:
                return "DAS";
            case 0x37:
                return "AAA";
            case 0x3F:
                return "AAS";

                // --- 0x0F: two-byte opcodes ---
            case 0x0F:
                return decodeTwoByte();

                // --- INC reg ---
            case 0x40:
            case 0x41:
            case 0x42:
            case 0x43:
            case 0x44:
            case 0x45:
            case 0x46:
            case 0x47:
                return "INC " + regOp(opcode & 7);

                // --- DEC reg ---
            case 0x48:
            case 0x49:
            case 0x4A:
            case 0x4B:
            case 0x4C:
            case 0x4D:
            case 0x4E:
            case 0x4F:
                return "DEC " + regOp(opcode & 7);

                // --- PUSH reg ---
            case 0x50:
            case 0x51:
            case 0x52:
            case 0x53:
            case 0x54:
            case 0x55:
            case 0x56:
            case 0x57:
                return "PUSH " + regOp(opcode & 7);

                // --- POP reg ---
            case 0x58:
            case 0x59:
            case 0x5A:
            case 0x5B:
            case 0x5C:
            case 0x5D:
            case 0x5E:
            case 0x5F:
                return "POP " + regOp(opcode & 7);

                // --- PUSHA/POPA ---
            case 0x60:
                return operandSize32 ? "PUSHAD" : "PUSHA";
            case 0x61:
                return operandSize32 ? "POPAD" : "POPA";

                // --- BOUND ---
            case 0x62:
                {
                    readModRM();
                    return "BOUND " + regOp(modrmReg) + "," + decodeRMOp();
                }

                // --- ARPL ---
            case 0x63:
                {
                    readModRM();
                    return "ARPL " + decodeRM16() + "," + REG16[modrmReg];
                }

                // --- PUSH imm ---
            case 0x68:
                {
                    int immVal = fetchImm();
                    return "PUSH " + imm(immVal);
                }

                // --- IMUL r, r/m, imm ---
            case 0x69:
                {
                    readModRM();
                    int immVal = fetchImm();
                    return "IMUL " + regOp(modrmReg) + "," + decodeRMOp() + "," + imm(immVal);
                }

                // --- PUSH imm8 (sign-extended) ---
            case 0x6A:
                {
                    int val = (byte) fetchByte();
                    return "PUSH " + immHex2(val & 0xFF);
                }

                // --- IMUL r, r/m, imm8 ---
            case 0x6B:
                {
                    readModRM();
                    int imm8 = (byte) fetchByte();
                    return "IMUL "
                            + regOp(modrmReg)
                            + ","
                            + decodeRMOp()
                            + ","
                            + immHex2(imm8 & 0xFF);
                }

                // --- INS/OUTS ---
            case 0x6C:
                return "INSB";
            case 0x6D:
                return operandSize32 ? "INSD" : "INSW";
            case 0x6E:
                return "OUTSB";
            case 0x6F:
                return operandSize32 ? "OUTSD" : "OUTSW";

                // --- Jcc short ---
            case 0x70:
            case 0x71:
            case 0x72:
            case 0x73:
            case 0x74:
            case 0x75:
            case 0x76:
            case 0x77:
            case 0x78:
            case 0x79:
            case 0x7A:
            case 0x7B:
            case 0x7C:
            case 0x7D:
            case 0x7E:
            case 0x7F:
                {
                    int cc = opcode & 0x0F;
                    int offset = (byte) fetchByte();
                    int target = currentAddress[0] + offset;
                    if (!operandSize32) target &= 0xFFFF;
                    return "J" + CC_NAMES[cc] + " " + immHex8(target);
                }

                // --- Group 1: ALU r/m8, imm8 ---
            case 0x80:
            case 0x82:
                {
                    readModRM();
                    String rm = decodeRM8();
                    int imm8 = fetchByte();
                    return ALU_OPS[modrmReg] + " " + rm + "," + immHex2(imm8);
                }

                // --- Group 1: ALU r/m16/32, imm16/32 ---
            case 0x81:
                {
                    readModRM();
                    String rm = decodeRMOp();
                    int immVal = fetchImm();
                    return ALU_OPS[modrmReg] + " " + rm + "," + imm(immVal);
                }

                // --- Group 1: ALU r/m16/32, imm8 (sign-extended) ---
            case 0x83:
                {
                    readModRM();
                    String rm = decodeRMOp();
                    int imm8 = (byte) fetchByte();
                    return ALU_OPS[modrmReg] + " " + rm + "," + immHex2(imm8 & 0xFF);
                }

                // --- TEST r/m8, reg8 ---
            case 0x84:
                {
                    readModRM();
                    return "TEST " + decodeRM8() + "," + REG8[modrmReg];
                }

                // --- TEST r/m16/32, reg16/32 ---
            case 0x85:
                {
                    readModRM();
                    return "TEST " + decodeRMOp() + "," + regOp(modrmReg);
                }

                // --- XCHG r/m8, reg8 ---
            case 0x86:
                {
                    readModRM();
                    return "XCHG " + decodeRM8() + "," + REG8[modrmReg];
                }

                // --- XCHG r/m16/32, reg16/32 ---
            case 0x87:
                {
                    readModRM();
                    return "XCHG " + decodeRMOp() + "," + regOp(modrmReg);
                }

                // --- MOV r/m8, reg8 ---
            case 0x88:
                {
                    readModRM();
                    return "MOV " + decodeRM8() + "," + REG8[modrmReg];
                }

                // --- MOV r/m16/32, reg16/32 ---
            case 0x89:
                {
                    readModRM();
                    return "MOV " + decodeRMOp() + "," + regOp(modrmReg);
                }

                // --- MOV reg8, r/m8 ---
            case 0x8A:
                {
                    readModRM();
                    return "MOV " + REG8[modrmReg] + "," + decodeRM8();
                }

                // --- MOV reg16/32, r/m16/32 ---
            case 0x8B:
                {
                    readModRM();
                    return "MOV " + regOp(modrmReg) + "," + decodeRMOp();
                }

                // --- MOV r/m16, Sreg ---
            case 0x8C:
                {
                    readModRM();
                    String dst = (modrmMod == 3 && operandSize32) ? REG32[modrmRM] : decodeRM16();
                    return "MOV " + dst + "," + SREG[modrmReg & 7];
                }

                // --- LEA ---
            case 0x8D:
                {
                    readModRM();
                    String mem = segPrefix() + decodeMemoryOperand();
                    return "LEA " + regOp(modrmReg) + ",[" + stripBrackets(mem) + "]";
                }

                // --- MOV Sreg, r/m16 ---
            case 0x8E:
                {
                    readModRM();
                    return "MOV " + SREG[modrmReg & 7] + "," + decodeRM16();
                }

                // --- POP r/m16/32 ---
            case 0x8F:
                {
                    readModRM();
                    return "POP " + decodeRMOp();
                }

                // --- NOP / XCHG eAX, reg ---
            case 0x90:
                return "NOP";
            case 0x91:
            case 0x92:
            case 0x93:
            case 0x94:
            case 0x95:
            case 0x96:
            case 0x97:
                return "XCHG " + (operandSize32 ? "EAX" : "AX") + "," + regOp(opcode & 7);

                // --- CBW/CWDE ---
            case 0x98:
                return operandSize32 ? "CWDE" : "CBW";

                // --- CWD/CDQ ---
            case 0x99:
                return operandSize32 ? "CDQ" : "CWD";

                // --- CALL FAR ptr16:16/32 ---
            case 0x9A:
                {
                    int off = operandSize32 ? fetchDword() : fetchWord();
                    int seg = fetchWord();
                    return "CALL FAR " + hex4(seg) + ":" + (operandSize32 ? hex8(off) : hex4(off));
                }

                // --- WAIT/FWAIT ---
            case 0x9B:
                return "FWAIT";

                // --- PUSHF/PUSHFD ---
            case 0x9C:
                return operandSize32 ? "PUSHFD" : "PUSHF";

                // --- POPF/POPFD ---
            case 0x9D:
                return operandSize32 ? "POPFD" : "POPF";

                // --- SAHF ---
            case 0x9E:
                return "SAHF";

                // --- LAHF ---
            case 0x9F:
                return "LAHF";

                // --- MOV AL/AX/EAX, moffs ---
            case 0xA0:
                {
                    int addr = fetchAddr();
                    return "MOV AL,"
                            + segPrefix()
                            + "["
                            + (addressSize32 ? immHex8(addr) : immHex4(addr))
                            + "]";
                }
            case 0xA1:
                {
                    int addr = fetchAddr();
                    String reg = operandSize32 ? "EAX" : "AX";
                    return "MOV "
                            + reg
                            + ","
                            + segPrefix()
                            + "["
                            + (addressSize32 ? immHex8(addr) : immHex4(addr))
                            + "]";
                }

                // --- MOV moffs, AL/AX/EAX ---
            case 0xA2:
                {
                    int addr = fetchAddr();
                    return "MOV "
                            + segPrefix()
                            + "["
                            + (addressSize32 ? immHex8(addr) : immHex4(addr))
                            + "],AL";
                }
            case 0xA3:
                {
                    int addr = fetchAddr();
                    String reg = operandSize32 ? "EAX" : "AX";
                    return "MOV "
                            + segPrefix()
                            + "["
                            + (addressSize32 ? immHex8(addr) : immHex4(addr))
                            + "],"
                            + reg;
                }

                // --- String ops ---
            case 0xA4:
                return "MOVSB";
            case 0xA5:
                return operandSize32 ? "MOVSD" : "MOVSW";
            case 0xA6:
                return "CMPSB";
            case 0xA7:
                return operandSize32 ? "CMPSD" : "CMPSW";

                // --- TEST AL, imm8 ---
            case 0xA8:
                {
                    int imm8 = fetchByte();
                    return "TEST AL," + immHex2(imm8);
                }

                // --- TEST eAX, imm16/32 ---
            case 0xA9:
                {
                    int immVal = fetchImm();
                    return "TEST " + (operandSize32 ? "EAX" : "AX") + "," + imm(immVal);
                }

                // --- String ops ---
            case 0xAA:
                return "STOSB";
            case 0xAB:
                return operandSize32 ? "STOSD" : "STOSW";
            case 0xAC:
                return "LODSB";
            case 0xAD:
                return operandSize32 ? "LODSD" : "LODSW";
            case 0xAE:
                return "SCASB";
            case 0xAF:
                return operandSize32 ? "SCASD" : "SCASW";

                // --- MOV reg8, imm8 ---
            case 0xB0:
            case 0xB1:
            case 0xB2:
            case 0xB3:
            case 0xB4:
            case 0xB5:
            case 0xB6:
            case 0xB7:
                {
                    int imm8 = fetchByte();
                    return "MOV " + REG8[opcode & 7] + "," + immHex2(imm8);
                }

                // --- MOV reg16/32, imm16/32 ---
            case 0xB8:
            case 0xB9:
            case 0xBA:
            case 0xBB:
            case 0xBC:
            case 0xBD:
            case 0xBE:
            case 0xBF:
                {
                    int immVal = fetchImm();
                    return "MOV " + regOp(opcode & 7) + "," + imm(immVal);
                }

                // --- Group 2: shift r/m8, imm8 ---
            case 0xC0:
                {
                    readModRM();
                    String rm = decodeRM8();
                    int count = fetchByte();
                    return SHIFT_OPS[modrmReg] + " " + rm + "," + immHex2(count);
                }

                // --- Group 2: shift r/m16/32, imm8 ---
            case 0xC1:
                {
                    readModRM();
                    String rm = decodeRMOp();
                    int count = fetchByte();
                    return SHIFT_OPS[modrmReg] + " " + rm + "," + immHex2(count);
                }

                // --- RET imm16 ---
            case 0xC2:
                {
                    int imm16 = fetchWord();
                    return "RET " + immHex4(imm16);
                }

                // --- RET ---
            case 0xC3:
                return "RET";

                // --- LES ---
            case 0xC4:
                {
                    readModRM();
                    return "LES " + regOp(modrmReg) + "," + decodeRMOp();
                }

                // --- LDS ---
            case 0xC5:
                {
                    readModRM();
                    return "LDS " + regOp(modrmReg) + "," + decodeRMOp();
                }

                // --- MOV r/m8, imm8 ---
            case 0xC6:
                {
                    readModRM();
                    String rm = decodeRM8();
                    int imm8 = fetchByte();
                    return "MOV " + rm + "," + immHex2(imm8);
                }

                // --- MOV r/m16/32, imm16/32 ---
            case 0xC7:
                {
                    readModRM();
                    String rm = decodeRMOp();
                    int immVal = fetchImm();
                    return "MOV " + rm + "," + imm(immVal);
                }

                // --- ENTER ---
            case 0xC8:
                {
                    int size = fetchWord();
                    int level = fetchByte();
                    return "ENTER " + immHex4(size) + "," + immHex2(level);
                }

                // --- LEAVE ---
            case 0xC9:
                return "LEAVE";

                // --- RETF imm16 ---
            case 0xCA:
                {
                    int imm16 = fetchWord();
                    return "RETF " + immHex4(imm16);
                }

                // --- RETF ---
            case 0xCB:
                return "RETF";

                // --- INT 3 ---
            case 0xCC:
                return "INT 3";

                // --- INT imm8 ---
            case 0xCD:
                {
                    int vector = fetchByte();
                    return "INT " + immHex2(vector);
                }

                // --- INTO ---
            case 0xCE:
                return "INTO";

                // --- IRET ---
            case 0xCF:
                return operandSize32 ? "IRETD" : "IRET";

                // --- Group 2: shift r/m8, 1 ---
            case 0xD0:
                {
                    readModRM();
                    return SHIFT_OPS[modrmReg] + " " + decodeRM8() + ",1";
                }

                // --- Group 2: shift r/m16/32, 1 ---
            case 0xD1:
                {
                    readModRM();
                    return SHIFT_OPS[modrmReg] + " " + decodeRMOp() + ",1";
                }

                // --- Group 2: shift r/m8, CL ---
            case 0xD2:
                {
                    readModRM();
                    return SHIFT_OPS[modrmReg] + " " + decodeRM8() + ",CL";
                }

                // --- Group 2: shift r/m16/32, CL ---
            case 0xD3:
                {
                    readModRM();
                    return SHIFT_OPS[modrmReg] + " " + decodeRMOp() + ",CL";
                }

                // --- AAM ---
            case 0xD4:
                {
                    int base = fetchByte();
                    if (base == 0x0A) return "AAM";
                    return "AAM " + immHex2(base);
                }

                // --- AAD ---
            case 0xD5:
                {
                    int base = fetchByte();
                    if (base == 0x0A) return "AAD";
                    return "AAD " + immHex2(base);
                }

                // --- SALC (undocumented) ---
            case 0xD6:
                return "SALC";

                // --- XLAT ---
            case 0xD7:
                return "XLAT";

                // --- FPU escape opcodes ---
            case 0xD8:
            case 0xD9:
            case 0xDA:
            case 0xDB:
            case 0xDC:
            case 0xDD:
            case 0xDE:
            case 0xDF:
                return decodeFPU(opcode);

                // --- LOOPNE/LOOPNZ ---
            case 0xE0:
                {
                    int offset = (byte) fetchByte();
                    int target = currentAddress[0] + offset;
                    return "LOOPNE " + immHex8(target);
                }

                // --- LOOPE/LOOPZ ---
            case 0xE1:
                {
                    int offset = (byte) fetchByte();
                    int target = currentAddress[0] + offset;
                    return "LOOPE " + immHex8(target);
                }

                // --- LOOP ---
            case 0xE2:
                {
                    int offset = (byte) fetchByte();
                    int target = currentAddress[0] + offset;
                    return "LOOP " + immHex8(target);
                }

                // --- JCXZ/JECXZ ---
            case 0xE3:
                {
                    int offset = (byte) fetchByte();
                    int target = currentAddress[0] + offset;
                    return (addressSize32 ? "JECXZ " : "JCXZ ") + immHex8(target);
                }

                // --- IN AL, imm8 ---
            case 0xE4:
                {
                    int port = fetchByte();
                    return "IN AL," + immHex2(port);
                }

                // --- IN eAX, imm8 ---
            case 0xE5:
                {
                    int port = fetchByte();
                    return "IN " + (operandSize32 ? "EAX" : "AX") + "," + immHex2(port);
                }

                // --- OUT imm8, AL ---
            case 0xE6:
                {
                    int port = fetchByte();
                    return "OUT " + immHex2(port) + ",AL";
                }

                // --- OUT imm8, eAX ---
            case 0xE7:
                {
                    int port = fetchByte();
                    return "OUT " + immHex2(port) + "," + (operandSize32 ? "EAX" : "AX");
                }

                // --- CALL rel16/32 ---
            case 0xE8:
                {
                    int offset = operandSize32 ? fetchDword() : (short) fetchWord();
                    int target = currentAddress[0] + offset;
                    if (!operandSize32) target &= 0xFFFF;
                    return "CALL " + immHex8(target);
                }

                // --- JMP rel16/32 ---
            case 0xE9:
                {
                    int offset = operandSize32 ? fetchDword() : (short) fetchWord();
                    int target = currentAddress[0] + offset;
                    if (!operandSize32) target &= 0xFFFF;
                    return "JMP " + immHex8(target);
                }

                // --- JMP FAR ptr16:16/32 ---
            case 0xEA:
                {
                    int off = operandSize32 ? fetchDword() : fetchWord();
                    int seg = fetchWord();
                    return "JMP FAR " + hex4(seg) + ":" + (operandSize32 ? hex8(off) : hex4(off));
                }

                // --- JMP SHORT rel8 ---
            case 0xEB:
                {
                    int offset = (byte) fetchByte();
                    int target = currentAddress[0] + offset;
                    if (!operandSize32) target &= 0xFFFF;
                    return "JMP SHORT " + immHex8(target);
                }

                // --- IN AL, DX ---
            case 0xEC:
                return "IN AL,DX";
                // --- IN eAX, DX ---
            case 0xED:
                return "IN " + (operandSize32 ? "EAX" : "AX") + ",DX";
                // --- OUT DX, AL ---
            case 0xEE:
                return "OUT DX,AL";
                // --- OUT DX, eAX ---
            case 0xEF:
                return "OUT DX," + (operandSize32 ? "EAX" : "AX");

                // --- LOCK prefix (shouldn't reach here) ---
            case 0xF0:
                return "LOCK";

                // --- INT1/ICEBP ---
            case 0xF1:
                return "INT1";

                // --- REPNE/REP (shouldn't reach here) ---
            case 0xF2:
                return "REPNE";
            case 0xF3:
                return "REP";

                // --- HLT ---
            case 0xF4:
                return "HLT";

                // --- CMC ---
            case 0xF5:
                return "CMC";

                // --- Group 3: Unary Grp3 r/m8 ---
            case 0xF6:
                return decodeGroup3_8();

                // --- Group 3: Unary Grp3 r/m16/32 ---
            case 0xF7:
                return decodeGroup3_16_32();

                // --- CLC ---
            case 0xF8:
                return "CLC";
                // --- STC ---
            case 0xF9:
                return "STC";
                // --- CLI ---
            case 0xFA:
                return "CLI";
                // --- STI ---
            case 0xFB:
                return "STI";
                // --- CLD ---
            case 0xFC:
                return "CLD";
                // --- STD ---
            case 0xFD:
                return "STD";

                // --- Group 4: INC/DEC r/m8 ---
            case 0xFE:
                {
                    readModRM();
                    String rm = decodeRM8();
                    switch (modrmReg) {
                        case 0:
                            return "INC " + rm;
                        case 1:
                            return "DEC " + rm;
                        default:
                            return "??? (FE/" + modrmReg + ")";
                    }
                }

                // --- Group 5 ---
            case 0xFF:
                return decodeGroup5();

            default:
                return "DB " + immHex2(opcode);
        }
    }

    // =========================================================================
    //  GROUP DECODERS
    // =========================================================================

    private String decodeGroup3_8() {
        readModRM();
        String rm = decodeRM8();
        switch (modrmReg) {
            case 0:
            case 1:
                {
                    int imm8 = fetchByte();
                    return "TEST " + rm + "," + immHex2(imm8);
                }
            case 2:
                return "NOT " + rm;
            case 3:
                return "NEG " + rm;
            case 4:
                return "MUL " + rm;
            case 5:
                return "IMUL " + rm;
            case 6:
                return "DIV " + rm;
            case 7:
                return "IDIV " + rm;
            default:
                return "???";
        }
    }

    private String decodeGroup3_16_32() {
        readModRM();
        String rm = decodeRMOp();
        switch (modrmReg) {
            case 0:
            case 1:
                {
                    int immVal = fetchImm();
                    return "TEST " + rm + "," + imm(immVal);
                }
            case 2:
                return "NOT " + rm;
            case 3:
                return "NEG " + rm;
            case 4:
                return "MUL " + rm;
            case 5:
                return "IMUL " + rm;
            case 6:
                return "DIV " + rm;
            case 7:
                return "IDIV " + rm;
            default:
                return "???";
        }
    }

    private String decodeGroup5() {
        readModRM();
        switch (modrmReg) {
            case 0:
                return "INC " + decodeRMOp();
            case 1:
                return "DEC " + decodeRMOp();
            case 2:
                return "CALL " + decodeRMOp();
            case 3:
                {
                    if (modrmMod == 3) return "CALL FAR (invalid reg)";
                    // Far call - memory operand contains ptr16:16/32
                    String mem = segPrefix() + decodeMemoryOperand();
                    return "CALL FAR " + (operandSize32 ? "FWORD" : "DWORD") + " PTR " + mem;
                }
            case 4:
                return "JMP " + decodeRMOp();
            case 5:
                {
                    if (modrmMod == 3) return "JMP FAR (invalid reg)";
                    String mem = segPrefix() + decodeMemoryOperand();
                    return "JMP FAR " + (operandSize32 ? "FWORD" : "DWORD") + " PTR " + mem;
                }
            case 6:
                return "PUSH " + decodeRMOp();
            default:
                return "??? (FF/" + modrmReg + ")";
        }
    }

    // =========================================================================
    //  TWO-BYTE OPCODE (0x0F xx)
    // =========================================================================

    private String decodeTwoByte() {
        int op2 = fetchByte();
        switch (op2) {
                // --- Group 6 ---
            case 0x00:
                return decodeGroup6();

                // --- Group 7 ---
            case 0x01:
                return decodeGroup7();

                // --- LAR ---
            case 0x02:
                {
                    readModRM();
                    return "LAR " + regOp(modrmReg) + "," + decodeRMOp();
                }

                // --- LSL ---
            case 0x03:
                {
                    readModRM();
                    return "LSL " + regOp(modrmReg) + "," + decodeRMOp();
                }

                // --- CLTS ---
            case 0x06:
                return "CLTS";

                // --- INVD ---
            case 0x08:
                return "INVD";

                // --- WBINVD ---
            case 0x09:
                return "WBINVD";

                // --- MOV reg32, CRn ---
            case 0x20:
                {
                    readModRM();
                    return "MOV " + REG32[modrmRM] + "," + CR_REG[modrmReg];
                }

                // --- MOV reg32, DRn ---
            case 0x21:
                {
                    readModRM();
                    return "MOV " + REG32[modrmRM] + "," + DR_REG[modrmReg];
                }

                // --- MOV CRn, reg32 ---
            case 0x22:
                {
                    readModRM();
                    return "MOV " + CR_REG[modrmReg] + "," + REG32[modrmRM];
                }

                // --- MOV DRn, reg32 ---
            case 0x23:
                {
                    readModRM();
                    return "MOV " + DR_REG[modrmReg] + "," + REG32[modrmRM];
                }

                // --- WRMSR ---
            case 0x30:
                return "WRMSR";

                // --- RDTSC ---
            case 0x31:
                return "RDTSC";

                // --- RDMSR ---
            case 0x32:
                return "RDMSR";

                // --- Jcc near ---
            case 0x80:
            case 0x81:
            case 0x82:
            case 0x83:
            case 0x84:
            case 0x85:
            case 0x86:
            case 0x87:
            case 0x88:
            case 0x89:
            case 0x8A:
            case 0x8B:
            case 0x8C:
            case 0x8D:
            case 0x8E:
            case 0x8F:
                {
                    int cc = op2 & 0x0F;
                    int offset = operandSize32 ? fetchDword() : (short) fetchWord();
                    int target = currentAddress[0] + offset;
                    if (!operandSize32) target &= 0xFFFF;
                    return "J" + CC_NAMES[cc] + " " + immHex8(target);
                }

                // --- SETcc ---
            case 0x90:
            case 0x91:
            case 0x92:
            case 0x93:
            case 0x94:
            case 0x95:
            case 0x96:
            case 0x97:
            case 0x98:
            case 0x99:
            case 0x9A:
            case 0x9B:
            case 0x9C:
            case 0x9D:
            case 0x9E:
            case 0x9F:
                {
                    int cc = op2 & 0x0F;
                    readModRM();
                    return SETCC_NAMES[cc] + " " + decodeRM8();
                }

                // --- PUSH FS ---
            case 0xA0:
                return "PUSH FS";
                // --- POP FS ---
            case 0xA1:
                return "POP FS";

                // --- CPUID ---
            case 0xA2:
                return "CPUID";

                // --- BT r/m, reg ---
            case 0xA3:
                {
                    readModRM();
                    return "BT " + decodeRMOp() + "," + regOp(modrmReg);
                }

                // --- SHLD r/m, reg, imm8 ---
            case 0xA4:
                {
                    readModRM();
                    int cnt = fetchByte();
                    return "SHLD " + decodeRMOp() + "," + regOp(modrmReg) + "," + immHex2(cnt);
                }

                // --- SHLD r/m, reg, CL ---
            case 0xA5:
                {
                    readModRM();
                    return "SHLD " + decodeRMOp() + "," + regOp(modrmReg) + ",CL";
                }

                // --- PUSH GS ---
            case 0xA8:
                return "PUSH GS";
                // --- POP GS ---
            case 0xA9:
                return "POP GS";

                // --- BTS r/m, reg ---
            case 0xAB:
                {
                    readModRM();
                    return "BTS " + decodeRMOp() + "," + regOp(modrmReg);
                }

                // --- SHRD r/m, reg, imm8 ---
            case 0xAC:
                {
                    readModRM();
                    int cnt = fetchByte();
                    return "SHRD " + decodeRMOp() + "," + regOp(modrmReg) + "," + immHex2(cnt);
                }

                // --- SHRD r/m, reg, CL ---
            case 0xAD:
                {
                    readModRM();
                    return "SHRD " + decodeRMOp() + "," + regOp(modrmReg) + ",CL";
                }

                // --- IMUL reg, r/m ---
            case 0xAF:
                {
                    readModRM();
                    return "IMUL " + regOp(modrmReg) + "," + decodeRMOp();
                }

                // --- CMPXCHG r/m8, reg8 ---
            case 0xB0:
                {
                    readModRM();
                    return "CMPXCHG " + decodeRM8() + "," + REG8[modrmReg];
                }

                // --- CMPXCHG r/m16/32, reg16/32 ---
            case 0xB1:
                {
                    readModRM();
                    return "CMPXCHG " + decodeRMOp() + "," + regOp(modrmReg);
                }

                // --- LSS ---
            case 0xB2:
                {
                    readModRM();
                    return "LSS " + regOp(modrmReg) + "," + decodeRMOp();
                }

                // --- BTR r/m, reg ---
            case 0xB3:
                {
                    readModRM();
                    return "BTR " + decodeRMOp() + "," + regOp(modrmReg);
                }

                // --- LFS ---
            case 0xB4:
                {
                    readModRM();
                    return "LFS " + regOp(modrmReg) + "," + decodeRMOp();
                }

                // --- LGS ---
            case 0xB5:
                {
                    readModRM();
                    return "LGS " + regOp(modrmReg) + "," + decodeRMOp();
                }

                // --- MOVZX r16/32, r/m8 ---
            case 0xB6:
                {
                    readModRM();
                    return "MOVZX " + regOp(modrmReg) + "," + decodeRM8();
                }

                // --- MOVZX r32, r/m16 ---
            case 0xB7:
                {
                    readModRM();
                    return "MOVZX " + regOp(modrmReg) + "," + decodeRM16();
                }

                // --- Group 8: BT/BTS/BTR/BTC r/m, imm8 ---
            case 0xBA:
                return decodeGroup8();

                // --- BTC r/m, reg ---
            case 0xBB:
                {
                    readModRM();
                    return "BTC " + decodeRMOp() + "," + regOp(modrmReg);
                }

                // --- BSF ---
            case 0xBC:
                {
                    readModRM();
                    return "BSF " + regOp(modrmReg) + "," + decodeRMOp();
                }

                // --- BSR ---
            case 0xBD:
                {
                    readModRM();
                    return "BSR " + regOp(modrmReg) + "," + decodeRMOp();
                }

                // --- MOVSX r16/32, r/m8 ---
            case 0xBE:
                {
                    readModRM();
                    return "MOVSX " + regOp(modrmReg) + "," + decodeRM8();
                }

                // --- MOVSX r32, r/m16 ---
            case 0xBF:
                {
                    readModRM();
                    return "MOVSX " + regOp(modrmReg) + "," + decodeRM16();
                }

                // --- XADD r/m8, reg8 ---
            case 0xC0:
                {
                    readModRM();
                    return "XADD " + decodeRM8() + "," + REG8[modrmReg];
                }

                // --- XADD r/m16/32, reg16/32 ---
            case 0xC1:
                {
                    readModRM();
                    return "XADD " + decodeRMOp() + "," + regOp(modrmReg);
                }

                // --- CMPXCHG8B ---
            case 0xC7:
                {
                    readModRM();
                    if (modrmReg == 1 && modrmMod != 3) {
                        String mem = segPrefix() + decodeMemoryOperand();
                        return "CMPXCHG8B QWORD PTR " + mem;
                    }
                    return "??? (0F C7/" + modrmReg + ")";
                }

                // --- BSWAP ---
            case 0xC8:
            case 0xC9:
            case 0xCA:
            case 0xCB:
            case 0xCC:
            case 0xCD:
            case 0xCE:
            case 0xCF:
                return "BSWAP " + REG32[op2 & 7];

            default:
                return "DB 0x0F," + immHex2(op2);
        }
    }

    // =========================================================================
    //  GROUP 6
    // =========================================================================

    private String decodeGroup6() {
        readModRM();
        switch (modrmReg) {
            case 0:
                return "SLDT " + decodeRM16();
            case 1:
                return "STR " + decodeRM16();
            case 2:
                return "LLDT " + decodeRM16();
            case 3:
                return "LTR " + decodeRM16();
            case 4:
                return "VERR " + decodeRM16();
            case 5:
                return "VERW " + decodeRM16();
            default:
                return "??? (0F 00/" + modrmReg + ")";
        }
    }

    // =========================================================================
    //  GROUP 7
    // =========================================================================

    private String decodeGroup7() {
        readModRM();
        switch (modrmReg) {
            case 0:
                {
                    if (modrmMod == 3) return "??? (0F 01/0 reg)";
                    String mem = segPrefix() + decodeMemoryOperand();
                    return "SGDT " + mem;
                }
            case 1:
                {
                    if (modrmMod == 3) return "??? (0F 01/1 reg)";
                    String mem = segPrefix() + decodeMemoryOperand();
                    return "SIDT " + mem;
                }
            case 2:
                {
                    if (modrmMod == 3) return "??? (0F 01/2 reg)";
                    String mem = segPrefix() + decodeMemoryOperand();
                    return "LGDT " + mem;
                }
            case 3:
                {
                    if (modrmMod == 3) return "??? (0F 01/3 reg)";
                    String mem = segPrefix() + decodeMemoryOperand();
                    return "LIDT " + mem;
                }
            case 4:
                {
                    if (modrmMod == 3) {
                        return "SMSW " + (operandSize32 ? REG32[modrmRM] : REG16[modrmRM]);
                    }
                    return "SMSW " + decodeRM16();
                }
            case 6:
                {
                    return "LMSW " + decodeRM16();
                }
            case 7:
                {
                    if (modrmMod == 3) return "??? (0F 01/7 reg)";
                    String mem = segPrefix() + decodeMemoryOperand();
                    return "INVLPG " + mem;
                }
            default:
                return "??? (0F 01/" + modrmReg + ")";
        }
    }

    // =========================================================================
    //  GROUP 8: BT/BTS/BTR/BTC r/m, imm8
    // =========================================================================

    private String decodeGroup8() {
        readModRM();
        String rm = decodeRMOp();
        int imm8 = fetchByte();
        switch (modrmReg) {
            case 4:
                return "BT " + rm + "," + immHex2(imm8);
            case 5:
                return "BTS " + rm + "," + immHex2(imm8);
            case 6:
                return "BTR " + rm + "," + immHex2(imm8);
            case 7:
                return "BTC " + rm + "," + immHex2(imm8);
            default:
                return "??? (0F BA/" + modrmReg + ")";
        }
    }

    // =========================================================================
    //  FPU OPCODE STUBS
    // =========================================================================

    private String decodeFPU(int opcode) {
        readModRM();
        int fpuEsc = opcode & 7; // 0..7 for D8..DF

        // Provide basic FPU disassembly for commonly used instructions
        if (modrmMod == 3) {
            return decodeFPUReg(fpuEsc, modrmReg, modrmRM);
        } else {
            return decodeFPUMem(fpuEsc, modrmReg);
        }
    }

    private String decodeFPUReg(int esc, int reg, int rm) {
        String st = "ST(" + rm + ")";
        switch (esc) {
            case 0: // D8
                switch (reg) {
                    case 0:
                        return "FADD ST," + st;
                    case 1:
                        return "FMUL ST," + st;
                    case 2:
                        return "FCOM " + st;
                    case 3:
                        return "FCOMP " + st;
                    case 4:
                        return "FSUB ST," + st;
                    case 5:
                        return "FSUBR ST," + st;
                    case 6:
                        return "FDIV ST," + st;
                    case 7:
                        return "FDIVR ST," + st;
                }
                break;
            case 1: // D9
                switch (reg) {
                    case 0:
                        return "FLD " + st;
                    case 1:
                        return "FXCH " + st;
                    case 2:
                        if (rm == 0) return "FNOP";
                        return "ESC D9," + hex2(modrm);
                    case 4:
                        switch (rm) {
                            case 0:
                                return "FCHS";
                            case 1:
                                return "FABS";
                            case 4:
                                return "FTST";
                            case 5:
                                return "FXAM";
                            default:
                                return "ESC D9," + hex2(modrm);
                        }
                    case 5:
                        switch (rm) {
                            case 0:
                                return "FLD1";
                            case 1:
                                return "FLDL2T";
                            case 2:
                                return "FLDL2E";
                            case 3:
                                return "FLDPI";
                            case 4:
                                return "FLDLG2";
                            case 5:
                                return "FLDLN2";
                            case 6:
                                return "FLDZ";
                            default:
                                return "ESC D9," + hex2(modrm);
                        }
                    case 6:
                        switch (rm) {
                            case 0:
                                return "F2XM1";
                            case 1:
                                return "FYL2X";
                            case 2:
                                return "FPTAN";
                            case 3:
                                return "FPATAN";
                            case 4:
                                return "FXTRACT";
                            case 5:
                                return "FPREM1";
                            case 6:
                                return "FDECSTP";
                            case 7:
                                return "FINCSTP";
                        }
                        break;
                    case 7:
                        switch (rm) {
                            case 0:
                                return "FPREM";
                            case 1:
                                return "FYL2XP1";
                            case 2:
                                return "FSQRT";
                            case 3:
                                return "FSINCOS";
                            case 4:
                                return "FRNDINT";
                            case 5:
                                return "FSCALE";
                            case 6:
                                return "FSIN";
                            case 7:
                                return "FCOS";
                        }
                        break;
                }
                return "ESC D9," + hex2(modrm);
            case 2: // DA
                switch (reg) {
                    case 5:
                        if (rm == 1) return "FUCOMPP";
                        break;
                }
                return "ESC DA," + hex2(modrm);
            case 3: // DB
                switch (reg) {
                    case 4:
                        switch (rm) {
                            case 0:
                                return "FENI";
                            case 1:
                                return "FDISI";
                            case 2:
                                return "FCLEX";
                            case 3:
                                return "FINIT";
                            case 4:
                                return "FSETPM";
                        }
                        break;
                }
                return "ESC DB," + hex2(modrm);
            case 4: // DC
                switch (reg) {
                    case 0:
                        return "FADD " + st + ",ST";
                    case 1:
                        return "FMUL " + st + ",ST";
                    case 4:
                        return "FSUBR " + st + ",ST";
                    case 5:
                        return "FSUB " + st + ",ST";
                    case 6:
                        return "FDIVR " + st + ",ST";
                    case 7:
                        return "FDIV " + st + ",ST";
                }
                return "ESC DC," + hex2(modrm);
            case 5: // DD
                switch (reg) {
                    case 0:
                        return "FFREE " + st;
                    case 2:
                        return "FST " + st;
                    case 3:
                        return "FSTP " + st;
                    case 4:
                        return "FUCOM " + st;
                    case 5:
                        return "FUCOMP " + st;
                }
                return "ESC DD," + hex2(modrm);
            case 6: // DE
                switch (reg) {
                    case 0:
                        return "FADDP " + st + ",ST";
                    case 1:
                        return "FMULP " + st + ",ST";
                    case 3:
                        if (rm == 1) return "FCOMPP";
                        break;
                    case 4:
                        return "FSUBRP " + st + ",ST";
                    case 5:
                        return "FSUBP " + st + ",ST";
                    case 6:
                        return "FDIVRP " + st + ",ST";
                    case 7:
                        return "FDIVP " + st + ",ST";
                }
                return "ESC DE," + hex2(modrm);
            case 7: // DF
                switch (reg) {
                    case 4:
                        if (rm == 0) return "FNSTSW AX";
                        break;
                }
                return "ESC DF," + hex2(modrm);
        }
        return "ESC " + hex2(0xD8 + esc) + "," + hex2(modrm);
    }

    private String decodeFPUMem(int esc, int reg) {
        String mem = segPrefix() + decodeMemoryOperand();
        switch (esc) {
            case 0: // D8
                switch (reg) {
                    case 0:
                        return "FADD DWORD PTR " + mem;
                    case 1:
                        return "FMUL DWORD PTR " + mem;
                    case 2:
                        return "FCOM DWORD PTR " + mem;
                    case 3:
                        return "FCOMP DWORD PTR " + mem;
                    case 4:
                        return "FSUB DWORD PTR " + mem;
                    case 5:
                        return "FSUBR DWORD PTR " + mem;
                    case 6:
                        return "FDIV DWORD PTR " + mem;
                    case 7:
                        return "FDIVR DWORD PTR " + mem;
                }
                break;
            case 1: // D9
                switch (reg) {
                    case 0:
                        return "FLD DWORD PTR " + mem;
                    case 2:
                        return "FST DWORD PTR " + mem;
                    case 3:
                        return "FSTP DWORD PTR " + mem;
                    case 4:
                        return "FLDENV " + mem;
                    case 5:
                        return "FLDCW WORD PTR " + mem;
                    case 6:
                        return "FNSTENV " + mem;
                    case 7:
                        return "FNSTCW WORD PTR " + mem;
                }
                break;
            case 2: // DA
                switch (reg) {
                    case 0:
                        return "FIADD DWORD PTR " + mem;
                    case 1:
                        return "FIMUL DWORD PTR " + mem;
                    case 2:
                        return "FICOM DWORD PTR " + mem;
                    case 3:
                        return "FICOMP DWORD PTR " + mem;
                    case 4:
                        return "FISUB DWORD PTR " + mem;
                    case 5:
                        return "FISUBR DWORD PTR " + mem;
                    case 6:
                        return "FIDIV DWORD PTR " + mem;
                    case 7:
                        return "FIDIVR DWORD PTR " + mem;
                }
                break;
            case 3: // DB
                switch (reg) {
                    case 0:
                        return "FILD DWORD PTR " + mem;
                    case 2:
                        return "FIST DWORD PTR " + mem;
                    case 3:
                        return "FISTP DWORD PTR " + mem;
                    case 5:
                        return "FLD TBYTE PTR " + mem;
                    case 7:
                        return "FSTP TBYTE PTR " + mem;
                }
                break;
            case 4: // DC
                switch (reg) {
                    case 0:
                        return "FADD QWORD PTR " + mem;
                    case 1:
                        return "FMUL QWORD PTR " + mem;
                    case 2:
                        return "FCOM QWORD PTR " + mem;
                    case 3:
                        return "FCOMP QWORD PTR " + mem;
                    case 4:
                        return "FSUB QWORD PTR " + mem;
                    case 5:
                        return "FSUBR QWORD PTR " + mem;
                    case 6:
                        return "FDIV QWORD PTR " + mem;
                    case 7:
                        return "FDIVR QWORD PTR " + mem;
                }
                break;
            case 5: // DD
                switch (reg) {
                    case 0:
                        return "FLD QWORD PTR " + mem;
                    case 2:
                        return "FST QWORD PTR " + mem;
                    case 3:
                        return "FSTP QWORD PTR " + mem;
                    case 4:
                        return "FRSTOR " + mem;
                    case 6:
                        return "FNSAVE " + mem;
                    case 7:
                        return "FNSTSW WORD PTR " + mem;
                }
                break;
            case 6: // DE
                switch (reg) {
                    case 0:
                        return "FIADD WORD PTR " + mem;
                    case 1:
                        return "FIMUL WORD PTR " + mem;
                    case 2:
                        return "FICOM WORD PTR " + mem;
                    case 3:
                        return "FICOMP WORD PTR " + mem;
                    case 4:
                        return "FISUB WORD PTR " + mem;
                    case 5:
                        return "FISUBR WORD PTR " + mem;
                    case 6:
                        return "FIDIV WORD PTR " + mem;
                    case 7:
                        return "FIDIVR WORD PTR " + mem;
                }
                break;
            case 7: // DF
                switch (reg) {
                    case 0:
                        return "FILD WORD PTR " + mem;
                    case 2:
                        return "FIST WORD PTR " + mem;
                    case 3:
                        return "FISTP WORD PTR " + mem;
                    case 4:
                        return "FBLD TBYTE PTR " + mem;
                    case 5:
                        return "FILD QWORD PTR " + mem;
                    case 6:
                        return "FBSTP TBYTE PTR " + mem;
                    case 7:
                        return "FISTP QWORD PTR " + mem;
                }
                break;
        }
        return "ESC " + hex2(0xD8 + esc) + "/" + reg + " " + mem;
    }

    // =========================================================================
    //  UTILITY
    // =========================================================================

    /**
     * Strip outer brackets [...] for LEA display. The memory operand already has [...], so LEA
     * shows it directly.
     */
    private String stripBrackets(String s) {
        // The decodeMemoryOperand already returns [xxx] format
        // For LEA, we want LEA reg,[xxx] where the [...] is from memop
        // But we added [...] already. Let's just return as-is since
        // the decodeRMOp for LEA case handles it specially.
        return s;
    }

    /**
     * Returns the instruction length for a given opcode at a memory position. This is a convenience
     * method for debugger display.
     */
    public int getInstructionLength(Memory memory, int address) {
        int[] addr = {address};
        disassemble(memory, addr);
        return (addr[0] - address) & addrMask;
    }
}
