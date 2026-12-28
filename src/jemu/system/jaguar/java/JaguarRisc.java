/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Shared TOM/JERRY RISC execution with separate register banks and local RAM.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

/* SPDX-License-Identifier: GPL-3.0-or-later
 * Java port of the Jaguar GPU/DSP ISA. Reference: Virtual Jaguar, originally
 * David Raingeard, Niels Wagenaar, Caz and James Hammons / Underground Software.
 * This class executes JVM bytecode only; no native libraries or child processes.
 */
package jemu.system.jaguar.java;

import java.io.*;
import java.util.Arrays;

/** Shared TOM/JERRY RISC execution with separate register banks and local RAM. */
public final class JaguarRisc {
    public interface Bus {
        int read(int address, int size);

        void write(int address, int value, int size);

        void cpuInterrupt(boolean dsp);
        /** Direct ordinary DRAM, if the board has no per-access side effects. */
        default byte[] directRam() {
            return null;
        }
    }

    public final boolean dsp;
    public final int base, registers;
    public final byte[] ram;
    public final int[][] bank = new int[2][32];
    private final Bus bus;
    private final byte[] directRam;
    private int[] r, alternate;
    public int pc, control, matrixControl, matrixPointer, dataOrganization;
    public int highData, remainder, divControl, modulo;
    private int flags, z, n, c, retireDelay;
    private boolean irqCheck, executing, delaySlot;
    private int branchTarget;
    private boolean branchInterrupted;
    public long accumulator, instructions;
    private final int[][] registerTrace = new int[32][4];
    private int traceCount;

    public JaguarRisc(Bus bus, boolean dsp) {
        this.bus = bus;
        this.directRam = bus.directRam();
        this.dsp = dsp;
        base = dsp ? 0xf1b000 : 0xf03000;
        registers = dsp ? 0xf1a100 : 0xf02100;
        ram = new byte[dsp ? 8192 : 4096];
        reset();
    }

    public void reset() {
        Arrays.fill(ram, (byte) 0);
        Arrays.fill(bank[0], 0);
        Arrays.fill(bank[1], 0);
        pc = base;
        control = dsp ? 0x2000 : 0x2800;
        flags = z = n = c = retireDelay = 0;
        matrixControl = matrixPointer = highData = remainder = divControl = 0;
        dataOrganization = modulo = -1;
        accumulator = instructions = 0;
        executing = delaySlot = branchInterrupted = irqCheck = false;
        traceCount = 0;
        selectBank();
    }

    private void selectBank() {
        int b = (flags & 8) != 0 ? 0 : (flags >>> 14) & 1;
        r = bank[b];
        alternate = bank[b ^ 1];
    }

    public int flags() {
        return (flags & ~7) | z | (c << 1) | (n << 2);
    }

    public int reg(int i) {
        return r[i & 31];
    }

    public void reg(int i, int v) {
        r[i & 31] = v;
    }

    public boolean running() {
        return (control & 1) != 0 && (control & 8) == 0;
    }

    public int readRegister(int offset) {
        switch (offset & 0x3c) {
            case 0:
                return flags() & ~(dsp ? 0x23e00 : 0x3e00);
            case 4:
                return matrixControl;
            case 8:
                return matrixPointer;
            case 12:
                return dataOrganization;
            case 16:
                return pc;
            case 20:
                return control;
            case 24:
                return dsp ? modulo : highData;
            case 28:
                return remainder;
            case 32:
                return dsp ? (int) (accumulator >> 32) : 0;
            default:
                return -1;
        }
    }

    public void writeRegister(int offset, int value) {
        int[] trace = registerTrace[traceCount++ & 31];
        trace[0] = offset;
        trace[1] = value;
        trace[2] = executing ? pc - 2 : -1;
        trace[3] = flags();
        switch (offset & 0x3c) {
            case 0:
                {
                    boolean unmask = (flags & 8) != 0 && (value & 8) == 0;
                    flags = (value & ~8) | ((value & 8) != 0 ? (flags & 8) : 0);
                    z = flags & 1;
                    c = (flags >>> 1) & 1;
                    n = (flags >>> 2) & 1;
                    control &= ~((value & 0x3e00) >>> 3);
                    if (dsp) control &= ~((value & 0x20000) >>> 1);
                    if (executing) {
                        retireDelay = 2;
                        irqCheck |= unmask;
                    } else {
                        retireDelay = 0;
                        selectBank();
                        if (unmask || irqCheck) {
                            irqCheck = false;
                            interrupts();
                        }
                    }
                    break;
                }
            case 4:
                matrixControl = value;
                break;
            case 8:
                matrixPointer = base | (value & 0xffc);
                break;
            case 12:
                dataOrganization = value;
                break;
            case 16:
                pc = value;
                break;
            case 20:
                {
                    int latched = control & (dsp ? 0x1f7c0 : 0xf7c0);
                    control = (value & ~(dsp ? 0x1f7c6 : 0xf7c6)) | latched;
                    if ((value & 2) != 0) bus.cpuInterrupt(dsp);
                    if ((value & 4) != 0) irq(0);
                    break;
                }
            case 24:
                if (dsp) modulo = value;
                else highData = value;
                break;
            case 28:
                divControl = value;
                break;
            default:
                break;
        }
    }

    public String diagnostics() {
        StringBuilder text =
                new StringBuilder(
                        String.format(
                                "%s PC=%08x FLAGS=%08x CTRL=%08x instructions=%d%n",
                                dsp ? "DSP" : "GPU", pc, flags(), control, instructions));
        for (int i = 0; i < 32; i++)
            text.append(String.format("r%d=%08x%s", i, reg(i), i % 4 == 3 ? "\n" : " "));
        for (int i = Math.max(0, traceCount - 32); i < traceCount; i++) {
            int[] t = registerTrace[i & 31];
            text.append(
                    String.format(
                            "MMIO +%02x=%08x writer=%08x flags=%08x%n", t[0], t[1], t[2], t[3]));
        }
        return text.toString();
    }

    public int read(int address, int size) {
        address &= 0xffffff;
        if (directRam != null && address <= directRam.length - size)
            return memoryRead(directRam, address, size);
        if (address >= base && address < base + ram.length) {
            int p = address - base, v = 0;
            if (p <= ram.length - size) return memoryRead(ram, p, size);
            for (int i = 0; i < size; i++)
                v = (v << 8) | (p + i < ram.length ? ram[p + i] & 255 : bus.read(address + i, 1));
            return v;
        }
        if (address >= registers && address < registers + (dsp ? 0x24 : 0x20)) {
            int shift = (4 - size - (address & 3)) * 8;
            return readRegister(address - registers) >>> shift
                    & (size == 4 ? -1 : size == 2 ? 65535 : 255);
        }
        return bus.read(address, size);
    }

    public void write(int address, int value, int size) {
        address &= 0xffffff;
        if (directRam != null && address <= directRam.length - size) {
            memoryWrite(directRam, address, value, size);
            return;
        }
        if (address >= base && address < base + ram.length) {
            int p = address - base;
            if (p <= ram.length - size) {
                memoryWrite(ram, p, value, size);
                return;
            }
            for (int i = 0; i < size; i++) {
                int v = value >>> ((size - i - 1) * 8);
                if (p + i < ram.length) ram[p + i] = (byte) v;
                else bus.write(address + i, v, 1);
            }
            return;
        }
        if (address >= registers && address < registers + (dsp ? 0x24 : 0x20)) {
            int off = address - registers, shift = (4 - size - (off & 3)) * 8;
            int mask = size == 4 ? -1 : ((size == 2 ? 65535 : 255) << shift);
            int old = (off & ~3) == 28 ? divControl : readRegister(off);
            writeRegister(off, (old & ~mask) | ((value << shift) & mask));
            return;
        }
        bus.write(address, value, size);
    }

    private static int memoryRead(byte[] ram, int a, int size) {
        if (size == 4)
            return (ram[a] << 24)
                    | ((ram[a + 1] & 255) << 16)
                    | ((ram[a + 2] & 255) << 8)
                    | (ram[a + 3] & 255);
        if (size == 2) return ((ram[a] & 255) << 8) | (ram[a + 1] & 255);
        return ram[a] & 255;
    }

    private static void memoryWrite(byte[] ram, int a, int value, int size) {
        if (size == 4) {
            ram[a] = (byte) (value >>> 24);
            ram[a + 1] = (byte) (value >>> 16);
            ram[a + 2] = (byte) (value >>> 8);
            ram[a + 3] = (byte) value;
        } else if (size == 2) {
            ram[a] = (byte) (value >>> 8);
            ram[a + 1] = (byte) value;
        } else ram[a] = (byte) value;
    }

    public void irq(int line) {
        if (!running() || line < 0 || line > (dsp ? 5 : 4)) return;
        control |= 1 << (line == 5 ? 16 : line + 6);
        interrupts();
    }

    private void interrupts() {
        if (!running() || (flags & 8) != 0 || (retireDelay != 0 && irqCheck)) return;
        int bits = ((control >>> 6) & 31) & ((flags >>> 4) & 31);
        if (dsp && (control & 0x10000) != 0 && (flags & 0x10000) != 0) bits |= 32;
        if (bits == 0) return;
        int line = 31 - Integer.numberOfLeadingZeros(bits);
        flags |= 8;
        retireDelay = 0;
        irqCheck = false;
        selectBank();
        r[31] -= 4;
        write(r[31] & ~3, (delaySlot ? branchTarget : pc) - 2, 4);
        pc = r[30] = base + line * 16;
        if (delaySlot) branchInterrupted = true;
    }

    private void retire() {
        retireDelay = 0;
        selectBank();
        if (irqCheck) {
            irqCheck = false;
            interrupts();
        }
    }
    /** Returns consumed ISA cycles, including a taken branch's delay instruction. */
    public int run(int budget) {
        if (budget <= 0 || !running()) return 0;
        interrupts();
        executing = true;
        int consumed = 0;
        try {
            while (consumed < budget && running()) {
                // A self-JR with NOP has no bus access or changing state.
                // External IRQs occur between run calls, never inside this loop.
                int off = pc - base;
                if (retireDelay == 0
                        && !irqCheck
                        && off >= 0
                        && off <= ram.length - 4
                        && (ram[off] & 255) == 0xd7
                        && (ram[off + 1] & 255) == 0xe0
                        && (ram[off + 2] & 255) == 0xe4
                        && (ram[off + 3] & 255) == 0) {
                    int cycles = ((budget - consumed + 1) / 2) * 2;
                    instructions += cycles;
                    consumed += cycles;
                    break;
                }
                int wait =
                        off >= 0
                                        && off <= ram.length - 14
                                        && (ram[off] & 0xfc) == 0x98
                                        && ((ram[off + 6] & 0xfc) == 0xa4
                                                || (ram[off + 6] & 0xfc) == 0x8c)
                                ? fastWait(budget - consumed, off)
                                : 0;
                if (wait != 0) {
                    consumed += wait;
                    continue;
                }
                int shortWait =
                        off >= 0
                                        && off <= ram.length - 8
                                        && ((ram[off] & 0xfc) == 0xa4 || (ram[off] & 0xfc) == 0x78)
                                ? fastShortWait(budget - consumed, off)
                                : 0;
                if (shortWait != 0) {
                    consumed += shortWait;
                    continue;
                }
                consumed += step();
            }
        } finally {
            executing = false;
        }
        return consumed;
    }
    // Development tests can compare the optimized and scalar execution exactly.
    boolean optimizeWaitLoops = true;

    private int fastWait(int remaining, int off) {
        if (!optimizeWaitLoops
                || remaining < 5
                || retireDelay != 0
                || irqCheck
                || off < 0
                || off > ram.length - 14) return 0;
        int move = memoryRead(ram, off, 2);
        if ((move >>> 10) != 38) return 0;
        int prefix = 0, period = 5, slotReg = -1, valueReg = -1, slotAddress = 0, constant = 0;
        if (off <= ram.length - 24) {
            int q = memoryRead(ram, off + 6, 2), store = memoryRead(ram, off + 8, 2);
            slotReg = move & 31;
            valueReg = q & 31;
            if ((q >>> 10) == 35
                    && slotReg != valueReg
                    && store == ((47 << 10) | (slotReg << 5) | valueReg)
                    && (memoryRead(ram, off + 10, 2) >>> 10) == 38) {
                slotAddress = memoryRead(ram, off + 2, 2) | (memoryRead(ram, off + 4, 2) << 16);
                constant = (q >>> 5) & 31;
                int slot = (slotAddress & ~3) - base;
                // Only omit an idempotent local store outside the loop's code.
                if (slot < 0
                        || slot > ram.length - 4
                        || memoryRead(ram, slot, 4) != constant
                        || (slot < off + 24 && slot + 4 > off)) return 0;
                prefix = 10;
                period = 8;
                move = memoryRead(ram, off + 10, 2);
            }
        }
        int poll = off + prefix;
        int load = memoryRead(ram, poll + 6, 2),
                test = memoryRead(ram, poll + 8, 2),
                jump = memoryRead(ram, poll + 10, 2);
        int addrReg = move & 31, dest = load & 31;
        // MOVEI address; LOAD (address),value; OR value,value;
        // JR EQ,back; NOP. No observable memory writes or changing counters.
        if (load != ((41 << 10) | (addrReg << 5) | dest)) return 0;
        if (addrReg == dest
                || test != ((10 << 10) | (dest << 5) | dest)
                || jump != (prefix == 0 ? 0xd742 : 0xd6a2)
                || memoryRead(ram, poll + 12, 2) != 0xe400) return 0;
        int address = memoryRead(ram, poll + 2, 2) | (memoryRead(ram, poll + 4, 2) << 16);
        int aligned = address & ~3, value;
        if (aligned >= base && aligned <= base + ram.length - 4)
            value = memoryRead(ram, aligned - base, 4);
        else if (directRam != null && aligned >= 0 && aligned <= directRam.length - 4)
            value = memoryRead(directRam, aligned, 4);
        else return 0; // MMIO reads may have side effects.
        if (value != 0) return 0;
        int cycles = remaining / period * period;
        if (cycles == 0) return 0;
        if (prefix != 0) {
            r[slotReg] = slotAddress;
            r[valueReg] = constant;
        }
        r[addrReg] = address;
        r[dest] = value;
        zn(value);
        instructions += cycles;
        return cycles; // PC remains at loop entry, every device event is still serviced.
    }

    private int fastShortWait(int remaining, int off) {
        if (!optimizeWaitLoops || remaining < 4 || retireDelay != 0 || irqCheck) return 0;
        int first = memoryRead(ram, off, 2), second = memoryRead(ram, off + 2, 2);
        if (memoryRead(ram, off + 4, 2) != 0xd7a2) return 0;
        int delay = memoryRead(ram, off + 6, 2), m = (first >>> 5) & 31, d = first & 31;
        if ((first >>> 10) == 41 && m != d && second == ((31 << 10) | d) && delay == 0xe400) {
            int address = r[m] & ~3, value;
            if (address >= base && address <= base + ram.length - 4)
                value = memoryRead(ram, address - base, 4);
            else if (directRam != null && address >= 0 && address <= directRam.length - 4)
                value = memoryRead(directRam, address, 4);
            else return 0;
            if (value != 0) return 0;
            int cycles = remaining / 4 * 4;
            r[d] = 0;
            sub(0, 0);
            instructions += cycles;
            return cycles;
        }
        if ((first >>> 10) == 30
                && (second >>> 10) == 37
                && (second & 31) == d
                && (delay >>> 10) == 3) {
            int counter = delay & 31, value = alternate[(second >>> 5) & 31];
            if (counter == m || counter == d || r[d] != r[m] || value != r[m]) return 0;
            int cycles = remaining / 4 * 4;
            r[d] = value;
            r[counter] += (cycles / 4) * quick((delay >>> 5) & 31);
            sub(value, value);
            instructions += cycles;
            return cycles;
        }
        return 0;
    }

    private void zn(int v) {
        z = v == 0 ? 1 : 0;
        n = v >>> 31;
    }

    private int add(int a, int b) {
        int v = a + b;
        zn(v);
        c = (u(a) + u(b)) > 0xffffffffL ? 1 : 0;
        return v;
    }

    private int sub(int a, int b) {
        int v = a - b;
        zn(v);
        c = u(b) > u(a) ? 1 : 0;
        return v;
    }

    private static long u(int v) {
        return v & 0xffffffffL;
    }

    private static int quick(int v) {
        return v == 0 ? 32 : v;
    }

    private boolean condition(int cc) {
        int f = (cc & 16) != 0 ? n : c;
        return !(((cc & 1) != 0 && z != 0)
                || ((cc & 2) != 0 && z == 0)
                || ((cc & 4) != 0 && f != 0)
                || ((cc & 8) != 0 && f == 0));
    }

    private int localLoad(int address, int size) {
        if (address >= base && address < base + ram.length) return read(address & ~3, 4);
        return read(dsp ? address & -size : address, size);
    }

    private void localStore(int address, int value, int size) {
        if (address >= base && address < base + ram.length) {
            write(address & ~3, value & (size == 1 ? 255 : size == 2 ? 65535 : -1), 4);
            return;
        }
        write(dsp ? address & -size : address, value, size);
    }

    private int divide(int dividend, int divisor) {
        long work = (divControl & 1) != 0 ? dividend >>> 16 : 0;
        int q = (divControl & 1) != 0 ? dividend << 16 : dividend, neg = 0;
        long minus = 0x200000000L - u(divisor);
        for (int i = 0; i < 32; i++) {
            work = ((work << 1) | (q >>> 31)) & 0x1ffffffffL;
            q <<= 1;
            work = (work + (neg != 0 ? u(divisor) : minus)) & 0x1ffffffffL;
            neg = (int) (work >>> 32) & 1;
            q |= neg ^ 1;
        }
        remainder = (int) work;
        return q;
    }

    private int step() {
        int at = pc, off = pc - base;
        int ins =
                off >= 0 && off < ram.length - 1
                        ? ((ram[off] & 255) << 8) | (ram[off + 1] & 255)
                        : read(pc, 2);
        pc += 2;
        instructions++;
        int op = ins >>> 10,
                m = (ins >>> 5) & 31,
                d = ins & 31,
                a = r[m],
                b = r[d],
                q = quick(m),
                v = b,
                cost = 1;
        boolean store = false;
        switch (op) {
            case 0:
                v = add(b, a);
                store = true;
                break;
            case 1:
                {
                    long sum = u(b) + u(a) + c;
                    v = (int) sum;
                    c = (int) (sum >>> 32) & 1;
                    zn(v);
                    store = true;
                    break;
                }
            case 2:
                v = add(b, q);
                store = true;
                break;
            case 3:
                v = b + q;
                store = true;
                break;
            case 4:
                v = sub(b, a);
                store = true;
                break;
            case 5:
                {
                    long sum = u(b) + u(~a) + (c ^ 1);
                    v = (int) sum;
                    c = ((int) (sum >>> 32) & 1) ^ 1;
                    zn(v);
                    store = true;
                    break;
                }
            case 6:
                v = sub(b, q);
                store = true;
                break;
            case 7:
                v = b - q;
                store = true;
                break;
            case 8:
                v = sub(0, b);
                store = true;
                break;
            case 9:
                v = b & a;
                zn(v);
                store = true;
                break;
            case 10:
                v = b | a;
                zn(v);
                store = true;
                break;
            case 11:
                v = b ^ a;
                zn(v);
                store = true;
                break;
            case 12:
                v = ~b;
                zn(v);
                store = true;
                break;
            case 13:
                z = (~b >>> m) & 1;
                break;
            case 14:
                v = b | (1 << m);
                zn(v);
                store = true;
                break;
            case 15:
                v = b & ~(1 << m);
                zn(v);
                store = true;
                break;
            case 16:
                v = (a & 65535) * (b & 65535);
                zn(v);
                store = true;
                break;
            case 17:
                v = (short) a * (short) b;
                zn(v);
                store = true;
                break;
            case 18:
                v = (short) a * (short) b;
                accumulator = v;
                zn(v);
                break;
            case 19:
                v = (int) accumulator;
                store = true;
                break;
            case 20:
                accumulator += (short) a * (short) b;
                if (dsp) accumulator = (accumulator << 24) >> 24;
                break;
            case 21:
                v = divide(b, a);
                store = true;
                break;
            case 22:
                c = b >>> 31;
                v = b < 0 ? -b : b;
                zn(v);
                store = true;
                break;
            case 23:
            case 26:
                if (a < 0) {
                    c = b >>> 31;
                    v = a <= -32 ? 0 : b << -a;
                } else {
                    c = b & 1;
                    v = a >= 32 ? (op == 26 ? b >> 31 : 0) : (op == 26 ? b >> a : b >>> a);
                }
                zn(v);
                store = true;
                break;
            case 24:
                c = b >>> 31;
                v = m == 0 ? 0 : b << (32 - m);
                zn(v);
                store = true;
                break;
            case 25:
                c = b & 1;
                v = q == 32 ? 0 : b >>> q;
                zn(v);
                store = true;
                break;
            case 27:
                c = b & 1;
                v = q == 32 ? b >> 31 : b >> q;
                zn(v);
                store = true;
                break;
            case 28:
            case 29:
                c = b >>> 31;
                v = Integer.rotateRight(b, op == 28 ? a : q);
                zn(v);
                store = true;
                break;
            case 30:
                sub(b, a);
                break;
            case 31:
                sub(b, (m << 27) >> 27);
                break;
            case 32:
                if (dsp) {
                    v = sub(b, q);
                    v = (v & ~modulo) | (b & modulo);
                    zn(v);
                } else {
                    v = b < 0 ? 0 : Math.min(b, 255);
                    zn(v);
                }
                store = true;
                break;
            case 33:
                v = dsp ? Math.max(-32768, Math.min(b, 32767)) : (b < 0 ? 0 : Math.min(b, 65535));
                zn(v);
                store = true;
                break;
            case 34:
                v = a;
                store = true;
                break;
            case 35:
                v = m;
                store = true;
                break;
            case 36:
                alternate[d] = a;
                break;
            case 37:
                v = alternate[m];
                store = true;
                break;
            case 38:
                if (off >= 0 && off <= ram.length - 6)
                    v = Integer.rotateLeft(memoryRead(ram, off + 2, 4), 16);
                else v = read(pc, 2) | (read(pc + 2, 2) << 16);
                pc += 4;
                store = true;
                break;
            case 39:
                v = localLoad(a, 1);
                store = true;
                break;
            case 40:
                v = localLoad(a, 2);
                store = true;
                break;
            case 41:
                v = localLoad(a & ~3, 4);
                store = true;
                break;
            case 42:
                if (dsp) {
                    long top = accumulator >> 32;
                    v = top < -1 ? 0x80000000 : top > 0 ? 0x7fffffff : b;
                    zn(v);
                } else {
                    int address = a >= base && a < base + ram.length ? a & ~7 : a;
                    highData = read(address, 4);
                    v = read(address + 4, 4);
                }
                store = true;
                break;
            case 43:
            case 44:
                v = localLoad(r[op == 43 ? 14 : 15] + (q << 2), 4);
                store = true;
                break;
            case 45:
                localStore(a, b, 1);
                break;
            case 46:
                localStore(a, b, 2);
                break;
            case 47:
                localStore(a, b, 4);
                break;
            case 48:
                if (dsp) {
                    v = Integer.reverse(b);
                    zn(v);
                    store = true;
                } else {
                    write(a & ~7, highData, 4);
                    write((a & ~7) + 4, b, 4);
                }
                break;
            case 49:
            case 50:
                localStore(r[op == 49 ? 14 : 15] + (q << 2), b, 4);
                break;
            case 51:
                v = at;
                store = true;
                break;
            case 52:
            case 53:
                if (condition(d)) {
                    if (delaySlot)
                        throw new IllegalStateException("Jaguar RISC branch in branch delay slot");
                    int target = op == 52 ? a : pc + (((m << 27) >> 27) * 2);
                    if (retireDelay != 0) {
                        retireDelay = 0;
                        selectBank();
                    }
                    delaySlot = true;
                    branchTarget = target;
                    branchInterrupted = false;
                    // NOP delay slots do not touch the bus or registers. Avoid a
                    // recursive interpreter call, preserving retirement and cycles.
                    int next = pc - base;
                    if (retireDelay == 0
                            && !irqCheck
                            && next >= 0
                            && next < ram.length - 1
                            && ram[next] == (byte) 0xe4
                            && ram[next + 1] == 0) {
                        pc += 2;
                        instructions++;
                        cost++;
                    } else cost += step();
                    delaySlot = false;
                    if (!branchInterrupted) pc = target;
                    if (retireDelay != 0 || irqCheck) retire();
                }
                break;
            case 54:
                {
                    int count = matrixControl & 15, addr = base | (matrixPointer & 0xffc);
                    long sum = 0;
                    boolean column = (matrixControl & 16) != 0;
                    int stride = column ? count * 4 : 4;
                    for (int i = 0; i < count; i++) {
                        int packed = bank[1][(m + (i >>> 1)) & 31];
                        int vec = (short) (packed >>> ((i & 1) * 16));
                        sum += (long) vec * (short) read(addr + 2, 2);
                        addr = base | ((addr + stride) & 0xffc);
                    }
                    matrixPointer = addr;
                    v = (int) sum;
                    zn(v);
                    store = true;
                    break;
                }
            case 55:
                v = ((a >> 8) & 0xff800000) | (a & 0x7fffff);
                zn(v);
                store = true;
                break;
            case 56:
                v = a == 0 ? -32 : 8 - Integer.numberOfLeadingZeros(a);
                zn(v);
                store = true;
                break;
            case 57:
                break;
            case 58:
            case 59:
                v = localLoad(r[op == 58 ? 14 : 15] + a, 4);
                store = true;
                break;
            case 60:
            case 61:
                localStore(r[op == 60 ? 14 : 15] + a, b, 4);
                break;
            case 62:
                if (!dsp) {
                    v = b < 0 ? 0 : Math.min(b, 0xffffff);
                    zn(v);
                    store = true;
                }
                break;
            case 63:
                if (dsp) {
                    v = add(b, q);
                    v = (v & ~modulo) | (b & modulo);
                    zn(v);
                } else
                    v =
                            m == 0
                                    ? ((b >>> 10) & 0xf000) | ((b >>> 5) & 0xf00) | (b & 255)
                                    : ((b & 0xf000) << 10) | ((b & 0xf00) << 5) | (b & 255);
                store = true;
                break;
            default:
                throw new AssertionError(op);
        }
        if (store) r[d] = v;
        if (retireDelay > 0 && --retireDelay == 0) retire();
        return cost;
    }

    public void save(DataOutput out) throws IOException {
        out.write(ram);
        for (int[] b : bank) for (int v : b) out.writeInt(v);
        int[] values = {
            pc,
            control,
            matrixControl,
            matrixPointer,
            dataOrganization,
            highData,
            remainder,
            divControl,
            modulo,
            flags,
            z,
            n,
            c,
            retireDelay,
            r == bank[0] ? 0 : 1
        };
        for (int v : values) out.writeInt(v);
        out.writeBoolean(irqCheck);
        out.writeLong(accumulator);
        out.writeLong(instructions);
    }

    public void load(DataInput in) throws IOException {
        in.readFully(ram);
        for (int[] b : bank) for (int i = 0; i < 32; i++) b[i] = in.readInt();
        pc = in.readInt();
        control = in.readInt();
        matrixControl = in.readInt();
        matrixPointer = in.readInt();
        dataOrganization = in.readInt();
        highData = in.readInt();
        remainder = in.readInt();
        divControl = in.readInt();
        modulo = in.readInt();
        flags = in.readInt();
        z = in.readInt();
        n = in.readInt();
        c = in.readInt();
        retireDelay = in.readInt();
        int active = in.readInt();
        if (active < 0 || active > 1) throw new IOException("Invalid RISC register bank");
        r = bank[active];
        alternate = bank[active ^ 1];
        irqCheck = in.readBoolean();
        accumulator = in.readLong();
        instructions = in.readLong();
        executing = delaySlot = branchInterrupted = false;
    }
}
