/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      General Instrument CP1610, the 16-bit CPU used by the Mattel Intellivision.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import java.util.Arrays;
import jemu.core.device.Register;

/**
 * General Instrument CP1610, the 16-bit CPU used by the Mattel Intellivision.
 *
 * <p>The CP1610 has a word-addressed, 16-bit bus. JEMU's Device API calls the accessors
 * readByte/writeByte for historical reasons; values returned by the attached memory device are
 * nevertheless complete CP1610 words.
 *
 * <p>The decoder and flag behaviour follow the GI data sheet as represented by MAME's BSD licensed
 * CP1610 core. All documented instruction groups, including SDBD byte-data operations, are
 * implemented.
 */
public class CP1610 extends Processor {
    private int boardReadByteDirect(int address) {
        boardMemoryAccess(address, false);
        return memory.readByte(address);
    }

    private int boardWriteByteDirect(int address, int value) {
        boardMemoryAccess(address, true);
        return memory.writeByte(address, value);
    }

    public static final int INTRM = 1;

    public static final int FLAG_S = 0x80;
    public static final int FLAG_Z = 0x40;
    public static final int FLAG_OV = 0x20;
    public static final int FLAG_C = 0x10;

    private final int[] r = new int[8];
    private int flags;
    private boolean interruptsEnabled;
    private boolean maskInterrupts;
    private int lastOpcode;
    private int lastInstructionCycles;
    private int pendingBusStallCycles;

    public CP1610(long cyclesPerSecond) {
        super("GI CP1610", cyclesPerSecond);
    }

    @Override
    public void reset() {
        super.reset();
        Arrays.fill(r, 0);
        flags = 0;
        interruptsEnabled = false;
        interruptPending = 0;
        // The Intellivision bus supplies $1000 during IAB after RESET.
        r[7] = 0x1000;
        lastOpcode = 0;
        lastInstructionCycles = 0;
        pendingBusStallCycles = 0;
    }

    private int read(int address) {
        return boardReadByteDirect(address & 0xffff) & 0xffff;
    }

    private void write(int address, int value) {
        boardWriteByteDirect(address & 0xffff, value & 0xffff);
    }

    private int fetch() {
        int value = read(r[7]);
        r[7] = (r[7] + 1) & 0xffff;
        return value;
    }

    private void spend(int count) {
        lastInstructionCycles += count;
        for (int i = 0; i < count; i++) {
            super.cycle();
        }
    }

    private void clearSZ() {
        flags &= ~(FLAG_S | FLAG_Z);
    }

    private void clearSZC() {
        flags &= ~(FLAG_S | FLAG_Z | FLAG_C);
    }

    private void clearSZOC() {
        flags &= ~(FLAG_S | FLAG_Z | FLAG_OV | FLAG_C);
    }

    private void setSZ(int value) {
        value &= 0xffff;
        if (value == 0) flags |= FLAG_Z;
        else if ((value & 0x8000) != 0) flags |= FLAG_S;
    }

    /** Exact SET_COV macro used by the reference core. */
    private void setCOV(int n, int m, boolean subtraction) {
        n &= 0xffff;
        int pp = n + m;
        if ((pp & 0x10000) != 0) flags |= FLAG_C;
        if (((n ^ pp) & (~(m ^ n)) & 0x8000) != 0) flags |= FLAG_OV;
        if (subtraction && m == 0x8000) flags ^= FLAG_OV;
    }

    private void setByteSign() {
        flags &= ~FLAG_S;
        if ((rByteResult & 0x80) != 0) flags |= FLAG_S;
    }

    // Temporary used only to keep the byte-sign helper allocation-free.
    private int rByteResult;

    @Override
    public void step() {
        if (checkBreakpoint(r[7])) return;
        lastInstructionCycles = 0;
        if (pendingBusStallCycles != 0) {
            int stall = pendingBusStallCycles;
            pendingBusStallCycles = 0;
            spend(stall);
        }
        maskInterrupts = false;
        int opcode = fetch() & 0x03ff;
        lastOpcode = opcode;
        execute(opcode, false);

        if (!maskInterrupts && interruptsEnabled && (interruptPending & INTRM) != 0) {
            // PSHR R7, then the Intellivision bus supplies $1004 during IAB.
            write(r[6], r[7]);
            r[6] = (r[6] + 1) & 0xffff;
            r[7] = 0x1004;
            interruptPending &= ~INTRM;
            spend(9);
        }
    }

    /** Adds external BUSRQ wait cycles before the next instruction fetch. */
    public void requestBusStall(int count) {
        if (count > 0) pendingBusStallCycles += count;
    }

    private void execute(int op, boolean sdbd) {
        if (op < 0x040) {
            executeControl(op);
        } else if (op < 0x080) {
            executeShift(op);
        } else if (op < 0x200) {
            executeRegister(op);
        } else if (op < 0x240) {
            executeBranch(op);
        } else {
            executeMemory(op, sdbd);
        }
    }

    private void executeControl(int op) {
        int d = op & 7;
        switch (op >>> 3) {
            case 0:
                switch (d) {
                    case 0:
                        spend(4);
                        break; // HLT
                    case 1:
                        executeSdbd();
                        break;
                    case 2:
                        interruptsEnabled = true;
                        maskInterrupts = true;
                        spend(4);
                        break;
                    case 3:
                        interruptsEnabled = false;
                        maskInterrupts = true;
                        spend(4);
                        break;
                    case 4:
                        executeJump();
                        break;
                    case 5:
                        maskInterrupts = true;
                        spend(4);
                        break; // TCI
                    case 6:
                        flags &= ~FLAG_C;
                        maskInterrupts = true;
                        spend(4);
                        break;
                    case 7:
                        flags |= FLAG_C;
                        maskInterrupts = true;
                        spend(6);
                        break;
                }
                break;
            case 1: // INCR
                r[d] = (r[d] + 1) & 0xffff;
                clearSZ();
                setSZ(r[d]);
                spend(6);
                break;
            case 2: // DECR
                r[d] = (r[d] - 1) & 0xffff;
                clearSZ();
                setSZ(r[d]);
                spend(6);
                break;
            case 3: // COMR
                r[d] ^= 0xffff;
                clearSZ();
                setSZ(r[d]);
                spend(6);
                break;
            case 4:
                { // NEGR
                    clearSZOC();
                    int temp = ((r[d] ^ 0xffff) + 1) & 0xffff;
                    setCOV(0, temp, true);
                    r[d] = temp;
                    setSZ(temp);
                    spend(6);
                    break;
                }
            case 5:
                { // ADCR
                    int add = (flags & FLAG_C) != 0 ? 1 : 0;
                    clearSZOC();
                    setCOV(r[d], add, false);
                    r[d] = (r[d] + add) & 0xffff;
                    setSZ(r[d]);
                    spend(6);
                    break;
                }
            case 6:
                if (d < 4) {
                    r[d] = ((flags & 0xff) << 8) | (flags & 0xff);
                    spend(6);
                } else spend(6); // NOP/SIN
                break;
            case 7: // RSWD
                flags = r[d] & 0xf0;
                spend(6);
                break;
        }
    }

    private void executeJump() {
        int arg1 = fetch();
        int arg2 = fetch();
        int type = arg1 & 0x303;
        int address = ((arg1 & 0x0fc) << 8) | (arg2 & 0x3ff);
        int linkGroup = (type >>> 8) & 3;
        int mode = type & 3;
        if (linkGroup < 3) r[4 + linkGroup] = r[7];
        if (mode != 3) {
            r[7] = address & 0xffff;
            if (mode == 1) interruptsEnabled = true;
            else if (mode == 2) interruptsEnabled = false;
        }
        spend(12);
    }

    private void executeSdbd() {
        int next = fetch() & 0x03ff;
        // SDBD MVO forms are not defined by the chip.
        if (next >= 0x280) executeMemory(next, true);
        else spend(4);
    }

    private void executeShift(int op) {
        int kind = (op - 0x40) >>> 3;
        int reg = op & 3;
        int count = (op & 4) != 0 ? 2 : 1;
        int value = r[reg] & 0xffff;
        maskInterrupts = true;

        if (kind == 0) { // SWAP / DSWAP
            clearSZ();
            if (count == 1) value = ((value << 8) | (value >>> 8)) & 0xffff;
            else {
                int b = value & 0xff;
                value = b | (b << 8);
            }
            r[reg] = value;
            setSZ(value);
            rByteResult = value;
            setByteSign();
            spend(count == 1 ? 6 : 8);
            return;
        }

        if (kind == 1) { // SLL
            clearSZ();
            value = (value << count) & 0xffff;
            r[reg] = value;
            setSZ(value);
        } else if (kind == 2) { // RLC
            int incoming =
                    count == 1
                            ? ((flags & FLAG_C) != 0 ? 1 : 0)
                            : (((flags & FLAG_C) != 0 ? 2 : 0) | ((flags & FLAG_OV) != 0 ? 1 : 0));
            if (count == 1) clearSZC();
            else clearSZOC();
            if ((value & 0x8000) != 0) flags |= FLAG_C;
            if (count == 2 && (value & 0x4000) != 0) flags |= FLAG_OV;
            value = ((value << count) | incoming) & 0xffff;
            r[reg] = value;
            setSZ(value);
        } else if (kind == 3) { // SLLC
            if (count == 1) clearSZC();
            else clearSZOC();
            if ((value & 0x8000) != 0) flags |= FLAG_C;
            if (count == 2 && (value & 0x4000) != 0) flags |= FLAG_OV;
            value = (value << count) & 0xffff;
            r[reg] = value;
            setSZ(value);
        } else if (kind == 4 || kind == 5) { // SLR / SAR
            clearSZ();
            value = kind == 4 ? value >>> count : (((short) value) >> count) & 0xffff;
            r[reg] = value;
            setSZ(value);
            rByteResult = value;
            setByteSign();
        } else if (kind == 6) { // RRC
            int incoming = 0;
            if (count == 1) incoming = (flags & FLAG_C) != 0 ? 0x8000 : 0;
            else {
                if ((flags & FLAG_C) != 0) incoming |= 0x4000;
                if ((flags & FLAG_OV) != 0) incoming |= 0x8000;
            }
            if (count == 1) clearSZC();
            else clearSZOC();
            if ((value & 1) != 0) flags |= FLAG_C;
            if (count == 2 && (value & 2) != 0) flags |= FLAG_OV;
            value = (value >>> count) | incoming;
            r[reg] = value;
            setSZ(value);
            rByteResult = value;
            setByteSign();
        } else { // SARC
            if (count == 1) clearSZC();
            else clearSZOC();
            if ((value & 1) != 0) flags |= FLAG_C;
            if (count == 2 && (value & 2) != 0) flags |= FLAG_OV;
            value = (((short) value) >> count) & 0xffff;
            r[reg] = value;
            setSZ(value);
            rByteResult = value;
            setByteSign();
        }
        spend(count == 1 ? 6 : (kind == 7 ? 6 : 8));
    }

    private void executeRegister(int op) {
        int group = (op >>> 6) & 7;
        int source = (op >>> 3) & 7;
        int dest = op & 7;
        int a = r[source], b = r[dest], result;
        switch (group) {
            case 2: // MOVR / TSTR
                clearSZ();
                if (source != dest) r[dest] = a;
                setSZ(r[dest]);
                spend(6 + (dest > 5 ? 1 : 0));
                break;
            case 3: // ADDR
                clearSZOC();
                setCOV(a, b, false);
                result = (b + a) & 0xffff;
                r[dest] = result;
                setSZ(result);
                spend(6);
                break;
            case 4: // SUBR
                result = binarySubtract(b, a, true);
                r[dest] = result;
                spend(6);
                break;
            case 5: // CMPR
                binarySubtract(b, a, false);
                spend(6);
                break;
            case 6: // ANDR
                clearSZ();
                result = b & a;
                r[dest] = result;
                setSZ(result);
                spend(6);
                break;
            case 7: // XORR / CLRR
                clearSZ();
                result = source == dest ? 0 : b ^ a;
                r[dest] = result;
                setSZ(result);
                spend(6);
                break;
            default:
                spend(4);
                break;
        }
    }

    private int binarySubtract(int destination, int source, boolean store) {
        int addend = (source ^ 0xffff) + 1;
        clearSZOC();
        setCOV(destination, addend, true);
        int result = (destination + addend) & 0xffff;
        setSZ(result);
        return result;
    }

    private void executeBranch(int op) {
        int condition = op & 0x0f;
        boolean reverse = (op & 0x20) != 0;
        int dir = reverse ? 0xffff : 0;
        int offset = fetch();
        boolean take = false;
        if ((op & 0x10) != 0) {
            // BEXT: the Intellivision leaves all external condition inputs low.
            take = false;
        } else {
            boolean s = (flags & FLAG_S) != 0, z = (flags & FLAG_Z) != 0;
            boolean c = (flags & FLAG_C) != 0, v = (flags & FLAG_OV) != 0;
            switch (condition) {
                case 0:
                    take = true;
                    break;
                case 1:
                    take = c;
                    break;
                case 2:
                    take = v;
                    break;
                case 3:
                    take = !s;
                    break;
                case 4:
                    take = z;
                    break;
                case 5:
                    take = s ^ v;
                    break;
                case 6:
                    take = z || (s ^ v);
                    break;
                case 7:
                    take = c ^ s;
                    break;
                case 8:
                    take = false;
                    break; // NOPP
                case 9:
                    take = !c;
                    break;
                case 10:
                    take = !v;
                    break;
                case 11:
                    take = s;
                    break;
                case 12:
                    take = !z;
                    break;
                case 13:
                    take = !(s ^ v);
                    break;
                case 14:
                    take = !(z || (s ^ v));
                    break;
                case 15:
                    take = !(c ^ s);
                    break;
            }
        }
        if (take) {
            r[7] = (r[7] + (offset ^ dir)) & 0xffff;
            spend(9);
        } else spend(7);
    }

    private int memoryOperand(int mode, boolean sdbd) {
        if (!sdbd) {
            if (mode == 0) return read(fetch());
            if (mode == 7) return fetch();
            if (mode == 6) r[6] = (r[6] - 1) & 0xffff;
            int value = read(r[mode]);
            if (mode == 4 || mode == 5) r[mode] = (r[mode] + 1) & 0xffff;
            return value;
        }

        int low, high;
        if (mode == 7) {
            low = fetch() & 0xff;
            high = fetch() & 0xff;
        } else if (mode == 6) {
            r[6] = (r[6] - 1) & 0xffff;
            low = read(r[6]) & 0xff;
            r[6] = (r[6] - 1) & 0xffff;
            high = read(r[6]) & 0xff;
        } else if (mode == 4 || mode == 5) {
            low = read(r[mode]) & 0xff;
            r[mode] = (r[mode] + 1) & 0xffff;
            high = read(r[mode]) & 0xff;
            r[mode] = (r[mode] + 1) & 0xffff;
        } else {
            low = read(r[mode]) & 0xff;
            high = read(r[mode]) & 0xff;
        }
        return low | (high << 8);
    }

    private void executeMemory(int op, boolean sdbd) {
        int operation = (op >>> 6) & 7; // 1=MVO, 2=MVI ... 7=XOR
        int mode = (op >>> 3) & 7;
        int d = op & 7;
        int data, result;
        if (operation == 1) { // MVO
            maskInterrupts = true;
            if (mode == 0) write(fetch(), r[d]);
            else if (mode == 7) {
                write(r[7], r[d]);
                r[7] = (r[7] + 1) & 0xffff;
            } else {
                write(r[mode], r[d]);
                if (mode == 4 || mode == 5 || mode == 6) r[mode] = (r[mode] + 1) & 0xffff;
            }
            spend(mode == 0 ? 11 : 9);
            return;
        }

        data = memoryOperand(mode, sdbd);
        int baseCycles = sdbd ? (mode == 6 ? 17 : 14) : (mode == 0 ? 10 : (mode == 6 ? 11 : 8));
        switch (operation) {
            case 2: // MVI
                r[d] = data;
                break;
            case 3: // ADD
                clearSZOC();
                setCOV(r[d], data, false);
                result = (r[d] + data) & 0xffff;
                r[d] = result;
                setSZ(result);
                break;
            case 4: // SUB
                r[d] = binarySubtract(r[d], data, true);
                break;
            case 5: // CMP
                binarySubtract(r[d], data, false);
                break;
            case 6: // AND
                clearSZ();
                r[d] &= data;
                setSZ(r[d]);
                break;
            case 7: // XOR
                clearSZ();
                r[d] ^= data;
                r[d] &= 0xffff;
                setSZ(r[d]);
                break;
            default:
                break;
        }
        spend(baseCycles);
    }

    public int getRegister(int index) {
        return r[index & 7];
    }

    public int getFlags() {
        return flags;
    }

    public int getLastOpcode() {
        return lastOpcode;
    }

    public int getLastInstructionCycles() {
        return lastInstructionCycles;
    }

    public boolean isInterruptsEnabled() {
        return interruptsEnabled;
    }

    @Override
    public int getProgramCounter() {
        return r[7];
    }

    @Override
    public void stepOver() {
        step();
    }

    @Override
    public String getState() {
        return String.format(
                "R0=%04X R1=%04X R2=%04X R3=%04X R4=%04X R5=%04X R6=%04X R7=%04X S=%d Z=%d O=%d C=%d",
                r[0],
                r[1],
                r[2],
                r[3],
                r[4],
                r[5],
                r[6],
                r[7],
                (flags & FLAG_S) != 0 ? 1 : 0,
                (flags & FLAG_Z) != 0 ? 1 : 0,
                (flags & FLAG_OV) != 0 ? 1 : 0,
                (flags & FLAG_C) != 0 ? 1 : 0);
    }

    private static final Register[] REGISTERS = {
        new Register("Flags", 8, "SZOC"),
        new Register("R0", 16),
        new Register("R1", 16),
        new Register("R2", 16),
        new Register("R3", 16),
        new Register("R4", 16),
        new Register("R5", 16),
        new Register("R6", 16),
        new Register("R7/PC", 16, 1)
    };

    @Override
    public Register[] getRegisters() {
        return REGISTERS;
    }

    @Override
    public int getRegisterValue(int index) {
        return index == 0 ? flags : r[(index - 1) & 7];
    }

    @Override
    public void setRegisterValue(int index, int value) {
        if (index == 0) flags = value & 0xf0;
        else r[(index - 1) & 7] = value & 0xffff;
    }
}
