/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Amiga hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;
import jemu.core.cpu.Processor;
import jemu.core.device.Computer;
import jemu.core.device.memory.Memory;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.storage.floppy.Drive;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.Diss68000;

public class Amiga500 extends Computer implements AmigaMachine {

    protected static final boolean DEBUG_STATE = false;
    public static final int CPU_CLOCK = 7_093_790;
    public static final int AUDIO_TEST = 0x40000000;
    public static final int DISPLAY_WIDTH = Denise.OUT_WIDTH;
    public static final int DISPLAY_HEIGHT = Denise.OUT_HEIGHT;

    private static final int PAL_LINES = 313;
    private static final int CPU_CYCLES_PER_LINE = 454;
    private static final int CIA_DIVIDER = 10;
    private static final int DEFAULT_SLOW_RAM = 512 * 1024;

    public int NUM_FLOPPY_DRIVES = 4;

    private final AmigaCpu cpu;
    private final Gary gary;
    private final AmigaChipset chipset;
    private final CIA8520 ciaA;
    private final CIA8520 ciaB;
    private AmigaFloppyDrive[] floppies;
    private Drive[] floppyDrives;
    private final AmigaMouse mouse;
    private final AmigaJoystick joystick;
    private final AmigaKeyboard keyboard;
    private final AmigaInputReplay inputReplay;
    private final AmigaRenderer renderer;
    private final Disassembler disassembler = new Diss68000();

    private long cyclesInLine;
    private int scanline;
    private int ciaDivider;
    private int hdfNativeTrapCount;
    private final List<int[]> pendingHdfBootNodes = new ArrayList<>();
    private int hdfExpansionBase;
    private int hdfConfigDev;
    private boolean hdfBootNodesBuilt;

    public Amiga500(String name) {
        super(name);
        setBasePath("a500");
        setRomBasePath("amiga");
        NUM_FLOPPY_DRIVES =
                name.toLowerCase().contains("4") ? 4 : name.toLowerCase().contains("2") ? 2 : 1;

        floppies = new AmigaFloppyDrive[NUM_FLOPPY_DRIVES];
        floppyDrives = new Drive[NUM_FLOPPY_DRIVES];
        for (int i = 0; i < NUM_FLOPPY_DRIVES; i++) {
            floppies[i] = new AmigaFloppyDrive(i);
            floppyDrives[i] = floppies[i];
        }

        gary = new Gary(this);
        // Keep the extended 2 MB Chip RAM configuration, but also expose the
        // classic A500 trapdoor expansion.  A number of original loaders use
        // $C00000 as their unpack area and choose invalid fallback addresses
        // when no Ranger/Slow RAM is present (Hollywood Poker Pro QTX is one).
        configureRam(
                Gary.CHIP_RAM[Gary.MAX_CHIP_RAM],
                Gary.SLOW_RAM[Gary.MAX_SLOW_RAM],
                Gary.FAST_RAM[Gary.MAX_FAST_RAM]);
        chipset = new AmigaChipset(this, floppies);
        ciaA = new CIA8520(this, true);
        ciaB = new CIA8520(this, false);
        mouse = new AmigaMouse();
        joystick = new AmigaJoystick();
        keyboard = new AmigaKeyboard(ciaA);
        inputReplay = new AmigaInputReplay(this);
        cpu = new AmigaCpu(this, gary, CPU_CLOCK);

        ciaA.setMouse(mouse);
        ciaA.setJoystick(joystick);
        ciaA.setKeyboard(keyboard);
        ciaA.setFloppyDrives(floppies);
        ciaB.setFloppyDrives(floppies);

        chipset.setMouse(mouse);
        chipset.setJoystick(joystick);

        renderer = new AmigaRenderer(chipset);

        cpu.setMemoryDevice(gary);
        cpu.setCycleDevice(this);
        cpu.setInterruptDevice(this);

        addDevice(chipset, "OCS/ECS");
        addDevice(renderer, "Video");
    }

    public Denise getDenise() {
        return chipset.getDenise();
    }

    public Paula getPaula() {
        return chipset.getPaula();
    }

    public void configureRam(int chip, int slow, int fast) {
        gary.configureRam(chip, slow, fast);
    }

    public int getDriveCount() {
        return floppies.length;
    }

    public void setDriveCount(int count) {
        if (count < 1 || count > 4) throw new IllegalArgumentException("1..4 floppy drives");
        AmigaFloppyDrive[] next = new AmigaFloppyDrive[count];
        for (int i = 0; i < count; i++)
            next[i] = i < floppies.length ? floppies[i] : new AmigaFloppyDrive(i);
        floppies = next;
        floppyDrives = java.util.Arrays.copyOf(next, count, Drive[].class);
        NUM_FLOPPY_DRIVES = count;
        ciaA.setFloppyDrives(next);
        ciaB.setFloppyDrives(next);
        chipset.setFloppyDrives(next);
        reset();
    }

    public int getChipRamSize() {
        return gary.getChipRamSize();
    }

    public int getSlowRamSize() {
        return gary.getSlowRamSize();
    }

    public int getFastRamSize() {
        return gary.getFastRamSize();
    }

    public int getFastRamBase() {
        return gary.getFastRamBase();
    }

    @Override
    public void initialise() {
        byte[] kick = null;
        String loadedRom = null;
        for (String romName : kickstartCandidates()) {
            if (!hasRom(romPath + romName)) {
                continue;
            }
            // Missing optional candidates were skipped above. A present but invalid
            // image (e.g. missing Cloanto key) must report its actual load error.
            kick = getRom(romPath + romName);
            if (kick != null && kick.length > 0) {
                loadedRom = romName;
                break;
            }
        }
        if (kick == null || kick.length == 0) {
            throw new RuntimeException("No Kickstart ROM found in: " + romPath);
        }

        System.out.println(
                "["
                        + getModelName()
                        + "] Kickstart: "
                        + loadedRom
                        + " ("
                        + kick.length
                        + " bytes)");
        gary.setKickstart(kick);
        if (!java.awt.GraphicsEnvironment.isHeadless()) {
            restoreHardfileMounts();
        }
        updateHardfileBootRom();

        SoundPlayer sp = chipset.getSoundPlayer();
        if (sp != null) {
            setTimer(sp);
            chipset.startAudio();
        }

        if (display != null) {
            display.setShowFPS(false);
            display.showMessage(
                    10,
                    10,
                    "[Amiga 500] (Early Alpha)\n"
                            + "           \n"
                            + "           F11             - Joystick mode:\n"
                            + "           ----------------------\n\n"
                            + "           - Opt. 1: Number-Pad (Default)\n"
                            + "           - Opt. 2: Cursor-Keys + Ctrl\n"
                            + "           - Opt. 3: Off\n\n"
                            + "           CTRL+F5         - Quick Save State\n"
                            + "           CTRL+F9         - Quick Load State\n"
                            + "           CTRL+SHIFT+F5/F9 - Save State Manager\n"
                            + "           CTRL+F11        - Harddrive Manager\n"
                            + "           F12             - Reset");
        }
        super.initialise();
    }

    /** Ordered by the ROM generation appropriate to this model. */
    protected String[] kickstartCandidates() {
        return new String[] {"kick13.rom", "kick20.rom", "kick30.rom", "kick31.rom"};
    }

    protected String getModelName() {
        return "A500";
    }

    @Override
    public AmigaModel getAmigaModel() {
        return AmigaModel.A500;
    }

    @Override
    public void reset() {
        boolean resume = pauseEmulationForStateChange();
        try {
            resetMachineWhilePaused();
        } finally {
            resumeEmulationAfterStateChange(resume);
        }
    }

    /** Resets all emulated devices while the Computer run loop is paused. */
    private void resetMachineWhilePaused() {
        inputReplay.stop();
        // The 68000 reads SSP and PC through the reset overlay.  Restore the
        // hardware (especially Gary's Kickstart overlay) before resetting the
        // CPU; doing this in the opposite order made reset vectors come from
        // arbitrary chip RAM whenever the running machine had disabled ROM.
        cyclesInLine = 0;
        scanline = 0;
        ciaDivider = 0;
        hardwareIrqDelayCycles = 0;
        hardwareIrqUpdatePending = false;
        for (int i = 0; i < NUM_FLOPPY_DRIVES; i++) {
            floppies[i].reset();
        }
        gary.reset();
        updateHardfileBootRom();
        chipset.reset();
        ciaA.reset();
        ciaB.reset();
        gary.setOverlay(true);
        mouse.reset();
        joystick.reset();
        keyboard.reset();
        chipset.startFrame();
        // CPU and custom chips must not be reset on different Java threads.
        // running is already false, so Computer.reset() cannot restart here.
        super.reset();
    }

    private boolean pauseEmulationForStateChange() {
        boolean resume = running || action == RUN;
        if (running || action != STOP) {
            stop();
        }
        return resume;
    }

    private void resumeEmulationAfterStateChange(boolean resume) {
        if (resume) {
            start();
        }
    }

    void externalResetFromCpu() {
        cyclesInLine = 0;
        scanline = 0;
        ciaDivider = 0;
        hardwareIrqDelayCycles = 0;
        hardwareIrqUpdatePending = false;
        for (int i = 0; i < NUM_FLOPPY_DRIVES; i++) {
            floppies[i].reset();
        }
        gary.reset();
        updateHardfileBootRom();
        chipset.reset();
        ciaA.reset();
        ciaB.reset();
        gary.setOverlay(true);
        mouse.reset();
        joystick.reset();
        keyboard.reset();
        chipset.startFrame();
        updateInterrupts();
    }

    @Override
    public void dispose() {
        gary.hardDriveSound.close();
        inputReplay.stop();
        saveAllFloppyImages();
        chipset.dispose();
        super.dispose();
        AmigaHostDirectory.dispose(this);
        for (int unit = 0; unit < gary.getHardfiles().length; unit++) {
            gary.unmountHardfile(unit);
        }
    }

    private void saveAllFloppyImages() {
        for (int i = 0; i < NUM_FLOPPY_DRIVES; i++) {
            try {
                floppies[i].saveDisk();
            } catch (Exception ex) {
                System.out.println("[A500] Save ADF failed for DF" + i + ": " + ex.getMessage());
            }
        }
    }

    private static final int HARDWARE_IRQ_LATENCY_CYCLES = 4;
    private int hardwareIrqDelayCycles;
    private boolean hardwareIrqUpdatePending;

    @Override
    public void cycle() {
        inputReplay.tick();
        cyclesInLine++;
        chipset.tick();
        if (hardwareIrqUpdatePending && --hardwareIrqDelayCycles <= 0) {
            hardwareIrqUpdatePending = false;
            updateInterrupts();
        }
        ciaDivider++;
        if (ciaDivider >= CIA_DIVIDER) {
            ciaDivider -= CIA_DIVIDER;
            ciaA.tick();
            ciaB.tick();
        }
        if (cyclesInLine >= CPU_CYCLES_PER_LINE) {
            cyclesInLine -= CPU_CYCLES_PER_LINE;
            chipset.finishScanline(scanline);
            ciaB.tickTOD();
            scanline++;
            boolean frameRestarted = false;
            if (scanline >= PAL_LINES) {
                endFrame();
                scanline = 0;
                chipset.startFrame();
                frameRestarted = true;
                ciaA.tickTOD();
            }
            keyboard.tickScanline();
            mouse.tickScanline();
            if (!frameRestarted) {
                chipset.startScanline(scanline);
            }
        }
    }

    private void endFrame() {
        gary.finishHardDriveFrame();
        if (frameSkip == 0 && display != null) {
            renderer.renderFrame();
            boolean displayDFx = false;
            StringBuilder trackinfo = new StringBuilder(floppies.length * 18);
            for (int i = 0; i < floppies.length; i++) {
                int cylinder = floppies[i].getCylinder();
                if (floppies[i].isActive()) {
                    displayDFx = true;
                }
                if (i > 0) {
                    trackinfo.append(" | ");
                }
                trackinfo.append("DF").append(i).append(": Track ");
                if (cylinder < 10) {
                    trackinfo.append('0');
                }
                trackinfo.append(cylinder);
            }
            if (displayDFx) {
                display.showInfo(560, trackinfo.toString());
            }
            /*
             * Presentation must not gate emulated time.  Display.updateImage(true)
             * busy-waits until Swing's event-dispatch thread has painted the
             * frame.  A compositor/EDT hiccup is especially visible when a
             * demo switches parts: it pauses the emulation thread for a
             * fraction of a second even though neither the 68000 nor Agnus
             * is late.  The display raster receives a complete copy before
             * updateImage returns, so the asynchronous repaint is safe here.
             *
             * PAL pacing is still handled immediately below by
             * syncProcessor(); only the host UI acknowledgement is decoupled.
             */
            display.updateImage(false);
        }
        syncProcessor();
    }

    @Override
    protected void displaySet() {
        super.displaySet();
        renderer.setDisplay(display);
        mouse.setDisplay(display);
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        renderer.setRendering(value == 0);
    }

    public void setOverlay(boolean enabled) {
        gary.setOverlay(enabled);
    }

    public BufferedImage captureScreenshot() {
        try {
            // The Display image is the complete frame that was actually
            // presented.  Re-rendering Denise here loses lines because its
            // scanline capture is consumed while the live frame is built.
            if (display != null && display.getImage() != null) {
                BufferedImage source = display.getImage();
                BufferedImage copy =
                        new BufferedImage(
                                source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_ARGB);
                int width = source.getWidth();
                int height = source.getHeight();
                int[] rgb = source.getRGB(0, 0, width, height, null, 0, width);
                copy.setRGB(0, 0, width, height, rgb, 0, width);
                return copy;
            }

            // Headless diagnostics have no Display.  Keep a Denise fallback
            // for those tests; UI save-state thumbnails always use the path
            // above.
            int[] pixels = new int[Denise.OUT_WIDTH * Denise.OUT_HEIGHT];
            chipset.renderFrame(pixels, Denise.OUT_WIDTH, Denise.OUT_HEIGHT);
            BufferedImage image =
                    new BufferedImage(
                            Denise.OUT_WIDTH, Denise.OUT_HEIGHT, BufferedImage.TYPE_INT_ARGB);
            image.setRGB(0, 0, Denise.OUT_WIDTH, Denise.OUT_HEIGHT, pixels, 0, Denise.OUT_WIDTH);
            return image;
        } catch (Exception e) {
            return null;
        }
    }

    public int readCIA(int address) {
        int reg = (address >>> 8) & 0x0F;
        switch (address & 0x003000) {
            case 0x0000:
                return (address & 1) != 0 ? ciaA.read(reg) : ciaB.read(reg);
            case 0x1000:
                return (address & 1) != 0 ? 0xFF : ciaB.read(reg);
            case 0x2000:
                return (address & 1) != 0 ? ciaA.read(reg) : 0xFF;
            default:
                return 0xFF;
        }
    }

    public int readCIAWord(int address) {
        int reg = (address >>> 8) & 0x0F;
        switch (address & 0x003000) {
            case 0x0000:
                return ((ciaB.read(reg) & 0xFF) << 8) | (ciaA.read(reg) & 0xFF);
            case 0x1000:
                return ((ciaB.read(reg) & 0xFF) << 8) | 0xFF;
            case 0x2000:
                return 0xFF00 | (ciaA.read(reg) & 0xFF);
            default:
                return 0xFFFF;
        }
    }

    public void writeCIAWord(int address, int value) {
        int reg = (address >>> 8) & 0x0F;
        value &= 0xFFFF;
        if ((address & 0x001000) == 0) {
            ciaA.write(reg, value & 0xFF);
        }
        if ((address & 0x002000) == 0) {
            ciaB.write(reg, (value >>> 8) & 0xFF);
        }
    }

    public void writeCIA(int address, int value) {
        int reg = (address >>> 8) & 0x0F;
        if ((address & 0x001000) == 0) {
            ciaA.write(reg, value);
        }
        if ((address & 0x002000) == 0) {
            ciaB.write(reg, value);
        }
    }

    public Gary getGary() {
        return gary;
    }

    public AmigaChipset getChipset() {
        return chipset;
    }

    AmigaFloppyDrive getSelectedFloppy() {
        for (int i = 0; i < NUM_FLOPPY_DRIVES; i++) {
            if (floppies[i].isSelected()) {
                return floppies[i];
            }
        }
        return floppies[0];
    }

    AmigaFloppyDrive getFloppy(int index) {
        if (index < 0 || index >= NUM_FLOPPY_DRIVES) {
            return floppies[0];
        }
        return floppies[index];
    }

    public AmigaFloppyDrive[] getFloppies() {
        return floppies;
    }

    public void requestCiaInterrupt(boolean ciaAInterrupt) {
        chipset.requestInterrupt(ciaAInterrupt ? Agnus.INT_PORTS : Agnus.INT_EXTER);
    }

    /** The selected floppy's active-low INDEX edge is wired to CIA-B FLAG. */
    public void requestDiskIndexInterrupt() {
        ciaB.raiseFlagInterrupt();
    }

    public void updateInterrupts() {
        hardwareIrqUpdatePending = false;
        cpu.setIPL(chipset.getInterruptLevel());
    }

    public void updateHardwareInterrupts() {
        if (!hardwareIrqUpdatePending) {
            hardwareIrqDelayCycles = HARDWARE_IRQ_LATENCY_CYCLES;
            hardwareIrqUpdatePending = true;
        }
    }

    volatile boolean isLoading = false;

    /** Deterministic startup/media mounting without a drive-selection dialog. */
    public void ejectFloppy(int slot) throws IOException {
        if (slot < 0 || slot >= floppies.length)
            throw new IOException("Invalid floppy slot: " + slot);
        boolean resume = pauseEmulationForStateChange();
        try {
            floppies[slot].eject();
        } finally {
            resumeEmulationAfterStateChange(resume);
        }
    }

    public void mountFloppy(int slot, String path) throws IOException {
        if (slot < 0 || slot >= floppies.length)
            throw new IOException("Invalid floppy slot: " + slot);
        insertFloppyAtomically(
                slot,
                new ADFImage(
                        path, java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(path))));
    }

    public void mountHardDisk(String path) throws IOException {
        gary.mountHardfile(0, new HardfileImage(path));
        updateHardfileBootRom();
        reset();
    }

    @Override
    public void loadFileImpl(final int type, final String name) throws Exception {
        if (isLoading) {
            return;
        }
        String lowerName = name.toLowerCase();
        if (lowerName.endsWith(".state") || lowerName.endsWith(".a5s")) {
            loadStateAtomically(name);
            return;
        }
        isLoading = true;
        new Thread() {
            public void run() {
                byte[] data = getFile(name);
                if (data == null) {
                    isLoading = false;
                    return;
                }
                String fname = name;
                if (fname.toLowerCase().endsWith(".dms")) {
                    try {
                        fname = new AmigaDMSToADF().convertDMSToAdf(fname);
                        data = getFile(fname);
                        if (data == null) {
                            return;
                        }
                    } catch (Exception ex) {
                    }
                }
                if (fname.toLowerCase().endsWith(".adf")) {
                    String resolvedPath = resolveAdfPath(fname);
                    ADFImage disk = new ADFImage(resolvedPath, data);
                    int driveIndex = NUM_FLOPPY_DRIVES < 2 ? 0 : chooseDriveIndex();
                    if (driveIndex < 0 || driveIndex >= NUM_FLOPPY_DRIVES) {
                        driveIndex = 0;
                    }
                    insertFloppyAtomically(driveIndex, disk);
                    System.out.println(
                            "[A500] ADF inserted into DF"
                                    + driveIndex
                                    + ": "
                                    + resolvedPath
                                    + " ("
                                    + data.length
                                    + " bytes)");
                    isLoading = false;
                }
            }
        }.start();
    }

    /** Mounts media without racing Paula's live MFM stream. */
    void insertFloppyAtomically(int driveIndex, ADFImage disk) {
        boolean resume = pauseEmulationForStateChange();
        try {
            floppies[driveIndex].insert(disk);
        } finally {
            resumeEmulationAfterStateChange(resume);
        }
    }

    private String resolveAdfPath(String name) {
        if (name == null || name.isEmpty()) {
            return name;
        }
        try {
            File f = new File(name);
            if (f.exists()) {
                return f.getAbsolutePath();
            }
            File base = new File(filePath);
            File candidate = new File(base, name);
            if (candidate.exists()) {
                return candidate.getAbsolutePath();
            }
        } catch (Exception e) {
            // ignore
        }
        return name;
    }

    private int chooseDriveIndex() {
        String[] items = new String[NUM_FLOPPY_DRIVES];
        int firstEmpty = -1;
        for (int i = 0; i < NUM_FLOPPY_DRIVES; i++) {
            String diskName = floppies[i].getDiskName();
            if (diskName.isEmpty()) {
                items[i] = "DF" + i + ": [empty]";
                if (firstEmpty < 0) {
                    firstEmpty = i;
                }
            } else {
                if (diskName.length() > 24) {
                    diskName = diskName.substring(0, 21) + "...";
                }
                items[i] = "DF" + i + ": " + diskName;
            }
        }
        JComboBox<String> combo = new JComboBox<>(items);
        combo.setSelectedIndex(0);
        int result =
                JOptionPane.showConfirmDialog(
                        null,
                        combo,
                        "Choose drive",
                        JOptionPane.OK_CANCEL_OPTION,
                        JOptionPane.PLAIN_MESSAGE);
        if (result == JOptionPane.OK_OPTION) {
            return combo.getSelectedIndex();
        }
        return firstEmpty >= 0 ? firstEmpty : 0;
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return new Dimension(DISPLAY_WIDTH, DISPLAY_HEIGHT);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    @Override
    public void setPalette(int index) {}

    @Override
    public int getBorderColor() {
        return 0;
    }

    private static final int JOY_MODE_NUMPAD = 0;
    private static final int JOY_MODE_CURSOR = 1;
    private static final int JOY_MODE_OFF = 2;

    private int joystickMode = JOY_MODE_NUMPAD;
    private boolean joystickEnabled = true;
    private boolean ctrlHeld = false;
    private boolean shiftHeld = false;

    @Override
    public void keyPressed(KeyEvent e) {
        int key = e.getKeyCode();

        if (key == KeyEvent.VK_CONTROL) {
            ctrlHeld = true;
        }
        if (key == KeyEvent.VK_SHIFT) {
            shiftHeld = true;
        }

        boolean controlDown = ctrlHeld || e.isControlDown();
        boolean shiftDown = shiftHeld || e.isShiftDown();

        if (controlDown && shiftDown && (key == KeyEvent.VK_F5 || key == KeyEvent.VK_F9)) {
            ctrlHeld = false;
            shiftHeld = false;
            openSaveStateManager();
            return;
        }

        if (controlDown && key == KeyEvent.VK_F5) {
            ctrlHeld = false;
            quickSave();
            return;
        }

        if (controlDown && key == KeyEvent.VK_F9) {
            ctrlHeld = false;
            quickLoad();
            return;
        }

        if (key == KeyEvent.VK_F12) {
            reset();
            return;
        }

        if (key == KeyEvent.VK_F11) {
            if (controlDown) {
                showHardfileManager();
                return;
            }
            joystick.reset();
            joystickMode = (joystickMode + 1) % 3;
            String[] modeNames = {
                "Joystick: NUMPAD (Numpad 0-9)",
                "Joystick: CURSOR (Arrows + Ctrl)",
                "Joystick: OFF (Numpad -> Keyboard)"
            };
            if (display != null) {
                display.showMessage(10, 10, modeNames[joystickMode]);
            }
            return;
        }

        if (inputReplay.isReplaying()) {
            return;
        }

        inputReplay.recordKey(true, key, e.getKeyLocation());

        dispatchInputKey(key, e.getKeyLocation(), true);
    }

    private void dispatchInputKey(int key, int keyLocation, boolean pressed) {

        if (joystickMode == JOY_MODE_NUMPAD && isNumpadJoystickKey(key)) {
            if (pressed) {
                joystick.keyPressed(key);
            } else {
                joystick.keyReleased(key);
            }
            return;
        }
        if (joystickMode == JOY_MODE_CURSOR && isCursorJoystickKey(key)) {
            mapCursorToJoystick(key, pressed);
            return;
        }

        if (pressed) {
            keyboard.keyPressed(key, keyLocation);
        } else {
            keyboard.keyReleased(key, keyLocation);
        }
    }

    @Override
    public void keyReleased(KeyEvent e) {
        int key = e.getKeyCode();
        if (key == KeyEvent.VK_CONTROL) {
            ctrlHeld = false;
        }
        if (key == KeyEvent.VK_SHIFT) {
            shiftHeld = false;
        }

        if ((key == KeyEvent.VK_F5 || key == KeyEvent.VK_F9) && e.isControlDown()) {
            return;
        }
        if (key == KeyEvent.VK_F11) {
            return;
        }

        if (inputReplay.isReplaying()) {
            return;
        }

        inputReplay.recordKey(false, key, e.getKeyLocation());
        dispatchInputKey(key, e.getKeyLocation(), false);
    }

    public void dispatchReplayKey(int key, int keyLocation, boolean pressed) {
        dispatchInputKey(key, keyLocation, pressed);
    }

    private boolean isNumpadJoystickKey(int k) {
        return k >= KeyEvent.VK_NUMPAD0 && k <= KeyEvent.VK_NUMPAD9;
    }

    private boolean isCursorJoystickKey(int k) {
        switch (k) {
            case KeyEvent.VK_UP:
            case KeyEvent.VK_DOWN:
            case KeyEvent.VK_LEFT:
            case KeyEvent.VK_RIGHT:
            case KeyEvent.VK_CONTROL:
                return true;
            default:
                return false;
        }
    }

    private void mapCursorToJoystick(int k, boolean pressed) {
        switch (k) {
            case KeyEvent.VK_UP:
                joystick.setUp(pressed);
                break;
            case KeyEvent.VK_DOWN:
                joystick.setDown(pressed);
                break;
            case KeyEvent.VK_LEFT:
                joystick.setLeft(pressed);
                break;
            case KeyEvent.VK_RIGHT:
                joystick.setRight(pressed);
                break;
            case KeyEvent.VK_CONTROL:
                joystick.setFire(pressed);
                break;
        }
    }

    public int getJoystickMode() {
        return joystickMode;
    }

    public boolean isJoystickEnabled() {
        return joystickEnabled;
    }

    private void quickLoad() {
        int slot = SaveStateManager.getLastSavedSlot(this);
        if (slot < 0) {
            showStatus("No save state found");
            return;
        }
        loadSlot(slot);
    }

    public String[] captureFloppyPaths() {
        String[] paths = new String[NUM_FLOPPY_DRIVES];
        for (int i = 0; i < NUM_FLOPPY_DRIVES; i++) {
            String path = floppies[i].getDiskPath();
            paths[i] = (path == null) ? "" : path;
        }
        return paths;
    }

    public void restoreFloppyPaths(String[] paths) {
        if (paths == null) {
            return;
        }
        for (int i = 0; i < Math.min(paths.length, NUM_FLOPPY_DRIVES); i++) {
            String path = paths[i];
            if (path == null || path.isEmpty()) {
                floppies[i].restoreDiskImage(null, "");
                continue;
            }
            File f = new File(path);
            if (!f.exists()) {
                System.out.println("[A500] Restore: ADF not found, skipping: " + path);
                continue;
            }
            try {
                byte[] data = java.nio.file.Files.readAllBytes(f.toPath());
                ADFImage disk = new ADFImage(path, data);
                floppies[i].restoreDiskImage(disk, path);
                System.out.println("[A500] Restore: DF" + i + " <- " + path);
            } catch (IOException ex) {
                System.out.println(
                        "[A500] Restore: could not load ADF: "
                                + path
                                + " ("
                                + ex.getMessage()
                                + ")");
            }
        }
        chipset.afterStateRestore();
        updateInterrupts();
        rebaseHostTimingAfterStateRestore();
    }

    /**
     * Save states preserve emulated CPU/chipset time but never host time. Re-anchor JEMU's frame
     * pacer after loading so an old state cannot force repeated frameskip/resync cycles in the
     * currently running UI thread.
     */
    public void rebaseHostTimingAfterStateRestore() {
        startCycles = cpu.getCycles();
        if (timer != null) {
            timer.resync();
            startTime = timer.getCount();
        } else {
            startTime = System.currentTimeMillis();
        }
        setFrameSkip(0);
    }

    private void quickSave() {
        int slot = SaveStateManager.getNextSaveSlot(this);
        try {
            saveSlotState(slot);
            showStatus("Quick Save → Slot " + slot + " ✓");
        } catch (IOException ex) {
            showStatus("Save State error: " + ex.getMessage());
            ex.printStackTrace();
        }
    }

    void loadSlot(int slot) {
        String path = new SaveStateManager.SlotInfo(this, slot).getStatePath();
        if (!new File(path).exists()) {
            showStatus("Slot " + slot + " not found");
            return;
        }
        try {
            loadStateAtomically(path);
            showStatus("Load State Slot " + slot + " ✓");
        } catch (IOException ex) {
            showStatus("Load State error: " + ex.getMessage());
            ex.printStackTrace();
        }
    }

    /** Captures one coherent machine instant while the CPU is stopped. */
    public void saveSlotState(int slot) throws IOException {
        boolean resume = pauseEmulationForStateChange();
        try {
            String[] floppyPaths = captureFloppyPaths();
            // Save exactly the complete frame held by the UI.  Denise's
            // internal scanline buffers may already be preparing the next
            // frame and are therefore not a reliable thumbnail source.
            BufferedImage thumbnailSource =
                    display != null ? display.getImage() : captureScreenshot();
            SaveStateManager.saveSlotMeta(this, slot, thumbnailSource, floppyPaths);

            AmigaSaveState state = new AmigaSaveState();
            state.capture(this);
            state.setFloppyPaths(floppyPaths);
            state.saveToFile(new SaveStateManager.SlotInfo(this, slot).getStatePath());
        } finally {
            resumeEmulationAfterStateChange(resume);
        }
    }

    /** Restores CPU, chipset and media as one indivisible state change. */
    private void loadStateAtomically(String path) throws IOException {
        AmigaSaveState state = AmigaSaveState.loadFromFile(path);
        state.validateModel(this);
        boolean resume = pauseEmulationForStateChange();
        try {
            resetMachineWhilePaused();
            state.restoreFloppyImages(this);
            // Media must be mounted before the mechanical drive state.
            state.restore(this);
            startInputReplayForState(path);
        } finally {
            resumeEmulationAfterStateChange(resume);
        }
    }

    private void openSaveStateManager() {
        SwingUtilities.invokeLater(
                () -> {
                    Window parent =
                            display != null ? SwingUtilities.getWindowAncestor(display) : null;
                    SaveStateManager.showDialog(parent, this, slot -> loadSlot(slot));
                });
    }

    /**
     * Select recording/playback after a state has been restored. Automated probes can bypass the
     * Swing dialog with -Djemu.a500.inputReplayMode=record|replay|auto|off.
     */
    void startInputReplayForState(String statePath) {
        String requested =
                System.getProperty("jemu.a500.inputReplayMode", "ask").trim().toLowerCase();
        if (!"ask".equals(requested)) {
            inputReplay.startForState(statePath, requested);
            return;
        }

        // Test/probe instances have no Display and must never block on a
        // modal dialog.  If a sidecar exists they replay it; otherwise replay
        // support simply remains off.
        if (display == null) {
            String mode = AmigaInputReplay.sidecarFor(statePath).isFile() ? "replay" : "off";
            inputReplay.startForState(statePath, mode);
            return;
        }
        inputReplay.startForState(statePath, "off");

        if (DEBUG_STATE) {
            File replayFile = AmigaInputReplay.sidecarFor(statePath);
            Object[] choices = {"Aufzeichnen", "Abspielen", "Aus"};
            String availability =
                    replayFile.isFile()
                            ? "Vorhandene Aufnahme: " + replayFile.getName()
                            : "Noch keine Aufnahme vorhanden.";
            int choice =
                    JOptionPane.showOptionDialog(
                            SwingUtilities.getWindowAncestor(display),
                            "Eingaben ab diesem Savestate aufzeichnen oder abspielen?\n"
                                    + availability,
                            "Amiga Input-Replay",
                            JOptionPane.DEFAULT_OPTION,
                            JOptionPane.QUESTION_MESSAGE,
                            null,
                            choices,
                            replayFile.isFile() ? choices[1] : choices[0]);

            if (choice == 0) {
                inputReplay.startForState(statePath, "record");
                showStatus("Input-Replay: Aufnahme läuft");
            } else if (choice == 1) {
                inputReplay.startForState(statePath, "replay");
                showStatus(
                        replayFile.isFile()
                                ? "Input-Replay: Wiedergabe läuft"
                                : "Input-Replay nicht gefunden: " + replayFile.getName());
            }
        }
    }

    private void showStatus(String message) {
        if (display != null) {
            display.showMessage(10, 10, message);
        }
        System.out.println("[A500] " + message);
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public Memory getMemory() {
        return gary;
    }

    @Override
    public Drive[] getFloppyDrives() {
        return floppyDrives;
    }

    @Override
    public Drive[] getActivityDrives() {
        Drive[] drives = Arrays.copyOf(floppyDrives, floppyDrives.length + 2);
        drives[floppyDrives.length] = gary.getHardDriveActivity(0);
        drives[floppyDrives.length + 1] = gary.getHardDriveActivity(1);
        return drives;
    }

    /** Shared Gary wiring refreshes the blue HDD indicators after mount changes. */
    public void driveIndicatorsChanged() {
        notifyDriveIndicatorsChanged();
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    public long getDiskDmaStarts() {
        return chipset.getDiskDmaStarts();
    }

    public long getDiskWordsTransferred() {
        return chipset.getDiskWordsTransferred();
    }

    public String getSerialOutput() {
        return chipset.getSerialOutput();
    }

    public String getCiaDebugState() {
        return "CIAA " + ciaA.debugState() + "\nCIAB " + ciaB.debugState();
    }

    public String getFloppyDebugState() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < NUM_FLOPPY_DRIVES; i++) {
            if (i > 0) {
                sb.append("\n");
            }
            sb.append(floppies[i].debugState());
        }
        return sb.toString();
    }

    public String getChipsetDebugState() {
        return chipset.getDebugState();
    }

    private void showHardfileManager() {
        boolean resume = pauseEmulationForStateChange();
        try {
            showHardfileManagerPaused();
        } finally {
            ctrlHeld = false;
            keyboard.reset();
            joystick.reset();
            resumeEmulationAfterStateChange(resume);
        }
    }

    private void showHardfileManagerPaused() {
        HardfileImage[] hdfs = gary.getHardfiles();

        String[] colNames = {"Slot", "File", "Size", "Status", "Read only"};
        DefaultTableModel model =
                new DefaultTableModel(colNames, 0) {
                    @Override
                    public boolean isCellEditable(int r, int c) {
                        return c == 4;
                    }

                    @Override
                    public Class<?> getColumnClass(int c) {
                        return c == 4 ? Boolean.class : String.class;
                    }
                };
        refreshHdfTable(model, hdfs);

        JTable table = new JTable(model);
        table.setRowHeight(20);
        table.getColumnModel().getColumn(0).setMaxWidth(40);
        table.getColumnModel().getColumn(2).setMaxWidth(70);
        table.getColumnModel().getColumn(3).setMaxWidth(90);
        table.getColumnModel().getColumn(4).setMaxWidth(75);

        model.addTableModelListener(
                ev -> {
                    if (ev.getType() != javax.swing.event.TableModelEvent.UPDATE
                            || ev.getColumn() != 4) return;
                    int slot = ev.getFirstRow();
                    if (slot < 0 || slot >= gary.getHardfiles().length) return;
                    HardfileImage mounted = gary.getHardfiles()[slot];
                    if (mounted == null) return;
                    boolean wanted = Boolean.TRUE.equals(model.getValueAt(slot, 4));
                    if (wanted == mounted.isReadOnly()) return;
                    try {
                        String path = mounted.getPath();
                        if (!wanted) {
                            makeHardfileHostWritable(path);
                        }
                        gary.unmountHardfile(slot);
                        gary.mountHardfile(slot, new HardfileImage(path, wanted));
                        updateHardfileBootRom();
                        saveHardfileMounts();
                        refreshHdfTable(model, gary.getHardfiles());
                    } catch (IOException | IllegalArgumentException ex) {
                        JOptionPane.showMessageDialog(
                                null, "Could not change write protection: " + ex.getMessage());
                        refreshHdfTable(model, gary.getHardfiles());
                    }
                });

        JButton btnMount = new JButton("Mount...");
        JButton btnUnmount = new JButton("Unmount");
        JButton btnNew = new JButton("Create new...");
        JButton btnFiles = new JButton("Files...");
        JButton btnClose = new JButton("Close");

        btnFiles.addActionListener(
                ev -> {
                    int slot = table.getSelectedRow();
                    if (slot < 0 || gary.getHardfiles()[slot] == null) {
                        JOptionPane.showMessageDialog(null, "Select a mounted HDD first.");
                        return;
                    }
                    java.nio.file.Path prepared = null;
                    try {
                        HardfileImage mounted = gary.getHardfiles()[slot];
                        prepared = HdfFileManager.open(mounted);
                        if (prepared == null) return;
                        java.nio.file.Path target = java.nio.file.Paths.get(mounted.getPath());
                        java.nio.file.Path backup =
                                target.resolveSibling(
                                        target.getFileName()
                                                + ".backup-"
                                                + java.util.UUID.randomUUID()
                                                + ".hdf");
                        mounted.flush();
                        java.nio.file.Files.copy(target, backup);
                        gary.unmountHardfile(slot);
                        try {
                            java.nio.file.Files.move(
                                    prepared,
                                    target,
                                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        } finally {
                            gary.mountHardfile(slot, new HardfileImage(target.toString()));
                            updateHardfileBootRom();
                            saveHardfileMounts();
                            resetMachineWhilePaused();
                            refreshHdfTable(model, gary.getHardfiles());
                        }
                        JOptionPane.showMessageDialog(
                                null, "Files saved. Amiga reset.\nBackup: " + backup);
                    } catch (Exception ex) {
                        JOptionPane.showMessageDialog(null, "HDD file manager: " + ex.getMessage());
                    } finally {
                        if (prepared != null)
                            try {
                                java.nio.file.Files.deleteIfExists(prepared);
                            } catch (IOException ignored) {
                            }
                    }
                });

        btnMount.addActionListener(
                ev -> {
                    int slot = table.getSelectedRow();
                    if (slot < 0) {
                        slot = firstFreeSlot(hdfs);
                    }
                    if (slot < 0) {
                        JOptionPane.showMessageDialog(null, "Both HDD units are occupied.");
                        return;
                    }
                    JFileChooser fc = new JFileChooser();
                    fc.setDialogTitle("Select HDF file (Slot HD" + slot + ")");
                    fc.setFileFilter(new FileNameExtensionFilter("Amiga Hardfile (*.hdf)", "hdf"));
                    if (fc.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        try {
                            gary.mountHardfile(
                                    slot,
                                    new HardfileImage(
                                            fc.getSelectedFile().getAbsolutePath(),
                                            isSlotReadOnly(model, slot)));
                            updateHardfileBootRom();
                            saveHardfileMounts();
                            refreshHdfTable(model, gary.getHardfiles());
                        } catch (IOException ex) {
                            JOptionPane.showMessageDialog(null, "Error: " + ex.getMessage());
                        }
                    }
                });

        btnUnmount.addActionListener(
                ev -> {
                    int slot = table.getSelectedRow();
                    if (slot < 0) {
                        JOptionPane.showMessageDialog(null, "Please select a slot.");
                        return;
                    }
                    gary.unmountHardfile(slot);
                    updateHardfileBootRom();
                    try {
                        saveHardfileMounts();
                    } catch (IOException ex) {
                        JOptionPane.showMessageDialog(
                                null, "Could not save HDD settings: " + ex.getMessage());
                    }
                    refreshHdfTable(model, gary.getHardfiles());
                });

        btnNew.addActionListener(
                ev -> {
                    int slot = table.getSelectedRow();
                    if (slot < 0) {
                        slot = firstFreeSlot(hdfs);
                    }
                    if (slot < 0) {
                        JOptionPane.showMessageDialog(null, "Both HDD units are occupied.");
                        return;
                    }
                    JFileChooser fc = new JFileChooser();
                    fc.setDialogTitle("Create new HDF file (Slot HD" + slot + ")");
                    fc.setFileFilter(new FileNameExtensionFilter("Amiga Hardfile (*.hdf)", "hdf"));
                    fc.setSelectedFile(new File("hd" + slot + ".hdf"));
                    if (fc.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                        // Store an explicit RDB geometry, not merely a byte count.
                        // HDToolBox needs these values to partition a KS 1.3 SCSI
                        // disk and users should not have to guess them later.
                        JSpinner cylinders = new JSpinner(new SpinnerNumberModel(620, 2, 65535, 1));
                        JSpinner heads = new JSpinner(new SpinnerNumberModel(4, 1, 16, 1));
                        JSpinner sectors = new JSpinner(new SpinnerNumberModel(17, 1, 255, 1));
                        JSpinner sizeMiB = new JSpinner(new SpinnerNumberModel(20, 1, 2048, 1));
                        JLabel geometry = new JLabel();
                        JButton applySize = new JButton("Apply MiB");
                        javax.swing.event.ChangeListener updateGeometry =
                                change -> {
                                    int c = ((Number) cylinders.getValue()).intValue();
                                    int h = ((Number) heads.getValue()).intValue();
                                    int s = ((Number) sectors.getValue()).intValue();
                                    geometry.setText(
                                            String.format(
                                                    "%d blocks/cylinder; %,d bytes (%.2f MiB)",
                                                    h * s,
                                                    (long) c * h * s * 512,
                                                    (double) c * h * s / 2048));
                                };
                        cylinders.addChangeListener(updateGeometry);
                        heads.addChangeListener(updateGeometry);
                        sectors.addChangeListener(updateGeometry);
                        applySize.addActionListener(
                                e -> {
                                    int h = ((Number) heads.getValue()).intValue();
                                    int s = ((Number) sectors.getValue()).intValue();
                                    long requestedBlocks =
                                            ((Number) sizeMiB.getValue()).longValue() * 2048L;
                                    long c =
                                            Math.max(
                                                    2L,
                                                    Math.min(
                                                            65535L,
                                                            (requestedBlocks + (long) h * s - 1)
                                                                    / ((long) h * s)));
                                    cylinders.setValue((int) c);
                                });
                        updateGeometry.stateChanged(null);
                        JPanel sizePanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
                        sizePanel.add(sizeMiB);
                        sizePanel.add(new JLabel("MiB (optional)"));
                        sizePanel.add(applySize);
                        int res =
                                JOptionPane.showConfirmDialog(
                                        null,
                                        new Object[] {
                                            "Size:",
                                            sizePanel,
                                            "Cylinders:",
                                            cylinders,
                                            "Heads:",
                                            heads,
                                            "Blocks per track (512 bytes):",
                                            sectors,
                                            geometry,
                                            "Creates an unpartitioned RDB disk; maximum 2 GiB."
                                        },
                                        "HDF Geometry",
                                        JOptionPane.OK_CANCEL_OPTION);
                        if (res == JOptionPane.OK_OPTION) {
                            String path = fc.getSelectedFile().getAbsolutePath();
                            if (!path.toLowerCase().endsWith(".hdf")) {
                                path += ".hdf";
                            }
                            try {
                                HardfileImage created =
                                        HardfileImage.create(
                                                path,
                                                ((Number) cylinders.getValue()).intValue(),
                                                ((Number) heads.getValue()).intValue(),
                                                ((Number) sectors.getValue()).intValue());
                                if (isSlotReadOnly(model, slot)) {
                                    created.close();
                                    created = new HardfileImage(path, true);
                                }
                                gary.mountHardfile(slot, created);
                                updateHardfileBootRom();
                                saveHardfileMounts();
                                refreshHdfTable(model, gary.getHardfiles());
                                JOptionPane.showMessageDialog(
                                        null,
                                        "HDF created: "
                                                + path
                                                + "\n"
                                                + "Reset, then partition with HDToolBox (scsi.device), format and install Workbench.");
                            } catch (IOException | IllegalArgumentException ex) {
                                JOptionPane.showMessageDialog(null, "Error: " + ex.getMessage());
                            }
                        }
                    }
                });

        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        btnPanel.add(btnMount);
        btnPanel.add(btnUnmount);
        btnPanel.add(btnNew);
        btnPanel.add(btnFiles);
        btnPanel.add(btnClose);

        JPanel main = new JPanel(new BorderLayout(5, 5));
        main.add(
                new JLabel(
                        "A500/A600 HDD: HD0 / HD1. Reset after changes; back up HDFs before using savestates."),
                BorderLayout.NORTH);
        main.add(new JScrollPane(table), BorderLayout.CENTER);
        JPanel footer = new JPanel(new BorderLayout());
        footer.add(gary.hardDriveSound.controls(), BorderLayout.NORTH);
        footer.add(btnPanel, BorderLayout.SOUTH);
        main.add(footer, BorderLayout.SOUTH);

        JDialog dlg = new JDialog((JFrame) null, "Harddrive Manager (CTRL+F11)", true);
        dlg.setContentPane(main);
        dlg.setSize(820, 290);
        dlg.setLocationRelativeTo(null);
        btnClose.addActionListener(ev -> dlg.dispose());
        dlg.setVisible(true);
    }

    private static void makeHardfileHostWritable(String path) throws IOException {
        java.nio.file.Path file = java.nio.file.Paths.get(path);
        try {
            java.nio.file.Files.setAttribute(file, "dos:readonly", false);
        } catch (UnsupportedOperationException ex) {
            if (!file.toFile().setWritable(true, false)) {
                throw new IOException("Host file remains read-only: " + path);
            }
        }
        if (!java.nio.file.Files.isWritable(file)) {
            throw new IOException("Host file remains read-only: " + path);
        }
    }

    private void refreshHdfTable(DefaultTableModel model, HardfileImage[] hdfs) {
        model.setRowCount(0);
        for (int i = 0; i < hdfs.length; i++) {
            HardfileImage h = hdfs[i];
            if (h != null) {
                long mb = h.getSizeMB();
                model.addRow(
                        new Object[] {
                            "HD" + i,
                            h.getFileName(),
                            mb + " MB",
                            (h.isPartitionImage() ? "Partition" : h.hasRdb() ? "RDB" : "Raw")
                                    + (h.isReadOnly() ? " (RO)" : " (RW)"),
                            h.isReadOnly()
                        });
            } else {
                model.addRow(new Object[] {"HD" + i, "[empty]", "-", "Empty", i == 0});
            }
        }
    }

    private boolean isSlotReadOnly(DefaultTableModel model, int slot) {
        return slot >= 0
                && slot < model.getRowCount()
                && Boolean.TRUE.equals(model.getValueAt(slot, 4));
    }

    private File hardfileSettings() {
        return new File(
                jemu.util.RomFiles.systemDirectory(
                                getModelName().toLowerCase(java.util.Locale.ROOT))
                        + "/hardfiles.properties");
    }

    private void saveHardfileMounts() throws IOException {
        java.util.Properties props = new java.util.Properties();
        HardfileImage[] images = gary.getHardfiles();
        for (int i = 0; i < images.length; i++)
            if (images[i] != null) {
                props.setProperty("ide." + i, images[i].getPath());
                props.setProperty(
                        "ide." + i + ".readOnly", Boolean.toString(images[i].isReadOnly()));
            }
        java.nio.file.Path target = hardfileSettings().toPath().toAbsolutePath();
        java.nio.file.Files.createDirectories(target.getParent());
        java.nio.file.Path temp =
                java.nio.file.Files.createTempFile(target.getParent(), "hardfiles-", ".tmp");
        try {
            try (java.io.OutputStream out = java.nio.file.Files.newOutputStream(temp)) {
                props.store(out, "A500/A600 hardfile mount paths");
            }
            java.nio.file.Files.move(
                    temp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            java.nio.file.Files.deleteIfExists(temp);
        }
    }

    private void restoreHardfileMounts() {
        File settings = hardfileSettings();
        if (!settings.isFile()) return;
        java.util.Properties props = new java.util.Properties();
        try (java.io.InputStream in = new java.io.FileInputStream(settings)) {
            props.load(in);
            for (int i = 0; i < gary.getHardfiles().length; i++) {
                String path = props.getProperty("ide." + i);
                if (path == null) continue;
                boolean readOnly =
                        Boolean.parseBoolean(
                                props.getProperty(
                                        "ide." + i + ".readOnly", Boolean.toString(i == 0)));
                gary.mountHardfile(i, new HardfileImage(path, readOnly));
            }
        } catch (IOException | IllegalArgumentException ex) {
            JOptionPane.showMessageDialog(null, "Could not load HDD settings: " + ex.getMessage());
        }
    }

    private int firstFreeSlot(HardfileImage[] hdfs) {
        for (int i = 0; i < hdfs.length; i++) {
            if (hdfs[i] == null) {
                return i;
            }
        }
        return -1;
    }

    void installHardfileDriver() {
        final int BASE = 0xF00000;
        byte[] rom = gary.getBootRom();
        Arrays.fill(rom, (byte) 0xFF);

        romStr(rom, 0x000, "uaehf.device");
        romStr(rom, 0x010, "UAE hardfile.device 0.2");

        // Template only: the valid ROMTag lives in the configured DiagArea.
        // A second globally scanned tag installs the same device twice.
        romW(rom, 0x040, 0);
        romL(rom, 0x042, BASE + 0x040);
        romL(rom, 0x046, BASE + 0x200);
        romB(rom, 0x04A, 0x81);
        romB(rom, 0x04B, 0x01);
        romB(rom, 0x04C, 0x03);
        romB(rom, 0x04D, 0x0A);
        romL(rom, 0x04E, BASE + 0x000);
        romL(rom, 0x052, BASE + 0x010);
        romL(rom, 0x056, BASE + 0x080);

        romL(rom, 0x080, 0x00000080);
        romL(rom, 0x084, BASE + 0x0C0);
        romL(rom, 0x088, BASE + 0x100);
        romL(rom, 0x08C, BASE + 0x360);

        // Exec's MakeLibrary reads a longword-aligned vector table.  The
        // previous version emitted the -1 terminator *before* the vectors,
        // and at a two-byte offset: KS 1.3 consequently saw $fffff001 as its
        // Open vector and never installed uaehf.device.  This is the normal
        // Exec FuncTable layout: Open, Close, Expunge, Null, BeginIO,
        // AbortIO, then the longword -1 terminator.
        romL(rom, 0x0C0, BASE + 0x170);
        romL(rom, 0x0C4, BASE + 0x17C);
        romL(rom, 0x0C8, BASE + 0x188);
        romL(rom, 0x0CC, BASE + 0x194);
        romL(rom, 0x0D0, BASE + 0x1A0);
        romL(rom, 0x0D4, BASE + 0x1C4);
        romL(rom, 0x0D8, 0xFFFFFFFF);

        int dt = 0x100;
        romW(rom, dt, 0xE000);
        dt += 2;
        romW(rom, dt, 8);
        dt += 2;
        romW(rom, dt, 3 << 8);
        dt += 2;
        romW(rom, dt, 0xC000);
        dt += 2;
        romW(rom, dt, 10);
        dt += 2;
        romL(rom, dt, BASE + 0x000);
        dt += 4;
        romW(rom, dt, 0xE000);
        dt += 2;
        romW(rom, dt, 14);
        dt += 2;
        romW(rom, dt, 6 << 8);
        dt += 2;
        romW(rom, dt, 0xD000);
        dt += 2;
        romW(rom, dt, 20);
        dt += 2;
        romW(rom, dt, 4);
        dt += 2;
        romW(rom, dt, 0xD000);
        dt += 2;
        romW(rom, dt, 22);
        dt += 2;
        romW(rom, dt, 0);
        dt += 2;
        romW(rom, dt, 0xC000);
        dt += 2;
        romW(rom, dt, 24);
        dt += 2;
        romL(rom, dt, BASE + 0x010);
        dt += 4;
        romW(rom, dt, 0x0000);

        installHardfileAliasResident(rom, BASE);

        romMoveL(rom, 0x170, 0x00010002);
        romW(rom, 0x17A, 0x4E75);
        romMoveL(rom, 0x17C, 0x00010003);
        romW(rom, 0x186, 0x4E75);
        romMoveL(rom, 0x188, 0x00010004);
        romW(rom, 0x192, 0x4E75);
        romW(rom, 0x194, 0x4E75);

        romMoveL(rom, 0x1A0, 0x00010006);
        romW(rom, 0x1AA, 0x48E7);
        romW(rom, 0x1AC, 0x8002);
        romW(rom, 0x1AE, 0x0829);
        romW(rom, 0x1B0, 0x0000);
        romW(rom, 0x1B2, 0x001E);
        romW(rom, 0x1B4, 0x6608);
        romW(rom, 0x1B6, 0x2C78);
        romW(rom, 0x1B8, 0x0004);
        romW(rom, 0x1BA, 0x4EAE);
        romW(rom, 0x1BC, 0xFE86);
        romW(rom, 0x1BE, 0x4CDF);
        romW(rom, 0x1C0, 0x4001);
        romW(rom, 0x1C2, 0x4E75);
        romMoveL(rom, 0x1C4, 0x00010007);
        romW(rom, 0x1CE, 0x4E75);

        // Allocate persistent public memory during resident initialization;
        // the native continuation fills it with the RDB filesystem and nodes.
        romW(rom, 0x360, 0x2F00); // move.l d0,-(sp)
        romW(rom, 0x362, 0x2F09); // move.l a1,-(sp)
        romW(rom, 0x364, 0x2F0E); // move.l a6,-(sp)
        romW(rom, 0x366, 0x2240); // move.l d0,a1 (device base)
        romW(rom, 0x368, 0x203C); // move.l #$4000,d0
        romL(rom, 0x36A, 0x00004000);
        romW(rom, 0x36E, 0x223C); // move.l #MEMF_PUBLIC|CLEAR,d1
        romL(rom, 0x370, 0x00010001);
        romW(rom, 0x374, 0x2C78); // move.l 4.w,a6
        romW(rom, 0x376, 0x0004);
        romW(rom, 0x378, 0x4EAE); // jsr AllocMem(a6)
        romW(rom, 0x37A, 0xFF3A);
        romW(rom, 0x37C, 0x2040); // move.l d0,a0
        romMoveL(rom, 0x37E, 0x00020002);
        romW(rom, 0x388, 0x2C5F); // move.l (sp)+,a6
        romW(rom, 0x38A, 0x225F); // move.l (sp)+,a1
        romW(rom, 0x38C, 0x201F); // move.l (sp)+,d0
        romW(rom, 0x38E, 0x4E75);
        romW(rom, 0x3A0, 0x4E75); // alias resident: no second allocation

        System.out.println("[A500] HDF driver successfully installed at $F00000");
    }

    /**
     * A1200-created HDFs commonly carry {@code scsi.device} in their mountlist, while older
     * UAE-style HDFs use {@code uaehf.device}. A physical A500 controller supplied exactly one
     * driver name, but JEMU's generic HDF controller deliberately accepts both: they share the same
     * Open/BeginIO vectors and hence the same mounted HD0/HD1 media.
     */
    private static void installHardfileAliasResident(byte[] rom, int base) {
        final int name = 0x200;
        final int id = 0x210;
        final int resident = 0x240;
        final int init = 0x280;
        final int data = 0x2C0;

        romStr(rom, name, "scsi.device");
        romStr(rom, id, "JEMU A500 SCSI-compatible HDF device 0.1");

        romW(rom, resident, 0); // template; DiagEntry emits the valid ROMTag
        romL(rom, resident + 2, base + resident);
        romL(rom, resident + 6, base + 0x340);
        romB(rom, resident + 10, 0x81); // RTF_COLDSTART | RTF_AUTOINIT
        romB(rom, resident + 11, 1);
        romB(rom, resident + 12, 3); // NT_DEVICE
        romB(rom, resident + 13, 10);
        romL(rom, resident + 14, base + name);
        romL(rom, resident + 18, base + id);
        romL(rom, resident + 22, base + init);

        romL(rom, init, 0x00000080); // Device base size
        romL(rom, init + 4, base + 0x0C0); // shared FuncTable
        romL(rom, init + 8, base + data);
        romL(rom, init + 12, base + 0x3A0); // alias needs no RDB bootstrap

        int dt = data;
        romW(rom, dt, 0xE000);
        dt += 2; // InitStruct opcode and offset are separate words.
        romW(rom, dt, 8);
        dt += 2; // LN_TYPE
        romW(rom, dt, 0x0300);
        dt += 2; // NT_DEVICE
        romW(rom, dt, 0xC000);
        dt += 2;
        romW(rom, dt, 10);
        dt += 2; // LN_NAME
        romL(rom, dt, base + name);
        dt += 4;
        romW(rom, dt, 0xE000);
        dt += 2;
        romW(rom, dt, 14);
        dt += 2; // LIB_FLAGS
        romW(rom, dt, 0x0600);
        dt += 2; // LIBF_SUMUSED | LIBF_CHANGED
        romW(rom, dt, 0xD000);
        dt += 2;
        romW(rom, dt, 20);
        dt += 2;
        romW(rom, dt, 4);
        dt += 2;
        romW(rom, dt, 0xD000);
        dt += 2;
        romW(rom, dt, 22);
        dt += 2;
        romW(rom, dt, 0);
        dt += 2;
        romW(rom, dt, 0xC000);
        dt += 2;
        romW(rom, dt, 24);
        dt += 2;
        romL(rom, dt, base + id);
        dt += 4;
        romW(rom, dt, 0x0000);
    }

    /** Keeps the synthetic resident HDF driver visible only while an HDF is mounted. */
    private void updateHardfileBootRom() {
        boolean mounted = false;
        for (HardfileImage image : gary.getHardfiles()) {
            if (image != null) {
                mounted = true;
                break;
            }
        }
        if (mounted) {
            installHardfileDriver();
        } else {
            Arrays.fill(gary.getBootRom(), (byte) 0xFF);
        }
    }

    private static void romMoveL(byte[] rom, int off, int imm) {
        romW(rom, off, 0x23FC);
        romL(rom, off + 2, imm);
        romL(rom, off + 6, 0x00F40000);
    }

    private static void romStr(byte[] rom, int off, String s) {
        for (int i = 0; i < s.length(); i++) {
            rom[off + i] = (byte) s.charAt(i);
        }
        rom[off + s.length()] = 0;
    }

    private static void romB(byte[] rom, int off, int v) {
        rom[off] = (byte) v;
    }

    private static void romW(byte[] rom, int off, int v) {
        rom[off] = (byte) (v >> 8);
        rom[off + 1] = (byte) v;
    }

    private static void romL(byte[] rom, int off, int v) {
        rom[off] = (byte) (v >> 24);
        rom[off + 1] = (byte) (v >> 16);
        rom[off + 2] = (byte) (v >> 8);
        rom[off + 3] = (byte) v;
    }

    public void handleHdfNative(int cmd) {
        if (AmigaHostDirectory.trap(this, cmd)) return;
        hdfNativeTrapCount++;
        int type = (cmd >>> 16) & 0xFFFF;
        int op = cmd & 0xFFFF;
        if (type == 2 && op == 1) {
            buildHdfDiagResidents();
            return;
        }
        if (type == 2 && op == 2) {
            buildAndPublishHdfBootNodes(cpu.getAReg(0) & 0x00FFFFFF);
            return;
        }
        if (type == 2 && op == 3) {
            System.out.println("[A500] Zorro-II HDF BootPoint entered");
            return;
        }
        if (type == 1) {
            switch (op) {
                case 2:
                    hdfOpen();
                    break;
                case 3:
                    hdfClose();
                    break;
                case 4:
                    /* expunge */ break;
                case 5:
                    /* null */ break;
                case 6:
                    hdfBeginIO();
                    break;
                case 7:
                    cpu.setDReg(0, -3);
                    break;
            }
        }
    }

    int getHdfNativeTrapCount() {
        return hdfNativeTrapCount;
    }

    /**
     * Normal KS 1.3 expansion diagnostics pass writable resident storage in A2. Building the
     * ROMTags there and returning their end in A0 lets expansion.library scan and initialize them.
     * Direct ResModules injection is WinUAE's separate KS 1.2 compatibility path and corrupts the
     * KS 1.3 boot sequence.
     */
    private void buildHdfDiagResidents() {
        int diagBase = cpu.getAReg(2) & 0x00FFFFFF;
        // A2 is the copied DiagArea header, not free resident storage.
        // Preserve its boot vector and flags for strap's later validation.
        int resident = diagBase + 0x20;
        if (resident == 0 || resident >= 0xF00000) {
            cpu.setDReg(0, 0);
            return;
        }
        resident = writeHdfDiagResident(resident, 0x00F00000, 0x040, 0x200);
        resident = writeHdfDiagResident(resident, 0x00F00000, 0x240, 0x340);
        hdfExpansionBase = cpu.getAReg(5) & 0x00FFFFFF;
        hdfConfigDev = cpu.getAReg(3) & 0x00FFFFFF;
        hdfBootNodesBuilt = false;
        pendingHdfBootNodes.clear();
        cpu.setAReg(0, resident);
        cpu.setDReg(0, 1);
        System.out.printf("[A500] Zorro-II HDF DiagArea built residents through $%06x%n", resident);
    }

    private int writeHdfDiagResident(int dst, int romBase, int source, int endSkip) {
        int src = romBase + source;
        gary.writeWord(dst, 0x4AFC);
        gary.writeLong(dst + 2, dst);
        gary.writeLong(dst + 6, dst + 0x1A);
        gary.writeByte(dst + 10, gary.readByte(src + 10));
        gary.writeByte(dst + 11, gary.readByte(src + 11));
        gary.writeByte(dst + 12, gary.readByte(src + 12));
        gary.writeByte(dst + 13, gary.readByte(src + 13));
        gary.writeLong(dst + 14, gary.readLong(src + 14));
        gary.writeLong(dst + 18, gary.readLong(src + 18));
        gary.writeLong(dst + 22, gary.readLong(src + 22));
        return dst + 0x1A;
    }

    /**
     * KS 1.3 does not discover RDB partitions merely because a device resident exists. A real
     * autoboot controller creates DeviceNodes from the PART blocks, loads a matching filesystem
     * from FSHD/LSEG when DOS does not provide it, and queues BootNodes in expansion.library's
     * MountList. The resident initializer allocates separate public memory: placing the filesystem
     * behind the ROMTags would make expansion.library scan executable data as additional
     * diagnostics.
     */
    private void buildAndPublishHdfBootNodes(int storageBase) {
        int deviceBase = gary.readLong(cpu.getAReg(7) + 8);
        System.out.printf(
                "[A500] Device init base=%06x name=%08x type=%02x flags=%02x%n",
                deviceBase,
                gary.readLong(deviceBase + 10),
                gary.readByte(deviceBase + 8),
                gary.readByte(deviceBase + 14));
        if (hdfBootNodesBuilt || storageBase == 0 || hdfExpansionBase == 0 || hdfConfigDev == 0) {
            return;
        }
        hdfBootNodesBuilt = true;
        gary.writeLong(hdfConfigDev + 44, deviceBase); // cd_Driver
        pendingHdfBootNodes.clear();
        DiagArena arena = new DiagArena(storageBase, storageBase + 0x4000);
        Map<Integer, Integer> filesystems = new HashMap<>();
        HardfileImage[] hardfiles = gary.getHardfiles();
        for (int unit = 0; unit < hardfiles.length; unit++) {
            HardfileImage hdf = hardfiles[unit];
            if (hdf == null) {
                continue;
            }
            try {
                byte[] rdb = findRdb(hdf);
                if (rdb == null) {
                    continue;
                }
                int partBlock = be32(rdb, 7 * 4);
                int fsBlock = be32(rdb, 8 * 4);
                int guard = 0;
                while (partBlock != -1 && guard++ < 128) {
                    byte[] part = readHdfBlock(hdf, partBlock);
                    if (be32(part, 0) != 0x50415254) { // PART
                        break;
                    }
                    int next = be32(part, 4 * 4);
                    int flags = be32(part, 5 * 4);
                    if ((flags & 2) == 0) {
                        createRdbBootNode(
                                hdf,
                                unit,
                                part,
                                fsBlock,
                                hdfConfigDev,
                                hdfExpansionBase,
                                arena,
                                filesystems);
                    }
                    partBlock = next;
                }
            } catch (IOException | IllegalArgumentException ex) {
                System.err.printf("[A500] HDF%d RDB autoboot ignored: %s%n", unit, ex.getMessage());
            }
        }
        System.out.printf(
                "[A500] RDB bootstrap storage used through $%06x (%d bytes)%n",
                arena.position(), arena.position() - storageBase);
        publishHdfBootNodes();
    }

    private void createRdbBootNode(
            HardfileImage hdf,
            int unit,
            byte[] part,
            int fsBlock,
            int configDev,
            int expansionBase,
            DiagArena arena,
            Map<Integer, Integer> filesystems)
            throws IOException {
        int nameLength = Math.min(part[36] & 0xFF, 30);
        if (nameLength == 0 || 37 + nameLength > part.length) {
            return;
        }
        String name =
                new String(part, 37, nameLength, java.nio.charset.StandardCharsets.ISO_8859_1);
        int[] env = new int[17];
        for (int i = 0; i < env.length; i++) {
            env[i] = be32(part, 128 + i * 4);
        }
        int dosType = env[16];
        if (dosType == 0 || dosType == -1) {
            return;
        }

        int segList = filesystems.getOrDefault(dosType, 0);
        byte[] fshd = null;
        if (segList == 0) {
            fshd = findFileSystemHeader(hdf, fsBlock, dosType);
            if (fshd != null) {
                byte[] executable = loadLsegChain(hdf, be32(fshd, 72));
                segList = relocateHunks(executable, arena);
                if (segList != 0) {
                    filesystems.put(dosType, segList);
                }
            }
        } else {
            fshd = findFileSystemHeader(hdf, fsBlock, dosType);
        }

        int deviceNode = arena.alloc(44);
        int startup = arena.alloc(16);
        int environment = arena.alloc(env.length * 4);
        int dosName = putBstr(arena, name);
        int deviceName = putBstr(arena, "uaehf.device");
        int bootNode = arena.alloc(20);

        gary.writeLong(deviceNode + 20, 4000);
        gary.writeLong(deviceNode + 24, 10);
        gary.writeLong(deviceNode + 28, startup >>> 2);
        gary.writeLong(deviceNode + 32, segList);
        gary.writeLong(deviceNode + 36, -1);
        gary.writeLong(deviceNode + 40, dosName >>> 2);

        gary.writeLong(startup, unit);
        gary.writeLong(startup + 4, deviceName >>> 2);
        gary.writeLong(startup + 8, environment >>> 2);
        gary.writeLong(startup + 12, 0);
        for (int i = 0; i < env.length; i++) {
            gary.writeLong(environment + i * 4, env[i]);
        }

        // FileSysHeader patch flags supply GlobalVec and, on some images,
        // other DeviceNode defaults.  The actual relocated SegList always
        // replaces the on-disk LSEG block number in patch slot 7.
        if (fshd != null) {
            int patchFlags = be32(fshd, 40);
            for (int i = 0; i < 32 && 44 + i * 4 + 4 <= fshd.length; i++) {
                if ((patchFlags & (1 << i)) != 0 && i != 7) {
                    gary.writeLong(deviceNode + 4 + i * 4, be32(fshd, 44 + i * 4));
                }
            }
            gary.writeLong(deviceNode + 32, segList);
        }

        int priority = (byte) env[15];
        gary.writeByte(bootNode + 8, 0x10); // NT_BOOTNODE
        gary.writeByte(bootNode + 9, priority);
        gary.writeLong(bootNode + 10, configDev);
        gary.writeLong(bootNode + 16, deviceNode);
        pendingHdfBootNodes.add(new int[] {expansionBase + 74, bootNode, priority});
        System.out.printf(
                "[A500] RDB %s: HDF%d DOS=$%08x pri=%d fs=$%06x%n",
                name, unit, dosType, priority, segList << 2);
    }

    private void publishHdfBootNodes() {
        if (pendingHdfBootNodes.isEmpty()) {
            return;
        }
        // Claim the board.  Strap rejects BootNodes whose ConfigDev still
        // carries CDF_CONFIGME, because that means no driver bound to it.
        gary.writeByte(hdfConfigDev + 14, gary.readByte(hdfConfigDev + 14) & ~0x02);
        for (int[] boot : pendingHdfBootNodes) {
            enqueueBootNode(boot[0], boot[1], boot[2]);
        }
        System.out.printf("[A500] Published %d RDB BootNode(s)%n", pendingHdfBootNodes.size());
        pendingHdfBootNodes.clear();
    }

    private byte[] findRdb(HardfileImage hdf) throws IOException {
        long limit = Math.min(16, hdf.getSectorCount());
        for (int block = 0; block < limit; block++) {
            byte[] data = readHdfBlock(hdf, block);
            if (be32(data, 0) == 0x5244534B) { // RDSK
                return data;
            }
        }
        return null;
    }

    private byte[] findFileSystemHeader(HardfileImage hdf, int block, int dosType)
            throws IOException {
        for (int guard = 0; block != -1 && guard < 128; guard++) {
            byte[] data = readHdfBlock(hdf, block);
            if (be32(data, 0) != 0x46534844) { // FSHD
                return null;
            }
            if (be32(data, 32) == dosType
                    || ((dosType & 0xFFFFFF00) == 0x444F5300
                            && (be32(data, 32) & 0xFFFFFF00) == 0x444F5300
                            && (dosType >>> 8) == (be32(data, 32) >>> 8))) {
                return data;
            }
            block = be32(data, 16);
        }
        return null;
    }

    private byte[] loadLsegChain(HardfileImage hdf, int block) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int guard = 0; block != -1 && guard < 512; guard++) {
            byte[] data = readHdfBlock(hdf, block);
            if (be32(data, 0) != 0x4C534547) { // LSEG
                throw new IOException("invalid LSEG block " + block);
            }
            out.write(data, 20, data.length - 20);
            int next = be32(data, 16);
            if (next == block) {
                throw new IOException("cyclic LSEG chain");
            }
            block = next;
        }
        return out.toByteArray();
    }

    /** Relocate an Amiga HUNK executable and return its first SegList BPTR. */
    private int relocateHunks(byte[] executable, DiagArena arena) {
        int p = 0;
        if (readLong(executable, p) != 0x000003F3) {
            throw new IllegalArgumentException("RDB filesystem is not a HUNK executable");
        }
        p += 4;
        while (readLong(executable, p) != 0) {
            int words = readLong(executable, p) & 0x00FFFFFF;
            p += 4 + words * 4;
        }
        p += 4;
        int tableSize = readLong(executable, p);
        p += 4;
        int first = readLong(executable, p);
        p += 4;
        int last = readLong(executable, p);
        p += 4;
        int count = last - first + 1;
        if (count <= 0 || count > tableSize || count > 256) {
            throw new IllegalArgumentException("invalid HUNK table");
        }
        int[] segments = new int[count];
        for (int i = 0; i < count; i++) {
            int longs = readLong(executable, p) & 0x3FFFFFFF;
            p += 4;
            int allocation = arena.alloc(longs * 4 + 8);
            gary.writeLong(allocation, longs * 4 + 8);
            segments[i] = allocation + 4;
            if (i > 0) {
                gary.writeLong(segments[i - 1], segments[i] >>> 2);
            }
        }
        for (int hunk = 0; hunk < count; hunk++) {
            int type = readLong(executable, p) & 0x3FFFFFFF;
            p += 4;
            int longs = readLong(executable, p);
            p += 4;
            int destination = segments[hunk] + 4;
            if (type == 0x3E9 || type == 0x3EA) { // CODE/DATA
                for (int i = 0; i < longs * 4; i++) {
                    gary.writeByte(destination + i, executable[p + i] & 0xFF);
                }
                p += longs * 4;
            } else if (type != 0x3EB) { // BSS
                throw new IllegalArgumentException(
                        "unsupported HUNK $" + Integer.toHexString(type));
            }
            for (; ; ) {
                type = readLong(executable, p) & 0x3FFFFFFF;
                p += 4;
                if (type == 0x3EC) { // RELOC32
                    for (; ; ) {
                        int relocs = readLong(executable, p);
                        p += 4;
                        if (relocs == 0) break;
                        int target = readLong(executable, p);
                        p += 4;
                        if (target < first || target > last) {
                            throw new IllegalArgumentException("invalid relocation target");
                        }
                        int targetBase = segments[target - first] + 4;
                        for (int i = 0; i < relocs; i++) {
                            int offset = readLong(executable, p);
                            p += 4;
                            gary.writeLong(
                                    destination + offset,
                                    gary.readLong(destination + offset) + targetBase);
                        }
                    }
                } else if (type == 0x3F0) { // SYMBOL
                    for (; ; ) {
                        int words = readLong(executable, p) & 0x00FFFFFF;
                        p += 4;
                        if (words == 0) break;
                        p += words * 4 + 4;
                    }
                } else if (type == 0x3F1) { // DEBUG
                    int words = readLong(executable, p);
                    p += 4 + words * 4;
                } else if (type == 0x3F2) { // END
                    break;
                } else {
                    throw new IllegalArgumentException(
                            "unsupported relocation HUNK $" + Integer.toHexString(type));
                }
            }
        }
        return segments[0] >>> 2;
    }

    private void enqueueBootNode(int list, int node, int priority) {
        int current = gary.readLong(list);
        int tail = list + 4;
        int guard = 0;
        while (current != tail
                && current != 0
                && guard++ < 256
                && (byte) gary.readByte(current + 9) >= priority) {
            current = gary.readLong(current);
        }
        if (current == 0) {
            return;
        }
        int predecessor = gary.readLong(current + 4);
        System.out.printf(
                "[A500] MountList=$%06x head=$%06x tailPred=$%06x; ConfigDev=$%06x flags=$%02x type=$%02x romFlags=$%02x diag=$%06x driver=$%06x%n",
                list,
                gary.readLong(list),
                gary.readLong(list + 8),
                hdfConfigDev,
                gary.readByte(hdfConfigDev + 14),
                gary.readByte(hdfConfigDev + 16),
                gary.readByte(hdfConfigDev + 18),
                gary.readLong(hdfConfigDev + 28),
                gary.readLong(hdfConfigDev + 44));
        gary.writeLong(node, current);
        gary.writeLong(node + 4, predecessor);
        gary.writeLong(predecessor, node);
        gary.writeLong(current + 4, node);
        System.out.printf(
                "[A500] MountList inserted node=$%06x head=$%06x tailPred=$%06x%n",
                node, gary.readLong(list), gary.readLong(list + 8));
    }

    private int putBstr(DiagArena arena, String value) {
        byte[] bytes = value.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        int address = arena.alloc(bytes.length + 2);
        gary.writeByte(address, Math.min(255, bytes.length));
        for (int i = 0; i < bytes.length && i < 255; i++) {
            gary.writeByte(address + 1 + i, bytes[i] & 0xFF);
        }
        return address;
    }

    private byte[] readHdfBlock(HardfileImage hdf, int block) throws IOException {
        if (block < 0 || Integer.toUnsignedLong(block) >= hdf.getSectorCount()) {
            throw new IOException("RDB block outside image: " + Integer.toUnsignedString(block));
        }
        byte[] data = new byte[HardfileImage.SECTOR_SIZE];
        hdf.readSector(Integer.toUnsignedLong(block), data);
        return data;
    }

    private static int be32(byte[] data, int offset) {
        if (offset < 0 || offset + 4 > data.length) {
            throw new IllegalArgumentException("RDB field outside block");
        }
        return ((data[offset] & 0xFF) << 24)
                | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }

    private static int readLong(byte[] data, int offset) {
        return be32(data, offset);
    }

    private static int align4(int value) {
        return (value + 3) & ~3;
    }

    private static final class DiagArena {
        private int next;
        private final int end;

        DiagArena(int first, int end) {
            this.next = align4(first);
            this.end = end;
        }

        int alloc(int bytes) {
            int address = align4(next);
            long after = (long) address + align4(bytes);
            if (bytes < 0 || after > end) {
                throw new IllegalArgumentException("Zorro-II diagnostic storage exhausted");
            }
            next = (int) after;
            return address;
        }

        int position() {
            return next;
        }
    }

    private void hdfOpen() {
        int ioReq = cpu.getAReg(1);
        int unit = cpu.getDReg(0);
        int a6 = cpu.getAReg(6);
        HardfileImage[] hdfs = gary.getHardfiles();
        if (unit >= 0 && unit < hdfs.length && hdfs[unit] != null) {
            int cnt = gary.readWord(a6 + 32);
            gary.writeWord(a6 + 32, (cnt + 1) & 0xFFFF);
            gary.writeLong(ioReq + 24, unit);
            gary.writeByte(ioReq + 31, 0);
            gary.writeByte(ioReq + 8, 7);
            cpu.setDReg(0, 0);
        } else {
            gary.writeLong(ioReq + 20, -1);
            gary.writeByte(ioReq + 31, -1);
            cpu.setDReg(0, -1);
        }
    }

    private void hdfClose() {
        int a6 = cpu.getAReg(6);
        int cnt = gary.readWord(a6 + 32);
        if (cnt > 0) {
            gary.writeWord(a6 + 32, cnt - 1);
        }
    }

    private void hdfBeginIO() {
        int ioReq = cpu.getAReg(1);
        int unit = gary.readLong(ioReq + 24);
        int cmd = gary.readWord(ioReq + 28);
        gary.writeByte(ioReq + 8, 5);
        gary.writeByte(ioReq + 31, 0);
        gary.writeLong(ioReq + 32, 0);
        HardfileImage[] hdfs = gary.getHardfiles();
        HardfileImage hdf = (unit >= 0 && unit < hdfs.length) ? hdfs[unit] : null;
        if (hdf == null) {
            gary.writeByte(ioReq + 31, -1);
        } else {
            switch (cmd) {
                case 15: // TD_PROTSTATUS: never advertise read-only media as writable.
                    gary.writeLong(ioReq + 32, hdf.isReadOnly() ? -1 : 0);
                    break;
                case 2:
                    gary.pulseHardDrive(unit);
                    hdfRead(ioReq, hdf);
                    break;
                case 3:
                case 11:
                    gary.pulseHardDrive(unit);
                    hdfWrite(ioReq, hdf);
                    break;
                default:
                    gary.writeLong(ioReq + 32, 0);
                    break;
            }
        }
        // Preserve the caller's IOF_QUICK. SendIO requests require ReplyMsg
        // even when the host completed the transfer synchronously.
    }

    private void hdfRead(int ioReq, HardfileImage hdf) {
        gary.hardDriveAccess(
                gary.readLong(ioReq + 24),
                Integer.toUnsignedLong(gary.readLong(ioReq + 44)) / 512,
                Math.max(1, gary.readLong(ioReq + 36) / 512));
        int dataPtr = gary.readLong(ioReq + 40);
        int offset = gary.readLong(ioReq + 44);
        int length = gary.readLong(ioReq + 36);
        if ((dataPtr & 1) != 0 || (offset & 511) != 0 || (length & 511) != 0) {
            gary.writeByte(ioReq + 31, -3);
            return;
        }
        byte[] sector = new byte[HardfileImage.SECTOR_SIZE];
        int done = 0;
        long lba = Integer.toUnsignedLong(offset) / HardfileImage.SECTOR_SIZE;
        int cnt = length / HardfileImage.SECTOR_SIZE;
        for (int i = 0; i < cnt; i++, lba++) {
            try {
                hdf.readSector(lba, sector);
            } catch (IOException e) {
                gary.writeByte(ioReq + 31, -2);
                gary.writeLong(ioReq + 32, done);
                return;
            }
            for (byte b : sector) {
                gary.writeByte(dataPtr++, b & 0xFF);
            }
            done += HardfileImage.SECTOR_SIZE;
        }
        gary.writeLong(ioReq + 32, done);
    }

    private void hdfWrite(int ioReq, HardfileImage hdf) {
        gary.hardDriveAccess(
                gary.readLong(ioReq + 24),
                Integer.toUnsignedLong(gary.readLong(ioReq + 44)) / 512,
                Math.max(1, gary.readLong(ioReq + 36) / 512));
        if (hdf.isReadOnly()) {
            gary.writeByte(ioReq + 31, 28); // TDERR_WriteProt, not IOERR_ABORTED.
            return;
        }
        int dataPtr = gary.readLong(ioReq + 40);
        int offset = gary.readLong(ioReq + 44);
        int length = gary.readLong(ioReq + 36);
        if ((dataPtr & 1) != 0 || (offset & 511) != 0 || (length & 511) != 0) {
            gary.writeByte(ioReq + 31, -3);
            return;
        }
        byte[] sector = new byte[HardfileImage.SECTOR_SIZE];
        int done = 0;
        long lba = Integer.toUnsignedLong(offset) / HardfileImage.SECTOR_SIZE;
        int cnt = length / HardfileImage.SECTOR_SIZE;
        for (int i = 0; i < cnt; i++, lba++) {
            for (int b = 0; b < HardfileImage.SECTOR_SIZE; b++) {
                sector[b] = (byte) gary.readByte(dataPtr++);
            }
            try {
                hdf.writeSector(lba, sector);
            } catch (IOException e) {
                gary.writeByte(ioReq + 31, -2);
                gary.writeLong(ioReq + 32, done);
                return;
            }
            done += HardfileImage.SECTOR_SIZE;
        }
        gary.writeLong(ioReq + 32, done);
    }
}
