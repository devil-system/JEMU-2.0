/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Acorn A3000 with selectable RISC OS 2.00 and 3.11 ROM configurations.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.archimedes;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.nio.file.Files;
import java.nio.file.Paths;
import jemu.core.cpu.ARM2;
import jemu.core.cpu.Processor;
import jemu.core.device.Computer;
import jemu.core.device.memory.Memory;
import jemu.ui.Display;
import jemu.util.diss.ARM2Disassembler;

/** Acorn A3000 with selectable RISC OS 2.00 and 3.11 ROM configurations. */
public final class Archimedes extends Computer {

    private final ARM2 cpu = new ARM2();
    private final ArchimedesMemory memory = new ArchimedesMemory(4);
    private int frame;
    private int romVersion = 200;
    private final ArchimedesMouse mouse = new ArchimedesMouse(memory.ioc.keys);
    private jemu.core.device.sound.SoundPlayer player;
    private static final boolean TRACE_MEDIA = Boolean.getBoolean("jemu.archimedes.traceMedia");
    private volatile int mediaTraceFrames;

    private void traceMedia(String event) {
        if (TRACE_MEDIA) {
            System.out.println(
                    "A3000 "
                            + event
                            + " "
                            + cpu.getState()
                            + " IRQB="
                            + Integer.toHexString(memory.ioc.read(0x20))
                            + " mask="
                            + Integer.toHexString(memory.ioc.read(0x28))
                            + " FIQ="
                            + Integer.toHexString(memory.ioc.read(0x30))
                            + " "
                            + memory.floppy.diagnostic());
            System.out.flush();
        }
    }

    public Archimedes(String name) {
        super(name);
        setBasePath("archimedes");
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
    }

    public jemu.util.diss.Disassembler getDisassembler() {
        return new ARM2Disassembler();
    }

    public Processor getProcessor() {
        return cpu;
    }

    public Memory getMemory() {
        return memory;
    }

    public void initialise() {
        memory.joystick.configure(
                Math.max(0, Math.min(2, jemu.ui.Settings.getInt("EXTRAS_ARCHIMEDES_JOYSTICK", 0))));
        int configured = jemu.ui.Settings.getInt("EXTRAS_ARCHIMEDES_ROM", 200);
        romVersion = configured == 311 ? 311 : 200;
        memory.loadROM(getRom(romPath + "riscos" + romVersion + ".rom"));
        memory.cdrom.setROM(getRom(romPath + "ultimatecdrom.rom"));
        String cd = jemu.ui.Settings.get("EXTRAS_ARCHIMEDES_CDROM", "");
        if (!cd.isEmpty())
            try {
                memory.cdrom.mount(cd);
            } catch (java.io.IOException e) {
                System.err.println("Archimedes CD-ROM: " + e.getMessage());
            }
        String disk = jemu.ui.Settings.get("EXTRAS_ARCHIMEDES_HDD", "");
        if (!disk.isEmpty())
            try {
                memory.hardDisk.mount(disk);
            } catch (java.io.IOException e) {
                System.err.println("Archimedes HDD: " + e.getMessage());
            }
        if (player == null) {
            player = new jemu.core.device.sound.JavaSound16();
            memory.sound.setPlayer(player);
            setTimer(player);
            player.play();
        }
        super.initialise();
    }

    public int getJoystickPort() {
        return memory.joystick.getPort();
    }

    public void setJoystickPort(int port) {
        memory.joystick.configure(port);
        jemu.ui.Settings.set("EXTRAS_ARCHIMEDES_JOYSTICK", Integer.toString(port));
    }

    public String getCDROMPath() {
        return memory.cdrom.getPath();
    }

    public void mountCDROM(String path) throws java.io.IOException {
        if (romVersion != 311)
            throw new java.io.IOException(
                    "HCCS CD-ROM requires RISC OS 3.11; select that ROM in Extras first.");
        boolean resume = running;
        stop();
        try {
            memory.cdrom.mount(path);
            jemu.ui.Settings.set("EXTRAS_ARCHIMEDES_CDROM", memory.cdrom.getPath());
            notifyDriveIndicatorsChanged();
        } finally {
            if (resume) start();
        }
    }

    public void ejectCDROM() {
        boolean resume = running;
        stop();
        try {
            memory.cdrom.eject();
            jemu.ui.Settings.set("EXTRAS_ARCHIMEDES_CDROM", "");
            notifyDriveIndicatorsChanged();
        } finally {
            if (resume) start();
        }
    }

    public String getHardDiskPath() {
        return memory.hardDisk.getPath();
    }

    public void mountHardDisk(String path) throws java.io.IOException {
        boolean resume = running;
        stop();
        try {
            memory.hardDisk.mount(path);
            jemu.ui.Settings.set("EXTRAS_ARCHIMEDES_HDD", memory.hardDisk.getPath());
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
            memory.hardDisk.close();
            jemu.ui.Settings.set("EXTRAS_ARCHIMEDES_HDD", "");
            reset();
            notifyDriveIndicatorsChanged();
        } finally {
            if (resume) start();
        }
    }

    public boolean isDesktopAutoboot() {
        return jemu.ui.Settings.getBoolean("EXTRAS_ARCHIMEDES_AUTOBOOT_" + romVersion, true);
    }

    public void setDesktopAutoboot(boolean enabled) {
        jemu.ui.Settings.setBoolean("EXTRAS_ARCHIMEDES_AUTOBOOT_" + romVersion, enabled);
        reset();
    }

    public int getROMVersion() {
        return romVersion;
    }

    /** Switches the bundled ROM and restarts the machine; mounted discs stay inserted. */
    public void setROMVersion(int version) {
        if (version != 200 && version != 311) throw new IllegalArgumentException("RISC OS version");
        byte[] bytes = getRom(romPath + "riscos" + version + ".rom");
        boolean resume = running;
        stop();
        try {
            memory.loadROM(bytes);
            romVersion = version;
            reset();
        } finally {
            if (resume) start();
        }
    }

    public void reset() {
        boolean resume = running;
        stop();
        memory.cdrom.setAvailable(romVersion == 311);
        memory.ioc.rtc.setHardDiskPresent(memory.hardDisk.present());
        memory.ioc.rtc.setDesktopAutoboot(isDesktopAutoboot());
        memory.reset();
        cpu.reset();
        frame = 0;
        mouse.reset();
        resync();
        if (resume) {
            start();
        }
    }

    public void resync() {
        if (player != null) {
            player.resync();
        }
        startCycles = cpu.getCycles();
        startTime = System.currentTimeMillis();
    }

    public void updateDisplay(boolean wait) {
        if (display != null) {
            display.updateImage(wait);
        }
    }

    public void cycle() {
        memory.cdrom.tick();
        memory.hardDisk.tick();
        memory.sound.tick();
        memory.floppy.tick();
        memory.ioc.tick();
        memory.video.beam(frame);
        cpu.interruptPending = memory.ioc.interrupts();
        if (++frame >= 160000) {
            frame = 0;
            if (TRACE_MEDIA && mediaTraceFrames > 0 && --mediaTraceFrames == 0)
                traceMedia("two seconds after Space");
            memory.ioc.vsync();
            memory.video.render();
            memory.video.beam(0);
            updateDisplay(false);
            syncProcessor();
        }
    }

    public void setDisplay(Display value) {
        if (display != null) display.removeFocusListener(memory.joystick);
        super.setDisplay(value);
        if (value != null) value.addFocusListener(memory.joystick);
        memory.video.setDisplay(value);
        mouse.setDisplay(value);
    }

    public void displayLostFocus() {
        memory.joystick.reset();
        mouse.focusLost(null);
    }

    public void dispose() {
        if (display != null) display.removeFocusListener(memory.joystick);
        memory.joystick.reset();
        mouse.dispose();
        memory.cdrom.eject();
        memory.hardDisk.close();
        super.dispose();
        if (player != null) {
            player.dispose();
            player = null;
        }
    }

    public Dimension getDisplaySize(boolean large) {
        return memory.video.getDisplaySize();
    }

    public Dimension getDisplayScale(boolean large) {
        return Display.SCALE_1;
    }

    public void setPalette(int index) {}

    public int getBorderColor() {
        return memory.video.palette(16);
    }

    public void keyPressed(KeyEvent e) {
        if (TRACE_MEDIA && e.getKeyCode() == KeyEvent.VK_SPACE) {
            traceMedia("Space DOWN");
            mediaTraceFrames = 100;
        }
        if (!memory.joystick.event(e, false)) memory.ioc.keys.event(e.getKeyCode(), false);
    }

    public void keyReleased(KeyEvent e) {
        if (TRACE_MEDIA && e.getKeyCode() == KeyEvent.VK_SPACE) traceMedia("Space UP");
        if (!memory.joystick.event(e, true)) memory.ioc.keys.event(e.getKeyCode(), true);
    }

    @Override
    public jemu.core.device.storage.floppy.Drive[] getActivityDrives() {
        java.util.List<jemu.core.device.storage.floppy.Drive> drives = new java.util.ArrayList<>();
        java.util.Collections.addAll(drives, memory.floppy.drives);
        if (memory.hardDisk.present()) drives.add(memory.hardDisk.activity);
        if (memory.cdrom.enabled()) drives.add(memory.cdrom.activity);
        return drives.toArray(new jemu.core.device.storage.floppy.Drive[drives.size()]);
    }

    public jemu.core.device.storage.floppy.Drive[] getFloppyDrives() {
        return memory.floppy.drives;
    }

    public void ejectFloppy(int slot) throws java.io.IOException {
        if (slot < 0 || slot >= memory.floppy.drives.length)
            throw new java.io.IOException("Invalid floppy slot: " + slot);
        memory.floppy.insert(slot, null);
        notifyDriveIndicatorsChanged();
    }

    public void mountFloppy(int slot, String path) throws java.io.IOException {
        if (slot < 0 || slot >= memory.floppy.drives.length)
            throw new java.io.IOException("Invalid floppy slot: " + slot);
        memory.floppy.insert(
                slot,
                new ArchimedesDiscImage(
                        path, java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(path))));
        notifyDriveIndicatorsChanged();
    }

    public void loadFileImpl(int type, String name) throws Exception {
        String media = name.toLowerCase(java.util.Locale.ROOT);
        if (media.endsWith(".cue") || media.endsWith(".iso") || media.endsWith(".bin")) {
            mountCDROM(name);
            return;
        }
        if (Files.size(Paths.get(name)) > 2097152) {
            mountHardDisk(name);
            return;
        }
        byte[] bytes = Files.readAllBytes(Paths.get(name));
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".rom")) {
            boolean resume = running;
            stop();
            memory.loadROM(bytes);
            romVersion = bytes.length == 0x200000 ? 311 : 200;
            reset();
            if (resume) {
                start();
            }
            return;
        }
        if (!lower.endsWith(".adf") && !lower.endsWith(".adl") && !lower.endsWith(".img")) {
            throw new IllegalArgumentException("Use a raw ADFS .adf/.adl or DOS .img floppy image");
        }
        memory.floppy.insert(0, new ArchimedesDiscImage(name, bytes));
        traceMedia("insert " + Paths.get(name).toAbsolutePath());
        notifyDriveIndicatorsChanged();
    }
}
