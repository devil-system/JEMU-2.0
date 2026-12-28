/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates SAM Coupe hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.samcoupe;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import jemu.core.cpu.Processor;
import jemu.core.device.Computer;
import jemu.core.device.DeviceMapping;
import jemu.core.device.memory.Memory;
import jemu.core.device.storage.floppy.Drive;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.DissZ80;

/**
 * SAM Coupé (Miles Gordon Technology, 1989): Z80B at 6 MHz, ASIC video (4 modes, 128-colour palette
 * through 16 CLUT registers), 512 KB RAM in 16K pages banked through LMPR/HMPR, 32 KB ROM.
 * Reference is Simon Owen's SimCoupe (SAM.h/SAMIO.cpp/Memory.cpp/Frame.cpp/Keyboard.cpp); ported
 * constants and semantics live in {@link SamAsic} and below.
 *
 * <p>v1 scope: boot to SAM BASIC, all four screen modes, keyboard, frame interrupt and ASIC startup
 * delay. Not yet: SAA1099 sound (writes are accepted and ignored), contention wait states,
 * floppy/MIDI/etc.
 */
public class SamCoupe extends Computer {

    public static final int CLOCK_HZ = 6000000;
    private static final int CYCLES_PER_LINE = 384;
    private static final int LINES_PER_FRAME = 312;
    private static final int CYCLES_PER_FRAME = CYCLES_PER_LINE * LINES_PER_FRAME;
    /** CPU cycles after power-on before the ASIC answers I/O (~49 ms). */
    private static final long ASIC_STARTUP_CYCLES = 291675;

    private static final int INT_ACTIVE_CYCLES = 128;

    private static final int PAGE_SIZE = 0x4000;
    private static final int ROM0 = 32;
    private static final int ROM1 = 33;

    /* ASIC interrupts remain asserted for their entire 128-T pulse.
     * A Z80 acknowledge does not clear the source (SimCoupe Events.cpp). */
    private final SamCPU z80 = new SamCPU(this);
    private final DissZ80 disassembler = new DissZ80();
    private final SamAsic asic = new SamAsic();
    private final SamMemory memory = new SamMemory();

    /* 32 internal 16K RAM pages + 2 ROM pages */
    private final byte[][] pages = new byte[34][];
    /* which pages[.] is visible in CPU sections A-D (0x0000/4000/8000/C000) */
    private final int[] section = new int[4];

    private long totalCycles;
    private int frameCycles;
    /* Renderer cursor: commit elapsed beam positions before video changes. */
    private int lastRenderedLine;
    private int renderedCycles;
    /* LINE-INT register (port 0xF9 write): active when < 192, fires each
     * frame when the raster reaches the line (SimCoupe out_line). */
    private int lineReg = 0x1ff;
    private boolean framePulse;
    private boolean linePulse;
    private long frameCount;
    private boolean irq;

    /* keyboard: 9 rows, active low (see SamKeyboard) */
    private final SamKeyboard keyboard = new SamKeyboard();
    /** Blue Alpha SAM Mouse (nibble protocol shares port 0xFE/0xFF). */
    private final SamMouse mouse = new SamMouse(this);

    /* MGT disk interface: WD1772 (VL1772) at ports 0xE0-0xE7 (drive 1) and
     * 0xF0-0xF7 (drive 2), register = A0/A1, head/side = A2 (SimCoupe
     * SAMIO.h FLOPPY1_BASE/FLOPPY2_BASE).  The plain ROM has no interface
     * ROM: BOOT checks DOSFLG (5BC2) and raises RST 8 "NO DOS" (A=0x35) or
     * "Loading error" (0x13).  Like SimCoupe's Rst8Hook/dosboot option we
     * catch that trap once when a disk is inserted and re-enter the ROM's
     * own boot executor BOOTEX (samrom.map), which then drives our FDC. */
    private final Drive[] floppies = {new Drive(2), new Drive(2)};
    private final SamFdc fdcA = new SamFdc();
    private final SamFdc fdcB = new SamFdc();
    private boolean bootHookArmed;
    private static final int SPEAKER_AMP = 48;
    private int speakerOn;
    private boolean dosBootActive;
    private boolean dosBooted;
    private boolean restoreDiskOnReset = true;
    private jemu.core.device.storage.floppy.DiscImage realDisc;

    /* One SAA1099 with stereo outputs, plus audio pacing. */
    private static final int AUDIO_TEST = 0x40000000;
    private int audioAdd;
    private int audioCount;
    private final int[] saaOut = new int[2];
    private final jemu.core.device.sound.SoundPlayer beeper =
            jemu.core.device.sound.SoundUtil.getSoundPlayer(true);
    private final SamSaa saaL = new SamSaa(beeper.getSampleRate());
    /* Blue Alpha VoiceBox speech synthesizer (SP0256-AL2, port 0xff7f). */
    private final SamSp0256 speech = new SamSp0256(beeper.getSampleRate());
    private java.io.OutputStream audioDump;

    public SamCoupe(String name) {
        super(name);
        setBasePath("samcoupe");
        for (int i = 0; i < 32; i++) {
            byte[] p = new byte[PAGE_SIZE];
            for (int a = 0; a < PAGE_SIZE; a++) {
                p[a] = 0; // SAM power-on RAM zeroed (SimCoupe/zx84 behavior)
            }
            pages[i] = p;
        }
        pages[ROM0] = new byte[PAGE_SIZE];
        pages[ROM1] = new byte[PAGE_SIZE];
        resetKeys();
        z80.setMemoryDevice(memory);
        z80.addInputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));
        z80.setCycleDevice(this);

        fdcA.setDrive(floppies[0]);
        fdcB.setDrive(floppies[1]);
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    public Processor getProcessor() {
        return z80;
    }

    @Override
    public Drive[] getFloppyDrives() {
        return floppies;
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    @Override
    public void initialise() {
        byte[] rom = getRom(romPath + "samcoupe.rom");
        System.out.println(
                "SAM ROM: " + (rom == null ? "NOT FOUND" : rom.length + " bytes loaded"));
        byte[] vox = hasRom(romPath + "sp0256-al2.bin") ? getRom(romPath + "sp0256-al2.bin") : null;
        if (vox != null) {
            speech.loadRom(0x1000, vox);
        }
        System.out.println(
                "VoiceBox: " + (vox == null ? "sp0256-al2.bin NOT FOUND" : "SP0256-AL2 loaded"));
        if (rom != null) {
            System.arraycopy(rom, 0, pages[ROM0], 0, Math.min(rom.length, PAGE_SIZE));
            if (rom.length > PAGE_SIZE) {
                System.arraycopy(
                        rom,
                        PAGE_SIZE,
                        pages[ROM1],
                        0,
                        Math.min(rom.length - PAGE_SIZE, PAGE_SIZE));
            }
        }
        super.initialise();
        audioAdd = beeper.getClockAdder(AUDIO_TEST, CLOCK_HZ);
        setTimer(beeper);
        beeper.play();
        String dump = System.getProperty("samcoupe.audiodump");
        if (dump != null) {
            try {
                audioDump = new java.io.BufferedOutputStream(new java.io.FileOutputStream(dump));
            } catch (java.io.FileNotFoundException ex) {
                System.err.println("audiodump: " + ex);
            }
        }
    }

    @Override
    public void reset() {
        audioCount = 0;
        saaL.reset();
        speech.reset();
        mouse.reset();
        speakerOn = 0;
        beeper.resync();
        z80.reset();
        asic.vmpr = 0;
        asic.lmpr = 0;
        asic.hmpr = 0;
        asic.border = 0;
        asic.lpen = asic.hpen = 0;
        java.util.Arrays.fill(asic.clut, 0);
        totalCycles = 0;
        frameCycles = 0;
        frameCount = 0;
        lastRenderedLine = 0;
        renderedCycles = 0;
        if (restoreDiskOnReset && dosBootActive && realDisc != null) {
            floppies[0].setDisc(Drive.BOTH_HEADS, realDisc);
        }
        if (restoreDiskOnReset) {
            dosBootActive = false;
            realDisc = null;
        }
        bootHookArmed = floppies[0].getDisc(Drive.HEAD_0) != null;
        fdcA.reset();
        fdcB.reset();
        lineReg = 0x1ff;
        framePulse = false;
        linePulse = false;
        irq = false;
        z80.clearInterrupt(1);
        resetKeys();
        updatePaging();
    }

    private void reenterBootex() {
        /* BOOTEX expects the fresh-boot state of these sysvars */
        memory.writeByte(0x511e, 0);
        memory.writeByte(0x511f, 0);
        z80.setPC(0xD8E5); /* BOOTEX */
    }

    /** ROM boot check: 4 bytes at sector+0x100 vs "BOOT" (bits 5/7 ignored). */
    private boolean diskHasBootBlock() {
        jemu.core.device.storage.floppy.DiscImage disc = floppies[0].getDisc(Drive.HEAD_0);
        if (disc == null) {
            return false;
        }
        byte[] s = disc.readSector(4, 0, 4, 0, 1, 2);
        if (s == null || s.length < 0x104) {
            return false;
        }
        int[] magic = {0x42, 0x4f, 0x4f, 0xd4};
        for (int i = 0; i < 4; i++) {
            if ((((s[0x100 + i] & 0xff) ^ magic[i]) & 0x5f) != 0) {
                return false;
            }
        }
        return true;
    }

    private void resetKeys() {
        keyboard.reset();
    }

    /* --------------------------- paging ------------------------------ */

    private void updatePaging() {
        section[0] = (asic.lmpr & 0x20) == 0 ? ROM0 : (asic.lmpr & 0x1f);
        section[1] = (asic.lmpr + 1) & 0x1f;
        section[2] = (asic.hmpr & 0x80) != 0 ? (asic.hmpr & 0x1f) : (asic.hmpr & 0x1f);
        section[3] =
                (asic.hmpr & 0x80) != 0
                        ? (asic.hmpr & 0x1f)
                        : (asic.lmpr & 0x40) != 0 ? ROM1 : (asic.hmpr + 1) & 0x1f;
    }

    /** SAM internal RAM shares the ASIC bus (SimCoupe Memory::WaitStates). */
    final int memoryWaitStates(int address) {
        if (section[(address >>> 14) & 3] >= ROM0) return 0;
        // The memory WAIT sampling point follows T1/T2 of the bus cycle.
        int waitTime = (frameCycles + 2) % CYCLES_PER_FRAME;
        int line = waitTime / CYCLES_PER_LINE;
        int x = (waitTime + 4) % CYCLES_PER_LINE;
        boolean screen =
                line >= SamAsic.TOP_BORDER
                        && line < SamAsic.TOP_BORDER + SamAsic.SCREEN_LINES
                        && x >= 128;
        int mask = 3;
        if (asic.mode() == 1) {
            if (screen || (x & 64) == 0) mask = 7;
        } else if (!asic.screenDisabled() && screen) {
            mask = 7;
        }
        return mask - ((waitTime + 2) & mask);
    }

    final int portWaitStates(int port) {
        return (port & 255) >= 0xf8 ? 7 - ((frameCycles + 2) & 7) : 0;
    }

    final class SamMemory extends Memory {
        SamMemory() {
            super("SAM Coupé Memory", 0x10000);
        }

        @Override
        public int readByte(int address) {
            byte[] p = pages[section[(address >> 14) & 3]];
            return p[address & 0x3fff] & 0xff;
        }

        @Override
        public int writeByte(int address, int value) {
            int s = section[(address >> 14) & 3];
            if (s >= ROM0) {
                return value; /* ROM is write protected */
            }
            int visible = asic.visibleScreenPage();
            if (s == visible || s == ((visible + 1) & 31)) flushRaster();
            pages[s][address & 0x3fff] = (byte) value;
            return value;
        }
    }

    /**
     * The SAM screen is a 32K block spanning the visible page and its successor (modes 3/4 need up
     * to 24K of pixel data), exactly like SimCoupe's linear display_mem. Callers that only inspect
     * the first 16K still see the visible page.
     */
    byte[] displayPage() {
        int p = asic.visibleScreenPage() & 0x1f;
        byte[] block = new byte[2 * PAGE_SIZE];
        System.arraycopy(pages[p], 0, block, 0, PAGE_SIZE);
        System.arraycopy(pages[(p + 1) & 0x1f], 0, block, PAGE_SIZE, PAGE_SIZE);
        return block;
    }

    SamAsic asicForDebug() {
        return asic;
    }

    SamMemory memForDebug() {
        return memory;
    }

    byte[][] pagesForDebug() {
        return pages;
    }

    void pressKeyForDebug(int k, boolean down) {
        if (down) {
            keyboard.press(k);
        } else {
            keyboard.release(k);
        }
    }

    /** For probes: feed host mouse movement (SAM units: right+, up+). */
    void hostMouseMoved(int dx, int dy) {
        mouse.hostMouseDelta(dx, dy);
    }

    /** For probes: mouse button; bit0 = left, bit2 = right. */
    void hostMouseButton(int bit, boolean down) {
        mouse.hostMouseButton(bit, down);
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        mouse.setDisplay(value);
    }

    /* --------------------------- cycles ------------------------------ */

    @Override
    public void cycle() {
        /* dosboot hook: ROM raised "NO DOS"/"Loading error" while a disk is
         * inserted - hand control to the ROM's own boot executor. */
        if (z80.getPC() == 0x0008) {
            /* ROM error convention: RST 8 followed by a DEFB error code;
             * the return address on the stack points at that byte. */
            int sp = z80.getSP();
            int err =
                    memory.readByte(
                            (memory.readByte(sp) | (memory.readByte(sp + 1) << 8)) & 0xffff);
            if (System.getProperty("samcoupe.bootlog") != null) {
                int sp0 = sp;
                int caller = (memory.readByte(sp0) | (memory.readByte(sp0 + 1) << 8)) & 0xffff;
                System.err.println(
                        "RST8 err="
                                + Integer.toHexString(err)
                                + " caller="
                                + Integer.toHexString(caller)
                                + " gt="
                                + String.format("%.4f", (double) z80.getCycles() / 6000000.0)
                                + " armed="
                                + bootHookArmed
                                + " active="
                                + dosBootActive);
            }
            /* SimCoupe Rst8Hook: a boot drive is cleaned up on every RST 8,
             * whether or not the attempt worked.  The bundled DOS is fully
             * RAM-resident once the boot stub ran (JP 8009), so only RST 8s
             * after that point may hand the real disk back. */
            if (dosBootActive && dosBooted && realDisc != null) {
                floppies[0].setDisc(Drive.BOTH_HEADS, realDisc);
                realDisc = null;
                dosBootActive = false;
                dosBooted = false;
            }
            if (err == 0x35 || err == 0x13) {
                if (bootHookArmed && !diskHasBootBlock()) {
                    /* inserted disk cannot boot by itself: start the bundled
                     * SAMDOS2 file disk with a clean reset so the ROM's own
                     * boot path runs on fresh sysvars; the resident DOS then
                     * serves the real disk (SimCoupe dosboot behaviour) */
                    byte[] sbt = getRom(romPath + "samdos2.sbt");
                    if (sbt != null) {
                        realDisc = floppies[0].getDisc(Drive.HEAD_0);
                        floppies[0].setDisc(Drive.BOTH_HEADS, new SamFileDisk("samdos2.sbt", sbt));
                        dosBootActive = true;
                        for (int i = 0; i < ROM0; i++) {
                            java.util.Arrays.fill(pages[i], (byte) 0);
                        }
                        restoreDiskOnReset = false;
                        reset();
                        restoreDiskOnReset = true;
                        return;
                    }
                } else if (bootHookArmed) {
                    bootHookArmed = false;
                    reenterBootex();
                }
            }
        }
        if (dosBootActive && !dosBooted && z80.getPC() == 0x8009) {
            dosBooted = true;
        }
        audioCount += audioAdd;
        if (audioCount >= AUDIO_TEST) {
            audioCount -= AUDIO_TEST;
            saaL.sample(saaOut);
            /* Speech is signed 16-bit full scale; squash to signed 8-bit and
             * mix on top of the (unsigned) SAA + speaker levels.  The AL2
             * allophone ROM is rather quiet (~1.4% FS rms), so boost 8x:
             * burst rms ~14, peaks ~107 - no clipping on real speech data. */
            int sp = speech.nextSample() >> 5;
            int left = saaOut[0] + speakerOn + sp;
            int right = saaOut[1] + speakerOn + sp;
            if (left < 0) left = 0;
            else if (left > 255) left = 255;
            if (right < 0) right = 0;
            else if (right > 255) right = 255;
            beeper.writeStereo(left, right);
            if (audioDump != null) {
                try {
                    audioDump.write(left);
                    audioDump.write(right);
                } catch (java.io.IOException ex) {
                    /* ignore */
                }
            }
        }
        totalCycles++;
        frameCycles++;
        if (frameCycles >= CYCLES_PER_FRAME) {
            renderRasterLine(SamAsic.RASTER_HEIGHT - 1);
            frameCycles = 0;
            renderedCycles = 0;
            frameCount++;
            lastRenderedLine = 0;
            vSync();
        } else {
            /* line completed: draw it with the register state the guest has
             * right now, so mid-frame CLUT/border writes land on their line */
            int line = frameCycles / CYCLES_PER_LINE;
            if (line != lastRenderedLine) {
                renderRasterLine(lastRenderedLine);
                lastRenderedLine = line;
            }
        }
        /* Frame INT: pulse at the very start of every frame; line INT:
         * pulse when the raster reaches the programmed line.  The INT
         * line remains active for all 128 cycles, including after an ACK.
         * EI/RET handlers may therefore re-enter until the pulse expires. */
        framePulse = frameCycles < INT_ACTIVE_CYCLES;
        int fire = lineReg < 192 ? (lineReg + SamAsic.TOP_BORDER) * CYCLES_PER_LINE : -1;
        linePulse = fire >= 0 && frameCycles >= fire && frameCycles < fire + INT_ACTIVE_CYCLES;
        if ((framePulse || linePulse) && !irq) {
            irq = true;
            z80.setInterrupt(1);
        } else if (irq && !framePulse && !linePulse) {
            irq = false;
            z80.clearInterrupt(1);
        }
    }

    /**
     * Frame complete: publish the raster-line-drawn image and pace the CPU (Enterprise vSync
     * pattern).
     */
    public void vSync() {
        fdcA.frameEnd();
        fdcB.frameEnd();
        if (display != null) {
            if (frameSkip == 0) {
                display.updateImage(true);
            }
        }
        if (!Boolean.getBoolean("samcoupe.freeRun")) {
            syncProcessor();
        }
    }

    /** Draws the just-completed raster line into the display framebuffer. */
    private void renderRasterLine(int line) {
        flushRaster();
    }

    /** Commit the beam's elapsed pixels before a video register or RAM changes. */
    private void flushRaster() {
        flushRasterAt(frameCycles);
    }

    private void flushRasterAt(int cycles) {
        if (display == null) {
            return;
        }
        int[] pixels = display.getPixels();
        if (pixels == null || pixels.length < SamAsic.FB_WIDTH * SamAsic.FB_HEIGHT) {
            return;
        }
        // Interrupt-frame time leads the displayed left border by 64 T states.
        // ASIC fetch/display cells are 8 T states (16 output pixels), as in
        // SimCoupe Frame::Update. A write must not split an already fetched cell.
        int end = Math.max(0, Math.min(cycles - 64, CYCLES_PER_FRAME)) & ~7;
        while (renderedCycles < end) {
            int line = renderedCycles / CYCLES_PER_LINE;
            int next = Math.min(end, (line + 1) * CYCLES_PER_LINE);
            asic.renderSpan(
                    pixels,
                    pages,
                    line,
                    (renderedCycles % CYCLES_PER_LINE) * 2,
                    (next - line * CYCLES_PER_LINE) * 2,
                    (frameCount / 16 & 1) == 1);
            renderedCycles = next;
        }
    }

    /* ---------------------------- ports ------------------------------ */

    private boolean asicAwake() {
        return totalCycles >= ASIC_STARTUP_CYCLES;
    }

    @Override
    public int readPort(int port) {
        int low = port & 0xff;
        int high = (port >> 8) & 0xff;
        /* Blue Alpha VoiceBox (full 16-bit port match, SimCoupe SAMIO.cpp):
         * signature 0x18, bit 0 = 1 while the SP0256 is busy (LRQ low). */
        if (port == 0xff7f) {
            return 0x18 | (speech.lrq() != 0 ? 0 : 1);
        }
        if ((low & 0xf8) == 0xe0 || (low & 0xf8) == 0xf0) {
            SamFdc f = (low & 0xf8) == 0xe0 ? fdcA : fdcB;
            int v = f.in(low);
            if (Boolean.getBoolean("samcoupe.portlog")) {
                System.out.printf(
                        "PORTLOG t=%.4f in %04X=%02X%n",
                        (double) z80.getCycles() / CLOCK_HZ, port & 0xffff, v);
            }
            return v;
        }
        if (low >= 0xf8 && !asicAwake()) {
            return 0x00;
        }
        switch (low) {
            case 0xfe:
                {
                    /* keyboard / tape in */
                    int keys = 0x1f;
                    if (high == 0xff) {
                        keys &= keyboard.rowValue(8);
                        /* SAM mouse nibbles are wired-AND onto the F-key row */
                        keys &= mouse.in(totalCycles);
                    } else {
                        for (int row = 0; row < 8; row++) {
                            if ((high & (1 << row)) == 0) {
                                keys &= keyboard.rowValue(row);
                            }
                        }
                    }
                    return (keys & 0x1f) | 0x40 | (asic.border & 0x80);
                }
            case 0xf9:
                {
                    /* status port */
                    /* bits 5-7: extra keys of the SELECTED rows (row 8 never
                     * reaches F9); no row selected -> all inactive (0xff) */
                    int keys = 0xff;
                    if (high != 0xff) {
                        for (int row = 0; row < 8; row++) {
                            if ((high & (1 << row)) == 0) {
                                keys &= keyboard.rowValue(row);
                            }
                        }
                    }
                    /* Bit=1 means inactive; the bit is cleared while its
                     * 128-cycle INT pulse is running (SimCoupe Events.cpp). */
                    int status = 0x1f;
                    if (framePulse) {
                        status &= ~0x08;
                    }
                    if (linePulse) {
                        status &= ~0x01;
                    }
                    return (keys & 0xe0) | status;
                }
            case 0xf8:
                return asic.readPen(port, frameCycles, pages, (frameCount / 16 & 1) == 1);
            case 0xfa:
                return asic.lmpr;
            case 0xfb:
                return asic.hmpr;
            case 0xfc:
                return 0x80 | asic.vmpr;
            default:
                return 0xff;
        }
    }

    @Override
    public void writePort(int port, int value) {
        int low = port & 0xff;
        if (Boolean.getBoolean("samcoupe.portlog")
                && (low >= 0xe0 || Boolean.getBoolean("samcoupe.portlogAll"))) {
            System.out.printf(
                    "PORTLOG t=%.4f out %04X=%02X%n",
                    (double) z80.getCycles() / CLOCK_HZ, port & 0xffff, value & 0xff);
        }
        /* Blue Alpha VoiceBox: byte = allophone address (SP0256 ALD). */
        if (port == 0xff7f) {
            speech.aldWrite(value);
            return;
        }
        if ((low & 0xf8) == 0xe0 || (low & 0xf8) == 0xf0) {
            SamFdc f = (low & 0xf8) == 0xe0 ? fdcA : fdcB;
            if (Boolean.getBoolean("samcoupe.portlog")) {
                System.out.printf(
                        "PORTLOG t=%.4f out %04X=%02X%n",
                        (double) z80.getCycles() / CLOCK_HZ, port & 0xffff, value & 0xff);
            }
            f.out(low, value);
            return;
        }
        if (low >= 0xf8 && !asicAwake()) {
            return;
        }
        if (low == 0xff) { // One stereo SAA1099; only A8 selects address/data.
            SamSaa chip = saaL;
            if ((port & 0x0100) != 0) {
                chip.writeAddress(value);
            } else {
                chip.writeData(value);
            }
            return;
        }
        if (low == 0xfe || low == 0xf8 || low == 0xfb || low == 0xfc) flushRaster();
        switch (low) {
            case 0xfe:
                if (!asic.screenDisabled() && (value & 0x80) != 0 && (asic.vmpr & 0x40) != 0) {
                    asic.readPen(0xf8, frameCycles, pages, (frameCount / 16 & 1) == 1);
                    asic.readPen(0x1f8, frameCycles, pages, (frameCount / 16 & 1) == 1);
                }
                /* bit 4 drives the internal speaker: 1-bit DAC for
                 * digisamples / speech playback */
                if (((asic.border ^ value) & 0x10) != 0) {
                    speakerOn = (value & 0x10) != 0 ? SPEAKER_AMP : 0;
                }
                asic.border = value;
                break;
            case 0xf8: /* CLUT write (LPEN is read-only) */
                asic.clut[(port >> 8) & 15] = value & 0x7f;
                break;
            case 0xf9: /* LINE: raster-interrupt line */
                lineReg = value;
                break;
            case 0xfa:
                asic.lmpr = value;
                updatePaging();
                break;
            case 0xfb:
                asic.hmpr = value;
                updatePaging();
                break;
            case 0xfc:
                int changes = asic.vmpr ^ value;
                // The display page reaches the pixel pipeline one cell later.
                // Mode changes involving mode 3/4 reach it immediately; the
                // page selection still retains its independent 8-T delay.
                if ((changes & 0x60) != 0) {
                    if (((asic.vmpr | value) & 0x40) != 0) {
                        asic.vmpr = (asic.vmpr & 0x1f) | (value & 0x60);
                    } else {
                        flushRasterAt(frameCycles + 8);
                        asic.vmpr = value & 0x7f;
                    }
                }
                if ((changes & 0x1f) != 0) {
                    flushRasterAt(frameCycles + 8);
                    asic.vmpr = value & 0x7f;
                }
                break;
            case 0xff: /* SAA1099 data (v1: stub) */
                break;
            default:
                break;
        }
        if (port == 0x1ff) {
            /* SAA1099 address (stub) */
        }
    }

    /* -------------------------- keyboard ----------------------------- */

    @Override
    public void keyPressed(KeyEvent e) {
        if (keyboard.joystickKey(e, true)) return;
        keyboard.press(SamKeyboard.samKey(e));
    }

    @Override
    public void keyReleased(KeyEvent e) {
        if (keyboard.joystickKey(e, false)) return;
        keyboard.release(SamKeyboard.samKey(e));
    }

    @Override
    public void displayLostFocus() {
        resetKeys();
    }

    /* --------------------------- display ----------------------------- */

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".mgt")
                || lower.endsWith(".sdf")
                || lower.endsWith(".dsk")
                || lower.endsWith(".zip")
                || lower.endsWith(".gz")) {
            byte[] data = getFile(name);
            if (data == null || data.length == 0) {
                throw new java.io.IOException("Cannot read SAM disk image: " + name);
            }
            /* zipped images keep the extension of the container, so sniff
             * the content instead of trusting the name; a zip without any
             * disk inside falls through to the generic loader */
            data = unpackDiskImage(data);
            if (lower.endsWith(".zip") && !SamEdskImage.isEdsk(data) && !isRawSamImage(data)) {
                super.loadFileImpl(type, name);
                return;
            }
            jemu.core.device.storage.floppy.DiscImage disc =
                    SamEdskImage.isEdsk(data)
                            ? new SamEdskImage(name, data)
                            : new SamDiskImage(name, data);
            floppies[0].setDisc(Drive.BOTH_HEADS, disc);
            bootHookArmed = true;
            System.out.println(
                    "SAM disk inserted: "
                            + name
                            + " ("
                            + data.length
                            + " bytes, "
                            + disc.getClass().getSimpleName()
                            + ")");
            return;
        }
        super.loadFileImpl(type, name);
    }

    private static boolean isRawSamImage(byte[] d) {
        return d.length > 0 && d.length % (80 * 2 * 512) == 0 && d.length / (80 * 2 * 512) <= 16;
    }

    /** Archives are identified by magic bytes, including disguised .dsk files. */
    static byte[] unpackDiskImage(byte[] data) throws java.io.IOException {
        for (int depth = 0; depth < 4; depth++) {
            if (data.length >= 4
                    && data[0] == 'P'
                    && data[1] == 'K'
                    && data[2] == 3
                    && data[3] == 4) {
                data = unzipDiskEntry(data);
                if (data == null) throw new java.io.IOException("No readable disk in ZIP archive");
            } else if (data.length >= 2 && (data[0] & 255) == 0x1f && (data[1] & 255) == 0x8b) {
                try (java.io.InputStream in =
                        new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(data))) {
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                    data = out.toByteArray();
                }
            } else {
                return data;
            }
        }
        throw new java.io.IOException("Too many nested disk archives");
    }

    /** First plausible disk entry of a zip container, else its first entry. */
    private static byte[] unzipDiskEntry(byte[] zip) {
        byte[] first = null;
        try (java.util.zip.ZipInputStream zin =
                new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            java.util.zip.ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (e.isDirectory()) {
                    continue;
                }
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = zin.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                byte[] content = bos.toByteArray();
                String el = e.getName().toLowerCase(java.util.Locale.ROOT);
                if (el.endsWith(".dsk")
                        || el.endsWith(".mgt")
                        || el.endsWith(".sdf")
                        || el.endsWith(".sbt")
                        || SamEdskImage.isEdsk(content)) {
                    return content;
                }
                if (first == null) {
                    first = content;
                }
            }
        } catch (java.io.IOException ex) {
            return null;
        }
        return first;
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return new Dimension(SamAsic.FB_WIDTH, SamAsic.FB_HEIGHT);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_1X2 : Display.SCALE_1;
    }

    @Override
    public void setPalette(int index) {}

    @Override
    public int getBorderColor() {
        return SamAsic.PALETTE[asic.clut[SamAsic.borderColorIndex(asic.border)] & 0x7f];
    }
}
