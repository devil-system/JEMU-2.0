/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Commodore 128D — standalone emulation (does not extend C64).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c128;

import jemu.core.device.WarpTiming;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import javax.imageio.ImageIO;
import jemu.core.cpu.MC6502;
import jemu.core.cpu.Processor;
import jemu.core.cpu.Z80;
import jemu.core.device.Device;
import jemu.core.device.DeviceMapping;
import jemu.core.device.IOPort;
import jemu.core.device.io.IECHost;
import jemu.core.device.io.M6526;
import jemu.core.device.memory.Memory;
import jemu.core.device.sound.SID;
import jemu.core.device.storage.floppy.C1571;
import jemu.core.device.storage.floppy.Samples;
import jemu.core.device.sound.SoundPlayer;
import jemu.system.c64.*;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.Diss6502;
import jemu.util.diss.DissZ80;

/**
 * Commodore 128D — standalone emulation (does not extend C64).
 *
 * <p>Contains all C64 hardware components directly plus the C128-specific additions: MMU, VDC 8563,
 * Z80, C128 ROMs and C128 memory map.
 *
 * <p>Boot sequence: 1. On reset the Z80 starts first (MMU $D505 bit 0 = 0). 2. The Z80 BIOS
 * initialises the MMU, checks the 40/80 key and then writes $D505 bit 0 = 1 to hand control to the
 * 8502. 3. The 8502 starts executing the C128 kernal from $E000.
 */
public class C128D extends jemu.core.device.Computer implements IECHost {

    // ----------------------------------------------------------------
    // Display geometry
    //
    // The real C128 VDC can show up to 400 visible lines plus border,
    // totalling 544 logical lines.  We render into 768×544 pixels in
    // "large" mode and 384×272 in normal mode.
    //
    // • Text mode (≤200 source lines): every source line is doubled
    //   vertically so the 200-line picture fills 400 dest rows,
    //   centred in the 544-px canvas.
    // • Higher resolution (>200 source lines): proportional vertical
    //   scaling to fit 544 px.
    // ----------------------------------------------------------------
    public static final int DISPLAY_WIDTH_LARGE = 768;
    public static final int DISPLAY_HEIGHT = 544;
    public static final int DISPLAY_WIDTH = 384;

    public static final boolean DISPLAY_CPU = false;

    protected static final Dimension DISPLAY_SIZE_LARGE =
            new Dimension(DISPLAY_WIDTH_LARGE, DISPLAY_HEIGHT);
    protected static final Dimension DISPLAY_SIZE = new Dimension(DISPLAY_WIDTH, DISPLAY_HEIGHT);

    // ----------------------------------------------------------------
    // Timing constants
    // ----------------------------------------------------------------
    public static final int CYCLES_PER_SECOND = 985248;
    public static final int CYCLES_PER_SECOND_NTSC = 1022727;
    protected static final int CYCLES_PER_SECOND_TURBO = CYCLES_PER_SECOND * 20;
    protected static final int AUDIO_TEST = 0x40000000;
    /*
     * VICE builds the C128 Z80 core with Z80_4MHZ, but maps Z80 core cycles
     * back to the C128 master clock with z80cpu_clock_add(): two Z80 core
     * cycles advance one 1 MHz machine cycle. Use the same relationship here.
     */
    protected static final int Z80_CLOCK = CYCLES_PER_SECOND * 2;

    // ----------------------------------------------------------------
    // Event IDs (same as C64 for VIC compatibility)
    // ----------------------------------------------------------------
    protected static final int FRAME_EVENT = 0;
    protected static final int BA_LOW_EVENT = 1;
    protected static final int BA_HIGH_EVENT = 2;
    protected static final int TAPE_EVENT = 3;

    private static final String QUICK_STATE_PATH = "system/c128/state/c128d.state";

    // ----------------------------------------------------------------
    // Core C64/C128 hardware components
    // ----------------------------------------------------------------
    protected MC6502 cpu;
    protected C128Memory c128Memory;
    protected C64DenisePLA pla;
    protected VICII vic;
    protected SID sid;
    protected C128CIA1 cia1;
    protected M6526 cia2;
    protected Datasette datasette;
    protected C128Keyboard keyboard;
    protected C128Joystick joystick;

    // C128-specific processors / chips
    protected Z80 z80;
    protected VDC8563 vdc;
    protected Processor c128Processor;

    // Drives
    protected C1571 realDrive8 = null;
    protected C1571 realDrive9 = null;

    // ROM image
    protected byte[] charGenRom;

    // ----------------------------------------------------------------
    // State flags shared with C64-style logic
    // ----------------------------------------------------------------
    protected int ddrMask = 0x00;
    protected int romEnable = 0x37;
    protected boolean ioEnable = true;
    protected boolean baLineLow = false;
    protected int baHoldoffCycles = 0;
    protected long cycles = 0;
    protected int todCounter = 0;
    protected int audioAdd;
    protected int audioCount = 0;
    protected boolean lastMotorState = false;
    protected boolean allowTapeMotor = false;
    protected int iecOutputReg = 0x3F;

    protected static final int TOD_DIVISOR_PAL = 19705;
    protected static final int TOD_DIVISOR_NTSC = 16421;
    protected int todDivisor = TOD_DIVISOR_PAL;

    // Warp
    protected boolean isWarp = false;
    private final WarpTiming warpTiming = new WarpTiming();

    public double getWarpSpeedMultiplier() {
        return isWarp ? warpTiming.getSpeed() : 1.0;
    }

    protected boolean manualWarp = false;
    protected boolean autoWarpEnabled = false;
    protected long autoWarpCheckCounter = 0;

    // Type-ahead
    private String pendingTypeText = "";
    private int pendingTypeIndex = 0;
    private int pendingTypeDelay = 0;

    // C128-specific flags
    private final boolean bootColumn80;
    private boolean fastSerialActive = false;
    private boolean fastSerialCpuDirection = false;
    private int activeInterruptMask = 0;
    private boolean c128FastMode = false;
    private int vicIIeD030 = 0xfc;
    private int cpu8502HalfCycle = 0;
    private int cpu8502DispatcherHalfCycle = 0;
    private int z80HalfCycle = 0;
    private int z80DispatcherHalfCycle = 0;

    // VIC shadow display (VIC renders here; we blit to the real display
    // when 40-column mode is selected)
    private Display vicShadowDisplay;

    // Disassembler
    protected Disassembler disassembler = new Diss6502();
    protected Disassembler disassemblerZ80 = new DissZ80();

    // ================================================================
    // Constructor
    // ================================================================
    public C128D(String name) {
        super(name);
        setBasePath("c128");

        // Memory
        c128Memory = new C128Memory();

        // PLA (C64-compatible for VIC bank / IO visibility)
        pla = new C64DenisePLA();
        c128Memory.setPLA(pla);

        bootColumn80 = name != null && name.toLowerCase().contains("80");
        c128Memory.setColumn80(bootColumn80);

        // 8502 CPU
        cpu = new MC6502(CYCLES_PER_SECOND);
        cpu.setMemoryDevice(this);
        cpu.setCycleDevice(
                new Device("C128 8502 timing") {
                    @Override
                    public void cycle() {
                        advance8502MachineCycle();
                    }
                });

        // VIC-II
        vic = (VICII) addDevice(new VICII(this, FRAME_EVENT));
        vic.setMemory(c128Memory.getVicMemory());

        // CIAs
        cia1 = (C128CIA1) addDevice(new C128CIA1(), "CIA 1");
        cia2 = (M6526) addDevice(new M6526(), "CIA 2");

        // Datasette
        datasette = (Datasette) addDevice(new Datasette(), "Datasette");

        // Keyboard / Joystick
        joystick = new C128Joystick();
        keyboard = new C128Keyboard();
        keyboard.setJoystick(joystick);
        cia1.setKeyboard(keyboard);

        // Wire interrupts
        vic.setEventDevice(this, BA_LOW_EVENT, BA_HIGH_EVENT);
        vic.setInterruptDevice(this, 0x04);
        cia1.setInterruptDevice(this, 0x02);
        cia2.setInterruptDevice(this, 0x01);
        datasette.setCIA1(cia1);
        datasette.setEventDevice(this, TAPE_EVENT);

        // Z80
        z80 = new Z80(Z80_CLOCK);
        z80.setMemoryDevice(
                new Device("C128 Z80 memory bus") {
                    @Override
                    public int readByte(int address) {
                        return readZ80Byte(address);
                    }

                    @Override
                    public int writeByte(int address, int value) {
                        writeZ80Byte(address, value);
                        return value & 0xff;
                    }
                });
        z80.setCycleDevice(
                new Device("C128 Z80 timing") {
                    @Override
                    public void cycle() {
                        advanceZ80MachineCycle();
                    }
                });
        z80.addInputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));

        // VDC 8563
        vdc = (VDC8563) addDevice(new VDC8563(), "8563 VDC");

        // CPU dispatcher
        c128Processor = new C128Processor();

        // Joystick defaults off
        this.setJoystickEnabled(0, false);
        this.setJoystickEnabled(1, false);
        // SID
        sid = (SID) addDevice(new SID(CYCLES_PER_SECOND, false), "SID");
        sid.setDatasette(datasette);
    }

    // ================================================================
    // Computer interface
    // ================================================================
    @Override
    public String getHostName() {
        return "C128D";
    }

    @Override
    public Memory getMemory() {
        return c128Memory;
    }

    @Override
    public Processor getProcessor() {
        return c128Processor;
    }

    @Override
    public Disassembler getDisassembler() {
        return c128Memory.is8502Selected() ? disassembler : disassemblerZ80;
    }

    public Z80 getZ80() {
        return z80;
    }

    public VDC8563 getVDC() {
        return vdc;
    }

    // ================================================================
    // Initialise
    // ================================================================
    @Override
    public void initialise() {
        // C128 ROMs
        c128Memory.loadBasic128(loadRom("basiclo.rom", 0x4000), loadRom("basichi.rom", 0x4000));
        c128Memory.loadKernal128(loadRom("kernal.rom", 0x4000));
        charGenRom = loadRom("chargen.rom", 0x2000);
        c128Memory.loadChargen128(charGenRom);
        vdc.setCharacterRom(charGenRom);
        vic.setCharacterRom(firstBytes(charGenRom, 0x1000));

        // C64 ROMs (for C64 compatibility mode)
        c128Memory.loadC64Roms(
                loadRom("basic64.rom", 0x2000),
                loadRom("kernal64.rom", 0x2000),
                firstBytes(charGenRom, 0x1000));

        vic.setMemory(c128Memory.getVicMemory());

        // 1571 drive
        realDrive8 = new C1571(this, 8);
        realDrive8.setHostClockRate(CYCLES_PER_SECOND);
        byte[] driveRom = loadDriveRom();
        if (driveRom != null) {
            realDrive8.loadROM(driveRom);
        }
        realDrive8.setEnabled(true);

        // Sound
        SoundPlayer soundPlayer = sid.getSoundPlayer();
        if (soundPlayer != null) {
            setTimer(soundPlayer);
            audioAdd = soundPlayer.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND);
            soundPlayer.play();
        }

        reset();

        if (display != null) {
            display.showMessage(
                    4, 10, "C128D: CTRL+F5 Save - CTRL+F9 Load - CTRL+F6 40/80 - F9/F10 Joy");
        }
    }

    @Override
    public void fastSerialByteReady(int value) {
        if (realDrive8 instanceof C1571) {
            int pending = ((C1571) realDrive8).hostReceiveFastSerial();
            if (pending >= 0) {
                value = pending;
            }
        }
        if (cia1 != null) {
            cia1.receiveSerialByte(value);
        }
    }

    // ----------------------------------------------------------------
    // ROM helpers
    // ----------------------------------------------------------------
    private byte[] loadRom(String fileName, int size) {
        return getRom(romPath + fileName, size);
    }

    private byte[] loadDriveRom() {
        String[] names = {
            romPath + "dos1571.rom",
            romPath + "1571.ROM",
            romPath + "1571b.rom",
            romPath + "1571B.ROM",
            romPath + "1571cr-rom.318047-01.bin",
            romPath + "DD3-1571.ROM",
            romPath + "floppy.rom",
            romPath + "FLOPPY.ROM",
            romPath + "1541.rom",
            "system/c64/rom/FLOPPY.ROM"
        };
        for (String n : names) {
            try {
                System.out.println("C128 Floppy rom loaded:" + n);
                return getRom(n);
            } catch (RuntimeException ignored) {
            }
        }
        return null;
    }

    private byte[] firstBytes(byte[] data, int size) {
        byte[] out = new byte[size];
        if (data != null) {
            System.arraycopy(data, 0, out, 0, Math.min(size, data.length));
        }
        return out;
    }

    // ================================================================
    // Reset
    // ================================================================
    @Override
    public void reset() {
        boolean run = running;
        stop();

        c128Memory.resetC128();
        //        c128Memory.setColumn80(bootColumn80);
        ddrMask = 0x00;
        romEnable = 0x37;
        ioEnable = true;
        manualWarp = false;
        autoWarpCheckCounter = 0;
        baLineLow = false;
        baHoldoffCycles = 0;
        lastMotorState = false;
        allowTapeMotor = false;
        todCounter = 0;
        audioCount = 0;
        fastSerialActive = false;
        fastSerialCpuDirection = false;
        activeInterruptMask = 0;
        c128FastMode = false;
        vicIIeD030 = 0xfc;
        cpu8502HalfCycle = 0;
        cpu8502DispatcherHalfCycle = 0;
        z80HalfCycle = 0;
        z80DispatcherHalfCycle = 0;
        pendingTypeText = "";
        pendingTypeIndex = 0;
        pendingTypeDelay = 0;

        keyboard.reset();
        joystick.reset();
        cia1.reset();
        cia2.reset();
        vic.reset();
        vdc.reset();
        sid.reset();
        datasette.reset();
        cpu.setReady(true);

        IOPort portA = cia2.getPort(M6526.PORT_A);
        portA.setOutput(0x3F);
        portA.setPortMode(0x3F);

        if (realDrive8 != null) {
            realDrive8.reset();
        }
        if (realDrive9 != null) {
            realDrive9.reset();
        }

        // Z80 boots first, initialises MMU, then hands off to 8502
        z80.reset();
        runZ80Bootstrap();

        cpu.reset();
        updateVICBank();

        SoundPlayer sp = sid.getSoundPlayer();
        if (sp != null) {
            sp.resync();
        }

        Samples.stopAll();
        if (run) {
            start();
        }

        new Thread() {
            @Override
            public void run() {
                try {
                    Thread.sleep(1000);
                    allowTapeMotor = true;
                } catch (Exception ignored) {
                }
            }
        }.start();
    }

    /** Step the Z80 until the 8502 is selected or a safety limit is reached. */
    private void runZ80Bootstrap() {
        int guard = 200_000;
        int steps = 0;
        while (!c128Memory.is8502Selected() && guard-- > 0) {
            z80.step();
            steps++;
        }
        if (!c128Memory.is8502Selected()) {
            System.out.println(
                    "[C128D] Z80 bootstrap timed out after "
                            + steps
                            + " steps — forcing 8502 selection");
            finishZ80MachineCycle();
            c128Memory.force8502Selected();
        } else {
            finishZ80MachineCycle();
            System.out.println("[C128D] Z80 bootstrap completed in " + steps + " steps");
        }
    }

    private void advance8502MachineCycle() {
        if (!c128FastMode) {
            cpu8502HalfCycle = 0;
            C128D.this.cycle();
            return;
        }
        if (++cpu8502HalfCycle >= 2) {
            cpu8502HalfCycle = 0;
            C128D.this.cycle();
        }
    }

    private void finish8502MachineCycle() {
        if (cpu8502HalfCycle != 0) {
            cpu8502HalfCycle = 0;
            C128D.this.cycle();
        }
    }

    private void advanceZ80MachineCycle() {
        if (++z80HalfCycle >= 2) {
            z80HalfCycle = 0;
            C128D.this.cycle();
        }
    }

    private void finishZ80MachineCycle() {
        if (z80HalfCycle != 0) {
            z80HalfCycle = 0;
            C128D.this.cycle();
        }
    }

    // ================================================================
    // Main emulation cycle
    // ================================================================
    public void cycle() {
        cycles++;

        boolean is6502 = c128Memory.is8502Selected();
        int CPU6502 = is6502 ? 1 : 0;
        if (lastCPU != CPU6502) {
            lastCPU = CPU6502;
            System.out.println("Using CPU: " + (is6502 ? "6502" : "Z80"));
        }
        pumpTypeString();

        // Drive cycles before CPU so IEC lines are fresh
        if (realDrive8 != null && realDrive8.isEnabled()) {
            realDrive8.executeCycle();
        }
        if (realDrive9 != null && realDrive9.isEnabled()) {
            realDrive9.executeCycle();
        }

        if (++autoWarpCheckCounter >= 1000) {
            autoWarpCheckCounter = 0;
            updateAutoWarp();
        }

        vic.cycle();
        vdc.cycle();
        cia1.cycle();
        cia2.cycle();
        sid.cycle();

        if (++todCounter >= todDivisor) {
            todCounter = 0;
            cia1.todTick();
            cia2.todTick();
        }

        if (baLineLow && baHoldoffCycles > 0) {
            baHoldoffCycles--;
            if (baHoldoffCycles == 0) {
                cpu.setReady(false);
            }
        }

        if ((audioCount += audioAdd) >= AUDIO_TEST) {
            sid.writeAudio();
            audioCount -= AUDIO_TEST;
        }

        datasette.cycle();
    }

    // ================================================================
    // Events (VIC frame, BA lines, tape)
    // ================================================================
    int lastCPU = -1;
    boolean stateLoaded = false;
    boolean useMe = false;
    int scr = 0;
    int[] isRGB = new int[800 * 600];
    int[] lastRGB = new int[800 * 600];

    @Override
    public int event(int id) {
        switch (id) {
            case FRAME_EVENT:
                baLineLow = false;
                baHoldoffCycles = 0;
                cpu.setReady(true);
                if ((isWarp
                        ? warpTiming.frame(
                                getProcessor().getCycles(), CYCLES_PER_SECOND, sid.getSoundPlayer())
                        : frameSkip == 0)) {
                    if (realDrive8 != null && realDrive8.isActive()) {
                        display.showMessage(86, 10, realDrive8.getTrackInfo(), 50);
                    }
                    if (isVdcDisplaySelected()) {
                        vdc.renderFrame();
                    } else {
                        copyVicShadowToDisplay();
                    }
                    if (DISPLAY_CPU) {
                        display.showInfo(520, c128Memory.is8502Selected() ? "6502" : "Z80");
                    }
                    display.setStretchToScale(false);
                    display.updateImage(!isWarp);
                    BufferedImage image = display.getImage();
                    if (stateLoaded && useMe) {
                        boolean save = false;
                        int off = 0;
                        for (int x = 0; x < image.getWidth(); x++) {
                            for (int y = 0; y < image.getHeight(); y++) {
                                isRGB[off++] = image.getRGB(x, y);
                            }
                        }
                        off = 0;
                        for (int x = 0; x < image.getWidth(); x++) {
                            for (int y = 0; y < image.getHeight(); y++) {
                                if (lastRGB[off] != isRGB[off]) {
                                    lastRGB[off] = isRGB[off];
                                    save = true;
                                }
                                off++;
                            }
                        }
                        if (save) {
                            try {
                                ImageIO.write(image, "PNG", new File(scr + ".png"));
                                scr++;
                            } catch (Exception ex) {
                            }
                        }
                    }
                }
                if (!isWarp) {
                    syncProcessor();
                }
                break;

            case BA_LOW_EVENT:
                if (c128FastMode) {
                    cpu.setReady(true);
                    break;
                }
                if (!baLineLow) {
                    baLineLow = true;
                    if (c128Memory.isC64Mode()) {
                        // MC6502 honours RDY on reads; pending writes finish.
                        baHoldoffCycles = 0;
                        cpu.setReady(false);
                    } else {
                        baHoldoffCycles = 3;
                    }
                }
                break;

            case BA_HIGH_EVENT:
                baLineLow = false;
                baHoldoffCycles = 0;
                cpu.setReady(true);
                break;

            case TAPE_EVENT:
                // tape edge — handled by CIA1 FLAG
                break;
        }
        return 0;
    }

    // ================================================================
    // Interrupt forwarding  (IECHost + Computer)
    // ================================================================
    @Override
    public void setInterrupt(int mask) {
        activeInterruptMask |= mask;
        if ((mask & 0x01) != 0) {
            signalActiveNmi();
        }
        syncActiveIrq();
    }

    @Override
    public void clearInterrupt(int mask) {
        activeInterruptMask &= ~mask;
        if ((mask & 0x01) != 0) {
            cpu.releaseNMI();
        }
        syncActiveIrq();
    }

    private void signalActiveNmi() {
        if (c128Memory.is8502Selected()) {
            cpu.nmi();
        } else {
            z80.nmi();
        }
    }

    private void syncActiveIrq() {
        int irqMask = activeInterruptMask & 0x06;
        if (irqMask == 0) {
            cpu.clearIRQ(0x06);
            z80.clearInterrupt(1);
            return;
        }
        if (c128Memory.is8502Selected()) {
            cpu.setIRQ(irqMask);
            z80.clearInterrupt(1);
        } else {
            cpu.clearIRQ(0x06);
            z80.setInterrupt(1);
        }
    }

    @Override
    public int readIECOutput() {
        return getCIA2PortAOutputMask();
    }

    // ================================================================
    // Display
    // ================================================================
    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        vicShadowDisplay = new Display();
        vicShadowDisplay.setImageSize(vic.getDisplaySize(false), Display.SCALE_1);
        vic.setDisplay(vicShadowDisplay);
        if (vdc != null) {
            vdc.setDisplay(value);
        }
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return large ? DISPLAY_SIZE_LARGE : DISPLAY_SIZE;
    }

    /**
     * Large display is 1:1 pixel mapping (768×544). Normal display is 384×272.
     *
     * <p>The VIC shadow is always 272 px tall; copyVicShadowToDisplay() doubles each line to 544
     * px. The VDC renderer handles its own vertical scaling inside renderFrame().
     */
    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_1 : Display.SCALE_1;
    }

    @Override
    public void setPalette(int index) {
        vic.setPalette(index);
    }

    public int getBorderColor() {
        if (display != null) {
            display.setBorderColor(vic.getBorderColorRGB());
        }
        return vic.getBorderColorRGB();
    }

    private boolean isVdcDisplaySelected() {
        return !c128Memory.isC64Mode() && c128Memory.isColumn80Selected();
    }

    /**
     * Copy VIC shadow (384×272) to the main display (768×544).
     *
     * <p>Every VIC pixel row is written twice vertically, giving the authentic C128 "double-line"
     * look in 40-column mode. Horizontal pixels are doubled from 384 → 768.
     */
    private void copyVicShadowToDisplay() {
        if (display == null || vicShadowDisplay == null) {
            return;
        }
        int[] src = vicShadowDisplay.getPixels();
        int[] dst = display.getPixels();
        if (src == null || dst == null) {
            return;
        }

        Dimension vicSize = vic.getDisplaySize(false);
        int srcWidth = vicSize.width;
        int srcHeight = vicSize.height;

        int dstWidth = display.getImageWidth();
        int dstHeight = display.getImageHeight();
        if (srcWidth <= 0 || srcHeight <= 0 || dstWidth <= 0 || dstHeight <= 0) {
            return;
        }

        // ---- centre the VIC picture inside the destination ----
        int vicDisplayWidth = srcWidth * 2; // 384 → 768
        int vicDisplayHeight = srcHeight * 2; // 272 → 544

        int offsetX = Math.max(0, (dstWidth - vicDisplayWidth) / 2);
        int offsetY = Math.max(0, (dstHeight - vicDisplayHeight) / 2);

        // ---- fill entire frame with black ----
        java.util.Arrays.fill(dst, 0xff000000);

        // ---- blit with 2× vertical + 2× horizontal duplication ----
        for (int sy = 0; sy < srcHeight && (offsetY + sy * 2 + 1) < dstHeight; sy++) {
            int srcLine = sy * srcWidth;
            int dstLine0 = (offsetY + sy * 2) * dstWidth + offsetX;
            int dstLine1 = (offsetY + sy * 2 + 1) * dstWidth + offsetX;

            for (int sx = 0; sx < srcWidth && (sx * 2 + 1) < dstWidth; sx++) {
                int c = src[srcLine + sx];
                int dx = sx * 2;
                dst[dstLine0 + dx] = c;
                dst[dstLine0 + dx + 1] = c;
                dst[dstLine1 + dx] = c;
                dst[dstLine1 + dx + 1] = c;
            }
        }
    }

    // ================================================================
    // 8502 memory bus  (readByte / writeByte — called by CPU)
    // ================================================================
    @Override
    public int readByte(int address) {
        address &= 0xffff;

        // CPU port $00/$01
        if (address <= 0x0001) {
            return readCPUPort(address);
        }

        if (c128Memory.isC64Mode()) {
            return readByteC64Mode(address);
        }

        if (address >= 0xd000 && address < 0xe000 && c128Memory.isIOVisible()) {
            return readC128IO(address);
        }

        return c128Memory.readC128Byte(address);
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xffff;
        value &= 0xff;

        if (address <= 0x0001) {
            return writeCPUPort(address, value);
        }

        if (c128Memory.isC64Mode()) {
            return writeByteC64Mode(address, value);
        }

        if (address >= 0xd000 && address < 0xe000 && c128Memory.isIOVisible()) {
            writeC128IO(address, value);
            return value;
        }

        c128Memory.writeC128Byte(address, value);
        return value;
    }

    // ----------------------------------------------------------------
    // CPU port $00 / $01
    // ----------------------------------------------------------------
    private int readCPUPort(int address) {
        if (address == 0) {
            return ddrMask ^ 0xff;
        }
        int ddr = ddrMask ^ 0xff;
        int value = (romEnable & ddr) | (ddrMask & 0x3f);
        if (datasette.getTapeSense() != 0) {
            value |= 0x10;
        } else {
            value &= ~0x10;
        }
        return value | 0xc0;
    }

    private int writeCPUPort(int address, int value) {
        if (address == 0x00) {
            ddrMask = value ^ 0xff;
            setROMEnable(romEnable);
        } else {
            setROMEnable(value);
        }
        return value;
    }

    // ----------------------------------------------------------------
    // C64-compatibility mode memory access
    // ----------------------------------------------------------------
    private int readByteC64Mode(int address) {
        if (ioEnable && address >= 0xd000 && address < 0xe000) {
            return readC64IO(address);
        }
        return c128Memory.readByte(address); // readByte, NICHT readC128Byte
    }

    private int writeByteC64Mode(int address, int value) {
        if (ioEnable && address >= 0xd000 && address < 0xe000) {
            writeC64IO(address, value);
            return value;
        }
        c128Memory.writeByte(address, value); // writeByte, NICHT writeC128Byte
        return value;
    }

    /** C64-mode I/O: identical layout to C64, no VDC/MMU */
    private int readC64IO(int address) {
        if (address < 0xd400) {
            if ((address & 0x3f) == 0x30) {
                return readVICIIeD030();
            }
            return vic.readPort(address);
        }
        if (address < 0xd800) {
            return sid.readPort(address & 0x1f);
        }
        if (address < 0xdc00) {
            return vic.readByte(address & 0x3ff);
        }
        if (address < 0xdd00) {
            return cia1.readPort(address);
        }
        if (address < 0xde00) {
            return readCIA2(address);
        }
        return 0xff;
    }

    private void writeC64IO(int address, int value) {
        if (address < 0xd400) {
            if ((address & 0x3f) == 0x30) {
                writeVICIIeD030(value);
                return;
            }
            vic.writePort(address, value);
        } else if (address < 0xd800) {
            sid.writePort(address & 0x1f, value);
        } else if (address < 0xdc00) {
            vic.writeByte(address, value);
        } else if (address < 0xdd00) {
            cia1.writePort(address, value);
        } else if (address < 0xde00) {
            writeCIA2(address, value);
        }
    }

    // ================================================================
    // Z80 memory bus
    // ================================================================
    protected int readZ80Byte(int address) {
        address &= 0xffff;
        if (c128Memory.isZ80ColorRamWindow(address)) {
            return vic.readByte(address & 0x3ff);
        }
        return c128Memory.readZ80Byte(address);
    }

    protected void writeZ80Byte(int address, int value) {
        address &= 0xffff;
        value &= 0xff;
        if (c128Memory.isZ80ColorRamWindow(address)) {
            vic.writeByte(address & 0x3ff, value);
            return;
        }
        c128Memory.writeZ80Byte(address, value);
    }

    // ================================================================
    // Z80 I/O ports
    // ================================================================
    @Override
    public int readPort(int port) {
        int address = port & 0xffff;
        int page = (address >>> 8) & 0xff;

        if (page <= 0x0f) {
            return readZ80LowIoPage(address);
        }
        if (page >= 0xd0 && page <= 0xdf) {
            if (page == 0xd5 && !c128Memory.isIOVisible()) {
                return 0x00;
            }
            return readC128IO(address);
        }
        return readZ80Byte(address);
    }

    @Override
    public void writePort(int port, int value) {
        int address = port & 0xffff;
        int page = (address >>> 8) & 0xff;
        value &= 0xff;

        if (page <= 0x0f) {
            writeZ80LowIoPage(address, value);
            return;
        }
        if (page >= 0xd0 && page <= 0xdf) {
            if (page == 0xd5 && !c128Memory.isIOVisible()) {
                return;
            }
            writeC128IO(address, value);
            return;
        }
        writeZ80Byte(address, value);
    }

    private int readZ80LowIoPage(int address) {
        return c128Memory.readZ80IoRamBank0(address);
    }

    private void writeZ80LowIoPage(int address, int value) {
        c128Memory.writeZ80IoRamBank0(address, value);
    }

    // ================================================================
    // C128 I/O space  $D000–$DFFF
    // ================================================================
    private int readC128IO(int address) {
        if (address < 0xd400) {
            if ((address & 0x3f) == 0x30) {
                return readVICIIeD030();
            }
            return vic.readPort(address);
        }
        if (address < 0xd500) {
            return sid.readPort(address & 0x1f);
        }
        if (address < 0xd600) {
            return c128Memory.readMMU(address);
        }
        if (address < 0xd700) {
            return vdc.readPort(address);
        }
        if (address < 0xd800) {
            return 0xff; // unused
        }
        if (address < 0xdc00) {
            return vic.readByte(address & 0x3ff); // colour RAM
        }
        if (address < 0xdd00) {
            return readC128CIA1(address);
        }
        if (address < 0xde00) {
            return readC128CIA2(address);
        }
        return 0xff;
    }

    private void writeC128IO(int address, int value) {
        if (address < 0xd400) {
            if ((address & 0x3f) == 0x30) {
                writeVICIIeD030(value);
                return;
            }
            vic.writePort(address, value);
        } else if (address < 0xd500) {
            sid.writePort(address & 0x1f, value);
        } else if (address < 0xd600) {
            writeMMURegister(address, value);
        } else if (address < 0xd700) {
            vdc.writePort(address, value);
        } else if (address < 0xd800) {
            /* unused */ } else if (address < 0xdc00) {
            vic.writeByte(address & 0x3ff, value);
        } else if (address < 0xdd00) {
            writeC128CIA1(address, value);
        } else if (address < 0xde00) {
            writeC128CIA2(address, value);
        }
    }

    private int readVICIIeD030() {
        return vicIIeD030 & 0xff;
    }

    private void writeVICIIeD030(int value) {
        boolean oldFast = c128FastMode;
        vicIIeD030 = (value | 0xfc) & 0xff;
        c128FastMode = (value & 0x01) != 0;
        if (oldFast != c128FastMode) {
            cpu8502HalfCycle = 0;
            cpu8502DispatcherHalfCycle = 0;
        }
    }

    // ----------------------------------------------------------------
    // MMU
    // ----------------------------------------------------------------
    private void writeMMURegister(int address, int value) {
        boolean old8502 = c128Memory.is8502Selected();
        c128Memory.writeMMU(address, value);
        int reg = address & 0x0f;
        if (reg == 5) {
            fastSerialCpuDirection = (c128Memory.getMMURegisters()[5] & 0x08) != 0;
            if (old8502 != c128Memory.is8502Selected()) {
                syncActiveIrq();
            }
        }
    }

    // ----------------------------------------------------------------
    // CIA1 with fast-serial pump
    // ----------------------------------------------------------------
    private int readC128CIA1(int address) {
        int reg = address & 0x0f;
        if (reg == 0x0c || reg == 0x0d) {
            pumpFastSerialDriveByte();
        }
        return cia1.readPort(address);
    }

    private void writeC128CIA1(int address, int value) {
        int reg = address & 0x0f;
        cia1.writePort(address, value);
        if (reg == 0x0c && fastSerialCpuDirection && realDrive8 instanceof C1571) {
            ((C1571) realDrive8).hostSendFastSerial(value & 0xff);
        }
    }

    private void pumpFastSerialDriveByte() {
        if (realDrive8 instanceof C1571) {
            C1571 drive = (C1571) realDrive8;
            int v = drive.hostReceiveFastSerial();
            if (v >= 0) {
                cia1.receiveSerialByte(v);
            }
        }
    }

    // ----------------------------------------------------------------
    // CIA2  ($DC00–$DCFF / $DD00–$DDFF)
    // ----------------------------------------------------------------
    /** Read CIA2 in C128 mode (with fast-serial and IEC). */
    private int readC128CIA2(int address) {
        int reg = address & 0x0f;
        if (reg == 0x00) {
            return readIECPortA(); // IEC + VIC bank
        }
        return cia2.readPort(address);
    }

    /** Read CIA2 in C64-compatibility mode. */
    private int readCIA2(int address) {
        int reg = address & 0x0f;
        if (reg == 0x00) {
            return readIECPortA();
        }
        return cia2.readPort(address);
    }

    /** Shared IEC port-A read (handles drives and ATN). */
    private int readIECPortA() {
        if (!c128Memory.isC64Mode()) serviceIECDrives(2);

        boolean busClkLow = false;
        boolean busDataLow = false;

        int out = getCIA2PortAOutputMask();
        if ((out & 0x10) != 0) {
            busClkLow = true;
        }
        if ((out & 0x20) != 0) {
            busDataLow = true;
        }

        if (realDrive8 != null && realDrive8.isEnabled()) {
            int dl = realDrive8.getIECLines();
            if ((dl & 0x40) != 0) {
                busClkLow = true;
            }
            if ((dl & 0x80) != 0) {
                busDataLow = true;
            }
        }
        if (realDrive9 != null && realDrive9.isEnabled()) {
            int dl = realDrive9.getIECLines();
            if ((dl & 0x40) != 0) {
                busClkLow = true;
            }
            if ((dl & 0x80) != 0) {
                busDataLow = true;
            }
        }

        int input = 0;
        if (!busClkLow) {
            input |= 0x40;
        }
        if (!busDataLow) {
            input |= 0x80;
        }
        return (getCIA2PortAReadBack() & 0x3f) | input;
    }

    /** Write CIA2 in C128 mode. */
    private void writeC128CIA2(int address, int value) {
        writeCIA2(address, value); // shared path handles fast serial too
    }

    /** Write CIA2 — shared between C64 and C128 modes. */
    private void writeCIA2(int address, int value) {
        int reg = address & 0x0f;
        cia2.writePort(address, value);

        switch (reg) {
            case 0x00:
            case 0x02:
                iecOutputReg = value & 0xff;
                if (!c128Memory.isC64Mode()) serviceIECDrives(2);
                updateVICBank();
                break;
        }
    }

    private void updateFastSerialState() {
        int cra = cia2.getCRA();
        fastSerialActive = (cra & M6526.CRA_SPMODE) != 0 && (cra & M6526.CR_START) != 0;
    }

    // ================================================================
    // IEC helpers
    // ================================================================
    private void serviceIECDrives(int cycles) {
        for (int i = 0; i < cycles; i++) {
            if (realDrive8 != null && realDrive8.isEnabled()) {
                realDrive8.executeCycle();
            }
            if (realDrive9 != null && realDrive9.isEnabled()) {
                realDrive9.executeCycle();
            }
        }
    }

    public int getIECLinesForDrive() {
        int lines = 0;
        int out = getCIA2PortAOutputMask();
        if ((out & 0x10) != 0) {
            lines |= 0x40;
        }
        if ((out & 0x20) != 0) {
            lines |= 0x80;
        }
        return lines;
    }

    // ================================================================
    // VIC bank / ROM enable (C64-compatible)
    // ================================================================
    protected void updateVICBank() {
        IOPort port = cia2.getPort(M6526.PORT_A);
        int ddr = port.getPortMode();
        int portA = ((port.getOutput() & ddr) | (~ddr & 0xff)) & 0x03;
        int bank = (~portA & 0x03) << 14;
        vic.setBank(bank);
    }

    protected void setROMEnable(int value) {
        romEnable = value;
        int enable = value | ddrMask;
        c128Memory.setROMEnable(enable);

        if (pla != null) {
            pla.setCartridge(null); // C128D has no CRT slot
            pla.setCpuPortMode(enable);
            ioEnable = pla.isIOVisible();
        } else {
            ioEnable = (enable & 0x03) != 0 && (enable & 0x04) != 0;
        }

        boolean motorOn = (value & 0x20) == 0;
        if (motorOn != lastMotorState) {
            lastMotorState = motorOn;
            if (allowTapeMotor || !motorOn) {
                datasette.setMotor(motorOn);
            }
        }
    }

    protected int getCIA2PortAOutputMask() {
        IOPort portA = cia2.getPort(M6526.PORT_A);
        // Inputs are pulled high before the IEC output inverters. IECHost
        // represents an asserted (low) bus line with a set bit.
        return (portA.getOutput() | ~portA.getPortMode()) & 0xff;
    }

    protected int getCIA2PortAReadBack() {
        IOPort portA = cia2.getPort(M6526.PORT_A);
        int ddr = portA.getPortMode();
        return ((portA.getOutput() & ddr) | (~ddr & 0xff)) & 0xff;
    }

    // ================================================================
    // Warp
    // ================================================================
    protected void toggleWarp() {
        manualWarp = !manualWarp;
        applyWarp(manualWarp);
        if (display != null) {
            display.showMessage(
                    102, 10, "WARP MODE: " + (isWarp ? "ACTIVATED" : "DEACTIVATED"), 50);
        }
    }

    protected void applyWarp(boolean warp) {
        if (isWarp == warp) {
            return;
        }
        isWarp = warp;
        SoundPlayer warpSound = sid.getSoundPlayer();
        if (warpSound != null) {
            warpSound.setUnrestrictedPlayback(isWarp);
            if (!isWarp) warpSound.resync();
        }
        if (isWarp) warpTiming.start(getProcessor().getCycles());
        int hz = CYCLES_PER_SECOND;
        cpu.setCyclesPerSecond(hz);
        if (realDrive8 != null) {
            realDrive8.setWarp(isWarp);
        }
        if (realDrive9 != null) {
            realDrive9.setWarp(isWarp);
        }
        sid.setClockSpeed(hz);
        SoundPlayer sp = sid.getSoundPlayer();
        if (sp != null) {
            setTimer(sp);
            audioAdd = sp.getClockAdder(AUDIO_TEST, hz);
            sp.play();
        }
        if (!isWarp) {
            if (sid.getSoundPlayer() != null) sid.getSoundPlayer().getUpdates();
            startTime = timer != null ? timer.getCount() : System.currentTimeMillis();
            startCycles = getProcessor().getCycles();
        }
    }

    protected void updateAutoWarp() {
        if (!autoWarpEnabled || manualWarp) {
            return;
        }
        boolean active = false;
        if (realDrive8 != null && realDrive8.isEnabled()) {
            active |= realDrive8.isMotorOn();
        }
        if (realDrive9 != null && realDrive9.isEnabled()) {
            active |= realDrive9.isMotorOn();
        }
        if (datasette != null) {
            active |= datasette.isPlaying();
        }
        applyWarp(active);
    }

    public void setAutoWarpEnabled(boolean enabled) {
        autoWarpEnabled = enabled;
        if (!enabled && !manualWarp) {
            applyWarp(false);
        }
        if (display != null) {
            display.showMessage(102, 10, "AUTO-WARP: " + (enabled ? "ENABLED" : "DISABLED"), 50);
        }
    }

    public boolean isAutoWarpEnabled() {
        return autoWarpEnabled;
    }

    // ================================================================
    // Keyboard
    // ================================================================
    boolean altKey = false;
    private boolean ctrlHeld = false;
    private boolean quickStateReleasePending = false;

    @Override
    public void keyPressed(KeyEvent e) {
        int key = e.getKeyCode();
        if (key == KeyEvent.VK_CONTROL) {
            ctrlHeld = true;
        }

        boolean controlDown = ctrlHeld || e.isControlDown();

        if (controlDown && key == KeyEvent.VK_F5) {
            quickStateReleasePending = true;
            quickSaveState();
            e.consume();
            return;
        }

        if (controlDown && key == KeyEvent.VK_F9) {
            quickStateReleasePending = true;
            quickLoadState();
            e.consume();
            return;
        }

        // C128-specific: CTRL+F6 toggles 40/80 columns
        if (controlDown && key == KeyEvent.VK_F6) {
            toggleColumnDisplay();
            e.consume();
            return;
        }

        if (altKey && key == KeyEvent.VK_W) {
            toggleWarp();
            altKey = false;
            e.consume();
            return;
        }
        if (altKey && key == KeyEvent.VK_A) {
            setAutoWarpEnabled(!autoWarpEnabled);
            altKey = false;
            e.consume();
            return;
        }
        if (altKey && key == KeyEvent.VK_P && datasette.isLoaded()) {
            if (datasette.isPlayPressed()) {
                datasette.stop();
                if (display != null) {
                    display.showMessage(42, 10, "DATASETTE - TAPE STOPPED");
                }
            } else {
                datasette.play();
                if (display != null) {
                    display.showMessage(42, 10, "DATASETTE - TAPE PLAYING");
                }
            }
            altKey = false;
            e.consume();
            return;
        }
        if (altKey && key == KeyEvent.VK_R && datasette.isLoaded()) {
            datasette.rewind();
            if (display != null) {
                display.showMessage(42, 10, "DATASETTE - TAPE REWOUND");
            }
            altKey = false;
            e.consume();
            return;
        }
        if (altKey && key == KeyEvent.VK_E && datasette.isLoaded()) {
            datasette.ejectTape();
            if (display != null) {
                display.showMessage(42, 10, "DATASETTE - TAPE EJECTED");
            }
            altKey = false;
            e.consume();
            return;
        }

        if (key == KeyEvent.VK_CLEAR) {
            altKey = true;
        }

        // Suppress keys handled on release
        if (key == KeyEvent.VK_F8
                || key == KeyEvent.VK_F9
                || key == KeyEvent.VK_F10
                || key == KeyEvent.VK_F11) {
            e.consume();
            return;
        }

        keyboard.keyPressed(e.getKeyCode(), e.getKeyLocation());
    }

    @Override
    public void keyReleased(KeyEvent e) {
        int key = e.getKeyCode();
        if (key == KeyEvent.VK_CONTROL) {
            ctrlHeld = false;
        }
        if (quickStateReleasePending && (key == KeyEvent.VK_F5 || key == KeyEvent.VK_F9)) {
            quickStateReleasePending = false;
            e.consume();
            return;
        }
        if (key == KeyEvent.VK_CLEAR) {
            altKey = false;
            return;
        }
        if (key == KeyEvent.VK_F11) {
            vic.setNextPalette();
            e.consume();
            return;
        }
        if (key == KeyEvent.VK_F8) {
            joystick.swapPorts();
            if (display != null) {
                display.showMessage(10, 10, "JOYSTICK PORT SWAPPED");
            }
            e.consume();
            return;
        }
        if (key == KeyEvent.VK_F9) {
            setJoystickEnabled(Joystick.PORT_1, !joystick.isEnabled(Joystick.PORT_1));
            if (display != null) {
                display.showMessage(
                        10, 10, "JOY 1 " + (joystick.isEnabled(Joystick.PORT_1) ? "ON" : "OFF"));
            }
            e.consume();
            return;
        }
        if (key == KeyEvent.VK_F10) {
            setJoystickEnabled(Joystick.PORT_2, !joystick.isEnabled(Joystick.PORT_2));
            if (display != null) {
                display.showMessage(
                        10, 10, "JOY 2 " + (joystick.isEnabled(Joystick.PORT_2) ? "ON" : "OFF"));
            }
            e.consume();
            return;
        }

        keyboard.keyReleased(e.getKeyCode(), e.getKeyLocation());
    }

    private void quickSaveState() {
        boolean wasRunning = running;
        if (wasRunning) {
            stop();
        }
        try {
            C128SaveState state = new C128SaveState();
            state.capture(this);
            state.saveToFile(QUICK_STATE_PATH);
            showStatus("SAVE STATE OK");
        } catch (IOException ex) {
            showStatus("SAVE STATE ERROR: " + ex.getMessage());
            ex.printStackTrace();
        } finally {
            if (wasRunning) {
                start();
            }
        }
    }

    private void quickLoadState() {
        File file = new File(QUICK_STATE_PATH);
        if (!file.exists()) {
            showStatus("NO C128 STATE");
            return;
        }

        boolean wasRunning = running;
        if (wasRunning) {
            stop();
        }
        try {
            reset();
            C128SaveState state = C128SaveState.loadFromFile(QUICK_STATE_PATH);
            state.restore(this);
            afterStateRestore();
            showStatus("LOAD STATE OK");
        } catch (IOException ex) {
            showStatus("LOAD STATE ERROR: " + ex.getMessage());
            ex.printStackTrace();
        } finally {
            if (wasRunning) {
                start();
            }
        }
    }

    private void afterStateRestore() {
        if (charGenRom != null) {
            vdc.setCharacterRom(charGenRom);
            vic.setCharacterRom(firstBytes(charGenRom, 0x1000));
        }
        vic.setMemory(c128Memory.getVicMemory());
        keyboard.setJoystick(joystick);
        cia1.setKeyboard(keyboard);
        updateVICBank();
        syncActiveIrq();
        SoundPlayer sp = sid.getSoundPlayer();
        if (sp != null) {
            sp.resync();
        }
        if (isVdcDisplaySelected()) {
            vdc.renderFrame();
        } else {
            copyVicShadowToDisplay();
        }
    }

    private void showStatus(String message) {
        if (display != null) {
            display.showMessage(10, 10, message, 80);
        }
        System.out.println("[C128D] " + message);
    }

    @Override
    public void displayLostFocus() {
        ctrlHeld = false;
        quickStateReleasePending = false;
        keyboard.reset();
    }

    private void toggleColumnDisplay() {
        c128Memory.setColumn80(!c128Memory.isColumn80Selected());
        if (display != null) {
            display.showMessage(
                    12,
                    10,
                    c128Memory.isColumn80Selected()
                            ? "C128D 80 COLUMN MONITOR"
                            : "C128D 40 COLUMN MONITOR",
                    70);
        }
        if (isVdcDisplaySelected()) {
            vdc.renderFrame();
        } else {
            copyVicShadowToDisplay();
        }
    }

    // ================================================================
    // Joystick helpers
    // ================================================================
    public void swapJoystickPorts() {
        joystick.swapPorts();
    }

    public void setJoystickEnabled(int port, boolean enabled) {
        joystick.setEnabled(port, enabled);
    }

    // ================================================================
    // File loading
    // ================================================================
    public void mountFloppy(int slot, String path) throws Exception {
        if (slot < 0 || slot > 1) throw new java.io.IOException("Use device 8 or 9");
        if (getFloppyDrives() == null || slot >= getFloppyDrives().length)
            throw new java.io.IOException("Drive is not enabled");
        jemu.system.c64.D64DiscImage image =
                path.toLowerCase(java.util.Locale.ROOT).endsWith(".d71")
                        ? new jemu.system.c128.D71DiscImage()
                        : new jemu.system.c64.D64DiscImage();
        try (java.io.InputStream in = openFile(path)) {
            image.load(in, path);
        }
        if (slot == 0) realDrive8.insertDisk(image);
        else realDrive9.insertDisk(image);
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase();
        if (lower.endsWith(".state")) {
            C128SaveState state = C128SaveState.loadFromFile(name);
            state.restore(this);
            afterStateRestore();
            stateLoaded = true;
            return;
        }
        if (lower.endsWith(".d71")) {
            loadD71(name);
            return;
        }
        if (lower.endsWith(".d64")) {
            loadD64(name);
            return;
        }
        if (lower.endsWith(".prg")) {
            loadPRG(name);
            return;
        }
        if (lower.endsWith(".tap")) {
            loadTAP(name);
            return;
        }
        if (lower.endsWith(".t64")) {
            loadT64(name);
            return;
        }
    }

    // ----------------------------------------------------------------
    // D71
    // ----------------------------------------------------------------
    public void loadD71(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            D71DiscImage disk = new D71DiscImage();
            disk.load(in, filename);
            if (realDrive8 != null) {
                realDrive8.setWriteProtected(true);
                realDrive8.insertDisk(disk);
                System.out.println("D71 loaded into drive 8: " + filename);
            }
            if (display != null) {
                display.showMessage(20, 10, "1571: " + new File(filename).getName());
            }
            if (autorun) {
                autorunDisk();
            }
        } finally {
            in.close();
        }
    }

    // ----------------------------------------------------------------
    // D64
    // ----------------------------------------------------------------
    public void loadD64(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            D64DiscImage disk = new D64DiscImage();
            disk.load(in, filename);
            if (realDrive8 != null) {
                realDrive8.setWriteProtected(true);
                realDrive8.insertDisk(disk);
                System.out.println("D64 loaded into drive 8: " + filename);
            }
            if (display != null) {
                display.showMessage(20, 10, "1541: " + new File(filename).getName());
            }
            if (autorun) {
                autorunDisk();
            }
        } finally {
            in.close();
        }
    }

    private void autorunDisk() {
        new Thread() {
            @Override
            public void run() {
                try {
                    Thread.sleep(500);
                    typeString("LOAD\"*\",8\n");
                    Thread.sleep(500);
                    typeString("RUN\n");
                } catch (Exception ignored) {
                }
            }
        }.start();
    }

    // ----------------------------------------------------------------
    // PRG
    // ----------------------------------------------------------------
    public void loadPRG(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            int lo = in.read(), hi = in.read();
            if (lo < 0 || hi < 0) {
                throw new Exception("Invalid PRG");
            }
            int loadAddr = lo | (hi << 8);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            byte[] data = baos.toByteArray();
            for (int i = 0; i < data.length; i++) {
                c128Memory.writeByte(loadAddr + i, data[i] & 0xff);
            }
            int endAddr = loadAddr + data.length;
            if (loadAddr == 0x0801) {
                updateBASICPointers(endAddr);
                typeString("RUN\n");
            }
        } finally {
            in.close();
        }
    }

    // ----------------------------------------------------------------
    // TAP
    // ----------------------------------------------------------------
    public void loadTAP(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            datasette.loadTAP(in);
            if (display != null) {
                display.showMessage(20, 10, "DATASETTE: " + new File(filename).getName());
            }
        } finally {
            in.close();
        }
    }

    // ----------------------------------------------------------------
    // T64
    // ----------------------------------------------------------------
    private final T64File t64File = new T64File();

    public void loadT64(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            t64File.load(in);
            if (!t64File.isLoaded()) {
                throw new Exception("No valid T64 entries");
            }
            T64File.Entry entry = t64File.getFirstValidEntry();
            if (entry == null) {
                throw new Exception("No valid T64 entry");
            }
            byte[] data = t64File.getEntryData(entry);
            int loadAddr = entry.startAddress;
            for (int i = 0; i < data.length; i++) {
                c128Memory.writeByte(loadAddr + i, data[i] & 0xff);
            }
            int endAddr = loadAddr + data.length;
            if (loadAddr == 0x0801) {
                updateBASICPointers(endAddr);
            }
        } finally {
            in.close();
        }
    }

    // ----------------------------------------------------------------
    // BASIC pointer update
    // ----------------------------------------------------------------
    protected void updateBASICPointers(int endAddr) {
        c128Memory.writeByte(0x2d, endAddr & 0xff);
        c128Memory.writeByte(0x2e, (endAddr >> 8) & 0xff);
        c128Memory.writeByte(0x2f, endAddr & 0xff);
        c128Memory.writeByte(0x30, (endAddr >> 8) & 0xff);
        c128Memory.writeByte(0x31, endAddr & 0xff);
        c128Memory.writeByte(0x32, (endAddr >> 8) & 0xff);
        c128Memory.writeByte(0xae, endAddr & 0xff);
        c128Memory.writeByte(0xaf, (endAddr >> 8) & 0xff);
    }

    // ================================================================
    // Datasette controls
    // ================================================================
    public void tapePlay() {
        datasette.play();
    }

    public void tapeStop() {
        datasette.stop();
    }

    public void tapeRewind() {
        datasette.rewind();
    }

    // ================================================================
    // Drive access
    // ================================================================
    public C1571 getRealDrive8() {
        return realDrive8;
    }

    public C1571 getRealDrive9() {
        return realDrive9;
    }

    @Override
    public jemu.core.device.storage.floppy.Drive[] getFloppyDrives() {
        if (realDrive8 != null && realDrive9 != null) {
            return new jemu.core.device.storage.floppy.Drive[] {realDrive8, realDrive9};
        }
        if (realDrive8 != null) {
            return new jemu.core.device.storage.floppy.Drive[] {realDrive8};
        }
        return null;
    }

    // ================================================================
    // Dispose
    // ================================================================
    @Override
    public void dispose() {
        SoundPlayer sp = sid.getSoundPlayer();
        if (sp != null) {
            sp.stop();
            sp.dispose();
        }
        super.dispose();
    }

    // ================================================================
    // Type-ahead
    // ================================================================
    public void typeString(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (pendingTypeIndex >= pendingTypeText.length()) {
            pendingTypeText = text;
            pendingTypeIndex = 0;
        } else {
            pendingTypeText += text;
        }
        pendingTypeDelay = 0;
        pumpTypeString();
    }

    private void pumpTypeString() {
        if (pendingTypeIndex >= pendingTypeText.length()) {
            return;
        }
        if (pendingTypeDelay > 0) {
            pendingTypeDelay--;
            return;
        }
        if ((c128Memory.readByte(0xc6) & 0xff) != 0) {
            return;
        }

        int bufferAddr = 0x0277;
        int maxLen = Math.min(pendingTypeText.length() - pendingTypeIndex, 10);
        for (int i = 0; i < maxLen; i++) {
            char c = pendingTypeText.charAt(pendingTypeIndex + i);
            c128Memory.writeByte(bufferAddr + i, asciiToPetscii(c));
        }
        c128Memory.writeByte(0xc6, maxLen);
        pendingTypeIndex += maxLen;
        pendingTypeDelay = 2000;
    }

    protected int asciiToPetscii(char c) {
        if (c >= 'A' && c <= 'Z') {
            return c;
        }
        if (c >= 'a' && c <= 'z') {
            return c - 32;
        }
        if (c == '\n') {
            return 13;
        }
        return c;
    }

    // ================================================================
    // CPU dispatcher  (Z80 ↔ 8502 dual-CPU)
    // ================================================================
    private Processor activeProcessor() {
        return c128Memory.is8502Selected() ? cpu : z80;
    }

    private final class C128Processor extends Processor {

        C128Processor() {
            super("C128 CPU dispatcher", CYCLES_PER_SECOND);
        }

        @Override
        public void step() {
            Processor active = activeProcessor();
            long before = active.getCycles();
            active.step();
            long delta = active.getCycles() - before;
            if (active == z80) {
                long adjusted = delta + z80DispatcherHalfCycle;
                long masterDelta = adjusted >> 1;
                z80DispatcherHalfCycle = (int) (adjusted & 1);
                if (c128Memory.is8502Selected() && z80DispatcherHalfCycle != 0) {
                    masterDelta++;
                    z80DispatcherHalfCycle = 0;
                    finishZ80MachineCycle();
                }
                cycles += masterDelta > 0 ? masterDelta : 1;
            } else if (c128FastMode) {
                long adjusted = delta + cpu8502DispatcherHalfCycle;
                long masterDelta = adjusted >> 1;
                cpu8502DispatcherHalfCycle = (int) (adjusted & 1);
                if (!c128Memory.is8502Selected() && cpu8502DispatcherHalfCycle != 0) {
                    masterDelta++;
                    cpu8502DispatcherHalfCycle = 0;
                    finish8502MachineCycle();
                }
                cycles += masterDelta > 0 ? masterDelta : 1;
            } else {
                cpu8502DispatcherHalfCycle = 0;
                cycles += delta > 0 ? delta : 1;
            }
        }

        @Override
        public void stepOver() {
            step();
        }

        @Override
        public void reset() {
            cycles = 0;
            cpu8502HalfCycle = 0;
            cpu8502DispatcherHalfCycle = 0;
            z80HalfCycle = 0;
            z80DispatcherHalfCycle = 0;
            lastBreakpointAddress = -1;
            continuingFromBreakpoint = false;
            c128Memory.resetC128();
            c128Memory.setColumn80(bootColumn80);
            ddrMask = 0x00;
            romEnable = 0x37;
            setROMEnable(romEnable);
        }

        @Override
        public String getState() {
            return activeProcessor().getState();
        }

        @Override
        public int getProgramCounter() {
            return activeProcessor().getProgramCounter();
        }
    }

    // ================================================================
    // Misc. getters kept for UI / debugger compatibility
    // ================================================================
    public VICII getVIC() {
        return vic;
    }

    public SID getSID() {
        return sid;
    }

    public C128CIA1 getCIA1() {
        return cia1;
    }

    public M6526 getCIA2() {
        return cia2;
    }

    public MC6502 getCPU() {
        return cpu;
    }

    public C128Joystick getJoystick() {
        return joystick;
    }

    public Datasette getDatasette() {
        return datasette;
    }

    public byte[] getChargenRom() {
        return charGenRom;
    }

    protected boolean autorun = false;

    @Override
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return new jemu.core.device.tape.TapeDeck(this, () -> datasette.isLoaded(), "tap")
                .transport(
                        datasette::play, datasette::pause, datasette::rewind, datasette::ejectTape)
                .progress(datasette::getPosition)
                .status(
                        () ->
                                datasette.isPlaying()
                                        ? "Playing"
                                        : datasette.isPlayPressed()
                                                ? "Play engaged / motor stopped"
                                                : "Paused / press Play");
    }
}
