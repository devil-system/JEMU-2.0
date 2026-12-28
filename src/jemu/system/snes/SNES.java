/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Super Nintendo hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// ============================================================================
//  SNES.java
//
//  Super Nintendo Entertainment System (SNES) — Main System Emulator
//
//  This class is the top-level machine emulation, tying together all major
//  subsystems of the SNES into a single unified emulation loop:
//
//    - WDC 65C816 CPU (16-bit main processor)
//    - SNESMemory (address bus, ROM/RAM mapping, DMA/HDMA engine)
//    - SNESPPU (Picture Processing Unit — background layers, sprites, modes)
//    - SNESAPU (Audio Processing Unit — SPC700 + S-DSP)
//    - SNESController (joypad input)
//    - SNESCartridge (ROM loader with header parsing and region detection)
//    - SuperFX co-processor support (GSU timing and IRQ integration)
//    - S-DD1 decompressor integration
//
//  Timing model:
//    The SNES master clock runs at 21.477272 MHz (NTSC) or 21.281370 MHz (PAL).
//    The 65C816 CPU divides this by 6 (fast), 8 (slow), or 12 (extra-slow)
//    depending on the memory region being accessed. Each master clock tick
//    also drives the PPU dot clock (master/4 = ~5.37 MHz), the SPC700
//    (~1.024 MHz), and the audio sample rate (~32 kHz).
//
//    Emulation proceeds one CPU cycle at a time; each cycle advances the
//    master clock and synchronises all other subsystems proportionally.
//
//  Scanline structure (per frame):
//    - Lines 0 to vblankStartLine-1: visible rendering, HDMA transfers
//    - Line vblankStartLine (225 or 240): VBlank begins — NMI, auto-joypad read
//    - Lines vblankStartLine+1 to totalScanlines-1: VBlank continues
//
//  @author Devil-System
// ============================================================================

package jemu.system.snes;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import jemu.core.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.memory.*;
import jemu.core.device.sound.*;
import jemu.ui.*;
import jemu.util.diss.*;

public class SNES extends Computer {

    // =========================================================================
    //  Timing constants
    //
    //  All SNES timing derives from the master crystal oscillator. The CPU
    //  speed depends on which memory region is being accessed (fast/slow/xslow).
    //  The PPU renders one dot every 4 master clocks; each scanline is 341 dots
    //  (1364 master clocks). NTSC has 262 scanlines per frame, PAL has 312.
    // =========================================================================
    protected static final int MASTER_CLOCK_NTSC = 21477272; // 21.477272 MHz
    protected static final int MASTER_CLOCK_PAL = 21281370; // 21.281370 MHz

    protected static final int CPU_FAST_DIVIDER = 6; // 3.58 MHz — FastROM, WRAM
    protected static final int CPU_SLOW_DIVIDER = 8; // 2.68 MHz — SlowROM, PPU, I/O
    protected static final int CPU_XSLOW_DIVIDER = 12; // 1.79 MHz — old-style slow

    protected static final int CYCLES_PER_SECOND_NTSC = MASTER_CLOCK_NTSC / CPU_FAST_DIVIDER;
    protected static final int CYCLES_PER_SECOND_PAL = MASTER_CLOCK_PAL / CPU_FAST_DIVIDER;

    protected static final int MASTER_CLOCKS_PER_DOT = 4;
    protected static final int DOTS_PER_SCANLINE = 341;
    protected static final int MASTER_CLOCKS_PER_SCANLINE = 1364;

    protected static final int SCANLINES_NTSC = 262;
    protected static final int SCANLINES_PAL = 312;

    protected static final int HBLANK_START_DOT = 274; // dot at which HBlank begins
    protected static final int HBLANK_END_DOT = 1; // dot at which HBlank ends

    // Match the DMA event positions used by the JGenesis SNES core.
    // HDMA reload begins at H=4 on line 0; per-line transfers begin at H=276.
    protected static final int HDMA_INIT_POSITION = 4 * MASTER_CLOCKS_PER_DOT;
    protected static final int HDMA_TRANSFER_POSITION = 276 * MASTER_CLOCKS_PER_DOT;

    protected static final int DMA_CPU_SYNC = 18; // DMA alignment overhead (master clocks)
    protected static final int NMI_DMA_DELAY = 24; // NMI delay after DMA completes

    // Audio timing — accumulator-based fractional clock divider
    protected static final int AUDIO_TEST = 0x40000000;
    protected static final long SPC_CLOCK = 1024000L; // SPC700 runs at 1.024 MHz

    // =========================================================================
    //  SuperFX co-processor timing
    //  The GSU runs at ~10.74 MHz (21.47/2).  It is advanced continuously
    //  from the master clock rather than in scanline-sized instruction bursts.
    // =========================================================================

    // =========================================================================
    //  Core hardware sub-systems
    // =========================================================================
    protected W65C816 cpu; // WDC 65C816 main CPU
    protected SNESMemory memory; // address bus, ROM/RAM/IO mapping, DMA
    protected SNESPPU ppu; // Picture Processing Unit
    protected SNESAPU apu; // Audio Processing Unit (SPC700 + S-DSP)
    protected SNESController controller; // joypad input handler
    protected SNESCartridge cartridge; // currently loaded ROM cartridge
    protected Disassembler disassembler = new Diss65816();

    // =========================================================================
    //  System-wide state
    // =========================================================================
    protected boolean isPAL = false;
    protected int cpuCyclesPerSecond;
    protected int masterClock;
    protected int totalScanlines;

    // Raster position tracking
    protected int scanlineMasterClock = 0; // master clocks elapsed on the current line
    protected int currentScanline = 0;
    protected int currentDot = 0;
    protected long spcCycleAccum = 0; // fractional SPC700 cycle accumulator
    public long totalCycles = 0; // total CPU cycles executed (for profiling)

    // The 65816 puts a bus write on the final phase of its CPU cycle.  Keep
    // APU-port writes pending until that cycle has advanced the SPC/APU,
    // matching the ordering used by the hardware and JGenesis.
    protected int pendingApuPortMask;
    protected final int[] pendingApuPortValues = new int[4];

    // Audio output timing
    protected int audioAdd = 0;
    protected int audioCount = 0;

    // ---- NMI (Non-Maskable Interrupt) ----
    protected boolean nmiEnabled = false;
    protected boolean nmiPending = false;
    protected boolean nmiFlag = false;
    protected int nmiTriggerPos = 0xFFFF; // master-clock position to fire NMI (0xFFFF = none)

    // ---- IRQ (Maskable Interrupt) ----
    protected boolean irqEnabled = false;
    protected boolean irqFlag = false;
    protected int hIRQPos = 0x1FF; // H-counter target (9-bit dot position)
    protected int vIRQPos = 0x1FF; // V-counter target (9-bit scanline)
    protected int irqMode = 0; // 0=off, 1=H, 2=V, 3=H+V
    protected boolean irqLine = false;
    protected boolean irqExternal = false; // set by co-processor IRQs (e.g. SuperFX)
    protected boolean sa1IrqExternal = false;

    // ---- HDMA ----
    protected boolean hdmaEnabled = false;
    protected int hdmaChannels = 0;
    protected boolean hdmaInitPending = false;
    protected boolean hdmaTransferPending = false;
    protected int hdmaEndedMask = 0;

    // ---- Hardware multiplication / division registers ($4202-$4206) ----
    protected int mulA = 0xFF;
    protected int mulB = 0xFF;
    protected int divA = 0xFFFF;
    protected int divB = 0xFF;
    protected int mulResult = 0;
    protected int divResult = 0;
    protected int divRemainder = 0;

    // ---- WRAM data port ($2180, address set by $2181-$2183) ----
    protected int wramAddress = 0;

    // ---- Automatic joypad read (performed at VBlank when enabled) ----
    protected boolean autoJoyRead = false;
    protected boolean autoJoyBusy = false;
    protected int autoJoyCounter = 0;
    protected int joy1Data = 0;
    protected int joy2Data = 0;

    // ---- Miscellaneous ----
    protected boolean fastROM = false; // $420D bit 0 — enables 3.58 MHz ROM access
    protected int openBus = 0; // last value on the data bus (for open-bus reads)
    protected boolean inDMA = false;
    protected boolean inHDMA = false;
    protected int hdmaRanInDMA = 0;

    protected boolean debug = false;
    protected int debugFrameCount = 0;
    protected int vblankStartLine = 225; // 225 for normal mode, 240 for overscan

    protected byte[] BSXBios;

    // =========================================================================
    //  Constructor — builds the SNES from its sub-components.
    //
    //  The system name string is inspected for PAL region keywords to set the
    //  initial TV system. Hi-res rendering is enabled unless "low" appears in
    //  the name.
    // =========================================================================
    public SNES(String name) {
        super(name);

        // Detect PAL mode from the system name
        String nameLower = name.toLowerCase();
        isPAL =
                nameLower.contains("pal")
                        || nameLower.contains("europe")
                        || nameLower.contains("germany")
                        || nameLower.contains("france")
                        || nameLower.contains("spain")
                        || nameLower.contains("italy")
                        || nameLower.contains("sweden")
                        || nameLower.contains("denmark")
                        || nameLower.contains("netherlands")
                        || nameLower.contains("australia")
                        || nameLower.contains("scandinavia");

        SNESPPU.USE_HIRES = !nameLower.contains("low");

        // Configure timing parameters for the selected TV system
        cpuCyclesPerSecond = isPAL ? CYCLES_PER_SECOND_PAL : CYCLES_PER_SECOND_NTSC;
        masterClock = isPAL ? MASTER_CLOCK_PAL : MASTER_CLOCK_NTSC;
        totalScanlines = isPAL ? SCANLINES_PAL : SCANLINES_NTSC;

        // Instantiate all sub-systems
        cpu = new W65C816(cpuCyclesPerSecond);
        memory = new SNESMemory(this);
        ppu = new SNESPPU(this);
        ppu.setPAL(isPAL);
        addDevice(ppu, "PPU");

        apu = new SNESAPU(this);
        addDevice(apu, "APU");

        controller = new SNESController();

        // Wire the CPU to the memory bus and the per-cycle callback
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);

        // Set up the audio output clock divider
        SoundPlayer soundPlayer = apu.getSoundPlayer();
        if (soundPlayer != null) {
            audioAdd = soundPlayer.getClockAdder(AUDIO_TEST, masterClock);
            setTimer(soundPlayer);
        }

        setBasePath("snes");
        try {
            BSXBios = getRom(romPath + "BS-X.bin");
        } catch (RuntimeException ex) {
            // BS-X is optional; ordinary cartridges must also run without
            // a local BS-X BIOS image (and headless verification relies on it).
            BSXBios = null;
        }
        if (BSXBios != null) {
            System.out.println("BS-X Bios is available. Size is " + (BSXBios.length / 1024));
        }
    }

    // =========================================================================
    //  SuperFX co-processor timing helpers
    // =========================================================================

    /** Advances the SuperFX together with the elapsed SNES master clocks. */
    protected void executeSuperFXMasterCycles(int masterCycles) {
        SuperFXBackend sfx = memory.getSuperFX();
        if (sfx == null) {
            return;
        }
        if (!sfx.isRunning()) {
            checkSuperFXIRQ();
            return;
        }
        sfx.tick(masterCycles);
        checkSuperFXIRQ();
    }

    /**
     * Checks whether the SuperFX has finished execution and is requesting an IRQ; if so, asserts
     * the CPU IRQ line.
     */
    protected void checkSuperFXIRQ() {
        SuperFXBackend sfx = memory.getSuperFX();
        if (sfx == null) {
            return;
        }
        if (!sfx.isRunning() && sfx.getIRQ()) {
            irqExternal = true;
            cpu.setIRQ(true);
            if (debug) {
                System.out.println("SuperFX: IRQ -> CPU");
            }
        } else if (irqExternal) {
            // The GSU clears its pending IRQ when the CPU reads SFR high
            // ($3031).  Keep the shared CPU IRQ pin level-sensitive: once
            // that acknowledgement is visible, release it unless a normal
            // SNES timer IRQ is still asserted.
            irqExternal = false;
            if (!irqLine && !sa1IrqExternal) {
                cpu.setIRQ(false);
            }
        }
    }

    /** Propagate the SA-1's level-sensitive interrupt request to the SNES CPU. */
    protected void checkSA1IRQ() {
        boolean active = memory.hasSA1() && memory.sa1Irq();
        if (active) {
            sa1IrqExternal = true;
            cpu.setIRQ(true);
        } else if (sa1IrqExternal) {
            sa1IrqExternal = false;
            if (!irqLine && !irqExternal) cpu.setIRQ(false);
        }
    }

    // =========================================================================
    //  Initialise — prints system info and starts audio playback
    // =========================================================================
    @Override
    public void initialise() {
        System.out.println("=== SNES Emulator ===");
        System.out.println("TV System: " + (isPAL ? "PAL" : "NTSC"));
        System.out.printf("CPU: WDC 65C816 @ %.2f MHz%n", cpuCyclesPerSecond / 1_000_000.0);
        System.out.printf("Master Clock: %.3f MHz%n", masterClock / 1_000_000.0);
        System.out.printf(
                "Scanlines: %d, Master-Clocks/Line: %d%n",
                totalScanlines, MASTER_CLOCKS_PER_SCANLINE);
        System.out.println("Controls: Arrows=D-Pad, X=A, Z=B, S=X, A=Y, Q=L, W=R");
        System.out.println("          Enter=Start, Shift=Select");
        System.out.println("=====================");
        super.initialise();

        SoundPlayer soundPlayer = apu.getSoundPlayer();
        if (soundPlayer != null) {
            soundPlayer.play();
        }
    }

    // =========================================================================
    //  Main emulation cycle — called once per CPU instruction cycle.
    //
    //  Each call determines the current CPU speed (fast/slow), advances the
    //  master clock by that many ticks, synchronises the SPC700 and audio
    //  output, and handles auto-joypad timing.
    // =========================================================================
    @Override
    public void cycle() {
        totalCycles++;
        int masterCycles = getCPUSpeed();
        advanceMasterClocks(masterCycles);
        syncSPC700(masterCycles);
        applyPendingApuPortWrites();
        processAudioMaster(masterCycles);
        tickAutoJoy();
    }

    /**
     * Alternative cycle entry used during DMA transfers — the CPU is halted but the master clock,
     * SPC700, and audio still advance.
     */
    public void dmaCycle(int masterCycles) {
        advanceMasterClocks(masterCycles);
        syncSPC700(masterCycles);
        applyPendingApuPortWrites();
        processAudioMaster(masterCycles);
        tickAutoJoy();
    }

    /**
     * Accumulates fractional audio samples and writes to the sound player whenever a full sample
     * period has elapsed.
     */
    private void processAudioMaster(int masterCycles) {
        audioCount += audioAdd * masterCycles;
        while (audioCount >= AUDIO_TEST) {
            audioCount -= AUDIO_TEST;
            apu.writeAudio();
        }
    }

    /** Counts down the auto-joypad busy timer after a VBlank read */
    private void tickAutoJoy() {
        if (autoJoyCounter > 0) {
            if (--autoJoyCounter == 0) {
                autoJoyBusy = false;
            }
        }
    }

    // =========================================================================
    //  Master-clock advancement
    //
    //  Advances the master clock by the specified number of ticks, rendering
    //  PPU dots, checking for HDMA/NMI/IRQ events, and handling scanline
    //  transitions. Steps are limited to the next pending event to ensure
    //  cycle-accurate interrupt and HDMA timing.
    // =========================================================================
    protected void advanceMasterClocks(int masterCycles) {
        while (masterCycles > 0) {
            int toEndOfLine = MASTER_CLOCKS_PER_SCANLINE - scanlineMasterClock;
            int step = Math.min(masterCycles, toEndOfLine);
            step = limitStepToNextEvent(step);

            int oldMClock = scanlineMasterClock;
            int oldDot = oldMClock / MASTER_CLOCKS_PER_DOT;

            scanlineMasterClock += step;
            masterCycles -= step;

            int newMClock = scanlineMasterClock;
            int newDot = newMClock / MASTER_CLOCKS_PER_DOT;
            currentDot = newDot;

            if (memory.hasSuperFX()) {
                executeSuperFXMasterCycles(step);
            }
            if (memory.hasDSP1()) {
                memory.tickDSP1(step);
            }
            if (memory.hasSA1()) {
                memory.tickSA1(step);
                checkSA1IRQ();
            }

            // Render any PPU dots that were crossed during this step
            if (newDot != oldDot) {
                for (int d = oldDot + 1; d <= newDot && d < DOTS_PER_SCANLINE; d++) {
                    ppu.dot(currentScanline, d);
                }
            }

            // Check for HDMA and IRQ events within this step
            processTimingEvents(oldMClock, newMClock);

            // Fire a pending NMI if we've reached its trigger position
            if (nmiTriggerPos != 0xFFFF && scanlineMasterClock >= nmiTriggerPos) {
                nmiTriggerPos = 0xFFFF;
                nmiPending = true;
                cpu.triggerNMI();
            }

            // Handle scanline wrap-around
            if (scanlineMasterClock >= MASTER_CLOCKS_PER_SCANLINE) {
                scanlineMasterClock -= MASTER_CLOCKS_PER_SCANLINE;
                onScanlineEnd();
                currentScanline++;
                currentDot = 0;
                if (currentScanline >= totalScanlines) {
                    currentScanline = 0;
                    onFrameStart();
                }
                onScanlineStart();
            }
        }
    }

    /**
     * Limits the next master-clock step size so that it stops exactly at the next pending timing
     * event (HDMA init, HDMA transfer, NMI, or IRQ). This ensures no events are skipped.
     */
    protected int limitStepToNextEvent(int maxStep) {
        int mclock = scanlineMasterClock;
        int end = mclock + maxStep;

        if (hdmaInitPending && mclock < HDMA_INIT_POSITION && end > HDMA_INIT_POSITION) {
            maxStep = HDMA_INIT_POSITION - mclock;
        }

        if (hdmaTransferPending
                && mclock < HDMA_TRANSFER_POSITION
                && end > HDMA_TRANSFER_POSITION) {
            maxStep = Math.min(maxStep, HDMA_TRANSFER_POSITION - mclock);
        }

        if (nmiTriggerPos != 0xFFFF && mclock < nmiTriggerPos && end > nmiTriggerPos) {
            maxStep = Math.min(maxStep, nmiTriggerPos - mclock);
        }

        int irqMClock = getIRQMasterClockPosition();
        if (irqMClock >= 0 && mclock <= irqMClock && end > irqMClock) {
            maxStep = Math.min(maxStep, irqMClock - mclock + 1);
        }

        if (maxStep <= 0) {
            maxStep = 1;
        }
        return maxStep;
    }

    /**
     * Calculates the master-clock position within the current scanline at which the configured IRQ
     * should fire, or -1 if no IRQ is pending.
     */
    protected int getIRQMasterClockPosition() {
        if (irqMode == 0) {
            return -1;
        }
        switch (irqMode) {
            case 1: // H-IRQ only
                if (hIRQPos <= 339) {
                    return (hIRQPos + 1) * MASTER_CLOCKS_PER_DOT;
                }
                return -1;
            case 2: // V-IRQ only — fires at a fixed position on the target scanline
                return (currentScanline == vIRQPos) ? 10 : -1;
            case 3: // H+V IRQ — fires at a specific dot on a specific scanline
                if (currentScanline == vIRQPos && hIRQPos <= 339) {
                    return (hIRQPos + 1) * MASTER_CLOCKS_PER_DOT;
                }
                return -1;
        }
        return -1;
    }

    /**
     * Checks and executes HDMA and IRQ events that fall within the given master-clock window on the
     * current scanline.
     */
    protected void processTimingEvents(int oldMClock, int newMClock) {
        // HDMA channel initialisation (once per frame at dot 12 of line 0)
        if (hdmaInitPending && oldMClock < HDMA_INIT_POSITION && newMClock >= HDMA_INIT_POSITION) {
            memory.initHDMA(hdmaChannels);
            hdmaInitPending = false;
        }
        // HDMA transfer (once per visible scanline at dot 278)
        if (hdmaTransferPending
                && oldMClock < HDMA_TRANSFER_POSITION
                && newMClock >= HDMA_TRANSFER_POSITION) {
            performHDMA();
            hdmaTransferPending = false;
        }
        checkIRQ(oldMClock, newMClock);
    }

    /**
     * Synchronises the SPC700 CPU with the main CPU by running the correct number of SPC cycles
     * proportional to the master clocks elapsed. Uses a Bresenham-style fractional accumulator.
     */
    protected void syncSPC700(int masterCycles) {
        spcCycleAccum += SPC_CLOCK * (long) masterCycles;
        while (spcCycleAccum >= (long) masterClock) {
            spcCycleAccum -= (long) masterClock;
            apu.spcCycle();
        }
    }

    /** Applies 65816->APU port writes after the current CPU bus cycle. */
    protected void applyPendingApuPortWrites() {
        int mask = pendingApuPortMask;
        pendingApuPortMask = 0;
        while (mask != 0) {
            int port = Integer.numberOfTrailingZeros(mask);
            apu.writePort(port, pendingApuPortValues[port]);
            mask &= ~(1 << port);
        }
    }

    /**
     * Returns the current CPU clock divider (in master clocks per CPU cycle) based on FastROM
     * enable and the address being fetched.
     */
    protected int getCPUSpeed() {
        if (fastROM) {
            int bank = (cpu.getProgramCounter() >> 16) & 0xFF;
            int offset = cpu.getProgramCounter() & 0xFFFF;
            if (bank >= 0x80 && offset >= 0x8000) {
                return CPU_FAST_DIVIDER; // 3.58 MHz FastROM access
            }
        }
        return CPU_SLOW_DIVIDER; // 2.68 MHz default
    }

    // =========================================================================
    //  Scanline / frame event callbacks
    // =========================================================================

    /** Called at the very start of each new frame (scanline 0) */
    protected void onFrameStart() {
        nmiFlag = false;
        nmiPending = false;
        nmiTriggerPos = 0xFFFF;
        hdmaEndedMask = 0;
        vblankStartLine = ppu.isOverscan() ? 240 : 225;
        ppu.startFrame();
        debugFrameCount++;
    }

    /**
     * Called at the start of every scanline. Schedules HDMA, triggers rendering, while the SuperFX
     * is advanced from master-clock slices.
     */
    protected void onScanlineStart() {
        if (currentScanline == 0) {
            // First visible line — initialise HDMA table pointers
            ppu.startVisible();
            if (hdmaEnabled) {
                hdmaInitPending = true;
                hdmaTransferPending = true;
            }
        } else if (currentScanline < vblankStartLine) {
            // Visible lines — schedule HDMA transfer
            if (hdmaEnabled) {
                hdmaTransferPending = true;
            }
        } else if (currentScanline == vblankStartLine) {
            // VBlank start — NMI, auto-joypad, display update
            onVBlankStart();
            hdmaTransferPending = false;
        } else {
            // VBlank continuation
            hdmaTransferPending = false;
        }

        // Render the current visible scanline
        if (currentScanline >= 1 && currentScanline < vblankStartLine) {
            ppu.renderScanline(currentScanline);
        }
    }

    /** Called at the end of every scanline (currently unused) */
    protected void onScanlineEnd() {}

    /**
     * Called when VBlank begins. Fires NMI if enabled, triggers auto-joypad read, notifies the
     * memory subsystem, and pushes the rendered frame to the display.
     */
    protected void onVBlankStart() {
        nmiFlag = true;
        if (nmiEnabled) {
            nmiTriggerPos = 12; // NMI fires ~12 master clocks into VBlank
        }
        if (autoJoyRead) {
            performAutoJoyRead();
        }
        memory.onVBlank();

        // Update the display (unless frame-skipping)
        if (frameSkip == 0 && display != null) {
            getBorderColor();
            display.updateImage(true);
        }
        syncProcessor();
    }

    /**
     * Checks whether an H/V IRQ should fire within the given master-clock window and asserts the
     * CPU IRQ line if so.
     */
    protected void checkIRQ(int oldMClock, int newMClock) {
        if (irqMode == 0) {
            return;
        }
        int irqMClock = getIRQMasterClockPosition();
        if (irqMClock < 0) {
            return;
        }
        if (oldMClock <= irqMClock && newMClock > irqMClock) {
            irqFlag = true;
            irqLine = true;
            cpu.setIRQ(true);
        }
    }

    /**
     * Performs the automatic joypad read at VBlank: latches both controllers, reads 16-bit button
     * state, and sets the busy flag for ~4224 CPU cycles.
     */
    protected void performAutoJoyRead() {
        autoJoyBusy = true;
        autoJoyCounter = 4224 / CPU_SLOW_DIVIDER;
        joy1Data = controller.read16(0);
        joy2Data = controller.read16(1);
        controller.autoLatch();
        if (debug && joy1Data != 0) {
            System.out.println(
                    "AUTO-READ: joy1=$"
                            + Integer.toHexString(joy1Data)
                            + " ("
                            + controller.getStateInfo()
                            + ")");
        }
    }

    /** Runs HDMA transfers for all active (non-ended) channels */
    protected void performHDMA() {
        int activeMask = hdmaChannels & ~hdmaEndedMask;
        if (activeMask != 0) {
            memory.performHDMA(currentScanline, activeMask);
        }
    }

    // =========================================================================
    //  Register read — handles CPU-side I/O registers ($2134-$437F)
    //
    //  Routes reads to the appropriate sub-system:
    //    $2134-$213F  PPU status registers
    //    $2140-$217F  APU communication ports (mirrored every 4 bytes)
    //    $2180        WRAM data port (auto-incrementing)
    //    $4210        NMI flag + CPU version
    //    $4211        IRQ flag (cleared on read)
    //    $4212        H/V blank and auto-joypad busy flags
    //    $4214-$4217  Division/multiplication results
    //    $4218-$421F  Auto-joypad data (controllers 1-4)
    //    $4300-$437F  DMA channel registers
    //    $4800-$4807  S-DD1 registers (if present)
    // =========================================================================
    public int readRegister(int address) {
        address &= 0xFFFF;

        // PPU status registers
        if (address >= 0x2134 && address <= 0x213F) {
            return ppu.readRegister(address);
        }
        // APU communication ports (4 ports, mirrored across $2140-$217F)
        if (address >= 0x2140 && address <= 0x217F) {
            syncSPC700(0);
            return apu.readPort(address & 3);
        }
        // WRAM data read port
        if (address == 0x2180) {
            int val = memory.readWRAM(wramAddress);
            wramAddress = (wramAddress + 1) & 0x1FFFF;
            return val;
        }
        // S-DD1 MMC bank registers
        if (address >= 0x4800 && address <= 0x4807 && memory.hasSDD1()) {
            return memory.getSDD1().readRegister(address);
        }

        switch (address) {
                // $4210 — RDNMI: NMI flag (bit 7) + CPU version (bits 3-0)
            case 0x4210:
                {
                    int val = (nmiFlag ? 0x80 : 0x00) | 0x02;
                    nmiFlag = false;
                    return val | (openBus & 0x70);
                }
                // $4211 — TIMEUP: IRQ flag (bit 7), cleared on read
            case 0x4211:
                {
                    int val = irqFlag ? 0x80 : 0x00;
                    irqFlag = false;
                    irqLine = false;
                    if (!irqExternal && !sa1IrqExternal) {
                        cpu.setIRQ(false);
                    }
                    return val | (openBus & 0x7F);
                }
                // $4212 — HVBJOY: VBlank (bit 7), HBlank (bit 6), auto-joy busy (bit 0)
            case 0x4212:
                {
                    int val = 0;
                    if (currentScanline >= vblankStartLine || currentScanline == 0) {
                        if (currentScanline >= vblankStartLine) {
                            val |= 0x80;
                        }
                    }
                    if (currentDot >= HBLANK_START_DOT || currentDot < HBLANK_END_DOT) {
                        val |= 0x40;
                    }
                    if (autoJoyBusy) {
                        val |= 0x01;
                    }
                    return val;
                }
                // $4213 — RDIO: programmable I/O port (active high, no external device)
            case 0x4213:
                return 0xFF;

                // $4214-$4215 — RDDIVL/H: unsigned division quotient
            case 0x4214:
                return divResult & 0xFF;
            case 0x4215:
                return (divResult >> 8) & 0xFF;

                // $4216-$4217 — RDMPYL/H: multiplication product / division remainder
            case 0x4216:
                return mulResult & 0xFF;
            case 0x4217:
                return (mulResult >> 8) & 0xFF;

                // $4218-$421F — JOY1-JOY4: auto-read joypad data
            case 0x4218:
                return joy1Data & 0xFF;
            case 0x4219:
                return (joy1Data >> 8) & 0xFF;
            case 0x421A:
                return joy2Data & 0xFF;
            case 0x421B:
                return (joy2Data >> 8) & 0xFF;
            case 0x421C:
            case 0x421D:
            case 0x421E:
            case 0x421F:
                return 0; // controllers 3 and 4 not connected
        }

        // DMA channel registers ($4300-$437F)
        if (address >= 0x4300 && address <= 0x437F) {
            return memory.readDMARegister(address);
        }

        return openBus;
    }

    // =========================================================================
    //  Register write — handles CPU-side I/O registers ($2100-$437F)
    //
    //  Routes writes to the appropriate sub-system:
    //    $2100-$2133  PPU configuration registers
    //    $2140-$217F  APU communication ports
    //    $2180-$2183  WRAM data/address ports
    //    $4200        NMITIMEN: interrupt enable and auto-joy enable
    //    $4202-$4206  Hardware multiply/divide operands
    //    $4207-$420A  H/V IRQ position targets
    //    $420B        MDMAEN: general-purpose DMA trigger
    //    $420C        HDMAEN: HDMA channel enable
    //    $420D        MEMSEL: FastROM enable
    //    $4300-$437F  DMA channel registers
    //    $4800-$4807  S-DD1 registers (if present)
    // =========================================================================
    public void writeRegister(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;
        openBus = value;

        // PPU configuration registers
        if (address >= 0x2100 && address <= 0x2133) {
            ppu.writeRegister(address, value);
            return;
        }
        // APU communication ports
        if (address >= 0x2140 && address <= 0x217F) {
            int port = address & 3;
            pendingApuPortValues[port] = value;
            pendingApuPortMask |= 1 << port;
            return;
        }
        // S-DD1 registers
        if (address >= 0x4800 && address <= 0x4807 && memory.hasSDD1()) {
            memory.getSDD1().writeRegister(address, value);
            return;
        }
        // WRAM data/address ports
        if (address >= 0x2180 && address <= 0x2183) {
            switch (address) {
                case 0x2180:
                    memory.writeWRAM(wramAddress, value);
                    wramAddress = (wramAddress + 1) & 0x1FFFF;
                    return;
                case 0x2181:
                    wramAddress = (wramAddress & 0x1FF00) | (value & 0xFF);
                    return;
                case 0x2182:
                    wramAddress = (wramAddress & 0x100FF) | ((value & 0xFF) << 8);
                    return;
                case 0x2183:
                    wramAddress = (wramAddress & 0x0FFFF) | ((value & 0x01) << 16);
                    return;
            }
        }

        switch (address) {
                // $4200 — NMITIMEN: NMI enable, IRQ mode, auto-joypad enable
            case 0x4200:
                {
                    boolean wasNmiEnabled = nmiEnabled;
                    nmiEnabled = (value & 0x80) != 0;
                    irqMode = (value >> 4) & 0x03;
                    autoJoyRead = (value & 0x01) != 0;
                    // Edge-detect: if NMI was just enabled while NMI flag is set,
                    // schedule it after the SA-1 has accepted its bootstrap command.
                    boolean sa1BootstrapWait =
                            memory != null
                                    && memory.hasSA1()
                                    && memory.sa1.isWaitingForBootstrapCommand();
                    if (!sa1BootstrapWait
                            && !wasNmiEnabled
                            && nmiEnabled
                            && nmiFlag
                            && !nmiPending) {
                        nmiTriggerPos = scanlineMasterClock + 12;
                        if (nmiTriggerPos >= MASTER_CLOCKS_PER_SCANLINE) {
                            nmiTriggerPos = 0xFFFF;
                            nmiPending = true;
                            cpu.triggerNMI();
                        }
                    }
                    // Disabling IRQs clears the IRQ line immediately
                    if (irqMode == 0) {
                        irqFlag = false;
                        irqLine = false;
                        if (!irqExternal && !sa1IrqExternal) {
                            cpu.setIRQ(false);
                        }
                    }
                    return;
                }
                // $4201 — WRIO: programmable I/O port (no external device)
            case 0x4201:
                return;

                // $4202 — WRMPYA: multiplication operand A (8-bit)
            case 0x4202:
                mulA = value;
                return;
                // $4203 — WRMPYB: multiplication operand B — triggers multiply
            case 0x4203:
                mulB = value;
                mulResult = (mulA * mulB) & 0xFFFF;
                return;

                // $4204/$4205 — WRDIVL/H: division dividend (16-bit)
            case 0x4204:
                divA = (divA & 0xFF00) | (value & 0xFF);
                return;
            case 0x4205:
                divA = (divA & 0x00FF) | ((value & 0xFF) << 8);
                return;
                // $4206 — WRDIVB: division divisor — triggers divide
            case 0x4206:
                divB = value;
                if (divB == 0) {
                    divResult = 0xFFFF; // division by zero
                    mulResult = divA & 0xFFFF; // remainder = dividend
                } else {
                    divResult = (divA / divB) & 0xFFFF;
                    mulResult = (divA % divB) & 0xFFFF;
                }
                return;

                // $4207/$4208 — HTIMEL/H: H-IRQ target position (9-bit)
            case 0x4207:
                hIRQPos = (hIRQPos & 0x100) | (value & 0xFF);
                return;
            case 0x4208:
                hIRQPos = (hIRQPos & 0x0FF) | ((value & 0x01) << 8);
                return;
                // $4209/$420A — VTIMEL/H: V-IRQ target position (9-bit)
            case 0x4209:
                vIRQPos = (vIRQPos & 0x100) | (value & 0xFF);
                return;
            case 0x420A:
                vIRQPos = (vIRQPos & 0x0FF) | ((value & 0x01) << 8);
                return;

                // $420B — MDMAEN: trigger general-purpose DMA on selected channels
            case 0x420B:
                if (value != 0) {
                    memory.performDMA(value);
                    // Adjust pending NMI timing after DMA stalls the CPU
                    if (!nmiPending && nmiTriggerPos != 0xFFFF) {
                        nmiTriggerPos = scanlineMasterClock + NMI_DMA_DELAY;
                        if (nmiTriggerPos >= MASTER_CLOCKS_PER_SCANLINE) {
                            nmiTriggerPos = 0xFFFF;
                            nmiPending = true;
                            cpu.triggerNMI();
                        }
                    }
                }
                return;

                // $420C — HDMAEN: enable HDMA channels (bitmask)
            case 0x420C:
                hdmaChannels = value;
                hdmaEnabled = (value != 0);
                return;

                // $420D — MEMSEL: FastROM enable (bit 0)
            case 0x420D:
                fastROM = (value & 0x01) != 0;
                return;
        }

        // DMA channel configuration registers ($4300-$437F)
        if (address >= 0x4300 && address <= 0x437F) {
            memory.writeDMARegister(address, value);
        }
    }

    /** Called by the HDMA engine to mark a channel as having reached its end */
    public void markHDMAEnded(int channelMask) {
        hdmaEndedMask |= channelMask;
    }

    // =========================================================================
    //  Reset — returns the entire system to power-on state.
    //  Flushes battery-backed SRAM, resets all registers and sub-systems,
    //  and re-synchronises the audio output.
    // =========================================================================
    @Override
    public void reset() {
        if (memory != null) {
            memory.flushSRAM();
        }

        // Reset raster state
        currentScanline = 0;
        currentDot = 0;
        scanlineMasterClock = 0;
        spcCycleAccum = 0;
        pendingApuPortMask = 0;
        audioCount = 0;
        totalCycles = 0;

        // Reset interrupt state
        nmiEnabled = false;
        nmiPending = false;
        nmiFlag = false;
        nmiTriggerPos = 0xFFFF;
        irqEnabled = false;
        irqFlag = false;
        irqLine = false;
        irqExternal = false;
        sa1IrqExternal = false;
        irqMode = 0;
        hIRQPos = 0x1FF;
        vIRQPos = 0x1FF;

        // Reset math registers
        mulA = 0xFF;
        mulB = 0xFF;
        divA = 0xFFFF;
        divB = 0xFF;
        mulResult = 0;
        divResult = 0;
        divRemainder = 0;

        // Reset WRAM port and joypad state
        wramAddress = 0;
        autoJoyRead = false;
        autoJoyBusy = false;
        autoJoyCounter = 0;
        joy1Data = 0;
        joy2Data = 0;

        fastROM = false;
        openBus = 0;

        // Reset DMA/HDMA state
        hdmaEnabled = false;
        hdmaChannels = 0;
        hdmaInitPending = false;
        hdmaTransferPending = false;
        hdmaEndedMask = 0;
        inDMA = false;
        inHDMA = false;
        hdmaRanInDMA = 0;

        debugFrameCount = 0;
        vblankStartLine = 225;

        // Reset all sub-systems
        memory.reset();
        ppu.reset();
        apu.reset();
        controller.reset();
        super.reset();

        // Re-sync the audio buffer to prevent underruns
        SoundPlayer sp = apu.getSoundPlayer();
        if (sp != null) {
            sp.resync();
        }
        memory.loadSRAMFromFile();

        System.out.printf("SNES Reset - PC=$%06X%n", cpu.getProgramCounter());
    }

    /** Shuts down the emulator cleanly — flushes battery-backed SRAM and stops audio playback. */
    @Override
    public void dispose() {
        if (memory != null) {
            memory.flushSRAM();
        }
        SoundPlayer sp = apu.getSoundPlayer();
        if (sp != null) {
            sp.stop();
            sp.dispose();
        }
        super.dispose();
    }

    // =========================================================================
    //  Display and input interface
    // =========================================================================

    /** Returns the PPU's current fixed/backdrop colour for the screen border */
    public int getBorderColor() {
        int color = ppu.getFixedColor();
        if (display != null) {
            display.setBorderColor(color);
        }
        return color;
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        if (ppu != null) {
            ppu.setDisplay(value);
            display.setScaledDisplay(true);
        }
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return ppu != null ? ppu.getDisplaySize(large) : new Dimension(256, 224);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? (SNESPPU.USE_HIRES ? Display.SCALE_2X3 : Display.SCALE_3) : Display.SCALE_1;
    }

    @Override
    public void setPalette(int index) {
        // SNES uses a 15-bit direct-colour palette — no external palette switching
    }

    // =========================================================================
    //  Keyboard input — maps host key events to SNES controller buttons
    //  and debug toggles.
    //
    //  F5/F9:  save/load state slot 0
    //  F10:    toggle controller 1
    //  F11:    open PPU debugger
    //  1-5:    toggle individual BG layers and sprites
    // =========================================================================
    @Override
    public void keyPressed(KeyEvent e) {
        int code = e.getKeyCode();
        if (code == KeyEvent.VK_F5) {
            saveState();
            return;
        }
        if (code == KeyEvent.VK_F9) {
            loadState();
            return;
        }
        if (code == KeyEvent.VK_F10) {
            controller.setEnabled(1, !controller.isEnabled(1));
            display.showMessage(40, 10, "CONTROLLER 1: " + controller.isEnabled(1));
        }
        controller.keyPressed(code);
    }

    /** Saves a complete emulator snapshot beside the active ROM (slot 0). */
    public void saveState() {
        if (cartridge == null || cartridge.getFilename() == null) {
            showStateMessage("NO CARTRIDGE");
            return;
        }
        boolean resume = running;
        try {
            // F5 arrives on the UI thread while the CPU thread is still
            // changing RAM/PPU/GSU state. Snapshot only at an instruction
            // boundary, otherwise a state can contain half a DMA transfer.
            if (resume) stop();
            File file = new File(deriveSaveStatePath(cartridge.getFilename()));
            SNESaveState.capture(this).write(file);
            System.out.println("SNES state saved: " + file.getPath());
            showStateMessage("STATE SAVED");
        } catch (Exception ex) {
            System.err.println("SNES state save failed: " + ex.getMessage());
            showStateMessage("STATE SAVE FAILED");
        } finally {
            if (resume) start();
        }
    }

    /** Restores slot 0 without reloading/resetting the current cartridge. */
    public void loadState() {
        if (cartridge == null || cartridge.getFilename() == null) {
            showStateMessage("NO CARTRIDGE");
            return;
        }
        File file = new File(deriveSaveStatePath(cartridge.getFilename()));
        if (!file.exists()) {
            showStateMessage("NO STATE IN SLOT 0");
            return;
        }
        boolean resume = running;
        try {
            if (resume) stop();
            SNESaveState.read(file).restore(this);
            SoundPlayer player = apu.getSoundPlayer();
            if (player != null) player.resync();
            System.out.println("SNES state loaded: " + file.getPath());
            showStateMessage("STATE LOADED");
        } catch (Exception ex) {
            System.err.println("SNES state load failed: " + ex.getMessage());
            showStateMessage("STATE LOAD FAILED");
        } finally {
            if (resume) start();
        }
    }

    protected String deriveSaveStatePath(String romFilename) {
        int dot = romFilename.lastIndexOf('.');
        return dot >= 0 ? romFilename.substring(0, dot) + ".ss0" : romFilename + ".ss0";
    }

    private void showStateMessage(String message) {
        if (display != null) display.showMessage(10, 10, message, 128, 60);
    }

    @Override
    public void keyReleased(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.VK_F11) {
            ppu.openDebugger();
        }
        // Number keys toggle individual rendering layers for debugging
        if (e.getKeyCode() == KeyEvent.VK_1) {
            ppu.enableBackground(0, !ppu.isBackgroundEnabled(0));
            display.showMessage(
                    10,
                    10,
                    "Background 1 " + (ppu.isBackgroundEnabled(0) ? "enabled" : "disabled"));
        }
        if (e.getKeyCode() == KeyEvent.VK_2) {
            ppu.enableBackground(1, !ppu.isBackgroundEnabled(1));
            display.showMessage(
                    10,
                    10,
                    "Background 2 " + (ppu.isBackgroundEnabled(1) ? "enabled" : "disabled"));
        }
        if (e.getKeyCode() == KeyEvent.VK_3) {
            ppu.enableBackground(2, !ppu.isBackgroundEnabled(2));
            display.showMessage(
                    10,
                    10,
                    "Background 3 " + (ppu.isBackgroundEnabled(2) ? "enabled" : "disabled"));
        }
        if (e.getKeyCode() == KeyEvent.VK_4) {
            ppu.enableBackground(3, !ppu.isBackgroundEnabled(3));
            display.showMessage(
                    10,
                    10,
                    "Background 4 " + (ppu.isBackgroundEnabled(3) ? "enabled" : "disabled"));
        }
        if (e.getKeyCode() == KeyEvent.VK_5) {
            ppu.enableSprites(!ppu.isSpritesEnabled());
            display.showMessage(
                    10, 10, "Sprites " + (ppu.isSpritesEnabled() ? "enabled" : "disabled"));
        }
        controller.keyReleased(e.getKeyCode());
    }

    @Override
    public void displayLostFocus() {
        controller.reset();
        if (debug) {
            System.out.println("Display Lost Focus");
        }
    }

    // =========================================================================
    //  ROM loading
    //
    //  Accepts .sfc, .smc, .fig, and .rom files. If a .srm (battery save)
    //  filename is given, the extension is replaced with .sfc before loading.
    //  After loading, the TV system is updated based on the cartridge's region
    //  byte, and all sub-systems are reset.
    // =========================================================================
    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase();
        if (lower.endsWith(".srm")) {
            name = name.replace(".srm", ".sfc");
        }
        lower = name.toLowerCase();
        if (lower.endsWith(".sfc")
                || lower.endsWith(".smc")
                || lower.endsWith(".fig")
                || lower.endsWith(".rom")) {
            loadROM(name);
        } else {
            throw new Exception("Unsupported file type: " + name);
        }
    }

    /** Loads a ROM from a filename (resolves the path via the base path) */
    public void loadROM(String filename) throws Exception {
        if (memory != null) {
            memory.flushSRAM();
        }
        InputStream in = openFile(filename);
        try {
            loadROM(in, filename);
        } finally {
            in.close();
        }
    }

    /**
     * Loads a ROM from an input stream, parses the cartridge header, configures the memory mapper,
     * and resets the system.
     */
    public void loadROM(InputStream in, String filename) throws Exception {
        // A frontend may call this method directly.  Never replace a live
        // cartridge while the 65C816 is executing from its old ROM.
        boolean restartAfterLoad = isRunning();
        if (restartAfterLoad) {
            stop();
        }
        try {
            // This overload is also used by front ends that do not pass through
            // loadROM(String), so flush the old save before replacing its memory.
            if (memory != null) {
                memory.flushSRAM();
            }
            cartridge = new SNESCartridge();
            cartridge.load(in, filename);
            updateTVSystem(cartridge);
            String info = "";

            info += ("=== SNES ROM Info ===\n");
            info += ("Title:     " + cartridge.getTitle() + "\n");
            info += ("Mapping:   " + cartridge.getMappingName() + "\n");
            info += ("ROM Size:  " + (cartridge.getROMSize() / 1024) + " KB\n");
            info += ("RAM Size:  " + (cartridge.getROMSize() / 1024) + " KB\n");
            System.out.printf("RAM Size: " + (cartridge.getRAMSize() / 1024) + " KB\n");
            if (cartridge.getCoprocessorRAMSize() > 0) {
                info += ("CoPro RAM: " + (cartridge.getCoprocessorRAMSize() / 1024) + " KB\n");
            }
            info += ("TV System: " + (isPAL ? "PAL" : "NTSC") + "\n");
            info += ("=====================\n");
            if (display != null) {
                display.showMessage(10, 10, info, 128, 50);
            }

            memory.loadCartridge(cartridge);
            apu.reset();
            reset();
        } finally {
            if (restartAfterLoad) {
                start();
            }
        }
    }

    /**
     * Examines the cartridge's region byte and switches between NTSC and PAL timing if the detected
     * region differs from the current setting.
     */
    protected void updateTVSystem(SNESCartridge cart) {
        int region = cart.getRegion();
        boolean palFromRegion;
        switch (region) {
            case 0x00: // Japan
            case 0x01: // North America
            case 0x0D: // South Korea
                palFromRegion = false;
                break;
            case 0x02: // Europe
            case 0x03: // Scandinavia
            case 0x04: // Finland
            case 0x05: // Denmark
            case 0x06: // France
            case 0x07: // Netherlands
            case 0x08: // Spain
            case 0x09: // Germany
            case 0x0A: // Italy
            case 0x0B: // China
            case 0x0C: // Indonesia
                palFromRegion = true;
                break;
            default:
                palFromRegion = isPAL;
                break;
        }
        if (palFromRegion != isPAL) {
            System.out.printf(
                    "TV System: %s -> %s (region=$%02X)%n",
                    isPAL ? "PAL" : "NTSC", palFromRegion ? "PAL" : "NTSC", region);
            isPAL = palFromRegion;
            cpuCyclesPerSecond = isPAL ? CYCLES_PER_SECOND_PAL : CYCLES_PER_SECOND_NTSC;
            masterClock = isPAL ? MASTER_CLOCK_PAL : MASTER_CLOCK_NTSC;
            totalScanlines = isPAL ? SCANLINES_PAL : SCANLINES_NTSC;
            ppu.setPAL(isPAL);
            SoundPlayer sp = apu.getSoundPlayer();
            if (sp != null) {
                audioAdd = sp.getClockAdder(AUDIO_TEST, masterClock);
            }
        }
    }

    // =========================================================================
    //  Debug control and public accessors
    // =========================================================================

    /** Enables or disables debug logging on all sub-systems */
    public void setDebug(boolean debug) {
        this.debug = debug;
        controller.setDebug(debug);
        if (apu != null) {
            apu.setDebug(debug);
        }
        if (memory != null && memory.getSuperFX() != null) {
            memory.getSuperFX().setDebug(debug);
        }
    }

    public boolean isDebug() {
        return debug;
    }

    public boolean isInDMA() {
        return inDMA;
    }

    public boolean isInHDMA() {
        return inHDMA;
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    public SNESPPU getPPU() {
        return ppu;
    }

    public SNESAPU getAPU() {
        return apu;
    }

    public SNESController getController() {
        return controller;
    }

    public SNESCartridge getCartridge() {
        return cartridge;
    }

    public int getCurrentScanline() {
        return currentScanline;
    }

    public int getCurrentDot() {
        return currentDot;
    }

    public boolean isFastROM() {
        return fastROM;
    }

    public int getOpenBus() {
        return openBus;
    }

    public boolean isPAL() {
        return isPAL;
    }

    public int getVBlankStartLine() {
        return vblankStartLine;
    }
}
