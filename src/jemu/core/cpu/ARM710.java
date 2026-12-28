/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements ARM710 CPU execution and machine integration.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import java.util.Arrays;

/**
 * ARM710 ARMv3 core. CPSR/SPSR, banked exceptions and legacy 26-bit PC/PSR. Derived from JEMU ARM2;
 * deliberately independent of the GBA ARM7TDMI core.
 */
public final class ARM710 extends Processor {
    private int boardreadByte(int address) {
        boardMemoryAccess(address, false);
        return memory.readByte(address);
    }

    private int boardwriteByte(int address, int value) {
        boardMemoryAccess(address, true);
        return memory.writeByte(address, value);
    }

    private int boardreadMemoryDword(int address) {
        boardMemoryAccess(address, false);
        return memory.readMemoryDword(address);
    }

    private int boardwriteMemoryDword(int address, int value) {
        boardMemoryAccess(address, true);
        return memory.writeMemoryDword(address, value);
    }

    private int boardFetch(Bus bus, int address) {
        boardMemoryAccess(address, false);
        return bus.fetch32(address);
    }

    public static final int ADDRESS = 0x03fffffc,
            N = 0x80000000,
            Z = 0x40000000,
            C = 0x20000000,
            V = 0x10000000,
            I = 0x80,
            F = 0x40;
    private final int[] r = new int[16], user = new int[7], fiq = new int[7];
    private final int[][] bank = new int[16][2];
    private final int[] savedPSR = new int[16];
    private int pc, psr, at;
    private boolean shiftCarry, branched;
    /**
     * Cached ARM710.Bus view of the memory device: avoids an instanceof/cast per fetched
     * instruction and per data access.
     */
    private Bus bus;

    private jemu.core.device.Device busOwner;

    private Bus bus() {
        if (memory != busOwner) {
            busOwner = memory;
            bus = memory instanceof Bus ? (Bus) memory : null;
        }
        return bus;
    }

    public ARM710() {
        super("ARM710", 40000000);
        reset();
    }
    /**
     * Number of ARM clocks between calls into the cycle device. The Risc PC drives its IOMD from a
     * 2 MHz tick derived from the 40 MHz ARM clock, so calling the machine once every 20 cycles
     * keeps that same tick rate while removing 95% of the per-cycle virtual calls from the
     * interpreter loop. The default of 1 preserves the classic one-call-per-cycle contract.
     */
    private int cycleDivide = 1, cycleCounter;

    public void setCycleDivide(int clocks) {
        cycleDivide = Math.max(1, clocks);
        cycleCounter = 0;
    }

    @Override
    public void cycle() {
        cycles++;
        if (cycleDevice != null && ++cycleCounter >= cycleDivide) {
            cycleCounter = 0;
            cycleDevice.cycle();
        }
    }

    public void reset() {
        super.reset();
        cycleCounter = 0;
        Arrays.fill(r, 0);
        Arrays.fill(user, 0);
        Arrays.fill(fiq, 0);
        for (int[] b : bank) Arrays.fill(b, 0);
        pc = 0;
        psr = I | F | 3;
        interruptPending = 0;
    }

    public int getProgramCounter() {
        return pc;
    }

    public int getRegister(int n) {
        return n == 15 ? pc | (mode32() ? 0 : legacyPSR()) : r[n];
    }

    public void setRegister(int n, int value) {
        if (n == 15) {
            pc = value & addressMask();
            if (!mode32()) status26(value);
        } else r[n] = value;
    }

    public int getPSR() {
        return psr;
    }

    public jemu.core.device.Register[] getRegisters() {
        jemu.core.device.Register[] out = new jemu.core.device.Register[17];
        for (int i = 0; i < 16; i++) out[i] = new jemu.core.device.Register("R" + i, 32);
        out[16] = new jemu.core.device.Register("PSR", 32);
        return out;
    }

    public int getRegisterValue(int n) {
        return n == 16 ? psr : getRegister(n);
    }

    public void setRegisterValue(int n, int value) {
        if (n == 16) status(value);
        else setRegister(n, value);
    }

    public String getState() {
        return String.format(
                "ARM710 PC=%08X PSR=%08X R0=%08X R1=%08X R13=%08X R14=%08X",
                pc, psr, r[0], r[1], r[13], r[14]);
    }

    private boolean mode32() {
        return (psr & 16) != 0;
    }

    private int addressMask() {
        return mode32() ? ~3 : ADDRESS;
    }

    private int legacyPSR() {
        return (psr & 0xf0000000) | ((psr & 0xc0) << 20) | (psr & 3);
    }

    private int key() {
        int m = psr & 15;
        return m == 15 ? 0 : m;
    }

    private void status26(int value) {
        status((value & 0xf0000000) | ((value >>> 20) & 0xc0) | (value & 3));
    }

    private void status(int value) {
        int old = key(), mode = value & 15;
        if (mode == 15) mode = 0;
        if (old != mode) {
            if (old == 1) {
                System.arraycopy(r, 8, fiq, 0, 7);
                System.arraycopy(user, 0, r, 8, 7);
            } else {
                bank[old][0] = r[13];
                bank[old][1] = r[14];
            }
            if (mode == 1) {
                System.arraycopy(r, 8, user, 0, 5);
                user[5] = bank[0][0];
                user[6] = bank[0][1];
                System.arraycopy(fiq, 0, r, 8, 7);
            } else {
                r[13] = bank[mode][0];
                r[14] = bank[mode][1];
            }
        }
        psr = value & 0xf00000df;
    }

    private int reg(int n) {
        return n == 15 ? ((at + 8) & addressMask()) | (mode32() ? 0 : legacyPSR()) : r[n];
    }

    private int base(int n) {
        return n == 15 ? (at + 8) & addressMask() : r[n];
    }

    private void resultPC(int value, boolean restore) {
        if (restore) {
            if (mode32()) status(savedPSR[key()]);
            else status26(key() == 0 ? (legacyPSR() & 0x0fffffff) | (value & 0xf0000000) : value);
        }
        pc = value & addressMask();
        branched = true;
    }

    private void exception(int vector, int mode, int link, boolean fast) {
        int saved = psr;
        Bus b = bus();
        boolean wide = b != null && (b.cp15Read(1) & 16) != 0;
        int lr = (mode32() || wide) ? link : (link & ADDRESS) | legacyPSR();
        if (!mode32() && wide) lr &= ADDRESS;
        if (!wide && mode >= 3) mode = 3;
        status((saved & 0xf00000c0) | I | (fast ? F : 0) | mode | (wide ? 16 : 0));
        savedPSR[key()] = saved;
        r[14] = lr;
        pc = vector;
        branched = true;
    }

    private boolean condition(int cond) {
        boolean n = (psr & N) != 0, z = (psr & Z) != 0, c = (psr & C) != 0, v = (psr & V) != 0;
        switch (cond) {
            case 0:
                return z;
            case 1:
                return !z;
            case 2:
                return c;
            case 3:
                return !c;
            case 4:
                return n;
            case 5:
                return !n;
            case 6:
                return v;
            case 7:
                return !v;
            case 8:
                return c && !z;
            case 9:
                return !c || z;
            case 10:
                return n == v;
            case 11:
                return n != v;
            case 12:
                return !z && n == v;
            case 13:
                return z || n != v;
            case 14:
                return true;
            default:
                return false;
        }
    }

    private int shift(int value, int kind, int count, boolean byRegister) {
        shiftCarry = (psr & C) != 0;
        if (count == 0) {
            if (byRegister || kind == 0) return value;
            if (kind == 3) {
                shiftCarry = (value & 1) != 0;
                return (value >>> 1) | ((psr & C) != 0 ? N : 0);
            }
            count = 32;
        }
        switch (kind) {
            case 0:
                shiftCarry = count <= 32 && ((value >>> (32 - count)) & 1) != 0;
                return count >= 32 ? 0 : value << count;
            case 1:
                shiftCarry = count <= 32 && ((value >>> (count - 1)) & 1) != 0;
                return count >= 32 ? 0 : value >>> count;
            case 2:
                shiftCarry = ((value >>> (Math.min(count, 32) - 1)) & 1) != 0;
                return count >= 32 ? value >> 31 : value >> count;
            default:
                int k = count & 31;
                shiftCarry = ((value >>> ((count - 1) & 31)) & 1) != 0;
                return Integer.rotateRight(value, k);
        }
    }

    private int operand(int op) {
        if ((op & 0x02000000) != 0) {
            int count = ((op >>> 8) & 15) * 2, v = Integer.rotateRight(op & 255, count);
            shiftCarry = count == 0 ? (psr & C) != 0 : v < 0;
            return v;
        }
        boolean by = (op & 16) != 0;
        int v = reg(op & 15);
        if (by && (op & 15) == 15) v = (((at + 12) & addressMask()) | (mode32() ? 0 : legacyPSR()));
        if (by) cycle();
        return shift(v, (op >>> 5) & 3, by ? reg((op >>> 8) & 15) & 255 : (op >>> 7) & 31, by);
    }

    private void flags(int value, boolean carry, boolean overflow, boolean arithmetic) {
        psr =
                (psr & 0x0fffffff)
                        | (value & N)
                        | (value == 0 ? Z : 0)
                        | (carry ? C : 0)
                        | (arithmetic ? (overflow ? V : 0) : (psr & V));
    }

    public void stepOver() {
        step();
    }

    public interface Bus extends ARM2.Bus {
        int cp15Read(int register);

        void cp15Write(int register, int value);

        int fetch32(int address);

        default int fetchWaitCycles() {
            return 0;
        }
    }

    public void step() {
        if (checkBreakpoint(pc)) return;
        Bus bus = bus();
        if (bus != null) bus.setSupervisor(key() != 0);
        try {
            execute();
        } catch (ARM2.Abort abort) {
            boolean fetch = pc == at;
            exception(fetch ? 0x0c : 0x10, fetch ? 7 : 7, at + (fetch ? 4 : 8), false);
            cycle(2);
        }
    }

    private void execute() {
        at = pc;
        branched = false;
        if ((interruptPending & 2) != 0 && (psr & F) == 0) {
            exception(0x1c, 1, at + 4, true);
            cycle(3);
            return;
        }
        if ((interruptPending & 1) != 0 && (psr & I) == 0) {
            exception(0x18, 2, at + 4, false);
            cycle(3);
            return;
        }
        Bus bus = bus();
        int op = bus != null ? boardFetch(bus, pc) : boardreadMemoryDword(pc);
        pc = (pc + 4) & addressMask();
        cycle(1 + (bus != null ? bus.fetchWaitCycles() : 0));
        if (!condition(op >>> 28)) return;
        if ((op & 0x0fb00ff0) == 0x01000090) {
            int rn = (op >>> 16) & 15, rd = (op >>> 12) & 15, rm = op & 15, a = base(rn);
            boolean bytes = (op & 0x400000) != 0;
            int v =
                    bytes
                            ? boardreadByte(a)
                            : Integer.rotateRight(boardreadMemoryDword(a & ~3), (a & 3) * 8);
            if (bytes) boardwriteByte(a, r[rm]);
            else boardwriteMemoryDword(a & ~3, r[rm]);
            r[rd] = v;
            cycle(2);
            return;
        }
        if ((op & 0x0fbf0fff) == 0x010f0000) {
            r[(op >>> 12) & 15] = (op & 0x400000) != 0 ? savedPSR[key()] : psr;
            return;
        }
        if ((op & 0x0db0f000) == 0x0120f000) {
            int v =
                    (op & 0x02000000) != 0
                            ? Integer.rotateRight(op & 255, ((op >>> 8) & 15) * 2)
                            : reg(op & 15);
            int mask = 0;
            for (int j = 0; j < 4; j++) if ((op & (0x10000 << j)) != 0) mask |= 255 << (j * 8);
            if ((op & 0x400000) != 0) savedPSR[key()] = (savedPSR[key()] & ~mask) | (v & mask);
            else {
                if (key() == 0) mask &= 0xf0000000;
                status((psr & ~mask) | (v & mask));
            }
            return;
        }
        if ((op & 0x0f000010) == 0x0e000010
                && ((op >>> 8) & 15) == 15
                && bus != null
                && key() != 0) {
            int cr = (op >>> 16) & 15, rd = (op >>> 12) & 15;
            if ((op & 0x100000) != 0) {
                int v = bus.cp15Read(cr);
                if (rd == 15) psr = (psr & 0x0fffffff) | (v & 0xf0000000);
                else r[rd] = v;
            } else {
                int v = reg(rd);
                bus.cp15Write(cr, v);
                if (cr == 1 && (v & 16) == 0 && mode32()) {
                    status(psr & ~16);
                    pc &= ADDRESS;
                }
            }
            return;
        }
        if ((op & 0x0fc000f0) == 0x00000090) { // MUL / MLA, no long multiply on ARM2
            int rd = (op >>> 16) & 15, rs = (op >>> 8) & 15, rm = op & 15;
            int value = reg(rm) * reg(rs);
            if ((op & 0x00200000) != 0) value += reg((op >>> 12) & 15);
            if (rd == 15) {
                exception(4, 3, at + 4, false);
                return;
            }
            r[rd] = value;
            if ((op & 0x00100000) != 0) psr = (psr & ~(N | Z)) | (value & N) | (value == 0 ? Z : 0);
            cycle(2);
            return;
        }
        switch ((op >>> 25) & 7) {
            case 0:
            case 1:
                data(op);
                break;
            case 2:
            case 3:
                single(op);
                break;
            case 4:
                block(op);
                break;
            case 5:
                if ((op & 0x01000000) != 0)
                    r[14] = ((at + 4) & addressMask()) | (mode32() ? 0 : legacyPSR());
                resultPC(at + 8 + ((op << 8) >> 6), false);
                cycle(2);
                break;
            case 7:
                if ((op & 0x0f000000) == 0x0f000000) {
                    exception(8, 3, at + 4, false);
                    cycle(2);
                } else exception(4, 3, at + 4, false);
                break;
            default:
                exception(4, 3, at + 4, false);
                break;
        }
    }

    private void data(int op) {
        // ARMv3+ halfword/SWP encodings must not silently become data operations.
        if ((op & 0x02000090) == 0x90) {
            exception(4, 3, at + 4, false);
            return;
        }
        int a = base((op >>> 16) & 15),
                b = operand(op),
                code = (op >>> 21) & 15,
                rd = (op >>> 12) & 15,
                value = 0;
        boolean carry = shiftCarry, overflow = false, arithmetic = false;
        long wide;
        switch (code) {
            case 0:
            case 8:
                value = a & b;
                break;
            case 1:
            case 9:
                value = a ^ b;
                break;
            case 2:
            case 10:
            case 6:
                {
                    long sub = (b & 0xffffffffL) + (code == 6 && (psr & C) == 0 ? 1 : 0);
                    value = (int) ((a & 0xffffffffL) - sub);
                    carry = (a & 0xffffffffL) >= sub;
                    overflow = ((a ^ b) & (a ^ value)) < 0;
                    arithmetic = true;
                    break;
                }
            case 3:
            case 7:
                {
                    long sub = (a & 0xffffffffL) + (code == 7 && (psr & C) == 0 ? 1 : 0);
                    value = (int) ((b & 0xffffffffL) - sub);
                    carry = (b & 0xffffffffL) >= sub;
                    overflow = ((b ^ a) & (b ^ value)) < 0;
                    arithmetic = true;
                    break;
                }
            case 4:
            case 11:
            case 5:
                wide =
                        (a & 0xffffffffL)
                                + (b & 0xffffffffL)
                                + (code == 5 && (psr & C) != 0 ? 1 : 0);
                value = (int) wide;
                carry = (wide >>> 32) != 0;
                overflow = (~(a ^ b) & (a ^ value)) < 0;
                arithmetic = true;
                break;
            case 12:
                value = a | b;
                break;
            case 13:
                value = b;
                break;
            case 14:
                value = a & ~b;
                break;
            case 15:
                value = ~b;
                break;
        }
        boolean test = code >= 8 && code <= 11, set = (op & 0x00100000) != 0;
        if (test && !set) {
            exception(4, 3, at + 4, false);
            return;
        }
        if (test && rd == 15) {
            if (mode32()) {
                if (key() != 0) status(savedPSR[key()]);
            } else status26(key() == 0 ? (legacyPSR() & 0x0fffffff) | (value & 0xf0000000) : value);
            return;
        }
        if (!test && rd == 15) {
            resultPC(value, set);
            cycle(2);
            return;
        }
        if (set || test) flags(value, carry, overflow, arithmetic);
        if (!test) r[rd] = value;
    }

    private void single(int op) {
        if ((op & 0x02000010) == 0x02000010) {
            exception(4, 3, at + 4, false);
            return;
        }
        int rn = (op >>> 16) & 15,
                rd = (op >>> 12) & 15,
                address = base(rn),
                offset =
                        (op & 0x02000000) == 0
                                ? op & 4095
                                : shift(reg(op & 15), (op >>> 5) & 3, (op >>> 7) & 31, false);
        int adjusted = (op & 0x00800000) != 0 ? address + offset : address - offset;
        boolean pre = (op & 0x01000000) != 0,
                load = (op & 0x00100000) != 0,
                bytes = (op & 0x00400000) != 0;
        if (pre) address = adjusted;
        Bus bus = bus();
        if (bus != null && (bus.cp15Read(1) & 32) == 0 && (address & 0xfc000000) != 0) {
            exception(0x10, 7, at + 8, false);
            return;
        }
        boolean userTransfer = !pre && (op & 0x00200000) != 0 && bus != null;
        if (userTransfer) bus.setSupervisor(false);
        try {
            if (load) {
                int value =
                        bytes
                                ? boardreadByte(address) & 255
                                : Integer.rotateRight(
                                        boardreadMemoryDword(address & ~3), (address & 3) * 8);
                if (rd == 15) resultPC(value, false);
                else r[rd] = value;
                cycle();
            } else {
                int value =
                        rd == 15
                                ? (((at + 12) & addressMask()) | (mode32() ? 0 : legacyPSR()))
                                : r[rd];
                if (bytes) boardwriteByte(address, value);
                else boardwriteMemoryDword(address & ~3, value);
            }
        } finally {
            if (userTransfer) bus.setSupervisor(key() != 0);
        }
        if ((!pre || (op & 0x00200000) != 0) && rn != 15 && (!load || rd != rn)) r[rn] = adjusted;
        cycle();
    }

    private int userReg(int n) {
        if (n < 8) return r[n];
        if ((psr & 15) == 1) return user[n - 8];
        if (n >= 13 && key() != 0) return bank[0][n - 13];
        return r[n];
    }

    private void userWrite(int n, int value) {
        if (n < 8) r[n] = value;
        else if ((psr & 15) == 1) user[n - 8] = value;
        else if (n >= 13 && key() != 0) bank[0][n - 13] = value;
        else r[n] = value;
    }

    private void block(int op) {
        int list = op & 65535, rn = (op >>> 16) & 15, count = Integer.bitCount(list);
        if (count == 0) {
            exception(4, 3, at + 4, false);
            return;
        }
        boolean up = (op & 0x00800000) != 0,
                pre = (op & 0x01000000) != 0,
                load = (op & 0x00100000) != 0,
                s = (op & 0x00400000) != 0;
        int start = base(rn),
                end = start + (up ? count * 4 : -count * 4),
                address = up ? start + (pre ? 4 : 0) : end + (pre ? 0 : 4);
        boolean userBank = s && (!load || (list & 0x8000) == 0);
        int loadedPC = 0;
        boolean hasPC = false;
        Bus bus = bus();
        boolean lateAbort = bus != null && (bus.cp15Read(1) & 32) == 0;
        for (int n = 0; n < 16; n++)
            if ((list & (1 << n)) != 0) {
                if (lateAbort && (address & 0xfc000000) != 0) {
                    exception(0x10, 7, at + 8, false);
                    return;
                }
                if (load) {
                    int v = boardreadMemoryDword(address & ~3);
                    if (n == 15) {
                        loadedPC = v;
                        hasPC = true;
                    } else if (userBank) userWrite(n, v);
                    else r[n] = v;
                } else
                    boardwriteMemoryDword(
                            address & ~3,
                            n == 15
                                    ? (((at + 12) & addressMask()) | (mode32() ? 0 : legacyPSR()))
                                    : userBank
                                            ? userReg(n)
                                            : n == rn
                                                            && (op & 0x00200000) != 0
                                                            && n
                                                                    != Integer
                                                                            .numberOfTrailingZeros(
                                                                                    list)
                                                    ? end
                                                    : r[n]);
                address += 4;
                cycle();
            }
        if ((op & 0x00200000) != 0
                && rn != 15
                && (!load
                        || (list & (1 << rn)) == 0
                        || (userBank && ((psr & 15) == 1 ? rn >= 8 : key() != 0 && rn >= 13))))
            r[rn] = end;
        if (hasPC) resultPC(loadedPC, s);
        if (load) cycle();
    }
}
