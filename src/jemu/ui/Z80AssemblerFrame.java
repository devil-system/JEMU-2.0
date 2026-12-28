/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Non-modal Z80 source editor, live target selected by JEMU.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import jemu.util.assembler.Z80Assembler;
import jemu.core.device.Computer;
import jemu.core.cpu.Z80;
import javax.swing.*;
import javax.swing.event.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.*;
import java.io.*;
import java.util.function.Supplier;
/** Non-modal Z80 source editor, live target selected by JEMU. */
public final class Z80AssemblerFrame extends JFrame {
    final Supplier<Computer> target;
    final Z80SyntaxEditor source = new Z80SyntaxEditor();
    final JTextArea listing = new JTextArea();
    final JLabel status = new JLabel("Ready");
    final JButton load = new JButton("Load into RAM"),
            run = new JButton("Load and run"),
            export = new JButton("Save binary...");
    final java.util.prefs.Preferences prefs =
            java.util.prefs.Preferences.userNodeForPackage(Z80AssemblerFrame.class);
    Path file;
    String saved;
    Z80Assembler.Result result;
    SwingWorker<Z80Assembler.Result, Void> worker;

    public Z80AssemblerFrame(Supplier<Computer> target) {
        super("JEMU - Z80 Assembler");
        this.target = target;
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setSize(920, 700);
        setLocationByPlatform(true);
        setLayout(new BorderLayout(8, 8));
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        button(bar, "Open...", () -> open());
        button(bar, "Save", () -> save(false));
        button(bar, "Save as...", () -> save(true));
        button(bar, "Assemble", () -> assemble());
        bar.add(load);
        bar.add(run);
        bar.add(export);
        add(bar, BorderLayout.NORTH);
        source.setFont(new Font("Monospaced", Font.PLAIN, 14));
        listing.setFont(source.getFont());
        source.setTabSize(4);
        listing.setEditable(false);
        JScrollPane sourceScroll = new JScrollPane(source);
        sourceScroll.setRowHeaderView(source.lineNumbers());
        listing.setBackground(new Color(25, 31, 41));
        listing.setForeground(new Color(183, 204, 219));
        listing.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        JSplitPane split =
                new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, sourceScroll, new JScrollPane(listing));
        split.setResizeWeight(.6);
        add(split, BorderLayout.CENTER);
        status.setBorder(BorderFactory.createEmptyBorder(5, 10, 7, 10));
        add(status, BorderLayout.SOUTH);
        source.setText(
                "; Z80 test: write 42 to RAM, then wait.\norg #8000\nld a,42\nld (#9000),a\n.wait:\njr .wait\n");
        saved = source.getText();
        source.resetUndo();
        source.getDocument()
                .addDocumentListener(
                        new DocumentListener() {
                            public void insertUpdate(DocumentEvent e) {
                                changed();
                            }

                            public void removeUpdate(DocumentEvent e) {
                                changed();
                            }

                            public void changedUpdate(DocumentEvent e) {}
                        });
        load.addActionListener(e -> transfer(false));
        run.addActionListener(e -> transfer(true));
        export.addActionListener(e -> export());
        addWindowListener(
                new WindowAdapter() {
                    public void windowClosing(WindowEvent e) {
                        if (discard()) {
                            if (worker != null) worker.cancel(true);
                            dispose();
                        }
                    }
                });
        bind("control S", () -> save(false));
        bind("control shift S", () -> save(true));
        bind("control O", () -> open());
        bind("F9", () -> assemble());
        bind(
                "F5",
                () -> {
                    if (run.isEnabled()) transfer(true);
                });
        new javax.swing.Timer(
                        500,
                        e -> {
                            if (isDisplayable()) buttons();
                            else ((javax.swing.Timer) e.getSource()).stop();
                        })
                .start();
        buttons();
    }

    void bind(String stroke, Runnable task) {
        getRootPane()
                .getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(stroke), stroke);
        getRootPane()
                .getActionMap()
                .put(
                        stroke,
                        new AbstractAction() {
                            public void actionPerformed(ActionEvent e) {
                                task.run();
                            }
                        });
    }

    static boolean supports(Computer computer) {
        return computer != null && computer.getProcessor() instanceof Z80;
    }

    void button(JPanel panel, String text, Runnable action) {
        JButton b = new JButton(text);
        b.addActionListener(e -> action.run());
        panel.add(b);
    }

    void changed() {
        result = null;
        setTitle(
                "JEMU - Z80 Assembler - "
                        + (file == null ? "Untitled" : file.getFileName())
                        + (source.getText().equals(saved) ? "" : " *"));
        buttons();
    }

    void buttons() {
        boolean ready = result != null && worker == null;
        load.setEnabled(ready && result.bytes.length > 0 && supports(target.get()));
        run.setEnabled(load.isEnabled());
        export.setEnabled(ready);
    }

    JFileChooser chooser() {
        JFileChooser c = new JFileChooser(prefs.get("directory", System.getProperty("user.dir")));
        return c;
    }

    void remember(Path p) {
        prefs.put("directory", p.toAbsolutePath().getParent().toString());
    }

    boolean discard() {
        if (source.getText().equals(saved)) return true;
        int choice =
                JOptionPane.showConfirmDialog(
                        this,
                        "Save source changes?",
                        "Unsaved source",
                        JOptionPane.YES_NO_CANCEL_OPTION);
        return choice == JOptionPane.NO_OPTION || (choice == JOptionPane.YES_OPTION && save(false));
    }

    void open() {
        if (!discard()) return;
        JFileChooser c = chooser();
        c.setFileFilter(new FileNameExtensionFilter("Z80 source (*.asm)", "asm", "z80"));
        if (c.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            Path p = c.getSelectedFile().toPath();
            String text =
                    new String(Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8);
            file = p;
            saved = text;
            source.setText(text);
            source.resetUndo();
            listing.setText("");
            remember(p);
            status.setText("Opened " + p);
            changed();
        } catch (Exception e) {
            error(e);
        }
    }

    boolean save(boolean as) {
        Path p = file;
        if (as || p == null) {
            JFileChooser c = chooser();
            c.setSelectedFile(new File(p == null ? "program.asm" : p.getFileName().toString()));
            if (c.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return false;
            p = c.getSelectedFile().toPath();
            if (Files.exists(p)
                    && !p.equals(file)
                    && JOptionPane.showConfirmDialog(
                                    this,
                                    "Replace " + p.getFileName() + "?",
                                    "Existing file",
                                    JOptionPane.YES_NO_OPTION)
                            != JOptionPane.YES_OPTION) return false;
        }
        try {
            Files.write(p, source.getText().getBytes("UTF-8"));
            file = p;
            saved = source.getText();
            remember(p);
            changed();
            status.setText("Saved " + p);
            return true;
        } catch (Exception e) {
            error(e);
            return false;
        }
    }

    void assemble() {
        if (worker != null) return;
        final String text = source.getText();
        final Path path =
                file == null
                        ? Paths.get(prefs.get("directory", System.getProperty("user.dir")))
                                .resolve("untitled.asm")
                        : file;
        result = null;
        status.setText("Assembling...");
        worker =
                new SwingWorker<Z80Assembler.Result, Void>() {
                    protected Z80Assembler.Result doInBackground() throws Exception {
                        return Z80Assembler.assembleText(path, text);
                    }

                    protected void done() {
                        try {
                            Z80Assembler.Result compiled = get();
                            if (!source.getText().equals(text)) {
                                status.setText("Source changed; assemble again.");
                                return;
                            }
                            result = compiled;
                            StringBuilder b = new StringBuilder();
                            for (Z80Assembler.Segment segment : result.segments) {
                                for (int i = 0; i < segment.bytes.length; i += 16) {
                                    b.append(String.format("%04X  ", segment.origin + i));
                                    for (int j = i; j < Math.min(i + 16, segment.bytes.length); j++)
                                        b.append(String.format("%02X ", segment.bytes[j] & 255));
                                    b.append('\n');
                                }
                                b.append('\n');
                            }
                            b.append("\nSYMBOLS\n");
                            for (java.util.Map.Entry<String, Integer> entry :
                                    result.symbols.entrySet())
                                b.append(
                                        String.format(
                                                "%04X  %s\n",
                                                entry.getValue() & 65535, entry.getKey()));
                            listing.setText(b.toString());
                            listing.setCaretPosition(0);
                            status.setText(
                                    String.format(
                                            "Assembled %d bytes at #%04X%s",
                                            result.bytes.length,
                                            result.origin,
                                            supports(target.get())
                                                    ? ""
                                                    : " / selected machine has no Z80 target"));
                        } catch (Exception e) {
                            result = null;
                            Throwable cause =
                                    e instanceof java.util.concurrent.ExecutionException
                                            ? e.getCause()
                                            : e;
                            listing.setText(cause.getMessage());
                            status.setText("Assembly failed");
                        } finally {
                            worker = null;
                            buttons();
                        }
                    }
                };
        buttons();
        worker.execute();
    }

    void transfer(boolean execute) {
        Computer c = target.get();
        if (!supports(c) || result == null) return;
        Z80Assembler.Result compiled = result;
        if (compiled.bytes.length == 0) {
            status.setText("No code to load");
            return;
        }
        boolean running = c.isRunning(), success = false;
        try {
            c.stop();
            loadInto(c, compiled, execute);
            success = true;
            status.setText(
                    String.format(
                            "%s %d bytes at #%04X / %s",
                            execute ? "Running" : "Loaded",
                            compiled.bytes.length,
                            compiled.origin,
                            c.getName()));
        } catch (Exception e) {
            error(e);
        } finally {
            if (running || (execute && success)) c.start();
        }
        if (execute && success && c.getDisplay() != null) c.getDisplay().requestFocus();
    }

    public static void loadInto(Computer c, Z80Assembler.Result compiled, boolean execute) {
        if (!supports(c)) throw new IllegalArgumentException("Selected machine does not use a Z80");
        for (Z80Assembler.Segment region : compiled.segments)
            if (region.origin + region.bytes.length > 65536)
                throw new IllegalArgumentException("Code exceeds 64K address space");
        for (Z80Assembler.Segment region : compiled.segments)
            for (int i = 0; i < region.bytes.length; i++)
                c.getMemory().writeByte(region.origin + i, region.bytes[i] & 255);
        for (Z80Assembler.Segment region : compiled.segments)
            for (int i = 0; i < region.bytes.length; i++) {
                int address = region.origin + i;
                int read =
                        c.getMemory() instanceof jemu.system.cpc.CPCMemory
                                ? ((jemu.system.cpc.CPCMemory) c.getMemory()).readMappedRAM(address)
                                : c.getMemory() instanceof jemu.system.cpc.CPCPlusMemory
                                        ? ((jemu.system.cpc.CPCPlusMemory) c.getMemory())
                                                .readMappedRAM(address)
                                        : c.getMemory().readByte(address);
                if ((read & 255) != (region.bytes[i] & 255))
                    throw new IllegalArgumentException(
                            String.format("RAM write verification failed at #%04X", address));
            }
        if (execute) {
            boolean cpc =
                    c instanceof jemu.system.cpc.CPC
                            || c instanceof jemu.system.cpc.CPCPlus
                                    && !((jemu.system.cpc.CPCPlus) c).isGX4000();
            if (cpc) {
                int first =
                        compiled.segments.isEmpty()
                                ? compiled.origin
                                : compiled.segments.get(0).origin;
                String command =
                        (first >= 0x400 && first < 0xa200
                                        ? String.format(
                                                java.util.Locale.ROOT, "MEMORY &%04X\n", first - 1)
                                        : "")
                                + String.format(
                                        java.util.Locale.ROOT, "CALL &%04X\n", compiled.entry);
                if (c instanceof jemu.system.cpc.CPC) ((jemu.system.cpc.CPC) c).autoType(command);
                else ((jemu.system.cpc.CPCPlus) c).autoType(command);
            } else ((Z80) c.getProcessor()).setPC(compiled.entry);
        }
    }

    void export() {
        if (result == null) return;
        JFileChooser c = chooser();
        c.setSelectedFile(
                new File(
                        file == null
                                ? "program.bin"
                                : file.getFileName()
                                                .toString()
                                                .replaceFirst("(?i)\\.(asm|z80)$", "")
                                        + ".bin"));
        if (c.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path p = c.getSelectedFile().toPath();
        if (Files.exists(p)
                && JOptionPane.showConfirmDialog(
                                this,
                                "Replace " + p.getFileName() + "?",
                                "Existing binary",
                                JOptionPane.YES_NO_OPTION)
                        != JOptionPane.YES_OPTION) return;
        try {
            Files.write(p, result.bytes);
            status.setText("Saved binary " + p);
        } catch (Exception e) {
            error(e);
        }
    }

    void error(Throwable e) {
        status.setText(e.getMessage());
        JOptionPane.showMessageDialog(
                this, e.getMessage(), "Z80 assembler", JOptionPane.ERROR_MESSAGE);
    }
}
