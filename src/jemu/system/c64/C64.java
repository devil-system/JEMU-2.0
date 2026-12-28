/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Commodore 64 Emulator with SID sound, Datasette, Joystick, 1541 Drive, and
 *               Cartridge support.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// C64.java - Cleaned up: KernalTrap and HLE floppy removed, real C1541 only
package jemu.system.c64;

import jemu.core.device.WarpTiming;

import jemu.core.device.storage.floppy.C1541;
import jemu.core.device.storage.floppy.Samples;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.memory.*;
import jemu.core.device.io.*;
import jemu.core.device.sound.*;
import jemu.ui.*;
import jemu.util.diss.*;

/** Commodore 64 Emulator with SID sound, Datasette, Joystick, 1541 Drive, and Cartridge support. */
public class C64 extends Computer implements IECHost {

    protected boolean autorun = false;
    protected boolean isSX64 = false;

    public static final int CYCLES_PER_SECOND = 985248;
    public static final int CYCLES_PER_SECOND_NTSC = 1022727;
    protected static final int CYCLES_PER_SECOND_TURBO = CYCLES_PER_SECOND * 20;
    protected static final int AUDIO_TEST = 0x40000000;

    protected static final int FRAME_EVENT = 0;
    protected static final int BA_LOW_EVENT = 1;
    protected static final int BA_HIGH_EVENT = 2;
    protected static final int TAPE_EVENT = 3;

    // Core components
    protected MC6502 cpu;
    protected C64Memory memory;
    protected C64DenisePLA pla;
    protected VICII vic;
    protected SID sid;
    protected CIA1 cia1;
    protected M6526 cia2;

    // Datasette
    protected Datasette datasette;

    // Keyboard and Joystick
    protected Keyboard keyboard;
    protected Joystick joystick;

    // Real 1541 Drive (cycle-accurate, own 6502)
    protected C1541 realDrive8 = null;
    protected C1541 realDrive9 = null;

    // T64 file support
    protected T64File t64File = new T64File();

    // CRT Cartridge support
    protected CRTFile cartridge = null;

    // Disassembler
    protected Disassembler disassembler = new Diss6502();

    // Audio timing
    protected int audioAdd;
    protected int audioCount = 0;

    // Motor state cache
    protected boolean lastMotorState = false;
    protected boolean allowTapeMotor = false;

    // Memory mapping
    protected int ddrMask = 0x00;
    protected int romEnable = 0x2f;
    protected boolean ioEnable = true;

    // Cycle counter for periodic tasks
    protected long cycles = 0;
    protected boolean baLineLow = false;
    protected int baHoldoffCycles = 0;

    // TOD counter (50/60 Hz)
    protected int todCounter = 0;
    protected static final int TOD_DIVISOR_PAL = 19705;
    protected static final int TOD_DIVISOR_NTSC = 16421;
    protected int todDivisor = TOD_DIVISOR_PAL;

    // D64 Manager GUI
    protected D64Gui d64Gui = null;

    // Shadow register for CIA2 PA output (IEC lines)
    protected int iecOutputReg = 0x3F;
    private String pendingTypeText = "";
    private int pendingTypeIndex = 0;
    private int pendingTypeDelay = 0;

    // Optional debugger telemetry. No UI dependency; empty when the board is hidden.
    private transient volatile java.util.function.IntConsumer[] boardAccessObservers =
            new java.util.function.IntConsumer[0];

    public synchronized void addBoardAccessObserver(java.util.function.IntConsumer observer) {
        java.util.function.IntConsumer[] next =
                java.util.Arrays.copyOf(boardAccessObservers, boardAccessObservers.length + 1);
        next[next.length - 1] = observer;
        boardAccessObservers = next;
    }

    public synchronized void removeBoardAccessObserver(java.util.function.IntConsumer observer) {
        java.util.List<java.util.function.IntConsumer> next =
                new java.util.ArrayList<java.util.function.IntConsumer>(
                        java.util.Arrays.asList(boardAccessObservers));
        next.remove(observer);
        boardAccessObservers = next.toArray(new java.util.function.IntConsumer[next.size()]);
    }

    private void boardAccess(int address, boolean write) {
        if (!jemu.core.device.BoardTelemetry.ENABLED) return;
        java.util.function.IntConsumer[] listeners = boardAccessObservers;
        // Exclude disassembler/memory-window reads on the Swing thread.
        if (listeners.length == 0 || Thread.currentThread() != thread) return;
        int region =
                write
                        ? (ioEnable && address >= 0xd000 && address < 0xe000
                                ? C64DenisePLA.REGION_IO
                                : C64DenisePLA.REGION_RAM)
                        : pla.regionForCpuRead(address);
        int event = (address & 0xffff) | (write ? 0x10000 : 0) | (region << 17);
        for (java.util.function.IntConsumer listener : listeners) listener.accept(event);
    }

    public int getBorderColor() {
        display.setBorderColor(vic.getBorderColorRGB());
        return vic.getBorderColorRGB();
    }

    protected boolean isWarp = false;
    private final WarpTiming warpTiming = new WarpTiming();

    public double getWarpSpeedMultiplier() {
        return isWarp ? warpTiming.getSpeed() : 1.0;
    }

    protected boolean autoWarpEnabled = false;
    protected boolean manualWarp = false;

    // ==================== Constructor ====================
    public C64(String name) {
        super(name);
        isSX64 = name.toUpperCase().contains("SX64");
        cpu = new MC6502(CYCLES_PER_SECOND);
        pla = new C64DenisePLA();
        memory = new C64Memory();
        memory.setPLA(pla);
        cpu.setMemoryDevice(this);
        cpu.setCycleDevice(this);

        // Dann VIC, mit bereits vorhandenem Memory
        vic = (VICII) addDevice(new VICII(this, FRAME_EVENT));
        vic.setMemory(memory.getMemory());

        // SID, CIA, etc.
        sid = (SID) addDevice(new SID(CYCLES_PER_SECOND, false), "SID");
        cia1 = (CIA1) addDevice(new CIA1(), "CIA 1");
        cia2 = (M6526) addDevice(new M6526(), "CIA 2");
        datasette = (Datasette) addDevice(new Datasette(), "Datasette");
        keyboard = new Keyboard();
        joystick = new Joystick();

        // Kopplung
        cpu.setMemoryDevice(this);
        cpu.setCycleDevice(this);
        vic.setEventDevice(this, BA_LOW_EVENT, BA_HIGH_EVENT);
        vic.setInterruptDevice(cpu, 0x04);
        cia1.setInterruptDevice(this, 0x02);
        keyboard.setJoystick(joystick);
        cia1.setKeyboard(keyboard);
        cia2.setInterruptDevice(this, 0x01);
        datasette.setCIA1(cia1);
        datasette.setEventDevice(this, TAPE_EVENT);
        setBasePath("c64");
    }

    protected void toggleWarp() {
        manualWarp = !manualWarp;
        applyWarp(manualWarp);
        display.showMessage(102, 10, "WARP MODE: " + (isWarp ? "ACTIVATED" : "DEACTIVATED"), 50);
    }

    protected void applyWarp(boolean warp) {
        if (isWarp == warp) {
            return; // Bereits im gewünschten Zustand
        }
        isWarp = warp;
        SoundPlayer warpSound = sid.getSoundPlayer();
        if (warpSound != null) {
            warpSound.setUnrestrictedPlayback(isWarp);
            if (!isWarp) warpSound.resync();
        }
        if (isWarp) warpTiming.start(getProcessor().getCycles());
        cpu.setCyclesPerSecond(CYCLES_PER_SECOND);
        if (realDrive8 != null) {
            realDrive8.setWarp(isWarp);
        }
        if (realDrive9 != null) {
            realDrive9.setWarp(isWarp);
        }
        sid.setClockSpeed(CYCLES_PER_SECOND);
        SoundPlayer soundPlayer = sid.getSoundPlayer();
        if (soundPlayer != null) {
            setTimer(soundPlayer);
            audioAdd = soundPlayer.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND);
            soundPlayer.play();
        }
        if (!isWarp) {
            if (sid.getSoundPlayer() != null) sid.getSoundPlayer().getUpdates();
            startTime = timer != null ? timer.getCount() : System.currentTimeMillis();
            startCycles = getProcessor().getCycles();
        }
    }

    protected void updateAutoWarp() {
        if (!autoWarpEnabled || manualWarp) {
            return; // Deaktiviert oder manuell gesteuert
        }
        boolean driveActive = false;

        if (realDrive8 != null && realDrive8.isEnabled()) {
            driveActive |= realDrive8.isMotorOn();
        }
        if (realDrive9 != null && realDrive9.isEnabled()) {
            driveActive |= realDrive9.isMotorOn();
        }

        if (datasette != null) {
            driveActive |= datasette.isPlaying();
        }

        applyWarp(driveActive);
    }

    @Override
    public int readIECOutput() {
        return getCIA2PortAOutputMask();
    }

    @Override
    public String getHostName() {
        return "C64";
    }

    // Interrupt forwarding from CIA/VIC to CPU
    @Override
    public void setInterrupt(int mask) {
        if ((mask & 0x01) != 0) {
            cpu.nmi();
        }
        if ((mask & 0x02) != 0) {
            cpu.setIRQ(0x02);
        }
    }

    @Override
    public void clearInterrupt(int mask) {
        if ((mask & 0x01) != 0) {
            cpu.releaseNMI();
        }
        if ((mask & 0x02) != 0) {
            cpu.clearIRQ(0x02);
        }
    }

    protected byte[] charGenRom;

    public byte[] getChargenRom() {
        return charGenRom;
    }

    // ==================== Initialization ====================
    @Override
    public void initialise() {
        M6526.setDebugEnabled(false);
        M6526.setFlagDebug(false);
        Datasette.setDebug(false);

        memory.loadROM(C64Memory.ROM_BASIC, getRom(romPath + "BASIC.ROM", 0x2000));
        memory.loadROM(
                C64Memory.ROM_KERNAL,
                getRom(romPath + (isSX64 ? "KERNALSX64.ROM" : "KERNAL.ROM"), 0x2000));
        charGenRom = getRom(romPath + "CHAR.ROM");
        memory.loadROM(C64Memory.ROM_CHAR, charGenRom);
        vic.setMemory(memory.getMemory());

        // Initialize real 1541 drives
        realDrive8 = new C1541(this, 8);
        realDrive9 = new C1541(this, 9);

        if (realDrive8 != null) {
            realDrive8.setHostClockRate(CYCLES_PER_SECOND);
        }
        if (realDrive9 != null) {
            realDrive9.setHostClockRate(CYCLES_PER_SECOND);
        }
        byte[] rom1541 = getRom(romPath + "FLOPPY.ROM");
        if (rom1541 != null) {
            realDrive8.loadROM(rom1541);
            if (realDrive9 != null) {
                realDrive9.loadROM(rom1541);
            }
            System.out.println("  1541 ROM loaded for drive emulation");
        } else {
            System.out.println("  WARNING: 1541.ROM not found - floppy unavailable");
        }
        realDrive8.setEnabled(true);
        if (realDrive9 != null) {
            realDrive9.setEnabled(false);
        }

        SoundPlayer soundPlayer = sid.getSoundPlayer();
        if (soundPlayer != null) {
            setTimer(soundPlayer);
            audioAdd = soundPlayer.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND);
            soundPlayer.play();
        }

        System.out.println("C64 initialized");
        System.out.println("  1541 Drive ready on device 8 and 9");

        super.initialise();
        display.showMessage(4, 10, "F9/F10: Enable/Disable Joy 1/2 - F8: Swap ports");
        sid.setDatasette(datasette);
        this.setJoystickEnabled(0, false);
        this.setJoystickEnabled(1, false);
    }

    // ==================== D64 Manager ====================
    public void openD64Manager() {
        if (d64Gui == null || !d64Gui.isVisible()) {
            d64Gui = new D64Gui(this);
        }
        if (hasDisk()) {
            d64Gui.disk = getCurrentDisk();
            d64Gui.refreshDirectory();
        }
        d64Gui.setVisible(true);
        d64Gui.toFront();
    }

    public D64Gui getD64Gui() {
        return d64Gui;
    }

    @Override
    public void setPalette(int index) {
        vic.setPalette(index);
    }

    protected long autoWarpCheckCounter = 0;

    // ==================== Main Cycle ====================
    public void cycle() {
        cycles++;
        if (sidPlayer != null) {
            sidPlayer.cycle();
        }
        if (cycles > 2000000 && datasette.motorOn && datasette.playPressed) {
            monitorTapeLoad();
            cycles = 0;
        }
        pumpTypeString();

        // Clock 1541 drives BEFORE C64 CPU so IEC lines are fresh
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

    public void setAutoWarpEnabled(boolean enabled) {
        autoWarpEnabled = enabled;
        if (!enabled && !manualWarp) {
            applyWarp(false); // Warp deaktivieren wenn Auto-Warp aus
        }
        display.showMessage(102, 10, "AUTO-WARP: " + (enabled ? "ENABLED" : "DISABLED"), 50);
    }

    public boolean isAutoWarpEnabled() {
        return autoWarpEnabled;
    }

    // ==================== Reset ====================
    @Override
    public void reset() {
        boolean run = running;
        stop();

        memory.clearRAM();
        ddrMask = 0x00;
        romEnable = 0x37;
        manualWarp = false;
        autoWarpCheckCounter = 0;
        baLineLow = false;
        baHoldoffCycles = 0;
        pendingTypeText = "";
        pendingTypeIndex = 0;
        pendingTypeDelay = 0;
        lastMotorState = false;
        allowTapeMotor = false;
        todCounter = 0;
        audioCount = 0;

        if (cartridge != null && cartridge.isLoaded()) {
            cartridge.reset();
            memory.attachCartridge(cartridge);
        }

        setROMEnable(romEnable);

        keyboard.reset();
        joystick.reset();
        cia1.reset();
        cia2.reset();
        vic.reset();
        sid.reset();
        datasette.reset();
        cpu.setReady(true);

        IOPort portA = cia2.getPort(M6526.PORT_A);
        portA.setOutput(0x3F);
        portA.setPortMode(0x3F);
        updateVICBank();

        iecOutputReg = 0x07;
        updateCartridgeMemoryMap();

        if (realDrive8 != null) {
            realDrive8.reset();
        }
        if (realDrive9 != null) {
            realDrive9.reset();
        }

        cpu.reset();

        if (cartridge != null && cartridge.isLoaded()) {
            if (cartridge.needsCustomReset()) {
                cpu.setPC(cartridge.getCustomResetVector());
            } else if (cartridge.isUltimax() && cartridge.hasROMH()) {
                int lo = cartridge.readROMH(0xFFFC);
                int hi = cartridge.readROMH(0xFFFD);
                cpu.setPC(lo | (hi << 8));
            }
        }

        updateAutoWarp();

        SoundPlayer soundPlayer = sid.getSoundPlayer();
        if (soundPlayer != null) {
            soundPlayer.resync();
        }

        if (run) {
            start();
        }
        Samples.stopAll();

        new Thread() {
            public void run() {
                try {
                    Thread.sleep(1000);
                    allowTapeMotor = true;
                } catch (Exception e) {
                }
            }
        }.start();
    }

    public void hardReset() {
        memory.clearRAM();
        ddrMask = 0x00;
        romEnable = 0x37;
        lastMotorState = false;
        allowTapeMotor = false;
        baLineLow = false;
        baHoldoffCycles = 0;
        todCounter = 0;
        audioCount = 0;

        if (cartridge != null && cartridge.isLoaded()) {
            cartridge.reset();
            memory.attachCartridge(cartridge);
        }

        setROMEnable(romEnable);
        keyboard.reset();

        if (realDrive8 != null) {
            realDrive8.reset();
        }
        if (realDrive9 != null) {
            realDrive9.reset();
        }

        iecOutputReg = 0x3F;
        updateVICBank();

        cpu.reset();

        if (cartridge != null && cartridge.isLoaded()) {
            if (cartridge.needsCustomReset()) {
                cpu.setPC(cartridge.getCustomResetVector());
            } else if (cartridge.isUltimax() && cartridge.hasROMH()) {
                int lo = cartridge.readROMH(0xFFFC);
                int hi = cartridge.readROMH(0xFFFD);
                cpu.setPC(lo | (hi << 8));
            }
        }

        SoundPlayer soundPlayer = sid.getSoundPlayer();
        if (soundPlayer != null) {
            soundPlayer.resync();
        }

        new Thread() {
            public void run() {
                try {
                    Thread.sleep(1000);
                    allowTapeMotor = true;
                } catch (Exception e) {
                }
            }
        }.start();
    }

    @Override
    public void dispose() {
        SoundPlayer soundPlayer = sid.getSoundPlayer();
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
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    // ==================== Events ====================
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
                    display.setStretchToScale(false);
                    getBorderColor();
                    display.updateImage(!isWarp);
                }
                if (!isWarp) {
                    syncProcessor();
                }
                break;

            case BA_LOW_EVENT:
                if (!baLineLow) {
                    baLineLow = true;
                    // BA drives 6510 RDY immediately. The three-cycle lead
                    // time is for pending writes before VIC bus ownership;
                    // MC6502 already lets writes run while RDY is low.
                    baHoldoffCycles = 0;
                    cpu.setReady(false);
                }
                break;

            case BA_HIGH_EVENT:
                baLineLow = false;
                baHoldoffCycles = 0;
                cpu.setReady(true);
                break;

            case TAPE_EVENT:
                System.out.println("C64: Tape event received");
                break;
        }

        return 0;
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

    public C1541 getRealDrive8() {
        return realDrive8;
    }

    public C1541 getRealDrive9() {
        return realDrive9;
    }

    public Datasette getDatasette() {
        return datasette;
    }

    public Joystick getJoystick() {
        return joystick;
    }

    public T64File getT64File() {
        return t64File;
    }

    public CRTFile getCartridge() {
        return cartridge;
    }

    public SID getSID() {
        return sid;
    }

    public VICII getVIC() {
        return vic;
    }

    public MC6502 getCPU() {
        return cpu;
    }

    public CIA1 getCIA1() {
        return cia1;
    }

    public M6526 getCIA2() {
        return cia2;
    }

    // ==================== CIA2 Port A Raw Read ====================
    public int readCIA2PortA_Raw() {
        IOPort portA = cia2.getPort(M6526.PORT_A);
        return (portA.getOutput() & portA.getPortMode()) & 0xFF;
    }

    // ==================== Memory Access ====================
    @Override
    public int readByte(int address) {
        boardAccess(address, false);
        // Port $00/$01 Handling
        if (address <= 0x01) {
            if (address == 0) {
                return ddrMask ^ 0xff;
            } else {
                int ddr = ddrMask ^ 0xff;
                int value = (romEnable & ddr) | (ddrMask & 0x3f);
                if (datasette.getTapeSense() != 0) {
                    value |= 0x10;
                } else {
                    value &= ~0x10;
                }
                return value | 0xc0;
            }
        }

        if (ioEnable && address >= 0xD000 && address < 0xE000) {
            if (address < 0xD400) {
                return vic.readPort(address);
            } else if (address < 0xD800) {
                return sid.readPort(address & 0x1F);
            } else if (address < 0xDC00) {
                return vic.readByte(address & 0x3FF);
            } else if (address < 0xDD00) {
                return cia1.readPort(address);
            } else if (address < 0xDE00) {
                int reg = address & 0x0F;

                if (reg == 0x00) {
                    boolean busClkLow = false;
                    boolean busDataLow = false;

                    int cia2Out = getCIA2PortAOutputMask();

                    // C64 driving: bit SET = pulling low, but only output bits can drive the bus.
                    if ((cia2Out & 0x10) != 0) {
                        busClkLow = true;
                    }
                    if ((cia2Out & 0x20) != 0) {
                        busDataLow = true;
                    }

                    // Drive contributions
                    if (realDrive8 != null && realDrive8.isEnabled()) {
                        int driveLines = realDrive8.getIECLines();
                        if ((driveLines & 0x40) != 0) {
                            busClkLow = true;
                        }
                        if ((driveLines & 0x80) != 0) {
                            busDataLow = true;
                        }
                    }
                    if (realDrive9 != null && realDrive9.isEnabled()) {
                        int driveLines = realDrive9.getIECLines();
                        if ((driveLines & 0x40) != 0) {
                            busClkLow = true;
                        }
                        if ((driveLines & 0x80) != 0) {
                            busDataLow = true;
                        }
                    }

                    // Active-low input: 0 = line low, 1 = line high
                    int inputPins = 0;
                    if (!busClkLow) {
                        inputPins |= 0x40;
                    }
                    if (!busDataLow) {
                        inputPins |= 0x80;
                    }

                    return (getCIA2PortAReadBack() & 0x3F) | inputPins;
                }
                return cia2.readPort(address);
            } else if (address < 0xDF00) {
                if (cartridge != null && cartridge.isLoaded()) {
                    int val = cartridge.readIO1(address);
                    if (val >= 0) {
                        updateCartridgeMemoryMap();
                        return val;
                    }
                }
                return 0xFF;
            } else {
                if (cartridge != null && cartridge.isLoaded()) {
                    int val = cartridge.readIO2(address);
                    if (val >= 0) {
                        return val;
                    }
                }
                return 0xFF;
            }
        }

        return memory.readByte(address);
    }

    @Override
    public int writeByte(int address, int value) {
        boardAccess(address, true);
        if (address <= 0x01) {
            if (address == 0x00) {
                ddrMask = value ^ 0xff;
                setROMEnable(romEnable);
            } else {
                setROMEnable(value);
            }
            return value & 0xff;
        }

        if (ioEnable && address >= 0xd000 && address < 0xe000) {
            if (address < 0xD400) {
                vic.writePort(address, value);
            } else if (address < 0xD800) {
                sid.writePort(address & 0x1f, value);
            } else if (address < 0xDC00) {
                return vic.writeByte(address, value);
            } else if (address < 0xDD00) {
                cia1.writePort(address, value);
            } else if (address < 0xDE00) {
                int reg = address & 0x0f;

                if (reg == 0x00) {
                    iecOutputReg = value & 0xFF;
                }

                cia2.writePort(address, value);
                if (reg == 0x00 || reg == 0x02) {
                    updateVICBank();
                }
            } else if (address < 0xDF00) {
                if (cartridge != null && cartridge.isLoaded()) {
                    if (cartridge.writeIO1(address, value)) {
                        updateCartridgeMemoryMap();
                    }
                }
            } else {
                if (cartridge != null && cartridge.isLoaded()) {
                    if (cartridge.writeIO2(address, value)) {
                        updateCartridgeMemoryMap();
                    }
                }
            }
            return value & 0xff;
        }

        return memory.writeByte(address, value);
    }

    protected void updateCartridgeMemoryMap() {
        if (cartridge != null && cartridge.isLoaded()) {
            if (cartridge.isDisabled()) {
                memory.disableCartridgeBySoftware();
            } else {
                memory.enableCartridge();
            }
            if (pla != null) {
                pla.setCartridge(memory.isCartridgeAttached() ? cartridge : null);
            }
            memory.updateMemoryMap();
        }
    }

    protected void setROMEnable(int value) {
        romEnable = value;
        int enable = value | ddrMask;
        memory.setROMEnable(enable);

        if (pla != null) {
            pla.setCartridge(memory.isCartridgeAttached() ? memory.getCartridge() : null);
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

    protected void updateVICBank() {
        IOPort port = cia2.getPort(M6526.PORT_A);
        int ddr = port.getPortMode();
        int portA = ((port.getOutput() & ddr) | (~ddr & 0xff)) & 0x03;
        int bank = (~portA & 0x03) << 14;
        vic.setBank(bank);
    }

    protected int getCIA2PortAOutputMask() {
        IOPort portA = cia2.getPort(M6526.PORT_A);
        // CIA input pins are pulled high at the input of the IEC inverters.
        // Our IECHost contract uses SET bits for asserted (low) bus lines.
        // DDR input therefore asserts the corresponding bus line, which is
        // how loaders can transmit by changing DDRA with a zero PRA latch.
        return (portA.getOutput() | ~portA.getPortMode()) & 0xFF;
    }

    protected int getCIA2PortAReadBack() {
        IOPort portA = cia2.getPort(M6526.PORT_A);
        int ddr = portA.getPortMode();
        return ((portA.getOutput() & ddr) | (~ddr & 0xFF)) & 0xFF;
    }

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
        int cia2Out = getCIA2PortAOutputMask();
        if ((cia2Out & 0x10) != 0) {
            lines |= 0x40; // C64 pulling CLK low
        }
        if ((cia2Out & 0x20) != 0) {
            lines |= 0x80; // C64 pulling DATA low
        }
        return lines;
    }

    boolean altKey = false;
    private boolean snapshotKeyDown;
    private boolean snapshotDialogOpen;

    // ==================== Keyboard Input ====================
    @Override
    public void keyPressed(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.VK_F5 && (e.isControlDown() || snapshotKeyDown)) {
            e.consume();
            if (!snapshotKeyDown && !snapshotDialogOpen) {
                snapshotKeyDown = true;
                snapshotDialogOpen = true;
                try {
                    // Freeze/copy now, never after the modal file chooser.
                    byte[] snapshot = captureVSF();
                    chooseSnapshotFile(snapshot);
                } catch (Exception ex) {
                    javax.swing.JOptionPane.showMessageDialog(
                            display,
                            ex.getMessage(),
                            "VSF snapshot failed",
                            javax.swing.JOptionPane.ERROR_MESSAGE);
                } finally {
                    snapshotDialogOpen = false;
                    snapshotKeyDown = false;
                }
            }
            return;
        }
        if (altKey && e.getKeyCode() == KeyEvent.VK_W) {
            e.consume();
            altKey = false;
            this.toggleWarp();
            return;
        }

        if (altKey && e.getKeyCode() == KeyEvent.VK_E && cartridge != null) {
            altKey = false;
            detachCartridge();
            reset();
            display.showMessage(42, 10, "CARTRIDGE -  EJECTED");
            e.consume();
            return;
        }
        if (altKey && e.getKeyCode() == KeyEvent.VK_A && datasette.isLoaded()) {
            altKey = false;
            datasette.setTapeAudioEnabled(!datasette.isTapeAudioEnabled());
            display.showMessage(
                    42,
                    10,
                    "DATASETTE - TAPE " + (datasette.isTapeAudioEnabled() ? "AUDIO" : "MUTED"));
            e.consume();
            return;
        }
        if (altKey && e.getKeyCode() == KeyEvent.VK_A) {
            setAutoWarpEnabled(!autoWarpEnabled);
            e.consume();
            altKey = false;
            return;
        }
        if (altKey && e.getKeyCode() == KeyEvent.VK_P && datasette.isLoaded()) {
            altKey = false;
            if (datasette.isPlayPressed()) {
                datasette.stop();
                display.showMessage(42, 10, "DATASETTE - TAPE STOPPED");
            } else {
                datasette.play();
                display.showMessage(42, 10, "DATASETTE - TAPE PLAYING");
            }
            e.consume();
            return;
        }
        if (altKey && e.getKeyCode() == KeyEvent.VK_R && datasette.isLoaded()) {
            altKey = false;
            datasette.rewind();
            display.showMessage(42, 10, "DATASETTE - TAPE REWOUND");
            e.consume();
            return;
        }
        if (altKey && e.getKeyCode() == KeyEvent.VK_E && datasette.isLoaded()) {
            altKey = false;
            datasette.ejectTape();
            display.showMessage(42, 10, "DATASETTE - TAPE EJECTED");
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_CLEAR) {
            System.out.println("ALT pressed");
            altKey = true;
        }
        if (e.getKeyCode() == KeyEvent.VK_F11
                || e.getKeyCode() == KeyEvent.VK_F7
                || e.getKeyCode() == KeyEvent.VK_F8
                || e.getKeyCode() == KeyEvent.VK_F9
                || e.getKeyCode() == KeyEvent.VK_F10) {
            e.consume();
            return;
        }
        keyboard.keyPressed(e.getKeyCode(), e.getKeyLocation());
    }

    @Override
    public void keyReleased(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.VK_F5 && (snapshotKeyDown || e.isControlDown())) {
            snapshotKeyDown = false;
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_CLEAR) {
            System.out.println("ALT released");
            altKey = false;
        }
        if (e.getKeyCode() == KeyEvent.VK_F11) {
            vic.setNextPalette();
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_F8) {
            this.swapJoystickPorts();
            display.showMessage(10, 10, "JOYSTICK PORT SWAPPED ");
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_F7) {
            openD64Manager();
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_F9) {
            this.setJoystickEnabled(Joystick.PORT_1, !joystick.isEnabled(Joystick.PORT_1));
            display.showMessage(
                    10, 10, "JOY 1 " + (joystick.isEnabled(Joystick.PORT_1) ? "ON" : "OFF"));
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_F10) {
            this.setJoystickEnabled(Joystick.PORT_2, !joystick.isEnabled(Joystick.PORT_2));
            display.showMessage(
                    10, 10, "JOY 2 " + (joystick.isEnabled(Joystick.PORT_2) ? "ON" : "OFF"));
            e.consume();
            return;
        }

        keyboard.keyReleased(e.getKeyCode(), e.getKeyLocation());
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    // ==================== Joystick Control ====================
    public void swapJoystickPorts() {
        joystick.swapPorts();
    }

    public void setJoystickEnabled(int port, boolean enabled) {
        joystick.setEnabled(port, enabled);
    }

    // ==================== Datasette Control ====================
    public void loadTAP(String filename) throws Exception {
        datasette.loadTAP(filename);
    }

    public void loadTAP(InputStream in) throws Exception {
        datasette.loadTAP(in);
    }

    public void tapePlay() {
        datasette.play();
    }

    public void tapeStop() {
        datasette.stop();
    }

    public void tapeRewind() {
        datasette.rewind();
    }

    public void enableTapeDebug() {
        Datasette.setDebug(true);
        Datasette.setPulseDebug(true);
        Datasette.setDebugPulseLimit(50);
        M6526.setFlagDebug(true);
    }

    public void disableTapeDebug() {
        Datasette.setDebug(false);
        Datasette.setPulseDebug(false);
        M6526.setFlagDebug(false);
    }

    public void monitorTapeLoad() {
        int startAddr = memory.readByte(0xC1) | (memory.readByte(0xC2) << 8);
        int endAddr = memory.readByte(0xC3) | (memory.readByte(0xC4) << 8);
        int loadedEnd = memory.readByte(0xAE) | (memory.readByte(0xAF) << 8);
        int status = memory.readByte(0x90);

        System.out.println("Tape Load Monitor:");
        System.out.println("  Start: $" + String.format("%04X", startAddr));
        System.out.println("  End:   $" + String.format("%04X", endAddr));
        System.out.println("  Size:  " + (endAddr - startAddr) + " bytes");
        System.out.println("  Loaded end: $" + String.format("%04X", loadedEnd));
        System.out.println("  Status: $" + String.format("%02X", status));
    }

    public void debugTapeStatus() {
        System.out.println("\n=== TAPE DEBUG ===");
        System.out.println("Datasette:");
        System.out.println("  Loaded: " + datasette.isLoaded());
        System.out.println("  Playing: " + datasette.isPlaying());
        System.out.println("  Motor: " + datasette.isMotorOn());
        System.out.println("  Pulses: " + datasette.getPulseCount());
        System.out.println("  Position: " + datasette.getPosition() + "%");

        System.out.println("CIA1:");
        System.out.println("  ICR: $" + String.format("%02X", cia1.getICR()));
        System.out.println("  Mask: $" + String.format("%02X", cia1.getICRMask()));
        System.out.println("  FLAG: " + ((cia1.getICRMask() & M6526.INT_FLAG) != 0));
        System.out.println(
                "  TimerA: $"
                        + String.format("%04X", cia1.getTimerA())
                        + " ("
                        + cia1.getTimerAStateString()
                        + ")");
        System.out.println(
                "  TimerB: $"
                        + String.format("%04X", cia1.getTimerB())
                        + " ("
                        + cia1.getTimerBStateString()
                        + ")");

        System.out.println("CPU:");
        System.out.println("  PC: $" + String.format("%04X", cpu.getProgramCounter()));
        System.out.println("  I flag: " + ((cpu.getP() & 0x04) != 0 ? "SET" : "CLEAR"));
        System.out.println("==================\n");
    }

    // ==================== 1541 Drive Control ====================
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
            //            realDrive8.ejectDisk();
            realDrive8.insertDisk(disk);
            System.out.println("D64 loaded into 1541 drive 8: " + filename);
        }
        if (d64Gui != null) {
            d64Gui.disk = getCurrentDisk();
            d64Gui.refreshDirectory();
        }
        if (autorun) {
            Thread runme =
                    new Thread() {
                        public void run() {
                            try {
                                Thread.sleep(500);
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

    public void loadFromDisk(String filename) throws Exception {
        D64DiscImage disk = getCurrentDisk();
        if (disk == null || !disk.isLoaded()) {
            throw new Exception("No disk in drive 8");
        }

        D64DiscImage.DirEntry entry = disk.findFile(filename);
        if (entry == null) {
            throw new Exception("File not found: " + filename);
        }

        byte[] data = disk.readFile(entry);
        if (data == null || data.length < 2) {
            throw new Exception("Error reading file: " + filename);
        }

        int loadAddr = (data[0] & 0xff) | ((data[1] & 0xff) << 8);
        System.out.println(
                "Loading: "
                        + entry.filename
                        + " at $"
                        + String.format("%04X", loadAddr)
                        + " ("
                        + (data.length - 2)
                        + " bytes)");

        for (int i = 2; i < data.length; i++) {
            memory.writeByte(loadAddr + i - 2, data[i] & 0xff);
        }

        int endAddr = loadAddr + data.length - 2;
        if (loadAddr == 0x0801) {
            updateBASICPointers(endAddr);
        }
    }

    // ==================== Disk Write Operations ====================
    public void saveToDisk(String filename, int startAddr, int endAddr) throws Exception {
        D64DiscImage disk = getCurrentDisk();
        if (disk == null || !disk.isLoaded()) {
            throw new Exception("No disk in drive 8");
        }

        int dataLen = endAddr - startAddr + 2;
        byte[] data = new byte[dataLen];
        data[0] = (byte) (startAddr & 0xFF);
        data[1] = (byte) ((startAddr >> 8) & 0xFF);

        for (int i = startAddr; i < endAddr; i++) {
            data[i - startAddr + 2] = (byte) memory.readByte(i);
        }

        boolean success = disk.saveFile(filename, data, D64DiscImage.FILE_PRG);
        if (!success) {
            throw new Exception("Failed to save file to disk");
        }

        System.out.println("Saved " + filename + " (" + (endAddr - startAddr) + " bytes)");
    }

    public void saveBASICProgram(String filename) throws Exception {
        int startAddr = 0x0801;
        int endAddr = memory.readByte(0x2D) | (memory.readByte(0x2E) << 8);

        if (endAddr <= startAddr) {
            throw new Exception("No BASIC program in memory");
        }

        saveToDisk(filename, startAddr, endAddr);
    }

    public void formatDisk(String name) {
        formatDisk(name, "00");
    }

    public void formatDisk(String name, String id) {
        D64DiscImage disk = getCurrentDisk();
        if (disk != null) {
            disk.formatDisk(name, id);
        } else {
            D64DiscImage newDisk = new D64DiscImage();
            newDisk.formatDisk(name, id);
            if (realDrive8 != null) {
                realDrive8.insertDisk(newDisk);
            }
        }
    }

    public void saveDiskImage(String filename) throws Exception {
        D64DiscImage disk = getCurrentDisk();
        if (disk == null || !disk.isLoaded()) {
            throw new Exception("No disk in drive 8");
        }
        disk.save(filename);
    }

    public void deleteFromDisk(String filename) throws Exception {
        D64DiscImage disk = getCurrentDisk();
        if (disk == null || !disk.isLoaded()) {
            throw new Exception("No disk in drive 8");
        }
        if (!disk.deleteFile(filename)) {
            throw new Exception("Failed to delete: " + filename);
        }
    }

    public void renameOnDisk(String oldName, String newName) throws Exception {
        D64DiscImage disk = getCurrentDisk();
        if (disk == null || !disk.isLoaded()) {
            throw new Exception("No disk in drive 8");
        }
        if (!disk.renameFile(oldName, newName)) {
            throw new Exception("Failed to rename");
        }
    }

    // ==================== T64 File Support ====================
    public void loadT64(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            loadT64(in);
        } finally {
            in.close();
        }
    }

    public void loadT64(InputStream in) throws Exception {
        t64File.load(in);
        if (!t64File.isLoaded()) {
            throw new Exception("No valid entries in T64 file");
        }
        loadT64Entry(0);
    }

    public void loadT64Entry(int index) throws Exception {
        T64File.Entry entry = t64File.getEntry(index);
        if (entry == null || entry.entryType == 0) {
            entry = t64File.getFirstValidEntry();
        }

        if (entry == null) {
            throw new Exception("No valid entry found");
        }

        byte[] data = t64File.getEntryData(entry);
        if (data == null || data.length == 0) {
            throw new Exception("No data for entry: " + entry.filename);
        }

        int loadAddr = entry.startAddress;
        for (int i = 0; i < data.length; i++) {
            memory.writeByte(loadAddr + i, data[i] & 0xff);
        }

        int endAddr = loadAddr + data.length;
        if (loadAddr == 0x0801) {
            updateBASICPointers(endAddr);
        }
    }

    public void listT64Entries() {
        if (!t64File.isLoaded()) {
            System.out.println("No T64 file loaded");
            return;
        }
        for (int i = 0; i < t64File.getEntryCount(); i++) {
            T64File.Entry entry = t64File.getEntry(i);
            if (entry != null && entry.entryType != 0) {
                System.out.println("  " + i + ": " + entry);
            }
        }
    }

    // ==================== PRG File Support ====================
    public void loadPRG(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            loadPRG(in);
        } finally {
            in.close();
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

        if (data.length == 0) {
            throw new Exception("Invalid PRG file: no data");
        }

        for (int i = 0; i < data.length; i++) {
            memory.writeByte(loadAddr + i, data[i] & 0xff);
        }

        int endAddr = loadAddr + data.length;
        if (loadAddr == 0x0801) {
            updateBASICPointers(endAddr);
        }
        if (loadAddr == 0x0801) {
            typeString("RUN\n");
        }
    }

    protected void updateBASICPointers(int endAddr) {
        memory.writeByte(0x2d, endAddr & 0xff);
        memory.writeByte(0x2e, (endAddr >> 8) & 0xff);
        memory.writeByte(0x2f, endAddr & 0xff);
        memory.writeByte(0x30, (endAddr >> 8) & 0xff);
        memory.writeByte(0x31, endAddr & 0xff);
        memory.writeByte(0x32, (endAddr >> 8) & 0xff);
        memory.writeByte(0xae, endAddr & 0xff);
        memory.writeByte(0xaf, (endAddr >> 8) & 0xff);
    }

    // ==================== CRT Cartridge Support ====================
    public void loadCRT(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            loadCRT(in, filename);
        } finally {
            in.close();
        }
    }

    public void loadCRT(InputStream in, String filename) throws Exception {
        CRTFile crt = new CRTFile();
        crt.load(in, filename);

        if (cartridge != null) {
            detachCartridge();
        }

        cartridge = crt;
        memory.attachCartridge(crt);
        filename = new File(filename).getName();
        display.showMessage(20, 10, "Cartridge:" + filename + "\nALT+E - EJECT");
        reset();
    }

    public void detachCartridge() {
        if (cartridge != null) {
            memory.detachCartridge();
            cartridge = null;
            reset();
        }
    }

    public boolean hasCartridge() {
        return cartridge != null && cartridge.isLoaded();
    }

    public void printCartridgeInfo() {
        if (cartridge != null && cartridge.isLoaded()) {
            cartridge.printInfo();
        } else {
            System.out.println("No cartridge loaded");
        }
    }

    public void triggerCartridgeFreeze() {
        if (cartridge == null || !cartridge.isLoaded()) {
            return;
        }
        int type = cartridge.getHardwareType();
        switch (type) {
            case CRTFile.TYPE_ACTION_REPLAY:
            case CRTFile.TYPE_ACTION_REPLAY2:
            case CRTFile.TYPE_ACTION_REPLAY3:
            case CRTFile.TYPE_ACTION_REPLAY4:
            case CRTFile.TYPE_ATOMIC_POWER:
            case CRTFile.TYPE_RETRO_REPLAY:
            case CRTFile.TYPE_FINAL_I:
            case CRTFile.TYPE_FINAL_III:
            case CRTFile.TYPE_KCS_POWER:
            case CRTFile.TYPE_SUPER_SNAPSHOT:
            case CRTFile.TYPE_SUPER_SNAPSHOT_V5:
            case CRTFile.TYPE_FREEZE_FRAME:
            case CRTFile.TYPE_FREEZE_MACHINE:
            case CRTFile.TYPE_CAPTURE:
            case CRTFile.TYPE_GAME_KILLER:
            case CRTFile.TYPE_EXPERT:
                memory.enableCartridge();
                cartridge.setBank(0);
                break;
        }
    }

    // ==================== VSF Snapshot Support ====================
    public static final String VSF_HEADER = "VICE Snapshot File\032";
    public static final String MACHINE_C64 = "C64";
    public static final String MAINCPU = "MAINCPU";
    public static final String C64MEM = "C64MEM";
    public static final String CIA1 = "CIA1";
    public static final String CIA2 = "CIA2";
    public static final String SID_BLOCK = "SID";
    public static final String VIC_II = "VIC-II";
    // === In C64.java - Neue Felder ===

    protected C64SIDPlayer sidPlayer = null;

    // === SID-Methoden in C64 ===
    public void loadSID(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            SIDFile sid = new SIDFile();
            sid.load(in);
            if (!sid.isLoaded()) {
                throw new Exception("Invalid SID file: " + filename);
            }
            // Alten Player wiederverwenden oder neuen erstellen
            if (sidPlayer == null) {
                sidPlayer = new C64SIDPlayer(this);
            }
            sidPlayer.loadSID(sid);
            display.showMessage(20, 10, "SID: " + sid.getTitle());
        } finally {
            in.close();
        }
    }

    public void closeSIDPlayer() {
        if (sidPlayer != null) {
            sidPlayer.stop();
            // Player-Fenster ist bereits unsichtbar (von closeSIDPlayer im Player)
        }
    }

    public void mountFloppy(int slot, String path) throws Exception {
        if (slot < 0 || slot > 1) throw new java.io.IOException("Use device 8 or 9");
        if (getFloppyDrives() == null || slot >= getFloppyDrives().length)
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
        if (nameLower.endsWith(".sid")) {
            loadSID(name);
            return;
        }
        if (nameLower.endsWith(".tap")) {
            if (this.isSX64) {
                display.showMessage(14, 10, "THE SX-64'S KERNAL DOES NOT SUPPORT DATASETTE");
                return;
            }
            loadTAPFile(name);
            return;
        }
        if (nameLower.endsWith(".t64")) {
            loadT64(name);
            return;
        }
        if (nameLower.endsWith(".prg")) {
            loadPRG(name);
            return;
        }
        if (nameLower.endsWith(".d64")) {
            loadD64(name);
            return;
        }
        if (nameLower.endsWith(".crt")) {
            loadCRT(name);
            return;
        }

        InputStream in = openFile(name);
        try {
            loadVSF(in);
        } finally {
            in.close();
        }
    }

    protected void loadTAPFile(String name) throws Exception {
        InputStream in = openFile(name);
        try {
            String filename = new File(name).getName();
            datasette.loadTAP(in);
            display.showMessage(
                    20,
                    10,
                    "DATASETTE:" + filename + "\nALT+P - PLAY, ALT+R - REWIND, ALT+E - EJECT");
        } finally {
            in.close();
        }
    }

    /** Immutable snapshot captured at an instruction boundary, before any UI. */
    public byte[] captureVSF() throws Exception {
        boolean resume = isRunning();
        if (resume) stop();
        try {
            return C64Vsf.capture(this);
        } finally {
            if (resume) start();
        }
    }

    public void saveVSF(OutputStream out) throws Exception {
        out.write(captureVSF());
    }

    protected void chooseSnapshotFile(byte[] snapshot) throws Exception {
        javax.swing.JFileChooser chooser =
                new javax.swing.JFileChooser(new File("system/c64/file"));
        chooser.setDialogTitle("Save C64 snapshot (old VICE VSF)");
        chooser.setFileFilter(
                new javax.swing.filechooser.FileNameExtensionFilter(
                        "VICE snapshot (*.vsf)", "vsf"));
        chooser.setSelectedFile(new File("c64.vsf"));
        if (chooser.showSaveDialog(display) != javax.swing.JFileChooser.APPROVE_OPTION) return;
        File file = chooser.getSelectedFile();
        if (!file.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".vsf"))
            file = new File(file.getPath() + ".vsf");
        if (file.exists()
                && javax.swing.JOptionPane.showConfirmDialog(
                                display,
                                "Replace " + file.getName() + "?",
                                "Save snapshot",
                                javax.swing.JOptionPane.YES_NO_OPTION)
                        != javax.swing.JOptionPane.YES_OPTION) return;
        java.nio.file.Path target = file.toPath().toAbsolutePath();
        java.nio.file.Path temp =
                java.nio.file.Files.createTempFile(target.getParent(), ".jemu-vsf-", ".tmp");
        try {
            java.nio.file.Files.write(temp, snapshot);
            try {
                java.nio.file.Files.move(
                        temp,
                        target,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                java.nio.file.Files.move(
                        temp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            java.nio.file.Files.deleteIfExists(temp);
        }
    }

    void pendingSnapshotInputClear() {
        pendingTypeText = "";
        pendingTypeIndex = 0;
        pendingTypeDelay = 0;
    }

    protected void loadVSF(InputStream in) throws Exception {
        byte[] snapshot = C64Vsf.readAll(in);
        C64Vsf.parse(snapshot); // Reject malformed/new-format files before changing state.
        boolean resume = isRunning();
        if (resume) stop();
        try {
            C64Vsf.restore(this, snapshot);
        } finally {
            if (resume) start();
        }
    }

    void loadLegacyVSF(InputStream in) throws Exception {
        byte[] header = new byte[0x25];
        readStream(in, header, 0, 0x25, false);

        if (!VSF_HEADER.equals(new String(header, 0, VSF_HEADER.length()))) {
            throw new Exception("Not a valid VSF snapshot file");
        }

        int end = 0x25;
        while (end > 0x15 && header[end - 1] == 0) {
            end--;
        }
        String machine = new String(header, 0x15, end - 0x15);
        if (!MACHINE_C64.equals(machine)) {
            throw new Exception("Unknown Machine type: " + machine);
        }

        do {
            end = readStream(in, header, 0, 0x16, false);
            if (end == 0x16) {
                int size = getDWord(header, 0x12) - 0x16;
                String block = new String(header, 0, 0x10).trim();

                if (MAINCPU.equals(block)) {
                    readStream(in, header, 0, 0x1f);
                    cpu.setA(header[0x04]);
                    cpu.setX(header[0x05]);
                    cpu.setY(header[0x06]);
                    cpu.setS(header[0x07]);
                    cpu.setPC(getWord(header, 0x08));
                    cpu.setStatus(header[0x0a]);
                    skipStream(in, size - 0x1f);
                } else if (C64MEM.equals(block)) {
                    readStream(in, header, 0, 4);
                    byte[] mem = new byte[0x10000];
                    readStream(in, mem, 0, 0x10000);
                    for (int addr = 0; addr < 0x10000; addr++) {
                        memory.writeByte(addr, mem[addr]);
                    }
                    writeByte(0, header[1]);
                    writeByte(1, header[0]);
                    skipStream(in, size - 0x10004);
                } else if (CIA1.equals(block)) {
                    loadCIAState(in, cia1, size);
                } else if (CIA2.equals(block)) {
                    loadCIAState(in, cia2, size);
                } else if (SID_BLOCK.equals(block)) {
                    int prefix = (header[17] & 255) >= 2 ? 3 : 2;
                    byte[] sidData = new byte[prefix + 32];
                    readStream(in, sidData, 0, sidData.length);
                    for (int i = 0; i < 0x19; i++) {
                        sid.writePort(i, sidData[prefix + i] & 0xff);
                    }
                    skipStream(in, size - sidData.length);
                } else if (VIC_II.equals(block)) {
                    byte[] regs = new byte[0x4c7];
                    readStream(in, regs, 0, 0x4c7);
                    vic.setBadLine(regs[0x01] != 0);
                    vic.setBorder(regs[0x02] != 0);
                    vic.setPaletteData(regs, 0x03);
                    vic.setPaletteRAM(regs, 0x2b);
                    vic.setCharacterData(regs, 0x42f);
                    vic.setCycle(regs[0x45c]);
                    vic.setRaster(getWord(regs, 0x45d));
                    for (int i = 0; i < 0x40; i++) {
                        if (i != 0x19) {
                            vic.writePort(i, regs[0x45f + i] & 0xff);
                        }
                    }
                    vic.setInterruptRegister(regs[0x45f + 0x019]);
                    vic.setBank(getWord(regs, 0x4a2));
                    skipStream(in, size - 0x4c7);
                } else {
                    skipStream(in, size);
                }
            }
        } while (end == 0x16);

        SoundPlayer soundPlayer = sid.getSoundPlayer();
        if (soundPlayer != null) {
            soundPlayer.resync();
        }
    }

    protected void loadCIAState(InputStream in, M6526 cia, int size) throws Exception {
        byte[] data = new byte[0x2b];
        readStream(in, data, 0, 0x2b);

        IOPort porta = cia.getPort(M6526.PORT_A);
        IOPort portb = cia.getPort(M6526.PORT_B);

        porta.setOutput(data[0x00] & 0xff);
        portb.setOutput(data[0x01] & 0xff);
        porta.setPortMode(data[0x02] & 0xff);
        portb.setPortMode(data[0x03] & 0xff);

        cia.setTimerA(getWord(data, 0x04));
        cia.setTimerB(getWord(data, 0x06));

        cia.setTimeOfDay(data[0x0b], data[0x0a], data[0x09], data[0x08]);
        cia.writePort(0x0c, data[0x0c] & 0xff);
        cia.setICRMask(data[0x0d] & 0x1F);
        cia.setCRA(data[0x0e] & 0xff);
        cia.setCRB(data[0x0f] & 0xff);
        cia.setLatchA(getWord(data, 0x10));
        cia.setLatchB(getWord(data, 0x12));
        cia.setICR(data[0x14] & 0xff);
        cia.setAlarm(data[0x1a], data[0x19], data[0x18], data[0x17]);
        cia.setTODStopped((data[0x1c] & 0x02) != 0);
        if ((data[0x1c] & 0x01) == 0) {
            cia.clearTimeLatch();
        }

        skipStream(in, size - 0x2b);
    }

    // ==================== Utility Methods ====================
    public void typeString(String text) {
        if (text == null || text.length() == 0) {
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
        if ((memory.readByte(0xc6) & 0xff) != 0) {
            return;
        }

        int bufferAddr = 0x0277;
        int maxLen = Math.min(pendingTypeText.length() - pendingTypeIndex, 10);
        for (int i = 0; i < maxLen; i++) {
            char c = pendingTypeText.charAt(pendingTypeIndex + i);
            int petscii = asciiToPetscii(c);
            memory.writeByte(bufferAddr + i, petscii);
        }
        memory.writeByte(0xc6, maxLen);
        pendingTypeIndex += maxLen;
        pendingTypeDelay = 2000;
    }

    protected int asciiToPetscii(char c) {
        if (c >= 'A' && c <= 'Z') {
            return c;
        } else if (c >= 'a' && c <= 'z') {
            return c - 32;
        } else if (c == '\n') {
            return 13;
        }
        return c;
    }

    public void loadAndRun(String filename) throws Exception {
        String nameLower = filename.toLowerCase();
        if (nameLower.endsWith(".prg") || nameLower.endsWith(".t64")) {
            loadFile(0, filename);
            typeString("RUN\n");
        } else if (nameLower.endsWith(".tap")) {
            loadFile(0, filename);
            typeString("LOAD\n");
        } else if (nameLower.endsWith(".d64")) {
            loadFile(0, filename);
            typeString("LOAD\"*\",8,1\n");
        } else if (nameLower.endsWith(".crt")) {
            loadFile(0, filename);
        } else {
            loadFile(0, filename);
        }
    }

    public void quickLoadFromDisk() throws Exception {
        D64DiscImage disk = getCurrentDisk();
        if (disk == null || !disk.isLoaded()) {
            return;
        }
        D64DiscImage.DirEntry[] dir = disk.getDirectory();
        for (D64DiscImage.DirEntry entry : dir) {
            if (entry.fileType == D64DiscImage.FILE_PRG && entry.closed) {
                loadFromDisk(entry.filename);
                typeString("RUN\n");
                return;
            }
        }
    }

    // ==================== Debug Methods ====================
    public void setDebug(boolean enabled) {
        M6526.setDebugEnabled(enabled);
        Datasette.setDebug(enabled);
        if (realDrive8 != null) {
            realDrive8.setDebug(enabled);
        }
    }

    public void dumpMemory(int start, int length) {
        for (int i = 0; i < length; i += 16) {
            StringBuilder sb = new StringBuilder();
            sb.append(String.format("%04X: ", start + i));
            for (int j = 0; j < 16 && i + j < length; j++) {
                sb.append(String.format("%02X ", memory.readByte(start + i + j)));
            }
            for (int j = Math.min(16, length - i); j < 16; j++) {
                sb.append("   ");
            }
            sb.append(" ");
            for (int j = 0; j < 16 && i + j < length; j++) {
                int b = memory.readByte(start + i + j);
                sb.append((b >= 32 && b < 127) ? (char) b : '.');
            }
            System.out.println(sb.toString());
        }
    }

    public int getDriveCount() {
        return realDrive8 != null && realDrive8.isEnabled()
                ? (realDrive9 != null && realDrive9.isEnabled() ? 2 : 1)
                : 0;
    }

    public void setDriveCount(int n) {
        if (n < 0 || n > 2) throw new IllegalArgumentException("Drive count");
        if (realDrive8 == null || realDrive9 == null)
            throw new IllegalStateException("Initialize first");
        realDrive8.setEnabled(n > 0);
        realDrive9.setEnabled(n > 1);
    }

    @Override
    public jemu.core.device.storage.floppy.Drive[] getFloppyDrives() {
        int n = getDriveCount();
        return n == 2
                ? new jemu.core.device.storage.floppy.Drive[] {realDrive8, realDrive9}
                : n == 1
                        ? new jemu.core.device.storage.floppy.Drive[] {realDrive8}
                        : new jemu.core.device.storage.floppy.Drive[0];
    }

    public String getStateInfo() {
        StringBuilder sb = new StringBuilder();

        sb.append("CPU: PC=$").append(String.format("%04X", cpu.getProgramCounter()));
        sb.append(" A=$").append(String.format("%02X", cpu.getA()));
        sb.append(" X=$").append(String.format("%02X", cpu.getX()));
        sb.append(" Y=$").append(String.format("%02X", cpu.getY()));
        sb.append(" SP=$").append(String.format("%02X", cpu.getSP()));
        sb.append("\n");

        sb.append("Drive mode: Real 1541\n");

        sb.append("CIA1: TimerA=$").append(String.format("%04X", cia1.getTimerA()));
        sb.append(" (").append(cia1.getTimerAStateString()).append(")");
        sb.append(" TimerB=$").append(String.format("%04X", cia1.getTimerB()));
        sb.append(" (").append(cia1.getTimerBStateString()).append(")");
        sb.append("\n");

        sb.append("Datasette: ");
        if (datasette.isLoaded()) {
            sb.append("Loaded, ");
            sb.append(datasette.isPlaying() ? "Playing" : "Stopped");
            sb.append(", Motor: ").append(datasette.isMotorOn() ? "ON" : "OFF");
            sb.append(", Pos: ").append(datasette.getPosition()).append("%");
        } else {
            sb.append("No tape");
        }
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

        if (realDrive9 != null) {
            sb.append("Drive 9: ");
            sb.append(realDrive9.isEnabled() ? "ENABLED" : "disabled");
            if (realDrive9.hasDisk()) {
                sb.append(", Track: ").append(realDrive9.getCurrentTrack());
                sb.append(", Motor: ").append(realDrive9.isMotorOn() ? "ON" : "OFF");
            } else {
                sb.append(", No disk");
            }
            sb.append("\n");
        }

        if (cartridge != null && cartridge.isLoaded()) {
            sb.append("Cartridge: ").append(cartridge.getSummary());
            sb.append(", Bank: ").append(cartridge.getBank());
            sb.append("\n");
        }

        sb.append("SID Digi: ").append(sid.isDigiDetected() ? "ACTIVE" : "inactive");
        sb.append("\n");

        return sb.toString();
    }

    public void printState() {
        System.out.println(getStateInfo());
    }

    public void printMemoryConfig() {
        System.out.println(memory.getMemoryConfigInfo());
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
