/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Opt-in DX/DX2 timing prototype.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

/** Opt-in DX/DX2 timing prototype. It is not a cycle-exact electrical model. */
final class PC486TimedCPU extends PC486CPU {
    // Off by default. The disabled path delegates to the original CPU core,
    // including its instruction fetch clocks and runtime device adjustment.
    private transient boolean experimentalEnabled =
            Boolean.getBoolean("jemu.pc486.experimentalTiming");
    private static final int[] GROUP3_BYTE = {13, 14, 16, 19};
    private static final int[] GROUP3_WORD = {21, 22, 24, 27};
    private static final int[] GROUP3_DWORD = {21, 38, 40, 43};
    private final PC486CacheTiming cache =
            new PC486CacheTiming(
                    "DX2".equalsIgnoreCase(System.getProperty("jemu.pc486.timingModel", "DX"))
                            ? 2
                            : 1,
                    Integer.getInteger("jemu.pc486.dramWaitStates", 2));
    private int fetchDepth, memoryDepth;
    private boolean readingExtended;
    private int extended;
    private long timingStalls;
    private int prefetchedDword = -1;

    PC486TimedCPU(long clock) {
        super(clock);
    }

    PC486CacheTiming cacheTiming() {
        return cache;
    }

    boolean isExperimentalEnabled() {
        return experimentalEnabled;
    }

    void setExperimentalEnabled(boolean enabled) {
        experimentalEnabled = enabled;
    }

    String timingDescription() {
        return "Intel 486"
                + (cache.multiplier() == 2 ? "DX2-S" : "DX")
                + " timing (experimental), bus "
                + String.format(
                        java.util.Locale.ROOT,
                        "%.2f",
                        getCyclesPerSecond() / (1000000.0 * cache.multiplier()))
                + " MHz";
    }

    @Override
    protected boolean supportsBlockDecoder() {
        return !experimentalEnabled;
    }

    @Override
    protected boolean usesLegacyTickAdjustment() {
        return !experimentalEnabled;
    }

    @Override
    int getActiveExtraDeviceTicksForDebug() {
        return experimentalEnabled ? 0 : super.getActiveExtraDeviceTicksForDebug();
    }

    @Override
    boolean isRuntimeDeviceTickTiming() {
        return experimentalEnabled || super.isRuntimeDeviceTickTiming();
    }

    @Override
    public void reset() {
        super.reset();
        if (!experimentalEnabled) return;
        if (cache != null) cache.invalidate();
        boolean dx2 =
                cache != null
                        ? cache.multiplier() == 2
                        : "DX2"
                                .equalsIgnoreCase(
                                        System.getProperty("jemu.pc486.timingModel", "DX"));
        edx = dx2 ? 0x435 : (getCyclesPerSecond() >= 50000000L ? 0x411 : 0x404);
        fetchDepth = memoryDepth = 0;
        timingStalls = 0;
        prefetchedDword = -1;
        readingExtended = false;
    }

    @Override
    public void cycle() {
        // Bytes supplied by the prefetch/cache path are not independent CPU
        // execution clocks. Cache misses are charged explicitly below.
        if (!experimentalEnabled || fetchDepth == 0) super.cycle();
    }

    private void stall(int count) {
        if (count <= 0) return;
        timingStalls += count;
        // No instruction can execute during a wait. Use the existing device
        // batcher, which still splits at every peripheral/frame boundary.
        // Dispatching each wait clock separately is costly for MUL/FPU and
        // cache misses and can make real-time audio underrun on the host.
        if (cycleDevice instanceof PC486) {
            cycles += count;
            ((PC486) cycleDevice).tickDevices(count);
        } else {
            for (int i = 0; i < count; i++) super.cycle();
        }
    }

    private void minimum(long before, int clocks) {
        long elapsed = getCycles() - timingStalls - before;
        if (elapsed >= 0) stall((int) Math.max(0, clocks - elapsed));
    }

    private void access(int linear, int length, boolean write) {
        access(linear, length, write, false);
    }

    private void access(int linear, int length, boolean write, boolean instruction) {
        if (cache == null) return;
        if (!instruction && (linear & 3) + length > 4) stall(3);
        while (length > 0) {
            int physical = write ? translateAddressWrite(linear) : translateAddress(linear);
            int bytes = Math.min(length, 16 - (physical & 15));
            // Translation is required again only at a physical line boundary.
            accessPhysical(physical, bytes, write, instruction);
            linear += bytes;
            length -= bytes;
        }
    }

    private void accessPhysical(int physical, int length, boolean write, boolean instruction) {
        while (length > 0) {
            int bytes = Math.min(length, 16 - (physical & 15));
            boolean enabled =
                    (cr0 & 0x40000000) == 0
                            && memory instanceof PC486Memory
                            && ((PC486Memory) memory).isTimingCacheable(physical);
            if (!enabled || write) bytes = Math.min(bytes, 4 - (physical & 3));
            if (!instruction || enabled || prefetchedDword != (physical & ~3)) {
                stall(cache.access(physical, write, enabled, getCycles()));
                if (instruction && !enabled) prefetchedDword = physical & ~3;
            }
            physical += bytes;
            length -= bytes;
        }
    }

    private void fetchAccess(int linear, int offset, int length) {
        int first = defaultOperandSize32 ? length : Math.min(length, 0x10000 - (offset & 65535));
        access(linear, first, false, true);
        if (first < length) access(linear - offset, length - first, false, true);
    }

    @Override
    protected int fetchByte() {
        if (!experimentalEnabled) return super.fetchByte();
        if (fetchDepth == 0) {
            int physical = translateAddress(csBase + eip);
            int value = memory.readByte(physical) & 255;
            eip++;
            if (!defaultOperandSize32) eip &= 65535;
            accessPhysical(physical, 1, false, true);
            if (readingExtended) {
                extended = value;
                readingExtended = false;
            }
            return value;
        }
        int at = csBase + eip;
        boolean outer = fetchDepth++ == 0;
        int value;
        try {
            value = super.fetchByte();
        } finally {
            fetchDepth--;
        }
        if (outer) access(at, 1, false, true);
        if (readingExtended) {
            extended = value;
            readingExtended = false;
        }
        return value;
    }

    @Override
    protected int fetchWord() {
        if (!experimentalEnabled) return super.fetchWord();
        if (fetchDepth == 0
                && a20Enabled
                && (defaultOperandSize32 || eip <= 0xfffe)
                && ((csBase + eip) & 4095) <= 4094) {
            int physical = translateAddress(csBase + eip);
            int value = memory.readMemoryWord(physical) & 65535;
            eip += 2;
            if (!defaultOperandSize32) eip &= 65535;
            accessPhysical(physical, 2, false, true);
            return value;
        }
        int at = csBase + eip;
        int offset = eip;
        boolean outer = fetchDepth++ == 0;
        int value;
        try {
            value = super.fetchWord();
        } finally {
            fetchDepth--;
        }
        if (outer) fetchAccess(at, offset, 2);
        return value;
    }

    @Override
    protected int fetchDword() {
        if (!experimentalEnabled) return super.fetchDword();
        if (fetchDepth == 0
                && a20Enabled
                && (defaultOperandSize32 || eip <= 0xfffc)
                && ((csBase + eip) & 4095) <= 4092) {
            int physical = translateAddress(csBase + eip);
            int value = memory.readMemoryDword(physical);
            eip += 4;
            if (!defaultOperandSize32) eip &= 65535;
            accessPhysical(physical, 4, false, true);
            return value;
        }
        int at = csBase + eip;
        int offset = eip;
        boolean outer = fetchDepth++ == 0;
        int value;
        try {
            value = super.fetchDword();
        } finally {
            fetchDepth--;
        }
        if (outer) fetchAccess(at, offset, 4);
        return value;
    }

    @Override
    protected int readMem8(int seg, int offset) {
        if (!experimentalEnabled) return super.readMem8(seg, offset);
        int v = super.readMem8(seg, offset);
        if (memoryDepth == 0) access(linearAddress(seg, offset), 1, false);
        return v;
    }

    @Override
    protected int readMem16(int seg, int offset) {
        if (!experimentalEnabled) return super.readMem16(seg, offset);
        boolean outer = memoryDepth++ == 0;
        int v;
        try {
            v = super.readMem16(seg, offset);
        } finally {
            memoryDepth--;
        }
        if (outer) access(linearAddress(seg, offset), 2, false);
        return v;
    }

    @Override
    protected int readMem32(int seg, int offset) {
        if (!experimentalEnabled) return super.readMem32(seg, offset);
        boolean outer = memoryDepth++ == 0;
        int v;
        try {
            v = super.readMem32(seg, offset);
        } finally {
            memoryDepth--;
        }
        if (outer) access(linearAddress(seg, offset), 4, false);
        return v;
    }

    @Override
    protected void writeMem8(int seg, int offset, int value) {
        if (!experimentalEnabled) {
            super.writeMem8(seg, offset, value);
            return;
        }
        super.writeMem8(seg, offset, value);
        if (memoryDepth == 0) access(linearAddress(seg, offset), 1, true);
    }

    @Override
    protected void writeMem16(int seg, int offset, int value) {
        if (!experimentalEnabled) {
            super.writeMem16(seg, offset, value);
            return;
        }
        boolean outer = memoryDepth++ == 0;
        try {
            super.writeMem16(seg, offset, value);
        } finally {
            memoryDepth--;
        }
        if (outer) access(linearAddress(seg, offset), 2, true);
    }

    @Override
    protected void writeMem32(int seg, int offset, int value) {
        if (!experimentalEnabled) {
            super.writeMem32(seg, offset, value);
            return;
        }
        boolean outer = memoryDepth++ == 0;
        try {
            super.writeMem32(seg, offset, value);
        } finally {
            memoryDepth--;
        }
        if (outer) access(linearAddress(seg, offset), 4, true);
    }

    @Override
    protected void jccShort(boolean taken) {
        if (!experimentalEnabled) {
            super.jccShort(taken);
            return;
        }
        long before = getCycles() - timingStalls;
        super.jccShort(taken);
        minimum(before, taken ? 3 : 1);
        if (taken) prefetchedDword = -1;
    }

    @Override
    protected void jccNear(boolean taken) {
        if (!experimentalEnabled) {
            super.jccNear(taken);
            return;
        }
        long before = getCycles() - timingStalls;
        super.jccNear(taken);
        minimum(before, taken ? 3 : 1);
        if (taken) prefetchedDword = -1;
    }

    @Override
    protected void executeTwoByteOpcode() {
        if (!experimentalEnabled) {
            super.executeTwoByteOpcode();
            return;
        }
        int oldCr0 = cr0;
        long before = getCycles() - timingStalls;
        readingExtended = true;
        try {
            super.executeTwoByteOpcode();
        } finally {
            readingExtended = false;
        }
        if (extended == 8 || extended == 9 || ((oldCr0 ^ cr0) & 0x60000000) != 0) {
            cache.invalidate();
            prefetchedDword = -1;
        }
        if (extended == 0xaf) minimum(before, operandSize32 ? 38 : 22);
    }

    @Override
    protected void executeOpcode(int opcode) {
        if (!experimentalEnabled) {
            super.executeOpcode(opcode);
            return;
        }
        long before = getCycles() - timingStalls;
        boolean pm = inProtectedMode, vm = (eflags & FLAG_VM) != 0;
        if (cache.multiplier() == 1) eflags &= ~FLAG_ID;
        super.executeOpcode(opcode);
        if (cache.multiplier() == 1) eflags &= ~FLAG_ID;
        int clocks = 1;
        switch (opcode) {
            case 0xf6:
            case 0xf7:
                if (modrmReg >= 4) {
                    int[] table =
                            opcode == 0xf6
                                    ? GROUP3_BYTE
                                    : operandSize32 ? GROUP3_DWORD : GROUP3_WORD;
                    clocks = table[modrmReg - 4];
                }
                break;
            case 0x69:
            case 0x6b:
                clocks = operandSize32 ? (opcode == 0x69 ? 25 : 20) : (modrmMod == 3 ? 14 : 17);
                break;
            case 0xe8:
            case 0xe9:
            case 0xeb:
                clocks = 3;
                break;
            case 0xc2:
            case 0xc3:
                clocks = 5;
                break;
            case 0x9a:
                clocks = pm ? 20 : 18;
                break;
            case 0xea:
                clocks = pm ? 19 : 17;
                break;
            case 0xca:
            case 0xcb:
                clocks = pm ? 17 : 13;
                break;
            case 0xcd:
                clocks = vm ? 82 : pm ? 44 : 26;
                break;
            case 0xcf:
                clocks = vm ? 36 : pm ? 20 : 15;
                break;
            case 0xe4:
            case 0xe5:
            case 0xec:
            case 0xed:
            case 0xe6:
            case 0xe7:
            case 0xee:
            case 0xef:
                clocks = 8 + 2 * cache.multiplier();
                break;
            default:
                break;
        }
        minimum(before, clocks);
        if (opcode == 0xe8
                || opcode == 0xe9
                || opcode == 0xeb
                || opcode == 0xea
                || opcode == 0x9a
                || opcode == 0xc2
                || opcode == 0xc3
                || opcode == 0xca
                || opcode == 0xcb
                || opcode == 0xcf
                || opcode == 0xcd) prefetchedDword = -1;
    }

    @Override
    protected void executeFPUOpcode(int opcode) {
        if (!experimentalEnabled) {
            super.executeFPUOpcode(opcode);
            return;
        }
        long before = getCycles() - timingStalls;
        super.executeFPUOpcode(opcode);
        int clocks = 1;
        if (opcode == 0xd8 || opcode == 0xdc || (opcode == 0xde && modrmMod == 3)) {
            switch (modrmReg) {
                case 0:
                case 4:
                case 5:
                    clocks = 14;
                    break;
                case 1:
                    clocks = modrmMod == 3 ? 16 : opcode == 0xd8 ? 11 : 14;
                    break;
                case 2:
                case 3:
                    clocks = 4;
                    break;
                case 6:
                case 7:
                    clocks = 73;
                    break;
                default:
                    break;
            }
        } else if (opcode == 0xd9 && modrmMod == 3 && modrmReg == 7) {
            if (modrmRM == 2) clocks = 85; // FSQRT
            if (modrmRM == 6 || modrmRM == 7) clocks = 305; // FSIN / FCOS
        }
        minimum(before, clocks);
    }

    @Override
    protected void opCPUID() {
        if (!experimentalEnabled) {
            super.opCPUID();
            return;
        }
        if (cache.multiplier() == 1) {
            rejectUnsupportedInstruction();
            return;
        }
        int leaf = eax;
        super.opCPUID();
        if (leaf == 1) eax = 0x435;
    }
}
