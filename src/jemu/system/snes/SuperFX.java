/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Java port of jgenesis' GraphicsSupportUnit (SuperFX/GSU).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.snes;

/** Java port of jgenesis' GraphicsSupportUnit (SuperFX/GSU). */
public final class SuperFX implements SuperFXBackend {
    private static final int FLAG_Z = 0x02;
    private static final int FLAG_C = 0x04;
    private static final int FLAG_S = 0x08;
    private static final int FLAG_V = 0x10;
    private static final int FLAG_G = 0x20;
    private static final int FLAG_R = 0x40;
    private static final int FLAG_ALT1 = 0x0100;
    private static final int FLAG_ALT2 = 0x0200;
    private static final int FLAG_B = 0x1000;
    private static final int FLAG_IRQ = 0x8000;

    private static final int VERSION = 0x04;
    private static final int CACHE_SIZE = 512;

    private final int[] r = new int[16];
    private final byte[] cache = new byte[CACHE_SIZE];
    private final boolean[] cacheValid = new boolean[32];

    private byte[] rom = new byte[0];
    private byte[] ram = new byte[0];
    private int romMask;
    private int ramMask;

    private int rLatch;
    private int pbr;
    private int rombr;
    private int cbr;
    private int sfr;
    private int cfgr;
    private int scbr;
    private int scmr;
    private int clsr;
    private int screenConfig;
    private int sreg;
    private int dreg;
    private int opcodeBuffer = 0x01;
    private int romBuffer;
    private int romBufferWaitCycles;
    private int ramBufferWaitCycles;
    // Remaining GSU clocks before the next instruction may start.  Unlike a
    // scanline-sized burst, this preserves partially elapsed instructions.
    private int waitCycles;
    private boolean romPointerChanged;
    private boolean ramBufferWritten;
    private int por;
    private int color;
    private boolean justJumped;
    // STOP takes effect after one already-prefetched instruction, matching
    // the GSU's documented StopExecuted -> StopPending pipeline.
    private int stopState;
    private int instructionAccessCycles = 1;
    private boolean instructionFromCache;
    // Cache-fill cost caused by a write to R15 during the instruction that
    // is currently executing.  JGenesis returns this from write_register;
    // keeping it here avoids losing it in the Java void-style register API.
    private int registerWriteCycles;
    private int lastRamAddress;
    private final int[] pixelBuffer = new int[8];
    private int pixelValidMask;
    private int pixelTile = -1;
    private int pixelRow = -1;
    private int pixelCoarseX = -1;
    private int pixelY = -1;
    private boolean pixelDirty;
    // The Super FX has a two-stage pixel pipeline.  Flushing the primary
    // buffer writes G-RAM immediately, but keeps the secondary buffer busy
    // for a number of GSU cycles.  RPIX and a subsequent partial flush must
    // observe that outstanding time.
    private int pixelFlushCycles;
    private boolean pixelJustFlushed;
    private boolean debug;

    public SuperFX(SNES snes, SNESMemory memory) {
        reset();
    }

    @Override
    public void setROM(byte[] rom, int size) {
        this.rom = rom == null ? new byte[0] : rom;
        romMask = maskFor(size);
    }

    @Override
    public void setRAMSize(int size) {
        ram = new byte[Math.max(0, size)];
        ramMask = maskFor(ram.length);
    }

    @Override
    public void reset() {
        for (int i = 0; i < r.length; i++) r[i] = 0;
        for (int i = 0; i < cache.length; i++) cache[i] = 0;
        for (int i = 0; i < cacheValid.length; i++) cacheValid[i] = false;
        rLatch = pbr = rombr = cbr = sfr = cfgr = scbr = scmr = clsr = screenConfig = 0;
        sreg = dreg = 0;
        opcodeBuffer = 0x01;
        romBuffer = romBufferWaitCycles = ramBufferWaitCycles = por = color = 0;
        waitCycles = 0;
        registerWriteCycles = 0;
        romPointerChanged = ramBufferWritten = false;
        justJumped = pixelDirty = pixelJustFlushed = false;
        pixelFlushCycles = 0;
        stopState = 0;
        pixelValidMask = 0;
        pixelTile = pixelRow = pixelCoarseX = pixelY = -1;
    }

    @Override
    public int readRegister(int address) {
        int offset = address & 0x3F;
        if (isRunning() && offset != 0x30 && offset != 0x31 && offset != 0x3B) return 0;
        if (offset <= 0x1F) return readWordPort(r[(offset >>> 1) & 0xF], offset);
        switch (offset) {
            case 0x20:
            case 0x30:
                return (sfr & 0xBF) | (romBufferWaitCycles != 0 ? FLAG_R : 0);
            case 0x21:
            case 0x31:
                {
                    int value = (sfr >>> 8) & 0xFF;
                    sfr &= ~FLAG_IRQ;
                    return value;
                }
            case 0x24:
            case 0x34:
                return pbr;
            case 0x26:
            case 0x36:
                return rombr;
            case 0x2B:
            case 0x3B:
                return VERSION;
            case 0x2E:
            case 0x3E:
                return (cbr >>> 8) & 0xFF;
            case 0x2F:
            case 0x3F:
                return cbr & 0xFF;
            default:
                return 0;
        }
    }

    @Override
    public void writeRegister(int address, int value) {
        value &= 0xFF;
        int raw = address & 0xFFFF;
        // jgenesis accepts writes only at the physical $3000 port block.
        if (raw > 0x3F && (raw < 0x3000 || raw > 0x303F)) return;
        int offset = raw & 0x3F;
        if (isRunning() && offset != 0x30 && offset != 0x3A) return;

        if (offset <= 0x1F) {
            if ((offset & 1) == 0) rLatch = value;
            else {
                int index = offset >>> 1;
                r[index] = rLatch | (value << 8);
                if (index == 15) start();
            }
            return;
        }
        switch (offset) {
            case 0x30:
                writeSfr(value);
                return;
            case 0x34:
                pbr = value;
                return;
            case 0x37:
                cfgr = value;
                return;
            case 0x38:
                scbr = value;
                return;
            case 0x39:
                clsr = value & 1;
                return;
            case 0x3A:
                scmr = value;
                if (!isRunning()) screenConfig = value;
                return;
            default:
                return;
        }
    }

    @Override
    public int readCodeCache(int address) {
        if (isRunning()) return -1;
        return cache[mapCodeCacheAddress(address)] & 0xFF;
    }

    @Override
    public void writeCodeCache(int address, int value) {
        if (!isRunning()) {
            int cacheAddress = mapCodeCacheAddress(address);
            cache[cacheAddress] = (byte) value;
            // Hardware exposes a cache line only after its final byte was
            // written; this is how the SNES uploads GSU code safely.
            if ((cacheAddress & 0x0F) == 0x0F) cacheValid[cacheAddress >>> 4] = true;
        }
    }

    @Override
    public int cpuReadROM(int address) {
        if (!romAccessByGsu()) return readRom(address);
        switch (address & 0xF) {
            case 0x04:
                return 0x04;
            case 0x05:
                return 0x01;
            case 0x06:
                return 0x00;
            case 0x07:
                return 0x01;
            case 0x08:
                return 0x00;
            case 0x09:
                return 0x01;
            case 0x0A:
                return 0x08;
            case 0x0B:
                return 0x01;
            case 0x0E:
                return 0x0C;
            case 0x0F:
                return 0x01;
            default:
                return -1;
        }
    }

    @Override
    public int cpuReadRAM(int address) {
        return ramAccessByGsu() ? -1 : readRam(address);
    }

    @Override
    public void cpuWriteRAM(int address, int value) {
        if (!ramAccessByGsu() && ram.length != 0) ram[address & ramMask] = (byte) value;
    }

    @Override
    public void run(int cycles) {
        int remaining = cycles;
        while (remaining > 0 && isRunning()) {
            int used = executeInstruction();
            remaining -= Math.max(1, used);
        }
    }

    @Override
    public void tick(int masterCycles) {
        if (!isRunning()) {
            waitCycles = 0;
            return;
        }

        int divider = (clsr & 1) == 0 ? 2 : 1;
        // JGenesis deliberately performs this division independently for
        // every master-clock slice.  A slow (MCLK/2) GSU therefore loses an
        // odd master cycle at the end of a slice; carrying it into the next
        // slice subtly overclocks Mario Chip 1 and changes CPU/GSU hand-offs.
        int gsuCycles = Math.max(0, masterCycles) / divider;

        // This is the same wait-cycle model used by JGenesis: an instruction
        // starts only once enough GSU clocks have elapsed, and any remainder
        // carries into the following CPU/PPU time slice.
        while (gsuCycles >= waitCycles) {
            gsuCycles -= waitCycles;
            waitCycles = executeInstruction();
            if (!isRunning()) {
                waitCycles = 0;
                return;
            }
        }
        waitCycles -= gsuCycles;
    }

    @Override
    public boolean isRunning() {
        return (sfr & FLAG_G) != 0;
    }

    @Override
    public boolean getIRQ() {
        return (cfgr & 0x80) == 0 && (sfr & FLAG_IRQ) != 0;
    }

    @Override
    public int getClsr() {
        return clsr;
    }

    @Override
    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    @Override
    public String getStateString() {
        return String.format(
                "SFX(JGen) PC=$%04X PBR=$%02X SFR=$%04X [%s] CBR=$%04X SCMR=$%02X CFG=$%02X",
                r[15], pbr, sfr, isRunning() ? "RUN" : "STOP", cbr, scmr, screenConfig);
    }

    private void start() {
        sfr |= FLAG_G;
        justJumped = true;
        waitCycles = 0;
        if (debug) System.out.printf("SuperFX(jgenesis): GO PC=$%04X PBR=$%02X%n", r[15], pbr);
    }

    private void writeSfr(int value) {
        boolean wasRunning = isRunning();
        int flags = value & (FLAG_Z | FLAG_C | FLAG_S | FLAG_V | FLAG_G);
        sfr = (sfr & 0xFF00) | flags;
        if ((flags & FLAG_G) == 0) {
            cbr = 0;
            for (int i = 0; i < cacheValid.length; i++) cacheValid[i] = false;
        } else if (!wasRunning) {
            // Starting through SFR (rather than a write to R15) has the same
            // pipeline/cache refill requirement as a direct PC start.
            justJumped = true;
            waitCycles = 0;
        }
    }

    /* --------------------------------------------------------------------- */
    /* jgenesis GSU execution core                                           */
    /* --------------------------------------------------------------------- */

    private int executeInstruction() {
        int opcode = opcodeBuffer;
        // Several opcode encodings are selected by ALT1/ALT2.  The opcode
        // itself clears those flags, so retain their value for its timing
        // calculation.  Looking at SFR after executeOpcode() turns LDB into
        // LDW (and LM/SMS/SM into the wrong family) for timing purposes.
        int opcodeAlt = (sfr >>> 8) & 3;
        // jgenesis deliberately derives the timing/bus type from the byte
        // about to be fetched into the pipeline, not from opcodeBuffer.
        int fetchPc = r[15] & 0xFFFF;
        instructionFromCache = cacheContains(fetchPc);
        instructionAccessCycles = instructionFromCache ? 1 : memoryAccessCycles();

        // SCMR gives each cartridge bus either to the SNES or to the GSU.
        // Match JGenesis' GSU wait exactly: an opcode fetch or an operation
        // using a bus that belongs to the SNES consumes one GSU cycle but
        // must not advance the pipeline or alter G-RAM.
        if (!instructionFromCache && bankIsRom(pbr) && !romAccessByGsu()) return 1;
        if (!instructionFromCache && bankIsRam(pbr) && !ramAccessByGsu()) return 1;
        if (isRamAccessOpcode(opcode) && !ramAccessByGsu()) return 1;
        if (isRomAccessOpcode(opcode) && !romAccessByGsu()) return 1;

        int cycles = 0;
        if (justJumped) {
            justJumped = false;
            // A jump refills the portion of the current 16-byte cache line
            // that precedes the new PC.  These are real GSU memory cycles;
            // omitting them lets Star Fox' CPU/GSU hand-off run ahead of the
            // reference timing.
            cycles += fillCacheToPc(r[15]);
        }

        // The ROM/RAM read buffers stall *before* the next instruction is
        // executed.  This order matters when that instruction writes R14:
        // doing it afterwards consumes the newly scheduled ROM-buffer refill
        // instead of the outstanding one.  Star Fox uses precisely that
        // GETB/TO-R14 sequence while decoding its object data.
        if (!instructionFromCache && bankIsRom(pbr) && romBufferWaitCycles != 0) {
            cycles += romBufferWaitCycles;
            romBufferWaitCycles = 0;
        }
        if (!instructionFromCache && bankIsRam(pbr) && ramBufferWaitCycles != 0) {
            cycles += ramBufferWaitCycles;
            ramBufferWaitCycles = 0;
        }

        registerWriteCycles = 0;
        fetchOpcode();
        cycles += executeOpcode(opcode);
        cycles += registerWriteCycles;

        // All internal GSU pipelines run on the *instruction's effective*
        // duration, not merely on the cycles explicitly consumed by its
        // Java implementation.  Most opcode helpers return their functional
        // work only; referenceMinimumCycles supplies the hardware execution
        // time.  Previously that minimum was returned to the outer scheduler
        // but the ROM/RAM and pixel-buffer pipelines were advanced with the
        // shorter value.  PLOT-heavy software could then start the next row
        // while the preceding flush was still in flight, producing persistent
        // 8x8/block artefacts even though the surrounding 3D geometry was
        // correct.
        cycles = Math.max(cycles, referenceMinimumCycles(opcode, opcodeAlt));
        boolean stopNow = stopState != 0;
        if (opcode == 0x00) stopState = 1;
        if (stopNow) {
            sfr &= ~FLAG_G;
            sfr |= FLAG_IRQ;
            opcodeBuffer = 0x01;
            r[15] = (r[15] - 1) & 0xFFFF;
            stopState = 0;
        }
        if (romPointerChanged) romPointerChanged = false;
        else if (romBufferWaitCycles != 0)
            romBufferWaitCycles = Math.max(0, romBufferWaitCycles - cycles);
        if (ramBufferWritten) ramBufferWritten = false;
        else if (ramBufferWaitCycles != 0)
            ramBufferWaitCycles = Math.max(0, ramBufferWaitCycles - cycles);
        tickPixelPipeline(cycles);
        return cycles;
    }

    private void fetchOpcode() {
        int pc = r[15] & 0xFFFF;
        int cacheOffset = (pc - cbr) & 0xFFFF;
        if (cacheOffset < CACHE_SIZE && cacheValid[cacheOffset >>> 4]) {
            opcodeBuffer = cache[cacheOffset] & 0xFF;
        } else {
            opcodeBuffer = readGsuMemory(pbr, pc);
            if (cacheOffset < CACHE_SIZE) {
                cache[cacheOffset] = (byte) opcodeBuffer;
                if ((cacheOffset & 0x0F) == 0x0F) cacheValid[cacheOffset >>> 4] = true;
            }
        }
        r[15] = (pc + 1) & 0xFFFF;
    }

    private boolean cacheContains(int pc) {
        int offset = (pc - cbr) & 0xFFFF;
        return offset < CACHE_SIZE && cacheValid[offset >>> 4];
    }

    private static boolean bankIsRom(int bank) {
        int b = bank & 0x7F;
        return b <= 0x5F;
    }

    private static boolean bankIsRam(int bank) {
        int b = bank & 0x7F;
        return b == 0x70 || b == 0x71;
    }

    private int memoryAccessCycles() {
        return (clsr & 1) == 0 ? 3 : 5;
    }

    private boolean isRomAccessOpcode(int op) {
        return op == 0xDF || op == 0xEF;
    }

    private boolean isRamAccessOpcode(int op) {
        int alt = (sfr >>> 8) & 3;
        return (op >= 0x30 && op <= 0x3B)
                || (op >= 0x40 && op <= 0x4B)
                || op == 0x90
                || (alt != 0 && ((op >= 0xA0 && op <= 0xAF) || op >= 0xF0));
    }
    /* Minimum execution time from the corresponding JGenesis instruction tables. */
    private int referenceMinimumCycles(int op, int opcodeAlt) {
        int access = instructionAccessCycles;
        boolean ramCode = !instructionFromCache && bankIsRam(pbr);
        boolean fast = (clsr & 1) != 0;
        if (op >= 0x05 && op <= 0x0F) return 2 * access;
        if (op >= 0x10 && op <= 0x2F) return access;
        if (op >= 0x30 && op <= 0x3B) return instructionFromCache ? 1 : (ramCode ? 6 : 3);
        if (op >= 0x40 && op <= 0x4B) {
            boolean byteLoad = (opcodeAlt & 1) != 0;
            if (instructionFromCache) return byteLoad ? (fast ? 7 : 5) : (fast ? 11 : 7);
            if (ramCode) return byteLoad ? (fast ? 11 : 10) : (fast ? 15 : 12);
            return byteLoad ? (fast ? 9 : 8) : (fast ? 13 : 10);
        }
        if (op == 0x4C) {
            if ((opcodeAlt & 1) == 0) return access;
            int bitplanes = colorBitplanes();
            int cycles = bitplanes * access + (instructionFromCache ? 0 : 4);
            // JGenesis models the read-pixel pipeline refill even when the
            // plot buffer is empty (or was just flushed).
            if (!pixelDirty) cycles += fast ? 10 * bitplanes : 7 * bitplanes - bitplanes / 2;
            return cycles;
        }
        if (op >= 0x4D && op <= 0x8F) return access;
        if (op == 0x90) return instructionFromCache ? 1 : access;
        if (op >= 0x91 && op <= 0x9E) return access;
        if (op == 0x9F)
            return instructionFromCache
                    ? (((cfgr & 0x20) != 0) ? 4 : 8)
                    : (((cfgr & 0x20) != 0) ? 7 : 11);
        if (op >= 0xA0 && op <= 0xAF) {
            int alt = opcodeAlt;
            if (alt == 0) return 2 * access;
            if ((alt & 1) == 0) return instructionFromCache ? 1 : (ramCode ? 10 : 6);
            if (instructionFromCache) return fast ? 12 : 8;
            return fast ? 20 : 15;
        }
        if (op >= 0xB0 && op <= 0xDE) return access;
        if (op == 0xDF) return access;
        if (op >= 0xE0 && op <= 0xEF) return access;
        if (op >= 0xF0) {
            int alt = opcodeAlt;
            if (alt == 0) return 3 * access;
            if ((alt & 1) == 0) return instructionFromCache ? 2 : (ramCode ? 15 : 9);
            if (instructionFromCache) return fast ? 13 : 9;
            return fast ? 25 : 17;
        }
        return access;
    }

    private int fetchOperand() {
        int value = opcodeBuffer;
        fetchOpcode();
        return value;
    }

    private int executeOpcode(int op) {
        int alt = (sfr >>> 8) & 3;
        if (op >= 0x10 && op <= 0x1F) return to(op & 15);
        if (op >= 0x20 && op <= 0x2F) return with(op & 15);
        if (op >= 0x30 && op <= 0x3B) return (alt & 1) != 0 ? stb(op & 15) : stw(op & 15);
        if (op >= 0x40 && op <= 0x4B) return (alt & 1) != 0 ? ldb(op & 15) : ldw(op & 15);
        if (op >= 0x50 && op <= 0x5F) return arithmetic(op & 15, alt, 0);
        if (op >= 0x60 && op <= 0x6F) return arithmetic(op & 15, alt, 1);
        if (op >= 0x71 && op <= 0x7F) return logic(op & 15, alt, 0);
        if (op >= 0x80 && op <= 0x8F) return multiply(op & 15, alt);
        if (op >= 0x98 && op <= 0x9D) return (alt & 1) != 0 ? ljmp(op & 15) : jmp(op & 15);
        if (op >= 0xA0 && op <= 0xAF)
            return alt == 0 ? ibt(op & 15) : ((alt & 1) != 0 ? lms(op & 15) : sms(op & 15));
        if (op >= 0xB0 && op <= 0xBF) return from(op & 15);
        if (op >= 0xC1 && op <= 0xCF) return logic(op & 15, alt, 1);
        if (op >= 0xD0 && op <= 0xDE) return inc(op & 15);
        if (op >= 0xE0 && op <= 0xEE) return dec(op & 15);
        if (op >= 0xF0)
            return alt == 0 ? iwt(op & 15) : ((alt & 1) != 0 ? lm(op & 15) : sm(op & 15));

        switch (op) {
            case 0x00:
                clearPrefixes();
                return 1;
            case 0x01:
                clearPrefixes();
                return 1;
            case 0x02:
                return cache();
            case 0x03:
                return shift(false, false);
            case 0x04:
                return shift(true, false);
            case 0x05:
                return branch(true);
            case 0x06:
                return branch(sign() == overflow());
            case 0x07:
                return branch(sign() != overflow());
            case 0x08:
                return branch(!zero());
            case 0x09:
                return branch(zero());
            case 0x0A:
                return branch(!sign());
            case 0x0B:
                return branch(sign());
            case 0x0C:
                return branch(!carry());
            case 0x0D:
                return branch(carry());
            case 0x0E:
                return branch(!overflow());
            case 0x0F:
                return branch(overflow());
            case 0x3C:
                return loop();
                // Prefixes accumulate: ALT1 followed by ALT2 is ALT3. They are
                // cleared only by the instruction families documented to do so.
            case 0x3D:
                sfr |= FLAG_ALT1;
                return 1;
            case 0x3E:
                sfr |= FLAG_ALT2;
                return 1;
            case 0x3F:
                sfr |= FLAG_ALT1 | FLAG_ALT2;
                return 1;
            case 0x4C:
                return (alt & 1) != 0 ? rpix() : plot();
            case 0x4D:
                return swap();
            case 0x4E:
                return (alt & 1) != 0 ? cmode() : color();
            case 0x4F:
                return unaryNot();
            case 0x70:
                return merge();
            case 0x90:
                return sbk();
            case 0x91:
            case 0x92:
            case 0x93:
            case 0x94:
                return link(op & 15);
            case 0x95:
                return sex();
            case 0x96:
                return asrOrDiv2((alt & 1) != 0);
            case 0x97:
                return ror();
            case 0x9E:
                return lob();
            case 0x9F:
                return fmult();
            case 0xC0:
                return hib();
            case 0xDF:
                return alt == 3 ? romb() : (alt == 2 ? nop() : getc());
            case 0xEF:
                return getb(alt);
            default:
                clearPrefixes();
                return 1;
        }
    }

    private int readGsuMemory(int bank, int address) {
        int b = bank & 0x7F;
        if (b <= 0x3F) return readRom((address & 0x7FFF) | (b << 15));
        if (b <= 0x5F) return readRom((b << 16) | address);
        if (b == 0x70 || b == 0x71) return readRam(address);
        return 0;
    }

    /**
     * R15 is the instruction pipeline's program counter. Any instruction that reads it observes the
     * address of the instruction in flight, i.e. the incremented PC minus one. This applies to
     * explicit R15 operands as well as to SREG; treating only SREG specially desynchronises code
     * that stores or combines the current PC.
     */
    private int readGsuRegister(int register) {
        return register == 15 ? (r[15] - 1) & 0xFFFF : r[register] & 0xFFFF;
    }

    private int readSource() {
        return readGsuRegister(sreg);
    }

    private void writeGsuRegister(int register, int value) {
        value &= 0xFFFF;
        if (register == 14) {
            romBuffer = readGsuMemory(rombr, value);
            romBufferWaitCycles = (clsr & 1) == 0 ? 5 : 7;
            romPointerChanged = true;
        }
        if (register == 15) {
            // A write to the program counter completes the remainder of the
            // old cache line before the new address takes effect.  This is
            // separate from an explicit JMP and is required for TO R15 / ALU
            // writes to R15.
            registerWriteCycles += fillCacheFromPc(r[15]);
            justJumped = true;
        }
        r[register] = value;
    }

    private void clearPrefixes() {
        sfr &= ~(FLAG_ALT1 | FLAG_ALT2 | FLAG_B);
        sreg = dreg = 0;
    }

    private boolean zero() {
        return (sfr & FLAG_Z) != 0;
    }

    private boolean carry() {
        return (sfr & FLAG_C) != 0;
    }

    private boolean sign() {
        return (sfr & FLAG_S) != 0;
    }

    private boolean overflow() {
        return (sfr & FLAG_V) != 0;
    }

    private void flag(int bit, boolean set) {
        if (set) sfr |= bit;
        else sfr &= ~bit;
    }

    private void zs(int value) {
        value &= 0xFFFF;
        flag(FLAG_Z, value == 0);
        flag(FLAG_S, (value & 0x8000) != 0);
    }
    /** Z/S are derived from an 8-bit result for HIB, LOB, and RPIX. */
    private void zsByte(int value) {
        value &= 0xFF;
        flag(FLAG_Z, value == 0);
        flag(FLAG_S, (value & 0x80) != 0);
    }

    private int to(int n) {
        if ((sfr & FLAG_B) == 0) dreg = n;
        else {
            writeGsuRegister(n, readSource());
            clearPrefixes();
        }
        return 1;
    }

    private int from(int n) {
        if ((sfr & FLAG_B) == 0) sreg = n;
        else {
            int v = n == 15 ? (r[15] - 1) & 0xFFFF : r[n];
            writeGsuRegister(dreg, v);
            zs(v);
            flag(FLAG_V, (v & 0x80) != 0);
            clearPrefixes();
        }
        return 1;
    }

    private int with(int n) {
        sreg = dreg = n;
        sfr |= FLAG_B;
        return 1;
    }

    private int nop() {
        clearPrefixes();
        return 1;
    }

    private int branch(boolean take) {
        int displacement = (byte) fetchOperand();
        int cycles = 2 * instructionAccessCycles;
        if (take) {
            cycles += fillCacheFromPc(r[15]);
            r[15] = (r[15] + displacement - 1) & 0xFFFF;
            justJumped = true;
        }
        // Conditional branches deliberately preserve ALT/B/SREG/DREG.
        return cycles;
    }

    private int loop() {
        r[12] = (r[12] - 1) & 0xFFFF;
        zs(r[12]);
        int cycles = instructionAccessCycles;
        if (r[12] != 0) {
            cycles += fillCacheFromPc(r[15]);
            r[15] = r[13];
            justJumped = true;
        }
        clearPrefixes();
        return cycles;
    }

    private int link(int n) {
        r[11] = (r[15] + n - 1) & 0xFFFF;
        clearPrefixes();
        return 1;
    }

    private int jmp(int n) {
        int cycles = fillCacheFromPc(r[15]) + instructionAccessCycles;
        r[15] = r[n];
        justJumped = true;
        return cycles;
    }

    private int ljmp(int n) {
        r[15] = readSource();
        pbr = r[n] & 0xFF;
        // JGenesis (and the hardware) invalidates every cache line on LJMP,
        // even when the target happens to be in the current CBR window.
        // Star Fox deliberately uses that property around generated code.
        reloadCbr(r[15] & 0xFFF0);
        int cycles = fillCacheToPc(r[15]) + instructionAccessCycles;
        justJumped = true;
        clearPrefixes();
        return cycles;
    }

    private int cache() {
        int pc = (r[15] - 1) & 0xFFFF;
        int newCbr = pc & 0xFFF0;

        // CACHE only loads the incomplete current cache line after it has
        // changed CBR.  Repeating CACHE for the same 512-byte window is a
        // no-op; reloading it here destroys code the SNES has uploaded into
        // cache RAM.  Star Fox relies on that behaviour when it dispatches
        // its generated GSU routines.
        if (newCbr == cbr) return instructionAccessCycles;

        reloadCbr(newCbr);
        int cycles = fillCacheToPc(pc);
        int offset = (pc - cbr) & 0xFFFF;
        if (offset < CACHE_SIZE && !cacheValid[offset >>> 4]) {
            cache[offset] = (byte) readGsuMemory(pbr, pc);
            if ((offset & 0x0F) == 0x0F) cacheValid[offset >>> 4] = true;
            cycles += memoryAccessCycles();
        }

        // A CACHE instruction fetched from ROM/RAM pays one additional GSU
        // cycle when it replaces CBR; code-cache execution does not.
        return cycles + instructionAccessCycles + (instructionFromCache ? 0 : 1);
    }

    private int stw(int n) {
        int a = r[n] & ramMask;
        int v = readSource(), wait = ramBufferWaitCycles;
        writeRamWord(a, v);
        ramBufferWaitCycles = 2 * memoryAccessCycles();
        ramBufferWritten = true;
        clearPrefixes();
        return instructionFromCache ? 1 + Math.max(0, wait - 1) : memoryAccessCycles() + wait;
    }

    private int stb(int n) {
        int a = r[n] & ramMask;
        int wait = ramBufferWaitCycles;
        writeRam(a, readSource());
        ramBufferWaitCycles = memoryAccessCycles();
        ramBufferWritten = true;
        clearPrefixes();
        return (instructionFromCache ? 1 : (bankIsRam(pbr) ? 6 : 3)) + wait;
    }

    private int ldw(int n) {
        int a = r[n] & ramMask;
        writeGsuRegister(dreg, readRamWord(a));
        lastRamAddress = a;
        clearPrefixes();
        return 2;
    }

    private int ldb(int n) {
        int a = r[n] & ramMask;
        writeGsuRegister(dreg, readRam(a));
        lastRamAddress = a;
        clearPrefixes();
        return 1;
    }

    private int sbk() {
        int wait = ramBufferWaitCycles;
        writeRamWord(lastRamAddress, readSource());
        ramBufferWaitCycles = 2 * memoryAccessCycles();
        ramBufferWritten = true;
        clearPrefixes();
        return instructionFromCache ? 1 + Math.max(0, wait - 1) : memoryAccessCycles() + wait;
    }

    private int ibt(int n) {
        writeGsuRegister(n, (byte) fetchOperand());
        clearPrefixes();
        return 2;
    }

    private int iwt(int n) {
        int lo = fetchOperand();
        int hi = fetchOperand();
        writeGsuRegister(n, lo | hi << 8);
        clearPrefixes();
        return 3;
    }

    private int lms(int n) {
        int a = (fetchOperand() << 1) & ramMask;
        writeGsuRegister(n, readRamWord(a));
        lastRamAddress = a;
        clearPrefixes();
        return 2;
    }

    private int sms(int n) {
        int a = (fetchOperand() << 1) & ramMask, wait = ramBufferWaitCycles;
        writeRamWord(a, readGsuRegister(n));
        ramBufferWaitCycles = 2 * memoryAccessCycles();
        ramBufferWritten = true;
        clearPrefixes();
        return (instructionFromCache ? 1 : (bankIsRam(pbr) ? 10 : 6)) + wait;
    }

    private int lm(int n) {
        int lo = fetchOperand(), hi = fetchOperand();
        int a = (lo | hi << 8) & ramMask;
        writeGsuRegister(n, readRamWord(a));
        lastRamAddress = a;
        clearPrefixes();
        return 2;
    }

    private int sm(int n) {
        int lo = fetchOperand(), hi = fetchOperand();
        int a = (lo | hi << 8) & ramMask, wait = ramBufferWaitCycles;
        writeRamWord(a, readGsuRegister(n));
        ramBufferWaitCycles = 2 * memoryAccessCycles();
        ramBufferWritten = true;
        clearPrefixes();
        return (instructionFromCache ? 2 : (bankIsRam(pbr) ? 15 : 9)) + wait;
    }

    private int arithmetic(int n, int alt, int kind) {
        int a = readSource();
        int b =
                kind == 0
                        ? ((alt & 2) != 0 ? n : readGsuRegister(n))
                        : (((alt & 1) == 0 && (alt & 2) != 0) ? n : readGsuRegister(n));
        int result;
        if (kind == 0) {
            int carryIn = (alt & 1) != 0 ? (carry() ? 1 : 0) : 0;
            int partial = a + b;
            result = partial + carryIn;
            boolean carryOut = partial > 0xFFFF || result > 0xFFFF;
            // The SuperFX derives V from the carry into bit 15, including
            // the incoming carry for ADC.  The usual two-operand shortcut
            // misses edge cases such as $7FFF + carry.
            boolean bit14Carry = (a & 0x7FFF) + (b & 0x7FFF) + carryIn >= 0x8000;
            flag(FLAG_C, carryOut);
            flag(FLAG_V, bit14Carry != carryOut);
        } else {
            int borrow = alt == 1 ? (carry() ? 0 : 1) : 0;
            int partial = a - b;
            result = partial - borrow;
            boolean didBorrow = partial < 0 || result < 0;
            // As with ADC, SBC's V flag is defined by bit 14 and must take
            // the carry-derived borrow into account.
            boolean bit14Borrow = (a & 0x7FFF) < (b & 0x7FFF) + borrow;
            flag(FLAG_C, !didBorrow);
            flag(FLAG_V, bit14Borrow != didBorrow);
            if (alt == 3) {
                zs(result);
                clearPrefixes();
                return 1;
            }
        }
        result &= 0xFFFF;
        writeGsuRegister(dreg, result);
        zs(result);
        clearPrefixes();
        return 1;
    }

    private int logic(int n, int alt, int kind) {
        int a = readSource(), b = (alt & 2) != 0 ? n : readGsuRegister(n);
        int value;
        if (kind == 0) value = (alt & 1) != 0 ? a & ~b : a & b;
        else value = (alt & 1) != 0 ? a ^ b : a | b;
        writeGsuRegister(dreg, value);
        zs(value);
        clearPrefixes();
        return 1;
    }

    private int multiply(int n, int alt) {
        int a = readSource() & 0xFF, b = ((alt & 2) != 0 ? n : readGsuRegister(n)) & 0xFF;
        int value = (alt & 1) == 0 ? (byte) a * (byte) b : a * b;
        writeGsuRegister(dreg, value);
        zs(value);
        clearPrefixes();
        if (instructionFromCache) return (cfgr & 0x20) != 0 ? 1 : 2;
        return (cfgr & 0x20) != 0 ? 3 : 5;
    }

    private int inc(int n) {
        int v = (r[n] + 1) & 0xFFFF;
        writeGsuRegister(n, v);
        zs(v);
        clearPrefixes();
        return 1;
    }

    private int dec(int n) {
        int v = (r[n] - 1) & 0xFFFF;
        writeGsuRegister(n, v);
        zs(v);
        clearPrefixes();
        return 1;
    }

    private int unaryNot() {
        int v = ~readSource() & 0xFFFF;
        writeGsuRegister(dreg, v);
        zs(v);
        clearPrefixes();
        return 1;
    }

    private int shift(boolean left, boolean unused) {
        int v = readSource();
        int r0 = left ? ((v << 1) | (carry() ? 1 : 0)) : v >>> 1;
        flag(FLAG_C, left ? (v & 0x8000) != 0 : (v & 1) != 0);
        writeGsuRegister(dreg, r0);
        zs(r0);
        clearPrefixes();
        return 1;
    }

    private int asrOrDiv2(boolean div2) {
        int v = readSource();
        int result = div2 ? ((short) v == -1 ? 0 : ((short) v >> 1)) : ((short) v >> 1);
        flag(FLAG_C, (v & 1) != 0);
        writeGsuRegister(dreg, result);
        zs(result);
        clearPrefixes();
        return 1;
    }

    private int ror() {
        int v = readSource();
        int result = (v >>> 1) | (carry() ? 0x8000 : 0);
        flag(FLAG_C, (v & 1) != 0);
        writeGsuRegister(dreg, result);
        zs(result);
        clearPrefixes();
        return 1;
    }

    private int fmult() {
        long product = (long) (short) readSource() * (short) r[6];
        if ((sfr & FLAG_ALT1) != 0) r[4] = (int) product & 0xFFFF;
        int high = (int) (product >> 16) & 0xFFFF;
        writeGsuRegister(dreg, high);
        zs(high);
        flag(FLAG_C, (product & 0x8000) != 0);
        clearPrefixes();
        if (instructionFromCache) return (cfgr & 0x20) != 0 ? 4 : 8;
        return (cfgr & 0x20) != 0 ? 7 : 11;
    }

    private int sex() {
        int v = (byte) readSource();
        writeGsuRegister(dreg, v);
        zs(v);
        clearPrefixes();
        return 1;
    }

    private int swap() {
        int v = readSource();
        v = (v >>> 8) | (v << 8);
        writeGsuRegister(dreg, v);
        zs(v);
        clearPrefixes();
        return 1;
    }

    private int lob() {
        int v = readSource() & 0xFF;
        writeGsuRegister(dreg, v);
        zsByte(v);
        clearPrefixes();
        return 1;
    }

    private int hib() {
        int v = (readSource() >>> 8) & 0xFF;
        writeGsuRegister(dreg, v);
        zsByte(v);
        clearPrefixes();
        return 1;
    }

    private int merge() {
        int v = (r[7] & 0xFF00) | ((r[8] >>> 8) & 0xFF);
        writeGsuRegister(dreg, v);
        flag(FLAG_Z, (v & 0xF0F0) != 0);
        flag(FLAG_C, (v & 0xE0E0) != 0);
        flag(FLAG_S, (v & 0x8080) != 0);
        flag(FLAG_V, (v & 0xC0C0) != 0);
        clearPrefixes();
        return 1;
    }

    private int romb() {
        rombr = readSource() & 0xFF;
        int wait = romBufferWaitCycles;
        romBufferWaitCycles = 0;
        clearPrefixes();
        return instructionAccessCycles + wait;
    }

    private int getb(int alt) {
        int v = romBuffer;
        int source = readSource();
        if (alt == 1) v = (source & 0x00FF) | (v << 8);
        else if (alt == 2) v = (source & 0xFF00) | v;
        else if (alt == 3) v = (byte) v;
        writeGsuRegister(dreg, v);
        // Keep the exact JGenesis ordering. If DREG is R14, its newly
        // triggered ROM-buffer refill is the one consumed by this GETB.
        int wait = romBufferWaitCycles;
        romBufferWaitCycles = 0;
        clearPrefixes();
        return instructionAccessCycles + wait;
    }

    private boolean romAccessByGsu() {
        return isRunning() && (scmr & 0x10) != 0;
    }

    private boolean ramAccessByGsu() {
        return isRunning() && (scmr & 0x08) != 0;
    }

    private int mapCodeCacheAddress(int address) {
        return ((address & 0xFFFF) - 0x3100 - (cbr & 0x1FF)) & 0x1FF;
    }

    private int readRom(int address) {
        return rom.length == 0 ? 0 : rom[address & romMask] & 0xFF;
    }

    private int readRam(int address) {
        return ram.length == 0 ? 0 : ram[address & ramMask] & 0xFF;
    }

    private void writeRam(int address, int value) {
        if (ram.length != 0) ram[address & ramMask] = (byte) value;
    }

    private int readRamWord(int address) {
        return readRam(address) | readRam(address ^ 1) << 8;
    }

    private void writeRamWord(int address, int value) {
        writeRam(address, value);
        writeRam(address ^ 1, value >>> 8);
    }

    private void updateCbr(int value) {
        int newCbr = value & 0xFFF0;
        if (newCbr != cbr) {
            reloadCbr(newCbr);
        }
    }

    private void reloadCbr(int value) {
        cbr = value & 0xFFF0;
        for (int i = 0; i < cacheValid.length; i++) cacheValid[i] = false;
    }

    private int fillCacheToPc(int pc) {
        if ((pc & 0x0F) == 0) return 0;
        int offset = (pc - cbr) & 0xFFFF;
        if (offset >= CACHE_SIZE || cacheValid[offset >>> 4]) return 0;
        int line = offset & ~0x0F;
        for (int i = 0; i < (offset & 0x0F); i++)
            cache[line + i] = (byte) readGsuMemory(pbr, (pc & 0xFFF0) | i);
        return memoryAccessCycles() * (offset & 0x0F);
    }

    private int fillCacheFromPc(int pc) {
        if ((pc & 0x0F) == 0) return 0;
        int offset = (pc - cbr) & 0xFFFF;
        if (offset >= CACHE_SIZE || cacheValid[offset >>> 4]) return 0;
        int line = offset & ~0x0F;
        for (int i = offset & 0x0F; i < 16; i++)
            cache[line + i] = (byte) readGsuMemory(pbr, (pc & 0xFFF0) | i);
        cacheValid[offset >>> 4] = true;
        return memoryAccessCycles() * (16 - (offset & 0x0F));
    }

    private int colorBitplanes() {
        int colors = screenConfig & 3;
        return colors == 0 ? 2 : colors == 1 ? 4 : 8;
    }

    private int colorMask() {
        int colors = screenConfig & 3;
        return colors == 0 ? 3 : colors == 1 ? 15 : 255;
    }

    private int tileSize() {
        return colorBitplanes() << 3;
    }

    private boolean porBit(int bit) {
        return (por & (1 << bit)) != 0;
    }

    private boolean forceObjMode() {
        return porBit(4);
    }

    private int tileAddress(int x, int y) {
        int tileX = (x & 0xFF) >>> 3;
        int tileY = (y & 0xFF) >>> 3;
        int tileNumber;
        if (forceObjMode() || ((screenConfig & 0x24) == 0x24)) {
            tileNumber =
                    (((y >>> 7) & 1) << 9)
                            | (((x >>> 7) & 1) << 8)
                            | ((tileY & 15) << 4)
                            | (tileX & 15);
        } else if ((screenConfig & 0x20) != 0) tileNumber = tileX * 0x18 + tileY;
        else if ((screenConfig & 0x04) != 0) tileNumber = tileX * 0x14 + tileY;
        else tileNumber = tileX * 0x10 + tileY;
        return ((scbr << 10) + tileNumber * tileSize()) & ramMask;
    }

    private int flushPixels() {
        if (!pixelDirty || ram.length == 0) return 0;
        int bitplanes = colorBitplanes();
        int base = (pixelTile + ((pixelRow & 7) << 1)) & ramMask;
        for (int pixel = 0; pixel < 8; pixel++) {
            if ((pixelValidMask & (1 << pixel)) == 0) continue;
            int colorValue = pixelBuffer[pixel];
            int shift = 7 - pixel;
            for (int plane = 0; plane < bitplanes; plane += 2) {
                int a = (base + plane * 8) & ramMask;
                writeRam(a, (readRam(a) & ~(1 << shift)) | (((colorValue >>> plane) & 1) << shift));
                a = (a + 1) & ramMask;
                writeRam(
                        a,
                        (readRam(a) & ~(1 << shift))
                                | (((colorValue >>> (plane + 1)) & 1) << shift));
            }
        }
        int completedCycles = pixelFlushCycles;
        int requiredCycles = memoryAccessCycles() * bitplanes;
        if (pixelValidMask != 0xFF) requiredCycles *= 2;
        pixelValidMask = 0;
        pixelDirty = false;
        pixelFlushCycles = requiredCycles;
        pixelJustFlushed = true;
        return completedCycles;
    }

    private void tickPixelPipeline(int cycles) {
        if (pixelJustFlushed) {
            pixelJustFlushed = false;
        } else {
            pixelFlushCycles = Math.max(0, pixelFlushCycles - cycles);
        }
    }

    private int plot() {
        int x = r[1] & 0xFF, y = r[2] & 0xFF;
        int tile = tileAddress(x, y), row = y & 7;
        int coarseX = x & ~7;
        int cycles = 0;
        // The GSU's pixel buffer belongs to a logical 8-pixel row, not to
        // the masked physical G-RAM address.  Different screen positions can
        // alias in 32 KiB RAM; comparing only the physical address merges
        // those rows and writes their pixels into the wrong tile.
        if (pixelDirty && (coarseX != pixelCoarseX || y != pixelY)) cycles += flushPixels();
        pixelTile = tile;
        pixelRow = row;
        pixelCoarseX = coarseX;
        pixelY = y;
        int plotColor = porBit(1) && (((x ^ y) & 1) != 0) ? color >>> 4 : color;
        int transparentMask = porBit(3) ? colorMask() & 0x0F : colorMask();
        if (porBit(0) || (plotColor & transparentMask) != 0) {
            int pixel = x & 7;
            pixelBuffer[pixel] = plotColor;
            pixelValidMask |= 1 << pixel;
            pixelDirty = true;
            if (pixelValidMask == 0xFF) cycles += flushPixels();
        }
        r[1] = (r[1] + 1) & 0xFFFF;
        clearPrefixes();
        return Math.max(instructionAccessCycles, cycles);
    }

    private int rpix() {
        int bitplanes = colorBitplanes();
        int cycles = bitplanes * memoryAccessCycles() + (instructionFromCache ? 0 : 4);
        if (!pixelDirty) {
            cycles += (clsr & 1) == 0 ? 7 * bitplanes - bitplanes / 2 : 10 * bitplanes;
        }
        if (pixelDirty) cycles += flushPixels();
        cycles += pixelFlushCycles;
        pixelFlushCycles = 0;
        int x = r[1] & 0xFF, y = r[2] & 0xFF, base = tileAddress(x, y) + ((y & 7) << 1);
        int colorValue = 0, shift = 7 - (x & 7);
        for (int plane = 0; plane < bitplanes; plane += 2) {
            colorValue |= ((readRam(base + plane * 8) >>> shift) & 1) << plane;
            colorValue |= ((readRam(base + plane * 8 + 1) >>> shift) & 1) << (plane + 1);
        }
        writeGsuRegister(dreg, colorValue);
        zsByte(colorValue);
        clearPrefixes();
        return cycles;
    }

    private int cmode() {
        por = readSource() & 0x1F;
        clearPrefixes();
        return 1;
    }

    private int maskColor(int value) {
        value &= 0xFF;
        if (porBit(2)) value = (value & 0xF0) | (value >>> 4);
        if (porBit(3)) value = (value & 0x0F) | (color & 0xF0);
        return value;
    }

    private int color() {
        color = maskColor(readSource());
        clearPrefixes();
        return 1;
    }

    private int getc() {
        int wait = romBufferWaitCycles;
        color = maskColor(romBuffer);
        romBufferWaitCycles = 0;
        clearPrefixes();
        return instructionAccessCycles + wait;
    }

    private static int readWordPort(int value, int offset) {
        return (offset & 1) == 0 ? value & 0xFF : (value >>> 8) & 0xFF;
    }

    private static int maskFor(int length) {
        int mask = 1;
        while (mask < Math.max(1, length)) mask <<= 1;
        return mask - 1;
    }
}
