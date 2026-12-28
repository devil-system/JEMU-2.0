/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements W65 C816 CPU execution and machine integration.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import jemu.core.device.*;

public class W65C816 extends Processor {

    protected int regA;
    protected int regX;
    protected int regY;
    protected int regS;
    protected int regD;
    protected int regDBR;
    protected int regPBR;
    protected int regPC;
    protected int regP;

    public static final int FLAG_C = 0x01;
    public static final int FLAG_Z = 0x02;
    public static final int FLAG_I = 0x04;
    public static final int FLAG_D = 0x08;
    public static final int FLAG_X = 0x10;
    public static final int FLAG_M = 0x20;
    public static final int FLAG_V = 0x40;
    public static final int FLAG_N = 0x80;

    protected boolean emulationMode = true;
    protected boolean irqPending = false;
    protected boolean nmiPending = false;
    protected boolean waiState = false;
    protected boolean stpState = false;

    public W65C816(int cyclesPerSecond) {
        super("W65C816", cyclesPerSecond);
        reset();
    }

    @Override
    public void reset() {
        super.reset();
        emulationMode = true;
        regA = 0;
        regX = 0;
        regY = 0;
        regD = 0;
        regDBR = 0;
        regPBR = 0;
        regS = 0x01FF;
        regP = FLAG_I | FLAG_M | FLAG_X;
        irqPending = false;
        nmiPending = false;
        waiState = false;
        stpState = false;
        if (memory != null) {
            int lo = memory.readByte(0x00FFFC) & 0xFF;
            int hi = memory.readByte(0x00FFFD) & 0xFF;
            regPC = lo | (hi << 8);
        } else {
            regPC = 0xFFFC;
        }
    }

    protected void updateRegisterSizes() {
        if (emulationMode) {
            regP |= FLAG_M | FLAG_X;
            regX &= 0xFF;
            regY &= 0xFF;
            regS = 0x0100 | (regS & 0xFF);
        } else {
            if ((regP & FLAG_X) != 0) {
                regX &= 0xFF;
                regY &= 0xFF;
            }
        }
    }

    @Override
    public int getProgramCounter() {
        return (regPBR << 16) | regPC;
    }

    @Override
    public int getPC() {
        return getProgramCounter();
    }

    public void setPC(int value) {
        if (value > 0xFFFF) {
            regPBR = (value >> 16) & 0xFF;
            regPC = value & 0xFFFF;
        } else {
            regPC = value & 0xFFFF;
        }
    }

    @Override
    public int readByte(int address) {
        if (memory == null) return 0;
        boardMemoryAccess(address & 0xFFFFFF, false);
        return memory.readByte(address & 0xFFFFFF) & 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        if (memory == null) return value;
        boardMemoryAccess(address & 0xFFFFFF, true);
        return memory.writeByte(address & 0xFFFFFF, value & 0xFF);
    }

    protected int readWord(int address) {
        int lo = readByte(address);
        int hi = readByte((address + 1) & 0xFFFFFF);
        return lo | (hi << 8);
    }

    protected void writeWord(int address, int value) {
        writeByte(address, value & 0xFF);
        writeByte((address + 1) & 0xFFFFFF, (value >> 8) & 0xFF);
    }

    protected int readDirect(int offset) {
        if (emulationMode && (regD & 0xFF) == 0) {
            return readByte((regD & 0xFF00) | (offset & 0xFF));
        }
        return readByte((regD + offset) & 0xFFFF);
    }

    protected void writeDirect(int offset, int value) {
        if (emulationMode && (regD & 0xFF) == 0) {
            writeByte((regD & 0xFF00) | (offset & 0xFF), value);
        } else {
            writeByte((regD + offset) & 0xFFFF, value);
        }
    }

    protected int readDirectN(int offset) {
        return readByte((regD + offset) & 0xFFFF);
    }

    protected int readDirectX(int baseOffset, int ptrOffset) {
        if (emulationMode && (regD & 0xFF) == 0) {
            int base = (regD + baseOffset) & 0xFFFF;
            return readByte((base & 0xFF00) | ((base + ptrOffset) & 0xFF));
        }
        return readDirect(baseOffset + ptrOffset);
    }

    protected int readStack(int address) {
        return readByte(address & 0xFFFF);
    }

    protected void writeStack(int address, int value) {
        writeByte(address & 0xFFFF, value);
    }

    protected void push8(int value) {
        writeStack(regS, value & 0xFF);
        if (emulationMode) regS = 0x0100 | ((regS - 1) & 0xFF);
        else regS = (regS - 1) & 0xFFFF;
    }

    protected void push16(int value) {
        push8((value >> 8) & 0xFF);
        push8(value & 0xFF);
    }

    protected void pushN8(int value) {
        writeByte(regS & 0xFFFF, value & 0xFF);
        regS = (regS - 1) & 0xFFFF;
    }

    protected int pull8() {
        if (emulationMode) regS = 0x0100 | ((regS + 1) & 0xFF);
        else regS = (regS + 1) & 0xFFFF;
        return readStack(regS);
    }

    protected int pull16() {
        int lo = pull8();
        int hi = pull8();
        return lo | (hi << 8);
    }

    protected int pullN8() {
        regS = (regS + 1) & 0xFFFF;
        return readByte(regS & 0xFFFF);
    }

    protected int fetch() {
        int addr = (regPBR << 16) | regPC;
        int value = readByte(addr);
        cycle();
        regPC = (regPC + 1) & 0xFFFF;
        return value;
    }

    protected int fetchWord() {
        int lo = fetch();
        int hi = fetch();
        return lo | (hi << 8);
    }

    @Override
    public void cycle() {
        cycles++;
        if (cycleDevice != null) cycleDevice.cycle();
    }

    protected boolean getFlag(int flag) {
        return (regP & flag) != 0;
    }

    protected void setFlag(int flag, boolean value) {
        if (value) regP |= flag;
        else regP &= ~flag;
    }

    protected void setNZ8(int value) {
        setFlag(FLAG_N, (value & 0x80) != 0);
        setFlag(FLAG_Z, (value & 0xFF) == 0);
    }

    protected void setNZ16(int value) {
        setFlag(FLAG_N, (value & 0x8000) != 0);
        setFlag(FLAG_Z, (value & 0xFFFF) == 0);
    }

    protected boolean is8bitA() {
        return emulationMode || (regP & FLAG_M) != 0;
    }

    protected boolean is8bitXY() {
        return emulationMode || (regP & FLAG_X) != 0;
    }

    // ==================== Addressing Modes ====================

    protected int addrAbsolute() {
        int addr = fetchWord();
        return (regDBR << 16) | addr;
    }

    protected int addrAbsoluteLong() {
        int lo = fetchWord();
        int bank = fetch();
        return (bank << 16) | lo;
    }

    protected int addrAbsoluteLongX() {
        int lo = fetchWord();
        int bank = fetch();
        return (((bank << 16) | lo) + regX) & 0xFFFFFF;
    }

    protected int addrDirect() {
        int offset = fetch();
        if ((regD & 0xFF) != 0) cycle();
        if (emulationMode && (regD & 0xFF) == 0) {
            return (regD & 0xFF00) | (offset & 0xFF);
        }
        return (regD + offset) & 0xFFFF;
    }

    protected int addrDirectX() {
        int offset = fetch();
        if ((regD & 0xFF) != 0) cycle();
        cycle();
        if (emulationMode && (regD & 0xFF) == 0) {
            return (regD & 0xFF00) | ((offset + regX) & 0xFF);
        }
        return (regD + offset + regX) & 0xFFFF;
    }

    protected int addrDirectY() {
        int offset = fetch();
        if ((regD & 0xFF) != 0) cycle();
        cycle();
        if (emulationMode && (regD & 0xFF) == 0) {
            return (regD & 0xFF00) | ((offset + regY) & 0xFF);
        }
        return (regD + offset + regY) & 0xFFFF;
    }

    protected int addrDirectIndirect() {
        int dp = fetch();
        if ((regD & 0xFF) != 0) cycle();
        int lo, hi;
        if (emulationMode && (regD & 0xFF) == 0) {
            lo = readByte((regD & 0xFF00) | (dp & 0xFF));
            hi = readByte((regD & 0xFF00) | ((dp + 1) & 0xFF));
        } else {
            int ptr = (regD + dp) & 0xFFFF;
            lo = readByte(ptr);
            hi = readByte((ptr + 1) & 0xFFFF);
        }
        return (regDBR << 16) | lo | (hi << 8);
    }

    protected int addrDirectIndirectLong() {
        int dp = fetch();
        if ((regD & 0xFF) != 0) cycle();
        int ptr = (regD + dp) & 0xFFFF;
        int lo = readByte(ptr);
        int hi = readByte((ptr + 1) & 0xFFFF);
        int bank = readByte((ptr + 2) & 0xFFFF);
        return (bank << 16) | lo | (hi << 8);
    }

    protected int addrDirectXIndirect() {
        int dp = fetch();
        if ((regD & 0xFF) != 0) cycle();
        cycle();
        int lo, hi;
        if (emulationMode && (regD & 0xFF) == 0) {
            lo = readByte((regD & 0xFF00) | ((dp + regX) & 0xFF));
            hi = readByte((regD & 0xFF00) | ((dp + regX + 1) & 0xFF));
        } else if (emulationMode) {
            int base = (regD + dp + regX) & 0xFFFF;
            lo = readByte((base & 0xFF00) | (base & 0xFF));
            hi = readByte((base & 0xFF00) | ((base + 1) & 0xFF));
        } else {
            int ptr = (regD + dp + regX) & 0xFFFF;
            lo = readByte(ptr);
            hi = readByte((ptr + 1) & 0xFFFF);
        }
        return (regDBR << 16) | lo | (hi << 8);
    }

    protected int addrDirectIndirectLongY() {
        int dp = fetch();
        if ((regD & 0xFF) != 0) cycle();
        int ptr = (regD + dp) & 0xFFFF;
        int lo = readByte(ptr);
        int hi = readByte((ptr + 1) & 0xFFFF);
        int bank = readByte((ptr + 2) & 0xFFFF);
        return (((bank << 16) | lo | (hi << 8)) + regY) & 0xFFFFFF;
    }

    protected int addrStackRelative() {
        int offset = fetch();
        cycle();
        return (regS + offset) & 0xFFFF;
    }

    protected int addrStackRelativeIndirectY() {
        int offset = fetch();
        cycle();
        int ptr = (regS + offset) & 0xFFFF;
        int base = readByte(ptr) | (readByte((ptr + 1) & 0xFFFF) << 8);
        cycle();
        return (((regDBR << 16) | base) + regY) & 0xFFFFFF;
    }

    private boolean pageCrossed(int base16, int index) {
        return (base16 & 0xFF00) != ((base16 + index) & 0xFF00);
    }

    private boolean needsExtraCycleRead_XY(int base16, int index, boolean is8bitIdx) {
        if (!is8bitIdx) return true;
        return pageCrossed(base16, index);
    }

    // FIX: These now take is8bitXY() from the call site, not is8bitA()
    protected int addrAbsoluteX_read(boolean is8bitIdx) {
        int base = fetchWord();
        if (needsExtraCycleRead_XY(base, regX, is8bitIdx)) cycle();
        return (((regDBR << 16) | base) + regX) & 0xFFFFFF;
    }

    protected int addrAbsoluteY_read(boolean is8bitIdx) {
        int base = fetchWord();
        if (needsExtraCycleRead_XY(base, regY, is8bitIdx)) cycle();
        return (((regDBR << 16) | base) + regY) & 0xFFFFFF;
    }

    protected int addrDirectIndirectY_read(boolean is8bitIdx) {
        int dp = fetch();
        if ((regD & 0xFF) != 0) cycle();
        int lo, hi;
        if (emulationMode && (regD & 0xFF) == 0) {
            lo = readByte((regD & 0xFF00) | (dp & 0xFF));
            hi = readByte((regD & 0xFF00) | ((dp + 1) & 0xFF));
        } else {
            int ptr = (regD + dp) & 0xFFFF;
            lo = readByte(ptr);
            hi = readByte((ptr + 1) & 0xFFFF);
        }
        int base = lo | (hi << 8);
        if (needsExtraCycleRead_XY(base, regY, is8bitIdx)) cycle();
        return (((regDBR << 16) | base) + regY) & 0xFFFFFF;
    }

    protected int addrAbsoluteX_write() {
        int base = fetchWord();
        cycle();
        return (((regDBR << 16) | base) + regX) & 0xFFFFFF;
    }

    protected int addrAbsoluteY_write() {
        int base = fetchWord();
        cycle();
        return (((regDBR << 16) | base) + regY) & 0xFFFFFF;
    }

    protected int addrDirectIndirectY_write() {
        int dp = fetch();
        if ((regD & 0xFF) != 0) cycle();
        int lo, hi;
        if (emulationMode && (regD & 0xFF) == 0) {
            lo = readByte((regD & 0xFF00) | (dp & 0xFF));
            hi = readByte((regD & 0xFF00) | ((dp + 1) & 0xFF));
        } else {
            int ptr = (regD + dp) & 0xFFFF;
            lo = readByte(ptr);
            hi = readByte((ptr + 1) & 0xFFFF);
        }
        int base = lo | (hi << 8);
        cycle();
        return (((regDBR << 16) | base) + regY) & 0xFFFFFF;
    }

    // ==================== Execution ====================

    @Override
    public void step() {
        if (checkBreakpoint(getProgramCounter())) return;
        execute();
    }

    @Override
    public void stepOver() {
        int pc = getProgramCounter();
        int opcode = readByte(pc);
        if (opcode == 0x20 || opcode == 0x22 || opcode == 0xFC) {
            int nextPC = pc + (opcode == 0x22 ? 4 : 3);
            runTo(nextPC & 0xFFFFFF);
        } else {
            step();
        }
    }

    public void execute() {
        if (stpState) {
            cycle();
            return;
        }
        if (waiState) {
            cycle();
            if (irqPending || nmiPending) waiState = false;
            return;
        }
        if (nmiPending) {
            handleNMI();
            nmiPending = false;
            return;
        }
        if (irqPending && !getFlag(FLAG_I)) {
            handleIRQ();
            return;
        }
        int opcode = fetch();
        executeOpcode(opcode);
    }

    protected void executeOpcode(int opcode) {
        switch (opcode) {
                // ADC
            case 0x69:
                opADC_imm();
                break;
            case 0x6D:
                opADC(addrAbsolute());
                break;
            case 0x6F:
                opADC(addrAbsoluteLong());
                break;
            case 0x65:
                opADC(addrDirect());
                break;
            case 0x72:
                opADC(addrDirectIndirect());
                break;
            case 0x67:
                opADC(addrDirectIndirectLong());
                break;
                // FIX: was is8bitA(), now is8bitXY() for page-crossing check
            case 0x7D:
                opADC(addrAbsoluteX_read(is8bitXY()));
                break;
            case 0x7F:
                opADC(addrAbsoluteLongX());
                break;
            case 0x79:
                opADC(addrAbsoluteY_read(is8bitXY()));
                break;
            case 0x75:
                opADC(addrDirectX());
                break;
            case 0x61:
                opADC(addrDirectXIndirect());
                break;
            case 0x71:
                opADC(addrDirectIndirectY_read(is8bitXY()));
                break;
            case 0x77:
                opADC(addrDirectIndirectLongY());
                break;
            case 0x63:
                opADC(addrStackRelative());
                break;
            case 0x73:
                opADC(addrStackRelativeIndirectY());
                break;

                // AND
            case 0x29:
                opAND_imm();
                break;
            case 0x2D:
                opAND(addrAbsolute());
                break;
            case 0x2F:
                opAND(addrAbsoluteLong());
                break;
            case 0x25:
                opAND(addrDirect());
                break;
            case 0x32:
                opAND(addrDirectIndirect());
                break;
            case 0x27:
                opAND(addrDirectIndirectLong());
                break;
            case 0x3D:
                opAND(addrAbsoluteX_read(is8bitXY()));
                break;
            case 0x3F:
                opAND(addrAbsoluteLongX());
                break;
            case 0x39:
                opAND(addrAbsoluteY_read(is8bitXY()));
                break;
            case 0x35:
                opAND(addrDirectX());
                break;
            case 0x21:
                opAND(addrDirectXIndirect());
                break;
            case 0x31:
                opAND(addrDirectIndirectY_read(is8bitXY()));
                break;
            case 0x37:
                opAND(addrDirectIndirectLongY());
                break;
            case 0x23:
                opAND(addrStackRelative());
                break;
            case 0x33:
                opAND(addrStackRelativeIndirectY());
                break;

                // ASL
            case 0x0A:
                opASL_A();
                break;
            case 0x0E:
                opASL(addrAbsolute());
                break;
            case 0x06:
                opASL(addrDirect());
                break;
            case 0x1E:
                opASL(addrAbsoluteX_write());
                break;
            case 0x16:
                opASL(addrDirectX());
                break;

                // Branches
            case 0x90:
                opBranch(!getFlag(FLAG_C));
                break;
            case 0xB0:
                opBranch(getFlag(FLAG_C));
                break;
            case 0xF0:
                opBranch(getFlag(FLAG_Z));
                break;
            case 0x30:
                opBranch(getFlag(FLAG_N));
                break;
            case 0xD0:
                opBranch(!getFlag(FLAG_Z));
                break;
            case 0x10:
                opBranch(!getFlag(FLAG_N));
                break;
            case 0x80:
                opBranch(true);
                break;
            case 0x50:
                opBranch(!getFlag(FLAG_V));
                break;
            case 0x70:
                opBranch(getFlag(FLAG_V));
                break;
            case 0x82:
                opBRL();
                break;

                // BIT
            case 0x89:
                opBIT_imm();
                break;
            case 0x2C:
                opBIT(addrAbsolute());
                break;
            case 0x24:
                opBIT(addrDirect());
                break;
            case 0x3C:
                opBIT(addrAbsoluteX_read(is8bitXY()));
                break;
            case 0x34:
                opBIT(addrDirectX());
                break;

                // BRK / COP
            case 0x00:
                opBRK();
                break;
            case 0x02:
                opCOP();
                break;

                // Flag instructions
            case 0x18:
                setFlag(FLAG_C, false);
                cycle();
                break;
            case 0xD8:
                setFlag(FLAG_D, false);
                cycle();
                break;
            case 0x58:
                setFlag(FLAG_I, false);
                cycle();
                break;
            case 0xB8:
                setFlag(FLAG_V, false);
                cycle();
                break;
            case 0x38:
                setFlag(FLAG_C, true);
                cycle();
                break;
            case 0xF8:
                setFlag(FLAG_D, true);
                cycle();
                break;
            case 0x78:
                setFlag(FLAG_I, true);
                cycle();
                break;

                // CMP
            case 0xC9:
                opCMP_imm();
                break;
            case 0xCD:
                opCMP(addrAbsolute());
                break;
            case 0xCF:
                opCMP(addrAbsoluteLong());
                break;
            case 0xC5:
                opCMP(addrDirect());
                break;
            case 0xD2:
                opCMP(addrDirectIndirect());
                break;
            case 0xC7:
                opCMP(addrDirectIndirectLong());
                break;
            case 0xDD:
                opCMP(addrAbsoluteX_read(is8bitXY()));
                break;
            case 0xDF:
                opCMP(addrAbsoluteLongX());
                break;
            case 0xD9:
                opCMP(addrAbsoluteY_read(is8bitXY()));
                break;
            case 0xD5:
                opCMP(addrDirectX());
                break;
            case 0xC1:
                opCMP(addrDirectXIndirect());
                break;
            case 0xD1:
                opCMP(addrDirectIndirectY_read(is8bitXY()));
                break;
            case 0xD7:
                opCMP(addrDirectIndirectLongY());
                break;
            case 0xC3:
                opCMP(addrStackRelative());
                break;
            case 0xD3:
                opCMP(addrStackRelativeIndirectY());
                break;

                // CPX
            case 0xE0:
                opCPX_imm();
                break;
            case 0xEC:
                opCPX(addrAbsolute());
                break;
            case 0xE4:
                opCPX(addrDirect());
                break;

                // CPY
            case 0xC0:
                opCPY_imm();
                break;
            case 0xCC:
                opCPY(addrAbsolute());
                break;
            case 0xC4:
                opCPY(addrDirect());
                break;

                // DEC
            case 0x3A:
                opDEC_A();
                break;
            case 0xCE:
                opDEC(addrAbsolute());
                break;
            case 0xC6:
                opDEC(addrDirect());
                break;
            case 0xDE:
                opDEC(addrAbsoluteX_write());
                break;
            case 0xD6:
                opDEC(addrDirectX());
                break;
            case 0xCA:
                opDEX();
                break;
            case 0x88:
                opDEY();
                break;

                // EOR
            case 0x49:
                opEOR_imm();
                break;
            case 0x4D:
                opEOR(addrAbsolute());
                break;
            case 0x4F:
                opEOR(addrAbsoluteLong());
                break;
            case 0x45:
                opEOR(addrDirect());
                break;
            case 0x52:
                opEOR(addrDirectIndirect());
                break;
            case 0x47:
                opEOR(addrDirectIndirectLong());
                break;
            case 0x5D:
                opEOR(addrAbsoluteX_read(is8bitXY()));
                break;
            case 0x5F:
                opEOR(addrAbsoluteLongX());
                break;
            case 0x59:
                opEOR(addrAbsoluteY_read(is8bitXY()));
                break;
            case 0x55:
                opEOR(addrDirectX());
                break;
            case 0x41:
                opEOR(addrDirectXIndirect());
                break;
            case 0x51:
                opEOR(addrDirectIndirectY_read(is8bitXY()));
                break;
            case 0x57:
                opEOR(addrDirectIndirectLongY());
                break;
            case 0x43:
                opEOR(addrStackRelative());
                break;
            case 0x53:
                opEOR(addrStackRelativeIndirectY());
                break;

                // INC
            case 0x1A:
                opINC_A();
                break;
            case 0xEE:
                opINC(addrAbsolute());
                break;
            case 0xE6:
                opINC(addrDirect());
                break;
            case 0xFE:
                opINC(addrAbsoluteX_write());
                break;
            case 0xF6:
                opINC(addrDirectX());
                break;
            case 0xE8:
                opINX();
                break;
            case 0xC8:
                opINY();
                break;

                // JMP
            case 0x4C:
                regPC = fetchWord();
                break;
            case 0x6C:
                opJMP_ind();
                break;
            case 0x7C:
                opJMP_indX();
                break;
            case 0x5C:
                opJML();
                break;
            case 0xDC:
                opJML_ind();
                break;

                // JSR / JSL
            case 0x20:
                opJSR();
                break;
            case 0xFC:
                opJSR_indX();
                break;
            case 0x22:
                opJSL();
                break;

                // LDA
            case 0xA9:
                opLDA_imm();
                break;
            case 0xAD:
                opLDA(addrAbsolute());
                break;
            case 0xAF:
                opLDA(addrAbsoluteLong());
                break;
            case 0xA5:
                opLDA(addrDirect());
                break;
            case 0xB2:
                opLDA(addrDirectIndirect());
                break;
            case 0xA7:
                opLDA(addrDirectIndirectLong());
                break;
            case 0xBD:
                opLDA(addrAbsoluteX_read(is8bitXY()));
                break;
            case 0xBF:
                opLDA(addrAbsoluteLongX());
                break;
            case 0xB9:
                opLDA(addrAbsoluteY_read(is8bitXY()));
                break;
            case 0xB5:
                opLDA(addrDirectX());
                break;
            case 0xA1:
                opLDA(addrDirectXIndirect());
                break;
            case 0xB1:
                opLDA(addrDirectIndirectY_read(is8bitXY()));
                break;
            case 0xB7:
                opLDA(addrDirectIndirectLongY());
                break;
            case 0xA3:
                opLDA(addrStackRelative());
                break;
            case 0xB3:
                opLDA(addrStackRelativeIndirectY());
                break;

                // LDX
            case 0xA2:
                opLDX_imm();
                break;
            case 0xAE:
                opLDX(addrAbsolute());
                break;
            case 0xA6:
                opLDX(addrDirect());
                break;
            case 0xBE:
                opLDX(addrAbsoluteY_read(is8bitXY()));
                break;
            case 0xB6:
                opLDX(addrDirectY());
                break;

                // LDY
            case 0xA0:
                opLDY_imm();
                break;
            case 0xAC:
                opLDY(addrAbsolute());
                break;
            case 0xA4:
                opLDY(addrDirect());
                break;
            case 0xBC:
                opLDY(addrAbsoluteX_read(is8bitXY()));
                break;
            case 0xB4:
                opLDY(addrDirectX());
                break;

                // LSR
            case 0x4A:
                opLSR_A();
                break;
            case 0x4E:
                opLSR(addrAbsolute());
                break;
            case 0x46:
                opLSR(addrDirect());
                break;
            case 0x5E:
                opLSR(addrAbsoluteX_write());
                break;
            case 0x56:
                opLSR(addrDirectX());
                break;

                // Block Move
            case 0x54:
                opMVN();
                break;
            case 0x44:
                opMVP();
                break;

                // NOP / WDM
            case 0xEA:
                cycle();
                break;
            case 0x42:
                fetch();
                cycle();
                break;

                // ORA
            case 0x09:
                opORA_imm();
                break;
            case 0x0D:
                opORA(addrAbsolute());
                break;
            case 0x0F:
                opORA(addrAbsoluteLong());
                break;
            case 0x05:
                opORA(addrDirect());
                break;
            case 0x12:
                opORA(addrDirectIndirect());
                break;
            case 0x07:
                opORA(addrDirectIndirectLong());
                break;
            case 0x1D:
                opORA(addrAbsoluteX_read(is8bitXY()));
                break;
            case 0x1F:
                opORA(addrAbsoluteLongX());
                break;
            case 0x19:
                opORA(addrAbsoluteY_read(is8bitXY()));
                break;
            case 0x15:
                opORA(addrDirectX());
                break;
            case 0x01:
                opORA(addrDirectXIndirect());
                break;
            case 0x11:
                opORA(addrDirectIndirectY_read(is8bitXY()));
                break;
            case 0x17:
                opORA(addrDirectIndirectLongY());
                break;
            case 0x03:
                opORA(addrStackRelative());
                break;
            case 0x13:
                opORA(addrStackRelativeIndirectY());
                break;

                // PEA / PEI / PER
            case 0xF4:
                opPEA();
                break;
            case 0xD4:
                opPEI();
                break;
            case 0x62:
                opPER();
                break;

                // Push
            case 0x48:
                opPHA();
                break;
            case 0x8B:
                opPHB();
                break;
            case 0x0B:
                opPHD();
                break;
            case 0x4B:
                opPHK();
                break;
            case 0x08:
                opPHP();
                break;
            case 0xDA:
                opPHX();
                break;
            case 0x5A:
                opPHY();
                break;

                // Pull
            case 0x68:
                opPLA();
                break;
            case 0xAB:
                opPLB();
                break;
            case 0x2B:
                opPLD();
                break;
            case 0x28:
                opPLP();
                break;
            case 0xFA:
                opPLX();
                break;
            case 0x7A:
                opPLY();
                break;

                // REP / SEP
            case 0xC2:
                opREP();
                break;
            case 0xE2:
                opSEP();
                break;

                // ROL
            case 0x2A:
                opROL_A();
                break;
            case 0x2E:
                opROL(addrAbsolute());
                break;
            case 0x26:
                opROL(addrDirect());
                break;
            case 0x3E:
                opROL(addrAbsoluteX_write());
                break;
            case 0x36:
                opROL(addrDirectX());
                break;

                // ROR
            case 0x6A:
                opROR_A();
                break;
            case 0x6E:
                opROR(addrAbsolute());
                break;
            case 0x66:
                opROR(addrDirect());
                break;
            case 0x7E:
                opROR(addrAbsoluteX_write());
                break;
            case 0x76:
                opROR(addrDirectX());
                break;

                // Returns
            case 0x40:
                opRTI();
                break;
            case 0x6B:
                opRTL();
                break;
            case 0x60:
                opRTS();
                break;

                // SBC
            case 0xE9:
                opSBC_imm();
                break;
            case 0xED:
                opSBC(addrAbsolute());
                break;
            case 0xEF:
                opSBC(addrAbsoluteLong());
                break;
            case 0xE5:
                opSBC(addrDirect());
                break;
            case 0xF2:
                opSBC(addrDirectIndirect());
                break;
            case 0xE7:
                opSBC(addrDirectIndirectLong());
                break;
            case 0xFD:
                opSBC(addrAbsoluteX_read(is8bitXY()));
                break;
            case 0xFF:
                opSBC(addrAbsoluteLongX());
                break;
            case 0xF9:
                opSBC(addrAbsoluteY_read(is8bitXY()));
                break;
            case 0xF5:
                opSBC(addrDirectX());
                break;
            case 0xE1:
                opSBC(addrDirectXIndirect());
                break;
            case 0xF1:
                opSBC(addrDirectIndirectY_read(is8bitXY()));
                break;
            case 0xF7:
                opSBC(addrDirectIndirectLongY());
                break;
            case 0xE3:
                opSBC(addrStackRelative());
                break;
            case 0xF3:
                opSBC(addrStackRelativeIndirectY());
                break;

                // STA
            case 0x8D:
                opSTA(addrAbsolute());
                break;
            case 0x8F:
                opSTA(addrAbsoluteLong());
                break;
            case 0x85:
                opSTA(addrDirect());
                break;
            case 0x92:
                opSTA(addrDirectIndirect());
                break;
            case 0x87:
                opSTA(addrDirectIndirectLong());
                break;
            case 0x9D:
                opSTA(addrAbsoluteX_write());
                break;
            case 0x9F:
                opSTA(addrAbsoluteLongX());
                break;
            case 0x99:
                opSTA(addrAbsoluteY_write());
                break;
            case 0x95:
                opSTA(addrDirectX());
                break;
            case 0x81:
                opSTA(addrDirectXIndirect());
                break;
            case 0x91:
                opSTA(addrDirectIndirectY_write());
                break;
            case 0x97:
                opSTA(addrDirectIndirectLongY());
                break;
            case 0x83:
                opSTA(addrStackRelative());
                break;
            case 0x93:
                opSTA(addrStackRelativeIndirectY());
                break;

                // STP / WAI
            case 0xDB:
                stpState = true;
                cycle();
                break;
            case 0xCB:
                waiState = true;
                cycle();
                break;

                // STX
            case 0x8E:
                opSTX(addrAbsolute());
                break;
            case 0x86:
                opSTX(addrDirect());
                break;
            case 0x96:
                opSTX(addrDirectY());
                break;

                // STY
            case 0x8C:
                opSTY(addrAbsolute());
                break;
            case 0x84:
                opSTY(addrDirect());
                break;
            case 0x94:
                opSTY(addrDirectX());
                break;

                // STZ
            case 0x9C:
                opSTZ(addrAbsolute());
                break;
            case 0x64:
                opSTZ(addrDirect());
                break;
            case 0x9E:
                opSTZ(addrAbsoluteX_write());
                break;
            case 0x74:
                opSTZ(addrDirectX());
                break;

                // Transfers
            case 0xAA:
                opTAX();
                break;
            case 0xA8:
                opTAY();
                break;
            case 0x5B:
                opTCD();
                break;
            case 0x1B:
                opTCS();
                break;
            case 0x7B:
                opTDC();
                break;
            case 0x3B:
                opTSC();
                break;
            case 0xBA:
                opTSX();
                break;
            case 0x8A:
                opTXA();
                break;
            case 0x9A:
                opTXS();
                break;
            case 0x9B:
                opTXY();
                break;
            case 0x98:
                opTYA();
                break;
            case 0xBB:
                opTYX();
                break;

                // TRB / TSB
            case 0x1C:
                opTRB(addrAbsolute());
                break;
            case 0x14:
                opTRB(addrDirect());
                break;
            case 0x0C:
                opTSB(addrAbsolute());
                break;
            case 0x04:
                opTSB(addrDirect());
                break;

                // XBA / XCE
            case 0xEB:
                opXBA();
                break;
            case 0xFB:
                opXCE();
                break;

            default:
                break;
        }
    }

    // ==================== Immediate Operations ====================

    protected void opADC_imm() {
        if (is8bitA()) doADC8(fetch());
        else doADC16(fetchWord());
    }

    protected void opAND_imm() {
        if (is8bitA()) {
            regA = (regA & 0xFF00) | ((regA & fetch()) & 0xFF);
            setNZ8(regA);
        } else {
            regA &= fetchWord();
            setNZ16(regA);
        }
    }

    protected void opBIT_imm() {
        if (is8bitA()) {
            setFlag(FLAG_Z, ((regA & 0xFF) & fetch()) == 0);
        } else {
            setFlag(FLAG_Z, (regA & fetchWord()) == 0);
        }
    }

    protected void opCMP_imm() {
        if (is8bitA()) {
            int a = regA & 0xFF;
            int val = fetch();
            setFlag(FLAG_C, a >= val);
            setNZ8((a - val) & 0xFF);
        } else {
            int val = fetchWord();
            int a = regA & 0xFFFF;
            setFlag(FLAG_C, a >= val);
            setNZ16((a - val) & 0xFFFF);
        }
    }

    protected void opCPX_imm() {
        if (is8bitXY()) {
            int x = regX & 0xFF;
            int val = fetch();
            setFlag(FLAG_C, x >= val);
            setNZ8((x - val) & 0xFF);
        } else {
            int val = fetchWord();
            int x = regX & 0xFFFF;
            setFlag(FLAG_C, x >= val);
            setNZ16((x - val) & 0xFFFF);
        }
    }

    protected void opCPY_imm() {
        if (is8bitXY()) {
            int y = regY & 0xFF;
            int val = fetch();
            setFlag(FLAG_C, y >= val);
            setNZ8((y - val) & 0xFF);
        } else {
            int val = fetchWord();
            int y = regY & 0xFFFF;
            setFlag(FLAG_C, y >= val);
            setNZ16((y - val) & 0xFFFF);
        }
    }

    protected void opEOR_imm() {
        if (is8bitA()) {
            regA = (regA & 0xFF00) | ((regA ^ fetch()) & 0xFF);
            setNZ8(regA);
        } else {
            regA ^= fetchWord();
            setNZ16(regA);
        }
    }

    protected void opLDA_imm() {
        if (is8bitA()) {
            regA = (regA & 0xFF00) | fetch();
            setNZ8(regA);
        } else {
            regA = fetchWord();
            setNZ16(regA);
        }
    }

    protected void opLDX_imm() {
        if (is8bitXY()) {
            regX = fetch();
            setNZ8(regX);
        } else {
            regX = fetchWord();
            setNZ16(regX);
        }
    }

    protected void opLDY_imm() {
        if (is8bitXY()) {
            regY = fetch();
            setNZ8(regY);
        } else {
            regY = fetchWord();
            setNZ16(regY);
        }
    }

    protected void opORA_imm() {
        if (is8bitA()) {
            regA = (regA & 0xFF00) | ((regA | fetch()) & 0xFF);
            setNZ8(regA);
        } else {
            regA |= fetchWord();
            setNZ16(regA);
        }
    }

    protected void opSBC_imm() {
        if (is8bitA()) doSBC8(fetch());
        else doSBC16(fetchWord());
    }

    // ==================== ADC ====================

    protected void opADC(int addr) {
        if (is8bitA()) {
            doADC8(readByte(addr));
            cycle();
        } else {
            doADC16(readWord(addr));
            cycle();
            cycle();
        }
    }

    protected void doADC8(int val) {
        int a = regA & 0xFF;
        val = val & 0xFF;
        int c = getFlag(FLAG_C) ? 1 : 0;
        int result;
        if (getFlag(FLAG_D)) {
            result = (a & 0x0F) + (val & 0x0F) + c;
            if (result > 0x09) result += 0x06;
            c = result > 0x0F ? 1 : 0;
            result = (a & 0xF0) + (val & 0xF0) + (c << 4) + (result & 0x0F);
            setFlag(FLAG_V, (~(a ^ val) & (a ^ result) & 0x80) != 0);
            if (result > 0x9F) result += 0x60;
            setFlag(FLAG_C, result > 0xFF);
        } else {
            result = a + val + c;
            setFlag(FLAG_V, (~(a ^ val) & (a ^ result) & 0x80) != 0);
            setFlag(FLAG_C, result > 0xFF);
        }
        regA = (regA & 0xFF00) | (result & 0xFF);
        setNZ8(result & 0xFF);
    }

    protected void doADC16(int val) {
        int a = regA & 0xFFFF;
        val = val & 0xFFFF;
        int c = getFlag(FLAG_C) ? 1 : 0;
        int result;
        if (getFlag(FLAG_D)) {
            result = (a & 0x000F) + (val & 0x000F) + c;
            if (result > 0x0009) result += 0x0006;
            c = result > 0x000F ? 1 : 0;
            result = (a & 0x00F0) + (val & 0x00F0) + (c << 4) + (result & 0x000F);
            if (result > 0x009F) result += 0x0060;
            c = result > 0x00FF ? 1 : 0;
            result = (a & 0x0F00) + (val & 0x0F00) + (c << 8) + (result & 0x00FF);
            if (result > 0x09FF) result += 0x0600;
            c = result > 0x0FFF ? 1 : 0;
            result = (a & 0xF000) + (val & 0xF000) + (c << 12) + (result & 0x0FFF);
            setFlag(FLAG_V, (~(a ^ val) & (a ^ result) & 0x8000) != 0);
            if (result > 0x9FFF) result += 0x6000;
            setFlag(FLAG_C, result > 0xFFFF);
        } else {
            result = a + val + c;
            setFlag(FLAG_V, (~(a ^ val) & (a ^ result) & 0x8000) != 0);
            setFlag(FLAG_C, result > 0xFFFF);
        }
        regA = result & 0xFFFF;
        setNZ16(regA);
    }

    // ==================== SBC ====================

    protected void opSBC(int addr) {
        if (is8bitA()) {
            doSBC8(readByte(addr));
            cycle();
        } else {
            doSBC16(readWord(addr));
            cycle();
            cycle();
        }
    }

    protected void doSBC8(int val) {
        int a = regA & 0xFF;
        val = val & 0xFF;
        int c = getFlag(FLAG_C) ? 1 : 0;
        int result;
        if (getFlag(FLAG_D)) {
            int d = (~val) & 0xFF;
            result = (a & 0x0F) + (d & 0x0F) + c;
            if (result <= 0x0F) result -= 0x06;
            c = result > 0x0F ? 1 : 0;
            result = (a & 0xF0) + (d & 0xF0) + (c << 4) + (result & 0x0F);
            setFlag(FLAG_V, (~(a ^ d) & (a ^ result) & 0x80) != 0);
            if (result <= 0xFF) result -= 0x60;
            setFlag(FLAG_C, result > 0xFF);
        } else {
            int notVal = (~val) & 0xFF;
            result = a + notVal + c;
            setFlag(FLAG_V, (~(a ^ notVal) & (a ^ result) & 0x80) != 0);
            setFlag(FLAG_C, result > 0xFF);
        }
        regA = (regA & 0xFF00) | (result & 0xFF);
        setNZ8(result & 0xFF);
    }

    protected void doSBC16(int val) {
        int a = regA & 0xFFFF;
        val = val & 0xFFFF;
        int c = getFlag(FLAG_C) ? 1 : 0;
        int result;
        if (getFlag(FLAG_D)) {
            int d = (~val) & 0xFFFF;
            result = (a & 0x000F) + (d & 0x000F) + c;
            if (result <= 0x000F) result -= 0x0006;
            c = result > 0x000F ? 1 : 0;
            result = (a & 0x00F0) + (d & 0x00F0) + (c << 4) + (result & 0x000F);
            if (result <= 0x00FF) result -= 0x0060;
            c = result > 0x00FF ? 1 : 0;
            result = (a & 0x0F00) + (d & 0x0F00) + (c << 8) + (result & 0x00FF);
            if (result <= 0x0FFF) result -= 0x0600;
            c = result > 0x0FFF ? 1 : 0;
            result = (a & 0xF000) + (d & 0xF000) + (c << 12) + (result & 0x0FFF);
            setFlag(FLAG_V, (~(a ^ d) & (a ^ result) & 0x8000) != 0);
            if (result <= 0xFFFF) result -= 0x6000;
            setFlag(FLAG_C, result > 0xFFFF);
        } else {
            int notVal = (~val) & 0xFFFF;
            result = a + notVal + c;
            setFlag(FLAG_V, (~(a ^ notVal) & (a ^ result) & 0x8000) != 0);
            setFlag(FLAG_C, result > 0xFFFF);
        }
        regA = result & 0xFFFF;
        setNZ16(regA);
    }

    // ==================== Logic Operations ====================

    protected void opAND(int addr) {
        if (is8bitA()) {
            regA = (regA & 0xFF00) | ((regA & readByte(addr)) & 0xFF);
            cycle();
            setNZ8(regA);
        } else {
            regA &= readWord(addr);
            cycle();
            cycle();
            setNZ16(regA);
        }
    }

    protected void opORA(int addr) {
        if (is8bitA()) {
            regA = (regA & 0xFF00) | ((regA | readByte(addr)) & 0xFF);
            cycle();
            setNZ8(regA);
        } else {
            regA |= readWord(addr);
            cycle();
            cycle();
            setNZ16(regA);
        }
    }

    protected void opEOR(int addr) {
        if (is8bitA()) {
            regA = (regA & 0xFF00) | ((regA ^ readByte(addr)) & 0xFF);
            cycle();
            setNZ8(regA);
        } else {
            regA ^= readWord(addr);
            cycle();
            cycle();
            setNZ16(regA);
        }
    }

    // ==================== Shift/Rotate ====================

    protected void opASL_A() {
        cycle();
        if (is8bitA()) {
            int a = regA & 0xFF;
            setFlag(FLAG_C, (a & 0x80) != 0);
            a = (a << 1) & 0xFF;
            regA = (regA & 0xFF00) | a;
            setNZ8(a);
        } else {
            setFlag(FLAG_C, (regA & 0x8000) != 0);
            regA = (regA << 1) & 0xFFFF;
            setNZ16(regA);
        }
    }

    protected void opASL(int addr) {
        cycle();
        if (is8bitA()) {
            int val = readByte(addr);
            cycle();
            setFlag(FLAG_C, (val & 0x80) != 0);
            val = (val << 1) & 0xFF;
            writeByte(addr, val);
            cycle();
            setNZ8(val);
        } else {
            int val = readWord(addr);
            cycle();
            cycle();
            setFlag(FLAG_C, (val & 0x8000) != 0);
            val = (val << 1) & 0xFFFF;
            writeWord(addr, val);
            cycle();
            cycle();
            setNZ16(val);
        }
    }

    protected void opLSR_A() {
        cycle();
        if (is8bitA()) {
            int a = regA & 0xFF;
            setFlag(FLAG_C, (a & 1) != 0);
            a >>= 1;
            regA = (regA & 0xFF00) | a;
            setNZ8(a);
        } else {
            setFlag(FLAG_C, (regA & 1) != 0);
            regA >>= 1;
            setNZ16(regA);
        }
    }

    protected void opLSR(int addr) {
        cycle();
        if (is8bitA()) {
            int val = readByte(addr);
            cycle();
            setFlag(FLAG_C, (val & 1) != 0);
            val >>= 1;
            writeByte(addr, val);
            cycle();
            setNZ8(val);
        } else {
            int val = readWord(addr);
            cycle();
            cycle();
            setFlag(FLAG_C, (val & 1) != 0);
            val >>= 1;
            writeWord(addr, val);
            cycle();
            cycle();
            setNZ16(val);
        }
    }

    protected void opROL_A() {
        cycle();
        boolean c = getFlag(FLAG_C);
        if (is8bitA()) {
            int a = regA & 0xFF;
            setFlag(FLAG_C, (a & 0x80) != 0);
            a = ((a << 1) | (c ? 1 : 0)) & 0xFF;
            regA = (regA & 0xFF00) | a;
            setNZ8(a);
        } else {
            setFlag(FLAG_C, (regA & 0x8000) != 0);
            regA = ((regA << 1) | (c ? 1 : 0)) & 0xFFFF;
            setNZ16(regA);
        }
    }

    protected void opROL(int addr) {
        cycle();
        boolean c = getFlag(FLAG_C);
        if (is8bitA()) {
            int val = readByte(addr);
            cycle();
            setFlag(FLAG_C, (val & 0x80) != 0);
            val = ((val << 1) | (c ? 1 : 0)) & 0xFF;
            writeByte(addr, val);
            cycle();
            setNZ8(val);
        } else {
            int val = readWord(addr);
            cycle();
            cycle();
            setFlag(FLAG_C, (val & 0x8000) != 0);
            val = ((val << 1) | (c ? 1 : 0)) & 0xFFFF;
            writeWord(addr, val);
            cycle();
            cycle();
            setNZ16(val);
        }
    }

    protected void opROR_A() {
        cycle();
        boolean c = getFlag(FLAG_C);
        if (is8bitA()) {
            int a = regA & 0xFF;
            setFlag(FLAG_C, (a & 1) != 0);
            a = (a >> 1) | (c ? 0x80 : 0);
            regA = (regA & 0xFF00) | a;
            setNZ8(a);
        } else {
            setFlag(FLAG_C, (regA & 1) != 0);
            regA = (regA >> 1) | (c ? 0x8000 : 0);
            setNZ16(regA);
        }
    }

    protected void opROR(int addr) {
        cycle();
        boolean c = getFlag(FLAG_C);
        if (is8bitA()) {
            int val = readByte(addr);
            cycle();
            setFlag(FLAG_C, (val & 1) != 0);
            val = (val >> 1) | (c ? 0x80 : 0);
            writeByte(addr, val);
            cycle();
            setNZ8(val);
        } else {
            int val = readWord(addr);
            cycle();
            cycle();
            setFlag(FLAG_C, (val & 1) != 0);
            val = (val >> 1) | (c ? 0x8000 : 0);
            writeWord(addr, val);
            cycle();
            cycle();
            setNZ16(val);
        }
    }

    // ==================== Branch ====================

    protected void opBranch(boolean cond) {
        int offset = (byte) fetch();
        if (cond) {
            cycle();
            int newPC = (regPC + offset) & 0xFFFF;
            if (emulationMode && ((newPC & 0xFF00) != (regPC & 0xFF00))) cycle();
            regPC = newPC;
        }
    }

    protected void opBRL() {
        int offset = (short) fetchWord();
        cycle();
        regPC = (regPC + offset) & 0xFFFF;
    }

    // ==================== BIT ====================

    protected void opBIT(int addr) {
        if (is8bitA()) {
            int val = readByte(addr);
            cycle();
            setFlag(FLAG_N, (val & 0x80) != 0);
            setFlag(FLAG_V, (val & 0x40) != 0);
            setFlag(FLAG_Z, ((regA & 0xFF) & val) == 0);
        } else {
            int val = readWord(addr);
            cycle();
            cycle();
            setFlag(FLAG_N, (val & 0x8000) != 0);
            setFlag(FLAG_V, (val & 0x4000) != 0);
            setFlag(FLAG_Z, (regA & val) == 0);
        }
    }

    // ==================== BRK / COP ====================

    protected void opBRK() {
        fetch();
        if (emulationMode) {
            push8((regPC >> 8) & 0xFF);
            push8(regPC & 0xFF);
            // FIX: Reference pushes P directly; in E-mode XF=1 so bit4=1 already
            push8(regP);
            setFlag(FLAG_I, true);
            setFlag(FLAG_D, false);
            regPBR = 0;
            int lo = readByte(0x00FFFE);
            cycle();
            int hi = readByte(0x00FFFF);
            cycle();
            regPC = lo | (hi << 8);
        } else {
            push8(regPBR);
            push8((regPC >> 8) & 0xFF);
            push8(regPC & 0xFF);
            push8(regP);
            setFlag(FLAG_I, true);
            setFlag(FLAG_D, false);
            regPBR = 0;
            int lo = readByte(0x00FFE6);
            cycle();
            int hi = readByte(0x00FFE7);
            cycle();
            regPC = lo | (hi << 8);
        }
    }

    protected void opCOP() {
        fetch();
        if (emulationMode) {
            push8((regPC >> 8) & 0xFF);
            push8(regPC & 0xFF);
            // FIX: Reference pushes P directly; in E-mode XF=1 so bit4=1 already
            push8(regP);
            setFlag(FLAG_I, true);
            setFlag(FLAG_D, false);
            regPBR = 0;
            int lo = readByte(0x00FFF4);
            cycle();
            int hi = readByte(0x00FFF5);
            cycle();
            regPC = lo | (hi << 8);
        } else {
            push8(regPBR);
            push8((regPC >> 8) & 0xFF);
            push8(regPC & 0xFF);
            push8(regP);
            setFlag(FLAG_I, true);
            setFlag(FLAG_D, false);
            regPBR = 0;
            int lo = readByte(0x00FFE4);
            cycle();
            int hi = readByte(0x00FFE5);
            cycle();
            regPC = lo | (hi << 8);
        }
    }

    // ==================== Compare ====================

    protected void opCMP(int addr) {
        if (is8bitA()) {
            int a = regA & 0xFF;
            int val = readByte(addr);
            cycle();
            setFlag(FLAG_C, a >= val);
            setNZ8((a - val) & 0xFF);
        } else {
            int val = readWord(addr);
            cycle();
            cycle();
            int a = regA & 0xFFFF;
            setFlag(FLAG_C, a >= val);
            setNZ16((a - val) & 0xFFFF);
        }
    }

    protected void opCPX(int addr) {
        if (is8bitXY()) {
            int x = regX & 0xFF;
            int val = readByte(addr);
            cycle();
            setFlag(FLAG_C, x >= val);
            setNZ8((x - val) & 0xFF);
        } else {
            int val = readWord(addr);
            cycle();
            cycle();
            int x = regX & 0xFFFF;
            setFlag(FLAG_C, x >= val);
            setNZ16((x - val) & 0xFFFF);
        }
    }

    protected void opCPY(int addr) {
        if (is8bitXY()) {
            int y = regY & 0xFF;
            int val = readByte(addr);
            cycle();
            setFlag(FLAG_C, y >= val);
            setNZ8((y - val) & 0xFF);
        } else {
            int val = readWord(addr);
            cycle();
            cycle();
            int y = regY & 0xFFFF;
            setFlag(FLAG_C, y >= val);
            setNZ16((y - val) & 0xFFFF);
        }
    }

    // ==================== INC / DEC ====================

    protected void opINC_A() {
        cycle();
        if (is8bitA()) {
            regA = (regA & 0xFF00) | ((regA + 1) & 0xFF);
            setNZ8(regA);
        } else {
            regA = (regA + 1) & 0xFFFF;
            setNZ16(regA);
        }
    }

    protected void opINC(int addr) {
        cycle();
        if (is8bitA()) {
            int val = readByte(addr);
            cycle();
            val = (val + 1) & 0xFF;
            writeByte(addr, val);
            cycle();
            setNZ8(val);
        } else {
            int val = readWord(addr);
            cycle();
            cycle();
            val = (val + 1) & 0xFFFF;
            writeWord(addr, val);
            cycle();
            cycle();
            setNZ16(val);
        }
    }

    protected void opDEC_A() {
        cycle();
        if (is8bitA()) {
            regA = (regA & 0xFF00) | ((regA - 1) & 0xFF);
            setNZ8(regA);
        } else {
            regA = (regA - 1) & 0xFFFF;
            setNZ16(regA);
        }
    }

    protected void opDEC(int addr) {
        cycle();
        if (is8bitA()) {
            int val = readByte(addr);
            cycle();
            val = (val - 1) & 0xFF;
            writeByte(addr, val);
            cycle();
            setNZ8(val);
        } else {
            int val = readWord(addr);
            cycle();
            cycle();
            val = (val - 1) & 0xFFFF;
            writeWord(addr, val);
            cycle();
            cycle();
            setNZ16(val);
        }
    }

    protected void opINX() {
        cycle();
        if (is8bitXY()) {
            regX = (regX + 1) & 0xFF;
            setNZ8(regX);
        } else {
            regX = (regX + 1) & 0xFFFF;
            setNZ16(regX);
        }
    }

    protected void opINY() {
        cycle();
        if (is8bitXY()) {
            regY = (regY + 1) & 0xFF;
            setNZ8(regY);
        } else {
            regY = (regY + 1) & 0xFFFF;
            setNZ16(regY);
        }
    }

    protected void opDEX() {
        cycle();
        if (is8bitXY()) {
            regX = (regX - 1) & 0xFF;
            setNZ8(regX);
        } else {
            regX = (regX - 1) & 0xFFFF;
            setNZ16(regX);
        }
    }

    protected void opDEY() {
        cycle();
        if (is8bitXY()) {
            regY = (regY - 1) & 0xFF;
            setNZ8(regY);
        } else {
            regY = (regY - 1) & 0xFFFF;
            setNZ16(regY);
        }
    }

    // ==================== Jump ====================

    protected void opJMP_ind() {
        int addr = fetchWord();
        int lo = readByte(addr & 0xFFFF);
        int hi = readByte((addr + 1) & 0xFFFF);
        regPC = lo | (hi << 8);
    }

    protected void opJMP_indX() {
        int addr = fetchWord();
        cycle();
        int eff = (regPBR << 16) | ((addr + regX) & 0xFFFF);
        int lo = readByte(eff);
        int hi = readByte((regPBR << 16) | ((eff + 1) & 0xFFFF));
        regPC = lo | (hi << 8);
    }

    protected void opJML() {
        int lo = fetchWord();
        int bank = fetch();
        regPBR = bank;
        regPC = lo;
    }

    protected void opJML_ind() {
        int addr = fetchWord();
        int lo = readByte(addr & 0xFFFF);
        int hi = readByte((addr + 1) & 0xFFFF);
        int bank = readByte((addr + 2) & 0xFFFF);
        regPC = lo | (hi << 8);
        regPBR = bank;
    }

    // ==================== JSR ====================

    protected void opJSR() {
        int addr = fetchWord();
        cycle();
        int retPC = (regPC - 1) & 0xFFFF;
        push8((retPC >> 8) & 0xFF);
        push8(retPC & 0xFF);
        regPC = addr;
    }

    // FIX: Use pushN8 instead of push8 to match reference (pushN = 16-bit stack wrap)
    protected void opJSR_indX() {
        int lo = fetch();
        pushN8((regPC >> 8) & 0xFF);
        pushN8(regPC & 0xFF);
        int hi = fetch();
        cycle();
        int eff = (regPBR << 16) | (((lo | (hi << 8)) + regX) & 0xFFFF);
        int newLo = readByte(eff);
        int newHi = readByte((regPBR << 16) | ((eff + 1) & 0xFFFF));
        regPC = newLo | (newHi << 8);
        if (emulationMode) regS = 0x0100 | (regS & 0xFF);
    }

    protected void opJSL() {
        int lo = fetch();
        int hi = fetch();
        pushN8(regPBR);
        cycle();
        int bank = fetch();
        int retPC = (regPC - 1) & 0xFFFF;
        pushN8((retPC >> 8) & 0xFF);
        pushN8(retPC & 0xFF);
        if (emulationMode) regS = 0x0100 | (regS & 0xFF);
        regPBR = bank;
        regPC = lo | (hi << 8);
    }

    // ==================== Load ====================

    protected void opLDA(int addr) {
        if (is8bitA()) {
            regA = (regA & 0xFF00) | readByte(addr);
            cycle();
            setNZ8(regA);
        } else {
            regA = readWord(addr);
            cycle();
            cycle();
            setNZ16(regA);
        }
    }

    protected void opLDX(int addr) {
        if (is8bitXY()) {
            regX = readByte(addr);
            cycle();
            setNZ8(regX);
        } else {
            regX = readWord(addr);
            cycle();
            cycle();
            setNZ16(regX);
        }
    }

    protected void opLDY(int addr) {
        if (is8bitXY()) {
            regY = readByte(addr);
            cycle();
            setNZ8(regY);
        } else {
            regY = readWord(addr);
            cycle();
            cycle();
            setNZ16(regY);
        }
    }

    // ==================== Store ====================

    protected void opSTA(int addr) {
        if (is8bitA()) {
            writeByte(addr, regA & 0xFF);
            cycle();
        } else {
            writeWord(addr, regA);
            cycle();
            cycle();
        }
    }

    protected void opSTX(int addr) {
        if (is8bitXY()) {
            writeByte(addr, regX & 0xFF);
            cycle();
        } else {
            writeWord(addr, regX);
            cycle();
            cycle();
        }
    }

    protected void opSTY(int addr) {
        if (is8bitXY()) {
            writeByte(addr, regY & 0xFF);
            cycle();
        } else {
            writeWord(addr, regY);
            cycle();
            cycle();
        }
    }

    protected void opSTZ(int addr) {
        if (is8bitA()) {
            writeByte(addr, 0);
            cycle();
        } else {
            writeWord(addr, 0);
            cycle();
            cycle();
        }
    }

    // ==================== Block Move ====================

    protected void opMVN() {
        int dstBank = fetch();
        int srcBank = fetch();
        regDBR = dstBank;
        // JGenesis keeps the normal index-register width semantics here:
        // with X set, MVN/MVP address and update only the low byte of X/Y.
        boolean idx8 = is8bitXY();
        int srcAddr = (srcBank << 16) | (idx8 ? (regX & 0xFF) : (regX & 0xFFFF));
        int dstAddr = (dstBank << 16) | (idx8 ? (regY & 0xFF) : (regY & 0xFFFF));
        int b = readByte(srcAddr);
        cycle();
        writeByte(dstAddr, b);
        cycle();
        if (idx8) {
            regX = (regX + 1) & 0xFF;
            regY = (regY + 1) & 0xFF;
        } else {
            regX = (regX + 1) & 0xFFFF;
            regY = (regY + 1) & 0xFFFF;
        }
        regA = (regA - 1) & 0xFFFF;
        cycle();
        cycle();
        if (regA != 0xFFFF) regPC = (regPC - 3) & 0xFFFF;
    }

    protected void opMVP() {
        int dstBank = fetch();
        int srcBank = fetch();
        regDBR = dstBank;
        boolean idx8 = is8bitXY();
        int srcAddr = (srcBank << 16) | (idx8 ? (regX & 0xFF) : (regX & 0xFFFF));
        int dstAddr = (dstBank << 16) | (idx8 ? (regY & 0xFF) : (regY & 0xFFFF));
        int b = readByte(srcAddr);
        cycle();
        writeByte(dstAddr, b);
        cycle();
        if (idx8) {
            regX = (regX - 1) & 0xFF;
            regY = (regY - 1) & 0xFF;
        } else {
            regX = (regX - 1) & 0xFFFF;
            regY = (regY - 1) & 0xFFFF;
        }
        regA = (regA - 1) & 0xFFFF;
        cycle();
        cycle();
        if (regA != 0xFFFF) regPC = (regPC - 3) & 0xFFFF;
    }

    // ==================== Push ====================

    protected void opPHA() {
        cycle();
        if (is8bitA()) push8(regA & 0xFF);
        else push16(regA);
    }

    protected void opPHB() {
        cycle();
        push8(regDBR);
    }

    protected void opPHD() {
        cycle();
        pushN8((regD >> 8) & 0xFF);
        pushN8(regD & 0xFF);
        if (emulationMode) regS = 0x0100 | (regS & 0xFF);
    }

    protected void opPHK() {
        cycle();
        push8(regPBR);
    }

    protected void opPHP() {
        cycle();
        push8(regP);
    }

    protected void opPHX() {
        cycle();
        if (is8bitXY()) push8(regX & 0xFF);
        else push16(regX);
    }

    protected void opPHY() {
        cycle();
        if (is8bitXY()) push8(regY & 0xFF);
        else push16(regY);
    }

    // ==================== Pull ====================

    protected void opPLA() {
        cycle();
        cycle();
        if (is8bitA()) {
            regA = (regA & 0xFF00) | pull8();
            setNZ8(regA);
        } else {
            regA = pull16();
            setNZ16(regA);
        }
    }

    protected void opPLB() {
        cycle();
        cycle();
        regDBR = pullN8();
        if (emulationMode) regS = 0x0100 | (regS & 0xFF);
        setNZ8(regDBR);
    }

    protected void opPLD() {
        cycle();
        cycle();
        int lo = pullN8();
        int hi = pullN8();
        regD = lo | (hi << 8);
        if (emulationMode) regS = 0x0100 | (regS & 0xFF);
        setNZ16(regD);
    }

    protected void opPLP() {
        cycle();
        cycle();
        regP = pull8();
        if (emulationMode) regP |= FLAG_M | FLAG_X;
        if ((regP & FLAG_X) != 0) {
            regX &= 0xFF;
            regY &= 0xFF;
        }
    }

    protected void opPLX() {
        cycle();
        cycle();
        if (is8bitXY()) {
            regX = pull8();
            setNZ8(regX);
        } else {
            regX = pull16();
            setNZ16(regX);
        }
    }

    protected void opPLY() {
        cycle();
        cycle();
        if (is8bitXY()) {
            regY = pull8();
            setNZ8(regY);
        } else {
            regY = pull16();
            setNZ16(regY);
        }
    }

    // ==================== PEA / PEI / PER ====================

    protected void opPEA() {
        int val = fetchWord();
        pushN8((val >> 8) & 0xFF);
        pushN8(val & 0xFF);
        if (emulationMode) regS = 0x0100 | (regS & 0xFF);
    }

    protected void opPEI() {
        int dp = fetch();
        if ((regD & 0xFF) != 0) cycle();
        int ptr = (regD + dp) & 0xFFFF;
        int lo = readByte(ptr);
        int hi = readByte((ptr + 1) & 0xFFFF);
        int val = lo | (hi << 8);
        pushN8((val >> 8) & 0xFF);
        pushN8(val & 0xFF);
        if (emulationMode) regS = 0x0100 | (regS & 0xFF);
    }

    protected void opPER() {
        int offset = (short) fetchWord();
        cycle();
        int val = (regPC + offset) & 0xFFFF;
        pushN8((val >> 8) & 0xFF);
        pushN8(val & 0xFF);
        if (emulationMode) regS = 0x0100 | (regS & 0xFF);
    }

    // ==================== REP / SEP ====================

    protected void opREP() {
        int bits = fetch();
        cycle();
        regP &= ~bits;
        if (emulationMode) regP |= FLAG_M | FLAG_X;
        if ((regP & FLAG_X) != 0) {
            regX &= 0xFF;
            regY &= 0xFF;
        }
    }

    protected void opSEP() {
        int bits = fetch();
        cycle();
        regP |= bits;
        if (emulationMode) regP |= FLAG_M | FLAG_X;
        if ((regP & FLAG_X) != 0) {
            regX &= 0xFF;
            regY &= 0xFF;
        }
    }

    // ==================== RTI / RTL / RTS ====================

    protected void opRTI() {
        cycle();
        cycle();
        regP = pull8();
        if (emulationMode) regP |= FLAG_M | FLAG_X;
        if ((regP & FLAG_X) != 0) {
            regX &= 0xFF;
            regY &= 0xFF;
        }
        int lo = pull8();
        int hi = pull8();
        regPC = lo | (hi << 8);
        if (!emulationMode) regPBR = pull8();
    }

    protected void opRTL() {
        cycle();
        cycle();
        int lo = pullN8();
        int hi = pullN8();
        int bank = pullN8();
        if (emulationMode) regS = 0x0100 | (regS & 0xFF);
        regPC = ((lo | (hi << 8)) + 1) & 0xFFFF;
        regPBR = bank;
    }

    protected void opRTS() {
        cycle();
        cycle();
        int lo = pull8();
        int hi = pull8();
        cycle();
        regPC = ((lo | (hi << 8)) + 1) & 0xFFFF;
    }

    // ==================== Transfers ====================

    protected void opTAX() {
        cycle();
        if (is8bitXY()) {
            regX = regA & 0xFF;
            setNZ8(regX);
        } else {
            regX = regA & 0xFFFF;
            setNZ16(regX);
        }
    }

    protected void opTAY() {
        cycle();
        if (is8bitXY()) {
            regY = regA & 0xFF;
            setNZ8(regY);
        } else {
            regY = regA & 0xFFFF;
            setNZ16(regY);
        }
    }

    protected void opTCD() {
        cycle();
        regD = regA & 0xFFFF;
        setNZ16(regD);
    }

    protected void opTCS() {
        cycle();
        if (emulationMode) regS = 0x0100 | (regA & 0xFF);
        else regS = regA & 0xFFFF;
    }

    protected void opTDC() {
        cycle();
        regA = regD & 0xFFFF;
        setNZ16(regA);
    }

    protected void opTSC() {
        cycle();
        regA = regS & 0xFFFF;
        setNZ16(regA);
    }

    protected void opTSX() {
        cycle();
        if (is8bitXY()) {
            regX = regS & 0xFF;
            setNZ8(regX);
        } else {
            regX = regS & 0xFFFF;
            setNZ16(regX);
        }
    }

    protected void opTXA() {
        cycle();
        if (is8bitA()) {
            regA = (regA & 0xFF00) | (regX & 0xFF);
            setNZ8(regA);
        } else {
            regA = regX & 0xFFFF;
            setNZ16(regA);
        }
    }

    protected void opTXS() {
        cycle();
        if (emulationMode) regS = 0x0100 | (regX & 0xFF);
        else regS = regX & 0xFFFF;
    }

    protected void opTXY() {
        cycle();
        if (is8bitXY()) {
            regY = regX & 0xFF;
            setNZ8(regY);
        } else {
            regY = regX & 0xFFFF;
            setNZ16(regY);
        }
    }

    protected void opTYA() {
        cycle();
        if (is8bitA()) {
            regA = (regA & 0xFF00) | (regY & 0xFF);
            setNZ8(regA);
        } else {
            regA = regY & 0xFFFF;
            setNZ16(regA);
        }
    }

    protected void opTYX() {
        cycle();
        if (is8bitXY()) {
            regX = regY & 0xFF;
            setNZ8(regX);
        } else {
            regX = regY & 0xFFFF;
            setNZ16(regX);
        }
    }

    // ==================== TRB / TSB ====================

    protected void opTRB(int addr) {
        cycle();
        if (is8bitA()) {
            int val = readByte(addr);
            cycle();
            setFlag(FLAG_Z, ((regA & 0xFF) & val) == 0);
            writeByte(addr, val & ~(regA & 0xFF));
            cycle();
        } else {
            int val = readWord(addr);
            cycle();
            cycle();
            setFlag(FLAG_Z, (regA & val) == 0);
            writeWord(addr, val & ~regA);
            cycle();
            cycle();
        }
    }

    protected void opTSB(int addr) {
        cycle();
        if (is8bitA()) {
            int val = readByte(addr);
            cycle();
            setFlag(FLAG_Z, ((regA & 0xFF) & val) == 0);
            writeByte(addr, val | (regA & 0xFF));
            cycle();
        } else {
            int val = readWord(addr);
            cycle();
            cycle();
            setFlag(FLAG_Z, (regA & val) == 0);
            writeWord(addr, val | regA);
            cycle();
            cycle();
        }
    }

    // ==================== XBA / XCE ====================

    protected void opXBA() {
        cycle();
        cycle();
        int lo = regA & 0xFF;
        int hi = (regA >> 8) & 0xFF;
        regA = (lo << 8) | hi;
        setNZ8(hi);
    }

    protected void opXCE() {
        cycle();
        boolean oldC = getFlag(FLAG_C);
        setFlag(FLAG_C, emulationMode);
        emulationMode = oldC;
        updateRegisterSizes();
    }

    // ==================== Interrupts ====================

    protected void handleNMI() {
        readByte((regPBR << 16) | regPC);
        cycle();
        if (emulationMode) {
            push8((regPC >> 8) & 0xFF);
            push8(regPC & 0xFF);
            push8(regP & ~0x10);
            setFlag(FLAG_I, true);
            setFlag(FLAG_D, false);
            regPBR = 0;
            int lo = readByte(0x00FFFA);
            cycle();
            int hi = readByte(0x00FFFB);
            cycle();
            regPC = lo | (hi << 8);
        } else {
            push8(regPBR);
            push8((regPC >> 8) & 0xFF);
            push8(regPC & 0xFF);
            push8(regP);
            setFlag(FLAG_I, true);
            setFlag(FLAG_D, false);
            regPBR = 0;
            int lo = readByte(0x00FFEA);
            cycle();
            int hi = readByte(0x00FFEB);
            cycle();
            regPC = lo | (hi << 8);
        }
    }

    protected void handleIRQ() {
        readByte((regPBR << 16) | regPC);
        cycle();
        if (emulationMode) {
            push8((regPC >> 8) & 0xFF);
            push8(regPC & 0xFF);
            push8(regP & ~0x10);
            setFlag(FLAG_I, true);
            setFlag(FLAG_D, false);
            regPBR = 0;
            int lo = readByte(0x00FFFE);
            cycle();
            int hi = readByte(0x00FFFF);
            cycle();
            regPC = lo | (hi << 8);
        } else {
            push8(regPBR);
            push8((regPC >> 8) & 0xFF);
            push8(regPC & 0xFF);
            push8(regP);
            setFlag(FLAG_I, true);
            setFlag(FLAG_D, false);
            regPBR = 0;
            int lo = readByte(0x00FFEE);
            cycle();
            int hi = readByte(0x00FFEF);
            cycle();
            regPC = lo | (hi << 8);
        }
    }

    public void triggerNMI() {
        nmiPending = true;
        waiState = false;
    }

    public void nmi() {
        handleNMI();
    }

    public void setIRQ(boolean state) {
        irqPending = state;
        if (state) waiState = false;
    }

    // ==================== Getters / Setters ====================

    public int getA() {
        return regA;
    }

    public int getX() {
        return regX;
    }

    public int getY() {
        return regY;
    }

    public int getS() {
        return regS;
    }

    public int getD() {
        return regD;
    }

    public int getDBR() {
        return regDBR;
    }

    public int getPBR() {
        return regPBR;
    }

    public int getP() {
        return regP;
    }

    public boolean isEmulationMode() {
        return emulationMode;
    }

    public void setA(int v) {
        regA = v & 0xFFFF;
    }

    public void setX(int v) {
        regX = v & (is8bitXY() ? 0xFF : 0xFFFF);
    }

    public void setY(int v) {
        regY = v & (is8bitXY() ? 0xFF : 0xFFFF);
    }

    public void setS(int v) {
        regS = v & 0xFFFF;
    }

    public void setD(int v) {
        regD = v & 0xFFFF;
    }

    public void setDBR(int v) {
        regDBR = v & 0xFF;
    }

    public void setPBR(int v) {
        regPBR = v & 0xFF;
    }

    public void setP(int v) {
        regP = v & 0xFF;
        if (emulationMode) regP |= FLAG_M | FLAG_X;
        if ((regP & FLAG_X) != 0) {
            regX &= 0xFF;
            regY &= 0xFF;
        }
    }

    @Override
    public String getState() {
        return String.format(
                "A=%04X X=%04X Y=%04X S=%04X D=%04X PC=%02X:%04X DB=%02X P=%02X"
                        + "[%s%s%s%s%s%s%s%s]%s",
                regA,
                regX,
                regY,
                regS,
                regD,
                regPBR,
                regPC,
                regDBR,
                regP,
                getFlag(FLAG_N) ? "N" : "n",
                getFlag(FLAG_V) ? "V" : "v",
                is8bitA() ? "M" : "m",
                is8bitXY() ? "X" : "x",
                getFlag(FLAG_D) ? "D" : "d",
                getFlag(FLAG_I) ? "I" : "i",
                getFlag(FLAG_Z) ? "Z" : "z",
                getFlag(FLAG_C) ? "C" : "c",
                emulationMode ? " EMU" : " NAT");
    }

    protected static final Register[] REGISTERS = {
        new Register("Flags", 8, "NVMXdIZC"),
        new Register("A", 16),
        new Register("DBR", 8, 1),
        new Register("X", 16),
        new Register("PBR", 8, 1),
        new Register("Y", 16),
        new Register("D", 16, 1),
        new Register("S", 16),
        new Register("P", 8, 1),
        new Register("PC", 16),
        new Register("Mode", 8, 1)
    };

    @Override
    public Register[] getRegisters() {
        return REGISTERS;
    }

    @Override
    public int getRegisterValue(int index) {
        switch (index) {
            case 0:
                return regP;
            case 1:
                return regA;
            case 2:
                return regDBR;
            case 3:
                return regX;
            case 4:
                return regPBR;
            case 5:
                return regY;
            case 6:
                return regD;
            case 7:
                return regS;
            case 8:
                return regP;
            case 9:
                return regPC;
            case 10:
                return emulationMode ? 1 : 0;
            default:
                return 0;
        }
    }
}
