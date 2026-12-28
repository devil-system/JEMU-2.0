/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides JEMU behavior in the emulator user interface.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import jemu.core.*;
import jemu.core.device.*;
import jemu.core.device.FileDescriptor;
import jemu.core.device.storage.floppy.*;
import java.awt.*;
import java.awt.datatransfer.*;
import java.awt.dnd.*;
import java.awt.event.*;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.border.*;
import jemu.system.bbc.BBC;

/**
 * Title: JEMU Description: The Java Emulation Platform Copyright: Copyright (c) 2002 Company:
 *
 * @author
 * @version 1.0
 */
public class JEMU extends JPanel
        implements KeyListener,
                MouseListener,
                ItemListener,
                ActionListener,
                FocusListener,
                Runnable,
                DriveListener,
                MouseMotionListener,
                MouseWheelListener {

    protected Computer computer = null;

    protected boolean isStandalone = false;
    protected Display display = new Display();
    protected Debugger debug = null;
    protected JComboBox<FileDescriptor> cbGameChooser;
    protected JComboBox<String> cbBrandChooser;
    protected JComboBox<ComputerDescriptor> cbComputerChooser;
    protected JButton bReset;
    protected JButton bBoot;
    protected JButton bSet;
    protected JCheckBox bScreen;
    protected JCheckBox bFskip;
    protected JCheckBox bBorder;
    protected JPanel[] bLED;
    protected JPanel statusPanel;
    protected boolean showStatusControls;
    protected boolean started = false;
    protected boolean large = false;
    protected Thread focusThread = null;
    protected Color background;
    protected boolean gotGames = false;
    protected boolean updatingBrand = false;
    protected FileDialog fileChooser;

    Locale loc;
    String localkeys;
    KeyTranslator translator;

    public String getParameter(String key, String def) {
        String a = Settings.get(key, def);
        setParameter(key, a);
        return Settings.get(key, def);
    }

    public void setParameter(String key, String set) {
        Settings.set(key, set);
    }

    public JEMU() {
        initSwing();
        cbGameChooser = new JComboBox<>();
        cbBrandChooser = new JComboBox<>();
        cbComputerChooser = new JComboBox<>();
        bReset = new JButton("Reset");
        bBoot = new JButton("Boot");
        bSet = new JButton("Set");
        bScreen = new JCheckBox("CRT");
        bFskip = new JCheckBox("FS");
        bBorder = new JCheckBox("B");
        bLED = new JPanel[8];
        for (int i = 0; i < 8; i++) {
            bLED[i] = new JPanel();
            bLED[i].setPreferredSize(new Dimension(10, 10));
            bLED[i].setSize(new Dimension(10, 10));
            bLED[i].setMaximumSize(new Dimension(10, 10));
            bLED[i].setBackground(ledBorderOff);
            bLED[i].setBorder(new LineBorder(ledOff, 2));
            bLED[i].setVisible(false);
        }
        installAltGuard();
        enableEvents(AWTEvent.KEY_EVENT_MASK);
    }

    public final void initSwing() {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception e) {
            e.printStackTrace();
        }
        UIManager.put("Slider.paintValue", false);
        try {
            Toolkit.getDefaultToolkit().setDynamicLayout(true);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void init() {
        requestFocus();
    }

    // ==================== Drag & Drop ====================
    /**
     * Registriert einen Drag & Drop Listener auf einer Komponente, der beim Ablegen einer Datei
     * loadFile() aufruft.
     */
    protected void registerDropTarget(Component component) {
        new DropTarget(
                component,
                DnDConstants.ACTION_COPY_OR_MOVE,
                new DropTargetListener() {
                    @Override
                    public void dragEnter(DropTargetDragEvent dtde) {
                        if (dtde.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                            dtde.acceptDrag(DnDConstants.ACTION_COPY_OR_MOVE);
                        } else {
                            dtde.rejectDrag();
                        }
                    }

                    @Override
                    public void dragOver(DropTargetDragEvent dtde) {
                        if (dtde.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                            dtde.acceptDrag(DnDConstants.ACTION_COPY_OR_MOVE);
                        } else {
                            dtde.rejectDrag();
                        }
                    }

                    @Override
                    public void dropActionChanged(DropTargetDragEvent dtde) {}

                    @Override
                    public void dragExit(DropTargetEvent dte) {}

                    @Override
                    public void drop(DropTargetDropEvent dtde) {
                        try {
                            if (dtde.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                                dtde.acceptDrop(DnDConstants.ACTION_COPY_OR_MOVE);
                                @SuppressWarnings("unchecked")
                                List<File> files =
                                        (List<File>)
                                                dtde.getTransferable()
                                                        .getTransferData(
                                                                DataFlavor.javaFileListFlavor);
                                dtde.dropComplete(true);
                                if (files != null && !files.isEmpty()) {
                                    File file = files.get(0);
                                    String filePath = file.getAbsolutePath();
                                    loadFile(Computer.TYPE_SNAPSHOT, filePath, false);
                                }
                            } else {
                                dtde.rejectDrop();
                            }
                        } catch (Exception ex) {
                            ex.printStackTrace();
                            dtde.rejectDrop();
                        }
                    }
                },
                true);
    }

    /** Ermittelt alle einzigartigen Marken aus den Computer-Deskriptoren */
    private List<String> getUniqueBrands() {
        LinkedHashSet<String> brands = new LinkedHashSet<>();
        for (ComputerDescriptor desc : Computer.COMPUTERS) {
            if (desc.shown) {
                brands.add(desc.brand);
            }
        }
        List<String> sorted = new ArrayList<>(brands);
        sorted.sort(String.CASE_INSENSITIVE_ORDER);
        return sorted;
    }

    /** Ermittelt alle Computer einer bestimmten Marke */
    private List<ComputerDescriptor> getComputersForBrand(String brand) {
        List<ComputerDescriptor> computers = new ArrayList<>();
        for (ComputerDescriptor desc : Computer.COMPUTERS) {
            if (desc.shown && desc.brand.equals(brand)) {
                computers.add(desc);
            }
        }
        computers.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return computers;
    }

    /** Findet die Marke für einen bestimmten Computer-Key */
    private String getBrandForComputerKey(String key) {
        for (ComputerDescriptor desc : Computer.COMPUTERS) {
            if (desc.key.equalsIgnoreCase(key)) {
                return desc.brand;
            }
        }
        return null;
    }

    /** Aktualisiert die Computer-ComboBox basierend auf der ausgewählten Marke */
    private void updateComputerChooser(String selectedBrand) {
        updatingBrand = true;
        cbComputerChooser.removeAllItems();
        List<ComputerDescriptor> computers = getComputersForBrand(selectedBrand);
        for (ComputerDescriptor desc : computers) {
            cbComputerChooser.addItem(desc);
        }
        if (cbComputerChooser.getItemCount() > 0) {
            cbComputerChooser.setSelectedIndex(0);
        }
        updatingBrand = false;
    }

    public void start() {
        try {
            System.out.println("start()");
            Computer.printAvailableSystems();
            removeAll();
            background = getBackground();
            setBackground(Color.black);
            setLayout(new BorderLayout());
            add(display, BorderLayout.CENTER);

            // Drag & Drop auf Display registrieren
            registerDropTarget(display);
            // Drag & Drop auf dem Emulatorfenster selbst registrieren
            registerDropTarget(this);

            loc = getLocale();
            localkeys = this.loc.toString().toUpperCase();
            translator = new KeyTranslator();
            if (localkeys.equals("NO_NO")) {
                localkeys = "NB_NO";
            }
            display.setDoubleBuffered(false);
            display.setBackground(Color.black);
            display.addKeyListener(this);
            display.addMouseListener(this);
            display.addMouseMotionListener(this);
            display.addMouseWheelListener(this);
            display.addFocusListener(this);
            boolean debug = Util.getBoolean(getParameter("DEBUG", "false"));
            boolean pause = Util.getBoolean(getParameter("PAUSE", "false"));
            boolean crt = Util.getBoolean(getParameter("CRT", "false"));
            bScreen.setSelected(crt);
            display.setCRTFilter(crt);
            boolean frameskip = Util.getBoolean(getParameter("FRAMESKIP", "true"));
            bFskip.setSelected(frameskip);
            large = Util.getBoolean(getParameter("LARGE", "true"));
            System.out.println("DEBUG=" + debug + ", PAUSE=" + pause + ", LARGE=" + large);
            if (computer == null) {
                setComputer(getParameter("COMPUTER", Computer.DEFAULT_COMPUTER), !(debug || pause));
            } else if (!(debug || pause)) {
                computer.start();
            }
            System.out.println("Computer Set");

            boolean status = Util.getBoolean(getParameter("STATUS", "false"));
            JPanel bottom = new JPanel(new FlowLayout());
            statusPanel = bottom;
            for (JPanel led : bLED) bottom.add(led);
            boolean selector = Util.getBoolean(getParameter("SELECTOR", "true"));
            showStatusControls = status || selector;
            if (selector) {
                if (bottom == null) {
                    bottom = new JPanel();
                    bottom.setLayout(new FlowLayout());
                }
                bScreen.setForeground(new Color(0, 0, 127));
                bFskip.setForeground(new Color(0, 0, 127));
                bBorder.setForeground(new Color(0, 0, 127));
                bottom.add(bScreen);
                bottom.add(bFskip);
                bottom.add(bBorder);

                /* Legacy model/program selectors: now available in the menu bar.
                JLabel brandLabel = new JLabel("Brand:");
                brandLabel.setForeground(new Color(0, 0, 127));
                bottom.add(brandLabel);

                cbBrandChooser.setFocusable(false);
                List<String> brands = getUniqueBrands();
                System.out.println();
                System.out.println("Available brands:");
                System.out.println("=======================================");
                for (String brand : brands) {
                    System.out.println(brand);
                    cbBrandChooser.addItem(brand);
                }
                System.out.println("=======================================");
                System.out.println();

                String currentBrand = getBrandForComputerKey(computer.getName());
                if (currentBrand != null) {
                    cbBrandChooser.setSelectedItem(currentBrand);
                }
                bottom.add(cbBrandChooser);

                JLabel computerLabel = new JLabel("System:");
                computerLabel.setForeground(new Color(0, 0, 127));
                bottom.add(computerLabel);

                cbComputerChooser.setFocusable(false);

                if (currentBrand != null) {
                    updateComputerChooser(currentBrand);
                    for (int i = 0; i < cbComputerChooser.getItemCount(); i++) {
                        ComputerDescriptor desc = cbComputerChooser.getItemAt(i);
                        if (Computer.canonicalModelKey(computer.getName()).equalsIgnoreCase(desc.key)) {
                            cbComputerChooser.setSelectedIndex(i);
                            break;
                        }
                    }
                }

                System.out.println();
                System.out.println("Existing computers / consoles:");
                System.out.println("=======================================");
                for (ComputerDescriptor desc : Computer.COMPUTERS) {
                    if (desc.shown) {
                        System.out.println(desc.brand + " - " + desc.name);
                    }
                }
                System.out.println("=======================================");
                System.out.println();

                bottom.add(cbComputerChooser);

                bSet.addActionListener(this);
                bSet.setFocusable(false);
                bottom.add(bSet);

                cbBrandChooser.addItemListener(this);

                */

                JLabel label = new JLabel("Program:");
                label.setForeground(new Color(0, 0, 127));
                bottom.add(label);
                cbGameChooser.setFocusable(false);
                bottom.add(cbGameChooser);

                bReset.addActionListener(this);
                bReset.setFocusable(false);
                bScreen.addActionListener(this);
                bScreen.setFocusable(false);
                bFskip.addActionListener(this);
                bFskip.setFocusable(false);
                bBorder.addActionListener(this);
                bBorder.setFocusable(false);
                bBoot.addActionListener(this);
                bBoot.setFocusable(false);
                bottom.add(bReset);
                bottom.add(bBoot);
            }
            if (bottom != null) {
                bottom.setBackground(background);
                add(bottom, BorderLayout.SOUTH);
            }
            refreshDriveIndicators();
            display.requestFocus();
            if (debug) {
                showDebugger();
            }
            started = true;
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public boolean isStarted() {
        return started;
    }

    public void waitStart() {
        try {
            while (!started) {
                Thread.sleep(10);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void focusDisplay() {
        display.requestFocus();
    }

    public void run() {}

    public void startComputer() {
        if (computer != null) computer.start();
    }

    public void stop() {
        System.out.println("stop()");
        if (computer != null) computer.stop();
    }

    public void destroy() {}

    public static void main(String[] args) {
        JEMU application = new JEMU();
        application.isStandalone = true;
        JFrame frame =
                new JFrame() {
                    @Override
                    protected void processWindowEvent(WindowEvent e) {
                        super.processWindowEvent(e);
                        if (e.getID() == WindowEvent.WINDOW_CLOSING) {
                            System.exit(0);
                        }
                    }

                    @Override
                    public synchronized void setTitle(String title) {
                        super.setTitle(title);
                        enableEvents(AWTEvent.WINDOW_EVENT_MASK);
                    }
                };
        frame.setTitle("JEMU 2.0 - Improved Java Emulation Platform");
        frame.getContentPane().add(application, BorderLayout.CENTER);
        application.init();
        application.start();
        application.display.setFrame(frame);
        frame.setJMenuBar(new JEMUMenuBar(application));
        frame.pack();
        Dimension d = Toolkit.getDefaultToolkit().getScreenSize();
        frame.setLocation(
                (d.width - frame.getSize().width) / 2, (d.height - frame.getSize().height) / 2);
        frame.setVisible(true);
        jemu.ui.StartupOptions.windowReady(application.display, frame);
    }

    @Override
    public void update(Graphics g) {
        paint(g);
    }

    public void keyTyped(KeyEvent e) {}

    protected boolean altkey = false;

    /**
     * Keep Swing/the window manager from grabbing VK_ALT (menu bar / system menu) so the emulated
     * machine always sees Alt. Dispatchers run ahead of component key dispatch; the Alt event is
     * forwarded to the guest here, through the same KeyTranslator the normal key path uses (it
     * rewrites VK_ALT to VK_CLEAR, the code systems like the C64 detect Alt by), so Alt-combos
     * everywhere keep working.
     */
    private void installAltGuard() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager()
                .addKeyEventDispatcher(
                        e -> {
                            if (e.getKeyCode() != KeyEvent.VK_ALT || computer == null) {
                                return false;
                            }
                            // Tool/editor input must not be forwarded to the emulated keyboard.
                            if (e.getComponent() != display
                                    && !SwingUtilities.isDescendingFrom(e.getComponent(), display)
                                    && !(e.getID() == KeyEvent.KEY_RELEASED && altkey)) {
                                return false;
                            }
                            if (e.getID() == KeyEvent.KEY_PRESSED) {
                                altkey = true;
                            } else if (e.getID() == KeyEvent.KEY_RELEASED) {
                                altkey = false;
                            }
                            e.consume();
                            computer.processKeyEvent(
                                    translator != null ? translator.translate(e, localkeys) : e);
                            return true;
                        });
    }

    protected boolean ctrlkey = false;

    public void keyPressed(KeyEvent e) {
        if (computer == null) return;
        if (e.getKeyCode() == KeyEvent.VK_ESCAPE && computer.getDisplay().isFullscreen()) {
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_F && altkey && ctrlkey) {
            e.consume();
            altkey = false;
            ctrlkey = false;
            computer.refreshFiles();
            try {
                setComputer(computer.getName(), true);
            } catch (Exception ex) {
            }
            return;
        }
        int code = e.getKeyCode();
        if (code == KeyEvent.VK_F11
                || code == KeyEvent.VK_F12
                || code == KeyEvent.VK_F10
                || code == KeyEvent.VK_F9
                || code == KeyEvent.VK_F8
                || code == KeyEvent.VK_F7
                || code == KeyEvent.VK_F6
                || code == KeyEvent.VK_F5
                || code == KeyEvent.VK_F4) {
            altkey = false;
            ctrlkey = false;
        }
        if (e.getKeyCode() == KeyEvent.VK_ALT) {
            altkey = true;
        }
        if (e.getKeyCode() == KeyEvent.VK_CONTROL) {
            ctrlkey = true;
        }
        if (e.getKeyCode() == KeyEvent.VK_ENTER && altkey) {
            e.consume();
            return;
        }
        e = translator.translate(e, localkeys);
        computer.processKeyEvent(e);
        e.consume();
    }

    public void keyReleased(KeyEvent e) {
        if (computer == null) return;
        if (e.getKeyCode() == KeyEvent.VK_ALT) {
            altkey = false;
        }
        if (e.getKeyCode() == KeyEvent.VK_CONTROL) {
            ctrlkey = false;
        }
        if (e.getKeyCode() == KeyEvent.VK_ESCAPE && computer.getDisplay().isFullscreen()) {
            computer.getDisplay().toggleFullscreen();
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_ENTER && altkey) {
            altkey = false;
            computer.getDisplay().toggleFullscreen();
            e.consume();
            return;
        }
        e = translator.translate(e, localkeys);
        computer.processKeyEvent(e);
        e.consume();
    }

    public void mouseClicked(MouseEvent e) {
        if (sf2Mouse() != null && !ctrlkey) return;
        if (e.getClickCount() == 2) {
            if ((computer.getName().toLowerCase().contains("amiga")
                            || computer.getName().toLowerCase().startsWith("ast")
                            || computer.getName().toLowerCase().startsWith("to8")
                            || computer.getName().toLowerCase().contains("486"))
                    && !ctrlkey) {
                return;
            }
            if ((e.getModifiers() & MouseEvent.BUTTON1_MASK) != 0) {
                showDebugger();
            } else {
                System.out.println("Load File");
                if (fileChooser == null) {
                    fileChooser =
                            new FileDialog(new Frame(), "Load Emulator File", FileDialog.LOAD);
                }
                fileChooser.setVisible(true);
                if (fileChooser.getFile() != null) {
                    loadFile(
                            Computer.TYPE_SNAPSHOT,
                            fileChooser.getDirectory() + "/" + fileChooser.getFile(),
                            false);
                }
            }
            ctrlkey = false;
        }
    }

    private boolean sf2Captured;
    private Robot sf2Robot;
    private Cursor sf2InvisibleCursor;

    private jemu.system.cpc.Symbiface2 sf2Mouse() {
        jemu.system.cpc.Symbiface2 sf =
                computer instanceof jemu.system.cpc.CPC
                        ? ((jemu.system.cpc.CPC) computer).getExtensions().sf2
                        : computer instanceof jemu.system.cpc.CPCPlus
                                ? ((jemu.system.cpc.CPCPlus) computer).getExtensions().sf2
                                : null;
        return sf != null && sf.isMouseEnabled() ? sf : null;
    }

    private void releaseSf2Mouse() {
        jemu.system.cpc.Symbiface2 sf = sf2Mouse();
        if (sf != null) sf.releaseButtons();
        if (sf2Captured && display != null) display.setCursor(Cursor.getDefaultCursor());
        sf2Captured = false;
    }

    private void centerSf2Mouse() {
        if (!sf2Captured || sf2Robot == null || !display.isShowing()) return;
        try {
            Point screen = display.getLocationOnScreen();
            sf2Robot.mouseMove(
                    screen.x + display.getWidth() / 2, screen.y + display.getHeight() / 2);
        } catch (IllegalComponentStateException ex) {
            releaseSf2Mouse();
        }
    }

    public void mouseMoved(MouseEvent e) {
        jemu.system.cpc.Symbiface2 sf = sf2Mouse();
        if (sf == null) {
            releaseSf2Mouse();
            return;
        }
        if (!sf2Captured) return;
        int dx = e.getX() - display.getWidth() / 2;
        int dy = e.getY() - display.getHeight() / 2;
        if (dx != 0 || dy != 0) {
            sf.move(
                    dx
                            * (double) display.getPointerSourceWidth()
                            / Math.max(1, display.imageRect.width),
                    dy
                            * (double) display.getPointerSourceHeight()
                            / Math.max(1, display.imageRect.height));
            centerSf2Mouse();
        }
    }

    public void mouseDragged(MouseEvent e) {
        mouseMoved(e);
    }

    public void mouseWheelMoved(MouseWheelEvent e) {
        jemu.system.cpc.Symbiface2 sf = sf2Mouse();
        if (sf != null && sf2Captured) sf.scroll(-e.getWheelRotation());
    }

    private int sf2Button(MouseEvent e) {
        return e.getButton() == MouseEvent.BUTTON1
                ? 0
                : e.getButton() == MouseEvent.BUTTON3 ? 1 : -1;
    }

    public void mousePressed(MouseEvent e) {
        display.requestFocus();
        jemu.system.cpc.Symbiface2 sf = sf2Mouse();
        if (sf == null) return;
        if (e.getButton() == MouseEvent.BUTTON2) {
            releaseSf2Mouse();
            return;
        }
        if (!sf2Captured) {
            try {
                if (sf2Robot == null) sf2Robot = new Robot();
                if (sf2InvisibleCursor == null)
                    sf2InvisibleCursor =
                            Toolkit.getDefaultToolkit()
                                    .createCustomCursor(
                                            new java.awt.image.BufferedImage(
                                                    16,
                                                    16,
                                                    java.awt.image.BufferedImage.TYPE_INT_ARGB),
                                            new Point(0, 0),
                                            "SYMBiFACE mouse");
                sf2Captured = true;
                display.setCursor(sf2InvisibleCursor);
                centerSf2Mouse();
            } catch (AWTException | SecurityException ex) {
                releaseSf2Mouse();
            }
            return; // The capture click must not activate an item in the guest.
        }
        sf.button(sf2Button(e), true);
    }

    public void mouseReleased(MouseEvent e) {
        jemu.system.cpc.Symbiface2 sf = sf2Mouse();
        if (sf != null && sf2Captured) sf.button(sf2Button(e), false);
    }

    public void mouseEntered(MouseEvent e) {}

    public void mouseExited(MouseEvent e) {
        centerSf2Mouse();
    }

    public void showDebugger() {
        if (!ctrlkey) {
            return;
        }
        try {
            System.out.println("showDebugger");
            if (debug == null) {
                debug =
                        (Debugger)
                                Util.secureConstructor(
                                        Debugger.class, new Class[] {}, new Object[] {});
                debug.setBounds(0, 0, 640, 450);
                debug.setComputer(computer);
                System.out.println(
                        computer.getDisassembler()
                                .disassemble(computer.getMemory(), new int[] {0x100, 0x200}));
            }
            System.out.println("Showing Debugger");
            debug.setVisible(true);
            debug.toFront();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public Computer getComputer() {
        return computer;
    }

    public String loadFile(String name) {
        try {
            File a = new File(computer.getFilePath() + "/" + name);
            String path = a.getParent();
            Path Path = Paths.get(path);
            if (!Files.exists(Path)) {
                Files.createDirectories(Path);
            }
        } catch (Exception ex) {
        }
        return loadFile(Computer.TYPE_UNKNOWN, name, true);
    }

    /** SNES must be paused while replacing a cartridge; "SNES" contains "NES". */
    private boolean stopComputerBeforeLoad() {
        String name = computer.getName().toLowerCase();
        return name.contains("snes") || (!name.contains("nes") && !name.contains("famic"));
    }

    public String loadFile(int type, String name, boolean usePath) {
        String result = null;
        try {
            boolean running = computer.isRunning();
            boolean stopBeforeLoad = stopComputerBeforeLoad();
            if (stopBeforeLoad) {
                computer.stop();
            }
            try {
                computer.loadFile(type, (usePath ? computer.getFilePath() : "") + name);
                result = computer.getFileInfo(name);
            } finally {
                display.requestFocus();
                if (running && stopBeforeLoad) {
                    computer.start();
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return result;
    }

    public void resetComputer() {
        if (computer == null) return;
        computer.reset();
        computer.start();
    }

    private boolean skipLastMediaRestore;

    public void ejectLastMedia() {
        if (computer == null) return;
        String model = computer.getName();
        try {
            computer.ejectLastMedia();
        } catch (Exception error) {
            error.printStackTrace();
            return;
        }
        skipLastMediaRestore = true;
        try {
            setComputer(model, true, true);
        } catch (Exception error) {
            error.printStackTrace();
        } finally {
            skipLastMediaRestore = false;
        }
        focusDisplay();
    }

    public void setComputer(String name) throws Exception {
        setComputer(name, true, false);
    }

    public void setComputer(String name, boolean force) throws Exception {
        setComputer(name, true, true);
    }

    public void setComputer(String name, boolean start, boolean force) throws Exception {
        boolean retry = display.hasStartupNotice();
        display.clearStartupNotice();
        setParameter("COMPUTER", name);
        jemu.util.RomFiles.beginStartup(name);
        try {
            try {
                if (jemu.util.RomOverrides.available(name))
                    jemu.util.RomOverrides.validate(jemu.util.RomOverrides.load(name));
            } catch (java.io.IOException error) {
                throw new IllegalStateException(
                        "Selected ROM could not be loaded: " + error.getMessage(), error);
            }
            setComputerInternal(name, start, force || retry);
        } catch (RuntimeException error) {
            if (!jemu.util.RomFiles.isRomFailure(error)) throw error;
            String romPath =
                    computer == null || !name.equalsIgnoreCase(computer.getName())
                            ? null
                            : computer.getROMPath();
            String modelLabel = name;
            for (ComputerDescriptor descriptor : Computer.COMPUTERS) {
                if (descriptor.key.equalsIgnoreCase(name)) {
                    modelLabel = descriptor.brand + " " + descriptor.name + " (" + name + ")";
                    break;
                }
            }
            String help = jemu.util.RomFiles.startupHelp(modelLabel, romPath, error);
            if (computer != null) {
                try {
                    computer.dispose();
                } catch (RuntimeException ignored) {
                }
                computer = null;
            }
            display.showStartupNotice(help);
            System.err.println(help);
        } finally {
            jemu.util.RomFiles.endStartup();
        }
    }

    private void setComputerInternal(String name, boolean start, boolean force) throws Exception {
        releaseSf2Mouse();
        setParameter("COMPUTER", name);
        display.resetColors();
        bBoot.setVisible(name.contains("BBC"));
        if (computer == null || (!name.equalsIgnoreCase(computer.getName()) || force)) {
            Computer newComputer = Computer.createComputer(name);
            if (computer != null) {
                Drive[] floppies = computer.getActivityDrives();
                if (floppies != null) {
                    for (int i = 0; i < floppies.length; i++) {
                        if (floppies[i] != null) {
                            floppies[i].setActiveListener(null);
                        }
                    }
                }
                computer.setDriveIndicatorsChangedListener(null);
                computer.dispose();
                computer = null;
                Runtime runtime = Runtime.getRuntime();
                runtime.gc();
                runtime.runFinalization();
                runtime.gc();
                System.out.println("Computer Disposed");
            }
            computer = newComputer;
            computer.setDriveIndicatorsChangedListener(
                    () -> SwingUtilities.invokeLater(this::refreshDriveIndicators));
            setFullSize(large);
            computer.initialise();
            MachineExtras.restore(computer);
            if (computer instanceof jemu.system.cpc.CPC)
                ((jemu.system.cpc.CPC) computer).applySelectedRoms();
            else if (computer instanceof jemu.system.cpc.CPCPlus)
                ((jemu.system.cpc.CPCPlus) computer).applySelectedRoms();
            computer.beginMediaSession(
                    !skipLastMediaRestore && jemu.ui.StartupOptions.restoreMedia());
            jemu.ui.StartupOptions.prepareComputer(computer);
            refreshDriveIndicators();
            cbGameChooser.removeAllItems();
            cbGameChooser.removeItemListener(this);
            gotGames = false;
            try {
                List<FileDescriptor> files = computer.getFiles();
                for (int i = 0; i < files.size(); i++) {
                    cbGameChooser.addItem(files.get(i));
                }
                cbGameChooser.setSelectedIndex(-1);
            } finally {
                gotGames = true;
                cbGameChooser.addItemListener(this);
            }
            if (debug != null) {
                debug.setComputer(computer);
            }
            if (computer.getBrand().toLowerCase().contains("amstrad")) {
                display.setOverlayFontStyle(DisplayOverlay.FontStyle.CPC);
            } else if (computer.getBrand().toLowerCase().contains("nintendo")) {
                display.setOverlayFontStyle(DisplayOverlay.FontStyle.CLASSIC);
            } else if (computer.getBrand().toLowerCase().contains("commodore")
                    && !computer.getName().toLowerCase().contains("pet")
                    && !computer.getName().toLowerCase().contains("vic")) {
                display.setOverlayFontStyle(DisplayOverlay.FontStyle.C64);
            } else if (computer.getBrand().toLowerCase().contains("sinclair")) {
                display.setOverlayFontStyle(DisplayOverlay.FontStyle.SPECTRUM);
            } else if (computer.getBrand().toLowerCase().contains("pet")) {
                display.setOverlayFontStyle(DisplayOverlay.FontStyle.PET);
            } else if (computer.getBrand().toLowerCase().contains("vic")) {
                display.setOverlayFontStyle(DisplayOverlay.FontStyle.VIC);
            } else {
                display.setOverlayFontStyle(DisplayOverlay.FontStyle.NOSTROMO);
            }
            if (computer != null) computer.setAutoFrameskip(bFskip.isSelected());
            display.showInfo(
                    display.imageHeight - 14,
                    "* " + computer.getBrand() + " " + computer.getSystem() + " *",
                    50);
            display.getOverlay().showImage(computer.getName());
            if (start) {
                computer.start();
            }
            System.out.println(
                    "****"
                            + computer.getName()
                            + " - Image size: "
                            + display.imageWidth
                            + ","
                            + display.imageHeight);
        }
        synchronizeComputerChooser();
    }

    private void synchronizeComputerChooser() {
        if (computer == null || cbBrandChooser.getItemCount() == 0) return;
        String brand = getBrandForComputerKey(computer.getName());
        if (brand == null) return;
        boolean old = gotGames;
        gotGames = false;
        try {
            cbBrandChooser.setSelectedItem(brand);
            updateComputerChooser(brand);
            for (int i = 0; i < cbComputerChooser.getItemCount(); i++)
                if (Computer.canonicalModelKey(computer.getName())
                        .equalsIgnoreCase(cbComputerChooser.getItemAt(i).key)) {
                    cbComputerChooser.setSelectedIndex(i);
                    break;
                }
        } finally {
            gotGames = old;
        }
    }

    public void setFullSize(boolean value) {
        large = value;
        if (computer == null) return;
        boolean running = computer.isRunning();
        computer.stop();
        computer.setLarge(large);
        display.setImageSize(computer.getDisplaySize(large), computer.getDisplayScale(large));
        display.setLarge(large);
        computer.setDisplay(display);
        if (running) {
            computer.start();
        }
    }

    public void itemStateChanged(ItemEvent e) {
        if (e.getStateChange() == ItemEvent.SELECTED && gotGames) {
            Object source = e.getSource();

            if (source == cbGameChooser) {
                FileDescriptor item = (FileDescriptor) cbGameChooser.getSelectedItem();
                if (item != null) {
                    loadFile(item.filename);
                }
            } else if (source == cbBrandChooser) {
                String selectedBrand = (String) cbBrandChooser.getSelectedItem();
                if (selectedBrand != null) {
                    updateComputerChooser(selectedBrand);
                }
            }
        }
    }

    public Window findWindow(Component comp) {
        while (comp != null) {
            if (comp instanceof Window) {
                return (Window) comp;
            } else {
                comp = comp.getParent();
            }
        }
        return null;
    }

    public List<String> getFiles() {
        List<FileDescriptor> files = computer == null ? new ArrayList() : computer.getFiles();
        List result = files.isEmpty() ? files : new ArrayList(files.size() * 2);
        for (FileDescriptor file : files) {
            result.add(file.description);
            result.add(file.filename);
        }
        return result;
    }

    public List<String> getComputers() {
        List<String> result = new ArrayList(Computer.COMPUTERS.length * 2);
        for (ComputerDescriptor desc : Computer.COMPUTERS) {
            if (desc.shown) {
                result.add(desc.name);
                System.out.println("Found computer: " + desc.name);
                result.add(desc.key);
            }
        }
        return result;
    }

    public void focusLost(FocusEvent e) {
        releaseSf2Mouse();
        computer.displayLostFocus();
    }

    public void focusGained(FocusEvent e) {}

    public void actionPerformed(ActionEvent e) {
        if (e.getSource() == bFskip) {
            if (computer != null) computer.setAutoFrameskip(bFskip.isSelected());
            Settings.setBoolean("FRAMESKIP", bFskip.isSelected());
        }
        if (e.getSource() == bScreen) {
            display.setCRTFilter(bScreen.isSelected());
            setParameter("CRT", "" + bScreen.isSelected());
        }
        if (e.getSource() == bBorder) {
            display.setUseFakeBorder(bBorder.isSelected());
            try {
                jemu.tools.basic.BasicWorkbench.packEmulatorWindow(findWindow(this));
            } catch (Exception ex) {
            }
        }
        if (e.getSource() == bReset) {
            if (display.hasStartupNotice()) {
                try {
                    setComputer(Settings.get("COMPUTER", Computer.DEFAULT_COMPUTER), true, true);
                } catch (Exception ex) {
                    ex.printStackTrace();
                }
            } else if (computer != null) computer.reset();
        }
        if (e.getSource() == bBoot) {
            BBC.boot();
        }
        if (e.getSource() == bSet) {
            ComputerDescriptor selectedComputer =
                    (ComputerDescriptor) cbComputerChooser.getSelectedItem();
            if (selectedComputer != null) {
                try {
                    setComputer(selectedComputer.key);
                    findWindow(this).pack();
                    display.requestFocus();
                } catch (Exception ex) {
                    ex.printStackTrace();
                }
            }
        }
    }

    public void driveActiveChanged(Drive drive, boolean active) {
        if (computer == null) {
            return;
        }
        Drive[] floppies = computer.getActivityDrives();
        if (floppies != null) {
            for (int i = 0; i < Math.min(floppies.length, bLED.length); i++) {
                if (floppies[i] == drive) {
                    final int led = i;
                    final boolean lit = active;
                    SwingUtilities.invokeLater(() -> drawLED(lit, led));
                    break;
                }
            }
        }
    }

    public void refreshDriveIndicators() {
        Drive[] drives = computer == null ? null : computer.getActivityDrives();
        boolean hasDrive = false;
        for (int i = 0; i < bLED.length; i++) {
            Drive drive = drives != null && i < drives.length ? drives[i] : null;
            hasDrive |= drive != null;
            bLED[i].setVisible(drive != null);
            bLED[i].setToolTipText(drive == null ? null : drive.getName());
            drawLED(drive != null && drive.isActive(), i);
            if (drive != null) {
                drive.setActiveListener(this);
            }
        }
        if (statusPanel != null) {
            boolean visible = showStatusControls || hasDrive;
            boolean changed = statusPanel.isVisible() != visible;
            statusPanel.setVisible(visible);
            if (changed && display != null && !display.isFullscreen()) {
                Window window = findWindow(this);
                if (window != null && window.isDisplayable()) window.pack();
            }
        }
        revalidate();
        repaint();
    }

    protected final Color ledOn = new Color(0xff0000);
    protected final Color ledOff = new Color(0x400000);
    protected final Color ledBorderOn = new Color(0x800000);
    protected final Color ledBorderOff = new Color(0x200000);

    protected void drawLED(boolean lit, int drive) {
        Drive[] drives = computer == null ? null : computer.getActivityDrives();
        boolean hdd =
                drives != null
                        && drive < drives.length
                        && drives[drive] != null
                        && drives[drive].isHardDisk();
        bLED[drive].setBackground(
                hdd ? new Color(lit ? 0x3080ff : 0x102040) : lit ? ledOn : ledOff);
        bLED[drive].setBorder(
                new LineBorder(
                        hdd
                                ? new Color(lit ? 0x204080 : 0x081020)
                                : lit ? ledBorderOn : ledBorderOff,
                        2));
    }

    public String getFloppyImageName(int drive, int head) {
        Drive[] floppies = computer.getFloppyDrives();
        String result = "Invalid Drive " + drive;
        if (floppies != null && drive >= 0 && floppies.length > drive) {
            DiscImage image = floppies[drive].getDisc(head);
            result = image != null ? image.getName() : "No Disc in Drive " + drive;
        }
        return result;
    }

    public String getFloppyImageName(int drive) {
        return getFloppyImageName(drive, Drive.HEAD_0);
    }
}
