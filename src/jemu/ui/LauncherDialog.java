/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the settings or tool dialog (Launcher Dialog).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package jemu.ui;

/** @author Markus */
import java.awt.*;
import java.awt.event.*;
import javax.swing.*;
import jemu.core.device.Computer;

public class LauncherDialog extends Dialog implements ActionListener {

    private Button classicButton;
    private Button retroButton;
    private Button retroBrightButton;
    private Button terminalButton;
    private Button exitButton;
    private JLabel titleLabel;
    private final boolean launchOnSelection;
    public static final String THEME_SETTING = "UI_THEME";

    public enum Theme {
        CLASSIC,
        RETRO_DARK,
        RETRO_BRIGHT,
        TERMINAL
    }

    static Theme savedTheme() {
        String value = Settings.get(THEME_SETTING, "");
        try {
            return Theme.valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    static void rememberTheme(Theme theme) {
        if (theme == null) throw new IllegalArgumentException("Theme");
        Settings.setPersistent(THEME_SETTING, theme.name());
    }

    /** A dismissed confirmation is Cancel, and must not write settings. */
    static boolean applySelection(Theme theme, int decision, Runnable restart) {
        if (decision != 0 && decision != 1) return false;
        Settings.Snapshot previous = Settings.snapshot(THEME_SETTING);
        rememberTheme(theme);
        if (decision == 0) {
            try {
                restart.run();
            } catch (RuntimeException ex) {
                previous.restore();
                throw ex;
            }
        }
        return true;
    }

    /** Keep startup routing testable without constructing an AWT window. */
    static void launchSavedOrChoose(java.util.function.Consumer<Theme> launch, Runnable choose) {
        Theme theme = savedTheme();
        if (theme == null) choose.run();
        else launch.accept(theme);
    }

    public static void selectTheme(Component parent) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        LauncherDialog dialog =
                new LauncherDialog(owner instanceof Frame ? (Frame) owner : null, false);
        dialog.setLocationRelativeTo(parent);
        dialog.setVisible(true);
    }

    private static void launchTheme(Theme theme, String[] args) {
        System.setProperty("jemu.retro.bright", Boolean.toString(theme == Theme.RETRO_BRIGHT));
        switch (theme) {
            case CLASSIC:
                JEMU.main(args);
                break;
            case RETRO_DARK:
            case RETRO_BRIGHT:
                jemu.ui_retro.RetroJEMU.main(args);
                break;
            case TERMINAL:
                jemu.ui_terminal.TerminalJEMU.main(args);
                break;
        }
    }

    private void choose(Theme theme) {
        if (launchOnSelection) {
            rememberTheme(theme);
            dispose();
            launchTheme(theme, null);
            return;
        }
        String[] options = {"Restart", "Next start", "Cancel"};
        int decision =
                JOptionPane.showOptionDialog(
                        this,
                        "To apply the selected theme, please restart.",
                        "Apply theme",
                        JOptionPane.DEFAULT_OPTION,
                        JOptionPane.QUESTION_MESSAGE,
                        null,
                        options,
                        options[1]);
        try {
            boolean changed =
                    applySelection(
                            theme,
                            decision,
                            () -> {
                                try {
                                    ApplicationRestart.start();
                                } catch (java.io.IOException ex) {
                                    throw new java.io.UncheckedIOException(ex);
                                }
                            });
            dispose();
            if (changed && decision == 0) {
                Window owner = getOwner();
                if (owner != null)
                    owner.dispatchEvent(new WindowEvent(owner, WindowEvent.WINDOW_CLOSING));
            }
        } catch (RuntimeException ex) {
            JOptionPane.showMessageDialog(
                    this,
                    "Could not restart JEMU: " + ex.getMessage(),
                    "Restart failed",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    public LauncherDialog(Frame parent) {
        this(parent, true);
    }

    private LauncherDialog(Frame parent, boolean launchOnSelection) {
        super(parent, "Select Theme", true);
        this.launchOnSelection = launchOnSelection;

        setLayout(new BorderLayout());

        // Titel-Bild laden und anzeigen
        titleLabel = new JLabel();
        try {
            ImageIcon titleIcon = new ImageIcon(getClass().getResource("/jemu/ui/title.png"));
            titleLabel.setIcon(titleIcon);
            titleLabel.setHorizontalAlignment(JLabel.CENTER);
        } catch (Exception e) {
            titleLabel.setText("JEMU Launcher");
            titleLabel.setHorizontalAlignment(JLabel.CENTER);
            System.err.println("Could not load title.png: " + e.getMessage());
        }

        // Panel für das Bild oben
        Panel titlePanel = new Panel(new FlowLayout(FlowLayout.CENTER));
        titlePanel.add(titleLabel);
        add(titlePanel, BorderLayout.NORTH);

        // Panel für die Buttons
        Panel buttonPanel = new Panel(new GridLayout(5, 1));

        classicButton = new Button("Classic");
        retroButton = new Button("Retro-Dark");
        retroBrightButton = new Button("Retro Bright");
        terminalButton = new Button("Terminal");
        exitButton = new Button(launchOnSelection ? "Quit" : "Cancel");

        classicButton.addActionListener(this);
        retroButton.addActionListener(this);
        retroBrightButton.addActionListener(this);
        terminalButton.addActionListener(this);
        exitButton.addActionListener(this);

        buttonPanel.add(retroButton);
        buttonPanel.add(retroBrightButton);
        buttonPanel.add(terminalButton);
        buttonPanel.add(classicButton);
        buttonPanel.add(exitButton);

        add(buttonPanel, BorderLayout.CENTER);
        Label note =
                new Label(
                        launchOnSelection
                                ? "Your choice is saved for future starts."
                                : "Choose whether to restart now or apply later.",
                        Label.CENTER);
        add(note, BorderLayout.SOUTH);
        setResizable(false);
        setAlwaysOnTop(true);

        pack();
        setLocationRelativeTo(parent);

        addWindowListener(
                new WindowAdapter() {
                    public void windowClosing(WindowEvent e) {
                        dispose();
                        if (LauncherDialog.this.launchOnSelection) System.exit(0);
                    }
                });
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        if (e.getSource() == classicButton) choose(Theme.CLASSIC);
        else if (e.getSource() == retroButton) choose(Theme.RETRO_DARK);
        else if (e.getSource() == retroBrightButton) choose(Theme.RETRO_BRIGHT);
        else if (e.getSource() == terminalButton) choose(Theme.TERMINAL);
        else if (e.getSource() == exitButton) {
            dispose();
            if (launchOnSelection) System.exit(0);
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(
                () ->
                        launchSavedOrChoose(
                                theme -> launchTheme(theme, args),
                                () -> {
                                    LauncherDialog dialog = new LauncherDialog(null);
                                    dialog.setLocationRelativeTo(null);
                                    dialog.setVisible(true);
                                }));
    }
}
