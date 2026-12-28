/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Connects the x86 interpreter to PC BIOS, hardware services and diagnostic hooks.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import jemu.core.cpu.I486;

class PC486CPU extends I486 {
    private static final boolean TRACE_INT10 = Boolean.getBoolean("jemu.pc486.traceInt10");
    private static final boolean TRACE_INT13 = Boolean.getBoolean("jemu.pc486.int13.trace");
    private static final boolean INTERCEPT_HARD_DISK_INT13 =
            Boolean.parseBoolean(System.getProperty("jemu.pc486.int13.interceptHardDisk", "true"));
    private static final int TRACE_INT13_LIMIT =
            Integer.getInteger("jemu.pc486.int13.traceLimit", 400);
    private static final int[] VBE_MODES = {
        0x100, 0x101, 0x102, 0x103, 0x104, 0x105, 0x106, 0x107, 0x10D, 0x10E, 0x10F, 0x110, 0x111,
        0x112, 0x113, 0x114, 0x115, 0x116, 0x117, 0x118, 0x119, 0x11A, 0x11B, 0x11C, 0x11D, 0x11E,
        0x140, 0x142, 0x144, 0x146, 0x148
    };
    private int vbeBiosRomEntry = -1;
    private final int[] vbeWindowBank = new int[2];
    private int int13TraceCount;
    private int hardDiskBiosRomEntry = -1;
    private int hardDiskBiosIret = -1;
    private long hardDiskBiosEntryBytes;

    protected boolean interceptHardDiskRomChains() {
        return false;
    }

    /**
     * Keep the existing host INT13 geometry on ROM far-call chains too. Windows VMM invokes the
     * original handler in VM86, bypassing INT opcodes. Return through a real IRET byte so VMM still
     * emulates IF/IOPL normally.
     */
    @Override
    protected void executeInstruction() {
        if (INTERCEPT_HARD_DISK_INT13
                && interceptHardDiskRomChains()
                && completeHardDiskBiosEntry()) return;
        super.executeInstruction();
    }

    private void learnHardDiskBiosEntry() {
        if (inProtectedMode) return; // learn only while the real BIOS owns IVT
        int segment = readRealWord(0x4e), offset = readRealWord(0x4c);
        if (segment != 0xf000 || offset == hardDiskBiosRomEntry)
            return; // never intercept a resident driver's entry
        hardDiskBiosRomEntry = offset;
        hardDiskBiosIret = -1;
        hardDiskBiosEntryBytes = 0;
        for (int i = 0; i < 8; i++)
            hardDiskBiosEntryBytes |=
                    (long) readPhysicalByte(0xf0000 + ((offset + i) & 65535)) << (i * 8);
        // A single IRET byte in the immutable ROM is sufficient for the return
        // trampoline. No firmware byte or vector is patched.
        for (int i = 0; i < 65536; i++) {
            int at = (offset + i) & 65535;
            if (readPhysicalByte(0xf0000 + at) == 0xcf) {
                hardDiskBiosIret = at;
                break;
            }
        }
    }

    private boolean completeHardDiskBiosEntry() {
        if ((inProtectedMode && (eflags & FLAG_VM) == 0) || csBase != 0xf0000 || (edx & 255) < 0x80)
            return false;
        learnHardDiskBiosEntry();
        if (eip != hardDiskBiosRomEntry || hardDiskBiosIret < 0) return false;
        switch (ah()) {
            case 0x00:
            case 0x02:
            case 0x03:
            case 0x04:
            case 0x08:
            case 0x41:
            case 0x42:
            case 0x43:
            case 0x44:
            case 0x48:
                break;
            default:
                return false;
        }
        requireInstructionSnapshot();
        if ((eflags & FLAG_VM) != 0) {
            // VMM may patch its private ROM copy with a BOP. Let that guest
            // handler execute; only bridge unmodified native firmware entries.
            long entryBytes = 0;
            for (int i = 0; i < 8; i++)
                entryBytes |= (long) readBiosDataByte(csBase + ((eip + i) & 65535)) << (i * 8);
            if (entryBytes != hardDiskBiosEntryBytes
                    || readBiosDataByte(0xf0000 + hardDiskBiosIret) != 0xcf) return false;
        }
        operandSize32 = addressSize32 = false;
        int flagsOffset = ((esp & 65535) + 4) & 65535;
        int returnFlags = readMem16(SEG_SS, flagsOffset);
        // Establish writability before committing a disk write.
        writeMem16(SEG_SS, flagsOffset, returnFlags);
        if (!handleInt13Extensions()) return false;
        writeMem16(SEG_SS, flagsOffset, (returnFlags & ~1) | (eflags & 1));
        eip = hardDiskBiosIret;
        return true;
    }

    private long profilingStepCount;
    private volatile boolean sampleGuestCode;
    private final java.util.Map<Long, Integer> guestCodeSamples = new java.util.HashMap<>();

    void setGuestCodeSampling(boolean enabled) {
        sampleGuestCode = enabled;
    }

    String getAndResetGuestCodeSamples() {
        StringBuilder hotspots = new StringBuilder();
        guestCodeSamples.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                .limit(5)
                .forEach(
                        entry -> {
                            long address = entry.getKey();
                            hotspots.append(
                                    String.format(
                                            " %04X:%08X=%d",
                                            address >>> 32, (int) address, entry.getValue()));
                        });
        guestCodeSamples.clear();
        return "guestSamples:" + hotspots;
    }

    /**
     * Optional extra device ticks per executed instruction.
     *
     * <p>Optional extra device ticks per executed instruction.
     *
     * <p>Das SiS/Award-BIOS nutzt Timing-Schleifen zur CPU-Speed-Erkennung. Mit 0 Extra-Ticks
     * laeuft diese Kalibrierung zu schnell und erkennt z.B. einen DX/33 als DX/66. Default deshalb
     * wieder 10; wer benchmarken will, kann per -Djemu.pc486.extraDeviceTicks=N experimentieren.
     */
    static final int EXTRA_DEVICE_TICKS = Integer.getInteger("jemu.pc486.extraDeviceTicks", 10);

    /**
     * Runtime-Wert nach der BIOS-CPU-Erkennung. Der alte Property-Name bleibt als Boot/POST-Wert
     * erhalten; fuer die schnelle Laufzeit kann separat -Djemu.pc486.extraDeviceTicks.runtime=N
     * gesetzt werden.
     */
    private volatile int runtimeExtraDeviceTicks =
            Integer.getInteger("jemu.pc486.extraDeviceTicks.runtime", 4);

    /**
     * Nach CPUID noch einige Instruktionen mit POST-Timing weiterlaufen lassen. Der Countdown
     * startet NICHT bei Reset, sondern erst wenn das BIOS CPUID wirklich ausfuehrt. 800k war in
     * Tests ein guter Wert: Speed-Erkennung bleibt korrekt, danach wird fuer DOS/Windows auf
     * Runtime-Ticks reduziert.
     */
    private static final int CPUID_TIMING_GRACE_INSTRUCTIONS =
            Integer.getInteger("jemu.pc486.extraDeviceTicks.cpuidGrace", 800_000);

    private volatile int activeExtraDeviceTicks = EXTRA_DEVICE_TICKS;
    private int extraTickSwitchCountdown = -1;

    /** Quelle fuer die zusaetzlichen Geraete-Ticks (das PC486-System). */
    private DeviceTicker deviceTicker;

    private static final int PS2_RETURN_SEGMENT = 0xF000;
    private static final int PS2_RETURN_OFFSET = 0xE0F0;
    private static final int PS2_CALLBACK_QUEUE_SIZE = 16;

    /** Schnittstelle zum Vorruecken der Peripherie. */
    interface DeviceTicker {
        void tickDevicesOnce();

        default void tickDevices(int count) {
            for (int i = 0; i < count; i++) tickDevicesOnce();
        }
    }

    /**
     * Callback fuer externe CPU-Resets (Port 0xFE am Keyboard-Controller, Port 0x92 System Control
     * Port A, oder Port 0x60 nach Kommando 0xD1).
     *
     * <p>Der Tastatur-Controller und die Speicher-Einheit koennen die CPU-Referenz nicht direkt zu
     * PC486 zurueckverfolgen (sie halten nur einen I486-Verweis). Mit diesem Callback kann PC486
     * sich selbst als Empfaenger eintragen, so dass requestSystemReset() den vollen Reset-Flow
     * (CMOS sichern, HDD flushen, Cold-Boot-Flags) anstoesst statt nur die CPU selbst neu zu
     * initialisieren.
     *
     * <p>Hintergrund: Win95-Setup triggert den Neustart ueblicherweise ueber Port 0xFE. Wenn dabei
     * nur CPU.reset() aufgerufen wird, ist die HDD-Imagedatei unter Umstaenden noch nicht auf die
     * Platte geschrieben (RandomAccessFile puffert auf OS-Ebene). Das BIOS findet dann nach dem
     * Neustart eine unvollstaendige MBR und meldet "Press a key to reboot". Mit dem vollen
     * Reset-Flow wird flush() aufgerufen, bevor die CPU neu startet.
     */
    interface SystemResetListener {
        void onSystemReset();
    }

    private SystemResetListener systemResetListener;

    private PC486Mouse mouse;
    private final int[] ps2CallbackSegment = new int[PS2_CALLBACK_QUEUE_SIZE];
    private final int[] ps2CallbackOffset = new int[PS2_CALLBACK_QUEUE_SIZE];
    private final int[] ps2CallbackStatus = new int[PS2_CALLBACK_QUEUE_SIZE];
    private final int[] ps2CallbackX = new int[PS2_CALLBACK_QUEUE_SIZE];
    private final int[] ps2CallbackY = new int[PS2_CALLBACK_QUEUE_SIZE];
    private int ps2CallbackReadPos;
    private int ps2CallbackWritePos;
    private volatile int ps2CallbackCount;
    private boolean ps2CallbackActive;
    private int ps2SavedEAX;
    private int ps2SavedEBX;
    private int ps2SavedECX;
    private int ps2SavedEDX;
    private int ps2SavedESI;
    private int ps2SavedEDI;
    private int ps2SavedEBP;
    private int ps2SavedESP;
    private int ps2SavedEIP;
    private int ps2SavedEFLAGS;
    private int ps2SavedCS;
    private int ps2SavedCSBase;
    private int ps2SavedCSLimit;
    private long ps2SavedCSDesc;
    private int ps2SavedDS;
    private int ps2SavedDSBase;
    private int ps2SavedDSLimit;
    private long ps2SavedDSDesc;
    private int ps2SavedES;
    private int ps2SavedESBase;
    private int ps2SavedESLimit;
    private long ps2SavedESDesc;
    private int ps2SavedFS;
    private int ps2SavedFSBase;
    private int ps2SavedFSLimit;
    private long ps2SavedFSDesc;
    private int ps2SavedGS;
    private int ps2SavedGSBase;
    private int ps2SavedGSLimit;
    private long ps2SavedGSDesc;
    private int ps2SavedSS;
    private int ps2SavedSSBase;
    private int ps2SavedSSLimit;
    private long ps2SavedSSDesc;
    private boolean ps2SavedDefaultOperandSize32;
    private boolean ps2SavedDefaultAddressSize32;
    private boolean ps2SavedStackSize32;

    PC486CPU(long cyclesPerSecond) {
        super(cyclesPerSecond);
    }

    static PC486CPU create(long clock) {
        return new PC486TimedCPU(clock);
    }

    void setMouse(PC486Mouse mouse) {
        this.mouse = mouse;
    }

    @Override
    protected void opCPUID() {
        int leaf = eax;
        super.opCPUID();
        if (leaf == 1) eax = legacyCpuSignature();
        if (usesLegacyTickAdjustment()) scheduleRuntimeDeviceTickTiming();
    }

    // CPUID-capable SL-enhanced DX/DX2 signatures (86Box cpu_table.c).
    // Reset EDX and CPUID must describe the same processor.
    private int legacyCpuSignature() {
        return getCyclesPerSecond() < 40000000L ? 0x414 : 0x435;
    }

    @Override
    protected void opGroup3_8() {
        super.opGroup3_8();
        if (modrmReg >= 6) {
            // Award distinguishes Intel from Cyrix using byte DIV/IDIV flags.
            // Follow Intel's undefined flag result (86Box x86_ops_misc.h).
            eflags = (eflags | 0x8d4) & ~FLAG_CF;
        }
    }

    private void scheduleRuntimeDeviceTickTiming() {
        if (activeExtraDeviceTicks == runtimeExtraDeviceTicks || extraTickSwitchCountdown >= 0) {
            return;
        }
        extraTickSwitchCountdown = Math.max(0, CPUID_TIMING_GRACE_INSTRUCTIONS);
        System.out.printf(
                "[PC486/CPU] CPUID seen at CS:EIP=%04X:%08X; extraDeviceTicks switch scheduled in %d instructions%n",
                cs & 0xFFFF, eip, extraTickSwitchCountdown);
    }

    private void updateRuntimeDeviceTickTiming() {
        if (extraTickSwitchCountdown < 0 || activeExtraDeviceTicks == runtimeExtraDeviceTicks) {
            return;
        }
        if (extraTickSwitchCountdown > 0) {
            extraTickSwitchCountdown--;
            return;
        }
        int oldTicks = activeExtraDeviceTicks;
        activeExtraDeviceTicks = runtimeExtraDeviceTicks;
        extraTickSwitchCountdown = -1;
        System.out.printf(
                "[PC486/CPU] extraDeviceTicks switched %d -> %d at CS:EIP=%04X:%08X%n",
                oldTicks, activeExtraDeviceTicks, cs & 0xFFFF, eip);
    }

    void setDeviceTicker(DeviceTicker ticker) {
        this.deviceTicker = ticker;
    }

    int getActiveExtraDeviceTicksForDebug() {
        return activeExtraDeviceTicks;
    }

    @Override
    protected boolean use486ShortBranchTiming() {
        return isRuntimeDeviceTickTiming()
                && (defaultOperandSize32 || eip != 0xffff)
                && ((csBase + eip) & 0xfff) != 0
                && fast486Timing;
    }

    @Override
    protected boolean use486RegisterIncDecTiming() {
        return fast486Timing && isRuntimeDeviceTickTiming();
    }

    private volatile boolean fast486Timing = Boolean.getBoolean("jemu.pc486.shortBranchTiming");

    void configureRuntimeTiming(int ticks, boolean fastTiming) {
        if (isRuntimeDeviceTickTiming()) {
            activeExtraDeviceTicks = ticks;
        }
        runtimeExtraDeviceTicks = ticks;
        fast486Timing = fastTiming;
    }

    boolean isRuntimeDeviceTickTiming() {
        return activeExtraDeviceTicks == runtimeExtraDeviceTicks;
    }

    long getAndResetStepCountForProfile() {
        long value = profilingStepCount;
        profilingStepCount = 0;
        return value;
    }

    String getCpuDebugStateForProfile() {
        return String.format(
                "CS:EIP=%04X:%08X LIN=%08X PHYS=%08X EFLAGS=%08X "
                        + "CR0=%08X CR2=%08X CR3=%08X CPL=%d PM=%b PG=%b VM=%b IF=%b HLT=%b OPSZ=%b ADSZ=%b bytes=%s",
                cs & 0xFFFF,
                eip,
                getCurrentLinearAddressForDebug(),
                getCurrentPhysicalAddressForDebug(),
                eflags,
                cr0,
                cr2,
                cr3,
                cpl,
                inProtectedMode,
                pagingEnabled,
                (eflags & FLAG_VM) != 0,
                iflag(),
                halted,
                operandSize32,
                addressSize32,
                getCodeBytesForDebug(0, 10));
    }

    /**
     * Registriert den Empfaenger fuer externe CPU-Resets (Port 0xFE, 0x92, KBC-Kommando 0xD1). Wird
     * typischerweise von PC486 im Konstruktor aufgerufen, damit requestSystemReset() den vollen
     * Reset-Flow ausloest (CMOS sichern, HDD flushen, Cold-Boot-Flags setzen) statt nur die CPU
     * selbst neu zu starten.
     */
    void setSystemResetListener(SystemResetListener listener) {
        this.systemResetListener = listener;
    }

    /**
     * Loest einen externen CPU-Reset aus. Wird vom Keyboard-Controller (Port 0xFE und KBC-Kommando
     * 0xD1) und von der Speicher-Einheit (Port 0x92) aufgerufen.
     *
     * <p>Wenn ein SystemResetListener registriert ist (normal in PC486), delegiert der Aufruf
     * dorthin. Andernfalls wird ein einfacher CPU-Reset durchgefuehrt (z.B. in Tests ohne
     * vollstaendiges System).
     */
    void requestSystemReset() {
        if (systemResetListener != null) {
            systemResetListener.onSystemReset();
        } else {
            reset();
        }
    }

    @Override
    public void step() {
        if (sampleGuestCode && (profilingStepCount & 2047) == 0) {
            long address = ((long) cs << 32) | (eip & 0xffffffffL);
            guestCodeSamples.merge(address, 1, Integer::sum);
        }
        try {
            if (completeVbeBiosEntry()) {
                // A DPMI real-mode interrupt simulation may far-call the BIOS.
            } else if (completePs2CallbackReturn()) {
                cycle();
            } else if (startQueuedPs2Callback()) {
                cycle();
            } else {
                super.step();
            }
        } finally {
            profilingStepCount++;
            if (usesLegacyTickAdjustment() && deviceTicker != null && activeExtraDeviceTicks > 0) {
                deviceTicker.tickDevices(activeExtraDeviceTicks);
            }
            updateRuntimeDeviceTickTiming();
        }
    }

    protected boolean usesLegacyTickAdjustment() {
        return true;
    }

    @Override
    public void reset() {
        super.reset();
        clearDecodedBlocks();
        vbeBiosRomEntry = -1;
        hardDiskBiosRomEntry = hardDiskBiosIret = -1;
        edx = legacyCpuSignature();
        clearPs2Callbacks();
        activeExtraDeviceTicks = EXTRA_DEVICE_TICKS;
        extraTickSwitchCountdown = -1;
    }

    void afterStateRestore() {
        clearPs2Callbacks();
        // TR6/TR7 entries are guest-visible architectural state, unlike the
        // host fast lookup cache which can always be rebuilt after loading.
        if (supportsTlbTestRegisters()) invalidateSoftwareTlb();
        else flushTLB();
        clearDecodedBlocks();
        currentInstructionEip = eip;
    }

    @Override
    public int getProgramCounter() {
        int linear = csBase + eip;
        try {
            return translateAddress(linear);
        } catch (RuntimeException ex) {
            return linear;
        }
    }

    int getCurrentLinearAddressForDebug() {
        return csBase + eip;
    }

    int getCurrentPhysicalAddressForDebug() {
        return translateAddress(csBase + eip);
    }

    String getCodeBytesForDebug(int bytesBefore, int byteCount) {
        StringBuilder out = new StringBuilder();
        int linear = csBase + eip - Math.max(0, bytesBefore);
        for (int i = 0; i < byteCount; i++) {
            if (i > 0) {
                out.append(' ');
            }
            try {
                int phys = translateAddress(linear + i);
                out.append(String.format("%02X", memory.readByte(phys) & 0xFF));
            } catch (RuntimeException ex) {
                out.append("??");
            }
        }
        return out.toString();
    }

    int getDebugByte(int seg, int offset) {
        int phys = translateAddress(getSegBase(seg) + offset);
        return memory.readByte(phys) & 0xFF;
    }

    int getESBaseForDebug() {
        return esBase;
    }

    synchronized boolean queuePs2MouseCallback(
            int segment, int offset, int status, int deltaX, int deltaY) {
        if ((segment | offset) == 0) {
            return false;
        }
        if (ps2CallbackCount >= PS2_CALLBACK_QUEUE_SIZE) {
            ps2CallbackReadPos = (ps2CallbackReadPos + 1) & (PS2_CALLBACK_QUEUE_SIZE - 1);
            ps2CallbackCount--;
        }
        ps2CallbackSegment[ps2CallbackWritePos] = segment & 0xFFFF;
        ps2CallbackOffset[ps2CallbackWritePos] = offset & 0xFFFF;
        ps2CallbackStatus[ps2CallbackWritePos] = status & 0xFFFF;
        ps2CallbackX[ps2CallbackWritePos] = deltaX & 0xFFFF;
        ps2CallbackY[ps2CallbackWritePos] = deltaY & 0xFFFF;
        ps2CallbackWritePos = (ps2CallbackWritePos + 1) & (PS2_CALLBACK_QUEUE_SIZE - 1);
        ps2CallbackCount++;
        return true;
    }

    private synchronized void clearPs2Callbacks() {
        ps2CallbackReadPos = 0;
        ps2CallbackWritePos = 0;
        ps2CallbackCount = 0;
        ps2CallbackActive = false;
    }

    private boolean completePs2CallbackReturn() {
        if (!ps2CallbackActive
                || inProtectedMode
                || cs != PS2_RETURN_SEGMENT
                || (eip & 0xFFFF) != PS2_RETURN_OFFSET) {
            return false;
        }

        restorePs2CallbackContext();
        ps2CallbackActive = false;
        return true;
    }

    private boolean startQueuedPs2Callback() {
        // Queue publication stays synchronized; the overwhelmingly common empty
        // or protected-mode case needs no monitor acquisition per instruction.
        if (ps2CallbackCount == 0 || ps2CallbackActive || inProtectedMode) return false;
        int segment;
        int offset;
        int status;
        int deltaX;
        int deltaY;

        synchronized (this) {
            if (ps2CallbackActive
                    || ps2CallbackCount <= 0
                    || inProtectedMode
                    || !iflag()
                    || irqLine
                    || inhibitInterrupt) {
                return false;
            }
            segment = ps2CallbackSegment[ps2CallbackReadPos] & 0xFFFF;
            offset = ps2CallbackOffset[ps2CallbackReadPos] & 0xFFFF;
            status = ps2CallbackStatus[ps2CallbackReadPos] & 0xFFFF;
            deltaX = ps2CallbackX[ps2CallbackReadPos] & 0xFFFF;
            deltaY = ps2CallbackY[ps2CallbackReadPos] & 0xFFFF;
            ps2CallbackReadPos = (ps2CallbackReadPos + 1) & (PS2_CALLBACK_QUEUE_SIZE - 1);
            ps2CallbackCount--;
        }

        if ((segment | offset) == 0) {
            return false;
        }

        savePs2CallbackContext();
        push16(status);
        push16(deltaX);
        push16(deltaY);
        push16(0);
        push16(PS2_RETURN_SEGMENT);
        push16(PS2_RETURN_OFFSET);
        loadRealCS(segment);
        eip = offset & 0xFFFF;
        halted = false;
        ps2CallbackActive = true;
        return true;
    }

    private void savePs2CallbackContext() {
        ps2SavedEAX = eax;
        ps2SavedEBX = ebx;
        ps2SavedECX = ecx;
        ps2SavedEDX = edx;
        ps2SavedESI = esi;
        ps2SavedEDI = edi;
        ps2SavedEBP = ebp;
        ps2SavedESP = esp;
        ps2SavedEIP = eip;
        ps2SavedEFLAGS = eflags;
        ps2SavedCS = cs;
        ps2SavedCSBase = csBase;
        ps2SavedCSLimit = csLimit;
        ps2SavedCSDesc = csDesc;
        ps2SavedDS = ds;
        ps2SavedDSBase = dsBase;
        ps2SavedDSLimit = dsLimit;
        ps2SavedDSDesc = dsDesc;
        ps2SavedES = es;
        ps2SavedESBase = esBase;
        ps2SavedESLimit = esLimit;
        ps2SavedESDesc = esDesc;
        ps2SavedFS = fs;
        ps2SavedFSBase = fsBase;
        ps2SavedFSLimit = fsLimit;
        ps2SavedFSDesc = fsDesc;
        ps2SavedGS = gs;
        ps2SavedGSBase = gsBase;
        ps2SavedGSLimit = gsLimit;
        ps2SavedGSDesc = gsDesc;
        ps2SavedSS = ss;
        ps2SavedSSBase = ssBase;
        ps2SavedSSLimit = ssLimit;
        ps2SavedSSDesc = ssDesc;
        ps2SavedDefaultOperandSize32 = defaultOperandSize32;
        ps2SavedDefaultAddressSize32 = defaultAddressSize32;
        ps2SavedStackSize32 = stackSize32;
    }

    private void restorePs2CallbackContext() {
        eax = ps2SavedEAX;
        ebx = ps2SavedEBX;
        ecx = ps2SavedECX;
        edx = ps2SavedEDX;
        esi = ps2SavedESI;
        edi = ps2SavedEDI;
        ebp = ps2SavedEBP;
        esp = ps2SavedESP;
        eip = ps2SavedEIP;
        eflags = ps2SavedEFLAGS | 0x02;
        cs = ps2SavedCS;
        csBase = ps2SavedCSBase;
        csLimit = ps2SavedCSLimit;
        csDesc = ps2SavedCSDesc;
        ds = ps2SavedDS;
        dsBase = ps2SavedDSBase;
        dsLimit = ps2SavedDSLimit;
        dsDesc = ps2SavedDSDesc;
        es = ps2SavedES;
        esBase = ps2SavedESBase;
        esLimit = ps2SavedESLimit;
        esDesc = ps2SavedESDesc;
        fs = ps2SavedFS;
        fsBase = ps2SavedFSBase;
        fsLimit = ps2SavedFSLimit;
        fsDesc = ps2SavedFSDesc;
        gs = ps2SavedGS;
        gsBase = ps2SavedGSBase;
        gsLimit = ps2SavedGSLimit;
        gsDesc = ps2SavedGSDesc;
        ss = ps2SavedSS;
        ssBase = ps2SavedSSBase;
        ssLimit = ps2SavedSSLimit;
        ssDesc = ps2SavedSSDesc;
        defaultOperandSize32 = ps2SavedDefaultOperandSize32;
        defaultAddressSize32 = ps2SavedDefaultAddressSize32;
        stackSize32 = ps2SavedStackSize32;
        halted = false;
    }

    private void loadRealCS(int segment) {
        cs = segment & 0xFFFF;
        csBase = cs << 4;
        csLimit = 0xFFFF;
        csDesc = 0;
    }

    @Override
    protected boolean handleSoftwareInterrupt(int vector) {
        int int10Function = ah();
        if (TRACE_INT10
                && vector == 0x10
                && int10Function != 0x02
                && int10Function != 0x09
                && int10Function != 0x0E) {
            System.err.printf(
                    "[PC486/INT10] AX=%04X BX=%04X CX=%04X DX=%04X "
                            + "ES:DI=%04X:%04X CS:EIP=%04X:%08X pm=%s vm=%s%n",
                    eax & 0xFFFF,
                    ebx & 0xFFFF,
                    ecx & 0xFFFF,
                    edx & 0xFFFF,
                    es & 0xFFFF,
                    edi & 0xFFFF,
                    cs & 0xFFFF,
                    eip,
                    inProtectedMode,
                    (eflags & 0x20000) != 0);
        }
        if (!inProtectedMode && vector == 0x10 && ah() == 0x4F) {
            return handleVbeBios();
        }
        if (!inProtectedMode && vector == 0x13) {
            if ((edx & 0xFF) < 0x80) {
                return handleFloppyInt13();
            }
            if (INTERCEPT_HARD_DISK_INT13) {
                if (interceptHardDiskRomChains()) learnHardDiskBiosEntry();
                return handleInt13Extensions();
            }
            return false;
        }
        if (inProtectedMode || vector != 0x15 || ah() != 0xC2) {
            return false;
        }
        if (mouse == null || !mouse.isPs2()) {
            return ps2Fail(0x86);
        }
        return handlePs2MouseBios();
    }

    /**
     * Same VBE service for INT 10h and PUSHF / CALL FAR into the ROM handler. Learn its entry while
     * the BIOS owns the vector, before resident drivers replace it. A driver may later chain to
     * that entry; its own code must run.
     */
    private boolean completeVbeBiosEntry() {
        if (inProtectedMode || csBase != 0xC0000) return false;
        if (vbeBiosRomEntry < 0 || (ah() == 0x4F && eip != vbeBiosRomEntry)) {
            if ((cs & 0xFFFF) == readRealWord(0x42) && eip == readRealWord(0x40)) {
                vbeBiosRomEntry = eip;
            }
        }
        if (ah() != 0x4F || eip != vbeBiosRomEntry) return false;
        handleVbeBios();
        boolean resultCarry = (eflags & 1) != 0;
        // The real-mode BIOS vector takes a 16-bit interrupt frame, even when
        // the DPMI caller originally used a 32-bit protected-mode stack.
        operandSize32 = false;
        opIRET();
        setCF(resultCarry);
        return true;
    }

    private boolean handleVbeBios() {
        switch (al()) {
            case 0x00:
                return handleVbeGetControllerInfo();
            case 0x01:
                return handleVbeGetModeInfo();
            case 0x02:
                return handleVbeSetMode();
            case 0x03:
                return handleVbeGetCurrentMode();
            case 0x05:
                return handleVbeDisplayWindowControl();
            default:
                return vbeFail();
        }
    }

    private boolean handleVbeGetControllerInfo() {
        int buffer = realAddress(es, edi & 0xFFFF);
        for (int i = 0; i < 512; i++) {
            writeRealByte(buffer + i, 0);
        }

        writeAscii(buffer, "VESA");
        writeRealWord(buffer + 4, 0x0200);

        int listOffset = ((edi & 0xFFFF) + 0x100) & 0xFFFF;
        int listAddress = realAddress(es, listOffset);
        writeRealDword(buffer + 14, ((es & 0xFFFF) << 16) | listOffset);
        writeRealWord(buffer + 18, 64); // 4 MB in 64K blocks

        int pos = listAddress;
        for (int mode : VBE_MODES) {
            if (pcVgaSupports(mode)) {
                writeRealWord(pos, mode);
                pos += 2;
            }
        }
        writeRealWord(pos, 0xFFFF);
        return vbeOk();
    }

    private boolean handleVbeGetModeInfo() {
        int mode = ecx & 0x3FFF;
        if (!pcVgaSupports(mode)) {
            return vbeFail();
        }

        int width = vbeModeWidth(mode);
        int height = vbeModeHeight(mode);
        int bpp = vbeModeBpp(mode);
        int bytesPerPixel = Math.max(1, (bpp + 7) / 8);
        int bytesPerScanLine = bpp == 4 ? Math.max(1, width / 8) : width * bytesPerPixel;
        int memoryModel = bpp == 4 ? 3 : (bpp <= 8 ? 4 : 6);
        int planes = bpp == 4 ? 4 : 1;
        int frameBytes = Math.max(1, bytesPerScanLine * height * planes);
        int imagePages = Math.max(0, (4 * 1024 * 1024 / frameBytes) - 1);

        int buffer = realAddress(es, edi & 0xFFFF);
        for (int i = 0; i < 256; i++) {
            writeRealByte(buffer + i, 0);
        }

        PC486VGA vga = pcMemory().getVga();
        boolean linear = vga.supportsVbeLinear(mode);
        writeRealWord(buffer + 0, linear ? 0x009F : 0x001F);
        writeRealByte(buffer + 2, 0x07);
        writeRealByte(buffer + 3, 0x00);
        writeRealWord(buffer + 4, 64);
        writeRealWord(buffer + 6, 64);
        writeRealWord(buffer + 8, 0xA000);
        writeRealWord(buffer + 10, 0x0000);
        writeRealDword(buffer + 12, 0x00000000);
        writeRealWord(buffer + 16, bytesPerScanLine);
        writeRealWord(buffer + 18, width);
        writeRealWord(buffer + 20, height);
        writeRealByte(buffer + 22, 8);
        writeRealByte(buffer + 23, 16);
        writeRealByte(buffer + 24, planes);
        writeRealByte(buffer + 25, bpp);
        writeRealByte(buffer + 26, 1);
        writeRealByte(buffer + 27, memoryModel);
        writeRealByte(buffer + 28, 0);
        writeRealByte(buffer + 29, imagePages);

        if (linear) writeRealDword(buffer + 40, vga.getVbeLinearBase());

        if (bpp == 15) {
            writeRealByte(buffer + 31, 5);
            writeRealByte(buffer + 32, 10);
            writeRealByte(buffer + 33, 5);
            writeRealByte(buffer + 34, 5);
            writeRealByte(buffer + 35, 5);
            writeRealByte(buffer + 36, 0);
        } else if (bpp == 16) {
            writeRealByte(buffer + 31, 5);
            writeRealByte(buffer + 32, 11);
            writeRealByte(buffer + 33, 6);
            writeRealByte(buffer + 34, 5);
            writeRealByte(buffer + 35, 5);
            writeRealByte(buffer + 36, 0);
        } else if (bpp >= 24) {
            writeRealByte(buffer + 31, 8);
            writeRealByte(buffer + 32, 16);
            writeRealByte(buffer + 33, 8);
            writeRealByte(buffer + 34, 8);
            writeRealByte(buffer + 35, 8);
            writeRealByte(buffer + 36, 0);
        }

        return vbeOk();
    }

    private boolean handleVbeSetMode() {
        int mode = ebx & 0x3FFF;
        PC486Memory pcMemory = pcMemory();
        PC486VGA vga = pcMemory != null ? pcMemory.getVga() : null;
        if (vga == null || !vga.setVbeMode(ebx & 0xFFFF)) {
            return vbeFail();
        }
        vbeWindowBank[0] = 0;
        vbeWindowBank[1] = 0;
        writePhysicalByte(0x449, mode & 0xFF);
        return vbeOk();
    }

    private boolean handleVbeDisplayWindowControl() {
        // VBE AX=4F05h: Display Window Control.
        // BH=00 set window, BH=01 get window, BL=window (0=A, 1=B), DX=bank.
        // Unsere ModeInfo meldet 64 KiB Granularity/Fenster, also ist DX direkt
        // die 64-KiB-Banknummer. Ohne diese Funktion zeichnen viele Spiele nur
        // Bank 0: bei 640x480x8 also ca. 65536/640 = 102 sichtbare Zeilen.
        int subFunction = (ebx >>> 8) & 0xFF;
        int window = ebx & 0xFF;
        if (window < 0 || window > 1) {
            return vbeFail();
        }

        PC486Memory pcMemory = pcMemory();
        PC486VGA vga = pcMemory != null ? pcMemory.getVga() : null;
        if (vga == null) {
            return vbeFail();
        }

        switch (subFunction) {
            case 0x00:
                {
                    int bank = edx & 0xFFFF;
                    vbeWindowBank[window] = bank;
                    vga.setVbeBank(window, bank);
                    return vbeOk();
                }
            case 0x01:
                edx = (edx & 0xFFFF0000) | (vbeWindowBank[window] & 0xFFFF);
                return vbeOk();
            default:
                return vbeFail();
        }
    }

    private boolean handleVbeGetCurrentMode() {
        PC486Memory pcMemory = pcMemory();
        PC486VGA vga = pcMemory != null ? pcMemory.getVga() : null;
        int mode = vga != null ? vga.getBiosVideoMode() : 0x03;
        if (vga != null && vga.isVbeLinearEnabled()) mode |= 0x4000;
        ebx = (ebx & 0xFFFF0000) | (mode & 0xFFFF);
        return vbeOk();
    }

    private boolean pcVgaSupports(int mode) {
        PC486Memory pcMemory = pcMemory();
        PC486VGA vga = pcMemory != null ? pcMemory.getVga() : null;
        return vga != null && vga.supportsVbeMode(mode);
    }

    private int vbeModeWidth(int mode) {
        return PC486VGA.getVbeModeWidth(mode);
    }

    private int vbeModeHeight(int mode) {
        return PC486VGA.getVbeModeHeight(mode);
    }

    private int vbeModeBpp(int mode) {
        return PC486VGA.getVbeModeBpp(mode);
    }

    private boolean vbeOk() {
        eax = (eax & 0xFFFF0000) | 0x004F;
        setCF(false);
        cycle();
        return true;
    }

    private boolean vbeFail() {
        eax = (eax & 0xFFFF0000) | 0x014F;
        setCF(true);
        cycle();
        return true;
    }

    private boolean handleFloppyInt13() {
        int function = ah();
        PC486Memory pcMemory = pcMemory();
        PC486Floppy floppy = pcMemory != null ? pcMemory.getFloppy() : null;

        if (floppy == null || !floppy.isEnabled() || (edx & 255) != 0) return int13Fail(0x01);

        switch (function) {
            case 0x00: // Reset Disk System
                return int13Ok();
            case 0x01: // Get Status of Last Operation
                return int13Ok();
            case 0x02: // Read Sectors
                return handleFloppyReadWrite(false, floppy);
            case 0x03: // Write Sectors
                return handleFloppyReadWrite(true, floppy);
            case 0x04: // Verify Sectors
                return handleFloppyVerify(floppy);
            case 0x08: // Get Drive Parameters
                return handleFloppyGetParameters(floppy);
            case 0x15: // Get Disk Type
                if (floppy != null) {
                    return int13Ok(0x02); // floppy with change-line support
                }
                return int13Fail(0x00);
            case 0x16: // Get Disk Change Status
                if (floppy != null && floppy.hasDisk()) {
                    return int13Ok();
                }
                return int13Fail(0x06);
            default:
                return false;
        }
    }

    private boolean handleFloppyReadWrite(boolean write, PC486Floppy floppy) {
        if (floppy == null || !floppy.hasDisk()) {
            return int13Fail(0x80); // drive not ready / timeout (kein Medium)
        }
        int count = eax & 0xFF;
        if (count == 0) {
            return int13Fail(0x01);
        }
        int sector = ecx & 0x3F;
        int cylinder = ((ecx >>> 8) & 0xFF) | ((ecx & 0xC0) << 2);
        int head = (edx >>> 8) & 0xFF;
        int target = realAddress(es, ebx & 0xFFFF);
        byte[] sectorData = new byte[count * 512];

        boolean ok;
        if (write) {
            for (int i = 0; i < sectorData.length; i++) {
                sectorData[i] = (byte) readPhysicalByte((target + i) & a20Mask);
            }
            ok = floppy.writeInt13Sectors(cylinder, head, sector, count, sectorData, 0);
        } else {
            ok = floppy.readInt13Sectors(cylinder, head, sector, count, sectorData, 0);
            if (ok) {
                for (int i = 0; i < sectorData.length; i++) {
                    writePhysicalByte((target + i) & a20Mask, sectorData[i] & 0xFF);
                }
            }
        }

        if (!ok) {
            traceInt13(
                    "FDD AH=%02X fail DL=%02X C=%d H=%d S=%d n=%d ES:BX=%04X:%04X",
                    ah(), edx & 0xFF, cylinder, head, sector, count, es & 0xFFFF, ebx & 0xFFFF);
            return int13Fail(0x04);
        }
        eax = (eax & 0xFFFFFF00) | (count & 0xFF);
        traceInt13(
                "FDD AH=%02X ok DL=%02X C=%d H=%d S=%d n=%d -> %05X sig=%02X%02X",
                ah(),
                edx & 0xFF,
                cylinder,
                head,
                sector,
                count,
                target,
                sectorData.length >= 512 ? sectorData[511] & 0xFF : 0,
                sectorData.length >= 512 ? sectorData[510] & 0xFF : 0);
        return int13Ok();
    }

    private boolean handleFloppyVerify(PC486Floppy floppy) {
        if (floppy == null || !floppy.hasDisk()) {
            return int13Fail(0x80); // drive not ready / timeout (kein Medium)
        }
        int count = eax & 0xFF;
        int sector = ecx & 0x3F;
        int cylinder = ((ecx >>> 8) & 0xFF) | ((ecx & 0xC0) << 2);
        int head = (edx >>> 8) & 0xFF;
        byte[] dummy = new byte[Math.max(1, count) * 512];
        return floppy.readInt13Sectors(cylinder, head, sector, Math.max(1, count), dummy, 0)
                ? int13Ok()
                : int13Fail(0x04);
    }

    private boolean handleFloppyGetParameters(PC486Floppy floppy) {
        int[] geometry = new int[4];
        if (floppy == null || !floppy.getInt13Geometry(geometry)) {
            return int13Fail(0x07);
        }
        int cylinders = geometry[0];
        int heads = geometry[1];
        int sectorsPerTrack = geometry[2];
        int maxCylinder = Math.max(0, cylinders - 1);
        int maxHead = Math.max(0, heads - 1);

        ecx =
                (ecx & 0xFFFF0000)
                        | ((maxCylinder & 0xFF) << 8)
                        | (sectorsPerTrack & 0x3F)
                        | ((maxCylinder >>> 2) & 0xC0);
        edx = (edx & 0xFFFF0000) | ((maxHead & 0xFF) << 8) | 0x01;
        ebx = (ebx & 0xFFFFFF00) | 0x04; // BL = 1.44M/3.5 type; harmless for most BIOSes
        return int13Ok();
    }

    private boolean handleInt13Extensions() {
        switch (ah()) {
            case 0x00:
                return handleInt13Reset();
            case 0x02:
                return handleInt13ReadSectors();
            case 0x03:
                return handleInt13WriteSectors();
            case 0x04:
                return handleInt13VerifySectors();
            case 0x08:
                return handleInt13GetDriveParameters();
            case 0x41:
                return handleInt13ExtensionCheck();
            case 0x42:
                return handleInt13ExtendedRead();
            case 0x43:
                return handleInt13ExtendedWrite();
            case 0x44:
                return handleInt13ExtendedVerify();
            case 0x48:
                return handleInt13ExtendedParameters();
            default:
                return false;
        }
    }

    private boolean handleInt13Reset() {
        int drive = edx & 0xFF;
        PC486Memory pcMemory = pcMemory();
        if (drive < 0x80 || pcMemory == null || !pcMemory.hasInt13HardDisk(drive)) {
            return false;
        }
        return int13Ok();
    }

    private boolean handleInt13ReadSectors() {
        int drive = edx & 0xFF;
        PC486Memory pcMemory = pcMemory();
        int[] geometry = new int[4];
        if (drive < 0x80
                || pcMemory == null
                || !pcMemory.getInt13HardDiskGeometry(drive, geometry)) {
            return false;
        }

        int count = eax & 0xFF;
        if (count == 0) {
            count = 256;
        }
        int sector = ecx & 0x3F;
        int cylinder = ((ecx >>> 8) & 0xFF) | ((ecx & 0xC0) << 2);
        int head = (edx >>> 8) & 0xFF;
        int heads = geometry[1];
        int sectorsPerTrack = geometry[2];
        if (sector < 1
                || sector > sectorsPerTrack
                || head < 0
                || head >= heads
                || cylinder < 0
                || count < 1) {
            traceInt13(
                    "AH=02 fail-param DL=%02X C=%d H=%d S=%d n=%d geom=%d/%d/%d ES:BX=%04X:%04X",
                    drive,
                    cylinder,
                    head,
                    sector,
                    count,
                    geometry[0],
                    heads,
                    sectorsPerTrack,
                    es & 0xFFFF,
                    ebx & 0xFFFF);
            return int13Fail(0x04);
        }

        long lba = (((long) cylinder * heads) + head) * sectorsPerTrack + (sector - 1);
        byte[] sectorData = new byte[count * 512];
        if (!pcMemory.readInt13HardDiskSectors(drive, lba, count, sectorData, 0)) {
            traceInt13(
                    "AH=02 fail-read DL=%02X C=%d H=%d S=%d n=%d LBA=%d ES:BX=%04X:%04X",
                    drive, cylinder, head, sector, count, lba, es & 0xFFFF, ebx & 0xFFFF);
            return int13Fail(0x20);
        }

        int target = realAddress(es, ebx & 0xFFFF);
        for (int i = 0; i < sectorData.length; i++) {
            writeBiosDataByte(target + i, sectorData[i] & 0xFF);
        }
        traceInt13(
                "AH=02 ok DL=%02X C=%d H=%d S=%d n=%d LBA=%d -> %05X geom=%d/%d/%d sig=%02X%02X",
                drive,
                cylinder,
                head,
                sector,
                count,
                lba,
                target,
                geometry[0],
                heads,
                sectorsPerTrack,
                sectorData.length >= 512 ? sectorData[511] & 0xFF : 0,
                sectorData.length >= 512 ? sectorData[510] & 0xFF : 0);
        return int13Ok();
    }

    private boolean handleInt13WriteSectors() {
        int drive = edx & 0xFF;
        PC486Memory pcMemory = pcMemory();
        int[] geometry = new int[4];
        if (drive < 0x80
                || pcMemory == null
                || !pcMemory.getInt13HardDiskGeometry(drive, geometry)) {
            return false;
        }

        int count = eax & 0xFF;
        if (count == 0) {
            count = 256;
        }
        int sector = ecx & 0x3F;
        int cylinder = ((ecx >>> 8) & 0xFF) | ((ecx & 0xC0) << 2);
        int head = (edx >>> 8) & 0xFF;
        int heads = geometry[1];
        int sectorsPerTrack = geometry[2];
        if (sector < 1
                || sector > sectorsPerTrack
                || head < 0
                || head >= heads
                || cylinder < 0
                || count < 1) {
            traceInt13(
                    "AH=03 fail-param DL=%02X C=%d H=%d S=%d n=%d geom=%d/%d/%d ES:BX=%04X:%04X",
                    drive,
                    cylinder,
                    head,
                    sector,
                    count,
                    geometry[0],
                    heads,
                    sectorsPerTrack,
                    es & 0xFFFF,
                    ebx & 0xFFFF);
            return int13Fail(0x04);
        }

        long lba = (((long) cylinder * heads) + head) * sectorsPerTrack + (sector - 1);
        byte[] sectorData = new byte[count * 512];
        int source = realAddress(es, ebx & 0xFFFF);
        for (int i = 0; i < sectorData.length; i++) {
            sectorData[i] = (byte) readBiosDataByte(source + i);
        }
        if (!pcMemory.writeInt13HardDiskSectors(drive, lba, count, sectorData, 0)) {
            traceInt13(
                    "AH=03 fail-write DL=%02X C=%d H=%d S=%d n=%d LBA=%d ES:BX=%04X:%04X",
                    drive, cylinder, head, sector, count, lba, es & 0xFFFF, ebx & 0xFFFF);
            return int13Fail(0x20);
        }

        traceInt13(
                "AH=03 ok DL=%02X C=%d H=%d S=%d n=%d LBA=%d <- %05X geom=%d/%d/%d sig=%02X%02X",
                drive,
                cylinder,
                head,
                sector,
                count,
                lba,
                source,
                geometry[0],
                heads,
                sectorsPerTrack,
                sectorData.length >= 512 ? sectorData[511] & 0xFF : 0,
                sectorData.length >= 512 ? sectorData[510] & 0xFF : 0);
        return int13Ok();
    }

    private boolean handleInt13VerifySectors() {
        int drive = edx & 0xFF;
        PC486Memory pcMemory = pcMemory();
        int[] geometry = new int[4];
        if (drive < 0x80
                || pcMemory == null
                || !pcMemory.getInt13HardDiskGeometry(drive, geometry)) {
            return false;
        }

        int count = eax & 0xFF;
        if (count == 0) {
            count = 256;
        }
        int sector = ecx & 0x3F;
        int cylinder = ((ecx >>> 8) & 0xFF) | ((ecx & 0xC0) << 2);
        int head = (edx >>> 8) & 0xFF;
        int heads = geometry[1];
        int sectorsPerTrack = geometry[2];
        if (sector < 1
                || sector > sectorsPerTrack
                || head < 0
                || head >= heads
                || cylinder < 0
                || count < 1) {
            traceInt13(
                    "AH=04 fail-param DL=%02X C=%d H=%d S=%d n=%d geom=%d/%d/%d",
                    drive, cylinder, head, sector, count, geometry[0], heads, sectorsPerTrack);
            return int13Fail(0x04);
        }

        long lba = (((long) cylinder * heads) + head) * sectorsPerTrack + (sector - 1);
        if (lba < 0 || lba + count > (geometry[3] & 0xFFFFFFFFL)) {
            traceInt13(
                    "AH=04 fail-range DL=%02X C=%d H=%d S=%d n=%d LBA=%d total=%d",
                    drive, cylinder, head, sector, count, lba, geometry[3]);
            return int13Fail(0x04);
        }
        traceInt13(
                "AH=04 ok DL=%02X C=%d H=%d S=%d n=%d LBA=%d",
                drive, cylinder, head, sector, count, lba);
        return int13Ok();
    }

    private boolean handleInt13GetDriveParameters() {
        int drive = edx & 0xFF;
        PC486Memory pcMemory = pcMemory();
        int[] geometry = new int[4];
        if (drive < 0x80
                || pcMemory == null
                || !pcMemory.getInt13HardDiskGeometry(drive, geometry)) {
            return false;
        }

        int cylinders = Math.max(1, Math.min(1024, geometry[0]));
        int heads = Math.max(1, Math.min(256, geometry[1]));
        int sectorsPerTrack = Math.max(1, Math.min(63, geometry[2]));
        int lastCylinder = cylinders - 1;
        int lastHead = heads - 1;

        ecx =
                (ecx & 0xFFFF0000)
                        | ((lastCylinder & 0xFF) << 8)
                        | ((lastCylinder >>> 2) & 0xC0)
                        | (sectorsPerTrack & 0x3F);
        int driveCount = Math.max(1, Math.min(0xFF, pcMemory.getInt13HardDiskCount()));
        edx = (edx & 0xFFFF0000) | ((lastHead & 0xFF) << 8) | driveCount;
        traceInt13(
                "AH=08 ok DL=%02X geom=%d/%d/%d -> CH=%02X CL=%02X DH=%02X count=%d",
                drive,
                cylinders,
                heads,
                sectorsPerTrack,
                (ecx >>> 8) & 0xFF,
                ecx & 0xFF,
                (edx >>> 8) & 0xFF,
                driveCount);
        return int13Ok();
    }

    private boolean handleInt13ExtensionCheck() {
        int drive = edx & 0xFF;
        PC486Memory pcMemory = pcMemory();
        if ((ebx & 0xFFFF) != 0x55AA || pcMemory == null || !pcMemory.hasInt13HardDisk(drive)) {
            return int13Fail(0x01);
        }

        ebx = (ebx & 0xFFFF0000) | 0xAA55;
        ecx = (ecx & 0xFFFF0000) | 0x0005; // Extended access + EDD params
        traceInt13("AH=41 ok DL=%02X", drive);
        return int13Ok(0x30);
    }

    private boolean handleInt13ExtendedRead() {
        int drive = edx & 0xFF;
        PC486Memory pcMemory = pcMemory();
        if (pcMemory == null || !pcMemory.hasInt13HardDisk(drive)) {
            return int13Fail(0x01);
        }

        int dap = realAddress(ds, esi & 0xFFFF);
        int size = readBiosDataByte(dap);
        if (size < 0x10) {
            return int13Fail(0x01);
        }

        int sectors = readRealWord(dap + 2);
        int bufferOffset = readRealWord(dap + 4);
        int bufferSegment = readRealWord(dap + 6);
        long lba = readRealQword(dap + 8);
        if (sectors < 0 || sectors > 127 || lba < 0) {
            return int13Fail(0x01);
        }
        if (sectors == 0) {
            return int13Ok();
        }

        byte[] sectorData = new byte[sectors * 512];
        if (!pcMemory.readInt13HardDiskSectors(drive, lba, sectors, sectorData, 0)) {
            writeRealWord(dap + 2, 0);
            traceInt13(
                    "AH=42 fail-read DL=%02X n=%d LBA=%d DAP=%05X -> %04X:%04X",
                    drive, sectors, lba, dap, bufferSegment, bufferOffset);
            return int13Fail(0x20);
        }

        int target = realAddress(bufferSegment, bufferOffset);
        for (int i = 0; i < sectorData.length; i++) {
            writeBiosDataByte(target + i, sectorData[i] & 0xFF);
        }
        writeRealWord(dap + 2, sectors);
        traceInt13(
                "AH=42 ok DL=%02X n=%d LBA=%d DAP=%05X -> %05X sig=%02X%02X",
                drive,
                sectors,
                lba,
                dap,
                target,
                sectorData.length >= 512 ? sectorData[511] & 0xFF : 0,
                sectorData.length >= 512 ? sectorData[510] & 0xFF : 0);
        return int13Ok();
    }

    private boolean handleInt13ExtendedWrite() {
        int drive = edx & 0xFF;
        PC486Memory pcMemory = pcMemory();
        if (pcMemory == null || !pcMemory.hasInt13HardDisk(drive)) {
            return int13Fail(0x01);
        }

        int dap = realAddress(ds, esi & 0xFFFF);
        int size = readBiosDataByte(dap);
        if (size < 0x10) {
            return int13Fail(0x01);
        }

        int sectors = readRealWord(dap + 2);
        int bufferOffset = readRealWord(dap + 4);
        int bufferSegment = readRealWord(dap + 6);
        long lba = readRealQword(dap + 8);
        if (sectors < 0 || sectors > 127 || lba < 0) {
            return int13Fail(0x01);
        }
        if (sectors == 0) {
            return int13Ok();
        }

        byte[] sectorData = new byte[sectors * 512];
        int source = realAddress(bufferSegment, bufferOffset);
        for (int i = 0; i < sectorData.length; i++) {
            sectorData[i] = (byte) readBiosDataByte(source + i);
        }
        if (!pcMemory.writeInt13HardDiskSectors(drive, lba, sectors, sectorData, 0)) {
            writeRealWord(dap + 2, 0);
            traceInt13(
                    "AH=43 fail-write DL=%02X n=%d LBA=%d DAP=%05X <- %04X:%04X",
                    drive, sectors, lba, dap, bufferSegment, bufferOffset);
            return int13Fail(0x20);
        }

        writeRealWord(dap + 2, sectors);
        traceInt13(
                "AH=43 ok DL=%02X n=%d LBA=%d DAP=%05X <- %05X sig=%02X%02X",
                drive,
                sectors,
                lba,
                dap,
                source,
                sectorData.length >= 512 ? sectorData[511] & 0xFF : 0,
                sectorData.length >= 512 ? sectorData[510] & 0xFF : 0);
        return int13Ok();
    }

    private boolean handleInt13ExtendedVerify() {
        int drive = edx & 0xFF;
        PC486Memory pcMemory = pcMemory();
        if (pcMemory == null || !pcMemory.hasInt13HardDisk(drive)) {
            return int13Fail(0x01);
        }

        int dap = realAddress(ds, esi & 0xFFFF);
        int size = readBiosDataByte(dap);
        if (size < 0x10) {
            return int13Fail(0x01);
        }

        int sectors = readRealWord(dap + 2);
        long lba = readRealQword(dap + 8);
        int total = pcMemory.getInt13HardDiskSectorCount(drive);
        if (sectors < 0 || sectors > 127 || lba < 0 || lba + sectors > (total & 0xFFFFFFFFL)) {
            writeRealWord(dap + 2, 0);
            traceInt13(
                    "AH=44 fail-range DL=%02X n=%d LBA=%d DAP=%05X total=%d",
                    drive, sectors, lba, dap, total);
            return int13Fail(0x04);
        }

        writeRealWord(dap + 2, sectors);
        traceInt13("AH=44 ok DL=%02X n=%d LBA=%d DAP=%05X", drive, sectors, lba, dap);
        return int13Ok();
    }

    private boolean handleInt13ExtendedParameters() {
        int drive = edx & 0xFF;
        PC486Memory pcMemory = pcMemory();
        int[] geometry = new int[4];
        if (pcMemory == null || !pcMemory.getInt13HardDiskGeometry(drive, geometry)) {
            return int13Fail(0x01);
        }

        int buffer = realAddress(ds, esi & 0xFFFF);
        int requestedSize = readRealWord(buffer);
        if (requestedSize < 0x1A) {
            return int13Fail(0x01);
        }

        int returnedSize = Math.min(requestedSize, 0x1E);
        writeRealWord(buffer, returnedSize);
        writeRealWord(buffer + 2, 0x0000);
        writeRealDword(buffer + 4, geometry[0]);
        writeRealDword(buffer + 8, geometry[1]);
        writeRealDword(buffer + 12, geometry[2]);
        writeRealQword(buffer + 16, geometry[3] & 0xFFFFFFFFL);
        writeRealWord(buffer + 24, 512);
        if (requestedSize >= 0x1E) {
            writeRealDword(buffer + 26, 0xFFFFFFFF);
        }
        traceInt13(
                "AH=48 ok DL=%02X size=%d geom=%d/%d/%d total=%d",
                drive, returnedSize, geometry[0], geometry[1], geometry[2], geometry[3]);
        return int13Ok();
    }

    private void traceInt13(String format, Object... args) {
        if (!TRACE_INT13 || int13TraceCount >= TRACE_INT13_LIMIT) {
            return;
        }
        int13TraceCount++;
        System.out.printf("[INT13] " + format + "%n", args);
    }

    private PC486Memory pcMemory() {
        return memory instanceof PC486Memory ? (PC486Memory) memory : null;
    }

    private int realAddress(int segment, int offset) {
        int linear = ((segment & 0xFFFF) << 4) + (offset & 0xFFFF);
        return (eflags & FLAG_VM) != 0 ? linear : linear & a20Mask;
    }

    private int readRealWord(int address) {
        return readBiosDataByte(address) | (readBiosDataByte(address + 1) << 8);
    }

    private long readRealQword(int address) {
        long value = 0;
        for (int i = 7; i >= 0; i--) {
            value = (value << 8) | readBiosDataByte(address + i);
        }
        return value;
    }

    private void writeRealByte(int address, int value) {
        writeBiosDataByte(address, value & 0xFF);
    }

    private void writeAscii(int address, String text) {
        for (int i = 0; i < text.length(); i++) {
            writeRealByte(address + i, text.charAt(i));
        }
    }

    private void writeRealWord(int address, int value) {
        writeBiosDataByte(address, value & 0xFF);
        writeBiosDataByte(address + 1, (value >>> 8) & 0xFF);
    }

    private void writeRealDword(int address, int value) {
        for (int i = 0; i < 4; i++) {
            writeBiosDataByte(address + i, (value >>> (i * 8)) & 0xFF);
        }
    }

    private void writeRealQword(int address, long value) {
        for (int i = 0; i < 8; i++) {
            writeBiosDataByte(address + i, (int) ((value >>> (i * 8)) & 0xFF));
        }
    }

    private boolean int13Ok() {
        return int13Ok(0x00);
    }

    private boolean int13Ok(int ahValue) {
        setAH(ahValue);
        setCF(false);
        cycle();
        return true;
    }

    private boolean int13Fail(int status) {
        setAH(status);
        setCF(true);
        cycle();
        return true;
    }

    private int readBiosDataByte(int linear) {
        return readPhysicalByte(
                (eflags & FLAG_VM) != 0 ? translateAddress(linear) : linear & a20Mask);
    }

    private void writeBiosDataByte(int linear, int value) {
        writePhysicalByte(
                (eflags & FLAG_VM) != 0 ? translateAddressWrite(linear) : linear & a20Mask, value);
    }

    private boolean handlePs2MouseBios() {
        if (mouse == null) {
            return ps2Fail(0x86);
        }

        switch (al()) {
            case 0x00:
                if (bh() == 0x00) {
                    mouse.biosSetDataReporting(false);
                    return ps2Ok();
                }
                if (bh() == 0x01) {
                    mouse.biosSetDataReporting(true);
                    return ps2Ok();
                }
                return ps2Fail(0x02);

            case 0x01:
                mouse.biosResetPs2();
                setBH(0xAA); // BAT OK
                setBL(mouse.biosGetDeviceId()); // Device ID (00 = Standard PS/2 Mouse)
                return ps2Ok();

            case 0x02:
                mouse.biosSetSampleRate(bh());
                return ps2Ok();

            case 0x03:
                mouse.biosSetResolution(bh());
                return ps2Ok();

            case 0x04:
                setBH(mouse.biosGetDeviceId());
                return ps2Ok();

            case 0x05:
                mouse.biosInitialize(bh());
                return ps2Ok();

            case 0x06:
                return handlePs2ExtendedCommand();

            case 0x07:
                mouse.biosSetHandler(es, ebx & 0xFFFF);
                return ps2Ok();

            default:
                return ps2Fail(0x01);
        }
    }

    private boolean handlePs2ExtendedCommand() {
        switch (bh()) {
            case 0x00:
                mouse.biosSetScaling(false);
                return ps2Ok();

            case 0x01:
                mouse.biosSetScaling(true);
                return ps2Ok();

            case 0x02:
                mouse.biosSetStreamMode();
                return ps2Ok();

            case 0x03:
                mouse.biosSetRemoteMode();
                return ps2Ok();

            case 0x04:
                setBH(mouse.biosGetStatus());
                return ps2Ok();

            default:
                return ps2Ok();
        }
    }

    private boolean ps2Ok() {
        setAH(0x00);
        setCF(false);
        cycle();
        return true;
    }

    private boolean ps2Fail(int status) {
        setAH(status);
        setCF(true);
        cycle();
        return true;
    }

    private int ah() {
        return (eax >>> 8) & 0xFF;
    }

    private int al() {
        return eax & 0xFF;
    }

    private int bh() {
        return (ebx >>> 8) & 0xFF;
    }

    private void setAH(int value) {
        eax = (eax & 0xFFFF00FF) | ((value & 0xFF) << 8);
    }

    private void setBH(int value) {
        ebx = (ebx & 0xFFFF00FF) | ((value & 0xFF) << 8);
    }

    private void setBL(int value) {
        ebx = (ebx & 0xFFFFFF00) | (value & 0xFF);
    }
}
