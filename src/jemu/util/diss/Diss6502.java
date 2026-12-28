/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides Diss6502 support for emulator tools and utilities.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.diss;

import jemu.core.device.memory.*;
import jemu.core.*;

/**
 * 6502 Disassembler - Erweiterte Version Unterstützt alle offiziellen 6502 Opcodes und optionale
 * illegale Opcodes
 *
 * <p>Jeder Pfad durch disassemble() MUSS address[0] mindestens um 1 weiterschalten (das passiert
 * bereits durch den initialen nextAddress() Aufruf für den Opcode). Bei Instruktionen mit Operanden
 * müssen zusätzliche Bytes konsumiert werden.
 *
 * @author Richard Wilson (Original)
 * @author Verbessert und Freeze-Bugs behoben
 */
public class Diss6502 extends Disassembler {

    protected boolean showIllegalOpcodes = true;

    protected static final String[] cc01 = {
        "ORA ", "AND ", "EOR ", "ADC ", "STA ", "LDA ", "CMP ", "SBC "
    };

    protected static final String[] cc10 = {
        "ASL ", "ROL ", "LSR ", "ROR ", "STX ", "LDX ", "DEC ", "INC "
    };

    protected static final String[] cc00b2 = {
        "PHP", "PLP", "PHA", "PLA", "DEY", "TAY", "INY", "INX"
    };

    protected static final String[] cc00b6 = {
        "CLC", "SEC", "CLI", "SEI", "TYA", "CLV", "CLD", "SED"
    };

    protected static final String[] cc10b2 = {
        "ASL A", "ROL A", "LSR A", "ROR A", "TXA", "TAX", "DEX", "NOP"
    };

    protected static final String[] branch = {
        "BPL ", "BMI ", "BVC ", "BVS ", "BCC ", "BCS ", "BNE ", "BEQ "
    };

    protected static final String[] cc11 = {
        "SLO ", "RLA ", "SRE ", "RRA ", "SAX ", "LAX ", "DCP ", "ISC "
    };

    /**
     * Anzahl der Operanden-Bytes pro Adressierungsmodus (bbb) für cc=01 und cc=11. bbb: 0=(ZP,X),
     * 1=ZP, 2=IMM, 3=ABS, 4=(ZP),Y, 5=ZP,X, 6=ABS,Y, 7=ABS,X
     */
    private static final int[] OPERAND_SIZE_CC01 = {1, 1, 1, 2, 1, 1, 2, 2};

    /**
     * Anzahl der Operanden-Bytes pro Adressierungsmodus (bbb) für cc=10. bbb: 0=IMM, 1=ZP, 2=ACC,
     * 3=ABS, 4=???, 5=ZP,X, 6=IMP, 7=ABS,X
     */
    private static final int[] OPERAND_SIZE_CC10 = {1, 1, 0, 2, 0, 1, 0, 2};

    /**
     * Opcode-Tabelle: Für jeden der 256 Opcodes die Instruktionslänge (1-3). Dies dient als
     * absolutes Sicherheitsnetz.
     */
    private static final int[] INSTRUCTION_LENGTH = buildInstructionLengthTable();

    private static int[] buildInstructionLengthTable() {
        int[] len = new int[256];
        for (int opcode = 0; opcode < 256; opcode++) {
            int cc = opcode & 0x03;
            int bbb = (opcode >> 2) & 0x07;

            switch (cc) {
                case 0:
                    switch (bbb) {
                        case 0: // Immediate oder implizit
                            switch (opcode) {
                                case 0x00:
                                    len[opcode] = 1;
                                    break; // BRK (technisch 2, aber...)
                                case 0x20:
                                    len[opcode] = 3;
                                    break; // JSR
                                case 0x40:
                                    len[opcode] = 1;
                                    break; // RTI
                                case 0x60:
                                    len[opcode] = 1;
                                    break; // RTS
                                default:
                                    len[opcode] = 2;
                                    break; // Immediates
                            }
                            break;
                        case 1:
                            len[opcode] = 2;
                            break; // Zero Page
                        case 2:
                            len[opcode] = 1;
                            break; // Implizit
                        case 3:
                            len[opcode] = 3;
                            break; // Absolut
                        case 4:
                            len[opcode] = 2;
                            break; // Relative (Branches)
                        case 5:
                            len[opcode] = 2;
                            break; // Zero Page,X
                        case 6:
                            len[opcode] = 1;
                            break; // Implizit
                        case 7:
                            len[opcode] = 3;
                            break; // Absolut,X
                    }
                    break;
                case 1:
                    len[opcode] = 1 + OPERAND_SIZE_CC01[bbb];
                    break;
                case 2:
                    len[opcode] = 1 + OPERAND_SIZE_CC10[bbb];
                    break;
                case 3:
                    len[opcode] = 1 + OPERAND_SIZE_CC01[bbb]; // Gleiche Adressierungsmodi wie cc=01
                    break;
            }

            // Sicherheit: mindestens 1
            if (len[opcode] < 1) len[opcode] = 1;
        }
        return len;
    }

    @Override
    public String disassemble(Memory memory, int[] address) {
        int startAddr = address[0];
        int opcode = memory.readByte(nextAddress(address), config);
        int aaa = (opcode >> 5) & 0x07;
        int bbb = (opcode >> 2) & 0x07;
        int cc = opcode & 0x03;

        // Erwartete Endadresse basierend auf Instruktionslänge
        int expectedEnd = (startAddr + INSTRUCTION_LENGTH[opcode]) & addrMask;

        String result;

        switch (cc) {
            case 0:
                result = disassembleCC00(memory, address, opcode, aaa, bbb);
                break;
            case 1:
                result = disassembleCC01(memory, address, aaa, bbb);
                break;
            case 2:
                result = disassembleCC10(memory, address, opcode, aaa, bbb);
                break;
            case 3:
                result = disassembleCC11(memory, address, opcode, aaa, bbb);
                break;
            default:
                result = "???";
        }

        // SICHERHEITSNETZ: Falls die Adresse nicht korrekt weitergeschaltet wurde,
        // erzwinge die korrekte Position. Dies verhindert JEDE Endlosschleife.
        if (address[0] != expectedEnd) {
            address[0] = expectedEnd;
        }

        return result;
    }

    /** cc=00 Gruppe */
    protected String disassembleCC00(Memory memory, int[] address, int opcode, int aaa, int bbb) {
        switch (bbb) {
            case 0:
                switch (aaa) {
                    case 0:
                        return "BRK";
                    case 1:
                        return "JSR " + nn(memory, address);
                    case 2:
                        return "RTI";
                    case 3:
                        return "RTS";
                    case 4:
                        return illegal("NOP #" + n(memory, address));
                    case 5:
                        return "LDY #" + n(memory, address);
                    case 6:
                        return "CPY #" + n(memory, address);
                    case 7:
                        return "CPX #" + n(memory, address);
                }
                break;

            case 1:
                switch (aaa) {
                    case 0:
                        return illegal("NOP " + n(memory, address));
                    case 1:
                        return "BIT " + n(memory, address);
                    case 2:
                        return illegal("NOP " + n(memory, address));
                    case 3:
                        return illegal("NOP " + n(memory, address));
                    case 4:
                        return "STY " + n(memory, address);
                    case 5:
                        return "LDY " + n(memory, address);
                    case 6:
                        return "CPY " + n(memory, address);
                    case 7:
                        return "CPX " + n(memory, address);
                }
                break;

            case 2:
                return cc00b2[aaa];

            case 3:
                switch (aaa) {
                    case 0:
                        return illegal("NOP " + nn(memory, address));
                    case 1:
                        return "BIT " + nn(memory, address);
                    case 2:
                        return "JMP " + nn(memory, address);
                    case 3:
                        return "JMP (" + nn(memory, address) + ")";
                    case 4:
                        return "STY " + nn(memory, address);
                    case 5:
                        return "LDY " + nn(memory, address);
                    case 6:
                        return "CPY " + nn(memory, address);
                    case 7:
                        return "CPX " + nn(memory, address);
                }
                break;

            case 4:
                return branch[aaa] + relativeAddress(memory, address);

            case 5:
                switch (aaa) {
                    case 4:
                        return "STY " + n(memory, address) + ",X";
                    case 5:
                        return "LDY " + n(memory, address) + ",X";
                    default:
                        return illegal("NOP " + n(memory, address) + ",X");
                }

            case 6:
                return cc00b6[aaa];

            case 7:
                if (aaa == 5) {
                    return "LDY " + nn(memory, address) + ",X";
                }
                return illegal("NOP " + nn(memory, address) + ",X");
        }

        return "???";
    }

    /** cc=01 Gruppe: ORA, AND, EOR, ADC, STA, LDA, CMP, SBC */
    protected String disassembleCC01(Memory memory, int[] address, int aaa, int bbb) {
        String mnemonic = cc01[aaa];

        switch (bbb) {
            case 0:
                return mnemonic + "(" + n(memory, address) + ",X)";
            case 1:
                return mnemonic + n(memory, address);
            case 2:
                if (aaa == 4) {
                    return illegal("NOP #" + n(memory, address));
                }
                return mnemonic + "#" + n(memory, address);
            case 3:
                return mnemonic + nn(memory, address);
            case 4:
                return mnemonic + "(" + n(memory, address) + "),Y";
            case 5:
                return mnemonic + n(memory, address) + ",X";
            case 6:
                return mnemonic + nn(memory, address) + ",Y";
            case 7:
                return mnemonic + nn(memory, address) + ",X";
        }

        return "???";
    }

    /** cc=10 Gruppe: ASL, ROL, LSR, ROR, STX, LDX, DEC, INC */
    protected String disassembleCC10(Memory memory, int[] address, int opcode, int aaa, int bbb) {
        switch (bbb) {
            case 0:
                if (aaa == 5) {
                    return "LDX #" + n(memory, address);
                }
                return illegal("NOP #" + n(memory, address));

            case 1:
                return cc10[aaa] + n(memory, address);

            case 2:
                return cc10b2[aaa];

            case 3:
                return cc10[aaa] + nn(memory, address);

            case 4:
                // Implizit - kein Operand
                return illegal("NOP");

            case 5:
                if (aaa == 4 || aaa == 5) {
                    return cc10[aaa] + n(memory, address) + ",Y";
                }
                return cc10[aaa] + n(memory, address) + ",X";

            case 6:
                switch (aaa) {
                    case 4:
                        return "TXS";
                    case 5:
                        return "TSX";
                    default:
                        return illegal("NOP");
                }

            case 7:
                if (aaa == 4) {
                    return illegal("SHX " + nn(memory, address) + ",Y");
                }
                if (aaa == 5) {
                    return "LDX " + nn(memory, address) + ",Y";
                }
                return cc10[aaa] + nn(memory, address) + ",X";
        }

        return "???";
    }

    /** cc=11 Gruppe: Illegale Opcodes */
    protected String disassembleCC11(Memory memory, int[] address, int opcode, int aaa, int bbb) {
        String mnemonic = cc11[aaa];

        switch (bbb) {
            case 0:
                return illegal(mnemonic + "(" + n(memory, address) + ",X)");

            case 1:
                return illegal(mnemonic + n(memory, address));

            case 2:
                switch (aaa) {
                    case 0:
                        return illegal("ANC #" + n(memory, address));
                    case 1:
                        return illegal("ANC #" + n(memory, address));
                    case 2:
                        return illegal("ALR #" + n(memory, address));
                    case 3:
                        return illegal("ARR #" + n(memory, address));
                    case 4:
                        return illegal("XAA #" + n(memory, address));
                    case 5:
                        return illegal("LAX #" + n(memory, address));
                    case 6:
                        return illegal("SBX #" + n(memory, address));
                    case 7:
                        return illegal("SBC #" + n(memory, address));
                }
                // Kann nicht erreicht werden, aber Sicherheit:
                return illegal("??? #" + n(memory, address));

            case 3:
                return illegal(mnemonic + nn(memory, address));

            case 4:
                if (aaa == 4) {
                    return illegal("SHA (" + n(memory, address) + "),Y");
                }
                return illegal(mnemonic + "(" + n(memory, address) + "),Y");

            case 5:
                if (aaa == 4 || aaa == 5) {
                    return illegal(mnemonic + n(memory, address) + ",Y");
                }
                return illegal(mnemonic + n(memory, address) + ",X");

            case 6:
                switch (aaa) {
                    case 4:
                        return illegal("SHA " + nn(memory, address) + ",Y");
                    case 5:
                        return illegal("LAS " + nn(memory, address) + ",Y");
                    default:
                        return illegal(mnemonic + nn(memory, address) + ",Y");
                }

            case 7:
                if (aaa == 4) {
                    return illegal("SHY " + nn(memory, address) + ",X");
                }
                if (aaa == 5) {
                    return illegal("LAX " + nn(memory, address) + ",Y");
                }
                return illegal(mnemonic + nn(memory, address) + ",X");
        }

        // Sicherheitsnetz - sollte nie erreicht werden
        return "???";
    }

    /**
     * Formatiert einen illegalen Opcode. WICHTIG: Diese Methode wird NACH dem Konsumieren der
     * Operanden aufgerufen, daher darf sie die Adresse NICHT mehr verändern.
     */
    protected String illegal(String text) {
        if (showIllegalOpcodes) {
            return "*" + text;
        }
        return "???";
    }

    protected String n(Memory memory, int[] address) {
        return "&" + Util.hex((byte) memory.readByte(nextAddress(address), config));
    }

    protected String nn(Memory memory, int[] address) {
        int lsb = memory.readByte(nextAddress(address), config);
        int msb = memory.readByte(nextAddress(address), config);
        return "&" + Util.hex((short) (lsb | (msb << 8)));
    }

    protected String relativeAddress(Memory memory, int[] address) {
        int offset = (byte) memory.readByte(nextAddress(address), config);
        int target = address[0] + offset;
        return "&" + Util.hex((short) target);
    }

    public boolean isShowIllegalOpcodes() {
        return showIllegalOpcodes;
    }

    public void setShowIllegalOpcodes(boolean show) {
        this.showIllegalOpcodes = show;
    }
}
