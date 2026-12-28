/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Retro-Style Debugger Panel.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import javax.swing.*;
import javax.swing.border.*;
import jemu.core.*;
import jemu.core.breakpoint.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.memory.*;
import jemu.util.diss.*;

/** Retro-Style Debugger Panel */
public class RetroDebugger extends JPanel implements MouseListener, ActionListener {

    // ==================== Colors ====================
    public static final Color BG_DARK = new Color(0x1E1E1E);
    public static final Color BG_PANEL = new Color(0x252526);
    public static final Color BG_EDITOR = new Color(0x1E1E1E);
    public static final Color BG_TOOLBAR = new Color(0x2D2D30);
    public static final Color BG_SIDEBAR = new Color(0x252526);
    public static final Color BG_TAB = new Color(0x2D2D30);
    public static final Color BG_TAB_ACTIVE = new Color(0x1E1E1E);
    public static final Color BORDER_COLOR = new Color(0x3F3F46);
    public static final Color ACCENT = new Color(0x4A90D9);
    public static final Color TEXT = new Color(0xD4D4D4);
    public static final Color TEXT_DIM = new Color(0x808080);
    public static final Color TEXT_BRIGHT = new Color(0xFFFFFF);
    public static final Color NAVY = new Color(0x569CD6);
    public static final Color GREEN = new Color(0x6A9955);
    public static final Color ORANGE = new Color(0xCE9178);
    public static final Color RED = new Color(0xF44747);
    public static final Color YELLOW = new Color(0xDCDCAA);

    private final Color theme_BG_DARK = DebuggerPalette.color(0x1E1E1E);
    private final Color theme_BG_PANEL = DebuggerPalette.color(0x252526);
    private final Color theme_BG_EDITOR = DebuggerPalette.color(0x1E1E1E);
    private final Color theme_BG_TOOLBAR = DebuggerPalette.color(0x2D2D30);
    private final Color theme_BG_SIDEBAR = DebuggerPalette.color(0x252526);
    private final Color theme_BG_TAB = DebuggerPalette.color(0x2D2D30);
    private final Color theme_BG_TAB_ACTIVE = DebuggerPalette.color(0x1E1E1E);
    private final Color theme_BORDER_COLOR = DebuggerPalette.color(0x3F3F46);
    private final Color theme_ACCENT = DebuggerPalette.color(0x4A90D9);
    private final Color theme_TEXT = DebuggerPalette.color(0xD4D4D4);
    private final Color theme_TEXT_DIM = DebuggerPalette.color(0x808080);
    private final Color theme_TEXT_BRIGHT = DebuggerPalette.color(0xFFFFFF);
    private final Color theme_NAVY = DebuggerPalette.color(0x569CD6);
    private final Color theme_GREEN = DebuggerPalette.color(0x6A9955);
    private final Color theme_ORANGE = DebuggerPalette.color(0xCE9178);
    private final Color theme_RED = DebuggerPalette.color(0xF44747);
    private final Color theme_YELLOW = DebuggerPalette.color(0xDCDCAA);

    // ==================== Components ====================
    protected Computer computer;
    protected long startCycles = 0;

    protected JFileChooser fileDlg;
    protected RetroBreakpointPanel breakpointPanel;
    protected JTabbedPane rightTabbedPane;
    protected JTabbedPane bottomTabbedPane;

    // Toolbar Buttons
    protected RetroDebugButton bRun;
    protected RetroDebugButton bStop;
    protected RetroDebugButton bStep;
    protected RetroDebugButton bStepOver;
    protected RetroDebugButton bGoto;
    protected RetroDebugButton bSave;
    protected RetroDebugButton bToggleBP;
    protected RetroDebugButton bClearBP;

    // Status
    protected JLabel lblStatus;
    protected JLabel lblCycleCount;
    protected JLabel lblPC;

    // Editor Components
    protected RetroDisassembler eDisassembler;
    protected RetroMemoryView eMemory;
    protected RetroRegisters eRegisters;

    // Context Menu
    protected JPopupMenu popupMenu;
    protected JMenuItem mToggleBreakpoint;
    protected JMenuItem mDeleteAllBreakpoints;
    protected JMenuItem mGoto;
    protected JMenuItem mSave;
    protected JMenuItem mRunToCursor;

    public RetroDebugger() {
        setLayout(new BorderLayout(0, 0));
        setBackground(theme_BG_DARK);
        initComponents();
        setupKeyboardShortcuts();
        // Optional Board 3D: no compile-time dependency on the removable package.
        try {
            Class.forName("jemu.ui.board.BoardDebuggerTab")
                    .getMethod("install", Container.class, java.util.function.Supplier.class)
                    .invoke(null, this, (java.util.function.Supplier<Computer>) () -> computer);
        } catch (ClassNotFoundException ex) {
            // Board package intentionally absent.
        } catch (ReflectiveOperationException | LinkageError ex) {
            System.err.println("Optional Board 3D unavailable: " + ex);
        }
    }

    private void setupUIDefaults() {
        UIManager.put("TabbedPane.selected", theme_BG_TAB_ACTIVE);
        UIManager.put("TabbedPane.contentAreaColor", theme_BG_DARK);
        UIManager.put("TabbedPane.background", theme_BG_TAB);
        UIManager.put("TabbedPane.foreground", theme_TEXT);
        UIManager.put("TabbedPane.contentBorderInsets", new Insets(0, 0, 0, 0));
        UIManager.put("TabbedPane.tabAreaBackground", theme_BG_DARK);
        UIManager.put("TabbedPane.unselectedBackground", theme_BG_TAB);
        UIManager.put("Panel.background", theme_BG_DARK);
    }

    protected void initComponents() {
        // Context Menu
        createContextMenu();

        // Toolbar
        JPanel toolbar = createToolbar();
        add(toolbar, BorderLayout.NORTH);

        // Main Split
        JSplitPane mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        mainSplit.setBackground(theme_BG_DARK);
        mainSplit.setBorder(null);
        mainSplit.setDividerSize(4);
        mainSplit.setDividerLocation(530);

        // Left: Disassembler + Memory
        JSplitPane leftSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT);
        leftSplit.setBackground(theme_BG_DARK);
        leftSplit.setBorder(null);
        leftSplit.setDividerSize(4);
        leftSplit.setDividerLocation(300);

        // Disassembler
        eDisassembler = new RetroDisassembler();
        eDisassembler.setComponentPopupMenu(popupMenu);
        eDisassembler.addMouseListener(this);
        JPanel dissPanel = wrapWithTitle("DISASSEMBLY", eDisassembler);
        leftSplit.setTopComponent(dissPanel);

        // Memory
        eMemory = new RetroMemoryView();
        eMemory.setComponentPopupMenu(popupMenu);
        JScrollPane memScroll = new JScrollPane(eMemory);
        memScroll.setBorder(null);
        memScroll.getViewport().setBackground(theme_BG_EDITOR);
        memScroll.getVerticalScrollBar().setUnitIncrement(16);
        styleScrollBar(memScroll);
        JPanel memPanel = wrapWithTitle("MEMORY", memScroll);
        leftSplit.setBottomComponent(memPanel);

        mainSplit.setLeftComponent(leftSplit);

        // Right: Tabs for Registers, Breakpoints
        rightTabbedPane = createStyledTabbedPane();

        eRegisters = new RetroRegisters();
        rightTabbedPane.addTab("REGISTERS", eRegisters);

        breakpointPanel = new RetroBreakpointPanel();
        breakpointPanel.addActionListener(this);
        rightTabbedPane.addTab("BREAKPOINTS", breakpointPanel);

        JPanel rightPanel = new JPanel(new BorderLayout());
        rightPanel.setBackground(theme_BG_DARK);
        rightPanel.add(rightTabbedPane, BorderLayout.CENTER);
        rightPanel.setPreferredSize(new Dimension(220, 300));

        mainSplit.setRightComponent(rightPanel);

        add(mainSplit, BorderLayout.CENTER);

        // Status Bar
        JPanel statusBar = createStatusBar();
        add(statusBar, BorderLayout.SOUTH);
    }

    protected JPanel createToolbar() {
        JPanel toolbar = new JPanel();
        toolbar.setLayout(new BoxLayout(toolbar, BoxLayout.X_AXIS));
        toolbar.setBackground(theme_BG_TOOLBAR);
        toolbar.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(0, 0, 1, 0, theme_BORDER_COLOR),
                        BorderFactory.createEmptyBorder(4, 8, 4, 8)));

        // Title
        JLabel title = new JLabel("DEBUGGER");
        title.setFont(new Font("Consolas", Font.BOLD, 14));
        title.setForeground(theme_ACCENT);
        toolbar.add(title);
        toolbar.add(Box.createHorizontalStrut(20));

        // Control Buttons - mit sicheren Zeichen
        bRun = new RetroDebugButton("> Run", theme_GREEN, "F5");
        bRun.addActionListener(this);
        toolbar.add(bRun);
        toolbar.add(Box.createHorizontalStrut(4));

        bStop = new RetroDebugButton("[] Stop", theme_RED, "Shift+F5");
        bStop.addActionListener(this);
        toolbar.add(bStop);
        toolbar.add(Box.createHorizontalStrut(4));

        bStep = new RetroDebugButton("-> Step", theme_NAVY, "F11");
        bStep.addActionListener(this);
        toolbar.add(bStep);
        toolbar.add(Box.createHorizontalStrut(4));

        bStepOver = new RetroDebugButton(">> Over", theme_ORANGE, "F10");
        bStepOver.addActionListener(this);
        toolbar.add(bStepOver);

        toolbar.add(Box.createHorizontalStrut(20));
        toolbar.add(createToolbarSeparator());
        toolbar.add(Box.createHorizontalStrut(10));

        // Breakpoint Buttons
        bToggleBP = new RetroDebugButton("* BP", theme_RED, "F9");
        bToggleBP.addActionListener(
                e -> {
                    int addr = eDisassembler.getSelectionStart();
                    if (addr != -1 && computer != null) {
                        toggleBreakpoint(addr);
                    }
                });
        toolbar.add(bToggleBP);
        toolbar.add(Box.createHorizontalStrut(4));

        bClearBP = new RetroDebugButton("X Clear", theme_TEXT_DIM, null);
        bClearBP.addActionListener(
                e -> {
                    int result =
                            JOptionPane.showConfirmDialog(
                                    this,
                                    "Delete all breakpoints?",
                                    "Confirm",
                                    JOptionPane.YES_NO_OPTION);
                    if (result == JOptionPane.YES_OPTION) {
                        deleteAllBreakpoints();
                    }
                });
        toolbar.add(bClearBP);

        toolbar.add(Box.createHorizontalStrut(10));
        toolbar.add(createToolbarSeparator());
        toolbar.add(Box.createHorizontalStrut(10));

        // Navigation
        bGoto = new RetroDebugButton("@ Goto", theme_YELLOW, null);
        bGoto.addActionListener(
                e -> {
                    long address = getGotoAddress();
                    if (address != -1) {
                        eDisassembler.setAddress((int) address);
                    }
                });
        toolbar.add(bGoto);
        toolbar.add(Box.createHorizontalStrut(4));

        bSave = new RetroDebugButton("# Save", theme_TEXT_DIM, null);
        bSave.addActionListener(e -> saveDisassembly());
        toolbar.add(bSave);

        toolbar.add(Box.createHorizontalGlue());

        // PC Display
        lblPC = new JLabel("PC: ----");
        lblPC.setFont(new Font("Consolas", Font.BOLD, 13));
        lblPC.setForeground(theme_ACCENT);
        toolbar.add(lblPC);

        return toolbar;
    }

    protected JSeparator createToolbarSeparator() {
        JSeparator sep = new JSeparator(JSeparator.VERTICAL);
        sep.setPreferredSize(new Dimension(1, 24));
        sep.setMaximumSize(new Dimension(1, 24));
        sep.setForeground(theme_BORDER_COLOR);
        return sep;
    }

    protected JPanel createStatusBar() {
        JPanel bar = new JPanel();
        bar.setLayout(new BoxLayout(bar, BoxLayout.X_AXIS));
        bar.setBackground(theme_BG_TOOLBAR);
        bar.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(1, 0, 0, 0, theme_BORDER_COLOR),
                        BorderFactory.createEmptyBorder(3, 10, 3, 10)));

        lblStatus = new JLabel("Ready");
        lblStatus.setFont(new Font("Consolas", Font.PLAIN, 11));
        lblStatus.setForeground(theme_GREEN);
        bar.add(lblStatus);

        bar.add(Box.createHorizontalGlue());

        JLabel cyclesLabel = new JLabel("CYCLES: ");
        cyclesLabel.setFont(new Font("Consolas", Font.BOLD, 10));
        cyclesLabel.setForeground(theme_TEXT_DIM);
        bar.add(cyclesLabel);

        lblCycleCount = new JLabel("0");
        lblCycleCount.setFont(new Font("Consolas", Font.PLAIN, 11));
        lblCycleCount.setForeground(theme_YELLOW);
        lblCycleCount.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        lblCycleCount.setToolTipText("Double-click to reset");
        lblCycleCount.addMouseListener(
                new MouseAdapter() {
                    @Override
                    public void mouseClicked(MouseEvent e) {
                        if (e.getClickCount() == 2 && computer != null) {
                            startCycles = computer.getProcessor().getCycles();
                            lblCycleCount.setText("0");
                        }
                    }
                });
        bar.add(lblCycleCount);

        return bar;
    }

    protected void createContextMenu() {
        popupMenu = new JPopupMenu();
        popupMenu.setBackground(theme_BG_PANEL);
        popupMenu.setBorder(BorderFactory.createLineBorder(theme_BORDER_COLOR));

        mRunToCursor = createContextMenuItem("Run to Cursor", "Double-Click");
        popupMenu.add(mRunToCursor);

        popupMenu.addSeparator();

        mToggleBreakpoint = createContextMenuItem("Toggle Breakpoint", "F9");
        popupMenu.add(mToggleBreakpoint);

        mDeleteAllBreakpoints = createContextMenuItem("Delete All Breakpoints", null);
        popupMenu.add(mDeleteAllBreakpoints);

        popupMenu.addSeparator();

        mGoto = createContextMenuItem("Goto Address...", null);
        popupMenu.add(mGoto);

        mSave = createContextMenuItem("Save...", null);
        popupMenu.add(mSave);

        mRunToCursor.addActionListener(this);
        mToggleBreakpoint.addActionListener(this);
        mDeleteAllBreakpoints.addActionListener(this);
        mGoto.addActionListener(this);
        mSave.addActionListener(this);
    }

    protected JMenuItem createContextMenuItem(String text, String shortcut) {
        JMenuItem item = new JMenuItem(text);
        item.setBackground(theme_BG_PANEL);
        item.setForeground(theme_TEXT);
        item.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        item.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        if (shortcut != null) {
            JLabel sc = new JLabel(shortcut);
            sc.setForeground(theme_TEXT_DIM);
        }
        return item;
    }

    protected JPanel wrapWithTitle(String title, JComponent content) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(theme_BG_DARK);

        JLabel label = new JLabel("  " + title);
        label.setFont(new Font("Consolas", Font.BOLD, 10));
        label.setForeground(theme_TEXT_DIM);
        label.setOpaque(true);
        label.setBackground(theme_BG_TAB);
        label.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(0, 0, 1, 0, theme_BORDER_COLOR),
                        BorderFactory.createEmptyBorder(4, 4, 4, 4)));

        panel.add(label, BorderLayout.NORTH);
        panel.add(content, BorderLayout.CENTER);

        return panel;
    }

    protected JTabbedPane createStyledTabbedPane() {
        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(new Font("Consolas", Font.BOLD, 10));
        tabs.setOpaque(true);
        tabs.setBackground(theme_BG_DARK);
        tabs.setForeground(theme_TEXT);
        tabs.setBorder(BorderFactory.createMatteBorder(0, 1, 0, 0, theme_BORDER_COLOR));

        tabs.setUI(
                new javax.swing.plaf.basic.BasicTabbedPaneUI() {

                    @Override
                    protected void paintTabBackground(
                            Graphics g,
                            int tabPlacement,
                            int tabIndex,
                            int x,
                            int y,
                            int w,
                            int h,
                            boolean isSelected) {
                        // Tab-Hintergrund manuell malen
                        if (isSelected) {
                            g.setColor(theme_BG_TAB_ACTIVE);
                        } else {
                            g.setColor(theme_BG_TAB);
                        }
                        g.fillRect(x, y, w, h);
                    }

                    @Override
                    protected void paintTabBorder(
                            Graphics g,
                            int tabPlacement,
                            int tabIndex,
                            int x,
                            int y,
                            int w,
                            int h,
                            boolean isSelected) {
                        // Dezente Border
                        g.setColor(theme_BORDER_COLOR);
                        g.drawLine(x + w - 1, y, x + w - 1, y + h); // Rechte Linie

                        if (isSelected) {
                            // Akzentlinie oben für aktiven Tab
                            g.setColor(theme_ACCENT);
                            g.fillRect(x, y, w, 2);
                        }
                    }

                    @Override
                    protected void paintTabArea(Graphics g, int tabPlacement, int selectedIndex) {
                        // Hintergrund der gesamten Tab-Leiste
                        int tw = tabPane.getWidth();
                        int th = rects.length > 0 ? rects[0].height + rects[0].y + 2 : 25;
                        g.setColor(theme_BG_DARK);
                        g.fillRect(0, 0, tw, th);

                        super.paintTabArea(g, tabPlacement, selectedIndex);
                    }

                    @Override
                    protected void paintContentBorder(
                            Graphics g, int tabPlacement, int selectedIndex) {
                        // Nur obere Trennlinie
                        int y = rects.length > 0 ? rects[0].height + rects[0].y : 25;
                        g.setColor(theme_BORDER_COLOR);
                        g.drawLine(0, y, tabPane.getWidth(), y);
                    }

                    @Override
                    protected void paintFocusIndicator(
                            Graphics g,
                            int tabPlacement,
                            Rectangle[] rects,
                            int tabIndex,
                            Rectangle iconRect,
                            Rectangle textRect,
                            boolean isSelected) {
                        // Keinen Focus-Rahmen malen (sieht cleaner aus)
                    }

                    @Override
                    protected Insets getContentBorderInsets(int tabPlacement) {
                        return new Insets(1, 0, 0, 0);
                    }
                });

        return tabs;
    }

    protected void styleScrollBar(JScrollPane scrollPane) {
        JScrollBar vbar = scrollPane.getVerticalScrollBar();
        vbar.setUI(new RetroScrollBarUI());
        vbar.setBackground(theme_BG_DARK);
        JScrollBar hbar = scrollPane.getHorizontalScrollBar();
        hbar.setUI(new RetroScrollBarUI());
        hbar.setBackground(theme_BG_DARK);
    }

    // ==================== Keyboard Shortcuts ====================
    protected void setupKeyboardShortcuts() {
        InputMap im = getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap am = getActionMap();

        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0), "run");
        am.put(
                "run",
                new AbstractAction() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        if (computer != null) {
                            computer.clearRunToAddress();
                            computer.start();
                            lblStatus.setText("Running...");
                            lblStatus.setForeground(theme_GREEN);
                        }
                    }
                });

        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_F5, InputEvent.SHIFT_DOWN_MASK), "stop");
        am.put(
                "stop",
                new AbstractAction() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        if (computer != null) {
                            computer.stop();
                            lblStatus.setText("Stopped");
                            lblStatus.setForeground(theme_RED);
                        }
                    }
                });

        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_F11, 0), "step");
        am.put(
                "step",
                new AbstractAction() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        if (computer != null) {
                            computer.clearRunToAddress();
                            computer.getProcessor().singleStep();
                            updateDisplay();
                            computer.setFrameSkip(0);
                            computer.updateDisplay(false);
                        }
                    }
                });

        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_F10, 0), "stepOver");
        am.put(
                "stepOver",
                new AbstractAction() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        if (computer != null) {
                            computer.clearRunToAddress();
                            computer.stepOver();
                            updateDisplay();
                            computer.setFrameSkip(0);
                            computer.updateDisplay(false);
                        }
                    }
                });

        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_F9, 0), "toggleBP");
        am.put(
                "toggleBP",
                new AbstractAction() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        int addr = eDisassembler.getSelectionStart();
                        if (addr != -1 && computer != null) {
                            toggleBreakpoint(addr);
                        }
                    }
                });
    }

    // ==================== Computer ====================
    public void setComputer(Computer value) {
        if (computer != null) {
            computer.removeActionListener(this);
        }
        computer = value;
        eDisassembler.setComputer(computer);
        eMemory.setComputer(computer);
        if (breakpointPanel != null) {
            breakpointPanel.setComputer(computer);
        }

        if (computer != null) {
            computer.addActionListener(this);
            eRegisters.setDevice(computer.getProcessor());
            updateDisplay();
        } else {
            eRegisters.setDevice(null);
        }
    }

    protected void updateDisplay() {
        if (computer != null && computer.getProcessor() != null) {
            int pc = computer.getProcessor().getProgramCounter();
            eDisassembler.setPC(pc);
            lblPC.setText("PC: " + Util.hex((short) pc));
            lblCycleCount.setText(Long.toString(computer.getProcessor().getCycles() - startCycles));
            eRegisters.setValues();
            if (breakpointPanel != null) {
                breakpointPanel.refresh();
            }
            lblStatus.setText("Stopped at $" + Util.hex((short) pc));
            lblStatus.setForeground(theme_YELLOW);
        }
        repaint();
    }

    // ==================== Breakpoints ====================
    protected void toggleBreakpoint(int address) {
        if (computer == null || computer.getProcessor() == null) {
            return;
        }

        Processor cpu = computer.getProcessor();
        Breakpoint[] breakpoints = cpu.getBreakpoints();
        Breakpoint existing = null;

        if (breakpoints != null) {
            for (Breakpoint bp : breakpoints) {
                if (bp.address == address && bp.type == Breakpoint.USER) {
                    existing = bp;
                    break;
                }
            }
        }

        if (existing != null) {
            cpu.removeBreakpoint(existing);
        } else {
            cpu.addBreakpoint(new Breakpoint(computer, address, Breakpoint.USER));
        }

        eDisassembler.repaint();
        if (breakpointPanel != null) {
            breakpointPanel.refresh();
        }
    }

    protected void deleteAllBreakpoints() {
        if (computer == null || computer.getProcessor() == null) {
            return;
        }

        Processor cpu = computer.getProcessor();
        Breakpoint[] breakpoints = cpu.getBreakpoints();

        if (breakpoints != null) {
            Breakpoint[] copy = new Breakpoint[breakpoints.length];
            System.arraycopy(breakpoints, 0, copy, 0, breakpoints.length);
            for (Breakpoint bp : copy) {
                cpu.removeBreakpoint(bp);
            }
        }

        eDisassembler.repaint();
        if (breakpointPanel != null) {
            breakpointPanel.refresh();
        }
    }

    // ==================== Actions ====================
    @Override
    public void actionPerformed(ActionEvent e) {
        if (computer == null) {
            return;
        }

        computer.clearRunToAddress();
        Object source = e.getSource();

        if (source == bRun) {
            computer.start();
            lblStatus.setText("Running...");
            lblStatus.setForeground(theme_GREEN);
        } else if (source == bStop) {
            computer.stop();
        } else if (source == bStep) {
            computer.getProcessor().singleStep();
            updateDisplay();
        } else if (source == bStepOver) {
            computer.stepOver();
            updateDisplay();
        } else if (source == computer) {
            updateDisplay();
        } else if (source == mRunToCursor) {
            int addr = eDisassembler.getSelectionStart();
            if (addr != -1) {
                computer.setRunToAddress(addr);
                computer.start();
            }
        } else if (source == mToggleBreakpoint) {
            int addr = eDisassembler.getSelectionStart();
            if (addr != -1) {
                toggleBreakpoint(addr);
            }
        } else if (source == mDeleteAllBreakpoints) {
            deleteAllBreakpoints();
        } else if (source == mGoto) {
            long address = getGotoAddress();
            if (address != -1) {
                eDisassembler.setAddress((int) address);
            }
        } else if (source == mSave) {
            saveDisassembly();
        } else if (source == breakpointPanel) {
            String cmd = e.getActionCommand();
            if ("goto".equals(cmd)) {
                int addr = breakpointPanel.getSelectedAddress();
                if (addr != -1) {
                    eDisassembler.setAddress(addr);
                }
            } else if ("delete".equals(cmd)) {
                Breakpoint bp = breakpointPanel.getSelectedBreakpoint();
                if (bp != null) {
                    computer.getProcessor().removeBreakpoint(bp);
                    breakpointPanel.refresh();
                    eDisassembler.repaint();
                }
            } else if ("deleteAll".equals(cmd)) {
                deleteAllBreakpoints();
            }
        }

        computer.setFrameSkip(0);
        computer.updateDisplay(false);
    }

    protected long getGotoAddress() {
        JTextField field = new JTextField(8);
        field.setFont(new Font("Consolas", Font.PLAIN, 14));
        field.setText("$");

        int result =
                JOptionPane.showConfirmDialog(
                        this, field, "Go to Address", JOptionPane.OK_CANCEL_OPTION);

        if (result != JOptionPane.OK_OPTION) {
            return -1;
        }

        String address = field.getText().trim();
        if (address.isEmpty()) {
            return -1;
        }

        try {
            char c = address.charAt(0);
            if (c == '#' || c == '&' || c == '$') {
                return Long.parseLong(address.substring(1), 16);
            }
            return Long.parseLong(address);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ==================== Save ====================
    protected File showSaveDialog(String title) {
        if (fileDlg == null) {
            fileDlg = new JFileChooser();
        }
        fileDlg.setDialogTitle(title);
        return fileDlg.showSaveDialog(this) == JFileChooser.APPROVE_OPTION
                ? fileDlg.getSelectedFile()
                : null;
    }

    public void saveDisassembly() {
        saveDisassembly(eDisassembler.getSelectionStart(), eDisassembler.getSelectionEnd());
    }

    public void saveDisassembly(int start, int end) {
        File file = showSaveDialog("Save Disassembly");
        if (file != null) {
            int[] addr = new int[] {start};
            try (FileOutputStream io = new FileOutputStream(file)) {
                Disassembler diss = computer.getDisassembler();
                Memory mem = computer.getMemory();
                while (addr[0] <= end) {
                    String s = Util.hex((short) addr[0]) + ": ";
                    io.write((s + diss.disassemble(mem, addr) + "\r\n").getBytes());
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    public void saveMemory() {
        saveMemory(eMemory.selStart, eMemory.selEnd);
    }

    public void saveMemory(int start, int end) {
        File file = showSaveDialog("Save Memory");
        if (file != null) {
            try (FileOutputStream io = new FileOutputStream(file)) {
                Memory mem = computer.getMemory();
                for (int addr = start; addr <= end; addr++) {
                    io.write(mem.readByte(addr));
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    // ==================== Mouse ====================
    @Override
    public void mouseClicked(MouseEvent evt) {
        if (evt.getSource() == eDisassembler && evt.getClickCount() == 2 && computer != null) {
            int addr = eDisassembler.getAddress(evt.getY());
            if (addr != -1) {
                computer.setRunToAddress(addr);
                computer.start();
            }
        }
    }

    @Override
    public void mousePressed(MouseEvent evt) {}

    @Override
    public void mouseReleased(MouseEvent evt) {}

    @Override
    public void mouseEntered(MouseEvent evt) {}

    @Override
    public void mouseExited(MouseEvent evt) {}
}
