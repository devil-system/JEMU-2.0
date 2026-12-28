/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Texas Instruments TMS9900 processor.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import jemu.core.device.Register;

/**
 * Texas Instruments TMS9900 processor.
 *
 * <p>The 9900 is a 16-bit, big-endian processor with an external workspace: R0-R15 are sixteen
 * words in memory selected by WP. This implementation is intentionally bus-oriented; all memory and
 * CRU accesses go through the devices supplied by the TI-99 system.
 */
public class TMS9900 extends Processor {

    public interface CRU {
        void write(int address, int value);

        int read(int address);
    }

    private static final int LGT = 0x8000;
    private static final int AGT = 0x4000;
    private static final int EQ = 0x2000;
    private static final int C = 0x1000;
    private static final int OV = 0x0800;
    private static final int OP = 0x0400;
    private static final int XOP = 0x0200;

    private static final Register[] REGISTERS = {
        new Register("WP", 16),
        new Register("PC", 16),
        new Register("ST", 16, "L A E C O P X I"),
        new Register("R0", 16),
        new Register("R1", 16),
        new Register("R2", 16),
        new Register("R3", 16),
        new Register("R4", 16),
        new Register("R5", 16),
        new Register("R6", 16),
        new Register("R7", 16),
        new Register("R8", 16),
        new Register("R9", 16),
        new Register("R10", 16),
        new Register("R11", 16),
        new Register("R12", 16),
        new Register("R13", 16),
        new Register("R14", 16),
        new Register("R15", 16)
    };

    private int wp;
    private int pc;
    private int st;
    private int xpc;
    private boolean idle;
    private CRU cru;

    private static final class Operand {
        int address;
        int mode;
        int reg;
        boolean directRegister;
    }

    public TMS9900(long cyclesPerSecond) {
        super("TMS9900", cyclesPerSecond);
    }

    public TMS9900() {
        this(3000000L);
    }

    public void setCRU(CRU value) {
        cru = value;
    }

    public CRU getCRU() {
        return cru;
    }

    @Override
    public void reset() {
        super.reset();
        idle = false;
        xpc = 0;
        st = 0;
        if (memory != null) {
            interruptPending = 0;
            loadContext(0, 0);
        }
    }

    private void loadContext(int vector, int level) {
        int oldWp = wp;
        int oldPc = pc;
        int oldSt = st;
        int newWp = readWord(vector);
        if (vector != 0) {
            writeWord((newWp + 26) & 0xfffe, oldWp);
            writeWord((newWp + 28) & 0xfffe, oldPc);
            writeWord((newWp + 30) & 0xfffe, oldSt);
        }
        wp = newWp & 0xfffe;
        pc = readWord((vector + 2) & 0xffff) & 0xfffe;
        // The accepted interrupt level becomes the new mask. This prevents
        // the level-1 console IRQ from re-entering the ISR before its first
        // LIMI instruction; RTWP later restores the caller's status.
        st = (st & 0xfff0) | Math.max(0, level - 1);
        idle = false;
    }

    /** Trigger a 9900 context-switch interrupt. Vector 0000 is reset. */
    public void triggerInterrupt(int vector, int level) {
        if (memory != null) {
            loadContext(vector & 0xfffe, level);
            cycle(22);
        }
    }

    @Override
    public void setInterrupt(int mask) {
        interruptPending |= mask;
    }

    @Override
    public void clearInterrupt(int mask) {
        interruptPending &= ~mask;
    }

    public int getWorkspacePointer() {
        return wp;
    }

    public int getStatus() {
        return st;
    }

    public void setWorkspacePointer(int value) {
        wp = value & 0xfffe;
    }

    public void setStatus(int value) {
        st = value & 0xffff;
    }

    public int getXPC() {
        return xpc;
    }

    public boolean isIdle() {
        return idle;
    }

    @Override
    public int getProgramCounter() {
        return pc;
    }

    public void setProgramCounter(int value) {
        pc = value & 0xfffe;
    }

    @Override
    public String getState() {
        return String.format(
                "WP=%04X PC=%04X ST=%04X R0=%04X R1=%04X R2=%04X R3=%04X",
                wp, pc, st, getRegister(0), getRegister(1), getRegister(2), getRegister(3));
    }

    @Override
    public Register[] getRegisters() {
        return REGISTERS;
    }

    @Override
    public int getRegisterValue(int index) {
        if (index == 0) return wp;
        if (index == 1) return pc;
        if (index == 2) return st;
        if (index >= 3 && index < 19) return getRegister(index - 3);
        throw new IllegalArgumentException("TMS9900 register " + index);
    }

    @Override
    public void setRegisterValue(int index, int value) {
        value &= 0xffff;
        if (index == 0) wp = value & 0xfffe;
        else if (index == 1) pc = value & 0xfffe;
        else if (index == 2) st = value;
        else if (index >= 3 && index < 19) setRegister(index - 3, value);
        else throw new IllegalArgumentException("TMS9900 register " + index);
    }

    public int getRegister(int register) {
        return readWord((wp + ((register & 15) << 1)) & 0xffff);
    }

    public void setRegister(int register, int value) {
        writeWord((wp + ((register & 15) << 1)) & 0xffff, value);
    }

    @Override
    protected int readWord(int address) {
        address &= 0xfffe;
        int high = readByte(address) & 0xff;
        int low = readByte((address + 1) & 0xffff) & 0xff;
        return (high << 8) | low;
    }

    @Override
    protected void writeWord(int address, int value) {
        address &= 0xfffe;
        writeByte((address + 1) & 0xffff, value & 0xff);
        writeByte(address, (value >>> 8) & 0xff);
    }

    private int readCpuByte(int address) {
        return readByte(address & 0xffff) & 0xff;
    }

    protected void writeCpuByte(int address, int value) {
        // The 9900 performs a read-before-write bus cycle for byte writes and
        // preserves the byte on the other lane.  This matters for workspace
        // registers and for devices that decode only the even lane.
        int a = address & 0xffff;
        int old = readWord(a);
        int merged =
                (a & 1) == 0
                        ? ((old & 0x00ff) | ((value & 0xff) << 8))
                        : ((old & 0xff00) | (value & 0xff));
        writeWord(a, merged);
    }

    private int fetchWord() {
        int value = readWord(pc);
        pc = (pc + 2) & 0xfffe;
        return value;
    }

    private Operand operand(int mode, int reg, boolean byteOperation) {
        Operand result = new Operand();
        result.mode = mode & 3;
        result.reg = reg & 15;
        result.directRegister = result.mode == 0;
        int registerAddress = (wp + (result.reg << 1)) & 0xffff;
        switch (result.mode) {
            case 0:
                result.address = registerAddress;
                break;
            case 1:
                result.address = readWord(registerAddress);
                break;
            case 2:
                int displacement = fetchWord();
                result.address =
                        (result.reg == 0)
                                ? displacement
                                : (displacement + readWord(registerAddress));
                break;
            default:
                result.address = readWord(registerAddress);
                writeWord(registerAddress, result.address + (byteOperation ? 1 : 2));
                break;
        }
        result.address &= 0xffff;
        return result;
    }

    private int value(Operand op, boolean byteOperation) {
        return byteOperation ? readCpuByte(op.address) : readWord(op.address);
    }

    private void store(Operand op, int value, boolean byteOperation) {
        if (byteOperation) writeCpuByte(op.address, value);
        else writeWord(op.address, value);
    }

    private int source(int op, boolean byteOperation) {
        return value(operand((op >>> 4) & 3, op & 15, byteOperation), byteOperation);
    }

    private Operand sourceOperand(int op, boolean byteOperation) {
        return operand((op >>> 4) & 3, op & 15, byteOperation);
    }

    private Operand destinationOperand(int op, boolean byteOperation) {
        return operand((op >>> 10) & 3, (op >>> 6) & 15, byteOperation);
    }

    /** Format III destinations are always workspace registers. */
    private Operand registerDestination(int op) {
        Operand result = new Operand();
        result.mode = 0;
        result.reg = (op >>> 6) & 15;
        result.directRegister = true;
        result.address = (wp + (result.reg << 1)) & 0xffff;
        return result;
    }

    private void logicFlags(int value, boolean byteOperation) {
        int v = value & (byteOperation ? 0xff : 0xffff);
        // Word instructions leave the parity, carry and overflow bits alone;
        // byte instructions redefine parity as well.  The console GPL
        // interpreter relies on these status-bit preservation rules.
        st &= ~(LGT | AGT | EQ | (byteOperation ? OP : 0));
        if (v != 0) st |= LGT;
        if (v != 0 && v < (byteOperation ? 0x80 : 0x8000)) st |= AGT;
        if (v == 0) st |= EQ;
        if (byteOperation && (Integer.bitCount(v) & 1) != 0) st |= OP;
    }

    private void compareFlags(int source, int dest, boolean byteOperation) {
        int mask = byteOperation ? 0xff : 0xffff;
        int sign = byteOperation ? 0x80 : 0x8000;
        source &= mask;
        dest &= mask;
        st &= ~(LGT | AGT | EQ | (byteOperation ? OP : 0));
        if (source > dest) st |= LGT;
        if (source == dest) st |= EQ;
        if ((source & sign) == (dest & sign)) {
            if (source > dest) st |= AGT;
        } else if ((dest & sign) != 0) {
            st |= AGT;
        }
        if (byteOperation && (Integer.bitCount(source) & 1) != 0) st |= OP;
    }

    private void arithmeticFlags(
            int left, int right, int result, boolean subtract, boolean byteOperation) {
        int mask = byteOperation ? 0xff : 0xffff;
        int sign = byteOperation ? 0x80 : 0x8000;
        int a = left & mask;
        int b = right & mask;
        int r = result & mask;
        st &= ~(LGT | AGT | EQ | C | OV | (byteOperation ? OP : 0));
        if (r != 0) st |= LGT;
        if (r != 0 && r < sign) st |= AGT;
        if (r == 0) st |= EQ;
        if (byteOperation && (Integer.bitCount(r) & 1) != 0) st |= OP;
        if (!subtract) {
            if (r < a) st |= C;
            if (((a & sign) == (b & sign)) && ((r & sign) != (a & sign))) st |= OV;
        } else {
            if (r < a || b == 0) st |= C;
            if (((a & sign) != (b & sign)) && ((r & sign) != (a & sign))) st |= OV;
        }
    }

    private void relativeJump(boolean condition, int displacement) {
        if (condition) {
            if (xpc != 0) pc = xpc;
            pc = (pc + (byte) displacement * 2) & 0xfffe;
        }
    }

    private int cruRead(int address) {
        return cru == null ? 1 : (cru.read(address) & 1);
    }

    private void cruWrite(int address, int value) {
        if (cru != null) cru.write(address, value & 1);
    }

    private int cruBase() {
        return (readWord((wp + 24) & 0xffff) >>> 1) & 0x0fff;
    }

    private void executeShift(int op, int kind) {
        int count = (op >>> 4) & 15;
        int register = op & 15;
        if (count == 0) {
            count = getRegister(0) & 15;
            if (count == 0) count = 16;
        }
        Operand operand = new Operand();
        operand.address = (wp + (register << 1)) & 0xffff;
        int value = readWord(operand.address);
        int carry = 0;
        int originalSign = value & 0x8000;
        if (kind == 2) st &= ~OV; // SLA is the only shift that defines OV.
        for (int i = 0; i < count; i++) {
            if (kind == 0) {
                carry = value & 1;
                value = (value >>> 1) | originalSign;
            } else if (kind == 1) {
                carry = value & 1;
                value >>>= 1;
            } else if (kind == 2) {
                carry = (value >>> 15) & 1;
                value = (value << 1) & 0xffff;
                if (((value ^ originalSign) & 0x8000) != 0) st |= OV;
            } else {
                carry = value & 1;
                value = (value >>> 1) | (carry << 15);
            }
        }
        writeWord(operand.address, value);
        st &= ~(LGT | AGT | EQ | C);
        if (value != 0) st |= LGT;
        if (value != 0 && value < 0x8000) st |= AGT;
        if (value == 0) st |= EQ;
        if (carry != 0) st |= C;
    }

    private void executeSingle(int op, int kind) {
        Operand operand = sourceOperand(op, false);
        int value = readWord(operand.address);
        int result = value;
        switch (kind) {
            case 0: // CLR and SETO do not alter status bits on the 9900.
                store(operand, 0, false);
                return;
            case 1:
                store(operand, 0xffff, false);
                return;
            case 2: // NEG
                result = (~value + 1) & 0xffff;
                store(operand, result, false);
                st &= ~(LGT | AGT | EQ | C | OV);
                setWordResultFlags(result);
                if (result == 0) st |= C;
                if (result == 0x8000) st |= OV;
                return;
            case 3: // INV
                result = (~value) & 0xffff;
                store(operand, result, false);
                logicFlags(result, false);
                return;
            case 4:
                result = (value + 1) & 0xffff;
                break;
            case 5:
                result = (value + 2) & 0xffff;
                break;
            case 6:
                result = (value - 1) & 0xffff;
                break;
            case 7:
                result = (value - 2) & 0xffff;
                break;
            case 8: // SWPB does not alter status bits.
                store(operand, ((value & 0xff) << 8) | (value >>> 8), false);
                return;
            case 9: // ABS sets flags from the original operand, not the result.
                result = (value & 0x8000) != 0 ? ((~value + 1) & 0xffff) : value;
                store(operand, result, false);
                st &= ~(LGT | AGT | EQ | C | OV);
                setWordResultFlags(value);
                if (value == 0) st |= C;
                if (value == 0x8000) st |= OV;
                return;
        }
        store(operand, result, false);
        int amount = (kind == 5 || kind == 7) ? 2 : 1;
        boolean subtract = kind == 6 || kind == 7;
        arithmeticFlags(value, amount, result, subtract, false);
    }

    private void setWordResultFlags(int value) {
        int v = value & 0xffff;
        st &= ~(LGT | AGT | EQ);
        if (v != 0) st |= LGT;
        if (v != 0 && v < 0x8000) st |= AGT;
        if (v == 0) st |= EQ;
    }

    private void executeTwoOperand(int op, int operation) {
        boolean byteOperation = (op & 0x1000) != 0;
        Operand source = sourceOperand(op, byteOperation);
        int left = value(source, byteOperation);
        Operand destination = destinationOperand(op, byteOperation);
        int right = value(destination, byteOperation);
        int result;
        switch (operation) {
            case 0:
                result = (~left) & right;
                logicFlags(result, byteOperation);
                break; // SZC/SZCB
            case 1:
                result = right - left;
                arithmeticFlags(right, left, result, true, byteOperation);
                break; // S/SB
            case 2:
                compareFlags(left, right, byteOperation);
                return; // C/CB
            case 3:
                result = right + left;
                arithmeticFlags(right, left, result, false, byteOperation);
                break; // A/AB
            case 4:
                result = left;
                logicFlags(result, byteOperation);
                break; // MOV/MOVB
            case 5:
                result = left | right;
                logicFlags(result, byteOperation);
                break; // SOC/SOCB
            default:
                result = right;
        }
        store(destination, result, byteOperation);
    }

    private void executeImmediate(int op, int kind) {
        int registerAddress = (wp + ((op & 15) << 1)) & 0xffff;
        int immediate = 0;
        if (kind <= 4 || kind == 7 || kind == 8) immediate = fetchWord();
        int old;
        switch (kind) {
            case 0:
                writeWord(registerAddress, immediate);
                logicFlags(immediate, false);
                break; // LI
            case 1:
                old = readWord(registerAddress);
                int add = (old + immediate) & 0xffff;
                writeWord(registerAddress, add);
                arithmeticFlags(old, immediate, add, false, false);
                break;
            case 2:
                old = readWord(registerAddress);
                int and = old & immediate;
                writeWord(registerAddress, and);
                logicFlags(and, false);
                break;
            case 3:
                old = readWord(registerAddress);
                int or = old | immediate;
                writeWord(registerAddress, or);
                logicFlags(or, false);
                break;
            case 4:
                // CI compares the register (the decoded destination) with
                // the immediate operand. Its LGT/AGT result is therefore
                // register-versus-immediate, unlike format-I C where the
                // source operand is the first comparison value.
                compareFlags(readWord(registerAddress), immediate, false);
                break;
            case 5:
                writeWord(registerAddress, wp);
                break;
            case 6:
                writeWord(registerAddress, st);
                break;
            case 7:
                wp = immediate & 0xfffe;
                break;
            case 8:
                st = (st & 0xfff0) | (immediate & 15);
                break;
        }
    }

    private void executeCRU(int op, boolean storeOperation) {
        int count = (op >>> 6) & 15;
        if (count == 0) count = 16;
        int base = cruBase();
        Operand operand = sourceOperand(op, count < 9);
        // STCR builds a fresh value from the CRU bits; it must not seed the
        // result with the previous byte in the destination register. LDCR,
        // on the other hand, obtains its data from the source operand.
        int data = storeOperation ? value(operand, count < 9) : 0;
        if (!storeOperation) {
            int bit = 1;
            for (int i = 0; i < count; i++, bit <<= 1) if (cruRead(base + i) != 0) data |= bit;
            store(operand, data, count < 9);
            if (count < 9) logicFlags(data, true);
            else logicFlags(data, false);
        } else {
            data = value(operand, count < 9);
            int bit = 1;
            for (int i = 0; i < count; i++, bit <<= 1)
                cruWrite(base + i, (data & bit) != 0 ? 1 : 0);
            if (count < 9) logicFlags(data, true);
            else logicFlags(data, false);
        }
    }

    private void executeJump(int op) {
        int conditionCode = (op >>> 8) & 15;
        boolean condition;
        switch (conditionCode) {
            case 0:
                condition = true;
                break; // JMP
            case 1:
                condition = (st & AGT) == 0 && (st & EQ) == 0;
                break;
            case 2:
                condition = (st & LGT) == 0 || (st & EQ) != 0;
                break;
            case 3:
                condition = (st & EQ) != 0;
                break;
            case 4:
                condition = (st & LGT) != 0 || (st & EQ) != 0;
                break;
            case 5:
                condition = (st & AGT) != 0;
                break;
            case 6:
                condition = (st & EQ) == 0;
                break;
            case 7:
                condition = (st & C) == 0;
                break;
            case 8:
                condition = (st & C) != 0;
                break;
            case 9:
                condition = (st & OV) == 0;
                break;
            case 10:
                condition = (st & LGT) == 0 && (st & EQ) == 0;
                break; // JL
            case 11:
                condition = (st & LGT) != 0 && (st & EQ) == 0;
                break; // JH
            case 12:
                condition = (st & OP) != 0;
                break;
            case 13:
                condition = true;
                break; // SBO is handled by caller
            case 14:
                condition = true;
                break; // SBZ
            default:
                condition = true;
                break; // TB
        }
        relativeJump(condition, op & 0xff);
    }

    private void executeBranch(int op, boolean link) {
        Operand operand = sourceOperand(op, false);
        int target = operand.address;
        if (link) setRegister(11, pc);
        pc = target & 0xfffe;
    }

    private void executeBLWP(int op) {
        Operand operand = sourceOperand(op, false);
        int vector = operand.address;
        int oldWp = wp, oldPc = pc, oldSt = st;
        int newWp = readWord(vector);
        wp = newWp & 0xfffe;
        writeWord((wp + 26) & 0xffff, oldWp);
        writeWord((wp + 28) & 0xffff, oldPc);
        writeWord((wp + 30) & 0xffff, oldSt);
        pc = readWord((vector + 2) & 0xffff) & 0xfffe;
        // BLWP loads a new workspace and PC but does not alter the status
        // register.  Interrupt context switches use the separate interrupt
        // entry path below, which applies the mask transition.
    }

    private void executeX(int op) {
        Operand operand = sourceOperand(op, false);
        int nested = readWord(operand.address);
        xpc = pc;
        execute(nested, true);
        xpc = 0;
    }

    private void executeXOP(int op) {
        Operand operand = sourceOperand(op, false);
        int address = operand.address;
        int vector = 0x0040 + (((op >>> 6) & 15) << 2);
        int oldWp = wp, oldPc = pc, oldSt = st;
        int newWp = readWord(vector);
        wp = newWp & 0xfffe;
        writeWord((wp + 22) & 0xffff, address);
        writeWord((wp + 26) & 0xffff, oldWp);
        writeWord((wp + 28) & 0xffff, oldPc);
        writeWord((wp + 30) & 0xffff, oldSt);
        pc = readWord(vector + 2) & 0xfffe;
        st |= XOP;
    }

    private void execute(int op, boolean nested) {
        int top = op & 0xf000;
        if (top == 0x0000) {
            int group = (op >>> 8) & 15;
            if (group == 2) {
                int sub = (op >>> 5) & 7;
                if (sub <= 7) executeImmediate(op, sub);
            } else if (group == 3) {
                int sub = (op >>> 5) & 7;
                if (sub == 0) executeImmediate(op, 8);
                else if (sub == 2) idle = true;
                else if (sub == 3) st &= 0xfff0;
                else if (sub == 4) {
                    st = readWord(wp + 30);
                    pc = readWord(wp + 28) & 0xfffe;
                    wp = readWord(wp + 26) & 0xfffe;
                }
            } else if (group == 4) {
                int sub = (op >>> 6) & 3;
                if (sub == 0) executeBLWP(op);
                else if (sub == 1) executeBranch(op, false);
                else if (sub == 2) executeX(op);
                else executeSingle(op, 0);
            } else if (group == 5) {
                executeSingle(op, 2 + ((op >>> 6) & 3)); // NEG, INV, INC, INCT
            } else if (group == 6) {
                int sub = (op >>> 6) & 3;
                if (sub == 0) executeSingle(op, 6);
                else if (sub == 1) executeSingle(op, 7);
                else if (sub == 2) executeBranch(op, true);
                else executeSingle(op, 8);
            } else if (group == 7) {
                int sub = (op >>> 6) & 3;
                if (sub == 0) executeSingle(op, 1);
                else if (sub == 1) executeSingle(op, 9);
            } else if (group == 8) executeShift(op, 0);
            else if (group == 9) executeShift(op, 1);
            else if (group == 10) executeShift(op, 2);
            else if (group == 11) executeShift(op, 3);
        } else if (top == 0x1000) {
            int group = (op >>> 8) & 15;
            if (group <= 12) executeJump(op);
            else if (group == 13) cruWrite(cruBase() + (byte) (op & 0xff), 1);
            else if (group == 14) cruWrite(cruBase() + (byte) (op & 0xff), 0);
            else if (group == 15) {
                // TB changes only EQ; LGT/AGT, carry, overflow and parity
                // retain their previous values.
                if (cruRead(cruBase() + (byte) (op & 0xff)) != 0) st |= EQ;
                else st &= ~EQ;
            }
        } else if (top == 0x2000) {
            int group = (op >>> 10) & 3;
            if (group == 0) { // COC
                int a = source(op, false);
                int b = value(registerDestination(op), false);
                if ((a & b) == a) st |= EQ;
                else st &= ~EQ;
            } else if (group == 1) { // CZC
                int a = source(op, false);
                int b = value(registerDestination(op), false);
                if ((a & b) == 0) st |= EQ;
                else st &= ~EQ;
            } else if (group == 2) {
                Operand source = sourceOperand(op, false);
                int left = value(source, false);
                Operand destination = registerDestination(op);
                int right = value(destination, false);
                int result = left ^ right;
                store(destination, result, false);
                logicFlags(result, false);
            } else executeXOP(op);
        } else if (top == 0x3000) {
            int group = (op >>> 10) & 3;
            if (group == 0) executeCRU(op, true);
            else if (group == 1) executeCRU(op, false);
            else if (group == 2) {
                int a = source(op, false);
                int dAddress = (wp + (((op >>> 6) & 15) << 1)) & 0xffff;
                int b = readWord(dAddress);
                long product = (long) a * b;
                writeWord(dAddress, (int) ((product >>> 16) & 0xffff));
                writeWord((dAddress + 2) & 0xffff, (int) product);
            } else {
                int divisor = source(op, false);
                int dAddress = (wp + (((op >>> 6) & 15) << 1)) & 0xffff;
                int high = readWord(dAddress);
                if (divisor != 0 && high < divisor) {
                    st &= ~OV;
                    long dividend = ((long) high << 16) | readWord((dAddress + 2) & 0xffff);
                    writeWord(dAddress, (int) (dividend / divisor));
                    writeWord((dAddress + 2) & 0xffff, (int) (dividend % divisor));
                } else st |= OV;
            }
        } else {
            int group = (op >>> 12) & 15;
            if (group >= 4 && group <= 15) {
                int operation =
                        group == 4 || group == 5
                                ? 0
                                : group == 6 || group == 7
                                        ? 1
                                        : group == 8 || group == 9
                                                ? 2
                                                : group == 10 || group == 11
                                                        ? 3
                                                        : group == 12 || group == 13 ? 4 : 5;
                executeTwoOperand(op, operation);
            }
        }
    }

    private Operand newAddress(int address) {
        Operand result = new Operand();
        result.address = address & 0xffff;
        return result;
    }

    @Override
    public void step() {
        if (memory == null) return;
        // A level-1 VDP interrupt is accepted when it is above the current
        // mask (the mask is a blocking threshold, not an enable bit).  The
        // interrupt entry then leaves the CPU at mask level zero, as on the
        // 9900/9901 pair.
        if (interruptPending != 0 && (st & 15) >= 1) {
            triggerInterrupt(0x0004, 1);
            return;
        }
        if (idle) {
            cycle(1);
            return;
        }
        int op = fetchWord();
        execute(op, false);
        cycle(8);
        if (checkBreakpoint((pc - 2) & 0xffff)) return;
    }

    @Override
    public void stepOver() {
        step();
    }
}
