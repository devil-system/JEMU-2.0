/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Paused-machine disk management; image changes never race the CPU.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ti99;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Path;

/** Paused-machine disk management; image changes never race the CPU. */
final class TI99DiskManager {
    static void show(TI99 machine) {
        boolean resume = machine.isRunning();
        machine.stop();
        machine.getKeyboard().reset();
        try {
            final TI99Floppy card = machine.getFloppy();
            JPanel panel = new JPanel(new GridLayout(0, 1, 4, 4));
            panel.add(new JLabel("TI-Disketten: 9 Sektoren/Spur, 256 Bytes/Sektor (Sektor-DSK)"));
            for (int i = 0; i < 3; i++) {
                final int drive = i;
                JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT));
                final JLabel name = new JLabel(card.getDiskName(i));
                final JCheckBox ro = new JCheckBox("Read Only", true);
                JButton mount = new JButton("Einlegen…"), eject = new JButton("Auswerfen");
                row.add(new JLabel("DSK" + (i + 1)));
                row.add(name);
                row.add(ro);
                row.add(mount);
                row.add(eject);
                mount.addActionListener(
                        e -> {
                            JFileChooser chooser = chooser();
                            if (chooser.showOpenDialog(panel) == JFileChooser.APPROVE_OPTION)
                                try {
                                    card.mount(
                                            drive,
                                            chooser.getSelectedFile().toPath(),
                                            ro.isSelected());
                                    name.setText(card.getDiskName(drive));
                                } catch (Exception ex) {
                                    error(panel, ex);
                                }
                        });
                eject.addActionListener(
                        e -> {
                            try {
                                card.eject(drive);
                                name.setText(card.getDiskName(drive));
                            } catch (Exception ex) {
                                error(panel, ex);
                            }
                        });
                panel.add(row);
            }
            JButton create = new JButton("Neue leere Diskette…");
            create.addActionListener(
                    e -> {
                        Object size =
                                JOptionPane.showInputDialog(
                                        panel,
                                        "Diskettengröße",
                                        "Neue TI-Diskette",
                                        JOptionPane.QUESTION_MESSAGE,
                                        null,
                                        new String[] {
                                            "90 KiB (einseitig)", "180 KiB (doppelseitig)"
                                        },
                                        "180 KiB (doppelseitig)");
                        if (size == null) return;
                        JFileChooser chooser = chooser();
                        if (chooser.showSaveDialog(panel) == JFileChooser.APPROVE_OPTION)
                            try {
                                Path path = chooser.getSelectedFile().toPath();
                                if (!path.toString()
                                        .toLowerCase(java.util.Locale.ROOT)
                                        .endsWith(".dsk"))
                                    path = java.nio.file.Paths.get(path + ".dsk");
                                TI99DiskImage.create(path, size.toString().startsWith("180"));
                                JOptionPane.showMessageDialog(
                                        panel,
                                        "Diskette erstellt. Jetzt beim gewünschten Laufwerk einlegen.");
                            } catch (Exception ex) {
                                error(panel, ex);
                            }
                    });
            panel.add(create);
            panel.add(
                    new JLabel(
                            "Read Only gilt beim Einlegen. Zum Ändern dieselbe Diskette erneut einlegen."));
            JOptionPane.showMessageDialog(
                    null, panel, "TI-99 Diskettenmanager", JOptionPane.PLAIN_MESSAGE);
        } finally {
            machine.getKeyboard().reset();
            if (resume) machine.start();
        }
    }

    private static JFileChooser chooser() {
        JFileChooser chooser = new JFileChooser("system/ti99/file");
        chooser.setFileFilter(
                new javax.swing.filechooser.FileNameExtensionFilter(
                        "TI sector images (*.dsk)", "dsk"));
        return chooser;
    }

    private static void error(Component owner, Exception ex) {
        JOptionPane.showMessageDialog(
                owner, ex.getMessage(), "Diskettenfehler", JOptionPane.ERROR_MESSAGE);
    }
}
