/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Acorn Risc PC 700: ARM710, 32 MiB DRAM, 2 MiB VRAM, IOMD and VIDC20.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.riscpc;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.nio.file.*;
import jemu.core.cpu.*;
import jemu.core.device.Computer;
import jemu.core.device.memory.Memory;
import jemu.ui.*;
/** Acorn Risc PC 700: ARM710, 32 MiB DRAM, 2 MiB VRAM, IOMD and VIDC20. */
public final class RiscPC extends Computer {
    private final ARM710 cpu = new ARM710();
    private final RiscPCMemory memory = new RiscPCMemory();
    private final RiscPCInput input = new RiscPCInput(memory.iomd);
    private final RiscPCMouse mouse = new RiscPCMouse(input);
    private int frame;
    private long hardwareTicks;
    private boolean previousPresentationSkipped;
    private final RiscPCFramePacer framePacer = new RiscPCFramePacer();
    private final java.util.concurrent.atomic.AtomicBoolean pacingResetRequested =
            new java.util.concurrent.atomic.AtomicBoolean(true);
    private jemu.core.device.sound.SoundPlayer player;

    public RiscPC(String name) {
        super(name);
        setBasePath("riscpc");
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        cpu.setCycleDivide(20);
    }

    public Processor getProcessor() {
        return cpu;
    }

    public Memory getMemory() {
        return memory;
    }

    public jemu.util.diss.Disassembler getDisassembler() {
        return new jemu.util.diss.ARM710Disassembler();
    }

    public void initialise() {
        memory.loadROM(getRom(romPath + "riscos371.rom"));
        memory.iomd.rtc.setDesktopAutoboot(Settings.getBoolean("EXTRAS_RISCPC_AUTOBOOT", true));
        memory.iomd.rtc.setScreenProfile(getScreenProfile());
        memory.iomd.rtc.setSound16Bit(isSound16Bit());
        restoreMedia();
        if (player == null && !java.awt.GraphicsEnvironment.isHeadless()) {
            player = new RiscPCSoundPlayer();
            memory.sound.setPlayer(player);
            player.play();
        }
        super.initialise();
    }
    /** Restore media before the ROM probes IDE; a missing image must not prevent boot. */
    private void restoreMedia() {
        String disk = Settings.get("EXTRAS_RISCPC_HDD", "");
        if (!disk.isEmpty())
            try {
                memory.storage.mountDisk(disk);
                memory.iomd.rtc.setIDEDiskPresent(true);
            } catch (java.io.IOException e) {
                System.err.println("Risc PC HDD: " + e.getMessage());
            }
        String cd = Settings.get("EXTRAS_RISCPC_CDROM", "");
        if (!cd.isEmpty())
            try {
                memory.storage.mountCD(cd);
            } catch (java.io.IOException e) {
                System.err.println("Risc PC CD-ROM: " + e.getMessage());
            }
    }

    public void reset() {
        boolean resume = running;
        stop();
        input.releaseHostInput();
        memory.reset();
        cpu.reset();
        frame = 0;
        hardwareTicks = 0;
        previousPresentationSkipped = false;
        mouse.reset();
        resync();
        if (resume) start();
    }

    public void resync() {
        pacingResetRequested.set(true);
        if (player != null) player.resync();
    }

    public void start() {
        pacingResetRequested.set(true);
        if (player != null) player.play();
        super.start();
    }

    public void stop() {
        super.stop();
        if (player != null) player.stop();
    }

    protected void syncProcessor() {
        long cycles = hardwareTicks * 20, now = System.nanoTime();
        if (pacingResetRequested.getAndSet(false)) framePacer.reset(cycles, now);
        long wait = framePacer.remaining(cycles, now);
        setFrameSkip(useFrameskip && wait < -10000000L ? 1 : 0);
        while (wait > 0) {
            if (Thread.currentThread().isInterrupted()) return;
            java.util.concurrent.locks.LockSupport.parkNanos(Math.min(wait, 2000000L));
            wait = framePacer.remaining(cycles, System.nanoTime());
        }
    }
    /** One 2 MHz IOMD tick; ARM710 calls this once every 20 ARM clocks. */
    public void cycle() {
        hardwareTicks++;
        memory.iomd.tick();
        cpu.interruptPending = memory.iomd.interrupts();
        if (++frame >= 40000) {
            frame = 0;
            memory.iomd.vsync();
            boolean skipped = useFrameskip && frameSkip != 0 && !previousPresentationSkipped;
            previousPresentationSkipped = skipped;
            if (!skipped) memory.video.render();
            if (display != null) {
                if (!skipped) display.updateImage(false);
                syncProcessor();
            }
        }
    }

    public void updateDisplay(boolean wait) {
        if (display != null) display.updateImage(wait);
    }

    public void setDisplay(Display value) {
        super.setDisplay(value);
        if (value != null) memory.video.setDisplay(value);
        mouse.setDisplay(value);
    }

    public Dimension getDisplaySize(boolean large) {
        return memory.video.getDisplaySize();
    }

    public Dimension getDisplayScale(boolean large) {
        return memory.video.getDisplayScale();
    }

    public void keyPressed(KeyEvent e) {
        input.event(e.getKeyCode(), false);
    }

    public void keyReleased(KeyEvent e) {
        input.event(e.getKeyCode(), true);
    }

    public void displayLostFocus() {
        mouse.focusLost(null);
        input.releaseHostInput();
    }

    public void dispose() {
        stop();
        mouse.dispose();
        memory.storage.close();
        for (int d = 0; d < 2; d++)
            try {
                memory.floppy.eject(d);
            } catch (java.io.IOException e) {
                System.err.println("Risc PC floppy save: " + e.getMessage());
            }
        super.dispose();
        if (player != null) {
            player.dispose();
            player = null;
            memory.sound.setPlayer(null);
        }
    }

    public void setPalette(int index) {}

    public int getBorderColor() {
        return 0;
    }

    public boolean isDesktopAutoboot() {
        return memory.iomd.rtc.isDesktopAutoboot();
    }

    public void setDesktopAutoboot(boolean enabled) {
        Settings.setBoolean("EXTRAS_RISCPC_AUTOBOOT", enabled);
        memory.iomd.rtc.setDesktopAutoboot(enabled);
        reset();
    }
    /** Old direct-DMA trackers (including Simon's 1994 player) require the original DAC. */
    public boolean isSound16Bit() {
        return Settings.getBoolean("EXTRAS_RISCPC_SOUND16", false);
    }

    public void setSound16Bit(boolean enabled) {
        Settings.setBoolean("EXTRAS_RISCPC_SOUND16", enabled);
        memory.iomd.rtc.setSound16Bit(enabled);
        reset();
    }

    public int getScreenProfile() {
        return Settings.getInt("EXTRAS_RISCPC_SCREEN", 0);
    }

    public void setScreenProfile(int profile) {
        if (profile < 0 || profile > 2) throw new IllegalArgumentException("Screen profile");
        Settings.set("EXTRAS_RISCPC_SCREEN", Integer.toString(profile));
        memory.iomd.rtc.setScreenProfile(profile);
        reset();
    }

    public void mountHardDisk(String name) throws java.io.IOException {
        boolean resume = running;
        stop();
        try {
            memory.storage.mountDisk(name);
            Settings.set(
                    "EXTRAS_RISCPC_HDD", Paths.get(name).toAbsolutePath().normalize().toString());
            memory.iomd.rtc.setIDEDiskPresent(true);
            reset();
            notifyDriveIndicatorsChanged();
        } finally {
            if (resume) start();
        }
    }

    public void ejectHardDisk() {
        boolean resume = running;
        stop();
        try {
            memory.storage.ejectDisk();
            Settings.set("EXTRAS_RISCPC_HDD", "");
            memory.iomd.rtc.setIDEDiskPresent(false);
            reset();
            notifyDriveIndicatorsChanged();
        } finally {
            if (resume) start();
        }
    }

    public void mountCDROM(String name) throws java.io.IOException {
        boolean resume = running;
        stop();
        try {
            memory.storage.mountCD(name);
            Settings.set("EXTRAS_RISCPC_CDROM", memory.storage.cdPath());
            notifyDriveIndicatorsChanged();
        } finally {
            if (resume) start();
        }
    }

    public void ejectCDROM() {
        boolean resume = running;
        stop();
        try {
            memory.storage.ejectCD();
            Settings.set("EXTRAS_RISCPC_CDROM", "");
            notifyDriveIndicatorsChanged();
        } finally {
            if (resume) start();
        }
    }

    public void mountFloppy(int drive, String name) throws java.io.IOException {
        boolean resume = running;
        stop();
        try {
            memory.floppy.mount(drive, name);
            notifyDriveIndicatorsChanged();
        } finally {
            if (resume) start();
        }
    }

    public void ejectFloppy(int drive) throws java.io.IOException {
        boolean resume = running;
        stop();
        try {
            memory.floppy.eject(drive);
            notifyDriveIndicatorsChanged();
        } finally {
            if (resume) start();
        }
    }

    public jemu.core.device.storage.floppy.Drive[] getFloppyDrives() {
        return memory.floppy.drives;
    }

    public jemu.core.device.storage.floppy.Drive[] getActivityDrives() {
        return new jemu.core.device.storage.floppy.Drive[] {
            memory.floppy.drives[0],
            memory.floppy.drives[1],
            memory.storage.hddLED,
            memory.storage.cdLED
        };
    }

    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".rom")) {
            memory.loadROM(Files.readAllBytes(Paths.get(name)));
            reset();
        } else if (lower.endsWith(".iso") || lower.endsWith(".cue")) {
            mountCDROM(name);
        } else if (lower.endsWith(".bin")) {
            Path cue = Paths.get(name.substring(0, name.length() - 4) + ".cue");
            if (!Files.isRegularFile(cue))
                throw new java.io.IOException("Open the matching CUE sheet for a raw BIN CD");
            mountCDROM(cue.toString());
        } else if (Files.size(Paths.get(name)) >= 2097152) mountHardDisk(name);
        else mountFloppy(0, name);
    }
}
