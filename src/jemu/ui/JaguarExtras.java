/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Jaguar cartridge hardware options, shared by both menu frontends.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import javax.swing.*;
import java.awt.event.*;
import jemu.system.jaguar.Jaguar;

/** Jaguar cartridge hardware options, shared by both menu frontends. */
final class JaguarExtras {
    static void populate(JMenu extras, Jaguar machine, EmulatorMenuHost host, JEMUMenuBar bar) {
        JMenu drive = new JMenu("GameDrive");
        drive.setToolTipText("Changing cartridge hardware restarts the loaded game.");
        ButtonGroup group = new ButtonGroup();
        String[] labels = {"Automatic", "Enabled", "Disabled"};
        String[] values = {"auto", "enabled", "disabled"};
        int[] modes = {1, 2, 0};
        for (int i = 0; i < labels.length; i++) {
            final int mode = modes[i];
            final String value = values[i];
            JRadioButtonMenuItem item =
                    new JRadioButtonMenuItem(labels[i], machine.getGameDriveMode() == mode);
            item.setToolTipText(
                    i == 0
                            ? "Detect large cartridges and supported GameDrive presence probes automatically."
                            : i == 1
                                    ? "Always fit a GameDrive, including for unrecognized games."
                                    : "Never fit a GameDrive, even when a presence probe is detected.");
            group.add(item);
            drive.add(item);
            item.addActionListener(
                    e -> {
                        try {
                            machine.setGameDriveMode(mode);
                            Settings.set("EXTRAS_JAGUAR_GAMEDRIVE", value);
                        } catch (Exception ex) {
                            bar.error(ex);
                        } finally {
                            host.refreshDriveIndicators();
                            bar.last = null;
                            bar.refresh();
                            host.focusDisplay();
                        }
                    });
        }
        extras.add(drive);
        extras.addSeparator();
        JMenuItem save = new JMenuItem("Save state");
        JMenuItem load = new JMenuItem("Load state");
        save.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F5, InputEvent.CTRL_DOWN_MASK));
        load.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F9, InputEvent.CTRL_DOWN_MASK));
        save.putClientProperty(
                "jemu.enabled.source",
                (java.util.function.BooleanSupplier) machine::isCartridgeLoaded);
        load.putClientProperty(
                "jemu.enabled.source",
                (java.util.function.BooleanSupplier) machine::isCartridgeLoaded);
        save.setToolTipText(
                "Save immediately to "
                        + machine.getDefaultStatePath()
                        + " (replaces the previous state).");
        save.addActionListener(
                e -> {
                    machine.quickSaveState();
                    host.focusDisplay();
                });
        load.setToolTipText("Load the state named after the current cartridge.");
        load.addActionListener(
                e -> {
                    machine.quickLoadState();
                    bar.last = null;
                    bar.refresh();
                    host.refreshDriveIndicators();
                    host.focusDisplay();
                });
        extras.add(save);
        extras.add(load);
    }
}
