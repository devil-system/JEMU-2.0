/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Motorola 6809/6809E Processor Emulation Corrected version based on DCMOTO
 *               reference implementation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import jemu.core.device.*;

/**
 * Motorola 6809/6809E Processor Emulation
 *
 * <p>Corrected version based on DCMOTO reference implementation
 */
public class MC6809 extends Processor {

    // 8-bit register indices
    public static final int A = 0;
    public static final int B = 1;
    public static final int DP = 2;
    public static final int CC = 3;

    // 16-bit register indices (for EXG/TFR)
    public static final int REG_D = 0;
    public static final int REG_X = 1;
    public static final int REG_Y = 2;
    public static final int REG_U = 3;
    public static final int REG_S = 4;
    public static final int REG_PC = 5;

    // CC Flag bits
    public static final int CC_C = 0x01;
    public static final int CC_V = 0x02;
    public static final int CC_Z = 0x04;
    public static final int CC_N = 0x08;
    public static final int CC_I = 0x10;
    public static final int CC_H = 0x20;
    public static final int CC_F = 0x40;
    public static final int CC_E = 0x80;

    // 8-bit registers
    protected int regA = 0;
    protected int regB = 0;
    protected int regDP = 0;
    protected int regCC = 0;

    // 16-bit registers
    protected int regX = 0;
    protected int regY = 0;
    protected int regU = 0;
    protected int regS = 0;
    protected int regPC = 0;

    // Fast CC bits (for lazy evaluation)
    protected int res = 0;
    protected int m1 = 0;
    protected int m2 = 0;
    protected int sign = 0;
    protected int ovfl = 0;
    protected int h1 = 0;
    protected int h2 = 0;
    protected int ccrest = 0;

    // Wait state
    protected boolean wait = false;

    // Cycle counter for this instruction
    protected int cl = 0;

    // Peripheral handler for SWI2 traps (set by computer, e.g. TO8)
    protected PeriphHandler periphHandler = null;

    // When true: SWI/SWI2/SWI3 are standard MC6809 vector traps
    // (complete E-frame, vector from $FFFA/$FFF4/$FFF2) and 0x02 is treated as
    // a 2-byte undocumented no-op. When false (default): TO8 conventions
    // (SWI2 = 0x02 + RTS sequence, SWI = full register dump).
    protected boolean vectorTraps = false;

    // Reset state (default matches the original reset behavior: S=$8000)
    protected int resetStack = 0x8000;
    protected int resetCC = 0x00;

    /** Interface for handling SWI2 BIOS traps */
    public interface PeriphHandler {
        /**
         * Handle a peripheral call at the given PC address.
         *
         * @param pc The address where the SWI2 (0x02) opcode was found
         * @param cpu Reference to the CPU for register access
         * @return result value (used by some routines, -1 if not handled)
         */
        int periph(int pc, MC6809 cpu);
    }

    /**
     * Select standard MC6809 software interrupt behavior (SWI=0x3F, SWI2=0x10 3F, SWI3=0x11 3F as
     * vector traps). Used by the TRS-80 Color Computer.
     */
    public void setVectorTraps(boolean value) {
        vectorTraps = value;
    }

    /** Set the register values used by reset() (stack pointer and CC). */
    public void setResetState(int stack, int cc) {
        resetStack = stack & 0xFFFF;
        resetCC = cc & 0xFF;
    }

    public MC6809(long cyclesPerSecond) {
        super("Motorola 6809", cyclesPerSecond);
    }

    /** Set the peripheral handler for SWI2 BIOS traps */
    public void setPeriphHandler(PeriphHandler handler) {
        this.periphHandler = handler;
    }

    @Override
    public void reset() {
        super.reset();

        regPC = (readByte(0xFFFE) << 8) | readByte(0xFFFF);
        regDP = 0x00;
        regS = resetStack;
        regCC = resetCC;
        setCC(regCC);

        regA = regB = 0;
        regX = regY = regU = 0;

        wait = false;
        cl = 0;
    }

    @Override
    public void cycle() {
        super.cycle();
    }

    @Override
    public void step() {
        if (wait) {
            cycle();
            return;
        }

        cl = 0;
        int opcode = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        executeOpcode(opcode);

        cycle(cl);
    }

    @Override
    public void stepOver() {
        int opcode = readByte(regPC);

        switch (opcode) {
            case 0x8D: // BSR
                runTo((regPC + 2) & 0xFFFF);
                break;
            case 0x17: // LBSR
                runTo((regPC + 3) & 0xFFFF);
                break;
            case 0x9D: // JSR direct
                runTo((regPC + 2) & 0xFFFF);
                break;
            case 0xAD: // JSR indexed
                runTo((regPC + getIndexedLength()) & 0xFFFF);
                break;
            case 0xBD: // JSR extended
                runTo((regPC + 3) & 0xFFFF);
                break;
            default:
                step();
                break;
        }
    }

    protected int getIndexedLength() {
        int postbyte = readByte(regPC + 1);

        if ((postbyte & 0x80) == 0) {
            return 2;
        }

        switch (postbyte & 0x1F) {
            case 0x08:
            case 0x0C:
            case 0x18:
            case 0x1C:
                return 3;
            case 0x09:
            case 0x0D:
            case 0x19:
            case 0x1D:
            case 0x1F:
                return 4;
            default:
                return 2;
        }
    }

    // ========================================================================
    // D Register helpers
    // ========================================================================
    protected int getD() {
        return (regA << 8) | regB;
    }

    protected void setD(int value) {
        regA = (value >> 8) & 0xFF;
        regB = value & 0xFF;
    }

    // ========================================================================
    // CC Register - Lazy Evaluation
    // ========================================================================
    protected int getCC() {
        if ((res & 0xFF) == 0) {
            regCC =
                    ((((h1 & 15) + (h2 & 15)) & 16) << 1)
                            | ((sign & 0x80) >> 4)
                            | (4)
                            | ((((~(m1 ^ m2)) & (m1 ^ ovfl)) & 0x80) >> 6)
                            | ((res & 0x100) >> 8)
                            | ccrest;
        } else {
            regCC =
                    ((((h1 & 15) + (h2 & 15)) & 16) << 1)
                            | ((sign & 0x80) >> 4)
                            | ((((~(m1 ^ m2)) & (m1 ^ ovfl)) & 0x80) >> 6)
                            | ((res & 0x100) >> 8)
                            | ccrest;
        }
        return regCC;
    }

    public void setCC(int value) {
        m1 = m2 = 0;
        res = ((value & 1) << 8) | (4 - (value & 4));
        ovfl = (value & 2) << 6;
        sign = (value & 8) << 4;
        h1 = h2 = (value & 32) >> 2;
        ccrest = value & 0xD0;
    }

    // ========================================================================
    // Sign Extension helpers
    // ========================================================================
    protected int signedChar(int v) {
        return (byte) v;
    }

    protected int signed16bits(int v) {
        if ((v & 0x8000) == 0) {
            return v & 0xFFFF;
        }
        return v | (~0xFFFF);
    }

    // ========================================================================
    // Addressing Modes
    // ========================================================================
    protected int IMMED8() {
        int addr = regPC;
        regPC = (regPC + 1) & 0xFFFF;
        return addr;
    }

    protected int IMMED16() {
        int addr = regPC;
        regPC = (regPC + 2) & 0xFFFF;
        return addr;
    }

    protected int DIRECT() {
        int addr = (regDP << 8) | readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        return addr;
    }

    protected int EXTENDED() {
        int addr = (readByte(regPC) << 8);
        regPC = (regPC + 1) & 0xFFFF;
        addr |= readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        return addr;
    }

    protected int INDEXED() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;

        if (m < 0x80) {
            // 5-bit signed offset (-16 .. +15) relative to an index register.
            // Bit 4 is the sign; if set, the offset is negative (in range -16 to -1).
            int delta;
            if ((m & 0x10) != 0) {
                delta = (m & 0x1F) | 0xFFFFFFE0; // sign-extend bit 4 to full int
            } else {
                delta = m & 0x1F;
            }
            int reg = getIndexReg(m);
            cl++;
            return (reg + delta) & 0xFFFF;
        }

        int addr;
        int m2val;

        switch (m) {
            case 0x80:
                addr = regX;
                regX = (regX + 1) & 0xFFFF;
                cl += 2;
                return addr;
            case 0x81:
                addr = regX;
                regX = (regX + 2) & 0xFFFF;
                cl += 3;
                return addr;
            case 0x82:
                regX = (regX - 1) & 0xFFFF;
                cl += 2;
                return regX;
            case 0x83:
                regX = (regX - 2) & 0xFFFF;
                cl += 3;
                return regX;
            case 0x84:
                return regX;
            case 0x85:
                cl++;
                return (regX + signedChar(regB)) & 0xFFFF;
            case 0x86:
                cl++;
                return (regX + signedChar(regA)) & 0xFFFF;
            case 0x88:
                m2val = readByte(regPC);
                regPC = (regPC + 1) & 0xFFFF;
                cl++;
                return (regX + signedChar(m2val)) & 0xFFFF;
            case 0x89:
                m2val = (readByte(regPC) << 8) | readByte(regPC + 1);
                regPC = (regPC + 2) & 0xFFFF;
                cl += 4;
                return (regX + signed16bits(m2val)) & 0xFFFF;
            case 0x8B:
                cl += 4;
                return (regX + signed16bits(getD())) & 0xFFFF;

            case 0x8C:
            case 0xAC:
            case 0xCC:
            case 0xEC:
                m2val = readByte(regPC);
                regPC = (regPC + 1) & 0xFFFF;
                cl++;
                return (regPC + signedChar(m2val)) & 0xFFFF;
            case 0x8D:
            case 0xAD:
            case 0xCD:
            case 0xED:
                m2val = (readByte(regPC) << 8) | readByte(regPC + 1);
                regPC = (regPC + 2) & 0xFFFF;
                cl += 5;
                return (regPC + signed16bits(m2val)) & 0xFFFF;

            case 0x91:
                addr = (readByte(regX) << 8) | readByte(regX + 1);
                regX = (regX + 2) & 0xFFFF;
                cl += 6;
                return addr;
            case 0x93:
                regX = (regX - 2) & 0xFFFF;
                addr = (readByte(regX) << 8) | readByte(regX + 1);
                cl += 6;
                return addr;
            case 0x94:
                addr = (readByte(regX) << 8) | readByte(regX + 1);
                cl += 3;
                return addr;
            case 0x95:
                addr = (regX + signedChar(regB)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 4;
                return addr;
            case 0x96:
                addr = (regX + signedChar(regA)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 4;
                return addr;
            case 0x98:
                m2val = readByte(regPC);
                regPC = (regPC + 1) & 0xFFFF;
                addr = (regX + signedChar(m2val)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 4;
                return addr;
            case 0x99:
                m2val = (readByte(regPC) << 8) | readByte(regPC + 1);
                regPC = (regPC + 2) & 0xFFFF;
                addr = (regX + signed16bits(m2val)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 7;
                return addr;
            case 0x9B:
                addr = (regX + signed16bits(getD())) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 7;
                return addr;

            case 0x9C:
            case 0xBC:
            case 0xDC:
            case 0xFC:
                m2val = readByte(regPC);
                regPC = (regPC + 1) & 0xFFFF;
                addr = (regPC + signedChar(m2val)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 4;
                return addr;
            case 0x9D:
            case 0xBD:
            case 0xDD:
            case 0xFD:
                m2val = (readByte(regPC) << 8) | readByte(regPC + 1);
                regPC = (regPC + 2) & 0xFFFF;
                addr = (regPC + signed16bits(m2val)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 8;
                return addr;

            case 0x9F:
            case 0xBF:
            case 0xDF:
            case 0xFF:
                // Extended indirect: operand is at [EA], where EA is the
                // two bytes that follow the postbyte. INDEXED() has already
                // consumed the postbyte itself, so regPC points at the EA.
                int eahi = readByte(regPC);
                int ealo = readByte(regPC + 1);
                int eaddr = (eahi << 8) | ealo;
                regPC = (regPC + 2) & 0xFFFF;
                addr = (readByte(eaddr) << 8) | readByte(eaddr + 1);
                cl += 5;
                return addr;

            case 0xA0:
                addr = regY;
                regY = (regY + 1) & 0xFFFF;
                cl += 2;
                return addr;
            case 0xA1:
                addr = regY;
                regY = (regY + 2) & 0xFFFF;
                cl += 3;
                return addr;
            case 0xA2:
                regY = (regY - 1) & 0xFFFF;
                cl += 2;
                return regY;
            case 0xA3:
                regY = (regY - 2) & 0xFFFF;
                cl += 3;
                return regY;
            case 0xA4:
                return regY;
            case 0xA5:
                cl++;
                return (regY + signedChar(regB)) & 0xFFFF;
            case 0xA6:
                cl++;
                return (regY + signedChar(regA)) & 0xFFFF;
            case 0xA8:
                m2val = readByte(regPC);
                regPC = (regPC + 1) & 0xFFFF;
                cl++;
                return (regY + signedChar(m2val)) & 0xFFFF;
            case 0xA9:
                m2val = (readByte(regPC) << 8) | readByte(regPC + 1);
                regPC = (regPC + 2) & 0xFFFF;
                cl += 4;
                return (regY + signed16bits(m2val)) & 0xFFFF;
            case 0xAB:
                cl += 4;
                return (regY + signed16bits(getD())) & 0xFFFF;

            case 0xB1:
                addr = (readByte(regY) << 8) | readByte(regY + 1);
                regY = (regY + 2) & 0xFFFF;
                cl += 6;
                return addr;
            case 0xB3:
                regY = (regY - 2) & 0xFFFF;
                addr = (readByte(regY) << 8) | readByte(regY + 1);
                cl += 6;
                return addr;
            case 0xB4:
                addr = (readByte(regY) << 8) | readByte(regY + 1);
                cl += 3;
                return addr;
            case 0xB5:
                addr = (regY + signedChar(regB)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 4;
                return addr;
            case 0xB6:
                addr = (regY + signedChar(regA)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 4;
                return addr;
            case 0xB8:
                m2val = readByte(regPC);
                regPC = (regPC + 1) & 0xFFFF;
                addr = (regY + signedChar(m2val)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 4;
                return addr;
            case 0xB9:
                m2val = (readByte(regPC) << 8) | readByte(regPC + 1);
                regPC = (regPC + 2) & 0xFFFF;
                addr = (regY + signed16bits(m2val)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 7;
                return addr;
            case 0xBB:
                addr = (regY + signed16bits(getD())) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 7;
                return addr;

            case 0xC0:
                addr = regU;
                regU = (regU + 1) & 0xFFFF;
                cl += 2;
                return addr;
            case 0xC1:
                addr = regU;
                regU = (regU + 2) & 0xFFFF;
                cl += 3;
                return addr;
            case 0xC2:
                regU = (regU - 1) & 0xFFFF;
                cl += 2;
                return regU;
            case 0xC3:
                regU = (regU - 2) & 0xFFFF;
                cl += 3;
                return regU;
            case 0xC4:
                return regU;
            case 0xC5:
                cl++;
                return (regU + signedChar(regB)) & 0xFFFF;
            case 0xC6:
                cl++;
                return (regU + signedChar(regA)) & 0xFFFF;
            case 0xC8:
                m2val = readByte(regPC);
                regPC = (regPC + 1) & 0xFFFF;
                cl++;
                return (regU + signedChar(m2val)) & 0xFFFF;
            case 0xC9:
                m2val = (readByte(regPC) << 8) | readByte(regPC + 1);
                regPC = (regPC + 2) & 0xFFFF;
                cl += 4;
                return (regU + signed16bits(m2val)) & 0xFFFF;
            case 0xCB:
                cl += 4;
                return (regU + signed16bits(getD())) & 0xFFFF;

            case 0xD1:
                addr = (readByte(regU) << 8) | readByte(regU + 1);
                regU = (regU + 2) & 0xFFFF;
                cl += 6;
                return addr;
            case 0xD3:
                regU = (regU - 2) & 0xFFFF;
                addr = (readByte(regU) << 8) | readByte(regU + 1);
                cl += 6;
                return addr;
            case 0xD4:
                addr = (readByte(regU) << 8) | readByte(regU + 1);
                cl += 3;
                return addr;
            case 0xD5:
                addr = (regU + signedChar(regB)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 4;
                return addr;
            case 0xD6:
                addr = (regU + signedChar(regA)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 4;
                return addr;
            case 0xD8:
                m2val = readByte(regPC);
                regPC = (regPC + 1) & 0xFFFF;
                addr = (regU + signedChar(m2val)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 4;
                return addr;
            case 0xD9:
                m2val = (readByte(regPC) << 8) | readByte(regPC + 1);
                regPC = (regPC + 2) & 0xFFFF;
                addr = (regU + signed16bits(m2val)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 7;
                return addr;
            case 0xDB:
                addr = (regU + signed16bits(getD())) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 7;
                return addr;

            case 0xE0:
                addr = regS;
                regS = (regS + 1) & 0xFFFF;
                cl += 2;
                return addr;
            case 0xE1:
                addr = regS;
                regS = (regS + 2) & 0xFFFF;
                cl += 3;
                return addr;
            case 0xE2:
                regS = (regS - 1) & 0xFFFF;
                cl += 2;
                return regS;
            case 0xE3:
                regS = (regS - 2) & 0xFFFF;
                cl += 3;
                return regS;
            case 0xE4:
                return regS;
            case 0xE5:
                cl++;
                return (regS + signedChar(regB)) & 0xFFFF;
            case 0xE6:
                cl++;
                return (regS + signedChar(regA)) & 0xFFFF;
            case 0xE8:
                m2val = readByte(regPC);
                regPC = (regPC + 1) & 0xFFFF;
                cl++;
                return (regS + signedChar(m2val)) & 0xFFFF;
            case 0xE9:
                m2val = (readByte(regPC) << 8) | readByte(regPC + 1);
                regPC = (regPC + 2) & 0xFFFF;
                cl += 4;
                return (regS + signed16bits(m2val)) & 0xFFFF;
            case 0xEB:
                cl += 4;
                return (regS + signed16bits(getD())) & 0xFFFF;

            case 0xF1:
                addr = (readByte(regS) << 8) | readByte(regS + 1);
                regS = (regS + 2) & 0xFFFF;
                cl += 6;
                return addr;
            case 0xF3:
                regS = (regS - 2) & 0xFFFF;
                addr = (readByte(regS) << 8) | readByte(regS + 1);
                cl += 6;
                return addr;
            case 0xF4:
                addr = (readByte(regS) << 8) | readByte(regS + 1);
                cl += 3;
                return addr;
            case 0xF5:
                addr = (regS + signedChar(regB)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 4;
                return addr;
            case 0xF6:
                addr = (regS + signedChar(regA)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 4;
                return addr;
            case 0xF8:
                m2val = readByte(regPC);
                regPC = (regPC + 1) & 0xFFFF;
                addr = (regS + signedChar(m2val)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 4;
                return addr;
            case 0xF9:
                m2val = (readByte(regPC) << 8) | readByte(regPC + 1);
                regPC = (regPC + 2) & 0xFFFF;
                addr = (regS + signed16bits(m2val)) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 7;
                return addr;
            case 0xFB:
                addr = (regS + signed16bits(getD())) & 0xFFFF;
                addr = (readByte(addr) << 8) | readByte(addr + 1);
                cl += 7;
                return addr;

            default:
                return 0;
        }
    }

    protected int getIndexReg(int postbyte) {
        switch (postbyte & 0x60) {
            case 0x00:
                return regX;
            case 0x20:
                return regY;
            case 0x40:
                return regU;
            case 0x60:
                return regS;
            default:
                return 0;
        }
    }

    // ========================================================================
    // Load Instructions
    // ========================================================================
    protected int LD8(int addr, int cycles) {
        sign = readByte(addr);
        m1 = ovfl;
        res = (res & 0x100) | sign;
        cl += cycles;
        return sign;
    }

    protected int LD16(int addr, int cycles) {
        int value = ((readByte(addr) << 8) | readByte(addr + 1)) & 0xFFFF;
        m1 = ovfl;
        sign = value >> 8;
        res = (res & 0x100) | ((sign | value) & 0xFF);
        cl += cycles;
        return value;
    }

    // ========================================================================
    // Store Instructions
    // ========================================================================
    protected void ST8(int value, int addr, int cycles) {
        writeByte(addr, value);
        m1 = ovfl;
        sign = value;
        res = (res & 0x100) | sign;
        cl += cycles;
    }

    protected void ST16(int value, int addr, int cycles) {
        writeByte(addr, value >> 8);
        writeByte(addr + 1, value & 0xFF);
        m1 = ovfl;
        m2 = 0x80;
        sign = value >> 8;
        res = (res & 0x100) | ((sign | value) & 0xFF);
        cl += cycles;
    }

    // ========================================================================
    // LEA Instructions
    // ========================================================================
    protected int LEA() {
        int addr = INDEXED();
        res = (res & 0x100) | ((addr | (addr >> 8)) & 0xFF);
        cl += 4;
        return addr;
    }

    // ========================================================================
    // CLR Instructions
    // ========================================================================
    protected void CLR(int addr, int cycles) {
        writeByte(addr, 0);
        m1 = ~m2;
        sign = res = 0;
        cl += cycles;
    }

    // ========================================================================
    // EXG/TFR Instructions
    // ========================================================================
    protected void EXG() {
        int postbyte = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;

        int r1 = (postbyte >> 4) & 0x0F;
        int r2 = postbyte & 0x0F;

        int k = getRegValue(r1);
        int l = getRegValue(r2);

        setRegValue(r1, l);
        setRegValue(r2, k);

        cl += 8;
    }

    protected void TFR() {
        int postbyte = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;

        int r1 = (postbyte >> 4) & 0x0F;
        int r2 = postbyte & 0x0F;

        int k = getRegValue(r1);
        setRegValue(r2, k);

        cl += 6;
    }

    protected int getRegValue(int reg) {
        switch (reg) {
            case 0x00:
                return getD();
            case 0x01:
                return regX;
            case 0x02:
                return regY;
            case 0x03:
                return regU;
            case 0x04:
                return regS;
            case 0x05:
                return regPC;
            case 0x08:
                return regA;
            case 0x09:
                return regB;
            case 0x0A:
                return getCC();
            case 0x0B:
                return regDP;
            default:
                return getCC();
        }
    }

    protected void setRegValue(int reg, int value) {
        switch (reg) {
            case 0x00:
                setD(value);
                break;
            case 0x01:
                regX = value & 0xFFFF;
                break;
            case 0x02:
                regY = value & 0xFFFF;
                break;
            case 0x03:
                regU = value & 0xFFFF;
                break;
            case 0x04:
                regS = value & 0xFFFF;
                break;
            case 0x05:
                regPC = value & 0xFFFF;
                break;
            case 0x08:
                regA = value & 0xFF;
                break;
            case 0x09:
                regB = value & 0xFF;
                break;
            case 0x0A:
                setCC(value & 0xFF);
                break;
            case 0x0B:
                regDP = value & 0xFF;
                break;
            default:
                setCC(value & 0xFF);
                break;
        }
    }

    // ========================================================================
    // Stack Instructions
    // ========================================================================
    protected void PSHS() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;

        if ((m & 0x80) != 0) {
            regS = (regS - 1) & 0xFFFF;
            writeByte(regS, regPC & 0xFF);
            regS = (regS - 1) & 0xFFFF;
            writeByte(regS, regPC >> 8);
            cl += 2;
        }
        if ((m & 0x40) != 0) {
            regS = (regS - 1) & 0xFFFF;
            writeByte(regS, regU & 0xFF);
            regS = (regS - 1) & 0xFFFF;
            writeByte(regS, regU >> 8);
            cl += 2;
        }
        if ((m & 0x20) != 0) {
            regS = (regS - 1) & 0xFFFF;
            writeByte(regS, regY & 0xFF);
            regS = (regS - 1) & 0xFFFF;
            writeByte(regS, regY >> 8);
            cl += 2;
        }
        if ((m & 0x10) != 0) {
            regS = (regS - 1) & 0xFFFF;
            writeByte(regS, regX & 0xFF);
            regS = (regS - 1) & 0xFFFF;
            writeByte(regS, regX >> 8);
            cl += 2;
        }
        if ((m & 0x08) != 0) {
            regS = (regS - 1) & 0xFFFF;
            writeByte(regS, regDP);
            cl++;
        }
        if ((m & 0x04) != 0) {
            regS = (regS - 1) & 0xFFFF;
            writeByte(regS, regB);
            cl++;
        }
        if ((m & 0x02) != 0) {
            regS = (regS - 1) & 0xFFFF;
            writeByte(regS, regA);
            cl++;
        }
        if ((m & 0x01) != 0) {
            regS = (regS - 1) & 0xFFFF;
            getCC();
            writeByte(regS, regCC);
            cl++;
        }
        cl += 5;
    }

    protected void PSHU() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;

        if ((m & 0x80) != 0) {
            regU = (regU - 1) & 0xFFFF;
            writeByte(regU, regPC & 0xFF);
            regU = (regU - 1) & 0xFFFF;
            writeByte(regU, regPC >> 8);
            cl += 2;
        }
        if ((m & 0x40) != 0) {
            regU = (regU - 1) & 0xFFFF;
            writeByte(regU, regS & 0xFF);
            regU = (regU - 1) & 0xFFFF;
            writeByte(regU, regS >> 8);
            cl += 2;
        }
        if ((m & 0x20) != 0) {
            regU = (regU - 1) & 0xFFFF;
            writeByte(regU, regY & 0xFF);
            regU = (regU - 1) & 0xFFFF;
            writeByte(regU, regY >> 8);
            cl += 2;
        }
        if ((m & 0x10) != 0) {
            regU = (regU - 1) & 0xFFFF;
            writeByte(regU, regX & 0xFF);
            regU = (regU - 1) & 0xFFFF;
            writeByte(regU, regX >> 8);
            cl += 2;
        }
        if ((m & 0x08) != 0) {
            regU = (regU - 1) & 0xFFFF;
            writeByte(regU, regDP);
            cl++;
        }
        if ((m & 0x04) != 0) {
            regU = (regU - 1) & 0xFFFF;
            writeByte(regU, regB);
            cl++;
        }
        if ((m & 0x02) != 0) {
            regU = (regU - 1) & 0xFFFF;
            writeByte(regU, regA);
            cl++;
        }
        if ((m & 0x01) != 0) {
            regU = (regU - 1) & 0xFFFF;
            getCC();
            writeByte(regU, regCC);
            cl++;
        }
        cl += 5;
    }

    protected void PULS() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;

        if ((m & 0x01) != 0) {
            regCC = readByte(regS);
            setCC(regCC);
            regS = (regS + 1) & 0xFFFF;
            cl++;
        }
        if ((m & 0x02) != 0) {
            regA = readByte(regS);
            regS = (regS + 1) & 0xFFFF;
            cl++;
        }
        if ((m & 0x04) != 0) {
            regB = readByte(regS);
            regS = (regS + 1) & 0xFFFF;
            cl++;
        }
        if ((m & 0x08) != 0) {
            regDP = readByte(regS);
            regS = (regS + 1) & 0xFFFF;
            cl++;
        }
        if ((m & 0x10) != 0) {
            regX = (readByte(regS) << 8) | readByte(regS + 1);
            regS = (regS + 2) & 0xFFFF;
            cl += 2;
        }
        if ((m & 0x20) != 0) {
            regY = (readByte(regS) << 8) | readByte(regS + 1);
            regS = (regS + 2) & 0xFFFF;
            cl += 2;
        }
        if ((m & 0x40) != 0) {
            regU = (readByte(regS) << 8) | readByte(regS + 1);
            regS = (regS + 2) & 0xFFFF;
            cl += 2;
        }
        if ((m & 0x80) != 0) {
            regPC = (readByte(regS) << 8) | readByte(regS + 1);
            regS = (regS + 2) & 0xFFFF;
            cl += 2;
        }
        cl += 5;
    }

    protected void PULU() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;

        if ((m & 0x01) != 0) {
            regCC = readByte(regU);
            setCC(regCC);
            regU = (regU + 1) & 0xFFFF;
            cl++;
        }
        if ((m & 0x02) != 0) {
            regA = readByte(regU);
            regU = (regU + 1) & 0xFFFF;
            cl++;
        }
        if ((m & 0x04) != 0) {
            regB = readByte(regU);
            regU = (regU + 1) & 0xFFFF;
            cl++;
        }
        if ((m & 0x08) != 0) {
            regDP = readByte(regU);
            regU = (regU + 1) & 0xFFFF;
            cl++;
        }
        if ((m & 0x10) != 0) {
            regX = (readByte(regU) << 8) | readByte(regU + 1);
            regU = (regU + 2) & 0xFFFF;
            cl += 2;
        }
        if ((m & 0x20) != 0) {
            regY = (readByte(regU) << 8) | readByte(regU + 1);
            regU = (regU + 2) & 0xFFFF;
            cl += 2;
        }
        if ((m & 0x40) != 0) {
            regS = (readByte(regU) << 8) | readByte(regU + 1);
            regU = (regU + 2) & 0xFFFF;
            cl += 2;
        }
        if ((m & 0x80) != 0) {
            regPC = (readByte(regU) << 8) | readByte(regU + 1);
            regU = (regU + 2) & 0xFFFF;
            cl += 2;
        }
        cl += 5;
    }

    // ========================================================================
    // INC/DEC Instructions
    // ========================================================================
    protected void INCA() {
        m1 = regA;
        m2 = 0;
        regA = (regA + 1) & 0xFF;
        ovfl = sign = regA;
        res = (res & 0x100) | sign;
        cl += 2;
    }

    protected void INCB() {
        m1 = regB;
        m2 = 0;
        regB = (regB + 1) & 0xFF;
        ovfl = sign = regB;
        res = (res & 0x100) | sign;
        cl += 2;
    }

    protected void INC(int addr, int cycles) {
        int val = readByte(addr);
        m1 = val;
        m2 = 0;
        val = (val + 1) & 0xFF;
        writeByte(addr, val);
        ovfl = sign = val;
        res = (res & 0x100) | sign;
        cl += cycles;
    }

    protected void DECA() {
        m1 = regA;
        m2 = 0x80;
        regA = (regA - 1) & 0xFF;
        ovfl = sign = regA;
        res = (res & 0x100) | sign;
        cl += 2;
    }

    protected void DECB() {
        m1 = regB;
        m2 = 0x80;
        regB = (regB - 1) & 0xFF;
        ovfl = sign = regB;
        res = (res & 0x100) | sign;
        cl += 2;
    }

    protected void DEC(int addr, int cycles) {
        int val = readByte(addr);
        m1 = val;
        m2 = 0x80;
        val = (val - 1) & 0xFF;
        writeByte(addr, val);
        ovfl = sign = val;
        res = (res & 0x100) | sign;
        cl += cycles;
    }

    // ========================================================================
    // BIT/CMP/TST Instructions
    // ========================================================================
    protected void BIT(int reg, int addr, int cycles) {
        int val = readByte(addr);
        m1 = ovfl;
        sign = reg & val;
        res = (res & 0x100) | sign;
        cl += cycles;
    }

    protected void CMP8(int reg, int addr, int cycles) {
        int val = readByte(addr);
        m1 = reg;
        m2 = -val;
        ovfl = res = sign = reg - val;
        cl += cycles;
    }

    protected void CMP16(int reg, int addr, int cycles) {
        int val = (readByte(addr) << 8) | readByte(addr + 1);
        m1 = reg >> 8;
        m2 = (-val) >> 8;
        ovfl = res = sign = ((reg - val) >> 8) & 0xFFFFFF;
        res |= (reg - val) & 0xFF;
        cl += cycles;
    }

    protected void TSTA() {
        m1 = ovfl;
        sign = regA;
        res = (res & 0x100) | sign;
        cl += 2;
    }

    protected void TSTB() {
        m1 = ovfl;
        sign = regB;
        res = (res & 0x100) | sign;
        cl += 2;
    }

    protected void TST(int addr, int cycles) {
        int val = readByte(addr);
        m1 = ~m2;
        sign = val;
        res = (res & 0x100) | sign;
        cl += cycles;
    }

    // ========================================================================
    // Logic Instructions
    // ========================================================================
    protected void ANDA(int addr, int cycles) {
        m1 = ovfl;
        regA &= readByte(addr);
        sign = regA;
        res = (res & 0x100) | sign;
        cl += cycles;
    }

    protected void ANDB(int addr, int cycles) {
        m1 = ovfl;
        regB &= readByte(addr);
        sign = regB;
        res = (res & 0x100) | sign;
        cl += cycles;
    }

    protected void ANDCC(int addr, int cycles) {
        int val = readByte(addr);
        getCC();
        regCC &= val;
        setCC(regCC);
        cl += cycles;
    }

    protected void ORA(int addr, int cycles) {
        m1 = ovfl;
        regA |= readByte(addr);
        sign = regA;
        res = (res & 0x100) | sign;
        cl += cycles;
    }

    protected void ORB(int addr, int cycles) {
        m1 = ovfl;
        regB |= readByte(addr);
        sign = regB;
        res = (res & 0x100) | sign;
        cl += cycles;
    }

    protected void ORCC(int addr, int cycles) {
        int val = readByte(addr);
        getCC();
        regCC |= val;
        setCC(regCC);
        cl += cycles;
    }

    protected void EORA(int addr, int cycles) {
        m1 = ovfl;
        regA ^= readByte(addr);
        sign = regA;
        res = (res & 0x100) | sign;
        cl += cycles;
    }

    protected void EORB(int addr, int cycles) {
        m1 = ovfl;
        regB ^= readByte(addr);
        sign = regB;
        res = (res & 0x100) | sign;
        cl += cycles;
    }

    // ========================================================================
    // COM/NEG Instructions
    // ========================================================================
    protected void COMA() {
        m1 = ovfl;
        regA = (~regA) & 0xFF;
        sign = regA;
        res = sign | 0x100;
        cl += 2;
    }

    protected void COMB() {
        m1 = ovfl;
        regB = (~regB) & 0xFF;
        sign = regB;
        res = sign | 0x100;
        cl += 2;
    }

    protected void COM(int addr, int cycles) {
        int val = readByte(addr);
        m1 = ~m2;
        val = (~val) & 0xFF;
        writeByte(addr, val);
        sign = val;
        res = sign | 0x100;
        cl += cycles;
    }

    protected void NEGA() {
        m1 = regA;
        m2 = -regA;
        regA = -regA;
        ovfl = res = sign = regA;
        regA &= 0xFF;
        cl += 2;
    }

    protected void NEGB() {
        m1 = regB;
        m2 = -regB;
        regB = -regB;
        ovfl = res = sign = regB;
        regB &= 0xFF;
        cl += 2;
    }

    protected void NEG(int addr, int cycles) {
        int val = readByte(addr);
        m1 = val;
        m2 = -val;
        val = -val;
        writeByte(addr, val);
        ovfl = res = sign = val;
        cl += cycles;
    }

    // ========================================================================
    // ADD Instructions
    // ========================================================================
    protected void ABX() {
        regX = (regX + regB) & 0xFFFF;
        cl += 3;
    }

    protected void ADDA(int addr, int cycles) {
        int val = readByte(addr);
        m1 = h1 = regA;
        m2 = h2 = val;
        regA += val;
        ovfl = res = sign = regA;
        regA &= 0xFF;
        cl += cycles;
    }

    protected void ADDB(int addr, int cycles) {
        int val = readByte(addr);
        m1 = h1 = regB;
        m2 = h2 = val;
        regB += val;
        ovfl = res = sign = regB;
        regB &= 0xFF;
        cl += cycles;
    }

    protected void ADDD(int addr, int cycles) {
        int val = (readByte(addr) << 8) | readByte(addr + 1);
        m1 = regA;
        m2 = val >> 8;
        int D = (regA << 8) + regB + val;
        regA = D >> 8;
        regB = D & 0xFF;
        ovfl = res = sign = regA;
        res |= regB;
        regA &= 0xFF;
        cl += cycles;
    }

    protected void ADCA(int addr, int cycles) {
        int val = readByte(addr);
        m1 = h1 = regA;
        m2 = val;
        h2 = val + ((res & 0x100) >> 8);
        regA += h2;
        ovfl = res = sign = regA;
        regA &= 0xFF;
        cl += cycles;
    }

    protected void ADCB(int addr, int cycles) {
        int val = readByte(addr);
        m1 = h1 = regB;
        m2 = val;
        h2 = val + ((res & 0x100) >> 8);
        regB += h2;
        ovfl = res = sign = regB;
        regB &= 0xFF;
        cl += cycles;
    }

    // ========================================================================
    // SUB Instructions
    // ========================================================================
    protected void SBCA(int addr, int cycles) {
        int val = readByte(addr);
        m1 = regA;
        m2 = -val;
        regA -= val + ((res & 0x100) >> 8);
        ovfl = res = sign = regA;
        regA &= 0xFF;
        cl += cycles;
    }

    protected void SBCB(int addr, int cycles) {
        int val = readByte(addr);
        m1 = regB;
        m2 = -val;
        regB -= val + ((res & 0x100) >> 8);
        ovfl = res = sign = regB;
        regB &= 0xFF;
        cl += cycles;
    }

    protected void SUBA(int addr, int cycles) {
        int val = readByte(addr);
        m1 = regA;
        m2 = -val;
        regA -= val;
        ovfl = res = sign = regA;
        regA &= 0xFF;
        cl += cycles;
    }

    protected void SUBB(int addr, int cycles) {
        int val = readByte(addr);
        m1 = regB;
        m2 = -val;
        regB -= val;
        ovfl = res = sign = regB;
        regB &= 0xFF;
        cl += cycles;
    }

    protected void SUBD(int addr, int cycles) {
        int val = (readByte(addr) << 8) | readByte(addr + 1);
        m1 = regA;
        m2 = (-val) >> 8;
        int D = (regA << 8) + regB - val;
        regA = D >> 8;
        regB = D & 0xFF;
        ovfl = res = sign = regA;
        res |= regB;
        regA &= 0xFF;
        cl += cycles;
    }

    // ========================================================================
    // MUL/SEX Instructions
    // ========================================================================
    protected void MUL() {
        int k = regA * regB;
        regA = (k >> 8) & 0xFF;
        regB = k & 0xFF;
        res = ((regB & 0x80) << 1) | ((k | (k >> 8)) & 0xFF);
        cl += 11;
    }

    protected void SEX() {
        regA = (regB & 0x80) == 0x80 ? 0xFF : 0;
        sign = regB;
        res = (res & 0x100) | sign;
        cl += 2;
    }

    // ========================================================================
    // Shift/Rotate Instructions
    // ========================================================================
    protected void ASLA() {
        m1 = m2 = regA;
        regA <<= 1;
        ovfl = sign = res = regA;
        regA &= 0xFF;
        cl += 2;
    }

    protected void ASLB() {
        m1 = m2 = regB;
        regB <<= 1;
        ovfl = sign = res = regB;
        regB &= 0xFF;
        cl += 2;
    }

    protected void ASL(int addr, int cycles) {
        int val = readByte(addr);
        m1 = m2 = val;
        val <<= 1;
        writeByte(addr, val);
        ovfl = sign = res = val;
        cl += cycles;
    }

    protected void ASRA() {
        res = (regA & 1) << 8;
        regA = (regA >> 1) | (regA & 0x80);
        sign = regA;
        res |= sign;
        cl += 2;
    }

    protected void ASRB() {
        res = (regB & 1) << 8;
        regB = (regB >> 1) | (regB & 0x80);
        sign = regB;
        res |= sign;
        cl += 2;
    }

    protected void ASR(int addr, int cycles) {
        int val = readByte(addr);
        res = (val & 1) << 8;
        val = (val >> 1) | (val & 0x80);
        writeByte(addr, val);
        sign = val;
        res |= sign;
        cl += cycles;
    }

    protected void LSRA() {
        res = (regA & 1) << 8;
        regA = regA >> 1;
        sign = 0;
        res |= regA;
        cl += 2;
    }

    protected void LSRB() {
        res = (regB & 1) << 8;
        regB = regB >> 1;
        sign = 0;
        res |= regB;
        cl += 2;
    }

    protected void LSR(int addr, int cycles) {
        int val = readByte(addr);
        res = (val & 1) << 8;
        val = val >> 1;
        writeByte(addr, val);
        sign = 0;
        res |= val;
        cl += cycles;
    }

    protected void ROLA() {
        m1 = m2 = regA;
        regA = (regA << 1) | ((res & 0x100) >> 8);
        ovfl = sign = res = regA;
        regA &= 0xFF;
        cl += 2;
    }

    protected void ROLB() {
        m1 = m2 = regB;
        regB = (regB << 1) | ((res & 0x100) >> 8);
        ovfl = sign = res = regB;
        regB &= 0xFF;
        cl += 2;
    }

    protected void ROL(int addr, int cycles) {
        int val = readByte(addr);
        m1 = m2 = val;
        val = (val << 1) | ((res & 0x100) >> 8);
        writeByte(addr, val);
        ovfl = sign = res = val;
        cl += cycles;
    }

    protected void RORA() {
        int i = regA;
        regA = (regA | (res & 0x100)) >> 1;
        sign = regA;
        res = ((i & 1) << 8) | sign;
        cl += 2;
    }

    protected void RORB() {
        int i = regB;
        regB = (regB | (res & 0x100)) >> 1;
        sign = regB;
        res = ((i & 1) << 8) | sign;
        cl += 2;
    }

    protected void ROR(int addr, int cycles) {
        int val = readByte(addr);
        int i = val;
        val = (val | (res & 0x100)) >> 1;
        writeByte(addr, val);
        sign = val;
        res = ((i & 1) << 8) | sign;
        cl += cycles;
    }

    // ========================================================================
    // Branch Instructions
    // ========================================================================
    protected void BRA() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 3;
    }

    protected void LBRA() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        regPC = (regPC + off) & 0xFFFF;
        cl += 5;
    }

    protected void BRN() {
        regPC = (regPC + 1) & 0xFFFF;
        cl += 3;
    }

    protected void LBRN() {
        regPC = (regPC + 2) & 0xFFFF;
        cl += 5;
    }

    protected void BCC() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        if ((res & 0x100) == 0) regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 3;
    }

    protected void LBCC() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        if ((res & 0x100) == 0) {
            regPC = (regPC + off) & 0xFFFF;
            cl += 6;
        } else cl += 5;
    }

    protected void BCS() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        if ((res & 0x100) != 0) regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 3;
    }

    protected void LBCS() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        if ((res & 0x100) != 0) {
            regPC = (regPC + off) & 0xFFFF;
            cl += 6;
        } else cl += 5;
    }

    protected void BEQ() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        if ((res & 0xFF) == 0) regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 3;
    }

    protected void LBEQ() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        if ((res & 0xFF) == 0) {
            regPC = (regPC + off) & 0xFFFF;
        }
        cl += 6;
    }

    protected void BNE() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        if ((res & 0xFF) != 0) regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 3;
    }

    protected void LBNE() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        if ((res & 0xFF) != 0) {
            regPC = (regPC + off) & 0xFFFF;
            cl += 6;
        } else cl += 5;
    }

    protected void BGE() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        if (((sign ^ ((~(m1 ^ m2)) & (m1 ^ ovfl))) & 0x80) == 0)
            regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 3;
    }

    protected void LBGE() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        if (((sign ^ ((~(m1 ^ m2)) & (m1 ^ ovfl))) & 0x80) == 0) {
            regPC = (regPC + off) & 0xFFFF;
            cl += 6;
        } else cl += 5;
    }

    protected void BLE() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        if (((res & 0xFF) == 0) || (((sign ^ ((~(m1 ^ m2)) & (m1 ^ ovfl))) & 0x80) != 0))
            regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 3;
    }

    protected void LBLE() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        if (((res & 0xFF) == 0) || (((sign ^ ((~(m1 ^ m2)) & (m1 ^ ovfl))) & 0x80) != 0)) {
            regPC = (regPC + off) & 0xFFFF;
            cl += 6;
        } else cl += 5;
    }

    protected void BLS() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        if (((res & 0x100) != 0) || ((res & 0xFF) == 0)) regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 3;
    }

    protected void LBLS() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        if (((res & 0x100) != 0) || ((res & 0xFF) == 0)) {
            regPC = (regPC + off) & 0xFFFF;
            cl += 6;
        } else cl += 5;
    }

    protected void BGT() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        if (((res & 0xFF) != 0) && (((sign ^ ((~(m1 ^ m2)) & (m1 ^ ovfl))) & 0x80) == 0))
            regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 3;
    }

    protected void LBGT() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        if (((res & 0xFF) != 0) && (((sign ^ ((~(m1 ^ m2)) & (m1 ^ ovfl))) & 0x80) == 0)) {
            regPC = (regPC + off) & 0xFFFF;
            cl += 6;
        } else cl += 5;
    }

    protected void BLT() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        if (((sign ^ ((~(m1 ^ m2)) & (m1 ^ ovfl))) & 0x80) != 0)
            regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 3;
    }

    protected void LBLT() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        if (((sign ^ ((~(m1 ^ m2)) & (m1 ^ ovfl))) & 0x80) != 0) {
            regPC = (regPC + off) & 0xFFFF;
            cl += 6;
        } else cl += 5;
    }

    protected void BHI() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        if (((res & 0x100) == 0) && ((res & 0xFF) != 0)) regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 3;
    }

    protected void LBHI() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        if (((res & 0x100) == 0) && ((res & 0xFF) != 0)) {
            regPC = (regPC + off) & 0xFFFF;
            cl += 6;
        } else cl += 5;
    }

    protected void BMI() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        if ((sign & 0x80) != 0) regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 3;
    }

    protected void LBMI() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        if ((sign & 0x80) != 0) {
            regPC = (regPC + off) & 0xFFFF;
            cl += 6;
        } else cl += 5;
    }

    protected void BPL() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        if ((sign & 0x80) == 0) regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 3;
    }

    protected void LBPL() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        if ((sign & 0x80) == 0) {
            regPC = (regPC + off) & 0xFFFF;
            cl += 6;
        } else cl += 5;
    }

    protected void BVS() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        if ((((m1 ^ m2) & 0x80) == 0) && (((m1 ^ ovfl) & 0x80) != 0))
            regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 3;
    }

    protected void LBVS() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        if ((((m1 ^ m2) & 0x80) == 0) && (((m1 ^ ovfl) & 0x80) != 0)) {
            regPC = (regPC + off) & 0xFFFF;
            cl += 6;
        } else cl += 5;
    }

    protected void BVC() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        if ((((m1 ^ m2) & 0x80) != 0) || (((m1 ^ ovfl) & 0x80) == 0))
            regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 3;
    }

    protected void LBVC() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        if ((((m1 ^ m2) & 0x80) != 0) || (((m1 ^ ovfl) & 0x80) == 0)) {
            regPC = (regPC + off) & 0xFFFF;
            cl += 6;
        } else cl += 5;
    }

    // ========================================================================
    // Jump Instructions
    // ========================================================================
    protected void JMPd() {
        int m = readByte(regPC);
        regPC = (regDP << 8) | m;
        cl += 3;
    }

    protected void JMPe() {
        regPC = EXTENDED();
        cl += 4;
    }

    protected void JMPx() {
        regPC = INDEXED();
        cl += 3;
    }

    // ========================================================================
    // Subroutine Instructions
    // ========================================================================
    protected void BSR() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC >> 8);
        regPC = (regPC + signedChar(m)) & 0xFFFF;
        cl += 7;
    }

    protected void LBSR() {
        int off = signed16bits((readByte(regPC) << 8) | readByte(regPC + 1));
        regPC = (regPC + 2) & 0xFFFF;
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC >> 8);
        regPC = (regPC + off) & 0xFFFF;
        cl += 9;
    }

    protected void JSRd() {
        int m = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC >> 8);
        regPC = (regDP << 8) | m;
        cl += 7;
    }

    protected void JSRe() {
        int addr = EXTENDED();
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC >> 8);
        regPC = addr;
        cl += 8;
    }

    protected void JSRx() {
        int addr = INDEXED();
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC >> 8);
        regPC = addr;
        cl += 7;
    }

    protected void RTS() {
        regPC = (readByte(regS) << 8) | readByte(regS + 1);
        regS = (regS + 2) & 0xFFFF;
        cl += 5;
    }

    protected void NOP() {
        cl += 2;
    }

    // ========================================================================
    // Interrupt Instructions
    // ========================================================================
    protected void SWI() {
        getCC();
        regCC |= 0x80;
        setCC(regCC);

        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regU & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regU >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regY & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regY >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regX & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regX >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regDP);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regB);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regA);
        regS = (regS - 1) & 0xFFFF;
        getCC();
        writeByte(regS, regCC);

        regCC |= 0x50;
        setCC(regCC);
        regPC = (readByte(0xFFFA) << 8) | readByte(0xFFFB);
        cl += 19;
    }

    /** Standard MC6809 software interrupt with a complete E-frame. */
    protected void swiTrap(int vectorAddr) {
        if (wait) {
            wait = false;
        }

        getCC();
        regCC |= 0x80;
        setCC(regCC);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regU & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regU >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regY & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regY >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regX & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regX >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regDP);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regB);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regA);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regCC);

        regPC = (readByte(vectorAddr) << 8) | readByte(vectorAddr + 1);
        regCC |= 0x50;
        setCC(regCC);
        cl += 20;
    }

    protected void RTI() {
        regCC = readByte(regS);
        setCC(regCC);
        regS = (regS + 1) & 0xFFFF;

        if ((regCC & 0x80) == 0x80) {
            regA = readByte(regS);
            regS = (regS + 1) & 0xFFFF;
            regB = readByte(regS);
            regS = (regS + 1) & 0xFFFF;
            regDP = readByte(regS);
            regS = (regS + 1) & 0xFFFF;
            regX = (readByte(regS) << 8) | readByte(regS + 1);
            regS = (regS + 2) & 0xFFFF;
            regY = (readByte(regS) << 8) | readByte(regS + 1);
            regS = (regS + 2) & 0xFFFF;
            regU = (readByte(regS) << 8) | readByte(regS + 1);
            regS = (regS + 2) & 0xFFFF;
            cl += 15;
        } else {
            cl += 6;
        }

        regPC = (readByte(regS) << 8) | readByte(regS + 1);
        regS = (regS + 2) & 0xFFFF;
    }

    public void IRQ() {
        if (wait) {
            wait = false;
        }

        getCC();
        regCC |= 0x80;
        setCC(regCC);

        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regU & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regU >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regY & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regY >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regX & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regX >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regDP);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regB);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regA);
        regS = (regS - 1) & 0xFFFF;
        getCC();
        writeByte(regS, regCC);

        regPC = (readByte(0xFFF8) << 8) | readByte(0xFFF9);
        regCC |= 0x10;
        setCC(regCC);
        cl += 19;
    }

    public void FIRQ() {
        if (wait) {
            wait = false;
        }

        getCC();
        regCC &= ~0x80;
        setCC(regCC);

        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC >> 8);
        regS = (regS - 1) & 0xFFFF;
        getCC();
        writeByte(regS, regCC);

        regPC = (readByte(0xFFF6) << 8) | readByte(0xFFF7);
        // A taken FIRQ masks both further FIRQ and normal IRQ.  Keeping IRQ
        // enabled here allowed an IRQ to nest on the three-byte FIRQ frame;
        // BASIC's subsequent RTI then restored from the wrong frame.
        regCC |= 0x50;
        setCC(regCC);
        cl += 10;
    }

    /** Non-Maskable Interrupt with the complete standard MC6809 E-frame. */
    public void NMI() {
        if (wait) {
            wait = false;
        }

        getCC();
        regCC |= 0x80;
        setCC(regCC);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regPC >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regU & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regU >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regY & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regY >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regX & 0xFF);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regX >> 8);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regDP);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regB);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regA);
        regS = (regS - 1) & 0xFFFF;
        writeByte(regS, regCC);

        regPC = (readByte(0xFFFC) << 8) | readByte(0xFFFD);
        regCC |= 0x50;
        setCC(regCC);
        cl += 19;
    }

    protected void DAA() {
        int i = regA + (res & 0x100);
        if (((regA & 15) > 9) || ((h1 & 15) + (h2 & 15) > 15)) i += 6;
        if (i > 0x99) i += 0x60;
        res = sign = i;
        regA = i & 0xFF;
        cl += 2;
    }

    protected void CWAI() {
        getCC();
        regCC &= readByte(regPC);
        setCC(regCC);
        regPC = (regPC + 1) & 0xFFFF;
        cl += 20;
        wait = true;
    }

    // ========================================================================
    // SWI2 - BIOS Trap (Opcode 0x02)
    // ========================================================================
    /**
     * SWI2 / BIOS Trap handler.
     *
     * <p>The TO8 ROM patches replace certain BIOS routines with: 0x02 (SWI2 trap opcode) 0x39 (RTS)
     *
     * <p>When we encounter 0x02, we: 1. Call the peripheral handler with the current PC (PC points
     * to the byte AFTER 0x02, which is the 0x39) 2. The handler performs the emulated BIOS function
     * 3. Some handlers may execute the next opcode themselves (e.g. periph returns a specific
     * opcode to execute) 4. We skip the 0x39 (RTS) and return from the subroutine
     */
    protected void executeSWI2() {
        // The address of the SWI2 opcode (PC was already incremented past it)
        int trapAddr = (regPC - 1) & 0xFFFF;

        int nextOpcode = readByte(regPC);

        if (periphHandler != null) {
            int result = periphHandler.periph(trapAddr, this);

            // Some periph handlers may want to execute a specific opcode
            // (like the reference: micro.Fetch(0xD4) or micro.Fetch(0x8E))
            if (result >= 0 && result <= 0xFF) {
                // Execute the opcode the handler wants
                regPC = (regPC + 1) & 0xFFFF; // Skip the 0x39
                executeOpcode(result);
                return;
            }
        }

        // Default: skip the next byte (0x39 = RTS) and do the RTS
        if (nextOpcode == 0x39) {
            regPC = (regPC + 1) & 0xFFFF; // Skip 0x39
            RTS(); // Return from subroutine
        } else {
            // If next byte is not 0x39, just execute it normally
            regPC = (regPC + 1) & 0xFFFF;
            executeOpcode(nextOpcode);
        }

        cl += 2;
    }

    /**
     * Execute a single opcode (public, for use by periph handler) Like the reference:
     * micro.Fetch(0xD4)
     */
    public void executeOneOpcode(int opcode) {
        executeOpcode(opcode);
    }

    // ========================================================================
    // Main Opcode Dispatcher
    // ========================================================================
    protected void executeOpcode(int opcode) {
        switch (opcode) {
            case 0x00:
                NEG(DIRECT(), 6);
                break;
            case 0x02:
                if (vectorTraps) {
                    // Standard MC6809: 0x02 is undefined; consume the
                    // following byte as well (matches MAME's XNC handling)
                    regPC = (regPC + 1) & 0xFFFF;
                    cl += 2;
                } else {
                    executeSWI2();
                }
                break;
            case 0x03:
                COM(DIRECT(), 6);
                break;
            case 0x04:
                LSR(DIRECT(), 6);
                break;
            case 0x06:
                ROR(DIRECT(), 6);
                break;
            case 0x07:
                ASR(DIRECT(), 6);
                break;
            case 0x08:
                ASL(DIRECT(), 6);
                break;
            case 0x09:
                ROL(DIRECT(), 6);
                break;
            case 0x0A:
                DEC(DIRECT(), 6);
                break;
            case 0x0C:
                INC(DIRECT(), 6);
                break;
            case 0x0D:
                TST(DIRECT(), 6);
                break;
            case 0x0E:
                JMPd();
                break;
            case 0x0F:
                CLR(DIRECT(), 6);
                break;

            case 0x10:
                execute10();
                break;
            case 0x11:
                execute11();
                break;
            case 0x12:
                NOP();
                break;
            case 0x16:
                LBRA();
                break;
            case 0x17:
                LBSR();
                break;
            case 0x19:
                DAA();
                break;
            case 0x1A:
                ORCC(IMMED8(), 3);
                break;
            case 0x1C:
                ANDCC(IMMED8(), 3);
                break;
            case 0x1D:
                SEX();
                break;
            case 0x1E:
                EXG();
                break;
            case 0x1F:
                TFR();
                break;

            case 0x20:
                BRA();
                break;
            case 0x21:
                BRN();
                break;
            case 0x22:
                BHI();
                break;
            case 0x23:
                BLS();
                break;
            case 0x24:
                BCC();
                break;
            case 0x25:
                BCS();
                break;
            case 0x26:
                BNE();
                break;
            case 0x27:
                BEQ();
                break;
            case 0x28:
                BVC();
                break;
            case 0x29:
                BVS();
                break;
            case 0x2A:
                BPL();
                break;
            case 0x2B:
                BMI();
                break;
            case 0x2C:
                BGE();
                break;
            case 0x2D:
                BLT();
                break;
            case 0x2E:
                BGT();
                break;
            case 0x2F:
                BLE();
                break;

            case 0x30:
                regX = LEA();
                break;
            case 0x31:
                regY = LEA();
                break;
            case 0x32:
                regS = INDEXED();
                cl += 4;
                break;
            case 0x33:
                regU = INDEXED();
                cl += 4;
                break;
            case 0x34:
                PSHS();
                break;
            case 0x35:
                PULS();
                break;
            case 0x36:
                PSHU();
                break;
            case 0x37:
                PULU();
                break;
            case 0x39:
                RTS();
                break;
            case 0x3A:
                ABX();
                break;
            case 0x3B:
                RTI();
                break;
            case 0x3C:
                CWAI();
                break;
            case 0x3D:
                MUL();
                break;
            case 0x3F:
                if (vectorTraps) {
                    swiTrap(0xFFFA); // standard SWI
                } else {
                    SWI();
                }
                break;

            case 0x40:
                NEGA();
                break;
            case 0x43:
                COMA();
                break;
            case 0x44:
                LSRA();
                break;
            case 0x46:
                RORA();
                break;
            case 0x47:
                ASRA();
                break;
            case 0x48:
                ASLA();
                break;
            case 0x49:
                ROLA();
                break;
            case 0x4A:
                DECA();
                break;
            case 0x4C:
                INCA();
                break;
            case 0x4D:
                TSTA();
                break;
            case 0x4F:
                regA = 0;
                m1 = ovfl;
                sign = res = 0;
                cl += 2;
                break;

            case 0x50:
                NEGB();
                break;
            case 0x53:
                COMB();
                break;
            case 0x54:
                LSRB();
                break;
            case 0x56:
                RORB();
                break;
            case 0x57:
                ASRB();
                break;
            case 0x58:
                ASLB();
                break;
            case 0x59:
                ROLB();
                break;
            case 0x5A:
                DECB();
                break;
            case 0x5C:
                INCB();
                break;
            case 0x5D:
                TSTB();
                break;
            case 0x5F:
                regB = 0;
                m1 = ovfl;
                sign = res = 0;
                cl += 2;
                break;

            case 0x60:
                NEG(INDEXED(), 6);
                break;
            case 0x63:
                COM(INDEXED(), 6);
                break;
            case 0x64:
                LSR(INDEXED(), 6);
                break;
            case 0x66:
                ROR(INDEXED(), 6);
                break;
            case 0x67:
                ASR(INDEXED(), 6);
                break;
            case 0x68:
                ASL(INDEXED(), 6);
                break;
            case 0x69:
                ROL(INDEXED(), 6);
                break;
            case 0x6A:
                DEC(INDEXED(), 6);
                break;
            case 0x6C:
                INC(INDEXED(), 6);
                break;
            case 0x6D:
                TST(INDEXED(), 6);
                break;
            case 0x6E:
                JMPx();
                break;
            case 0x6F:
                CLR(INDEXED(), 6);
                break;

            case 0x70:
                NEG(EXTENDED(), 7);
                break;
            case 0x73:
                COM(EXTENDED(), 7);
                break;
            case 0x74:
                LSR(EXTENDED(), 7);
                break;
            case 0x76:
                ROR(EXTENDED(), 7);
                break;
            case 0x77:
                ASR(EXTENDED(), 7);
                break;
            case 0x78:
                ASL(EXTENDED(), 7);
                break;
            case 0x79:
                ROL(EXTENDED(), 7);
                break;
            case 0x7A:
                DEC(EXTENDED(), 7);
                break;
            case 0x7C:
                INC(EXTENDED(), 7);
                break;
            case 0x7D:
                TST(EXTENDED(), 7);
                break;
            case 0x7E:
                JMPe();
                break;
            case 0x7F:
                CLR(EXTENDED(), 7);
                break;

            case 0x80:
                SUBA(IMMED8(), 2);
                break;
            case 0x81:
                CMP8(regA, IMMED8(), 2);
                break;
            case 0x82:
                SBCA(IMMED8(), 2);
                break;
            case 0x83:
                SUBD(IMMED16(), 4);
                break;
            case 0x84:
                ANDA(IMMED8(), 2);
                break;
            case 0x85:
                BIT(regA, IMMED8(), 2);
                break;
            case 0x86:
                regA = LD8(IMMED8(), 2);
                break;
            case 0x88:
                EORA(IMMED8(), 2);
                break;
            case 0x89:
                ADCA(IMMED8(), 2);
                break;
            case 0x8A:
                ORA(IMMED8(), 2);
                break;
            case 0x8B:
                ADDA(IMMED8(), 2);
                break;
            case 0x8C:
                CMP16(regX, IMMED16(), 5);
                break;
            case 0x8D:
                BSR();
                break;
            case 0x8E:
                regX = LD16(IMMED16(), 3);
                break;

            case 0x90:
                SUBA(DIRECT(), 4);
                break;
            case 0x91:
                CMP8(regA, DIRECT(), 4);
                break;
            case 0x92:
                SBCA(DIRECT(), 4);
                break;
            case 0x93:
                SUBD(DIRECT(), 6);
                break;
            case 0x94:
                ANDA(DIRECT(), 4);
                break;
            case 0x95:
                BIT(regA, DIRECT(), 4);
                break;
            case 0x96:
                regA = LD8(DIRECT(), 4);
                break;
            case 0x97:
                ST8(regA, DIRECT(), 4);
                break;
            case 0x98:
                EORA(DIRECT(), 4);
                break;
            case 0x99:
                ADCA(DIRECT(), 4);
                break;
            case 0x9A:
                ORA(DIRECT(), 4);
                break;
            case 0x9B:
                ADDA(DIRECT(), 4);
                break;
            case 0x9C:
                CMP16(regX, DIRECT(), 7);
                break;
            case 0x9D:
                JSRd();
                break;
            case 0x9E:
                regX = LD16(DIRECT(), 5);
                break;
            case 0x9F:
                ST16(regX, DIRECT(), 5);
                break;

            case 0xA0:
                SUBA(INDEXED(), 4);
                break;
            case 0xA1:
                CMP8(regA, INDEXED(), 4);
                break;
            case 0xA2:
                SBCA(INDEXED(), 4);
                break;
            case 0xA3:
                SUBD(INDEXED(), 6);
                break;
            case 0xA4:
                ANDA(INDEXED(), 4);
                break;
            case 0xA5:
                BIT(regA, INDEXED(), 4);
                break;
            case 0xA6:
                regA = LD8(INDEXED(), 4);
                break;
            case 0xA7:
                ST8(regA, INDEXED(), 4);
                break;
            case 0xA8:
                EORA(INDEXED(), 4);
                break;
            case 0xA9:
                ADCA(INDEXED(), 4);
                break;
            case 0xAA:
                ORA(INDEXED(), 4);
                break;
            case 0xAB:
                ADDA(INDEXED(), 4);
                break;
            case 0xAC:
                CMP16(regX, INDEXED(), 7);
                break;
            case 0xAD:
                JSRx();
                break;
            case 0xAE:
                regX = LD16(INDEXED(), 5);
                break;
            case 0xAF:
                ST16(regX, INDEXED(), 5);
                break;

            case 0xB0:
                SUBA(EXTENDED(), 5);
                break;
            case 0xB1:
                CMP8(regA, EXTENDED(), 5);
                break;
            case 0xB2:
                SBCA(EXTENDED(), 5);
                break;
            case 0xB3:
                SUBD(EXTENDED(), 7);
                break;
            case 0xB4:
                ANDA(EXTENDED(), 5);
                break;
            case 0xB5:
                BIT(regA, EXTENDED(), 5);
                break;
            case 0xB6:
                regA = LD8(EXTENDED(), 5);
                break;
            case 0xB7:
                ST8(regA, EXTENDED(), 5);
                break;
            case 0xB8:
                EORA(EXTENDED(), 5);
                break;
            case 0xB9:
                ADCA(EXTENDED(), 5);
                break;
            case 0xBA:
                ORA(EXTENDED(), 5);
                break;
            case 0xBB:
                ADDA(EXTENDED(), 5);
                break;
            case 0xBC:
                CMP16(regX, EXTENDED(), 8);
                break;
            case 0xBD:
                JSRe();
                break;
            case 0xBE:
                regX = LD16(EXTENDED(), 6);
                break;
            case 0xBF:
                ST16(regX, EXTENDED(), 6);
                break;

            case 0xC0:
                SUBB(IMMED8(), 2);
                break;
            case 0xC1:
                CMP8(regB, IMMED8(), 2);
                break;
            case 0xC2:
                SBCB(IMMED8(), 2);
                break;
            case 0xC3:
                ADDD(IMMED16(), 4);
                break;
            case 0xC4:
                ANDB(IMMED8(), 2);
                break;
            case 0xC5:
                BIT(regB, IMMED8(), 2);
                break;
            case 0xC6:
                regB = LD8(IMMED8(), 2);
                break;
            case 0xC8:
                EORB(IMMED8(), 2);
                break;
            case 0xC9:
                ADCB(IMMED8(), 2);
                break;
            case 0xCA:
                ORB(IMMED8(), 2);
                break;
            case 0xCB:
                ADDB(IMMED8(), 2);
                break;
            case 0xCC:
                setD(LD16(IMMED16(), 3));
                break;
            case 0xCE:
                regU = LD16(IMMED16(), 3);
                break;

            case 0xD0:
                SUBB(DIRECT(), 4);
                break;
            case 0xD1:
                CMP8(regB, DIRECT(), 4);
                break;
            case 0xD2:
                SBCB(DIRECT(), 4);
                break;
            case 0xD3:
                ADDD(DIRECT(), 6);
                break;
            case 0xD4:
                ANDB(DIRECT(), 4);
                break;
            case 0xD5:
                BIT(regB, DIRECT(), 4);
                break;
            case 0xD6:
                regB = LD8(DIRECT(), 4);
                break;
            case 0xD7:
                ST8(regB, DIRECT(), 4);
                break;
            case 0xD8:
                EORB(DIRECT(), 4);
                break;
            case 0xD9:
                ADCB(DIRECT(), 4);
                break;
            case 0xDA:
                ORB(DIRECT(), 4);
                break;
            case 0xDB:
                ADDB(DIRECT(), 4);
                break;
            case 0xDC:
                setD(LD16(DIRECT(), 5));
                break;
            case 0xDD:
                ST16(getD(), DIRECT(), 5);
                break;
            case 0xDE:
                regU = LD16(DIRECT(), 5);
                break;
            case 0xDF:
                ST16(regU, DIRECT(), 5);
                break;

            case 0xE0:
                SUBB(INDEXED(), 4);
                break;
            case 0xE1:
                CMP8(regB, INDEXED(), 4);
                break;
            case 0xE2:
                SBCB(INDEXED(), 4);
                break;
            case 0xE3:
                ADDD(INDEXED(), 6);
                break;
            case 0xE4:
                ANDB(INDEXED(), 4);
                break;
            case 0xE5:
                BIT(regB, INDEXED(), 4);
                break;
            case 0xE6:
                regB = LD8(INDEXED(), 4);
                break;
            case 0xE7:
                ST8(regB, INDEXED(), 4);
                break;
            case 0xE8:
                EORB(INDEXED(), 4);
                break;
            case 0xE9:
                ADCB(INDEXED(), 4);
                break;
            case 0xEA:
                ORB(INDEXED(), 4);
                break;
            case 0xEB:
                ADDB(INDEXED(), 4);
                break;
            case 0xEC:
                setD(LD16(INDEXED(), 5));
                break;
            case 0xED:
                ST16(getD(), INDEXED(), 5);
                break;
            case 0xEE:
                regU = LD16(INDEXED(), 5);
                break;
            case 0xEF:
                ST16(regU, INDEXED(), 5);
                break;

            case 0xF0:
                SUBB(EXTENDED(), 5);
                break;
            case 0xF1:
                CMP8(regB, EXTENDED(), 5);
                break;
            case 0xF2:
                SBCB(EXTENDED(), 5);
                break;
            case 0xF3:
                ADDD(EXTENDED(), 7);
                break;
            case 0xF4:
                ANDB(EXTENDED(), 5);
                break;
            case 0xF5:
                BIT(regB, EXTENDED(), 5);
                break;
            case 0xF6:
                regB = LD8(EXTENDED(), 5);
                break;
            case 0xF7:
                ST8(regB, EXTENDED(), 5);
                break;
            case 0xF8:
                EORB(EXTENDED(), 5);
                break;
            case 0xF9:
                ADCB(EXTENDED(), 5);
                break;
            case 0xFA:
                ORB(EXTENDED(), 5);
                break;
            case 0xFB:
                ADDB(EXTENDED(), 5);
                break;
            case 0xFC:
                setD(LD16(EXTENDED(), 6));
                break;
            case 0xFD:
                ST16(getD(), EXTENDED(), 6);
                break;
            case 0xFE:
                regU = LD16(EXTENDED(), 6);
                break;
            case 0xFF:
                ST16(regU, EXTENDED(), 6);
                break;

            default:
                cl += 2;
                break;
        }
    }

    protected void execute10() {
        int opcode = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;

        switch (opcode) {
            case 0x21:
                LBRN();
                break;
            case 0x22:
                LBHI();
                break;
            case 0x23:
                LBLS();
                break;
            case 0x24:
                LBCC();
                break;
            case 0x25:
                LBCS();
                break;
            case 0x26:
                LBNE();
                break;
            case 0x27:
                LBEQ();
                break;
            case 0x28:
                LBVC();
                break;
            case 0x29:
                LBVS();
                break;
            case 0x2A:
                LBPL();
                break;
            case 0x2B:
                LBMI();
                break;
            case 0x2C:
                LBGE();
                break;
            case 0x2D:
                LBLT();
                break;
            case 0x2E:
                LBGT();
                break;
            case 0x2F:
                LBLE();
                break;

            case 0x83:
                CMP16(getD(), IMMED16(), 5);
                break;
            case 0x8C:
                CMP16(regY, IMMED16(), 5);
                break;
            case 0x8E:
                regY = LD16(IMMED16(), 4);
                break;
            case 0x93:
                CMP16(getD(), DIRECT(), 7);
                break;
            case 0x9C:
                CMP16(regY, DIRECT(), 7);
                break;
            case 0x9E:
                regY = LD16(DIRECT(), 6);
                break;
            case 0x9F:
                ST16(regY, DIRECT(), 6);
                break;
            case 0xA3:
                CMP16(getD(), INDEXED(), 7);
                break;
            case 0xAC:
                CMP16(regY, INDEXED(), 7);
                break;
            case 0xAE:
                regY = LD16(INDEXED(), 6);
                break;
            case 0xAF:
                ST16(regY, INDEXED(), 6);
                break;
            case 0xB3:
                CMP16(getD(), EXTENDED(), 8);
                break;
            case 0xBC:
                CMP16(regY, EXTENDED(), 8);
                break;
            case 0xBE:
                regY = LD16(EXTENDED(), 7);
                break;
            case 0xBF:
                ST16(regY, EXTENDED(), 7);
                break;

            case 0xCE:
                regS = LD16(IMMED16(), 4);
                break;
            case 0xDE:
                regS = LD16(DIRECT(), 6);
                break;
            case 0xDF:
                ST16(regS, DIRECT(), 6);
                break;
            case 0xEE:
                regS = LD16(INDEXED(), 6);
                break;
            case 0xEF:
                ST16(regS, INDEXED(), 6);
                break;
            case 0xFE:
                regS = LD16(EXTENDED(), 7);
                break;
            case 0xFF:
                ST16(regS, EXTENDED(), 7);
                break;

            case 0x3F:
                if (vectorTraps) {
                    swiTrap(0xFFF4); // standard SWI2
                }
                break;

            default:
                cl += 2;
                break;
        }
    }

    protected void execute11() {
        int opcode = readByte(regPC);
        regPC = (regPC + 1) & 0xFFFF;

        switch (opcode) {
            case 0x83:
                CMP16(regU, IMMED16(), 5);
                break; // CMPU #imm
            case 0x8C:
                CMP16(regS, IMMED16(), 5);
                break; // CMPS #imm
            case 0x93:
                CMP16(regU, DIRECT(), 7);
                break; // CMPU (direct)
            case 0x9C:
                CMP16(regS, DIRECT(), 7);
                break; // CMPS (direct)
            case 0xA3:
                CMP16(regU, INDEXED(), 7);
                break; // CMPU (indexed)
            case 0xAC:
                CMP16(regS, INDEXED(), 7);
                break; // CMPS (indexed)
            case 0xB3:
                CMP16(regU, EXTENDED(), 8);
                break; // CMPU (extended)
            case 0xBC:
                CMP16(regS, EXTENDED(), 8);
                break; // CMPS (extended)

            case 0x3F:
                if (vectorTraps) {
                    swiTrap(0xFFF2); // standard SWI3
                }
                break;

            default:
                cl += 2;
                break;
        }
    }

    // ========================================================================
    // Processor Interface
    // ========================================================================
    @Override
    public int getProgramCounter() {
        return regPC;
    }

    @Override
    public String getState() {
        getCC();
        return String.format(
                "A=%02X B=%02X X=%04X Y=%04X U=%04X S=%04X PC=%04X DP=%02X CC=%02X",
                regA, regB, regX, regY, regU, regS, regPC, regDP, regCC);
    }

    protected static final Register[] REGISTERS = {
        new Register("CC", 8, "EFHINZVC"),
        new Register("A", 8),
        new Register("B", 8),
        new Register("DP", 8),
        new Register("D", 16, 1),
        new Register("X", 16),
        new Register("Y", 16),
        new Register("U", 16),
        new Register("S", 16),
        new Register("PC", 16)
    };

    @Override
    public Register[] getRegisters() {
        return REGISTERS;
    }

    @Override
    public int getRegisterValue(int index) {
        switch (index) {
            case 0:
                getCC();
                return regCC;
            case 1:
                return regA;
            case 2:
                return regB;
            case 3:
                return regDP;
            case 4:
                return getD();
            case 5:
                return regX;
            case 6:
                return regY;
            case 7:
                return regU;
            case 8:
                return regS;
            case 9:
                return regPC;
            default:
                return 0;
        }
    }

    // ========================================================================
    // Public setters/getters
    // ========================================================================
    public void setPC(int value) {
        regPC = value & 0xFFFF;
    }

    public void setX(int value) {
        regX = value & 0xFFFF;
    }

    public void setY(int value) {
        regY = value & 0xFFFF;
    }

    public void setU(int value) {
        regU = value & 0xFFFF;
    }

    public void setS(int value) {
        regS = value & 0xFFFF;
    }

    public void setA(int value) {
        regA = value & 0xFF;
    }

    public void setB(int value) {
        regB = value & 0xFF;
    }

    public void setDP(int value) {
        regDP = value & 0xFF;
    }

    public int getPC() {
        return regPC;
    }

    public int getX() {
        return regX;
    }

    public int getY() {
        return regY;
    }

    public int getU() {
        return regU;
    }

    public int getS() {
        return regS;
    }

    public int getA() {
        return regA;
    }

    public int getB() {
        return regB;
    }

    public int getDP() {
        return regDP;
    }

    public int getCCReg() {
        return getCC();
    }

    public void andcc(int val) {
        getCC();
        regCC &= val;
        setCC(regCC);
    }

    public void orcc(int val) {
        getCC();
        regCC |= val;
        setCC(regCC);
    }
    /**
     * Execute instructions until 'cycles' cycles have been consumed. This mirrors the reference:
     * micro.FetchUntil(int clock)
     *
     * <p>The reference accumulates cycles in 'cl' and runs until cl > clock. After FetchUntil
     * returns, the consumed cycles are subtracted.
     */
    public void fetchUntil(int cycles) {
        int targetCycles = cycles;
        int startCl = cl;

        while (cl - startCl < targetCycles) {
            if (wait) {
                // If CPU is in CWAI wait state, just consume the cycles
                cl += targetCycles - (cl - startCl);
                break;
            }

            int opcode = readByte(regPC);
            regPC = (regPC + 1) & 0xFFFF;
            executeOpcode(opcode);
        }

        // Account for cycles consumed
        int consumed = cl - startCl;
        cycle(consumed);
    }

    /** Get total cycle count */
    public long getCycles() {
        return cycles + cl;
    }

    public boolean isWaiting() {
        return wait;
    }

    public void clearWait() {
        wait = false;
    }
}
