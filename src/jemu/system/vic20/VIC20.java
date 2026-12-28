/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Commodore VIC-20 Emulator with 1541 Drive Support.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.vic20;

import jemu.core.device.WarpTiming;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import jemu.core.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.memory.*;
import jemu.core.device.io.*;
import jemu.core.device.sound.*;
import jemu.core.device.storage.floppy.Drive;
import jemu.ui.*;
import jemu.util.diss.*;
import jemu.core.device.storage.floppy.C1541;
import jemu.system.c64.C64;
import jemu.system.c64.D64DiscImage;

/**
 * Commodore VIC-20 Emulator with 1541 Drive Support.
 *
 * <p>IEC Bus Layout (VIC-20 specific - active low signals): VIA1 PA0: CLK in (1 = line HIGH) VIA1
 * PA1: DATA in (1 = line HIGH) VIA1 PA7: ATN out (1 = ATN active/LOW) VIA2 CA2: CLK out (inverted!
 * CA2 HIGH = IEC CLK LOW) VIA2 CB2: DATA out (inverted! CB2 HIGH = IEC DATA LOW)
 *
 * @author Markus
 */
public class VIC20 extends Computer implements IECHost {

    // ==================== Timing Constants ====================
    protected static final int CYCLES_PER_SECOND = 1108404; // PAL VIC-20
    protected static final int CYCLES_PER_SECOND_TURBO = CYCLES_PER_SECOND * 20;
    protected static final int AUDIO_TEST = 0x40000000;
    protected static final int FRAME_EVENT = 0;

    // ==================== Components ====================
    protected MC6502 cpu = new MC6502(CYCLES_PER_SECOND);
    protected VIC20Memory memory = new VIC20Memory();
    protected VIC6560 vic;
    protected VIA6522 via1; // $9110 - Joystick + IEC Input + ATN Output
    protected VIA6522 via2; // $9120 - Keyboard + IEC Output (CA2/CB2)

    protected VIC20Keyboard keyboard = new VIC20Keyboard();
    protected Disassembler disassembler = new Diss6502();

    protected boolean autorun = false;
    protected long cycles = 0;
    protected int RAMExpansion;

    // ==================== Audio Sync ====================
    protected int audioAdd;
    protected int audioCount = 0;

    // ==================== IEC Bus State ====================
    protected boolean cpu_atn = false;
    protected boolean cpu_clock = false;
    protected boolean cpu_data = false;

    // 1541 Drives
    protected C1541 realDrive8 = null;
    protected C1541 realDrive9 = null;

    // Datasette (cassette tape)
    protected VIC20Datasette datasette;

    // ==================== Warp Mode ====================
    protected boolean isWarp = false;
    private final WarpTiming warpTiming = new WarpTiming();

    public double getWarpSpeedMultiplier() {
        return isWarp ? warpTiming.getSpeed() : 1.0;
    }

    protected boolean autoWarpEnabled = false;
    protected boolean manualWarp = false;
    protected long autoWarpCheckCounter = 0;

    // ==================== Debug ====================
    protected boolean iecDebug = false;

    // ==================== Constructor ====================
    public VIC20(String name) {
        super(name);

        // Parse RAM expansion from name
        RAMExpansion = VIC20Memory.EXPANSION_NONE;
        String upperName = name.toUpperCase();
        if (upperName.contains("E3K")) {
            RAMExpansion = VIC20Memory.EXPANSION_3K;
        } else if (upperName.contains("E8K")) {
            RAMExpansion = VIC20Memory.EXPANSION_8K;
        } else if (upperName.contains("E16K")) {
            RAMExpansion = VIC20Memory.EXPANSION_16K;
        } else if (upperName.contains("E24K")) {
            RAMExpansion = VIC20Memory.EXPANSION_24K;
        } else if (upperName.contains("E32K")) {
            RAMExpansion = VIC20Memory.EXPANSION_32K;
        } else if (upperName.contains("E35K")) {
            RAMExpansion = VIC20Memory.EXPANSION_35K;
        }

        vic = (VIC6560) addDevice(new VIC6560(this, FRAME_EVENT), "VIC");
        via1 = (VIA6522) addDevice(new VIA6522("VIA #1"), "VIA1");
        via2 = (VIA6522) addDevice(new VIA6522("VIA #2"), "VIA2");
        datasette = (VIC20Datasette) addDevice(new VIC20Datasette(), "VIC20 Datasette");
        datasette.setVIA2(via2);

        cpu.setMemoryDevice(this);
        cpu.setCycleDevice(this);

        via1.setInterruptDevice(cpu, 0x01);
        via2.setInterruptDevice(cpu, 0x02);

        setupVIAHandlers();
        setBasePath("vic20");
    }

    // ==================== VIA Setup ====================
    private void setupVIAHandlers() {
        // VIA #1 ($9110) - Joystick + IEC Input + ATN Output
        via1.setPortAHandler(
                new VIAPortHandler() {
                    @Override
                    public int readPort() {
                        int value = keyboard.getJoystickState();

                        // IEC bus is open-collector, multiple devices can pull lines low
                        boolean anyonePullingClk = cpu_clock;
                        boolean anyonePullingData = cpu_data;

                        if (realDrive8 != null && realDrive8.isEnabled()) {
                            int driveLines = realDrive8.getIECLines();
                            if ((driveLines & 0x40) != 0) anyonePullingClk = true;
                            if ((driveLines & 0x80) != 0) anyonePullingData = true;
                        }
                        if (realDrive9 != null && realDrive9.isEnabled()) {
                            int driveLines = realDrive9.getIECLines();
                            if ((driveLines & 0x40) != 0) anyonePullingClk = true;
                            if ((driveLines & 0x80) != 0) anyonePullingData = true;
                        }

                        // PA0: CLK IN (1 = line high, 0 = pulled low)
                        if (!anyonePullingClk) {
                            value |= 0x01;
                        } else {
                            value &= ~0x01;
                        }

                        // PA1: DATA IN (1 = line high, 0 = pulled low)
                        if (!anyonePullingData) {
                            value |= 0x02;
                        } else {
                            value &= ~0x02;
                        }

                        // PA7: ATN out (reflects current state)
                        if (cpu_atn) {
                            value |= 0x80;
                        } else {
                            value &= ~0x80;
                        }

                        // PA6: cassette sense (0 = PLAY pressed, active LOW — the
                        // KERNAL BITs $911F with #$40 and treats Z=1 as "closed")
                        if (datasette.getTapeSense() == 0) {
                            value &= ~0x40;
                        } else {
                            value |= 0x40;
                        }

                        return value;
                    }

                    @Override
                    public void writePort(int value, int ddr) {
                        // PA7: ATN output (only if configured as output)
                        if ((ddr & 0x80) != 0) {
                            boolean newAtn = (value & 0x80) != 0;
                            if (newAtn != cpu_atn) {
                                cpu_atn = newAtn;
                                if (iecDebug) {
                                    System.out.println(
                                            "[VIC20-IEC] ATN "
                                                    + (cpu_atn ? "ASSERTED" : "released"));
                                }
                            }
                        }
                    }
                });

        via1.setPortBHandler(
                new VIAPortHandler() {
                    @Override
                    public int readPort() {
                        return 0xFF;
                    }

                    @Override
                    public void writePort(int value, int ddr) {}
                });

        // VIA #1 CA2 controls the cassette motor (manual output mode:
        // LOW = motor ON, HIGH = motor OFF — KERNAL $F915/$FD08).
        via1.setCA2Handler(
                new VIA6522.ControlLineHandler() {
                    @Override
                    public void onStateChanged(boolean state) {
                        datasette.setMotor(!state);
                        if (iecDebug) {
                            System.out.println(
                                    "[VIC20-Datasette] CA2 -> MOTOR " + (!state ? "ON" : "OFF"));
                        }
                    }
                });

        // VIA #2 ($9120) - Keyboard Matrix + IEC Output (via CA2/CB2)
        via2.setPortAHandler(
                new VIAPortHandler() {
                    @Override
                    public int readPort() {
                        return keyboard.readRows();
                    }

                    @Override
                    public void writePort(int value, int ddr) {}
                });

        via2.setPortBHandler(
                new VIAPortHandler() {
                    @Override
                    public int readPort() {
                        return 0xFF;
                    }

                    @Override
                    public void writePort(int value, int ddr) {
                        keyboard.setColumnSelect(value);
                    }
                });

        // VIA #2 CA2 controls IEC CLK output (inverted)
        via2.setCA2Handler(
                new VIA6522.ControlLineHandler() {
                    @Override
                    public void onStateChanged(boolean state) {
                        // CA2 HIGH = pull IEC CLK LOW
                        cpu_clock = state;
                        if (iecDebug) {
                            System.out.println(
                                    "[VIC20-IEC] CA2 -> CLK " + (cpu_clock ? "PULL" : "release"));
                        }
                    }
                });

        // VIA #2 CB2 controls IEC DATA output (inverted)
        via2.setCB2Handler(
                new VIA6522.ControlLineHandler() {
                    @Override
                    public void onStateChanged(boolean state) {
                        // CB2 HIGH = pull IEC DATA LOW
                        cpu_data = state;
                        if (iecDebug) {
                            System.out.println(
                                    "[VIC20-IEC] CB2 -> DATA " + (cpu_data ? "PULL" : "release"));
                        }
                    }
                });
    }

    // ==================== IECHost Interface ====================
    @Override
    public int readIECOutput() {
        int output = 0;
        if (cpu_atn) output |= 0x08;
        if (cpu_clock) output |= 0x10;
        if (cpu_data) output |= 0x20;
        return output;
    }

    @Override
    public String getHostName() {
        return "VIC-20";
    }

    // ==================== Border Color ====================
    public int getBorderColor() {
        display.setBorderColor(vic.palette[0]);
        return vic.palette[0];
    }

    // ==================== Initialization ====================
    @Override
    public void initialise() {
        memory.loadROM(VIC20Memory.ROM_KERNAL, getRom(romPath + "KERNAL.ROM", 0x2000));
        memory.loadROM(VIC20Memory.ROM_BASIC, getRom(romPath + "BASIC.ROM", 0x2000));
        memory.loadROM(VIC20Memory.ROM_CHAR, getRom(romPath + "CHAR.ROM", 0x1000));
        memory.setExpansion(RAMExpansion);
        vic.setMemory(memory);

        // Initialize 1541 drives
        realDrive8 = new C1541(this, 8);
        realDrive9 = new C1541(this, 9);

        if (realDrive8 != null) {
            System.out.println("VIC Cycles per second :" + CYCLES_PER_SECOND);
            System.out.println("C64 Cycles per second :" + C64.CYCLES_PER_SECOND);
            System.out.println("Diff :" + (CYCLES_PER_SECOND - C64.CYCLES_PER_SECOND));
            realDrive8.setHostClockRate(C64.CYCLES_PER_SECOND);
        }
        if (realDrive9 != null) {
            realDrive9.setHostClockRate(CYCLES_PER_SECOND);
        }

        // Load 1541 ROM
        byte[] rom1541 = getRom(romPath + "1541.ROM");
        if (rom1541 == null) {
            rom1541 = getRom("c64/1541.ROM");
        }
        if (rom1541 == null) {
            rom1541 = getRom("c64/FLOPPY.ROM");
        }

        if (rom1541 != null) {
            realDrive8.loadROM(rom1541);
            if (realDrive9 != null) {
                realDrive9.loadROM(rom1541);
            }
            System.out.println("  1541 ROM loaded for drive emulation");
        } else {
            System.out.println("  WARNING: 1541 ROM not found - floppy unavailable");
        }

        realDrive8.setEnabled(true);
        if (realDrive9 != null) {
            realDrive9.setEnabled(false);
        }

        // Setup audio timing
        SoundPlayer soundPlayer = vic.getSoundPlayer();
        if (soundPlayer != null) {
            setTimer(soundPlayer);
            audioAdd = soundPlayer.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND);
            soundPlayer.play();
        }

        System.out.println("VIC-20 initialized");
        System.out.println("  CPU: MOS 6502 @ " + (CYCLES_PER_SECOND / 1000) + " kHz");
        System.out.println("  RAM: " + memory.getTotalRAM() + " bytes");
        System.out.println("  1541 Drive ready on device 8 and 9");

        super.initialise();
        java.awt.EventQueue.invokeLater(
                new Runnable() {
                    public void run() {
                        reset();
                    }
                });
    }

    // ==================== Memory Access ====================
    @Override
    public int readByte(int address) {
        address &= 0xFFFF;

        if (address >= 0x9000 && address < 0x9400) {
            int ioOffset = address & 0x00FF;

            if (ioOffset < 0x10) {
                return vic.readPort(address);
            } else if (ioOffset >= 0x10 && ioOffset < 0x20) {
                return via1.readRegister(ioOffset & 0x0F);
            } else if (ioOffset >= 0x20 && ioOffset < 0x30) {
                return via2.readRegister(ioOffset & 0x0F);
            }

            return 0xFF;
        }

        return memory.readByte(address);
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        if (address >= 0x9000 && address < 0x9400) {
            int ioOffset = address & 0x00FF;

            if (ioOffset < 0x10) {
                vic.writePort(address, value);
                return value;
            } else if (ioOffset >= 0x10 && ioOffset < 0x20) {
                via1.writeRegister(ioOffset & 0x0F, value);
                return value;
            } else if (ioOffset >= 0x20 && ioOffset < 0x30) {
                via2.writeRegister(ioOffset & 0x0F, value);
                return value;
            }

            return value;
        }

        return memory.writeByte(address, value);
    }

    // ==================== Cycle / Timing ====================
    @Override
    public void cycle() {
        cycles++;

        // VIAs tick before VIC for proper register timing
        via1.cycle();
        via2.cycle();

        // VIC cycle
        vic.cycle();

        // Datasette: advance pulse playback (drives VIA2 CA1 on pulse edges)
        datasette.cycle();

        // RESTORE Key -> NMI
        via1.setCA1(keyboard.isRestorePressed());

        // Clock 1541 drives
        if (realDrive8 != null && realDrive8.isEnabled()) {
            realDrive8.executeCycle();
        }
        if (realDrive9 != null && realDrive9.isEnabled()) {
            realDrive9.executeCycle();
        }

        // Auto-warp check
        if (++autoWarpCheckCounter >= 1000) {
            autoWarpCheckCounter = 0;
            updateAutoWarp();
        }

        // Audio sync
        if ((audioCount += audioAdd) >= AUDIO_TEST) {
            vic.writeAudio();
            audioCount -= AUDIO_TEST;
        }
    }

    // ==================== Frame Sync ====================
    public void vSync() {
        if ((isWarp
                ? warpTiming.frame(
                        getProcessor().getCycles(), CYCLES_PER_SECOND, vic.getSoundPlayer())
                : frameSkip == 0)) {
            display.setStretchToScale(false);
            getBorderColor();
            display.updateImage(!isWarp);
        }
        if (!isWarp) {
            syncProcessor();
        }
    }

    @Override
    public int event(int id) {
        switch (id) {
            case FRAME_EVENT:
                vSync();
                break;
        }
        return 0;
    }

    // ==================== Warp Mode ====================
    protected void toggleWarp() {
        manualWarp = !manualWarp;
        applyWarp(manualWarp);
        System.out.println("WARP MODE: " + (isWarp ? "ACTIVATED" : "DEACTIVATED"));
    }

    protected void applyWarp(boolean warp) {
        if (isWarp == warp) {
            return;
        }
        isWarp = warp;
        SoundPlayer warpSound = vic.getSoundPlayer();
        if (warpSound != null) {
            warpSound.setUnrestrictedPlayback(isWarp);
            if (!isWarp) warpSound.resync();
        }
        if (isWarp) warpTiming.start(getProcessor().getCycles());

        cpu.setCyclesPerSecond(CYCLES_PER_SECOND);

        SoundPlayer soundPlayer = vic.getSoundPlayer();
        if (soundPlayer != null) {
            audioAdd = soundPlayer.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND);
        }

        if (realDrive8 != null) {
            realDrive8.setWarp(isWarp);
        }
        if (realDrive9 != null) {
            realDrive9.setWarp(isWarp);
        }
        if (!isWarp) {
            if (vic.getSoundPlayer() != null) vic.getSoundPlayer().getUpdates();
            startTime = timer != null ? timer.getCount() : System.currentTimeMillis();
            startCycles = getProcessor().getCycles();
        }
    }

    protected void updateAutoWarp() {
        if (!autoWarpEnabled || manualWarp) {
            return;
        }
        boolean driveActive = false;

        if (realDrive8 != null && realDrive8.isEnabled()) {
            driveActive |= realDrive8.isMotorOn();
        }
        if (realDrive9 != null && realDrive9.isEnabled()) {
            driveActive |= realDrive9.isMotorOn();
        }

        applyWarp(driveActive);
    }

    public void setAutoWarpEnabled(boolean enabled) {
        autoWarpEnabled = enabled;
        if (!enabled && !manualWarp) {
            applyWarp(false);
        }
    }

    public boolean isAutoWarpEnabled() {
        return autoWarpEnabled;
    }

    // ==================== Reset ====================
    @Override
    public void reset() {
        cycles = 0;

        cpu_atn = false;
        cpu_clock = false;
        cpu_data = false;

        manualWarp = false;
        autoWarpCheckCounter = 0;
        audioCount = 0;

        super.reset();

        keyboard.reset();
        via1.reset();
        via2.reset();
        datasette.reset();

        if (realDrive8 != null) {
            realDrive8.reset();
        }
        if (realDrive9 != null) {
            realDrive9.reset();
        }

        SoundPlayer soundPlayer = vic.getSoundPlayer();
        if (soundPlayer != null) {
            soundPlayer.resync();
        }

        System.out.println("VIC-20 reset");
    }

    @Override
    public void dispose() {
        SoundPlayer soundPlayer = vic.getSoundPlayer();
        if (soundPlayer != null) {
            soundPlayer.stop();
            soundPlayer.dispose();
        }
        super.dispose();
    }

    // ==================== Display ====================
    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        vic.setDisplay(value);
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return vic.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_5X3 : Display.SCALE_2X1;
    }

    // ==================== Getters ====================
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

    public VIC6560 getVIC() {
        return vic;
    }

    public C1541 getRealDrive8() {
        return realDrive8;
    }

    public C1541 getRealDrive9() {
        return realDrive9;
    }

    @Override
    public Drive[] getFloppyDrives() {
        int n = getDriveCount();
        return n == 2
                ? new Drive[] {realDrive8, realDrive9}
                : n == 1 ? new Drive[] {realDrive8} : new Drive[0];
    }

    // ==================== Keyboard ====================
    boolean altKey = false;

    @Override
    public void keyPressed(KeyEvent e) {
        if (altKey) {
            switch (e.getKeyCode()) {
                case KeyEvent.VK_W:
                    e.consume();
                    altKey = false;
                    toggleWarp();
                    return;

                case KeyEvent.VK_A:
                    setAutoWarpEnabled(!autoWarpEnabled);
                    System.out.println("AUTO-WARP: " + (autoWarpEnabled ? "ENABLED" : "DISABLED"));
                    e.consume();
                    altKey = false;
                    return;

                case KeyEvent.VK_D:
                    iecDebug = !iecDebug;
                    if (realDrive8 != null) realDrive8.setDebug(iecDebug);
                    System.out.println("IEC DEBUG: " + (iecDebug ? "ON" : "OFF"));
                    e.consume();
                    altKey = false;
                    return;

                case KeyEvent.VK_P:
                    if (datasette.isLoaded()) {
                        if (datasette.isPlayPressed()) {
                            datasette.stop();
                            display.showMessage(42, 10, "DATASETTE - TAPE STOPPED");
                        } else {
                            datasette.play();
                            display.showMessage(42, 10, "DATASETTE - TAPE PLAYING");
                        }
                    }
                    e.consume();
                    altKey = false;
                    return;

                case KeyEvent.VK_R:
                    if (datasette.isLoaded()) {
                        datasette.rewind();
                        display.showMessage(42, 10, "DATASETTE - TAPE REWOUND");
                    }
                    e.consume();
                    altKey = false;
                    return;

                case KeyEvent.VK_E:
                    if (datasette.isLoaded()) {
                        datasette.ejectTape();
                        display.showMessage(42, 10, "DATASETTE - TAPE EJECTED");
                    }
                    e.consume();
                    altKey = false;
                    return;

                case KeyEvent.VK_S:
                    try {
                        String snapName =
                                "vic20-snapshot-"
                                        + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss")
                                                .format(new java.util.Date())
                                        + ".vs20";
                        java.io.File snapFile =
                                new java.io.File(System.getProperty("user.dir"), snapName);
                        saveSnapshot(new java.io.FileOutputStream(snapFile));
                        display.showMessage(
                                20, 10, "SNAPSHOT SAVED\n" + snapFile.getAbsolutePath());
                    } catch (Exception ex) {
                        display.showMessage(20, 10, "SNAPSHOT SAVE FAILED\n" + ex.getMessage());
                    }
                    e.consume();
                    altKey = false;
                    return;
            }
        }

        if (e.getKeyCode() == KeyEvent.VK_CLEAR) {
            altKey = true;
        }
        if (e.getKeyCode() == KeyEvent.VK_F11 || e.getKeyCode() == KeyEvent.VK_F7) {
            e.consume();
            return;
        }
        keyboard.keyPressed(e.getKeyCode(), e.getKeyLocation());
    }

    @Override
    public void keyReleased(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.VK_CLEAR) {
            altKey = false;
        }
        if (e.getKeyCode() == KeyEvent.VK_F11) {
            vic.setNextPalette();
            e.consume();
            return;
        }
        keyboard.keyReleased(e.getKeyCode(), e.getKeyLocation());
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    // ==================== RAM Expansion ====================
    public int getRAMExpansion() {
        return memory.getExpansion();
    }

    public int getDriveCount() {
        return realDrive8 != null && realDrive8.isEnabled()
                ? (realDrive9 != null && realDrive9.isEnabled() ? 2 : 1)
                : 0;
    }

    public void setDriveCount(int count) {
        if (count < 0 || count > 2) throw new IllegalArgumentException("Drive count");
        if (realDrive8 == null || realDrive9 == null)
            throw new IllegalStateException("Initialize drives first");
        realDrive8.setEnabled(count > 0);
        realDrive9.setEnabled(count > 1);
    }

    public void setRAMExpansion(int kilobytes) {
        if (kilobytes != 0
                && kilobytes != 3
                && kilobytes != 8
                && kilobytes != 16
                && kilobytes != 24
                && kilobytes != 32
                && kilobytes != 35) throw new IllegalArgumentException("RAM expansion");
        RAMExpansion = kilobytes;
        memory.setExpansion(kilobytes);
    }

    @Override
    public void setPalette(int index) {
        vic.setPalette(index);
    }

    // ==================== D64/Disk Operations ====================
    public void loadD64(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            loadD64(in, filename);
        } finally {
            in.close();
        }
    }

    public void loadD64(InputStream in, String filename) throws Exception {
        D64DiscImage disk = new D64DiscImage();
        disk.load(in, filename);

        if (realDrive8 != null) {
            realDrive8.insertDisk(disk);
            System.out.println("D64 loaded into 1541 drive 8: " + filename);
        }

        if (autorun) {
            Thread runme =
                    new Thread() {
                        public void run() {
                            try {
                                reset();
                                Thread.sleep(3000);
                                typeString("LOAD\"*\",8\n");
                                Thread.sleep(500);
                                typeString("RUN\n");
                            } catch (Exception ex) {
                            }
                        }
                    };
            runme.start();
        }
    }

    public void ejectD64() {
        if (realDrive8 != null) {
            realDrive8.ejectDisk();
        }
        System.out.println("Disk ejected from drive 8");
    }

    public boolean hasDisk() {
        return realDrive8 != null && realDrive8.hasDisk();
    }

    public D64DiscImage getCurrentDisk() {
        if (realDrive8 != null) {
            return realDrive8.getDisk();
        }
        return null;
    }

    public void listDiskDirectory() {
        D64DiscImage disk = getCurrentDisk();
        if (disk != null && disk.isLoaded()) {
            disk.printDirectory();
        } else {
            System.out.println("No disk in drive 8");
        }
    }

    // ==================== File Loading ====================
    public void mountFloppy(int slot, String path) throws Exception {
        if (slot < 0 || slot >= getDriveCount())
            throw new java.io.IOException("Drive is not enabled");
        jemu.system.c64.D64DiscImage image = new jemu.system.c64.D64DiscImage();
        try (java.io.InputStream in = openFile(path)) {
            image.load(in, path);
        }
        if (slot == 0) realDrive8.insertDisk(image);
        else realDrive9.insertDisk(image);
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String nameLower = name.toLowerCase();

        if (nameLower.endsWith(".d64")) {
            loadD64(name);
            return;
        }

        if (nameLower.endsWith(".tap")) {
            loadTAP(name);
            return;
        }

        if (nameLower.endsWith(".vs20") || nameLower.endsWith(".json")) {
            loadSnapshot(name);
            return;
        }

        loadPRG(name);
    }

    // ==================== Datasette Control ====================
    public void loadTAP(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            String file = new java.io.File(filename).getName();
            datasette.loadTAP(in);
            display.showMessage(
                    20, 10, "DATASETTE: " + file + "\nALT+P - PLAY, ALT+R - REWIND, ALT+E - EJECT");
        } finally {
            in.close();
        }
    }

    public void loadTAP(InputStream in) throws Exception {
        datasette.loadTAP(in);
    }

    public VIC20Datasette getDatasette() {
        return datasette;
    }

    // ==================== Snapshot (JAMSI-compatible JSON) ====================

    /** Loads a VIC-20 snapshot (.vs20, JSON) saved by JAMSI or JEMU. */
    public void loadSnapshot(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            loadSnapshot(in);
            display.showMessage(20, 10, "SNAPSHOT LOADED\n" + new java.io.File(filename).getName());
        } finally {
            in.close();
        }
    }

    public void loadSnapshot(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int r;
        while ((r = in.read(buf)) != -1) baos.write(buf, 0, r);
        String json = new String(baos.toByteArray(), "UTF-8");
        java.util.Map<String, Object> s = Json.obj(Json.parse(json));
        if (!"VIC20SNAP".equals(Json.str(s.get("format")))) {
            throw new Exception("Not a VIC-20 snapshot (format mismatch)");
        }

        java.util.Map<String, Object> cpuS = Json.obj(s.get("cpu"));
        cpu.setSnapshotState(
                Json.num(cpuS.get("A")),
                Json.num(cpuS.get("X")),
                Json.num(cpuS.get("Y")),
                Json.num(cpuS.get("S")),
                Json.num(cpuS.get("PC")),
                Json.num(cpuS.get("P")),
                Json.num(cpuS.get("interruptPending")),
                Json.num(cpuS.get("nmiEdgeDetected")) != 0,
                Json.num(cpuS.get("prevNMIState")),
                Json.num(cpuS.get("pendingNmiPulse")) != 0,
                Json.num(cpuS.get("halted")) != 0,
                Json.num(cpuS.get("ready")) != 0,
                Json.numLong(cpuS.get("cycles")));

        byte[] mem = memory.getMemArray();
        byte[] ram = java.util.Base64.getDecoder().decode(Json.str(s.get("ram")));
        byte[] color = java.util.Base64.getDecoder().decode(Json.str(s.get("colorRam")));
        System.arraycopy(ram, 0, mem, memory.getRAMBase(), Math.min(ram.length, 0x10000));
        System.arraycopy(color, 0, mem, memory.getColorBase(), Math.min(color.length, 0x400));
        memory.setExpansion(Json.num(s.get("expansionKB")));

        java.util.Map<String, Object> vicS = Json.obj(s.get("vic"));
        java.util.List<Object> regList = Json.arr(vicS.get("reg"));
        int[] regs = new int[16];
        for (int i = 0; i < 16; i++) regs[i] = Json.num(regList.get(i));
        vic.applySnapshot(
                regs, Json.num(vicS.get("rasterLine")), Json.num(vicS.get("rasterCycle")));

        java.util.Map<String, Object> snd = Json.obj(s.get("sound"));
        java.util.List<Object> voices = Json.arr(snd.get("voices"));
        int[] vf = new int[3];
        boolean[] ve = new boolean[3];
        int[] vc = new int[3];
        int[] vs = new int[3];
        float[] vo = new float[3];
        for (int i = 0; i < 3; i++) {
            java.util.Map<String, Object> v = Json.obj(voices.get(i));
            vf[i] = Json.num(v.get("freq"));
            ve[i] = Json.num(v.get("enabled")) != 0;
            vc[i] = Json.num(v.get("count"));
            vs[i] = Json.num(v.get("sreg"));
            vo[i] = Json.numFloat(v.get("output"));
        }
        vic.applySnapshotAudio(
                vf,
                ve,
                vc,
                vs,
                vo,
                Json.num(snd.get("noiseFreq")),
                Json.num(snd.get("noiseEnabled")) != 0,
                Json.num(snd.get("noiseCount")),
                Json.num(snd.get("noiseSreg")),
                Json.num(snd.get("noiseLFSR")),
                Json.num(snd.get("noiseLFSR0")),
                Json.num(snd.get("noiseLFSR0old")),
                Json.numFloat(snd.get("noiseOutput")),
                Json.num(snd.get("dividerCounter")),
                Json.num(snd.get("volume")));

        applyViaSnapshot(via1, Json.obj(s.get("via1")));
        applyViaSnapshot(via2, Json.obj(s.get("via2")));

        java.util.Map<String, Object> tapeS = Json.obj(s.get("tape"));
        if (Json.num(tapeS.get("loaded")) != 0 && tapeS.get("data") != null) {
            byte[] tapBytes = java.util.Base64.getDecoder().decode(Json.str(tapeS.get("data")));
            datasette.loadTAP(new java.io.ByteArrayInputStream(tapBytes));
            int pulseIndex = Json.num(tapeS.get("pulseIndex"));
            for (int p = 0; p < pulseIndex; p++) {
                if (datasette.tapFile.getNextPulse() <= 0) break;
            }
            datasette.motorOn = Json.num(tapeS.get("motorOn")) != 0;
            datasette.playPressed = Json.num(tapeS.get("playPressed")) != 0;
            datasette.playbackStarted = datasette.playPressed;
            datasette.cycleCounter = Json.numLong(tapeS.get("cycleCounter"));
            datasette.nextPulseCycle = Json.numLong(tapeS.get("nextPulseCycle"));
            datasette.pulseCount = Json.num(tapeS.get("pulseCount"));
            if (Json.num(tapeS.get("tapeEnded")) != 0) {
                while (datasette.tapFile.getNextPulse() > 0) {
                    /* consume to end */
                }
                datasette.nextPulseCycle = 0;
            }
        } else {
            datasette.reset();
        }
        cycles = cpu.getCycles();
    }

    private void applyViaSnapshot(jemu.core.device.io.VIA6522 v, java.util.Map<String, Object> s) {
        v.setSnapshotState(
                Json.num(s.get("ora")),
                Json.num(s.get("orb")),
                Json.num(s.get("ddra")),
                Json.num(s.get("ddrb")),
                Json.num(s.get("t1c")),
                Json.num(s.get("t1l")),
                Json.num(s.get("t2c")),
                Json.num(s.get("t2l")),
                Json.num(s.get("sr")),
                Json.num(s.get("acr")),
                Json.num(s.get("pcr")),
                Json.num(s.get("ifr")),
                Json.num(s.get("ier")),
                Json.num(s.get("ca1")) != 0,
                Json.num(s.get("ca2")) != 0,
                Json.num(s.get("cb1")) != 0,
                Json.num(s.get("cb2")) != 0,
                Json.num(s.get("t1Running")) != 0,
                Json.num(s.get("t1Reload")) != 0,
                Json.num(s.get("t1Fired")) != 0,
                Json.num(s.get("t2Running")) != 0,
                Json.num(s.get("t2Fired")) != 0);
    }

    /** Saves the current VIC-20 state as a JAMSI-compatible JSON snapshot. */
    public void saveSnapshot(String filename) throws Exception {
        java.io.OutputStream out = new java.io.FileOutputStream(filename);
        try {
            saveSnapshot(out);
            display.showMessage(20, 10, "SNAPSHOT SAVED\n" + filename);
        } finally {
            out.close();
        }
    }

    public void saveSnapshot(java.io.OutputStream out) throws Exception {
        StringBuilder b = new StringBuilder(256);
        b.append("{\"format\":\"VIC20SNAP\",\"version\":1,");

        int[] cs = cpu.getSnapshotState();
        b.append("\"cpu\":{\"A\":")
                .append(cs[0])
                .append(",\"X\":")
                .append(cs[1])
                .append(",\"Y\":")
                .append(cs[2])
                .append(",\"S\":")
                .append(cs[3])
                .append(",\"PC\":")
                .append(cs[4])
                .append(",\"P\":")
                .append(cs[5])
                .append(",\"interruptPending\":")
                .append(cs[6])
                .append(",\"nmiEdgeDetected\":")
                .append(cs[7])
                .append(",\"prevNMIState\":")
                .append(cs[8])
                .append(",\"pendingNmiPulse\":")
                .append(cs[9])
                .append(",\"halted\":")
                .append(cs[10])
                .append(",\"ready\":")
                .append(cs[11])
                .append(",\"cycles\":")
                .append(cpu.getCycles())
                .append("},");

        byte[] mem = memory.getMemArray();
        byte[] ram =
                java.util.Arrays.copyOfRange(
                        mem, memory.getRAMBase(), memory.getRAMBase() + 0x10000);
        byte[] color =
                java.util.Arrays.copyOfRange(
                        mem, memory.getColorBase(), memory.getColorBase() + 0x400);
        b.append("\"ram\":\"")
                .append(java.util.Base64.getEncoder().encodeToString(ram))
                .append("\",");
        b.append("\"colorRam\":\"")
                .append(java.util.Base64.getEncoder().encodeToString(color))
                .append("\",");
        b.append("\"expansionKB\":").append(memory.getExpansion()).append(",");

        b.append("\"vic\":{\"reg\":[");
        for (int i = 0; i < 16; i++) {
            if (i > 0) b.append(',');
            b.append(vic.regs[i]);
        }
        b.append("],\"rasterLine\":")
                .append(vic.rasterLine)
                .append(",\"rasterCycle\":")
                .append(vic.rasterCycle)
                .append(",\"irqAsserted\":0},");

        appendViaJson(b, "via1", via1.getSnapshotState());
        b.append(',');
        appendViaJson(b, "via2", via2.getSnapshotState());
        b.append(',');

        b.append("\"sound\":{\"voices\":[");
        for (int i = 0; i < 3; i++) {
            if (i > 0) b.append(',');
            b.append("{\"freq\":")
                    .append(vic.voiceFreq[i])
                    .append(",\"enabled\":")
                    .append(vic.voiceEnabled[i] ? 1 : 0)
                    .append(",\"count\":")
                    .append(vic.voiceCount[i])
                    .append(",\"sreg\":")
                    .append(vic.voiceSreg[i])
                    .append(",\"output\":")
                    .append(vic.voiceOutput[i])
                    .append('}');
        }
        b.append("],\"noiseFreq\":")
                .append(vic.noiseFreq)
                .append(",\"noiseEnabled\":")
                .append(vic.noiseEnabled ? 1 : 0)
                .append(",\"noiseCount\":")
                .append(vic.noiseCount)
                .append(",\"noiseSreg\":")
                .append(vic.noiseSreg)
                .append(",\"noiseLFSR\":")
                .append(vic.noiseLFSR)
                .append(",\"noiseLFSR0\":")
                .append(vic.noiseLFSR0)
                .append(",\"noiseLFSR0old\":")
                .append(vic.noiseLFSR0old)
                .append(",\"noiseOutput\":")
                .append(vic.noiseOutput)
                .append(",\"dividerCounter\":")
                .append(vic.dividerCounter)
                .append(",\"volume\":")
                .append(vic.volume)
                .append("},");

        if (datasette.isLoaded()) {
            b.append("\"tape\":{\"loaded\":1,\"name\":\"\",\"data\":\"")
                    .append(java.util.Base64.getEncoder().encodeToString(buildTapBytes()))
                    .append("\",\"pulseIndex\":")
                    .append(datasette.tapFile.getPulsePosition())
                    .append(",\"motorOn\":")
                    .append(datasette.motorOn ? 1 : 0)
                    .append(",\"playPressed\":")
                    .append(datasette.playPressed ? 1 : 0)
                    .append(",\"cycleCounter\":")
                    .append(datasette.cycleCounter)
                    .append(",\"nextPulseCycle\":")
                    .append(datasette.nextPulseCycle)
                    .append(",\"currentPulseLength\":0")
                    .append(",\"pulseCount\":")
                    .append(datasette.pulseCount)
                    .append(",\"playingActive\":")
                    .append(datasette.isPlaying() ? 1 : 0)
                    .append(",\"pulseLevel\":0")
                    .append(",\"tapeEnded\":0")
                    .append(",\"tapeCounter\":0,\"tapeCounterCycles\":0}");
        } else {
            b.append(
                    "\"tape\":{\"loaded\":0,\"name\":\"\",\"data\":null,\"pulseIndex\":0,\"motorOn\":0,\"playPressed\":0,\"cycleCounter\":0,\"nextPulseCycle\":0,\"currentPulseLength\":0,\"pulseCount\":0,\"playingActive\":0,\"pulseLevel\":0,\"tapeEnded\":1,\"tapeCounter\":0,\"tapeCounterCycles\":0}");
        }
        b.append(",\"cyclesInFrame\":0}");
        out.write(b.toString().getBytes("UTF-8"));
    }

    private void appendViaJson(StringBuilder b, String key, int[] v) {
        // getState() order: ora, orb, ddra, ddrb, t1c, t1l, t2c, t2l, sr, acr,
        // pcr, ifr, ier, ca1, ca2, cb1, cb2, t1Running, t1Reload, t1Fired,
        // t2Running, t2Fired.
        b.append('"')
                .append(key)
                .append("\":{\"ora\":")
                .append(v[0])
                .append(",\"orb\":")
                .append(v[1])
                .append(",\"ddra\":")
                .append(v[2])
                .append(",\"ddrb\":")
                .append(v[3])
                .append(",\"t1c\":")
                .append(v[4])
                .append(",\"t1l\":")
                .append(v[5])
                .append(",\"t2c\":")
                .append(v[6])
                .append(",\"t2l\":")
                .append(v[7])
                .append(",\"sr\":")
                .append(v[8])
                .append(",\"acr\":")
                .append(v[9])
                .append(",\"pcr\":")
                .append(v[10])
                .append(",\"ifr\":")
                .append(v[11])
                .append(",\"ier\":")
                .append(v[12])
                .append(",\"ca1\":")
                .append(v[13])
                .append(",\"ca2\":")
                .append(v[14])
                .append(",\"cb1\":")
                .append(v[15])
                .append(",\"cb2\":")
                .append(v[16])
                .append(",\"t1Running\":")
                .append(v[17])
                .append(",\"t1Reload\":")
                .append(v[18])
                .append(",\"t1Fired\":")
                .append(v[19])
                .append(",\"t2Running\":")
                .append(v[20])
                .append(",\"t2Fired\":")
                .append(v[21])
                .append('}');
    }

    /** Rebuilds a complete TAP file (20-byte header + data) from the loaded TAP. */
    private byte[] buildTapBytes() {
        jemu.system.c64.TAPFile tf = datasette.tapFile;
        byte[] raw = tf.getRawData();
        int dataSize = tf.getDataSize();
        byte[] out = new byte[20 + dataSize];
        System.arraycopy("C64-TAPE-RAW".getBytes(), 0, out, 0, 12);
        out[12] = (byte) tf.getVersion();
        out[16] = (byte) (dataSize & 0xff);
        out[17] = (byte) ((dataSize >> 8) & 0xff);
        out[18] = (byte) ((dataSize >> 16) & 0xff);
        out[19] = (byte) ((dataSize >> 24) & 0xff);
        if (raw != null) System.arraycopy(raw, 0, out, 20, Math.min(raw.length, dataSize));
        return out;
    }

    public void loadPRG(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            loadPRG(in);
        } finally {
            in.close();
            this.runRelinkBasic();
        }
    }

    public void loadPRG(InputStream in) throws Exception {
        int lo = in.read();
        int hi = in.read();
        if (lo < 0 || hi < 0) {
            throw new Exception("Invalid PRG file");
        }
        int loadAddr = lo | (hi << 8);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) != -1) {
            baos.write(buffer, 0, read);
        }
        byte[] data = baos.toByteArray();

        System.out.println(
                "Loading PRG at $"
                        + String.format("%04X", loadAddr)
                        + " ("
                        + data.length
                        + " bytes)");

        for (int i = 0; i < data.length; i++) {
            memory.writeByte(loadAddr + i, data[i] & 0xFF);
        }

        int endAddr = loadAddr + data.length;
        if (loadAddr == memory.getBasicStart()) {
            updateBASICPointers(endAddr);
            System.out.println("BASIC program loaded. Type RUN to start.");
        }

        if (autorun) {
            typeString("RUN\r");
        }
    }

    protected void updateBASICPointers(int endAddr) {
        memory.writeByte(0x2D, endAddr & 0xFF);
        memory.writeByte(0x2E, (endAddr >> 8) & 0xFF);
        memory.writeByte(0x2F, endAddr & 0xFF);
        memory.writeByte(0x30, (endAddr >> 8) & 0xFF);
        memory.writeByte(0x31, endAddr & 0xFF);
        memory.writeByte(0x32, (endAddr >> 8) & 0xFF);
        memory.writeByte(0xAE, endAddr & 0xFF);
        memory.writeByte(0xAF, (endAddr >> 8) & 0xFF);
    }

    // ==================== Auto-Type Utilities ====================
    public void typeString(String text) {
        int bufferAddr = 0x0277;
        int maxLen = Math.min(text.length(), 10);
        for (int i = 0; i < maxLen; i++) {
            int petscii = text.charAt(i);
            if (petscii >= 'a' && petscii <= 'z') {
                petscii -= 32;
            }
            if (petscii == '\n' || petscii == '\r') {
                petscii = 13;
            }
            memory.writeByte(bufferAddr + i, petscii);
        }
        memory.writeByte(0xC6, maxLen);
    }

    public void autoType(String input) {
        int off = 631;
        for (int i = 0; i < input.length(); i++) {
            memory.getMemory()[off++] = (byte) ((char) input.charAt(i));
        }
        memory.getMemory()[off] = 13;
        memory.getMemory()[0xC6] = (byte) input.length();
    }

    public void reLinkBasic() {
        autoType("SYS50483\r\n");
    }

    public void runBasic() {
        autoType("RUN\r\n");
    }

    public void runRelinkBasic() {
        Thread runner =
                new Thread() {
                    public void run() {
                        reLinkBasic();
                        try {
                            Thread.sleep(1000);
                        } catch (Exception ex) {
                        }
                        runBasic();
                    }
                };
        runner.start();
    }

    public void setAutorun(boolean enabled) {
        this.autorun = enabled;
    }

    // ==================== Debug ====================
    public void setDebug(boolean enabled) {
        iecDebug = enabled;
        if (realDrive8 != null) {
            realDrive8.setDebug(enabled);
        }
    }

    public void setIECDebug(boolean enabled) {
        iecDebug = enabled;
    }

    public String getStateInfo() {
        StringBuilder sb = new StringBuilder();

        sb.append("CPU: PC=$").append(String.format("%04X", cpu.getProgramCounter()));
        sb.append(" A=$").append(String.format("%02X", cpu.getA()));
        sb.append(" X=$").append(String.format("%02X", cpu.getX()));
        sb.append(" Y=$").append(String.format("%02X", cpu.getY()));
        sb.append("\n");

        sb.append("IEC Output: ATN=").append(cpu_atn ? "PULL" : "rel");
        sb.append(" CLK=").append(cpu_clock ? "PULL" : "rel");
        sb.append(" DATA=").append(cpu_data ? "PULL" : "rel");
        sb.append("\n");

        sb.append("VIA2: CA2=").append(via2.getCA2() ? "H" : "L");
        sb.append(" CB2=").append(via2.getCB2() ? "H" : "L");
        sb.append(" PCR=$").append(String.format("%02X", via2.getPCR()));
        sb.append("\n");

        if (realDrive8 != null) {
            sb.append("Drive 8: ");
            sb.append(realDrive8.isEnabled() ? "ENABLED" : "disabled");
            if (realDrive8.hasDisk()) {
                sb.append(", Track: ").append(realDrive8.getCurrentTrack());
                sb.append(", Motor: ").append(realDrive8.isMotorOn() ? "ON" : "OFF");
            } else {
                sb.append(", No disk");
            }
            sb.append("\n");
        }

        return sb.toString();
    }

    public void printState() {
        System.out.println(getStateInfo());
    }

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
