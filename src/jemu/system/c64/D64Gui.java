/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      GUI for managing D64 disk images.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c64;

import jemu.core.device.storage.floppy.C1541;
import javax.swing.*;
import javax.swing.border.*;
import javax.swing.table.*;
import javax.swing.filechooser.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import java.util.List;

/**
 * GUI for managing D64 disk images.
 *
 * <p>Features: - Open/Save D64 files - View directory listing (Table or authentic C64 style) -
 * Extract files to PRG - Add PRG files to disk - Delete/Rename files - Create new formatted disks -
 * Format existing disks - Disk information display - C64 character rendering from CHARGEN.ROM
 */
public class D64Gui extends JFrame {

    // Current disk
    protected D64DiscImage disk = null;
    protected String currentFilename = null;

    // Optional C64 reference
    protected C64 c64 = null;

    // GUI Components
    protected JTable fileTable;
    protected DefaultTableModel tableModel;
    protected JLabel statusLabel;
    protected JLabel diskInfoLabel;
    protected JProgressBar spaceBar;

    // View switching
    protected JPanel viewPanel;
    protected C64DirectoryPanel c64Panel;
    protected boolean useC64View = true; // Standard: C64 View aktiv
    protected JScrollPane tableScrollPane;
    protected JScrollPane c64ScrollPane;
    protected JToggleButton c64ViewToggleButton;

    // Menu items
    protected JMenuItem saveMenuItem;
    protected JMenuItem saveAsMenuItem;
    protected JMenuItem closeMenuItem;
    protected JMenuItem extractMenuItem;
    protected JMenuItem deleteMenuItem;
    protected JMenuItem renameMenuItem;
    protected JMenuItem loadToC64MenuItem;
    protected JMenuItem formatMenuItem;
    protected JCheckBoxMenuItem c64ViewMenuItem;

    // Toolbar buttons
    protected JButton saveButton;
    protected JButton extractButton;
    protected JButton deleteButton;
    protected JButton addButton;
    protected JButton formatButton;

    // Last used directory
    protected File lastDirectory = new File(System.getProperty("user.dir"));

    // ==================== Constructor ====================

    public D64Gui() {
        this(null);
    }

    public D64Gui(C64 c64) {
        super("D64 Disk Manager");
        this.c64 = c64;

        initComponents();
        initMenuBar();
        initToolBar();
        initTable();
        initC64Panel();
        initStatusBar();

        // Initial view auf C64 setzen
        CardLayout cl = (CardLayout) viewPanel.getLayout();
        cl.show(viewPanel, "C64");
        ((TitledBorder) viewPanel.getBorder()).setTitle("Directory (C64 Style)");

        setSize(550, 650);
        setMinimumSize(new Dimension(550, 650));
        setLocationRelativeTo(null);
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);

        updateUI();
        setupKeyboardShortcuts();
    }

    // ==================== Initialization ====================

    protected void initComponents() {
        setLayout(new BorderLayout(5, 5));

        JPanel mainPanel = new JPanel(new BorderLayout(5, 5));
        mainPanel.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));

        JPanel infoPanel = createInfoPanel();
        mainPanel.add(infoPanel, BorderLayout.NORTH);

        // Create card layout for switching views
        viewPanel = new JPanel(new CardLayout());
        viewPanel.setBorder(BorderFactory.createTitledBorder("Directory"));

        // Table view placeholder (will be set up in initTable)
        tableScrollPane = new JScrollPane();
        viewPanel.add(tableScrollPane, "TABLE");

        mainPanel.add(viewPanel, BorderLayout.CENTER);

        add(mainPanel, BorderLayout.CENTER);
    }

    protected JPanel createInfoPanel() {
        JPanel panel = new JPanel(new BorderLayout(10, 5));
        panel.setBorder(BorderFactory.createTitledBorder("Disk Information"));

        diskInfoLabel = new JLabel("No disk loaded");
        diskInfoLabel.setFont(new Font(Font.MONOSPACED, Font.BOLD, 14));
        panel.add(diskInfoLabel, BorderLayout.CENTER);

        JPanel spacePanel = new JPanel(new BorderLayout(5, 0));
        spacePanel.add(new JLabel("Free: "), BorderLayout.WEST);
        spaceBar = new JProgressBar(0, 664);
        spaceBar.setValue(664);
        spaceBar.setStringPainted(true);
        spaceBar.setString("664 blocks");
        spaceBar.setPreferredSize(new Dimension(200, 20));
        spacePanel.add(spaceBar, BorderLayout.CENTER);
        panel.add(spacePanel, BorderLayout.EAST);

        return panel;
    }

    protected void initMenuBar() {
        JMenuBar menuBar = new JMenuBar();

        // ===== File Menu =====
        JMenu fileMenu = new JMenu("File");
        fileMenu.setMnemonic(KeyEvent.VK_F);

        JMenuItem newMenuItem = new JMenuItem("New Disk...", KeyEvent.VK_N);
        newMenuItem.setAccelerator(
                KeyStroke.getKeyStroke(KeyEvent.VK_N, InputEvent.CTRL_DOWN_MASK));
        newMenuItem.addActionListener(e -> newDisk());
        fileMenu.add(newMenuItem);

        JMenuItem openMenuItem = new JMenuItem("Open D64...", KeyEvent.VK_O);
        openMenuItem.setAccelerator(
                KeyStroke.getKeyStroke(KeyEvent.VK_O, InputEvent.CTRL_DOWN_MASK));
        openMenuItem.addActionListener(e -> openDisk());
        fileMenu.add(openMenuItem);

        fileMenu.addSeparator();

        saveMenuItem = new JMenuItem("Save", KeyEvent.VK_S);
        saveMenuItem.setAccelerator(
                KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK));
        saveMenuItem.addActionListener(e -> saveDisk());
        fileMenu.add(saveMenuItem);

        saveAsMenuItem = new JMenuItem("Save As...", KeyEvent.VK_A);
        saveAsMenuItem.setAccelerator(
                KeyStroke.getKeyStroke(
                        KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK));
        saveAsMenuItem.addActionListener(e -> saveDiskAs());
        fileMenu.add(saveAsMenuItem);

        fileMenu.addSeparator();

        closeMenuItem = new JMenuItem("Close Disk", KeyEvent.VK_C);
        closeMenuItem.addActionListener(e -> closeDisk());
        fileMenu.add(closeMenuItem);

        fileMenu.addSeparator();

        JMenuItem exitMenuItem = new JMenuItem("Exit", KeyEvent.VK_X);
        exitMenuItem.setAccelerator(
                KeyStroke.getKeyStroke(KeyEvent.VK_Q, InputEvent.CTRL_DOWN_MASK));
        exitMenuItem.addActionListener(e -> dispose());
        fileMenu.add(exitMenuItem);

        menuBar.add(fileMenu);

        // ===== Edit Menu =====
        JMenu editMenu = new JMenu("Edit");
        editMenu.setMnemonic(KeyEvent.VK_E);

        JMenuItem addMenuItem = new JMenuItem("Add PRG File...", KeyEvent.VK_A);
        addMenuItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_INSERT, 0));
        addMenuItem.addActionListener(e -> addFile());
        editMenu.add(addMenuItem);

        extractMenuItem = new JMenuItem("Extract Selected...", KeyEvent.VK_E);
        extractMenuItem.setAccelerator(
                KeyStroke.getKeyStroke(KeyEvent.VK_E, InputEvent.CTRL_DOWN_MASK));
        extractMenuItem.addActionListener(e -> extractSelected());
        editMenu.add(extractMenuItem);

        editMenu.addSeparator();

        renameMenuItem = new JMenuItem("Rename...", KeyEvent.VK_R);
        renameMenuItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0));
        renameMenuItem.addActionListener(e -> renameSelected());
        editMenu.add(renameMenuItem);

        deleteMenuItem = new JMenuItem("Delete", KeyEvent.VK_D);
        deleteMenuItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0));
        deleteMenuItem.addActionListener(e -> deleteSelected());
        editMenu.add(deleteMenuItem);

        editMenu.addSeparator();

        JMenuItem selectAllMenuItem = new JMenuItem("Select All", KeyEvent.VK_S);
        selectAllMenuItem.setAccelerator(
                KeyStroke.getKeyStroke(KeyEvent.VK_A, InputEvent.CTRL_DOWN_MASK));
        selectAllMenuItem.addActionListener(
                e -> {
                    if (!useC64View) {
                        fileTable.selectAll();
                    }
                });
        editMenu.add(selectAllMenuItem);

        menuBar.add(editMenu);

        // ===== View Menu =====
        JMenu viewMenu = new JMenu("View");
        viewMenu.setMnemonic(KeyEvent.VK_V);

        c64ViewMenuItem = new JCheckBoxMenuItem("C64 Style Display");
        c64ViewMenuItem.setSelected(true); // Standard: aktiv
        c64ViewMenuItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0));
        c64ViewMenuItem.addActionListener(e -> toggleC64View());
        viewMenu.add(c64ViewMenuItem);

        viewMenu.addSeparator();

        // Scale submenu
        JMenu scaleMenu = new JMenu("C64 View Scale");
        ButtonGroup scaleGroup = new ButtonGroup();
        for (int s = 1; s <= 3; s++) {
            final int scale = s;
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(s + "x", s == 2);
            item.addActionListener(
                    e -> {
                        if (c64Panel != null) {
                            c64Panel.setScale(scale);
                        }
                    });
            scaleGroup.add(item);
            scaleMenu.add(item);
        }
        viewMenu.add(scaleMenu);

        viewMenu.addSeparator();

        // Color scheme submenu
        JMenu colorMenu = new JMenu("C64 Color Scheme");
        ButtonGroup colorGroup = new ButtonGroup();

        String[][] colorSchemes = {
            {"Blue (Default)", "6", "14"},
            {"Black/Light Green", "0", "13"},
            {"Black/White", "0", "1"},
            {"White/Black", "1", "0"},
            {"Gray/Yellow", "11", "7"},
            {"Purple/Cyan", "4", "3"}
        };

        for (String[] scheme : colorSchemes) {
            JRadioButtonMenuItem item =
                    new JRadioButtonMenuItem(scheme[0], scheme[0].contains("Default"));
            final int bg = Integer.parseInt(scheme[1]);
            final int fg = Integer.parseInt(scheme[2]);
            item.addActionListener(
                    e -> {
                        if (c64Panel != null) {
                            c64Panel.setColors(
                                    C64CharRenderer.C64_COLORS[fg], C64CharRenderer.C64_COLORS[bg]);
                        }
                    });
            colorGroup.add(item);
            colorMenu.add(item);
        }
        viewMenu.add(colorMenu);

        viewMenu.addSeparator();

        JMenuItem refreshMenuItem = new JMenuItem("Refresh", KeyEvent.VK_R);
        refreshMenuItem.setAccelerator(
                KeyStroke.getKeyStroke(KeyEvent.VK_F5, InputEvent.CTRL_DOWN_MASK));
        refreshMenuItem.addActionListener(e -> refreshDirectory());
        viewMenu.add(refreshMenuItem);

        menuBar.add(viewMenu);

        // ===== Tools Menu =====
        JMenu toolsMenu = new JMenu("Tools");
        toolsMenu.setMnemonic(KeyEvent.VK_T);

        formatMenuItem = new JMenuItem("Format Disk...", KeyEvent.VK_F);
        formatMenuItem.addActionListener(e -> formatDisk());
        toolsMenu.add(formatMenuItem);

        toolsMenu.addSeparator();

        JMenuItem validateMenuItem = new JMenuItem("Validate Disk", KeyEvent.VK_V);
        validateMenuItem.addActionListener(e -> validateDisk());
        toolsMenu.add(validateMenuItem);

        JMenuItem bamMenuItem = new JMenuItem("Show BAM...", KeyEvent.VK_B);
        bamMenuItem.addActionListener(e -> showBAM());
        toolsMenu.add(bamMenuItem);

        toolsMenu.addSeparator();

        JMenuItem renameDiskMenuItem = new JMenuItem("Rename Disk Header...", KeyEvent.VK_R);
        renameDiskMenuItem.addActionListener(e -> renameDiskHeader());
        toolsMenu.add(renameDiskMenuItem);

        toolsMenu.addSeparator();

        loadToC64MenuItem = new JMenuItem("Load to C64", KeyEvent.VK_L);
        loadToC64MenuItem.setAccelerator(
                KeyStroke.getKeyStroke(KeyEvent.VK_L, InputEvent.CTRL_DOWN_MASK));
        loadToC64MenuItem.addActionListener(e -> loadToC64());
        loadToC64MenuItem.setEnabled(c64 != null);
        toolsMenu.add(loadToC64MenuItem);

        menuBar.add(toolsMenu);

        // ===== Help Menu =====
        JMenu helpMenu = new JMenu("Help");
        helpMenu.setMnemonic(KeyEvent.VK_H);

        JMenuItem helpMenuItem = new JMenuItem("Keyboard Shortcuts", KeyEvent.VK_K);
        helpMenuItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F1, 0));
        helpMenuItem.addActionListener(e -> showKeyboardHelp());
        helpMenu.add(helpMenuItem);

        helpMenu.addSeparator();

        JMenuItem aboutMenuItem = new JMenuItem("About...", KeyEvent.VK_A);
        aboutMenuItem.addActionListener(e -> showAbout());
        helpMenu.add(aboutMenuItem);

        menuBar.add(helpMenu);

        setJMenuBar(menuBar);
    }

    protected void initToolBar() {
        JToolBar toolBar = new JToolBar();
        toolBar.setFloatable(false);

        JButton newButton = createToolButton("New", "Create new disk (Ctrl+N)", e -> newDisk());
        toolBar.add(newButton);

        JButton openButton = createToolButton("Open", "Open D64 file (Ctrl+O)", e -> openDisk());
        toolBar.add(openButton);

        saveButton = createToolButton("Save", "Save disk (Ctrl+S)", e -> saveDisk());
        toolBar.add(saveButton);

        toolBar.addSeparator();

        formatButton = createToolButton("Format", "Format disk (erase all)", e -> formatDisk());
        toolBar.add(formatButton);

        toolBar.addSeparator();

        addButton = createToolButton("Add", "Add PRG file to disk (Insert)", e -> addFile());
        toolBar.add(addButton);

        extractButton =
                createToolButton(
                        "Extract", "Extract selected files (Ctrl+E)", e -> extractSelected());
        toolBar.add(extractButton);

        deleteButton =
                createToolButton("Delete", "Delete selected files (Del)", e -> deleteSelected());
        toolBar.add(deleteButton);

        toolBar.addSeparator();

        JButton refreshButton =
                createToolButton("Refresh", "Refresh directory (Ctrl+F5)", e -> refreshDirectory());
        toolBar.add(refreshButton);

        toolBar.addSeparator();

        c64ViewToggleButton = new JToggleButton("C64");
        c64ViewToggleButton.setSelected(true); // Standard: aktiv
        c64ViewToggleButton.setToolTipText("Toggle C64 style display (F5)");
        c64ViewToggleButton.setFocusable(false);
        c64ViewToggleButton.addActionListener(
                e -> {
                    c64ViewMenuItem.setSelected(c64ViewToggleButton.isSelected());
                    toggleC64View();
                });
        toolBar.add(c64ViewToggleButton);

        add(toolBar, BorderLayout.NORTH);
    }

    protected JButton createToolButton(String text, String tooltip, ActionListener action) {
        JButton button = new JButton(text);
        button.setToolTipText(tooltip);
        button.addActionListener(action);
        button.setFocusable(false);
        return button;
    }

    protected void initTable() {
        String[] columns = {"Filename", "Type", "Size (blocks)", "Start T/S", "Locked"};
        tableModel =
                new DefaultTableModel(columns, 0) {
                    @Override
                    public boolean isCellEditable(int row, int column) {
                        return false;
                    }

                    @Override
                    public Class<?> getColumnClass(int column) {
                        if (column == 2) return Integer.class;
                        if (column == 4) return Boolean.class;
                        return String.class;
                    }
                };

        fileTable = new JTable(tableModel);
        fileTable.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        fileTable.setRowHeight(20);
        fileTable.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        fileTable.getTableHeader().setReorderingAllowed(false);

        fileTable.getColumnModel().getColumn(0).setPreferredWidth(200);
        fileTable.getColumnModel().getColumn(1).setPreferredWidth(60);
        fileTable.getColumnModel().getColumn(2).setPreferredWidth(100);
        fileTable.getColumnModel().getColumn(3).setPreferredWidth(80);
        fileTable.getColumnModel().getColumn(4).setPreferredWidth(60);

        fileTable.addMouseListener(
                new MouseAdapter() {
                    @Override
                    public void mouseClicked(MouseEvent e) {
                        if (e.getClickCount() == 2) {
                            extractSelected();
                        }
                    }
                });

        JPopupMenu contextMenu = createContextMenu();
        fileTable.setComponentPopupMenu(contextMenu);

        fileTable.getSelectionModel().addListSelectionListener(e -> updateUI());

        tableScrollPane.setViewportView(fileTable);
    }

    protected void initC64Panel() {
        // Create C64 directory panel
        if (c64 != null) {
            c64Panel = new C64DirectoryPanel(c64);
        } else {
            c64Panel = new C64DirectoryPanel((byte[]) null);
        }

        c64Panel.setScale(2);

        // Handle double-click on files in C64 view
        c64Panel.addPropertyChangeListener(
                "fileDoubleClicked",
                evt -> {
                    int index = (Integer) evt.getNewValue();
                    if (index >= 0 && disk != null) {
                        D64DiscImage.DirEntry entry = getEntryByVisibleIndex(index);
                        if (entry != null) {
                            extractFileByEntry(entry);
                        }
                    }
                });

        // Handle selection changes in C64 view
        c64Panel.addPropertyChangeListener("selectedIndex", evt -> updateUI());

        // Kontextmenü auch für C64-Panel
        JPopupMenu contextMenu = createContextMenu();
        c64Panel.setComponentPopupMenu(contextMenu);

        c64ScrollPane = new JScrollPane(c64Panel);
        c64ScrollPane
                .getViewport()
                .setBackground(C64CharRenderer.C64_COLORS[14]); // Light blue border
        c64ScrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        c64ScrollPane.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);

        viewPanel.add(c64ScrollPane, "C64");
    }

    protected JPopupMenu createContextMenu() {
        JPopupMenu menu = new JPopupMenu();

        JMenuItem extractItem = new JMenuItem("Extract...");
        extractItem.addActionListener(e -> extractSelected());
        menu.add(extractItem);

        JMenuItem renameItem = new JMenuItem("Rename...");
        renameItem.addActionListener(e -> renameSelected());
        menu.add(renameItem);

        JMenuItem deleteItem = new JMenuItem("Delete");
        deleteItem.addActionListener(e -> deleteSelected());
        menu.add(deleteItem);

        menu.addSeparator();

        JMenuItem viewHexItem = new JMenuItem("View Hex...");
        viewHexItem.addActionListener(e -> viewHex());
        menu.add(viewHexItem);

        JMenuItem viewBasicItem = new JMenuItem("View BASIC...");
        viewBasicItem.addActionListener(e -> viewBasic());
        menu.add(viewBasicItem);

        if (c64 != null) {
            menu.addSeparator();
            JMenuItem loadItem = new JMenuItem("Load to C64");
            loadItem.addActionListener(e -> loadSelectedToC64());
            menu.add(loadItem);

            JMenuItem runItem = new JMenuItem("Load & Run in C64");
            runItem.addActionListener(e -> loadAndRunInC64());
            menu.add(runItem);
        }

        return menu;
    }

    protected void initStatusBar() {
        JPanel statusPanel = new JPanel(new BorderLayout());
        statusPanel.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(1, 0, 0, 0, Color.GRAY),
                        BorderFactory.createEmptyBorder(3, 5, 3, 5)));

        statusLabel = new JLabel("Ready");
        statusPanel.add(statusLabel, BorderLayout.WEST);

        JLabel versionLabel = new JLabel("D64 Manager v1.2");
        versionLabel.setForeground(Color.GRAY);
        statusPanel.add(versionLabel, BorderLayout.EAST);

        add(statusPanel, BorderLayout.SOUTH);
    }

    protected void setupKeyboardShortcuts() {
        fileTable.addKeyListener(
                new KeyAdapter() {
                    @Override
                    public void keyPressed(KeyEvent e) {
                        if (e.getKeyCode() == KeyEvent.VK_ENTER) {
                            extractSelected();
                        }
                    }
                });

        // Global key bindings
        InputMap inputMap = getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap actionMap = getRootPane().getActionMap();

        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0), "toggleC64View");
        actionMap.put(
                "toggleC64View",
                new AbstractAction() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        c64ViewMenuItem.setSelected(!c64ViewMenuItem.isSelected());
                        c64ViewToggleButton.setSelected(c64ViewMenuItem.isSelected());
                        toggleC64View();
                    }
                });
    }

    // ==================== Selection Helper Methods ====================

    /** Gibt den DirEntry am sichtbaren Index zurück (überspringt DEL-Einträge). */
    protected D64DiscImage.DirEntry getEntryByVisibleIndex(int visibleIndex) {
        if (disk == null || visibleIndex < 0) return null;

        D64DiscImage.DirEntry[] entries = disk.getDirectory();
        int count = 0;
        for (D64DiscImage.DirEntry entry : entries) {
            if (entry.fileType == D64DiscImage.FILE_DEL) continue;
            if (count == visibleIndex) return entry;
            count++;
        }
        return null;
    }

    // ==================== View Toggle ====================

    protected void toggleC64View() {
        useC64View = c64ViewMenuItem.isSelected();
        CardLayout cl = (CardLayout) viewPanel.getLayout();
        cl.show(viewPanel, useC64View ? "C64" : "TABLE");

        // Update border title
        ((TitledBorder) viewPanel.getBorder())
                .setTitle(useC64View ? "Directory (C64 Style)" : "Directory");
        viewPanel.repaint();

        // Sync toggle button
        c64ViewToggleButton.setSelected(useC64View);

        updateUI();
        setStatus(useC64View ? "C64 style view enabled" : "Table view enabled");
    }

    // ==================== Disk Operations ====================

    protected void newDisk() {
        if (!checkSaveChanges()) return;

        JPanel panel = new JPanel(new GridLayout(2, 2, 5, 5));
        JTextField nameField = new JTextField("NEW DISK", 16);
        JTextField idField = new JTextField("00", 2);

        panel.add(new JLabel("Disk Name:"));
        panel.add(nameField);
        panel.add(new JLabel("Disk ID:"));
        panel.add(idField);

        int result =
                JOptionPane.showConfirmDialog(
                        this,
                        panel,
                        "New Disk",
                        JOptionPane.OK_CANCEL_OPTION,
                        JOptionPane.PLAIN_MESSAGE);

        if (result == JOptionPane.OK_OPTION) {
            String name = nameField.getText().toUpperCase().trim();
            String id = idField.getText().toUpperCase().trim();

            if (name.isEmpty()) name = "NEW DISK";
            if (name.length() > 16) name = name.substring(0, 16);
            if (id.isEmpty()) id = "00";
            if (id.length() > 2) id = id.substring(0, 2);

            disk = new D64DiscImage();
            disk.formatDisk(name, id);
            currentFilename = null;

            refreshDirectory();
            setStatus("New disk created: \"" + name + "\" " + id);
        }
    }

    protected void formatDisk() {
        JPanel panel = new JPanel(new GridLayout(2, 2, 5, 5));
        JTextField nameField = new JTextField(disk != null ? disk.getDiskName() : "NEW DISK", 16);
        JTextField idField =
                new JTextField(
                        disk != null && disk.getDiskID().length() >= 2
                                ? disk.getDiskID().substring(0, 2)
                                : "00",
                        2);

        panel.add(new JLabel("Disk Name:"));
        panel.add(nameField);
        panel.add(new JLabel("Disk ID:"));
        panel.add(idField);

        JPanel dialogPanel = panel;
        if (disk != null && disk.getDirectoryCount() > 0) {
            dialogPanel = new JPanel(new BorderLayout(5, 10));
            JLabel warnLabel =
                    new JLabel(
                            "<html><b><font color='red'>WARNING: This will ERASE ALL "
                                    + disk.getDirectoryCount()
                                    + " FILES!</font></b></html>");
            warnLabel.setBorder(BorderFactory.createEmptyBorder(0, 0, 10, 0));
            dialogPanel.add(warnLabel, BorderLayout.NORTH);
            dialogPanel.add(panel, BorderLayout.CENTER);
        }

        int result =
                JOptionPane.showConfirmDialog(
                        this,
                        dialogPanel,
                        "Format Disk",
                        JOptionPane.OK_CANCEL_OPTION,
                        JOptionPane.WARNING_MESSAGE);

        if (result == JOptionPane.OK_OPTION) {
            if (disk != null && disk.getDirectoryCount() > 0) {
                int confirm =
                        JOptionPane.showConfirmDialog(
                                this,
                                "Are you ABSOLUTELY SURE?\n\nAll "
                                        + disk.getDirectoryCount()
                                        + " files will be permanently erased!",
                                "Confirm Format",
                                JOptionPane.YES_NO_OPTION,
                                JOptionPane.WARNING_MESSAGE);
                if (confirm != JOptionPane.YES_OPTION) {
                    setStatus("Format cancelled");
                    return;
                }
            }

            String name = nameField.getText().toUpperCase().trim();
            String id = idField.getText().toUpperCase().trim();

            if (name.isEmpty()) name = "NEW DISK";
            if (name.length() > 16) name = name.substring(0, 16);
            if (id.isEmpty()) id = "00";
            if (id.length() > 2) id = id.substring(0, 2);

            if (disk == null) {
                disk = new D64DiscImage();
            }

            disk.formatDisk(name, id);

            refreshDirectory();
            setStatus("Disk formatted: \"" + name + "\" " + id + " - 664 blocks free");
        }
    }

    protected void openDisk() {
        if (!checkSaveChanges()) return;

        JFileChooser chooser = new JFileChooser(lastDirectory);
        chooser.setDialogTitle("Open D64 Disk Image");
        chooser.setFileFilter(new FileNameExtensionFilter("D64 Disk Images (*.d64)", "d64"));

        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            lastDirectory = file.getParentFile();

            try {
                disk = new D64DiscImage();
                disk.load(file.getAbsolutePath());
                currentFilename = file.getAbsolutePath();

                refreshDirectory();
                setStatus("Opened: " + file.getName());

            } catch (Exception e) {
                showError("Failed to open D64 file:\n" + e.getMessage());
                disk = null;
                currentFilename = null;
                updateUI();
            }
        }
    }

    protected void saveDisk() {
        if (disk == null) return;

        if (currentFilename == null) {
            saveDiskAs();
            return;
        }

        try {
            disk.save(currentFilename);
            setStatus("Saved: " + new File(currentFilename).getName());
            updateTitle();
        } catch (Exception e) {
            showError("Failed to save D64 file:\n" + e.getMessage());
        }
    }

    protected void saveDiskAs() {
        if (disk == null) return;

        JFileChooser chooser = new JFileChooser(lastDirectory);
        chooser.setDialogTitle("Save D64 Disk Image As");
        chooser.setFileFilter(new FileNameExtensionFilter("D64 Disk Images (*.d64)", "d64"));

        if (currentFilename != null) {
            chooser.setSelectedFile(new File(currentFilename));
        } else {
            chooser.setSelectedFile(new File(disk.getDiskName().trim() + ".d64"));
        }

        if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            lastDirectory = file.getParentFile();

            String path = file.getAbsolutePath();
            if (!path.toLowerCase().endsWith(".d64")) {
                path += ".d64";
                file = new File(path);
            }

            if (file.exists()) {
                int result =
                        JOptionPane.showConfirmDialog(
                                this,
                                "File already exists. Overwrite?",
                                "Confirm Overwrite",
                                JOptionPane.YES_NO_OPTION);
                if (result != JOptionPane.YES_OPTION) return;
            }

            try {
                disk.save(path);
                currentFilename = path;
                setStatus("Saved: " + file.getName());
                updateTitle();
            } catch (Exception e) {
                showError("Failed to save D64 file:\n" + e.getMessage());
            }
        }
    }

    protected void closeDisk() {
        if (!checkSaveChanges()) return;

        disk = null;
        currentFilename = null;
        refreshDirectory();
        setStatus("Disk closed");
    }

    protected boolean checkSaveChanges() {
        if (disk != null && disk.isModified()) {
            int result =
                    JOptionPane.showConfirmDialog(
                            this,
                            "Disk has unsaved changes. Save now?",
                            "Unsaved Changes",
                            JOptionPane.YES_NO_CANCEL_OPTION);

            if (result == JOptionPane.YES_OPTION) {
                saveDisk();
                return !disk.isModified();
            } else if (result == JOptionPane.CANCEL_OPTION) {
                return false;
            }
        }
        return true;
    }

    // ==================== Selection Helpers ====================

    /** Returns the selected DirEntry - works for both Table and C64 view. */
    protected D64DiscImage.DirEntry getSelectedEntry() {
        if (disk == null) return null;

        if (useC64View) {
            int index = c64Panel.getSelectedIndex();
            if (index < 0) return null;
            D64DiscImage.DirEntry[] entries = disk.getDirectory();
            // Skip DEL entries (as in refreshDirectory)
            int count = 0;
            for (D64DiscImage.DirEntry entry : entries) {
                if (entry.fileType == D64DiscImage.FILE_DEL) continue;
                if (count == index) return entry;
                count++;
            }
            return null;
        } else {
            int row = fileTable.getSelectedRow();
            if (row < 0) return null;
            String filename = (String) tableModel.getValueAt(row, 0);
            return disk.findFile(filename);
        }
    }

    /** Returns all selected filenames. In C64 view only single selection is supported. */
    protected java.util.List<String> getSelectedFilenames() {
        java.util.List<String> names = new ArrayList<>();
        if (disk == null) return names;

        if (useC64View) {
            D64DiscImage.DirEntry entry = getSelectedEntry();
            if (entry != null) names.add(entry.filename);
        } else {
            int[] rows = fileTable.getSelectedRows();
            for (int row : rows) {
                names.add((String) tableModel.getValueAt(row, 0));
            }
        }
        return names;
    }

    /** Checks if any file is selected in current view. */
    protected boolean hasSelection() {
        if (disk == null) return false;

        if (useC64View) {
            return c64Panel != null && c64Panel.getSelectedIndex() >= 0;
        } else {
            return fileTable.getSelectedRowCount() > 0;
        }
    }

    // ==================== File Operations ====================

    protected void addFile() {
        if (disk == null) {
            showError("No disk loaded. Create or open a disk first.");
            return;
        }

        JFileChooser chooser = new JFileChooser(lastDirectory);
        chooser.setDialogTitle("Add PRG File to Disk");
        chooser.setFileFilter(new FileNameExtensionFilter("PRG Files (*.prg)", "prg"));
        chooser.setMultiSelectionEnabled(true);

        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File[] files = chooser.getSelectedFiles();
            lastDirectory = files[0].getParentFile();

            int added = 0;
            int failed = 0;

            for (File file : files) {
                try {
                    byte[] data = readFileBytes(file);
                    String name = getC64Filename(file.getName());

                    if (disk.saveFile(name, data, D64DiscImage.FILE_PRG)) {
                        added++;
                    } else {
                        failed++;
                        if (disk.getBlocksFree() < 1) {
                            showError(
                                    "Disk is full!\nAdded "
                                            + added
                                            + " file(s) before running out of space.");
                            break;
                        }
                    }
                } catch (Exception e) {
                    failed++;
                    showError("Error reading: " + file.getName() + "\n" + e.getMessage());
                }
            }

            if (added > 0) {
                refreshDirectory();
                setStatus(
                        "Added "
                                + added
                                + " file(s)"
                                + (failed > 0 ? ", " + failed + " failed" : ""));
            }
        }
    }

    protected void extractSelected() {
        if (disk == null) return;

        java.util.List<String> filenames = getSelectedFilenames();
        if (filenames.isEmpty()) {
            showError("No files selected");
            return;
        }

        // Single file: save directly as file
        if (filenames.size() == 1) {
            D64DiscImage.DirEntry entry = disk.findFile(filenames.get(0));
            if (entry != null) {
                extractFileByEntry(entry);
            }
            return;
        }

        // Multiple files: choose directory
        JFileChooser chooser = new JFileChooser(lastDirectory);
        chooser.setDialogTitle("Extract Files To...");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);

        if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            File destDir = chooser.getSelectedFile();
            lastDirectory = destDir;

            D64DiscImage.DirEntry[] dir = disk.getDirectory();
            int extracted = 0;

            for (String filename : filenames) {
                for (D64DiscImage.DirEntry e : dir) {
                    if (e.filename.equals(filename)) {
                        if (extractFileToDir(e, destDir)) {
                            extracted++;
                        }
                        break;
                    }
                }
            }

            setStatus("Extracted " + extracted + " file(s) to " + destDir.getName());
        }
    }

    protected void extractFileByEntry(D64DiscImage.DirEntry entry) {
        if (disk == null || entry == null) return;

        JFileChooser chooser = new JFileChooser(lastDirectory);
        chooser.setDialogTitle("Extract: " + entry.filename);
        chooser.setSelectedFile(new File(sanitizeFilename(entry.filename) + ".prg"));
        chooser.setFileFilter(new FileNameExtensionFilter("PRG Files (*.prg)", "prg"));

        if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            lastDirectory = file.getParentFile();

            String path = file.getAbsolutePath();
            if (!path.toLowerCase().endsWith(".prg")) {
                path += ".prg";
                file = new File(path);
            }

            byte[] data = disk.readFile(entry);
            if (data != null) {
                try {
                    FileOutputStream fos = new FileOutputStream(file);
                    fos.write(data);
                    fos.close();
                    setStatus("Extracted: " + file.getName());
                } catch (IOException e) {
                    showError("Failed to write: " + file.getName() + "\n" + e.getMessage());
                }
            }
        }
    }

    protected boolean extractFileToDir(D64DiscImage.DirEntry entry, File destDir) {
        byte[] data = disk.readFile(entry);
        if (data == null) return false;

        String prgName = sanitizeFilename(entry.filename) + ".prg";
        File outFile = new File(destDir, prgName);

        try {
            FileOutputStream fos = new FileOutputStream(outFile);
            fos.write(data);
            fos.close();
            return true;
        } catch (IOException e) {
            showError("Failed to write: " + prgName + "\n" + e.getMessage());
            return false;
        }
    }

    protected void deleteSelected() {
        if (disk == null) return;

        java.util.List<String> filenames = getSelectedFilenames();
        if (filenames.isEmpty()) {
            showError("No files selected");
            return;
        }

        String msg =
                filenames.size() == 1
                        ? "Delete \"" + filenames.get(0) + "\"?"
                        : "Delete " + filenames.size() + " selected files?";

        int result =
                JOptionPane.showConfirmDialog(
                        this,
                        msg,
                        "Confirm Delete",
                        JOptionPane.YES_NO_OPTION,
                        JOptionPane.WARNING_MESSAGE);

        if (result == JOptionPane.YES_OPTION) {
            int deleted = 0;
            for (String filename : filenames) {
                if (disk.deleteFile(filename)) {
                    deleted++;
                }
            }

            refreshDirectory();
            setStatus("Deleted " + deleted + " file(s)");
        }
    }

    protected void renameSelected() {
        if (disk == null) return;

        D64DiscImage.DirEntry entry = getSelectedEntry();
        if (entry == null) {
            showError("No file selected");
            return;
        }

        String oldName = entry.filename;

        String newName =
                JOptionPane.showInputDialog(
                        this,
                        "New name for \"" + oldName + "\":",
                        "Rename File",
                        JOptionPane.PLAIN_MESSAGE);

        if (newName != null && !newName.isEmpty()) {
            newName = newName.toUpperCase().trim();
            if (newName.length() > 16) {
                newName = newName.substring(0, 16);
            }

            if (disk.renameFile(oldName, newName)) {
                refreshDirectory();
                setStatus("Renamed: " + oldName + " -> " + newName);
            } else {
                showError("Failed to rename file.\nName may already exist.");
            }
        }
    }

    // ==================== Tool Operations ====================

    protected void validateDisk() {
        if (disk == null) {
            showError("No disk loaded");
            return;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("Disk Validation Report\n");
        sb.append("======================\n\n");
        sb.append("Disk Name: \"").append(disk.getDiskName()).append("\"\n");
        sb.append("Disk ID: ").append(disk.getDiskID()).append("\n");
        sb.append("Tracks: ").append(disk.getNumTracks()).append("\n");
        sb.append("Files: ").append(disk.getDirectoryCount()).append("\n");
        sb.append("Blocks Free: ").append(disk.getBlocksFree()).append("\n\n");

        boolean hasIssues = false;
        D64DiscImage.DirEntry[] dir = disk.getDirectory();

        for (D64DiscImage.DirEntry entry : dir) {
            if (!entry.closed) {
                sb.append("WARNING: Unclosed file: ").append(entry.filename).append("\n");
                hasIssues = true;
            }
            if (entry.startTrack < 1 || entry.startTrack > disk.getNumTracks()) {
                sb.append("ERROR: Invalid track in: ").append(entry.filename).append("\n");
                hasIssues = true;
            }
        }

        if (!hasIssues) {
            sb.append("No issues found. Disk is valid.\n");
        }

        showTextDialog("Validate Disk", sb.toString());
    }

    protected void showBAM() {
        if (disk == null) {
            showError("No disk loaded");
            return;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("Block Availability Map (BAM)\n");
        sb.append("============================\n\n");
        sb.append("Track  Free  Allocation\n");
        sb.append("--------------------------\n");

        int totalFree = 0;
        int totalUsed = 0;

        for (int track = 1; track <= disk.getNumTracks(); track++) {
            int sectorsOnTrack = D64DiscImage.SECTORS_PER_TRACK[track];
            int free = 0;
            StringBuilder alloc = new StringBuilder();

            for (int sector = 0; sector < sectorsOnTrack; sector++) {
                if (disk.isSectorFree(track, sector)) {
                    alloc.append(".");
                    free++;
                } else {
                    alloc.append("X");
                }
            }

            totalFree += free;
            totalUsed += sectorsOnTrack - free;

            String trackLabel = track == 18 ? " 18*" : String.format(" %2d ", track);
            sb.append(String.format("%s  %2d    %s\n", trackLabel, free, alloc.toString()));
        }

        sb.append("--------------------------\n");
        sb.append("\n. = free, X = used, * = directory track\n");
        sb.append("\nTotal free: ").append(totalFree).append(" blocks\n");
        sb.append("Total used: ").append(totalUsed).append(" blocks\n");

        showTextDialog("Block Availability Map", sb.toString());
    }

    protected void renameDiskHeader() {
        if (disk == null) {
            showError("No disk loaded");
            return;
        }

        JPanel panel = new JPanel(new GridLayout(2, 2, 5, 5));
        JTextField nameField = new JTextField(disk.getDiskName(), 16);
        JTextField idField =
                new JTextField(
                        disk.getDiskID().length() >= 2 ? disk.getDiskID().substring(0, 2) : "00",
                        2);

        panel.add(new JLabel("Disk Name:"));
        panel.add(nameField);
        panel.add(new JLabel("Disk ID:"));
        panel.add(idField);

        int result =
                JOptionPane.showConfirmDialog(
                        this,
                        panel,
                        "Rename Disk Header",
                        JOptionPane.OK_CANCEL_OPTION,
                        JOptionPane.PLAIN_MESSAGE);

        if (result == JOptionPane.OK_OPTION) {
            String name = nameField.getText().trim();
            String id = idField.getText().trim();

            if (disk.setDiskHeader(name, id)) {
                refreshDirectory();
                setStatus("Disk header updated: \"" + name + "\" " + id);
            } else {
                showError("Failed to update disk header");
            }
        }
    }

    protected void viewHex() {
        if (disk == null) return;

        D64DiscImage.DirEntry entry = getSelectedEntry();
        if (entry == null) {
            showError("No file selected");
            return;
        }

        byte[] data = disk.readFile(entry);
        if (data == null) return;

        StringBuilder sb = new StringBuilder();
        sb.append("File: ").append(entry.filename).append("\n");
        sb.append("Size: ").append(data.length).append(" bytes\n");
        if (data.length >= 2) {
            int loadAddr = (data[0] & 0xFF) | ((data[1] & 0xFF) << 8);
            sb.append("Load Address: $").append(String.format("%04X", loadAddr)).append("\n");
        }
        sb.append("\n");

        int maxBytes = Math.min(data.length, 2048);

        for (int i = 0; i < maxBytes; i += 16) {
            sb.append(String.format("%04X: ", i));

            for (int j = 0; j < 16; j++) {
                if (i + j < data.length) {
                    sb.append(String.format("%02X ", data[i + j] & 0xFF));
                } else {
                    sb.append("   ");
                }
            }

            sb.append(" |");

            for (int j = 0; j < 16 && i + j < data.length; j++) {
                int b = data[i + j] & 0xFF;
                if (b >= 32 && b < 127) {
                    sb.append((char) b);
                } else {
                    sb.append('.');
                }
            }
            sb.append("|\n");
        }

        if (data.length > maxBytes) {
            sb.append("\n... (showing first ")
                    .append(maxBytes)
                    .append(" of ")
                    .append(data.length)
                    .append(" bytes)\n");
        }

        showTextDialog("Hex View - " + entry.filename, sb.toString());
    }

    protected void viewBasic() {
        if (disk == null) return;

        D64DiscImage.DirEntry entry = getSelectedEntry();
        if (entry == null) {
            showError("No file selected");
            return;
        }

        byte[] data = disk.readFile(entry);
        if (data == null || data.length < 2) return;

        StringBuilder sb = new StringBuilder();
        sb.append("BASIC Listing: ").append(entry.filename).append("\n");
        sb.append("===============================\n\n");

        try {
            String listing = decodeBASIC(data);
            sb.append(listing);
        } catch (Exception e) {
            sb.append("Error decoding BASIC: ").append(e.getMessage()).append("\n");
            sb.append("(File may not be a BASIC program)");
        }

        showTextDialog("BASIC Listing - " + entry.filename, sb.toString());
    }

    protected String decodeBASIC(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int pos = 2;

        while (pos < data.length - 1) {
            int nextLine = (data[pos] & 0xFF) | ((data[pos + 1] & 0xFF) << 8);
            if (nextLine == 0) break;
            pos += 2;

            int lineNum = (data[pos] & 0xFF) | ((data[pos + 1] & 0xFF) << 8);
            pos += 2;

            sb.append(lineNum).append(" ");

            while (pos < data.length && data[pos] != 0) {
                int b = data[pos++] & 0xFF;

                if (b >= 0x80) {
                    String token = getBasicToken(b);
                    sb.append(token);
                } else if (b >= 32 && b < 127) {
                    sb.append((char) b);
                } else if (b == 0x0D) {
                    // CR
                } else {
                    sb.append("{$").append(String.format("%02X", b)).append("}");
                }
            }

            sb.append("\n");
            pos++;
        }

        return sb.toString();
    }

    protected String getBasicToken(int token) {
        String[] tokens = {
            "END", "FOR", "NEXT", "DATA", "INPUT#", "INPUT", "DIM", "READ",
            "LET", "GOTO", "RUN", "IF", "RESTORE", "GOSUB", "RETURN", "REM",
            "STOP", "ON", "WAIT", "LOAD", "SAVE", "VERIFY", "DEF", "POKE",
            "PRINT#", "PRINT", "CONT", "LIST", "CLR", "CMD", "SYS", "OPEN",
            "CLOSE", "GET", "NEW", "TAB(", "TO", "FN", "SPC(", "THEN",
            "NOT", "STEP", "+", "-", "*", "/", "^", "AND",
            "OR", ">", "=", "<", "SGN", "INT", "ABS", "USR",
            "FRE", "POS", "SQR", "RND", "LOG", "EXP", "COS", "SIN",
            "TAN", "ATN", "PEEK", "LEN", "STR$", "VAL", "ASC", "CHR$",
            "LEFT$", "RIGHT$", "MID$", "GO"
        };

        int index = token - 0x80;
        if (index >= 0 && index < tokens.length) {
            return tokens[index];
        }
        return "{$" + String.format("%02X", token) + "}";
    }

    // ==================== C64 Integration ====================

    protected void loadToC64() {
        if (c64 == null || disk == null) return;

        C1541 drive = c64.getRealDrive8();
        if (drive != null) {
            drive.insertDisk(disk);
            setStatus("Disk loaded to C64 drive 8");

            JOptionPane.showMessageDialog(
                    this,
                    "Disk \""
                            + disk.getDiskName()
                            + "\" loaded to C64 drive 8.\n\n"
                            + "Type LOAD\"$\",8 to see directory\n"
                            + "Type LOAD\"*\",8,1 to load first program",
                    "Disk Loaded",
                    JOptionPane.INFORMATION_MESSAGE);
        } else {
            showError("Drive 8 not available");
        }
    }

    protected void loadSelectedToC64() {
        if (c64 == null || disk == null) return;

        D64DiscImage.DirEntry entry = getSelectedEntry();
        if (entry == null) return;

        try {
            C1541 drive = c64.getRealDrive8();
            if (drive != null) {
                drive.insertDisk(disk);
            }

            c64.loadFromDisk(entry.filename);

            // *** NEU: Kopf auf letzten Track der Datei setzen ***
            positionHeadAfterLoad(entry);

            setStatus(
                    "Loaded to C64: "
                            + entry.filename
                            + " | Head on Track "
                            + disk.getLastTrackOfFile(entry));

        } catch (Exception e) {
            showError("Failed to load: " + e.getMessage());
        }
    }

    protected void loadAndRunInC64() {
        if (c64 == null || disk == null) return;

        D64DiscImage.DirEntry entry = getSelectedEntry();
        if (entry == null) return;

        try {
            C1541 drive = c64.getRealDrive8();
            if (drive != null) {
                drive.insertDisk(disk);
            }

            c64.loadFromDisk(entry.filename);

            // *** NEU: Kopf auf letzten Track der Datei setzen ***
            positionHeadAfterLoad(entry);

            c64.typeString("RUN\n");
            setStatus(
                    "Running: "
                            + entry.filename
                            + " | Head on Track "
                            + disk.getLastTrackOfFile(entry));

        } catch (Exception e) {
            showError("Failed to load: " + e.getMessage());
        }
    }

    // *** NEUE HILFSMETHODE ***
    protected void positionHeadAfterLoad(D64DiscImage.DirEntry entry) {
        if (entry == null || disk == null) return;

        C1541 drive = c64.getRealDrive8();
        if (drive == null) return;

        int lastTrack = disk.getLastTrackOfFile(entry);
        if (lastTrack > 0) {
            drive.seekToTrack(lastTrack);
            setStatus("Head positioned to Track " + lastTrack + " (end of " + entry.filename + ")");
        }
    }

    // ==================== UI Updates ====================

    public void refreshDirectory() {
        tableModel.setRowCount(0);

        if (disk == null || !disk.isLoaded()) {
            diskInfoLabel.setText("No disk loaded");
            spaceBar.setValue(0);
            spaceBar.setString("---");
            if (c64Panel != null) {
                c64Panel.setDisk(null);
            }
            updateTitle();
            updateUI();
            return;
        }

        diskInfoLabel.setText("\"" + disk.getDiskName() + "\" " + disk.getDiskID());

        int free = disk.getBlocksFree();
        spaceBar.setMaximum(664);
        spaceBar.setValue(free);
        spaceBar.setString(free + " blocks free");

        if (free < 50) {
            spaceBar.setForeground(Color.RED);
        } else if (free < 150) {
            spaceBar.setForeground(Color.ORANGE);
        } else {
            spaceBar.setForeground(new Color(0, 150, 0));
        }

        D64DiscImage.DirEntry[] dir = disk.getDirectory();
        for (D64DiscImage.DirEntry entry : dir) {
            if (entry.fileType == D64DiscImage.FILE_DEL) continue;

            Object[] row = {
                entry.filename,
                entry.getTypeString(),
                entry.sizeInBlocks,
                String.format("T%d/S%d", entry.startTrack, entry.startSector),
                entry.locked
            };
            tableModel.addRow(row);
        }

        // Update C64 panel
        if (c64Panel != null) {
            c64Panel.setDisk(disk);
        }

        updateTitle();
        updateUI();
    }

    protected void updateTitle() {
        StringBuilder title = new StringBuilder("D64 Disk Manager");

        if (disk != null) {
            title.append(" - ");
            if (currentFilename != null) {
                title.append(new File(currentFilename).getName());
            } else {
                title.append("(Untitled)");
            }
            if (disk.isModified()) {
                title.append(" *");
            }
        }

        setTitle(title.toString());
    }

    protected void updateUI() {
        boolean hasDisk = disk != null;
        boolean hasSelection = hasSelection();

        saveMenuItem.setEnabled(hasDisk);
        saveAsMenuItem.setEnabled(hasDisk);
        closeMenuItem.setEnabled(hasDisk);
        formatMenuItem.setEnabled(true);
        extractMenuItem.setEnabled(hasDisk && hasSelection);
        deleteMenuItem.setEnabled(hasDisk && hasSelection);
        renameMenuItem.setEnabled(hasDisk && hasSelection);

        saveButton.setEnabled(hasDisk);
        formatButton.setEnabled(true);
        addButton.setEnabled(hasDisk);
        extractButton.setEnabled(hasDisk && hasSelection);
        deleteButton.setEnabled(hasDisk && hasSelection);
    }

    protected void setStatus(String text) {
        statusLabel.setText(text);
    }

    // ==================== Utility Methods ====================

    protected byte[] readFileBytes(File file) throws IOException {
        FileInputStream fis = new FileInputStream(file);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = fis.read(buffer)) != -1) {
            baos.write(buffer, 0, read);
        }
        fis.close();
        return baos.toByteArray();
    }

    protected String getC64Filename(String filename) {
        int dot = filename.lastIndexOf('.');
        if (dot > 0) {
            filename = filename.substring(0, dot);
        }

        filename = filename.toUpperCase();
        if (filename.length() > 16) {
            filename = filename.substring(0, 16);
        }

        StringBuilder sb = new StringBuilder();
        for (char c : filename.toCharArray()) {
            if ((c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == ' '
                    || c == '-'
                    || c == '_') {
                sb.append(c);
            }
        }

        return sb.length() > 0 ? sb.toString() : "UNNAMED";
    }

    protected String sanitizeFilename(String filename) {
        return filename.trim()
                .replace('/', '_')
                .replace('\\', '_')
                .replace(':', '_')
                .replace('*', '_')
                .replace('?', '_')
                .replace('"', '_')
                .replace('<', '_')
                .replace('>', '_')
                .replace('|', '_');
    }

    protected void showError(String message) {
        JOptionPane.showMessageDialog(this, message, "Error", JOptionPane.ERROR_MESSAGE);
    }

    protected void showTextDialog(String title, String text) {
        JTextArea textArea = new JTextArea(text);
        textArea.setEditable(false);
        textArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        textArea.setCaretPosition(0);

        JScrollPane scrollPane = new JScrollPane(textArea);
        scrollPane.setPreferredSize(new Dimension(600, 450));

        JOptionPane.showMessageDialog(this, scrollPane, title, JOptionPane.PLAIN_MESSAGE);
    }

    protected void showKeyboardHelp() {
        String help =
                "Keyboard Shortcuts\n"
                        + "==================\n\n"
                        + "File Operations:\n"
                        + "  Ctrl+N     New disk\n"
                        + "  Ctrl+O     Open D64 file\n"
                        + "  Ctrl+S     Save disk\n"
                        + "  Ctrl+Shift+S  Save As...\n"
                        + "  Ctrl+Q     Exit\n\n"
                        + "Edit Operations:\n"
                        + "  Insert     Add PRG file\n"
                        + "  Ctrl+E     Extract selected\n"
                        + "  F2         Rename selected\n"
                        + "  Delete     Delete selected\n"
                        + "  Ctrl+A     Select all\n"
                        + "  Enter      Extract selected\n\n"
                        + "View:\n"
                        + "  F5         Toggle C64 view\n"
                        + "  Ctrl+F5    Refresh directory\n\n"
                        + "C64 Integration:\n"
                        + "  Ctrl+L     Load disk to C64\n";

        showTextDialog("Keyboard Shortcuts", help);
    }

    protected void showAbout() {
        String about =
                "================================\n"
                        + "    D64 Disk Manager v1.1\n"
                        + "================================\n"
                        + "\n"
                        + "  Manage Commodore 64 D64 images\n"
                        + "\n"
                        + "  Features:\n"
                        + "  - Open/Save D64 files\n"
                        + "  - Create & Format disks\n"
                        + "  - Extract files to PRG\n"
                        + "  - Add PRG files to disk\n"
                        + "  - Delete and rename files\n"
                        + "  - View BAM allocation\n"
                        + "  - Hex and BASIC viewers\n"
                        + "  - Direct C64 integration\n"
                        + "  - Authentic C64 display mode\n"
                        + "    using CHARGEN.ROM\n"
                        + "\n"
                        + "  Part of JEMU C64 Emulator\n"
                        + "================================";

        showTextDialog("About D64 Manager", about);
    }

    // ==================== Main ====================

    public static void main(String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception e) {
            // Ignore
        }

        SwingUtilities.invokeLater(
                () -> {
                    D64Gui gui = new D64Gui();
                    gui.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
                    gui.setVisible(true);

                    if (args.length > 0) {
                        try {
                            gui.disk = new D64DiscImage();
                            gui.disk.load(args[0]);
                            gui.currentFilename = args[0];
                            gui.refreshDirectory();
                        } catch (Exception e) {
                            gui.showError("Failed to open: " + e.getMessage());
                        }
                    }
                });
    }

    // ==================== Inner Classes ====================

    /**
     * Panel that displays D64 directory in authentic C64 style. Uses C64CharRenderer to render
     * characters from CHARGEN.ROM.
     */
    public static class C64DirectoryPanel extends JPanel {

        private C64CharRenderer renderer;
        private D64DiscImage disk;
        private BufferedImage directoryImage;
        private int scale = 2;

        // Selection
        private int selectedIndex = -1;
        private int hoveredIndex = -1;

        public C64DirectoryPanel(C64 c64) {
            if (c64 != null) {
                this.renderer = new C64CharRenderer(c64.getChargenRom());
            } else {
                this.renderer = new C64CharRenderer((byte[]) null);
            }
            renderer.setScale(scale);

            setBackground(C64CharRenderer.C64_COLORS[14]);
            setupMouseListener();
        }

        public C64DirectoryPanel(byte[] chargenRom) {
            this.renderer = new C64CharRenderer(chargenRom);
            renderer.setScale(scale);
            setBackground(C64CharRenderer.C64_COLORS[14]);
            setupMouseListener();
        }

        private void setupMouseListener() {
            addMouseListener(
                    new MouseAdapter() {
                        @Override
                        public void mouseClicked(MouseEvent e) {
                            if (directoryImage == null || disk == null) return;

                            int lineHeight = renderer.getCharHeight();
                            int y = e.getY() - 8; // Account for border

                            if (y > 0) {
                                int line = y / lineHeight;
                                if (line > 0) { // Skip header line
                                    int fileIndex = line - 1;
                                    int fileCount = disk.getDirectoryCount();

                                    if (fileIndex >= 0 && fileIndex < fileCount) {
                                        int oldIndex = selectedIndex;
                                        selectedIndex = fileIndex;
                                        repaint();

                                        // Fire property change for UI update
                                        firePropertyChange("selectedIndex", oldIndex, fileIndex);

                                        if (e.getClickCount() == 2) {
                                            firePropertyChange("fileDoubleClicked", -1, fileIndex);
                                        }
                                    }
                                }
                            }
                        }

                        @Override
                        public void mouseExited(MouseEvent e) {
                            if (hoveredIndex != -1) {
                                hoveredIndex = -1;
                                repaint();
                            }
                        }
                    });

            addMouseMotionListener(
                    new MouseAdapter() {
                        @Override
                        public void mouseMoved(MouseEvent e) {
                            if (directoryImage == null || disk == null) return;

                            int lineHeight = renderer.getCharHeight();
                            int y = e.getY() - 8;

                            int newHovered = -1;
                            if (y > 0) {
                                int line = y / lineHeight;
                                if (line > 0) {
                                    int fileIndex = line - 1;
                                    if (fileIndex >= 0 && fileIndex < disk.getDirectoryCount()) {
                                        newHovered = fileIndex;
                                    }
                                }
                            }

                            if (newHovered != hoveredIndex) {
                                hoveredIndex = newHovered;
                                repaint();
                            }
                        }
                    });
        }

        public void setDisk(D64DiscImage disk) {
            this.disk = disk;
            this.selectedIndex = -1;
            this.hoveredIndex = -1;
            updateImage();
            repaint();

            // Notify selection cleared
            firePropertyChange("selectedIndex", 0, -1);
        }

        public void setScale(int scale) {
            if (scale < 1) scale = 1;
            if (scale > 3) scale = 3;
            this.scale = scale;
            renderer.setScale(scale);
            updateImage();
            repaint();
        }

        public void setColors(Color foreground, Color background) {
            renderer.setColors(foreground, background);
            updateImage();
            repaint();
        }

        public int getSelectedIndex() {
            return selectedIndex;
        }

        public void setSelectedIndex(int index) {
            int oldIndex = this.selectedIndex;
            this.selectedIndex = index;
            repaint();
            firePropertyChange("selectedIndex", oldIndex, index);
        }

        public void clearSelection() {
            setSelectedIndex(-1);
        }

        private void updateImage() {
            if (disk != null && disk.isLoaded()) {
                directoryImage = renderer.renderDirectory(disk);
            } else {
                directoryImage = null;
            }

            if (directoryImage != null) {
                setPreferredSize(
                        new Dimension(
                                directoryImage.getWidth() + 20, directoryImage.getHeight() + 20));
            } else {
                setPreferredSize(new Dimension(320, 200));
            }
            revalidate();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);

            Graphics2D g2 = (Graphics2D) g;

            if (directoryImage != null) {
                // Center the image
                int x = (getWidth() - directoryImage.getWidth()) / 2;
                int y = 10;

                // Draw the directory image
                g2.drawImage(directoryImage, x, y, null);

                int lineHeight = renderer.getCharHeight();

                // Draw hover highlight
                if (hoveredIndex >= 0 && hoveredIndex != selectedIndex) {
                    int highlightY = y + 8 + (hoveredIndex + 1) * lineHeight;
                    g2.setColor(new Color(255, 255, 255, 40));
                    g2.fillRect(x + 8, highlightY, directoryImage.getWidth() - 16, lineHeight);
                }

                // Draw selection highlight
                if (selectedIndex >= 0) {
                    int selY = y + 8 + (selectedIndex + 1) * lineHeight;
                    g2.setColor(new Color(255, 255, 255, 100));
                    g2.fillRect(x + 8, selY, directoryImage.getWidth() - 16, lineHeight);

                    // Draw selection border
                    g2.setColor(new Color(255, 255, 255, 200));
                    g2.drawRect(x + 8, selY, directoryImage.getWidth() - 17, lineHeight - 1);
                }

            } else {
                // Draw "NO DISK" message in C64 style
                g2.setColor(C64CharRenderer.C64_COLORS[6]);
                g2.fillRect(20, 20, getWidth() - 40, getHeight() - 40);

                g2.setColor(C64CharRenderer.C64_COLORS[14]);
                g2.setFont(new Font(Font.MONOSPACED, Font.BOLD, 16));

                String msg = "NO DISK LOADED";
                FontMetrics fm = g2.getFontMetrics();
                int x = (getWidth() - fm.stringWidth(msg)) / 2;
                int y = getHeight() / 2;
                g2.drawString(msg, x, y);

                String hint = "Open or create a D64 disk image";
                g2.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
                fm = g2.getFontMetrics();
                x = (getWidth() - fm.stringWidth(hint)) / 2;
                g2.drawString(hint, x, y + 25);
            }
        }
    }
}
