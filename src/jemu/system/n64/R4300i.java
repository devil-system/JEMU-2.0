/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Portable interpreter for the VR4300's integer MIPS III instruction set.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.n64;

import jemu.core.cpu.Processor;

/** Portable interpreter for the VR4300's integer MIPS III instruction set. */
public final class R4300i extends Processor {
    public static final long CLOCK = 93_750_000L;
    private final long[] r = new long[32];
    private final int[] cop0 = new int[32];
    private final long[] fpr = new long[32];
    private int fcsr;
    private N64Memory mem;
    private N64 machine;
    private byte[] rdram;
    private int pc, nextPC, currentInstructionPC;
    private boolean delaySlot, currentInDelaySlot;
    private int countDivider;
    private long randomPending;
    private long hi, lo;
    private boolean llbit;
    private int cicSeed = 0x3f;
    private boolean pal, pifLle;
    private long unsupportedCount;
    private int lastUnsupportedPC, lastUnsupportedOpcode;
    private int firstUnsupportedPC, firstUnsupportedOpcode;
    private long cop1UnsupportedCount;
    private int lastCop1UnsupportedPC, lastCop1UnsupportedOpcode;
    private long exceptionCount;
    private int lastExceptionCode, lastExceptionAddress;
    private int firstExceptionCode, firstExceptionAddress, firstExceptionBadVAddr;
    private final long[] firstExceptionRegisters = new long[32];
    private final int traceInterrupt = Integer.getInteger("jemu.n64.traceInterrupt", 0);
    private final boolean traceInstructions = Boolean.getBoolean("jemu.n64.cpuTrace");
    private final int[] tracePC = new int[128],
            traceOpcode = new int[128],
            firstExceptionTracePC = new int[128],
            firstExceptionTraceOpcode = new int[128];
    private int tracePosition;
    private final boolean idleFastForward = !Boolean.getBoolean("jemu.n64.noIdleFastForward");
    private int interruptTraceRemaining;
    private final int[] tlbPageMask = new int[32],
            tlbEntryHi = new int[32],
            tlbLo0 = new int[32],
            tlbLo1 = new int[32];
    private final int[] firstExceptionTlbPageMask = new int[32],
            firstExceptionTlbEntryHi = new int[32],
            firstExceptionTlbLo0 = new int[32],
            firstExceptionTlbLo1 = new int[32];
    private static final TLBFault TLB_FAULT = new TLBFault();

    private static final class TLBFault extends RuntimeException {
        private static final long serialVersionUID = 1L;

        @Override
        public synchronized Throwable fillInStackTrace() {
            return this;
        }
    }

    public R4300i() {
        super("NEC VR4300", CLOCK);
    }

    public void setMemory(N64Memory m) {
        mem = m;
        rdram = m.getRDRAM();
        setMemoryDevice(m);
    }

    void setMachine(N64 value) {
        machine = value;
    }

    public long getRegister(int i) {
        return i == 0 ? 0 : r[i & 31];
    }

    public void setRegister(int i, long v) {
        if ((i & 31) != 0) r[i & 31] = v;
    }

    public long getHI() {
        return hi;
    }

    public long getLO() {
        return lo;
    }

    public void setCicSeed(int value) {
        cicSeed = value & 255;
    }

    public void setPAL(boolean value) {
        pal = value;
    }

    public void setPifLle(boolean value) {
        pifLle = value;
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

    public int getFirstUnsupportedPC() {
        return firstUnsupportedPC;
    }

    public int getFirstUnsupportedOpcode() {
        return firstUnsupportedOpcode;
    }

    public long getCop1UnsupportedCount() {
        return cop1UnsupportedCount;
    }

    public int getLastCop1UnsupportedPC() {
        return lastCop1UnsupportedPC;
    }

    public int getLastCop1UnsupportedOpcode() {
        return lastCop1UnsupportedOpcode;
    }

    public long getExceptionCount() {
        return exceptionCount;
    }

    public int getLastExceptionCode() {
        return lastExceptionCode;
    }

    public int getLastExceptionAddress() {
        return lastExceptionAddress;
    }

    public int getFirstExceptionCode() {
        return firstExceptionCode;
    }

    public int getFirstExceptionAddress() {
        return firstExceptionAddress;
    }

    public int getFirstExceptionBadVAddr() {
        return firstExceptionBadVAddr;
    }

    public long getFirstExceptionRegister(int index) {
        return firstExceptionRegisters[index & 31];
    }

    public int getFirstExceptionTracePC(int index) {
        return firstExceptionTracePC[index & 127];
    }

    public int getFirstExceptionTraceOpcode(int index) {
        return firstExceptionTraceOpcode[index & 127];
    }

    public int getInstructionWord(int address) {
        try {
            return fetch32(address);
        } catch (TLBFault fault) {
            return 0;
        }
    }

    public int getCop0Register(int index) {
        index &= 31;
        if (index == 1) syncRandom();
        return cop0[index];
    }

    public int getTlbPageMask(int index) {
        return tlbPageMask[index & 31];
    }

    public int getTlbEntryHi(int index) {
        return tlbEntryHi[index & 31];
    }

    public int getTlbLo0(int index) {
        return tlbLo0[index & 31];
    }

    public int getTlbLo1(int index) {
        return tlbLo1[index & 31];
    }

    public int getFirstExceptionTlbPageMask(int index) {
        return firstExceptionTlbPageMask[index & 31];
    }

    public int getFirstExceptionTlbEntryHi(int index) {
        return firstExceptionTlbEntryHi[index & 31];
    }

    public int getFirstExceptionTlbLo0(int index) {
        return firstExceptionTlbLo0[index & 31];
    }

    public int getFirstExceptionTlbLo1(int index) {
        return firstExceptionTlbLo1[index & 31];
    }

    @Override
    public void reset() {
        super.reset();
        java.util.Arrays.fill(pageKeys, 0);
        java.util.Arrays.fill(r, 0);
        java.util.Arrays.fill(cop0, 0);
        java.util.Arrays.fill(fpr, 0);
        java.util.Arrays.fill(tlbPageMask, 0);
        java.util.Arrays.fill(tlbEntryHi, 0);
        java.util.Arrays.fill(tlbLo0, 0);
        java.util.Arrays.fill(tlbLo1, 0);
        pc = pifLle ? 0xBFC00000 : 0xA4000040;
        nextPC = pc + 4;
        delaySlot = currentInDelaySlot = llbit = false;
        hi = lo = 0;
        fcsr = 0;
        countDivider = 0;
        randomPending = 0;
        unsupportedCount = cop1UnsupportedCount = 0;
        lastUnsupportedPC =
                lastUnsupportedOpcode =
                        firstUnsupportedPC =
                                firstUnsupportedOpcode =
                                        lastCop1UnsupportedPC = lastCop1UnsupportedOpcode = 0;
        exceptionCount = 0;
        lastExceptionCode =
                lastExceptionAddress =
                        firstExceptionCode =
                                firstExceptionAddress = firstExceptionBadVAddr = tracePosition = 0;
        java.util.Arrays.fill(firstExceptionRegisters, 0);
        java.util.Arrays.fill(tracePC, 0);
        java.util.Arrays.fill(traceOpcode, 0);
        java.util.Arrays.fill(firstExceptionTracePC, 0);
        java.util.Arrays.fill(firstExceptionTraceOpcode, 0);
        java.util.Arrays.fill(firstExceptionTlbPageMask, 0);
        java.util.Arrays.fill(firstExceptionTlbEntryHi, 0);
        java.util.Arrays.fill(firstExceptionTlbLo0, 0);
        java.util.Arrays.fill(firstExceptionTlbLo1, 0);
        if (!pifLle) {
            r[5] = 0xffffffffc95973d5L;
            r[6] = 0xffffffffa4001f0cL;
            r[7] = 0xffffffffa4001f08L;
            r[8] = 0xc0;
            r[10] = 0x40;
            r[11] = 0xffffffffa4000040L;
            r[14] = 0x2de108ea;
            r[20] = pal ? 0 : 1;
            r[22] = cicSeed;
            r[23] = pal ? 6 : 0;
            r[24] = 3;
            r[29] = 0xffffffffa4001ff0L;
            r[31] = 0xffffffffa4001550L;
        }
        cop0[1] = 31;
        cop0[6] = 0;
        cop0[12] = 0x34000000;
        cop0[15] = 0x00000b00;
        cop0[16] = 0x0006e463;
    }

    private int rs(int x) {
        return (x >>> 21) & 31;
    }

    private int rt(int x) {
        return (x >>> 16) & 31;
    }

    private int rd(int x) {
        return (x >>> 11) & 31;
    }

    private long sx32(int v) {
        return (long) v;
    }

    private long u32(int v) {
        return v & 0xffffffffL;
    }

    /**
     * High 64 bits of a signed 64 x 64 multiplication; Java-8 replacement for Math.multiplyHigh.
     */
    static long multiplyHighSigned(long x, long y) {
        long xLow = x & 0xffffffffL, yLow = y & 0xffffffffL;
        long xHigh = x >> 32, yHigh = y >> 32;
        long lowProduct = xLow * yLow;
        long t = xHigh * yLow + (lowProduct >>> 32);
        long carryLow = t & 0xffffffffL;
        long carryHigh = t >> 32;
        carryLow += xLow * yHigh;
        return xHigh * yHigh + carryHigh + (carryLow >> 32);
    }

    private void branch(boolean take, int imm, int branchPC) {
        delaySlot = true;
        if (take) nextPC = branchPC + 4 + (imm << 2);
    }

    private void branchLikely(boolean take, int imm, int branchPC) {
        if (take) {
            delaySlot = true;
            nextPC = branchPC + 4 + (imm << 2);
        } else {
            pc = nextPC;
            nextPC += 4;
        }
    }

    private void link(int reg, int branchPC) {
        setRegister(reg, branchPC + 8L);
    }

    @Override
    public void step() {
        countDivider ^= 1;
        if (countDivider == 0) {
            cop0[9]++;
            if (cop0[9] == cop0[11]) cop0[13] |= 0x8000;
        }
        randomPending++;
        if (mem.isInterruptPending()) cop0[13] |= 0x400;
        else cop0[13] &= ~0x400;
        if ((cop0[12] & 7) == 1 && (cop0[12] & cop0[13] & 0xff00) != 0) {
            captureFirstException(0, pc, 0);
            exceptionCount++;
            lastExceptionCode = 0;
            lastExceptionAddress = pc;
            if (traceInterrupt > 0 && exceptionCount == traceInterrupt)
                interruptTraceRemaining = 400;
            cop0[14] = delaySlot ? pc - 4 : pc;
            cop0[13] = (cop0[13] & ~(0x8000007c)) | (delaySlot ? 0x80000000 : 0);
            cop0[12] |= 2;
            llbit = false;
            pc = exceptionVector(0x180);
            nextPC = pc + 4;
            delaySlot = currentInDelaySlot = false;
            clockCPU();
            return;
        }
        try {
            if (interruptTraceRemaining > 0) {
                System.out.printf(
                        "[N64-CPU-INT] pc=%08X op=%08X cause=%08X mi=%02X%n",
                        pc, mem.read32(pc), cop0[13], mem.getMIInterrupt());
                interruptTraceRemaining--;
            }
            if (breakPoints.length != 0 && checkBreakpoint(pc)) return;
            currentInstructionPC = pc;
            currentInDelaySlot = delaySlot;
            delaySlot = false;
            int at = pc, op = fetch32(pc);
            if (traceInstructions) {
                int q = tracePosition++ & 127;
                tracePC[q] = at;
                traceOpcode[q] = op;
            }
            pc = nextPC;
            nextPC += 4;
            switch (op >>> 26) {
                case 0:
                    special(op, at);
                    break;
                case 1:
                    regimm(op, at);
                    break;
                case 2:
                    delaySlot = true;
                    nextPC = (at & 0xf0000000) | ((op & 0x03ffffff) << 2);
                    break;
                case 3:
                    delaySlot = true;
                    link(31, at);
                    nextPC = (at & 0xf0000000) | ((op & 0x03ffffff) << 2);
                    break;
                case 4:
                    {
                        int imm = (short) op;
                        branch(r[rs(op)] == r[rt(op)], imm, at);
                        break;
                    }
                case 5:
                    {
                        int imm = (short) op;
                        branch(r[rs(op)] != r[rt(op)], imm, at);
                        break;
                    }
                case 6:
                    {
                        long a = r[rs(op)];
                        branch(a <= 0, (short) op, at);
                        break;
                    }
                case 7:
                    {
                        long a = r[rs(op)];
                        branch(a > 0, (short) op, at);
                        break;
                    }
                case 8:
                case 9:
                    {
                        int t = rt(op);
                        setRegister(t, sx32((int) (r[rs(op)] + (short) op)));
                        break;
                    }
                case 10:
                    {
                        int t = rt(op);
                        setRegister(t, r[rs(op)] < (short) op ? 1 : 0);
                        break;
                    }
                case 11:
                    {
                        int t = rt(op);
                        setRegister(
                                t, Long.compareUnsigned(r[rs(op)], (long) (short) op) < 0 ? 1 : 0);
                        break;
                    }
                case 12:
                    {
                        int t = rt(op);
                        setRegister(t, r[rs(op)] & (op & 0xffff));
                        break;
                    }
                case 13:
                    {
                        int t = rt(op);
                        setRegister(t, r[rs(op)] | (op & 0xffff));
                        break;
                    }
                case 14:
                    {
                        int t = rt(op);
                        setRegister(t, r[rs(op)] ^ (op & 0xffff));
                        break;
                    }
                case 15:
                    setRegister(rt(op), sx32((op & 0xffff) << 16));
                    break;
                case 16:
                    cop0(op, rt(op), rd(op));
                    break;
                case 17:
                    cop1(op, at, rt(op), rd(op));
                    break;
                case 20:
                    branchLikely(r[rs(op)] == r[rt(op)], (short) op, at);
                    break;
                case 21:
                    branchLikely(r[rs(op)] != r[rt(op)], (short) op, at);
                    break;
                case 22:
                    branchLikely(r[rs(op)] <= 0, (short) op, at);
                    break;
                case 23:
                    branchLikely(r[rs(op)] > 0, (short) op, at);
                    break;
                case 24:
                case 25:
                    {
                        int t = rt(op);
                        setRegister(t, r[rs(op)] + (short) op);
                        break;
                    }
                case 26:
                    {
                        int t = rt(op);
                        loadDoubleLeft(t, (int) (r[rs(op)] + (short) op));
                        break;
                    }
                case 27:
                    {
                        int t = rt(op);
                        loadDoubleRight(t, (int) (r[rs(op)] + (short) op));
                        break;
                    }
                case 32:
                    {
                        int t = rt(op);
                        setRegister(t, (byte) read8((int) (r[rs(op)] + (short) op)));
                        break;
                    }
                case 33:
                    {
                        int t = rt(op);
                        setRegister(t, (short) read16((int) (r[rs(op)] + (short) op)));
                        break;
                    }
                case 34:
                    {
                        int t = rt(op);
                        loadWordLeft(t, (int) (r[rs(op)] + (short) op));
                        break;
                    }
                case 35:
                    {
                        int t = rt(op);
                        setRegister(t, sx32(read32((int) (r[rs(op)] + (short) op))));
                        break;
                    }
                case 36:
                    {
                        int t = rt(op);
                        setRegister(t, read8((int) (r[rs(op)] + (short) op)));
                        break;
                    }
                case 37:
                    {
                        int t = rt(op);
                        setRegister(t, read16((int) (r[rs(op)] + (short) op)));
                        break;
                    }
                case 38:
                    {
                        int t = rt(op);
                        loadWordRight(t, (int) (r[rs(op)] + (short) op));
                        break;
                    }
                case 39:
                    {
                        int t = rt(op);
                        setRegister(t, u32(read32((int) (r[rs(op)] + (short) op))));
                        break;
                    }
                case 40:
                    write8((int) (r[rs(op)] + (short) op), (int) r[rt(op)]);
                    break;
                case 41:
                    write16((int) (r[rs(op)] + (short) op), (int) r[rt(op)]);
                    break;
                case 42:
                    storeWordLeft((int) (r[rs(op)] + (short) op), (int) r[rt(op)]);
                    break;
                case 43:
                    write32((int) (r[rs(op)] + (short) op), (int) r[rt(op)]);
                    break;
                case 44:
                    storeDoubleLeft((int) (r[rs(op)] + (short) op), r[rt(op)]);
                    break;
                case 45:
                    storeDoubleRight((int) (r[rs(op)] + (short) op), r[rt(op)]);
                    break;
                case 46:
                    storeWordRight((int) (r[rs(op)] + (short) op), (int) r[rt(op)]);
                    break;
                case 47:
                    break; // CACHE: interpreter has coherent memory
                case 48:
                    {
                        int t = rt(op);
                        setRegister(t, sx32(read32((int) (r[rs(op)] + (short) op))));
                        llbit = true;
                        break;
                    } // LL
                case 49:
                    {
                        int t = rt(op);
                        setFprWord(t, read32((int) (r[rs(op)] + (short) op)), false);
                        break;
                    }
                case 53:
                    {
                        int t = rt(op);
                        setFprLong(t, read64((int) (r[rs(op)] + (short) op)));
                        break;
                    }
                case 55:
                    {
                        int t = rt(op);
                        setRegister(t, read64((int) (r[rs(op)] + (short) op)));
                        break;
                    }
                case 56:
                    {
                        int t = rt(op);
                        if (llbit) {
                            write32((int) (r[rs(op)] + (short) op), (int) r[t]);
                            llbit = false;
                            setRegister(t, 1);
                        } else setRegister(t, 0);
                        break;
                    } // SC
                case 57:
                    {
                        int t = rt(op);
                        write32((int) (r[rs(op)] + (short) op), getFprWord(t));
                        break;
                    }
                case 61:
                    {
                        int t = rt(op);
                        write64((int) (r[rs(op)] + (short) op), getFprLong(t));
                        break;
                    }
                case 63:
                    write64((int) (r[rs(op)] + (short) op), r[rt(op)]);
                    break;
                default:
                    unsupported(at, op);
                    break;
            }
            clockCPU();
            if (idleFastForward && currentInDelaySlot && op == 0 && machine != null) {
                int loop = mem.read32(pc);
                if (isIdleLoopBranch(pc, loop)) fastForwardIdle();
            }
        } catch (TLBFault fault) {
            clockCPU();
        }
    }

    private void clockCPU() {
        cycles++;
        if (machine != null) machine.cycleCPU();
        else if (cycleDevice != null) cycleDevice.cycle();
    }

    private boolean isIdleLoopBranch(int address, int op) {
        int primary = op >>> 26;
        if (primary == 2) return ((address & 0xf0000000) | ((op & 0x03ffffff) << 2)) == address;
        return primary == 4 && rs(op) == rt(op) && address + 4 + ((short) op << 2) == address;
    }

    private void fastForwardIdle() {
        if (mem.isInterruptPending()) return;
        int skipped = machine.fastForwardIdle(cyclesUntilCompare());
        if (skipped <= 0) return;
        advanceCpuCounters(skipped);
        if ((skipped & 1) != 0) {
            int loopPC = pc;
            pc = nextPC;
            nextPC = loopPC;
            delaySlot = true;
        }
    }

    private int cyclesUntilCompare() {
        long delta = (cop0[11] - cop0[9]) & 0xffffffffL;
        return delta == 0
                ? Integer.MAX_VALUE
                : (int) Math.min(Integer.MAX_VALUE, delta * 2L - (countDivider == 1 ? 1 : 0));
    }

    private void advanceCpuCounters(int skipped) {
        long delta = (cop0[11] - cop0[9]) & 0xffffffffL;
        long increments = (skipped + (countDivider == 1 ? 1 : 0)) / 2L;
        cop0[9] += (int) increments;
        countDivider ^= skipped & 1;
        cycles += skipped;
        randomPending += skipped;
        if (delta != 0 && increments >= delta) cop0[13] |= 0x8000;
    }

    /** Opcode 1 contains both branches and immediate traps, plus reserved encodings. */
    private void regimm(int op, int at) {
        int kind = rt(op), imm = (short) op;
        long value = r[rs(op)];
        boolean trap;
        switch (kind) {
            case 0:
            case 1:
            case 2:
            case 3:
            case 16:
            case 17:
            case 18:
            case 19:
                {
                    boolean take = (kind & 1) == 0 ? value < 0 : value >= 0;
                    if ((kind & 16) != 0) link(31, at);
                    if ((kind & 2) != 0) branchLikely(take, imm, at);
                    else branch(take, imm, at);
                    return;
                }
            case 8:
                trap = value >= imm;
                break; // TGEI
            case 9:
                trap = Long.compareUnsigned(value, (long) imm) >= 0;
                break; // TGEIU
            case 10:
                trap = value < imm;
                break; // TLTI
            case 11:
                trap = Long.compareUnsigned(value, (long) imm) < 0;
                break; // TLTIU
            case 12:
                trap = value == imm;
                break; // TEQI
            case 14:
                trap = value != imm;
                break; // TNEI
            default:
                unsupported(at, op);
                exception(10, at);
                return;
        }
        // Unsigned traps also compare a sign-extended immediate. No trap
        // instruction creates a new delay slot or writes the link register.
        if (trap) exception(13, at);
    }

    private void special(int op, int at) {
        if (op == 0) return;
        switch (op & 63) {
            case 0:
                setRegister(rd(op), sx32((int) r[rt(op)] << ((op >>> 6) & 31)));
                break;
            case 2:
                setRegister(rd(op), sx32((int) r[rt(op)] >>> ((op >>> 6) & 31)));
                break;
            case 3:
                setRegister(rd(op), sx32((int) r[rt(op)] >> ((op >>> 6) & 31)));
                break;
            case 4:
                setRegister(rd(op), sx32((int) r[rt(op)] << ((int) r[rs(op)] & 31)));
                break;
            case 6:
                setRegister(rd(op), sx32((int) r[rt(op)] >>> ((int) r[rs(op)] & 31)));
                break;
            case 7:
                setRegister(rd(op), sx32((int) r[rt(op)] >> ((int) r[rs(op)] & 31)));
                break;
            case 20:
                setRegister(rd(op), r[rt(op)] << ((int) r[rs(op)] & 63));
                break;
            case 22:
                setRegister(rd(op), r[rt(op)] >>> ((int) r[rs(op)] & 63));
                break;
            case 23:
                setRegister(rd(op), r[rt(op)] >> ((int) r[rs(op)] & 63));
                break;
            case 8:
                delaySlot = true;
                nextPC = (int) r[rs(op)];
                break;
            case 9:
                {
                    int target = (int) r[rs(op)];
                    delaySlot = true;
                    link(rd(op), at);
                    nextPC = target;
                    break;
                }
            case 12:
                exception(8, at);
                break;
            case 13:
                exception(9, at);
                break;
            case 15:
                break;
            case 16:
                setRegister(rd(op), hi);
                break;
            case 17:
                hi = r[rs(op)];
                break;
            case 18:
                setRegister(rd(op), lo);
                break;
            case 19:
                lo = r[rs(op)];
                break;
            case 24:
                {
                    long a = r[rs(op)], b = r[rt(op)], p = (long) (int) a * (int) b;
                    lo = sx32((int) p);
                    hi = sx32((int) (p >> 32));
                    break;
                }
            case 25:
                {
                    long p = u32((int) r[rs(op)]) * u32((int) r[rt(op)]);
                    lo = sx32((int) p);
                    hi = sx32((int) (p >>> 32));
                    break;
                }
            case 26:
                {
                    long a = r[rs(op)], b = r[rt(op)];
                    if ((int) b != 0) {
                        lo = sx32((int) a / (int) b);
                        hi = sx32((int) a % (int) b);
                    }
                    break;
                }
            case 27:
                {
                    long a = r[rs(op)], b = r[rt(op)];
                    if ((int) b != 0) {
                        lo = sx32((int) (u32((int) a) / u32((int) b)));
                        hi = sx32((int) (u32((int) a) % u32((int) b)));
                    }
                    break;
                }
            case 28:
                {
                    long a = r[rs(op)], b = r[rt(op)];
                    lo = a * b;
                    hi = multiplyHighSigned(a, b);
                    break;
                }
            case 29:
                {
                    long a = r[rs(op)], b = r[rt(op)];
                    lo = a * b;
                    hi = multiplyHighSigned(a, b) + ((a < 0) ? b : 0) + ((b < 0) ? a : 0);
                    break;
                }
            case 30:
                {
                    long a = r[rs(op)], b = r[rt(op)];
                    if (b != 0) {
                        lo = a / b;
                        hi = a % b;
                    }
                    break;
                }
            case 31:
                {
                    long a = r[rs(op)], b = r[rt(op)];
                    if (b != 0) {
                        lo = Long.divideUnsigned(a, b);
                        hi = Long.remainderUnsigned(a, b);
                    }
                    break;
                }
            case 32:
            case 33:
                setRegister(rd(op), sx32((int) r[rs(op)] + (int) r[rt(op)]));
                break;
            case 34:
            case 35:
                setRegister(rd(op), sx32((int) r[rs(op)] - (int) r[rt(op)]));
                break;
            case 36:
                setRegister(rd(op), r[rs(op)] & r[rt(op)]);
                break;
            case 37:
                setRegister(rd(op), r[rs(op)] | r[rt(op)]);
                break;
            case 38:
                setRegister(rd(op), r[rs(op)] ^ r[rt(op)]);
                break;
            case 39:
                setRegister(rd(op), ~(r[rs(op)] | r[rt(op)]));
                break;
            case 42:
                setRegister(rd(op), r[rs(op)] < r[rt(op)] ? 1 : 0);
                break;
            case 43:
                setRegister(rd(op), Long.compareUnsigned(r[rs(op)], r[rt(op)]) < 0 ? 1 : 0);
                break;
            case 44:
            case 45:
                setRegister(rd(op), r[rs(op)] + r[rt(op)]);
                break;
            case 46:
            case 47:
                setRegister(rd(op), r[rs(op)] - r[rt(op)]);
                break;
            case 56:
                setRegister(rd(op), r[rt(op)] << ((op >>> 6) & 31));
                break;
            case 58:
                setRegister(rd(op), r[rt(op)] >>> ((op >>> 6) & 31));
                break;
            case 59:
                setRegister(rd(op), r[rt(op)] >> ((op >>> 6) & 31));
                break;
            case 60:
                setRegister(rd(op), r[rt(op)] << (((op >>> 6) & 31) + 32));
                break;
            case 62:
                setRegister(rd(op), r[rt(op)] >>> (((op >>> 6) & 31) + 32));
                break;
            case 63:
                setRegister(rd(op), r[rt(op)] >> (((op >>> 6) & 31) + 32));
                break;
            default:
                unsupported(at, op);
                break;
        }
    }

    private void syncRandom() {
        if (randomPending == 0) return;
        int wired = cop0[6] & 31, range = 32 - wired;
        if (range > 0) {
            long moved = (31 - (cop0[1] & 31) + randomPending) % range;
            cop0[1] = 31 - (int) moved;
        }
        randomPending = 0;
    }

    private int exceptionVector(int offset) {
        return (cop0[12] & 0x00400000) == 0 ? 0x80000000 + offset : 0xbfc00200 + offset;
    }

    private void captureFirstException(int code, int at, int badVAddr) {
        if (exceptionCount != 0) return;
        firstExceptionCode = code;
        firstExceptionAddress = at;
        firstExceptionBadVAddr = badVAddr;
        System.arraycopy(r, 0, firstExceptionRegisters, 0, 32);
        System.arraycopy(tlbPageMask, 0, firstExceptionTlbPageMask, 0, 32);
        System.arraycopy(tlbEntryHi, 0, firstExceptionTlbEntryHi, 0, 32);
        System.arraycopy(tlbLo0, 0, firstExceptionTlbLo0, 0, 32);
        System.arraycopy(tlbLo1, 0, firstExceptionTlbLo1, 0, 32);
        if (traceInstructions)
            for (int i = 0; i < 128; i++) {
                int q = (tracePosition + i) & 127;
                firstExceptionTracePC[i] = tracePC[q];
                firstExceptionTraceOpcode[i] = traceOpcode[q];
            }
    }

    private void exception(int code, int at) {
        captureFirstException(code, at, 0);
        exceptionCount++;
        lastExceptionCode = code;
        lastExceptionAddress = at;
        if ((cop0[12] & 2) == 0) {
            cop0[14] = currentInDelaySlot ? at - 4 : at;
            cop0[13] =
                    (cop0[13] & ~0x8000007c) | (code << 2) | (currentInDelaySlot ? 0x80000000 : 0);
        } else cop0[13] = (cop0[13] & ~0x7c) | (code << 2);
        cop0[12] |= 2;
        llbit = false;
        pc = exceptionVector(0x180);
        nextPC = pc + 4;
        delaySlot = currentInDelaySlot = false;
    }

    private void unsupported(int at, int opcode) {
        if (unsupportedCount == 0) {
            firstUnsupportedPC = at;
            firstUnsupportedOpcode = opcode;
        }
        unsupportedCount++;
        lastUnsupportedPC = at;
        lastUnsupportedOpcode = opcode;
    }
    // Cache successful 4 KiB translations only. Separate load/store entries
    // preserve modified exceptions. Larger mappings still use the full TLB on miss.
    private final int[] pageKeys = new int[128], pageBases = new int[128];

    private int translate(int virtual, boolean store) {
        long u = virtual & 0xffffffffL;
        if (u >= 0x80000000L && u < 0xc0000000L) return virtual & 0x1fffffff;
        int asid = cop0[10] & 255;
        int slot = ((virtual >>> 12) & 63) + (store ? 64 : 0);
        int key = (virtual & ~4095) | 0x100 | asid;
        if (pageKeys[slot] == key) return pageBases[slot] | (virtual & 4095);
        for (int i = 0; i < 32; i++) {
            int mask = tlbPageMask[i] | 0x1fff, hi = tlbEntryHi[i];
            if (((virtual ^ hi) & ~mask) != 0) continue;
            if ((hi & 255) != asid && (tlbLo0[i] & tlbLo1[i] & 1) == 0) continue;
            int pageSize = (mask + 1) >>> 1, lo = (virtual & pageSize) != 0 ? tlbLo1[i] : tlbLo0[i];
            if ((lo & 2) == 0) tlbException(virtual, store, false, false);
            if (store && (lo & 4) == 0) tlbException(virtual, true, true, false);
            int physical = ((lo >>> 6) << 12) | (virtual & (pageSize - 1));
            pageBases[slot] = physical & ~4095;
            pageKeys[slot] = key;
            return physical;
        }
        tlbException(virtual, store, false, true);
        return 0;
    }

    private void tlbException(int address, boolean store, boolean modified, boolean refill) {
        boolean exl = (cop0[12] & 2) != 0;
        int code = modified ? 1 : (store ? 3 : 2);
        captureFirstException(code, currentInstructionPC, address);
        exceptionCount++;
        lastExceptionCode = code;
        lastExceptionAddress = currentInstructionPC;
        cop0[8] = address;
        cop0[4] = (cop0[4] & 0xff80000f) | ((address >>> 9) & 0x007ffff0);
        cop0[10] = (cop0[10] & 255) | (address & 0xffffe000);
        if (!exl) {
            cop0[14] = currentInDelaySlot ? currentInstructionPC - 4 : currentInstructionPC;
            cop0[13] =
                    (cop0[13] & ~0x8000007c) | (code << 2) | (currentInDelaySlot ? 0x80000000 : 0);
        } else cop0[13] = (cop0[13] & ~0x7c) | (code << 2);
        cop0[12] |= 2;
        llbit = false;
        pc = exceptionVector(exl || modified || !refill ? 0x180 : 0);
        nextPC = pc + 4;
        delaySlot = currentInDelaySlot = false;
        throw TLB_FAULT;
    }

    private int physicalAddress(int a, boolean store) {
        return (a >>> 30) == 2 ? a & 0x1fffffff : translate(a, store);
    }

    private int ram32(int p) {
        return ((rdram[p] & 255) << 24)
                | ((rdram[p + 1] & 255) << 16)
                | ((rdram[p + 2] & 255) << 8)
                | (rdram[p + 3] & 255);
    }

    private int fetch32(int a) {
        int p = physicalAddress(a, false);
        boardMemoryAccess(p, false);
        return p >= 0 && p <= rdram.length - 4 ? ram32(p) : mem.read32(p);
    }

    private int read8(int a) {
        int p = physicalAddress(a, false);
        boardMemoryAccess(p, false);
        return p >= 0 && p < rdram.length ? rdram[p] & 255 : mem.readByte(p);
    }

    private int read16(int a) {
        int p = physicalAddress(a, false);
        boardMemoryAccess(p, false);
        return p >= 0 && p <= rdram.length - 2
                ? ((rdram[p] & 255) << 8) | (rdram[p + 1] & 255)
                : mem.read16(p);
    }

    private int read32(int a) {
        int p = physicalAddress(a, false);
        boardMemoryAccess(p, false);
        return p >= 0 && p <= rdram.length - 4 ? ram32(p) : mem.read32(p);
    }

    private long read64(int a) {
        int p = physicalAddress(a, false);
        boardMemoryAccess(p, false);
        if (p >= 0 && p <= rdram.length - 8) {
            long
                    hi =
                            ((rdram[p] & 255L) << 24)
                                    | ((rdram[p + 1] & 255L) << 16)
                                    | ((rdram[p + 2] & 255L) << 8)
                                    | (rdram[p + 3] & 255L),
                    lo =
                            ((rdram[p + 4] & 255L) << 24)
                                    | ((rdram[p + 5] & 255L) << 16)
                                    | ((rdram[p + 6] & 255L) << 8)
                                    | (rdram[p + 7] & 255L);
            return (hi << 32) | lo;
        }
        return mem.read64(p);
    }

    private void write8(int a, int v) {
        int p = physicalAddress(a, true);
        boardMemoryAccess(p, true);
        mem.writeByte(p, v);
    }

    private void write16(int a, int v) {
        int p = physicalAddress(a, true);
        boardMemoryAccess(p, true);
        mem.write16(p, v);
    }

    private void write32(int a, int v) {
        int p = physicalAddress(a, true);
        boardMemoryAccess(p, true);
        mem.write32(p, v);
    }

    private void write64(int a, long v) {
        int p = physicalAddress(a, true);
        boardMemoryAccess(p, true);
        mem.write64(p, v);
    }

    private static long below(int bits) {
        return bits <= 0 ? 0 : bits >= 64 ? -1L : (1L << bits) - 1;
    }

    private void loadWordLeft(int t, int address) {
        int n = address & 3, shift = n * 8, word = read32(address & ~3);
        int mask = (int) below(shift);
        setRegister(t, sx32(((int) getRegister(t) & mask) | (word << shift)));
    }

    private void loadWordRight(int t, int address) {
        int n = address & 3, shift = (3 - n) * 8, word = read32(address & ~3);
        int mask = n == 3 ? 0 : (int) ~below(8 * (n + 1));
        setRegister(t, sx32(((int) getRegister(t) & mask) | (word >>> shift)));
    }

    private void loadDoubleLeft(int t, int address) {
        int n = address & 7, shift = n * 8;
        long word = read64(address & ~7);
        setRegister(t, (getRegister(t) & below(shift)) | (word << shift));
    }

    private void loadDoubleRight(int t, int address) {
        int n = address & 7, shift = (7 - n) * 8;
        long mask = n == 7 ? 0 : ~below(8 * (n + 1));
        setRegister(t, (getRegister(t) & mask) | (wordUnsignedRight(read64(address & ~7), shift)));
    }

    private static long wordUnsignedRight(long value, int shift) {
        return shift == 0 ? value : value >>> shift;
    }

    private void storeWordLeft(int address, int value) {
        int n = address & 3,
                shift = n * 8,
                base = address & ~3,
                old = read32(base),
                mask = n == 0 ? -1 : (int) below(8 * (4 - n));
        write32(base, (old & ~mask) | ((value >>> shift) & mask));
    }

    private void storeWordRight(int address, int value) {
        int n = address & 3,
                shift = (3 - n) * 8,
                base = address & ~3,
                old = read32(base),
                mask = (int) ~below(shift);
        write32(base, (old & ~mask) | ((value << shift) & mask));
    }

    private void storeDoubleLeft(int address, long value) {
        int n = address & 7, shift = n * 8, base = address & ~7;
        long mask = n == 0 ? -1L : below(8 * (8 - n)), old = read64(base);
        write64(base, (old & ~mask) | ((value >>> shift) & mask));
    }

    private void storeDoubleRight(int address, long value) {
        int n = address & 7, shift = (7 - n) * 8, base = address & ~7;
        long mask = ~below(shift), old = read64(base);
        write64(base, (old & ~mask) | ((value << shift) & mask));
    }

    private void cop0(int op, int t, int d) {
        int sub = (op >>> 21) & 31;
        if (sub == 0) {
            if (d == 1) syncRandom();
            setRegister(t, sx32(cop0[d]));
        } else if (sub == 1) {
            if (d == 1) syncRandom();
            setRegister(t, cop0[d] & 0xffffffffL);
        } else if (sub == 4) {
            if (d == 6) syncRandom();
            cop0[d] = (int) getRegister(t);
            if (d == 11) cop0[13] &= ~0x8000;
        } else if (sub == 5) {
            if (d == 6) syncRandom();
            cop0[d] = (int) getRegister(t);
        } else if (sub == 16) {
            switch (op & 63) {
                case 1:
                    tlbRead();
                    break;
                case 2:
                    tlbWrite(cop0[0] & 31);
                    break;
                case 6:
                    syncRandom();
                    tlbWrite(cop0[1] & 31);
                    break;
                case 8:
                    tlbProbe();
                    break;
                case 24:
                    if ((cop0[12] & 4) != 0) {
                        pc = cop0[30];
                        cop0[12] &= ~4;
                    } else {
                        pc = cop0[14];
                        cop0[12] &= ~2;
                    }
                    nextPC = pc + 4;
                    delaySlot = currentInDelaySlot = llbit = false;
                    break;
                default:
                    break;
            }
        }
    }

    private void tlbWrite(int i) {
        java.util.Arrays.fill(pageKeys, 0);
        tlbPageMask[i] = cop0[5] & 0x01ffe000;
        tlbEntryHi[i] = cop0[10];
        tlbLo0[i] = cop0[2] & 0x3fffffff;
        tlbLo1[i] = cop0[3] & 0x3fffffff;
    }

    private void tlbRead() {
        int i = cop0[0] & 31;
        cop0[5] = tlbPageMask[i];
        cop0[10] = tlbEntryHi[i];
        cop0[2] = tlbLo0[i];
        cop0[3] = tlbLo1[i];
    }

    private void tlbProbe() {
        int asid = cop0[10] & 255;
        cop0[0] = 0x80000000;
        for (int i = 0; i < 32; i++) {
            int mask = tlbPageMask[i] | 0x1fff;
            if ((cop0[10] & ~mask) == (tlbEntryHi[i] & ~mask)
                    && (((tlbLo0[i] & tlbLo1[i] & 1) != 0) || ((tlbEntryHi[i] & 255) == asid))) {
                cop0[0] = i;
                break;
            }
        }
    }

    private boolean fpr64Mode() {
        return (cop0[12] & 0x04000000) != 0;
    }

    private int getFprWord(int index) {
        return (int) fpr[index & 31];
    }

    private void setFprWord(int index, int value, boolean clearHigh) {
        index &= 31;
        if (fpr64Mode())
            fpr[index] = (clearHigh ? 0 : fpr[index] & 0xffffffff00000000L) | (value & 0xffffffffL);
        else fpr[index] = value & 0xffffffffL;
    }

    private long getFprLong(int index) {
        index &= 31;
        if (fpr64Mode()) return fpr[index];
        int even = index & ~1;
        return ((fpr[even + 1] & 0xffffffffL) << 32) | (fpr[even] & 0xffffffffL);
    }

    private void setFprLong(int index, long value) {
        index &= 31;
        if (fpr64Mode()) fpr[index] = value;
        else {
            int even = index & ~1;
            fpr[even] = value & 0xffffffffL;
            fpr[even + 1] = (value >>> 32) & 0xffffffffL;
        }
    }

    private static long rounded(double value, int mode) {
        switch (mode) {
            case 0:
                return (long) Math.rint(value);
            case 1:
                return (long) value;
            case 2:
                return (long) Math.ceil(value);
            default:
                return (long) Math.floor(value);
        }
    }

    private void unsupportedCop1(int at, int op) {
        cop1UnsupportedCount++;
        lastCop1UnsupportedPC = at;
        lastCop1UnsupportedOpcode = op;
    }

    private void cop1(int op, int at, int t, int d) {
        int fmt = (op >>> 21) & 31, fs = (op >>> 11) & 31, fd = (op >>> 6) & 31, fn = op & 63;
        if (fmt == 0) {
            setRegister(t, sx32(getFprWord(d)));
            return;
        }
        if (fmt == 1) {
            setRegister(t, getFprLong(d));
            return;
        }
        if (fmt == 2) {
            setRegister(t, sx32(fcsr));
            return;
        }
        if (fmt == 4) {
            setFprWord(d, (int) getRegister(t), false);
            return;
        }
        if (fmt == 5) {
            setFprLong(d, getRegister(t));
            return;
        }
        if (fmt == 6) {
            fcsr = (int) getRegister(t);
            return;
        }
        if (fmt == 8) {
            boolean cond = (fcsr & 0x00800000) != 0, want = (t & 1) != 0, likely = (t & 2) != 0;
            if (likely) branchLikely(cond == want, (short) op, at);
            else branch(cond == want, (short) op, at);
            return;
        }
        if (fmt == 20 || fmt == 21) {
            long integer = fmt == 20 ? (int) getFprWord(fs) : getFprLong(fs);
            if (fn == 32) setFprWord(fd, Float.floatToRawIntBits((float) integer), true);
            else if (fn == 33) setFprLong(fd, Double.doubleToRawLongBits((double) integer));
            else unsupportedCop1(at, op);
            return;
        }
        boolean single = fmt == 16;
        if (!single && fmt != 17) {
            unsupportedCop1(at, op);
            return;
        }
        if (single && fn <= 7) {
            int rawA = getFprWord(fs), rawB = getFprWord(t), rawResult;
            float fa = Float.intBitsToFloat(rawA), fb = Float.intBitsToFloat(rawB);
            switch (fn) {
                case 0:
                    rawResult = Float.floatToRawIntBits(fa + fb);
                    break;
                case 1:
                    rawResult = Float.floatToRawIntBits(fa - fb);
                    break;
                case 2:
                    rawResult = Float.floatToRawIntBits(fa * fb);
                    break;
                case 3:
                    rawResult = Float.floatToRawIntBits(fa / fb);
                    break;
                case 4:
                    rawResult = Float.floatToRawIntBits((float) Math.sqrt(fa));
                    break;
                case 5:
                    rawResult = rawA & 0x7fffffff;
                    break;
                case 6:
                    rawResult = rawA;
                    break;
                default:
                    rawResult = rawA ^ 0x80000000;
                    break;
            }
            setFprWord(fd, rawResult, true);
            return;
        }
        double a =
                single
                        ? Float.intBitsToFloat(getFprWord(fs))
                        : Double.longBitsToDouble(getFprLong(fs));
        double b =
                single
                        ? Float.intBitsToFloat(getFprWord(t))
                        : Double.longBitsToDouble(getFprLong(t));
        double z = 0;
        switch (fn) {
            case 0:
                z = a + b;
                break;
            case 1:
                z = a - b;
                break;
            case 2:
                z = a * b;
                break;
            case 3:
                z = a / b;
                break;
            case 4:
                z = Math.sqrt(a);
                break;
            case 5:
                z = Math.abs(a);
                break;
            case 6:
                z = a;
                break;
            case 7:
                z = -a;
                break;
            case 8:
            case 9:
            case 10:
            case 11:
                setFprLong(fd, rounded(a, fn - 8));
                return;
            case 12:
            case 13:
            case 14:
            case 15:
                setFprWord(fd, (int) rounded(a, fn - 12), true);
                return;
            case 32:
                setFprWord(fd, Float.floatToRawIntBits((float) a), true);
                return;
            case 33:
                setFprLong(fd, Double.doubleToRawLongBits(a));
                return;
            case 36:
                setFprWord(fd, (int) rounded(a, fcsr & 3), true);
                return;
            case 37:
                setFprLong(fd, rounded(a, fcsr & 3));
                return;
            default:
                if ((fn & 0x30) == 0x30) {
                    boolean unordered = Double.isNaN(a) || Double.isNaN(b),
                            less = a < b,
                            equal = a == b;
                    boolean c =
                            ((fn & 1) != 0 && unordered)
                                    || ((fn & 2) != 0 && equal)
                                    || ((fn & 4) != 0 && less);
                    if (c) fcsr |= 0x00800000;
                    else fcsr &= ~0x00800000;
                    return;
                }
                unsupportedCop1(at, op);
                return;
        }
        if (single) setFprWord(fd, Float.floatToRawIntBits((float) z), true);
        else setFprLong(fd, Double.doubleToRawLongBits(z));
    }

    @Override
    public void stepOver() {
        step();
    }

    @Override
    public int getProgramCounter() {
        return pc;
    }

    @Override
    public String getState() {
        return String.format("PC=%08X HI=%016X LO=%016X", pc, hi, lo);
    }
}
