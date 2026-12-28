/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Motorola 68020 Processor Emulation (standalone, full 32-bit address bus).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import jemu.core.device.*;

/**
 * Motorola 68020 Processor Emulation (standalone, full 32-bit address bus).
 *
 * <p>This is an independent core (extends Processor) intended as the CPU for a future Amiga 1200 /
 * 68EC020 system. It is object-code compatible with the 68000 and adds the 68020 integer features
 * listed below.
 *
 * <p>IMPLEMENTED: - Full 32-bit program counter, addressing and data path (no 24-bit mask). - All
 * standard 68000 instructions and addressing modes. - 68020 indexed addressing: 32-bit index,
 * *1/*2/*4/*8 scale, brief AND the "full extension word" format (base displacement word/long, index
 * & base suppression, memory-indirect post/pre-indexed forms) - M68000PRM Fig 2-2. - 68020 system
 * registers via MOVEC: SFC, DFC, CACR, CAAR, VBR, USP, MSP, ISP. Exception processing is
 * vector-base relative (VBR + offset). - SR trace mode via T0/T1, and the full S/M status bits with
 * the 68020 three-stack model (USP / ISP / MSP): the active stack pointer is selected by the S and
 * M bits (equivalent to Musashi's REG_SP_BASE indexing), and exceptions/interrupts and SR writes
 * switch stacks correctly. - 68020 branch displacements up to 32 bits (BRA/BSR/Bcc .L). - EXT.B,
 * RTD. - 32-bit multiply / divide: MULS.L / MULU.L / DIVS.L / DIVU.L (32-bit and 64-bit Dh:Dl
 * forms), opcodes $4C00 / $4C40. - CAS and CAS2 (compare-and-swap). - CHK2 / CMP2 bound-checking,
 * and TRAPcc conditional trap. - MOVES (alternate function-code transfers; JEMU uses one flat
 * address space so SFC/DFC are carried as state but the bus is not split). All of the above were
 * cross-checked against the generated Musashi m68kops.c handlers. - the 68020 bit-field family
 * BFxxx (BFTST/BFEXTU/BFCHG/BFEXTS/BFCLR/ BFFFO/BFSET/BFINS), and PACK / UNPK, register and
 * predecrement-memory forms (bit-field flags and PACK/UNPK semantics follow Musashi).
 *
 * <p>Exception processing stacks the real 68020 format-$0 four-word frame (SR, PC, format/offset
 * word = vector offset) for TRAP/TRAPcc/CHK/div-zero/
 * TRAPV/illegal/line-A/line-F/privilege/trace/interrupt exceptions, and RTE restores it (accepting
 * a format-$1 throwaway frame and raising a format error for anything else). This replaces the
 * earlier 68000-style 6-byte SR+PC frame.
 *
 * <p>NOT YET IMPLEMENTED: - the 68881/68882 FPU line-F (traps as line-F, vector $02C); - the full
 * 68020 bus-fault stack frames (format $A/$B with the Special Status Word and pipeline addresses).
 * Bus/address errors still use the compact 68000-style 14-byte frame, which is adequate because
 * JEMU models a single flat, fully-mapped address space; - the M-bit "throwaway" (format $1) frame
 * created when an interrupt is taken while master mode is active (stack selection keeps M as-is).
 */
public class MC68020 extends Processor {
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
            this.address = address;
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
    public static final int SR_M = 0x1000; // Master/Interrupt (68020)
    public static final int SR_S = 0x2000;
    public static final int SR_T0 = 0x4000; // Trace on change of flow (68020)
    public static final int SR_T1 = 0x8000; // Trace on any instruction (68020)
    public static final int SR_T = 0x8000; // 68000 alias of T1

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
    public static final int VEC_FORMAT = 0x038; // format error (RTE)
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
    // Control register indices (MOVEC)
    // ========================================================================
    public static final int CR_SFC = 0x000;
    public static final int CR_DFC = 0x001;
    public static final int CR_CACR = 0x002;
    public static final int CR_USP = 0x800;
    public static final int CR_VBR = 0x801;
    public static final int CR_CAAR = 0x802;
    public static final int CR_MSP = 0x803;
    public static final int CR_ISP = 0x804;

    // ========================================================================
    // Registers
    // ========================================================================
    protected int[] d = new int[8];
    protected int[] a = new int[8];
    protected int pc;
    protected int sr;

    // User / Supervisor / Master stack pointers (68020). The integer engine
    // below keeps the historic single-supervisor-stack model (ssp = active
    // supervisor stack) which is what the vast majority of 68000/68020
    // software expects; usp/isp/msp/VBR/... are exposed for MOVEC & the
    // debugger. Refining the full M-bit master/interrupt switching can be
    // layered in later without touching the instruction execution paths.
    protected int usp;
    protected int ssp; // active supervisor (interrupt) stack pointer
    protected int msp; // master stack pointer
    protected int vbr; // vector base register (exception base)
    protected int sfc; // source function code
    protected int dfc; // destination function code
    protected int cacr; // cache control register (68020: I-cache only)
    protected int caar; // cache address register

    // ========================================================================
    // Internal state
    // ========================================================================
    protected int cl;
    protected boolean cpuStopped;
    protected int lastExceptionVector = -1;
    protected int lastExceptionPC = 0;
    protected int currentOpcodePC = 0;
    protected int currentOpcode = 0;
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

    private int boardReadMemoryByte(int address) {
        boardMemoryAccess(address, false);
        return memory.readByte(address);
    }

    private int boardWriteMemoryByte(int address, int value) {
        boardMemoryAccess(address, true);
        return memory.writeByte(address, value);
    }

    public MC68020(long cyclesPerSecond) {
        super("Motorola 68020", cyclesPerSecond);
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

        // Reset vectors are read from physical address zero (VBR is cleared,
        // the reset exception itself does not go through the vector base).
        vbr = 0;
        ssp = read32(VEC_RESET_SSP);
        msp = ssp;
        pc = read32(VEC_RESET_PC);

        sr = SR_S | 0x0700;
        a[7] = ssp;

        usp = 0;
        sfc = 0;
        dfc = 0;
        cacr = 0;
        caar = 0;
        cpuStopped = false;
        lastExceptionVector = -1;
        lastExceptionPC = 0;
        cl = 0;
        lastIPL = 0;
    }

    // ========================================================================
    // Big-Endian memory access
    // ========================================================================
    protected int read16(int address) {
        int hi = boardReadMemoryByte(address) & 0xFF;
        int lo = boardReadMemoryByte((address + 1)) & 0xFF;
        return (hi << 8) | lo;
    }

    protected int read32(int address) {
        int b0 = boardReadMemoryByte(address) & 0xFF;
        int b1 = boardReadMemoryByte((address + 1)) & 0xFF;
        int b2 = boardReadMemoryByte((address + 2)) & 0xFF;
        int b3 = boardReadMemoryByte((address + 3)) & 0xFF;
        return (b0 << 24) | (b1 << 16) | (b2 << 8) | b3;
    }

    protected void write16(int address, int value) {
        boardWriteMemoryByte(address, (value >> 8) & 0xFF);
        boardWriteMemoryByte((address + 1), value & 0xFF);
    }

    protected void write32(int address, int value) {
        boardWriteMemoryByte(address, (value >> 24) & 0xFF);
        boardWriteMemoryByte((address + 1), (value >> 16) & 0xFF);
        boardWriteMemoryByte((address + 2), (value >> 8) & 0xFF);
        boardWriteMemoryByte((address + 3), value & 0xFF);
    }

    @Override
    public int readByte(int address) {
        return boardReadMemoryByte(address) & 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        return boardWriteMemoryByte(address, value & 0xFF);
    }

    // ========================================================================
    // Fetch
    // ========================================================================
    protected int fetchWord() {
        int val = read16(pc);
        pc = (pc + 2);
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

    // ========================================================================
    // Stack-pointer model (68020: USP / ISP / MSP, selected by the S and M
    // status-register bits).  a[7] is always the ACTIVE stack pointer; the
    // non-active pointers are stored in usp / ssp(=ISP) / msp(=MSP).
    //
    // spIndex(): 0 = user (USP), 1 = supervisor/interrupt (ISP, S=1,M=0),
    //            2 = supervisor/master (MSP, S=1,M=1).  Mirrors Musashi's
    //            REG_SP_BASE indexing.
    // ========================================================================

    private int spIndex() {
        if (!isSupervisor()) return 0;
        return (sr & SR_M) != 0 ? 2 : 1;
    }

    private void saveSp(int idx) {
        switch (idx) {
            case 0:
                usp = a[7];
                break;
            case 1:
                ssp = a[7];
                break;
            case 2:
                msp = a[7];
                break;
        }
    }

    private void loadSp(int idx) {
        switch (idx) {
            case 0:
                a[7] = usp;
                break;
            case 1:
                a[7] = ssp;
                break;
            case 2:
                a[7] = msp;
                break;
        }
    }

    /**
     * Toggles only the S bit (used when an exception/interrupt enters supervisor mode, and when
     * leaving it). M is preserved, matching the real 68020 (exceptions switch to the interrupt
     * stack only when M was 0; if master mode was active they stay on the master stack).
     */
    protected void setSupervisorMode(boolean s) {
        int oldIdx = spIndex();
        if (s && !isSupervisor()) {
            saveSp(0); // a[7] was USP
            sr |= SR_S;
            loadSp(spIndex()); // load ISP or MSP per current M
        } else if (!s && isSupervisor()) {
            saveSp(oldIdx); // a[7] was ISP/MSP per old M
            sr &= ~SR_S;
            loadSp(0); // load USP
        }
    }

    /** Full SR write, honouring S/M stack switching. */
    public void setSR(int value) {
        int oldIdx = spIndex();
        sr = value & 0xFFFF;
        int newIdx = spIndex();
        if (oldIdx != newIdx) {
            saveSp(oldIdx);
            loadSp(newIdx);
        }
    }

    protected int getInterruptMask() {
        return (sr & SR_IPM) >> 8;
    }

    protected void setInterruptMask(int level) {
        sr = (sr & ~SR_IPM) | ((level & 7) << 8);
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

    // 68020 trace is enabled by either trace bit (T0 or T1).
    protected boolean traceOn() {
        return (sr & (SR_T0 | SR_T1)) != 0;
    }

    protected void clearTrace() {
        sr &= ~(SR_T0 | SR_T1);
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
        return address;
    }

    private static final int[] SCALE_MUL = {1, 2, 4, 8};

    /**
     * 68020 indexed effective address decoder.
     *
     * <p>Decodes the brief and full extension-word formats for the two indexed addressing forms:
     * mode 6 (Address Register indirect with index, base register = A[reg]) and mode 7/reg 3 (PC
     * relative with index, base = PC, which points at the first extension word).
     *
     * <p>Layout (M68000PRM Figure 2-2 / Tables 2-1 & 2-2): brief (bit 8 = 0): D/A(15) Xn(14-12)
     * W/L(11) SCALE(10-9) 0(8) d8(7-0) full (bit 8 = 1): D/A(15) Xn(14-12) W/L(11) SCALE(10-9) 1(8)
     * BS(7) IS(6) BD-SIZE(5-4) 0(3) I/IS(2-0) followed by optional base displacement and, for the
     * memory-indirect forms, an outer displacement.
     */
    protected int indexedEA(int reg, boolean isPC, int size) {
        int base = isPC ? pc : a[reg]; // for PC, points to this ext word
        int ext = fetchWord();
        int scale = scaleMul((ext >> 9) & 3);
        int xn = (ext >> 12) & 7;
        boolean da = (ext & 0x8000) != 0;
        boolean wl = (ext & 0x0800) != 0;

        if ((ext & 0x0100) == 0) {
            // ---- Brief format: EA = base + d8 + Xn.sz*scale ----
            int disp = signExtendByte(ext & 0xFF);
            int xv = indexValue(da, xn, wl, scale);
            cl += 6;
            return busAddress(base + disp + xv);
        }

        // ---- Full format ----
        boolean bs = (ext & 0x0080) != 0; // base register suppress
        boolean isSup = (ext & 0x0040) != 0; // index suppress
        int bdSize = (ext >> 4) & 3; // 00 res, 01 null, 10 word, 11 long
        int iis = ext & 7; // index/indirect selection
        int odMode = iis & 3; // 1=null, 2=word, 3=long

        int bd;
        switch (bdSize) {
            case 2:
                bd = signExtendWord(fetchWord());
                cl += 4;
                break;
            case 3:
                bd = fetchLong();
                cl += 8;
                break;
            case 1:
                bd = 0;
                break; // null
            default:
                bd = 0;
                break; // reserved (treat null)
        }
        int baseVal = bs ? 0 : base;
        int index = isSup ? 0 : indexValue(da, xn, wl, scale);
        cl += 6;

        // iis 0 => no memory indirect action: EA = base + bd + [index]
        if (iis == 0) {
            return busAddress(baseVal + bd + index);
        }

        // Memory indirect action (the intermediate value is read from memory).
        boolean preindexed = !isSup && (iis & 4) == 0; // post if IS=0 & bit2=1
        int mid;
        if (preindexed) {
            mid = busAddress(baseVal + bd + index);
        } else {
            mid = busAddress(baseVal + bd);
        }
        int value = read32(mid);
        value = busAddress(value);

        int od = 0;
        switch (odMode) {
            case 2:
                od = signExtendWord(fetchWord());
                cl += 4;
                break;
            case 3:
                od = fetchLong();
                cl += 8;
                break;
            default:
                od = 0;
                break;
        }
        // postindexed adds the scaled index after the indirection
        return busAddress(value + (preindexed ? 0 : index) + od);
    }

    private int indexValue(boolean da, int xn, boolean wl, int scale) {
        int v = da ? a[xn] : d[xn];
        if (!wl) v = signExtendWord(v);
        return v * scale;
    }

    private int scaleMul(int code) {
        return SCALE_MUL[code & 3];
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
                return indexedEA(reg, false, size);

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
                            return indexedEA(reg, true, size);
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
                return indexedEA(reg, false, size);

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
                            return indexedEA(reg, true, size);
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
    protected boolean instructionTimingAllowed;
    /** Board-specific timing refinement; the standalone core keeps its legacy timings. */
    protected void beginInstructionTiming() {}

    protected int instructionCycles(int opcode, int accumulatedCycles) {
        return accumulatedCycles;
    }

    protected void advanceInstructionCycles(int count) {
        cycle(count);
    }

    @Override
    public void cycle() {
        super.cycle();
    }

    @Override
    public void step() {
        if (cpuStopped) {
            advanceInstructionCycles(4);
            checkInterrupts();
            return;
        }

        cl = 0;
        boolean traceEnabled = traceOn();

        checkInterrupts();

        int interruptCycles = cl;
        beginInstructionTiming();
        instructionTimingAllowed = true;

        try {
            currentOpcodePC = pc;
            int opcode = fetchWord();
            currentOpcode = opcode & 0xFFFF;
            executeOpcode(opcode);
        } catch (BusError e) {
            raiseBusError(e);
        }

        advanceInstructionCycles(
                interruptCycles
                        + (instructionTimingAllowed && !traceEnabled
                                ? instructionCycles(currentOpcode, cl - interruptCycles)
                                : cl - interruptCycles));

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
                returnAddr = (pc + 4);
            } else if (disp8 == 0xFF) {
                returnAddr = (pc + 6);
            } else {
                returnAddr = (pc + 2);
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
        // Erst Stack-Umschaltung, dann Push!
        setSupervisorMode(true);
        clearTrace();
        setInterruptMask(level);

        int vectorNumber = -1;
        if (interruptDevice instanceof InterruptAcknowledgeDevice) {
            vectorNumber =
                    ((InterruptAcknowledgeDevice) interruptDevice).acknowledgeInterrupt(level);
        }
        int vector =
                vectorNumber >= 0
                        ? (vectorNumber & 0xFF) * 4
                        : VEC_AUTOVECTOR_BASE + (level - 1) * 4;

        // 68020 format-$0 four-word exception frame: format/offset word (value =
        // the vector offset, format field 0), the program counter, then the SR
        // (SR ends up at (SP), PC at +2, format word at +6).  Pushed in reverse.
        pushWord(vector);
        pushLong(pc);
        pushWord(oldSR);

        pc = read32(vbr + vector);
        cl += 44;
    }

    // ========================================================================
    // Exception processing
    // ========================================================================
    protected void raiseException(int vector) {
        instructionTimingAllowed = false;
        int oldSR = sr;
        int stackedPC = exceptionStackPC(vector);
        lastExceptionVector = vector;
        lastExceptionPC = stackedPC;
        setSupervisorMode(true);
        clearTrace();

        // 68020 format-$0 four-word exception frame (SR, PC, format/offset).
        pushWord(vector);
        pushLong(stackedPC);
        pushWord(oldSR);

        pc = read32(vbr + vector);
        cl += 34;
    }

    // FIX 2.13: Double-Bus-Fault-Detection. Wenn beim Stack-Frame-Aufbau
    // selbst eine Bus/Address-Exception auftritt, würde der echte 68000 in
    // den HALT-State gehen (LED leuchtet permanent). Ohne Schutz hätten wir
    // hier einen StackOverflowError in Java.
    private boolean inBusErrorHandler;

    protected void raiseBusError(BusError error) {
        instructionTimingAllowed = false;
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
        int stackedPC = currentOpcodePC;
        // FIX 2.13: korrekten Vector wählen (Address Error 0x00C vs Bus
        // Error 0x008). Format des 14-Byte-Stack-Frame ist identisch laut
        // M68000UM Section 6.3.9.1.
        int vec = error.addressError ? VEC_ADDRESS_ERROR : VEC_BUS_ERROR;
        lastExceptionVector = vec;
        lastExceptionPC = stackedPC;
        setSupervisorMode(true);
        clearTrace();

        // Function-Code (FC2-FC0) ist hier vereinfacht: bit 0 = R/W,
        // bit 1 = Instruction/Data (immer Data hier), bit 2 = FC2 (Supervisor=1).
        int functionCode =
                (error.read ? 0x10 : 0x00)
                        | 0x02 // I/N: Data access
                        | (isSupervisor() ? 0x04 : 0x00); // Supervisor flag
        a[7] -= 14;
        write16(a[7], functionCode);
        write16(a[7] + 2, (error.address >>> 16) & 0xFFFF);
        write16(a[7] + 4, error.address & 0xFFFF);
        write16(a[7] + 6, currentOpcode);
        write16(a[7] + 8, oldSR);
        write32(a[7] + 10, stackedPC);

        pc = read32(vbr + vec);
        cl += 50;
        inBusErrorHandler = false;
    }

    private int exceptionStackPC(int vector) {
        if (vector == VEC_ILLEGAL
                || vector == VEC_LINE_A
                || vector == VEC_LINE_F
                || vector == VEC_PRIVILEGE) {
            return currentOpcodePC;
        }
        return pc;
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

        // ---- 68020-only instructions that live in the reserved slots of the
        // 68000's 0x0xxx nibble (verified against Musashi): CAS2, CAS, MOVES,
        // CHK2/CMP2.  They must be caught here, before the 68000 immediate /
        // bit-manipulation decoders re-run them.
        if ((opcode & 0xF000) == 0x0000) {
            if (opcode == 0x0CFC) {
                opCAS2(SIZE_WORD);
                return;
            }
            if (opcode == 0x0EFC) {
                opCAS2(SIZE_LONG);
                return;
            }
            int b = (opcode >> 6) & 3; // size field of the sub-encodings
            if ((opcode & 0xFFC0) == 0x0AC0) {
                opCAS(SIZE_BYTE, opcode);
                return;
            }
            if ((opcode & 0xFFC0) == 0x0CC0) {
                opCAS(SIZE_WORD, opcode);
                return;
            }
            if ((opcode & 0xFFC0) == 0x0EC0) {
                opCAS(SIZE_LONG, opcode);
                return;
            }
            // CHK2/CMP2: 0x00C0 (byte), 0x02C0 (word), 0x04C0 (long).
            if ((opcode & 0xFFC0) == 0x00C0) {
                opCMP2CHK2(SIZE_BYTE, opcode);
                return;
            }
            if ((opcode & 0xFFC0) == 0x02C0) {
                opCMP2CHK2(SIZE_WORD, opcode);
                return;
            }
            if ((opcode & 0xFFC0) == 0x04C0) {
                opCMP2CHK2(SIZE_LONG, opcode);
                return;
            }
            // MOVES: whole 0x0E00 block.
            if ((opcode & 0xFF00) == 0x0E00) {
                int sz = (opcode >> 6) & 3;
                if (sz == 3) {
                    raiseException(VEC_ILLEGAL);
                    return;
                }
                opMOVES(sz, opcode);
                return;
            }
        }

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
            // Reserved immediate size (11) is used by the 68020 for CAS / CAS2 /
            // CHK2 / CMP2.  Not yet implemented here; raise Illegal so the
            // encoding is never silently re-run as an immediate ALU op.
            if (size == 3) {
                raiseException(VEC_ILLEGAL);
                return;
            }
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
    }

    // ========================================================================
    // 0x4 - Miscellaneous
    // ========================================================================
    protected void decode4(int opcode) {
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;

        // 68020 32-bit multiply / divide (opcode word $4C00 / $4C40).
        if ((opcode & 0xFFC0) == 0x4C00) {
            opMULL(opcode);
            return;
        }
        if ((opcode & 0xFFC0) == 0x4C40) {
            opDIVL(opcode);
            return;
        }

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
        } else if ((opcode & 0xFFF8) == 0x49C0) {
            opEXTB(reg);
        } else if ((opcode & 0xFFF8) == 0x4840) {
            opSWAP(reg);
        } else if ((opcode & 0xFFC0) == 0x4840 && mode != 0) {
            opPEA(mode, reg);
        } else if ((opcode & 0xFFC0) == 0x4800) {
            opNBCD(mode, reg);
        } else if (opcode == 0x4AFC) {
            raiseException(VEC_ILLEGAL);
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
        } else if (opcode == 0x4E74) {
            opRTD();
        } else if (opcode == 0x4E7A) {
            opMOVECfromControl(); // 0x4E7A = "movec cr": control reg -> register
        } else if (opcode == 0x4E7B) {
            opMOVECtoControl(); // 0x4E7B = "movec rc": register -> control reg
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

        // TRAPcc (68020): 0101 cccc 1111 1LLL, LLL = 100 (no imm),
        // 010 (.w) or 011 (.l).
        if ((opcode & 0xF000) == 0x5000) {
            int low = opcode & 0xFF;
            if (low == 0xFC || low == 0xFA || low == 0xFB) {
                opTRAPcc(opcode, low);
                return;
            }
        }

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
        int basePC = pc; // PC after opcode word (displacement base)
        int offset;
        if (disp8 == 0) {
            offset = signExtendWord(fetchWord());
        } else if (disp8 == 0xFF) {
            // 68020 long branches use $ff in the opcode, not a zero word.
            offset = fetchLong();
        } else {
            offset = signExtendByte(disp8);
        }

        if (cond == 0) {
            // BRA
            pc = (basePC + offset);
            cl += 10;
            return;
        }

        if (cond == 1) {
            // BSR
            pushLong(pc);
            pc = (basePC + offset);
            cl += 18;
            return;
        }

        // Bcc
        boolean taken = testCondition(cond);
        if (taken) {
            pc = (basePC + offset);
            cl += 10;
        } else {
            cl += (disp8 == 0) ? 12 : 8;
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
        cl += 4;
    }

    // ========================================================================
    // 0x8 - OR / DIVU / DIVS / SBCD
    // ========================================================================
    protected void decode8(int opcode) {
        int reg = (opcode >> 9) & 7;
        int mode = (opcode >> 3) & 7;
        int srcReg = opcode & 7;
        int size = (opcode >> 6) & 3;

        // 68020 PACK / UNPK (opcode words $8140 / $8180, register or memory).
        // bits 15-12=1000, bit8=1; PACK bit6=1, UNPK bit7=1.
        if ((opcode & 0xF1F0) == 0x8140) {
            opPACK(opcode);
            return;
        }
        if ((opcode & 0xF1F0) == 0x8180) {
            opUNPK(opcode);
            return;
        }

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
                cl += (size == SIZE_LONG) ? 8 : 4;
            } else {
                int ea = calcEA(mode, srcReg, size);
                int src = d[reg] & sizeMask(size);
                int dst = readEA(ea, size);
                int result = src | dst;
                setFlagsLogical(size, result);
                writeEA(ea, size, result);
                cl += (size == SIZE_LONG) ? 12 : 8;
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
            cl += 8;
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
                cl += (size == SIZE_LONG) ? 8 : 4;
            } else {
                // SUB Dn,<ea>
                int ea = calcEA(mode, srcReg, size);
                int src = d[reg] & sizeMask(size);
                int dst = readEA(ea, size);
                int result = dst - src;
                setFlagsSub(size, src, dst, result);
                writeEA(ea, size, result);
                cl += (size == SIZE_LONG) ? 12 : 8;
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
            cl += (size == SIZE_LONG) ? 12 : 8;
        } else {
            // CMP <ea>,Dn
            int src = readOperand(mode, srcReg, size);
            int dst = d[reg] & sizeMask(size);
            int result = dst - src;
            setFlagsCmp(size, src, dst, result);
            cl += (size == SIZE_LONG) ? 6 : 4;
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
            cl += 6;
        } else if ((opcode & 0xF1F8) == 0xC148) {
            // EXG An,An
            int tmp = a[reg];
            a[reg] = a[srcReg];
            a[srcReg] = tmp;
            cl += 6;
        } else if ((opcode & 0xF1F8) == 0xC188) {
            // EXG Dn,An
            int tmp = d[reg];
            d[reg] = a[srcReg];
            a[srcReg] = tmp;
            cl += 6;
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
                cl += (size == SIZE_LONG) ? 8 : 4;
            } else {
                int ea = calcEA(mode, srcReg, size);
                int src = d[reg] & sizeMask(size);
                int dst = readEA(ea, size);
                int result = src & dst;
                setFlagsLogical(size, result);
                writeEA(ea, size, result);
                cl += (size == SIZE_LONG) ? 12 : 8;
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
            cl += 8;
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
                cl += (size == SIZE_LONG) ? 8 : 4;
            } else {
                // ADD Dn,<ea>
                int ea = calcEA(mode, srcReg, size);
                int src = d[reg] & sizeMask(size);
                int dst = readEA(ea, size);
                int result = dst + src;
                setFlagsAdd(size, src, dst, result);
                writeEA(ea, size, result);
                cl += (size == SIZE_LONG) ? 12 : 8;
            }
        }
    }

    // ========================================================================
    // 0xE - Shift/Rotate
    // ========================================================================
    protected void decodeE(int opcode) {
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;

        // 68020 bit-field instructions vs the data-register shift/rotate and
        // word memory shift/rotate forms that share line-E.  A bit-field
        // opcode always has bit 11 set AND the EA size/mode field set to the
        // 0xC0 form (bits 7-6 = 11); the data-register shifts/rotates (which
        // also live at 0xE800-0xEFFF, e.g. ASL.L #n,Dn) never do.  A blanket
        // 0xE800 top-nibble test would wrongly swallow those shifts.
        if ((opcode & 0x08C0) == 0x08C0) {
            opBF(opcode, mode, reg);
            return;
        }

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
            cl += 6 + 2 * count;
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
            case 0: // ASR: sign-extend first, saturate Java's masked shift count.
                int signed = (val ^ signBit) - signBit;
                carry = ((signed >> Math.min(count - 1, 31)) & 1) != 0;
                result = (signed >> Math.min(count, 31)) & mask;
                break;
            case 1: // LSR
                carry = count <= 32 && ((val >>> (count - 1)) & 1) != 0;
                result = count >= 32 ? 0 : val >>> count;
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
            case 1: // LSL
                int bits = 8 << size;
                carry = count <= bits && ((val >>> (bits - count)) & 1) != 0;
                result = count >= bits ? 0 : (val << count) & mask;
                // ASL overflows if any adjacent sign bits differ during the shift.
                if (type == 0) {
                    int transitions = (val ^ (val << 1)) & mask;
                    overflow = (transitions >>> Math.max(0, bits - count)) != 0;
                }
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
        int addr = (a[addrReg] + disp);
        boolean toMemory = (opcode & 0x0080) != 0;
        boolean isLong = (opcode & 0x0040) != 0;

        if (toMemory) {
            int value = d[dataReg];
            if (isLong) {
                writeByte(addr, (value >>> 24) & 0xFF);
                writeByte((addr + 2), (value >>> 16) & 0xFF);
                writeByte((addr + 4), (value >>> 8) & 0xFF);
                writeByte((addr + 6), value & 0xFF);
                cl += 24;
            } else {
                writeByte(addr, (value >>> 8) & 0xFF);
                writeByte((addr + 2), value & 0xFF);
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
                                | ((readByte((addr + 2)) & 0xFF) << 16)
                                | ((readByte((addr + 4)) & 0xFF) << 8)
                                | (readByte((addr + 6)) & 0xFF);
                d[dataReg] = value;
                cl += 24;
            } else {
                value = ((readByte(addr) & 0xFF) << 8) | (readByte((addr + 2)) & 0xFF);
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
        // Use sub flags: subtracting dst from 0
        sr |= SR_Z; // NEGX: Z is only cleared, never set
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
        cl += (size == SIZE_LONG) ? 12 : 8;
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
        cl += 4;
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
        cl += 4;
    }

    protected void opEXTL(int reg) {
        d[reg] = (short) d[reg]; // sign-extend Word → Long
        setFlagsLogical(SIZE_LONG, d[reg]);
        cl += 4;
    }

    /** EXT.B Dn (68020): sign-extend byte 0..7 to long. */
    protected void opEXTB(int reg) {
        d[reg] = (byte) (d[reg] & 0xFF); // sign-extend Byte → Long
        setFlagsLogical(SIZE_LONG, d[reg]);
        cl += 4;
    }

    /**
     * RTD #<disp> (68010+): pop the return PC, then add the signed 16-bit immediate displacement to
     * the stack pointer.
     */
    protected void opRTD() {
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        int disp = signExtendWord(fetchWord());
        pc = popLong();
        a[7] += disp;
        cl += 20;
    }

    // ========================================================================
    // MOVEC (68010+, supervisor only).  Reads/writes the 68020 control
    // registers.  Second-word layout: D/A(15) An/Dn(14-12) control-reg(11-0).
    // ========================================================================
    protected void opMOVECtoControl() {
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        int w2 = fetchWord();
        boolean da = (w2 & 0x8000) != 0;
        int reg = (w2 >> 12) & 7;
        int creg = w2 & 0x0FFF;
        int value = da ? a[reg] : d[reg];
        setControlReg(creg, value);
        cl += 12;
    }

    protected void opMOVECfromControl() {
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        int w2 = fetchWord();
        boolean da = (w2 & 0x8000) != 0;
        int reg = (w2 >> 12) & 7;
        int creg = w2 & 0x0FFF;
        int value = getControlReg(creg);
        if (da) a[reg] = value;
        else d[reg] = value;
        cl += 12;
    }

    protected int getControlReg(int creg) {
        switch (creg) {
            case CR_SFC:
                return sfc;
            case CR_DFC:
                return dfc;
            case CR_CACR:
                return cacr;
            case CR_USP:
                return isSupervisor() ? usp : a[7];
            case CR_VBR:
                return vbr;
            case CR_CAAR:
                return caar;
            case CR_MSP:
                return (isSupervisor() && (sr & SR_M) != 0) ? a[7] : msp;
            case CR_ISP:
                return (isSupervisor() && (sr & SR_M) == 0) ? a[7] : ssp;
            default:
                return 0; // unsupported control register → 0
        }
    }

    protected void setControlReg(int creg, int value) {
        switch (creg) {
            case CR_SFC:
                sfc = value & 7;
                break;
            case CR_DFC:
                dfc = value & 7;
                break;
            case CR_CACR:
                cacr = value;
                break; // 68020: I-cache flags, no-op
            case CR_USP:
                if (!isSupervisor()) a[7] = value;
                else usp = value;
                break;
            case CR_VBR:
                vbr = value & ~3;
                break;
            case CR_CAAR:
                caar = value;
                break;
            case CR_MSP:
                if (isSupervisor() && (sr & SR_M) != 0) a[7] = value;
                else msp = value;
                break;
            case CR_ISP:
                if (isSupervisor() && (sr & SR_M) == 0) a[7] = value;
                else ssp = value;
                break;
            default:
                break; // unsupported / write-protected: ignore
        }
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
        pc = popLong();
        cl += 16;
    }

    protected void opRTE() {
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        // Discard any throwaway (format $1) frames on top, then return via the
        // real 68020 format-$0 four-word frame that raiseException stacked.
        for (int guard = 0; guard < 8; guard++) {
            int fmtWord = read16(a[7] + 6) & 0xFFFF;
            int fmt = (fmtWord >> 12) & 0xF;
            if (fmt == 1) {
                a[7] += 8; // throwaway frame: discard 8 bytes
                cl += 8;
                continue;
            }
            if (fmt != 0) {
                // Invalid stack format: format-error exception (faulty frame
                // is left intact below the newly stacked frame).
                raiseException(VEC_FORMAT);
                return;
            }
            // format $0: SR (SP), PC (+2), format/offset word (+6).
            int newSR = popWord();
            int newPC = popLong();
            popWord(); // format/offset word
            pc = newPC;
            setSR(newSR);
            cl += 20;
            return;
        }
        raiseException(VEC_FORMAT); // too many throwaways / corrupt
    }

    protected void opRTR() {
        int ccr = popWord();
        setCCR(ccr & 0xFF);
        pc = popLong();
        cl += 20;
    }

    protected void opTRAPV() {
        if (flagV()) {
            raiseException(VEC_TRAPV);
        }
        cl += 4;
    }

    protected void opJMP(int mode, int reg) {
        int ea = calcEA(mode, reg, SIZE_LONG);
        pc = ea;
        cl += 8;
    }

    protected void opJSR(int mode, int reg) {
        int ea = calcEA(mode, reg, SIZE_LONG);
        pushLong(pc);
        pc = ea;
        cl += 16;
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
            cl += (size == SIZE_LONG) ? 12 : 8;
        }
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
            cl += (size == SIZE_LONG) ? 12 : 8;
        }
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
                pc = (basePC + disp);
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
            sr |= SR_Z;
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
            sr |= SR_Z;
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
            sr |= SR_Z;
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
            sr |= SR_Z;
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
        cl += 70;
    }

    protected void opMULS(int reg, int mode, int srcReg) {
        int src = signExtendWord(readOperand(mode, srcReg, SIZE_WORD));
        int dst = signExtendWord(d[reg] & 0xFFFF);
        int result = dst * src;
        d[reg] = result;
        setFlagsLogical(SIZE_LONG, d[reg]);
        cl += 70;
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
    // 32-bit multiply / divide (68020).
    //
    // MULS.L/MULU.L  opcode word 0x4C00-0x4C3F, DIVS.L/DIVU.L 0x4C40-0x4C7F.
    // Second (extension) word:
    //   bit 11  signed/unsigned  (1 = signed MULS/DIVS)
    //   bit 10  64-bit form      (1 = Dh:Dl result/operand)
    //   (word2 >> 12) & 7        Dl  (primary register)
    //   word2 & 7                Dh  (high / remainder register)
    // Semantics cross-checked against Musashi m68k_op_mull_32 / m68k_op_divl_32.
    // ========================================================================

    protected void opMULL(int opcode) {
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;
        int w2 = fetchWord();
        boolean signedOp = (w2 & 0x0800) != 0;
        boolean is64 = (w2 & 0x0400) != 0;
        int dl = (w2 >> 12) & 7;
        int dh = w2 & 7;

        long src = readOperand(mode, reg, SIZE_LONG) & 0xFFFFFFFFL;
        long dst = d[dl] & 0xFFFFFFFFL;
        long mul;
        if (signedOp) {
            mul = (long) (int) src * (long) (int) dst;
        } else {
            mul = src * dst; // full 64-bit unsigned product
        }
        int lo = (int) mul;
        int hi = (int) (mul >>> 32);

        sr &= ~(SR_N | SR_Z | SR_V | SR_C);
        if (is64) {
            d[dh] = hi;
            d[dl] = lo;
            setFlag(SR_N, (mul < 0)); // 64-bit sign
            setFlag(SR_Z, (hi | lo) == 0);
            // V is always clear for the 64-bit form
        } else {
            d[dl] = lo;
            setFlag(SR_N, (lo < 0));
            setFlag(SR_Z, lo == 0);
            if (signedOp) {
                // V set if high word is not the sign-extension of the low word
                boolean sign = (lo < 0);
                setFlag(SR_V, (hi != (sign ? -1 : 0)));
            } else {
                setFlag(SR_V, hi != 0);
            }
        }
        cl += (is64 ? 54 : 44);
    }

    protected void opDIVL(int opcode) {
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;
        int w2 = fetchWord();
        boolean signedOp = (w2 & 0x0800) != 0;
        boolean is64 = (w2 & 0x0400) != 0;
        int dl = (w2 >> 12) & 7;
        int dh = w2 & 7;

        long divisor = readOperand(mode, reg, SIZE_LONG) & 0xFFFFFFFFL;
        if (divisor == 0) {
            raiseException(VEC_DIVZERO);
            return;
        }

        long dividend;
        if (is64) {
            dividend = (((long) d[dh]) << 32) | (d[dl] & 0xFFFFFFFFL);
        } else {
            dividend = d[dl] & 0xFFFFFFFFL;
        }

        long quotient, remainder;
        if (signedOp) {
            long sd = (int) divisor; // sign-extended 32-bit divisor
            if (is64) {
                quotient = dividend / sd;
                remainder = dividend % sd;
            } else {
                long sdd = (int) dividend; // 32-bit signed dividend
                quotient = sdd / sd;
                remainder = sdd % sd;
            }
            // Overflow if quotient does not fit in a signed 32-bit value.
            if (quotient > 0x7FFFFFFFL || quotient < -0x80000000L) {
                sr &= ~(SR_V | SR_N | SR_Z | SR_C);
                sr |= SR_V;
                cl += 90;
                return;
            }
        } else {
            long ud = divisor; // unsigned 32-bit divisor
            if (is64) {
                quotient = dividend / ud;
                remainder = dividend % ud;
                if (quotient > 0xFFFFFFFFL) {
                    sr &= ~(SR_V | SR_N | SR_Z | SR_C);
                    sr |= SR_V;
                    cl += 90;
                    return;
                }
            } else {
                quotient = dividend / ud; // dividend is 32-bit, quotient < 2^32
                remainder = dividend % ud;
            }
        }

        d[dh] = (int) remainder;
        d[dl] = (int) quotient;
        sr &= ~(SR_V | SR_N | SR_Z | SR_C);
        setFlag(SR_N, quotient < 0);
        setFlag(SR_Z, quotient == 0);
        cl += (is64 ? 116 : 90);
    }

    // ========================================================================
    // CAS (Compare And Swap, 68020).  Semantics cross-checked against Musashi
    // m68k_op_cas_*.
    // ========================================================================
    protected void opCAS(int size, int opcode) {
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;
        int w2 = fetchWord();
        int dc = w2 & 7; // compare register
        int du = (w2 >> 6) & 7; // update register

        int ea = calcEA(mode, reg, size);
        int dest = readEA(ea, size);
        int compare = d[dc] & sizeMask(size);
        int result = dest - compare;
        setFlagsCmp(size, compare, dest, result);

        if (!flagZ()) {
            // not equal: compare register := dest (only the operand bits)
            int mask = sizeMask(size);
            d[dc] = (d[dc] & ~mask) | (dest & mask);
        } else {
            // equal: write the update register to the destination
            writeEA(ea, size, d[du]);
        }
        cl += (size == SIZE_LONG) ? 16 : 12;
    }

    // ========================================================================
    // CAS2 (Compare And Swap dual operands, 68020), word/long only.
    // Cross-checked against Musashi m68k_op_cas2_*.
    // ========================================================================
    protected void opCAS2(int size) {
        int w2 = fetchLong(); // 32-bit register-select word
        // pair 1
        boolean r1a = (w2 & (1 << 31)) != 0;
        int e1 = (w2 >> 28) & 7;
        int cmp1 = (w2 >> 16) & 7;
        int up1 = (w2 >> 22) & 7;
        // pair 2
        boolean r2a = (w2 & (1 << 15)) != 0;
        int e2 = (w2 >> 12) & 7;
        int cmp2 = w2 & 7;
        int up2 = (w2 >> 6) & 7;

        int ea1 = r1a ? a[e1] : d[e1]; // EA registers are address registers only
        int ea2 = r2a ? a[e2] : d[e2];
        ea1 = busAddress(ea1);
        ea2 = busAddress(ea2);

        int dest1 = readEA(ea1, size);
        int c1 = d[cmp1] & sizeMask(size);
        int r1 = dest1 - c1;
        setFlagsCmp(size, c1, dest1, r1);

        if (flagZ()) {
            int dest2 = readEA(ea2, size);
            int c2 = d[cmp2] & sizeMask(size);
            int r2 = dest2 - c2;
            setFlagsCmp(size, c2, dest2, r2);
            if (flagZ()) {
                writeEA(ea1, size, d[up1]);
                writeEA(ea2, size, d[up2]);
                cl += 16;
                return;
            }
            int mask2 = sizeMask(size);
            d[cmp2] = (d[cmp2] & ~mask2) | (dest2 & mask2);
        }
        int mask1 = sizeMask(size);
        d[cmp1] = (d[cmp1] & ~mask1) | (dest1 & mask1);
        cl += 16;
    }

    // ========================================================================
    // CHK2 / CMP2 (68020): compare a register against an inclusive [lower,
    // upper] bound pair located at <ea> and <ea+size>.  C is set when the
    // register is OUT of range (wrapping compare); Z reflects equality with a
    // bound.  CHK2 additionally traps (CHK) when out of range.
    // Cross-checked against Musashi m68k_op_chk2cmp2_*.
    // ========================================================================
    protected void opCMP2CHK2(int size, int opcode) {
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;
        int w2 = fetchWord();
        boolean chk = (w2 & 0x0800) != 0; // bit 11: CHK2 vs CMP2
        boolean isAddr = (w2 & 0x8000) != 0; // bit 15: compare an address reg
        int rn = (w2 >> 12) & 7;

        int ea = calcEA(mode, reg, size);
        int lo = readEA(ea, size);
        int hi = readEA(ea + sizeBytes(size), size);

        int val;
        if (isAddr) {
            val = a[rn]; // full 32-bit register
        } else {
            val = d[rn];
            if (size == SIZE_BYTE) val = signExtendByte(val);
            else if (size == SIZE_WORD) val = signExtendWord(val);
        }
        // sign extend bounds to compare as signed
        int sLo, sHi, sVal;
        if (size == SIZE_BYTE) {
            sLo = signExtendByte(lo);
            sHi = signExtendByte(hi);
            sVal = signExtendByte(val);
        } else if (size == SIZE_WORD) {
            sLo = signExtendWord(lo);
            sHi = signExtendWord(hi);
            sVal = signExtendWord(val);
        } else {
            sLo = lo;
            sHi = hi;
            sVal = val;
        }

        // Z: set if value equals a bound
        setFlag(SR_Z, (sVal == sLo) || (sVal == sHi));
        // C: set if out of [lo,hi] (wrapping).  If lo<=hi then out = v<lo||v>hi,
        // else the interval wraps and out = v>hi && v<lo.
        boolean out;
        if (sLo <= sHi) out = (sVal < sLo) || (sVal > sHi);
        else out = (sVal < sLo) && (sVal > sHi);
        setFlag(SR_C, out);
        sr &= ~(SR_N | SR_V); // N,V cleared by CHK2/CMP2

        if (chk && out) {
            raiseException(VEC_CHK);
        }
        cl += (size == SIZE_LONG) ? 40 : 30;
    }

    // ========================================================================
    // MOVES (68010+, supervisor only).  Transfers between an EA and a data or
    // address register, using the alternate function code registers.  JEMU has
    // a single flat address space, so SFC/DFC are honoured only as stored
    // values and the memory access uses the normal bus.
    // Cross-checked against Musashi m68k_op_moves_*.
    // ========================================================================
    protected void opMOVES(int size, int opcode) {
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        int mode = (opcode >> 3) & 7;
        int reg = opcode & 7;
        int w2 = fetchWord();
        boolean toMem = (w2 & 0x0800) != 0; // bit 11: register -> memory
        boolean isAddr = (w2 & 0x8000) != 0; // bit 15: use an address register
        int rn = (w2 >> 12) & 7;

        int ea = calcEA(mode, reg, size);
        if (ea < 0) {
            raiseException(VEC_ILLEGAL);
            return;
        } // MOVES EA is memory

        if (toMem) {
            int value = isAddr ? a[rn] : d[rn];
            writeEA(ea, size, value);
        } else {
            int value = readEA(ea, size);
            if (isAddr) {
                if (size == SIZE_WORD) value = signExtendWord(value);
                // byte to address reg is illegal; guarded by operand rules
                a[rn] = value;
            } else {
                int mask = sizeMask(size);
                d[rn] = (d[rn] & ~mask) | (value & mask);
            }
        }
        cl += (size == SIZE_LONG) ? 16 : 12;
    }

    // ========================================================================
    // TRAPcc (68020): trap (vector 7 = $1C) when the condition is true.  An
    // optional signed word/long immediate is read but (like a real CPU with no
    // co-processor meaning) ignored apart from advancing the PC.
    // ========================================================================
    protected void opTRAPcc(int opcode, int low) {
        int cond = (opcode >> 8) & 0xF;
        if (low == 0xFA) fetchWord(); // .w immediate
        else if (low == 0xFB) fetchLong(); // .l immediate
        if (testCondition(cond)) {
            raiseException(VEC_TRAPV); // TRAPcc uses exception vector $1C (same as TRAPV)
        }
        cl += 10;
    }

    // ========================================================================
    // ========================================================================
    // Bit-field instructions (68020): BFTST/BFEXTU/BFCHG/BFEXTS/BFCLR/BFFFO/
    // BFSET/BFINS.  Semantics cross-checked against Musashi's m68k_op_bf*_32.
    //
    // Second-word layout (as decoded by Musashi):
    //   bits 15-12 : result / insert register
    //   bit  11    : offset is in a data register (dynamic)
    //   bits 10-6  : immediate offset (0..31); dynamic offset register number
    //                is bits 8-6
    //   bit   5    : width is in a data register (dynamic)
    //   bits  4-0  : immediate width (0 => 32); dynamic width register number
    //                is bits 2-0
    //
    // Bit numbering: for a data register the field MSB is bit "offset" counted
    // from the register MSB (bit 31), wrapping modulo 32.  For a memory
    // operand the field MSB is bit "offset" counted from the MSB of the byte
    // at the effective address (offset is a signed value).
    // ========================================================================
    protected void opBF(int opcode, int mode, int reg) {
        int kind = (opcode >> 8) & 0x7; // 0=BFTST 1=BFEXTU 2=BFCHG 3=BFEXTS
        // 4=BFCLR 5=BFFFO 6=BFSET 7=BFINS
        int w2 = fetchWord();
        int resReg = (w2 >> 12) & 7;
        boolean dynOffset = (w2 & 0x0800) != 0;
        boolean dynWidth = (w2 & 0x0020) != 0;

        long offset;
        int width;
        if (dynOffset) offset = d[(w2 >> 6) & 7];
        else offset = (w2 >> 6) & 31;
        if (dynWidth) width = d[w2 & 7];
        else width = w2 & 31;
        width = ((width - 1) & 31) + 1; // 1..32  (immediate 0 => 32)

        boolean regForm = (mode == 0); // base is a data register
        int baseReg = reg; // for the register form
        int ea = 0;
        if (!regForm) {
            ea = calcEA(mode, reg, SIZE_BYTE);
        }

        // Read the ORIGINAL field (for flags, and for the read-only / modify ops).
        long field =
                regForm
                        ? fieldReg(d[baseReg], (int) (offset & 31), width)
                        : fieldMem(ea, offset, width);

        int modField; // value to write back (width bits)
        boolean write = false;
        boolean insOp = (kind == 7);

        switch (kind) {
            case 0: // BFTST - read only
                break;
            case 1: // BFEXTU - extract, right justified
                d[resReg] = (int) field;
                break;
            case 2: // BFCHG - toggle
                modField = (int) (field ^ maskLow(width));
                if (regForm) d[reg] = writeFieldReg(d[reg], (int) (offset & 31), width, modField);
                else writeFieldMem(ea, offset, width, modField);
                write = true;
                break;
            case 3: // BFEXTS - extract, sign extended (32-bit domain)
                d[resReg] = signExtendField((int) (field & maskLow(width)), width);
                break;
            case 4: // BFCLR - clear
                modField = 0;
                if (regForm) d[reg] = writeFieldReg(d[reg], (int) (offset & 31), width, 0);
                else writeFieldMem(ea, offset, width, 0);
                write = true;
                break;
            case 5:
                { // BFFFO - find first one
                    long f = field;
                    long pos = offset;
                    for (int i = 0; i < width; i++) {
                        if (((f >> (width - 1 - i)) & 1) != 0) break;
                        pos++;
                    }
                    d[resReg] = (int) pos;
                    break;
                }
            case 6: // BFSET - set
                modField = (int) (field | maskLow(width));
                if (regForm) d[reg] = writeFieldReg(d[reg], (int) (offset & 31), width, modField);
                else writeFieldMem(ea, offset, width, modField);
                write = true;
                break;
            case 7:
                { // BFINS - insert source register's low width bits
                    long src = d[resReg] & 0xFFFFFFFFL;
                    int insField = (int) (src & maskLow(width));
                    if (regForm)
                        d[reg] = writeFieldReg(d[reg], (int) (offset & 31), width, insField);
                    else writeFieldMem(ea, offset, width, insField);
                    field = src & maskLow(width); // flags reflect the inserted field
                    break;
                }
        }

        // ---- condition codes ----
        if (kind == 3) {
            int sx = signExtendField((int) (field & maskLow(width)), width);
            setFlag(SR_N, (sx & 0x80000000) != 0);
            setFlag(SR_Z, sx == 0);
        } else {
            long f = field & maskLow(width);
            setFlag(SR_N, width >= 1 && ((f >> (width - 1)) & 1) != 0);
            setFlag(SR_Z, f == 0);
        }
        sr &= ~(SR_V | SR_C);
        cl += regForm ? 10 : 18;
    }

    // ---- field helpers (all widths 1..32) --------------------------------

    /** Mask with the low `width` bits set (width<=32). */
    private long maskLow(int width) {
        if (width >= 32) return 0xFFFFFFFFL;
        return (1L << width) - 1;
    }

    /** Sign-extend a `width`-bit value (taken from the low bits of `v`) to 32 bits. */
    private int signExtendField(int v, int width) {
        int shifted = v << (32 - width); // width<32 -> width==32 -> no shift
        return shifted >> (32 - width);
    }

    /** Field of a data register: bit `off` from MSB, wrapping mod 32. */
    private long fieldReg(int regVal, int off, int width) {
        long rot = Integer.rotateLeft(regVal, off) & 0xFFFFFFFFL;
        return rot >>> (32 - width);
    }

    /** Register write-back: place the width-bit field at bit `off` from MSB. */
    private int writeFieldReg(int regVal, int off, int width, int newField) {
        long top = 0xFFFFFFFFL << (32 - width); // width bits at top
        long mask = Integer.rotateRight((int) (top & 0xFFFFFFFFL), off) & 0xFFFFFFFFL;
        long ins = (0xFFFFFFFFL & newField) << (32 - width);
        ins = Integer.rotateRight((int) (ins & 0xFFFFFFFFL), off) & 0xFFFFFFFFL;
        return (int) (((regVal & 0xFFFFFFFFL) & ~mask | ins) & 0xFFFFFFFFL);
    }

    /** Read a memory field: bit `off` (signed) counted from MSB of byte `ea`. */
    private long fieldMem(int ea, long off, int width) {
        long v = 0;
        for (int i = 0; i < width; i++) v = (v << 1) | readMemBit(ea, off + i);
        return v;
    }

    /** Write a memory field (width bits) at signed bit offset `off`. */
    private void writeFieldMem(int ea, long off, int width, int newField) {
        for (int i = 0; i < width; i++) {
            int bit = (newField >> (width - 1 - i)) & 1;
            writeMemBit(ea, off + i, bit);
        }
    }

    /** Memory bit access; absolute bit position = ea*8 + pos (pos signed). */
    private int readMemBit(int ea, long pos) {
        long bit = ((long) ea & 0xFFFFFFFFL) * 8 + pos;
        int addr = (int) Math.floorDiv(bit, 8);
        int bitInByte = (int) Math.floorMod(bit, 8);
        return (readByte(addr) >> (7 - bitInByte)) & 1;
    }

    private void writeMemBit(int ea, long pos, int val) {
        long bit = ((long) ea & 0xFFFFFFFFL) * 8 + pos;
        int addr = (int) Math.floorDiv(bit, 8);
        int bitInByte = (int) Math.floorMod(bit, 8);
        int b = readByte(addr) & 0xFF;
        int m = 1 << (7 - bitInByte);
        b = val != 0 ? (b | m) : (b & ~m);
        writeByte(addr, b);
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
    // 68020 PACK / UNPK  (opcode words $8140/$8180, RM bit = opcode bit 3)
    // Musashi notes DX/DY are reversed relative to Motorola's docs: source is
    // the field at bits 2-0, destination at bits 11-9. No flags affected.
    // ========================================================================
    protected void opPACK(int opcode) {
        int dstReg = (opcode >> 9) & 7; // DX / AX (destination)
        int srcReg = opcode & 7; // DY / AY (source)
        boolean memForm = (opcode & 0x08) != 0;

        if (memForm) {
            a[srcReg] -= (srcReg == 7) ? 2 : 1;
            int b1 = readByte(a[srcReg]);
            a[srcReg] -= (srcReg == 7) ? 2 : 1;
            int b2 = readByte(a[srcReg]);
            int src = (b1 << 8) | b2;
            src = (src + fetchWord()) & 0xFFFF;
            int packed = ((src >> 4) & 0x00F0) | (src & 0x000F);
            a[dstReg] -= (dstReg == 7) ? 2 : 1;
            writeByte(a[dstReg], packed);
            cl += 13;
        } else {
            int src = d[srcReg] + fetchWord(); // wraps mod 2^32, like Musashi uint
            int packed = ((src >> 4) & 0x00F0) | (src & 0x000F);
            d[dstReg] = (d[dstReg] & 0xFFFFFF00) | packed;
            cl += 6;
        }
    }

    protected void opUNPK(int opcode) {
        int dstReg = (opcode >> 9) & 7; // DX / AX (destination)
        int srcReg = opcode & 7; // DY / AY (source)
        boolean memForm = (opcode & 0x08) != 0;

        if (memForm) {
            a[srcReg] -= (srcReg == 7) ? 2 : 1;
            int src = readByte(a[srcReg]);
            src = (((src << 4) & 0x0F00) | (src & 0x000F)) + fetchWord();
            src &= 0xFFFF;
            a[dstReg] -= (dstReg == 7) ? 2 : 1;
            writeByte(a[dstReg], (src >> 8) & 0xFF);
            a[dstReg] -= (dstReg == 7) ? 2 : 1;
            writeByte(a[dstReg], src & 0xFF);
            cl += 13;
        } else {
            int src = d[srcReg];
            int unpacked = ((((src << 4) & 0x0F00) | (src & 0x000F)) + fetchWord()) & 0xFFFF;
            d[dstReg] = (d[dstReg] & 0xFFFF0000) | unpacked;
            cl += 8;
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
        return pc;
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
        sb.append(String.format("\nPC=%08X SR=%04X USP=%08X SSP=%08X", pc, sr, usp, ssp));
        sb.append(" VBR=" + String.format("%08X", vbr));
        sb.append(" [");
        sb.append((sr & SR_T1) != 0 ? '1' : '.');
        sb.append((sr & SR_T0) != 0 ? '0' : '.');
        sb.append((sr & SR_S) != 0 ? 'S' : '.');
        sb.append((sr & SR_M) != 0 ? 'M' : '.');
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
        new Register("SR", 16, "TtSM.III...XNZVC"),
        new Register("USP", 32),
        new Register("SSP", 32),
        new Register("MSP", 32),
        new Register("VBR", 32),
        new Register("SFC", 3),
        new Register("DFC", 3),
        new Register("CACR", 32),
        new Register("CAAR", 32)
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
            case 20:
                return msp;
            case 21:
                return vbr;
            case 22:
                return sfc;
            case 23:
                return dfc;
            case 24:
                return cacr;
            case 25:
                return caar;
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
        return pc;
    }

    public int getSR() {
        return sr;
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

    public int getMSP() {
        return msp;
    }

    public int getVBR() {
        return vbr;
    }

    public int getSFC() {
        return sfc;
    }

    public int getDFC() {
        return dfc;
    }

    public int getCACR() {
        return cacr;
    }

    public int getCAAR() {
        return caar;
    }

    public void setD(int reg, int value) {
        d[reg & 7] = value;
    }

    public void setA(int reg, int value) {
        a[reg & 7] = value;
    }

    public void setPC(int value) {
        pc = value;
    }

    public void setUSP(int value) {
        usp = value;
    }

    public void setSSP(int value) {
        ssp = value;
    }

    public void setMSP(int value) {
        msp = value;
    }

    public void setVBR(int value) {
        vbr = value & ~3;
    }

    public void setSFC(int value) {
        sfc = value & 7;
    }

    public void setDFC(int value) {
        dfc = value & 7;
    }

    public void setCACR(int value) {
        cacr = value;
    }

    public void setCAAR(int value) {
        caar = value;
    }
}
