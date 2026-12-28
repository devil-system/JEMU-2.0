/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Select external system/expansion ROMs without renaming or copying firmware.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import jemu.core.device.*;
import jemu.util.*;

/** Select external system/expansion ROMs without renaming or copying firmware. */
final class RomSelectorDialog extends JDialog {
    private final EmulatorMenuHost host;
    private final String model;
    private final List<RomOverrides.Slot> slots;
    private final Map<String, String> selected;
    private final RomProfiles.State profiles;
    private final JComboBox<RomProfiles.Profile> profileChoice =
            new JComboBox<RomProfiles.Profile>();
    private final JButton deleteProfile = new JButton("Delete...");
    private boolean updatingProfiles;
    private final Table data = new Table();
    private final JTable table = new JTable(data);
    private final JLabel details = new JLabel(" ");
    private final JButton choose = new JButton("Choose ROM..."),
            reset = new JButton("Reset selected to default");

    static String model(EmulatorMenuHost host) {
        Computer c = host.getComputer();
        return c == null ? Settings.get("COMPUTER", Computer.DEFAULT_COMPUTER) : c.getName();
    }

    static void show(EmulatorMenuHost host) {
        RomSelectorDialog d = new RomSelectorDialog(host);
        d.setLocationRelativeTo(host.menuComponent());
        d.setVisible(true);
    }

    RomSelectorDialog(EmulatorMenuHost host) {
        super(
                SwingUtilities.getWindowAncestor(host.menuComponent()),
                "System and expansion ROMs",
                ModalityType.DOCUMENT_MODAL);
        this.host = host;
        model = model(host);
        profiles = RomProfiles.load(model);
        Set<String> extra = new LinkedHashSet<String>();
        for (RomProfiles.Profile profile : profiles.profiles())
            extra.addAll(profile.paths.keySet());
        slots = RomOverrides.slots(model, extra);
        selected = new LinkedHashMap<String, String>(profiles.active().paths);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        JPanel content = new JPanel(new BorderLayout(8, 10));
        content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        setContentPane(content);
        String title = model;
        for (ComputerDescriptor d : Computer.COMPUTERS)
            if (d.key.equalsIgnoreCase(model)) {
                title = d.brand + " " + d.name + " (" + model + ")";
                break;
            }
        JPanel heading = new JPanel(new BorderLayout(0, 8));
        heading.add(
                new JLabel(
                        "<html><b>"
                                + escape(title)
                                + "</b><br>System and expansion firmware only. Selected files stay in their original folders.</html>"),
                BorderLayout.NORTH);
        JPanel profileBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        profileBar.add(new JLabel("ROM profile:"));
        profileChoice.setName("ROM profile choice");
        profileChoice.setPreferredSize(new Dimension(245, 26));
        profileChoice.setRenderer(
                new DefaultListCellRenderer() {
                    @Override
                    public Component getListCellRendererComponent(
                            JList<?> list,
                            Object value,
                            int index,
                            boolean selected,
                            boolean focus) {
                        JLabel label =
                                (JLabel)
                                        super.getListCellRendererComponent(
                                                list, value, index, selected, focus);
                        label.putClientProperty("html.disable", true);
                        return label;
                    }
                });
        profileBar.add(profileChoice);
        JButton newProfile = new JButton("New..."),
                duplicateProfile = new JButton("Duplicate..."),
                renameProfile = new JButton("Rename...");
        newProfile.setName("ROM profile new");
        duplicateProfile.setName("ROM profile duplicate");
        renameProfile.setName("ROM profile rename");
        deleteProfile.setName("ROM profile delete");
        profileBar.add(newProfile);
        profileBar.add(duplicateProfile);
        profileBar.add(renameProfile);
        profileBar.add(deleteProfile);
        heading.add(profileBar, BorderLayout.CENTER);
        content.add(heading, BorderLayout.NORTH);
        profileChoice.addActionListener(
                e -> {
                    if (!updatingProfiles) {
                        RomProfiles.Profile profile =
                                (RomProfiles.Profile) profileChoice.getSelectedItem();
                        if (profile != null && !profile.id.equals(profiles.active().id)) {
                            stashProfile();
                            profiles.select(profile.id);
                            selected.clear();
                            selected.putAll(profile.paths);
                            refresh();
                        }
                    }
                });
        newProfile.addActionListener(e -> createProfile(false));
        duplicateProfile.addActionListener(e -> createProfile(true));
        renameProfile.addActionListener(e -> renameProfile());
        deleteProfile.addActionListener(e -> deleteProfile());
        table.setName("ROM slots");
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setRowHeight(24);
        table.setAutoCreateRowSorter(false);
        table.getColumnModel().getColumn(0).setPreferredWidth(130);
        table.getColumnModel().getColumn(1).setPreferredWidth(290);
        table.getColumnModel().getColumn(2).setPreferredWidth(300);
        table.getColumnModel().getColumn(3).setPreferredWidth(150);
        table.setDefaultRenderer(
                Object.class,
                new javax.swing.table.DefaultTableCellRenderer() {
                    @Override
                    public Component getTableCellRendererComponent(
                            JTable t,
                            Object value,
                            boolean chosen,
                            boolean focus,
                            int row,
                            int col) {
                        JLabel c =
                                (JLabel)
                                        super.getTableCellRendererComponent(
                                                t, value, chosen, focus, row, col);
                        c.setToolTipText(value == null ? null : value.toString());
                        return c;
                    }
                });
        JScrollPane scroll = new JScrollPane(table);
        scroll.setPreferredSize(
                new Dimension(810, Math.min(420, Math.max(150, slots.size() * 24 + 26))));
        content.add(scroll, BorderLayout.CENTER);
        JPanel bottom = new JPanel(new BorderLayout(0, 8));
        String note =
                RomOverrides.isCpc(model)
                        ? "<html>CPC banks use raw 16 KB ROMs. Explicit slots take priority; slot 5 is normally speech, slot 6 M4/CPCDOS.<br>On Plus, Lower/Upper 0/7 replace pages of the system cartridge in memory.</html>"
                        : "<html>Some entries are optional or revision alternatives; the selected hardware decides which are loaded.<br>Encrypted Cloanto ROMs require rom.key beside the selected ROM.</html>";
        JPanel info = new JPanel(new BorderLayout(0, 6));
        info.add(new JLabel(note), BorderLayout.NORTH);
        JPanel detailPanel = new JPanel(new BorderLayout(0, 4));
        detailPanel.add(details, BorderLayout.NORTH);
        detailPanel.add(
                new JLabel(
                        "Profile changes are staged until Save. Switching keeps edits; Cancel discards all changes."),
                BorderLayout.SOUTH);
        info.add(detailPanel, BorderLayout.SOUTH);
        bottom.add(info, BorderLayout.NORTH);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton defaults = new JButton("Reset current profile to defaults");
        defaults.setName("ROM reset all");
        reset.setName("ROM reset selected");
        choose.setName("ROM choose");
        actions.add(choose);
        actions.add(reset);
        actions.add(defaults);
        bottom.add(actions, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton cancel = new JButton("Cancel"),
                later = new JButton("Save for next start"),
                restart = new JButton("Save & restart");
        cancel.setName("ROM cancel");
        later.setName("ROM save later");
        restart.setName("ROM save restart");
        buttons.add(cancel);
        buttons.add(later);
        buttons.add(restart);
        bottom.add(buttons, BorderLayout.SOUTH);
        content.add(bottom, BorderLayout.SOUTH);
        choose.addActionListener(e -> choose());
        reset.addActionListener(
                e -> {
                    int row = table.getSelectedRow();
                    if (row >= 0) {
                        selected.remove(slots.get(row).id);
                        refresh();
                    }
                });
        defaults.addActionListener(
                e -> {
                    selected.clear();
                    refresh();
                });
        cancel.addActionListener(e -> dispose());
        later.addActionListener(e -> save(false));
        restart.addActionListener(e -> save(true));
        table.getSelectionModel().addListSelectionListener(e -> selection());
        getRootPane()
                .registerKeyboardAction(
                        e -> dispose(),
                        KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                        JComponent.WHEN_IN_FOCUSED_WINDOW);
        refreshProfiles();
        if (!slots.isEmpty()) table.setRowSelectionInterval(0, 0);
        selection();
        ToolTheme.apply(this);
        if (ToolTheme.isDark())
            table.getTableHeader()
                    .setDefaultRenderer(
                            new javax.swing.table.DefaultTableCellRenderer() {
                                @Override
                                public Component getTableCellRendererComponent(
                                        JTable t,
                                        Object value,
                                        boolean selected,
                                        boolean focus,
                                        int row,
                                        int col) {
                                    JLabel label =
                                            (JLabel)
                                                    super.getTableCellRendererComponent(
                                                            t, value, false, false, row, col);
                                    label.setOpaque(true);
                                    label.setBackground(ToolTheme.CONTROL);
                                    label.setForeground(ToolTheme.TEXT);
                                    label.setBorder(
                                            BorderFactory.createCompoundBorder(
                                                    BorderFactory.createMatteBorder(
                                                            0, 0, 1, 1, ToolTheme.LINE),
                                                    BorderFactory.createEmptyBorder(3, 5, 3, 5)));
                                    return label;
                                }
                            });
        pack();
        setMinimumSize(new Dimension(690, 350));
    }

    private void stashProfile() {
        profiles.active().paths.clear();
        profiles.active().paths.putAll(selected);
    }

    private void refreshProfiles() {
        updatingProfiles = true;
        try {
            profileChoice.removeAllItems();
            for (RomProfiles.Profile profile : profiles.profiles()) profileChoice.addItem(profile);
            profileChoice.setSelectedItem(profiles.active());
            deleteProfile.setEnabled(profiles.profiles().size() > 1);
        } finally {
            updatingProfiles = false;
        }
        selected.clear();
        selected.putAll(profiles.active().paths);
        refresh();
    }

    private String suggestName(String base) {
        String name = base;
        int n = 2;
        while (true) {
            boolean found = false;
            for (RomProfiles.Profile profile : profiles.profiles())
                if (profile.name().equalsIgnoreCase(name)) {
                    found = true;
                    break;
                }
            if (!found) return name;
            name = base + " " + n++;
        }
    }

    private void createProfile(boolean duplicate) {
        String name =
                (String)
                        JOptionPane.showInputDialog(
                                this,
                                duplicate
                                        ? "Name for the profile copy:"
                                        : "Name for the new ROM profile:",
                                duplicate ? "Duplicate ROM profile" : "New ROM profile",
                                JOptionPane.PLAIN_MESSAGE,
                                null,
                                null,
                                suggestName(
                                        duplicate
                                                ? profiles.active().name() + " copy"
                                                : "New profile"));
        if (name == null) return;
        try {
            stashProfile();
            profiles.create(name, duplicate ? selected : Collections.<String, String>emptyMap());
            refreshProfiles();
        } catch (IllegalArgumentException ex) {
            profileError(ex);
        }
    }

    private void renameProfile() {
        String name =
                (String)
                        JOptionPane.showInputDialog(
                                this,
                                "New profile name:",
                                "Rename ROM profile",
                                JOptionPane.PLAIN_MESSAGE,
                                null,
                                null,
                                profiles.active().name());
        if (name == null) return;
        try {
            stashProfile();
            profiles.rename(profiles.active().id, name);
            refreshProfiles();
        } catch (IllegalArgumentException ex) {
            profileError(ex);
        }
    }

    private void deleteProfile() {
        if (profiles.profiles().size() < 2) return;
        if (JOptionPane.showConfirmDialog(
                        this,
                        "Delete profile \""
                                + profiles.active().name()
                                + "\"?\nROM files will remain untouched.",
                        "Delete ROM profile",
                        JOptionPane.YES_NO_OPTION)
                != JOptionPane.YES_OPTION) return;
        stashProfile();
        profiles.remove(profiles.active().id);
        refreshProfiles();
    }

    private void profileError(Exception error) {
        JOptionPane.showMessageDialog(
                this, error.getMessage(), "ROM profile", JOptionPane.ERROR_MESSAGE);
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void refresh() {
        int row = table.getSelectedRow();
        data.fireTableDataChanged();
        if (row >= 0 && row < slots.size()) table.setRowSelectionInterval(row, row);
        selection();
    }

    private void selection() {
        int row = table.getSelectedRow();
        choose.setEnabled(row >= 0);
        reset.setEnabled(row >= 0 && selected.containsKey(slots.get(row).id));
        details.setText(
                row < 0
                        ? " "
                        : slots.get(row).exactSize > 0
                                ? "Selected bank: " + slots.get(row).exactSize + " bytes"
                                : "Default lookup: " + slots.get(row).defaultPath);
    }

    private void choose() {
        int row = table.getSelectedRow();
        if (row < 0) return;
        RomOverrides.Slot slot = slots.get(row);
        String current = selected.get(slot.id);
        File initial = current == null ? RomFiles.defaultFile(slot.defaultPath) : new File(current);
        JFileChooser chooser =
                new JFileChooser(
                        initial == null
                                ? RomFiles.applicationDirectory()
                                : initial.getParentFile());
        chooser.setDialogTitle("Choose " + slot.label);
        if (initial != null && initial.isFile()) chooser.setSelectedFile(initial);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            String path = chooser.getSelectedFile().getCanonicalPath();
            Map<String, String> test = new HashMap<String, String>();
            test.put(slot.id, path);
            RomOverrides.validate(test);
            selected.put(slot.id, path);
            refresh();
            table.setRowSelectionInterval(row, row);
        } catch (IOException error) {
            JOptionPane.showMessageDialog(
                    this,
                    error.getMessage(),
                    "ROM could not be selected",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    private void save(boolean restart) {
        try {
            RomOverrides.validate(selected);
            stashProfile();
            RomProfiles.save(model, profiles);
            if (restart) {
                Computer c = host.getComputer();
                boolean run = c == null || c.isRunning();
                host.reloadComputer(model, run);
                host.refreshDriveIndicators();
            }
            dispose();
            host.focusDisplay();
        } catch (Exception error) {
            JOptionPane.showMessageDialog(
                    this, error.getMessage(), "ROM selection", JOptionPane.ERROR_MESSAGE);
        }
    }

    private final class Table extends AbstractTableModel {
        public int getRowCount() {
            return slots == null ? 0 : slots.size();
        }

        public int getColumnCount() {
            return 4;
        }

        public String getColumnName(int col) {
            return new String[] {"ROM / slot", "Default", "Selected file", "Status"}[col];
        }

        public Object getValueAt(int row, int col) {
            RomOverrides.Slot slot = slots.get(row);
            String custom = selected.get(slot.id);
            if (col == 0) return slot.label;
            if (col == 1) return slot.defaultPath;
            if (col == 2) return custom == null ? "Default" : custom;
            boolean resource = slot.id.startsWith("system/");
            boolean requested = resource && RomOverrides.requested(model, slot.defaultPath);
            if (custom != null) {
                File f = new File(custom);
                return !f.isFile()
                        ? "Selected file missing"
                        : resource && !requested
                                ? "Custom; not requested yet"
                                : "Custom: " + f.length() + " bytes";
            }
            if (slot.defaultPath.startsWith("system/")) {
                File f = RomFiles.defaultFile(slot.defaultPath);
                return resource && !requested
                        ? "Not requested yet"
                        : f == null
                                ? "Default / not installed"
                                : "Default: " + f.length() + " bytes";
            }
            return "Automatic";
        }

        @Override
        public boolean isCellEditable(int row, int col) {
            return false;
        }
    }
}
