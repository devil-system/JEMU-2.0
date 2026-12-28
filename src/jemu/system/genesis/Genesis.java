/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Sega Mega Drive/Genesis hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.genesis;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import jemu.core.cpu.MC68000;
import jemu.core.cpu.Processor;
import jemu.core.cpu.Z80;
import jemu.core.device.Computer;
import jemu.core.device.InterruptAcknowledgeDevice;
import jemu.core.device.sound.SoundPlayer;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.Diss68000;

public class Genesis extends Computer implements InterruptAcknowledgeDevice {
    private static final int MAX_ROM_SIZE = 8 * 1024 * 1024;

    /* ══════════════════════════════════════════════════════════════
       CLOCK CONSTANTS
       ══════════════════════════════════════════════════════════════
       Master clocks:
         NTSC: 53.693175 MHz  →  68K = master/7  ≈ 7.670 MHz
         PAL:  53.203424 MHz  →  68K = master/7  ≈ 7.600 MHz
       Z80 & PSG = master/15 ≈ 3.579 MHz (NTSC) / 3.547 MHz (PAL)
       YM2612 runs at the same clock as the 68K (7.67 MHz NTSC)
       FM internal divider is inside the YM2612 chip itself.
    */

    private static final int MASTER_CLOCK_NTSC = 53693175;
    private static final int MASTER_CLOCK_PAL = 53203424;

    private static final int CPU_CLOCK_NTSC = MASTER_CLOCK_NTSC / 7; // ~7,670,454
    private static final int CPU_CLOCK_PAL = MASTER_CLOCK_PAL / 7; // ~7,600,489

    private static final int Z80_CLOCK_NTSC = MASTER_CLOCK_NTSC / 15; // ~3,579,545
    private static final int Z80_CLOCK_PAL = MASTER_CLOCK_PAL / 15; // ~3,546,895

    private static final int PSG_CLOCK_NTSC = Z80_CLOCK_NTSC;
    private static final int PSG_CLOCK_PAL = Z80_CLOCK_PAL;

    // Scanline timing: 3420 master clocks per line → 3420/7 ≈ 488.57 68K cycles/line
    // We use a fractional accumulator for accuracy
    private static final int MCLK_PER_LINE = 3420;

    /* ══════════════════════════════════════════════════════════════
    INSTANCE STATE
    ══════════════════════════════════════════════════════════════ */

    private int cpuClock = CPU_CLOCK_NTSC;
    private int psgClock = PSG_CLOCK_NTSC;
    private int z80Clock = Z80_CLOCK_NTSC;
    private int ymClock = CPU_CLOCK_NTSC;
    private int linesPerFrame = GenesisVDP.LINES_PER_FRAME_NTSC;

    // Fractional cycle-per-line tracking
    private int cyclesPerLineWhole; // integer part of mclk_per_line / 7
    private int cyclesPerLineFracNum; // fractional numerator
    private int cyclesPerLineFracDen; // fractional denominator (always 7)
    private int lineFracAccum; // fractional accumulator

    private final GenesisCartridge cartridge = new GenesisCartridge();
    private final GenesisController controller = new GenesisController();
    private final Disassembler disassembler = new Diss68000();

    private final MC68000 cpu;
    private final Z80 z80;
    private final GenesisMemory memory;
    private final GenesisZ80Bus z80Bus;
    private final GenesisVDP vdp;
    private final GenesisPSG psg;
    private final GenesisYM2612 ym;
    private final GenesisAudioProcessor audio;

    private int lineCycles;
    private int currentLineCycleTarget;
    private int currentLine;
    private int currentIPL;
    private long z80CycleBudget;
    private boolean cartridgeLoaded;
    private int frameCounter;

    /* ══════════════════════════════════════════════════════════════
    CONSTRUCTOR
    ══════════════════════════════════════════════════════════════ */

    protected boolean isPAL, isNTSC;

    public Genesis(String name) {
        super(name);
        setBasePath("genesis");
        String lowerName = name == null ? "" : name.toLowerCase();
        isPAL = lowerName.contains("pal");
        isNTSC = lowerName.contains("ntsc");

        memory = new GenesisMemory(cartridge);
        cpu = new Genesis68000(cpuClock, memory);
        z80Bus = new GenesisZ80Bus(memory);
        z80 = new Z80(z80Clock);
        vdp = new GenesisVDP();
        psg = new GenesisPSG();
        ym = new GenesisYM2612(ymClock);
        audio = new GenesisAudioProcessor(psg, ym);

        // The PSG creates its own SoundPlayer internally – we don't use it
        // because audio is mixed through GenesisAudioProcessor instead.
        disposeChipOwnedPlayer(psg.getSoundPlayer());

        // Wire up components
        memory.setVDP(vdp);
        memory.setController(controller);
        memory.setPSG(psg);
        memory.setYM2612(ym);
        vdp.setMemory(memory);
        vdp.setTimingSource(() -> currentLine, () -> lineCycles * 7);

        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        cpu.setInterruptDevice(this);
        z80.setMemoryDevice(z80Bus);

        psg.setClockSpeed(psgClock);
        audio.setClockSpeed(cpuClock, psgClock);

        computeCyclesPerLine();
        if (isPAL || isNTSC) {
            configureRegion(isPAL);
        }

        addDevice(vdp, "VDP");
        addDevice(psg, "PSG");
        addDevice(ym, "YM2612");
        addDevice(audio, "Audio");
    }

    private static void disposeChipOwnedPlayer(SoundPlayer soundPlayer) {
        if (soundPlayer != null) {
            soundPlayer.dispose();
        }
    }

    /* ══════════════════════════════════════════════════════════════
    INITIALISE / RESET
    ══════════════════════════════════════════════════════════════ */

    @Override
    public void initialise() {
        byte[] bios = getRom(romPath + "bios_MD.bin");
        memory.loadBios(bios);
        cartridge.load(name, bios);
        setTimer(audio.getSoundPlayer());
        super.initialise();
        audio.play();
    }

    @Override
    public void reset() {
        // Reset timing state first
        lineCycles = 0;
        currentLine = 0;
        currentIPL = 0;
        z80CycleBudget = 0;
        lineFracAccum = 0;
        frameCounter = 0;

        // Reset all hardware
        memory.reset();
        vdp.reset();
        vdp.setPAL(linesPerFrame == GenesisVDP.LINES_PER_FRAME_PAL);
        controller.reset();
        psg.reset();
        psg.resetVolume();
        ym.reset();
        z80.reset();
        z80.clearInterrupt(1);

        // Set initial interrupt state
        currentIPL = 0;
        cpu.setIPL(0);

        // Apply version register from cartridge
        if (cartridgeLoaded) {
            memory.setVersionRegister(
                    buildVersionRegister(linesPerFrame == GenesisVDP.LINES_PER_FRAME_PAL));
        }

        computeCurrentLineCycleTarget();

        // Computer.reset() resets and starts the 68K CPU
        super.reset();

        audio.resetAudioTiming();
    }

    /* ══════════════════════════════════════════════════════════════
       MAIN EXECUTION LOOP
       ══════════════════════════════════════════════════════════════

       The 68K CPU calls cycle() after each clock cycle.
       We use this to drive the Z80, audio, and VDP scanline timing.
    */

    @Override
    public void cycle() {
        lineCycles++;

        // Drive Z80
        clockZ80OneCycle();

        // Drive audio mixer
        audio.cycle();

        // End of scanline?
        if (lineCycles >= currentLineCycleTarget) {
            lineCycles = 0;
            endScanline();
        }
    }

    /* ── Z80 clocking ── */

    private void clockZ80OneCycle() {
        // Check for pending Z80 reset
        if (memory.consumeZ80ResetPending()) {
            z80.reset();
            z80CycleBudget = 0;
            return;
        }

        // If Z80 is not running (held in reset or bus granted to 68K), don't clock it
        if (!memory.isZ80Running()) {
            // Prevent budget from growing unbounded while stopped
            if (z80CycleBudget > (long) cpuClock) {
                z80CycleBudget = (long) cpuClock;
            }
            return;
        }

        // Accumulate Z80 cycle budget
        // For every 68K cycle, the Z80 gets (z80Clock / cpuClock) cycles.
        // We track this as a fractional budget in units of cpuClock.
        z80CycleBudget += z80Clock;

        while (z80CycleBudget >= cpuClock) {
            long before = z80.getCycles();
            z80.step();
            long elapsed = z80.getCycles() - before;
            if (elapsed <= 0) elapsed = 1;

            z80CycleBudget -= elapsed * (long) cpuClock;
        }

        // Clamp to prevent excessive negative drift
        long lowerBound = -32L * cpuClock;
        if (z80CycleBudget < lowerBound) {
            z80CycleBudget = lowerBound;
        }
    }

    /* ── Scanline processing ── */

    private void endScanline() {
        // Begin frame on first visible line
        if (currentLine == 0) {
            vdp.beginFrame();
        }

        // Render current scanline
        vdp.renderLine(currentLine);
        if (vdp.isZ80InterruptLineAsserted()) {
            z80.setInterrupt(1);
        } else {
            z80.clearInterrupt(1);
        }

        // Update interrupt priority level
        updateIPL();

        // Advance to next line
        currentLine++;

        if (currentLine >= linesPerFrame) {
            currentLine = 0;
            endFrame();
        }

        // Recompute cycle target for next line (handles fractional cycles)
        computeCurrentLineCycleTarget();
    }

    private void endFrame() {
        vdp.endFrame();
        frameCounter++;

        // Update display
        if (display != null) {
            // frameSkip: 0 = render every frame, 1 = every other, etc.
            if (frameSkip == 0 || (frameCounter % (frameSkip + 1)) == 0) {
                display.updateImage(true);
            }
        }

        syncProcessor();
    }

    /* ══════════════════════════════════════════════════════════════
       INTERRUPT HANDLING
       ══════════════════════════════════════════════════════════════

       Genesis interrupt priority (active-high, directly wired):
         Level 6: V-Blank interrupt (active during VBlank if enabled in VDP)
         Level 4: H-Blank interrupt (per-line, if enabled in VDP)
         Level 2: External interrupt (active from controller TH pin – rarely used)

       The 68K uses autovectors on the Genesis (active-low IPL pins directly
       determine the vector without an external acknowledge cycle).
    */

    private void updateIPL() {
        int level = 0;

        // Level 2: External interrupt (active from expansion/controller port)
        // Not commonly used, but provided for completeness
        if (vdp.isExternalInterruptPending()) {
            level = 2;
        }

        // Level 4: H-Blank interrupt
        if (vdp.isHInterruptPending()) {
            level = 4;
        }

        // Level 6: V-Blank interrupt (highest priority)
        if (vdp.isVInterruptPending()) {
            level = 6;
        }

        if (level != currentIPL) {
            currentIPL = level;
            cpu.setIPL(level);
        }
    }

    /**
     * Called by the 68K CPU when it acknowledges an interrupt. On the Genesis, interrupts use
     * autovectors, so we return the appropriate autovector number (level + 24) or -1 to signal
     * autovector mode if the CPU handles it internally.
     */
    @Override
    public int acknowledgeInterrupt(int level) {
        switch (level) {
            case 6:
                vdp.clearVInterrupt();
                break;
            case 4:
                vdp.clearHInterrupt();
                break;
            case 2:
                // External interrupt acknowledge
                vdp.clearExternalInterrupt();
                break;
            default:
                break;
        }

        // Re-evaluate interrupt state after clearing the acknowledged one
        // Do NOT blindly set currentIPL to 0; there may be a lower-priority
        // interrupt still pending.
        updateIPL();

        // Return -1 to indicate autovector mode (the 68K will compute the
        // vector from the level: vector = 24 + level)
        return -1;
    }

    /* ══════════════════════════════════════════════════════════════
    ROM LOADING
    ══════════════════════════════════════════════════════════════ */

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] data = getFile(name, MAX_ROM_SIZE, true);
        if (data == null || data.length == 0) {
            throw new Exception("Could not load Genesis ROM: " + name);
        }

        cartridge.load(name, data);

        // Load SRAM if it exists
        try {
            loadSRAM(name);

        } catch (Exception ex) {
        }
        boolean palTiming = isPAL ? true : (isNTSC ? false : cartridge.isPAL());
        configureRegion(palTiming);
        cartridgeLoaded = true;
        reset();

        // Verify checksum (informational only)
        boolean checksumOk = cartridge.verifyChecksum();

        System.out.println(
                "Genesis ROM loaded: "
                        + cartridge.getDisplayName()
                        + " ("
                        + cartridge.getSize()
                        + " bytes)"
                        + (palTiming ? " [PAL]" : " [NTSC]")
                        + ((isPAL || isNTSC) ? " [forced]" : "")
                        + (cartridge.hasSRAM() ? " [SRAM]" : "")
                        + (checksumOk ? "" : " [CHECKSUM MISMATCH]"));
    }

    /** Attempt to load SRAM data from a .srm file alongside the ROM. */
    private void loadSRAM(String romName) {
        if (!cartridge.hasSRAM()) return;

        try {
            String sramName = romName.replaceAll("\\.[^.]+$", ".srm");
            byte[] sramData = getFile(sramName);
            if (sramData != null && sramData.length > 0) {
                cartridge.setSRAM(sramData);
                System.out.println("SRAM loaded from: " + sramName);
            }
        } catch (Exception e) {
            // SRAM file not found or unreadable – that's OK
        }
    }

    /* ── Region / timing configuration ── */

    private void configureRegion(boolean pal) {
        if (pal) {
            cpuClock = CPU_CLOCK_PAL;
            psgClock = PSG_CLOCK_PAL;
            z80Clock = Z80_CLOCK_PAL;
            ymClock = CPU_CLOCK_PAL;
            linesPerFrame = GenesisVDP.LINES_PER_FRAME_PAL;
        } else {
            cpuClock = CPU_CLOCK_NTSC;
            psgClock = PSG_CLOCK_NTSC;
            z80Clock = Z80_CLOCK_NTSC;
            ymClock = CPU_CLOCK_NTSC;
            linesPerFrame = GenesisVDP.LINES_PER_FRAME_NTSC;
        }

        computeCyclesPerLine();

        cpu.setCyclesPerSecond(cpuClock);
        z80.setCyclesPerSecond(z80Clock);
        psg.setClockSpeed(psgClock);
        ym.setClockSpeed(ymClock);
        audio.setClockSpeed(cpuClock, psgClock);

        memory.setVersionRegister(buildVersionRegister(pal));

        vdp.setPAL(pal);
    }

    private int buildVersionRegister(boolean palTiming) {
        int version = 0x20;
        if (cartridge.isOverseas()) {
            version |= 0x80;
        }
        if (palTiming) {
            version |= 0x40;
        }
        return version;
    }

    /**
     * Compute fractional cycles-per-line for accurate scanline timing. MCLK_PER_LINE (3420) / 7 =
     * 488 remainder 4 So each line is 488 or 489 68K cycles, with the fractional part distributed
     * evenly across lines.
     */
    private void computeCyclesPerLine() {
        cyclesPerLineWhole = MCLK_PER_LINE / 7; // 488
        cyclesPerLineFracNum = MCLK_PER_LINE % 7; // 4
        cyclesPerLineFracDen = 7;
        lineFracAccum = 0;
    }

    /**
     * Compute the exact cycle target for the current scanline, accounting for fractional cycle
     * accumulation.
     */
    private void computeCurrentLineCycleTarget() {
        currentLineCycleTarget = cyclesPerLineWhole;
        lineFracAccum += cyclesPerLineFracNum;
        if (lineFracAccum >= cyclesPerLineFracDen) {
            lineFracAccum -= cyclesPerLineFracDen;
            currentLineCycleTarget++;
        }
    }

    /* ══════════════════════════════════════════════════════════════
    DISPLAY
    ══════════════════════════════════════════════════════════════ */

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        vdp.setDisplay(value);
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return vdp.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    @Override
    public int getBorderColor() {
        int color = vdp.getBackdropColor();
        if (display != null) {
            display.setBorderColor(color);
        }
        return color;
    }

    @Override
    public void setPalette(int index) {
        // Genesis uses its own palette system via CRAM, no external palette switching
    }

    /* ══════════════════════════════════════════════════════════════
    INPUT
    ══════════════════════════════════════════════════════════════ */

    @Override
    public void keyPressed(KeyEvent e) {
        controller.keyPressed(e.getKeyCode());
    }

    @Override
    public void keyReleased(KeyEvent e) {
        controller.keyReleased(e.getKeyCode());
    }

    @Override
    public void displayLostFocus() {
        controller.reset();
    }

    /* ══════════════════════════════════════════════════════════════
    ACCESSORS
    ══════════════════════════════════════════════════════════════ */

    @Override
    public GenesisMemory getMemory() {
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

    public GenesisCartridge getCartridge() {
        return cartridge;
    }

    public GenesisVDP getVDP() {
        return vdp;
    }

    public GenesisController getController() {
        return controller;
    }

    public Z80 getZ80() {
        return z80;
    }

    /* ══════════════════════════════════════════════════════════════
    PORT I/O (unused on Genesis – no Z80-style I/O ports on 68K)
    ══════════════════════════════════════════════════════════════ */

    @Override
    public int readPort(int port) {
        return 0xFF;
    }

    @Override
    public void writePort(int port, int value) {
        // No port-based I/O on the 68K bus
    }

    /* ══════════════════════════════════════════════════════════════
    DISPOSE
    ══════════════════════════════════════════════════════════════ */

    @Override
    public void dispose() {
        // Save SRAM before disposing if cartridge has battery-backed RAM
        // (would need the ROM filename stored for this – omitted here as
        //  saveSRAM logic depends on the host file system API)

        audio.disposePlayer();
        super.dispose();
    }
}
