/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Main-window menus; extras are derived from the currently active machine.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import jemu.core.device.*;
import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.io.*;
import java.util.*;
/** Main-window menus; extras are derived from the currently active machine. */
public final class JEMUMenuBar extends JMenuBar {
    final JMenu ieeeDriveMode = new JMenu("IEEE drive emulation");
    final JRadioButtonMenuItem ieeeDirect = new JRadioButtonMenuItem("Direct IEEE (file service)"),
            ieeeLow = new JRadioButtonMenuItem("Low-Level (drive CPU)");
    final JMenuItem romSelector = new JMenuItem("ROM selector...");
    final JMenuItem cassette = new JMenuItem("Cassette controls...");
    final JMenu diskDrives = new JMenu("Disk drives");
    String diskSignature = "";
    final EmulatorMenuHost host;
    final JMenu extras = new JMenu("Extras"),
            programs = new JMenu("Programs"),
            tools = new JMenu("Tools");
    final JCheckBoxMenuItem pause = new JCheckBoxMenuItem("Pause"),
            crt = new JCheckBoxMenuItem("CRT filter"),
            skip = new JCheckBoxMenuItem("Automatic frameskip"),
            border = new JCheckBoxMenuItem("Decorative border");
    final JMenuItem assembler = new JMenuItem("Z80 Assembler...");
    final JMenuItem assembler6502 = new JMenuItem("6502 Assembler...");
    MOS6502AssemblerFrame editor6502;
    Computer last, toolsComputer;
    boolean toolsInitialized, toolsAssembler, tools6502;
    Z80AssemblerFrame editor;
    jemu.tools.wav2cpc.WAVtoCPC wav2cpc;
    jemu.tools.mod2mdl.ModConverterFrame mod2mdl;
    jemu.tools.plusvideo.PlusVideoFrame plusVideo;
    jemu.tools.sid2cpc.Studio sid2cpc;

    static final class Shortcut {
        final String label, method;
        final int key, modifiers;

        Shortcut(String label, int key, int modifiers) {
            this.label = label;
            this.key = key;
            this.modifiers = modifiers;
            this.method = null;
        }

        Shortcut(String label, String method) {
            this.label = label;
            this.method = method;
            key = modifiers = 0;
        }
    }

    public JEMUMenuBar(JEMU host) {
        this(new ClassicMenuHost(host));
    }

    public JEMUMenuBar(EmulatorMenuHost host) {
        this.host = host;
        JMenu file = new JMenu("File");
        item(file, "Open emulator file...", () -> open());
        file.add(diskDrives);
        file.add(cassette);
        cassette.addActionListener(e -> TapeControlsDialog.show(host.getComputer()));
        item(
                file,
                "Eject last medium and restart",
                () -> {
                    host.ejectLastMedia();
                    refresh();
                    focus();
                });
        file.add(programs);
        item(file, "Save screenshot...", () -> screenshot());
        file.addSeparator();
        item(
                file,
                "Close",
                () -> {
                    Window window = SwingUtilities.getWindowAncestor(host.menuComponent());
                    if (window != null)
                        window.dispatchEvent(new WindowEvent(window, WindowEvent.WINDOW_CLOSING));
                });
        add(file);
        JMenu emulation = new JMenu("Emulation");
        emulation.add(pause);
        pause.addActionListener(
                e -> {
                    Computer c = host.getComputer();
                    if (c != null) {
                        if (pause.isSelected()) c.stop();
                        else c.start();
                    }
                    focus();
                });
        item(
                emulation,
                "Reset",
                () -> {
                    if (host.getComputer() != null) host.getComputer().reset();
                    focus();
                });
        add(emulation);
        JMenu system = new JMenu("Computer");
        Map<String, JMenu> brands = new TreeMap<String, JMenu>(String.CASE_INSENSITIVE_ORDER);
        ButtonGroup group = new ButtonGroup();
        for (ComputerDescriptor desc : Computer.COMPUTERS)
            if (desc.shown) {
                JMenu brand = brands.get(desc.brand);
                if (brand == null) {
                    brand = new JMenu(desc.brand);
                    brands.put(desc.brand, brand);
                }
                JRadioButtonMenuItem choice = new JRadioButtonMenuItem(desc.name);
                choice.putClientProperty("computerKey", desc.key);
                group.add(choice);
                brand.add(choice);
                choice.addActionListener(
                        e -> {
                            try {
                                host.setComputer(desc.key);
                                Window w = SwingUtilities.getWindowAncestor(host.menuComponent());
                                if (w != null) w.pack();
                            } catch (Exception ex) {
                                error(ex);
                            }
                            refresh();
                            focus();
                        });
            }
        for (JMenu brand : brands.values()) system.add(brand);
        system.addMenuListener(
                new MenuListener() {
                    public void menuSelected(MenuEvent e) {
                        Computer c = host.getComputer();
                        for (JMenu brand : brands.values())
                            for (Component item : brand.getMenuComponents())
                                if (item instanceof JRadioButtonMenuItem)
                                    ((JRadioButtonMenuItem) item)
                                            .setSelected(
                                                    c != null
                                                            && Computer.canonicalModelKey(
                                                                            c.getName())
                                                                    .equalsIgnoreCase(
                                                                            (String)
                                                                                    ((JRadioButtonMenuItem)
                                                                                                    item)
                                                                                            .getClientProperty(
                                                                                                    "computerKey")));
                    }

                    public void menuDeselected(MenuEvent e) {}

                    public void menuCanceled(MenuEvent e) {}
                });
        add(system);
        JMenu settings = new JMenu("Settings");
        item(
                settings,
                "Select Theme...",
                () -> {
                    LauncherDialog.selectTheme(host.menuComponent());
                    focus();
                });
        settings.addSeparator();
        romSelector.addActionListener(e -> RomSelectorDialog.show(host));
        settings.add(romSelector);
        item(settings, "CRT settings...", () -> CrtSettingsDialog.show(host));
        settings.add(ieeeDriveMode);
        ButtonGroup ieeeGroup = new ButtonGroup();
        ieeeGroup.add(ieeeDirect);
        ieeeGroup.add(ieeeLow);
        ieeeDriveMode.add(ieeeDirect);
        ieeeDriveMode.add(ieeeLow);
        ieeeDirect.addActionListener(e -> changeIEEE(false));
        ieeeLow.addActionListener(e -> changeIEEE(true));
        JMenu view = new JMenu("View");
        item(
                view,
                "Fullscreen",
                () -> {
                    host.menuDisplay().toggleFullscreen();
                    focus();
                });
        view.add(crt);
        crt.addActionListener(
                e -> {
                    host.setMenuCrt(crt.isSelected());
                    focus();
                });
        view.add(skip);
        skip.addActionListener(
                e -> {
                    host.setMenuFrameskip(skip.isSelected());
                    focus();
                });
        view.add(border);
        border.addActionListener(
                e -> {
                    host.setMenuBorder(border.isSelected());
                    focus();
                });
        add(view);
        add(settings);
        assembler6502.addActionListener(
                e -> {
                    if (!MOS6502AssemblerFrame.supports(host.getComputer())) return;
                    if (editor6502 == null || !editor6502.isDisplayable())
                        editor6502 = new MOS6502AssemblerFrame(host::getComputer);
                    editor6502.setVisible(true);
                    editor6502.toFront();
                });
        assembler.addActionListener(
                e -> {
                    if (!Z80AssemblerFrame.supports(host.getComputer())) return;
                    if (editor == null || !editor.isDisplayable())
                        editor = new Z80AssemblerFrame(host::getComputer);
                    editor.setVisible(true);
                    editor.toFront();
                });
        tools.addMenuListener(
                new MenuListener() {
                    public void menuSelected(MenuEvent e) {
                        refresh();
                    }

                    public void menuDeselected(MenuEvent e) {}

                    public void menuCanceled(MenuEvent e) {}
                });
        add(tools);
        add(extras);
        JMenu help = new JMenu("Help");
        item(
                help,
                "About JEMU",
                () ->
                        JOptionPane.showMessageDialog(
                                host.menuComponent(),
                                "JEMU 2.0 — Java Emulation Platform\n\nDeveloped by Markus Hohmann / Devil-System\n\nBased on the original JEMU by Richard Wilson.\nOriginal project: https://sourceforge.net/projects/jemu/\n\nJEMU 2.0: https://github.com/devil-system/JEMU-2.0\n\nIncludes third-party components; see LICENSE-NOTICE.md.",
                                "JEMU",
                                JOptionPane.INFORMATION_MESSAGE));
        add(help);
        refresh();
        new javax.swing.Timer(
                        500,
                        e -> {
                            if (host.menuComponent().isDisplayable()) refresh();
                            else if (host.isStarted()) ((javax.swing.Timer) e.getSource()).stop();
                        })
                .start();
    }

    void openSID2CPC() {
        if (!cpcToolTarget(host.getComputer())) return;
        if (sid2cpc == null || !sid2cpc.isDisplayable()) {
            sid2cpc = new jemu.tools.sid2cpc.Studio();
            sid2cpc.setLocationRelativeTo(host.menuComponent());
        }
        sid2cpc.setVisible(true);
        sid2cpc.toFront();
    }

    public static void restoreMachineExtras(Computer computer) {
        MachineExtras.restore(computer);
    }

    static boolean cpcToolTarget(Computer c) {
        return c instanceof jemu.system.cpc.CPC || c instanceof jemu.system.cpc.CPCPlus;
    }

    void refreshTools(Computer c) {
        boolean z80 = Z80AssemblerFrame.supports(c), mos6502 = MOS6502AssemblerFrame.supports(c);
        if (toolsInitialized && toolsComputer == c && toolsAssembler == z80 && tools6502 == mos6502)
            return;
        toolsAssembler = z80;
        tools6502 = mos6502;
        toolsInitialized = true;
        toolsComputer = c;
        tools.removeAll();
        item(
                tools,
                "Debugger...",
                () -> {
                    if (host.getComputer() == null) return;
                    host.showMenuDebugger();
                });
        tools.getItem(0).setEnabled(c != null);
        if (z80) tools.add(assembler);
        if (MOS6502AssemblerFrame.supports(c)) tools.add(assembler6502);
        if (cpcToolTarget(c)) {
            item(
                    tools,
                    "CPC / Plus / GX4000 Video...",
                    () -> {
                        if (plusVideo == null || !plusVideo.isDisplayable())
                            plusVideo =
                                    new jemu.tools.plusvideo.PlusVideoFrame(
                                            host::getComputer,
                                            path -> {
                                                host.loadFile(
                                                        Computer.TYPE_UNKNOWN,
                                                        Paths.get(path).toAbsolutePath().toString(),
                                                        false);
                                                host.refreshDriveIndicators();
                                                host.focusDisplay();
                                            });
                        plusVideo.setVisible(true);
                        plusVideo.toFront();
                    });
        }
        if (cpcToolTarget(c)) {
            tools.addSeparator();
            item(tools, "WAV2CPC...", this::openWAV2CPC);
            item(tools, "SID2CPC...", this::openSID2CPC);
            item(tools, "MOD to MDL...", this::openMOD2MDL);
        }
    }

    void openWAV2CPC() {
        if (!cpcToolTarget(host.getComputer())) return;
        if (wav2cpc == null || !wav2cpc.isDisplayable())
            wav2cpc = new jemu.tools.wav2cpc.WAVtoCPC(host::getComputer);
        wav2cpc.setVisible(true);
        wav2cpc.toFront();
    }

    void openMOD2MDL() {
        if (!cpcToolTarget(host.getComputer())) return;
        if (mod2mdl == null || !mod2mdl.isDisplayable())
            mod2mdl = new jemu.tools.mod2mdl.ModConverterFrame();
        mod2mdl.setVisible(true);
        mod2mdl.toFront();
    }

    void item(JMenu menu, String name, Runnable action) {
        JMenuItem item = new JMenuItem(name);
        item.addActionListener(
                e -> {
                    try {
                        action.run();
                    } catch (Exception ex) {
                        error(ex);
                    }
                });
        menu.add(item);
    }

    void focus() {
        host.focusDisplay();
    }

    void error(Exception e) {
        JOptionPane.showMessageDialog(
                host.menuComponent(), e.getMessage(), "JEMU", JOptionPane.ERROR_MESSAGE);
    }

    void changeIEEE(boolean low) {
        Computer c = host.getComputer();
        if (c == null) return;
        boolean resume = c.isRunning();
        c.stop();
        try {
            if (c instanceof jemu.system.pet.PET) ((jemu.system.pet.PET) c).setLowLevelDrive(low);
            else if (c instanceof jemu.system.cbm2.CBM2)
                ((jemu.system.cbm2.CBM2) c).setLowLevelDrive(low);
            host.refreshDriveIndicators();
        } catch (Exception ex) {
            error(ex);
        } finally {
            if (resume) c.start();
            refresh();
            focus();
        }
    }

    void refresh() {
        Computer c = host.getComputer();
        boolean ieee = c instanceof jemu.system.pet.PET || c instanceof jemu.system.cbm2.CBM2;
        ieeeDriveMode.setVisible(ieee);
        if (ieee) {
            boolean low =
                    c instanceof jemu.system.pet.PET
                            ? ((jemu.system.pet.PET) c).isLowLevelDrive()
                            : ((jemu.system.cbm2.CBM2) c).isLowLevelDrive();
            ieeeLow.setSelected(low);
            ieeeDirect.setSelected(!low);
        }
        cassette.setVisible(c != null && c.getTapeDeck() != null);
        romSelector.setVisible(jemu.util.RomOverrides.available(RomSelectorDialog.model(host)));
        refreshDisks(c);
        refreshTools(c);
        pause.setEnabled(c != null);
        pause.setSelected(c != null && !c.isRunning());
        crt.setSelected(host.menuCrtSelected());
        skip.setSelected(host.menuFrameskipSelected());
        border.setSelected(host.menuBorderSelected());
        assembler.setEnabled(Z80AssemblerFrame.supports(c));
        if (c != last) {
            putClientProperty("jemu.retro.menus.styled", false);
            last = c;
            extras.removeAll();
            programs.removeAll();
            if (c != null) {
                new MachineExtras(host, this).populate(extras, c);
                if (c instanceof jemu.system.jaguar.Jaguar)
                    JaguarExtras.populate(extras, (jemu.system.jaguar.Jaguar) c, host, this);
                for (Shortcut s :
                        shortcuts(
                                c.getClass().getSimpleName(),
                                c instanceof jemu.system.vz.VZ
                                        ? (((jemu.system.vz.VZ) c).hasFloppyController()
                                                ? "fdc"
                                                : "")
                                        : c.getName())) item(extras, s.label, () -> shortcut(s));
                for (jemu.core.device.FileDescriptor f : c.getFiles())
                    item(
                            programs,
                            f.description,
                            () -> {
                                host.loadFile(f.filename);
                                focus();
                            });
            }
            extras.setVisible(extras.getItemCount() > 0);
            programs.setEnabled(programs.getItemCount() > 0);
        }
        refreshOptionStates();
        if (host instanceof jemu.ui_retro.RetroJEMU
                && !Boolean.TRUE.equals(getClientProperty("jemu.retro.menus.styled"))) {
            jemu.ui_retro.RetroMenuTheme.apply(this);
            putClientProperty("jemu.retro.menus.styled", true);
        }
    }

    void refreshDisks(Computer c) {
        jemu.core.device.storage.floppy.Drive[] drives = FloppyMedia.drives(c);
        StringBuilder signature = new StringBuilder().append(System.identityHashCode(c));
        for (jemu.core.device.storage.floppy.Drive drive : drives)
            signature.append('|').append(drive == null ? "disabled" : FloppyMedia.filename(drive));
        String key = signature.toString();
        if (key.equals(diskSignature)) return;
        diskSignature = key;
        diskDrives.removeAll();
        diskDrives.setEnabled(drives.length > 0);
        for (int n = 0; n < drives.length; n++) {
            if (drives[n] == null) continue;
            final int slot = n;
            String path = FloppyMedia.filename(drives[n]);
            JMenu menu =
                    new JMenu(
                            FloppyMedia.label(c, n)
                                    + " - "
                                    + (path.isEmpty() ? "empty" : new File(path).getName()));
            menu.setToolTipText(path.isEmpty() ? "No disk inserted" : path);
            item(
                    menu,
                    "Insert disk...",
                    () -> {
                        if (host.getComputer() != c) return;
                        JFileChooser chooser = new JFileChooser(c.getFilePath());
                        chooser.setDialogTitle("Insert disk into " + FloppyMedia.label(c, slot));
                        if (chooser.showOpenDialog(host.menuComponent())
                                != JFileChooser.APPROVE_OPTION) return;
                        boolean resume = c.isRunning();
                        c.stop();
                        try {
                            FloppyMedia.mount(c, slot, chooser.getSelectedFile().getAbsolutePath());
                            host.refreshDriveIndicators();
                        } catch (Exception ex) {
                            error(ex);
                        } finally {
                            if (resume) c.start();
                            refresh();
                            focus();
                        }
                    });
            menu.getItem(0).setEnabled(FloppyMedia.canMount(c, slot));
            if (!FloppyMedia.canMount(c, slot))
                menu.getItem(0)
                        .setToolTipText(
                                "This model needs its system-specific disk manager for this drive");
            item(
                    menu,
                    "Eject",
                    () -> {
                        if (host.getComputer() != c) return;
                        boolean resume = c.isRunning();
                        c.stop();
                        try {
                            FloppyMedia.eject(c, slot);
                            host.refreshDriveIndicators();
                        } catch (Exception ex) {
                            error(ex);
                        } finally {
                            if (resume) c.start();
                            refresh();
                            focus();
                        }
                    });
            menu.getItem(1).setEnabled(!path.isEmpty());
            diskDrives.add(menu);
        }
        putClientProperty("jemu.retro.menus.styled", false);
    }

    void refreshOptionStates() {
        for (Component component : extras.getMenuComponents())
            if (component instanceof JMenuItem) {
                JMenuItem item = (JMenuItem) component;
                Object source = item.getClientProperty("jemu.enabled.source");
                if (source instanceof java.util.function.BooleanSupplier)
                    item.setEnabled(((java.util.function.BooleanSupplier) source).getAsBoolean());
            }
        for (Component component : extras.getMenuComponents())
            if (component instanceof JCheckBoxMenuItem) {
                JCheckBoxMenuItem item = (JCheckBoxMenuItem) component;
                Object source = item.getClientProperty("jemu.option.source");
                if (source instanceof java.util.function.BooleanSupplier)
                    item.setSelected(((java.util.function.BooleanSupplier) source).getAsBoolean());
            }
    }

    static java.util.List<Shortcut> shortcuts(String type, String name) {
        java.util.List<Shortcut> s = new ArrayList<Shortcut>();
        int ctrl = InputEvent.CTRL_DOWN_MASK, shift = InputEvent.SHIFT_DOWN_MASK;
        switch (type) {
            case "CPC":
                s.add(new Shortcut("Save snapshot (Ctrl+F5)", KeyEvent.VK_F5, ctrl));
                s.add(new Shortcut("Record frames (Ctrl+F9)", KeyEvent.VK_F9, ctrl));
                s.add(new Shortcut("Save recorded frames...", "saveFrameSnapshotRecording"));
            case "CPCPlus":
                s.add(new Shortcut("Toggle warp (Alt+W)", KeyEvent.VK_W, InputEvent.ALT_DOWN_MASK));
                break;
            case "C64":
                s.add(new Shortcut("Disk manager (F7)", KeyEvent.VK_F7, 0));
                s.add(new Shortcut("Save snapshot (Ctrl+F5)", KeyEvent.VK_F5, ctrl));
            case "C128D":
                if (type.equals("C128D")) {
                    s.add(new Shortcut("Save state (Ctrl+F5)", KeyEvent.VK_F5, ctrl));
                    s.add(new Shortcut("Load state (Ctrl+F9)", KeyEvent.VK_F9, ctrl));
                    s.add(new Shortcut("40/80 columns (Ctrl+F6)", KeyEvent.VK_F6, ctrl));
                }
                s.add(new Shortcut("Next palette (F11)", KeyEvent.VK_F11, 0));
                s.add(new Shortcut("Swap joystick ports (F8)", KeyEvent.VK_F8, 0));
                s.add(new Shortcut("Toggle joystick 1 (F9)", KeyEvent.VK_F9, 0));
                s.add(new Shortcut("Toggle joystick 2 (F10)", KeyEvent.VK_F10, 0));
                break;
            case "Amiga500":
            case "Amiga600":
            case "Amiga1200":
            case "Amiga1200_040":
                s.add(new Shortcut("Save state (Ctrl+F5)", KeyEvent.VK_F5, ctrl));
                s.add(new Shortcut("Load state (Ctrl+F9)", KeyEvent.VK_F9, ctrl));
                s.add(new Shortcut("State manager (Ctrl+Shift+F5)", KeyEvent.VK_F5, ctrl | shift));
                s.add(new Shortcut("Hardfile manager (Ctrl+F11)", KeyEvent.VK_F11, ctrl));
                s.add(new Shortcut("Joystick mode (F11)", KeyEvent.VK_F11, 0));
                break;
            case "BBC":
                s.add(new Shortcut("Create disk (F10)", KeyEvent.VK_F10, 0));
                s.add(new Shortcut("Autotype (F11)", KeyEvent.VK_F11, 0));
                break;
            case "VIC20":
                s.add(new Shortcut("Next palette (F11)", KeyEvent.VK_F11, 0));
                break;
            case "VZ":
                if (name.toLowerCase(Locale.ROOT).contains("fdc"))
                    s.add(new Shortcut("Change drive (F9)", KeyEvent.VK_F9, 0));
                s.add(new Shortcut("Colour/monochrome (F11)", KeyEvent.VK_F11, 0));
                break;
            case "Intellivision":
                s.add(new Shortcut("Intellivoice synthesizer (F11)", KeyEvent.VK_F11, 0));
                break;
            case "PC486":
                s.add(new Shortcut("Save state (Ctrl+F5)", KeyEvent.VK_F5, ctrl));
                s.add(new Shortcut("Load state (Ctrl+F9)", KeyEvent.VK_F9, ctrl));
                s.add(new Shortcut("Windows 95 / 98 Keygen (Ctrl+F11)", KeyEvent.VK_F11, ctrl));
                break;
            case "Atari2600":
                s.add(new Shortcut("Select switch (F1)", KeyEvent.VK_F1, 0));
                s.add(new Shortcut("Console reset switch (F2)", KeyEvent.VK_F2, 0));
                s.add(new Shortcut("Colour/black and white (F3)", KeyEvent.VK_F3, 0));
                s.add(new Shortcut("Player 1 difficulty (F5)", KeyEvent.VK_F5, 0));
                s.add(new Shortcut("Player 2 difficulty (F6)", KeyEvent.VK_F6, 0));
                break;
        }
        return s;
    }

    void shortcut(Shortcut s) {
        Computer c = host.getComputer();
        if (c == null) return;
        if (s.method != null) {
            try {
                Class<?> type = c.getClass();
                java.lang.reflect.Method method = null;
                while (type != null) {
                    try {
                        method = type.getDeclaredMethod(s.method);
                        break;
                    } catch (NoSuchMethodException e) {
                        type = type.getSuperclass();
                    }
                }
                if (method == null) throw new NoSuchMethodException(s.method);
                method.setAccessible(true);
                method.invoke(c);
            } catch (Exception e) {
                error(e);
            }
            focus();
            return;
        }
        long now = System.currentTimeMillis();
        boolean alt = (s.modifiers & InputEvent.ALT_DOWN_MASK) != 0;
        try {
            if (alt)
                c.keyPressed(
                        new KeyEvent(
                                host.menuDisplay(),
                                KeyEvent.KEY_PRESSED,
                                now,
                                0,
                                KeyEvent.VK_CLEAR,
                                KeyEvent.CHAR_UNDEFINED));
            c.keyPressed(
                    new KeyEvent(
                            host.menuDisplay(),
                            KeyEvent.KEY_PRESSED,
                            now,
                            s.modifiers,
                            s.key,
                            KeyEvent.CHAR_UNDEFINED));
            c.keyReleased(
                    new KeyEvent(
                            host.menuDisplay(),
                            KeyEvent.KEY_RELEASED,
                            now,
                            s.modifiers,
                            s.key,
                            KeyEvent.CHAR_UNDEFINED));
        } finally {
            if (alt)
                c.keyReleased(
                        new KeyEvent(
                                host.menuDisplay(),
                                KeyEvent.KEY_RELEASED,
                                now,
                                0,
                                KeyEvent.VK_CLEAR,
                                KeyEvent.CHAR_UNDEFINED));
        }
        focus();
    }

    void open() {
        JFileChooser chooser =
                new JFileChooser(
                        Settings.get("MENU_FILE_DIRECTORY", System.getProperty("user.dir")));
        if (chooser.showOpenDialog(host.menuComponent()) != JFileChooser.APPROVE_OPTION) return;
        File file = chooser.getSelectedFile();
        Settings.set("MENU_FILE_DIRECTORY", file.getParent());
        host.loadFile(Computer.TYPE_UNKNOWN, file.getAbsolutePath(), false);
        focus();
    }

    void screenshot() {
        BufferedImage image = host.menuDisplay().getImage();
        if (image == null) return;
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File("jemu-screen.png"));
        if (chooser.showSaveDialog(host.menuComponent()) != JFileChooser.APPROVE_OPTION) return;
        Path file = chooser.getSelectedFile().toPath();
        if (!file.toString().toLowerCase(Locale.ROOT).endsWith(".png"))
            file = file.resolveSibling(file.getFileName() + ".png");
        if (Files.exists(file)
                && JOptionPane.showConfirmDialog(
                                host.menuComponent(),
                                "Replace " + file.getFileName() + "?",
                                "Existing screenshot",
                                JOptionPane.YES_NO_OPTION)
                        != JOptionPane.YES_OPTION) return;
        try {
            javax.imageio.ImageIO.write(image, "png", file.toFile());
        } catch (Exception e) {
            error(e);
        }
        focus();
    }
}
