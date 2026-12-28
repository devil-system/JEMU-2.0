/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides x86 registers, memory translation, paging, exceptions and execution
 *               state.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

/**
 * Intel 80486 CPU Emulation – vollständig korrigiert.
 *
 * <p>Referenz: modCPU.bas (VB6-Emulator-Kern, 486-kompatibel). Korrigierte Fehler gegenüber dem
 * Original I486.txt:
 *
 * <p>1. fetchByte() – EIP-Maskierung in V86-Mode (EFLAGS.VM) korrigiert. 2. CPUID Leaf 1 – EAX
 * 0x00080486 → 0x00000430 (Family 4, Model 3, Stepping 0; SiS-BIOS indiziert CPU-Namen über das
 * Model-Nibble). 3. CR0-Reset – NW+CD entfernt (nur CR0_ET wie im Referenz-Code), da manche
 * BIOS-Sequenzen mit NW=1 inkompatibel sind. 4. SHLD/SHRD 16 Bit – falsche Swap-Logik bei Count ≥16
 * korrigiert (bei SHLD/SHRD 16 Bit mit Count≥16 → undefiniertes Resultat). 5. RDTSC (Opcode 0F 31)
 * – fehlt auf 486, generiert #UD. 6. CMPXCHG8B (Opcode 0F C7) – auf 486 nicht vorhanden (#UD). 7.
 * ENTER – framePtr-Kopie am Ende der Schleife korrigiert. 8. BSWAP (0F C8–CF) – korrekt, aber
 * Codestil vereinheitlicht. 9. FPU-Exception-Handling – CR0.EM-Prüfung vor decodeModRM (bei
 * ModRM-Zugriff darf noch kein #NM geworfen werden). 10. TLB – A20-Maskierung bei
 * writePhysicalByte/readPhysicalByte entfernt (A20 ist paging-unabhängig und wird in
 * translateAddress angewandt; double-Masking würde Adressen oberhalb 1 MB korrumpieren).
 */
abstract class I486Base extends Processor {
    private int boardDirectreadByte(int address) {
        boardMemoryAccess(address, false);
        return memory.readByte(address);
    }

    private int boardDirectreadMemoryWord(int address) {
        boardMemoryAccess(address, false);
        return memory.readMemoryWord(address);
    }

    private int boardDirectreadMemoryDword(int address) {
        boardMemoryAccess(address, false);
        return memory.readMemoryDword(address);
    }

    private int boardDirectwriteByte(int address, int value) {
        boardMemoryAccess(address, true);
        return memory.writeByte(address, value);
    }

    private int boardDirectwriteMemoryWord(int address, int value) {
        boardMemoryAccess(address, true);
        return memory.writeMemoryWord(address, value);
    }

    private int boardDirectwriteMemoryDword(int address, int value) {
        boardMemoryAccess(address, true);
        return memory.writeMemoryDword(address, value);
    }

    private static final boolean TRACE_WIN95_BIOS_IDE =
            Boolean.getBoolean("jemu.i486.traceWin95BiosIde");
    private static final boolean TRACE_EXCEPTIONS = Boolean.getBoolean("jemu.i486.traceExceptions");
    private static final boolean TRACE_VM_TRANSITIONS =
            Boolean.getBoolean("jemu.i486.traceVmTransitions");
    private static final boolean TRACE_FIRST_UD = Boolean.getBoolean("jemu.i486.traceFirstUd");
    private static final boolean TRACE_FIRST_UD_PAGING =
            Boolean.getBoolean("jemu.i486.traceFirstUdPaging");
    private static final boolean TRACE_WIN95_LOW_WRITES =
            Boolean.getBoolean("jemu.i486.traceWin95LowWrites");
    private static final int WATCH_LINEAR = parseWatchLinear();
    private static final int WATCH_EIP = parseHexProperty("jemu.i486.watchEip");
    private static final boolean STRICT_SEGMENT_CHECKS =
            Boolean.getBoolean("jemu.i486.strictSegmentChecks");
    // getProgramCounter() macht in Protected/Paging-Mode eine Adressuebersetzung.
    // Das pro Instruktion nur fuer Debug-Breakpoints zu tun kostet viel Zeit.
    // Wer den eingebauten Debugger mit Breakpoints nutzt, kann dies per
    // -Djemu.i486.checkBreakpoints=true wieder aktivieren.
    private static final boolean CHECK_BREAKPOINTS =
            Boolean.getBoolean("jemu.i486.checkBreakpoints");

    private static int parseWatchLinear() {
        return parseHexProperty("jemu.i486.watchLinear");
    }

    private static int parseHexProperty(String name) {
        String value = System.getProperty(name);
        if (value == null || value.length() == 0) {
            return -1;
        }
        try {
            return (int) Long.decode(value).longValue();
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    /* ====================================================================
     *  Register
     * ==================================================================== */
    protected int eax, ebx, ecx, edx;
    protected int esi, edi, ebp, esp;
    protected int eip;
    protected int eflags;

    /* ====================================================================
     *  EFLAGS-Konstanten
     * ==================================================================== */
    public static final int FLAG_CF = 0x00000001;
    public static final int FLAG_PF = 0x00000004;
    public static final int FLAG_AF = 0x00000010;
    public static final int FLAG_ZF = 0x00000040;
    public static final int FLAG_SF = 0x00000080;
    public static final int FLAG_TF = 0x00000100;
    public static final int FLAG_IF = 0x00000200;
    public static final int FLAG_DF = 0x00000400;
    public static final int FLAG_OF = 0x00000800;
    public static final int FLAG_IOPL = 0x00003000;
    public static final int FLAG_NT = 0x00004000;
    public static final int FLAG_RF = 0x00010000;
    public static final int FLAG_VM = 0x00020000;
    public static final int FLAG_AC = 0x00040000;
    public static final int FLAG_ID = 0x00200000;

    /* ====================================================================
     *  Segment-Register und versteckte Descriptoren
     * ==================================================================== */
    protected int cs, ds, es, fs, gs, ss;
    protected long csDesc, dsDesc, esDesc, fsDesc, gsDesc, ssDesc;
    protected int csBase, dsBase, esBase, fsBase, gsBase, ssBase;
    protected int csLimit, dsLimit, esLimit, fsLimit, gsLimit, ssLimit;

    /* ====================================================================
     *  Kontrollregister
     * ==================================================================== */
    protected int cr0, cr2, cr3, cr4;

    public static final int CR0_PE = 0x00000001;
    public static final int CR0_MP = 0x00000002;
    public static final int CR0_EM = 0x00000004;
    public static final int CR0_TS = 0x00000008;
    public static final int CR0_ET = 0x00000010;
    public static final int CR0_NE = 0x00000020;
    public static final int CR0_WP = 0x00010000;
    public static final int CR0_AM = 0x00040000;
    public static final int CR0_NW = 0x20000000;
    public static final int CR0_CD = 0x40000000;
    public static final int CR0_PG = 0x80000000;

    public static final int CR4_VME = 0x00000001;
    public static final int CR4_PVI = 0x00000002;
    public static final int CR4_TSD = 0x00000004;
    public static final int CR4_DE = 0x00000008;
    public static final int CR4_PSE = 0x00000010;
    public static final int CR4_PAE = 0x00000020;
    public static final int CR4_MCE = 0x00000040;
    public static final int CR4_PGE = 0x00000080;

    protected static final int CR4_SUPPORTED_MASK = CR4_TSD | CR4_DE | CR4_PSE;

    /* ====================================================================
     *  Debug-Register
     * ==================================================================== */
    protected int dr0, dr1, dr2, dr3, dr6, dr7;
    private boolean debugRecording, debugFault;
    protected boolean debugKeepResumeFlag, debugTaskSwitched, debugTaskTrapPending;
    protected boolean debugSuppressNext;
    private int debugDataMatches;
    private boolean debugDataEnabled;
    private boolean debugSingleStepAtStart;

    protected final void debugRegisterAccess() {
        if ((dr7 & 0x2000) != 0) {
            dr6 |= 0x2000; // BD: MOV DR fault, before the register is accessed.
            debugFault = true;
            throw new CpuException(EXC_DEBUG);
        }
    }

    protected final int normalizeDR6(int value) {
        return (value & 0xe00f) | 0xffff0ff0;
    }

    protected final int normalizeDR7(int value) {
        return (value & 0xffff23ff) | 0x400;
    }

    protected final boolean debugRepTrapPending() {
        return debugSingleStepAtStart || debugDataEnabled;
    }

    private int debugAddress(int slot) {
        switch (slot) {
            case 0:
                return dr0;
            case 1:
                return dr1;
            case 2:
                return dr2;
            default:
                return dr3;
        }
    }

    private int executionBreakpointMatches(int linear) {
        int matches = 0;
        for (int i = 0; i < 4; i++)
            if (((dr7 >>> (16 + i * 4)) & 15) == 0 && debugAddress(i) == linear) matches |= 1 << i;
        return matches;
    }

    private boolean enabledDebugMatch(int matches) {
        for (int i = 0; i < 4; i++)
            if ((matches & (1 << i)) != 0 && ((dr7 >>> (i * 2)) & 3) != 0) return true;
        return false;
    }

    private void recordDebugData(int linear, int bytes, boolean write) {
        if (!debugRecording || (dr7 & 255) == 0) return;
        int matches = 0;
        for (int i = 0; i < 4; i++) {
            int control = dr7 >>> (16 + i * 4), rw = control & 3, len = (control >>> 2) & 3;
            if (rw == 0 || rw == 2 || (!write && rw == 1) || len == 2) continue;
            int size = len == 0 ? 1 : len == 1 ? 2 : 4;
            int address = debugAddress(i) & ~(size - 1);
            for (int j = 0; j < bytes; j++)
                if (Integer.compareUnsigned(linear + j - address, size) < 0) {
                    matches |= 1 << i;
                    break;
                }
        }
        debugDataMatches |= matches;
        debugDataEnabled |= enabledDebugMatch(matches);
    }

    /* ====================================================================
     *  Descriptor-Table-Register
     * ==================================================================== */
    protected int gdtBase, gdtLimit;
    protected int idtBase, idtLimit;

    protected int ldtSelector;
    protected long ldtDesc;
    protected int ldtBase, ldtLimit;

    protected int trSelector;
    protected long trDesc;
    protected int trBase, trLimit;
    protected int trType;

    /* ====================================================================
     *  Zustandsvariablen
     * ==================================================================== */
    protected boolean halted;
    protected boolean inProtectedMode;
    protected boolean pagingEnabled;
    protected boolean a20Enabled = true;

    protected int segOverride;
    protected boolean operandSize32;
    protected boolean addressSize32;
    protected boolean defaultOperandSize32;
    protected boolean defaultAddressSize32;
    protected boolean stackSize32;

    protected boolean repPrefix;
    protected boolean repnePrefix;
    protected boolean lockPrefix;

    protected boolean nmiPending;
    protected boolean irqLine;
    protected boolean inhibitInterrupt;

    protected int cpl;

    /* ====================================================================
     *  x87 FPU-Zustand (vollstaendige Implementierung, portiert aus
     *  modFPU.bas). Die alte Version besass keinerlei FPU-Register und
     *  behandelte FADD/FMUL/FLD/FST usw. als No-Op – DOS4GW-Spiele und
     *  Windows Enhanced Mode berechnen damit Muell und stuerzen ab.
     * ==================================================================== */
    protected int fpuCw; // Control Word
    protected int fpuSw; // Status Word (ohne TOP-Feld)
    protected int fpuTop; // Stack-Top-Index (0..7)
    protected final double[] fpuSt = new double[8]; // physische ST-Slots als IEEE-754 double
    protected final int[][] fpuRawSt =
            new int[8][3]; // Roh-F80 {mant0,mant1,high} fuer FNSAVE/FRSTOR
    protected int fpuRawTagRead; // modFPU.rawtagr: Slot bereits nach double dekodiert
    protected int fpuRawTagWrite; // modFPU.rawtagw: double -> raw vor Save neu encodieren

    protected static final int FPU_CW_DEFAULT = 0x037F;
    protected static final int FPU_SW_TOPLESS_MASK = 0xC7FF;
    protected static final int FPU_SW_CLEAR_EXC = 0x80FF;
    protected static final int FPU_C0 = 0x0100;
    protected static final int FPU_C1 = 0x0200;
    protected static final int FPU_C2 = 0x0400;
    protected static final int FPU_C3 = 0x4000;
    protected static final int BIAS80 = 16383;
    protected static final int BIAS64 = 1023;
    protected static final double L2E_VAL = 1.4426950408889634;
    protected static final double L2T_VAL = 3.3219280948873623;
    protected static final double LN2_VAL = 0.6931471805599453;
    protected static final double LG2_VAL = 0.3010299956639812;

    /* ====================================================================
     *  Paritätstabelle
     * ==================================================================== */
    private static final int[] PARITY_FLAGS = new int[256];
    private static final int[] BYTE_FLAGS = new int[256];
    protected static final boolean[] PARITY = new boolean[256];

    static {
        for (int i = 0; i < 256; i++) {
            int bits = 0;
            int v = i;
            while (v != 0) {
                bits += v & 1;
                v >>= 1;
            }
            PARITY[i] = (bits & 1) == 0;
            PARITY_FLAGS[i] = PARITY[i] ? FLAG_PF : 0;
            BYTE_FLAGS[i] = PARITY_FLAGS[i] | (i & FLAG_SF) | (i == 0 ? FLAG_ZF : 0);
        }
    }

    protected int a20Mask = 0xFFFFFFFF;

    /* ====================================================================
     *  Segment-Indizes
     * ==================================================================== */
    public static final int SEG_ES = 0;
    public static final int SEG_CS = 1;
    public static final int SEG_SS = 2;
    public static final int SEG_DS = 3;
    public static final int SEG_FS = 4;
    public static final int SEG_GS = 5;

    /* ====================================================================
     *  Interrupt/Exception-Vektoren
     * ==================================================================== */
    public static final int EXC_DIVIDE_ERROR = 0;
    public static final int EXC_DEBUG = 1;
    public static final int EXC_NMI = 2;
    public static final int EXC_BREAKPOINT = 3;
    public static final int EXC_OVERFLOW = 4;
    public static final int EXC_BOUND = 5;
    public static final int EXC_INVALID_OPCODE = 6;
    public static final int EXC_NO_COPROCESSOR = 7;
    public static final int EXC_DOUBLE_FAULT = 8;
    public static final int EXC_COPROCESSOR_OVERRUN = 9;
    public static final int EXC_INVALID_TSS = 10;
    public static final int EXC_SEGMENT_NOT_PRESENT = 11;
    public static final int EXC_STACK_FAULT = 12;
    public static final int EXC_GENERAL_PROTECTION = 13;
    public static final int EXC_PAGE_FAULT = 14;
    public static final int EXC_COPROCESSOR_ERROR = 16;
    public static final int EXC_ALIGNMENT_CHECK = 17;

    /* ====================================================================
     *  TLB
     * ==================================================================== */
    protected int tr6, tr7;
    private final int[] testTlbTags = new int[32], testTlbData = new int[32];
    private final int[] testTlbPde = new int[32], testTlbPte = new int[32];
    private final int[] testTlbReplacement = new int[8];

    protected boolean supportsTlbTestRegisters() {
        return false;
    }

    protected final int readTestRegister(int register) {
        return register == 6 ? tr6 : tr7;
    }

    protected final void writeTestRegister(int register, int value) {
        if (register == 7) {
            tr7 = value & 0xfffff01c;
            return;
        }
        tr6 = value & 0xffffffe1;
        int row = (tr6 >>> 12) & 7;
        if ((tr6 & 1) == 0) {
            if ((tr7 & 16) == 0) return; // undefined write without HT: no change
            int slot = (((tr7 >>> 2) & 3) * 8) + row;
            invalidateTestTlbSlot(slot);
            testTlbTags[slot] = tr6 & 0xfffffd40;
            testTlbData[slot] = tr7 & 0xfffff000;
            testTlbPde[slot] = testTlbPte[slot] = -1;
        } else {
            int hit = -1;
            for (int way = 0; way < 4; way++) {
                int slot = way * 8 + row, tag = testTlbTags[slot];
                if ((tag & 0xfffff800) != (tr6 & 0xfffff800)) continue;
                boolean match = true;
                for (int bit = 5; bit <= 9; bit += 2) {
                    int pair = (tr6 >>> bit) & 3;
                    if (pair == 0 || pair == 3 || (pair == 2) != ((tag & (1 << (bit + 1))) != 0))
                        match = false;
                }
                if (match) {
                    if (hit >= 0) {
                        hit = -2;
                        break;
                    }
                    hit = slot;
                }
            }
            tr7 &= ~16;
            if (hit >= 0) {
                int tag = testTlbTags[hit];
                tr6 =
                        tag
                                | 1
                                | ((tag & 0x400) == 0 ? 0x200 : 0)
                                | ((tag & 0x100) == 0 ? 0x80 : 0)
                                | ((tag & 0x40) == 0 ? 0x20 : 0);
                tr7 = testTlbData[hit] | 16 | ((hit / 8) << 2);
            }
        }
    }

    private void invalidateTestTlbSlot(int slot) {
        int page = testTlbTags[slot] >>> 12, idx = page & (TLB_SIZE - 1);
        if (tlbValid[idx] && tlbVirtual[idx] == page) tlbValid[idx] = false;
    }

    private int findTestTlbPage(int page) {
        int row = page & 7;
        for (int way = 0; way < 4; way++) {
            int slot = way * 8 + row;
            if ((testTlbTags[slot] & 0x800) != 0 && (testTlbTags[slot] >>> 12) == page) return slot;
        }
        return -1;
    }

    private boolean restoreTestTlbPage(int linear) {
        int page = linear >>> 12, slot = findTestTlbPage(page);
        if (slot < 0) return false;
        int idx = page & (TLB_SIZE - 1), tag = testTlbTags[slot];
        tlbVirtual[idx] = page;
        tlbPhysical[idx] = testTlbData[slot];
        tlbValid[idx] = true;
        tlbWritable[idx] = (tag & 0x40) != 0;
        tlbUser[idx] = (tag & 0x100) != 0;
        tlbDirty[idx] = (tag & 0x400) != 0;
        tlbLargePage[idx] = false;
        tlbPdeAddress[idx] = testTlbPde[slot];
        tlbPteAddress[idx] = testTlbPte[slot];
        return true;
    }

    private void recordTestTlbFill(int idx) {
        if (!supportsTlbTestRegisters()) return;
        int page = tlbVirtual[idx], row = page & 7, slot = findTestTlbPage(page);
        if (slot < 0) {
            for (int way = 0; way < 4; way++)
                if ((testTlbTags[way * 8 + row] & 0x800) == 0) {
                    slot = way * 8 + row;
                    break;
                }
            if (slot < 0) {
                slot = ((testTlbReplacement[row]++) & 3) * 8 + row;
                invalidateTestTlbSlot(slot);
            }
        }
        testTlbTags[slot] =
                (page << 12)
                        | 0x800
                        | (tlbDirty[idx] ? 0x400 : 0)
                        | (tlbUser[idx] ? 0x100 : 0)
                        | (tlbWritable[idx] ? 0x40 : 0);
        testTlbData[slot] = tlbPhysical[idx];
        testTlbPde[slot] = tlbPdeAddress[idx];
        testTlbPte[slot] = tlbPteAddress[idx];
    }

    protected static final int TLB_SIZE = 1024;
    protected int[] tlbVirtual = new int[TLB_SIZE];
    protected int[] tlbPhysical = new int[TLB_SIZE];
    protected boolean[] tlbValid = new boolean[TLB_SIZE];
    protected boolean[] tlbWritable = new boolean[TLB_SIZE];
    protected boolean[] tlbUser = new boolean[TLB_SIZE];
    protected boolean[] tlbDirty = new boolean[TLB_SIZE];
    protected boolean[] tlbLargePage = new boolean[TLB_SIZE];
    protected int[] tlbPdeAddress = new int[TLB_SIZE];
    protected int[] tlbPteAddress = new int[TLB_SIZE];

    /* ====================================================================
     *  Exception-Hilfsfelder
     * ==================================================================== */
    private boolean inExceptionHandler = false;
    private int lastExceptionVector = -1;

    private final long[] exceptionProfileCounts = new long[32];
    private long exceptionProfileTotal;
    private int exceptionProfileLastVector = -1;
    private int exceptionProfileLastError;
    private int exceptionProfileLastCS;
    private int exceptionProfileLastEIP;
    private static final int EXCEPTION_PROFILE_RING = 8;
    private final int[] exceptionRingVector = new int[EXCEPTION_PROFILE_RING];
    private final int[] exceptionRingError = new int[EXCEPTION_PROFILE_RING];
    private final int[] exceptionRingCS = new int[EXCEPTION_PROFILE_RING];
    private final int[] exceptionRingEIP = new int[EXCEPTION_PROFILE_RING];
    private final int[] exceptionRingCR0 = new int[EXCEPTION_PROFILE_RING];
    private final int[] exceptionRingCR2 = new int[EXCEPTION_PROFILE_RING];
    private final int[] exceptionRingCR3 = new int[EXCEPTION_PROFILE_RING];
    private final int[] exceptionRingEFLAGS = new int[EXCEPTION_PROFILE_RING];
    private final String[] exceptionRingBytes = new String[EXCEPTION_PROFILE_RING];
    private int exceptionRingPos;
    private int exceptionRingCount;
    private static final int INSTRUCTION_TRACE_RING = 64;
    private final int[] instructionTraceCS = new int[INSTRUCTION_TRACE_RING];
    private final int[] instructionTraceCSBase = new int[INSTRUCTION_TRACE_RING];
    private final int[] instructionTraceEIP = new int[INSTRUCTION_TRACE_RING];
    private final int[] instructionTraceSS = new int[INSTRUCTION_TRACE_RING];
    private final int[] instructionTraceESP = new int[INSTRUCTION_TRACE_RING];
    private final int[] instructionTraceEFLAGS = new int[INSTRUCTION_TRACE_RING];
    private final int[] instructionTraceEAX = new int[INSTRUCTION_TRACE_RING];
    private final int[] instructionTraceEBX = new int[INSTRUCTION_TRACE_RING];
    private final int[] instructionTraceECX = new int[INSTRUCTION_TRACE_RING];
    private final int[] instructionTraceEDX = new int[INSTRUCTION_TRACE_RING];
    private final int[] instructionTraceEBP = new int[INSTRUCTION_TRACE_RING];
    private final int[] instructionTraceESI = new int[INSTRUCTION_TRACE_RING];
    private final int[] instructionTraceEDI = new int[INSTRUCTION_TRACE_RING];
    private final int[] instructionTraceDS = new int[INSTRUCTION_TRACE_RING];
    private final int[] instructionTraceES = new int[INSTRUCTION_TRACE_RING];
    private int instructionTracePos;
    private int instructionTraceCount;
    private static final int VM_EVENT_RING = 64;
    private final int[] vmEventKind = new int[VM_EVENT_RING];
    private final int[] vmEventVector = new int[VM_EVENT_RING];
    private final int[] vmEventFromCS = new int[VM_EVENT_RING];
    private final int[] vmEventFromEIP = new int[VM_EVENT_RING];
    private final int[] vmEventFromSS = new int[VM_EVENT_RING];
    private final int[] vmEventFromESP = new int[VM_EVENT_RING];
    private final int[] vmEventFlags = new int[VM_EVENT_RING];
    private final int[] vmEventToCS = new int[VM_EVENT_RING];
    private final int[] vmEventToEIP = new int[VM_EVENT_RING];
    private final int[] vmEventToSS = new int[VM_EVENT_RING];
    private final int[] vmEventToESP = new int[VM_EVENT_RING];
    private int vmEventPos;
    private int vmEventCount;
    private static final int VM_STACK_WRITE_RING = 128;
    private final int[] vmWriteCS = new int[VM_STACK_WRITE_RING];
    private final int[] vmWriteCSBase = new int[VM_STACK_WRITE_RING];
    private final int[] vmWriteEIP = new int[VM_STACK_WRITE_RING];
    private final int[] vmWriteLinear = new int[VM_STACK_WRITE_RING];
    private final int[] vmWriteSize = new int[VM_STACK_WRITE_RING];
    private final int[] vmWriteValue = new int[VM_STACK_WRITE_RING];
    private final int[] vmWriteFlags = new int[VM_STACK_WRITE_RING];
    private final int[] vmWriteEAX = new int[VM_STACK_WRITE_RING];
    private final int[] vmWriteEBX = new int[VM_STACK_WRITE_RING];
    private final int[] vmWriteECX = new int[VM_STACK_WRITE_RING];
    private final int[] vmWriteEDX = new int[VM_STACK_WRITE_RING];
    private final int[] vmWriteESI = new int[VM_STACK_WRITE_RING];
    private final int[] vmWriteEDI = new int[VM_STACK_WRITE_RING];
    private final int[] vmWriteEBP = new int[VM_STACK_WRITE_RING];
    private final int[] vmWriteESP = new int[VM_STACK_WRITE_RING];
    private int vmWritePos;
    private int vmWriteCount;
    private int vmStackWatchLinear = -1;
    private boolean watchHistoryTraced;
    private boolean firstInvalidOpcodeTraced;
    protected boolean tracingFirstUdHandler;
    private int tracedWin95LowWrites;
    private int tracedWin95IvtWrites;
    protected int currentInstructionEip;
    private int tracedWin95BiosIdeInstructions;
    private int tracedIdeCommandInstructions;
    /** At least one iteration of the current REP string instruction completed. */
    protected boolean repProgressCommitted;

    /* ====================================================================
     *  Exception-Typen
     * ==================================================================== */
    protected static class CpuException extends RuntimeException {
        final int vector;
        final int errorCode;
        final boolean hasErrorCode;

        CpuException(int vector) {
            this.vector = vector;
            this.errorCode = 0;
            this.hasErrorCode = false;
        }

        CpuException(int vector, int errorCode) {
            this.vector = vector;
            this.errorCode = errorCode;
            this.hasErrorCode = true;
        }

        /**
         * VM86/Enhanced-Mode benutzt #GP/#PF/#NM als normalen Kontrollfluss (I/O-Trapping,
         * INT-Reflection, Lazy-FPU). Java-Stacktraces fuer jede emulierte CPU-Exception sind extrem
         * teuer und koennen Windows 3.x/9x faktisch ausbremsen. Inhaltlich brauchen wir nur
         * vector/errorCode.
         */
        @Override
        public synchronized Throwable fillInStackTrace() {
            return this;
        }
    }

    protected static class TripleFaultException extends RuntimeException {
        TripleFaultException() {
            super("Triple fault");
        }
    }

    private static final class CpuSnapshot {
        int eax, ebx, ecx, edx, esi, edi, ebp, esp, eip, eflags;
        int cs, ds, es, fs, gs, ss;
        long csDesc, dsDesc, esDesc, fsDesc, gsDesc, ssDesc;
        int csBase, dsBase, esBase, fsBase, gsBase, ssBase;
        int csLimit, dsLimit, esLimit, fsLimit, gsLimit, ssLimit;
        int cpl;
        boolean inProtectedMode, pagingEnabled;
        boolean defaultOperandSize32, defaultAddressSize32, stackSize32;
        boolean halted;
    }

    // Wiederverwendeter Snapshot fuer Exception-Rollback. Die alte Version hat
    // pro CPU-Instruktion ein neues Objekt erzeugt; bei Millionen Instruktionen
    // pro Sekunde verursacht das unnoetig GC-Druck und Frameeinbrueche.
    private final CpuSnapshot stepSnapshot = new CpuSnapshot();
    private boolean lazySnapshotActive, stepSnapshotValid;

    protected boolean deferInstructionSnapshot() {
        return false;
    }
    // The block front end may postpone rollback copies until an instruction
    // can modify architectural state before a fault (memory, stack or fallback).
    protected final void requireInstructionSnapshot() {
        if (lazySnapshotActive && !stepSnapshotValid) {
            CpuSnapshot saved = snapshotCpu();
            saved.eip = currentInstructionEip;
            stepSnapshotValid = true;
        }
    }

    protected static final int TASK_SWITCH_CALL = 0;
    protected static final int TASK_SWITCH_GATE = 1;
    protected static final int TASK_SWITCH_IRET = 2;
    protected static final int TASK_SWITCH_JMP = 3;

    /* ====================================================================
     *  ModR/M-Zwischenspeicher
     * ==================================================================== */
    protected int modrmByte;
    protected int modrmMod;
    protected int modrmReg;
    protected int modrmRM;
    protected int modrmSeg;
    protected int modrmAddr;

    /* ====================================================================
     *  Konstruktor & Reset
     * ==================================================================== */
    protected I486Base(long cyclesPerSecond) {
        super("Intel 80486", cyclesPerSecond);
    }

    protected abstract void executeInstruction();

    protected abstract void fpuResetState();

    protected abstract void taskSwitch(int newTssSelector, int reason);

    protected abstract int descriptorTypeFull(long desc);

    protected abstract int descriptorDpl(long desc);

    protected abstract boolean isConformingCodeDescriptor(int typeFull);

    @Override
    public void reset() {
        super.reset();
        eax = 0x00000430;
        ebx = 0;
        ecx = 0;
        // EDX: Device/Stepping-ID nach RESET.
        // Low 12 Bit = Family/Model/Stepping.
        // Model 3 -> "80486DX2" im SiS-496-Award-BIOS.
        edx = 0x00000430; // Family=4, Model=3, Stepping=0
        esi = 0;
        edi = 0;
        ebp = 0;
        esp = 0;
        eflags = 0x00000002;
        eip = 0x0000FFF0;
        cs = 0xF000;
        csBase = 0xFFFF0000;
        csLimit = 0xFFFF;
        csDesc = 0;
        ds = 0;
        dsBase = 0;
        dsLimit = 0xFFFF;
        dsDesc = 0;
        es = 0;
        esBase = 0;
        esLimit = 0xFFFF;
        esDesc = 0;
        fs = 0;
        fsBase = 0;
        fsLimit = 0xFFFF;
        fsDesc = 0;
        gs = 0;
        gsBase = 0;
        gsLimit = 0xFFFF;
        gsDesc = 0;
        ss = 0;
        ssBase = 0;
        ssLimit = 0xFFFF;
        ssDesc = 0;
        // CR0 nach RESET: nur ET-Bit (EM=0 -> FPU vorhanden).
        // NW und CD werden nicht gesetzt, da manche BIOS-Sequenzen
        // (z.B. Cache-Init) mit NW=1/CD=1 abstürzen würden.
        cr0 = CR0_ET;
        cr2 = 0;
        cr3 = 0;
        cr4 = 0;
        dr0 = 0;
        dr1 = 0;
        dr2 = 0;
        dr3 = 0;
        dr6 = 0xFFFF0FF0;
        dr7 = 0x00000400;
        tr6 = tr7 = 0;
        java.util.Arrays.fill(testTlbTags, 0);
        java.util.Arrays.fill(testTlbReplacement, 0);
        debugRecording = debugFault = debugKeepResumeFlag = debugTaskSwitched = false;
        debugTaskTrapPending =
                debugSuppressNext = debugDataEnabled = debugSingleStepAtStart = false;
        debugDataMatches = 0;
        gdtBase = 0;
        gdtLimit = 0;
        idtBase = 0;
        idtLimit = 0x03FF;
        ldtSelector = 0;
        ldtBase = 0;
        ldtLimit = 0;
        ldtDesc = 0;
        trSelector = 0;
        trBase = 0;
        trLimit = 0;
        trDesc = 0;
        trType = 0;
        inProtectedMode = false;
        pagingEnabled = false;
        halted = false;
        defaultOperandSize32 = false;
        defaultAddressSize32 = false;
        stackSize32 = false;
        nmiPending = false;
        irqLine = false;
        inhibitInterrupt = false;
        a20Enabled = true;
        a20Mask = 0xFFFFFFFF;
        cpl = 0;
        inExceptionHandler = false;
        lastExceptionVector = -1;
        instructionTracePos = 0;
        instructionTraceCount = 0;
        vmEventPos = 0;
        vmEventCount = 0;
        vmWritePos = 0;
        vmWriteCount = 0;
        vmStackWatchLinear = WATCH_LINEAR;
        watchHistoryTraced = false;
        firstInvalidOpcodeTraced = false;
        tracedWin95LowWrites = 0;
        tracedWin95IvtWrites = 0;
        currentInstructionEip = eip;
        fpuResetState();
        flushTLB();
    }

    /* ====================================================================
     *  A20-Gate
     * ==================================================================== */
    public void setA20(boolean enabled) {
        if (a20Enabled != enabled) {
            a20Enabled = enabled;
            a20Mask = enabled ? 0xFFFFFFFF : 0xFFEFFFFF;
            // The external A20 gate changes physical bus addresses, not
            // the 386 TLB's linear/physical tags visible through TR6/TR7.
            invalidateSoftwareTlb();
        }
    }

    public boolean isA20Enabled() {
        return a20Enabled;
    }

    /* ====================================================================
     *  TLB
     * ==================================================================== */
    protected void flushTLB() {
        if (supportsTlbTestRegisters()) for (int i = 0; i < 32; i++) testTlbTags[i] &= ~0x800;
        invalidateSoftwareTlb();
    }

    protected final void invalidateSoftwareTlb() {
        for (int i = 0; i < TLB_SIZE; i++) {
            tlbValid[i] = false;
        }
    }

    protected void flushTLBEntry(int virtualAddr) {
        int page = virtualAddr >>> 12;
        if (supportsTlbTestRegisters()) {
            int slot = findTestTlbPage(page);
            if (slot >= 0) testTlbTags[slot] &= ~0x800;
        }
        int idx = page & (TLB_SIZE - 1);
        if (tlbValid[idx] && tlbVirtual[idx] == page) {
            tlbValid[idx] = false;
        }
    }

    protected void setCR4(int value) {
        int oldCR4 = cr4;
        cr4 = value & CR4_SUPPORTED_MASK;
        if (((oldCR4 ^ cr4) & CR4_PSE) != 0) {
            flushTLB();
        }
    }

    /* ====================================================================
     *  Adressübersetzung (Paging)
     * ==================================================================== */
    protected int translateAddress(int linear) {
        if (!pagingEnabled) {
            return linear & a20Mask;
        }
        int page = linear >>> 12;
        int idx = page & (TLB_SIZE - 1);
        if (tlbValid[idx] && tlbVirtual[idx] == page) {
            if (cpl == 3 && !tlbUser[idx]) {
                cr2 = linear;
                throw new CpuException(EXC_PAGE_FAULT, 0x05);
            }
            return (tlbPhysical[idx] | (linear & 0xFFF)) & a20Mask;
        }
        return translateAddressTLBMiss(linear, false);
    }

    /**
     * The 386 reads reserved CR0 bits as ones, including the later WP bit. Their readback must not
     * enable the 486 supervisor write-protection feature.
     */
    protected boolean hasSupervisorWriteProtection() {
        return true;
    }

    protected int translateAddressWrite(int linear) {
        if (!pagingEnabled) {
            return linear & a20Mask;
        }
        int page = linear >>> 12;
        int idx = page & (TLB_SIZE - 1);
        if (tlbValid[idx] && tlbVirtual[idx] == page) {
            int errorCode = 0x02; // write
            if (cpl == 3) {
                errorCode |= 0x04;
            }
            if (cpl == 3 && !tlbUser[idx]) {
                cr2 = linear;
                throw new CpuException(EXC_PAGE_FAULT, errorCode | 0x01);
            }
            // tlbWritable speichert jetzt das rohe PTE/PDE-Writable-Bit.
            // Die effektive Berechtigung haengt von CPL und CR0.WP ab und darf
            // nicht beim TLB-Fill aus einem damaligen CPL heraus fest verdrahtet
            // werden. Sonst kann ein CPL0-Zugriff eine read-only User-Seite als
            // schreibbar cachen und spaeter CPL3-Schreibschutz umgehen.
            if (!tlbWritable[idx]
                    && (cpl == 3 || ((cr0 & CR0_WP) != 0 && hasSupervisorWriteProtection()))) {
                cr2 = linear;
                throw new CpuException(EXC_PAGE_FAULT, errorCode | 0x01);
            }
            markTlbDirty(idx);
            return (tlbPhysical[idx] | (linear & 0xFFF)) & a20Mask;
        }
        return translateAddressTLBMiss(linear, true);
    }

    private void markTlbDirty(int idx) {
        if (tlbDirty[idx]) {
            return;
        }
        if (tlbLargePage[idx]) {
            int pdeAddr = tlbPdeAddress[idx];
            int pde = readPhysicalDword(pdeAddr);
            if ((pde & 0x60) != 0x60) {
                writePhysicalDword(pdeAddr, pde | 0x60);
            }
        } else {
            int pteAddr = tlbPteAddress[idx];
            if (pteAddr >= 0) {
                int pte = readPhysicalDword(pteAddr);
                if ((pte & 0x60) != 0x60) {
                    writePhysicalDword(pteAddr, pte | 0x60);
                }
            }
        }
        tlbDirty[idx] = true;
        if (supportsTlbTestRegisters()) {
            int slot = findTestTlbPage(tlbVirtual[idx]);
            if (slot >= 0) testTlbTags[slot] |= 0x400;
        }
    }

    private int translateAddressTLBMiss(int linear, boolean isWrite) {
        if (supportsTlbTestRegisters() && restoreTestTlbPage(linear))
            return isWrite ? translateAddressWrite(linear) : translateAddress(linear);
        int page = linear >>> 12;
        int idx = page & (TLB_SIZE - 1);

        int errorCode = 0;
        if (cpl == 3) errorCode |= 0x04;
        if (isWrite) errorCode |= 0x02;

        int pdIdx = (linear >>> 22) & 0x3FF;
        int pdAddr = (cr3 & 0xFFFFF000) | (pdIdx << 2);
        int pde = readPhysicalDword(pdAddr);
        if ((pde & 1) == 0) {
            cr2 = linear;
            throw new CpuException(EXC_PAGE_FAULT, errorCode);
        }

        if ((pde & 0x80) != 0 && (cr4 & CR4_PSE) != 0) {
            boolean pageUser = (pde & 0x04) != 0;
            boolean pageWrite = (pde & 0x02) != 0;

            if (cpl == 3 && !pageUser) {
                cr2 = linear;
                throw new CpuException(EXC_PAGE_FAULT, errorCode | 0x01);
            }
            if (isWrite
                    && !pageWrite
                    && (cpl == 3 || ((cr0 & CR0_WP) != 0 && hasSupervisorWriteProtection()))) {
                cr2 = linear;
                throw new CpuException(EXC_PAGE_FAULT, errorCode | 0x01);
            }

            int pdeUpdate = isWrite ? 0x60 : 0x20;
            if ((pde & pdeUpdate) != pdeUpdate) {
                writePhysicalDword(pdAddr, pde | pdeUpdate);
            }

            int physPage = (pde & 0xFFC00000) | (linear & 0x003FF000);
            tlbValid[idx] = true;
            tlbVirtual[idx] = page;
            tlbPhysical[idx] = physPage;
            tlbWritable[idx] = pageWrite;
            tlbUser[idx] = pageUser;
            tlbDirty[idx] = isWrite || (pde & 0x40) != 0;
            tlbLargePage[idx] = true;
            tlbPdeAddress[idx] = pdAddr;
            tlbPteAddress[idx] = -1;

            recordTestTlbFill(idx);
            return (physPage | (linear & 0xFFF)) & a20Mask;
        }

        int ptIdx = (linear >>> 12) & 0x3FF;
        int ptAddr = (pde & 0xFFFFF000) | (ptIdx << 2);
        int pte = readPhysicalDword(ptAddr);
        if ((pte & 1) == 0) {
            cr2 = linear;
            throw new CpuException(EXC_PAGE_FAULT, errorCode);
        }

        boolean pageUser = ((pde & 0x04) != 0) && ((pte & 0x04) != 0);
        boolean pageWrite = ((pde & 0x02) != 0) && ((pte & 0x02) != 0);

        if (cpl == 3 && !pageUser) {
            cr2 = linear;
            throw new CpuException(EXC_PAGE_FAULT, errorCode | 0x01);
        }

        if (isWrite) {
            if (cpl == 3 && !pageWrite) {
                cr2 = linear;
                throw new CpuException(EXC_PAGE_FAULT, errorCode | 0x01);
            }
            if (cpl < 3 && ((cr0 & CR0_WP) != 0 && hasSupervisorWriteProtection()) && !pageWrite) {
                cr2 = linear;
                throw new CpuException(EXC_PAGE_FAULT, errorCode | 0x01);
            }
        }

        if ((pde & 0x20) == 0) {
            writePhysicalDword(pdAddr, pde | 0x20);
        }
        if (isWrite) {
            if ((pte & 0x60) != 0x60) {
                writePhysicalDword(ptAddr, pte | 0x60);
            }
        } else {
            if ((pte & 0x20) == 0) {
                writePhysicalDword(ptAddr, pte | 0x20);
            }
        }

        int physPage = pte & 0xFFFFF000;
        tlbValid[idx] = true;
        tlbVirtual[idx] = page;
        tlbPhysical[idx] = physPage;
        // Rohe Seitenrechte cachen, nicht die CPL-abhaengig effektiven Rechte.
        // Die effektive Schreibberechtigung wird im Fast-Path anhand des
        // aktuellen CPL und CR0.WP neu entschieden.
        tlbWritable[idx] = pageWrite;
        tlbUser[idx] = pageUser;
        tlbDirty[idx] = isWrite || (pte & 0x40) != 0;
        tlbLargePage[idx] = false;
        tlbPdeAddress[idx] = pdAddr;
        tlbPteAddress[idx] = ptAddr;

        recordTestTlbFill(idx);
        return (physPage | (linear & 0xFFF)) & a20Mask;
    }

    /* ====================================================================
     *  Physikalischer Speicherzugriff
     *  A20 wird NICHT in readPhysicalByte/writePhysicalByte angewandt,
     *  sondern ausschliesslich in translateAddress/translateAddressWrite.
     * ==================================================================== */
    protected int readPhysicalByte(int addr) {
        return boardDirectreadByte(addr) & 0xFF;
    }

    protected void writePhysicalByte(int addr, int val) {
        boardDirectwriteByte(addr, val & 0xFF);
    }

    protected int readPhysicalWord(int addr) {
        return boardDirectreadMemoryWord(addr) & 0xFFFF;
    }

    protected void writePhysicalWord(int addr, int val) {
        boardDirectwriteMemoryWord(addr, val);
    }

    protected int readPhysicalDword(int addr) {
        return boardDirectreadMemoryDword(addr);
    }

    protected void writePhysicalDword(int addr, int val) {
        boardDirectwriteMemoryDword(addr, val);
    }

    /* ====================================================================
     *  CPU-interne lineare Systemzugriffe
     * ====================================================================
     * GDTR/IDTR/LDTR/TR-Basen sowie TSS-Basen sind lineare Adressen. Auch
     * CPU-interne Zugriffe auf GDT, LDT, IDT und TSS gehen bei aktivem Paging
     * durch die Seitentabellen, allerdings als Supervisor-Zugriffe - unabhaengig
     * vom aktuellen CPL/V86-Kontext. Vorher wurden dafuer readPhysical*()
     * verwendet. Das funktioniert nur solange lineare und physische Adressen
     * zufaellig identisch sind. Windows 3.x/95 und DOS-Extender aktivieren aber
     * Paging/VM86 und koennen Tabellen/Stacks anders mappen; dann liest die CPU
     * falsche Deskriptoren oder Gate-Eintraege, was sich als Reboots,
     * fehlerhafte HDD-/BIOS-Services oder DOS/16M/DOS4GW-Fehler aeussert.
     */
    protected int translateSystemAddress(int linear, boolean isWrite) {
        if (!pagingEnabled) {
            return linear & a20Mask;
        }

        int page = linear >>> 12;
        int idx = page & (TLB_SIZE - 1);
        if (tlbValid[idx] && tlbVirtual[idx] == page) {
            if (isWrite
                    && !tlbWritable[idx]
                    && ((cr0 & CR0_WP) != 0 && hasSupervisorWriteProtection())) {
                cr2 = linear;
                throw new CpuException(EXC_PAGE_FAULT, 0x03);
            }
            if (isWrite) {
                markTlbDirty(idx);
            }
            return (tlbPhysical[idx] | (linear & 0xFFF)) & a20Mask;
        }

        if (supportsTlbTestRegisters() && restoreTestTlbPage(linear))
            return translateSystemAddress(linear, isWrite);
        int errorCode = isWrite ? 0x02 : 0x00; // Supervisor-Zugriff, kein U/S-Bit
        int pdIdx = (linear >>> 22) & 0x3FF;
        int pdAddr = (cr3 & 0xFFFFF000) | (pdIdx << 2);
        int pde = readPhysicalDword(pdAddr);
        if ((pde & 1) == 0) {
            cr2 = linear;
            throw new CpuException(EXC_PAGE_FAULT, errorCode);
        }

        if ((pde & 0x80) != 0 && (cr4 & CR4_PSE) != 0) {
            boolean pageWrite = (pde & 0x02) != 0;
            if (isWrite && !pageWrite && ((cr0 & CR0_WP) != 0 && hasSupervisorWriteProtection())) {
                cr2 = linear;
                throw new CpuException(EXC_PAGE_FAULT, errorCode | 0x01);
            }

            int pdeUpdate = isWrite ? 0x60 : 0x20;
            if ((pde & pdeUpdate) != pdeUpdate) {
                writePhysicalDword(pdAddr, pde | pdeUpdate);
            }

            int physPage = (pde & 0xFFC00000) | (linear & 0x003FF000);
            tlbValid[idx] = true;
            tlbVirtual[idx] = page;
            tlbPhysical[idx] = physPage;
            tlbWritable[idx] = pageWrite;
            tlbUser[idx] = (pde & 0x04) != 0;
            tlbDirty[idx] = isWrite || (pde & 0x40) != 0;
            tlbLargePage[idx] = true;
            tlbPdeAddress[idx] = pdAddr;
            tlbPteAddress[idx] = -1;

            recordTestTlbFill(idx);
            return (physPage | (linear & 0xFFF)) & a20Mask;
        }

        int ptIdx = (linear >>> 12) & 0x3FF;
        int ptAddr = (pde & 0xFFFFF000) | (ptIdx << 2);
        int pte = readPhysicalDword(ptAddr);
        if ((pte & 1) == 0) {
            cr2 = linear;
            throw new CpuException(EXC_PAGE_FAULT, errorCode);
        }

        boolean pageWrite = ((pde & 0x02) != 0) && ((pte & 0x02) != 0);
        if (isWrite && !pageWrite && ((cr0 & CR0_WP) != 0 && hasSupervisorWriteProtection())) {
            cr2 = linear;
            throw new CpuException(EXC_PAGE_FAULT, errorCode | 0x01);
        }

        if ((pde & 0x20) == 0) {
            writePhysicalDword(pdAddr, pde | 0x20);
        }
        if (isWrite) {
            if ((pte & 0x60) != 0x60) {
                writePhysicalDword(ptAddr, pte | 0x60);
            }
        } else if ((pte & 0x20) == 0) {
            writePhysicalDword(ptAddr, pte | 0x20);
        }

        int physPage = pte & 0xFFFFF000;
        tlbValid[idx] = true;
        tlbVirtual[idx] = page;
        tlbPhysical[idx] = physPage;
        tlbWritable[idx] = pageWrite;
        tlbUser[idx] = ((pde & 0x04) != 0) && ((pte & 0x04) != 0);
        tlbDirty[idx] = isWrite || (pte & 0x40) != 0;
        tlbLargePage[idx] = false;
        tlbPdeAddress[idx] = pdAddr;
        tlbPteAddress[idx] = ptAddr;

        recordTestTlbFill(idx);
        return (physPage | (linear & 0xFFF)) & a20Mask;
    }

    protected int readSystemByte(int linear) {
        return readPhysicalByte(translateSystemAddress(linear, false));
    }

    protected void writeSystemByte(int linear, int val) {
        writePhysicalByte(translateSystemAddress(linear, true), val);
    }

    protected int readSystemWord(int linear) {
        if (sameLinearPage(linear, 2)) {
            int phys = translateSystemAddress(linear, false);
            if (a20Enabled) {
                return boardDirectreadMemoryWord(phys) & 0xFFFF;
            }
            return (boardDirectreadByte(phys) & 0xFF)
                    | ((boardDirectreadByte((phys + 1) & a20Mask) & 0xFF) << 8);
        }
        return readSystemByte(linear) | (readSystemByte(linear + 1) << 8);
    }

    protected void writeSystemWord(int linear, int val) {
        if (sameLinearPage(linear, 2)) {
            int phys = translateSystemAddress(linear, true);
            if (a20Enabled) {
                boardDirectwriteMemoryWord(phys, val);
                return;
            }
            boardDirectwriteByte(phys, val & 0xFF);
            boardDirectwriteByte((phys + 1) & a20Mask, (val >>> 8) & 0xFF);
            return;
        }
        writeSystemByte(linear, val & 0xFF);
        writeSystemByte(linear + 1, (val >>> 8) & 0xFF);
    }

    protected int readSystemDword(int linear) {
        if (sameLinearPage(linear, 4)) {
            int phys = translateSystemAddress(linear, false);
            if (a20Enabled) {
                return boardDirectreadMemoryDword(phys);
            }
            return (boardDirectreadByte(phys) & 0xFF)
                    | ((boardDirectreadByte((phys + 1) & a20Mask) & 0xFF) << 8)
                    | ((boardDirectreadByte((phys + 2) & a20Mask) & 0xFF) << 16)
                    | ((boardDirectreadByte((phys + 3) & a20Mask) & 0xFF) << 24);
        }
        return readSystemByte(linear)
                | (readSystemByte(linear + 1) << 8)
                | (readSystemByte(linear + 2) << 16)
                | (readSystemByte(linear + 3) << 24);
    }

    protected void writeSystemDword(int linear, int val) {
        if (sameLinearPage(linear, 4)) {
            int phys = translateSystemAddress(linear, true);
            if (a20Enabled) {
                boardDirectwriteMemoryDword(phys, val);
                return;
            }
            boardDirectwriteByte(phys, val & 0xFF);
            boardDirectwriteByte((phys + 1) & a20Mask, (val >>> 8) & 0xFF);
            boardDirectwriteByte((phys + 2) & a20Mask, (val >>> 16) & 0xFF);
            boardDirectwriteByte((phys + 3) & a20Mask, (val >>> 24) & 0xFF);
            return;
        }
        writeSystemByte(linear, val & 0xFF);
        writeSystemByte(linear + 1, (val >>> 8) & 0xFF);
        writeSystemByte(linear + 2, (val >>> 16) & 0xFF);
        writeSystemByte(linear + 3, (val >>> 24) & 0xFF);
    }

    /* ====================================================================
     *  Segment-Basis
     * ==================================================================== */
    protected int getSegBase(int seg) {
        switch (seg) {
            case SEG_ES:
                return esBase;
            case SEG_CS:
                return csBase;
            case SEG_SS:
                return ssBase;
            case SEG_DS:
                return dsBase;
            case SEG_FS:
                return fsBase;
            case SEG_GS:
                return gsBase;
            default:
                return dsBase;
        }
    }

    protected int getEffectiveSegment() {
        if (segOverride >= 0) return segOverride;
        return SEG_DS;
    }

    protected int getEffectiveSegmentSS() {
        if (segOverride >= 0) return segOverride;
        return SEG_SS;
    }

    private int getSegSelectorForAccess(int seg) {
        switch (seg) {
            case SEG_ES:
                return es;
            case SEG_CS:
                return cs;
            case SEG_SS:
                return ss;
            case SEG_DS:
                return ds;
            case SEG_FS:
                return fs;
            case SEG_GS:
                return gs;
            default:
                return ds;
        }
    }

    private long getSegDescForAccess(int seg) {
        switch (seg) {
            case SEG_ES:
                return esDesc;
            case SEG_CS:
                return csDesc;
            case SEG_SS:
                return ssDesc;
            case SEG_DS:
                return dsDesc;
            case SEG_FS:
                return fsDesc;
            case SEG_GS:
                return gsDesc;
            default:
                return dsDesc;
        }
    }

    private int getSegLimitForAccess(int seg) {
        switch (seg) {
            case SEG_ES:
                return esLimit;
            case SEG_CS:
                return csLimit;
            case SEG_SS:
                return ssLimit;
            case SEG_DS:
                return dsLimit;
            case SEG_FS:
                return fsLimit;
            case SEG_GS:
                return gsLimit;
            default:
                return dsLimit;
        }
    }

    private void throwSegmentAccessFault(int seg, int errorCode) {
        if (seg == SEG_SS) {
            throw new CpuException(EXC_STACK_FAULT, errorCode);
        }
        throw new CpuException(EXC_GENERAL_PROTECTION, errorCode);
    }

    protected void checkSegmentAccess(int seg, int offset, int sizeBytes, boolean write) {
        if (!STRICT_SEGMENT_CHECKS || !inProtectedMode || v86Mode() || cpl == 0) {
            return;
        }

        int selector = getSegSelectorForAccess(seg);
        if ((selector & 0xFFFC) == 0) {
            throwSegmentAccessFault(seg, 0);
        }

        long desc = getSegDescForAccess(seg);
        if (desc == 0) {
            return;
        }

        int access = (int) ((desc >>> 40) & 0xFF);
        if ((access & 0x80) == 0) {
            if (seg == SEG_SS) {
                throw new CpuException(EXC_STACK_FAULT, selector & 0xFFFC);
            }
            throw new CpuException(EXC_SEGMENT_NOT_PRESENT, selector & 0xFFFC);
        }

        int typeFull = descriptorTypeFull(desc);
        boolean application = (typeFull & 0x10) != 0;
        boolean code = (typeFull & 0x08) != 0;
        if (!application) {
            throwSegmentAccessFault(seg, selector & 0xFFFC);
        }
        if (write) {
            if (code || (typeFull & 0x02) == 0) {
                throwSegmentAccessFault(seg, 0);
            }
        } else if (code && (typeFull & 0x02) == 0) {
            throwSegmentAccessFault(seg, 0);
        }

        long low = offset & 0xFFFFFFFFL;
        long high = low + Math.max(1, sizeBytes) - 1L;
        if (high > 0xFFFFFFFFL) {
            throwSegmentAccessFault(seg, 0);
        }

        boolean expandDown = application && !code && (typeFull & 0x04) != 0;
        long limit = getSegLimitForAccess(seg) & 0xFFFFFFFFL;
        if (expandDown) {
            long upper = (desc & (1L << 54)) != 0 ? 0xFFFFFFFFL : 0xFFFFL;
            if (low <= limit || high > upper) {
                throwSegmentAccessFault(seg, 0);
            }
        } else if (high > limit) {
            throwSegmentAccessFault(seg, 0);
        }
    }

    protected int linearAddress(int seg, int offset) {
        return getSegBase(seg) + offset;
    }

    /* ====================================================================
     *  Lineare Speicherzugriffe (Segment→Linear→Physikalisch)
     * ==================================================================== */
    private boolean sameLinearPage(int linear, int sizeBytes) {
        return ((linear ^ (linear + sizeBytes - 1)) & 0xFFFFF000) == 0;
    }

    protected int readMem8(int seg, int offset) {
        checkSegmentAccess(seg, offset, 1, false);
        int linear = linearAddress(seg, offset);
        if (debugRecording && (dr7 & 255) != 0) recordDebugData(linear, 1, false);
        int phys = translateAddress(linear);
        cycle();
        return boardDirectreadByte(phys) & 0xFF;
    }

    protected void writeMem8(int seg, int offset, int val) {
        checkSegmentAccess(seg, offset, 1, true);
        int linear = linearAddress(seg, offset);
        if (debugRecording && (dr7 & 255) != 0) recordDebugData(linear, 1, true);
        int phys = translateAddressWrite(linear);
        rememberVmStackWrite(linear, 1, val);
        traceWin95LowWrite(linear, phys, 1, val);
        cycle();
        boardDirectwriteByte(phys, val & 0xFF);
    }

    protected int readMem16(int seg, int offset) {
        checkSegmentAccess(seg, offset, 2, false);
        int linear = linearAddress(seg, offset);
        if (debugRecording && (dr7 & 255) != 0) recordDebugData(linear, 2, false);
        if (sameLinearPage(linear, 2)) {
            int phys = translateAddress(linear);
            cycle();
            if (a20Enabled) {
                return boardDirectreadMemoryWord(phys) & 0xFFFF;
            }
            return (boardDirectreadByte(phys) & 0xFF)
                    | ((boardDirectreadByte((phys + 1) & a20Mask) & 0xFF) << 8);
        }
        int lo = readMem8(seg, offset);
        int hi = readMem8(seg, offset + 1);
        return lo | (hi << 8);
    }

    protected void writeMem16(int seg, int offset, int val) {
        checkSegmentAccess(seg, offset, 2, true);
        int linear = linearAddress(seg, offset);
        if (debugRecording && (dr7 & 255) != 0) recordDebugData(linear, 2, true);
        if (sameLinearPage(linear, 2)) {
            int phys = translateAddressWrite(linear);
            rememberVmStackWrite(linear, 2, val);
            traceWin95LowWrite(linear, phys, 2, val);
            cycle();
            if (a20Enabled) {
                boardDirectwriteMemoryWord(phys, val);
                return;
            }
            boardDirectwriteByte(phys, val & 0xFF);
            boardDirectwriteByte((phys + 1) & a20Mask, (val >>> 8) & 0xFF);
            return;
        }
        int phys0 = translateAddressWrite(linear);
        int phys1 = translateAddressWrite(linear + 1);
        rememberVmStackWrite(linear, 2, val);
        traceWin95LowWrite(linear, phys0, 2, val);
        cycle(2);
        boardDirectwriteByte(phys0, val & 0xFF);
        boardDirectwriteByte(phys1, (val >>> 8) & 0xFF);
    }

    protected int readMem32(int seg, int offset) {
        checkSegmentAccess(seg, offset, 4, false);
        int linear = linearAddress(seg, offset);
        if (debugRecording && (dr7 & 255) != 0) recordDebugData(linear, 4, false);
        if (sameLinearPage(linear, 4)) {
            int phys = translateAddress(linear);
            cycle();
            if (a20Enabled) {
                return boardDirectreadMemoryDword(phys);
            }
            return (boardDirectreadByte(phys) & 0xFF)
                    | ((boardDirectreadByte((phys + 1) & a20Mask) & 0xFF) << 8)
                    | ((boardDirectreadByte((phys + 2) & a20Mask) & 0xFF) << 16)
                    | ((boardDirectreadByte((phys + 3) & a20Mask) & 0xFF) << 24);
        }
        int b0 = readMem8(seg, offset);
        int b1 = readMem8(seg, offset + 1);
        int b2 = readMem8(seg, offset + 2);
        int b3 = readMem8(seg, offset + 3);
        return b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
    }

    protected void writeMem32(int seg, int offset, int val) {
        checkSegmentAccess(seg, offset, 4, true);
        int linear = linearAddress(seg, offset);
        if (debugRecording && (dr7 & 255) != 0) recordDebugData(linear, 4, true);
        if (sameLinearPage(linear, 4)) {
            int phys = translateAddressWrite(linear);
            rememberVmStackWrite(linear, 4, val);
            traceWin95LowWrite(linear, phys, 4, val);
            cycle();
            if (a20Enabled) {
                boardDirectwriteMemoryDword(phys, val);
                return;
            }
            boardDirectwriteByte(phys, val & 0xFF);
            boardDirectwriteByte((phys + 1) & a20Mask, (val >>> 8) & 0xFF);
            boardDirectwriteByte((phys + 2) & a20Mask, (val >>> 16) & 0xFF);
            boardDirectwriteByte((phys + 3) & a20Mask, (val >>> 24) & 0xFF);
            return;
        }
        int phys0 = translateAddressWrite(linear);
        int phys1 = translateAddressWrite(linear + 1);
        int phys2 = translateAddressWrite(linear + 2);
        int phys3 = translateAddressWrite(linear + 3);
        rememberVmStackWrite(linear, 4, val);
        traceWin95LowWrite(linear, phys0, 4, val);
        cycle(4);
        boardDirectwriteByte(phys0, val & 0xFF);
        boardDirectwriteByte(phys1, (val >>> 8) & 0xFF);
        boardDirectwriteByte(phys2, (val >>> 16) & 0xFF);
        boardDirectwriteByte(phys3, (val >>> 24) & 0xFF);
    }

    private void traceWin95LowWrite(int linear, int physical, int size, int value) {
        if (!TRACE_WIN95_LOW_WRITES) {
            return;
        }
        boolean ivt23 = physical >= 0x0000008C && physical < 0x00000090;
        boolean ivt4b = physical >= 0x0000012C && physical < 0x00000130;
        if (ivt23 || ivt4b) {
            if (tracedWin95IvtWrites >= 64) {
                return;
            }
            tracedWin95IvtWrites++;
            System.err.printf(
                    "[I486/IVT-WATCH] n=%d vector=%02X at=%04X:%08X "
                            + "linear=%08X phys=%08X size=%d value=%08X "
                            + "a20=%s ds=%04X es=%04X ss=%04X si=%08X di=%08X "
                            + "cx=%08X bytes=%s%n",
                    tracedWin95IvtWrites,
                    physical >>> 2,
                    cs & 0xFFFF,
                    currentInstructionEip,
                    linear,
                    physical,
                    size,
                    value,
                    Boolean.toString(a20Enabled),
                    ds & 0xFFFF,
                    es & 0xFFFF,
                    ss & 0xFFFF,
                    esi,
                    edi,
                    ecx,
                    formatCodeBytes(csBase, currentInstructionEip, 10));
            if (inProtectedMode) {
                traceIvtWriteHistory();
            }
            return;
        }
        if (tracedWin95LowWrites >= 160) {
            return;
        }
        boolean lowLoaderArea = physical >= 0x00002060 && physical < 0x00002120;
        boolean pointerTable = physical >= 0x0008DF20 && physical < 0x0008DF40;
        if (!lowLoaderArea && !pointerTable) {
            return;
        }
        tracedWin95LowWrites++;
        System.err.printf(
                "[I486/MEM-WATCH] n=%d at=%04X:%08X linear=%08X phys=%08X "
                        + "size=%d value=%08X a20=%s ds=%04X es=%04X ss=%04X "
                        + "si=%08X di=%08X cx=%08X bytes=%s%n",
                tracedWin95LowWrites,
                cs & 0xFFFF,
                currentInstructionEip,
                linear,
                physical,
                size,
                value,
                Boolean.toString(a20Enabled),
                ds & 0xFFFF,
                es & 0xFFFF,
                ss & 0xFFFF,
                esi,
                edi,
                ecx,
                formatCodeBytes(csBase, currentInstructionEip, 10));
    }

    private void rememberVmStackWrite(int linear, int size, int value) {
        if (!TRACE_FIRST_UD
                || firstInvalidOpcodeTraced
                || vmStackWatchLinear == -1
                || Math.abs((long) linear - vmStackWatchLinear) > 128L) {
            return;
        }
        if (WATCH_LINEAR != -1
                && !watchHistoryTraced
                && inProtectedMode
                && (eflags & FLAG_VM) == 0
                && (cs & 0xFFFF) == 0x0028
                && linear == WATCH_LINEAR
                && (WATCH_EIP == -1 || currentInstructionEip == WATCH_EIP)) {
            watchHistoryTraced = true;
            traceInstructionHistory("WATCH-HISTORY");
        }
        int pos = vmWritePos;
        vmWriteCS[pos] = cs & 0xFFFF;
        vmWriteCSBase[pos] = csBase;
        vmWriteEIP[pos] = currentInstructionEip;
        vmWriteLinear[pos] = linear;
        vmWriteSize[pos] = size;
        vmWriteValue[pos] = value;
        vmWriteFlags[pos] = eflags;
        vmWriteEAX[pos] = eax;
        vmWriteEBX[pos] = ebx;
        vmWriteECX[pos] = ecx;
        vmWriteEDX[pos] = edx;
        vmWriteESI[pos] = esi;
        vmWriteEDI[pos] = edi;
        vmWriteEBP[pos] = ebp;
        vmWriteESP[pos] = esp;
        vmWritePos = (pos + 1) % VM_STACK_WRITE_RING;
        if (vmWriteCount < VM_STACK_WRITE_RING) {
            vmWriteCount++;
        }
    }

    protected void rememberVmEvent(
            int kind,
            int vector,
            int fromCS,
            int fromEIP,
            int fromSS,
            int fromESP,
            int flags,
            int toCS,
            int toEIP,
            int toSS,
            int toESP) {
        if (!TRACE_FIRST_UD || firstInvalidOpcodeTraced) {
            return;
        }
        int pos = vmEventPos;
        vmEventKind[pos] = kind;
        vmEventVector[pos] = vector;
        vmEventFromCS[pos] = fromCS & 0xFFFF;
        vmEventFromEIP[pos] = fromEIP;
        vmEventFromSS[pos] = fromSS & 0xFFFF;
        vmEventFromESP[pos] = fromESP;
        vmEventFlags[pos] = flags;
        vmEventToCS[pos] = toCS & 0xFFFF;
        vmEventToEIP[pos] = toEIP;
        vmEventToSS[pos] = toSS & 0xFFFF;
        vmEventToESP[pos] = toESP;
        vmEventPos = (pos + 1) % VM_EVENT_RING;
        if (vmEventCount < VM_EVENT_RING) {
            vmEventCount++;
        }
        if (WATCH_LINEAR != -1) {
            return;
        }
        if (kind == 1) {
            vmStackWatchLinear = ((fromSS & 0xFFFF) << 4) + (fromESP & 0xFFFF);
        } else if (kind == 2) {
            vmStackWatchLinear = ((toSS & 0xFFFF) << 4) + (toESP & 0xFFFF);
        }
    }

    private void traceIvtWriteHistory() {
        traceInstructionHistory("IVT-HISTORY");
    }

    public void traceInstructionHistory(String label) {
        int count = Math.min(instructionTraceCount, 32);
        int start = (instructionTracePos - count + INSTRUCTION_TRACE_RING) % INSTRUCTION_TRACE_RING;
        for (int n = 0; n < count; n++) {
            int i = (start + n) % INSTRUCTION_TRACE_RING;
            System.err.printf(
                    "[I486/%s] %02d %04X:%08X linear=%08X "
                            + "bytes=%s eax=%08X ebx=%08X ecx=%08X edx=%08X "
                            + "esi=%08X edi=%08X ebp=%08X "
                            + "ds=%04X es=%04X ss:esp=%04X:%08X flags=%08X%n",
                    label,
                    n,
                    instructionTraceCS[i] & 0xFFFF,
                    instructionTraceEIP[i],
                    instructionTraceCSBase[i] + instructionTraceEIP[i],
                    formatCodeBytes(instructionTraceCSBase[i], instructionTraceEIP[i], 10),
                    instructionTraceEAX[i],
                    instructionTraceEBX[i],
                    instructionTraceECX[i],
                    instructionTraceEDX[i],
                    instructionTraceESI[i],
                    instructionTraceEDI[i],
                    instructionTraceEBP[i],
                    instructionTraceDS[i] & 0xFFFF,
                    instructionTraceES[i] & 0xFFFF,
                    instructionTraceSS[i] & 0xFFFF,
                    instructionTraceESP[i],
                    instructionTraceEFLAGS[i]);
        }
    }

    public void traceAfterIdeCommand() {
        if (Boolean.getBoolean("jemu.i486.traceAfterIdeCommand")
                && tracedIdeCommandInstructions == 0) {
            tracedIdeCommandInstructions = 1;
        }
    }

    /* ====================================================================
     *  Befehls-Fetch (mit EIP-Maskierung)
     *  Korrektur: V86-Mode maskiert EIP ebenfalls auf 16 Bit.
     * ==================================================================== */
    /**
     * FIX: EIP-Maskierung nur in Real-Mode und V86-Mode. Im Protected Mode (auch mit 16-Bit CS)
     * bleibt EIP 32-Bit; die Begrenzung erfolgt durch die Segment-Limits.
     */
    protected int fetchByte() {
        return fetchInstructionByte(true);
    }

    protected final int fetchInstructionByte(boolean chargeFetchCycle) {
        int linear = csBase + eip;
        int phys = translateAddress(linear);
        int val = boardDirectreadByte(phys) & 0xFF;
        eip = (eip + 1);
        // KORREKTUR: EIP muss auf 16 Bit maskiert werden, sobald das *aktuelle*
        // Code-Segment 16-Bit ist (defaultOperandSize32 == false).
        // Das gilt für:
        //  - Real Mode
        //  - V86 Mode
        //  - Protected Mode mit 16-Bit Code-Segment (D/B-Bit = 0 im Deskriptor)
        //
        // Im 32-Bit Protected Mode (defaultOperandSize32=true) bleibt EIP 32-Bit.
        // Die vorherige Bedingung "!inProtectedMode || VM" war falsch und führte
        // dazu, dass in 16-Bit PM-Code (z.B. DOS-Extender, DPMI, Win95-Setup)
        // EIP über 0xFFFF hinauslief → falsche Lineare Adresse → falsche Opcodes
        // → #GP/#UD → DOSX faultet selbst → "Bad Fault in MS-DOS Extender".
        //
        // defaultOperandSize32 wird beim CS-Laden aus dem Deskriptor-Bit 54 gesetzt.
        if (!defaultOperandSize32) {
            eip &= 0xFFFF;
        }
        if (chargeFetchCycle) cycle();
        return val;
    }

    protected int fetchWord() {
        int oldEip = eip;
        // Schneller Pfad fuer den Normalfall: Immediate/Displacement liegt in
        // derselben linearen Seite und 16-Bit-CS wrappt nicht zwischen den Bytes.
        if ((defaultOperandSize32 || oldEip <= 0xFFFE)) {
            int linear = csBase + oldEip;
            if (sameLinearPage(linear, 2)) {
                int phys = translateAddress(linear);
                int val;
                if (a20Enabled || ((phys + 1) & a20Mask) == phys + 1) {
                    val = boardDirectreadMemoryWord(phys) & 0xFFFF;
                } else {
                    val =
                            (boardDirectreadByte(phys) & 0xFF)
                                    | ((boardDirectreadByte((phys + 1) & a20Mask) & 0xFF) << 8);
                }
                eip = oldEip + 2;
                if (!defaultOperandSize32) eip &= 0xFFFF;
                cycle(2);
                return val;
            }
        }
        int lo = fetchByte();
        int hi = fetchByte();
        return lo | (hi << 8);
    }

    protected int fetchDword() {
        int oldEip = eip;
        if ((defaultOperandSize32 || oldEip <= 0xFFFC)) {
            int linear = csBase + oldEip;
            if (sameLinearPage(linear, 4)) {
                int phys = translateAddress(linear);
                int val;
                if (a20Enabled || ((phys + 3) & a20Mask) == phys + 3) {
                    val = boardDirectreadMemoryDword(phys);
                } else {
                    val =
                            (boardDirectreadByte(phys) & 0xFF)
                                    | ((boardDirectreadByte((phys + 1) & a20Mask) & 0xFF) << 8)
                                    | ((boardDirectreadByte((phys + 2) & a20Mask) & 0xFF) << 16)
                                    | ((boardDirectreadByte((phys + 3) & a20Mask) & 0xFF) << 24);
                }
                eip = oldEip + 4;
                if (!defaultOperandSize32) eip &= 0xFFFF;
                cycle(4);
                return val;
            }
        }
        int b0 = fetchByte();
        int b1 = fetchByte();
        int b2 = fetchByte();
        int b3 = fetchByte();
        return b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
    }

    protected int fetchImm() {
        return operandSize32 ? fetchDword() : fetchWord();
    }

    protected int fetchAddr() {
        return addressSize32 ? fetchDword() : fetchWord();
    }

    /* ====================================================================
     *  Stack-Operationen
     * ==================================================================== */
    protected void push16(int val) {
        if (stackSize32) {
            esp = (esp - 2);
            writeMem16(SEG_SS, esp, val);
        } else {
            int sp = (esp - 2) & 0xFFFF;
            esp = (esp & 0xFFFF0000) | sp;
            writeMem16(SEG_SS, sp, val);
        }
    }

    protected void push32(int val) {
        if (stackSize32) {
            esp = (esp - 4);
            writeMem32(SEG_SS, esp, val);
        } else {
            int sp = (esp - 4) & 0xFFFF;
            esp = (esp & 0xFFFF0000) | sp;
            writeMem32(SEG_SS, sp, val);
        }
    }

    protected int pop16() {
        int val;
        if (stackSize32) {
            val = readMem16(SEG_SS, esp);
            esp = (esp + 2);
        } else {
            int sp = esp & 0xFFFF;
            val = readMem16(SEG_SS, sp);
            esp = (esp & 0xFFFF0000) | ((sp + 2) & 0xFFFF);
        }
        return val;
    }

    protected int pop32() {
        int val;
        if (stackSize32) {
            val = readMem32(SEG_SS, esp);
            esp = (esp + 4);
        } else {
            int sp = esp & 0xFFFF;
            val = readMem32(SEG_SS, sp);
            esp = (esp & 0xFFFF0000) | ((sp + 4) & 0xFFFF);
        }
        return val;
    }

    protected void pushVal(int val) {
        if (operandSize32) push32(val);
        else push16(val & 0xFFFF);
    }

    protected int popVal() {
        return operandSize32 ? pop32() : pop16();
    }

    /* ====================================================================
     *  Hilfsfunktionen: Push auf neuen Stack (Task-Switch)
     * ==================================================================== */
    protected void pushToNewStack32(int newSSBase, int[] espRef, int val) {
        espRef[0] -= 4;
        int linear = newSSBase + espRef[0];
        int phys = translateAddressWrite(linear);
        writePhysicalByte(phys, val & 0xFF);
        writePhysicalByte(phys + 1, (val >> 8) & 0xFF);
        writePhysicalByte(phys + 2, (val >> 16) & 0xFF);
        writePhysicalByte(phys + 3, (val >> 24) & 0xFF);
    }

    protected void pushToNewStack16(int newSSBase, int[] espRef, int val) {
        espRef[0] = (espRef[0] - 2) & 0xFFFF;
        int linear = newSSBase + espRef[0];
        int phys = translateAddressWrite(linear);
        writePhysicalByte(phys, val & 0xFF);
        writePhysicalByte(phys + 1, (val >> 8) & 0xFF);
    }

    /* ====================================================================
     *  Flag-Lesehilfen
     * ==================================================================== */
    protected boolean cf() {
        return (eflags & FLAG_CF) != 0;
    }

    protected boolean pf() {
        return (eflags & FLAG_PF) != 0;
    }

    protected boolean af() {
        return (eflags & FLAG_AF) != 0;
    }

    protected boolean zf() {
        return (eflags & FLAG_ZF) != 0;
    }

    protected boolean sf() {
        return (eflags & FLAG_SF) != 0;
    }

    protected boolean df() {
        return (eflags & FLAG_DF) != 0;
    }

    protected boolean of() {
        return (eflags & FLAG_OF) != 0;
    }

    protected boolean tf() {
        return (eflags & FLAG_TF) != 0;
    }

    protected boolean iflag() {
        return (eflags & FLAG_IF) != 0;
    }

    protected boolean v86Mode() {
        return (eflags & FLAG_VM) != 0;
    }

    protected int getIOPL() {
        return (eflags & FLAG_IOPL) >> 12;
    }

    /**
     * I/O-Privilege-Pruefung fuer IN/OUT/INS/OUTS.
     *
     * <p>Windows Enhanced Mode und DPMI/VM86-Monitore verlassen sich darauf, dass I/O bei CPL >
     * IOPL bzw. in VM86 ueber die TSS-I/O-Bitmap freigegeben oder per #GP reflektiert wird. Ein
     * globales Durchlassen laesst DOS-Treiber an Windows vorbei direkt an die Hardware, was
     * Maus-/Keyboard-/IRQ-Zustaende leicht aus dem Tritt bringt.
     */
    protected void checkIOPermission(int port, int sizeBytes) {
        if (!inProtectedMode) {
            return;
        }
        port &= 0xFFFF;
        if (sizeBytes <= 0) {
            sizeBytes = 1;
        }

        boolean virtual8086 = (eflags & FLAG_VM) != 0;
        if (!virtual8086 && cpl <= getIOPL()) {
            return;
        }
        // VM86 I/O always checks the TSS bitmap, even at IOPL 3.
        // IOPL 3 permits CLI/STI in VM86; it does not bypass port trapping.
        if (ioBitmapAllows(port, sizeBytes)) {
            return;
        }
        cycle();
        throw new CpuException(EXC_GENERAL_PROTECTION, 0);
    }

    private boolean ioBitmapAllows(int port, int sizeBytes) {
        // A valid 32-bit TSS can start at linear address zero.
        if ((trType != 9 && trType != 11) || trLimit < 0x67) {
            return false;
        }

        int ioMapBase = readSystemWord(trBase + 0x66) & 0xFFFF;
        if (ioMapBase > trLimit) {
            return false;
        }

        for (int i = 0; i < sizeBytes; i++) {
            // Permission bits continue past port FFFF into the bitmap's
            // terminator byte; they do not wrap to permissions for port 0.
            int p = port + i;
            int byteOffset = ioMapBase + (p >>> 3);
            if (byteOffset > trLimit) {
                return false;
            }
            int mask = 1 << (p & 7);
            if ((readSystemByte(trBase + byteOffset) & mask) != 0) {
                return false;
            }
        }
        return true;
    }

    /* ====================================================================
     *  Flag-Schreibhilfen
     * ==================================================================== */
    protected void setCF(boolean v) {
        if (v) eflags |= FLAG_CF;
        else eflags &= ~FLAG_CF;
    }

    protected void setPF(boolean v) {
        if (v) eflags |= FLAG_PF;
        else eflags &= ~FLAG_PF;
    }

    protected void setAF(boolean v) {
        if (v) eflags |= FLAG_AF;
        else eflags &= ~FLAG_AF;
    }

    protected void setZF(boolean v) {
        if (v) eflags |= FLAG_ZF;
        else eflags &= ~FLAG_ZF;
    }

    protected void setSF(boolean v) {
        if (v) eflags |= FLAG_SF;
        else eflags &= ~FLAG_SF;
    }

    protected void setOF(boolean v) {
        if (v) eflags |= FLAG_OF;
        else eflags &= ~FLAG_OF;
    }

    /* ====================================================================
     *  Flags für logische Operationen (AND, OR, XOR, TEST)
     * ==================================================================== */
    protected void setFlagsLogic8(int result) {
        result &= 0xFF;
        eflags =
                (eflags & ~(FLAG_CF | FLAG_OF | FLAG_AF | FLAG_SF | FLAG_ZF | FLAG_PF))
                        | BYTE_FLAGS[result & 255];
    }

    protected void setFlagsLogic16(int result) {
        result &= 0xFFFF;
        eflags =
                (eflags & ~(FLAG_CF | FLAG_OF | FLAG_AF | FLAG_SF | FLAG_ZF | FLAG_PF))
                        | ((result & 0x8000) != 0 ? FLAG_SF : 0)
                        | (result == 0 ? FLAG_ZF : 0)
                        | PARITY_FLAGS[result & 255];
    }

    protected void setFlagsLogic32(int result) {
        eflags =
                (eflags & ~(FLAG_CF | FLAG_OF | FLAG_AF | FLAG_SF | FLAG_ZF | FLAG_PF))
                        | ((result & 0x80000000) != 0 ? FLAG_SF : 0)
                        | (result == 0 ? FLAG_ZF : 0)
                        | PARITY_FLAGS[result & 255];
    }

    /* ====================================================================
     *  Flags für Addition (8/16/32 Bit)
     * ==================================================================== */
    protected void setFlagsAdd8(int a, int b, int result) {
        int r = result & 0xFF;
        // Keep control flags intact; publish the arithmetic flags together.
        eflags =
                (eflags & ~(FLAG_CF | FLAG_OF | FLAG_AF | FLAG_SF | FLAG_ZF | FLAG_PF))
                        | ((result & 0x100) != 0 ? FLAG_CF : 0)
                        | (((~(a ^ b) & (a ^ result) & 0x80) != 0) ? FLAG_OF : 0)
                        | ((a ^ b ^ result) & FLAG_AF)
                        | BYTE_FLAGS[r & 255];
    }

    protected void setFlagsAdd16(int a, int b, int result) {
        int r = result & 0xFFFF;
        // Keep control flags intact; publish the arithmetic flags together.
        eflags =
                (eflags & ~(FLAG_CF | FLAG_OF | FLAG_AF | FLAG_SF | FLAG_ZF | FLAG_PF))
                        | ((result & 0x10000) != 0 ? FLAG_CF : 0)
                        | (((~(a ^ b) & (a ^ result) & 0x8000) != 0) ? FLAG_OF : 0)
                        | ((a ^ b ^ result) & FLAG_AF)
                        | ((r & 0x8000) != 0 ? FLAG_SF : 0)
                        | (r == 0 ? FLAG_ZF : 0)
                        | PARITY_FLAGS[r & 255];
    }

    protected void setFlagsAdd32(int a, int b, int result) {
        int r = result;
        // Keep control flags intact; publish the arithmetic flags together.
        eflags =
                (eflags & ~(FLAG_CF | FLAG_OF | FLAG_AF | FLAG_SF | FLAG_ZF | FLAG_PF))
                        | (((a & 0xFFFFFFFFL) + (b & 0xFFFFFFFFL)) > 0xFFFFFFFFL ? FLAG_CF : 0)
                        | (((~(a ^ b) & (a ^ result) & 0x80000000) != 0) ? FLAG_OF : 0)
                        | ((a ^ b ^ result) & FLAG_AF)
                        | ((r & 0x80000000) != 0 ? FLAG_SF : 0)
                        | (r == 0 ? FLAG_ZF : 0)
                        | PARITY_FLAGS[r & 255];
    }

    /* ====================================================================
     *  Flags für Subtraktion (8/16/32 Bit)
     * ==================================================================== */
    protected void setFlagsSub8(int a, int b, int result) {
        int r = result & 0xFF;
        // Keep control flags intact; publish the arithmetic flags together.
        eflags =
                (eflags & ~(FLAG_CF | FLAG_OF | FLAG_AF | FLAG_SF | FLAG_ZF | FLAG_PF))
                        | ((a & 0xFF) < (b & 0xFF) ? FLAG_CF : 0)
                        | ((((a ^ b) & (a ^ result) & 0x80) != 0) ? FLAG_OF : 0)
                        | ((a ^ b ^ result) & FLAG_AF)
                        | BYTE_FLAGS[r & 255];
    }

    protected void setFlagsSub16(int a, int b, int result) {
        int r = result & 0xFFFF;
        // Keep control flags intact; publish the arithmetic flags together.
        eflags =
                (eflags & ~(FLAG_CF | FLAG_OF | FLAG_AF | FLAG_SF | FLAG_ZF | FLAG_PF))
                        | ((a & 0xFFFF) < (b & 0xFFFF) ? FLAG_CF : 0)
                        | ((((a ^ b) & (a ^ result) & 0x8000) != 0) ? FLAG_OF : 0)
                        | ((a ^ b ^ result) & FLAG_AF)
                        | ((r & 0x8000) != 0 ? FLAG_SF : 0)
                        | (r == 0 ? FLAG_ZF : 0)
                        | PARITY_FLAGS[r & 255];
    }

    protected void setFlagsSub32(int a, int b, int result) {
        int r = result;
        // Keep control flags intact; publish the arithmetic flags together.
        eflags =
                (eflags & ~(FLAG_CF | FLAG_OF | FLAG_AF | FLAG_SF | FLAG_ZF | FLAG_PF))
                        | ((a & 0xFFFFFFFFL) < (b & 0xFFFFFFFFL) ? FLAG_CF : 0)
                        | ((((a ^ b) & (a ^ result) & 0x80000000) != 0) ? FLAG_OF : 0)
                        | ((a ^ b ^ result) & FLAG_AF)
                        | ((r & 0x80000000) != 0 ? FLAG_SF : 0)
                        | (r == 0 ? FLAG_ZF : 0)
                        | PARITY_FLAGS[r & 255];
    }

    /* ====================================================================
     *  Registerzugriff (8/16/32 Bit)
     * ==================================================================== */
    protected int getReg8(int idx) {
        switch (idx & 7) {
            case 0:
                return eax & 0xFF;
            case 1:
                return ecx & 0xFF;
            case 2:
                return edx & 0xFF;
            case 3:
                return ebx & 0xFF;
            case 4:
                return (eax >> 8) & 0xFF;
            case 5:
                return (ecx >> 8) & 0xFF;
            case 6:
                return (edx >> 8) & 0xFF;
            case 7:
                return (ebx >> 8) & 0xFF;
        }
        return 0;
    }

    protected void setReg8(int idx, int val) {
        val &= 0xFF;
        switch (idx & 7) {
            case 0:
                eax = (eax & 0xFFFFFF00) | val;
                break;
            case 1:
                ecx = (ecx & 0xFFFFFF00) | val;
                break;
            case 2:
                edx = (edx & 0xFFFFFF00) | val;
                break;
            case 3:
                ebx = (ebx & 0xFFFFFF00) | val;
                break;
            case 4:
                eax = (eax & 0xFFFF00FF) | (val << 8);
                break;
            case 5:
                ecx = (ecx & 0xFFFF00FF) | (val << 8);
                break;
            case 6:
                edx = (edx & 0xFFFF00FF) | (val << 8);
                break;
            case 7:
                ebx = (ebx & 0xFFFF00FF) | (val << 8);
                break;
        }
    }

    protected int getReg16(int idx) {
        switch (idx & 7) {
            case 0:
                return eax & 0xFFFF;
            case 1:
                return ecx & 0xFFFF;
            case 2:
                return edx & 0xFFFF;
            case 3:
                return ebx & 0xFFFF;
            case 4:
                return esp & 0xFFFF;
            case 5:
                return ebp & 0xFFFF;
            case 6:
                return esi & 0xFFFF;
            case 7:
                return edi & 0xFFFF;
        }
        return 0;
    }

    protected void setReg16(int idx, int val) {
        val &= 0xFFFF;
        switch (idx & 7) {
            case 0:
                eax = (eax & 0xFFFF0000) | val;
                break;
            case 1:
                ecx = (ecx & 0xFFFF0000) | val;
                break;
            case 2:
                edx = (edx & 0xFFFF0000) | val;
                break;
            case 3:
                ebx = (ebx & 0xFFFF0000) | val;
                break;
            case 4:
                esp = (esp & 0xFFFF0000) | val;
                break;
            case 5:
                ebp = (ebp & 0xFFFF0000) | val;
                break;
            case 6:
                esi = (esi & 0xFFFF0000) | val;
                break;
            case 7:
                edi = (edi & 0xFFFF0000) | val;
                break;
        }
    }

    protected int getReg32(int idx) {
        switch (idx & 7) {
            case 0:
                return eax;
            case 1:
                return ecx;
            case 2:
                return edx;
            case 3:
                return ebx;
            case 4:
                return esp;
            case 5:
                return ebp;
            case 6:
                return esi;
            case 7:
                return edi;
        }
        return 0;
    }

    protected void setReg32(int idx, int val) {
        switch (idx & 7) {
            case 0:
                eax = val;
                break;
            case 1:
                ecx = val;
                break;
            case 2:
                edx = val;
                break;
            case 3:
                ebx = val;
                break;
            case 4:
                esp = val;
                break;
            case 5:
                ebp = val;
                break;
            case 6:
                esi = val;
                break;
            case 7:
                edi = val;
                break;
        }
    }

    protected int getRegOp(int idx) {
        return operandSize32 ? getReg32(idx) : getReg16(idx);
    }

    protected void setRegOp(int idx, int val) {
        if (operandSize32) setReg32(idx, val);
        else setReg16(idx, val);
    }

    protected int getSegReg(int idx) {
        switch (idx & 7) {
            case 0:
                return es;
            case 1:
                return cs;
            case 2:
                return ss;
            case 3:
                return ds;
            case 4:
                return fs;
            case 5:
                return gs;
            default:
                return 0;
        }
    }

    /* ====================================================================
     *  Segment-Laden (Protected & Real Mode)
     * ==================================================================== */
    protected void loadCodeSegmentProtected(int selector) {
        if ((selector & 0xFFFC) == 0) {
            throw new CpuException(EXC_GENERAL_PROTECTION, 0);
        }
        long desc = loadDescriptor(selector);
        int access = (int) ((desc >> 40) & 0xFF);
        boolean present = (access & 0x80) != 0;
        boolean system = (access & 0x10) != 0;
        boolean code = (access & 0x08) != 0;

        if (!present) {
            throw new CpuException(EXC_SEGMENT_NOT_PRESENT, selector & 0xFFFC);
        }
        if (!system || !code) {
            throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
        }

        desc = markDescriptorAccessed(selector, desc);

        int base = getDescriptorBase(desc);
        int limit = getDescriptorLimit(desc);
        if ((desc & (1L << 55)) != 0) {
            limit = (limit << 12) | 0xFFF;
        }

        cs = selector;
        csBase = base;
        csLimit = limit;
        csDesc = desc;
        cpl = selector & 3;
        boolean db = (desc & (1L << 54)) != 0;
        defaultOperandSize32 = db;
        defaultAddressSize32 = db;
    }

    protected void loadSegReg(int idx, int val) {
        val &= 0xFFFF;
        if (inProtectedMode && !v86Mode()) {
            if (idx == SEG_CS) {
                loadCodeSegmentProtected(val);
                return;
            } else {
                loadSegmentProtected(idx, val);
                if (idx == SEG_SS) {
                    inhibitInterrupt = true;
                    debugSuppressNext = true;
                    stackSize32 = (ssDesc & (1L << 54)) != 0;
                }
                return;
            }
        }
        // Real Mode
        switch (idx) {
            case SEG_ES:
                es = val;
                esBase = val << 4;
                esLimit = 0xFFFF;
                esDesc = 0;
                break;
            case SEG_CS:
                cs = val;
                csBase = val << 4;
                csLimit = 0xFFFF;
                csDesc = 0;
                defaultOperandSize32 = false;
                defaultAddressSize32 = false;
                break;
            case SEG_SS:
                ss = val;
                ssBase = val << 4;
                ssLimit = 0xFFFF;
                ssDesc = 0;
                inhibitInterrupt = true;
                debugSuppressNext = true;
                stackSize32 = false;
                break;
            case SEG_DS:
                ds = val;
                dsBase = val << 4;
                dsLimit = 0xFFFF;
                dsDesc = 0;
                break;
            case SEG_FS:
                fs = val;
                fsBase = val << 4;
                fsLimit = 0xFFFF;
                fsDesc = 0;
                break;
            case SEG_GS:
                gs = val;
                gsBase = val << 4;
                gsLimit = 0xFFFF;
                gsDesc = 0;
                break;
            default:
                break;
        }
    }

    protected void loadSegmentProtected(int idx, int selector) {
        if ((selector & 0xFFFC) == 0 && idx != SEG_SS) {
            switch (idx) {
                case SEG_ES:
                    es = selector;
                    esBase = 0;
                    esLimit = 0;
                    esDesc = 0;
                    break;
                case SEG_DS:
                    ds = selector;
                    dsBase = 0;
                    dsLimit = 0;
                    dsDesc = 0;
                    break;
                case SEG_FS:
                    fs = selector;
                    fsBase = 0;
                    fsLimit = 0;
                    fsDesc = 0;
                    break;
                case SEG_GS:
                    gs = selector;
                    gsBase = 0;
                    gsLimit = 0;
                    gsDesc = 0;
                    break;
            }
            return;
        }
        if ((selector & 0xFFFC) == 0 && idx == SEG_SS) {
            throw new CpuException(EXC_GENERAL_PROTECTION, 0);
        }

        long desc = loadDescriptor(selector);
        int access = (int) ((desc >> 40) & 0xFF);
        int typeFull = descriptorTypeFull(desc);
        int dpl = descriptorDpl(desc);
        int rpl = selector & 0x03;
        boolean present = (access & 0x80) != 0;

        if (!present) {
            traceSegmentLoadFault(idx, selector, desc, "not-present");
            if (idx == SEG_SS) {
                throw new CpuException(EXC_STACK_FAULT, selector & 0xFFFC);
            } else {
                throw new CpuException(EXC_SEGMENT_NOT_PRESENT, selector & 0xFFFC);
            }
        }

        if (idx == SEG_SS) {
            boolean isWritableData = (typeFull & 0x18) == 0x10 && (typeFull & 0x02) != 0;
            if (rpl != cpl || dpl != cpl || !isWritableData) {
                traceSegmentLoadFault(idx, selector, desc, "bad-ss");
                throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
            }
        } else {
            boolean application = (typeFull & 0x10) != 0;
            boolean code = (typeFull & 0x08) != 0;
            boolean readableCode = code && (typeFull & 0x02) != 0;
            boolean data = application && !code;
            boolean conformingCode = isConformingCodeDescriptor(typeFull);

            if (!application || (code && !readableCode)) {
                traceSegmentLoadFault(idx, selector, desc, "bad-type");
                throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
            }
            if ((data || !conformingCode) && (rpl > dpl || cpl > dpl)) {
                traceSegmentLoadFault(idx, selector, desc, "bad-privilege");
                throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
            }
        }

        int base = getDescriptorBase(desc);
        int limit = getDescriptorLimit(desc);
        if ((desc & (1L << 55)) != 0) {
            limit = (limit << 12) | 0xFFF;
        }

        desc = markDescriptorAccessed(selector, desc);

        switch (idx) {
            case SEG_ES:
                es = selector;
                esBase = base;
                esLimit = limit;
                esDesc = desc;
                break;
            case SEG_SS:
                ss = selector;
                ssBase = base;
                ssLimit = limit;
                ssDesc = desc;
                break;
            case SEG_DS:
                ds = selector;
                dsBase = base;
                dsLimit = limit;
                dsDesc = desc;
                break;
            case SEG_FS:
                fs = selector;
                fsBase = base;
                fsLimit = limit;
                fsDesc = desc;
                break;
            case SEG_GS:
                gs = selector;
                gsBase = base;
                gsLimit = limit;
                gsDesc = desc;
                break;
        }
    }

    private void traceSegmentLoadFault(int idx, int selector, long desc, String reason) {
        if (!Boolean.getBoolean("jemu.i486.traceSegmentFault")) {
            return;
        }
        int index = (selector >> 3) & 0x1FFF;
        boolean ldt = (selector & 0x04) != 0;
        int tableBase = ldt ? ldtBase : gdtBase;
        int tableLimit = ldt ? ldtLimit : gdtLimit;
        int descAddr = tableBase + index * 8;
        int access = (int) ((desc >>> 40) & 0xFF);
        int base = getDescriptorBase(desc);
        int limit = getDescriptorLimit(desc);
        if ((desc & (1L << 55)) != 0) {
            limit = (limit << 12) | 0xFFF;
        }
        System.err.printf(
                "[I486] seg-load fault %s seg=%s sel=%04X idx=%04X "
                        + "table=%s base=%08X limit=%04X descAddr=%08X desc=%016X "
                        + "access=%02X type=%02X dpl=%d present=%s descBase=%08X "
                        + "descLimit=%08X cpl=%d cs:eip=%04X:%08X cr0=%08X cr3=%08X%n",
                reason,
                segmentName(idx),
                selector & 0xFFFF,
                index,
                ldt ? "LDT" : "GDT",
                tableBase,
                tableLimit,
                descAddr,
                desc,
                access,
                descriptorTypeFull(desc),
                descriptorDpl(desc),
                Boolean.toString((access & 0x80) != 0),
                base,
                limit,
                cpl,
                cs & 0xFFFF,
                eip,
                cr0,
                cr3);
    }

    private static String segmentName(int idx) {
        switch (idx) {
            case SEG_ES:
                return "ES";
            case SEG_CS:
                return "CS";
            case SEG_SS:
                return "SS";
            case SEG_DS:
                return "DS";
            case SEG_FS:
                return "FS";
            case SEG_GS:
                return "GS";
            default:
                return "?";
        }
    }

    /* ====================================================================
     *  Descriptor-Tabellen-Lesehilfen
     * ==================================================================== */
    protected long loadDescriptor(int selector) {
        int index = (selector >> 3) & 0x1FFF;
        boolean ldt = (selector & 0x04) != 0;
        int tableBase, tableLimit;
        if (ldt) {
            tableBase = ldtBase;
            tableLimit = ldtLimit;
        } else {
            tableBase = gdtBase;
            tableLimit = gdtLimit;
        }
        int offset = index * 8;
        if (offset + 7 > tableLimit) {
            throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
        }
        int addr = tableBase + offset;
        long lo = readSystemDword(addr) & 0xFFFFFFFFL;
        long hi = readSystemDword(addr + 4) & 0xFFFFFFFFL;
        return lo | (hi << 32);
    }

    protected long markDescriptorAccessed(int selector, long desc) {
        int access = (int) ((desc >>> 40) & 0xFF);
        if ((access & 0x10) == 0 || (access & 0x01) != 0) {
            return desc;
        }
        int index = (selector >> 3) & 0x1FFF;
        boolean ldt = (selector & 0x04) != 0;
        int tableBase = ldt ? ldtBase : gdtBase;
        int descAddr = tableBase + index * 8;
        writeSystemByte(descAddr + 5, access | 0x01);
        return desc | (1L << 40);
    }

    protected int getDescriptorBase(long desc) {
        int base = (int) ((desc >> 16) & 0xFFFF);
        base |= (int) (((desc >> 32) & 0xFF) << 16);
        base |= (int) (((desc >> 56) & 0xFF) << 24);
        return base;
    }

    protected int getDescriptorLimit(long desc) {
        int limit = (int) (desc & 0xFFFF);
        limit |= (int) (((desc >> 48) & 0xF) << 16);
        return limit;
    }

    protected int getDescriptorDPL(long desc) {
        return (int) ((desc >> 45) & 3);
    }

    /* ====================================================================
     *  ModR/M-Decodierung
     * ==================================================================== */
    protected void decodeModRM() {
        modrmByte = fetchByte();
        modrmMod = (modrmByte >> 6) & 3;
        modrmReg = (modrmByte >> 3) & 7;
        modrmRM = modrmByte & 7;
        if (modrmMod == 3) return;
        if (addressSize32) {
            decodeModRM32();
        } else {
            decodeModRM16();
        }
    }

    protected void decodeModRM16() {
        modrmSeg = getEffectiveSegment();
        switch (modrmRM) {
            case 0:
                modrmAddr = ((ebx & 0xFFFF) + (esi & 0xFFFF)) & 0xFFFF;
                break;
            case 1:
                modrmAddr = ((ebx & 0xFFFF) + (edi & 0xFFFF)) & 0xFFFF;
                break;
            case 2:
                modrmAddr = ((ebp & 0xFFFF) + (esi & 0xFFFF)) & 0xFFFF;
                if (segOverride < 0) modrmSeg = SEG_SS;
                break;
            case 3:
                modrmAddr = ((ebp & 0xFFFF) + (edi & 0xFFFF)) & 0xFFFF;
                if (segOverride < 0) modrmSeg = SEG_SS;
                break;
            case 4:
                modrmAddr = esi & 0xFFFF;
                break;
            case 5:
                modrmAddr = edi & 0xFFFF;
                break;
            case 6:
                if (modrmMod == 0) {
                    modrmAddr = fetchWord();
                } else {
                    modrmAddr = ebp & 0xFFFF;
                    if (segOverride < 0) modrmSeg = SEG_SS;
                }
                break;
            case 7:
                modrmAddr = ebx & 0xFFFF;
                break;
        }
        if (modrmMod == 1) {
            modrmAddr = (modrmAddr + (byte) fetchByte()) & 0xFFFF;
        } else if (modrmMod == 2) {
            modrmAddr = (modrmAddr + fetchWord()) & 0xFFFF;
        }
    }

    protected void decodeModRM32() {
        modrmSeg = getEffectiveSegment();
        if (modrmRM == 4) {
            decodeSIB();
            return;
        }
        if (modrmRM == 5 && modrmMod == 0) {
            modrmAddr = fetchDword();
            return;
        }
        modrmAddr = getReg32(modrmRM);
        if (modrmRM == 5) {
            if (segOverride < 0) modrmSeg = SEG_SS;
        }
        if (modrmMod == 1) {
            modrmAddr += (byte) fetchByte();
        } else if (modrmMod == 2) {
            modrmAddr += fetchDword();
        }
    }

    protected void decodeSIB() {
        int sib = fetchByte();
        int scale = (sib >> 6) & 3;
        int index = (sib >> 3) & 7;
        int base = sib & 7;

        if (base == 5 && modrmMod == 0) {
            modrmAddr = fetchDword();
        } else {
            modrmAddr = getReg32(base);
            if (base == 5 || base == 4) {
                if (segOverride < 0) modrmSeg = SEG_SS;
            }
        }

        if (index != 4) {
            modrmAddr += getReg32(index) << scale;
        }

        if (modrmMod == 1) {
            modrmAddr += (byte) fetchByte();
        } else if (modrmMod == 2) {
            modrmAddr += fetchDword();
        }
    }

    /* ====================================================================
     *  RM-Read/Write
     * ==================================================================== */
    protected int readRM8() {
        if (modrmMod == 3) return getReg8(modrmRM);
        return readMem8(modrmSeg, modrmAddr);
    }

    protected int readRM16() {
        if (modrmMod == 3) return getReg16(modrmRM);
        return readMem16(modrmSeg, modrmAddr);
    }

    protected int readRM32() {
        if (modrmMod == 3) return getReg32(modrmRM);
        return readMem32(modrmSeg, modrmAddr);
    }

    protected int readRMOp() {
        return operandSize32 ? readRM32() : readRM16();
    }

    protected void writeRM8(int val) {
        if (modrmMod == 3) setReg8(modrmRM, val);
        else writeMem8(modrmSeg, modrmAddr, val);
    }

    protected void writeRM16(int val) {
        if (modrmMod == 3) setReg16(modrmRM, val);
        else writeMem16(modrmSeg, modrmAddr, val);
    }

    protected void writeRM32(int val) {
        if (modrmMod == 3) setReg32(modrmRM, val);
        else writeMem32(modrmSeg, modrmAddr, val);
    }

    protected void writeRMOp(int val) {
        if (operandSize32) writeRM32(val);
        else writeRM16(val);
    }

    /* ====================================================================
     *  ALU-Operationen (8/16/32 Bit)
     *  aluOp: 0=ADD, 1=OR, 2=ADC, 3=SBB, 4=AND, 5=SUB, 6=XOR, 7=CMP
     * ==================================================================== */
    protected int alu8(int op, int a, int b) {
        int result;
        switch (op) {
            case 0: // ADD
                result = a + b;
                setFlagsAdd8(a, b, result);
                return result & 0xFF;
            case 1: // OR
                result = (a | b) & 0xFF;
                setFlagsLogic8(result);
                return result;
            case 2:
                { // ADC
                    int c = cf() ? 1 : 0;
                    result = a + b + c;
                    int r = result & 0xFF;
                    setCF((result & 0x100) != 0);
                    setOF(((~(a ^ b)) & (a ^ result) & 0x80) != 0);
                    setAF(((a ^ b ^ result) & 0x10) != 0);
                    setSF((r & 0x80) != 0);
                    setZF(r == 0);
                    setPF(PARITY[r]);
                    return r;
                }
            case 3:
                { // SBB
                    int c = cf() ? 1 : 0;
                    result = a - b - c;
                    int r = result & 0xFF;
                    long al2 = a & 0xFFL;
                    long bl2 = (b & 0xFFL) + c;
                    setCF(al2 < bl2);
                    setOF(((a ^ b) & (a ^ result) & 0x80) != 0);
                    setAF(((a ^ b ^ result) & 0x10) != 0);
                    setSF((r & 0x80) != 0);
                    setZF(r == 0);
                    setPF(PARITY[r]);
                    return r;
                }
            case 4: // AND
                result = (a & b) & 0xFF;
                setFlagsLogic8(result);
                return result;
            case 5: // SUB
                result = a - b;
                setFlagsSub8(a, b, result);
                return result & 0xFF;
            case 6: // XOR
                result = (a ^ b) & 0xFF;
                setFlagsLogic8(result);
                return result;
            case 7: // CMP
                result = a - b;
                setFlagsSub8(a, b, result);
                return a;
        }
        return a;
    }

    protected int alu16(int op, int a, int b) {
        int result;
        switch (op) {
            case 0:
                result = a + b;
                setFlagsAdd16(a, b, result);
                return result & 0xFFFF;
            case 1:
                result = (a | b) & 0xFFFF;
                setFlagsLogic16(result);
                return result;
            case 2:
                {
                    int c = cf() ? 1 : 0;
                    result = a + b + c;
                    int r = result & 0xFFFF;
                    setCF((result & 0x10000) != 0);
                    setOF(((~(a ^ b)) & (a ^ result) & 0x8000) != 0);
                    setAF(((a ^ b ^ result) & 0x10) != 0);
                    setSF((r & 0x8000) != 0);
                    setZF(r == 0);
                    setPF(PARITY[r & 0xFF]);
                    return r;
                }
            case 3:
                {
                    int c = cf() ? 1 : 0;
                    result = a - b - c;
                    int r = result & 0xFFFF;
                    long al2 = a & 0xFFFFL;
                    long bl2 = (b & 0xFFFFL) + c;
                    setCF(al2 < bl2);
                    setOF(((a ^ b) & (a ^ result) & 0x8000) != 0);
                    setAF(((a ^ b ^ result) & 0x10) != 0);
                    setSF((r & 0x8000) != 0);
                    setZF(r == 0);
                    setPF(PARITY[r & 0xFF]);
                    return r;
                }
            case 4:
                result = (a & b) & 0xFFFF;
                setFlagsLogic16(result);
                return result;
            case 5:
                result = a - b;
                setFlagsSub16(a, b, result);
                return result & 0xFFFF;
            case 6:
                result = (a ^ b) & 0xFFFF;
                setFlagsLogic16(result);
                return result;
            case 7:
                result = a - b;
                setFlagsSub16(a, b, result);
                return a;
        }
        return a;
    }

    protected int alu32(int op, int a, int b) {
        int result;
        switch (op) {
            case 0:
                result = a + b;
                setFlagsAdd32(a, b, result);
                return result;
            case 1:
                result = a | b;
                setFlagsLogic32(result);
                return result;
            case 2:
                {
                    int c = cf() ? 1 : 0;
                    result = a + b + c;
                    long al2 = a & 0xFFFFFFFFL;
                    long bl2 = b & 0xFFFFFFFFL;
                    long rl = al2 + bl2 + c;
                    setCF(rl > 0xFFFFFFFFL);
                    setOF(((~(a ^ b)) & (a ^ result) & 0x80000000) != 0);
                    setAF(((a ^ b ^ result) & 0x10) != 0);
                    setSF((result & 0x80000000) != 0);
                    setZF(result == 0);
                    setPF(PARITY[result & 0xFF]);
                    return result;
                }
            case 3:
                {
                    int c = cf() ? 1 : 0;
                    result = a - b - c;
                    long al2 = a & 0xFFFFFFFFL;
                    long bl2 = (b & 0xFFFFFFFFL) + c;
                    setCF(al2 < bl2);
                    setOF(((a ^ b) & (a ^ result) & 0x80000000) != 0);
                    setAF(((a ^ b ^ result) & 0x10) != 0);
                    setSF((result & 0x80000000) != 0);
                    setZF(result == 0);
                    setPF(PARITY[result & 0xFF]);
                    return result;
                }
            case 4:
                result = a & b;
                setFlagsLogic32(result);
                return result;
            case 5:
                result = a - b;
                setFlagsSub32(a, b, result);
                return result;
            case 6:
                result = a ^ b;
                setFlagsLogic32(result);
                return result;
            case 7:
                result = a - b;
                setFlagsSub32(a, b, result);
                return a;
        }
        return a;
    }

    /* ====================================================================
     *  Interrupt-Handling
     * ==================================================================== */
    protected void raiseInterrupt(int vector, boolean isExternal) {
        if (inProtectedMode) {
            raiseInterruptProtected(vector, isExternal, false, 0);
        } else {
            raiseInterruptRealMode(vector);
        }
    }

    protected void raiseSoftwareInterrupt(int vector) {
        if (vector == 0x13 && Boolean.getBoolean("jemu.i486.traceVm86Int13")) {
            System.out.printf(
                    "[I486/INT13] enter %04X:%08X flags=%08X ss:esp=%04X:%08X vm=%s cpl=%d%n",
                    cs & 0xffff,
                    eip,
                    eflags,
                    ss & 0xffff,
                    esp,
                    Boolean.toString((eflags & FLAG_VM) != 0),
                    cpl);
        }
        if (inProtectedMode) {
            if ((eflags & FLAG_VM) != 0) {
                if (getIOPL() < 3) {
                    cycle();
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
            }
            // PE remains set in VM86 mode. Software interrupts therefore use
            // the protected-mode IDT; VM86 only adds the IOPL permission test.
            raiseInterruptProtected(vector, false, false, 0, true);
        } else {
            if (!handleSoftwareInterrupt(vector)) {
                raiseInterruptRealMode(vector);
            }
        }
    }

    protected void raiseBreakpointInterrupt() {
        if (inProtectedMode) {
            if ((eflags & FLAG_VM) != 0) {
                if (getIOPL() < 3) {
                    cycle();
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
            }
            // INT3 is a software interrupt and also uses the protected IDT in
            // VM86 mode, including the gate DPL check.
            raiseInterruptProtected(EXC_BREAKPOINT, false, false, 0, true);
        } else {
            raiseInterruptRealMode(EXC_BREAKPOINT);
        }
    }

    protected boolean handleSoftwareInterrupt(int vector) {
        return false;
    }

    protected void raiseInterruptRealMode(int vector) {
        debugRecording = false;
        if (vector == EXC_DEBUG) dr7 &= ~0x2000;
        push16(eflags & 0xFFFF);
        push16(cs);
        push16(eip & 0xFFFF);
        eflags &= ~(FLAG_IF | FLAG_TF | FLAG_AC | FLAG_RF);
        int addr = vector * 4;
        int newIP;
        int newCS;
        if (inProtectedMode && (eflags & FLAG_VM) != 0 && pagingEnabled) {
            // VM86 real-style INT (IOPL=3) benutzt die IVT bei linear 0:vector*4,
            // aber Paging bleibt aktiv. Nicht physisch an Adresse 0 lesen, denn
            // Windows 9x/VMM kann die Low-Memory/IVT-Seite virtuell mappen.
            newIP = readLinearWordForRealModeVector(addr);
            newCS = readLinearWordForRealModeVector(addr + 2);
        } else {
            newIP = readPhysicalWord(idtBase + addr);
            newCS = readPhysicalWord(idtBase + addr + 2);
        }
        cs = newCS & 0xFFFF;
        csBase = cs << 4;
        csLimit = 0xFFFF;
        csDesc = 0;
        eip = newIP & 0xFFFF;
        if ((eflags & FLAG_VM) == 0) {
            cpl = 0;
        }
        defaultOperandSize32 = false;
        defaultAddressSize32 = false;
    }

    private int readLinearWordForRealModeVector(int linear) {
        int loPhys = translateAddress(linear);
        int lo = readPhysicalByte(loPhys) & 0xFF;
        int hiPhys = translateAddress(linear + 1);
        int hi = readPhysicalByte(hiPhys) & 0xFF;
        return lo | (hi << 8);
    }

    protected int[] getTSSStack(int privilegeLevel) {
        privilegeLevel &= 3;
        if (privilegeLevel > 2) {
            throw new CpuException(EXC_INVALID_TSS, trSelector & 0xFFFC);
        }

        int[] result = new int[2];
        if (trType == 9 || trType == 11) {
            // 32-bit TSS – modCPU-kompatible Offsets/Limit-Pruefung.
            int add = privilegeLevel << 3;
            if (trLimit != 0 && trLimit < (10 + add)) {
                throw new CpuException(EXC_INVALID_TSS, trSelector & 0xFFFC);
            }
            result[1] = readSystemDword(trBase + 4 + add); // ESP
            result[0] = readSystemWord(trBase + 8 + add); // SS
        } else {
            // 16-bit TSS
            int offset = 2 + privilegeLevel * 4;
            result[1] = readSystemWord(trBase + offset); // SP
            result[0] = readSystemWord(trBase + offset + 2); // SS
        }
        return result;
    }

    protected void raiseInterruptProtected(
            int vector, boolean isExternal, boolean hasErrorCode, int errorCode) {
        debugRecording = false;
        if (vector == EXC_DEBUG) dr7 &= ~0x2000;
        raiseInterruptProtected(vector, isExternal, hasErrorCode, errorCode, false);
    }

    protected void raiseInterruptProtected(
            int vector,
            boolean isExternal,
            boolean hasErrorCode,
            int errorCode,
            boolean isSoftware) {
        int offset = vector * 8;
        if (offset + 7 > idtLimit) {
            throw new CpuException(EXC_GENERAL_PROTECTION, (vector << 3) | 2);
        }
        long desc = readSystemDword(idtBase + offset) & 0xFFFFFFFFL;
        long descHi = readSystemDword(idtBase + offset + 4) & 0xFFFFFFFFL;
        long gate = desc | (descHi << 32);

        int type = (int) ((gate >> 40) & 0x1F);
        boolean present = ((gate >> 47) & 1) != 0;
        int selector = (int) ((gate >> 16) & 0xFFFF);
        int gateOffset = (int) ((gate & 0xFFFF) | ((gate >> 32) & 0xFFFF0000L));
        int gateDPL = (int) ((gate >> 45) & 3);

        boolean is32bit;
        switch (type) {
            case 0x05: // Task-Gate
                if (!present) {
                    throw new CpuException(EXC_SEGMENT_NOT_PRESENT, (vector << 3) | 2);
                }
                taskSwitch(selector, TASK_SWITCH_GATE);
                return;
            case 0x06: // 16-bit Interrupt-Gate
                is32bit = false;
                break;
            case 0x07: // 16-bit Trap-Gate
                is32bit = false;
                break;
            case 0x0E: // 32-bit Interrupt-Gate
                is32bit = true;
                break;
            case 0x0F: // 32-bit Trap-Gate
                is32bit = true;
                break;
            default:
                throw new CpuException(EXC_GENERAL_PROTECTION, (vector << 3) | 2);
        }

        if (!present) {
            throw new CpuException(EXC_SEGMENT_NOT_PRESENT, (vector << 3) | 2);
        }
        if ((selector & 0xFFFC) == 0) {
            throw new CpuException(EXC_GENERAL_PROTECTION, (vector << 3) | 2);
        }

        // Software-Int: Gate-DPL >= CPL prüfen
        if (isSoftware) {
            if (gateDPL < cpl) {
                throw new CpuException(EXC_GENERAL_PROTECTION, (vector << 3) | 2);
            }
        }

        long newCSDesc = loadDescriptor(selector);
        int newCSAccess = (int) ((newCSDesc >> 40) & 0xFF);
        boolean newCSPresent = (newCSAccess & 0x80) != 0;
        boolean newCSSystem = (newCSAccess & 0x10) != 0;
        boolean newCSCode = (newCSAccess & 0x08) != 0;
        boolean newCSConforming = newCSCode && (newCSAccess & 0x04) != 0;
        int newCSDPL = (newCSAccess >> 5) & 3;

        if (!newCSPresent) {
            throw new CpuException(EXC_SEGMENT_NOT_PRESENT, selector & 0xFFFC);
        }
        if (!newCSSystem || !newCSCode) {
            throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
        }
        newCSDesc = markDescriptorAccessed(selector, newCSDesc);

        int newCSBase = getDescriptorBase(newCSDesc);
        int newCSLimit = getDescriptorLimit(newCSDesc);
        if ((newCSDesc & (1L << 55)) != 0) {
            newCSLimit = (newCSLimit << 12) | 0xFFF;
        }

        int oldCS = cs;
        int oldEIP = eip;
        int oldSS = ss;
        int oldESP = esp;
        int oldEflags = eflags;
        boolean fromVirtual8086 = (oldEflags & FLAG_VM) != 0;
        boolean newCS_DB = (newCSDesc & (1L << 54)) != 0;

        if (newCSDPL > cpl) {
            throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
        }
        if (fromVirtual8086) {
            if (newCSConforming) {
                if (newCSDPL < cpl) {
                    throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
                }
            } else if (newCSDPL != 0) {
                throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
            }
        }

        boolean changingPrivilege = !newCSConforming && newCSDPL < cpl;
        if (!newCSConforming && !changingPrivilege && newCSDPL != cpl) {
            throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
        }

        if (changingPrivilege) {
            int[] newStack = getTSSStack(newCSDPL);
            int newSS = newStack[0];
            int newESP = newStack[1];

            if ((newSS & 0xFFFC) == 0) {
                throw new CpuException(EXC_INVALID_TSS, 0);
            }
            long newSSDesc = loadDescriptor(newSS);
            int newSSAccess = (int) ((newSSDesc >>> 40) & 0xFF);
            boolean newSSWritableData =
                    (newSSAccess & 0x10) != 0
                            && (newSSAccess & 0x08) == 0
                            && (newSSAccess & 0x02) != 0;
            if (!newSSWritableData
                    || (newSS & 3) != newCSDPL
                    || ((newSSAccess >>> 5) & 3) != newCSDPL) {
                throw new CpuException(EXC_INVALID_TSS, newSS & 0xFFFC);
            }
            if ((newSSAccess & 0x80) == 0) {
                throw new CpuException(EXC_STACK_FAULT, newSS & 0xFFFC);
            }
            newSSDesc = markDescriptorAccessed(newSS, newSSDesc);
            int newSSBase = getDescriptorBase(newSSDesc);
            int newSSLimit = getDescriptorLimit(newSSDesc);
            if ((newSSDesc & (1L << 55)) != 0) {
                newSSLimit = (newSSLimit << 12) | 0xFFF;
            }
            boolean newSSBig = (newSSDesc & (1L << 54)) != 0;

            ss = newSS;
            ssBase = newSSBase;
            ssLimit = newSSLimit;
            ssDesc = newSSDesc;
            esp = newESP;
            stackSize32 = newSSBig;

            cs = (selector & 0xFFFC) | newCSDPL;
            csBase = newCSBase;
            csLimit = newCSLimit;
            csDesc = newCSDesc;
            cpl = newCSDPL;
            defaultOperandSize32 = newCS_DB;
            defaultAddressSize32 = newCS_DB;

            if (is32bit) {
                if (fromVirtual8086) {
                    push32(gs);
                    push32(fs);
                    push32(ds);
                    push32(es);
                    es = ds = fs = gs = 0;
                    esBase = dsBase = fsBase = gsBase = 0;
                    esLimit = dsLimit = fsLimit = gsLimit = 0;
                    esDesc = dsDesc = fsDesc = gsDesc = 0;
                }
                push32(oldSS);
                push32(oldESP);
                push32(oldEflags);
                push32(oldCS);
                push32(oldEIP);
                if (hasErrorCode) push32(errorCode);
            } else {
                // modCPU: bei 16-Bit Gates werden aus V86 keine ES/DS/FS/GS
                // auf den neuen Stack kopiert.
                push16(oldSS);
                push16(oldESP & 0xFFFF);
                push16(oldEflags & 0xFFFF);
                push16(oldCS);
                push16(oldEIP & 0xFFFF);
                if (hasErrorCode) push16(errorCode);
                if (fromVirtual8086) {
                    eflags &= ~FLAG_IOPL; // Referenz setzt IOPL hier effektiv auf 0.
                }
            }

        } else {
            cs = (selector & 0xFFFC) | cpl;
            csBase = newCSBase;
            csLimit = newCSLimit;
            csDesc = newCSDesc;
            defaultOperandSize32 = newCS_DB;
            defaultAddressSize32 = newCS_DB;

            if (is32bit) {
                push32(oldEflags);
                push32(oldCS);
                push32(oldEIP);
                if (hasErrorCode) push32(errorCode);
            } else {
                push16(oldEflags & 0xFFFF);
                push16(oldCS);
                push16(oldEIP & 0xFFFF);
                if (hasErrorCode) push16(errorCode);
            }
        }

        eip = gateOffset;
        eflags &= ~(FLAG_TF | FLAG_NT | FLAG_RF | FLAG_VM);
        // Interrupt-Gates löschen IF, Trap-Gates nicht
        if (type == 0x0E || type == 0x06) {
            eflags &= ~FLAG_IF;
        }
        if (fromVirtual8086) {
            rememberVmEvent(1, vector, oldCS, oldEIP, oldSS, oldESP, oldEflags, cs, eip, ss, esp);
        }
    }

    protected void raiseException(int vector, int errorCode) {
        throw new CpuException(vector, errorCode);
    }

    /**
     * FIX: Spurious-IRQ-Schutz.
     *
     * <p>Wenn der PIC readByte(0) aufruft und kein IRQ mehr pending ist (weil er zwischen
     * irqLine-Setzen und Vektor-Lesen verschwunden ist), gibt der PIC -1 zurück. In diesem Fall
     * wird KEIN Interrupt-Frame gepusht, was Freezes durch falsche Sprünge in nicht-existente
     * IRQ-Handler verhindert.
     */
    protected void handleHardwareInterrupt() {
        if (interruptDevice != null) {
            int vector = interruptDevice.readByte(0);
            if (vector < 0) {
                // Spurious: IRQ ist verschwunden bevor wir den Vektor
                // lesen konnten. Kein Interrupt ausführen.
                return;
            }
            try {
                boolean trace = Boolean.getBoolean("jemu.i486.traceHardwareInterrupts");
                if (trace && vector == 0x5E) {
                    System.out.printf(
                            "[I486/IRQ] enter vector=%02X from=%04X:%08X flags=%08X cpl=%d vm=%s around=%s%n",
                            vector,
                            cs & 0xFFFF,
                            eip,
                            eflags,
                            cpl,
                            Boolean.toString((eflags & FLAG_VM) != 0),
                            formatCodeBytes(csBase, eip - 8, 20));
                    System.out.printf(
                            "[I486/IRQ] regs eax=%08X ebx=%08X ecx=%08X edx=%08X esi=%08X edi=%08X ebp=%08X esp=%08X ds=%04X es=%04X fs=%04X gs=%04X ss=%04X%n",
                            eax,
                            ebx,
                            ecx,
                            edx,
                            esi,
                            edi,
                            ebp,
                            esp,
                            ds & 0xFFFF,
                            es & 0xFFFF,
                            fs & 0xFFFF,
                            gs & 0xFFFF,
                            ss & 0xFFFF);
                }
                raiseInterrupt(vector, true);
                if (trace && vector == 0x5E) {
                    System.out.printf(
                            "[I486/IRQ] target vector=%02X at=%04X:%08X flags=%08X cpl=%d vm=%s ss:esp=%04X:%08X%n",
                            vector,
                            cs & 0xFFFF,
                            eip,
                            eflags,
                            cpl,
                            Boolean.toString((eflags & FLAG_VM) != 0),
                            ss & 0xFFFF,
                            esp);
                }
            } catch (CpuException ex) {
                traceHardwareInterruptFault(vector, ex);
                throw ex;
            }
        }
    }

    private void traceHardwareInterruptFault(int vector, CpuException ex) {
        if (!Boolean.getBoolean("jemu.i486.traceInterruptFault")) {
            return;
        }
        long gate = 0;
        int type = -1;
        int selector = -1;
        int gateOffset = 0;
        boolean present = false;
        try {
            int offset = vector * 8;
            long desc = readSystemDword(idtBase + offset) & 0xFFFFFFFFL;
            long descHi = readSystemDword(idtBase + offset + 4) & 0xFFFFFFFFL;
            gate = desc | (descHi << 32);
            type = (int) ((gate >>> 40) & 0x1F);
            selector = (int) ((gate >>> 16) & 0xFFFF);
            gateOffset = (int) ((gate & 0xFFFF) | ((gate >>> 32) & 0xFFFF0000L));
            present = ((gate >>> 47) & 1) != 0;
        } catch (RuntimeException ignored) {
            // Preserve the original CPU exception.
        }
        System.err.printf(
                "[I486] hw-int fault vector=%02X cpu-exc=%02X err=%04X "
                        + "pm=%s paging=%s cpl=%d idt=%08X:%04X gate=%016X "
                        + "type=%02X present=%s sel=%04X off=%08X cs:eip=%04X:%08X "
                        + "flags=%08X cr0=%08X cr3=%08X%n",
                vector & 0xFF,
                ex.vector & 0xFF,
                ex.errorCode & 0xFFFF,
                Boolean.toString(inProtectedMode),
                Boolean.toString(pagingEnabled),
                cpl,
                idtBase,
                idtLimit,
                gate,
                type,
                Boolean.toString(present),
                selector,
                gateOffset,
                cs & 0xFFFF,
                eip,
                eflags,
                cr0,
                cr3);
    }

    private boolean isContributory(int vector) {
        return vector == EXC_DIVIDE_ERROR
                || vector == EXC_INVALID_TSS
                || vector == EXC_SEGMENT_NOT_PRESENT
                || vector == EXC_STACK_FAULT
                || vector == EXC_GENERAL_PROTECTION;
    }

    private boolean isPageFault(int vector) {
        return vector == EXC_PAGE_FAULT;
    }

    private String formatCodeBytes(int csBaseForLog, int eipForLog, int count) {
        StringBuilder sb = new StringBuilder();
        try {
            for (int i = 0; i < count; i++) {
                int linear = csBaseForLog + eipForLog + i;
                int phys = translateAddress(linear);
                if (i > 0) sb.append(' ');
                sb.append(String.format("%02X", readPhysicalByte(phys)));
            }
        } catch (Throwable t) {
            sb.append("??");
        }
        return sb.toString();
    }

    private CpuSnapshot snapshotCpu() {
        CpuSnapshot s = stepSnapshot;
        s.eax = eax;
        s.ebx = ebx;
        s.ecx = ecx;
        s.edx = edx;
        s.esi = esi;
        s.edi = edi;
        s.ebp = ebp;
        s.esp = esp;
        s.eip = eip;
        s.eflags = eflags;
        s.cs = cs;
        s.ds = ds;
        s.es = es;
        s.fs = fs;
        s.gs = gs;
        s.ss = ss;
        s.csDesc = csDesc;
        s.dsDesc = dsDesc;
        s.esDesc = esDesc;
        s.fsDesc = fsDesc;
        s.gsDesc = gsDesc;
        s.ssDesc = ssDesc;
        s.csBase = csBase;
        s.dsBase = dsBase;
        s.esBase = esBase;
        s.fsBase = fsBase;
        s.gsBase = gsBase;
        s.ssBase = ssBase;
        s.csLimit = csLimit;
        s.dsLimit = dsLimit;
        s.esLimit = esLimit;
        s.fsLimit = fsLimit;
        s.gsLimit = gsLimit;
        s.ssLimit = ssLimit;
        s.cpl = cpl;
        s.inProtectedMode = inProtectedMode;
        s.pagingEnabled = pagingEnabled;
        s.defaultOperandSize32 = defaultOperandSize32;
        s.defaultAddressSize32 = defaultAddressSize32;
        s.stackSize32 = stackSize32;
        s.halted = halted;
        return s;
    }

    private void restoreCpu(CpuSnapshot s) {
        eax = s.eax;
        ebx = s.ebx;
        ecx = s.ecx;
        edx = s.edx;
        esi = s.esi;
        edi = s.edi;
        ebp = s.ebp;
        esp = s.esp;
        eip = s.eip;
        eflags = s.eflags;
        cs = s.cs;
        ds = s.ds;
        es = s.es;
        fs = s.fs;
        gs = s.gs;
        ss = s.ss;
        csDesc = s.csDesc;
        dsDesc = s.dsDesc;
        esDesc = s.esDesc;
        fsDesc = s.fsDesc;
        gsDesc = s.gsDesc;
        ssDesc = s.ssDesc;
        csBase = s.csBase;
        dsBase = s.dsBase;
        esBase = s.esBase;
        fsBase = s.fsBase;
        gsBase = s.gsBase;
        ssBase = s.ssBase;
        csLimit = s.csLimit;
        dsLimit = s.dsLimit;
        esLimit = s.esLimit;
        fsLimit = s.fsLimit;
        gsLimit = s.gsLimit;
        ssLimit = s.ssLimit;
        cpl = s.cpl;
        inProtectedMode = s.inProtectedMode;
        pagingEnabled = s.pagingEnabled;
        defaultOperandSize32 = s.defaultOperandSize32;
        defaultAddressSize32 = s.defaultAddressSize32;
        stackSize32 = s.stackSize32;
        halted = s.halted;
        segOverride = -1;
        repPrefix = false;
        repnePrefix = false;
        lockPrefix = false;
    }

    private void resetExceptionProfile() {
        for (int i = 0; i < exceptionProfileCounts.length; i++) {
            exceptionProfileCounts[i] = 0;
        }
        exceptionProfileTotal = 0;
        exceptionProfileLastVector = -1;
        exceptionProfileLastError = 0;
        exceptionProfileLastCS = 0;
        exceptionProfileLastEIP = 0;
        exceptionRingPos = 0;
        exceptionRingCount = 0;
    }

    private void profileCpuException(CpuException e, int faultCS, int faultCSBase, int faultEIP) {
        int vector = e.vector & 0xFF;
        exceptionProfileTotal++;
        if (vector < exceptionProfileCounts.length) {
            exceptionProfileCounts[vector]++;
        }
        exceptionProfileLastVector = vector;
        exceptionProfileLastError = e.errorCode & 0xFFFF;
        exceptionProfileLastCS = faultCS & 0xFFFF;
        exceptionProfileLastEIP = faultEIP;

        int pos = exceptionRingPos;
        exceptionRingVector[pos] = vector;
        exceptionRingError[pos] = e.errorCode & 0xFFFF;
        exceptionRingCS[pos] = faultCS & 0xFFFF;
        exceptionRingEIP[pos] = faultEIP;
        exceptionRingCR0[pos] = cr0;
        exceptionRingCR2[pos] = cr2;
        exceptionRingCR3[pos] = cr3;
        exceptionRingEFLAGS[pos] = eflags;
        exceptionRingBytes[pos] = formatCodeBytes(faultCSBase, faultEIP, 8);
        exceptionRingPos = (pos + 1) % EXCEPTION_PROFILE_RING;
        if (exceptionRingCount < EXCEPTION_PROFILE_RING) {
            exceptionRingCount++;
        }

        if ((TRACE_FIRST_UD || TRACE_FIRST_UD_PAGING)
                && e.vector == EXC_INVALID_OPCODE
                && !firstInvalidOpcodeTraced) {
            firstInvalidOpcodeTraced = true;
            tracingFirstUdHandler = true;
            if (TRACE_FIRST_UD) {
                traceFirstInvalidOpcode(faultCS, faultCSBase, faultEIP);
            } else {
                int linear = faultCSBase + faultEIP;
                System.err.printf(
                        "[I486/FIRST-UD-PAGING] fault=%04X:%08X linear=%08X bytes=%s%n",
                        faultCS & 0xFFFF,
                        faultEIP,
                        linear,
                        formatCodeBytes(faultCSBase, faultEIP, 16));
                tracePagingForLinear(linear);
            }
        }
    }

    private void rememberInstruction(int traceCS, int traceCSBase, int traceEIP) {
        if (!TRACE_FIRST_UD || firstInvalidOpcodeTraced) {
            return;
        }
        int pos = instructionTracePos;
        instructionTraceCS[pos] = traceCS & 0xFFFF;
        instructionTraceCSBase[pos] = traceCSBase;
        instructionTraceEIP[pos] = traceEIP;
        instructionTraceSS[pos] = ss & 0xFFFF;
        instructionTraceESP[pos] = esp;
        instructionTraceEFLAGS[pos] = eflags;
        instructionTraceEAX[pos] = eax;
        instructionTraceEBX[pos] = ebx;
        instructionTraceECX[pos] = ecx;
        instructionTraceEDX[pos] = edx;
        instructionTraceEBP[pos] = ebp;
        instructionTraceESI[pos] = esi;
        instructionTraceEDI[pos] = edi;
        instructionTraceDS[pos] = ds & 0xFFFF;
        instructionTraceES[pos] = es & 0xFFFF;
        instructionTracePos = (pos + 1) % INSTRUCTION_TRACE_RING;
        if (instructionTraceCount < INSTRUCTION_TRACE_RING) {
            instructionTraceCount++;
        }
    }

    private void traceFirstInvalidOpcode(int faultCS, int faultCSBase, int faultEIP) {
        int faultLinear = faultCSBase + faultEIP;
        System.err.printf(
                "[I486/FIRST-UD] fault=%04X:%08X linear=%08X bytes=%s "
                        + "ss:esp=%04X:%08X flags=%08X cr0=%08X cr2=%08X cr3=%08X "
                        + "pm=%s pg=%s vm=%s cpl=%d%n",
                faultCS & 0xFFFF,
                faultEIP,
                faultCSBase + faultEIP,
                formatCodeBytes(faultCSBase, faultEIP, 16),
                ss & 0xFFFF,
                esp,
                eflags,
                cr0,
                cr2,
                cr3,
                Boolean.toString(inProtectedMode),
                Boolean.toString(pagingEnabled),
                Boolean.toString((eflags & FLAG_VM) != 0),
                cpl);

        tracePagingForLinear(faultLinear);

        try {
            int vectorAddress = idtBase + EXC_INVALID_OPCODE * 4;
            int vectorIP = readPhysicalWord(vectorAddress);
            int vectorCS = readPhysicalWord(vectorAddress + 2);
            System.err.printf(
                    "[I486/FIRST-UD] idtr=%08X:%04X ivt6=%04X:%04X%n",
                    idtBase, idtLimit, vectorCS & 0xFFFF, vectorIP & 0xFFFF);
        } catch (Throwable t) {
            System.err.println("[I486/FIRST-UD] IVT6 unavailable: " + t);
        }

        StringBuilder stack = new StringBuilder(192);
        stack.append("[I486/FIRST-UD] stack16");
        for (int i = 0; i < 16; i++) {
            try {
                int offset = stackSize32 ? esp + i * 2 : ((esp & 0xFFFF) + i * 2) & 0xFFFF;
                stack.append(String.format(" %04X", readMem16(SEG_SS, offset) & 0xFFFF));
            } catch (Throwable t) {
                stack.append(" ????");
            }
        }
        System.err.println(stack.toString());

        int eventStart = (vmEventPos - vmEventCount + VM_EVENT_RING) % VM_EVENT_RING;
        for (int n = 0; n < vmEventCount; n++) {
            int i = (eventStart + n) % VM_EVENT_RING;
            System.err.printf(
                    "[I486/VM-EVENT] %02d %s vec=%02X "
                            + "from=%04X:%08X %04X:%08X flags=%08X "
                            + "to=%04X:%08X %04X:%08X%n",
                    n,
                    vmEventKind[i] == 1 ? "ENTER" : "IRET ",
                    vmEventVector[i] & 0xFF,
                    vmEventFromCS[i],
                    vmEventFromEIP[i],
                    vmEventFromSS[i],
                    vmEventFromESP[i],
                    vmEventFlags[i],
                    vmEventToCS[i],
                    vmEventToEIP[i],
                    vmEventToSS[i],
                    vmEventToESP[i]);
        }

        int writeStart = (vmWritePos - vmWriteCount + VM_STACK_WRITE_RING) % VM_STACK_WRITE_RING;
        for (int n = 0; n < vmWriteCount; n++) {
            int i = (writeStart + n) % VM_STACK_WRITE_RING;
            System.err.printf(
                    "[I486/VM-STACK-WRITE] %02d at=%04X:%08X bytes=%s "
                            + "linear=%08X size=%d value=%08X flags=%08X "
                            + "eax=%08X ebx=%08X ecx=%08X edx=%08X "
                            + "esi=%08X edi=%08X ebp=%08X esp=%08X%n",
                    n,
                    vmWriteCS[i],
                    vmWriteEIP[i],
                    formatCodeBytes(vmWriteCSBase[i], vmWriteEIP[i], 10),
                    vmWriteLinear[i],
                    vmWriteSize[i],
                    vmWriteValue[i],
                    vmWriteFlags[i],
                    vmWriteEAX[i],
                    vmWriteEBX[i],
                    vmWriteECX[i],
                    vmWriteEDX[i],
                    vmWriteESI[i],
                    vmWriteEDI[i],
                    vmWriteEBP[i],
                    vmWriteESP[i]);
        }

        int start =
                (instructionTracePos - instructionTraceCount + INSTRUCTION_TRACE_RING)
                        % INSTRUCTION_TRACE_RING;
        for (int n = 0; n < instructionTraceCount; n++) {
            int i = (start + n) % INSTRUCTION_TRACE_RING;
            System.err.printf(
                    "[I486/FIRST-UD] %02d %04X:%08X linear=%08X bytes=%s "
                            + "ax=%04X bx=%04X si=%04X di=%04X ds=%04X es=%04X "
                            + "ss:esp=%04X:%08X flags=%08X%n",
                    n,
                    instructionTraceCS[i] & 0xFFFF,
                    instructionTraceEIP[i],
                    instructionTraceCSBase[i] + instructionTraceEIP[i],
                    formatCodeBytes(instructionTraceCSBase[i], instructionTraceEIP[i], 10),
                    instructionTraceEAX[i] & 0xFFFF,
                    instructionTraceEBX[i] & 0xFFFF,
                    instructionTraceESI[i] & 0xFFFF,
                    instructionTraceEDI[i] & 0xFFFF,
                    instructionTraceDS[i] & 0xFFFF,
                    instructionTraceES[i] & 0xFFFF,
                    instructionTraceSS[i] & 0xFFFF,
                    instructionTraceESP[i],
                    instructionTraceEFLAGS[i]);
        }
    }

    private void tracePagingForLinear(int linear) {
        if (!pagingEnabled) {
            return;
        }
        try {
            int page = linear >>> 12;
            int idx = page & (TLB_SIZE - 1);
            int pdAddr = (cr3 & 0xFFFFF000) | (((linear >>> 22) & 0x3FF) << 2);
            int pde = readPhysicalDword(pdAddr);
            int ptAddr = (pde & 0xFFFFF000) | (((linear >>> 12) & 0x3FF) << 2);
            int pte = readPhysicalDword(ptAddr);
            int walkPhys = (pte & 0xFFFFF000) | (linear & 0xFFF);
            int cachedPhys =
                    tlbValid[idx] && tlbVirtual[idx] == page
                            ? tlbPhysical[idx] | (linear & 0xFFF)
                            : -1;
            System.err.printf(
                    "[I486/FIRST-UD] paging pde@%08X=%08X pte@%08X=%08X "
                            + "walkPhys=%08X cachedPhys=%08X tlbValid=%s%n",
                    pdAddr,
                    pde,
                    ptAddr,
                    pte,
                    walkPhys,
                    cachedPhys,
                    Boolean.toString(tlbValid[idx] && tlbVirtual[idx] == page));
        } catch (Throwable t) {
            System.err.println("[I486/FIRST-UD] paging unavailable: " + t);
        }
    }

    public String getAndResetExceptionProfile() {
        if (exceptionProfileTotal == 0) {
            return "exc=0";
        }
        StringBuilder sb = new StringBuilder(96);
        sb.append("exc=").append(exceptionProfileTotal).append(" [");
        boolean first = true;
        for (int i = 0; i < exceptionProfileCounts.length; i++) {
            long count = exceptionProfileCounts[i];
            if (count == 0) continue;
            if (!first) sb.append(' ');
            if (i < 16) sb.append('0');
            sb.append(Integer.toHexString(i).toUpperCase()).append('=').append(count);
            first = false;
        }
        sb.append("] last=#");
        if (exceptionProfileLastVector >= 0 && exceptionProfileLastVector < 16) sb.append('0');
        sb.append(Integer.toHexString(exceptionProfileLastVector & 0xFF).toUpperCase())
                .append(" err=")
                .append(Integer.toHexString(exceptionProfileLastError).toUpperCase())
                .append(" at=")
                .append(
                        String.format(
                                "%04X:%08X", exceptionProfileLastCS, exceptionProfileLastEIP));
        if (exceptionRingCount > 0) {
            sb.append(" recent=");
            int start =
                    (exceptionRingPos - exceptionRingCount + EXCEPTION_PROFILE_RING)
                            % EXCEPTION_PROFILE_RING;
            for (int n = 0; n < exceptionRingCount; n++) {
                int i = (start + n) % EXCEPTION_PROFILE_RING;
                if (n > 0) sb.append('|');
                int vec = exceptionRingVector[i] & 0xFF;
                if (vec < 16) sb.append('0');
                sb.append(Integer.toHexString(vec).toUpperCase())
                        .append(':')
                        .append(
                                String.format(
                                        "%04X:%08X",
                                        exceptionRingCS[i] & 0xFFFF, exceptionRingEIP[i]))
                        .append(" e=")
                        .append(Integer.toHexString(exceptionRingError[i] & 0xFFFF).toUpperCase())
                        .append(" f=")
                        .append(Integer.toHexString(exceptionRingEFLAGS[i]).toUpperCase())
                        .append(" c0=")
                        .append(Integer.toHexString(exceptionRingCR0[i]).toUpperCase())
                        .append(" c2=")
                        .append(Integer.toHexString(exceptionRingCR2[i]).toUpperCase())
                        .append(" c3=")
                        .append(Integer.toHexString(exceptionRingCR3[i]).toUpperCase())
                        .append(" bytes=")
                        .append(exceptionRingBytes[i]);
            }
        }
        resetExceptionProfile();
        return sb.toString();
    }

    /* ====================================================================
     *  Schritt-Ausführung (mit Exception-Handling)
     * ==================================================================== */
    @Override
    public void step() {
        if (CHECK_BREAKPOINTS && checkBreakpoint(getProgramCounter())) {
            return;
        }

        if (halted) {
            cycle(4);
            if (nmiPending) {
                halted = false;
                nmiPending = false;
                raiseInterrupt(EXC_NMI, true);
            } else if (irqLine && iflag() && !inhibitInterrupt) {
                halted = false;
                handleHardwareInterrupt();
            }
            return;
        }

        if (nmiPending) {
            nmiPending = false;
            raiseInterrupt(EXC_NMI, true);
            return;
        }

        if (irqLine && iflag() && !inhibitInterrupt) {
            handleHardwareInterrupt();
            return;
        }

        boolean debugShadow = debugSuppressNext;
        boolean debugActive =
                debugShadow || (dr7 & 0x20ff) != 0 || (eflags & (FLAG_TF | FLAG_RF)) != 0;
        debugSuppressNext = false;
        if (debugActive) {
            if (!debugShadow) {
                debugDataMatches = 0;
                debugDataEnabled = false;
            }
            debugSingleStepAtStart = (eflags & FLAG_TF) != 0;
            debugRecording = true;
        }
        inhibitInterrupt = false;
        int savedEIP = eip;
        int savedCS = cs;
        int savedCSBase = csBase;
        rememberInstruction(savedCS, savedCSBase, savedEIP);
        boolean ideBiosWaitLoop =
                (eflags & FLAG_VM) != 0
                        && (savedCS & 0xFFFF) == 0xF000
                        && savedEIP >= 0xED54
                        && savedEIP <= 0xED6A;
        if (tracedIdeCommandInstructions > 0
                && tracedIdeCommandInstructions <= 1000
                && !ideBiosWaitLoop) {
            System.err.printf(
                    "[I486/IDE-AFTER] %03d %04X:%08X vm=%s cpl=%d bytes=%s eax=%08X ebx=%08X ecx=%08X edx=%08X esi=%08X edi=%08X ebp=%08X esp=%08X flags=%08X%n",
                    tracedIdeCommandInstructions,
                    savedCS & 0xFFFF,
                    savedEIP,
                    Boolean.toString((eflags & FLAG_VM) != 0),
                    cpl,
                    formatCodeBytes(savedCSBase, savedEIP, 12),
                    eax,
                    ebx,
                    ecx,
                    edx,
                    esi,
                    edi,
                    ebp,
                    esp,
                    eflags);
            tracedIdeCommandInstructions++;
        }
        if (TRACE_WIN95_BIOS_IDE
                && tracedWin95BiosIdeInstructions < 600
                && (eflags & FLAG_VM) != 0
                && (savedCS & 0xFFFF) == 0xF000
                && savedEIP >= 0xAC00
                && savedEIP < 0xAF90) {
            tracedWin95BiosIdeInstructions++;
            System.err.printf(
                    "[I486/BIOS-IDE] %03d %04X:%04X bytes=%s eax=%08X ebx=%08X ecx=%08X edx=%08X esi=%08X edi=%08X ebp=%08X esp=%08X flags=%08X%n",
                    tracedWin95BiosIdeInstructions,
                    savedCS & 0xFFFF,
                    savedEIP & 0xFFFF,
                    formatCodeBytes(savedCSBase, savedEIP, 10),
                    eax,
                    ebx,
                    ecx,
                    edx,
                    esi,
                    edi,
                    ebp,
                    esp,
                    eflags);
        }
        lazySnapshotActive = deferInstructionSnapshot();
        stepSnapshotValid = !lazySnapshotActive;
        CpuSnapshot instructionSnapshot = lazySnapshotActive ? stepSnapshot : snapshotCpu();
        if (lazySnapshotActive) instructionSnapshot.eflags = eflags;
        currentInstructionEip = eip;
        repProgressCommitted = false;

        try {
            if (!debugShadow && (eflags & FLAG_RF) == 0 && (dr7 & 255) != 0) {
                int matches = executionBreakpointMatches(csBase + eip);
                if (enabledDebugMatch(matches)) {
                    dr6 |= matches;
                    debugFault = true;
                    throw new CpuException(EXC_DEBUG);
                }
            }
            executeInstruction();
            if (debugActive || debugTaskTrapPending) {
                boolean debugCompleted = debugRecording;
                debugRecording = false;
                if (!debugKeepResumeFlag) eflags &= ~FLAG_RF;
                int debugStatus = debugDataEnabled ? debugDataMatches : 0;
                if (debugSingleStepAtStart && debugCompleted && !debugTaskSwitched)
                    debugStatus |= 0x4000;
                if (debugTaskTrapPending) debugStatus |= 0x8000;
                if ((debugCompleted || debugTaskTrapPending)
                        && !debugSuppressNext
                        && debugStatus != 0) {
                    dr6 |= debugStatus;
                    throw new CpuException(EXC_DEBUG);
                }
            }
            if (TRACE_VM_TRANSITIONS && ((instructionSnapshot.eflags ^ eflags) & FLAG_VM) != 0) {
                System.err.printf(
                        "[I486] VM %s->%s at %04X:%08X bytes=%s "
                                + "now cs:eip=%04X:%08X flags=%08X cpl=%d "
                                + "cr0=%08X cr3=%08X pm=%s pg=%s%n",
                        Boolean.toString((instructionSnapshot.eflags & FLAG_VM) != 0),
                        Boolean.toString((eflags & FLAG_VM) != 0),
                        savedCS & 0xFFFF,
                        savedEIP,
                        formatCodeBytes(savedCSBase, savedEIP, 8),
                        cs & 0xFFFF,
                        eip,
                        eflags,
                        cpl,
                        cr0,
                        cr3,
                        Boolean.toString(inProtectedMode),
                        Boolean.toString(pagingEnabled));
            }
        } catch (CpuException e) {
            debugRecording = false;
            if (e.vector == EXC_DEBUG) {
                halted = false;
                dr7 &= ~0x2000; // GD is released on debug-handler entry.
                if (debugFault) {
                    eip = savedEIP;
                    cs = savedCS;
                    csBase = savedCSBase;
                    eflags |= FLAG_RF;
                }
            }
            profileCpuException(e, savedCS, savedCSBase, savedEIP);
            if (TRACE_EXCEPTIONS) {
                System.out.printf(
                        "[I486] EXC #%02X err=%04X at %04X:%08X bytes=%s "
                                + "CSBase=%08X CSLim=%08X GDT=%08X:%04X LDT=%04X/%08X:%04X "
                                + "CR0=%08X CR2=%08X CR3=%08X EFLAGS=%08X CPL=%d VM=%b PE=%b PG=%b%n",
                        e.vector & 0xFF,
                        e.errorCode & 0xFFFF,
                        savedCS & 0xFFFF,
                        savedEIP,
                        formatCodeBytes(savedCSBase, savedEIP, 8),
                        savedCSBase,
                        csLimit,
                        gdtBase,
                        gdtLimit,
                        ldtSelector & 0xFFFF,
                        ldtBase,
                        ldtLimit,
                        cr0,
                        cr2,
                        cr3,
                        eflags,
                        cpl,
                        (eflags & FLAG_VM) != 0,
                        inProtectedMode,
                        pagingEnabled);
            }
            if (e.vector != EXC_BREAKPOINT && e.vector != EXC_OVERFLOW && e.vector != EXC_DEBUG) {
                if (repProgressCommitted || !stepSnapshotValid) {
                    // A decoded register-only operation can fault only while
                    // fetching bytes, before changing registers or flags.
                    // REP string instructions are restartable after faults. Keep
                    // SI/DI/CX and flags from completed iterations, but point the
                    // saved return address back at the instruction prefix.
                    eip = savedEIP;
                    cs = savedCS;
                    csBase = savedCSBase;
                    segOverride = -1;
                    repPrefix = false;
                    repnePrefix = false;
                    lockPrefix = false;
                } else {
                    restoreCpu(instructionSnapshot);
                }
            }
            // Fault frames carry RF so retrying the faulting instruction does
            // not re-enter an instruction-address breakpoint first. Traps
            // (INT3/INTO/data/TF) and aborts do not acquire RF this way.
            if (e.vector != EXC_DEBUG
                    && e.vector != EXC_BREAKPOINT
                    && e.vector != EXC_OVERFLOW
                    && e.vector != EXC_DOUBLE_FAULT) eflags |= FLAG_RF;
            try {
                if (inExceptionHandler) {
                    int prevVec = lastExceptionVector;
                    if ((isContributory(prevVec) && isContributory(e.vector))
                            || (isPageFault(prevVec)
                                    && (isContributory(e.vector) || isPageFault(e.vector)))) {
                        // Double Fault
                        inExceptionHandler = true;
                        lastExceptionVector = EXC_DOUBLE_FAULT;
                        try {
                            if (inProtectedMode) {
                                raiseInterruptProtected(EXC_DOUBLE_FAULT, false, true, 0);
                            } else {
                                raiseInterrupt(EXC_DOUBLE_FAULT, false);
                            }
                        } catch (CpuException e3) {
                            // Triple Fault -> Reset
                            inExceptionHandler = false;
                            lastExceptionVector = -1;
                            reset();
                            return;
                        }
                        inExceptionHandler = false;
                        lastExceptionVector = -1;
                        return;
                    }
                }
                inExceptionHandler = true;
                lastExceptionVector = e.vector;
                if (e.hasErrorCode) {
                    if (inProtectedMode) {
                        raiseInterruptProtected(e.vector, false, true, e.errorCode);
                    } else {
                        raiseInterrupt(e.vector, false);
                    }
                } else {
                    raiseInterrupt(e.vector, false);
                }
                if (tracingFirstUdHandler && e.vector == EXC_INVALID_OPCODE) {
                    System.err.printf(
                            "[I486/UD-HANDLER] entered=%04X:%08X ss:esp=%04X:%08X "
                                    + "flags=%08X cpl=%d%n",
                            cs & 0xFFFF, eip, ss & 0xFFFF, esp, eflags, cpl);
                }
                inExceptionHandler = false;
                lastExceptionVector = -1;
            } catch (CpuException e2) {
                try {
                    inExceptionHandler = true;
                    lastExceptionVector = EXC_DOUBLE_FAULT;
                    if (inProtectedMode) {
                        raiseInterruptProtected(EXC_DOUBLE_FAULT, false, true, 0);
                    } else {
                        raiseInterrupt(EXC_DOUBLE_FAULT, false);
                    }
                    inExceptionHandler = false;
                    lastExceptionVector = -1;
                } catch (CpuException e3) {
                    inExceptionHandler = false;
                    lastExceptionVector = -1;
                    reset();
                }
            }
        } catch (TripleFaultException tf) {
            reset();
        } finally {
            if (debugActive || debugKeepResumeFlag || debugTaskSwitched || debugTaskTrapPending) {
                debugRecording = debugFault = debugKeepResumeFlag = false;
                debugTaskSwitched = debugTaskTrapPending = debugSingleStepAtStart = false;
            }
            lazySnapshotActive = false;
        }
    }

    @Override
    public void stepOver() {
        step();
    }
}
