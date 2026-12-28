/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Nintendo Entertainment System hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

/**
 * NES / Famicom emulator system implementation.
 *
 * <p>Handles CPU, PPU, APU, cartridge loading, mapper setup, Famicom Disk System support, audio
 * output, display updates, and controller input processing.
 *
 * @author Devil-System
 */
package jemu.system.nes;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import jemu.core.*;
import jemu.core.cpu.Processor;
import jemu.core.device.*;
import jemu.core.device.memory.*;
import jemu.core.device.sound.*;
import jemu.core.device.storage.floppy.Drive;
import jemu.ui.*;
import jemu.util.diss.*;

public class NES extends Computer {

    protected static final int CPU_CYCLES_PER_SECOND_NTSC = 1789773;
    protected static final int CPU_CYCLES_PER_SECOND_PAL = 1662607;
    protected static final int AUDIO_TEST = 0x40000000;
    protected static final int FRAME_EVENT = 0;
    protected static final int NMI_EVENT = 1;

    protected static final int PPU_CYCLES_PER_CPU_NTSC = 3;
    protected static final int PPU_CYCLES_PER_CPU_PAL_NUM = 16;
    protected static final int PPU_CYCLES_PER_CPU_PAL_DEN = 5;

    protected final boolean isPAL;
    protected final int cpuCyclesPerSecond;

    // ---- Devices ----
    protected Ricoh2A03 cpu;
    protected NESMemory memory = new NESMemory();
    protected NESPPU ppu;
    protected NESAPU apu;
    protected NESController controller = new NESController();

    // ---- Cartridge / Mapper (NES) ----
    protected NESCartridge cartridge = null;
    protected NESMapper mapper = null;

    // ---- FDS-specific ----
    protected FDSCartridge fdsCartridge = null;
    protected FDSMapper fdsMapper = null;
    protected boolean isFamicom = false;

    protected Disassembler disassembler = new Diss6502();

    protected int audioAdd = 0;
    protected int audioCount = 0;
    protected long cpuCycles = 0;
    protected long ppuCycles = 0;
    protected int ppuCycleAccumulator = 0;

    protected boolean debug = false;
    protected Drive[] floppyDrives;

    protected boolean isSharp = false;

    // ==================== Constructor ====================
    public NES(String name, boolean pal) {
        super(name);

        // ---- Detect Famicom mode ----
        isFamicom = name.toLowerCase().contains("famicom");
        isSharp = name.toLowerCase().contains("sharp");
        setBasePath(isFamicom ? "famicom" : "nes");

        if (isFamicom) {
            floppyDrives = new Drive[1];
            pal = false;
            this.isPAL = false;
            byte[] biosData = getRom(romPath + (isSharp ? "sharp.rom" : "disksys.rom"));
            fdsCartridge = new FDSCartridge();
            fdsMapper = new FDSMapper(this, biosData);
            fdsMapper.setFDSCartridge(fdsCartridge);
            mapper = fdsMapper;
            memory.setMapper(fdsMapper);
        } else {
            floppyDrives = new Drive[0];
            this.isPAL = pal;
        }

        this.cpuCyclesPerSecond = pal ? CPU_CYCLES_PER_SECOND_PAL : CPU_CYCLES_PER_SECOND_NTSC;

        // ---- CPU ----
        cpu = new Ricoh2A03(cpuCyclesPerSecond);
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        cpu.setNES(this);

        // ---- PPU ----
        ppu = new NESPPU(this, FRAME_EVENT, NMI_EVENT, pal);
        if (isFamicom) {
            ppu.setMapper(fdsMapper);
        }
        addDevice(ppu, "PPU");

        // ---- APU ----
        apu = new NESAPU(cpuCyclesPerSecond);
        addDevice(apu, "APU");
        // ---- Memory connections ----
        memory.setPPU(ppu);
        memory.setAPU(apu);
        memory.setController(controller);
        memory.setCPU(cpu);
        apu.setMemory(memory);

        // ---- Audio ----
        SoundPlayer soundPlayer = apu.getSoundPlayer();
        if (soundPlayer != null) {
            audioAdd = soundPlayer.getClockAdder(AUDIO_TEST, cpuCyclesPerSecond);
            setTimer(soundPlayer);
        }
    }

    public NES(String name) {
        this(name, !name.toLowerCase().contains("ntsc"));
    }

    // ==================== Main cycle ====================
    @Override
    public void cycle() {
        int ppuCyclesToRun;

        if (isPAL) {
            ppuCycleAccumulator += PPU_CYCLES_PER_CPU_PAL_NUM;
            ppuCyclesToRun = ppuCycleAccumulator / PPU_CYCLES_PER_CPU_PAL_DEN;
            ppuCycleAccumulator %= PPU_CYCLES_PER_CPU_PAL_DEN;
        } else {
            ppuCyclesToRun = PPU_CYCLES_PER_CPU_NTSC;
        }

        for (int i = 0; i < ppuCyclesToRun; i++) {
            ppu.cycle();
            ppuCycles++;
            if (mapper != null) {
                mapper.ppuCycle();
            }
        }

        if (mapper != null) {
            mapper.cycle();
        }

        apu.cycle();

        if ((audioCount += audioAdd) >= AUDIO_TEST) {
            audioCount -= AUDIO_TEST;

            // Mix FDS audio output into the APU
            if (isFamicom && fdsMapper != null) {
                apu.setExternalAudio(fdsMapper.getAudioOutput());
            } else {
                apu.setExternalAudio(0);
            }

            apu.writeAudio();
        }

        cpuCycles++;
    }

    // ==================== Events ====================
    @Override
    public int event(int id) {
        switch (id) {
            case FRAME_EVENT:
                if (frameSkip == 0) {
                    getBorderColor();
                    display.updateImage(true);
                }
                syncProcessor();
                break;

            case NMI_EVENT:
                cpu.nmi();
                break;
        }
        return 0;
    }

    @Override
    public void initialise() {
        System.out.println("=== NES" + (isFamicom ? "/Famicom" : "") + " Emulator ===");
        System.out.println("TV System:  " + getTVSystemName());
        System.out.println(
                "CPU:        Ricoh 2A03 @ "
                        + String.format("%.6f", cpuCyclesPerSecond / 1_000_000.0)
                        + " MHz");
        System.out.println("PPU:        " + (isPAL ? "2C07" : "2C02") + " (256x240)");
        System.out.println("PPU/CPU:    " + (isPAL ? "3.2:1 (16/5)" : "3:1"));
        if (isFamicom) {
            System.out.println("Famicom:    FDS support enabled");
        }
        System.out.println("========================");

        super.initialise();

        SoundPlayer soundPlayer = apu.getSoundPlayer();
        if (soundPlayer != null) {
            soundPlayer.play();
        }

        ppu.setDebug(debug);
    }

    @Override
    public void reset() {
        cpuCycles = 0;
        ppuCycles = 0;
        ppuCycleAccumulator = 0;
        audioCount = 0;

        memory.reset();
        ppu.reset();
        apu.reset();
        controller.reset();

        if (mapper != null) {
            mapper.reset();
        }

        super.reset();

        SoundPlayer soundPlayer = apu.getSoundPlayer();
        if (soundPlayer != null) {
            soundPlayer.resync();
        }

        if (debug) {
            System.out.println("NES reset - PC=$" + Integer.toHexString(cpu.getProgramCounter()));
        }
    }

    @Override
    public void dispose() {
        if (apu != null) {
            SoundPlayer sp = apu.getSoundPlayer();
            if (sp != null) {
                sp.stop();
                sp.dispose();
            }
        }
        super.dispose();
    }

    // ==================== File loading ====================
    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String nameLower = name.toLowerCase();
        if (nameLower.endsWith(".nes") && (!isFamicom || isSharp)) {
            loadNES(name);
        } else if (nameLower.endsWith(".fds") && isFamicom) {
            loadFDS(name);
        } else {
            System.err.println("Unsupported file format: " + name);
        }
    }

    // ---- Load NES ROM ----
    public void loadNES(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            loadNES(in);
            System.out.println("NES ROM loaded: " + filename);
        } finally {
            in.close();
        }
    }

    public void loadNES(InputStream in) throws Exception {
        cartridge = new NESCartridge();
        cartridge.load(in);

        String info =
                "=== NES ROM Info ===\n"
                        + "PRG-ROM: "
                        + cartridge.getPRGROMSize()
                        + " KB\n"
                        + "CHR-ROM: "
                        + cartridge.getCHRROMSize()
                        + " KB"
                        + (cartridge.hasCHRRAM() ? " (RAM)" : "")
                        + "\n"
                        + "Mapper:  "
                        + cartridge.getMapperNumber()
                        + " ("
                        + cartridge.getMapperName()
                        + ")\n"
                        + "Mirror:  "
                        + cartridge.getMirroringName()
                        + "\n"
                        + "Battery: "
                        + (cartridge.hasBattery() ? "Yes" : "No")
                        + "\n"
                        + "====================\n";
        display.showMessage(10, 10, info, 128, 120);

        mapper = NESMapperFactory.createMapper(cartridge.getMapperNumber(), this);
        if (mapper == null) {
            throw new Exception(
                    "Unsupported mapper: "
                            + cartridge.getMapperNumber()
                            + " ("
                            + cartridge.getMapperName()
                            + ")");
        }

        mapper.setCartridge(cartridge);
        memory.setMapper(mapper);
        ppu.setMapper(mapper);
        ppu.setMirroring(cartridge.getMirroring());

        // Reset FDS state
        fdsCartridge = null;
        fdsMapper = null;

        reset();

        if (debug) {
            byte[] prg = cartridge.getPRGROM();
            System.out.println("First 16 bytes of PRG-ROM:");
            for (int i = 0; i < 16 && i < prg.length; i++) {
                System.out.print(String.format("%02X ", prg[i] & 0xFF));
            }
            System.out.println();

            int resetVec = (prg[prg.length - 4] & 0xFF) | ((prg[prg.length - 3] & 0xFF) << 8);
            System.out.println("Reset vector: $" + Integer.toHexString(resetVec));
        }
    }

    // ---- Load FDS ROM ----
    public void loadFDS(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            loadFDS(in, filename);
        } finally {
            in.close();
        }
    }

    String lastname = "";

    public void loadFDS(InputStream diskIn, String filename) throws Exception {
        // 1. Load BIOS (from famicom/disksys.rom)
        fdsCartridge.load(diskIn);

        // 3. Print information
        int sides = fdsCartridge.getSideCount();
        display.setErrorColor(0x806000, 0xffffff, 0xff9000);
        if (sides > 1) {
            display.showError(
                    8,
                    display.getImageHeight() - 30,
                    "FDS: Press F5 to swap sides.\n     F6 to eject / insert disk",
                    200);
        } else {
            display.showError(
                    8,
                    display.getImageHeight() - 30,
                    "FDS: Single-sided disk.\n     F6 to eject / insert disk",
                    200);
        }
        String info =
                "=== FDS Disk Info ===\n"
                        + "Game:         "
                        + (fdsCartridge.getGameName().isEmpty()
                                ? "(unknown)"
                                : fdsCartridge.getGameName())
                        + "\n"
                        + "Manufacturer: "
                        + fdsCartridge.getManufacturerName()
                        + "\n"
                        + "Sides:        "
                        + fdsCartridge.getSideCount()
                        + "\n"
                        + "TV System:    "
                        + getTVSystemName()
                        + "\n"
                        + "=====================\n";

        display.showMessage(10, 10, info, 128, 120);
        // 4. Create and wire the FDS mapper
        floppyDrives = new Drive[] {fdsMapper.getDiskDrive()};

        // FDS starts with vertical mirroring (the BIOS may change it later)
        ppu.setMirroring(NESCartridge.MIRROR_VERTICAL);

        fdsMapper.setFDSCartridge(fdsCartridge);
        // Reset NES cartridge state
        cartridge = null;
        if ((lastname.length() > 1) && !lastname.equals(filename)) {
            this.reset();
        }
        lastname = filename;

        //        reset();
        System.out.println("FDS ready - BIOS starts at $E000");
    }

    // ==================== Getters / Setters ====================
    public boolean isPAL() {
        return isPAL;
    }

    public boolean isFamicom() {
        return isFamicom;
    }

    public int getCPUCyclesPerSecond() {
        return cpuCyclesPerSecond;
    }

    public String getTVSystemName() {
        return isPAL ? "PAL" : "NTSC";
    }

    public int getBorderColor() {
        int bgColor = ppu.getBackgroundColor();
        display.setBorderColor(bgColor);
        return bgColor;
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
        return ppu.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_4X3 : Display.SCALE_1;
    }

    @Override
    public void setPalette(int index) {
        if (ppu != null) {
            ppu.setPalette(index);
        }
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
    public Drive[] getFloppyDrives() {
        if (!isFamicom) {
            return null;
        }
        try {
            return new Drive[] {fdsMapper.getDiskDrive()};
        } catch (Exception ex) {
        }
        return null;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    public NESPPU getPPU() {
        return ppu;
    }

    public NESAPU getAPU() {
        return apu;
    }

    public NESController getController() {
        return controller;
    }

    public NESCartridge getCartridge() {
        return cartridge;
    }

    public NESMapper getMapper() {
        return mapper;
    }

    public FDSCartridge getFDSCartridge() {
        return fdsCartridge;
    }

    public FDSMapper getFDSMapper() {
        return fdsMapper;
    }

    @Override
    public void keyPressed(KeyEvent e) {
        controller.keyPressed(e.getKeyCode());

        // Disk side switching: F5/F6
        switch (e.getKeyCode()) {
            case KeyEvent.VK_F5:
                changeDiskSide();
                break;

            case KeyEvent.VK_F6:
                ejectInsertDisk();
                break;
        }
    }

    public void changeDiskSide() {
        if (fdsMapper == null || fdsCartridge == null) {
            return;
        }

        FDSDiskDrive drive = fdsMapper.getDiskDrive();
        int current = drive.getCurrentSide();
        int total = fdsCartridge.getSideCount();
        int next = (current + 1) % total;

        System.out.println(
                "FDS: Switching side " + (char) ('A' + current) + " -> " + (char) ('A' + next));

        display.showMessage(20, 10, "FDS: Disk side is " + (next == 0 ? "A" : "B") + ".");
        drive.setCurrentSide(next);
    }

    public void ejectInsertDisk() {
        if (fdsMapper == null) {
            return;
        }

        FDSDiskDrive drive = fdsMapper.getDiskDrive();
        if (drive.isDiskInserted()) {
            drive.ejectDisk();
            System.out.println("FDS: Disk ejected");
            display.showMessage(20, 10, "FDS: Disk ejected.");
        } else {
            drive.insertDisk(drive.getCurrentSide());
            display.showMessage(20, 10, "FDS: Disk inserted.");
            System.out.println("FDS: Disk inserted");
        }
    }

    @Override
    public void keyReleased(KeyEvent e) {
        controller.keyReleased(e.getKeyCode());
    }

    @Override
    public void displayLostFocus() {
        controller.reset();
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
        if (ppu != null) {
            ppu.setDebug(debug);
        }
        if (apu != null) {
            apu.setDebug(debug);
        }
    }

    public Ricoh2A03 getCPU() {
        return cpu;
    }

    public boolean isDebug() {
        return debug;
    }
}
