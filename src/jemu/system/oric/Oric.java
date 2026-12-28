/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulation of the Oric-1 / Oric Atmos, integrated into JEMU.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.oric;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import jemu.core.cpu.MC6502;
import jemu.core.device.Computer;
import jemu.core.device.memory.Memory;
import jemu.core.device.sound.AY_3_8910;
import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.storage.floppy.Samples;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.Diss6502;

/**
 * Emulation of the Oric-1 / Oric Atmos, integrated into JEMU.
 *
 * <p>The machine is a 1 MHz MOS 6502 with a 64 K address space, an HCS10017 ULA video chip, a 6522
 * VIA for keyboard/timers, an AY-3-8912 sound chip and a Microdisc WD1793 floppy controller. The
 * CPU core, the AY-3-8910 PSG, the display and the sound pipeline are all JEMU components; the
 * Oric-specific memory map, ULA, VIA, keyboard and tape logic live in this package.
 *
 * <p>Two ROMs are required for a booting machine:
 *
 * <ul>
 *   <li><code>system/oric/rom/basic11.rom</code> (16 K, Oric Atmos BASIC 1.1)
 *   <li><code>system/oric/rom/basic10.rom</code> (16 K, Oric-1 BASIC 1.0)
 * </ul>
 *
 * <p>The Microdisc ROM (8 K) is optional. If a ROM is missing the machine still starts with RAM
 * only and reports the situation in the console.
 */
public class Oric extends Computer {

    protected static final Dimension FULL_DISPLAY_SIZE =
            new Dimension(OricUla.DISPLAY_WIDTH, OricUla.DISPLAY_HEIGHT);
    protected static final int CYCLES_PER_SECOND = 1000000;
    protected static final int AUDIO_TEST = 0x40000000;

    protected MC6502 cpu = (MC6502) addDevice(new MC6502(CYCLES_PER_SECOND));
    protected OricMemory memory = new OricMemory();
    protected OricUla ula = new OricUla();
    protected OricVia via;
    protected OricKeyboard keyboard = new OricKeyboard();
    protected OricTape tape;
    protected OricDisk disk = new OricDisk();
    protected boolean diskPresent;
    protected AY_3_8910 psg = (AY_3_8910) addDevice(new AY_3_8910());

    protected int audioAdd = psg.getSoundPlayer().getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND);
    protected int audioCount = 0;
    protected long cycles = 0;

    protected OricMachineType machineType = OricMachineType.PAL;
    protected boolean isWarp = false;

    private String romFileName = "basic11.rom"; // Oric Atmos default

    public Oric(String name) {
        super(name);
        setBasePath("oric");

        if (name.toLowerCase().contains("oric1")
                || name.toLowerCase().contains("oric-1")
                || name.toLowerCase().contains("basic10")) {
            machineType = OricMachineType.PAL;
            romFileName = "basic10.rom";
        } else if (name.toLowerCase().contains("ntsc")) {
            machineType = OricMachineType.NTSC;
        }

        via = new OricVia(cpu, keyboard, psg);
        addDevice(via, "VIA");
        addDevice(ula, "ULA");

        memory.setVia(via);
        memory.setDisk(disk);
        disk.setCpu(cpu);
        disk.setMemory(memory);
        ula.setMemory(memory.getData());

        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);

        tape = new OricTape(cpu, memory);

        setTimer(psg.getSoundPlayer());
    }

    // ------------------------------------------------------------------
    // ROM loading
    // ------------------------------------------------------------------
    @Override
    public void initialise() {
        byte[] basic = loadRomBytes(romFileName);
        if (basic != null && basic.length >= 0x4000) {
            memory.setBasicRom(basic);
        } else {
            System.out.println(
                    "Oric: BASIC ROM '"
                            + romFileName
                            + "' not found - "
                            + "place it in system/oric/rom/. RAM-only boot.");
        }
        byte[] micro = loadRomBytes("microdisc.rom");
        if (micro == null) {
            micro = loadRomBytes("microdis.rom");
        }
        if (micro != null && micro.length >= 0x2000) {
            memory.setMicrodiscRom(micro);
            System.out.println("Oric: microdisc ROM loaded (" + micro.length + " bytes)");
        }
        psg.setClockSpeed(CYCLES_PER_SECOND);
        setTimer(psg.getSoundPlayer());
        super.initialise();
        psg.getSoundPlayer().play();
        //        display.setScaledDisplay(true);
        //        display.setUseFakeBorder(true);
    }

    /** Looks for a ROM in the jemu rom directory and a few other common spots. */
    private byte[] loadRomBytes(String fileName) {
        String[] candidates = {
            romPath + fileName,
            "jemu/" + romPath + fileName,
            romPath + fileName.replace(".rom", ".ROM"),
            "system/oric/rom/" + fileName,
            File.separator
                    + "home"
                    + File.separator
                    + "user"
                    + File.separator
                    + "jemu"
                    + File.separator
                    + "jemu"
                    + File.separator
                    + romPath
                    + fileName
        };
        for (String candidate : candidates) {
            try {
                File f = new File(candidate.replace('/', File.separatorChar));
                if (f.isFile()) {
                    return readFile(f);
                }
                InputStream is = jemu.util.RomFiles.open(candidate.replace('\\', '/'));
                if (is != null) {
                    try {
                        return readStream(is);
                    } finally {
                        is.close();
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private byte[] readFile(File f) throws Exception {
        try (InputStream is = new FileInputStream(f)) {
            return readStream(is);
        }
    }

    private byte[] readStream(InputStream is) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    // ------------------------------------------------------------------
    // CPU / device loop
    // ------------------------------------------------------------------
    @Override
    public void reset() {
        // Computer.reset() restarts a previously running CPU immediately after
        // resetting only that CPU.  An Oric reset has more work to do (VIA,
        // FDC, AY and, crucially, the ROM overlay), so using super.reset() here
        // lets the CPU execute briefly with the old device state and reset
        // vector.  Stop once, complete the whole machine reset atomically, and
        // resume only when every component is consistent again.
        boolean resume = running || action == RUN;
        stop();
        try {
            Samples.stopAll();
            audioCount = 0;
            psg.reset();
            psg.getSoundPlayer().resync();
            via.reset();
            disk.reset();

            // Do not trust a cached media flag: F11/Eject may have changed the
            // Drive directly.  The reset vector must be fetched from the ROM
            // belonging to the image that is actually mounted.
            diskPresent = disk.isReady();
            memory.setBasicRomDisabled(diskPresent);
            memory.setDiskRomEnabled(diskPresent);
            cpu.reset();
            ula.setMemory(memory.getData());
        } finally {
            if (resume) {
                start();
            }
        }
    }

    @Override
    public void dispose() {
        super.dispose();
        disk.reset();
        psg.getSoundPlayer().dispose();
    }

    @Override
    public Disassembler getDisassembler() {
        return new Diss6502();
    }

    @Override
    public void cycle() {
        cycles++;
        boolean frameComplete = ula.emulateCycle();
        via.emulateCycle();
        disk.emulateCycle();
        if ((audioCount += audioAdd) >= AUDIO_TEST) {
            psg.cycle();
            psg.writeAudio();
            audioCount -= AUDIO_TEST;
        } else {
            psg.cycle();
        }
        if (frameComplete) {
            updateDisplay(true);
            if (!isWarp) {
                syncProcessor();
            }
        }
    }

    @Override
    public void updateDisplay(boolean wait) {
        if (display == null) {
            return;
        }
        int[] pixels = display.getPixels();
        int[] frame = ula.getFrame();
        if (pixels != null && frame != null && pixels.length >= frame.length) {
            System.arraycopy(frame, 0, pixels, 0, frame.length);
        }
        display.setBorderColor(getBorderColor());
        display.updateImage(wait);
    }

    // ------------------------------------------------------------------
    // Computer abstract members
    // ------------------------------------------------------------------
    @Override
    public MC6502 getProcessor() {
        return cpu;
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    @Override
    public void setPalette(int index) {}

    @Override
    public int getBorderColor() {
        return 0;
    }

    @Override
    public void keyPressed(KeyEvent e) {
        keyboard.keyPressed(e.getKeyCode());
        if (e.getKeyCode() == KeyEvent.VK_F11) {
            disk.Eject();
            diskPresent = false;
        }
        // F12 is handled centrally by Computer.processKeyEvent().  Handling it
        // here as well would perform two complete resets for one key press.
    }

    @Override
    public void keyReleased(KeyEvent e) {
        keyboard.keyReleased(e.getKeyCode());
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return FULL_DISPLAY_SIZE;
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    // ------------------------------------------------------------------
    // File loading (.TAP tape / .DSK disk)
    // ------------------------------------------------------------------
    @Override
    public void loadFileImpl(int type, String name) {
        try {
            String lower = name.toLowerCase();
            byte[] data = readFile(new File(name));
            if (data == null) {
                data = readFile(new File(getFilePath() + name));
            }
            if (data == null) {
                System.out.println("Oric: cannot read file " + name);
                return;
            }
            if (lower.endsWith(".tap")) {
                System.out.println("Oric: loading tape " + name + " (" + data.length + " bytes)");
                disk.Eject();
                diskPresent = false;
                memory.resetRamToPowerOnPattern();
                tape.loadTape(data);
                reset(); // new media is a cold boot; F12 remains a warm reset
            } else if (lower.endsWith(".dsk")) {
                disk.Eject();
                System.out.println(
                        "Oric: loading Microdisc disk " + name + " (" + data.length + " bytes)");
                memory.resetRamToPowerOnPattern();
                disk.insertDisk(new File(name).getName(), data);
                diskPresent = true;
                reset(); // re-boot so the Microdisc ROM (and its reset vector) is used
            } else {
                System.out.println("Oric: unknown file type: " + name);
            }
        } catch (Exception ex) {
            ex.printStackTrace();
        }
    }

    @Override
    public List<jemu.core.device.FileDescriptor> getFiles() {
        // Scan only the user-facing "file/" directory (not "rom/", which holds
        // the system ROMs).  Only loadable software (.tap / .dsk) is offered.
        List<jemu.core.device.FileDescriptor> result =
                new ArrayList<jemu.core.device.FileDescriptor>();
        String base = getFilePath();
        if (base != null) {
            addDirectoryFiles(result, base);
        }
        // The base class (getFileInfo, refreshFiles, ...) iterates the "files"
        // field, so it must be populated here too - not just the returned list.
        files = result;
        return result;
    }

    @Override
    public Drive[] getFloppyDrives() {
        return new Drive[] {disk};
    }

    private void addDirectoryFiles(List<jemu.core.device.FileDescriptor> target, String dir) {
        File folder = new File(dir.replace('/', File.separatorChar));
        if (!folder.isDirectory()) {
            return;
        }
        File[] files = folder.listFiles();
        if (files == null) {
            return;
        }
        Arrays.sort(
                files,
                new Comparator<File>() {
                    public int compare(File a, File b) {
                        return a.getName().compareToIgnoreCase(b.getName());
                    }
                });
        for (File f : files) {
            if (!f.isFile()) {
                continue;
            }
            String name = f.getName();
            String lower = name.toLowerCase();
            boolean isDisk = lower.endsWith(".dsk");
            if (!lower.endsWith(".tap") && !isDisk) {
                continue;
            }
            int dot = name.lastIndexOf('.');
            String baseName = (dot != -1) ? name.substring(0, dot) : name;
            String ext = (dot != -1) ? name.substring(dot + 1).toLowerCase() : "";
            // Human-readable description, matching the base mechanism's style.
            String description =
                    baseName.replace(',', ' ').trim() + (ext.isEmpty() ? "" : " [" + ext + "]");
            String instructions = isDisk ? "Oric Microdisc disk image" : "Oric tape file";
            target.add(new jemu.core.device.FileDescriptor(description, name, instructions));
        }
    }

    public OricMachineType getOricMachineType() {
        return machineType;
    }

    public OricUla getUla() {
        return ula;
    }

    public OricVia getVia() {
        return via;
    }

    public OricKeyboard getKeyboard() {
        return keyboard;
    }

    public OricTape getTape() {
        return tape;
    }

    public OricDisk getDisk() {
        return disk;
    }

    /** Convenience for tests / tools: drive the ULA through a full frame. */
    public boolean advanceFrame() {
        boolean done = false;
        for (int i = 0; i < 40000 && !done; i++) {
            done = ula.emulateCycle();
        }
        return done;
    }

    @Override
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return new jemu.core.device.tape.TapeDeck(this, () -> getTape().isLoaded(), "tap")
                .transport(null, null, () -> getTape().rewind(), () -> getTape().eject())
                .progress(() -> getTape().getProgress())
                .status(() -> "ROM-controlled instant cassette reader; use CLOAD");
    }
}
