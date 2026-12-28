/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the user-interface panel (Retro Breakpoint Panel).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import java.awt.*;
import java.awt.event.*;
import javax.swing.*;
import javax.swing.table.*;
import javax.swing.border.*;
import jemu.core.breakpoint.*;
import jemu.core.device.*;
import jemu.core.cpu.*;

/** Retro-styled Panel zur Anzeige und Verwaltung von Breakpoints */
public class RetroBreakpointPanel extends JPanel {

    // Colors
    private final Color BG_DARK = DebuggerPalette.color(0x1E1E1E);
    private final Color BG_PANEL = DebuggerPalette.color(0x252526);
    private final Color BG_TABLE = DebuggerPalette.color(0x1E1E1E);
    private final Color BG_HEADER = DebuggerPalette.color(0x2D2D30);
    private final Color BG_ROW_ALT = DebuggerPalette.color(0x2A2A2E);
    private final Color BG_SELECTION = DebuggerPalette.color(0x264F78);
    private final Color BORDER_COLOR = DebuggerPalette.color(0x3F3F46);
    private final Color TEXT = DebuggerPalette.color(0xD4D4D4);
    private final Color TEXT_DIM = DebuggerPalette.color(0x808080);
    private final Color TEXT_BRIGHT = DebuggerPalette.color(0xFFFFFF);
    private final Color ACCENT = DebuggerPalette.color(0x4A90D9);
    private final Color RED = DebuggerPalette.color(0xF44747);
    private final Color GREEN = DebuggerPalette.color(0x6A9955);
    private final Color YELLOW = DebuggerPalette.color(0xDCDCAA);
    private final Color ADDRESS_COLOR = DebuggerPalette.color(0xB5CEA8);

    private Computer computer;
    private JTable table;
    private BreakpointTableModel model;
    private RetroSmallButton btnDelete;
    private RetroSmallButton btnDeleteAll;
    private RetroSmallButton btnGoto;
    private RetroSmallButton btnAdd;
    private JLabel lblCount;

    private ActionListener actionListener;

    public RetroBreakpointPanel() {
        setLayout(new BorderLayout(0, 0));
        setBackground(BG_PANEL);
        setBorder(BorderFactory.createEmptyBorder());

        // Header Panel
        JPanel headerPanel = createHeaderPanel();
        add(headerPanel, BorderLayout.NORTH);

        // Tabellen-Model
        model = new BreakpointTableModel();
        table = new JTable(model);
        styleTable();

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

        // Selection Listener
        table.getSelectionModel().addListSelectionListener(e -> updateButtons());

        JScrollPane scrollPane = new JScrollPane(table);
        scrollPane.setBackground(BG_DARK);
        scrollPane.getViewport().setBackground(BG_DARK);
        scrollPane.setBorder(BorderFactory.createMatteBorder(1, 0, 1, 0, BORDER_COLOR));
        styleScrollPane(scrollPane);
        add(scrollPane, BorderLayout.CENTER);

        // Button-Panel
        JPanel buttonPanel = createButtonPanel();
        add(buttonPanel, BorderLayout.SOUTH);
    }

    private JPanel createHeaderPanel() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(BG_HEADER);
        panel.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(0, 0, 1, 0, BORDER_COLOR),
                        BorderFactory.createEmptyBorder(6, 8, 6, 8)));

        JLabel titleLabel = new JLabel("BREAKPOINTS");
        titleLabel.setFont(new Font("Consolas", Font.BOLD, 11));
        titleLabel.setForeground(TEXT_DIM);
        panel.add(titleLabel, BorderLayout.WEST);

        lblCount = new JLabel("0");
        lblCount.setFont(new Font("Consolas", Font.BOLD, 11));
        lblCount.setForeground(ACCENT);
        panel.add(lblCount, BorderLayout.EAST);

        return panel;
    }

    private JPanel createButtonPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.X_AXIS));
        panel.setBackground(BG_PANEL);
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));

        // \u271A = ? (Plus)
        btnAdd = new RetroSmallButton("Add", ACCENT);
        btnAdd.setToolTipText("Add breakpoint at address");
        btnAdd.addActionListener(e -> addBreakpoint());
        panel.add(btnAdd);

        panel.add(Box.createHorizontalStrut(4));

        // \u21E8 = ? (Goto)
        btnGoto = new RetroSmallButton("Goto", GREEN);
        btnGoto.setToolTipText("Jump to breakpoint address (Double-click)");
        btnGoto.addActionListener(e -> fireActionEvent("goto"));
        panel.add(btnGoto);

        panel.add(Box.createHorizontalStrut(4));

        // \u2715 = ? (Delete)
        btnDelete = new RetroSmallButton("Del", RED);
        btnDelete.setToolTipText("Delete selected breakpoint");
        btnDelete.addActionListener(e -> fireActionEvent("delete"));
        panel.add(btnDelete);

        panel.add(Box.createHorizontalGlue());

        // \u2716 = ? (Delete All)
        btnDeleteAll = new RetroSmallButton("Clear All", TEXT_DIM);
        btnDeleteAll.setToolTipText("Delete all breakpoints");
        btnDeleteAll.addActionListener(e -> fireActionEvent("deleteAll"));
        panel.add(btnDeleteAll);

        return panel;
    }

    private void styleTable() {
        table.setBackground(BG_TABLE);
        table.setForeground(TEXT);
        table.setSelectionBackground(BG_SELECTION);
        table.setSelectionForeground(TEXT_BRIGHT);
        table.setGridColor(BORDER_COLOR);
        table.setShowHorizontalLines(true);
        table.setShowVerticalLines(false);
        table.setRowHeight(24);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.setFont(new Font("Consolas", Font.PLAIN, 12));
        table.setBorder(null);

        // Header Styling
        JTableHeader header = table.getTableHeader();
        header.setBackground(BG_HEADER);
        header.setForeground(TEXT_DIM);
        header.setFont(new Font("Consolas", Font.BOLD, 10));
        header.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, BORDER_COLOR));
        header.setReorderingAllowed(false);

        // Custom Header Renderer
        header.setDefaultRenderer(
                new DefaultTableCellRenderer() {
                    @Override
                    public Component getTableCellRendererComponent(
                            JTable table,
                            Object value,
                            boolean isSelected,
                            boolean hasFocus,
                            int row,
                            int column) {
                        JLabel label =
                                (JLabel)
                                        super.getTableCellRendererComponent(
                                                table, value, isSelected, hasFocus, row, column);
                        label.setBackground(BG_HEADER);
                        label.setForeground(TEXT_DIM);
                        label.setFont(new Font("Consolas", Font.BOLD, 10));
                        label.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
                        label.setHorizontalAlignment(column == 0 ? CENTER : LEFT);
                        return label;
                    }
                });

        // Custom Cell Renderer
        table.setDefaultRenderer(Object.class, new BreakpointCellRenderer());
        table.setDefaultRenderer(Boolean.class, new BreakpointCheckboxRenderer());

        // Spaltenbreiten
        TableColumnModel colModel = table.getColumnModel();
        colModel.getColumn(0).setPreferredWidth(30);
        colModel.getColumn(0).setMaxWidth(30);
        colModel.getColumn(1).setPreferredWidth(70);
        colModel.getColumn(2).setPreferredWidth(100);
    }

    private void styleScrollPane(JScrollPane scrollPane) {
        JScrollBar vbar = scrollPane.getVerticalScrollBar();
        vbar.setBackground(BG_DARK);
        vbar.setUI(new RetroScrollBarUI());

        JScrollBar hbar = scrollPane.getHorizontalScrollBar();
        hbar.setBackground(BG_DARK);
        hbar.setUI(new RetroScrollBarUI());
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

        // Nur User-Breakpoints anzeigen
        if (bps != null) {
            java.util.List<Breakpoint> userBps = new java.util.ArrayList<>();
            for (Breakpoint bp : bps) {
                if ((bp.type & Breakpoint.USER) != 0) {
                    userBps.add(bp);
                }
            }
            bps = userBps.toArray(new Breakpoint[0]);
        }

        model.setBreakpoints(bps != null ? bps : new Breakpoint[0]);
        lblCount.setText(String.valueOf(model.getRowCount()));
        updateButtons();
    }

    protected void updateButtons() {
        boolean hasSelection = table.getSelectedRow() >= 0;
        boolean hasBreakpoints = model.getRowCount() > 0;

        btnGoto.setEnabled(hasSelection);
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

    private void addBreakpoint() {
        if (computer == null || computer.getProcessor() == null) {
            return;
        }

        JTextField field = new JTextField(8);
        field.setFont(new Font("Consolas", Font.PLAIN, 14));
        field.setText("$");

        // Style the dialog
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.add(new JLabel("Enter address:"), BorderLayout.NORTH);
        panel.add(field, BorderLayout.CENTER);

        int result =
                JOptionPane.showConfirmDialog(
                        this,
                        panel,
                        "Add Breakpoint",
                        JOptionPane.OK_CANCEL_OPTION,
                        JOptionPane.PLAIN_MESSAGE);

        if (result == JOptionPane.OK_OPTION) {
            String address = field.getText().trim();
            if (address.isEmpty()) return;

            try {
                int addr;
                char c = address.charAt(0);
                if (c == '#' || c == '&' || c == '$') {
                    addr = Integer.parseInt(address.substring(1), 16);
                } else {
                    addr = Integer.parseInt(address);
                }

                // Breakpoint hinzufügen
                Breakpoint bp = new Breakpoint(computer, addr, Breakpoint.USER);
                computer.getProcessor().addBreakpoint(bp);
                refresh();
                fireActionEvent("added");

            } catch (NumberFormatException e) {
                JOptionPane.showMessageDialog(
                        this, "Invalid address format", "Error", JOptionPane.ERROR_MESSAGE);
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

    // ==================== Custom Renderers ====================

    /** Cell Renderer für Breakpoint-Tabelle */
    private class BreakpointCellRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(
                JTable table,
                Object value,
                boolean isSelected,
                boolean hasFocus,
                int row,
                int column) {

            JLabel label =
                    (JLabel)
                            super.getTableCellRendererComponent(
                                    table, value, isSelected, hasFocus, row, column);

            // Alternating Row Colors
            if (!isSelected) {
                label.setBackground(row % 2 == 0 ? BG_TABLE : BG_ROW_ALT);
            } else {
                label.setBackground(BG_SELECTION);
            }

            label.setForeground(isSelected ? TEXT_BRIGHT : TEXT);
            label.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
            label.setFont(new Font("Consolas", Font.PLAIN, 12));

            // Address Column special color
            if (column == 1) {
                label.setForeground(isSelected ? TEXT_BRIGHT : ADDRESS_COLOR);
            }

            // Condition Column
            if (column == 2 && value != null && !value.toString().isEmpty()) {
                label.setForeground(isSelected ? TEXT_BRIGHT : YELLOW);
            }

            return label;
        }
    }

    /** Checkbox Renderer für Enabled-Spalte */
    private class BreakpointCheckboxRenderer extends JPanel implements TableCellRenderer {
        private final JPanel indicator;

        public BreakpointCheckboxRenderer() {
            setLayout(new GridBagLayout());
            setOpaque(true);

            indicator =
                    new JPanel() {
                        @Override
                        protected void paintComponent(Graphics g) {
                            Graphics2D g2 = (Graphics2D) g.create();
                            g2.setRenderingHint(
                                    RenderingHints.KEY_ANTIALIASING,
                                    RenderingHints.VALUE_ANTIALIAS_ON);

                            int size = Math.min(getWidth(), getHeight()) - 4;
                            int x = (getWidth() - size) / 2;
                            int y = (getHeight() - size) / 2;

                            // Glow
                            g2.setColor(new Color(RED.getRed(), RED.getGreen(), RED.getBlue(), 40));
                            g2.fillOval(x - 2, y - 2, size + 4, size + 4);

                            // Breakpoint dot
                            GradientPaint gp =
                                    new GradientPaint(
                                            x,
                                            y,
                                            new Color(0xFF4444),
                                            x,
                                            y + size,
                                            new Color(0xCC0000));
                            g2.setPaint(gp);
                            g2.fillOval(x, y, size, size);

                            // Highlight
                            g2.setColor(new Color(255, 255, 255, 60));
                            g2.fillOval(x + 2, y + 1, size / 3, size / 3);

                            g2.dispose();
                        }
                    };
            indicator.setOpaque(false);
            indicator.setPreferredSize(new Dimension(16, 16));
            add(indicator);
        }

        @Override
        public Component getTableCellRendererComponent(
                JTable table,
                Object value,
                boolean isSelected,
                boolean hasFocus,
                int row,
                int column) {
            setBackground(isSelected ? BG_SELECTION : (row % 2 == 0 ? BG_TABLE : BG_ROW_ALT));
            return this;
        }
    }

    // ==================== Table Model ====================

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
            return false;
        }

        @Override
        public Object getValueAt(int row, int col) {
            if (row < 0 || row >= breakpoints.length) {
                return null;
            }

            Breakpoint bp = breakpoints[row];
            switch (col) {
                case 0:
                    return Boolean.TRUE;
                case 1:
                    return String.format("$%04X", bp.address & 0xFFFF);
                case 2:
                    return bp.condition != null ? bp.condition : "";
                default:
                    return "";
            }
        }
    }
}
