/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Local text/page preview; exporting is explicitly initiated by the user.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import jemu.system.cpc.*;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
/** Local text/page preview; exporting is explicitly initiated by the user. */
final class CPCPrinterWindow extends JFrame {
    private static CPCPrinterWindow window;
    private final CPCDac dac;
    private final JTextArea text = new JTextArea();
    private final JLabel page = new JLabel();
    private final JSpinner number = new JSpinner(new SpinnerNumberModel(1, 1, 1, 1));
    private final JPanel content = new JPanel(new CardLayout());
    private final JCheckBox online = new JCheckBox("Online");
    private final JLabel status = new JLabel();
    private final javax.swing.Timer timer;
    private long revision = -1;
    private int selected = -1;
    private boolean matrix;

    static void show(Component owner, CPCDac dac) {
        if (window == null || window.dac != dac) {
            if (window != null) window.dispose();
            window = new CPCPrinterWindow(dac);
            window.setLocationRelativeTo(owner);
        }
        window.setVisible(true);
        window.refresh();
    }

    CPCPrinterWindow(CPCDac dac) {
        super("JEMU CPC printer");
        this.dac = dac;
        setDefaultCloseOperation(HIDE_ON_CLOSE);
        setSize(760, 650);
        text.setEditable(false);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 14));
        text.setBackground(new Color(248, 246, 238));
        text.setForeground(new Color(22, 22, 20));
        content.add(new JScrollPane(text), "text");
        content.add(new JScrollPane(page), "matrix");
        add(content, BorderLayout.CENTER);
        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        online.setSelected(dac.printer.isOnline());
        online.addActionListener(e -> dac.printer.setOnline(online.isSelected()));
        toolbar.add(online);
        toolbar.add(new JLabel("Page"));
        toolbar.add(number);
        number.addChangeListener(e -> refresh());
        button(
                toolbar,
                "Self-test",
                () -> {
                    dac.printer.selfTest(dac.getMode() == CPCDac.Mode.MATRIX_PRINTER);
                    refresh();
                });
        button(
                toolbar,
                "Clear output",
                () -> {
                    if (JOptionPane.showConfirmDialog(
                                    this,
                                    "Clear all printer output?",
                                    "Printer",
                                    JOptionPane.YES_NO_OPTION)
                            == JOptionPane.YES_OPTION) {
                        dac.printer.clear();
                        refresh();
                    }
                });
        button(toolbar, "Save TXT", () -> save("txt"));
        button(toolbar, "Save PNG", () -> save("png"));
        button(toolbar, "Save SVG", () -> save("svg"));
        add(toolbar, BorderLayout.NORTH);
        add(status, BorderLayout.SOUTH);
        timer = new javax.swing.Timer(150, e -> refresh());
        addComponentListener(
                new ComponentAdapter() {
                    public void componentShown(ComponentEvent e) {
                        timer.start();
                    }

                    public void componentHidden(ComponentEvent e) {
                        timer.stop();
                    }
                });
    }

    private void button(JPanel panel, String title, Runnable action) {
        JButton b = new JButton(title);
        b.addActionListener(e -> action.run());
        panel.add(b);
    }

    void refresh() {
        boolean graphics = dac.getMode() == CPCDac.Mode.MATRIX_PRINTER;
        if (graphics != matrix) {
            matrix = graphics;
            revision = -1;
            ((CardLayout) content.getLayout()).show(content, matrix ? "matrix" : "text");
        }
        long next = dac.printer.getRevision();
        int count = dac.printer.matrix.getPageCount(),
                index = ((Number) number.getValue()).intValue() - 1;
        SpinnerNumberModel model = (SpinnerNumberModel) number.getModel();
        model.setMaximum(count);
        if (index >= count) {
            number.setValue(count);
            index = count - 1;
        }
        online.setSelected(dac.printer.isOnline());
        status.setText(
                "  "
                        + dac.getMode()
                        + "  |  "
                        + (dac.printer.isOnline() ? "Online" : "Offline")
                        + "  |  "
                        + count
                        + " page(s)");
        if (next == revision && index == selected) return;
        revision = next;
        selected = index;
        if (matrix) {
            BufferedImage image = dac.printer.matrix.page(index);
            BufferedImage preview =
                    new BufferedImage(
                            image.getWidth() / 2,
                            image.getHeight() / 2,
                            BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = preview.createGraphics();
            g.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(image, 0, 0, preview.getWidth(), preview.getHeight(), null);
            g.dispose();
            page.setIcon(new ImageIcon(preview));
        } else {
            text.setText(dac.printer.getText());
            text.setCaretPosition(text.getDocument().getLength());
        }
        number.setEnabled(matrix);
    }

    private void save(String extension) {
        JFileChooser chooser =
                new JFileChooser(
                        Settings.get("PRINTER_EXPORT_DIRECTORY", System.getProperty("user.dir")));
        chooser.setSelectedFile(
                new File(
                        extension.equals("txt")
                                ? "jemu-printer.txt"
                                : "jemu-printer-page-" + number.getValue() + "." + extension));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path file = chooser.getSelectedFile().toPath();
        if (!file.getFileName()
                .toString()
                .toLowerCase(java.util.Locale.ROOT)
                .endsWith("." + extension))
            file = file.resolveSibling(file.getFileName() + "." + extension);
        if (Files.exists(file)
                && JOptionPane.showConfirmDialog(
                                this,
                                "Replace " + file.getFileName() + "?",
                                "Export",
                                JOptionPane.YES_NO_OPTION)
                        != JOptionPane.YES_OPTION) return;
        try {
            int index = ((Number) number.getValue()).intValue() - 1;
            if (extension.equals("png"))
                ImageIO.write(dac.printer.matrix.page(index), "png", file.toFile());
            else
                Files.write(
                        file,
                        (extension.equals("svg")
                                        ? dac.printer.matrix.svg(index)
                                        : dac.printer.getText())
                                .getBytes(StandardCharsets.UTF_8));
            Settings.set("PRINTER_EXPORT_DIRECTORY", file.toAbsolutePath().getParent().toString());
        } catch (IOException e) {
            JOptionPane.showMessageDialog(
                    this, e.getMessage(), "Printer export", JOptionPane.ERROR_MESSAGE);
        }
    }

    @Override
    public void dispose() {
        if (timer != null) timer.stop();
        super.dispose();
    }
}
