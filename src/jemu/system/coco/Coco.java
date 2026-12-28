/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TRS-80 Color Computer 1/2/3 (Radio Shack / Tandy, 1980/1983/1986).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.coco;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import jemu.core.cpu.MC6809;
import jemu.core.cpu.Processor;
import jemu.core.device.Computer;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.sound.SoundUtil;
import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.storage.floppy.Samples;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.Diss6809;

/**
 * TRS-80 Color Computer 1/2/3 (Radio Shack / Tandy, 1980/1983/1986).
 *
 * <pre>
 *   CPU:    MC6809E @ 894886 Hz (14.318181 MHz / 16; CoCo 3: 28.636363 / 32)
 *   Video:  CoCo 1/2: MC6847 (32x16 text, semi-graphics and graphics)
 *           CoCo 3:   GIME (legacy/enhanced modes, 16 x 6-bit palette)
 *   Sound:  1-bit sound + 6-bit DAC via PIA1 (no sound chip on the CoCo 3!)
 *   Tape:   600/1200 baud cassette on PIA1 CB1/CB2 (direct .cas fast-loader)
 *   Disk:   WD1773 FDC, 4 x 5.25" drives, JVC/DSK images (256 byte sectors)
 * </pre>
 *
 * CoCo 1/2: 32K RAM; CoCo 3: 128K RAM + 32K Super BASIC ROM. Disk Basic (8K DISK11.ROM) is
 * automatically mapped at $C000-$DFFF when a .dsk image is inserted so that {@code DIR}, {@code
 * LOADM}, {@code RUN} etc. work without extra hardware.
 */
public class Coco extends Computer {

    protected static final int CYCLES_PER_SECOND = 894886;
    protected static final int FRAMES_PER_SECOND = 60;
    protected static final int LINES_PER_FRAME = 262;
    protected static final int LINES_PER_SECOND = FRAMES_PER_SECOND * LINES_PER_FRAME;
    protected static final int AUDIO_TEST = 0x40000000;

    protected int model;
    protected MC6809 cpu;
    protected CocoMemory memory;
    protected CocoVideo video;
    protected CocoKeyboard keyboard;
    protected Disassembler disassembler = new Diss6809();

    protected SoundPlayer player = SoundUtil.getSoundPlayer(false);
    protected int audioAdd;
    protected int audioCount = 0;

    protected int frameCycles = 0;
    protected int lineCycles = 0;
    protected int interruptDivider = 0;

    /**
     * True while a direct CAS/BIN load cold-boots BASIC internally.
     *
     * <p>The media loader runs on JEMU's UI thread while the normal emulation thread is stopped.
     * The CPU still has to see the real machine cycles, interrupts and PIA signals during that
     * boot, but presenting every frame, feeding real-time audio and calling {@link
     * #syncProcessor()} here would throttle this private bootstrap to wall-clock speed and freeze
     * the UI.
     */
    protected boolean basicBootstrap = false;

    protected int dac = 0;
    protected boolean sbs = false;

    protected static final int GIME_TIMER_CYCLES = 57; // ~63.5us
    protected int gimeTimerCycles = 0;

    public Coco(String name) {
        super(name);

        if (name.toUpperCase().contains("COCO3")) model = CocoMemory.MODEL_3;
        else if (name.toUpperCase().contains("COCO2")) model = CocoMemory.MODEL_2;
        else model = CocoMemory.MODEL_1;

        cpu = new MC6809(CYCLES_PER_SECOND);
        cpu.setVectorTraps(true);
        cpu.setResetState(0x0000, 0x50);

        memory = new CocoMemory(this, model);
        video = (CocoVideo) addDevice(new CocoVideo(this));
        keyboard = new CocoKeyboard(model);

        addDevice(cpu);
        addDevice(memory);
        addDevice(keyboard);
        addDevice(memory.fdc);

        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        memory.setKeyboard(keyboard);
        video.setMemory(memory);

        wireSound();

        audioAdd = player.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND);
        setBasePath("coco");
        player.setFormat(SoundUtil.UPCM8);
        player.play();
    }

    /** PIA1 side A: 6-bit DAC; side B bit 1 is SBS (cassette motor / single-bit sound). */
    protected void wireSound() {
        memory.pia1.onADataWrite =
                new Runnable() {
                    public void run() {
                        dac = (memory.pia1.aData >> 2) & 0x3F;
                    }
                };
        memory.pia1.onBDataWrite =
                new Runnable() {
                    public void run() {
                        sbs = (memory.pia1.bData & 0x02) != 0;
                    }
                };
    }

    public MC6809 getCpu() {
        return cpu;
    }

    public CocoMemory getCocoMemory() {
        return memory;
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public CocoMemory getMemory() {
        return memory;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    public void initialise() {
        loadROMs();
        setTimer(player);
        super.initialise();
    }

    protected void loadROMs() {
        try {
            if (model == CocoMemory.MODEL_3) {
                memory.setRom(0x8000, getRom(romPath + "COCO3.ROM"));
                System.out.println("CoCo 3 ROM loaded (32K Super BASIC)");
            } else {
                String extbas = (model == CocoMemory.MODEL_2) ? "EXTBAS11.ROM" : "EXTBAS10.ROM";
                String bas = (model == CocoMemory.MODEL_2) ? "BAS11.ROM" : "BAS10.ROM";
                memory.setRom(0x8000, getRom(romPath + extbas));
                memory.setRom(0xA000, getRom(romPath + bas));
                System.out.println("CoCo " + model + " ROMs loaded: " + extbas + " + " + bas);
            }
            // Provide Disk Basic ROM (8K @ $C000) for all models for use with .dsk files
            // (retrobat's coco3.zip bundles disk11.rom alongside coco3.rom).
            try {
                memory.setCartRom(getRom(romPath + "DISK11.ROM"));
                System.out.println("Disk Basic ROM loaded (DISK11.ROM)");
            } catch (Exception ex) {
                System.out.println("Note: DISK11.ROM not found - floppy support disabled");
            }
        } catch (Exception e) {
            System.out.println("Warning: CoCo ROM missing: " + e.getMessage());
        }
    }

    /**
     * Execute enough steps to get BASIC to its "OK" prompt so that all the zero-page variables
     * (stack top $0074, device vectors, DP/CC) are set up the way machine-language programs expect.
     * Without this, programs that use LDS $0074 (the BASIC end-of-memory pointer) load S=0 and
     * corrupt the zero page on their first JSR.
     *
     * <p>We detect "at the OK prompt" by watching BASIC's main command loop: after a cold boot the
     * ROM spins at $A1D3-$A1D5 (Extended BASIC's "INCH" wait-for-key loop) once the "OK" prompt is
     * displayed.
     */
    protected void bootBASIC() {
        // Pre-set SAM into a 32K configuration so BASIC's RAM-size test at
        // cold boot sees 32K and sets TOPMEM ($0074) to $7FFF.  Some BASIC
        // ROM versions (notably Color BASIC 1.0 on the CoCo 1) walk SAM
        // through memory-size configurations during the test and may leave
        // SAM in a smaller mode on exit; we force TY1=1 again after boot
        // to be safe.
        // On CoCo 3 the GIME defaults to mapping ROM at $8000+; after
        // BASIC's own cold start it has set the MMU up to map full RAM.
        if (model != CocoMemory.MODEL_3) {
            memory.sam = (memory.sam & 0x1FFF) | 0x4000;
        }

        // Run until PC reaches BASIC's command-input idle loop and TOPMEM
        // ($0074/75) has been set to something sensible (i.e. >$7000 for a
        // 32K machine).  On CoCo 1/2 the idle loop is $A1D3-$A1D5 /
        // $A7D3-$A7D5 depending on ROM version.
        boolean previousBootstrap = basicBootstrap;
        basicBootstrap = true;
        try {
            int steps = 0;
            while (steps < 20_000_000) {
                cpu.step();
                steps++;
                int topmem = ((memory.readByte(0x74) & 0xFF) << 8) | (memory.readByte(0x75) & 0xFF);
                int pc = cpu.getProgramCounter();
                boolean inIdle =
                        pc == 0xA1D3
                                || pc == 0xA1D4
                                || pc == 0xA1D5
                                || pc == 0xA7D3
                                || pc == 0xA7D5;
                if (topmem >= 0x7000 && inIdle) break;
            }
        } finally {
            basicBootstrap = previousBootstrap;
        }

        // Force SAM into 32K mode for CoCo 1/2.  On the CoCo 1, BASIC 1.0's
        // RAM-size probe leaves SAM in the last probed configuration
        // (16K/4K mode) even though TOPMEM was correctly computed.
        if (model != CocoMemory.MODEL_3) {
            // Select the 32K memory-size configuration (M1=1, M0=0,
            // TY=0), but preserve the VDG mode and display-offset bits the
            // BASIC ROM established during boot.  Assigning plain $4000 here
            // resets the screen base from $0400 to $0000.
            memory.sam = (memory.sam & 0x1FFF) | 0x4000;
        }

        // Some BASIC versions (notably Color BASIC 1.0 on the CoCo 1) leave
        // TOPMEM at the size they detected (e.g. $0FFE for 4K) even when
        // more RAM is present.  Force TOPMEM ($0074/75) and related RAM-end
        // pointers to the top of a 32K machine so loaded programs see the
        // environment they expect.
        if (model != CocoMemory.MODEL_3) {
            int top = 0x7FFE;
            memory.writeByte(0x23, top >> 8); // HIMEM
            memory.writeByte(0x24, top & 0xFF);
            memory.writeByte(0x27, top >> 8); // start of string storage
            memory.writeByte(0x28, top & 0xFF);
            memory.writeByte(0x74, top >> 8); // TOPMEM / stack bottom
            memory.writeByte(0x75, top & 0xFF);
        } else {
            int top = 0x7FFF;
            memory.writeByte(0x74, top >> 8);
            memory.writeByte(0x75, top & 0xFF);
        }
    }

    // ===================================================================
    // Frame / cycle timing
    // ===================================================================

    @Override
    public void cycle() {
        frameCycles += FRAMES_PER_SECOND;
        lineCycles += LINES_PER_SECOND;

        if (!basicBootstrap && player != null) {
            audioCount += audioAdd;
            if ((audioCount & AUDIO_TEST) != 0) {
                audioCount -= AUDIO_TEST;
                player.writeMono(soundSample());
            }
        }

        if (lineCycles >= CYCLES_PER_SECOND) {
            lineCycles -= CYCLES_PER_SECOND;
            if (model != CocoMemory.MODEL_3 || (memory.gimeReg[0] & 0x80) != 0) {
                memory.pulseHsync();
            }
        }

        if (model == CocoMemory.MODEL_3) {
            gimeTimerCycles++;
            if (gimeTimerCycles >= GIME_TIMER_CYCLES) {
                gimeTimerCycles = 0;
                memory.gimeTimerTick();
            }
        }

        if ((++interruptDivider & 3) == 0) pollInterrupts();

        if (frameCycles >= CYCLES_PER_SECOND) {
            frameCycles -= CYCLES_PER_SECOND;
            memory.pulseFsync();
            memory.pulseCartridgeFirq();
            if (model == CocoMemory.MODEL_3 && (memory.gimeReg[0] & 0x80) == 0)
                memory.gimeFrameTick();
            if (!basicBootstrap) {
                if (frameSkip == 0) video.renderFrame();
                vSync();
            }
        }
    }

    public int irqCount = 0;
    public int firqCount = 0;

    protected void pollInterrupts() {
        if (memory.takeFdcNmi()) cpu.NMI();
        int cc = cpu.getCCReg();
        if ((cc & 0x40) == 0 && memory.firqLine()) {
            firqCount++;
            memory.acknowledgeCartridgeFirq();
            cpu.FIRQ();
            cc = cpu.getCCReg();
        }
        if ((cc & 0x10) == 0 && memory.irqLine()) {
            irqCount++;
            cpu.IRQ();
        }
    }

    protected int soundSample() {
        int v = dac - 32;
        v += sbs ? 20 : -20;
        if (v > 48) v = 48;
        if (v < -48) v = -48;
        return 128 + v;
    }

    protected void vSync() {
        if (display != null && frameSkip == 0) {
            display.setStretchToScale(false);
            getBorderColor();
            display.updateImage(true);
        }
        syncProcessor();
    }

    // ===================================================================
    // Display
    // ===================================================================

    @Override
    public Dimension getDisplaySize(boolean large) {
        return video.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        video.setDisplay(value);
    }

    @Override
    public void setPalette(int index) {}

    @Override
    public int getBorderColor() {
        int color;
        if (model == CocoMemory.MODEL_3 && (memory.gimeReg[0] & 0x80) == 0)
            color = memory.paletteColor(memory.gimeReg[10] & 0x0F);
        else color = 0xFF000000;
        if (display != null) display.setBorderColor(color);
        return color;
    }

    public int[] palette16() {
        return new int[] {
            0xFF000000, 0xFF00C000, 0xFFC0C000, 0xFF0000C0,
            0xFFC00000, 0xFFC0C0C0, 0xFF00C0C0, 0xFFC000C0,
            0xFFC06000, 0xFF000000, 0xFF00E000, 0xFF000000,
            0xFFE0E0E0, 0xFF000000, 0xFF80E080, 0xFFF0E0C0,
        };
    }

    public int[] palette4() {
        return new int[] {
            0xFF000000, 0xFF00C000, 0xFF00C0C0, 0xFFC06000,
        };
    }

    // ===================================================================
    // Keyboard
    // ===================================================================

    @Override
    public void keyPressed(KeyEvent e) {
        keyboard.keyPressed(e.getKeyCode());
        memory.keyboardStateChanged(true);
    }

    @Override
    public void keyReleased(KeyEvent e) {
        keyboard.keyReleased(e.getKeyCode());
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    // ===================================================================
    // File loading
    // ===================================================================

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase();
        byte[] data = getFile(name);
        if (data == null) throw new Exception("Cannot read file: " + name);

        if (lower.endsWith(".cas")) {
            // Cassette: allow on all CoCo models (the CoCo 3 still has the
            // 6809/PIA cassette interface on its motherboard).  Disk ROM
            // stays mapped; CLOAD/CLOADM coexist with Disk Basic on real
            // hardware (the disk ROM just hooks the BASIC vectors but does
            // not prevent tape I/O).
            CocoCassette.load(this, name, data);
            if (player != null) player.resync();
            return;
        }

        if (lower.endsWith(".bin")) {
            loadBin(data);
            if (player != null) player.resync();
            return;
        }

        if (lower.endsWith(".ccc") || lower.endsWith(".rom")) {
            memory.loadCartridge(data);
            reset();
            System.out.println("CoCo cartridge loaded: " + name + " (" + data.length + " bytes)");
            return;
        }

        if (lower.endsWith(".dsk") || lower.endsWith(".dif") || lower.endsWith(".os9")) {
            memory.loadDisk(data, name);
            reset();
            System.out.println("CoCo disk image loaded: " + name + " (" + data.length + " bytes)");
            if (player != null) player.resync();
            return;
        }

        // Fallback: raw memory dump loaded to $0E00 (e.g. .rom snapshots)
        int addr = 0x0E00;
        for (int i = 0; i < data.length && addr + i < 0x10000; i++) {
            memory.writeByte(addr + i, data[i] & 0xFF);
        }
        cpu.setS(0x7FFF);
        cpu.setPC(addr);
        if (player != null) player.resync();
    }

    /**
     * Load a Tandy Color Computer Disk Basic ".BIN" file (DECB LOADM format).
     *
     * <p>Structure (repeating chunks):
     *
     * <pre>
     *   0x00                 marker
     *   length-hi length-lo  16-bit chunk length (big-endian)
     *   addr-hi addr-lo      16-bit load address (big-endian)
     *   data[length]         payload
     * ...
     *   0xFF                 transfer-address marker
     *   0x00 0x00            (length 0)
     *   entry-hi entry-lo    execution address (big-endian)
     * </pre>
     *
     * After loading, S is set to the top of RAM and PC is set to the transfer address so the
     * program runs directly after the emulator un-pauses.
     */
    protected void loadBin(byte[] data) throws Exception {
        // Boot BASIC to its "OK" prompt first.  On a real CoCo that's what
        // happens when you type LOADM/EXEC from BASIC; it initializes the
        // zero-page (stack top at $0074, device vectors, DP, CC) that almost
        // every machine-language program relies on.  Booting after the file
        // is written would overwrite zero page anyway, but booting first
        // guarantees a clean BASIC state to run from.
        memory.prepareBasicLoad();
        reset();
        bootBASIC();

        // Put SAM into a sensible RAM mapping so writes land in memory.
        if (model == CocoMemory.MODEL_3) {
            // CoCo 3 GIME: set all-RAM so program bytes land in RAM even at
            // addresses normally covered by ROM.  (Booting BASIC leaves the
            // GIME in a ROM-mapped state; forcing all-RAM here matches what
            // LOADM/EXECM do when loading an arbitrary binary.)
            memory.sam = 0x8000;
        } else {
            // CoCo 1/2: select the 32K RAM-size configuration while retaining
            // the ROM-initialized VDG mode/display base.
            memory.sam = (memory.sam & 0x1FFF) | 0x4000;
        }

        int pos = 0;
        int entry = -1;
        int firstAddr = -1;
        int chunks = 0;
        int total = 0;

        while (pos + 5 <= data.length) {
            int m = data[pos++] & 0xFF;
            int len = ((data[pos] & 0xFF) << 8) | (data[pos + 1] & 0xFF);
            pos += 2;
            int addr = ((data[pos] & 0xFF) << 8) | (data[pos + 1] & 0xFF);
            pos += 2;

            if (m == 0x00) {
                if (pos + len > data.length) {
                    throw new Exception(
                            "Truncated BIN chunk at offset " + pos + " (need " + len + " bytes)");
                }
                if (firstAddr < 0) firstAddr = addr;
                for (int i = 0; i < len; i++) {
                    if (addr + i < 0x10000) memory.writeByte(addr + i, data[pos + i] & 0xFF);
                }
                pos += len;
                total += len;
                chunks++;
            } else if (m == 0xFF) {
                // The two fields already parsed are $0000 and the transfer
                // address.  There are no further bytes in a DECB postamble.
                if (len != 0) throw new Exception("Invalid BIN postamble length " + len);
                entry = addr;
                break;
            } else {
                throw new Exception(
                        "Bad BIN chunk marker $"
                                + Integer.toHexString(m)
                                + " at offset "
                                + (pos - 5));
            }
        }

        if (chunks == 0) throw new Exception("BIN contains no DECB load blocks");

        int top = 0x7FFF;
        cpu.setS(top);
        cpu.setPC(entry >= 0 ? entry : firstAddr);

        System.out.println(
                "CoCo BIN loaded: "
                        + chunks
                        + " chunk(s), "
                        + total
                        + " bytes, start=$"
                        + Integer.toHexString(firstAddr)
                        + (entry >= 0 ? " exec=$" + Integer.toHexString(entry) : ""));
    }

    @Override
    public Drive[] getFloppyDrives() {
        return memory.floppies;
    }

    // ===================================================================
    // Reset / dispose
    // ===================================================================

    @Override
    public void reset() {
        boolean resume = running || action == RUN;
        stop();
        try {
            Samples.stopAll();
            frameCycles = 0;
            lineCycles = 0;
            interruptDivider = 0;
            gimeTimerCycles = 0;
            audioCount = 0;
            dac = 0;
            sbs = false;
            memory.reset();
            if (model != CocoMemory.MODEL_3) memory.sam = 0x4000;
            video.reset();
            cpu.reset();
            if (player != null) player.resync();
        } finally {
            if (resume) start();
        }
    }

    @Override
    public void dispose() {
        super.dispose();
        if (player != null) player.dispose();
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        video.setRendering(value == 0);
    }

    @Override
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return jemu.core.device.tape.TapeDeck.directLoader(this, "cas");
    }
}
