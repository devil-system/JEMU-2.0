package jemu.util.diss;

import jemu.core.*;
import jemu.core.device.memory.*;

/**
 * Disassembler for the WDC 65C816 CPU.
 * 
 * @author Markus
 */
public class Diss65816 extends Disassembler {

    // Addressing modes
    protected static final int IMP = 0;
    protected static final int ACC = 1;
    protected static final int IMM = 2;
    protected static final int REL = 3;
    protected static final int RLL = 4;
    protected static final int DIR = 5;
    protected static final int DIX = 6;
    protected static final int DIY = 7;
    protected static final int IND = 8;
    protected static final int IDX = 9;
    protected static final int IDY = 10;
    protected static final int IDL = 11;
    protected static final int ILY = 12;
    protected static final int ABS = 13;
    protected static final int ABX = 14;
    protected static final int ABY = 15;
    protected static final int ABL = 16;
    protected static final int ALX = 17;
    protected static final int IAB = 18;
    protected static final int IAX = 19;
    protected static final int IAL = 20;
    protected static final int STK = 21;
    protected static final int SKY = 22;
    protected static final int BLK = 23;
    protected static final int IMX = 24;
    protected static final int PER = 25;
    protected static final int PEI = 26;
    protected static final int PEA = 27;
    
    protected static final String[] MNEMONICS = {
        "BRK", "ORA", "COP", "ORA", "TSB", "ORA", "ASL", "ORA",
        "PHP", "ORA", "ASL", "PHD", "TSB", "ORA", "ASL", "ORA",
        "BPL", "ORA", "ORA", "ORA", "TRB", "ORA", "ASL", "ORA",
        "CLC", "ORA", "INC", "TCS", "TRB", "ORA", "ASL", "ORA",
        "JSR", "AND", "JSL", "AND", "BIT", "AND", "ROL", "AND",
        "PLP", "AND", "ROL", "PLD", "BIT", "AND", "ROL", "AND",
        "BMI", "AND", "AND", "AND", "BIT", "AND", "ROL", "AND",
        "SEC", "AND", "DEC", "TSC", "BIT", "AND", "ROL", "AND",
        "RTI", "EOR", "WDM", "EOR", "MVP", "EOR", "LSR", "EOR",
        "PHA", "EOR", "LSR", "PHK", "JMP", "EOR", "LSR", "EOR",
        "BVC", "EOR", "EOR", "EOR", "MVN", "EOR", "LSR", "EOR",
        "CLI", "EOR", "PHY", "TCD", "JMP", "EOR", "LSR", "EOR",
        "RTS", "ADC", "PER", "ADC", "STZ", "ADC", "ROR", "ADC",
        "PLA", "ADC", "ROR", "RTL", "JMP", "ADC", "ROR", "ADC",
        "BVS", "ADC", "ADC", "ADC", "STZ", "ADC", "ROR", "ADC",
        "SEI", "ADC", "PLY", "TDC", "JMP", "ADC", "ROR", "ADC",
        "BRA", "STA", "BRL", "STA", "STY", "STA", "STX", "STA",
        "DEY", "BIT", "TXA", "PHB", "STY", "STA", "STX", "STA",
        "BCC", "STA", "STA", "STA", "STY", "STA", "STX", "STA",
        "TYA", "STA", "TXS", "TXY", "STZ", "STA", "STZ", "STA",
        "LDY", "LDA", "LDX", "LDA", "LDY", "LDA", "LDX", "LDA",
        "TAY", "LDA", "TAX", "PLB", "LDY", "LDA", "LDX", "LDA",
        "BCS", "LDA", "LDA", "LDA", "LDY", "LDA", "LDX", "LDA",
        "CLV", "LDA", "TSX", "TYX", "LDY", "LDA", "LDX", "LDA",
        "CPY", "CMP", "REP", "CMP", "CPY", "CMP", "DEC", "CMP",
        "INY", "CMP", "DEX", "WAI", "CPY", "CMP", "DEC", "CMP",
        "BNE", "CMP", "CMP", "CMP", "PEI", "CMP", "DEC", "CMP",
        "CLD", "CMP", "PHX", "STP", "JMP", "CMP", "DEC", "CMP",
        "CPX", "SBC", "SEP", "SBC", "CPX", "SBC", "INC", "SBC",
        "INX", "SBC", "NOP", "XBA", "CPX", "SBC", "INC", "SBC",
        "BEQ", "SBC", "SBC", "SBC", "PEA", "SBC", "INC", "SBC",
        "SED", "SBC", "PLX", "XCE", "JSR", "SBC", "INC", "SBC"
    };
    
    protected static final int[] MODES = {
        IMP, IDX, IMP, STK, DIR, DIR, DIR, IDL,
        IMP, IMM, ACC, IMP, ABS, ABS, ABS, ABL,
        REL, IDY, IND, SKY, DIR, DIX, DIX, ILY,
        IMP, ABY, ACC, IMP, ABS, ABX, ABX, ALX,
        ABS, IDX, ABL, STK, DIR, DIR, DIR, IDL,
        IMP, IMM, ACC, IMP, ABS, ABS, ABS, ABL,
        REL, IDY, IND, SKY, DIX, DIX, DIX, ILY,
        IMP, ABY, ACC, IMP, ABX, ABX, ABX, ALX,
        IMP, IDX, IMP, STK, BLK, DIR, DIR, IDL,
        IMP, IMM, ACC, IMP, ABS, ABS, ABS, ABL,
        REL, IDY, IND, SKY, BLK, DIX, DIX, ILY,
        IMP, ABY, IMP, IMP, ABL, ABX, ABX, ALX,
        IMP, IDX, PER, STK, DIR, DIR, DIR, IDL,
        IMP, IMM, ACC, IMP, IAB, ABS, ABS, ABL,
        REL, IDY, IND, SKY, DIX, DIX, DIX, ILY,
        IMP, ABY, IMP, IMP, IAX, ABX, ABX, ALX,
        REL, IDX, RLL, STK, DIR, DIR, DIR, IDL,
        IMP, IMM, IMP, IMP, ABS, ABS, ABS, ABL,
        REL, IDY, IND, SKY, DIX, DIX, DIY, ILY,
        IMP, ABY, IMP, IMP, ABS, ABX, ABX, ALX,
        IMX, IDX, IMX, STK, DIR, DIR, DIR, IDL,
        IMP, IMM, IMP, IMP, ABS, ABS, ABS, ABL,
        REL, IDY, IND, SKY, DIX, DIX, DIY, ILY,
        IMP, ABY, IMP, IMP, ABX, ABX, ABY, ALX,
        IMX, IDX, IMM, STK, DIR, DIR, DIR, IDL,
        IMP, IMM, IMP, IMP, ABS, ABS, ABS, ABL,
        REL, IDY, IND, SKY, PEI, DIX, DIX, ILY,
        IMP, ABY, IMP, IMP, IAL, ABX, ABX, ALX,
        IMX, IDX, IMM, STK, DIR, DIR, DIR, IDL,
        IMP, IMM, IMP, IMP, ABS, ABS, ABS, ABL,
        REL, IDY, IND, SKY, PEA, DIX, DIX, ILY,
        IMP, ABY, IMP, IMP, IAX, ABX, ABX, ALX
    };
    
    protected boolean mFlag = true;
    protected boolean xFlag = true;
    protected boolean eFlag = true;
    protected int currentBank = 0;
    
    public Diss65816() {
        super();
        addrMask = 0xFFFFFF;  // 24-bit address space!
    }
    
    public void setFlags(boolean m, boolean x, boolean e) {
        this.mFlag = m;
        this.xFlag = x;
        this.eFlag = e;
        if (e) {
            this.mFlag = true;
            this.xFlag = true;
        }
    }
    
    public void setCurrentBank(int bank) {
        this.currentBank = bank & 0xFF;
    }
    
    @Override
    protected int nextAddress(int[] address) {
        int result = address[0];
        address[0] = (result + 1) & addrMask;  // Use 24-bit mask
        return result;
    }
    
    @Override
    public String disassemble(Memory memory, int[] address) {
        int startAddr = address[0];
        int opcode = memory.readByte(nextAddress(address), config) & 0xFF;
        String mnemonic = MNEMONICS[opcode];
        int mode = MODES[opcode];
        
        String operand = formatOperand(memory, address, startAddr, opcode, mode);
        
        if (operand.length() > 0) {
            return mnemonic + " " + operand;
        } else {
            return mnemonic;
        }
    }
    
    /**
     * Disassemble with full 24-bit address display
     */
    @Override
    public String disassemble(Memory memory, int[] address, boolean showAddr, int dataPos) {
        int start = address[0];
        String result = "";
        
        if (showAddr) {
            // Show full 24-bit address as BB:AAAA
            int bank = (start >> 16) & 0xFF;
            int offset = start & 0xFFFF;
            result = String.format("%02X:%04X ", bank, offset);
        }
        
        result += disassemble(memory, address);
        
        if (dataPos != 0) {
            while (result.length() < dataPos)
                result += " ";
            for (int i = start; i != address[0]; i = (i + 1) & addrMask) {
                if (i != start)
                    result += " ";
                result += Util.hex((byte)memory.readByte(i, config));
            }
        }
        return result;
    }
    
    protected String formatOperand(Memory memory, int[] address, int startAddr, 
                                   int opcode, int mode) {
        int op1, op2, op3;
        int word, longAddr;
        int target;
        
        switch (mode) {
            case IMP:
                return "";
                
            case ACC:
                return "A";
                
            case IMM:
                if (mFlag) {
                    op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                    return "#$" + Util.hex((byte)op1);
                } else {
                    op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                    op2 = memory.readByte(nextAddress(address), config) & 0xFF;
                    word = op1 | (op2 << 8);
                    return "#$" + Util.hex((short)word);
                }
                
            case IMX:
                if (xFlag) {
                    op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                    return "#$" + Util.hex((byte)op1);
                } else {
                    op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                    op2 = memory.readByte(nextAddress(address), config) & 0xFF;
                    word = op1 | (op2 << 8);
                    return "#$" + Util.hex((short)word);
                }
                
            case REL:
                op1 = memory.readByte(nextAddress(address), config);
                target = (address[0] + (byte)op1) & 0xFFFF;
                return "$" + Util.hex((short)target);
                
            case RLL:
            case PER:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                op2 = memory.readByte(nextAddress(address), config) & 0xFF;
                word = op1 | (op2 << 8);
                target = (address[0] + (short)word) & 0xFFFF;
                return "$" + Util.hex((short)target);
                
            case DIR:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                return "$" + Util.hex((byte)op1);
                
            case DIX:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                return "$" + Util.hex((byte)op1) + ",X";
                
            case DIY:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                return "$" + Util.hex((byte)op1) + ",Y";
                
            case IND:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                return "($" + Util.hex((byte)op1) + ")";
                
            case IDX:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                return "($" + Util.hex((byte)op1) + ",X)";
                
            case IDY:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                return "($" + Util.hex((byte)op1) + "),Y";
                
            case IDL:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                return "[$" + Util.hex((byte)op1) + "]";
                
            case ILY:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                return "[$" + Util.hex((byte)op1) + "],Y";
                
            case ABS:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                op2 = memory.readByte(nextAddress(address), config) & 0xFF;
                word = op1 | (op2 << 8);
                return "$" + Util.hex((short)word);
                
            case ABX:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                op2 = memory.readByte(nextAddress(address), config) & 0xFF;
                word = op1 | (op2 << 8);
                return "$" + Util.hex((short)word) + ",X";
                
            case ABY:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                op2 = memory.readByte(nextAddress(address), config) & 0xFF;
                word = op1 | (op2 << 8);
                return "$" + Util.hex((short)word) + ",Y";
                
            case ABL:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                op2 = memory.readByte(nextAddress(address), config) & 0xFF;
                op3 = memory.readByte(nextAddress(address), config) & 0xFF;
                longAddr = op1 | (op2 << 8) | (op3 << 16);
                return "$" + String.format("%02X", op3) + Util.hex((short)(longAddr & 0xFFFF));
                
            case ALX:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                op2 = memory.readByte(nextAddress(address), config) & 0xFF;
                op3 = memory.readByte(nextAddress(address), config) & 0xFF;
                longAddr = op1 | (op2 << 8) | (op3 << 16);
                return "$" + String.format("%02X", op3) + Util.hex((short)(longAddr & 0xFFFF)) + ",X";
                
            case IAB:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                op2 = memory.readByte(nextAddress(address), config) & 0xFF;
                word = op1 | (op2 << 8);
                return "($" + Util.hex((short)word) + ")";
                
            case IAX:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                op2 = memory.readByte(nextAddress(address), config) & 0xFF;
                word = op1 | (op2 << 8);
                return "($" + Util.hex((short)word) + ",X)";
                
            case IAL:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                op2 = memory.readByte(nextAddress(address), config) & 0xFF;
                word = op1 | (op2 << 8);
                return "[$" + Util.hex((short)word) + "]";
                
            case STK:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                return "$" + Util.hex((byte)op1) + ",S";
                
            case SKY:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                return "($" + Util.hex((byte)op1) + ",S),Y";
                
            case BLK:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                op2 = memory.readByte(nextAddress(address), config) & 0xFF;
                return "$" + Util.hex((byte)op2) + ",$" + Util.hex((byte)op1);
                
            case PEI:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                return "($" + Util.hex((byte)op1) + ")";
                
            case PEA:
                op1 = memory.readByte(nextAddress(address), config) & 0xFF;
                op2 = memory.readByte(nextAddress(address), config) & 0xFF;
                word = op1 | (op2 << 8);
                return "$" + Util.hex((short)word);
                
            default:
                return "???";
        }
    }
    
    public int getInstructionLength(int opcode) {
        int mode = MODES[opcode & 0xFF];
        return getInstructionLengthForMode(mode);
    }
    
    protected int getInstructionLengthForMode(int mode) {
        switch (mode) {
            case IMP:
            case ACC:
                return 1;
            case IMM:
                return mFlag ? 2 : 3;
            case IMX:
                return xFlag ? 2 : 3;
            case REL:
            case DIR:
            case DIX:
            case DIY:
            case IND:
            case IDX:
            case IDY:
            case IDL:
            case ILY:
            case STK:
            case SKY:
            case PEI:
                return 2;
            case RLL:
            case PER:
            case ABS:
            case ABX:
            case ABY:
            case IAB:
            case IAX:
            case BLK:
            case PEA:
                return 3;
            case ABL:
            case ALX:
            case IAL:
                return 4;
            default:
                return 1;
        }
    }
    
    public String getMnemonic(int opcode) {
        return MNEMONICS[opcode & 0xFF];
    }
}