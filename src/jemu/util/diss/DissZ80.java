/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides Diss Z80 support for emulator tools and utilities.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.diss;

import jemu.core.*;
import jemu.core.device.memory.*;

/**
 * Z80 Disassembler - Erweiterte Version Unterstützt alle offiziellen und undokumentierten Z80
 * Opcodes
 *
 * @author Richard Wilson (Original)
 * @author Verbessert
 */
public class DissZ80 extends Disassembler {

    // Option: Undokumentierte Opcodes anzeigen
    protected boolean showUndocumented = true;

    // Standard-Register
    protected static final String[] r = {"B", "C", "D", "E", "H", "L", "(HL)", "A"};
    protected static final String[] rIX = {"B", "C", "D", "E", "IXH", "IXL", "(IX)", "A"};
    protected static final String[] rIY = {"B", "C", "D", "E", "IYH", "IYL", "(IY)", "A"};

    protected static final String[] dd = {"BC", "DE", "HL", "SP"};
    protected static final String[] qq = {"BC", "DE", "HL", "AF"};
    protected static final String[] cc = {"NZ", "Z", "NC", "C", "PO", "PE", "P", "M"};

    // ALU-Operationen
    protected static final String[] alu = {
        "ADD A,", "ADC A,", "SUB ", "SBC A,", "AND ", "XOR ", "OR ", "CP "
    };

    // Rotations/Shift-Operationen
    protected static final String[] rot = {"RLC", "RRC", "RL", "RR", "SLA", "SRA", "SLL", "SRL"};

    // Block-Befehle (ED A0-BB)
    protected static final String[] blk = {
        "LDI",
        "CPI",
        "INI",
        "OUTI", // A0-A3
        null,
        null,
        null,
        null, // A4-A7
        "LDD",
        "CPD",
        "IND",
        "OUTD", // A8-AB
        null,
        null,
        null,
        null, // AC-AF
        "LDIR",
        "CPIR",
        "INIR",
        "OTIR", // B0-B3
        null,
        null,
        null,
        null, // B4-B7
        "LDDR",
        "CPDR",
        "INDR",
        "OTDR" // B8-BB
    };

    @Override
    public String disassemble(Memory memory, int[] address) {
        int startAddr = address[0];
        int opcode = memory.readByte(nextAddress(address), config);

        // DD/FD Prefix-Behandlung
        String indexReg = null;
        if (opcode == 0xDD || opcode == 0xFD) {
            indexReg = (opcode == 0xDD) ? "IX" : "IY";
            opcode = memory.readByte(address[0], config);

            // DD DD, DD FD, FD DD, FD FD ? nur NOP-ähnlich
            if (opcode == 0xDD || opcode == 0xFD) {
                return undoc("NOP*"); // Prefix wird ignoriert
            }

            // DD ED / FD ED ? ED-Befehle (Index-Prefix wird ignoriert)
            if (opcode == 0xED) {
                nextAddress(address);
                return disassembleED(memory, address);
            }

            nextAddress(address);
        }

        return disassembleMain(memory, address, opcode, indexReg);
    }

    /** Hauptdekodierung (ohne Prefix oder mit DD/FD) */
    protected String disassembleMain(Memory memory, int[] address, int opcode, String ix) {
        // Extrahiere Bit-Felder
        int x = (opcode >> 6) & 0x03; // Bits 7-6
        int y = (opcode >> 3) & 0x07; // Bits 5-3
        int z = opcode & 0x07; // Bits 2-0
        int p = y >> 1; // Bits 5-4
        int q = y & 0x01; // Bit 3

        switch (x) {
            case 0:
                return decodeX0(memory, address, opcode, y, z, p, q, ix);
            case 1:
                return decodeX1(memory, address, opcode, y, z, ix);
            case 2:
                return decodeX2(memory, address, y, z, ix);
            case 3:
                return decodeX3(memory, address, opcode, y, z, p, q, ix);
        }

        return "???";
    }

    /** x=0: Verschiedene Befehle */
    protected String decodeX0(
            Memory memory, int[] address, int opcode, int y, int z, int p, int q, String ix) {
        switch (z) {
            case 0: // Relative Jumps und spezielle
                switch (y) {
                    case 0:
                        return "NOP";
                    case 1:
                        return "EX AF,AF'";
                    case 2:
                        return "DJNZ " + e(memory, address);
                    case 3:
                        return "JR " + e(memory, address);
                    default:
                        return "JR " + cc[y - 4] + "," + e(memory, address);
                }

            case 1: // 16-bit LD und ADD
                if (q == 0) {
                    return "LD " + rp(p, ix) + "," + nn(memory, address);
                } else {
                    return "ADD " + hl(ix) + "," + rp(p, ix);
                }

            case 2: // Indirekte Loads
                switch (y) {
                    case 0:
                        return "LD (BC),A";
                    case 1:
                        return "LD A,(BC)";
                    case 2:
                        return "LD (DE),A";
                    case 3:
                        return "LD A,(DE)";
                    case 4:
                        return "LD (" + nn(memory, address) + ")," + hl(ix);
                    case 5:
                        return "LD " + hl(ix) + ",(" + nn(memory, address) + ")";
                    case 6:
                        return "LD (" + nn(memory, address) + "),A";
                    case 7:
                        return "LD A,(" + nn(memory, address) + ")";
                }
                break;

            case 3: // INC/DEC 16-bit
                return (q == 0 ? "INC " : "DEC ") + rp(p, ix);

            case 4: // INC 8-bit
                return "INC " + reg8(memory, address, y, ix, -1);

            case 5: // DEC 8-bit
                return "DEC " + reg8(memory, address, y, ix, -1);

            case 6: // LD r,n
                return "LD " + reg8(memory, address, y, ix, -1) + "," + n(memory, address);

            case 7: // Verschiedene
                switch (y) {
                    case 0:
                        return "RLCA";
                    case 1:
                        return "RRCA";
                    case 2:
                        return "RLA";
                    case 3:
                        return "RRA";
                    case 4:
                        return "DAA";
                    case 5:
                        return "CPL";
                    case 6:
                        return "SCF";
                    case 7:
                        return "CCF";
                }
        }

        return "???";
    }

    /** x=1: LD r,r' (und HALT) */
    protected String decodeX1(Memory memory, int[] address, int opcode, int y, int z, String ix) {
        if (y == 6 && z == 6) {
            return "HALT";
        }

        // Spezialfall: Bei IX/IY nur einer der Operanden indiziert
        if (ix != null) {
            if (y == 6) {
                // LD (IX+d),r - Quelle ist normales Register
                return "LD " + indexedAddr(memory, address, ix) + "," + r[z];
            } else if (z == 6) {
                // LD r,(IX+d) - Ziel ist normales Register
                return "LD " + r[y] + "," + indexedAddr(memory, address, ix);
            } else {
                // LD zwischen H/L und IXH/IXL/IYH/IYL
                return "LD " + reg8undoc(y, ix) + "," + reg8undoc(z, ix);
            }
        }

        return "LD " + r[y] + "," + r[z];
    }

    /** x=2: ALU A,r */
    protected String decodeX2(Memory memory, int[] address, int y, int z, String ix) {
        return alu[y] + reg8(memory, address, z, ix, -1);
    }

    /** x=3: Verschiedene Befehle */
    protected String decodeX3(
            Memory memory, int[] address, int opcode, int y, int z, int p, int q, String ix) {
        switch (z) {
            case 0: // RET cc
                return "RET " + cc[y];

            case 1: // POP, RET, EXX, JP HL
                if (q == 0) {
                    return "POP " + rp2(p, ix);
                } else {
                    switch (p) {
                        case 0:
                            return "RET";
                        case 1:
                            return "EXX";
                        case 2:
                            return "JP (" + hl(ix) + ")";
                        case 3:
                            return "LD SP," + hl(ix);
                    }
                }
                break;

            case 2: // JP cc,nn
                return "JP " + cc[y] + "," + nn(memory, address);

            case 3: // Verschiedene
                switch (y) {
                    case 0:
                        return "JP " + nn(memory, address);
                    case 1:
                        return disassembleCB(memory, address, ix);
                    case 2:
                        return "OUT (" + n(memory, address) + "),A";
                    case 3:
                        return "IN A,(" + n(memory, address) + ")";
                    case 4:
                        return "EX (SP)," + hl(ix);
                    case 5:
                        return "EX DE,HL";
                    case 6:
                        return "DI";
                    case 7:
                        return "EI";
                }
                break;

            case 4: // CALL cc,nn
                return "CALL " + cc[y] + "," + nn(memory, address);

            case 5: // PUSH, CALL, ED
                if (q == 0) {
                    return "PUSH " + rp2(p, ix);
                } else {
                    switch (p) {
                        case 0:
                            return "CALL " + nn(memory, address);
                        case 1:
                            return undoc("NOP*"); // DD prefix (schon behandelt)
                        case 2:
                            return disassembleED(memory, address);
                        case 3:
                            return undoc("NOP*"); // FD prefix (schon behandelt)
                    }
                }
                break;

            case 6: // ALU A,n
                return alu[y] + n(memory, address);

            case 7: // RST
                return "RST " + Util.hex((byte) (y * 8));
        }

        return "???";
    }

    /** CB-Prefix: Bit-Operationen */
    protected String disassembleCB(Memory memory, int[] address, String ix) {
        int displacement = 0;

        // Bei DD CB / FD CB kommt erst der Displacement, dann der Opcode!
        if (ix != null) {
            displacement = (byte) memory.readByte(nextAddress(address), config);
        }

        int opcode = memory.readByte(nextAddress(address), config);
        int x = (opcode >> 6) & 0x03;
        int y = (opcode >> 3) & 0x07;
        int z = opcode & 0x07;

        String operand;
        if (ix != null) {
            operand = formatIndexed(ix, displacement);
        } else {
            operand = r[z];
        }

        String result;
        switch (x) {
            case 0: // Rotation/Shift
                result = rot[y] + " " + operand;
                break;
            case 1: // BIT
                result = "BIT " + y + "," + operand;
                break;
            case 2: // RES
                result = "RES " + y + "," + operand;
                break;
            case 3: // SET
                result = "SET " + y + "," + operand;
                break;
            default:
                return "???";
        }

        // Undokumentierte DD/FD CB Opcodes: Ergebnis wird auch in Register kopiert
        if (ix != null && x != 1 && z != 6) {
            result = undoc(result + " ? " + r[z]);
        }

        return result;
    }

    /** ED-Prefix: Erweiterte Befehle */
    protected String disassembleED(Memory memory, int[] address) {
        int opcode = memory.readByte(nextAddress(address), config);
        int x = (opcode >> 6) & 0x03;
        int y = (opcode >> 3) & 0x07;
        int z = opcode & 0x07;
        int p = y >> 1;
        int q = y & 0x01;

        switch (x) {
            case 0:
            case 3:
                // Ungültige Opcodes - werden als NOP ausgeführt
                return undoc("NOP*");

            case 1:
                return decodeED1(memory, address, y, z, p, q);

            case 2:
                // Block-Befehle
                if (z <= 3 && y >= 4) {
                    int idx = (y - 4) * 4 + z + 16;
                    if (idx >= 0 && idx < blk.length && blk[idx - 16] != null) {
                        return blk[(y - 4) * 4 + z];
                    }
                }
                return undoc("NOP*");
        }

        return "???";
    }

    /** ED x=1: Die meisten ED-Befehle */
    protected String decodeED1(Memory memory, int[] address, int y, int z, int p, int q) {
        switch (z) {
            case 0: // IN r,(C) / IN (C)
                if (y == 6) {
                    return undoc("IN F,(C)"); // Flags werden gesetzt, aber kein Register
                }
                return "IN " + r[y] + ",(C)";

            case 1: // OUT (C),r / OUT (C),0
                if (y == 6) {
                    return undoc("OUT (C),0");
                }
                return "OUT (C)," + r[y];

            case 2: // SBC HL,rp / ADC HL,rp
                return (q == 0 ? "SBC" : "ADC") + " HL," + dd[p];

            case 3: // LD (nn),rp / LD rp,(nn)
                if (q == 0) {
                    return "LD (" + nn(memory, address) + ")," + dd[p];
                } else {
                    return "LD " + dd[p] + ",(" + nn(memory, address) + ")";
                }

            case 4: // NEG (alle Varianten)
                if (y == 0) {
                    return "NEG";
                }
                return undoc("NEG*");

            case 5: // RETN / RETI
                if (y == 1) {
                    return "RETI";
                }
                return (y == 0) ? "RETN" : undoc("RETN*");

            case 6: // IM
                switch (y) {
                    case 0:
                    case 4:
                        return "IM 0";
                    case 1:
                    case 5:
                        return undoc("IM 0*"); // Undokumentiert, wie IM 0
                    case 2:
                    case 6:
                        return "IM 1";
                    case 3:
                    case 7:
                        return "IM 2";
                }
                break;

            case 7: // Verschiedene
                switch (y) {
                    case 0:
                        return "LD I,A";
                    case 1:
                        return "LD R,A";
                    case 2:
                        return "LD A,I";
                    case 3:
                        return "LD A,R";
                    case 4:
                        return "RRD";
                    case 5:
                        return "RLD";
                    case 6:
                        return undoc("NOP*");
                    case 7:
                        return undoc("NOP*");
                }
        }

        return "???";
    }

    // ==================== Hilfsmethoden ====================

    /** Register 8-bit mit Index-Unterstützung */
    protected String reg8(Memory memory, int[] address, int index, String ix, int preloadedOffset) {
        index &= 0x07;

        if (ix == null) {
            return r[index];
        }

        // Undokumentierte IXH, IXL, IYH, IYL
        if (index == 4 || index == 5) {
            return reg8undoc(index, ix);
        }

        // (IX+d) oder (IY+d)
        if (index == 6) {
            if (preloadedOffset != -1) {
                return formatIndexed(ix, preloadedOffset);
            }
            return indexedAddr(memory, address, ix);
        }

        return r[index];
    }

    /** Undokumentierte Halb-Register (IXH, IXL, IYH, IYL) */
    protected String reg8undoc(int index, String ix) {
        index &= 0x07;
        if (index == 4) {
            return undoc(ix + "H");
        } else if (index == 5) {
            return undoc(ix + "L");
        }
        return r[index];
    }

    /** Register-Paar (BC, DE, HL/IX/IY, SP) */
    protected String rp(int index, String ix) {
        index &= 0x03;
        if (index == 2 && ix != null) {
            return ix;
        }
        return dd[index];
    }

    /** Register-Paar 2 (BC, DE, HL/IX/IY, AF) für PUSH/POP */
    protected String rp2(int index, String ix) {
        index &= 0x03;
        if (index == 2 && ix != null) {
            return ix;
        }
        return qq[index];
    }

    /** HL oder Index-Register */
    protected String hl(String ix) {
        return ix != null ? ix : "HL";
    }

    /** Indizierte Adresse lesen und formatieren */
    protected String indexedAddr(Memory memory, int[] address, String ix) {
        int offset = (byte) memory.readByte(nextAddress(address), config);
        return formatIndexed(ix, offset);
    }

    /** Formatiere indizierte Adresse */
    protected String formatIndexed(String ix, int offset) {
        if (offset >= 0) {
            return "(" + ix + "+#" + Util.hex((byte) offset) + ")";
        } else {
            return "(" + ix + "-#" + Util.hex((byte) -offset) + ")";
        }
    }

    /** 16-bit Immediate */
    protected String nn(Memory memory, int[] address) {
        int lsb = memory.readByte(nextAddress(address), config);
        int msb = memory.readByte(nextAddress(address), config);
        return "#" + Util.hex((short) (lsb | (msb << 8)));
    }

    /** 8-bit Immediate */
    protected String n(Memory memory, int[] address) {
        return "#" + Util.hex((byte) memory.readByte(nextAddress(address), config));
    }

    /** Relative Adresse (für JR, DJNZ) */
    protected String e(Memory memory, int[] address) {
        int current = address[0];
        int offset = (byte) memory.readByte(nextAddress(address), config);
        int target = (current + 1 + offset) & 0xFFFF;
        return "#" + Util.hex((short) target);
    }

    /** Markiere undokumentierte Opcodes */
    protected String undoc(String mnemonic) {
        if (showUndocumented) {
            return "*" + mnemonic;
        }
        return "???";
    }

    // Getter/Setter
    public boolean isShowUndocumented() {
        return showUndocumented;
    }

    public void setShowUndocumented(boolean show) {
        this.showUndocumented = show;
    }
}
