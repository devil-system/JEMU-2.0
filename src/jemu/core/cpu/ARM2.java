/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      ARMv2 integer core, with the original combined 26-bit PC/PSR.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import java.util.Arrays;

/** ARMv2 integer core, with the original combined 26-bit PC/PSR. */
public final class ARM2 extends Processor {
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

    public static final int ADDRESS = 0x03fffffc,
            N = 0x80000000,
            Z = 0x40000000,
            C = 0x20000000,
            V = 0x10000000,
            I = 0x08000000,
            F = 0x04000000;
    private final int[] r = new int[16], user = new int[7], fiq = new int[7];
    private final int[][] bank = new int[4][2];
    private int pc, psr, at;
    private boolean shiftCarry, branched;

    public ARM2() {
        super("ARM2", 8000000);
        reset();
    }

    public void reset() {
        super.reset();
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
        return n == 15 ? pc | psr : r[n];
    }

    public void setRegister(int n, int value) {
        if (n == 15) {
            pc = value & ADDRESS;
            status(value);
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
                "ARM2 PC=%08X PSR=%08X R0=%08X R1=%08X R13=%08X R14=%08X",
                pc, psr, r[0], r[1], r[13], r[14]);
    }

    private void status(int value) {
        int old = psr & 3, mode = value & 3;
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
        psr = value & 0xfc000003;
    }

    private int reg(int n) {
        return n == 15 ? ((at + 8) & ADDRESS) | psr : r[n];
    }

    private int base(int n) {
        return n == 15 ? (at + 8) & ADDRESS : r[n];
    }

    private void resultPC(int value, boolean restore) {
        if (restore) status((psr & 3) == 0 ? (psr & 0x0fffffff) | (value & 0xf0000000) : value);
        pc = value & ADDRESS;
        branched = true;
    }

    private void exception(int vector, int mode, int link, boolean fast) {
        int saved = psr;
        status((psr & 0xfc000000) | I | (fast ? F : 0) | mode);
        r[14] = (link & ADDRESS) | saved;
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
        if (by && (op & 15) == 15) v = (((at + 12) & ADDRESS) | psr);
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

    public interface Bus {
        void setSupervisor(boolean supervisor);
    }

    public static final class Abort extends RuntimeException {
        public Abort() {
            super(null, null, false, false);
        }
    }

    public void step() {
        if (checkBreakpoint(pc)) return;
        if (memory instanceof Bus) ((Bus) memory).setSupervisor((psr & 3) != 0);
        try {
            execute();
        } catch (Abort abort) {
            exception(pc == at ? 0x0c : 0x10, 3, at + 8, false);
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
        int op = boardreadMemoryDword(pc);
        pc = (pc + 4) & ADDRESS;
        cycle();
        if (!condition(op >>> 28)) return;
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
                if ((op & 0x01000000) != 0) r[14] = ((at + 4) & ADDRESS) | psr;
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
            status((psr & 3) == 0 ? (psr & 0x0fffffff) | (value & 0xf0000000) : value);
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
        if ((address & 0xfc000000) != 0) {
            exception(0x14, 3, at + 8, false);
            return;
        }
        boolean userTransfer = !pre && (op & 0x00200000) != 0 && memory instanceof Bus;
        if (userTransfer) ((Bus) memory).setSupervisor(false);
        try {
            if (load) {
                int value =
                        bytes
                                ? boardreadByte(address) & 255
                                : Integer.rotateRight(
                                        boardreadMemoryDword(address & ADDRESS), (address & 3) * 8);
                if (rd == 15) resultPC(value, false);
                else r[rd] = value;
                cycle();
            } else {
                int value = rd == 15 ? (((at + 12) & ADDRESS) | psr) : r[rd];
                if (bytes) boardwriteByte(address, value);
                else boardwriteMemoryDword(address & 0x03ffffff, value);
            }
        } finally {
            if (userTransfer) ((Bus) memory).setSupervisor((psr & 3) != 0);
        }
        if ((!pre || (op & 0x00200000) != 0) && rn != 15 && (!load || rd != rn)) r[rn] = adjusted;
        cycle();
    }

    private int userReg(int n) {
        if (n < 8) return r[n];
        if ((psr & 3) == 1) return user[n - 8];
        if (n >= 13 && (psr & 3) != 0) return bank[0][n - 13];
        return r[n];
    }

    private void userWrite(int n, int value) {
        if (n < 8) r[n] = value;
        else if ((psr & 3) == 1) user[n - 8] = value;
        else if (n >= 13 && (psr & 3) != 0) bank[0][n - 13] = value;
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
        for (int n = 0; n < 16; n++)
            if ((list & (1 << n)) != 0) {
                if ((address & 0xfc000000) != 0) {
                    exception(0x14, 3, at + 8, false);
                    return;
                }
                if (load) {
                    int v = boardreadMemoryDword(address & ADDRESS);
                    if (n == 15) {
                        loadedPC = v;
                        hasPC = true;
                    } else if (userBank) userWrite(n, v);
                    else r[n] = v;
                } else
                    boardwriteMemoryDword(
                            address & 0x03ffffff,
                            n == 15 ? (((at + 12) & ADDRESS) | psr) : userBank ? userReg(n) : r[n]);
                address += 4;
                cycle();
            }
        if ((op & 0x00200000) != 0
                && rn != 15
                && (!load
                        || (list & (1 << rn)) == 0
                        || (userBank && ((psr & 3) == 1 ? rn >= 8 : (psr & 3) != 0 && rn >= 13))))
            r[rn] = end;
        if (hasPC) resultPC(loadedPC, s);
        if (load) cycle();
    }
}
