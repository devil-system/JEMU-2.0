/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      RSP scalar core with the commonly used vector ALU and vector memory operations.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.n64;

import java.util.Arrays;
import jemu.core.device.Device;

/** RSP scalar core with the commonly used vector ALU and vector memory operations. */
public final class N64RSP extends Device {
    private final transient jemu.core.device.VideoBusActivity boardLocal =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getBoardLocalActivity() {
        return boardLocal;
    }

    private static final boolean PROFILE_COUNTERS = Boolean.getBoolean("jemu.n64.profileCounters");
    private final N64Memory memory;
    private final byte[] spMem;
    private final int[] instructions;
    private final int[] r = new int[32];
    private final short[][] v = new short[32][8];
    private final long[] acc = new long[8];
    private final short[] aliasedVT = new short[8];
    private int vco, vcc, vce, pc, nextPC, divIn, divOut;
    private boolean divDP;
    private static final int[] RECIPROCAL = new int[512], INVERSE_SQRT = new int[512];

    static {
        RECIPROCAL[0] = 0xffff;
        for (int i = 1; i < 512; i++) {
            long a = i + 512L, b = (1L << 34) / a;
            RECIPROCAL[i] = (int) ((b + 1) >>> 8) & 0xffff;
        }
        for (int i = 0; i < 512; i++) {
            int shift = (i & 1);
            long a = (i + 512L) >>> shift, b = 1L << 17;
            while (a * (b + 1) * (b + 1) < (1L << 44)) b++;
            INVERSE_SQRT[i] = (int) (b >>> 1) & 0xffff;
        }
    }

    private boolean halted = true, broke;
    private long unsupportedCount;
    private int lastUnsupportedPC, lastUnsupportedOpcode;
    private boolean badDmaCaptured;
    private int badDmaPC, badDmaOpcode, badDmaRegister, badDmaValue;
    private final int[] badDmaRegisters = new int[32], badDmaImem = new int[1024];
    private boolean lowWriteDmaCaptured;
    private int lowWriteDmaPC, lowWriteDmaLength, lowWriteDmaMem, lowWriteDmaDram;
    private final int[] lowWriteDmaRegisters = new int[32];
    private final long[] primaryCount = new long[64],
            vectorCount = new long[64],
            vectorLoadCount = new long[32],
            vectorStoreCount = new long[32];
    private final boolean traceInstructions = Boolean.getBoolean("jemu.n64.rspTrace");
    private final int[] tracePC = new int[128],
            traceOpcode = new int[128],
            lowWriteTracePC = new int[128],
            lowWriteTraceOpcode = new int[128];
    private int tracePosition;
    private static final int[][] E = {
        {0, 1, 2, 3, 4, 5, 6, 7},
        {0, 1, 2, 3, 4, 5, 6, 7},
        {0, 0, 2, 2, 4, 4, 6, 6},
        {1, 1, 3, 3, 5, 5, 7, 7},
        {0, 0, 0, 0, 4, 4, 4, 4},
        {1, 1, 1, 1, 5, 5, 5, 5},
        {2, 2, 2, 2, 6, 6, 6, 6},
        {3, 3, 3, 3, 7, 7, 7, 7},
        {0, 0, 0, 0, 0, 0, 0, 0},
        {1, 1, 1, 1, 1, 1, 1, 1},
        {2, 2, 2, 2, 2, 2, 2, 2},
        {3, 3, 3, 3, 3, 3, 3, 3},
        {4, 4, 4, 4, 4, 4, 4, 4},
        {5, 5, 5, 5, 5, 5, 5, 5},
        {6, 6, 6, 6, 6, 6, 6, 6},
        {7, 7, 7, 7, 7, 7, 7, 7}
    };

    public N64RSP(N64Memory memory) {
        super("N64 Reality Signal Processor");
        this.memory = memory;
        spMem = memory.getSPMemory();
        instructions = memory.getSPInstructions();
        reset();
    }

    @Override
    public void reset() {
        Arrays.fill(r, 0);
        for (short[] q : v) Arrays.fill(q, (short) 0);
        Arrays.fill(acc, 0);
        Arrays.fill(primaryCount, 0);
        Arrays.fill(vectorCount, 0);
        Arrays.fill(vectorLoadCount, 0);
        Arrays.fill(vectorStoreCount, 0);
        Arrays.fill(badDmaRegisters, 0);
        Arrays.fill(badDmaImem, 0);
        Arrays.fill(lowWriteDmaRegisters, 0);
        vco = vcc = vce = divIn = divOut = 0;
        divDP = false;
        pc = nextPC = 0;
        halted = true;
        broke = false;
        unsupportedCount = 0;
        lastUnsupportedPC = lastUnsupportedOpcode = 0;
        badDmaCaptured = lowWriteDmaCaptured = false;
        badDmaPC =
                badDmaOpcode =
                        badDmaRegister =
                                badDmaValue =
                                        lowWriteDmaPC =
                                                lowWriteDmaLength =
                                                        lowWriteDmaMem = lowWriteDmaDram = 0;
    }

    public boolean isHalted() {
        return halted;
    }

    public void setHalted(boolean h) {
        halted = h;
        if (!h) broke = false;
    }

    public int getPC() {
        return pc & 0xffc;
    }

    public void setPC(int x) {
        pc = x & 0xffc;
        nextPC = (pc + 4) & 0xffc;
    }

    public int getRegister(int i) {
        return i == 0 ? 0 : r[i & 31];
    }

    public long getUnsupportedCount() {
        return unsupportedCount;
    }

    public int getLastUnsupportedPC() {
        return lastUnsupportedPC;
    }

    public int getLastUnsupportedOpcode() {
        return lastUnsupportedOpcode;
    }

    public boolean hasBadDmaCapture() {
        return badDmaCaptured;
    }

    public int getBadDmaPC() {
        return badDmaPC;
    }

    public int getBadDmaOpcode() {
        return badDmaOpcode;
    }

    public int getBadDmaRegister() {
        return badDmaRegister;
    }

    public int getBadDmaValue() {
        return badDmaValue;
    }

    public int getBadDmaCapturedRegister(int i) {
        return badDmaRegisters[i & 31];
    }

    public int getBadDmaImemWord(int address) {
        return badDmaImem[(address & 0xfff) >>> 2];
    }

    public boolean hasLowWriteDmaCapture() {
        return lowWriteDmaCaptured;
    }

    public int getLowWriteDmaPC() {
        return lowWriteDmaPC;
    }

    public int getLowWriteDmaLength() {
        return lowWriteDmaLength;
    }

    public int getLowWriteDmaMem() {
        return lowWriteDmaMem;
    }

    public int getLowWriteDmaDram() {
        return lowWriteDmaDram;
    }

    public int getLowWriteDmaRegister(int i) {
        return lowWriteDmaRegisters[i & 31];
    }

    public long getPrimaryCount(int op) {
        return primaryCount[op & 63];
    }

    public long getVectorCount(int fn) {
        return vectorCount[fn & 63];
    }

    public long getVectorLoadCount(int sub) {
        return vectorLoadCount[sub & 31];
    }

    public long getVectorStoreCount(int sub) {
        return vectorStoreCount[sub & 31];
    }

    public void runCycles(int budget) {
        for (int i = 0; i < budget && !halted; i++) step();
    }

    private int rb(int a) {
        boardLocal.transfer(1);
        return spMem[a & 0xfff] & 255;
    }

    private void wb(int a, int x) {
        boardLocal.transfer(-1);
        spMem[a & 0xfff] = (byte) x;
    }

    private int rh(int a) {
        return (rb(a) << 8) | rb(a + 1);
    }

    private int rw(int a) {
        return (rb(a) << 24) | (rb(a + 1) << 16) | (rb(a + 2) << 8) | rb(a + 3);
    }

    private void wh(int a, int x) {
        wb(a, x >>> 8);
        wb(a + 1, x);
    }

    private void ww(int a, int x) {
        wb(a, x >>> 24);
        wb(a + 1, x >>> 16);
        wb(a + 2, x >>> 8);
        wb(a + 3, x);
    }

    private void set(int i, int x) {
        if (i != 0) r[i] = x;
    }

    private static int sat(long x) {
        return x > 32767 ? 32767 : x < -32768 ? -32768 : (int) x;
    }

    private static long clip48(long x) {
        return (x << 16) >> 16;
    }

    private static int clampUnsignedLow(long x) {
        int high = (short) (x >> 32), middle = (short) (x >> 16), sign = high < 0 ? -1 : 0;
        return high == sign && (middle < 0 ? -1 : 0) == sign
                ? (int) x & 0xffff
                : sign == 0 ? 0xffff : 0;
    }

    private static int clampUnsignedMiddle(long x) {
        int high = (short) (x >> 32), middle = (short) (x >> 16);
        return high < 0 ? 0 : high > 0 || middle < 0 ? 0xffff : middle;
    }

    private void setAccLow(int lane, int value) {
        acc[lane] = clip48((acc[lane] & ~0xffffL) | (value & 0xffffL));
    }

    private void branch(boolean yes, int imm, int at) {
        if (yes) nextPC = (at + 4 + (imm << 2)) & 0xffc;
    }

    public void step() {
        boardLocal.transfer(4);
        int at = pc, op = instructions[pc >>> 2], primary = op >>> 26;
        if (traceInstructions) {
            int q = tracePosition++ & 127;
            tracePC[q] = at;
            traceOpcode[q] = op;
        }
        if (PROFILE_COUNTERS) primaryCount[primary]++;
        pc = nextPC;
        nextPC = (nextPC + 4) & 0xffc;
        if (op == 0) return;
        if (primary == 18 && (op & 0x02000000) != 0) {
            vectorALU(op);
            return;
        }
        int s = (op >>> 21) & 31,
                t = (op >>> 16) & 31,
                d = (op >>> 11) & 31,
                imm = (short) op,
                sh = (op >>> 6) & 31,
                a = r[s],
                b = r[t];
        switch (primary) {
            case 0:
                special(op, at, a, b, d, sh);
                break;
            case 1:
                {
                    int k = t;
                    boolean q = (k == 0 || k == 16) ? a < 0 : a >= 0;
                    if (k >= 16) set(31, at + 8);
                    branch(q, imm, at);
                    break;
                }
            case 2:
                nextPC = (op << 2) & 0xffc;
                break;
            case 3:
                set(31, at + 8);
                nextPC = (op << 2) & 0xffc;
                break;
            case 4:
                branch(a == b, imm, at);
                break;
            case 5:
                branch(a != b, imm, at);
                break;
            case 6:
                branch(a <= 0, imm, at);
                break;
            case 7:
                branch(a > 0, imm, at);
                break;
            case 8:
            case 9:
                set(t, a + imm);
                break;
            case 10:
                set(t, a < imm ? 1 : 0);
                break;
            case 11:
                set(t, Integer.compareUnsigned(a, imm) < 0 ? 1 : 0);
                break;
            case 12:
                set(t, a & (op & 0xffff));
                break;
            case 13:
                set(t, a | (op & 0xffff));
                break;
            case 14:
                set(t, a ^ (op & 0xffff));
                break;
            case 15:
                set(t, (op & 0xffff) << 16);
                break;
            case 16:
                cop0(op, t, d, at);
                break;
            case 18:
                cop2(op, t, d);
                break;
            case 32:
                set(t, (byte) rb(a + imm));
                break;
            case 33:
                set(t, (short) rh(a + imm));
                break;
            case 35:
                set(t, rw(a + imm));
                break;
            case 36:
                set(t, rb(a + imm));
                break;
            case 37:
                set(t, rh(a + imm));
                break;
            case 40:
                wb(a + imm, b);
                break;
            case 41:
                wh(a + imm, b);
                break;
            case 43:
                ww(a + imm, b);
                break;
            case 50:
                vectorLoad(op, a, at);
                break;
            case 58:
                vectorStore(op, a, at);
                break;
            default:
                unsupported(at, op);
                break;
        }
        r[0] = 0;
    }

    private void special(int op, int at, int a, int b, int d, int sh) {
        switch (op & 63) {
            case 0:
                set(d, b << sh);
                break;
            case 2:
                set(d, b >>> sh);
                break;
            case 3:
                set(d, b >> sh);
                break;
            case 4:
                set(d, b << (a & 31));
                break;
            case 6:
                set(d, b >>> (a & 31));
                break;
            case 7:
                set(d, b >> (a & 31));
                break;
            case 8:
                nextPC = a & 0xffc;
                break;
            case 9:
                set(d, at + 8);
                nextPC = a & 0xffc;
                break;
            case 13:
                halted = broke = true;
                memory.rspBreak();
                break;
            case 32:
            case 33:
                set(d, a + b);
                break;
            case 34:
            case 35:
                set(d, a - b);
                break;
            case 36:
                set(d, a & b);
                break;
            case 37:
                set(d, a | b);
                break;
            case 38:
                set(d, a ^ b);
                break;
            case 39:
                set(d, ~(a | b));
                break;
            case 42:
                set(d, a < b ? 1 : 0);
                break;
            case 43:
                set(d, Integer.compareUnsigned(a, b) < 0 ? 1 : 0);
                break;
            default:
                unsupported(at, op);
                break;
        }
    }

    private void cop0(int op, int t, int d, int at) {
        int kind = (op >>> 21) & 31;
        if (kind == 0) set(t, memory.readRSPRegister(d));
        else if (kind == 4) {
            if (!badDmaCaptured && (d == 2 || d == 3) && r[t] == -1) {
                badDmaCaptured = true;
                badDmaPC = at;
                badDmaOpcode = op;
                badDmaRegister = d;
                badDmaValue = r[t];
                System.arraycopy(r, 0, badDmaRegisters, 0, 32);
                for (int i = 0; i < 1024; i++) badDmaImem[i] = memory.readSPWord(0x1000 | (i << 2));
            }
            if (!lowWriteDmaCaptured && d == 3 && (memory.getSP(1) & 0x7ffff8) < 0x40) {
                lowWriteDmaCaptured = true;
                lowWriteDmaPC = at;
                lowWriteDmaLength = r[t];
                lowWriteDmaMem = memory.getSP(0);
                lowWriteDmaDram = memory.getSP(1);
                System.arraycopy(r, 0, lowWriteDmaRegisters, 0, 32);
                if (traceInstructions)
                    for (int i = 0; i < 128; i++) {
                        int q = (tracePosition + i) & 127;
                        lowWriteTracePC[i] = tracePC[q];
                        lowWriteTraceOpcode[i] = traceOpcode[q];
                    }
            }
            memory.writeRSPRegister(d, r[t]);
        }
    }

    public String getLowWriteInstructionTrace() {
        StringBuilder out = new StringBuilder();
        if (traceInstructions)
            for (int i = 0; i < 128; i++)
                out.append(String.format(" %03X:%08X", lowWriteTracePC[i], lowWriteTraceOpcode[i]));
        return out.toString();
    }

    private void cop2(int op, int t, int d) {
        int kind = (op >>> 21) & 31, element = (op >>> 7) & 15;
        if (kind == 0) set(t, (short) getBytePair(d, element));
        else if (kind == 2) {
            int control = d & 3;
            set(t, (short) (control == 0 ? vco : control == 1 ? vcc : vce));
        } else if (kind == 4) {
            setVectorByte(d, element, r[t] >>> 8);
            if (element != 15) setVectorByte(d, element + 1, r[t]);
        } else if (kind == 6) {
            int control = d & 3;
            if (control == 0) vco = r[t] & 0xffff;
            else if (control == 1) vcc = r[t] & 0xffff;
            else vce = r[t] & 255;
        } else if (kind >= 16) vectorALU(op);
    }

    private int getBytePair(int reg, int e) {
        e &= 15;
        int lane = e >>> 1, q = v[reg][lane] & 0xffff;
        if ((e & 1) == 0) return q;
        return ((q & 255) << 8) | ((v[reg][(lane + 1) & 7] >>> 8) & 255);
    }

    private void setBytePair(int reg, int e, int x) {
        e &= 15;
        int lane = e >>> 1;
        if ((e & 1) == 0) {
            v[reg][lane] = (short) x;
            return;
        }
        v[reg][lane] = (short) ((v[reg][lane] & 0xff00) | ((x >>> 8) & 255));
        int next = (lane + 1) & 7;
        v[reg][next] = (short) ((v[reg][next] & 255) | ((x & 255) << 8));
    }

    private int getVectorByte(int reg, int e) {
        e &= 15;
        int q = v[reg][e >>> 1] & 0xffff;
        return (e & 1) == 0 ? q >>> 8 : q & 255;
    }

    private void setVectorByte(int reg, int e, int x) {
        e &= 15;
        int i = e >>> 1, q = v[reg][i] & 0xffff;
        v[reg][i] =
                (short) ((e & 1) == 0 ? (q & 255) | ((x & 255) << 8) : (q & 0xff00) | (x & 255));
    }

    int getVectorByteForTest(int reg, int e) {
        return getVectorByte(reg & 31, e);
    }

    void setVectorByteForTest(int reg, int e, int value) {
        setVectorByte(reg & 31, e, value);
    }

    private void vectorLoad(int op, int base, int at) {
        int vt = (op >>> 16) & 31,
                sub = (op >>> 11) & 31,
                e = (op >>> 7) & 15,
                off = (byte) ((op & 0x7f) << 1) >> 1;
        if (PROFILE_COUNTERS) vectorLoadCount[sub]++;
        int shift = sub == 6 || sub == 7 ? 3 : sub > 3 ? 4 : sub,
                addr = (base + (off << shift)) & 0xfff;
        if (sub == 4 && e == 0 && (addr & 15) == 0) {
            boardLocal.transfer(16);
            short[] q = v[vt];
            for (int lane = 0; lane < 8; lane++) {
                int atByte = addr + lane * 2;
                q[lane] = (short) (((spMem[atByte] & 255) << 8) | (spMem[atByte + 1] & 255));
            }
            return;
        }
        if (sub == 5) {
            int element = (16 - ((addr & 15) - e)) & 255;
            addr &= ~15;
            while (element < 16) setVectorByte(vt, element++, rb(addr++));
            return;
        }
        if (sub == 6 || sub == 7) {
            int index = ((addr & 7) - e) & 255;
            addr &= ~7;
            for (int i = 0; i < 8; i++)
                v[vt][i] = (short) (rb(addr + ((index + i) & 15)) << (sub == 6 ? 8 : 7));
            return;
        }
        if (sub == 11) {
            int begin = addr & ~7;
            addr = begin + ((e + (addr & 8)) & 15);
            int vtbase = vt & ~7, vtoff = e >>> 1;
            for (int i = 0; i < 8; i++) {
                int reg = vtbase + vtoff;
                setVectorByte(reg, i * 2, rb(addr++));
                if (addr == begin + 16) addr = begin;
                setVectorByte(reg, i * 2 + 1, rb(addr++));
                if (addr == begin + 16) addr = begin;
                vtoff = (vtoff + 1) & 7;
            }
            return;
        }
        if (sub > 7) {
            unsupported(at, op);
            return;
        }
        int count = sub == 0 ? 1 : sub == 1 ? 2 : sub == 2 ? 4 : sub == 3 ? 8 : 16;
        count = Math.min(count, 16 - e);
        if (sub == 4) count = Math.min(count, 16 - (addr & 15));
        for (int i = 0; i < count; i++) setVectorByte(vt, e + i, rb(addr + i));
    }

    private void vectorStore(int op, int base, int at) {
        int vt = (op >>> 16) & 31,
                sub = (op >>> 11) & 31,
                e = (op >>> 7) & 15,
                off = (byte) ((op & 0x7f) << 1) >> 1;
        if (PROFILE_COUNTERS) vectorStoreCount[sub]++;
        int shift = sub == 6 || sub == 7 ? 3 : sub > 3 ? 4 : sub,
                addr = (base + (off << shift)) & 0xfff;
        if (sub == 4 && e == 0 && (addr & 15) == 0) {
            boardLocal.transfer(-16);
            short[] q = v[vt];
            for (int lane = 0; lane < 8; lane++) {
                int atByte = addr + lane * 2, value = q[lane];
                spMem[atByte] = (byte) (value >>> 8);
                spMem[atByte + 1] = (byte) value;
            }
            return;
        }
        if (sub == 5) {
            int count = addr & 15, element = e + 16 - count;
            addr &= ~15;
            for (int i = 0; i < count; i++) wb(addr + i, getVectorByte(vt, element + i));
            return;
        }
        if (sub == 6 || sub == 7) {
            for (int i = 0, element = e; i < 8; i++, element++) {
                int value;
                if (sub == 6)
                    value =
                            (element & 15) < 8
                                    ? getVectorByte(vt, (element & 7) << 1)
                                    : (v[vt][element & 7] & 0xffff) >>> 7;
                else
                    value =
                            (element & 15) < 8
                                    ? (v[vt][element & 7] & 0xffff) >>> 7
                                    : getVectorByte(vt, (element & 7) << 1);
                wb(addr + i, value);
            }
            return;
        }
        if (sub == 11) {
            int start = vt & ~7, element = 16 - (e & ~1), index = (addr & 7) - (e & ~1);
            addr &= ~7;
            for (int reg = start; reg < start + 8; reg++) {
                wb(addr + (index++ & 15), getVectorByte(reg, element++));
                wb(addr + (index++ & 15), getVectorByte(reg, element++));
            }
            return;
        }
        if (sub > 4) {
            unsupported(at, op);
            return;
        }
        int count = sub == 0 ? 1 : sub == 1 ? 2 : sub == 2 ? 4 : sub == 3 ? 8 : 16;
        if (sub == 4) count = 16 - (addr & 15);
        for (int i = 0; i < count; i++) wb(addr + i, getVectorByte(vt, e + i));
    }

    private static boolean supportsVectorFunction(int fn) {
        switch (fn) {
            case 0:
            case 1:
            case 4:
            case 5:
            case 6:
            case 7:
            case 8:
            case 9:
            case 12:
            case 13:
            case 14:
            case 15:
            case 16:
            case 17:
            case 19:
            case 20:
            case 21:
            case 29:
            case 32:
            case 33:
            case 34:
            case 35:
            case 36:
            case 37:
            case 38:
            case 39:
            case 40:
            case 41:
            case 42:
            case 43:
            case 44:
            case 45:
            case 46:
            case 47:
            case 48:
            case 49:
            case 50:
            case 51:
            case 52:
            case 53:
            case 54:
            case 55:
                return true;
            default:
                return false;
        }
    }

    private static int reciprocal(int input) {
        int mask = input >> 31, data = input ^ mask;
        if (input > -32768) data -= mask;
        if (data == 0) return 0x7fffffff;
        if (input == -32768) return 0xffff0000;
        int shift = Integer.numberOfLeadingZeros(data),
                index = (int) (((long) data << shift) & 0x7fc00000L) >>> 22,
                result = (0x10000 | RECIPROCAL[index]) << 14;
        return (result >>> (31 - shift)) ^ mask;
    }

    private static int inverseSqrt(int input) {
        int mask = input >> 31, data = input ^ mask;
        if (input > -32768) data -= mask;
        if (data == 0) return 0x7fffffff;
        if (input == -32768) return 0xffff0000;
        int shift = Integer.numberOfLeadingZeros(data),
                index = (int) (((long) data << shift) & 0x7fc00000L) >>> 22,
                result = (0x10000 | INVERSE_SQRT[(index & 0x1fe) | (shift & 1)]) << 14;
        return (result >>> ((31 - shift) >>> 1)) ^ mask;
    }

    private void vectorDivide(int op, int e, int vt, int d, int vd, int fn) {
        if (fn == 55) return;
        for (int i = 0; i < 8; i++) setAccLow(i, v[vt][E[e][i]]);
        int source = v[vt][e & 7], dest = d & 7, result;
        if (fn == 51) {
            v[vd][dest] = v[vt][E[e][dest]];
            return;
        }
        if (fn == 50 || fn == 54) {
            divDP = true;
            divIn = (short) source;
            v[vd][dest] = (short) divOut;
            return;
        }
        int input =
                divDP && (fn == 49 || fn == 53)
                        ? (divIn << 16) | (source & 0xffff)
                        : (short) source;
        result = fn == 52 || fn == 53 ? inverseSqrt(input) : reciprocal(input);
        divDP = false;
        divOut = (short) (result >>> 16);
        v[vd][dest] = (short) result;
    }

    private void vectorALU(int op) {
        int e = (op >>> 21) & 15,
                vt = (op >>> 16) & 31,
                vs = (op >>> 11) & 31,
                vd = (op >>> 6) & 31,
                fn = op & 63;
        if (PROFILE_COUNTERS) vectorCount[fn]++;
        if (!supportsVectorFunction(fn)) {
            unsupported((pc - 4) & 0xffc, op);
            return;
        }
        if (fn >= 48 && fn <= 55) {
            vectorDivide(op, e, vt, vs, vd, fn);
            return;
        }
        int oldVco = vco, oldVcc = vcc, oldVce = vce, newVco = 0, newVcc = 0, newVce = 0;
        short[] sourceS = v[vs], sourceT = v[vt], dest = v[vd];
        int[] elements = E[e];
        if (vd == vt && e >= 2) {
            System.arraycopy(sourceT, 0, aliasedVT, 0, 8);
            sourceT = aliasedVT;
        }
        // Select the operation once per vector. An aliased shuffle reads the
        // original VT above, even when the destination also aliases VS.
        switch (fn) {
            case 0:
                for (int i = 0; i < 8; i++) {
                    int a = sourceS[i], b = sourceT[elements[i]], z;
                    long q;
                    q = clip48((long) a * b * 2 + 0x8000);
                    acc[i] = q;
                    z = sat(q >> 16);
                    dest[i] = (short) z;
                }
                return;
            case 1:
                for (int i = 0; i < 8; i++) {
                    int a = sourceS[i], b = sourceT[elements[i]], z;
                    long q;
                    q = clip48((long) a * b * 2 + 0x8000);
                    acc[i] = q;
                    z = clampUnsignedMiddle(q);
                    dest[i] = (short) z;
                }
                return;
            case 4:
                for (int i = 0; i < 8; i++) {
                    int a = sourceS[i], b = sourceT[elements[i]], z;
                    long q;
                    q = (long) (a & 0xffff) * (b & 0xffff);
                    z = (int) (q >>> 16);
                    acc[i] = z & 0xffffL;
                    dest[i] = (short) z;
                }
                return;
            case 5:
                for (int i = 0; i < 8; i++) {
                    int a = sourceS[i], b = sourceT[elements[i]], z;
                    long q;
                    q = clip48((long) a * (b & 0xffff));
                    acc[i] = q;
                    z = (int) (q >> 16);
                    dest[i] = (short) z;
                }
                return;
            case 6:
                for (int i = 0; i < 8; i++) {
                    int a = sourceS[i], b = sourceT[elements[i]], z;
                    long q;
                    q = clip48((long) (a & 0xffff) * b);
                    acc[i] = q;
                    z = (int) q;
                    dest[i] = (short) z;
                }
                return;
            case 7:
                for (int i = 0; i < 8; i++) {
                    int a = sourceS[i], b = sourceT[elements[i]], z;
                    long q;
                    q = clip48((long) a * b << 16);
                    acc[i] = q;
                    z = sat(q >> 16);
                    dest[i] = (short) z;
                }
                return;
            case 8:
                for (int i = 0; i < 8; i++) {
                    int a = sourceS[i], b = sourceT[elements[i]], z;
                    long q;
                    q = clip48(acc[i] + (long) a * b * 2);
                    acc[i] = q;
                    z = sat(q >> 16);
                    dest[i] = (short) z;
                }
                return;
            case 9:
                for (int i = 0; i < 8; i++) {
                    int a = sourceS[i], b = sourceT[elements[i]], z;
                    long q;
                    q = clip48(acc[i] + (long) a * b * 2);
                    acc[i] = q;
                    z = clampUnsignedMiddle(q);
                    dest[i] = (short) z;
                }
                return;
            case 12:
                for (int i = 0; i < 8; i++) {
                    int a = sourceS[i], b = sourceT[elements[i]], z;
                    long q;
                    q = clip48(acc[i] + (((long) (a & 0xffff) * (b & 0xffff)) >>> 16));
                    acc[i] = q;
                    z = clampUnsignedLow(q);
                    dest[i] = (short) z;
                }
                return;
            case 13:
                for (int i = 0; i < 8; i++) {
                    int a = sourceS[i], b = sourceT[elements[i]], z;
                    long q;
                    q = clip48(acc[i] + (long) a * (b & 0xffff));
                    acc[i] = q;
                    z = sat(q >> 16);
                    dest[i] = (short) z;
                }
                return;
            case 14:
                for (int i = 0; i < 8; i++) {
                    int a = sourceS[i], b = sourceT[elements[i]], z;
                    long q;
                    q = clip48(acc[i] + (long) (a & 0xffff) * b);
                    acc[i] = q;
                    z = clampUnsignedLow(q);
                    dest[i] = (short) z;
                }
                return;
            case 15:
                for (int i = 0; i < 8; i++) {
                    int a = sourceS[i], b = sourceT[elements[i]], z;
                    long q;
                    q = clip48(acc[i] + ((long) a * b << 16));
                    acc[i] = q;
                    z = sat(q >> 16);
                    dest[i] = (short) z;
                }
                return;
            case 16:
                for (int i = 0; i < 8; i++) {
                    int a = sourceS[i], b = sourceT[elements[i]], z;
                    long q;
                    int raw = a + b + ((vco >>> i) & 1);
                    setAccLow(i, raw);
                    z = sat(raw);
                    dest[i] = (short) z;
                }
                vco = 0;
                return;
            case 17:
                for (int i = 0; i < 8; i++) {
                    int a = sourceS[i], b = sourceT[elements[i]], z;
                    long q;
                    int raw = a - b - ((vco >>> i) & 1);
                    setAccLow(i, raw);
                    z = sat(raw);
                    dest[i] = (short) z;
                }
                vco = 0;
                return;
        }
        for (int i = 0; i < 8; i++) {
            int a = sourceS[i], b = sourceT[elements[i]], z = 0;
            long q;
            switch (fn) {
                case 19:
                    {
                        int raw = a < 0 ? -b : a == 0 ? 0 : b;
                        setAccLow(i, raw);
                        z = sat(raw);
                        break;
                    }
                case 20:
                    {
                        int sum = (a & 0xffff) + (b & 0xffff);
                        z = sum;
                        setAccLow(i, sum);
                        if (sum > 0xffff) newVco |= 1 << i;
                        break;
                    }
                case 21:
                    {
                        int diff = (a & 0xffff) - (b & 0xffff);
                        z = diff;
                        setAccLow(i, diff);
                        if (diff < 0) newVco |= 1 << i;
                        if ((diff & 0xffff) != 0) newVco |= 1 << (i + 8);
                        break;
                    }
                case 29:
                    z =
                            e == 8
                                    ? (int) (acc[i] >> 32)
                                    : e == 9 ? (int) (acc[i] >> 16) : e == 10 ? (int) acc[i] : 0;
                    break;
                case 32:
                    {
                        boolean select =
                                a < b
                                        || (a == b
                                                && ((oldVco >>> (i + 8)) & 1) != 0
                                                && ((oldVco >>> i) & 1) != 0);
                        z = select ? a : b;
                        if (select) newVcc |= 1 << i;
                        setAccLow(i, z);
                        break;
                    }
                case 33:
                    {
                        boolean select = a == b && ((oldVco >>> (i + 8)) & 1) == 0;
                        z = select ? a : b;
                        if (select) newVcc |= 1 << i;
                        setAccLow(i, z);
                        break;
                    }
                case 34:
                    {
                        boolean select = a != b || (a == b && ((oldVco >>> (i + 8)) & 1) != 0);
                        z = select ? a : b;
                        if (select) newVcc |= 1 << i;
                        setAccLow(i, z);
                        break;
                    }
                case 35:
                    {
                        boolean select =
                                a > b
                                        || (a == b
                                                && !(((oldVco >>> (i + 8)) & 1) != 0
                                                        && ((oldVco >>> i) & 1) != 0));
                        z = select ? a : b;
                        if (select) newVcc |= 1 << i;
                        setAccLow(i, z);
                        break;
                    }
                case 36:
                    {
                        boolean sign = ((oldVco >>> i) & 1) != 0,
                                high = ((oldVco >>> (i + 8)) & 1) != 0,
                                ce = ((oldVce >>> i) & 1) != 0;
                        int nvt = sign ? (short) -b : b,
                                diff = (short) (a - nvt),
                                satAdd = Math.min(0xffff, (a & 0xffff) + (b & 0xffff));
                        boolean ncarry = (diff & 0xffff) == satAdd,
                                diff0 = diff == 0,
                                leeq = ce ? (diff0 || ncarry) : (diff0 && ncarry),
                                geeq = (b & 0xffff) <= (a & 0xffff),
                                le = sign && !high ? leeq : ((oldVcc >>> i) & 1) != 0,
                                ge = sign || high ? ((oldVcc >>> (i + 8)) & 1) != 0 : geeq,
                                select = sign ? le : ge;
                        z = select ? nvt : a;
                        if (le) newVcc |= 1 << i;
                        if (ge) newVcc |= 1 << (i + 8);
                        setAccLow(i, z);
                        break;
                    }
                case 37:
                    {
                        boolean sign = (a ^ b) < 0;
                        int nvt = sign ? (short) -b : b, diff = (short) (a - nvt);
                        boolean vtn = b < 0,
                                dlez = diff <= 0,
                                dgez = diff >= 0,
                                hi = sign ? vtn : dgez,
                                lo = sign ? dlez : vtn,
                                ce = sign && diff == -1,
                                cohi = diff != 0 && !ce,
                                select = sign ? lo : hi;
                        z = select ? nvt : a;
                        if (sign) newVco |= 1 << i;
                        if (cohi) newVco |= 1 << (i + 8);
                        if (lo) newVcc |= 1 << i;
                        if (hi) newVcc |= 1 << (i + 8);
                        if (ce) newVce |= 1 << i;
                        setAccLow(i, z);
                        break;
                    }
                case 38:
                    {
                        boolean sign = (a ^ b) < 0;
                        int dlez = (short) ((sign ? a : 0) + b),
                                dgez = Math.min((short) (a | (sign ? -1 : 0)), (short) b),
                                nvt = sign ? ~b : b;
                        boolean lo = dlez < 0, hi = dgez == (short) b, select = sign ? lo : hi;
                        z = select ? nvt : a;
                        if (lo) newVcc |= 1 << i;
                        if (hi) newVcc |= 1 << (i + 8);
                        setAccLow(i, z);
                        break;
                    }
                case 39:
                    z = ((oldVcc >>> i) & 1) != 0 ? a : b;
                    setAccLow(i, z);
                    break;
                case 40:
                    z = a & b;
                    setAccLow(i, z);
                    break;
                case 41:
                    z = ~(a & b);
                    setAccLow(i, z);
                    break;
                case 42:
                    z = a | b;
                    setAccLow(i, z);
                    break;
                case 43:
                    z = ~(a | b);
                    setAccLow(i, z);
                    break;
                case 44:
                    z = a ^ b;
                    setAccLow(i, z);
                    break;
                case 45:
                    z = ~(a ^ b);
                    setAccLow(i, z);
                    break;
                case 51:
                    z = b;
                    setAccLow(i, z);
                    break;
                default:
                    z = 0;
                    break;
            }
            dest[i] = (short) z;
        }
        if (fn == 20 || fn == 21) vco = newVco;
        if (fn >= 32 && fn <= 35) {
            vcc = newVcc;
            vco = 0;
        } else if (fn == 36) {
            vcc = newVcc;
            vco = vce = 0;
        } else if (fn == 37) {
            vcc = newVcc;
            vco = newVco;
            vce = newVce;
        } else if (fn == 38) {
            vcc = newVcc;
            vco = vce = 0;
        } else if (fn == 39) vco = 0;
    }

    private void unsupported(int at, int opcode) {
        unsupportedCount++;
        lastUnsupportedPC = at & 0xffc;
        lastUnsupportedOpcode = opcode;
    }
}
