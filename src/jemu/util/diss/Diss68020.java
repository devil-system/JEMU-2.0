/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Disassembler for the Motorola 68020 CPU.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.diss;

import jemu.core.device.memory.Memory;
import jemu.core.Util;

/**
 * Disassembler for the Motorola 68020 CPU.
 *
 * <p>This builds on {@link Diss68000} (which correctly decodes every 68000 instruction and
 * addressing mode) and extends it for the 68020: - full 32-bit address space - MOVEC, EXT.B, RTD,
 * 32-bit MULS/DIVS .L, Bcc.L/BRA.L/BSR.L - CAS / CAS2, CHK2 / CMP2, MOVES, TRAPcc - the 68020
 * bit-field family BFxxx, and PACK / UNPK
 *
 * <p>Each pretty-printer is kept in step with its MC68020 core implementation.
 *
 * @author JEMU
 */
public class Diss68020 extends Diss68000 {

    public Diss68020() {
        super();
        addrMask = 0xFFFFFFFF; // full 32-bit address space
    }

    // Control register names for MOVEC (values match jemu.core.cpu.MC68020).
    private static final String[] CR_NAME = new String[0x805];

    static {
        CR_NAME[0x000] = "SFC";
        CR_NAME[0x001] = "DFC";
        CR_NAME[0x002] = "CACR";
        CR_NAME[0x800] = "USP";
        CR_NAME[0x801] = "VBR";
        CR_NAME[0x802] = "CAAR";
        CR_NAME[0x803] = "MSP";
        CR_NAME[0x804] = "ISP";
    }

    private static final String[] BCC = {
        "T", "F", "HI", "LS", "CC", "CS", "NE", "EQ",
        "VC", "VS", "PL", "MI", "GE", "LT", "GT", "LE"
    };

    @Override
    public String disassemble(Memory memory, int[] address) {
        int op = peekWord(memory, address[0] & addrMask);

        // EXT.B Dn (68020): sign-extend low byte to long.
        if ((op & 0xFFF8) == 0x49C0) {
            readWord(memory, address);
            return pad("EXT.B") + " D" + (op & 7);
        }

        // RTD #<disp> (68010+): return and deallocate.
        if (op == 0x4E74) {
            readWord(memory, address);
            int disp = readWord(memory, address);
            return pad("RTD") + " #" + disp;
        }

        // MOVEC (68010+).  0x4E7A = control -> general,
        //                   0x4E7B = general -> control.
        if (op == 0x4E7A || op == 0x4E7B) {
            readWord(memory, address);
            int w2 = readWord(memory, address);
            boolean da = (w2 & 0x8000) != 0;
            int reg = (w2 >> 12) & 7;
            int creg = w2 & 0x0FFF;
            String rn = (da ? "A" : "D") + reg;
            String cn =
                    (creg < CR_NAME.length && CR_NAME[creg] != null)
                            ? CR_NAME[creg]
                            : ("$" + Integer.toHexString(creg));
            if (op == 0x4E7B) {
                return pad("MOVEC") + " " + rn + "," + cn;
            } else {
                return pad("MOVEC") + " " + cn + "," + rn;
            }
        }

        // 32-bit multiply / divide (68020): MULS.L/MULU.L at $4C00,
        // DIVS.L/DIVU.L at $4C40.  Byte layout: opcode, then the Dh:Dl /
        // signed extension word, then any source-<ea> extension words.
        if ((op & 0xFFC0) == 0x4C00 || (op & 0xFFC0) == 0x4C40) {
            boolean isMul = (op & 0xFFC0) == 0x4C00;
            readWord(memory, address); // opcode word
            int w2 = readWord(memory, address); // Dh:Dl / signed word
            char sg = (w2 & 0x0800) != 0 ? 'S' : 'U';
            boolean is64 = (w2 & 0x0400) != 0;
            int dl = (w2 >> 12) & 7;
            int dh = w2 & 7;
            int eaMode = (op >> 3) & 7, eaReg = op & 7;
            int pcBase = address[0] & addrMask;
            String ea = formatEA(memory, address, eaMode, eaReg, SIZE_LONG, pcBase);
            String dst;
            if (isMul) dst = is64 ? ("D" + dl + ":D" + dh) : ("D" + dl);
            else dst = (is64 || dl != dh) ? ("D" + dl + ":D" + dh) : ("D" + dl);
            return pad((isMul ? "MUL" : "DIV") + sg + ".L") + " " + ea + "," + dst;
        }

        // A $ff displacement byte selects the 68020 long branch form.
        if ((op & 0xF0FF) == 0x60FF) {
            int base = address[0];
            int opcode = readWord(memory, address);
            int disp = readLong(memory, address);
            int cond = (opcode >>> 8) & 15;
            String name = cond == 0 ? "BRA.L" : cond == 1 ? "BSR.L" : "B" + BCC[cond] + ".L";
            return pad(name) + " " + hex32(((long) base + 2 + disp) & 0xffffffffL);
        }

        // ---- CAS (compare & swap) ---------------------------------------
        // byte/word/long first words $0AC0/$0CC0/$0EC0; extension = Dc,Du.
        String sizeName;
        int size = SIZE_WORD;
        if ((op & 0xFFC0) == 0x0AC0) {
            sizeName = ".b";
            size = SIZE_BYTE;
        } else if ((op & 0xFFC0) == 0x0CC0) {
            sizeName = ".w";
            size = SIZE_WORD;
        } else if ((op & 0xFFC0) == 0x0EC0) {
            sizeName = ".l";
            size = SIZE_LONG;
        } else sizeName = null;
        if (sizeName != null) {
            readWord(memory, address); // opcode word
            int ext = readWord(memory, address); // Dc:Du extension
            int dc = ext & 7;
            int du = (ext >> 6) & 7;
            String ea = formatEA(memory, address, op, size);
            return pad("CAS" + sizeName) + " D" + dc + ", D" + du + ", " + ea;
        }

        // ---- CHK2 / CMP2 ------------------------------------------------
        if ((op & 0xFFC0) == 0x00C0) {
            sizeName = ".b";
            size = SIZE_BYTE;
        } else if ((op & 0xFFC0) == 0x02C0) {
            sizeName = ".w";
            size = SIZE_WORD;
        } else if ((op & 0xFFC0) == 0x04C0) {
            sizeName = ".l";
            size = SIZE_LONG;
        } else sizeName = null;
        if (sizeName != null) {
            readWord(memory, address);
            int ext = readWord(memory, address);
            boolean chk2 = (ext & 0x0800) != 0; // bit11
            boolean aReg = (ext & 0x8000) != 0; // bit15
            int reg = (ext >> 12) & 7;
            String ea = formatEA(memory, address, op, size);
            return pad((chk2 ? "CHK2" : "CMP2") + sizeName)
                    + " "
                    + ea
                    + ", "
                    + (aReg ? "A" : "D")
                    + reg;
        }

        // ---- MOVES (supervisor, register <-> memory) --------------------
        if ((op & 0xFFC0) == 0x0E00) {
            sizeName = ".b";
            size = SIZE_BYTE;
        } else if ((op & 0xFFC0) == 0x0E40) {
            sizeName = ".w";
            size = SIZE_WORD;
        } else if ((op & 0xFFC0) == 0x0E80) {
            sizeName = ".l";
            size = SIZE_LONG;
        } else sizeName = null;
        if (sizeName != null) {
            readWord(memory, address);
            int ext = readWord(memory, address);
            boolean toMem = (ext & 0x0800) != 0; // bit11
            boolean aReg = (ext & 0x8000) != 0; // bit15
            int reg = (ext >> 12) & 7;
            String ea = formatEA(memory, address, op, size);
            String rn = (aReg ? "A" : "D") + reg;
            if (toMem) {
                return pad("MOVES" + sizeName) + " " + rn + ", " + ea;
            } else {
                return pad("MOVES" + sizeName) + " " + ea + ", " + rn;
            }
        }

        // ---- CAS2 (double compare & swap) -------------------------------
        boolean cas2w = (op == 0x0CFC);
        boolean cas2l = (op == 0x0EFC);
        if (cas2w || cas2l) {
            readWord(memory, address);
            int extHi = readWord(memory, address);
            int extLo = readWord(memory, address);
            long ext = (((long) extHi) << 16) | (extLo & 0xFFFFL);
            int dc1 = (int) (ext >> 16) & 7;
            int dc2 = (int) ext & 7;
            int du1 = (int) (ext >> 22) & 7;
            int du2 = (int) (ext >> 6) & 7;
            char da1 = ((ext & 0x80000000L) != 0) ? 'A' : 'D';
            int rn1 = (int) (ext >> 28) & 7;
            char da2 = ((ext & 0x8000L) != 0) ? 'A' : 'D';
            int rn2 = (int) (ext >> 12) & 7;
            return pad("CAS2." + (cas2w ? 'w' : 'l'))
                    + " D"
                    + dc1
                    + ":D"
                    + dc2
                    + ", D"
                    + du1
                    + ":D"
                    + du2
                    + ", ("
                    + da1
                    + rn1
                    + "):("
                    + da2
                    + rn2
                    + ")";
        }

        // ---- TRAPcc (68020) ---------------------------------------------
        if ((op & 0xF0FF) == 0x50FA || (op & 0xF0FF) == 0x50FB || (op & 0xF0FF) == 0x50FC) {
            readWord(memory, address);
            int cond = (op >> 8) & 0xF;
            String mn = "TRAP" + BCC[cond];
            if ((op & 0xF0FF) == 0x50FB) { // 32-bit operand
                int imm = readLong(memory, address);
                return pad(mn) + " #$" + String.format("%08X", imm);
            } else if ((op & 0xF0FF) == 0x50FA) { // 16-bit operand
                int imm = readWord(memory, address);
                return pad(mn) + " #$" + String.format("%04X", imm);
            } else { // no operand
                return pad(mn);
            }
        }

        // ---- PACK / UNPK ------------------------------------------------
        if ((op & 0xF1F8) == 0x8140
                || (op & 0xF1F8) == 0x8148
                || (op & 0xF1F8) == 0x8180
                || (op & 0xF1F8) == 0x8188) {
            readWord(memory, address);
            boolean unpack = (op & 0x0180) == 0x0180;
            boolean mm = (op & 0x0008) != 0;
            int src = op & 7; // Dy / Ay
            int dst = (op >> 9) & 7; // Dx / Ax
            int adj = readWord(memory, address);
            String name = (unpack ? "UNPK" : "PACK") + (mm ? "" : "");
            String lhs, rhs;
            if (mm) {
                lhs = "-(A" + src + ")";
                rhs = "-(A" + dst + ")";
            } else {
                lhs = "D" + src;
                rhs = "D" + dst;
            }
            return pad(name) + " " + lhs + ", " + rhs + ", #$" + String.format("%04X", adj);
        }

        // ---- Bit-field instructions (68020) -----------------------------
        if ((op & 0xF8C0) == 0xE8C0) {
            return decodeBF(memory, address, op);
        }

        // Everything else is decoded by the inherited 68000 decoder.
        return super.disassemble(memory, address);
    }

    // Bit-field decode: EA is the standard 6-bit field in bits 5-0 of the
    // first word; the second word holds offset/width and (where present) the
    // result register in bits 12-14.
    private String decodeBF(Memory memory, int[] address, int op) {
        int kind = (op >> 8) & 7;
        final String[] BFNAME = {
            "BFTST", "BFEXTU", "BFCHG", "BFEXTS",
            "BFCLR", "BFFFO", "BFSET", "BFINS"
        };
        String mn = BFNAME[kind];
        readWord(memory, address); // opcode word
        int w2 = readWord(memory, address); // offset/width word
        int resReg = (w2 >> 12) & 7;
        boolean dynOff = (w2 & 0x0800) != 0;
        boolean dynWid = (w2 & 0x0020) != 0;
        String offS = dynOff ? ("D" + ((w2 >> 6) & 7)) : ("" + ((w2 >> 6) & 31));
        String widS = dynWid ? ("D" + (w2 & 7)) : ("" + (w2 & 31));
        // Register-form EA is mode 0 (Dn); anything else is a memory EA whose
        // displacement/index words follow the offset/width word.
        int mode = (op >> 3) & 7, reg = op & 7;
        String ea;
        if (mode == 0) {
            ea = "D" + reg;
        } else {
            int pcBase = address[0] & addrMask;
            ea = formatEA(memory, address, mode, reg, SIZE_BYTE, pcBase);
        }
        String fld = " {" + offS + ":" + widS + "}";
        if (kind == 7) { // BFINS Dn,<ea>{o:w}
            return pad("BFINS") + " D" + resReg + ", " + ea + fld;
        } else if (kind == 1 || kind == 3 || kind == 5) {
            return pad(mn) + " " + ea + fld + ", D" + resReg;
        } else { // BFTST/BFCHG/BFCLR/BFSET
            return pad(mn) + " " + ea + fld;
        }
    }

    private String hex32(long v) {
        return "$" + String.format("%08X", v & 0xFFFFFFFFL);
    }
}
