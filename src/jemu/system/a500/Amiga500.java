/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Amiga 500 hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a500;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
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

public class Amiga500 extends Computer {

    protected static final boolean DEBUG_STATE = false;
    public static final int CPU_CLOCK = 7_093_790;
    public static final int AUDIO_TEST = 0x40000000;
    public static final int DISPLAY_WIDTH = Denise.OUT_WIDTH;
    public static final int DISPLAY_HEIGHT = Denise.OUT_HEIGHT;

    private static final int PAL_LINES = 313;
    private static final int CPU_CYCLES_PER_LINE = 454;
    private static final int CIA_DIVIDER = 10;
    private static final int DEFAULT_SLOW_RAM = 512 * 1024;

    public static int NUM_FLOPPY_DRIVES = 4;

    private final AmigaCpu cpu;
    private final Gary gary;
    private final AmigaChipset chipset;
    private final CIA8520 ciaA;
    private final CIA8520 ciaB;
    private final AmigaFloppyDrive[] floppies;
    private final Drive[] floppyDrives;
    private final AmigaMouse mouse;
    private final AmigaJoystick joystick;
    private final AmigaKeyboard keyboard;
    private final AmigaInputReplay inputReplay;
    private final AmigaRenderer renderer;
    private final Disassembler disassembler = new Diss68000();

    private long cyclesInLine;
    private int scanline;
    private int ciaDivider;

    public Amiga500(String name) {
        super(name);
        setBasePath("a500");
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
        configureRam(Gary.CHIP_RAM[Gary.MAX_CHIP_RAM], Gary.SLOW_RAM[2], Gary.FAST_RAM[0]);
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
        for (String romName :
                new String[] {"kick13.rom", "kick20.rom", "kick30.rom", "kick31.rom"}) {
            kick = getRom(romPath + romName);
            if (kick != null && kick.length > 0) {
                loadedRom = romName;
                break;
            }
        }
        if (kick == null || kick.length == 0) {
            throw new RuntimeException("No Kickstart ROM found in: " + romPath);
        }

        System.out.println("[A500] Kickstart: " + loadedRom + " (" + kick.length + " bytes)");
        gary.setKickstart(kick);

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
        inputReplay.stop();
        saveAllFloppyImages();
        chipset.dispose();
        super.dispose();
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

    void setOverlay(boolean enabled) {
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

    int readCIA(int address) {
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

    int readCIAWord(int address) {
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

    void writeCIAWord(int address, int value) {
        int reg = (address >>> 8) & 0x0F;
        value &= 0xFFFF;
        if ((address & 0x001000) == 0) {
            ciaA.write(reg, value & 0xFF);
        }
        if ((address & 0x002000) == 0) {
            ciaB.write(reg, (value >>> 8) & 0xFF);
        }
    }

    void writeCIA(int address, int value) {
        int reg = (address >>> 8) & 0x0F;
        if ((address & 0x001000) == 0) {
            ciaA.write(reg, value);
        }
        if ((address & 0x002000) == 0) {
            ciaB.write(reg, value);
        }
    }

    Gary getGary() {
        return gary;
    }

    AmigaChipset getChipset() {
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

    AmigaFloppyDrive[] getFloppies() {
        return floppies;
    }

    void requestCiaInterrupt(boolean ciaAInterrupt) {
        chipset.requestInterrupt(ciaAInterrupt ? Agnus.INT_PORTS : Agnus.INT_EXTER);
    }

    /** The selected floppy's active-low INDEX edge is wired to CIA-B FLAG. */
    void requestDiskIndexInterrupt() {
        ciaB.raiseFlagInterrupt();
    }

    void updateInterrupts() {
        hardwareIrqUpdatePending = false;
        cpu.setIPL(chipset.getInterruptLevel());
    }

    void updateHardwareInterrupts() {
        if (!hardwareIrqUpdatePending) {
            hardwareIrqDelayCycles = HARDWARE_IRQ_LATENCY_CYCLES;
            hardwareIrqUpdatePending = true;
        }
    }

    volatile boolean isLoading = false;

    @Override
    public void loadFileImpl(final int type, final String name) throws Exception {
        if (isLoading) {
            return;
        }
        String lowerName = name.toLowerCase();
        if (lowerName.endsWith(".state") || lowerName.endsWith(".a5s")) {
            try {
                loadStateAtomically(name);
            } catch (Exception ex) {
                System.err.println("[A500] Save-state load failed: " + ex.getMessage());
                ex.printStackTrace();
            }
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
            File base = new File("a500");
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

    void dispatchReplayKey(int key, int keyLocation, boolean pressed) {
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
        int slot = SaveStateManager.getLastSavedSlot();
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
    void rebaseHostTimingAfterStateRestore() {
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
        int slot = SaveStateManager.getNextSaveSlot();
        try {
            saveSlotState(slot);
            showStatus("Quick Save → Slot " + slot + " ✓");
        } catch (IOException ex) {
            showStatus("Save State error: " + ex.getMessage());
            ex.printStackTrace();
        }
    }

    void loadSlot(int slot) {
        String path = new SaveStateManager.SlotInfo(slot).getStatePath();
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
    void saveSlotState(int slot) throws IOException {
        boolean resume = pauseEmulationForStateChange();
        try {
            String[] floppyPaths = captureFloppyPaths();
            // Save exactly the complete frame held by the UI.  Denise's
            // internal scanline buffers may already be preparing the next
            // frame and are therefore not a reliable thumbnail source.
            BufferedImage thumbnailSource =
                    display != null ? display.getImage() : captureScreenshot();
            SaveStateManager.saveSlotMeta(slot, thumbnailSource, floppyPaths);

            AmigaSaveState state = new AmigaSaveState();
            state.capture(this);
            state.setFloppyPaths(floppyPaths);
            state.saveToFile(new SaveStateManager.SlotInfo(slot).getStatePath());
        } finally {
            resumeEmulationAfterStateChange(resume);
        }
    }

    /** Restores CPU, chipset and media as one indivisible state change. */
    private void loadStateAtomically(String path) throws IOException {
        boolean resume = pauseEmulationForStateChange();
        try {
            resetMachineWhilePaused();
            AmigaSaveState state = AmigaSaveState.loadFromFile(path);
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
        HardfileImage[] hdfs = gary.getHardfiles();

        String[] colNames = {"Slot", "File", "Size", "Status"};
        DefaultTableModel model =
                new DefaultTableModel(colNames, 0) {
                    @Override
                    public boolean isCellEditable(int r, int c) {
                        return false;
                    }
                };
        refreshHdfTable(model, hdfs);

        JTable table = new JTable(model);
        table.setRowHeight(20);
        table.getColumnModel().getColumn(0).setMaxWidth(40);
        table.getColumnModel().getColumn(2).setMaxWidth(70);
        table.getColumnModel().getColumn(3).setMaxWidth(90);

        JButton btnMount = new JButton("Mount...");
        JButton btnUnmount = new JButton("Unmount");
        JButton btnNew = new JButton("Create new...");
        JButton btnClose = new JButton("Close");

        btnMount.addActionListener(
                ev -> {
                    int slot = table.getSelectedRow();
                    if (slot < 0) {
                        slot = firstFreeSlot(hdfs);
                    }
                    if (slot < 0) {
                        JOptionPane.showMessageDialog(null, "All 4 slots occupied.");
                        return;
                    }
                    JFileChooser fc = new JFileChooser();
                    fc.setDialogTitle("Select HDF file (Slot HD" + slot + ")");
                    fc.setFileFilter(new FileNameExtensionFilter("Amiga Hardfile (*.hdf)", "hdf"));
                    if (fc.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        try {
                            gary.mountHardfile(
                                    slot,
                                    new HardfileImage(fc.getSelectedFile().getAbsolutePath()));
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
                    refreshHdfTable(model, gary.getHardfiles());
                });

        btnNew.addActionListener(
                ev -> {
                    int slot = table.getSelectedRow();
                    if (slot < 0) {
                        slot = firstFreeSlot(hdfs);
                    }
                    if (slot < 0) {
                        JOptionPane.showMessageDialog(null, "All 4 slots occupied.");
                        return;
                    }
                    JFileChooser fc = new JFileChooser();
                    fc.setDialogTitle("Create new HDF file (Slot HD" + slot + ")");
                    fc.setFileFilter(new FileNameExtensionFilter("Amiga Hardfile (*.hdf)", "hdf"));
                    fc.setSelectedFile(new File("hd" + slot + ".hdf"));
                    if (fc.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                        JSpinner sz = new JSpinner(new SpinnerNumberModel(20, 1, 2048, 1));
                        int res =
                                JOptionPane.showConfirmDialog(
                                        null,
                                        new Object[] {"Size in MB:", sz},
                                        "HDF Size",
                                        JOptionPane.OK_CANCEL_OPTION);
                        if (res == JOptionPane.OK_OPTION) {
                            long bytes = ((Number) sz.getValue()).longValue() * 1024 * 1024;
                            String path = fc.getSelectedFile().getAbsolutePath();
                            if (!path.toLowerCase().endsWith(".hdf")) {
                                path += ".hdf";
                            }
                            try {
                                gary.mountHardfile(slot, HardfileImage.create(path, bytes));
                                refreshHdfTable(model, gary.getHardfiles());
                                JOptionPane.showMessageDialog(
                                        null,
                                        "HDF created: "
                                                + path
                                                + "\n"
                                                + "Note: An OS device driver is required for access.");
                            } catch (IOException ex) {
                                JOptionPane.showMessageDialog(null, "Error: " + ex.getMessage());
                            }
                        }
                    }
                });

        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        btnPanel.add(btnMount);
        btnPanel.add(btnUnmount);
        btnPanel.add(btnNew);
        btnPanel.add(btnClose);

        JPanel main = new JPanel(new BorderLayout(5, 5));
        main.add(new JLabel("Harddrive slots (HD0–HD3):"), BorderLayout.NORTH);
        main.add(new JScrollPane(table), BorderLayout.CENTER);
        main.add(btnPanel, BorderLayout.SOUTH);

        JDialog dlg = new JDialog((JFrame) null, "Harddrive Manager (CTRL+F11)", true);
        dlg.setContentPane(main);
        dlg.setSize(560, 200);
        dlg.setLocationRelativeTo(null);
        btnClose.addActionListener(ev -> dlg.dispose());
        dlg.setVisible(true);
    }

    private void refreshHdfTable(DefaultTableModel model, HardfileImage[] hdfs) {
        model.setRowCount(0);
        for (int i = 0; i < hdfs.length; i++) {
            HardfileImage h = hdfs[i];
            if (h != null) {
                long mb = (h.getSectorCount() * 512L) / (1024 * 1024);
                model.addRow(new Object[] {"HD" + i, h.getFileName(), mb + " MB", "Mounted"});
            } else {
                model.addRow(new Object[] {"HD" + i, "[empty]", "-", "Empty"});
            }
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

        romW(rom, 0x040, 0x4AFC);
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
        romL(rom, 0x08C, BASE + 0x160);

        romW(rom, 0x0C0, 0xFFFF);
        romL(rom, 0x0C2, BASE + 0x170);
        romL(rom, 0x0C6, BASE + 0x17C);
        romL(rom, 0x0CA, BASE + 0x188);
        romL(rom, 0x0CE, BASE + 0x194);
        romL(rom, 0x0D2, BASE + 0x1A0);
        romL(rom, 0x0D6, BASE + 0x1C4);
        romL(rom, 0x0DA, 0xFFFFFFFF);

        int dt = 0x100;
        romW(rom, dt, 0xE000 | 8);
        dt += 2;
        romW(rom, dt, 3 << 8);
        dt += 2;
        romW(rom, dt, 0xC000 | 10);
        dt += 2;
        romL(rom, dt, BASE + 0x000);
        dt += 4;
        romW(rom, dt, 0xE000 | 14);
        dt += 2;
        romW(rom, dt, 6 << 8);
        dt += 2;
        romW(rom, dt, 0xD000 | 20);
        dt += 2;
        romW(rom, dt, 4);
        dt += 2;
        romW(rom, dt, 0xD000 | 22);
        dt += 2;
        romW(rom, dt, 0);
        dt += 2;
        romW(rom, dt, 0xC000 | 24);
        dt += 2;
        romL(rom, dt, BASE + 0x010);
        dt += 4;
        romW(rom, dt, 0x0000);

        romW(rom, 0x160, 0x4E75);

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

        System.out.println("[A500] HDF driver successfully installed at $F00000");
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

    void handleHdfNative(int cmd) {
        int type = (cmd >>> 16) & 0xFFFF;
        int op = cmd & 0xFFFF;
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
        HardfileImage[] hdfs = gary.getHardfiles();
        HardfileImage hdf = (unit >= 0 && unit < hdfs.length) ? hdfs[unit] : null;
        if (hdf == null) {
            gary.writeByte(ioReq + 31, -1);
        } else {
            switch (cmd) {
                case 2:
                    hdfRead(ioReq, hdf);
                    break;
                case 3:
                case 11:
                    hdfWrite(ioReq, hdf);
                    break;
                default:
                    gary.writeLong(ioReq + 32, 0);
                    break;
            }
        }
        gary.writeByte(ioReq + 30, gary.readByte(ioReq + 30) | 1);
    }

    private void hdfRead(int ioReq, HardfileImage hdf) {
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
