/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      A separate terminal-inspired front end; emulation and menu actions are shared.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_terminal;

import java.awt.*;
import java.awt.event.*;
import javax.swing.*;
import javax.swing.border.*;
import jemu.ui.JEMUMenuBar;
import jemu.ui_retro.*;
import jemu.core.device.storage.floppy.Drive;

/** A separate terminal-inspired front end; emulation and menu actions are shared. */
public class TerminalJEMU extends RetroJEMU {
    private static final Color INK = new Color(0x081419),
            SHELL = new Color(0x101f26),
            LINE = new Color(0x304b51),
            CYAN = new Color(0x72dfcc),
            AMBER = new Color(0xf1c17b),
            TEXT = new Color(0xd6e4df),
            DIM = new Color(0x829c9e);
    private JLabel machineLabel;
    private JToggleButton crtControl, frameControl, sizeControl;
    private final java.util.Map<Drive, JLabel> driveBadges = new java.util.IdentityHashMap<>();

    private JLabel label(String text, Color color, int size) {
        JLabel result = new JLabel(text);
        result.setForeground(color);
        result.setFont(new Font("Monospaced", Font.PLAIN, size));
        return result;
    }

    private JPanel row() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        p.setOpaque(false);
        return p;
    }

    private <T extends AbstractButton> T button(T b) {
        b.setUI(new javax.swing.plaf.basic.BasicButtonUI());
        b.setFont(new Font("Monospaced", Font.BOLD, 12));
        b.setForeground(TEXT);
        b.setBackground(new Color(0x1b343c));
        b.setOpaque(true);
        b.setFocusPainted(false);
        b.setBorder(new CompoundBorder(new LineBorder(LINE), new EmptyBorder(8, 12, 8, 12)));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return b;
    }

    private JButton command(String text, Runnable action) {
        JButton b = button(new JButton(text));
        b.addActionListener(
                e -> {
                    action.run();
                    focusDisplay();
                });
        return b;
    }

    private JToggleButton toggle(
            String text, boolean selected, java.util.function.Consumer<Boolean> action) {
        JToggleButton b = button(new JToggleButton(text, selected));
        b.addActionListener(
                e -> {
                    action.accept(b.isSelected());
                    b.setForeground(b.isSelected() ? CYAN : TEXT);
                    focusDisplay();
                });
        b.setForeground(selected ? CYAN : TEXT);
        return b;
    }

    @Override
    protected JPanel createTopBar() {
        JPanel p = new JPanel(new BorderLayout(16, 0));
        p.setBackground(SHELL);
        p.setBorder(
                new CompoundBorder(
                        new MatteBorder(0, 0, 1, 0, LINE), new EmptyBorder(16, 18, 14, 18)));
        JPanel identity = new JPanel();
        identity.setOpaque(false);
        identity.setLayout(new BoxLayout(identity, BoxLayout.Y_AXIS));
        JLabel title = label("JEMU / TERMINAL", CYAN, 25);
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        identity.add(title);
        identity.add(Box.createVerticalStrut(5));
        identity.add(label("MULTI-SYSTEM EMULATION CONSOLE", DIM, 10));
        p.add(identity, BorderLayout.WEST);
        JPanel media = new JPanel();
        media.setOpaque(false);
        media.setLayout(new BoxLayout(media, BoxLayout.Y_AXIS));
        machineLabel = label("SYSTEM / READY", AMBER, 11);
        media.add(machineLabel);
        media.add(Box.createVerticalStrut(7));
        // Reuse the existing grouped program selector and loading behavior.
        menuBar = createMenuBar();
        RetroMenuBar programs = new RetroMenuBar();
        programs.setPreferredSize(new Dimension(210, 32));
        programs.setMinimumSize(new Dimension(210, 32));
        programs.setMaximumSize(new Dimension(210, 32));
        menuProgram.setText("SELECT PROGRAM...");
        menuProgram.setPreferredSize(new Dimension(206, 30));
        programs.add(menuProgram);
        media.add(programs);
        p.add(media, BorderLayout.EAST);
        return p;
    }

    @Override
    protected JPanel createBottomBar() {
        JPanel p = new JPanel(new BorderLayout(0, 12));
        p.setBackground(SHELL);
        p.setBorder(
                new CompoundBorder(
                        new MatteBorder(1, 0, 0, 0, LINE), new EmptyBorder(13, 10, 10, 10)));
        JPanel controls = row();
        controls.add(command("LOAD...", this::loadFileDialog));
        controls.add(
                command(
                        "RESET",
                        () ->
                                actionPerformed(
                                        new ActionEvent(
                                                bReset, ActionEvent.ACTION_PERFORMED, ""))));
        controls.add(
                command(
                        "SYNC",
                        () ->
                                actionPerformed(
                                        new ActionEvent(
                                                bResync, ActionEvent.ACTION_PERFORMED, ""))));
        controls.add(command("DEBUGGER", this::showDebugger));
        sizeControl =
                toggle(
                        "2X",
                        large,
                        value -> {
                            bDisplaySize.setSelected(value);
                            toggleDisplaySize();
                        });
        controls.add(sizeControl);
        crtControl = toggle("CRT", menuCrtSelected(), this::setMenuCrt);
        controls.add(crtControl);
        frameControl = toggle("SKIP", menuFrameskipSelected(), this::setMenuFrameskip);
        controls.add(frameControl);
        p.add(controls, BorderLayout.NORTH);
        JPanel status = new JPanel(new BorderLayout(12, 0));
        status.setOpaque(false);
        JPanel left = row();
        left.add(label("[ ONLINE ]", CYAN, 10));
        lblStatus.setFont(new Font("Monospaced", Font.PLAIN, 11));
        lblStatus.setForeground(TEXT);
        left.add(lblStatus);
        status.add(left, BorderLayout.WEST);
        JPanel right = row();
        lblFPS.setFont(new Font("Monospaced", Font.PLAIN, 10));
        lblFPS.setForeground(DIM);
        right.add(lblFPS);
        floppyPanel = row();
        right.add(floppyPanel);
        status.add(right, BorderLayout.EAST);
        p.add(status, BorderLayout.SOUTH);
        return p;
    }

    @Override
    public void start() {
        super.start();
        mainPanel.setBackground(SHELL);
        displayContainer.setBorder(new LineBorder(LINE));
        Container surround = displayContainer.getParent();
        if (surround instanceof JPanel) {
            surround.setBackground(INK);
            ((JPanel) surround).setBorder(new EmptyBorder(14, 16, 14, 16));
        }
        updateMachineLabel();
        updateFloppyLEDs();
    }

    @Override
    public void setComputer(String name, boolean start) throws Exception {
        super.setComputer(name, start);
        updateMachineLabel();
    }

    private void updateMachineLabel() {
        if (machineLabel != null && computer != null)
            machineLabel.setText(
                    "SYSTEM / " + computer.getSystem().toUpperCase(java.util.Locale.ROOT));
    }

    @Override
    protected void updateFloppyLEDs() {
        if (floppyPanel == null) return;
        floppyPanel.removeAll();
        driveBadges.clear();
        floppyPanel.add(label("I/O", DIM, 10));
        Drive[] drives = computer == null ? null : computer.getActivityDrives();
        if (drives != null)
            for (int i = 0; i < drives.length; i++) {
                Drive drive = drives[i];
                if (drive == null) continue;
                String name = drive.getName() == null ? "Drive " + i : drive.getName();
                String id;
                if (name.contains("CD-ROM")) id = "CD";
                else if (name.contains("IDE"))
                    id =
                            (name.startsWith("Primary") ? "IDE1" : "IDE2")
                                    + (name.endsWith("Master") ? "M" : "S");
                else if (name.startsWith("Floppy ")) id = name.substring(7) + ":";
                else id = (drive.isHardDisk() ? "HD" : "FD") + i;
                JLabel badge = label(id, DIM, 10);
                badge.setBorder(
                        new CompoundBorder(new LineBorder(LINE), new EmptyBorder(5, 6, 5, 6)));
                badge.setOpaque(true);
                badge.setToolTipText(name);
                driveBadges.put(drive, badge);
                floppyPanel.add(badge);
                drive.setActiveListener(this);
                paintDrive(badge, drive.isActive());
            }
        floppyPanel.setVisible(!driveBadges.isEmpty());
        floppyPanel.revalidate();
        floppyPanel.repaint();
    }

    private void paintDrive(JLabel badge, boolean active) {
        badge.setForeground(active ? AMBER : DIM);
        badge.setBackground(active ? new Color(0x3b3022) : INK);
    }

    @Override
    public void driveActiveChanged(Drive drive, boolean active) {
        SwingUtilities.invokeLater(
                () -> {
                    JLabel badge = driveBadges.get(drive);
                    if (badge != null) paintDrive(badge, active);
                });
    }

    @Override
    public void setMenuCrt(boolean value) {
        super.setMenuCrt(value);
        if (crtControl != null) {
            crtControl.setSelected(value);
            crtControl.setForeground(value ? CYAN : TEXT);
        }
    }

    @Override
    public void setMenuFrameskip(boolean value) {
        super.setMenuFrameskip(value);
        if (frameControl != null) {
            frameControl.setSelected(value);
            frameControl.setForeground(value ? CYAN : TEXT);
        }
    }

    @Override
    public JEMUMenuBar createMainMenuBar() {
        JEMUMenuBar menus = super.createMainMenuBar();
        menus.setBackground(INK);
        for (int i = 0; i < menus.getMenuCount(); i++) {
            JMenu m = menus.getMenu(i);
            if (m != null) {
                m.setBackground(INK);
                m.setForeground(TEXT);
                m.setFont(new Font("Monospaced", Font.PLAIN, 12));
            }
        }
        return menus;
    }

    @Override
    protected RetroDebugger createDebugger() {
        return DebuggerPalette.terminal(RetroDebugger::new);
    }

    @Override
    protected String debuggerTitle() {
        return "JEMU / TERMINAL - Debugger";
    }

    @Override
    protected Dimension debuggerSize() {
        return new Dimension(1120, 740);
    }

    @Override
    protected boolean debuggerResizable() {
        return true;
    }

    public static void main(String[] args) {
        launch(TerminalJEMU::new, "JEMU / TERMINAL");
    }
}
