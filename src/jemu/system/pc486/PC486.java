/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates PC 386/486 hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.event.KeyEvent;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.RandomAccessFile;
import jemu.core.cpu.I486;
import jemu.core.cpu.Processor;
import jemu.core.device.Computer;
import jemu.core.device.DeviceMapping;
import jemu.core.device.memory.Memory;
import jemu.core.device.storage.floppy.Drive;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.DissI486;
import javax.swing.JOptionPane;
import jemu.core.Util;

public class PC486 extends Computer implements PC486CPU.DeviceTicker {

    public static final int INDEX_20MHZ = 0;
    public static final int INDEX_25MHZ = 1;
    public static final int INDEX_33MHZ = 2;
    public static final int INDEX_40MHZ = 3;
    public static final int INDEX_50MHZ = 4;
    public static final int INDEX_66MHZ = 5;

    // Das Array mit den Taktgeschwindigkeiten in Hz
    public static final int[] CPU_SPEEDS = {
        20_000_000, // [0] 20 MHz
        25_000_000, // [1] 25 MHz
        33_333_333, // [2] 33 MHz
        40_000_000, // [3] 40 MHz
        50_000_000, // [4] 50 MHz
        66_666_666 // [5] 66 MHz
    };

    private static final int FRAME_RATE = 60;

    // Phoenix S3 Trio64 1.5-07: verified with DOS VGA modes, native 800x600
    // and Windows 3.1 enhanced mode. A property permits comparison/rollback.
    private static final String DEFAULT_VGA_BIOS = "86c764x1.bin";
    private static final String BIOS_NAME = "sis496-1.awa";
    private final String videoBiosName;
    private static final String STATE_EXTENSION = ".p4s";
    private static final String LOCAL_STATE_DIR = "system/pc486/state/";
    private static final String RESOURCE_STATE_DIR = "system/pc486/state/";

    protected static final boolean DEBUG = false;
    protected volatile boolean Profiling;

    /**
     * Wenn true, erscheint beim Emulatorstart ein Hardware-Options-Fenster. Per JVM-Property kann
     * es deaktiviert werden: -Djemu.pc486.configureHardware=false
     */
    private static final boolean configureHardware =
            Boolean.parseBoolean(System.getProperty("jemu.pc486.configureHardware", "false"));

    private final PC486HardwareOptions.Options hardwareOptions;
    private int cpuClock;
    private transient long cyclesPerVideoFrame;
    private int driveCount = 1;
    private final PC486CPU cpu;
    private final PC486VGA vga;
    private final PC486PIC pic;
    private final PC486PIT pit;
    private final PC486CMOS cmos;
    private final PC486Keyboard keyboard;
    private final PC486Mouse mouse;
    private final PC486PCI pci;
    private final PC486DMA dma;
    private final PC486Floppy floppy;
    private final PC486IDEChannel primaryIde;
    private final PC486IDEChannel secondaryIde;
    private final PC486SoundBlaster soundBlaster;
    private final PC486Memory memory;
    private final PC486FloppyDrive floppyDriveA;
    private final PC486FloppyDrive floppyDriveB;
    private final PC486MediaDrive primaryIdeMasterDrive;
    private final PC486MediaDrive primaryIdeSlaveDrive;
    private final PC486MediaDrive secondaryIdeMasterDrive;
    private final PC486MediaDrive secondaryIdeSlaveDrive;
    /** CD-ROM Media Drive (Secondary Slave by default) */
    private final PC486MediaDrive cdromDrive;

    private final Drive[] storageDrives;
    private static final boolean HOST_HDD_BIOS =
            Boolean.parseBoolean(System.getProperty("jemu.pc486.int13.interceptHardDisk", "true"));
    private final byte[] initialNvram;
    private long frameCycleAccumulator;
    private long frameCounter;
    private long totalCycles;
    private static final int DEVICE_BATCH_CYCLES =
            Math.max(1, Integer.getInteger("jemu.pc486.deviceBatchCycles", 16));
    private int pendingDeviceCycles;

    // Lightweight runtime profiler.  Aktiv wenn Profiling == true.
    private long profilingNextCheckCycle;
    private long profilingLastNanos;
    private long profilingLastCycles;
    private long profilingLastFrames;
    private long profilingRenderNanos;
    private long profilingDisplayNanos;
    private long profilingRenderCalls;
    private int consecutiveAutoSkippedFrames;

    protected final byte[] nvram = {
        (byte) 0x02, (byte) 0xFF, (byte) 0x47, (byte) 0xFF, (byte) 0x08, (byte) 0xFF, (byte) 0x07,
                (byte) 0x25,
        (byte) 0x06, (byte) 0x26, (byte) 0x26, (byte) 0x02, (byte) 0x00, (byte) 0x80, (byte) 0x00,
                (byte) 0x00,
        (byte) 0x50, (byte) 0xB4, (byte) 0xF0, (byte) 0x03, (byte) 0x0F, (byte) 0x80, (byte) 0x02,
                (byte) 0x00,
        (byte) 0x7C, (byte) 0x2F, (byte) 0x00, (byte) 0xFA, (byte) 0xFF, (byte) 0xFF, (byte) 0x00,
                (byte) 0x00,
        (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00,
                (byte) 0x00,
        (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x04, (byte) 0x00, (byte) 0x06,
                (byte) 0x2F,
        (byte) 0x00, (byte) 0x7C, (byte) 0x20, (byte) 0x00, (byte) 0x00, (byte) 0x01, (byte) 0xFF,
                (byte) 0xFF,
        (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0x0F, (byte) 0xFE, (byte) 0x8B, (byte) 0xC8,
                (byte) 0x41,
        (byte) 0xFF, (byte) 0x5D, (byte) 0xA4, (byte) 0xFE, (byte) 0x8F, (byte) 0x80, (byte) 0x20,
                (byte) 0xFF,
        (byte) 0xED, (byte) 0xEA, (byte) 0x87, (byte) 0xF8, (byte) 0xFF, (byte) 0xFF, (byte) 0xFE,
                (byte) 0xFD,
        (byte) 0x18, (byte) 0x1F, (byte) 0x9A, (byte) 0xBC, (byte) 0xF2, (byte) 0xBC, (byte) 0xFF,
                (byte) 0xFF,
        (byte) 0xF5, (byte) 0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,
                (byte) 0xFE,
        (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,
                (byte) 0x00,
        (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x04,
                (byte) 0x00,
        (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00,
                (byte) 0x00,
        (byte) 0x00, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0x22, (byte) 0x1C, (byte) 0xFF,
                (byte) 0xFF,
    };

    boolean checkRom = false;

    protected void checkROM() {
        if (!checkRom) return;
        byte[] bram = getRom(romPath + "BIOS.MEM");
        int k = 0;
        String result = "    protected final byte[] nvram = {\n";
        for (int i = 0; i < bram.length >> 1; i++) {
            if (k == 0) {
                result += "        ";
            }
            result += "(byte)0x" + Util.hex(bram[i]) + ",";
            k++;
            if (k > 7) {
                result += "\n";
                k = 0;
            }
        }
        result += "    };";
        System.out.println(result);
        if (result != null) {
            System.exit(0);
        }
    }
    /** Zaehler fuer periodisches Auto-Save der BIOS-Einstellungen */
    private long lastAutoSaveFrame;

    private static final long AUTO_SAVE_INTERVAL_FRAMES = 300; // Alle 5 Sekunden bei 60fps

    public PC486(String name) {
        super(name);
        setBasePath(name != null && name.startsWith("PC386") ? "pc386" : "pc486");
        setRomBasePath(name != null && name.startsWith("PC386") ? "pc386" : "pc486");
        cpuClock = getSpeedFromModelName(name);
        cyclesPerVideoFrame = Math.max(1, cpuClock / FRAME_RATE);
        hardwareOptions = PC486HardwareOptions.defaultsAndApplyProperties();

        byte[] bios =
                getRom(
                        romPath
                                + (name != null && name.startsWith("PC386")
                                        ? "opt495sx.ami"
                                        : BIOS_NAME));
        videoBiosName = System.getProperty("jemu.pc486.videoBios", DEFAULT_VGA_BIOS);
        byte[] videoBios =
                getRom(
                        (name != null && name.startsWith("PC386") ? "system/pc486/rom/" : romPath)
                                + "video/"
                                + videoBiosName);
        if (videoBios == null)
            throw new IllegalArgumentException("Video BIOS not found: " + videoBiosName);
        checkROM();
        initialNvram = new byte[256];
        System.arraycopy(nvram, 0, initialNvram, 0, 128);
        System.arraycopy(nvram, 0, initialNvram, 128, 128);
        if (name != null && name.startsWith("PC386"))
            System.arraycopy(PC486CMOS.ami386Defaults(), 0, initialNvram, 0, initialNvram.length);

        cpu =
                name != null && name.startsWith("PC386")
                        ? new PC386CPU(cpuClock)
                        : PC486CPU.create(cpuClock);
        vga = new PC486VGA(videoBios, videoBiosName);
        pic = new PC486PIC(cpu);
        pit = new PC486PIT(pic);
        cmos = new PC486CMOS(cpuClock);
        if (cpu instanceof PC386CPU) cmos.configureAmi386();
        keyboard = new PC486Keyboard(pic, cpu);
        mouse = new PC486Mouse(pic);
        if (mouse != null && mouse.isPs2()) {
            cpu.setMouse(mouse);
            mouse.setCpu(cpu);
            keyboard.setMouse(mouse);
        }
        pci = new PC486PCI();
        if (cpu instanceof PC386CPU) pci.configure386Board();
        pci.configureVga(vga);
        dma = new PC486DMA();
        floppy = new PC486Floppy(pic);
        floppyDriveA = new PC486FloppyDrive(floppy, "Floppy A");
        floppyDriveB = new PC486FloppyDrive(null, "Floppy B");
        primaryIde = new PC486IDEChannel(pic, "Primary IDE", 0x1F0, 0x3F6, 14);
        secondaryIde = new PC486IDEChannel(pic, "Secondary IDE", 0x170, 0x376, 15);

        // ── CD-ROM konfigurieren ──
        // Standard-Konfiguration: Secondary Slave = ATAPI CD-ROM
        // Das ist die gaengigste Konfiguration fuer DOS/Windows 3.x/95
        if (hardwareOptions.cdromEnabled) {
            secondaryIde.configureCdrom(PC486IDEChannel.SLAVE);
        }

        primaryIdeMasterDrive =
                createIdeMediaDrive("Primary IDE Master", primaryIde, PC486IDEChannel.MASTER);
        primaryIdeSlaveDrive =
                createIdeMediaDrive("Primary IDE Slave", primaryIde, PC486IDEChannel.SLAVE);
        secondaryIdeMasterDrive =
                createIdeMediaDrive("Secondary IDE Master", secondaryIde, PC486IDEChannel.MASTER);
        secondaryIdeSlaveDrive =
                createIdeMediaDrive("Secondary IDE Slave", secondaryIde, PC486IDEChannel.SLAVE);

        // CD-ROM Drive fuer die UI
        cdromDrive = createCdromMediaDrive("CD-ROM Drive", secondaryIde, PC486IDEChannel.SLAVE);

        storageDrives =
                new Drive[] {
                    floppyDriveA,
                    floppyDriveB,
                    primaryIdeMasterDrive,
                    primaryIdeSlaveDrive,
                    secondaryIdeMasterDrive,
                    secondaryIdeSlaveDrive,
                    cdromDrive
                };
        primaryIde.setCmos(cmos, 0);
        soundBlaster =
                new PC486SoundBlaster(
                        pic,
                        dma,
                        pit,
                        hardwareOptions.soundBlasterEnabled,
                        hardwareOptions.threadedAudio);
        memory =
                new PC486Memory(
                        bios,
                        videoBios,
                        vga,
                        pic,
                        pit,
                        cmos,
                        keyboard,
                        mouse,
                        pci,
                        dma,
                        floppy,
                        primaryIde,
                        secondaryIde,
                        soundBlaster);
        applyHardwareOptions();

        keyboard.setMemory(memory);

        // Externer Reset (Port 0xFE, Port 0x92, KBC 0xD1) soll nicht nur die
        // CPU selbst neu starten, sondern den vollen System-Reset-Flow
        // ausfuehren: CMOS sichern, HDD-Images explizit flushen, damit der
        // BIOS-POST nach dem Neustart eine konsistente MBR vorfindet.
        cpu.setSystemResetListener(
                new PC486CPU.SystemResetListener() {
                    @Override
                    public void onSystemReset() {
                        cpuResetFromExternal();
                    }
                });

        // CMOS basePath setzen fuer persistente Speicherung
        cmos.setBasePath(this.filePath);

        // NVRAM laden: Zuerst gespeicherte BIOS-Einstellungen versuchen,
        // dann Fallback auf mitgelieferte .nvr-Datei
        if (!cmos.loadNvramFromFile()) {
            cmos.loadNvram(initialNvram);
            System.out.println("[PC486] Using default NVRAM from ROM package");
        } else {
            System.out.println("[PC486] Loaded saved BIOS settings from BIOS.MEM");
        }

        // PIT und SoundBlaster laufen mit dem echten CPU-Takt. Peripherie
        // wird ueber die vom CPU-Core gemeldeten Zyklen vorgerueckt; zusaetzliche
        // Device-Ticks in PC486CPU sind nur noch ein Diagnose-Schalter.
        if (!is386Model()) cmos.configureCpuIdentity(cpuBiosType());
        cmos.configureMemory(memory.getInstalledRamKB());
        cmos.configureFloppy(driveCount > 0);
        pit.setCpuClock(cpuClock);
        if (hardwareOptions.soundBlasterEnabled) {
            soundBlaster.setCpuClock(cpuClock);
        }
        dma.setMemory(memory);
        floppy.setDMA(dma);
        floppy.setActivityDrive(0, floppyDriveA);
        floppy.setActivityDrive(1, floppyDriveB);
        primaryIde.setActivityDrive(PC486IDEChannel.MASTER, primaryIdeMasterDrive);
        primaryIde.setActivityDrive(PC486IDEChannel.SLAVE, primaryIdeSlaveDrive);
        secondaryIde.setActivityDrive(PC486IDEChannel.MASTER, secondaryIdeMasterDrive);
        secondaryIde.setActivityDrive(PC486IDEChannel.SLAVE, cdromDrive);
        memory.setCPU(cpu);
        cpu.setMemoryDevice(memory);
        cpu.addInputDeviceMapping(new DeviceMapping(memory, 0x0000, 0x0000));
        cpu.addOutputDeviceMapping(new DeviceMapping(memory, 0x0000, 0x0000));
        cpu.setCycleDevice(this);
        cpu.setInterruptDevice(pic);
        // Quelle fuer die zusaetzlichen Peripherie-Ticks aus dem CPU-Core.
        cpu.setDeviceTicker(this);
        if (hardwareOptions.soundBlasterEnabled) {
            setTimer(soundBlaster.getSoundPlayer());
        }

        addDevice(vga, "VGA");
        addDevice(pic, "PIC");
        addDevice(pit, "PIT");
        addDevice(cmos, "CMOS");
        addDevice(keyboard, "Keyboard");
        if (mouse != null) {
            addDevice(mouse, mouse.isPs2() ? "PS/2 Mouse" : "Serial Mouse COM1");
        }
        addDevice(pci, "SiS 496 PCI");
        addDevice(dma, "DMA");
        addDevice(floppy, "Floppy");
        addDevice(primaryIde, "Primary IDE");
        addDevice(secondaryIde, "Secondary IDE");
        if (hardwareOptions.soundBlasterEnabled) {
            addDevice(soundBlaster, "Sound Blaster");
        }

        System.out.println(
                "[PC486] Initialized: CPU="
                        + (cpuClock / 1000000)
                        + "MHz"
                        + " BIOS="
                        + (bios != null ? bios.length : 0)
                        + " bytes"
                        + " VGA BIOS="
                        + (videoBios != null ? videoBios.length : 0)
                        + " bytes"
                        + " CDROM="
                        + (hardwareOptions.cdromEnabled ? "Secondary Slave (ATAPI)" : "disabled")
                        + " SB="
                        + hardwareOptions.soundBlasterEnabled
                        + " GUS="
                        + hardwareOptions.interWaveEnabled
                        + " Mouse="
                        + hardwareOptions.mouseEnabled
                        + " S3="
                        + hardwareOptions.s3ExtensionsEnabled
                        + " SVGA="
                        + hardwareOptions.svgaBankingEnabled
                        + " "
                        + cmos.getDebugState());

        if (configureHardware) showHardwareOptions();
    }

    public void showHardwareOptions() {
        PC486HardwareOptions.showIfRequested(
                true,
                hardwareOptions,
                new Runnable() {
                    @Override
                    public void run() {
                        applyHardwareOptions();
                    }
                },
                new Runnable() {
                    @Override
                    public void run() {
                        reset();
                    }
                });
    }

    public boolean is386Model() {
        return cpu instanceof PC386CPU;
    }

    public int getCPUClockMHz() {
        return cpuClock / 1000000;
    }

    public void setCPUClockMHz(int mhz) {
        int clock = 0;
        for (int hz : CPU_SPEEDS) if (hz / 1000000 == mhz) clock = hz;
        if (clock == 0) throw new IllegalArgumentException("CPU clock");
        cpuClock = clock;
        cyclesPerVideoFrame = Math.max(1, clock / FRAME_RATE);
        cpu.setCyclesPerSecond(clock);
        pit.setCpuClock(clock);
        soundBlaster.setCpuClock(clock);
        reset();
        saveBiosSettings();
    }

    public void ejectFloppy() {
        floppyDriveA.removeDisc();
    }

    public boolean isBlockDecoderEnabled() {
        return cpu.isBlockDecoderEnabled();
    }

    public void setBlockDecoderEnabled(boolean enabled) {
        cpu.setBlockDecoderEnabled(enabled);
    }

    public String getBlockDecoderStatistics() {
        return cpu.getBlockDecoderStatistics();
    }

    public String getExperimentalCpuTimingDescription() {
        return isExperimentalCpuTimingEnabled() ? ((PC486TimedCPU) cpu).timingDescription() : null;
    }

    public boolean isExperimentalCpuTimingEnabled() {
        return cpu instanceof PC486TimedCPU && ((PC486TimedCPU) cpu).isExperimentalEnabled();
    }

    public void setExperimentalCpuTimingEnabled(boolean enabled) {
        if (!(cpu instanceof PC486TimedCPU))
            throw new IllegalStateException("CPU timing option unavailable");
        if (isExperimentalCpuTimingEnabled() == enabled) return;
        ((PC486TimedCPU) cpu).setExperimentalEnabled(enabled);
        reset();
        saveBiosSettings();
    }

    public int getExperimentalCpuMultiplier() {
        return isExperimentalCpuTimingEnabled()
                ? ((PC486TimedCPU) cpu).cacheTiming().multiplier()
                : 0;
    }

    public void setExperimentalCpuModel(int multiplier, int mhz) {
        if (!isExperimentalCpuTimingEnabled())
            throw new IllegalStateException("Enable experimental CPU timing first");
        if ((multiplier != 1 || (mhz != 25 && mhz != 33 && mhz != 40 && mhz != 50))
                && (multiplier != 2 || (mhz != 50 && mhz != 66)))
            throw new IllegalArgumentException("Intel 486 model");
        ((PC486TimedCPU) cpu).cacheTiming().setMultiplier(multiplier);
        setCPUClockMHz(mhz);
    }

    public void ejectCdrom() {
        cdromDrive.removeDisc();
    }

    public int getRAMSizeKB() {
        return memory.getInstalledRamKB();
    }

    public void setRAMSizeKB(int kb) {
        memory.setInstalledRamKB(kb);
        cmos.configureMemory(kb);
        reset();
    }
    // The current FDC emulates one image-backed physical drive (A:).
    public int getDriveCount() {
        return driveCount;
    }

    public void setDriveCount(int count) {
        if (count < 0 || count > 1) throw new IllegalArgumentException("Drive count");
        driveCount = count;
        floppy.setEnabled(count > 0);
        cmos.configureFloppy(count > 0);
        reset();
    }

    private void applyHardwareOptions() {
        hardwareOptions.normalize();
        if (mouse != null) {
            mouse.setPs2Mode(!hardwareOptions.serialMouseEnabled);
            mouse.setCpu(cpu);
            cpu.setMouse(hardwareOptions.mouseEnabled ? mouse : null);
            keyboard.setMouse(hardwareOptions.mouseEnabled && mouse.isPs2() ? mouse : null);
        }
        hardwareOptions.applySystemProperties();
        cpu.configureRuntimeTiming(
                hardwareOptions.effectiveRuntimeDeviceTicks(), hardwareOptions.fast486Timing);
        Profiling = hardwareOptions.runtimeProfile;
        cpu.setGuestCodeSampling(Profiling);
        soundBlaster.configureHardwareOptions(
                hardwareOptions.soundBlasterIrq,
                hardwareOptions.soundBlasterDma8,
                hardwareOptions.soundBlasterDma16);
        vga.configureHardwareOptions(
                hardwareOptions.s3ExtensionsEnabled, hardwareOptions.svgaBankingEnabled);
        memory.configureInterWave(hardwareOptions.interWaveEnabled);
        memory.configureHardwareOptions(
                hardwareOptions.soundBlasterEnabled,
                hardwareOptions.adlibEnabled,
                hardwareOptions.mpuEnabled,
                hardwareOptions.mouseEnabled && hardwareOptions.serialMouseEnabled);
        if (mouse != null) {
            mouse.setSerialMouseEnabled(
                    hardwareOptions.mouseEnabled
                            && !mouse.isPs2()
                            && hardwareOptions.serialMouseEnabled);
        }
        if (hardwareOptions.cdromEnabled) {
            secondaryIde.configureCdrom(PC486IDEChannel.SLAVE);
        } else {
            secondaryIde.configureHdd(PC486IDEChannel.SLAVE);
        }
        if (display != null && mouse != null) {
            mouse.setDisplay(hardwareOptions.mouseEnabled ? display : null);
        }
        if (hardwareOptions.soundBlasterEnabled) {
            soundBlaster.setCpuClock(cpuClock);
        } else {
            soundBlaster.stop();
        }
    }

    private PC486MediaDrive createIdeMediaDrive(
            final String name, final PC486IDEChannel channel, final int slot) {
        return new PC486MediaDrive(
                name,
                new PC486MediaDrive.MediaHandler() {
                    @Override
                    public void load(byte[] data, File file, String imageName) {
                        if (channel.isCdromSlot(slot)) {
                            // CD-ROM Slot: nicht als HDD laden
                            return;
                        }
                        if (file == null && imageName != null) {
                            // Manche UI-Pfade liefern grosse Images als byte[] und nur
                            // den Namen der Datei. Fuer HDDs muss aber die echte Datei
                            // geoeffnet werden, sonst sind FDISK/FORMAT nur temporaer
                            // im RAM sichtbar und nach dem Neustart verloren.
                            file = resolveLocalMediaFile(imageName);
                        }
                        // The boot disk must be present for the entire BIOS POST.
                        // Attaching it halfway through RAM/IDE detection can leave
                        // firmware data inconsistent with the controller seen by IOS.
                        boolean bootDisk = channel == primaryIde && slot == PC486IDEChannel.MASTER;
                        boolean resume = bootDisk && running;
                        if (bootDisk) stop();
                        try {
                            if (file != null) {
                                channel.loadImage(slot, file, imageName);
                            } else {
                                channel.loadImage(slot, data, imageName);
                            }
                            if (bootDisk) {
                                System.out.println(
                                        "[PC486] HDD0 media changed; restarting BIOS with a hard reset");
                                reset();
                            }
                        } finally {
                            if (resume) start();
                        }
                    }
                },
                true);
    }

    /**
     * Erstellt einen MediaDrive fuer den CD-ROM Slot. Erkennt .iso und .cue Dateien automatisch.
     */
    private PC486MediaDrive createCdromMediaDrive(
            final String name, final PC486IDEChannel channel, final int slot) {
        return new PC486MediaDrive(
                name,
                new PC486MediaDrive.MediaHandler() {
                    @Override
                    public void load(byte[] data, File file, String imageName) {
                        if (file == null && data == null) {
                            // Eject
                            channel.closeImage(slot);
                            return;
                        }
                        if (file != null) {
                            try {
                                String lower = file.getName().toLowerCase();
                                if (lower.endsWith(".cue")) {
                                    channel.loadCdromCue(slot, file, imageName);
                                } else if (lower.endsWith(".iso")) {
                                    channel.loadCdromIso(slot, file, imageName);
                                } else if (lower.endsWith(".bin")) {
                                    // .bin direkt: Versuche zugehoerige .cue zu finden
                                    File cueFile = findMatchingCue(file);
                                    if (cueFile != null) {
                                        channel.loadCdromCue(slot, cueFile, imageName);
                                    } else {
                                        // Kein CUE gefunden: als Raw-ISO behandeln
                                        System.out.println(
                                                "[CDROM] No matching .cue found for "
                                                        + file.getName()
                                                        + ", loading as raw ISO");
                                        channel.loadCdromIso(slot, file, imageName);
                                    }
                                } else {
                                    // Unbekannte Erweiterung: als ISO versuchen
                                    channel.loadCdromIso(slot, file, imageName);
                                }
                            } catch (Exception ex) {
                                System.out.println(
                                        "[CDROM] Error loading CD image: " + ex.getMessage());
                                ex.printStackTrace();
                            }
                        }
                        // byte[] data wird fuer CD-ROM nicht unterstuetzt
                        // (zu gross fuer Speicher)
                    }
                });
    }

    /** Sucht eine .cue Datei mit gleichem Basisnamen wie die .bin Datei. */
    private static File findMatchingCue(File binFile) {
        String name = binFile.getName();
        int dot = name.lastIndexOf('.');
        if (dot < 0) {
            return null;
        }
        String baseName = name.substring(0, dot);
        File dir = binFile.getParentFile();
        if (dir == null) {
            dir = new File(".");
        }

        // Versuche verschiedene Endungen
        String[] extensions = {".cue", ".CUE", ".Cue"};
        for (String ext : extensions) {
            File candidate = new File(dir, baseName + ext);
            if (candidate.isFile()) {
                return candidate;
            }
        }
        return null;
    }

    public static int getSpeedFromModelName(String modelName) {
        if (modelName == null) {
            return CPU_SPEEDS[INDEX_33MHZ]; // Standard-Fallback
        }

        // Prüft, ob der String mit der jeweiligen MHz-Zahl endet
        if (modelName.endsWith("20")) {
            return CPU_SPEEDS[INDEX_20MHZ];
        }
        if (modelName.endsWith("25")) {
            return CPU_SPEEDS[INDEX_25MHZ];
        }
        if (modelName.endsWith("33")) {
            return CPU_SPEEDS[INDEX_33MHZ];
        }
        if (modelName.endsWith("40")) {
            return CPU_SPEEDS[INDEX_40MHZ];
        }
        if (modelName.endsWith("50")) {
            return CPU_SPEEDS[INDEX_50MHZ];
        }
        if (modelName.endsWith("66")) {
            return CPU_SPEEDS[INDEX_66MHZ];
        }
        return CPU_SPEEDS[INDEX_33MHZ];
    }

    @Override
    public void initialise() {
        resetDevices();
        cpu.reset();
        patchBdaForPs2Mouse();
        frameCycleAccumulator = 0;
        pendingDeviceCycles = 0;
        consecutiveAutoSkippedFrames = 0;
        totalCycles = 0;
        lastAutoSaveFrame = 0;
    }

    @Override
    public void reset() {
        boolean run = running;
        stop();

        // Vor dem Reset BIOS- und HDD-Einstellungen speichern
        saveBiosSettings();
        flushHardDisks();

        resetDevices();
        cpu.reset();
        patchBdaForPs2Mouse();
        frameCycleAccumulator = 0;
        pendingDeviceCycles = 0;
        consecutiveAutoSkippedFrames = 0;
        frameCounter = 0;
        totalCycles = 0;
        lastAutoSaveFrame = 0;

        if (run) {
            start();
        }
    }

    /**
     * Reset-Pfad fuer externe Reset-Quellen: Keyboard-Controller Port 0xFE (das typische
     * Win95-Setup-Reboot-Kommando), Keyboard-Controller Kommando 0xD1 (Pulse-Reset), und System
     * Control Port A 0x92 Bit 0.
     *
     * <p>Im Unterschied zum vollstaendigen {@link #reset()} wird hier das RAM nicht genullt und
     * CMOS nicht neu aus dem ROM geladen: ein echter Port-0xFE-Reboot auf realer Hardware macht
     * einen Warm-Boot und laesst RAM-Inhalte stehen. Das BIOS-POST erkennt das an
     * CMOS-Shutdown-Status und fuehrt den passenden Initialisierungspfad durch.
     *
     * <p>Was wir hier ZUSÄTZLICH zu cpu.reset() erledigen, ist das, was eine reale
     * Tastatur-Controller-Schaltung NICHT kann:
     *
     * <p>1. BIOS-Einstellungen persistent in BIOS.MEM sichern (CMOS kann durch Win95-Setup
     * verschmutzt sein und ein fehlgeschlagener Save-Before-Reboot hinterlaesst eine korrupte
     * CMOS.MEM). 2. HDD-Images explizit auf die Festplatte schreiben (RandomAccessFile.flush() /
     * fsync). Ohne das kann die letzte geschriebene Datei - typischerweise der MBR nach FDISK oder
     * die IO.SYS nach FORMAT /S - noch im OS-Pagecache haengen und der BIOS-POST sieht nach dem
     * Neustart eine unvollstaendige Platte. Das ist die klassische Ursache fuer "Press a key to
     * reboot" nach einem Win95-Setup, das Setup erfolgreich abschliesst aber die Installation
     * danach nicht mehr bootet. 3. CMOS Cold-Boot-Flags setzen (Diagnostic Status 0x0E und Shutdown
     * Status 0x0F auf 0x00), damit das Award-BIOS einen sauberen Full-POST laufen laesst statt im
     * halben Warm-Boot- Pfad mit stale Daten weiterzumachen.
     */
    public void cpuResetFromExternal() {
        boolean run = running;
        boolean onEmulationThread = Thread.currentThread() == thread;
        // stop() waits for the emulation thread to finish. A reset requested
        // by an OUT instruction already runs on that thread and must not wait
        // for itself. Reset synchronously at the guest instruction boundary.
        if (!onEmulationThread) stop();
        try {
            // 1) BIOS-Einstellungen sichern (vor evtl. CMOS-Aenderung)
            saveBiosSettings();

            // 2) HDD-Images explizit auf Disk schreiben
            flushHardDisks();

            // 3) CMOS Cold-Boot-Flags setzen und Aenderung persistieren
            cmos.resetForExternalReboot();
            saveBiosSettings();

            // 4) Host-Eingaben duerfen einen System-Reset nie ueberleben.
            //    Der echte 8042 bleibt bei einem von ihm ausgeloesten Reset
            //    zwar elektrisch aktiv, besitzt aber keine minutenlange
            //    Host-Event-Warteschlange wie diese Emulation. Ohne das Reset
            //    des emulierten Controllers werden alte Make-/Breakcodes und
            //    ein belegter OBF nach dem BIOS-POST erneut ausgeliefert.
            keyboard.reset();
            pic.cancelIRQ(1);
            pic.cancelIRQ(12);

            // 5) CPU auf Reset-Vektor F000:FFF0 springen lassen.
            //    Der I486-Kern macht intern: CS = 0xF000, EIP = 0xFFF0,
            //    real-mode, alle Segmentregister zurueckgesetzt, IDT auf 0.
            cpu.reset();
        } finally {
            if (run && !onEmulationThread) {
                start();
            }
        }
    }

    @Override
    public void dispose() {
        memory.closeInterWaveAudio();
        mouse.setDisplay(null);
        // Beim Beenden BIOS-Einstellungen und offene HDD-Schreibzugriffe sichern
        saveBiosSettings();
        flushHardDisks();
        primaryIde.closeImages();
        secondaryIde.closeImages();
        if (hardwareOptions.soundBlasterEnabled) {
            soundBlaster.disposePlayer();
        }
        super.dispose();
    }

    @Override
    public void start() {
        mode = RUN;
        if (hardwareOptions.soundBlasterEnabled) {
            soundBlaster.play();
        }
        super.start();
    }

    @Override
    public void stop() {
        // Vor dem Stoppen BIOS-Einstellungen und offene HDD-Schreibzugriffe sichern
        saveBiosSettings();
        flushHardDisks();
        if (hardwareOptions.soundBlasterEnabled) {
            soundBlaster.stop();
        }
        super.stop();
    }

    private void flushHardDisks() {
        primaryIde.flushImages();
        secondaryIde.flushImages();
    }

    private void profileMaybeReport() {
        long now = System.nanoTime();
        if (profilingLastNanos == 0) {
            profilingLastNanos = now;
            profilingLastCycles = totalCycles;
            profilingLastFrames = frameCounter;
            profilingNextCheckCycle = totalCycles + Math.max(1, cpuClock / 10);
            return;
        }

        long elapsed = now - profilingLastNanos;
        if (elapsed < 1_000_000_000L) {
            profilingNextCheckCycle = totalCycles + Math.max(1, cpuClock / 10);
            return;
        }

        long deltaCycles = totalCycles - profilingLastCycles;
        long deltaFrames = frameCounter - profilingLastFrames;
        double seconds = elapsed / 1_000_000_000.0;
        double cyclesPerSec = deltaCycles / seconds;
        double simPercent = cpuClock > 0 ? (cyclesPerSec * 100.0 / cpuClock) : 0.0;
        double fps = deltaFrames / seconds;
        double avgRenderMs =
                profilingRenderCalls > 0
                        ? (profilingRenderNanos / 1_000_000.0) / profilingRenderCalls
                        : 0.0;
        double avgDisplayMs =
                profilingRenderCalls > 0
                        ? (profilingDisplayNanos / 1_000_000.0) / profilingRenderCalls
                        : 0.0;

        String exceptionProfile = cpu.getAndResetExceptionProfile();
        String coreProfile = cpu.getAndResetGuestCodeSamples();
        long steps = cpu.getAndResetStepCountForProfile();
        double stepsPerSec = steps / seconds;
        double cyclesPerStep = steps > 0 ? ((double) deltaCycles / steps) : 0.0;
        System.out.printf(
                "[PC486/PROFILE] host=%.2fs sim=%.2fMHz %.0f%% ips=%.2fM cyc/step=%.2f "
                        + "fps=%.1f frames=%d render=%.2fms display=%.2fms frameSkip=%d "
                        + "extraTicks=%d mode=%s %s %s%n",
                seconds,
                cyclesPerSec / 1_000_000.0,
                simPercent,
                stepsPerSec / 1_000_000.0,
                cyclesPerStep,
                fps,
                deltaFrames,
                avgRenderMs,
                avgDisplayMs,
                frameSkip,
                cpu.getActiveExtraDeviceTicksForDebug(),
                vga.getModeForDebug(),
                exceptionProfile,
                coreProfile);
        if (simPercent < 80.0 || !"exc=0".equals(exceptionProfile)) {
            System.out.println("[PC486/CPUDBG] " + cpu.getCpuDebugStateForProfile());
        }

        profilingLastNanos = now;
        profilingLastCycles = totalCycles;
        profilingLastFrames = frameCounter;
        profilingRenderNanos = 0;
        profilingDisplayNanos = 0;
        profilingRenderCalls = 0;
        profilingNextCheckCycle = totalCycles + Math.max(1, cpuClock / 10);
    }

    /**
     * PC-specific frame pacing with bounded auto-frameskip. The legacy base implementation stores
     * the accumulated lag count directly in frameSkip and can therefore suppress twenty consecutive
     * PC frames after one host audio or disk hiccup. Two skipped frames are enough to catch up
     * while keeping the UI visibly alive.
     */
    @Override
    protected void syncProcessor(long count, long deviation) {
        startTime += count;
        startCycles = getProcessor().getCycles();
        long time = timer != null ? timer.getCount() : System.currentTimeMillis();

        if (time < startTime - (deviation * 2)) {
            setFrameSkip(0);
            consecutiveAutoSkippedFrames = 0;
            startTime = time;
            return;
        }

        if (time > startTime) {
            if (useFrameskip && consecutiveAutoSkippedFrames < 2) {
                setFrameSkip(1);
                consecutiveAutoSkippedFrames++;
            } else {
                // Force a visible frame after at most two skipped ones.
                setFrameSkip(0);
                consecutiveAutoSkippedFrames = 0;
                if (time - startTime > deviation * 2) {
                    if (timer != null) {
                        timer.resync();
                        time = timer.getCount();
                    }
                    startTime = time;
                }
            }
            return;
        }

        setFrameSkip(0);
        consecutiveAutoSkippedFrames = 0;
        try {
            long hostWaitStart = System.currentTimeMillis();
            while ((time = timer != null ? timer.getCount() : System.currentTimeMillis())
                    < startTime) {
                if (timer != null && System.currentTimeMillis() - hostWaitStart > maxResync) {
                    timer.resync();
                    startTime = timer.getCount();
                    break;
                }
                Thread.sleep(1);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void cycle() {
        // Vom CPU-Kern aufgerufen (auch mitten in Befehlen / pro REP-Iteration).
        tickDevicesOnce();
    }

    /**
     * Ein einzelner Peripherie-Tick: PIT, Tastatur, VGA und Sound werden um einen Takt vorgerueckt,
     * anschliessend Frame-Pacing/Statistik.
     *
     * <p>Wird sowohl aus {@link #cycle()} (CPU-intern) als auch aus {@link PC486CPU#step()} fuer
     * die zusaetzlichen Geraete-Ticks pro Befehl aufgerufen (Geschwindigkeits-Korrektur, siehe
     * PC486CPU.EXTRA_DEVICE_TICKS).
     */
    @Override
    public void tickDevicesOnce() {
        pendingDeviceCycles++;
        totalCycles++;
        frameCycleAccumulator++;
        // Most clocks merely accumulate. Keep device/frame callbacks on the
        // same exact boundary while allowing this entry to inline into fetch.
        if (pendingDeviceCycles < DEVICE_BATCH_CYCLES
                && frameCycleAccumulator < cyclesPerVideoFrame
                && !DEBUG
                && !Profiling) return;
        finishDeviceClock();
    }

    private void finishDeviceClock() {
        if (pendingDeviceCycles >= DEVICE_BATCH_CYCLES) {
            flushPendingDeviceCycles();
        }

        long cyclesPerFrame = cyclesPerVideoFrame;
        if (frameCycleAccumulator >= cyclesPerFrame) {
            frameCycleAccumulator -= cyclesPerFrame;
            flushPendingDeviceCycles();
            endFrame();
        }

        if (DEBUG && (totalCycles % cpuClock) == 0 && totalCycles > 0) {
            System.out.println(
                    "[PC486] "
                            + getVgaDebugState()
                            + " cycles="
                            + totalCycles
                            + " frames="
                            + frameCounter
                            + " "
                            + cmos.getDebugState());
        }

        if (Profiling && totalCycles >= profilingNextCheckCycle) {
            profileMaybeReport();
        }
    }

    /**
     * Advance instruction overhead without repeating the per-cycle dispatch. Split exactly at the
     * existing peripheral and frame boundaries, preserving interrupt delivery and frame callbacks
     * of tickDevicesOnce().
     */
    @Override
    public void tickDevices(int count) {
        if (DEBUG) {
            for (int i = 0; i < count; i++) tickDevicesOnce();
            return;
        }
        long frameLimit = cyclesPerVideoFrame;
        if (count > 0
                && pendingDeviceCycles + count < DEVICE_BATCH_CYCLES
                && frameCycleAccumulator + count < frameLimit) {
            pendingDeviceCycles += count;
            totalCycles += count;
            frameCycleAccumulator += count;
            return;
        }
        while (count > 0) {
            long cyclesPerFrame = cyclesPerVideoFrame;
            int chunk =
                    (int)
                            Math.min(
                                    (long) count,
                                    Math.min(
                                            DEVICE_BATCH_CYCLES - pendingDeviceCycles,
                                            Math.max(1, cyclesPerFrame - frameCycleAccumulator)));
            pendingDeviceCycles += chunk;
            totalCycles += chunk;
            frameCycleAccumulator += chunk;
            count -= chunk;
            if (pendingDeviceCycles >= DEVICE_BATCH_CYCLES) flushPendingDeviceCycles();
            if (frameCycleAccumulator >= cyclesPerFrame) {
                frameCycleAccumulator -= cyclesPerFrame;
                flushPendingDeviceCycles();
                endFrame();
            }
        }
    }

    private void flushPendingDeviceCycles() {
        int cycles = pendingDeviceCycles;
        if (cycles <= 0) {
            return;
        }
        pendingDeviceCycles = 0;
        pit.advanceCycles(cycles);
        memory.getParallel().advanceCycles(cycles);
        mouse.advanceHostInput();
        keyboard.advanceCycles(cycles);
        primaryIde.advanceCycles(cycles);
        secondaryIde.advanceCycles(cycles);
        vga.advanceCycles(cycles);
        memory.advanceInterWave(cycles, cpuClock);
        if (hardwareOptions.soundBlasterEnabled) {
            soundBlaster.advanceCycles(cycles);
        }
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        if (value != null) {
            value.setFocusable(true);
        }
        vga.setDisplay(value);
        if (mouse != null) {
            mouse.setDisplay(hardwareOptions.mouseEnabled ? value : null);
        }
    }

    /** Command-line mounts always target the named slot and never ask a dialog. */
    public void mountFloppy(int slot, String path) throws Exception {
        if (slot != 0)
            throw new java.io.IOException("PC floppy B is not implemented; use --disk for A");
        floppyDriveA.setRawDisk(
                java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(path)), path);
    }

    public void mountHardDisk(String path) throws Exception {
        primaryIdeMasterDrive.setRawMedia(new File(path), path);
    }

    public void mountCDROM(String path) throws Exception {
        if (!hardwareOptions.cdromEnabled)
            throw new java.io.IOException("Enable the PC CD-ROM controller in Extras first");
        File file = new File(path);
        if (path.toLowerCase(java.util.Locale.ROOT).endsWith(".cue"))
            secondaryIde.loadCdromCue(PC486IDEChannel.SLAVE, file, path);
        else secondaryIde.loadCdromIso(PC486IDEChannel.SLAVE, file, path);
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase();
        if (lower.endsWith(STATE_EXTENSION)) {
            loadState(name);
            return;
        }

        File localFile = resolveLocalMediaFile(name);
        long localLength = localFile == null ? -1 : localFile.length();

        // ── CD-ROM Erkennung ──
        if (lower.endsWith(".iso") || lower.endsWith(".cue")) {
            if (localFile != null) {
                loadCdromImage(localFile, name);
            } else {
                System.out.println("[PC486] CD-ROM images must be local files: " + name);
            }
            return;
        }

        // .bin Datei: Pruefen ob zugehoerige .cue existiert -> dann CD-ROM
        if (lower.endsWith(".bin") && localFile != null) {
            File cueFile = findMatchingCue(localFile);
            if (cueFile != null) {
                loadCdromImage(cueFile, name);
                return;
            }
            // Kein CUE: als HDD-Image behandeln (Fallthrough)
        }

        boolean floppyImage =
                lower.endsWith(".ima")
                        || lower.endsWith(".vfd")
                        || lower.endsWith(".flp")
                        || (localLength >= 0 && localLength <= 2 * 1024 * 1024);

        if (floppyImage) {
            byte[] data = getFile(name);
            floppyDriveA.setRawDisk(data, name);
            System.out.println("[PC486] Floppy loaded: " + name + " (" + data.length + " bytes)");
            warnIfNotBootable(data, name);
        } else if (localFile != null) {
            PC486MediaDrive target = chooseIdeTarget();
            if (target == null) {
                return;
            }
            target.setRawMedia(localFile, name);
            System.out.println(
                    "[PC486] IDE image attached directly: "
                            + localFile.getAbsolutePath()
                            + " ("
                            + localLength
                            + " bytes) as "
                            + target.getName());
            warnIfNotBootable(localFile, name);
        } else {
            byte[] data = getFile(name);
            PC486MediaDrive target = chooseIdeTarget();
            if (target == null) {
                return;
            }
            target.setRawMedia(data, name);
            System.out.println(
                    "[PC486] IDE resource loaded into memory: "
                            + name
                            + " ("
                            + data.length
                            + " bytes, writes are not persistent) as "
                            + target.getName());
            warnIfNotBootable(data, name);
        }
    }

    /** Laedt ein CD-ROM Image (.iso oder .cue/.bin). */
    private void loadCdromImage(File file, String name) {
        try {
            String lower = file.getName().toLowerCase();
            if (lower.endsWith(".cue")) {
                secondaryIde.loadCdromCue(PC486IDEChannel.SLAVE, file, name);
            } else {
                secondaryIde.loadCdromIso(PC486IDEChannel.SLAVE, file, name);
            }
            System.out.println("[PC486] CD-ROM image loaded: " + name);
        } catch (Exception ex) {
            System.out.println("[PC486] ERROR loading CD-ROM image: " + ex.getMessage());
            ex.printStackTrace();
        }
    }

    private PC486MediaDrive chooseIdeTarget() {
        PC486MediaDrive[] drives = {
            primaryIdeMasterDrive,
            primaryIdeSlaveDrive,
            secondaryIdeMasterDrive, // secondaryIdeSlaveDrive ist jetzt CD-ROM, nicht fuer HDD
        };

        if (!hasAnyIdeImage()) {
            return primaryIdeMasterDrive;
        }

        int firstEmpty = firstEmptyIdeSlot();
        if (display == null
                || javax.swing.SwingUtilities.getWindowAncestor(display) == null
                || GraphicsEnvironment.isHeadless()) {
            // Nicht-interaktiver Program-/Image-Wechsel muss das Bootlaufwerk
            // ersetzen, nicht stillschweigend die naechste freie IDE-Position
            // belegen. Sonst bleibt ein altes kleines Image als Primary Master
            // (C:) aktiv und ein neu gewaehltes 128-MB-Windows-Image landet als
            // Slave/zweite Platte. FDISK/FORMAT sieht dann auf C: scheinbar nur
            // die alte ~10-MB-Platte und Windows bootet mit falscher Umgebung.
            if (primaryIde.hasImage(PC486IDEChannel.MASTER)) {
                System.out.println(
                        "[PC486] Replacing Primary IDE Master image: "
                                + primaryIde.getImageName(PC486IDEChannel.MASTER));
            }
            return primaryIdeMasterDrive;
        }

        String[] choices = new String[drives.length];
        for (int i = 0; i < drives.length; i++) {
            String imageName = ideImageName(i);
            choices[i] =
                    drives[i].getName() + (imageName == null ? " (frei)" : " (" + imageName + ")");
        }

        int initial = firstEmpty >= 0 ? firstEmpty : 0;
        int selected =
                JOptionPane.showOptionDialog(
                        null,
                        "Wo soll die weitere Festplatte eingehängt werden?",
                        "IDE-Festplatte einhängen",
                        JOptionPane.DEFAULT_OPTION,
                        JOptionPane.QUESTION_MESSAGE,
                        null,
                        choices,
                        choices[initial]);
        return selected >= 0 && selected < drives.length ? drives[selected] : null;
    }

    private boolean hasAnyIdeImage() {
        return primaryIde.hasImage(PC486IDEChannel.MASTER)
                || primaryIde.hasImage(PC486IDEChannel.SLAVE)
                || secondaryIde.hasImage(PC486IDEChannel.MASTER);
        // Secondary Slave = CD-ROM, zaehlt nicht als HDD
    }

    private int firstEmptyIdeSlot() {
        // Nur HDD-Slots pruefen (0=Pri Master, 1=Pri Slave, 2=Sec Master)
        for (int i = 0; i < 3; i++) {
            if (ideImageName(i) == null) {
                return i;
            }
        }
        return -1;
    }

    private String ideImageName(int slot) {
        switch (slot) {
            case 0:
                return primaryIde.getImageName(PC486IDEChannel.MASTER);
            case 1:
                return primaryIde.getImageName(PC486IDEChannel.SLAVE);
            case 2:
                return secondaryIde.getImageName(PC486IDEChannel.MASTER);
            default:
                return null;
        }
    }

    private File resolveLocalMediaFile(String name) {
        File direct = new File(name);
        if (direct.isFile()) {
            return direct;
        }

        String normalized = name.replace('\\', '/');
        if (!normalized.startsWith("jemu/")) {
            File projectRelative = new File("jemu", normalized);
            if (projectRelative.isFile()) {
                return projectRelative;
            }
        }

        File fileDirectory = new File(filePath);
        File byName = new File(fileDirectory, new File(name).getName());
        if (byName.isFile()) {
            return byName;
        }

        File projectByName = new File(new File("jemu", filePath), new File(name).getName());
        return projectByName.isFile() ? projectByName : null;
    }

    private File resolveLocalStateFile(String name) {
        File direct = new File(name);
        if (direct.isFile()) {
            return direct;
        }

        String fileName = new File(name).getName();
        File byLocalStateName = new File(LOCAL_STATE_DIR, fileName);
        if (byLocalStateName.isFile()) {
            return byLocalStateName;
        }

        File byResourceStateName = new File(RESOURCE_STATE_DIR, fileName);
        if (byResourceStateName.isFile()) {
            return byResourceStateName;
        }

        File projectStateName = new File(new File("jemu", LOCAL_STATE_DIR), fileName);
        if (projectStateName.isFile()) {
            return projectStateName;
        }

        File mediaFile = resolveLocalMediaFile(name);
        return mediaFile != null && mediaFile.isFile() ? mediaFile : direct;
    }

    private String defaultStatePath() {
        return (is386Model() ? "system/pc386/state/" : LOCAL_STATE_DIR)
                + "slot_0"
                + STATE_EXTENSION;
    }

    public void saveState(String path) throws Exception {
        boolean run = running;
        stop();
        try {
            saveBiosSettings();
            flushHardDisks();
            PC486SaveState state = new PC486SaveState();
            state.capture(this);
            state.saveToFile(path);
            System.out.println("[PC486] Save state written: " + path);
        } finally {
            if (run) {
                start();
            }
        }
    }

    public void loadState(String path) throws Exception {
        boolean run = running;
        stop();
        try {
            flushHardDisks();
            File file = resolveLocalStateFile(path);
            PC486SaveState state = PC486SaveState.loadFromFile(file.getPath());
            state.restore(this);
            cyclesPerVideoFrame = Math.max(1, cpuClock / FRAME_RATE);
            hardwareOptions.serialMouseEnabled = !mouse.isPs2();
            hardwareOptions.applySystemProperties();
            cpu.afterStateRestore();
            keyboard.afterStateRestore();
            patchBdaForPs2Mouse();
            if (hardwareOptions.soundBlasterEnabled) {
                soundBlaster.afterStateRestore();
            }
            if (display != null) {
                vga.setDisplay(display);
                if (mouse != null) {
                    mouse.setDisplay(display);
                }
                vga.renderFrame();
                display.updateImage(false);
                display.requestFocus();
                display.requestFocusInWindow();
            }
            System.out.println("[PC486] Save state loaded: " + file.getPath());
        } finally {
            if (run) {
                start();
            }
        }
    }

    private boolean handleStateHotkey(KeyEvent e) {
        if (!e.isControlDown()) {
            return false;
        }
        int code = e.getKeyCode();
        if (code != KeyEvent.VK_F5 && code != KeyEvent.VK_F9) {
            return false;
        }
        try {
            if (code == KeyEvent.VK_F5) {
                saveState(defaultStatePath());
            } else {
                loadState(defaultStatePath());
            }
        } catch (Exception ex) {
            System.out.println("[PC486] Save state error: " + ex.getMessage());
            ex.printStackTrace();
        }
        return true;
    }

    PC486Win95Keygen keygen;

    private boolean handleKeygenKey(KeyEvent e) {
        int code = e.getKeyCode();
        if (code == KeyEvent.VK_F10 && e.isControlDown()) {
            this.EnterWin95Key();
            return true;
        }
        if (!e.isControlDown()) {
            return false;
        }
        if (code != KeyEvent.VK_F11) {
            return false;
        }
        try {
            if (code == KeyEvent.VK_F11) {
                if (keygen == null) {
                    keygen = new PC486Win95Keygen();
                    keygen.main();
                } else {
                    keygen.showKeygen();
                }
            }
        } catch (Exception ex) {
            System.out.println("[PC486] Keygen state error: " + ex.getMessage());
            ex.printStackTrace();
        }
        return true;
    }

    /** Diagnose-Hilfe: Pr\u00fcft, ob das Image die Boot-Signatur 0x55AA hat. */
    private static void warnIfNotBootable(byte[] data, String name) {
        if (data == null || data.length < 512) {
            System.out.println("[PC486] WARNING: " + name + " too small to be bootable");
            return;
        }
        int sig = (data[510] & 0xFF) | ((data[511] & 0xFF) << 8);
        if (sig != 0xAA55) {
            System.out.println(
                    "[PC486] WARNING: "
                            + name
                            + " has no MBR/boot signature (0x"
                            + Integer.toHexString(sig & 0xFFFF)
                            + " instead of 0xAA55) - may not boot");
        }
    }

    private static void warnIfNotBootable(File file, String name) {
        if (file == null || file.length() < 512) {
            System.out.println("[PC486] WARNING: " + name + " too small to be bootable");
            return;
        }
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            input.seek(510);
            int sig = input.readUnsignedByte() | (input.readUnsignedByte() << 8);
            if (sig != 0xAA55) {
                System.out.println(
                        "[PC486] WARNING: "
                                + name
                                + " has no MBR/boot signature (0x"
                                + Integer.toHexString(sig & 0xFFFF)
                                + " instead of 0xAA55) - may not boot");
            }
        } catch (Exception ex) {
            System.out.println(
                    "[PC486] WARNING: Cannot inspect boot signature of "
                            + name
                            + ": "
                            + ex.getMessage());
        }
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    @Override
    public Drive[] getFloppyDrives() {
        java.util.ArrayList<Drive> result = new java.util.ArrayList<Drive>();
        if (driveCount > 0) result.add(floppyDriveA);
        for (int i = 2; i < storageDrives.length; i++) result.add(storageDrives[i]);
        return result.toArray(new Drive[result.size()]);
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return vga == null
                ? new Dimension(PC486VGA.WIDTH, PC486VGA.HEIGHT)
                : new Dimension(vga.getOutputWidth(), vga.getOutputHeight());
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return Display.SCALE_1;
    }

    @Override
    public int getBorderColor() {
        return 0;
    }

    @Override
    public void keyPressed(KeyEvent e) {
        if (handleStateHotkey(e)) {
            return;
        }
        if (handleKeygenKey(e)) {
            return;
        }
        keyboard.keyPressed(e);
    }

    @Override
    public void keyReleased(KeyEvent e) {
        if (e.isControlDown()
                && (e.getKeyCode() == KeyEvent.VK_F5
                        || e.getKeyCode() == KeyEvent.VK_F9
                        || e.getKeyCode() == KeyEvent.VK_F11
                        || e.getKeyCode() == KeyEvent.VK_F10)) {
            return;
        }
        keyboard.keyReleased(e);
    }

    @Override
    public void displayLostFocus() {
        keyboard.releaseAllKeys();
    }

    @Override
    public void setPalette(int p) {}

    /**
     * Speichert die aktuellen BIOS-Einstellungen (CMOS NVRAM) in die Datei BIOS.MEM wenn
     * Aenderungen vorliegen.
     */
    public void saveBiosSettings() {
        if (cmos.isDirty()) {
            if (cmos.saveNvramToFile()) {
                System.out.println("[PC486] BIOS settings saved successfully");
            } else {
                System.out.println("[PC486] WARNING: Failed to save BIOS settings");
            }
        }
    }

    /** Erzwingt das Speichern der BIOS-Einstellungen unabhaengig vom Dirty-Flag. */
    public void forceSaveBiosSettings() {
        if (cmos.saveNvramToFile()) {
            System.out.println("[PC486] BIOS settings force-saved");
        } else {
            System.out.println("[PC486] WARNING: Failed to force-save BIOS settings");
        }
    }

    /**
     * Setzt die BIOS-Einstellungen auf den Auslieferungszustand zurueck. Laedt die originale
     * .nvr-Datei und loescht die gespeicherte BIOS.MEM.
     */
    public void resetBiosSettings() {
        cmos.reset();
        cmos.loadNvram(initialNvram);

        // Gespeicherte Datei loeschen
        String userHome = System.getProperty("user.home", ".");
        java.io.File nvramFile =
                new java.io.File(
                        new java.io.File(new java.io.File(userHome, ".jemu"), filePath),
                        "BIOS.MEM");
        if (nvramFile.exists()) {
            if (nvramFile.delete()) {
                System.out.println(
                        "[PC486] Saved BIOS settings deleted: " + nvramFile.getAbsolutePath());
            }
        }

        System.out.println("[PC486] BIOS settings reset to factory defaults");
    }

    public String getVgaDebugState() {
        return "post=$"
                + hex2(memory.getLastPostCodeForDebug())
                + " shadow="
                + memory.getBiosShadowWritesForDebug()
                + "/"
                + memory.getOptionShadowWritesForDebug()
                + " shadowRegs="
                + pci.getShadowStateForDebug()
                + " a000="
                + vga.getA000WritesForDebug()
                + " b800="
                + vga.getB800WritesForDebug()
                + " mode="
                + vga.getModeForDebug()
                + " vga="
                + vga.getRegistersForDebug()
                + " text=\""
                + truncate(vga.getTextSampleForDebug(), 80)
                + "\"";
    }

    public String getVgaTextScreenForDebug() {
        return vga.getTextScreenForDebug();
    }

    public String getSoundBlasterDebugState() {
        return soundBlaster.getDebugState();
    }

    private String hex2(int value) {
        String s = Integer.toHexString(value & 0xFF).toUpperCase();
        return s.length() < 2 ? "0" + s : s;
    }

    private String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    int AutotypePos = -1;
    boolean AutoKeyPressed = false;
    int[] Win95Key = {
        // 19599-OEM-0007491-19517
        KeyEvent.VK_1,
        KeyEvent.VK_9,
        KeyEvent.VK_5,
        KeyEvent.VK_9,
        KeyEvent.VK_9,
        45,
        KeyEvent.VK_CAPS_LOCK,
        KeyEvent.VK_O,
        KeyEvent.VK_E,
        KeyEvent.VK_M,
        KeyEvent.VK_CAPS_LOCK,
        45,
        KeyEvent.VK_0,
        KeyEvent.VK_0,
        KeyEvent.VK_0,
        KeyEvent.VK_7,
        KeyEvent.VK_4,
        KeyEvent.VK_9,
        KeyEvent.VK_1,
        45,
        KeyEvent.VK_1,
        KeyEvent.VK_9,
        KeyEvent.VK_5,
        KeyEvent.VK_1,
        KeyEvent.VK_7,
        KeyEvent.VK_ENTER
    };

    public void EnterWin95Key() {
        AutoKeyPressed = false;
        this.AutotypePos = 0;
    }

    // Swing schedules painting independently of the PC frame and audio clocks.
    private void endFrame() {
        frameCounter++;
        if (display != null && frameSkip == 0) {
            if (Profiling) {
                long t0 = System.nanoTime();
                vga.renderFrame();
                long t1 = System.nanoTime();
                display.updateImage(false);
                long t2 = System.nanoTime();
                profilingRenderNanos += t1 - t0;
                profilingDisplayNanos += t2 - t1;
                profilingRenderCalls++;
            } else {
                vga.renderFrame();
                display.updateImage(false);
            }
        }
        if (AutotypePos > -1) {
            if (!AutoKeyPressed) {
                this.keyboard.keyPressed(Win95Key[AutotypePos]);
                AutoKeyPressed = true;
            } else {
                this.keyboard.keyReleased(Win95Key[AutotypePos]);
                System.out.println("Typed: " + Win95Key[AutotypePos]);
                AutoKeyPressed = false;
                AutotypePos++;
                if (AutotypePos >= Win95Key.length) {
                    AutotypePos = -1;
                }
            }
        }

        // ── PS/2-Maus für DOS-Treiber sichtbar machen ──
        // Wir patchen die BIOS Data Area (0040:xxxx), damit
        // CTMOUSE & Co. die PS/2-Maus erkennen.
        // Periodisches Auto-Save der BIOS-Einstellungen
        if (cpu == null || !cpu.isInProtectedMode()) {
            patchBdaForPs2Mouse();
        }
        if (frameCounter - lastAutoSaveFrame >= AUTO_SAVE_INTERVAL_FRAMES) {
            lastAutoSaveFrame = frameCounter;
            cmos.saveNvramIfDirty();
        }

        if (Profiling && totalCycles >= profilingNextCheckCycle) {
            profileMaybeReport();
        }
        syncProcessor();
    }

    /**
     * Sorgt dafür, dass DOS-Maustreiber (CTMOUSE, MOUSE.COM usw.) die emulierte PS/2-Maus finden.
     *
     * <p>0040:0010 (Equipment Word, low byte): Bit 2 = 1 → PS/2 mouse installed
     *
     * <p>0040:0011 (Equipment Word, high byte) bleibt unverändert.
     *
     * <p>Manche Treiber checken zusätzlich diese Stelle: 0040:0096: Bit 4 = 1 → 101/102-Tastatur
     * installiert (manche Quellen: PS/2-style pointing device)
     */
    private void patchBdaForPs2Mouse() {
        if (memory == null || cpu == null || (cpu.getEFLAGS() & 0x200) == 0) {
            return;
        }
        // Never patch host device metadata into POST's RAM test patterns.
        // The firmware must first establish a valid BDA keyboard buffer and
        // conventional-memory size. In particular AMI tests 0000:0400 too.
        int head = readBdaWord(0x41a), tail = readBdaWord(0x41c);
        int baseKB = readBdaWord(0x413);
        if (head < 0x1e
                || head > 0x3e
                || (head & 1) != 0
                || tail < 0x1e
                || tail > 0x3e
                || (tail & 1) != 0
                || baseKB < 128
                || baseKB > 640) return;
        // INT 13h uses contiguous BIOS drive numbers, independent of empty
        // IDE slots (e.g. primary master + secondary master, no slave).
        if (HOST_HDD_BIOS) {
            int disks = memory.getInt13HardDiskCount();
            if (memory.readByte(0x475) != disks) memory.writeByte(0x475, disks);
        }
        // INT 13h uses contiguous BIOS drive numbers, independent of empty
        // IDE slots (e.g. primary master + secondary master, no slave).
        if (HOST_HDD_BIOS) {
            int disks = memory.getInt13HardDiskCount();
            if (memory.readByte(0x475) != disks) memory.writeByte(0x475, disks);
        }
        if (mouse == null || !mouse.isPs2() || !hardwareOptions.mouseEnabled) {
            boolean serialMouse =
                    hardwareOptions != null
                            && hardwareOptions.mouseEnabled
                            && hardwareOptions.serialMouseEnabled;
            writeBdaWord(0x400, serialMouse ? PC486Mouse.COM1_BASE : 0);
            writeBdaWord(0x402, 0);
            writeBdaWord(0x404, 0);
            writeBdaWord(0x406, 0);
            int equip = readBdaWord(0x410);
            equip &= ~0x04; // no PS/2 pointing device
            equip &= ~(0x07 << 9); // serial adapter count
            if (serialMouse) {
                equip |= 1 << 9;
                memory.writeByte(0x47C, 1); // COM1 BIOS timeout
            }
            writeBdaWord(0x410, equip);
            memory.writeByte(0x496, memory.readByte(0x496) & ~0x10);
            return;
        }
        int equip = memory.readByte(0x410) & 0xFF;
        if ((equip & 0x04) == 0) {
            memory.writeByte(0x410, equip | 0x04);
        }

        int kbFlag3 = memory.readByte(0x496) & 0xFF;
        if ((kbFlag3 & 0x10) == 0) {
            memory.writeByte(0x496, kbFlag3 | 0x10);
        }
    }

    private int readBdaWord(int address) {
        return (memory.readByte(address) & 0xFF) | ((memory.readByte(address + 1) & 0xFF) << 8);
    }

    private void writeBdaWord(int address, int value) {
        memory.writeByte(address, value & 0xFF);
        memory.writeByte(address + 1, (value >>> 8) & 0xFF);
    }

    private void endFrame2() {
        frameCounter++;
        if (display != null && frameSkip == 0) {
            if (Profiling) {
                long t0 = System.nanoTime();
                vga.renderFrame();
                long t1 = System.nanoTime();
                display.updateImage(false);
                long t2 = System.nanoTime();
                profilingRenderNanos += t1 - t0;
                profilingDisplayNanos += t2 - t1;
                profilingRenderCalls++;
            } else {
                vga.renderFrame();
                display.updateImage(false);
            }
        }

        // Periodisches Auto-Save der BIOS-Einstellungen
        if (frameCounter - lastAutoSaveFrame >= AUTO_SAVE_INTERVAL_FRAMES) {
            lastAutoSaveFrame = frameCounter;
            cmos.saveNvramIfDirty();
        }

        if (Profiling && totalCycles >= profilingNextCheckCycle) {
            profileMaybeReport();
        }
        syncProcessor();
    }

    DissI486 disassembler = new DissI486();

    public Disassembler getDisassembler() {
        return disassembler;
    }

    private int cpuBiosType() {
        if (isExperimentalCpuTimingEnabled())
            return getExperimentalCpuMultiplier() == 2 ? 0x8b : 0x07;
        return cpuClock < 40000000 ? 0x87 : 0x8b;
    }

    private void resetDevices() {
        int cpuType = cpuBiosType();
        // Keep JEMU's default NVRAM template consistent with the installed CPU.
        if (!is386Model()) {
            initialNvram[0x3d] = nvram[0x3d] = (byte) cpuType;
            initialNvram[0x3f] = (byte) PC486CMOS.cpuFlags(cpuType, initialNvram[0x3f] & 255);
            nvram[0x3f] = (byte) PC486CMOS.cpuFlags(cpuType, nvram[0x3f] & 255);
        }
        pendingDeviceCycles = 0;
        memory.reset();
        vga.reset();
        pic.reset();
        pit.reset();
        cmos.reset();

        // CMOS basePath erneut setzen nach Reset
        cmos.setBasePath(this.filePath);

        // NVRAM laden: gespeicherte Einstellungen oder Standard
        if (!cmos.loadNvramFromFile()) {
            cmos.loadNvram(initialNvram);
        }

        keyboard.reset();
        if (mouse != null) {
            mouse.reset();
        }
        pci.reset();
        dma.reset();
        floppy.reset();
        primaryIde.reset();
        secondaryIde.reset();
        soundBlaster.reset();
        applyHardwareOptions();
        // PIT und SoundBlaster laufen mit dem echten CPU-Takt. Peripherie
        // wird ueber die vom CPU-Core gemeldeten Zyklen vorgerueckt.
        if (!is386Model()) cmos.configureCpuIdentity(cpuType);
        cmos.configureMemory(memory.getInstalledRamKB());
        cmos.configureFloppy(driveCount > 0);
        pit.setCpuClock(cpuClock);
        if (hardwareOptions.soundBlasterEnabled) {
            soundBlaster.setCpuClock(cpuClock);
        }
        patchBdaForPs2Mouse();
    }
}
