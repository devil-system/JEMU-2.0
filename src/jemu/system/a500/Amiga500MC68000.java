/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements Amiga500 MC68000 CPU execution and machine integration for Amiga 500.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a500;

import jemu.core.cpu.Processor;
import jemu.core.device.*;

/**
 * Motorola 68000 Processor Emulation
 *
 * <p>Features: - 8 Data registers (D0-D7), 8 Address registers (A0-A7) - 16-bit external data bus,
 * 24-bit address bus - Supervisor/User mode with separate stack pointers - Full condition code
 * register (X, N, Z, V, C) - All standard 68000 addressing modes - Exception/interrupt processing
 */
class Amiga500MC68000 extends Processor {
    private static final int DEBUG_WRITE_WATCH_START =
            Integer.getInteger("jemu.amiga500.cpuWriteWatchStart", -1);
    private static final int DEBUG_WRITE_WATCH_END =
            Integer.getInteger("jemu.amiga500.cpuWriteWatchEnd", -1);
    /*
     * Diagnostic A/B switch.  It retains the predecessor's deliberately
     * overlong instruction timing only when explicitly requested, so a demo
     * regression can be classified without changing the normal A500 model.
     */
    private static final boolean LEGACY_CYCLE_TIMING =
            Boolean.getBoolean("jemu.amiga500.legacyCycleTiming");
    private static final boolean DEBUG_INTERRUPT_WATCH =
            Boolean.getBoolean("jemu.amiga500.interruptWatch");
    private static final boolean DEBUG_RTE_WATCH = Boolean.getBoolean("jemu.amiga500.rteWatch");

    public static final class BusError extends RuntimeException {
        public final int address;
        public final boolean read;
        // FIX 2.13: addressError unterscheidet 68000-Vector 0x00C (Address
        // Error, odd word/long access) von 0x008 (Bus Error, kein DTACK).
        public final boolean addressError;

        public BusError(int address) {
            this(address, true, false);
        }

        public BusError(int address, boolean read) {
            this(address, read, false);
        }

        public BusError(int address, boolean read, boolean addressError) {
            this.address = address & 0x00FFFFFF;
            this.read = read;
            this.addressError = addressError;
        }
    }

    // ========================================================================
    // Register indices
    // ========================================================================
    public static final int D0 = 0, D1 = 1, D2 = 2, D3 = 3;
    public static final int D4 = 4, D5 = 5, D6 = 6, D7 = 7;
    public static final int A0 = 8, A1 = 9, A2 = 10, A3 = 11;
    public static final int A4 = 12, A5 = 13, A6 = 14, A7 = 15;

    // ========================================================================
    // SR Flag bits
    // ========================================================================
    public static final int SR_C = 0x0001;
    public static final int SR_V = 0x0002;
    public static final int SR_Z = 0x0004;
    public static final int SR_N = 0x0008;
    public static final int SR_X = 0x0010;
    public static final int SR_CCR_MASK = 0x001F;

    public static final int SR_IPM = 0x0700;
    public static final int SR_S = 0x2000;
    public static final int SR_T = 0x8000;

    // ========================================================================
    // Exception vectors
    // ========================================================================
    public static final int VEC_RESET_SSP = 0x000;
    public static final int VEC_RESET_PC = 0x004;
    public static final int VEC_BUS_ERROR = 0x008;
    public static final int VEC_ADDRESS_ERROR = 0x00C;
    public static final int VEC_ILLEGAL = 0x010;
    public static final int VEC_DIVZERO = 0x014;
    public static final int VEC_CHK = 0x018;
    public static final int VEC_TRAPV = 0x01C;
    public static final int VEC_PRIVILEGE = 0x020;
    public static final int VEC_TRACE = 0x024;
    public static final int VEC_LINE_A = 0x028;
    public static final int VEC_LINE_F = 0x02C;
    public static final int VEC_SPURIOUS = 0x060;
    public static final int VEC_AUTOVECTOR_BASE = 0x064;
    public static final int VEC_TRAP_BASE = 0x080;

    // ========================================================================
    // Size constants
    // ========================================================================
    public static final int SIZE_BYTE = 0;
    public static final int SIZE_WORD = 1;
    public static final int SIZE_LONG = 2;

    // ========================================================================
    // Registers
    // ========================================================================
    protected int[] d = new int[8];
    protected int[] a = new int[8];
    protected int pc;
    protected int sr;
    protected int usp;
    protected int ssp;

    // ========================================================================
    // Internal state
    // ========================================================================
    protected int cl;
    protected boolean cpuStopped;
    private int lastExceptionVector = -1;
    private int lastExceptionPC = 0;
    private int currentOpcodePC = 0;
    private int currentOpcode = 0;
    // FIX 2.9: Level 7 (NMI) ist edge-triggered. Wir merken uns das zuletzt
    // gesehene Interrupt-Level, damit ein dauerhaft anliegendes Level 7
    // nicht permanent neu auslöst.
    private int lastIPL = 0;

    // ========================================================================
    // EA mode constants
    // ========================================================================
    protected static final int EA_DN = 0;
    protected static final int EA_AN = 1;
    protected static final int EA_IND = 2;
    protected static final int EA_POST = 3;
    protected static final int EA_PRE = 4;
    protected static final int EA_DISP = 5;
    protected static final int EA_IDX = 6;
    protected static final int EA_ABS = 7;

    Amiga500MC68000(long cyclesPerSecond) {
        super("Motorola 68000", cyclesPerSecond);
    }

    // ========================================================================
    // Reset
    // ========================================================================
    @Override
    public void reset() {
        super.reset();

        for (int i = 0; i < 8; i++) {
            d[i] = 0;
            a[i] = 0;
        }

        ssp = read32(VEC_RESET_SSP);
        pc = read32(VEC_RESET_PC) & 0x00FFFFFF;

        sr = SR_S | 0x0700;
        a[7] = ssp;

        usp = 0;
        cpuStopped = false;
        cl = 0;
        lastIPL = 0;
    }

    // ========================================================================
    // Big-Endian memory access
    // ========================================================================
    protected int read16(int address) {
        address &= 0x00FFFFFF;
        int hi = memory.readByte(address) & 0xFF;
        int lo = memory.readByte((address + 1) & 0x00FFFFFF) & 0xFF;
        return (hi << 8) | lo;
    }

    protected int read32(int address) {
        address &= 0x00FFFFFF;
        int b0 = memory.readByte(address) & 0xFF;
        int b1 = memory.readByte((address + 1) & 0x00FFFFFF) & 0xFF;
        int b2 = memory.readByte((address + 2) & 0x00FFFFFF) & 0xFF;
        int b3 = memory.readByte((address + 3) & 0x00FFFFFF) & 0xFF;
        return (b0 << 24) | (b1 << 16) | (b2 << 8) | b3;
    }

    protected void write16(int address, int value) {
        address &= 0x00FFFFFF;
        traceCpuWrite(address, 2, value);
        memory.writeByte(address, (value >> 8) & 0xFF);
        memory.writeByte((address + 1) & 0x00FFFFFF, value & 0xFF);
    }

    protected void write32(int address, int value) {
        address &= 0x00FFFFFF;
        traceCpuWrite(address, 4, value);
        memory.writeByte(address, (value >> 24) & 0xFF);
        memory.writeByte((address + 1) & 0x00FFFFFF, (value >> 16) & 0xFF);
        memory.writeByte((address + 2) & 0x00FFFFFF, (value >> 8) & 0xFF);
        memory.writeByte((address + 3) & 0x00FFFFFF, value & 0xFF);
    }

    @Override
    public int readByte(int address) {
        return memory.readByte(address & 0x00FFFFFF) & 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0x00FFFFFF;
        traceCpuWrite(address, 1, value);
        return memory.writeByte(address, value & 0xFF);
    }

    /**
     * Diagnostic hook for subclasses which provide a hardware-specific bus. AmigaCpu overrides word
     * and long writes to retain 68000 alignment checks, so the tracing needs to live here rather
     * than only in the generic memory implementation.
     */
    protected final void traceCpuWrite(int address, int size, int value) {
        if (DEBUG_WRITE_WATCH_START < 0 || DEBUG_WRITE_WATCH_END < 0) {
            return;
        }
        int end = (address + size - 1) & 0x00FFFFFF;
        if (address > DEBUG_WRITE_WATCH_END || end < DEBUG_WRITE_WATCH_START) {
            return;
        }
        System.out.printf(
                "[CPU-W] pc=$%06x opcode=$%04x size=%d dst=$%06x value=$%08x%n",
                currentOpcodePC & 0x00FFFFFF, currentOpcode & 0xFFFF, size, address, value);
    }

    // ========================================================================
    // Fetch
    // ========================================================================
    protected int fetchWord() {
        int val = read16(pc);
        pc = (pc + 2) & 0x00FFFFFF;
        cl += 4;
        return val;
    }

    protected int fetchLong() {
        int hi = fetchWord();
        int lo = fetchWord();
        return (hi << 16) | (lo & 0xFFFF);
    }

    // ========================================================================
    // Stack operations
    // ========================================================================
    protected void pushWord(int value) {
        a[7] -= 2;
        write16(a[7], value);
        cl += 4;
    }

    protected void pushLong(int value) {
        a[7] -= 4;
        write32(a[7], value);
        cl += 8;
    }

    protected int popWord() {
        int val = read16(a[7]);
        a[7] += 2;
        cl += 4;
        return val;
    }

    protected int popLong() {
        int val = read32(a[7]);
        a[7] += 4;
        cl += 8;
        return val;
    }

    // ========================================================================
    // SR / CCR helpers
    // ========================================================================
    protected boolean isSupervisor() {
        return (sr & SR_S) != 0;
    }

    protected void setSupervisorMode(boolean s) {
        if (s && (sr & SR_S) == 0) {
            usp = a[7];
            a[7] = ssp;
            sr |= SR_S;
        } else if (!s && (sr & SR_S) != 0) {
            ssp = a[7];
            a[7] = usp;
            sr &= ~SR_S;
        }
    }

    protected int getInterruptMask() {
        return (sr & SR_IPM) >> 8;
    }

    protected void setInterruptMask(int level) {
        sr = (sr & ~SR_IPM) | ((level & 7) << 8);
    }

    public void setSR(int value) {
        boolean wasSupervisor = isSupervisor();
        sr = value & 0xFFFF;
        boolean nowSupervisor = isSupervisor();

        if (wasSupervisor && !nowSupervisor) {
            ssp = a[7];
            a[7] = usp;
        } else if (!wasSupervisor && nowSupervisor) {
            usp = a[7];
            a[7] = ssp;
        }
    }

    protected void setCCR(int value) {
        sr = (sr & ~SR_CCR_MASK) | (value & SR_CCR_MASK);
    }

    protected boolean flagC() {
        return (sr & SR_C) != 0;
    }

    protected boolean flagV() {
        return (sr & SR_V) != 0;
    }

    protected boolean flagZ() {
        return (sr & SR_Z) != 0;
    }

    protected boolean flagN() {
        return (sr & SR_N) != 0;
    }

    protected boolean flagX() {
        return (sr & SR_X) != 0;
    }

    protected void setFlag(int flag, boolean set) {
        if (set) sr |= flag;
        else sr &= ~flag;
    }

    // ========================================================================
    // Condition code computation
    // ========================================================================
    protected void setFlagsLogical(int size, int result) {
        sr &= ~(SR_N | SR_Z | SR_V | SR_C); // V und C werden bei MOVE/AND/OR/EOR IMMER gelöscht
        int mask = sizeMask(size);
        result &= mask;
        if (result == 0) sr |= SR_Z;
        if ((result & sizeSignBit(size)) != 0) sr |= SR_N;
    }

    protected void setFlagsAdd(int size, int src, int dst, int result) {
        sr &= ~(SR_X | SR_N | SR_Z | SR_V | SR_C);
        int mask = sizeMask(size);
        int signBit = sizeSignBit(size);
        int r = result & mask;
        int s = src & mask;
        int dv = dst & mask;

        if (r == 0) sr |= SR_Z;
        if ((r & signBit) != 0) sr |= SR_N;
        if ((((s & dv) | (~r & dv) | (s & ~r)) & signBit) != 0) {
            sr |= SR_C | SR_X;
        }
        if ((((s & dv & ~r) | (~s & ~dv & r)) & signBit) != 0) {
            sr |= SR_V;
        }
    }

    protected void setFlagsSub(int size, int src, int dst, int result) {
        sr &= ~(SR_X | SR_N | SR_Z | SR_V | SR_C);
        int mask = sizeMask(size);
        int signBit = sizeSignBit(size);
        int r = result & mask;
        int s = src & mask;
        int dv = dst & mask;

        if (r == 0) sr |= SR_Z;
        if ((r & signBit) != 0) sr |= SR_N;

        // Carry/Extend: Stimmt meistens
        if (((s & ~dv) | (r & ~dv) | (s & r)) != 0
                && ((((s & ~dv) | (r & ~dv) | (s & r)) & signBit) != 0)) {
            sr |= SR_C | SR_X;
        }

        // OVERFLOW (V): Hier liegt oft der Fehler!
        // V = (SrcSign != DstSign) AND (ResultSign != DstSign)
        if ((((s ^ dv) & (r ^ dv)) & signBit) != 0) {
            sr |= SR_V;
        }
    }

    protected void setFlagsCmp(int size, int src, int dst, int result) {
        sr &= ~(SR_N | SR_Z | SR_V | SR_C);
        int mask = sizeMask(size);
        int signBit = sizeSignBit(size);
        int r = result & mask;
        int s = src & mask;
        int dv = dst & mask;

        if (r == 0) sr |= SR_Z;
        if ((r & signBit) != 0) sr |= SR_N;
        if ((((s & ~dv) | (r & ~dv) | (s & r)) & signBit) != 0) {
            sr |= SR_C;
        }
        if ((((~s & dv & ~r) | (s & ~dv & r)) & signBit) != 0) {
            sr |= SR_V;
        }
    }

    protected void setFlagsAddX(int size, int src, int dst, int result) {
        int mask = sizeMask(size);
        int signBit = sizeSignBit(size);
        int r = result & mask;
        int s = src & mask;
        int dv = dst & mask;

        sr &= ~(SR_X | SR_N | SR_V | SR_C);
        if (r != 0) sr &= ~SR_Z;
        if ((r & signBit) != 0) sr |= SR_N;
        if ((((s & dv) | (~r & dv) | (s & ~r)) & signBit) != 0) {
            sr |= SR_C | SR_X;
        }
        if ((((s & dv & ~r) | (~s & ~dv & r)) & signBit) != 0) {
            sr |= SR_V;
        }
    }

    protected void setFlagsSubX(int size, int src, int dst, int result) {
        int mask = sizeMask(size);
        int signBit = sizeSignBit(size);
        int r = result & mask;
        int s = src & mask;
        int dv = dst & mask;

        sr &= ~(SR_X | SR_N | SR_V | SR_C);
        if (r != 0) sr &= ~SR_Z;
        if ((r & signBit) != 0) sr |= SR_N;
        if ((((s & ~dv) | (r & ~dv) | (s & r)) & signBit) != 0) {
            sr |= SR_C | SR_X;
        }
        if ((((~s & dv & ~r) | (s & ~dv & r)) & signBit) != 0) {
            sr |= SR_V;
        }
    }

    // ========================================================================
    // Size helpers
    // ========================================================================
    protected int sizeMask(int size) {
        switch (size) {
            case SIZE_BYTE:
                return 0xFF;
            case SIZE_WORD:
                return 0xFFFF;
            case SIZE_LONG:
                return 0xFFFFFFFF;
            default:
                return 0xFFFFFFFF;
        }
    }

    protected int sizeSignBit(int size) {
        switch (size) {
            case SIZE_BYTE:
                return 0x80;
            case SIZE_WORD:
                return 0x8000;
            case SIZE_LONG:
                return 0x80000000;
            default:
                return 0x80000000;
        }
    }

    protected int sizeBytes(int size) {
        switch (size) {
            case SIZE_BYTE:
                return 1;
            case SIZE_WORD:
                return 2;
            case SIZE_LONG:
                return 4;
            default:
                return 2;
        }
    }

    protected int signExtendByte(int val) {
        return (byte) val;
    }

    protected int signExtendWord(int val) {
        return (short) val;
    }

    protected void setFlagsNZ(int size, int result) {
        sr &= ~(SR_N | SR_Z);
        result &= sizeMask(size);
        if (result == 0) sr |= SR_Z;
        if ((result & sizeSignBit(size)) != 0) sr |= SR_N;
    }

    protected void setFlagsShift(int size, int result, boolean c, boolean v, boolean updateX) {
        sr &= ~(SR_N | SR_Z | SR_V | SR_C);
        result &= sizeMask(size);
        if (result == 0) sr |= SR_Z;
        if ((result & sizeSignBit(size)) != 0) sr |= SR_N;
        if (v) sr |= SR_V;
        if (c) sr |= SR_C;
        if (updateX) {
            if (c) sr |= SR_X;
            else sr &= ~SR_X;
        }
    }

    // ========================================================================
    // Effective Address Calculation
    // ========================================================================
    private int busAddress(int address) {
        return address & 0x00FFFFFF;
    }

    protected int calcEA(int mode, int reg, int size) {
        switch (mode) {
            case EA_DN:
                return -1 - reg;

            case EA_AN:
                return -9 - reg;

            case EA_IND:
                cl += 4;
                return busAddress(a[reg]);

            case EA_POST:
                {
                    int addr = a[reg];
                    int inc = sizeBytes(size);
                    if (inc == 1 && reg == 7) inc = 2;
                    a[reg] += inc;
                    cl += 4;
                    return busAddress(addr);
                }

            case EA_PRE:
                {
                    int dec = sizeBytes(size);
                    if (dec == 1 && reg == 7) dec = 2;
                    a[reg] -= dec;
                    cl += 6;
                    return busAddress(a[reg]);
                }

            case EA_DISP:
                {
                    int disp = signExtendWord(fetchWord());
                    cl += 4;
                    return busAddress(a[reg] + disp);
                }

            case EA_IDX:
                {
                    int ext = fetchWord();
                    int disp = signExtendByte(ext & 0xFF);
                    int xn = (ext >> 12) & 7;
                    boolean isAddr = (ext & 0x8000) != 0;
                    boolean isLong = (ext & 0x0800) != 0;
                    int xval = isAddr ? a[xn] : d[xn];
                    if (!isLong) xval = signExtendWord(xval);
                    cl += 6;
                    return busAddress(a[reg] + disp + xval);
                }

            case EA_ABS:
                {
                    switch (reg) {
                        case 0:
                            {
                                int addr = signExtendWord(fetchWord());
                                cl += 4;
                                return busAddress(addr);
                            }
                        case 1:
                            {
                                int addr = fetchLong();
                                cl += 4;
                                return busAddress(addr);
                            }
                        case 2:
                            {
                                int base = pc;
                                int disp = signExtendWord(fetchWord());
                                cl += 4;
                                return busAddress(base + disp);
                            }
                        case 3:
                            {
                                int base = pc;
                                int ext = fetchWord();
                                int disp = signExtendByte(ext & 0xFF);
                                int xn = (ext >> 12) & 7;
                                boolean isAddr = (ext & 0x8000) != 0;
                                boolean isLong = (ext & 0x0800) != 0;
                                int xval = isAddr ? a[xn] : d[xn];
                                if (!isLong) xval = signExtendWord(xval);
                                cl += 6;
                                return busAddress(base + disp + xval);
                            }
                        case 4:
                            {
                                int addr = pc;
                                if (size == SIZE_LONG) {
                                    fetchLong();
                                } else {
                                    fetchWord();
                                }
                                return addr;
                            }
                        default:
                            return 0;
                    }
                }

            default:
                return 0;
        }
    }

    protected int calcEAAddressValue(int mode, int reg, int size) {
        switch (mode) {
            case EA_DN:
                return d[reg];

            case EA_AN:
                return a[reg];

            case EA_IND:
                cl += 4;
                return a[reg];

            case EA_POST:
                {
                    int addr = a[reg];
                    int inc = sizeBytes(size);
                    if (inc == 1 && reg == 7) inc = 2;
                    a[reg] += inc;
                    cl += 4;
                    return addr;
                }

            case EA_PRE:
                {
                    int dec = sizeBytes(size);
                    if (dec == 1 && reg == 7) dec = 2;
                    a[reg] -= dec;
                    cl += 6;
                    return a[reg];
                }

            case EA_DISP:
                {
                    int disp = signExtendWord(fetchWord());
                    cl += 4;
                    return a[reg] + disp;
                }

            case EA_IDX:
                {
                    int ext = fetchWord();
                    int disp = signExtendByte(ext & 0xFF);
                    int xn = (ext >> 12) & 7;
                    boolean isAddr = (ext & 0x8000) != 0;
                    boolean isLong = (ext & 0x0800) != 0;
                    int xval = isAddr ? a[xn] : d[xn];
                    if (!isLong) xval = signExtendWord(xval);
                    cl += 6;
                    return a[reg] + disp + xval;
                }

            case EA_ABS:
                {
                    switch (reg) {
                        case 0:
                            {
                                int addr = signExtendWord(fetchWord());
                                cl += 4;
                                return addr;
                            }
                        case 1:
                            {
                                int addr = fetchLong();
                                cl += 4;
                                return addr;
                            }
                        case 2:
                            {
                                int base = pc;
                                int disp = signExtendWord(fetchWord());
                                cl += 4;
                                return base + disp;
                            }
                        case 3:
                            {
                                int base = pc;
                                int ext = fetchWord();
                                int disp = signExtendByte(ext & 0xFF);
                                int xn = (ext >> 12) & 7;
                                boolean isAddr = (ext & 0x8000) != 0;
                                boolean isLong = (ext & 0x0800) != 0;
                                int xval = isAddr ? a[xn] : d[xn];
                                if (!isLong) xval = signExtendWord(xval);
                                cl += 6;
                                return base + disp + xval;
                            }
                        case 4:
                            {
                                int addr = pc;
                                if (size == SIZE_LONG) {
                                    fetchLong();
                                } else {
                                    fetchWord();
                                }
                                return addr;
                            }
                        default:
                            return 0;
                    }
                }

            default:
                return 0;
        }
    }

    // ========================================================================
    // Read/Write through EA
    // ========================================================================
    protected int readEA(int ea, int size) {
        if (ea >= -8 && ea <= -1) {
            int reg = -1 - ea;
            return d[reg] & sizeMask(size);
        }
        if (ea >= -16 && ea <= -9) {
            int reg = -9 - ea;
            return a[reg] & sizeMask(size);
        }

        ea &= 0x00FFFFFF;
        switch (size) {
            case SIZE_BYTE:
                cl += 4;
                return readByte(ea);
            case SIZE_WORD:
                cl += 4;
                return read16(ea) & 0xFFFF;
            case SIZE_LONG:
                cl += 8;
                return read32(ea);
            default:
                return 0;
        }
    }

    protected void writeEA(int ea, int size, int value) {
        if (ea >= -8 && ea <= -1) {
            int reg = -1 - ea;
            int mask = sizeMask(size);
            d[reg] = (d[reg] & ~mask) | (value & mask);
            return;
        }
        if (ea >= -16 && ea <= -9) {
            int reg = -9 - ea;
            // FIX 2.11: Byte-Operationen auf Adress-Register sind auf dem
            // 68000 ILLEGAL (siehe M68000UM, Section 2.2, "Note 1"). Manche
            // Programmierfehler bzw. korrupte Code-Pfade triggern das; ohne
            // Trap würde nur das untere Byte von An geändert und der Code
            // läuft mit Mülladresse weiter, was zu Geistern-Hängern führt.
            if (size == SIZE_BYTE) {
                raiseException(VEC_ILLEGAL);
                return;
            }
            if (size == SIZE_LONG) {
                a[reg] = value;
            } else { // SIZE_WORD
                a[reg] = signExtendWord(value);
            }
            return;
        }

        ea &= 0x00FFFFFF;
        switch (size) {
            case SIZE_BYTE:
                writeByte(ea, value & 0xFF);
                cl += 4;
                break;
            case SIZE_WORD:
                write16(ea, value & 0xFFFF);
                cl += 4;
                break;
            case SIZE_LONG:
                write32(ea, value);
                cl += 8;
                break;
        }
    }

    protected int readOperand(int mode, int reg, int size) {
        if (mode == EA_DN) {
            return d[reg] & sizeMask(size);
        }
        if (mode == EA_AN) {
            return a[reg] & sizeMask(size);
        }
        if (mode == EA_ABS && reg == 4) {
            if (size == SIZE_LONG) {
                return fetchLong();
            } else if (size == SIZE_WORD) {
                return fetchWord();
            } else {
                return fetchWord() & 0xFF;
            }
        }
        int ea = calcEA(mode, reg, size);
        return readEA(ea, size);
    }

    // ========================================================================
    // Step / Cycle
    // ========================================================================
    @Override
    public void cycle() {
        super.cycle();
    }

    @Override
    public void step() {
        if (cpuStopped) {
            cycle(4);
            checkInterrupts();
            return;
        }

        cl = 0;
        boolean traceEnabled = (sr & SR_T) != 0;

        checkInterrupts();

        try {
            currentOpcodePC = pc & 0x00FFFFFF;
            int opcode = fetchWord();
            currentOpcode = opcode & 0xFFFF;
            executeOpcode(opcode);
        } catch (BusError e) {
            raiseBusError(e);
        }

        cycle(cl);

        if (traceEnabled && !cpuStopped) {
            raiseException(VEC_TRACE);
        }
    }

    @Override
    public void stepOver() {
        int opcode = read16(pc);

        // Check for JSR or BSR
        if ((opcode & 0xFFC0) == 0x4E80) {
            // JSR - execute and stop at return address
            step();
        } else if ((opcode & 0xFF00) == 0x6100) {
            // BSR
            int returnAddr;
            int disp8 = opcode & 0xFF;
            if (disp8 == 0) {
                returnAddr = (pc + 4) & 0x00FFFFFF;
            } else {
                returnAddr = (pc + 2) & 0x00FFFFFF;
            }
            runTo(returnAddr);
        } else {
            step();
        }
    }

    // ========================================================================
    // Interrupt checking
    // ========================================================================
    protected void checkInterrupts() {
        if (interruptPending == 0) {
            lastIPL = 0;
            return;
        }

        int level = 0;
        for (int i = 7; i >= 1; i--) {
            if ((interruptPending & (1 << i)) != 0) {
                level = i;
                break;
            }
        }

        if (level == 0) {
            lastIPL = 0;
            return;
        }

        int currentMask = getInterruptMask();

        // FIX 2.9: Level 7 (NMI) ist EDGE-triggered. Nur auf einer
        // 0→7-Flanke (bzw. <7 → 7) wirklich auslösen, sonst würde ein
        // dauerhaft gesetzter Bit 7 in interruptPending (z. B. nach Save-State-
        // Bug) die CPU permanent in den NMI-Handler springen lassen.
        boolean trigger;
        if (level == 7) {
            trigger = (lastIPL != 7);
        } else {
            trigger = level > currentMask;
        }

        lastIPL = level;

        if (trigger) {
            if (cpuStopped) cpuStopped = false;
            processInterrupt(level);
        }
    }

    protected void processInterrupt(int level) {
        int oldSR = sr;
        int interruptedPC = pc;
        // Erst Stack-Umschaltung, dann Push!
        setSupervisorMode(true);
        sr &= ~SR_T;
        setInterruptMask(level);

        // WICHTIG: Der Amiga 68000 pusht den PC, dann das SR
        pushLong(pc);
        pushWord(oldSR);

        int vectorNumber = -1;
        if (interruptDevice instanceof InterruptAcknowledgeDevice) {
            vectorNumber =
                    ((InterruptAcknowledgeDevice) interruptDevice).acknowledgeInterrupt(level);
        }

        int vector =
                vectorNumber >= 0
                        ? (vectorNumber & 0xFF) * 4
                        : VEC_AUTOVECTOR_BASE + (level - 1) * 4;
        pc = read32(vector) & 0x00FFFFFF;
        if (DEBUG_INTERRUPT_WATCH) {
            System.out.printf(
                    "[IRQ] level=%d oldpc=$%06x vector=$%03x target=$%06x " + "sr=$%04x a7=$%06x%n",
                    level, interruptedPC & 0x00FFFFFF, vector, pc, sr, a[7]);
        }
        cl += 44;
    }

    // ========================================================================
    // Exception processing
    // ========================================================================
    protected void raiseException(int vector) {
        raiseExceptionAt(vector, exceptionStackPC(vector));
    }

    private void raiseExceptionAt(int vector, int stackedPC) {
        int oldSR = sr;
        lastExceptionVector = vector;
        lastExceptionPC = stackedPC & 0x00FFFFFF;
        setSupervisorMode(true);
        sr &= ~SR_T;

        pushLong(stackedPC);
        pushWord(oldSR);

        pc = read32(vector) & 0x00FFFFFF;
        cl += 34;
    }

    // FIX 2.13: Double-Bus-Fault-Detection. Wenn beim Stack-Frame-Aufbau
    // selbst eine Bus/Address-Exception auftritt, würde der echte 68000 in
    // den HALT-State gehen (LED leuchtet permanent). Ohne Schutz hätten wir
    // hier einen StackOverflowError in Java.
    private boolean inBusErrorHandler;

    protected void raiseBusError(BusError error) {
        if (inBusErrorHandler) {
            // Double Bus Fault → CPU halten
            cpuStopped = true;
            System.err.printf(
                    "[68000] DOUBLE BUS FAULT at PC=%06X addr=%06X%n",
                    currentOpcodePC, error.address);
            inBusErrorHandler = false;
            return;
        }
        inBusErrorHandler = true;
        int oldSR = sr;
        int stackedPC = currentOpcodePC & 0x00FFFFFF;
        // FIX 2.13: korrekten Vector wählen (Address Error 0x00C vs Bus
        // Error 0x008). Format des 14-Byte-Stack-Frame ist identisch laut
        // M68000UM Section 6.3.9.1.
        int vec = error.addressError ? VEC_ADDRESS_ERROR : VEC_BUS_ERROR;
        lastExceptionVector = vec;
        lastExceptionPC = stackedPC;
        setSupervisorMode(true);
        sr &= ~SR_T;

        // Function-Code (FC2-FC0) ist hier vereinfacht: bit 0 = R/W,
        // bit 1 = Instruction/Data (immer Data hier), bit 2 = FC2 (Supervisor=1).
        int functionCode =
                (error.read ? 0x10 : 0x00)
                        | 0x02 // I/N: Data access
                        | (isSupervisor() ? 0x04 : 0x00); // Supervisor flag
        a[7] -= 14;
        try {
            write16(a[7], functionCode);
            write16(a[7] + 2, (error.address >>> 16) & 0xFFFF);
            write16(a[7] + 4, error.address & 0xFFFF);
            write16(a[7] + 6, currentOpcode);
            write16(a[7] + 8, oldSR);
            write32(a[7] + 10, stackedPC);

            pc = read32(vec) & 0x00FFFFFF;
            cl += 50;
        } catch (BusError frameError) {
            // A bus/address error while the 68000 is stacking the first one
            // is a double bus fault.  Real hardware enters HALT; it does not
            // attempt a recursive exception frame and the host emulator must
            // not lose its execution thread.
            cpuStopped = true;
            System.err.printf(
                    "[68000] DOUBLE BUS FAULT while stacking PC=%06X addr=%06X%n",
                    stackedPC, frameError.address);
        } finally {
            inBusErrorHandler = false;
        }
    }

    private int exceptionStackPC(int vector) {
        if (vector == VEC_ILLEGAL
                || vector == VEC_LINE_A
                || vector == VEC_LINE_F
                || vector == VEC_PRIVILEGE) {
            return currentOpcodePC;
        }
        return pc & 0x00FFFFFF;
    }

    protected void raiseTrap(int vector) {
        raiseException(VEC_TRAP_BASE + vector * 4);
    }

    protected void raisePrivilegeViolation() {
        raiseException(VEC_PRIVILEGE);
    }

    // ========================================================================
    // Main opcode decoder
    // ========================================================================
    protected void executeOpcode(int opcode) {
        int top4 = (opcode >> 12) & 0xF;

        switch (top4) {
            case 0x0:
                decode0(opcode);
                break;
            case 0x1:
                decodeMOVE(opcode, SIZE_BYTE);
                break;
            case 0x2:
                decodeMOVE(opcode, SIZE_LONG);
                break;
            case 0x3:
                decodeMOVE(opcode, SIZE_WORD);
                break;
            case 0x4:
                decode4(opcode);
                break;
            case 0x5:
                decode5(opcode);
                break;
            case 0x6:
                decode6(opcode);
                break;
            case 0x7:
                decodeMOVEQ(opcode);
                break;
            case 0x8:
                decode8(opcode);
                break;
            case 0x9:
                decode9(opcode);
                break;
            case 0xA:
                raiseException(VEC_LINE_A);
                break;
            case 0xB:
                decodeB(opcode);
                break;
            case 0xC:
                decodeC(opcode);
                break;
            case 0xD:
                decodeD(opcode);
                break;
            case 0xE:
                decodeE(opcode);
                break;
            case 0xF:
                raiseException(VEC_LINE_F);
                break;
        }
    }

    // ========================================================================
    // 0x0 - Bit manipulation / Immediate
    // ========================================================================
    protected void decode0(int opcode) {
        int srcMode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;

        if ((opcode & 0xF138) == 0x0108) {
            opMOVEP(opcode);
        } else if ((opcode & 0x0100) != 0) {
            int bitReg = (opcode >> 9) & 7;
            int bit = d[bitReg];

            switch ((opcode >> 6) & 3) {
                case 0:
                    opBTST(bit, srcMode, srcReg);
                    break;
                case 1:
                    opBCHG(bit, srcMode, srcReg);
                    break;
                case 2:
                    opBCLR(bit, srcMode, srcReg);
                    break;
                case 3:
                    opBSET(bit, srcMode, srcReg);
                    break;
            }
        } else if ((opcode & 0x0E00) == 0x0800) {
            int bit = fetchWord() & 0xFF;

            switch ((opcode >> 6) & 3) {
                case 0:
                    opBTST(bit, srcMode, srcReg);
                    break;
                case 1:
                    opBCHG(bit, srcMode, srcReg);
                    break;
                case 2:
                    opBCLR(bit, srcMode, srcReg);
                    break;
                case 3:
                    opBSET(bit, srcMode, srcReg);
                    break;
            }
        } else {
            int size = (opcode >> 6) & 3;
            switch ((opcode >> 9) & 7) {
                case 0:
                    opORi(size, srcMode, srcReg);
                    break;
                case 1:
                    opANDi(size, srcMode, srcReg);
                    break;
                case 2:
                    opSUBi(size, srcMode, srcReg);
                    break;
                case 3:
                    opADDi(size, srcMode, srcReg);
                    break;
                case 5:
                    opEORi(size, srcMode, srcReg);
                    break;
                case 6:
                    opCMPi(size, srcMode, srcReg);
                    break;
                default:
                    raiseException(VEC_ILLEGAL);
                    break;
            }
        }
    }

    // ========================================================================
    // MOVE instructions
    // ========================================================================
    protected void decodeMOVE(int opcode, int size) {
        int srcMode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;
        int dstReg = (opcode >> 9) & 7;
        int dstMode = (opcode >> 6) & 7;

        int value = readOperand(srcMode, srcReg, size);

        if (dstMode == EA_AN) {
            if (size == SIZE_WORD) {
                a[dstReg] = signExtendWord(value);
            } else {
                a[dstReg] = value;
            }
            cl += 4;
        } else {
            setFlagsLogical(size, value);
            int ea = calcEA(dstMode, dstReg, size);
            writeEA(ea, size, value);
        }

        // calcEA/readEA/writeEA are shared by read/modify/write operations
        // and therefore account for their bus pieces independently.  MOVE
        // has a documented combined source/destination timing matrix.  Using
        // the accumulated generic cost added the opcode fetch a second time
        // for every memory destination (for example MOVE.W D0,(A0)+ became
        // 12 clocks instead of 8) and also made MOVEA roughly twice as slow.
        cl = moveCycles(size, srcMode, srcReg, dstMode, dstReg);
    }

    private int moveCycles(int size, int srcMode, int srcReg, int dstMode, int dstReg) {
        int sourceExtra = moveSourceExtraCycles(size, srcMode, srcReg);
        if (dstMode == EA_DN || dstMode == EA_AN) {
            return 4 + sourceExtra;
        }

        boolean longSize = size == SIZE_LONG;
        int destinationBase;
        switch (dstMode) {
            case EA_IND:
            case EA_POST:
            case EA_PRE:
                destinationBase = longSize ? 12 : 8;
                break;
            case EA_DISP:
                destinationBase = longSize ? 16 : 12;
                break;
            case EA_IDX:
                destinationBase = longSize ? 18 : 14;
                break;
            case EA_ABS:
                if (dstReg == 0) destinationBase = longSize ? 16 : 12;
                else if (dstReg == 1) destinationBase = longSize ? 20 : 16;
                else return cl;
                break;
            default:
                return cl;
        }
        return destinationBase + sourceExtra;
    }

    private int moveSourceExtraCycles(int size, int srcMode, int srcReg) {
        boolean longSize = size == SIZE_LONG;
        switch (srcMode) {
            case EA_DN:
            case EA_AN:
                return 0;
            case EA_IND:
            case EA_POST:
                return longSize ? 8 : 4;
            case EA_PRE:
                return longSize ? 10 : 6;
            case EA_DISP:
                return longSize ? 12 : 8;
            case EA_IDX:
                return longSize ? 14 : 10;
            case EA_ABS:
                switch (srcReg) {
                    case 0: // absolute short
                    case 2: // PC relative with displacement
                        return longSize ? 12 : 8;
                    case 1: // absolute long
                        return longSize ? 16 : 12;
                    case 3: // PC relative with index
                        return longSize ? 14 : 10;
                    case 4: // immediate
                        return longSize ? 8 : 4;
                    default:
                        return cl;
                }
            default:
                return cl;
        }
    }

    /** 68000 total clocks for AND/OR Dn to an effective address. */
    private int logicalToEaCycles(int size, int mode, int reg) {
        boolean longSize = size == SIZE_LONG;
        if (mode == EA_DN) {
            return longSize ? 8 : 4;
        }
        switch (mode) {
            case EA_IND:
            case EA_POST:
                return longSize ? 20 : 12;
            case EA_PRE:
                return longSize ? 22 : 14;
            case EA_DISP:
                return longSize ? 24 : 16;
            case EA_IDX:
                return longSize ? 26 : 18;
            case EA_ABS:
                if (reg == 0) return longSize ? 24 : 16;
                if (reg == 1) return longSize ? 28 : 20;
                return cl;
            default:
                return cl;
        }
    }

    /** 68000 total clocks for ADDA/SUBA from an effective address. */
    private int addressArithmeticCycles(int size, int mode, int reg) {
        boolean longSize = size == SIZE_LONG;
        if (mode == EA_DN || mode == EA_AN) {
            return 8;
        }
        switch (mode) {
            case EA_IND:
            case EA_POST:
                return longSize ? 14 : 12;
            case EA_PRE:
                return longSize ? 16 : 14;
            case EA_DISP:
                return longSize ? 18 : 16;
            case EA_IDX:
                return longSize ? 20 : 18;
            case EA_ABS:
                switch (reg) {
                    case 0: // absolute short
                    case 2: // PC relative displacement
                        return longSize ? 18 : 16;
                    case 1: // absolute long
                        return longSize ? 22 : 20;
                    case 3: // PC relative indexed
                        return longSize ? 20 : 18;
                    case 4: // immediate
                        return longSize ? 16 : 12;
                    default:
                        return cl;
                }
            default:
                return cl;
        }
    }

    /** 68000 total clocks for NOT on a data register or memory EA. */
    private int unaryReadModifyWriteCycles(int size, int mode, int reg) {
        if (mode == EA_DN) {
            return size == SIZE_LONG ? 6 : 4;
        }
        return logicalToEaCycles(size, mode, reg);
    }

    // ========================================================================
    // 0x4 - Miscellaneous
    // ========================================================================
    protected void decode4(int opcode) {
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;

        if ((opcode & 0xFFC0) == 0x40C0) {
            opMOVEfromSR(mode, reg);
        } else if ((opcode & 0xFF00) == 0x4000) {
            opNEGX((opcode >> 6) & 3, mode, reg);
        } else if ((opcode & 0xFFC0) == 0x44C0) {
            opMOVEtoCCR(mode, reg);
        } else if ((opcode & 0xFF00) == 0x4400) {
            opNEG((opcode >> 6) & 3, mode, reg);
        } else if ((opcode & 0xFFC0) == 0x46C0) {
            opMOVEtoSR(mode, reg);
        } else if ((opcode & 0xFF00) == 0x4600) {
            opNOT((opcode >> 6) & 3, mode, reg);
        } else if ((opcode & 0xFFF8) == 0x4880) {
            opEXTW(reg);
        } else if ((opcode & 0xFFF8) == 0x48C0) {
            opEXTL(reg);
        } else if ((opcode & 0xFFF8) == 0x4840) {
            opSWAP(reg);
        } else if ((opcode & 0xFFC0) == 0x4840 && mode != 0) {
            opPEA(mode, reg);
        } else if ((opcode & 0xFFC0) == 0x4800) {
            opNBCD(mode, reg);
        } else if (opcode == 0x4AFC) {
            // ILLEGAL is a real two-byte 68000 instruction.  Unlike an
            // unassigned opcode (including MOVEC on a 68000), its exception
            // frame contains the address of the following instruction.
            // Rob Northen Copylock deliberately distinguishes both cases.
            raiseExceptionAt(VEC_ILLEGAL, pc & 0x00FFFFFF);
        } else if ((opcode & 0xFF00) == 0x4A00) {
            int sz = (opcode >> 6) & 3;
            if (sz == 3) {
                opTAS(mode, reg);
            } else {
                opTST(sz, mode, reg);
            }
        } else if ((opcode & 0xFF00) == 0x4200) {
            opCLR((opcode >> 6) & 3, mode, reg);
        } else if ((opcode & 0xFFF0) == 0x4E40) {
            raiseTrap(opcode & 0xF);
        } else if ((opcode & 0xFFF8) == 0x4E50) {
            opLINK(reg);
        } else if ((opcode & 0xFFF8) == 0x4E58) {
            opUNLK(reg);
        } else if ((opcode & 0xFFF8) == 0x4E60) {
            opMOVEtoUSP(reg);
        } else if ((opcode & 0xFFF8) == 0x4E68) {
            opMOVEfromUSP(reg);
        } else if (opcode == 0x4E70) {
            opRESET();
        } else if (opcode == 0x4E71) {
            opNOP();
        } else if (opcode == 0x4E72) {
            opSTOP();
        } else if (opcode == 0x4E73) {
            opRTE();
        } else if (opcode == 0x4E75) {
            opRTS();
        } else if (opcode == 0x4E76) {
            opTRAPV();
        } else if (opcode == 0x4E77) {
            opRTR();
        } else if ((opcode & 0xFFC0) == 0x4E80) {
            opJSR(mode, reg);
        } else if ((opcode & 0xFFC0) == 0x4EC0) {
            opJMP(mode, reg);
        } else if ((opcode & 0xF1C0) == 0x41C0) {
            opLEA(opcode);
        } else if ((opcode & 0xF1C0) == 0x4180) {
            opCHK(opcode);
        } else if ((opcode & 0xFB80) == 0x4880) {
            opMOVEM(opcode);
        } else {
            raiseException(VEC_ILLEGAL);
        }
    }

    // ========================================================================
    // 0x5 - ADDQ/SUBQ/Scc/DBcc
    // ========================================================================
    protected void decode5(int opcode) {
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;
        int size = (opcode >> 6) & 3;

        if (size == 3) {
            if (mode == 1) {
                opDBcc(opcode);
            } else {
                opScc(opcode, mode, reg);
            }
        } else {
            int data = (opcode >> 9) & 7;
            if (data == 0) data = 8;

            if ((opcode & 0x0100) == 0) {
                opADDQ(data, size, mode, reg);
            } else {
                opSUBQ(data, size, mode, reg);
            }
        }
    }

    // ========================================================================
    // 0x6 - Bcc / BSR / BRA
    // ========================================================================
    protected void decode6(int opcode) {
        int cond = (opcode >> 8) & 0xF;
        int disp8 = opcode & 0xFF;
        int basePC = pc; // PC after opcode word
        int offset;

        if (disp8 == 0) {
            offset = signExtendWord(fetchWord());
            // offset relative to basePC (position of extension word)
            // basePC is already after opcode, fetchWord advances past extension
            // target = basePC + offset
        } else {
            offset = signExtendByte(disp8);
            // target = basePC + offset
        }

        if (cond == 0) {
            // BRA
            pc = (basePC + offset) & 0x00FFFFFF;
            if (LEGACY_CYCLE_TIMING) cl += 10;
            else cl = 10;
            return;
        }

        if (cond == 1) {
            // BSR
            pushLong(pc);
            pc = (basePC + offset) & 0x00FFFFFF;
            if (LEGACY_CYCLE_TIMING) cl += 18;
            else cl = 18;
            return;
        }

        // Bcc
        boolean taken = testCondition(cond);
        if (taken) {
            pc = (basePC + offset) & 0x00FFFFFF;
            if (LEGACY_CYCLE_TIMING) cl += 10;
            else cl = 10;
        } else {
            if (LEGACY_CYCLE_TIMING) cl += (disp8 == 0) ? 12 : 8;
            else cl = (disp8 == 0) ? 12 : 8;
        }
    }

    // ========================================================================
    // 0x7 - MOVEQ
    // ========================================================================
    protected void decodeMOVEQ(int opcode) {
        int reg = (opcode >> 9) & 7;
        int data = signExtendByte(opcode & 0xFF);
        d[reg] = data;
        setFlagsLogical(SIZE_LONG, data);
        if (LEGACY_CYCLE_TIMING) {
            cl += 4;
        }
    }

    // ========================================================================
    // 0x8 - OR / DIVU / DIVS / SBCD
    // ========================================================================
    protected void decode8(int opcode) {
        int reg = (opcode >> 9) & 7;
        int mode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;
        int size = (opcode >> 6) & 3;

        if ((opcode & 0xF1F0) == 0x8100) {
            opSBCD(opcode);
        } else if ((opcode & 0xF1C0) == 0x80C0) {
            opDIVU(reg, mode, srcReg);
        } else if ((opcode & 0xF1C0) == 0x81C0) {
            opDIVS(reg, mode, srcReg);
        } else {
            if ((opcode & 0x0100) == 0) {
                int src = readOperand(mode, srcReg, size);
                int dst = d[reg] & sizeMask(size);
                int result = src | dst;
                setFlagsLogical(size, result);
                int mask = sizeMask(size);
                d[reg] = (d[reg] & ~mask) | (result & mask);
                // The timing table below includes the opcode fetch.  For a
                // register-direct source readOperand() adds no EA cycles, so
                // adding it here double-counted the four fetch clocks.
                if (mode == EA_DN || mode == EA_AN) cl = (size == SIZE_LONG) ? 8 : 4;
                else cl += (size == SIZE_LONG) ? 8 : 4;
                // OR.<size> (d8,An,Xn),Dn is 14/20 clocks on a 68000.  The
                // generic indexed-EA bookkeeping otherwise counts the
                // extension-word fetch and EA setup a second time (22 clocks
                // for the word form).
                if (mode == EA_IDX) {
                    cl = (size == SIZE_LONG) ? 20 : 14;
                }
            } else {
                int ea = calcEA(mode, srcReg, size);
                int src = d[reg] & sizeMask(size);
                int dst = readEA(ea, size);
                int result = src | dst;
                setFlagsLogical(size, result);
                writeEA(ea, size, result);
                cl = logicalToEaCycles(size, mode, srcReg);
            }
        }
    }

    // ========================================================================
    // 0x9 - SUB / SUBA / SUBX
    // ========================================================================
    protected void decode9(int opcode) {
        int reg = (opcode >> 9) & 7;
        int mode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;
        int size = (opcode >> 6) & 3;

        if (size == 3) {
            // SUBA
            int eaSize = ((opcode & 0x0100) != 0) ? SIZE_LONG : SIZE_WORD;
            int src = readOperand(mode, srcReg, eaSize);
            if (eaSize == SIZE_WORD) src = signExtendWord(src);
            a[reg] -= src;
            cl = addressArithmeticCycles(eaSize, mode, srcReg);
        } else if ((opcode & 0x0130) == 0x0100 && mode <= 1) {
            opSUBX(opcode);
        } else {
            if ((opcode & 0x0100) == 0) {
                // SUB <ea>,Dn
                int src = readOperand(mode, srcReg, size);
                int dst = d[reg] & sizeMask(size);
                int result = dst - src;
                setFlagsSub(size, src, dst, result);
                int mask = sizeMask(size);
                d[reg] = (d[reg] & ~mask) | (result & mask);
                if (mode == EA_DN || mode == EA_AN) cl = (size == SIZE_LONG) ? 8 : 4;
                else cl += (size == SIZE_LONG) ? 8 : 4;
            } else {
                // SUB Dn,<ea>
                int ea = calcEA(mode, srcReg, size);
                int src = d[reg] & sizeMask(size);
                int dst = readEA(ea, size);
                int result = dst - src;
                setFlagsSub(size, src, dst, result);
                writeEA(ea, size, result);
                cl = logicalToEaCycles(size, mode, srcReg);
            }
        }
    }

    // ========================================================================
    // 0xB - CMP / CMPA / CMPM / EOR
    // ========================================================================
    protected void decodeB(int opcode) {
        int reg = (opcode >> 9) & 7;
        int mode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;
        int size = (opcode >> 6) & 3;

        if (size == 3) {
            // CMPA
            int eaSize = ((opcode & 0x0100) != 0) ? SIZE_LONG : SIZE_WORD;
            int src = readOperand(mode, srcReg, eaSize);
            if (eaSize == SIZE_WORD) src = signExtendWord(src);
            int result = a[reg] - src;
            setFlagsCmp(SIZE_LONG, src, a[reg], result);
            cl += 6;
        } else if ((opcode & 0x0138) == 0x0108) {
            // CMPM
            int srcAddr = busAddress(a[srcReg]);
            int dstAddr = busAddress(a[reg]);
            int srcVal = readEA(srcAddr, size);
            int dstVal = readEA(dstAddr, size);
            int inc = sizeBytes(size);
            if (inc == 1 && srcReg == 7) inc = 2;
            a[srcReg] += inc;
            inc = sizeBytes(size);
            if (inc == 1 && reg == 7) inc = 2;
            a[reg] += inc;
            int result = dstVal - srcVal;
            setFlagsCmp(size, srcVal, dstVal, result);
            cl += (size == SIZE_LONG) ? 20 : 12;
        } else if ((opcode & 0x0100) != 0) {
            // EOR Dn,<ea>
            int ea = calcEA(mode, srcReg, size);
            int src = d[reg] & sizeMask(size);
            int dst = readEA(ea, size);
            int result = src ^ dst;
            setFlagsLogical(size, result);
            writeEA(ea, size, result);
            cl = logicalToEaCycles(size, mode, srcReg);
        } else {
            // CMP <ea>,Dn
            int src = readOperand(mode, srcReg, size);
            int dst = d[reg] & sizeMask(size);
            int result = dst - src;
            setFlagsCmp(size, src, dst, result);
            if (mode == EA_DN || mode == EA_AN) cl = (size == SIZE_LONG) ? 6 : 4;
            else cl += (size == SIZE_LONG) ? 6 : 4;
        }
    }

    // ========================================================================
    // 0xC - AND / MULU / MULS / ABCD / EXG
    // ========================================================================
    protected void decodeC(int opcode) {
        int reg = (opcode >> 9) & 7;
        int mode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;
        int size = (opcode >> 6) & 3;

        if ((opcode & 0xF1F0) == 0xC100) {
            opABCD(opcode);
        } else if ((opcode & 0xF1F8) == 0xC140) {
            // EXG Dn,Dn
            int tmp = d[reg];
            d[reg] = d[srcReg];
            d[srcReg] = tmp;
            cl = 6;
        } else if ((opcode & 0xF1F8) == 0xC148) {
            // EXG An,An
            int tmp = a[reg];
            a[reg] = a[srcReg];
            a[srcReg] = tmp;
            cl = 6;
        } else if ((opcode & 0xF1F8) == 0xC188) {
            // EXG Dn,An
            int tmp = d[reg];
            d[reg] = a[srcReg];
            a[srcReg] = tmp;
            cl = 6;
        } else if ((opcode & 0xF1C0) == 0xC0C0) {
            opMULU(reg, mode, srcReg);
        } else if ((opcode & 0xF1C0) == 0xC1C0) {
            opMULS(reg, mode, srcReg);
        } else {
            // AND
            if ((opcode & 0x0100) == 0) {
                int src = readOperand(mode, srcReg, size);
                int dst = d[reg] & sizeMask(size);
                int result = src & dst;
                setFlagsLogical(size, result);
                int mask = sizeMask(size);
                d[reg] = (d[reg] & ~mask) | (result & mask);
                if (mode == EA_DN || mode == EA_AN) cl = (size == SIZE_LONG) ? 8 : 4;
                else cl += (size == SIZE_LONG) ? 8 : 4;
            } else {
                int ea = calcEA(mode, srcReg, size);
                int src = d[reg] & sizeMask(size);
                int dst = readEA(ea, size);
                int result = src & dst;
                setFlagsLogical(size, result);
                writeEA(ea, size, result);
                cl = logicalToEaCycles(size, mode, srcReg);
            }
        }
    }

    // ========================================================================
    // 0xD - ADD / ADDA / ADDX
    // ========================================================================
    protected void decodeD(int opcode) {
        int reg = (opcode >> 9) & 7;
        int mode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;
        int size = (opcode >> 6) & 3;

        if (size == 3) {
            // ADDA
            int eaSize = ((opcode & 0x0100) != 0) ? SIZE_LONG : SIZE_WORD;
            int src = readOperand(mode, srcReg, eaSize);
            if (eaSize == SIZE_WORD) src = signExtendWord(src);
            a[reg] += src;
            cl = addressArithmeticCycles(eaSize, mode, srcReg);
        } else if ((opcode & 0x0130) == 0x0100 && mode <= 1) {
            opADDX(opcode);
        } else {
            if ((opcode & 0x0100) == 0) {
                // ADD <ea>,Dn
                int src = readOperand(mode, srcReg, size);
                int dst = d[reg] & sizeMask(size);
                int result = dst + src;
                setFlagsAdd(size, src, dst, result);
                int mask = sizeMask(size);
                d[reg] = (d[reg] & ~mask) | (result & mask);
                if (mode == EA_DN) cl = (size == SIZE_LONG) ? 8 : 4;
                else cl += (size == SIZE_LONG) ? 8 : 4;
            } else {
                // ADD Dn,<ea>
                int ea = calcEA(mode, srcReg, size);
                int src = d[reg] & sizeMask(size);
                int dst = readEA(ea, size);
                int result = dst + src;
                setFlagsAdd(size, src, dst, result);
                writeEA(ea, size, result);
                cl = logicalToEaCycles(size, mode, srcReg);
            }
        }
    }

    // ========================================================================
    // 0xE - Shift/Rotate
    // ========================================================================
    protected void decodeE(int opcode) {
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;

        if ((opcode & 0xC0) == 0xC0) {
            // Memory shift/rotate (word size only)
            int type = (opcode >> 9) & 3;
            int direction = (opcode >> 8) & 1;

            int ea = calcEA(mode, reg, SIZE_WORD);
            int val = readEA(ea, SIZE_WORD);
            int result;

            if (direction == 0) {
                result = shiftRight(type, val, 1, SIZE_WORD);
            } else {
                result = shiftLeft(type, val, 1, SIZE_WORD);
            }

            writeEA(ea, SIZE_WORD, result);
            cl += 8;
        } else {
            int count;
            int size = (opcode >> 6) & 3;
            int type = (opcode >> 3) & 3;
            int direction = (opcode >> 8) & 1;

            if ((opcode & 0x20) != 0) {
                count = d[(opcode >> 9) & 7] & 63;
            } else {
                count = (opcode >> 9) & 7;
                if (count == 0) count = 8;
            }

            int val = d[reg] & sizeMask(size);
            int result;

            if (direction == 0) {
                result = shiftRight(type, val, count, size);
            } else {
                result = shiftLeft(type, val, count, size);
            }

            int mask = sizeMask(size);
            d[reg] = (d[reg] & ~mask) | (result & mask);
            cl = 6 + 2 * count;
            if (size == SIZE_LONG) cl += 2;
        }
    }

    // ========================================================================
    // Shift/Rotate helpers
    // type: 0=AS, 1=LS, 2=ROX, 3=RO
    // ========================================================================
    protected int shiftRight(int type, int val, int count, int size) {
        int mask = sizeMask(size);
        int signBit = sizeSignBit(size);
        val &= mask;

        boolean carry = false;
        boolean overflow = false;
        boolean updateX = type != 3;
        if (count == 0) {
            updateX = false;
            if (type == 2) {
                carry = flagX();
            }
            setFlagsShift(size, val, carry, false, updateX);
            return val;
        }

        int result = val;
        int lastOut = 0;

        switch (type) {
            case 0: // ASR
                for (int i = 0; i < count; i++) {
                    lastOut = result & 1;
                    result = (result >> 1) | (result & signBit);
                    result &= mask;
                }
                carry = lastOut != 0;
                break;

            case 1: // LSR
                for (int i = 0; i < count; i++) {
                    lastOut = result & 1;
                    result = (result >>> 1) & (mask >>> 1);
                    result &= mask;
                }
                carry = lastOut != 0;
                break;

            case 2: // ROXR
                // FIX 2.6: bei modulo==0 wird X NICHT verändert (C := X laut Manual).
                int x = flagX() ? 1 : 0;
                int roxrModulo = count % (size == SIZE_LONG ? 33 : (size == SIZE_WORD ? 17 : 9));
                if (roxrModulo == 0) {
                    carry = flagX();
                    updateX = false;
                    break;
                }
                for (int i = 0; i < roxrModulo; i++) {
                    lastOut = result & 1;
                    result = ((result >>> 1) & (mask >>> 1)) | (x != 0 ? signBit : 0);
                    result &= mask;
                    x = lastOut;
                }
                carry = x != 0;
                break;

            case 3: // ROR
                int rorModulo = count & (size == SIZE_LONG ? 31 : (size == SIZE_WORD ? 15 : 7));
                for (int i = 0; i < rorModulo; i++) {
                    lastOut = result & 1;
                    result = ((result >>> 1) & (mask >>> 1)) | (lastOut != 0 ? signBit : 0);
                    result &= mask;
                }
                carry = rorModulo != 0 && lastOut != 0;
                break;
        }

        setFlagsShift(size, result, carry, overflow, updateX);
        return result & mask;
    }

    protected int shiftLeft(int type, int val, int count, int size) {
        int mask = sizeMask(size);
        int signBit = sizeSignBit(size);
        val &= mask;

        boolean carry = false;
        boolean updateX = type != 3;
        if (count == 0) {
            updateX = false;
            if (type == 2) {
                carry = flagX();
            }
            setFlagsShift(size, val, carry, false, updateX);
            return val;
        }

        int result = val;
        int lastOut = 0;
        boolean overflow = false;

        switch (type) {
            case 0: // ASL
                for (int i = 0; i < count; i++) {
                    lastOut = (result & signBit) != 0 ? 1 : 0;
                    int oldSign = result & signBit;
                    result = (result << 1) & mask;
                    if ((result & signBit) != oldSign) overflow = true;
                }
                carry = lastOut != 0;
                break;

            case 1: // LSL
                for (int i = 0; i < count; i++) {
                    lastOut = (result & signBit) != 0 ? 1 : 0;
                    result = (result << 1) & mask;
                }
                carry = lastOut != 0;
                break;

            case 2: // ROXL
                // FIX 2.6: identisch zu ROXR – Modulo-0 darf X nicht verändern.
                int x = flagX() ? 1 : 0;
                int roxlModulo = count % (size == SIZE_LONG ? 33 : (size == SIZE_WORD ? 17 : 9));
                if (roxlModulo == 0) {
                    carry = flagX();
                    updateX = false;
                    break;
                }
                for (int i = 0; i < roxlModulo; i++) {
                    lastOut = (result & signBit) != 0 ? 1 : 0;
                    result = ((result << 1) | x) & mask;
                    x = lastOut;
                }
                carry = x != 0;
                break;

            case 3: // ROL
                int rolModulo = count & (size == SIZE_LONG ? 31 : (size == SIZE_WORD ? 15 : 7));
                for (int i = 0; i < rolModulo; i++) {
                    lastOut = (result & signBit) != 0 ? 1 : 0;
                    result = ((result << 1) | lastOut) & mask;
                }
                carry = rolModulo != 0 && lastOut != 0;
                break;
        }

        setFlagsShift(size, result, carry, overflow, updateX);
        return result & mask;
    }

    // ========================================================================
    // Condition testing
    // ========================================================================
    protected boolean testCondition(int cond) {
        switch (cond) {
            case 0x0:
                return true; // T
            case 0x1:
                return false; // F
            case 0x2:
                return !flagC() && !flagZ(); // HI
            case 0x3:
                return flagC() || flagZ(); // LS
            case 0x4:
                return !flagC(); // CC
            case 0x5:
                return flagC(); // CS
            case 0x6:
                return !flagZ(); // NE
            case 0x7:
                return flagZ(); // EQ
            case 0x8:
                return !flagV(); // VC
            case 0x9:
                return flagV(); // VS
            case 0xA:
                return !flagN(); // PL
            case 0xB:
                return flagN(); // MI
            case 0xC:
                return flagN() == flagV(); // GE
            case 0xD:
                return flagN() != flagV(); // LT
            case 0xE:
                return !flagZ() && (flagN() == flagV()); // GT
            case 0xF:
                return flagZ() || (flagN() != flagV()); // LE
            default:
                return false;
        }
    }

    // ========================================================================
    // Immediate operations
    // ========================================================================
    protected void opORi(int size, int mode, int reg) {
        int imm;
        if (size == SIZE_LONG) imm = fetchLong();
        else {
            imm = fetchWord();
            if (size == SIZE_BYTE) imm &= 0xFF;
        }

        // ORI to CCR
        if (mode == 7 && reg == 4 && size == SIZE_BYTE) {
            setCCR(sr | imm);
            cl += 20;
            return;
        }
        // ORI to SR
        if (mode == 7 && reg == 4 && size == SIZE_WORD) {
            if (!isSupervisor()) {
                raisePrivilegeViolation();
                return;
            }
            setSR(sr | imm);
            cl += 20;
            return;
        }

        int ea = calcEA(mode, reg, size);
        int dst = readEA(ea, size);
        int result = dst | imm;
        setFlagsLogical(size, result);
        writeEA(ea, size, result);
        cl += (size == SIZE_LONG) ? 16 : 8;
    }

    protected void opANDi(int size, int mode, int reg) {
        int imm;
        if (size == SIZE_LONG) imm = fetchLong();
        else {
            imm = fetchWord();
            if (size == SIZE_BYTE) imm &= 0xFF;
        }

        if (mode == 7 && reg == 4 && size == SIZE_BYTE) {
            setCCR(sr & imm);
            cl += 20;
            return;
        }
        if (mode == 7 && reg == 4 && size == SIZE_WORD) {
            if (!isSupervisor()) {
                raisePrivilegeViolation();
                return;
            }
            setSR(sr & imm);
            cl += 20;
            return;
        }

        int ea = calcEA(mode, reg, size);
        int dst = readEA(ea, size);
        int result = dst & imm;
        setFlagsLogical(size, result);
        writeEA(ea, size, result);
        cl += (size == SIZE_LONG) ? 16 : 8;
    }

    protected void opSUBi(int size, int mode, int reg) {
        int imm;
        if (size == SIZE_LONG) imm = fetchLong();
        else {
            imm = fetchWord();
            if (size == SIZE_BYTE) imm &= 0xFF;
        }

        int ea = calcEA(mode, reg, size);
        int dst = readEA(ea, size);
        int result = dst - imm;
        setFlagsSub(size, imm, dst, result);
        writeEA(ea, size, result);
        cl += (size == SIZE_LONG) ? 16 : 8;
    }

    protected void opADDi(int size, int mode, int reg) {
        int imm;
        if (size == SIZE_LONG) imm = fetchLong();
        else {
            imm = fetchWord();
            if (size == SIZE_BYTE) imm &= 0xFF;
        }

        int ea = calcEA(mode, reg, size);
        int dst = readEA(ea, size);
        int result = dst + imm;
        setFlagsAdd(size, imm, dst, result);
        writeEA(ea, size, result);
        cl += (size == SIZE_LONG) ? 16 : 8;
    }

    protected void opEORi(int size, int mode, int reg) {
        int imm;
        if (size == SIZE_LONG) imm = fetchLong();
        else {
            imm = fetchWord();
            if (size == SIZE_BYTE) imm &= 0xFF;
        }

        if (mode == 7 && reg == 4 && size == SIZE_BYTE) {
            setCCR(sr ^ imm);
            cl += 20;
            return;
        }
        if (mode == 7 && reg == 4 && size == SIZE_WORD) {
            if (!isSupervisor()) {
                raisePrivilegeViolation();
                return;
            }
            setSR(sr ^ imm);
            cl += 20;
            return;
        }

        int ea = calcEA(mode, reg, size);
        int dst = readEA(ea, size);
        int result = dst ^ imm;
        setFlagsLogical(size, result);
        writeEA(ea, size, result);
        cl += (size == SIZE_LONG) ? 16 : 8;
    }

    protected void opCMPi(int size, int mode, int reg) {
        int imm;
        if (size == SIZE_LONG) imm = fetchLong();
        else {
            imm = fetchWord();
            if (size == SIZE_BYTE) imm &= 0xFF;
        }

        int ea = calcEA(mode, reg, size);
        int dst = readEA(ea, size);
        int result = dst - imm;
        setFlagsCmp(size, imm, dst, result);
        cl += (size == SIZE_LONG) ? 14 : 8;
    }

    // ========================================================================
    // Bit operations
    // ========================================================================
    protected void opBTST(int bit, int mode, int reg) {
        if (mode == EA_DN) {
            bit &= 31;
            sr = (sr & ~SR_Z) | (((d[reg] >> bit) & 1) == 0 ? SR_Z : 0);
            cl += 6;
        } else {
            bit &= 7;
            int ea = calcEA(mode, reg, SIZE_BYTE);
            int val = readEA(ea, SIZE_BYTE);
            sr = (sr & ~SR_Z) | (((val >> bit) & 1) == 0 ? SR_Z : 0);
            cl += 4;
        }
    }

    protected void opBCHG(int bit, int mode, int reg) {
        if (mode == EA_DN) {
            bit &= 31;
            sr = (sr & ~SR_Z) | (((d[reg] >> bit) & 1) == 0 ? SR_Z : 0);
            d[reg] ^= (1 << bit);
            cl += 8;
        } else {
            bit &= 7;
            int ea = calcEA(mode, reg, SIZE_BYTE);
            int val = readEA(ea, SIZE_BYTE);
            sr = (sr & ~SR_Z) | (((val >> bit) & 1) == 0 ? SR_Z : 0);
            val ^= (1 << bit);
            writeEA(ea, SIZE_BYTE, val);
            cl += 8;
        }
    }

    protected void opBCLR(int bit, int mode, int reg) {
        if (mode == EA_DN) {
            bit &= 31;
            sr = (sr & ~SR_Z) | (((d[reg] >> bit) & 1) == 0 ? SR_Z : 0);
            d[reg] &= ~(1 << bit);
            cl += 10;
        } else {
            bit &= 7;
            int ea = calcEA(mode, reg, SIZE_BYTE);
            int val = readEA(ea, SIZE_BYTE);
            sr = (sr & ~SR_Z) | (((val >> bit) & 1) == 0 ? SR_Z : 0);
            val &= ~(1 << bit);
            writeEA(ea, SIZE_BYTE, val);
            cl += 8;
        }
    }

    protected void opBSET(int bit, int mode, int reg) {
        if (mode == EA_DN) {
            bit &= 31;
            sr = (sr & ~SR_Z) | (((d[reg] >> bit) & 1) == 0 ? SR_Z : 0);
            d[reg] |= (1 << bit);
            cl += 8;
        } else {
            bit &= 7;
            int ea = calcEA(mode, reg, SIZE_BYTE);
            int val = readEA(ea, SIZE_BYTE);
            sr = (sr & ~SR_Z) | (((val >> bit) & 1) == 0 ? SR_Z : 0);
            val |= (1 << bit);
            writeEA(ea, SIZE_BYTE, val);
            cl += 8;
        }
    }

    protected void opMOVEP(int opcode) {
        int dataReg = (opcode >> 9) & 7;
        int addrReg = opcode & 7;
        int disp = signExtendWord(fetchWord());
        int addr = (a[addrReg] + disp) & 0x00FFFFFF;
        boolean toMemory = (opcode & 0x0080) != 0;
        boolean isLong = (opcode & 0x0040) != 0;

        if (toMemory) {
            int value = d[dataReg];
            if (isLong) {
                writeByte(addr, (value >>> 24) & 0xFF);
                writeByte((addr + 2) & 0x00FFFFFF, (value >>> 16) & 0xFF);
                writeByte((addr + 4) & 0x00FFFFFF, (value >>> 8) & 0xFF);
                writeByte((addr + 6) & 0x00FFFFFF, value & 0xFF);
                cl += 24;
            } else {
                writeByte(addr, (value >>> 8) & 0xFF);
                writeByte((addr + 2) & 0x00FFFFFF, value & 0xFF);
                cl += 16;
            }
        } else {
            int value;
            if (isLong) {
                // FIX 2.5: explizite & 0xFF — readByte ist im jemu-Layer
                // eigentlich schon nach 0xFF maskiert, aber wenn jemand die
                // Schnittstelle erweitert (Bus-Snooping, Open-Bus-Werte) und
                // signed liefert, wäre der OR-Ausdruck oben falsch.
                value =
                        ((readByte(addr) & 0xFF) << 24)
                                | ((readByte((addr + 2) & 0x00FFFFFF) & 0xFF) << 16)
                                | ((readByte((addr + 4) & 0x00FFFFFF) & 0xFF) << 8)
                                | (readByte((addr + 6) & 0x00FFFFFF) & 0xFF);
                d[dataReg] = value;
                cl += 24;
            } else {
                value = ((readByte(addr) & 0xFF) << 8) | (readByte((addr + 2) & 0x00FFFFFF) & 0xFF);
                d[dataReg] = (d[dataReg] & 0xFFFF0000) | (value & 0xFFFF);
                cl += 16;
            }
        }
    }

    // ========================================================================
    // Misc 0x4 operations
    // ========================================================================
    protected void opNEGX(int size, int mode, int reg) {
        int ea = calcEA(mode, reg, size);
        int dst = readEA(ea, size);
        int x = flagX() ? 1 : 0;
        int result = 0 - dst - x;
        // NEGX has cumulative-Z semantics: a zero result preserves the old
        // Z flag; a non-zero result clears it.  Do not pre-set Z here.
        setFlagsSubX(size, dst, 0, result);
        writeEA(ea, size, result);
        cl += (size == SIZE_LONG) ? 12 : 8;
    }

    protected void opNEG(int size, int mode, int reg) {
        int ea = calcEA(mode, reg, size);
        int dst = readEA(ea, size);
        int result = 0 - dst;
        setFlagsSub(size, dst, 0, result);
        writeEA(ea, size, result);
        cl += (size == SIZE_LONG) ? 12 : 8;
    }

    protected void opNOT(int size, int mode, int reg) {
        int ea = calcEA(mode, reg, size);
        int dst = readEA(ea, size);
        int result = ~dst;
        setFlagsLogical(size, result);
        writeEA(ea, size, result);
        cl = unaryReadModifyWriteCycles(size, mode, reg);
    }

    protected void opCLR(int size, int mode, int reg) {
        int ea = calcEA(mode, reg, size);
        if (ea >= 0) readEA(ea, size); // 68000 reads before clearing
        writeEA(ea, size, 0);
        sr = (sr & ~(SR_N | SR_V | SR_C)) | SR_Z;
        cl += (size == SIZE_LONG) ? 12 : 8;
    }

    protected void opTST(int size, int mode, int reg) {
        int val = readOperand(mode, reg, size);
        setFlagsLogical(size, val);
        cl = 4;
    }

    protected void opTAS(int mode, int reg) {
        int ea = calcEA(mode, reg, SIZE_BYTE);
        int val = readEA(ea, SIZE_BYTE);
        setFlagsLogical(SIZE_BYTE, val);
        val |= 0x80;
        writeEA(ea, SIZE_BYTE, val);
        cl += (mode == EA_DN) ? 4 : 14;
    }

    protected void opEXTW(int reg) {
        // FIX 2.2: V und C werden explizit gelöscht (setFlagsLogical macht
        // das ohnehin, aber wir dokumentieren das Manual-Verhalten hier
        // einmal direkt am Opcode für späteres Refactoring).
        int low8 = d[reg] & 0xFF;
        int extended = (byte) low8; // sign-extend Byte → Int
        d[reg] = (d[reg] & 0xFFFF0000) | (extended & 0xFFFF);
        setFlagsLogical(SIZE_WORD, d[reg] & 0xFFFF);
        cl = 4;
    }

    protected void opEXTL(int reg) {
        d[reg] = (short) d[reg]; // sign-extend Word → Long
        setFlagsLogical(SIZE_LONG, d[reg]);
        cl = 4;
    }

    protected void opSWAP(int reg) {
        d[reg] = ((d[reg] >> 16) & 0xFFFF) | ((d[reg] & 0xFFFF) << 16);
        setFlagsLogical(SIZE_LONG, d[reg]);
        cl += 4;
    }

    protected void opNBCD(int mode, int reg) {
        int ea = calcEA(mode, reg, SIZE_BYTE);
        int val = readEA(ea, SIZE_BYTE);
        int x = flagX() ? 1 : 0;

        int lo = -(val & 0x0F) - x;
        int hi = -((val >> 4) & 0x0F);
        if (lo < 0) {
            lo += 10;
            hi--;
        }
        if (hi < 0) {
            hi += 10;
            sr |= SR_C | SR_X;
        } else {
            sr &= ~(SR_C | SR_X);
        }

        int result = ((hi & 0xF) << 4) | (lo & 0xF);
        if (result != 0) sr &= ~SR_Z;

        writeEA(ea, SIZE_BYTE, result);
        cl += (mode == EA_DN) ? 6 : 8;
    }

    protected void opPEA(int mode, int reg) {
        int ea = calcEAAddressValue(mode, reg, SIZE_LONG);
        pushLong(ea);
        cl += 12;
    }

    // ========================================================================
    // MOVE to/from SR/CCR/USP
    // ========================================================================
    protected void opMOVEfromSR(int mode, int reg) {
        int ea = calcEA(mode, reg, SIZE_WORD);
        writeEA(ea, SIZE_WORD, sr);
        cl += (mode == EA_DN) ? 6 : 8;
    }

    protected void opMOVEtoCCR(int mode, int reg) {
        int val = readOperand(mode, reg, SIZE_WORD);
        setCCR(val & 0xFF);
        cl += 12;
    }

    protected void opMOVEtoSR(int mode, int reg) {
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        int val = readOperand(mode, reg, SIZE_WORD);
        setSR(val);
        cl += 12;
    }

    protected void opMOVEtoUSP(int reg) {
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        usp = a[reg];
        cl += 4;
    }

    protected void opMOVEfromUSP(int reg) {
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        a[reg] = usp;
        cl += 4;
    }

    // ========================================================================
    // LINK / UNLK
    // ========================================================================
    protected void opLINK(int reg) {
        pushLong(a[reg]);
        a[reg] = a[7];
        int disp = signExtendWord(fetchWord());
        a[7] += disp;
        cl += 16;
    }

    protected void opUNLK(int reg) {
        a[7] = a[reg];
        a[reg] = popLong();
        cl += 12;
    }

    // ========================================================================
    // Control flow
    // ========================================================================
    protected void opNOP() {
        // Opcode fetch already accounts for the four 68000 NOP cycles.
    }

    protected void opRESET() {
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        cl += 132;
    }

    protected void opSTOP() {
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        int newSR = fetchWord();
        // FIX 2.1: Wenn das neue SR das S-Bit löscht, ist das laut
        // M68000UM "Privilege Violation". STOP darf NICHT in den User-Mode
        // wechseln. WinUAE behandelt das identisch.
        if ((newSR & SR_S) == 0) {
            raisePrivilegeViolation();
            return;
        }
        setSR(newSR);
        cpuStopped = true;
        cl += 4;
    }

    protected void opRTS() {
        pc = popLong() & 0x00FFFFFF;
        // popLong() accounts for a generic memory read, but RTS' documented
        // 16 clocks already include its stack read.
        cl = 16;
    }

    protected void opRTE() {
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        int newSR = popWord();
        int newPC = popLong() & 0x00FFFFFF;
        if (DEBUG_RTE_WATCH && (newPC == 0x02BA46 || currentOpcodePC == 0x02BA4A)) {
            System.out.printf(
                    "[RTE] cycles=%d from=$%06x -> pc=$%06x sr=$%04x a7=$%06x%n",
                    getCycles(), currentOpcodePC & 0x00FFFFFF, newPC, newSR, a[7]);
        }
        pc = newPC;
        setSR(newSR);
        // Like RTS, the 68000's 20-clock RTE total includes both stack reads.
        cl = 20;
    }

    protected void opRTR() {
        int ccr = popWord();
        setCCR(ccr & 0xFF);
        pc = popLong() & 0x00FFFFFF;
        cl = 20;
    }

    protected void opTRAPV() {
        if (flagV()) {
            raiseException(VEC_TRAPV);
        }
        cl += 4;
    }

    protected void opJMP(int mode, int reg) {
        int ea = calcEA(mode, reg, SIZE_LONG);
        pc = ea & 0x00FFFFFF;
        cl += 8;
    }

    protected void opJSR(int mode, int reg) {
        int ea = calcEA(mode, reg, SIZE_LONG);
        pushLong(pc);
        pc = ea & 0x00FFFFFF;
        // calcEA() accounts for generic address-generation cycles.  JSR has
        // its own 68000 timing table, however: in particular JSR (An) is 16
        // clocks total, not the generic 4 + 16 = 20 clocks.  Tight raster
        // code can make hundreds of indirect calls per frame, so the old
        // overcount made Copper interrupts overtake their own handler.
        switch (mode) {
            case EA_IND:
                cl = 16;
                break;
            case EA_DISP:
                cl = 18;
                break;
            case EA_IDX:
                cl = 26;
                break;
            case EA_ABS:
                switch (reg) {
                    case 0: // (xxx).W
                    case 2: // (d16,PC)
                        cl = 18;
                        break;
                    case 1: // (xxx).L
                        cl = 20;
                        break;
                    case 3: // (d8,PC,Xn)
                        cl = 26;
                        break;
                    default:
                        cl += 16;
                        break;
                }
                break;
            default:
                cl += 16;
                break;
        }
    }

    // ========================================================================
    // LEA / CHK
    // ========================================================================
    protected void opLEA(int opcode) {
        int reg = (opcode >> 9) & 7;
        int mode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;

        int ea = calcEAAddressValue(mode, srcReg, SIZE_LONG);
        a[reg] = ea;
        cl += 4;
    }

    protected void opCHK(int opcode) {
        int reg = (opcode >> 9) & 7;
        int mode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;

        int bound = readOperand(mode, srcReg, SIZE_WORD);
        int val = d[reg] & 0xFFFF;

        if ((short) val < 0) {
            sr |= SR_N;
            raiseException(VEC_CHK);
        } else if ((short) val > (short) bound) {
            sr &= ~SR_N;
            raiseException(VEC_CHK);
        }
        cl += 10;
    }

    // ========================================================================
    // MOVEM
    // ========================================================================
    protected void opMOVEM(int opcode) {
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;
        int size = ((opcode >> 6) & 1) == 0 ? SIZE_WORD : SIZE_LONG;
        boolean toReg = (opcode & 0x0400) != 0;

        int mask = fetchWord();

        if (toReg) {
            int addr;
            if (mode == EA_POST) {
                addr = a[reg];
            } else {
                addr = calcEA(mode, reg, size);
            }

            for (int i = 0; i < 16; i++) {
                if ((mask & (1 << i)) != 0) {
                    if (size == SIZE_WORD) {
                        int val = signExtendWord(read16(addr));
                        if (i < 8) d[i] = val;
                        else a[i - 8] = val;
                        addr += 2;
                        cl += 4;
                    } else {
                        int val = read32(addr);
                        if (i < 8) d[i] = val;
                        else a[i - 8] = val;
                        addr += 4;
                        cl += 8;
                    }
                }
            }

            if (mode == EA_POST) {
                a[reg] = addr;
            }
            cl += 12;
        } else {
            if (mode == EA_PRE) {
                int addr = a[reg];

                for (int i = 15; i >= 0; i--) {
                    if ((mask & (1 << (15 - i))) != 0) {
                        if (size == SIZE_WORD) {
                            addr -= 2;
                            int val = (i < 8) ? d[i] & 0xFFFF : a[i - 8] & 0xFFFF;
                            write16(addr, val);
                            cl += 4;
                        } else {
                            addr -= 4;
                            int val = (i < 8) ? d[i] : a[i - 8];
                            write32(addr, val);
                            cl += 8;
                        }
                    }
                }
                a[reg] = addr;
            } else {
                int addr = calcEA(mode, reg, size);

                for (int i = 0; i < 16; i++) {
                    if ((mask & (1 << i)) != 0) {
                        if (size == SIZE_WORD) {
                            int val = (i < 8) ? d[i] & 0xFFFF : a[i - 8] & 0xFFFF;
                            write16(addr, val);
                            addr += 2;
                            cl += 4;
                        } else {
                            int val = (i < 8) ? d[i] : a[i - 8];
                            write32(addr, val);
                            addr += 4;
                            cl += 8;
                        }
                    }
                }
            }
            cl += 8;
        }
    }

    // ========================================================================
    // ADDQ / SUBQ
    // ========================================================================
    protected void opADDQ(int data, int size, int mode, int reg) {
        if (mode == EA_AN) {
            a[reg] += data;
            cl += 8;
        } else {
            int ea = calcEA(mode, reg, size);
            int dst = readEA(ea, size);
            int result = dst + data;
            setFlagsAdd(size, data, dst, result);
            writeEA(ea, size, result);
        }
        if (LEGACY_CYCLE_TIMING) cl += (size == SIZE_LONG) ? 12 : 8;
        else cl = quickArithmeticCycles(size, mode, reg);
    }

    protected void opSUBQ(int data, int size, int mode, int reg) {
        if (mode == EA_AN) {
            a[reg] -= data;
            cl += 8;
        } else {
            int ea = calcEA(mode, reg, size);
            int dst = readEA(ea, size);
            int result = dst - data;
            setFlagsSub(size, data, dst, result);
            writeEA(ea, size, result);
        }
        if (LEGACY_CYCLE_TIMING) cl += (size == SIZE_LONG) ? 12 : 8;
        else cl = quickArithmeticCycles(size, mode, reg);
    }

    /**
     * Base 68000 times for ADDQ/SUBQ, including opcode and extension-word fetches but excluding
     * Amiga chip-bus contention. The generic EA helpers account for individual bus accesses, so
     * quick arithmetic must replace rather than add to {@code cl} after the operation completed.
     */
    private int quickArithmeticCycles(int size, int mode, int reg) {
        boolean isLong = size == SIZE_LONG;
        switch (mode) {
            case EA_DN:
                return isLong ? 8 : 4;
            case EA_AN:
                return 8;
            case EA_IND:
            case EA_POST:
                return isLong ? 20 : 12;
            case EA_PRE:
                return isLong ? 22 : 14;
            case EA_DISP:
                return isLong ? 24 : 16;
            case EA_IDX:
                return isLong ? 26 : 18;
            case EA_ABS:
                if (reg == 0) return isLong ? 24 : 16;
                if (reg == 1) return isLong ? 28 : 20;
                break;
            default:
                break;
        }
        return cl;
    }

    // ========================================================================
    // Scc / DBcc
    // ========================================================================
    protected void opScc(int opcode, int mode, int reg) {
        int cond = (opcode >> 8) & 0xF;
        boolean set = testCondition(cond);

        int ea = calcEA(mode, reg, SIZE_BYTE);
        writeEA(ea, SIZE_BYTE, set ? 0xFF : 0x00);
        cl += (mode == EA_DN) ? (set ? 6 : 4) : 8;
    }

    protected void opDBcc(int opcode) {
        int cond = (opcode >> 8) & 0xF;
        int reg = opcode & 7;
        int basePC = pc;
        int disp = signExtendWord(fetchWord());

        if (!testCondition(cond)) {
            int count = (d[reg] & 0xFFFF) - 1;
            d[reg] = (d[reg] & 0xFFFF0000) | (count & 0xFFFF);

            if ((count & 0xFFFF) != 0xFFFF) {
                pc = (basePC + disp) & 0x00FFFFFF;
                cl += 2;
            } else {
                cl += 6;
            }
        } else {
            cl += 4;
        }
    }

    // ========================================================================
    // ADDX / SUBX
    // ========================================================================
    protected void opADDX(int opcode) {
        int dstReg = (opcode >> 9) & 7;
        int srcReg = opcode & 7;
        int size = (opcode >> 6) & 3;
        boolean regMode = (opcode & 0x08) == 0;

        if (regMode) {
            int src = d[srcReg] & sizeMask(size);
            int dst = d[dstReg] & sizeMask(size);
            int x = flagX() ? 1 : 0;
            int result = dst + src + x;
            setFlagsAddX(size, src, dst, result);
            int mask = sizeMask(size);
            d[dstReg] = (d[dstReg] & ~mask) | (result & mask);
            cl += (size == SIZE_LONG) ? 8 : 4;
        } else {
            int inc = sizeBytes(size);
            if (size == SIZE_BYTE && srcReg == 7) inc = 2;
            a[srcReg] -= inc;
            inc = sizeBytes(size);
            if (size == SIZE_BYTE && dstReg == 7) inc = 2;
            a[dstReg] -= inc;
            int srcAddr = busAddress(a[srcReg]);
            int dstAddr = busAddress(a[dstReg]);
            int src = readEA(srcAddr, size);
            int dst = readEA(dstAddr, size);
            int x = flagX() ? 1 : 0;
            int result = dst + src + x;
            setFlagsAddX(size, src, dst, result);
            writeEA(dstAddr, size, result);
            cl += (size == SIZE_LONG) ? 30 : 18;
        }
    }

    protected void opSUBX(int opcode) {
        int dstReg = (opcode >> 9) & 7;
        int srcReg = opcode & 7;
        int size = (opcode >> 6) & 3;
        boolean regMode = (opcode & 0x08) == 0;

        if (regMode) {
            int src = d[srcReg] & sizeMask(size);
            int dst = d[dstReg] & sizeMask(size);
            int x = flagX() ? 1 : 0;
            int result = dst - src - x;
            setFlagsSubX(size, src, dst, result);
            int mask = sizeMask(size);
            d[dstReg] = (d[dstReg] & ~mask) | (result & mask);
            cl += (size == SIZE_LONG) ? 8 : 4;
        } else {
            int inc = sizeBytes(size);
            if (size == SIZE_BYTE && srcReg == 7) inc = 2;
            a[srcReg] -= inc;
            inc = sizeBytes(size);
            if (size == SIZE_BYTE && dstReg == 7) inc = 2;
            a[dstReg] -= inc;
            int srcAddr = busAddress(a[srcReg]);
            int dstAddr = busAddress(a[dstReg]);
            int src = readEA(srcAddr, size);
            int dst = readEA(dstAddr, size);
            int x = flagX() ? 1 : 0;
            int result = dst - src - x;
            setFlagsSubX(size, src, dst, result);
            writeEA(dstAddr, size, result);
            cl += (size == SIZE_LONG) ? 30 : 18;
        }
    }

    // ========================================================================
    // MUL / DIV
    // ========================================================================
    protected void opMULU(int reg, int mode, int srcReg) {
        int src = readOperand(mode, srcReg, SIZE_WORD) & 0xFFFF;
        int dst = d[reg] & 0xFFFF;
        long result = (long) dst * (long) src;
        d[reg] = (int) result;
        setFlagsLogical(SIZE_LONG, d[reg]);
        if (LEGACY_CYCLE_TIMING) cl += 70;
        else cl = multiplyCycles(src, false, mode, srcReg);
    }

    protected void opMULS(int reg, int mode, int srcReg) {
        int src = signExtendWord(readOperand(mode, srcReg, SIZE_WORD));
        int dst = signExtendWord(d[reg] & 0xFFFF);
        int result = dst * src;
        d[reg] = result;
        setFlagsLogical(SIZE_LONG, d[reg]);
        if (LEGACY_CYCLE_TIMING) cl += 70;
        else cl = multiplyCycles(src & 0xFFFF, true, mode, srcReg);
    }

    /**
     * The 68000's multiply unit is data dependent. MULU takes two extra clocks per set source bit;
     * MULS takes two per transition in the signed Booth-style source stream. EA times already
     * include opcode fetches.
     */
    private int multiplyCycles(int source, boolean signed, int mode, int reg) {
        int variableCycles = 34;
        int bits = source & 0xFFFF;
        if (signed) {
            int shifted = bits << 1;
            for (int i = 0; i < 16; i++, shifted >>>= 1) {
                int pair = shifted & 3;
                if (pair == 1 || pair == 2) {
                    variableCycles += 2;
                }
            }
        } else {
            variableCycles += Integer.bitCount(bits) << 1;
        }
        return multiplyEaCycles(mode, reg) + variableCycles;
    }

    private int multiplyEaCycles(int mode, int reg) {
        switch (mode) {
            case EA_DN:
                return 4;
            case EA_IND:
            case EA_POST:
                return 8;
            case EA_PRE:
                return 10;
            case EA_DISP:
                return 12;
            case EA_IDX:
                return 14;
            case EA_ABS:
                switch (reg) {
                    case 0: // (xxx).W
                    case 2: // (d16,PC)
                        return 12;
                    case 1: // (xxx).L
                        return 16;
                    case 3: // (d8,PC,Xn)
                        return 14;
                    case 4: // #<data>.W
                        return 8;
                    default:
                        break;
                }
                break;
            default:
                break;
        }
        return cl;
    }

    protected void opDIVU(int reg, int mode, int srcReg) {
        int divisor = readOperand(mode, srcReg, SIZE_WORD) & 0xFFFF;
        if (divisor == 0) {
            raiseException(VEC_DIVZERO);
            return;
        }

        long dividend = d[reg] & 0xFFFFFFFFL;
        long quotient = dividend / divisor;
        int remainder = (int) (dividend % divisor);

        sr &= ~(SR_N | SR_Z | SR_V | SR_C);
        if (quotient > 0xFFFF) {
            sr |= SR_V;
        } else {
            d[reg] = ((remainder & 0xFFFF) << 16) | ((int) quotient & 0xFFFF);
            if ((quotient & 0x8000) != 0) sr |= SR_N;
            if (quotient == 0) sr |= SR_Z;
        }
        cl += 140;
    }

    protected void opDIVS(int reg, int mode, int srcReg) {
        int divisor = signExtendWord(readOperand(mode, srcReg, SIZE_WORD));
        if (divisor == 0) {
            raiseException(VEC_DIVZERO);
            return;
        }

        int dividend = d[reg];

        // FIX 2.3: Sonderfall 0x80000000 / -1 → echter 68000 setzt V und
        // lässt Dn unverändert. In Java würde `MIN_VALUE / -1` zwar nicht
        // crashen (überläuft schweigend zu MIN_VALUE), aber der nachfolgende
        // Overflow-Test ist Glück.
        if (dividend == Integer.MIN_VALUE && divisor == -1) {
            sr &= ~(SR_N | SR_Z | SR_V | SR_C);
            sr |= SR_V;
            cl += 158;
            return;
        }

        int quotient = dividend / divisor;
        int remainder = dividend % divisor;

        sr &= ~(SR_N | SR_Z | SR_V | SR_C);
        if (quotient < -32768 || quotient > 32767) {
            sr |= SR_V;
        } else {
            d[reg] = ((remainder & 0xFFFF) << 16) | (quotient & 0xFFFF);
            if ((quotient & 0x8000) != 0) sr |= SR_N;
            if ((quotient & 0xFFFF) == 0) sr |= SR_Z;
        }
        cl += 158;
    }

    // ========================================================================
    // BCD operations
    // ========================================================================
    protected void opABCD(int opcode) {
        int dstReg = (opcode >> 9) & 7;
        int srcReg = opcode & 7;
        boolean regMode = (opcode & 0x08) == 0;

        int src, dst;
        int dstAddr = 0;

        if (regMode) {
            src = d[srcReg] & 0xFF;
            dst = d[dstReg] & 0xFF;
        } else {
            a[srcReg] -= (srcReg == 7) ? 2 : 1;
            a[dstReg] -= (dstReg == 7) ? 2 : 1;
            src = readByte(a[srcReg]);
            dst = readByte(a[dstReg]);
            dstAddr = a[dstReg];
        }

        int x = flagX() ? 1 : 0;
        int lo = (src & 0x0F) + (dst & 0x0F) + x;
        int hi = ((src >> 4) & 0x0F) + ((dst >> 4) & 0x0F);

        if (lo > 9) {
            lo -= 10;
            hi++;
        }
        sr &= ~(SR_C | SR_X);
        if (hi > 9) {
            hi -= 10;
            sr |= SR_C | SR_X;
        }

        int result = ((hi & 0xF) << 4) | (lo & 0xF);
        if (result != 0) sr &= ~SR_Z;

        if (regMode) {
            d[dstReg] = (d[dstReg] & 0xFFFFFF00) | result;
            cl += 6;
        } else {
            writeByte(dstAddr, result);
            cl += 18;
        }
    }

    protected void opSBCD(int opcode) {
        int dstReg = (opcode >> 9) & 7;
        int srcReg = opcode & 7;
        boolean regMode = (opcode & 0x08) == 0;

        int src, dst;
        int dstAddr = 0;

        if (regMode) {
            src = d[srcReg] & 0xFF;
            dst = d[dstReg] & 0xFF;
        } else {
            a[srcReg] -= (srcReg == 7) ? 2 : 1;
            a[dstReg] -= (dstReg == 7) ? 2 : 1;
            src = readByte(a[srcReg]);
            dst = readByte(a[dstReg]);
            dstAddr = a[dstReg];
        }

        int x = flagX() ? 1 : 0;
        int lo = (dst & 0x0F) - (src & 0x0F) - x;
        int hi = ((dst >> 4) & 0x0F) - ((src >> 4) & 0x0F);

        if (lo < 0) {
            lo += 10;
            hi--;
        }
        sr &= ~(SR_C | SR_X);
        if (hi < 0) {
            hi += 10;
            sr |= SR_C | SR_X;
        }

        int result = ((hi & 0xF) << 4) | (lo & 0xF);
        if (result != 0) sr &= ~SR_Z;

        if (regMode) {
            d[dstReg] = (d[dstReg] & 0xFFFFFF00) | result;
            cl += 6;
        } else {
            writeByte(dstAddr, result);
            cl += 18;
        }
    }

    // ========================================================================
    // External interrupt interface
    // ========================================================================
    public void setIPL(int level) {
        interruptPending &= ~0xFE;
        if (level > 0) {
            interruptPending |= (1 << level);
        }
    }

    public int getIPL() {
        return interruptPending;
    }

    // ========================================================================
    // Processor Interface Implementation
    // ========================================================================
    @Override
    public int getProgramCounter() {
        return pc & 0x00FFFFFF;
    }

    @Override
    public String getState() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            sb.append(String.format("D%d=%08X ", i, d[i]));
        }
        sb.append("\n");
        for (int i = 0; i < 8; i++) {
            sb.append(String.format("A%d=%08X ", i, a[i]));
        }
        sb.append(
                String.format(
                        "\nPC=%06X SR=%04X USP=%08X SSP=%08X", pc & 0x00FFFFFF, sr, usp, ssp));
        sb.append(" [");
        sb.append((sr & SR_T) != 0 ? 'T' : '.');
        sb.append((sr & SR_S) != 0 ? 'S' : '.');
        sb.append(String.format("I%d", getInterruptMask()));
        sb.append((sr & SR_X) != 0 ? 'X' : '.');
        sb.append((sr & SR_N) != 0 ? 'N' : '.');
        sb.append((sr & SR_Z) != 0 ? 'Z' : '.');
        sb.append((sr & SR_V) != 0 ? 'V' : '.');
        sb.append((sr & SR_C) != 0 ? 'C' : '.');
        sb.append(']');
        return sb.toString();
    }

    protected static final Register[] REGISTERS = {
        new Register("D0", 32),
        new Register("D1", 32),
        new Register("D2", 32),
        new Register("D3", 32),
        new Register("D4", 32),
        new Register("D5", 32),
        new Register("D6", 32),
        new Register("D7", 32),
        new Register("A0", 32),
        new Register("A1", 32),
        new Register("A2", 32),
        new Register("A3", 32),
        new Register("A4", 32),
        new Register("A5", 32),
        new Register("A6", 32),
        new Register("A7", 32),
        new Register("PC", 32),
        new Register("SR", 16, "T.S..III...XNZVC"),
        new Register("USP", 32),
        new Register("SSP", 32)
    };

    @Override
    public Register[] getRegisters() {
        return REGISTERS;
    }

    @Override
    public int getRegisterValue(int index) {
        if (index < 8) return d[index];
        if (index < 16) return a[index - 8];
        switch (index) {
            case 16:
                return pc;
            case 17:
                return sr;
            case 18:
                return usp;
            case 19:
                return ssp;
            default:
                return 0;
        }
    }

    // ========================================================================
    // Public getters/setters
    // ========================================================================
    public int getD(int reg) {
        return d[reg & 7];
    }

    public int getA(int reg) {
        return a[reg & 7];
    }

    public int getPC() {
        return pc & 0x00FFFFFF;
    }

    public int getSR() {
        return sr;
    }
    // Read-only trace access used by the package-local Elysium diagnostics.
    int getCurrentOpcodePC() {
        return currentOpcodePC & 0x00FFFFFF;
    }

    int getCurrentOpcode() {
        return currentOpcode & 0xFFFF;
    }

    public int getLastExceptionVector() {
        return lastExceptionVector;
    }

    public int getLastExceptionPC() {
        return lastExceptionPC;
    }

    public int getUSP() {
        return usp;
    }

    public int getSSP() {
        return ssp;
    }

    boolean isCpuStopped() {
        return cpuStopped;
    }

    public void setD(int reg, int value) {
        d[reg & 7] = value;
    }

    public void setA(int reg, int value) {
        a[reg & 7] = value;
    }

    public void setPC(int value) {
        pc = value & 0x00FFFFFF;
    }

    public void setUSP(int value) {
        usp = value;
    }

    public void setSSP(int value) {
        ssp = value;
    }
}
