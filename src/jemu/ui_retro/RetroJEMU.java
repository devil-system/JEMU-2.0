/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the retro-themed emulator window, controls and menu integration.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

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
import jemu.ui.Debugger;
import jemu.ui.Display;
import jemu.ui.DisplayOverlay;
import jemu.ui.KeyTranslator;
import jemu.ui.Settings;
import jemu.ui.FPSListener;
import jemu.ui.EmulatorMenuHost;
import jemu.ui.JEMUMenuBar;

/** JEMU - The Java Emulation Platform Redesigned with modern retro GUI using JMenuBar */
public class RetroJEMU extends JComponent
        implements KeyListener,
                MouseListener,
                ActionListener,
                FocusListener,
                Runnable,
                DriveListener,
                FPSListener,
                EmulatorMenuHost,
                MouseMotionListener,
                MouseWheelListener {

    // ==================== Core Components ====================
    protected Computer computer = null;
    protected boolean isStandalone = false;
    protected Display display = new Display();
    protected Debugger debug = null;
    protected boolean started = false;
    protected boolean large = true;
    protected Thread focusThread = null;
    protected Color background;
    protected FileDialog fileChooser;
    protected boolean gotGames = false;
    protected boolean updatingBrand = false;
    protected boolean firstStart = true;

    // ==================== Parameter Storage ====================
    protected Map<String, String> parameters = new HashMap<>();

    // ==================== GUI Components ====================
    protected JPanel mainPanel;
    protected JPanel topBar;
    protected JPanel bottomBar;
    protected DisplayContainer displayContainer;
    protected JPanel floppyPanel;

    // MenuBar und Menus
    protected JMenuBar menuBar;
    protected RetroMenu menuBrand;
    protected RetroMenu menuComputer;
    protected RetroButton bSetComputer;
    protected RetroMenu menuProgram;

    // Current selections
    protected String currentBrand = "";
    protected String currentComputerKey = "";
    protected String currentComputerName = "";
    protected String currentProgramName = "";

    // Styled Components
    protected RetroButton bReset;
    protected RetroButton bResync;
    protected RetroButton bBoot;
    protected RetroButton bDebug;
    protected RetroButton bLoadFile;
    protected StyledToggleButton bDisplaySize;
    protected StyledToggleButton bFrameSkip;
    protected StyledToggleButton bCRTFilter;
    protected StyledToggleButton bBorder;

    // Power LED
    protected RetroPowerLED powerLED;
    // Floppy LEDs (0-4)
    protected RetroFloppyLED[] floppyLEDs = new RetroFloppyLED[8];
    protected int activeFloppyCount = 0;

    // Labels
    protected JLabel lblStatus;
    protected JLabel lblFloppyLabel;
    protected JLabel lblFPS;

    // Colors
    protected static final Color DARK_BG = RetroPalette.color(0x1A1A1E);
    protected static final Color PANEL_BG = RetroPalette.color(0x252528);
    protected static final Color MENU_BG = RetroPalette.color(0x2A2A2E);
    protected static final Color ACCENT_COLOR = RetroPalette.color(0x4A6A9A);
    protected static final Color TEXT_COLOR = RetroPalette.color(0xCCCCCC);
    protected static final Color BORDER_COLOR = RetroPalette.color(0x3A3A3A);
    protected static final Color STATUS_OK = RetroPalette.color(0x55AA55);
    protected static final Color STATUS_BUSY = RetroPalette.color(0xAAAA55);
    protected static final Color STATUS_ERROR = RetroPalette.color(0xAA5555);

    // Locale
    protected Locale loc;
    protected String localkeys;
    protected KeyTranslator translator;

    // ==================== Inner Class: DisplayContainer ====================
    protected class DisplayContainer extends JPanel {

        private static final int BORDER_SIZE = 4;
        private static final int PADDING = 8;

        public DisplayContainer() {
            setLayout(null);
            setBackground(Color.black);
            setOpaque(true);
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension displaySize = display.getPreferredSize();
            int totalBorder = (BORDER_SIZE * 2) + (PADDING * 2);
            return new Dimension(displaySize.width + totalBorder, displaySize.height + totalBorder);
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        public void doLayout() {
            Dimension size = getSize();
            Dimension displaySize = display.getPreferredSize();
            int x = (size.width - displaySize.width) / 2;
            int y = (size.height - displaySize.height) / 2;
            display.setBounds(x, y, displaySize.width, displaySize.height);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Dimension size = getSize();
            Dimension displaySize = display.getPreferredSize();
            int x = (size.width - displaySize.width) / 2;
            int y = (size.height - displaySize.height) / 2;
            g.setColor(DARK_BG);
            g.fillRect(
                    x - BORDER_SIZE,
                    y - BORDER_SIZE,
                    displaySize.width + BORDER_SIZE * 2,
                    displaySize.height + BORDER_SIZE * 2);
        }
    }

    // ==================== Constructor ====================
    public RetroJEMU() {
        initSwing();
        createComponents();
        enableEvents(AWTEvent.KEY_EVENT_MASK);
        setFocusable(true);
        installAltGuard();
    }

    /**
     * Swing's menu bar grabs VK_ALT before any component can consume it (the window menu pops up
     * top-left and the emulated machine never sees Alt). A KeyEventDispatcher runs ahead of
     * component dispatch, so Alt is forwarded to the guest here and consumed, keeping the menu bar
     * out. The event goes through the same KeyTranslator the normal key path uses (it rewrites
     * VK_ALT to VK_CLEAR, the code systems like the C64 detect Alt by), so Alt-combos everywhere
     * keep working.
     */
    private void installAltGuard() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager()
                .addKeyEventDispatcher(
                        e -> {
                            if (e.getKeyCode() != KeyEvent.VK_ALT || computer == null) {
                                return false;
                            }
                            if (MenuSelectionManager.defaultManager().getSelectedPath().length != 0
                                    || (e.getComponent() != display
                                            && !SwingUtilities.isDescendingFrom(
                                                    e.getComponent(), display)
                                            && !(e.getID() == KeyEvent.KEY_RELEASED && altkey))) {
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

    public final void initSwing() {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception e) {
            e.printStackTrace();
        }
        UIManager.put("Slider.paintValue", false);
        if (!RetroPalette.isBright()) jemu.ui.ToolTheme.installDark();
        try {
            Toolkit.getDefaultToolkit().setDynamicLayout(true);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    protected void createComponents() {
        bReset = new RetroButton("Reset");
        bReset.addActionListener(this);

        bResync = new RetroButton("ReSync");
        bResync.setPreferredSize(new Dimension(75, 32));
        bResync.setMaximumSize(new Dimension(75, 32));
        bResync.addActionListener(this);

        bBoot = new RetroButton("Boot", RetroPalette.color(0x5A6A4A));
        bBoot.addActionListener(this);

        bDebug = new RetroButton("Debug", RetroPalette.color(0x6A5A4A));
        bDebug.setPreferredSize(new Dimension(70, 32));
        bDebug.setMaximumSize(new Dimension(70, 32));
        bDebug.addActionListener(e -> showDebugger());

        bLoadFile = new RetroButton("Load...", RetroPalette.color(0x4A5A6A));
        bLoadFile.setPreferredSize(new Dimension(75, 32));
        bLoadFile.setMaximumSize(new Dimension(75, 32));
        bLoadFile.addActionListener(e -> loadFileDialog());

        bSetComputer = new RetroButton("Set", RetroPalette.color(0x2A3A6A));
        bSetComputer.setPreferredSize(new Dimension(50, 50));
        bSetComputer.setMaximumSize(new Dimension(50, 50));
        bSetComputer.addActionListener(this);

        bDisplaySize = new StyledToggleButton("SMALL", "LARGE");
        bDisplaySize.setSelected(true);
        bDisplaySize.addActionListener(e -> toggleDisplaySize());
        bDisplaySize.setEnabled(true);

        bFrameSkip = new StyledToggleButton("FRAMESKIP", "FULL FRAMES");
        bFrameSkip.addActionListener(e -> toggleFrameSkip());
        bFrameSkip.setEnabled(true);

        bCRTFilter = new StyledToggleButton("LCD", "CRT");
        bCRTFilter.addActionListener(e -> setCRT());

        bBorder = new StyledToggleButton("Border OFF", "Border ON");
        bBorder.addActionListener(e -> setUseFakeBorder());

        powerLED = new RetroPowerLED();

        for (int i = 0; i < floppyLEDs.length; i++) {
            floppyLEDs[i] = new RetroFloppyLED(i);
        }

        lblStatus = createLabel("Ready");
        lblStatus.setFont(new Font("Consolas", Font.BOLD, 11));
        lblStatus.setForeground(STATUS_OK);

        lblFPS = createLabel("-- FPS");
        lblFPS.setFont(new Font("Consolas", Font.BOLD, 11));
        lblFPS.setForeground(RetroPalette.color(0x888888));
    }

    protected JLabel createLabel(String text) {
        JLabel label = new JLabel(text);
        label.setForeground(TEXT_COLOR);
        label.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        return label;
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
                            updateStatus("Drop file to load...", STATUS_BUSY);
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
                    public void dragExit(DropTargetEvent dte) {
                        updateStatus("Ready", STATUS_OK);
                    }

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
                            updateStatus("Drop failed!", STATUS_ERROR);
                        }
                    }
                },
                true);
    }

    // ==================== Brand/Computer Management ====================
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

    private List<String> getUniqueNames() {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (ComputerDescriptor desc : Computer.COMPUTERS) {
            if (desc.shown) {
                names.add(desc.key);
            }
        }
        return new ArrayList<>(names);
    }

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

    private String getBrandForComputerKey(String key) {
        for (ComputerDescriptor desc : Computer.COMPUTERS) {
            if (desc.key.equalsIgnoreCase(key)) {
                return desc.brand;
            }
        }
        return null;
    }

    public String getParameter(String key, String def) {
        String a = Settings.get(key, def);
        setParameter(key, a);
        return Settings.get(key, def);
    }

    public void setParameter(String key, String set) {
        Settings.set(key, set);
    }

    // ==================== Initialization ====================
    public void init() {
        requestFocus();
    }

    public void start() {
        try {
            System.out.println("start()");
            Computer.printAvailableSystems();
            removeAll();
            background = DARK_BG;
            setBackground(DARK_BG);
            setLayout(new BorderLayout());

            loc = getLocale();
            localkeys = loc.toString().toUpperCase();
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
            display.addFPSListener(this);

            boolean debugMode = Util.getBoolean(getParameter("DEBUG", "false"));
            boolean fakeBorder = Util.getBoolean(getParameter("FAKEBORDER", "false"));
            this.bBorder.setSelected(fakeBorder);
            boolean pause = Util.getBoolean(getParameter("PAUSE", "false"));
            large = Util.getBoolean(getParameter("LARGE", "true"));
            bDisplaySize.setSelected(large);
            boolean isFrameskip = Util.getBoolean(getParameter("FRAMESKIP", "true"));
            this.bFrameSkip.setSelected(!isFrameskip);
            boolean useCRT = Util.getBoolean(getParameter("CRT", "false"));
            this.bCRTFilter.setSelected(useCRT);
            setCRT();

            System.out.println("DEBUG=" + debugMode + ", PAUSE=" + pause + ", LARGE=" + large);

            mainPanel = new JPanel(new BorderLayout(0, 0));
            mainPanel.setBackground(DARK_BG);
            add(mainPanel, BorderLayout.CENTER);

            topBar = createTopBar();
            mainPanel.add(topBar, BorderLayout.NORTH);

            displayContainer = new DisplayContainer();
            displayContainer.add(display);

            // Drag & Drop auf Display und DisplayContainer registrieren
            registerDropTarget(display);
            registerDropTarget(displayContainer);

            JPanel displayWrapper = new JPanel(new BorderLayout());
            displayWrapper.setBackground(DARK_BG);
            displayWrapper.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
            displayWrapper.add(displayContainer, BorderLayout.CENTER);

            // Auch auf dem displayWrapper registrieren
            registerDropTarget(displayWrapper);

            mainPanel.add(displayWrapper, BorderLayout.CENTER);

            bottomBar = createBottomBar();
            mainPanel.add(bottomBar, BorderLayout.SOUTH);

            if (computer == null) {
                String computerName = getParameter("COMPUTER", Computer.DEFAULT_COMPUTER);
                setComputer(computerName, !(debugMode || pause));
            } else if (!(debugMode || pause)) {
                computer.start();
            }
            System.out.println("Computer Set");

            display.requestFocus();
            if (debugMode) {
                showDebugger();
            }
            this.setUseFakeBorder();
            started = true;
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    protected JPanel createTopBar() {
        JPanel bar = new JPanel();
        bar.setLayout(new BoxLayout(bar, BoxLayout.X_AXIS));
        bar.setBackground(PANEL_BG);
        bar.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(0, 0, 1, 0, BORDER_COLOR),
                        BorderFactory.createEmptyBorder(2, 6, 2, 6)));

        JLabel title = new JLabel("JEMU");
        title.setFont(new Font("Consolas", Font.BOLD, 24));
        title.setForeground(ACCENT_COLOR);
        bar.add(title);
        bar.add(Box.createHorizontalStrut(6));

        JLabel version = new JLabel("v2.0");
        version.setFont(new Font("Consolas", Font.PLAIN, 10));
        version.setForeground(RetroPalette.color(0x666666));
        bar.add(version);

        // Keep the legacy selector objects for their existing state updates.
        menuBar = createMenuBar();
        /* Legacy selectors are now available in the main window menu bar.
        bar.add(Box.createHorizontalStrut(8));
        bar.add(createVerticalSeparator());
        bar.add(Box.createHorizontalStrut(6));
        bar.add(menuBar);
        */

        bar.add(Box.createHorizontalStrut(8));
        bar.add(createVerticalSeparator());
        bar.add(Box.createHorizontalStrut(6));
        RetroMenuBar programBar = new RetroMenuBar();
        programBar.add(menuProgram);
        programBar.setPreferredSize(new Dimension(programBar.getPreferredSize().width, 28));
        programBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));
        programBar.setAlignmentY(Component.CENTER_ALIGNMENT);
        bar.add(programBar);

        bar.setPreferredSize(new Dimension(bar.getPreferredSize().width, 34));
        bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
        return bar;
    }

    protected JMenuBar createMenuBar() {
        RetroMenuBar bar = new RetroMenuBar();

        // === Brand Menu ===
        menuBrand = new RetroMenu("Brand ?");
        populateBrandMenu();
        bar.add(menuBrand);

        bar.add(Box.createHorizontalStrut(5));

        // === Computer Menu ===
        menuComputer = new RetroMenu("Computer ?");
        RetroMenuItem noneItem = new RetroMenuItem("-- Select Brand First --");
        noneItem.setEnabled(false);
        menuComputer.add(noneItem);
        bar.add(menuComputer);

        bar.add(Box.createHorizontalStrut(5));

        // === Set Button ===
        bar.add(bSetComputer);

        bar.add(Box.createHorizontalStrut(10));
        bar.add(createVerticalSeparator());
        bar.add(Box.createHorizontalStrut(10));

        // === Program Menu ===
        menuProgram = new RetroMenu("Programs ?");
        RetroMenuItem noneItem2 = new RetroMenuItem("-- Select System First --");
        noneItem2.setEnabled(false);
        menuProgram.add(noneItem2);
        bar.add(menuProgram);

        bar.add(Box.createHorizontalStrut(5));

        return bar;
    }

    protected void populateBrandMenu() {
        menuBrand.removeAll();
        ButtonGroup group = new ButtonGroup();

        List<String> brands = getUniqueBrands();

        for (String brand : brands) {
            RetroLEDMenuItem item = new RetroLEDMenuItem(brand);
            item.setSelected(brand.equals(currentBrand));

            item.addActionListener(
                    e -> {
                        if (!updatingBrand) {
                            currentBrand = brand;
                            menuBrand.setText("Brand: " + brand);
                            populateComputerMenu(brand);
                        }
                        display.requestFocus();
                    });

            group.add(item);
            menuBrand.add(item);
        }
    }

    protected void populateComputerMenu(String brand) {
        updatingBrand = true;
        menuComputer.removeAll();
        ButtonGroup group = new ButtonGroup();

        List<ComputerDescriptor> computers = getComputersForBrand(brand);

        if (computers.isEmpty()) {
            RetroMenuItem noneItem = new RetroMenuItem("-- No Computers --");
            noneItem.setEnabled(false);
            menuComputer.add(noneItem);
        } else {
            for (ComputerDescriptor desc : computers) {
                RetroLEDMenuItem item = new RetroLEDMenuItem(desc.name);
                item.setSelected(desc.key.equalsIgnoreCase(currentComputerKey));

                final String key = desc.key;
                final String name = desc.name;

                item.addActionListener(
                        e -> {
                            currentComputerKey = key;
                            menuComputer.setText("Computer: " + name);
                            display.requestFocus();
                        });

                group.add(item);
                menuComputer.add(item);
            }
        }

        menuComputer.setText("Computer ?");
        updatingBrand = false;
    }

    protected void populateProgramMenu() {
        menuProgram.removeAll();

        if (computer == null) {
            RetroMenuItem noneItem = new RetroMenuItem("-- No Computer --");
            noneItem.setEnabled(false);
            menuProgram.add(noneItem);
            return;
        }

        List<FileDescriptor> files = computer.getFiles();

        if (files == null || files.isEmpty()) {
            RetroMenuItem noneItem = new RetroMenuItem("-- None Available --");
            noneItem.setEnabled(false);
            menuProgram.add(noneItem);
            return;
        }

        if (files.size() > 20) {
            int groupSize = 15;
            int groupCount = (files.size() + groupSize - 1) / groupSize;

            for (int g = 0; g < groupCount; g++) {
                int start = g * groupSize;
                int end = Math.min(start + groupSize, files.size());

                String firstDesc = files.get(start).description;
                String lastDesc = files.get(end - 1).description;
                String menuTitle =
                        firstDesc.substring(0, Math.min(3, firstDesc.length())).toUpperCase()
                                + " - "
                                + lastDesc.substring(0, Math.min(3, lastDesc.length()))
                                        .toUpperCase();

                RetroSubMenu subMenu = new RetroSubMenu(menuTitle);

                for (int i = start; i < end; i++) {
                    FileDescriptor file = files.get(i);
                    RetroMenuItem item = new RetroMenuItem(file.description);

                    final String filename = file.filename;
                    final String desc = file.description;
                    item.addActionListener(
                            e -> {
                                if (filename != null && !filename.isEmpty()) {
                                    loadFile(filename);
                                    menuProgram.setText("Program: " + desc);
                                    currentProgramName = desc;
                                }
                                focusDisplay();
                            });
                    subMenu.add(item);
                }

                menuProgram.add(subMenu);
            }
        } else {
            for (FileDescriptor file : files) {
                RetroMenuItem item = new RetroMenuItem(file.description);

                final String filename = file.filename;
                final String desc = file.description;
                item.addActionListener(
                        e -> {
                            if (filename != null && !filename.isEmpty()) {
                                loadFile(filename);
                                menuProgram.setText("Program: " + desc);
                                currentProgramName = desc;
                            }
                            focusDisplay();
                        });
                menuProgram.add(item);
            }
        }
    }

    protected JPanel createBottomBar() {
        JPanel bottomContainer = new JPanel();
        bottomContainer.setLayout(new BoxLayout(bottomContainer, BoxLayout.Y_AXIS));
        bottomContainer.setBackground(PANEL_BG);

        // === OBERE ZEILE: LEDs und Display-Optionen ===
        JPanel topRow = new JPanel();
        topRow.setLayout(new BoxLayout(topRow, BoxLayout.X_AXIS));
        topRow.setBackground(PANEL_BG);
        topRow.setBorder(BorderFactory.createEmptyBorder(6, 12, 3, 12));

        topRow.add(powerLED);
        powerLED.setActive(true);
        topRow.add(Box.createHorizontalStrut(10));

        floppyPanel = new JPanel();
        floppyPanel.setLayout(new BoxLayout(floppyPanel, BoxLayout.X_AXIS));
        floppyPanel.setOpaque(false);

        lblFloppyLabel = new JLabel("DRIVES ");
        lblFloppyLabel.setFont(new Font("Consolas", Font.BOLD, 12));
        lblFloppyLabel.setForeground(RetroPalette.color(0x666666));
        floppyPanel.add(lblFloppyLabel);

        for (int i = 0; i < floppyLEDs.length; i++) {
            floppyPanel.add(floppyLEDs[i]);
            floppyLEDs[i].setVisible(false);
        }

        topRow.add(floppyPanel);
        floppyPanel.setVisible(false);

        topRow.add(Box.createHorizontalStrut(15));
        topRow.add(createVerticalSeparator());
        topRow.add(Box.createHorizontalStrut(15));

        JLabel displayLabel = new JLabel("DISPLAY ");
        displayLabel.setFont(new Font("Consolas", Font.BOLD, 12));
        displayLabel.setForeground(RetroPalette.color(0x666666));
        topRow.add(displayLabel);
        topRow.add(Box.createHorizontalStrut(8));

        topRow.add(bDisplaySize);
        bDisplaySize.setVisible(false);
        topRow.add(Box.createHorizontalStrut(10));
        topRow.add(bFrameSkip);
        topRow.add(Box.createHorizontalStrut(10));
        topRow.add(bCRTFilter);
        topRow.add(Box.createHorizontalStrut(10));
        topRow.add(bBorder);

        topRow.add(Box.createHorizontalGlue());

        // === UNTERE ZEILE: FPS, Status, Buttons ===
        JPanel bottomRow = new JPanel();
        bottomRow.setLayout(new BoxLayout(bottomRow, BoxLayout.X_AXIS));
        bottomRow.setBackground(PANEL_BG);
        bottomRow.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(1, 0, 0, 0, BORDER_COLOR),
                        BorderFactory.createEmptyBorder(4, 12, 6, 12)));

        JLabel fpsLabel = new JLabel("FPS: ");
        fpsLabel.setFont(new Font("Consolas", Font.BOLD, 10));
        fpsLabel.setForeground(RetroPalette.color(0x666666));
        bottomRow.add(fpsLabel);
        bottomRow.add(lblFPS);
        lblFPS.setPreferredSize(new Dimension(125, 14));

        bottomRow.add(Box.createHorizontalStrut(8));
        bottomRow.add(createVerticalSeparator());
        bottomRow.add(Box.createHorizontalStrut(8));

        JLabel statusLabel = new JLabel("STATUS: ");
        statusLabel.setFont(new Font("Consolas", Font.BOLD, 10));
        statusLabel.setForeground(RetroPalette.color(0x666666));
        bottomRow.add(statusLabel);
        bottomRow.add(lblStatus);
        lblStatus.setPreferredSize(new Dimension(180, 14));

        bottomRow.add(Box.createHorizontalGlue());

        bBoot.setVisible(false);
        bottomRow.add(bBoot);
        bottomRow.add(Box.createHorizontalStrut(8));
        bottomRow.add(bResync);
        bottomRow.add(Box.createHorizontalStrut(8));
        bottomRow.add(bReset);
        bottomRow.add(Box.createHorizontalStrut(8));
        bottomRow.add(bLoadFile);
        bottomRow.add(Box.createHorizontalStrut(8));
        bottomRow.add(bDebug);

        JPanel topBorder = new JPanel();
        topBorder.setBackground(BORDER_COLOR);
        topBorder.setPreferredSize(new Dimension(1, 1));
        topBorder.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));

        bottomContainer.add(topBorder);
        bottomContainer.add(topRow);
        bottomContainer.add(bottomRow);

        return bottomContainer;
    }

    // ==================== FPS Listener ====================
    @Override
    public void fpsUpdated(int fps) {
        if (lblFPS != null) {
            lblFPS.setText(
                    fps + " | " + (display == null ? 0 : display.getChangedFPS()) + " changed");
            if (fps >= 45) {
                lblFPS.setForeground(STATUS_OK);
            } else if (fps >= 25) {
                lblFPS.setForeground(STATUS_BUSY);
            } else {
                lblFPS.setForeground(STATUS_ERROR);
            }
        }
    }

    protected JSeparator createVerticalSeparator() {
        JSeparator sep = new JSeparator(JSeparator.VERTICAL);
        sep.setPreferredSize(new Dimension(1, 24));
        sep.setMaximumSize(new Dimension(1, 24));
        sep.setForeground(BORDER_COLOR);
        return sep;
    }

    protected void updateFloppyLEDs() {
        Drive[] floppies = computer != null ? computer.getActivityDrives() : null;
        int count = 0;

        if (floppies != null) {
            for (int i = 0; i < floppies.length && i < floppyLEDs.length; i++) {
                if (floppies[i] != null) {
                    count++;
                }
            }
        }

        activeFloppyCount = count;

        for (int i = 0; i < floppyLEDs.length; i++) {
            if (floppyLEDs[i] != null) {
                Drive drive = floppies != null && i < floppies.length ? floppies[i] : null;
                floppyLEDs[i].setVisible(drive != null);
                floppyLEDs[i].setHardDisk(drive != null && drive.isHardDisk());
                floppyLEDs[i].setActive(drive != null && drive.isActive());
                if (drive != null) {
                    drive.setActiveListener(this);
                    floppyLEDs[i].setToolTipText(drive.getName());
                    if (computer instanceof jemu.system.pc486.PC486) {
                        String name = drive.getName() == null ? "" : drive.getName();
                        String label;
                        if (name.startsWith("Floppy ")) label = name.substring(7) + ":";
                        else if (name.contains("CD-ROM")) label = "CD";
                        else if (name.contains("IDE"))
                            label =
                                    (name.startsWith("Primary") ? "P" : "S")
                                            + "-"
                                            + (name.endsWith("Master") ? "M" : "S");
                        else label = "D" + i;
                        floppyLEDs[i].setDriveNumber(label, i);
                    } else if (drive.getName() != null && drive.getName().contains("CD-ROM"))
                        floppyLEDs[i].setDriveNumber("CD", i);
                    else if (drive.isHardDisk()) floppyLEDs[i].setDriveNumber(drive.getName(), i);
                }
            }
        }

        boolean hasFloppies = activeFloppyCount > 0;
        if (floppyPanel != null) {
            floppyPanel.setVisible(hasFloppies);
        }
        if (lblFloppyLabel != null) {
            lblFloppyLabel.setVisible(hasFloppies);
        }

        System.out.println("Updated Floppy LEDs: " + activeFloppyCount + " drives");
    }

    // ==================== Computer Management ====================
    private boolean skipLastMediaRestore;

    @Override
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

    @Override
    public void reloadComputer(String key, boolean start) throws Exception {
        setComputer(key, start, true);
    }

    public void setComputer(String name) throws Exception {
        setComputer(name, true);
    }

    public void setComputer(String name, boolean start) throws Exception {
        setComputer(name, start, false);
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
            currentComputerKey = name;
            for (ComputerDescriptor desc : Computer.COMPUTERS) {
                if (desc.key.equalsIgnoreCase(name)) {
                    currentComputerName = desc.name;
                    currentBrand = desc.brand;
                    break;
                }
            }
            if (menuBrand != null) {
                populateBrandMenu();
                menuBrand.setText("Brand: " + currentBrand);
            }
            if (menuComputer != null) {
                populateComputerMenu(currentBrand);
                menuComputer.setText("System: " + currentComputerName);
            }
            updateStatus("ROM files missing / could not be loaded", STATUS_ERROR);
            updateFloppyLEDs();
            display.showStartupNotice(help);
            rePack();
            System.err.println(help);
        } finally {
            jemu.util.RomFiles.endStartup();
        }
    }

    private void setComputerInternal(String name, boolean start, boolean force) throws Exception {
        System.out.println("setComputer: " + name);
        setParameter("COMPUTER", name);

        boolean isBBC = name.toUpperCase().contains("BBC");

        if (bBoot != null) {
            bBoot.setVisible(isBBC);
        }

        if (computer == null || force || !name.equalsIgnoreCase(computer.getName())) {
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
                    () -> SwingUtilities.invokeLater(this::updateFloppyLEDs));

            setFullSize(large);
            computer.initialise();
            JEMUMenuBar.restoreMachineExtras(computer);
            if (computer instanceof jemu.system.cpc.CPC)
                ((jemu.system.cpc.CPC) computer).applySelectedRoms();
            else if (computer instanceof jemu.system.cpc.CPCPlus)
                ((jemu.system.cpc.CPCPlus) computer).applySelectedRoms();
            computer.beginMediaSession(
                    !skipLastMediaRestore && jemu.ui.StartupOptions.restoreMedia());
            jemu.ui.StartupOptions.prepareComputer(computer);

            Drive[] floppies = computer.getActivityDrives();
            if (floppies != null) {
                for (int i = 0; i < floppies.length; i++) {
                    if (floppies[i] != null) {
                        floppies[i].setActiveListener(this);
                    }
                }
            }

            gotGames = false;
            try {
                populateProgramMenu();
            } finally {
                gotGames = true;
            }

            for (int i = 0; i < floppyLEDs.length; i++) {
                String brand = computer.getBrand().toLowerCase();
                String system = computer.getSystem().toLowerCase();
                if (system.contains("amiga")) {
                    floppyLEDs[i].setDriveNumber(("DF" + i), i);
                } else if (brand.contains("ommodo")) {
                    floppyLEDs[i].setDriveNumber(("#" + (i + 8)), i);
                } else if (brand.contains("amstr")) {
                    floppyLEDs[i].setDriveNumber(("" + (char) (65 + i)), i);
                } else {
                    floppyLEDs[i].setDriveNumber("D" + i, i);
                }
                floppyLEDs[i].repaint();
            }
            updateFloppyLEDs();

            {
                currentComputerKey = name;
                for (ComputerDescriptor desc : Computer.COMPUTERS) {
                    if (desc.key.equalsIgnoreCase(name)) {
                        currentComputerName = desc.name;
                        currentBrand = desc.brand;
                        break;
                    }
                }

                if (menuBrand != null) {
                    populateBrandMenu();
                    menuBrand.setText("Brand: " + currentBrand);
                }
                if (menuComputer != null) {
                    populateComputerMenu(currentBrand);
                    menuComputer.setText("System: " + currentComputerName);
                }
            }

            if (menuProgram != null) {
                menuProgram.setText("Program");
                currentProgramName = "";
            }

            firstStart = false;

            if (debugPanel != null) {
                debugPanel.setComputer(computer);
            }
            if (debug != null) {
                debug.setComputer(computer);
            }

            if (computer.getBrand().toLowerCase().contains("amstrad")) {
                display.setOverlayFontStyle(DisplayOverlay.FontStyle.CPC);
            } else if (computer.getBrand().toLowerCase().contains("commodore")
                    && !computer.getName().toLowerCase().contains("pet")
                    && !computer.getName().toLowerCase().contains("vic")) {
                display.setOverlayFontStyle(DisplayOverlay.FontStyle.C64);
            } else if (computer.getBrand().toLowerCase().contains("sinclair")) {
                display.setOverlayFontStyle(DisplayOverlay.FontStyle.SPECTRUM);
            } else {
                display.setOverlayFontStyle(DisplayOverlay.FontStyle.NOSTROMO);
            }

            computer.setAutoFrameskip(!this.bFrameSkip.isSelected());

            display.showInfo(
                    display.imageHeight - 14,
                    "* " + computer.getBrand() + " " + computer.getSystem() + " *",
                    50);
            display.getOverlay().showImage(computer.getName());

            if (start) {
                computer.start();
            }

            updateStatus("Running", STATUS_OK);
            rePack();
        }
    }

    protected void updateStatus(String text, Color color) {
        if (lblStatus != null) {
            lblStatus.setText(text);
            lblStatus.setForeground(color);
        }
    }

    protected void updateStatus(String text) {
        updateStatus(text, STATUS_OK);
    }

    public void setUseFakeBorder() {
        display.setUseFakeBorder(bBorder.isSelected());
        setParameter("FAKEBORDER", "" + bBorder.isSelected());
        jemu.tools.basic.BasicWorkbench.packEmulatorWindow(findWindow(this));
    }

    public void setFullSize(boolean value) {
        large = value;
        if (computer != null) {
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

        if (displayContainer != null) {
            displayContainer.revalidate();
            displayContainer.repaint();
        }
        revalidate();
        repaint();
    }

    protected void rePack() {
        Window window = findWindow(this);
        if (window != null) {
            jemu.tools.basic.BasicWorkbench.packEmulatorWindow(window);
        }
    }

    protected void toggleDisplaySize() {
        large = bDisplaySize.isSelected();
        setFullSize(large);
        rePack();
    }

    protected void toggleFrameSkip() {
        this.setParameter("FRAMESKIP", (!bFrameSkip.isSelected() ? "true" : "false"));
        if (computer != null) computer.setAutoFrameskip(!bFrameSkip.isSelected());
    }

    protected void setCRT() {
        this.setParameter("CRT", (bCRTFilter.isSelected() ? "true" : "false"));
        display.setCRTFilter(bCRTFilter.isSelected());
    }

    // ==================== File Loading ====================
    public String loadFile(String name) {
        try {
            File a = new File(computer.getFilePath() + "/" + name);
            String path = a.getParent();
            Path filePath = Paths.get(path);
            if (!Files.exists(filePath)) {
                Files.createDirectories(filePath);
            }
        } catch (Exception ex) {
            ex.printStackTrace();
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
            updateStatus("Loading...", STATUS_BUSY);

            try {
                computer.loadFile(type, (usePath ? computer.getFilePath() : "") + name);
                result = computer.getFileInfo(name);

                String shortName = name;
                int lastSlash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
                if (lastSlash >= 0) {
                    shortName = name.substring(lastSlash + 1);
                }
                updateStatus("Loaded: " + shortName, STATUS_OK);
            } finally {
                focusDisplay();
                if (running && stopBeforeLoad) {
                    computer.start();
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            updateStatus("Load Error!", STATUS_ERROR);
        }
        return result;
    }

    protected void loadFileDialog() {
        if (fileChooser == null) {
            fileChooser = new FileDialog(new Frame(), "Load Emulator File", FileDialog.LOAD);
        }
        fileChooser.setVisible(true);
        if (fileChooser.getFile() != null) {
            loadFile(
                    Computer.TYPE_SNAPSHOT,
                    fileChooser.getDirectory() + "/" + fileChooser.getFile(),
                    false);
        }
        display.requestFocus();
    }

    // ==================== Drive Listener ====================
    @Override
    public void driveActiveChanged(Drive drive, boolean active) {
        Drive[] floppies = computer != null ? computer.getActivityDrives() : null;
        if (floppies != null) {
            for (int i = 0; i < floppies.length && i < floppyLEDs.length; i++) {
                if (floppies[i] == drive && floppyLEDs[i] != null) {
                    final int led = i;
                    final boolean lit = active;
                    SwingUtilities.invokeLater(() -> floppyLEDs[led].setActive(lit));
                    break;
                }
            }
        }

        if (active) {
            updateStatus("Drive access...", STATUS_BUSY);
        } else {
            boolean anyActive = false;
            if (floppies != null) {
                for (Drive f : floppies) {
                    if (f != null && f.isActive()) {
                        anyActive = true;
                        break;
                    }
                }
            }
            if (!anyActive) {
                updateStatus("Running", STATUS_OK);
            }
        }
    }

    // ==================== ActionListener ====================
    @Override
    public void actionPerformed(ActionEvent e) {
        Object source = e.getSource();
        if (source == bReset) {
            if (display.hasStartupNotice()) {
                try {
                    setComputer(currentComputerKey, true, true);
                } catch (Exception ex) {
                    ex.printStackTrace();
                }
            } else if (computer != null) {
                computer.reset();
                updateStatus("Reset", STATUS_OK);
            }
        } else if (source == bResync) {
            if (computer != null) {
                computer.resync();
                updateStatus("Resync...", STATUS_OK);
            }
        } else if (source == bBoot) {
            BBC.boot();
            updateStatus("Booting...", STATUS_BUSY);
        } else if (source == bSetComputer) {
            if (currentComputerKey != null && !currentComputerKey.isEmpty()) {
                try {
                    setComputer(currentComputerKey);
                    display.requestFocus();
                } catch (Exception ex) {
                    ex.printStackTrace();
                    updateStatus("Error!", STATUS_ERROR);
                }
            }
        }
        display.requestFocus();
    }

    // ==================== Key & Mouse Events ====================
    @Override
    public void keyTyped(KeyEvent e) {}

    protected boolean altkey = false;
    protected boolean ctrlkey = false;
    private boolean filesReloadPressed;

    public void keyPressed(KeyEvent e) {
        if (computer == null) return;
        if (e.getKeyCode() == KeyEvent.VK_F
                && (filesReloadPressed
                        || ((altkey || e.isAltDown()) && (ctrlkey || e.isControlDown())))) {
            e.consume();
            if (filesReloadPressed || computer == null) return;
            filesReloadPressed = true;
            altkey = ctrlkey = false;
            computer.refreshFiles();
            try {
                setComputer(computer.getName(), true, true);
            } catch (Exception ex) {
                ex.printStackTrace();
                updateStatus("Reload failed: " + ex.getMessage(), STATUS_ERROR);
            }
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_ESCAPE && computer.getDisplay().isFullscreen()) {
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_ALT) {
            altkey = true;
        }
        if (e.getKeyCode() == KeyEvent.VK_CONTROL) {
            ctrlkey = true;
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
        if (e.getKeyCode() == KeyEvent.VK_F && filesReloadPressed) {
            filesReloadPressed = false;
            e.consume();
            return;
        }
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

    @Override
    public void mouseClicked(MouseEvent e) {
        if (e.getClickCount() == 2 && ctrlkey) {
            if ((e.getModifiers() & MouseEvent.BUTTON1_MASK) != 0) {
                showDebugger();
            } else {
                loadFileDialog();
            }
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
                            / Math.max(1, display.getPointerViewportSize().width),
                    dy
                            * (double) display.getPointerSourceHeight()
                            / Math.max(1, display.getPointerViewportSize().height));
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

    @Override
    public void focusLost(FocusEvent e) {
        releaseSf2Mouse();
        if (computer != null) {
            computer.displayLostFocus();
        }
    }

    @Override
    public void focusGained(FocusEvent e) {}

    // ==================== Debugger ====================
    protected RetroDebugger debugPanel = null;
    protected JFrame debugFrame;

    protected RetroDebugger createDebugger() {
        return new RetroDebugger();
    }

    protected String debuggerTitle() {
        return "JEMU - Debugger";
    }

    protected Dimension debuggerSize() {
        return new Dimension(760, 600);
    }

    protected boolean debuggerResizable() {
        return false;
    }

    public void showDebugger() {
        try {
            System.out.println("showDebugger");
            if (debugPanel == null) {
                debugPanel = createDebugger();
                debugPanel.setComputer(computer);
                debugFrame = new JFrame(debuggerTitle());
                debugFrame.setLayout(new BorderLayout());
                debugFrame.add(debugPanel, BorderLayout.CENTER);
                debugFrame.setPreferredSize(debuggerSize());
                debugFrame.setResizable(debuggerResizable());
                debugFrame.pack();
                Dimension d = Toolkit.getDefaultToolkit().getScreenSize();
                debugFrame.setLocation(
                        (d.width - debugFrame.getSize().width) / 2,
                        (d.height - debugFrame.getSize().height) / 2);
            }
            debugFrame.setVisible(true);
            debugFrame.toFront();
            if (computer != null) {
                computer.stop();
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    // ==================== Utility Methods ====================
    public Window findWindow(Component comp) {
        while (comp != null) {
            if (comp instanceof Window) {
                return (Window) comp;
            }
            comp = comp.getParent();
        }
        return null;
    }

    public Computer getComputer() {
        return computer;
    }

    @Override
    public Component menuComponent() {
        return this;
    }

    public JEMUMenuBar createMainMenuBar() {
        JEMUMenuBar menus = new JEMUMenuBar(this);
        RetroMenuTheme.apply(menus);
        return menus;
    }

    @Override
    public Display menuDisplay() {
        return display;
    }

    @Override
    public void refreshDriveIndicators() {
        updateFloppyLEDs();
    }

    @Override
    public void showMenuDebugger() {
        showDebugger();
    }

    @Override
    public boolean menuCrtSelected() {
        return bCRTFilter.isSelected();
    }

    @Override
    public boolean menuFrameskipSelected() {
        return !bFrameSkip.isSelected();
    }

    @Override
    public boolean menuBorderSelected() {
        return bBorder.isSelected();
    }

    @Override
    public void setMenuCrt(boolean value) {
        bCRTFilter.setSelected(value);
        setCRT();
    }

    @Override
    public void setMenuFrameskip(boolean value) {
        bFrameSkip.setSelected(!value);
        toggleFrameSkip();
        Settings.setBoolean("FRAMESKIP", value);
    }

    @Override
    public void setMenuBorder(boolean value) {
        bBorder.setSelected(value);
        setUseFakeBorder();
    }

    public void resetComputer() {
        if (computer != null) {
            computer.reset();
            computer.start();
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
        // Swing restores the previous focus owner while closing a popup. Request
        // it again after that action, so Space reaches the emulated keyboard.
        javax.swing.SwingUtilities.invokeLater(
                () -> {
                    if (display != null && display.isShowing()) {
                        display.requestFocusInWindow();
                    }
                });
    }

    public void startComputer() {
        if (computer != null) {
            computer.start();
        }
    }

    @Override
    public void run() {}

    public void stop() {
        System.out.println("stop()");
        if (computer != null) {
            computer.stop();
        }
    }

    public void destroy() {
        display.removeFPSListener(this);
        if (computer != null) {
            computer.dispose();
        }
    }

    public String getComponentInfo() {
        return "JEMU - The Java Emulation Platform v2.0";
    }

    @Override
    public void update(Graphics g) {
        paint(g);
    }

    public List<String> getFiles() {
        List<FileDescriptor> files = computer == null ? new ArrayList<>() : computer.getFiles();
        List<String> result =
                files.isEmpty() ? new ArrayList<>() : new ArrayList<>(files.size() * 2);
        for (FileDescriptor file : files) {
            result.add(file.description);
            result.add(file.filename);
        }
        return result;
    }

    public List<String> getComputers() {
        List<String> result = new ArrayList<>(Computer.COMPUTERS.length * 2);
        for (ComputerDescriptor desc : Computer.COMPUTERS) {
            if (desc.shown) {
                result.add(desc.name);
                result.add(desc.key);
            }
        }
        return result;
    }

    public String getFloppyImageName(int drive, int head) {
        Drive[] floppies = computer != null ? computer.getFloppyDrives() : null;
        String result = "Invalid Drive " + drive;
        if (floppies != null && floppies.length > drive) {
            DiscImage image = floppies[drive].getDisc(head);
            result = image != null ? image.getName() : "No Disc in Drive " + drive;
        }
        return result;
    }

    public String getFloppyImageName(int drive) {
        return getFloppyImageName(drive, Drive.HEAD_0);
    }

    // ==================== Main Method ====================
    public static void main(String[] args) {
        launch(RetroJEMU::new, "JEMU 2.0 - Improved Java Emulation Platform");
    }

    protected static void launch(
            java.util.function.Supplier<? extends RetroJEMU> factory, String title) {
        SwingUtilities.invokeLater(
                () -> {
                    RetroJEMU component = factory.get();
                    component.isStandalone = true;

                    JFrame frame =
                            new JFrame() {
                                @Override
                                protected void processWindowEvent(WindowEvent e) {
                                    super.processWindowEvent(e);
                                    if (e.getID() == WindowEvent.WINDOW_CLOSING) {
                                        component.stop();
                                        component.destroy();
                                        System.exit(0);
                                    }
                                }
                            };

                    frame.setTitle(title);
                    frame.setBackground(DARK_BG);
                    frame.getContentPane().setBackground(DARK_BG);
                    frame.getContentPane().add(component, BorderLayout.CENTER);

                    component.init();
                    component.start();
                    component.display.setFrame(frame);
                    frame.setJMenuBar(component.createMainMenuBar());

                    frame.setResizable(false);
                    frame.pack();

                    Dimension d = Toolkit.getDefaultToolkit().getScreenSize();
                    frame.setLocation(
                            (d.width - frame.getSize().width) / 2,
                            (d.height - frame.getSize().height) / 2);
                    frame.setVisible(true);
                    jemu.ui.StartupOptions.windowReady(component.display, frame);
                });
    }
}
