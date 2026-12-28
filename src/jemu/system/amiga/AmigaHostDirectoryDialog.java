/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Direct-folder setup, separate from block-image HDDs.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.awt.*;
import java.nio.file.*;
import javax.swing.*;
import jemu.core.device.Computer;
import jemu.ui.Settings;
/** Direct-folder setup, separate from block-image HDDs. */
public final class AmigaHostDirectoryDialog {
    private AmigaHostDirectoryDialog() {}

    public static void show(Computer computer) {
        AmigaMachine machine = (AmigaMachine) computer;
        JDialog dialog = new JDialog((Frame) null, "Amiga host folder - HOST:", true);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        JTextField folder = new JTextField(AmigaHostDirectory.folder(machine), 48);
        folder.setToolTipText(
                "Select a PC folder to expose as HOST:. Empty means no host drive is configured.");
        JButton browse = new JButton("Browse...");
        JPanel location = new JPanel(new BorderLayout(6, 0));
        location.add(folder);
        location.add(browse, BorderLayout.EAST);
        panel.add(location, BorderLayout.NORTH);
        JTextArea help =
                new JTextArea(
                        "Direct, read-only access to the selected PC folder as HOST:.\nFiles remain on your PC; no HDD image or refresh is needed.\n\n1. Apply the folder (resets the Amiga), then boot Workbench/AmigaDOS.\n2. Insert the driver disk below. In an Amiga Shell run:\n       DF0:JEMUHOST\n3. Access HOST:, e.g.:  DIR HOST:   or   CD HOST:\n\nRun the driver once after every Amiga reset, or install it on the HDD:\n       Execute DF0:Install\nTo remove it from the HDD:  Execute DF0:Uninstall\nThe driver disk contains only JEMU code, no Amiga system files.");
        help.setEditable(false);
        help.setOpaque(false);
        panel.add(help);
        browse.addActionListener(
                e -> {
                    JFileChooser chooser = new JFileChooser(folder.getText());
                    chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
                    if (chooser.showOpenDialog(dialog) == JFileChooser.APPROVE_OPTION)
                        folder.setText(chooser.getSelectedFile().getAbsolutePath());
                });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton apply = new JButton("Apply & reset"),
                insert = new JButton("Insert driver disk (DF0)"),
                remove = new JButton("Remove host drive & reset"),
                close = new JButton("Close");
        buttons.add(apply);
        buttons.add(remove);
        buttons.add(insert);
        buttons.add(close);
        panel.add(buttons, BorderLayout.SOUTH);
        apply.addActionListener(
                e -> {
                    try {
                        AmigaHostDirectory.configure(machine, folder.getText().trim());
                        Settings.set(
                                "EXTRAS_"
                                        + Computer.canonicalModelKey(computer.getName())
                                        + "_HOSTFOLDER",
                                AmigaHostDirectory.folder(machine));
                        computer.reset();
                        dialog.dispose();
                    } catch (Exception ex) {
                        JOptionPane.showMessageDialog(
                                dialog, ex.getMessage(), "Host folder", JOptionPane.ERROR_MESSAGE);
                    }
                });
        remove.setEnabled(!AmigaHostDirectory.folder(machine).isEmpty());
        remove.setToolTipText(
                "Clears the saved host-folder mapping and resets the Amiga. PC files are kept.");
        remove.addActionListener(
                e -> {
                    try {
                        AmigaHostDirectory.configure(machine, "");
                        Settings.set(
                                "EXTRAS_"
                                        + Computer.canonicalModelKey(computer.getName())
                                        + "_HOSTFOLDER",
                                "");
                        folder.setText("");
                        computer.reset();
                        dialog.dispose();
                    } catch (Exception ex) {
                        JOptionPane.showMessageDialog(
                                dialog,
                                ex.getMessage(),
                                "Remove host drive",
                                JOptionPane.ERROR_MESSAGE);
                    }
                });
        insert.addActionListener(
                e -> {
                    try {
                        Path target = Paths.get("system/amiga/host/JEMUHOST.adf").toAbsolutePath();
                        Files.createDirectories(target.getParent());
                        byte[] disk = AmigaHostDriver.disk();
                        Files.write(target, disk);
                        ADFImage image = new ADFImage(target.toString(), disk);
                        if (machine instanceof Amiga1200)
                            ((Amiga1200) machine).insertFloppyAtomically(0, image);
                        else ((Amiga500) machine).insertFloppyAtomically(0, image);
                        dialog.dispose();
                    } catch (Exception ex) {
                        JOptionPane.showMessageDialog(
                                dialog,
                                ex.getMessage(),
                                "Host driver disk",
                                JOptionPane.ERROR_MESSAGE);
                    }
                });
        close.addActionListener(e -> dialog.dispose());
        dialog.setContentPane(panel);
        dialog.pack();
        dialog.setLocationRelativeTo(null);
        dialog.setVisible(true);
    }
}
