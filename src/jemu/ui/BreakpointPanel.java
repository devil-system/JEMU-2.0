/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the user-interface panel (Breakpoint Panel).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.awt.*;
import java.awt.event.*;
import javax.swing.*;
import javax.swing.table.*;
import jemu.core.breakpoint.*;
import jemu.core.device.*;
import jemu.core.cpu.*;

/** Panel zur Anzeige und Verwaltung von Breakpoints */
public class BreakpointPanel extends JPanel {

    private Computer computer;
    private JTable table;
    private BreakpointTableModel model;
    private JButton btnDelete;
    private JButton btnDeleteAll;
    private JButton btnGoto;
    private JButton btnEdit;

    private ActionListener actionListener;

    public BreakpointPanel() {
        setLayout(new BorderLayout());

        // Tabellen-Model
        model = new BreakpointTableModel();
        table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);

        // Spaltenbreiten
        TableColumnModel colModel = table.getColumnModel();
        colModel.getColumn(0).setPreferredWidth(30); // Enabled
        colModel.getColumn(1).setPreferredWidth(70); // Address
        colModel.getColumn(2).setPreferredWidth(100); // Condition

        // Doppelklick = Goto
        table.addMouseListener(
                new MouseAdapter() {
                    @Override
                    public void mouseClicked(MouseEvent e) {
                        if (e.getClickCount() == 2) {
                            fireActionEvent("goto");
                        }
                    }
                });

        JScrollPane scrollPane = new JScrollPane(table);
        scrollPane.setPreferredSize(new Dimension(200, 150));
        add(scrollPane, BorderLayout.CENTER);

        // Button-Panel
        JPanel buttonPanel = new JPanel(new GridLayout(2, 2, 2, 2));
        buttonPanel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));

        btnGoto = new JButton("Goto");
        btnGoto.setToolTipText("Jump to breakpoint address");
        btnGoto.addActionListener(e -> fireActionEvent("goto"));
        buttonPanel.add(btnGoto);

        btnEdit = new JButton("Edit");
        btnEdit.setToolTipText("Edit condition");
        btnEdit.addActionListener(e -> editCondition());
        buttonPanel.add(btnEdit);

        btnDelete = new JButton("Delete");
        btnDelete.setToolTipText("Delete selected breakpoint");
        btnDelete.addActionListener(e -> fireActionEvent("delete"));
        buttonPanel.add(btnDelete);

        btnDeleteAll = new JButton("Delete All");
        btnDeleteAll.setToolTipText("Delete all breakpoints");
        btnDeleteAll.addActionListener(e -> fireActionEvent("deleteAll"));
        buttonPanel.add(btnDeleteAll);

        add(buttonPanel, BorderLayout.SOUTH);

        // Info-Label
        JLabel infoLabel = new JLabel("F9 = Toggle, Double-click = Goto");
        infoLabel.setFont(infoLabel.getFont().deriveFont(10f));
        infoLabel.setForeground(Color.GRAY);
        infoLabel.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        add(infoLabel, BorderLayout.NORTH);
    }

    public void setComputer(Computer computer) {
        this.computer = computer;
        refresh();
    }

    public void refresh() {
        Breakpoint[] bps = null;
        if (computer != null && computer.getProcessor() != null) {
            bps = computer.getProcessor().getBreakpoints();
        }
        model.setBreakpoints(bps != null ? bps : new Breakpoint[0]);
        updateButtons();
    }

    protected void updateButtons() {
        boolean hasSelection = table.getSelectedRow() >= 0;
        boolean hasBreakpoints = model.getRowCount() > 0;

        btnGoto.setEnabled(hasSelection);
        btnEdit.setEnabled(hasSelection);
        btnDelete.setEnabled(hasSelection);
        btnDeleteAll.setEnabled(hasBreakpoints);
    }

    public Breakpoint getSelectedBreakpoint() {
        int row = table.getSelectedRow();
        return row >= 0 ? model.getBreakpoint(row) : null;
    }

    public int getSelectedAddress() {
        Breakpoint bp = getSelectedBreakpoint();
        return bp != null ? bp.address : -1;
    }

    private void editCondition() {
        Breakpoint bp = getSelectedBreakpoint();
        if (bp != null) {
            String currentCondition = bp.condition != null ? bp.condition : "";

            String condition =
                    (String)
                            JOptionPane.showInputDialog(
                                    this,
                                    "Enter condition (leave empty for unconditional):\n"
                                            + "Examples: A==42, (HL)>100, BC!=0",
                                    "Edit Breakpoint Condition",
                                    JOptionPane.PLAIN_MESSAGE,
                                    null,
                                    null,
                                    currentCondition);

            if (condition != null) {
                try {
                    bp.setCondition(condition.trim().isEmpty() ? null : condition.trim());
                    refresh();
                } catch (Exception ex) {
                    JOptionPane.showMessageDialog(
                            this,
                            "Invalid condition: " + ex.getMessage(),
                            "Error",
                            JOptionPane.ERROR_MESSAGE);
                }
            }
        }
    }

    public void addActionListener(ActionListener l) {
        actionListener = AWTEventMulticaster.add(actionListener, l);
    }

    public void removeActionListener(ActionListener l) {
        actionListener = AWTEventMulticaster.remove(actionListener, l);
    }

    private void fireActionEvent(String command) {
        if (actionListener != null) {
            actionListener.actionPerformed(
                    new ActionEvent(this, ActionEvent.ACTION_PERFORMED, command));
        }
    }

    /** Table Model für Breakpoints */
    private static class BreakpointTableModel extends AbstractTableModel {

        private Breakpoint[] breakpoints = new Breakpoint[0];
        private final String[] columnNames = {"", "Address", "Condition"};

        public void setBreakpoints(Breakpoint[] bps) {
            this.breakpoints = bps != null ? bps : new Breakpoint[0];
            fireTableDataChanged();
        }

        public Breakpoint getBreakpoint(int row) {
            return (row >= 0 && row < breakpoints.length) ? breakpoints[row] : null;
        }

        @Override
        public int getRowCount() {
            return breakpoints.length;
        }

        @Override
        public int getColumnCount() {
            return 3;
        }

        @Override
        public String getColumnName(int column) {
            return columnNames[column];
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return column == 0 ? Boolean.class : String.class;
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column == 0; // Nur Enabled-Checkbox editierbar
        }

        @Override
        public Object getValueAt(int row, int col) {
            if (row < 0 || row >= breakpoints.length) {
                return null;
            }

            Breakpoint bp = breakpoints[row];
            switch (col) {
                case 0:
                    return Boolean.TRUE; // TODO: Enabled-State implementieren
                case 1:
                    return String.format("$%04X", bp.address);
                case 2:
                    return bp.condition != null ? bp.condition : "";
                default:
                    return "";
            }
        }

        @Override
        public void setValueAt(Object value, int row, int col) {
            if (col == 0 && row >= 0 && row < breakpoints.length) {
                // TODO: Enabled-State toggle implementieren
                fireTableCellUpdated(row, col);
            }
        }
    }
}
