/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the BASIC source editor and its connection to supported emulated
 *               machines.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.basic;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.function.Supplier;
import javax.swing.*;
import javax.swing.event.*;
import javax.swing.text.*;
import jemu.core.device.Computer;

/** Portable BASIC editor; one adapter per BASIC dialect, shared by both JEMU UIs. */
public final class BasicWorkbench extends JFrame {
    private final Supplier<Computer> current;
    private final JTextPane editor = new JTextPane();
    private final JTextArea bytes = new JTextArea(), variables = new JTextArea();
    private final JLabel status = new JLabel("Boot to BASIC Ready before transferring a program.");
    private final DefaultListModel<Version> versions = new DefaultListModel<Version>();
    private final JList<Version> history = new JList<Version>(versions);
    private final List<AbstractButton> controls = new ArrayList<AbstractButton>();
    private final javax.swing.Timer syntax;
    private final javax.swing.undo.UndoManager undo = new javax.swing.undo.UndoManager();
    private Path file;
    private boolean dirty, styling, busy;
    private Computer attached;
    private BasicRemote remote;
    private Window dockOwner;
    private JCheckBox docked;
    private ComponentAdapter dockListener;
    private WindowAdapter ownerListener;
    private boolean raisingGroup;
    private javax.swing.Timer activationGuard;
    private javax.swing.Timer characterLabelTimer;
    private JButton characterButton;

    private static final class Version {
        final String text, label;
        final boolean cpc;

        Version(String text, String label, boolean cpc) {
            this.text = text;
            this.label = label;
            this.cpc = cpc;
        }

        public String toString() {
            return label;
        }
    }

    public static boolean supports(Computer c) {
        return BasicMachine.supports(c);
    }

    public BasicWorkbench(Supplier<Computer> current) {
        this(null, current);
    }

    public BasicWorkbench(Component owner, Supplier<Computer> current) {
        super("JEMU BASIC Workbench");
        this.current = current;
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(
                new WindowAdapter() {
                    public void windowClosing(WindowEvent e) {
                        if (!busy && discard()) dispose();
                    }
                });
        Font font = new Font(Font.MONOSPACED, Font.PLAIN, 14);
        editor.setFont(font);
        bytes.setFont(font);
        variables.setFont(font);
        bytes.setEditable(false);
        variables.setEditable(false);
        JToolBar bar = new JToolBar();
        bar.setFloatable(false);
        bar.setLayout(new GridLayout(0, 6, 3, 3));
        button(
                bar,
                "New",
                () -> {
                    if (discard()) {
                        file = null;
                        editor.setText("");
                        dirty = false;
                        title();
                    }
                });
        button(bar, "Open...", this::open);
        button(bar, "Save", this::save);
        button(bar, "Export binary...", this::exportBinary);
        button(bar, "Send", () -> send(false));
        button(bar, "Get", this::pull);
        button(bar, "RUN", () -> send(true));
        button(bar, "Stop", this::stopBasic);
        button(bar, "Inspect", this::inspect);
        button(bar, "Restore version", this::restore);
        characterButton =
                button(
                        bar,
                        "PETSCII...",
                        () -> {
                            try {
                                BasicMachine m = machine();
                                if (m.cpc) {
                                    JOptionPane.showMessageDialog(
                                            this,
                                            "Enter CPC characters as {#XX}, using the hexadecimal character code.\nFor example: PRINT \"{#A0}\"",
                                            "AMSCII characters",
                                            JOptionPane.INFORMATION_MESSAGE);
                                    return;
                                }
                                Petscii.choose(
                                        this,
                                        (jemu.system.c64.C64Memory) m.computer.getMemory(),
                                        s -> editor.replaceSelection(s));
                            } catch (Exception e) {
                                failure(e);
                            }
                        });
        JPanel north = new JPanel(new BorderLayout());
        north.add(bar, BorderLayout.NORTH);
        JPanel network = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JCheckBox enabled = new JCheckBox("Local TCP :65021"),
                allow = new JCheckBox("Allow remote changes");
        allow.setEnabled(false);
        network.add(enabled);
        network.add(allow);
        enabled.addActionListener(
                e -> {
                    if (enabled.isSelected()) {
                        try {
                            remote = new BasicRemote(current, BasicRemote.PORT);
                            allow.setEnabled(true);
                            status.setText(
                                    "JSON commands: 127.0.0.1:" + remote.port() + " (read-only)");
                        } catch (IOException ex) {
                            enabled.setSelected(false);
                            failure(ex);
                        }
                    } else {
                        closeRemote();
                        allow.setSelected(false);
                        allow.setEnabled(false);
                        status.setText("Remote control disabled.");
                    }
                });
        allow.addActionListener(
                e -> {
                    if (remote != null) remote.setModify(allow.isSelected());
                });
        north.add(network, BorderLayout.SOUTH);
        add(north, BorderLayout.NORTH);
        dockOwner =
                owner instanceof Window
                        ? (Window) owner
                        : owner == null ? null : SwingUtilities.getWindowAncestor(owner);
        docked = new JCheckBox("Dock right", dockOwner != null);
        docked.setEnabled(dockOwner != null);
        network.add(docked);
        docked.addActionListener(
                e -> {
                    if (docked.isSelected()) alignWithOwner();
                });
        JTabbedPane panels = new JTabbedPane();
        panels.addTab("Tokenized bytes", new JScrollPane(bytes));
        panels.addTab("Variables", new JScrollPane(variables));
        panels.addTab("Program history", new JScrollPane(history));
        JSplitPane split =
                new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(editor), panels);
        split.setResizeWeight(.72);
        add(split, BorderLayout.CENTER);
        status.setBorder(BorderFactory.createEmptyBorder(5, 8, 5, 8));
        JPanel footer = new JPanel(new BorderLayout(8, 0));
        footer.add(status, BorderLayout.CENTER);
        JLabel credit = new JLabel("With contributions from Logiker");
        credit.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        credit.setForeground(jemu.ui.ToolTheme.color(Color.GRAY, jemu.ui.ToolTheme.MUTED));
        credit.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 8));
        footer.add(credit, BorderLayout.EAST);
        add(footer, BorderLayout.SOUTH);
        syntax = new javax.swing.Timer(300, e -> highlight());
        syntax.setRepeats(false);
        editor.getDocument()
                .addDocumentListener(
                        new DocumentListener() {
                            public void insertUpdate(DocumentEvent e) {
                                changed();
                            }

                            public void removeUpdate(DocumentEvent e) {
                                changed();
                            }

                            public void changedUpdate(DocumentEvent e) {}

                            private void changed() {
                                if (!styling) {
                                    dirty = true;
                                    syntax.restart();
                                    title();
                                }
                            }
                        });
        editor.getDocument()
                .addUndoableEditListener(
                        e -> {
                            if (!styling) undo.addEdit(e.getEdit());
                        });
        bind("control ENTER", "send", () -> send(false));
        bind("F5", "run", () -> send(true));
        bind("control L", "get", this::pull);
        bind("control S", "save", this::save);
        bind(
                "control Z",
                "undo",
                () -> {
                    if (undo.canUndo()) undo.undo();
                });
        bind(
                "control Y",
                "redo",
                () -> {
                    if (undo.canRedo()) undo.redo();
                });
        setSize(790, 780);
        setLocationByPlatform(true);
        title();
        refreshCharacterLabel();
        characterLabelTimer = new javax.swing.Timer(250, e -> refreshCharacterLabel());
        characterLabelTimer.start();
        if (dockOwner != null) {
            dockListener =
                    new ComponentAdapter() {
                        public void componentMoved(ComponentEvent e) {
                            alignWithOwner();
                        }

                        public void componentResized(ComponentEvent e) {
                            alignWithOwner();
                        }
                    };
            ownerListener =
                    new WindowAdapter() {
                        public void windowClosed(WindowEvent e) {
                            if (e.getWindow() == dockOwner) dispose();
                        }

                        public void windowActivated(WindowEvent e) {
                            activateGroup(e.getWindow(), e.getOppositeWindow());
                        }
                    };
            dockOwner.addComponentListener(dockListener);
            dockOwner.addWindowListener(ownerListener);
            addWindowListener(ownerListener);
            alignWithOwner();
        }
    }

    private JButton button(JToolBar bar, String label, Runnable action) {
        JButton b = new JButton(label);
        b.addActionListener(
                e -> {
                    if (!busy) action.run();
                });
        controls.add(b);
        bar.add(b);
        return b;
    }

    private void refreshCharacterLabel() {
        Computer c = current.get();
        String label =
                (c instanceof jemu.system.cpc.CPC || c instanceof jemu.system.cpc.CPCPlus)
                        ? "AMSCII..."
                        : "PETSCII...";
        if (characterButton != null && !label.equals(characterButton.getText()))
            characterButton.setText(label);
    }

    private void bind(String key, String name, Runnable action) {
        editor.getInputMap().put(KeyStroke.getKeyStroke(key), name);
        editor.getActionMap()
                .put(
                        name,
                        new AbstractAction() {
                            public void actionPerformed(ActionEvent e) {
                                if (!busy) action.run();
                            }
                        });
    }

    private void title() {
        Computer c = current.get();
        setTitle(
                "JEMU BASIC Workbench — "
                        + (c == null ? "no system" : c.getName())
                        + " — "
                        + (file == null ? "untitled" : file.getFileName())
                        + (dirty ? " *" : ""));
    }

    private boolean discard() {
        return !dirty
                || JOptionPane.showConfirmDialog(
                                this,
                                "Discard unsaved editor changes?",
                                "BASIC Workbench",
                                JOptionPane.YES_NO_OPTION)
                        == JOptionPane.YES_OPTION;
    }

    private BasicMachine machine() {
        Computer c = current.get();
        if (!supports(c))
            throw new IllegalStateException("Select a CPC or C64 and boot to BASIC first.");
        if (attached != null && attached != c) {
            versions.clear();
            attached = c;
        } else attached = c;
        return new BasicMachine(c);
    }

    private interface Job<T> {
        T run(BasicMachine m) throws Exception;
    }

    private <T> void task(String label, Job<T> job, java.util.function.Consumer<T> done) {
        final BasicMachine m;
        try {
            m = machine();
        } catch (Exception e) {
            failure(e);
            return;
        }
        busy = true;
        editor.setEditable(false);
        for (AbstractButton b : controls) b.setEnabled(false);
        status.setText(label + "...");
        new SwingWorker<T, Void>() {
            protected T doInBackground() throws Exception {
                if (current.get() != m.computer)
                    throw new IllegalStateException("System changed; retry on the new machine");
                return job.run(m);
            }

            protected void done() {
                try {
                    T value = get();
                    if (current.get() != m.computer)
                        throw new IllegalStateException("System changed during operation");
                    done.accept(value);
                } catch (Exception e) {
                    Throwable cause = e.getCause();
                    failure(cause == null ? e : cause);
                } finally {
                    busy = false;
                    editor.setEditable(true);
                    for (AbstractButton b : controls) b.setEnabled(true);
                    title();
                }
            }
        }.execute();
    }

    private void failure(Throwable e) {
        status.setText("Error: " + e.getMessage());
        JOptionPane.showMessageDialog(
                this, e.getMessage(), "BASIC Workbench", JOptionPane.ERROR_MESSAGE);
    }

    private void send(boolean run) {
        String text = editor.getText();
        task(
                run ? "Sending and running" : "Sending",
                m -> {
                    byte[] b = m.send(text);
                    if (run) m.run();
                    return b;
                },
                b -> {
                    remember(text, run ? "RUN" : "Sent");
                    hex(b);
                    status.setText(
                            b.length
                                    + " bytes transferred"
                                    + (run
                                            ? "; RUN queued."
                                            : ". Variables cleared, as after NEW."));
                });
    }

    private void pull() {
        if (dirty && !discard()) return;
        task(
                "Reading BASIC",
                m -> m.get(),
                text -> {
                    editor.setText(text);
                    dirty = false;
                    remember(text, "Read from machine");
                    status.setText("Program read from emulated RAM.");
                });
    }

    private void stopBasic() {
        task(
                "Sending BASIC break",
                m -> {
                    m.paused(
                            () -> {
                                m.key(editor, true);
                                return null;
                            });
                    try {
                        m.computer.start();
                        Thread.sleep(220);
                    } finally {
                        m.paused(
                                () -> {
                                    m.key(editor, false);
                                    return null;
                                });
                    }
                    return null;
                },
                v ->
                        status.setText(
                                "Break sent (Esc / RUN-STOP). On CPC, press Stop again if required."));
    }

    private void inspect() {
        task(
                "Reading variables",
                m -> m.variables(),
                text -> {
                    variables.setText(text);
                    status.setText("Scalar variables refreshed.");
                });
    }

    private void remember(String text, String source) {
        BasicMachine m = machine();
        if (versions.size() > 0 && versions.lastElement().text.equals(text)) return;
        versions.addElement(
                new Version(text, String.format("%tT — %s", new Date(), source), m.cpc));
        while (versions.size() > 100) versions.remove(0);
        history.setSelectedIndex(versions.size() - 1);
    }

    private void restore() {
        Version v = history.getSelectedValue();
        if (v == null) return;
        if (dirty && !discard()) return;
        BasicMachine m;
        try {
            m = machine();
        } catch (Exception e) {
            failure(e);
            return;
        }
        if (v.cpc != m.cpc) {
            failure(new IllegalStateException("This version uses a different BASIC dialect"));
            return;
        }
        task(
                "Restoring BASIC",
                a -> a.send(v.text),
                b -> {
                    editor.setText(v.text);
                    dirty = true;
                    hex(b);
                    status.setText(
                            "Program restored; execution state and variables are not restored.");
                });
    }

    private void open() {
        if (!discard()) return;
        JFileChooser chooser = new JFileChooser(file == null ? null : file.toFile());
        chooser.setFileFilter(
                new javax.swing.filechooser.FileNameExtensionFilter(
                        "BASIC source / tokenized program", "bas", "txt", "prg"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            Path p = chooser.getSelectedFile().toPath();
            byte[] b = Files.readAllBytes(p);
            String text;
            boolean binary = p.toString().toLowerCase(Locale.ROOT).endsWith(".prg");
            for (byte v : b) if (v == 0) binary = true;
            if (binary) {
                BasicMachine m = machine();
                int start = m.cpc ? 0x170 : BasicCodec.word(b, 0);
                if (!m.cpc) b = Arrays.copyOfRange(b, 2, b.length);
                else if (b.length >= 128) {
                    int sum = 0;
                    for (int i = 0; i < 67; i++) sum += b[i] & 255;
                    if ((sum & 65535) == BasicCodec.word(b, 67))
                        b = Arrays.copyOfRange(b, 128, b.length);
                }
                text = m.codec.decode(b, start);
                file = null;
            } else {
                text = new String(b, StandardCharsets.UTF_8);
                file = p;
            }
            editor.setText(text.startsWith("\uFEFF") ? text.substring(1) : text);
            dirty = binary;
            undo.discardAllEdits();
            title();
        } catch (Exception e) {
            failure(e);
        }
    }

    private void exportBinary() {
        try {
            BasicMachine m = machine();
            int start = m.cpc ? 0x170 : 0x801;
            byte[] data = m.codec.encode(editor.getText(), start);
            if (!m.cpc) {
                byte[] prg = new byte[data.length + 2];
                prg[0] = 1;
                prg[1] = 8;
                System.arraycopy(data, 0, prg, 2, data.length);
                data = prg;
            }
            JFileChooser chooser = new JFileChooser();
            chooser.setSelectedFile(new File(m.cpc ? "program-tokenized.bas" : "program.prg"));
            if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
            Path p = chooser.getSelectedFile().toPath();
            if (Files.exists(p)
                    && JOptionPane.showConfirmDialog(
                                    this,
                                    "Replace " + p.getFileName() + "?",
                                    "Export BASIC",
                                    JOptionPane.YES_NO_OPTION)
                            != JOptionPane.YES_OPTION) return;
            Files.write(p, data);
            status.setText(
                    "Exported "
                            + data.length
                            + " bytes"
                            + (m.cpc
                                    ? " (raw tokenized CPC BASIC, no AMSDOS header)"
                                    : " (C64 PRG)"));
        } catch (Exception e) {
            failure(e);
        }
    }

    private void save() {
        Path target = file;
        if (target == null) {
            JFileChooser chooser = new JFileChooser();
            chooser.setSelectedFile(new File("program.bas"));
            if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
            target = chooser.getSelectedFile().toPath();
            if (Files.exists(target)
                    && JOptionPane.showConfirmDialog(
                                    this,
                                    "Replace " + target.getFileName() + "?",
                                    "Save BASIC",
                                    JOptionPane.YES_NO_OPTION)
                            != JOptionPane.YES_OPTION) return;
        }
        try {
            Files.write(target, editor.getText().getBytes(StandardCharsets.UTF_8));
            file = target;
            dirty = false;
            title();
            status.setText("Saved " + file);
        } catch (Exception e) {
            failure(e);
        }
    }

    private void hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < b.length; i++) {
            if (i % 16 == 0) s.append(String.format("%04X  ", i));
            s.append(String.format("%02X ", b[i] & 255));
            if (i % 16 == 15) s.append('\n');
        }
        bytes.setText(s.toString());
        bytes.setCaretPosition(0);
    }

    private void highlight() {
        if (busy) return;
        Computer c = current.get();
        if (!supports(c)) return;
        BasicCodec codec = new BasicCodec(!(c instanceof jemu.system.c64.C64));
        StyledDocument doc = editor.getStyledDocument();
        // JTextPane.getText() may expand LF to CRLF on Windows. Styles use
        // document offsets, so read the document itself for exact positions.
        String text;
        try {
            text = doc.getText(0, doc.getLength());
        } catch (BadLocationException e) {
            return;
        }
        styling = true;
        try {
            colorize(doc, text, codec, !(c instanceof jemu.system.c64.C64));
        } finally {
            styling = false;
        }
        try {
            int start = c instanceof jemu.system.c64.C64 ? 0x801 : 0x170;
            byte[] b = codec.encode(text, start);
            hex(b);
            status.setText(b.length + " tokenized bytes — Send/Get: BASIC must be at Ready.");
        } catch (Exception e) {
            status.setText(e.getMessage());
        }
    }

    static void colorize(StyledDocument doc, String text, BasicCodec codec, boolean cpc) {
        doc.setCharacterAttributes(
                0,
                doc.getLength(),
                style(jemu.ui.ToolTheme.color(Color.BLACK, jemu.ui.ToolTheme.TEXT), false),
                true);
        String pattern =
                "(?im)^\\h*\\d+|\"[^\"\\r\\n]*(?:\"|$)|\\bREM\\b[^\\r\\n]*"
                        + (cpc ? "|'[^\\r\\n]*" : "")
                        + "|[A-Za-z_][A-Za-z_0-9]*[$%!?]?|\\?|&(?:[Xx][01]+|[Hh]?[0-9A-Fa-f]+)|(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[Ee][+-]?[0-9]+)?";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(pattern).matcher(text);
        while (m.find()) {
            String w = m.group(), u = w.toUpperCase(Locale.ROOT);
            Color color;
            boolean bold = false;
            if (w.startsWith("\""))
                color = jemu.ui.ToolTheme.color(new Color(150, 65, 15), new Color(0xE6B078));
            else if (u.startsWith("REM") && u.matches("REM(?:\\W.*)?") || cpc && w.startsWith("'"))
                color = jemu.ui.ToolTheme.color(Color.GRAY, jemu.ui.ToolTheme.MUTED);
            else if (w.equals("?") || codec.keywords().contains(u)) {
                color = jemu.ui.ToolTheme.color(new Color(30, 60, 185), new Color(0x7DBAFF));
                bold = true;
            } else if (w.matches("\\h*\\d+")
                    && (m.start() == 0 || text.charAt(m.start() - 1) == '\n'))
                color = jemu.ui.ToolTheme.color(Color.GRAY, jemu.ui.ToolTheme.MUTED);
            else if (Character.isDigit(w.charAt(0)) || w.charAt(0) == '.' || w.charAt(0) == '&')
                color = jemu.ui.ToolTheme.color(new Color(0, 115, 90), new Color(0x85D5B2));
            else continue;
            doc.setCharacterAttributes(m.start(), m.end() - m.start(), style(color, bold), true);
            if (w.startsWith("\"")) {
                java.util.regex.Matcher codes =
                        java.util.regex.Pattern.compile("\\{[^}\\r\\n]+\\}").matcher(w);
                while (codes.find())
                    doc.setCharacterAttributes(
                            m.start() + codes.start(),
                            codes.end() - codes.start(),
                            style(
                                    jemu.ui.ToolTheme.color(
                                            new Color(135, 45, 160), new Color(0xD6A0ED)),
                                    false),
                            true);
            }
        }
    }

    private static SimpleAttributeSet style(Color color, boolean bold) {
        SimpleAttributeSet s = new SimpleAttributeSet();
        StyleConstants.setForeground(s, color);
        StyleConstants.setBold(s, bold);
        return s;
    }

    private void closeRemote() {
        if (remote != null) {
            try {
                remote.close();
            } catch (IOException ignored) {
            }
            remote = null;
        }
    }

    private boolean groupWindow(Window window) {
        for (Window w = window; w != null; w = w.getOwner())
            if (w == this || w == dockOwner) return true;
        return false;
    }

    private void activateGroup(Window active, Window previous) {
        if (raisingGroup
                || dockOwner == null
                || !isVisible()
                || !dockOwner.isVisible()
                || groupWindow(previous)) return;
        for (Window window : Window.getWindows())
            if (window instanceof Dialog
                    && ((Dialog) window).isModal()
                    && window.isVisible()
                    && groupWindow(window)) return;
        Window companion = active == this ? dockOwner : this;
        raisingGroup = true;
        try {
            if (companion instanceof Frame) {
                Frame frame = (Frame) companion;
                frame.setExtendedState(frame.getExtendedState() & ~Frame.ICONIFIED);
            }
            boolean requestFocus = companion.isAutoRequestFocus();
            companion.setAutoRequestFocus(false);
            try {
                companion.toFront();
            } finally {
                companion.setAutoRequestFocus(requestFocus);
            }
            // Keep keyboard input in the window the user actually activated.
            active.toFront();
        } finally {
            if (activationGuard != null) activationGuard.stop();
            activationGuard =
                    new javax.swing.Timer(
                            150,
                            e -> {
                                raisingGroup = false;
                            });
            activationGuard.setRepeats(false);
            activationGuard.start();
        }
    }
    /** Repacking may resize the emulator, but an open workbench anchors its top-left. */
    public static void packEmulatorWindow(Window owner) {
        if (owner == null) return;
        boolean keep = false;
        for (Window window : Window.getWindows())
            if (window instanceof BasicWorkbench
                    && window.isVisible()
                    && ((BasicWorkbench) window).dockOwner == owner) {
                keep = true;
                break;
            }
        Point location = owner.getLocation();
        owner.pack();
        if (keep) owner.setLocation(location);
        else {
            Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
            owner.setLocation(
                    (screen.width - owner.getWidth()) / 2, (screen.height - owner.getHeight()) / 2);
        }
    }

    private static int invisibleFrameEdge(Window window, boolean right) {
        // Windows resize frames extend outside the painted border. Align painted
        // edges, rather than leaving both invisible resize margins between windows.
        if (!System.getProperty("os.name", "").startsWith("Windows") || !window.isDisplayable())
            return 0;
        Insets frame = window.getInsets();
        return Math.max(0, (right ? frame.right : frame.left) - 1);
    }

    private void alignWithOwner() {
        if (dockOwner == null || !docked.isSelected()) return;
        Rectangle bounds = dockOwner.getBounds();
        GraphicsConfiguration config = dockOwner.getGraphicsConfiguration();
        Rectangle screen = config.getBounds();
        Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(config);
        int x =
                bounds.x
                        + bounds.width
                        - invisibleFrameEdge(dockOwner, true)
                        - invisibleFrameEdge(this, false)
                        + 1;
        int right = screen.x + screen.width - insets.right, available = right - x;
        // Change only this tool window. Never move or resize the emulator.
        int width = Math.min(790, Math.max(300, available));
        setLocationByPlatform(false);
        setBounds(x, bounds.y, width, bounds.height);
        if (available < 300)
            status.setText("Not enough space on the right; move JEMU left or disable Dock right.");
    }

    @Override
    public void setVisible(boolean visible) {
        super.setVisible(visible);
        if (visible) alignWithOwner();
    }

    @Override
    public void dispose() {
        syntax.stop();
        if (characterLabelTimer != null) characterLabelTimer.stop();
        if (activationGuard != null) activationGuard.stop();
        closeRemote();
        if (dockOwner != null) {
            dockOwner.removeComponentListener(dockListener);
            dockOwner.removeWindowListener(ownerListener);
            removeWindowListener(ownerListener);
        }
        super.dispose();
    }
}
