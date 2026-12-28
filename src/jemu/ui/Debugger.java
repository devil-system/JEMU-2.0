/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides Debugger behavior in the emulator user interface.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import javax.swing.*;
import jemu.core.*;
import jemu.core.breakpoint.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.memory.*;
import jemu.util.diss.*;

/** Debugger mit Breakpoint-Unterstützung */
public class Debugger extends JFrame implements MouseListener, ActionListener {

    public static final Color navy = new Color(0, 0, 127);

    protected Computer computer;
    protected long startCycles = 0;

    protected JFileChooser fileDlg;

    // Breakpoint-Panel
    protected BreakpointPanel breakpointPanel;
    protected JTabbedPane rightTabbedPane;

    /** Flag um rekursive updateDisplay-Aufrufe zu verhindern */
    private volatile boolean updating = false;

    /** Creates new form Debugger */
    public Debugger() {
        initComponents();

        // ActionListener registrieren
        bRun.addActionListener(this);
        bStop.addActionListener(this);
        bStep.addActionListener(this);
        bStepOver.addActionListener(this);
        mSave.addActionListener(this);
        mGoto.addActionListener(this);
        mToggleBreakpoint.addActionListener(this);
        mDeleteAllBreakpoints.addActionListener(this);

        jScrollPane1
                .getVerticalScrollBar()
                .setUnitIncrement(getFontMetrics(eMemory.getFont()).getHeight());

        // Breakpoint-Panel erstellen
        breakpointPanel = new BreakpointPanel();
        breakpointPanel.addActionListener(this);

        // Rechte Seite: Tabs für Registers und Breakpoints
        rightTabbedPane = new JTabbedPane();
        rightTabbedPane.addTab("Registers", eRegisters);
        rightTabbedPane.addTab("Breakpoints", breakpointPanel);
        rightTabbedPane.setPreferredSize(new Dimension(200, 300));

        // Layout anpassen: ERegisters entfernen und durch TabbedPane ersetzen
        getContentPane().remove(eRegisters);
        getContentPane().add(rightTabbedPane, BorderLayout.LINE_END);

        // Keyboard Shortcuts
        setupKeyboardShortcuts();
        // Optional Board 3D: no compile-time dependency on the removable package.
        try {
            Class.forName("jemu.ui.board.BoardDebuggerTab")
                    .getMethod("install", Container.class, java.util.function.Supplier.class)
                    .invoke(
                            null,
                            getContentPane(),
                            (java.util.function.Supplier<Computer>) () -> computer);
        } catch (ClassNotFoundException ex) {
            // Board package intentionally absent.
        } catch (ReflectiveOperationException | LinkageError ex) {
            System.err.println("Optional Board 3D unavailable: " + ex);
        }

        pack();
    }

    protected void setupKeyboardShortcuts() {
        // F9 = Toggle Breakpoint
        getRootPane()
                .getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_F9, 0), "toggleBreakpoint");
        getRootPane()
                .getActionMap()
                .put(
                        "toggleBreakpoint",
                        new AbstractAction() {
                            @Override
                            public void actionPerformed(ActionEvent e) {
                                int addr = eDisassembler.getSelectionStart();
                                if (addr != -1 && computer != null) {
                                    toggleBreakpoint(addr);
                                }
                            }
                        });

        // F5 = Run
        getRootPane()
                .getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0), "run");
        getRootPane()
                .getActionMap()
                .put(
                        "run",
                        new AbstractAction() {
                            @Override
                            public void actionPerformed(ActionEvent e) {
                                if (computer != null) {
                                    computer.clearRunToAddress();
                                    computer.start();
                                }
                            }
                        });

        // F10 = Step Over
        getRootPane()
                .getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_F10, 0), "stepOver");
        getRootPane()
                .getActionMap()
                .put(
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

        // F11 = Step
        getRootPane()
                .getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_F11, 0), "step");
        getRootPane()
                .getActionMap()
                .put(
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

        // Shift+F5 = Stop
        getRootPane()
                .getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_F5, InputEvent.SHIFT_DOWN_MASK), "stop");
        getRootPane()
                .getActionMap()
                .put(
                        "stop",
                        new AbstractAction() {
                            @Override
                            public void actionPerformed(ActionEvent e) {
                                if (computer != null) {
                                    computer.stop();
                                }
                            }
                        });
    }

    public void setComputer(Computer value) {
        if (computer != null) {
            computer.removeActionListener(this);
        }
        computer = value;
        eDisassembler.setComputer(computer);
        eMemory.setComputer(computer);
        breakpointPanel.setComputer(computer);

        if (computer != null) {
            computer.addActionListener(this);
            eRegisters.setDevice(computer.getProcessor());
            updateDisplay();
        } else {
            eRegisters.setDevice(null);
        }
    }

    protected void updateDisplay() {
        // Verhindere rekursive/gleichzeitige Aufrufe
        if (updating) {
            return;
        }
        updating = true;
        try {
            if (computer != null && computer.getProcessor() != null) {
                eDisassembler.setPC(computer.getProcessor().getProgramCounter());
                lCycleCount.setText(
                        Long.toString(computer.getProcessor().getCycles() - startCycles));
                eRegisters.setValues();
                breakpointPanel.refresh();
            }
            repaint();
        } finally {
            updating = false;
        }
    }

    /** Breakpoint an Adresse umschalten */
    protected void toggleBreakpoint(int address) {
        if (computer == null || computer.getProcessor() == null) {
            return;
        }

        Processor cpu = computer.getProcessor();
        Breakpoint[] breakpoints = cpu.getBreakpoints();
        Breakpoint existing = null;

        // Prüfen ob Breakpoint bereits existiert
        if (breakpoints != null) {
            for (int i = 0; i < breakpoints.length; i++) {
                if (breakpoints[i].address == address && breakpoints[i].type == Breakpoint.USER) {
                    existing = breakpoints[i];
                    break;
                }
            }
        }

        if (existing != null) {
            // Breakpoint entfernen
            cpu.removeBreakpoint(existing);
        } else {
            // Neuen Breakpoint setzen
            Breakpoint bp = new Breakpoint(computer, address, Breakpoint.USER);
            cpu.addBreakpoint(bp);
        }

        eDisassembler.repaint();
        breakpointPanel.refresh();
    }

    /** Alle Breakpoints löschen */
    protected void deleteAllBreakpoints() {
        if (computer == null || computer.getProcessor() == null) {
            return;
        }

        Processor cpu = computer.getProcessor();
        Breakpoint[] breakpoints = cpu.getBreakpoints();

        if (breakpoints != null) {
            // Kopie erstellen, da wir während der Iteration löschen
            Breakpoint[] copy = new Breakpoint[breakpoints.length];
            System.arraycopy(breakpoints, 0, copy, 0, breakpoints.length);

            for (Breakpoint bp : copy) {
                cpu.removeBreakpoint(bp);
            }
        }

        eDisassembler.repaint();
        breakpointPanel.refresh();
    }

    protected long getGotoAddress() {
        String address = JOptionPane.showInputDialog(this, "Address:", "#");
        if (address == null) {
            return -1;
        }
        address = address.trim();
        if (address.length() == 0) {
            return -1;
        }

        try {
            switch (address.charAt(0)) {
                case '#':
                case '&':
                case '$':
                    return Long.parseLong(address.substring(1), 16);
                default:
                    return Long.parseLong(address);
            }
        } catch (NumberFormatException e) {
            JOptionPane.showMessageDialog(
                    this, "Invalid address format", "Error", JOptionPane.ERROR_MESSAGE);
            return -1;
        }
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        if (computer == null) return;

        Object source = e.getSource();

        // Computer-Events auf dem EDT behandeln ohne zu blockieren
        if (source == computer) {
            if (SwingUtilities.isEventDispatchThread()) {
                updateDisplay();
            } else {
                SwingUtilities.invokeLater(this::updateDisplay);
            }
            return;
        }

        computer.clearRunToAddress();

        if (source == bRun) {
            computer.start();
        } else if (source == bStop) {
            computer.stop();
            // Nach Stop: Display aktualisieren mit kurzer Verzögerung
            SwingUtilities.invokeLater(this::updateDisplay);
        } else if (source == bStep) {
            computer.getProcessor().singleStep();
            updateDisplay();
            computer.setFrameSkip(0);
            computer.updateDisplay(false);
        } else if (source == bStepOver) {
            computer.stepOver();
            updateDisplay();
            computer.setFrameSkip(0);
            computer.updateDisplay(false);
        } else if (source == mToggleBreakpoint) {
            if (popupMenu.getInvoker() == eDisassembler) {
                int addr = eDisassembler.getSelectionStart();
                if (addr != -1) {
                    toggleBreakpoint(addr);
                }
            }
        } else if (source == mDeleteAllBreakpoints) {
            int result =
                    JOptionPane.showConfirmDialog(
                            this, "Delete all breakpoints?", "Confirm", JOptionPane.YES_NO_OPTION);
            if (result == JOptionPane.YES_OPTION) {
                deleteAllBreakpoints();
            }
        } else if (source == mGoto) {
            long address = getGotoAddress();
            if (address != -1) {
                if (popupMenu.getInvoker() == eDisassembler) {
                    eDisassembler.setAddress((int) address);
                } else {
                    eMemory.setAddress((int) address);
                }
            }
        } else if (source == mSave) {
            if (popupMenu.getInvoker() == eDisassembler) {
                saveDisassembly();
            } else {
                saveMemory();
            }
        } else if (source == breakpointPanel) {
            String cmd = e.getActionCommand();
            if ("goto".equals(cmd)) {
                int addr = breakpointPanel.getSelectedAddress();
                if (addr != -1) {
                    eDisassembler.setAddress(addr);
                    rightTabbedPane.setSelectedIndex(0);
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

    protected File showSaveDialog(String title) {
        if (fileDlg == null) {
            fileDlg = new JFileChooser();
        }
        fileDlg.setDialogTitle(title);
        return fileDlg.showSaveDialog(this) == JFileChooser.APPROVE_OPTION
                ? fileDlg.getSelectedFile()
                : null;
    }

    public void saveMemory() {
        saveMemory(eMemory.selStart, eMemory.selEnd);
    }

    public void saveMemory(int start, int end) {
        File file = showSaveDialog("Save Memory");
        if (file != null) {
            try {
                FileOutputStream io = new FileOutputStream(file);
                try {
                    Memory mem = computer.getMemory();
                    for (int addr = start; addr <= end; addr++) {
                        io.write(mem.readByte(addr));
                    }
                } finally {
                    io.close();
                }
            } catch (Exception e) {
                e.printStackTrace();
                JOptionPane.showMessageDialog(
                        this,
                        "Error saving file: " + e.getMessage(),
                        "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    public void saveDisassembly() {
        saveDisassembly(eDisassembler.selStart, eDisassembler.selEnd);
    }

    public void saveDisassembly(int start, int end) {
        File file = showSaveDialog("Save Disassembly");
        if (file != null) {
            int[] addr = new int[] {start};
            try {
                FileOutputStream io = new FileOutputStream(file);
                try {
                    Disassembler diss = computer.getDisassembler();
                    Memory mem = computer.getMemory();
                    int prevAddr = -1;
                    int safetyCounter = 0;
                    int maxInstructions = (end - start + 1) & 0xFFFF;
                    if (maxInstructions == 0) {
                        maxInstructions = 0x10000; // Voller Adressraum
                    }

                    while (safetyCounter < maxInstructions) {
                        // Prüfe ob wir das Ende überschritten haben
                        // Berücksichtige Wrap-Around
                        int currentAddr = addr[0];
                        if (prevAddr != -1) {
                            // Haben wir end überschritten?
                            boolean pastEnd;
                            if (start <= end) {
                                // Normaler Bereich (kein Wrap)
                                pastEnd = currentAddr > end || currentAddr < start;
                            } else {
                                // Wrap-Around-Bereich
                                pastEnd = currentAddr > end && currentAddr < start;
                            }
                            if (pastEnd) {
                                break;
                            }
                        }

                        // Endlosschleifen-Erkennung
                        if (currentAddr == prevAddr) {
                            // Adresse hat sich nicht bewegt - Abbruch
                            break;
                        }
                        prevAddr = currentAddr;

                        String s = Util.hex((short) addr[0]) + ": ";
                        s += diss.disassemble(mem, addr) + "\r\n";
                        io.write(s.getBytes());

                        safetyCounter++;
                    }
                } finally {
                    io.close();
                }
            } catch (Exception e) {
                e.printStackTrace();
                JOptionPane.showMessageDialog(
                        this,
                        "Error saving file: " + e.getMessage(),
                        "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    /**
     * This method is called from within the constructor to initialize the form. WARNING: Do NOT
     * modify this code. The content of this method is always regenerated by the Form Editor.
     */
    // <editor-fold defaultstate="collapsed" desc="Generated Code">//GEN-BEGIN:initComponents
    private void initComponents() {

        popupMenu = new javax.swing.JPopupMenu();
        mToggleBreakpoint = new javax.swing.JMenuItem();
        mDeleteAllBreakpoints = new javax.swing.JMenuItem();
        jSeparator1 = new javax.swing.JPopupMenu.Separator();
        mGoto = new javax.swing.JMenuItem();
        mSave = new javax.swing.JMenuItem();
        jPanel1 = new javax.swing.JPanel();
        jPanel2 = new javax.swing.JPanel();
        bRun = new javax.swing.JButton();
        bStop = new javax.swing.JButton();
        bStep = new jemu.ui.EButton();
        bStepOver = new jemu.ui.EButton();
        jPanel3 = new javax.swing.JPanel();
        lCycles = new javax.swing.JLabel();
        lCycleCount = new javax.swing.JLabel();
        eRegisters = new jemu.ui.ERegisters();
        jSplitPane1 = new javax.swing.JSplitPane();
        eDisassembler = new jemu.ui.EDisassembler();
        jScrollPane1 = new javax.swing.JScrollPane();
        eMemory = new jemu.ui.EMemory();

        mToggleBreakpoint.setAccelerator(
                javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_F9, 0));
        mToggleBreakpoint.setText("Toggle Breakpoint");
        popupMenu.add(mToggleBreakpoint);

        mDeleteAllBreakpoints.setText("Delete All Breakpoints");
        popupMenu.add(mDeleteAllBreakpoints);
        popupMenu.add(jSeparator1);

        mGoto.setText("Goto...");
        popupMenu.add(mGoto);

        mSave.setText("Save...");
        popupMenu.add(mSave);

        setTitle("JEMU Debugger");
        setMinimumSize(new java.awt.Dimension(600, 400));

        jPanel1.setLayout(new java.awt.BorderLayout());

        jPanel2.setLayout(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));

        bRun.setText("Run (F5)");
        bRun.setToolTipText("Run program");
        jPanel2.add(bRun);

        bStop.setText("Stop");
        bStop.setToolTipText("Stop execution (Shift+F5)");
        jPanel2.add(bStop);

        bStep.setText("Step (F11)");
        bStep.setToolTipText("Execute one instruction");
        jPanel2.add(bStep);

        bStepOver.setText("Step Over (F10)");
        bStepOver.setToolTipText("Step over subroutine calls");
        jPanel2.add(bStepOver);

        jPanel1.add(jPanel2, java.awt.BorderLayout.CENTER);

        lCycles.setForeground(new java.awt.Color(0, 0, 127));
        lCycles.setText("Cycles:");
        jPanel3.add(lCycles);

        lCycleCount.setText("0");
        lCycleCount.setToolTipText("Double-click to reset");
        lCycleCount.addMouseListener(this);
        jPanel3.add(lCycleCount);

        jPanel1.add(jPanel3, java.awt.BorderLayout.EAST);

        getContentPane().add(jPanel1, java.awt.BorderLayout.PAGE_END);

        eRegisters.setFocusable(false);
        eRegisters.setPreferredSize(new java.awt.Dimension(180, 200));
        eRegisters.setLayout(null);
        getContentPane().add(eRegisters, java.awt.BorderLayout.LINE_END);

        jSplitPane1.setDividerLocation(200);
        jSplitPane1.setOrientation(javax.swing.JSplitPane.VERTICAL_SPLIT);
        jSplitPane1.setContinuousLayout(true);

        eDisassembler.setComponentPopupMenu(popupMenu);
        eDisassembler.addMouseListener(this);
        jSplitPane1.setTopComponent(eDisassembler);

        eMemory.setComponentPopupMenu(popupMenu);
        jScrollPane1.setViewportView(eMemory);

        jSplitPane1.setRightComponent(jScrollPane1);

        getContentPane().add(jSplitPane1, java.awt.BorderLayout.CENTER);

        pack();
    }

    // Code for dispatching events from components to event handlers.

    public void mouseClicked(java.awt.event.MouseEvent evt) {
        if (evt.getSource() == lCycleCount) {
            Debugger.this.lCycleCountMouseClicked(evt);
        } else if (evt.getSource() == eDisassembler) {
            Debugger.this.eDisassemblerMouseClicked(evt);
        }
    }

    public void mouseEntered(java.awt.event.MouseEvent evt) {}

    public void mouseExited(java.awt.event.MouseEvent evt) {}

    public void mousePressed(java.awt.event.MouseEvent evt) {}

    public void mouseReleased(
            java.awt.event.MouseEvent evt) {} // </editor-fold>//GEN-END:initComponents

    private void eDisassemblerMouseClicked(
            java.awt.event.MouseEvent e) { // GEN-FIRST:event_eDisassemblerMouseClicked
        if (e.getClickCount() == 2 && computer != null) {
            int addr = eDisassembler.getAddress(e.getY());
            if (addr != -1) {
                computer.setRunToAddress(addr);
                computer.start();
            }
        }
    } // GEN-LAST:event_eDisassemblerMouseClicked

    private void lCycleCountMouseClicked(
            java.awt.event.MouseEvent e) { // GEN-FIRST:event_lCycleCountMouseClicked
        if (e.getClickCount() == 2 && computer != null) {
            startCycles = computer.getProcessor().getCycles();
            lCycleCount.setText("0");
        }
    } // GEN-LAST:event_lCycleCountMouseClicked

    // Variables declaration - do not modify//GEN-BEGIN:variables
    protected javax.swing.JButton bRun;
    protected jemu.ui.EButton bStep;
    protected jemu.ui.EButton bStepOver;
    protected javax.swing.JButton bStop;
    protected jemu.ui.EDisassembler eDisassembler;
    protected jemu.ui.EMemory eMemory;
    protected jemu.ui.ERegisters eRegisters;
    protected javax.swing.JPanel jPanel1;
    protected javax.swing.JPanel jPanel2;
    protected javax.swing.JPanel jPanel3;
    protected javax.swing.JScrollPane jScrollPane1;
    protected javax.swing.JPopupMenu.Separator jSeparator1;
    protected javax.swing.JSplitPane jSplitPane1;
    protected javax.swing.JLabel lCycleCount;
    protected javax.swing.JLabel lCycles;
    protected javax.swing.JMenuItem mDeleteAllBreakpoints;
    protected javax.swing.JMenuItem mGoto;
    protected javax.swing.JMenuItem mSave;
    protected javax.swing.JMenuItem mToggleBreakpoint;
    protected javax.swing.JPopupMenu popupMenu;
    // End of variables declaration//GEN-END:variables

}
