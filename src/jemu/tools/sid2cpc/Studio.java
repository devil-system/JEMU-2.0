/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides Studio functionality for the sid2cpc tool.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc;

import javax.swing.*;
import javax.swing.border.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.*;
import java.util.concurrent.*;
import jemu.tools.sid2cpc.emulation.system.c64.SIDFile;

public final class Studio extends JFrame {
    private javax.swing.Timer uiTimer;
    private boolean disposed;
    final JLabel title = new JLabel("Open a SID to begin"),
            details = new JLabel("JEMU SID -> AY"),
            summary = new JLabel("No conversion yet"),
            time = new JLabel("00:00");
    final JButton open = new JButton("Open SID..."),
            convert = new JButton("Convert to AY"),
            cancel = new JButton("Cancel"),
            listen = new JButton("Listen AY"),
            originalButton = new JButton("Original SID"),
            stop = new JButton("Stop"),
            export = new JButton("Export...");
    final JSpinner sidLevel = new JSpinner(new SpinnerNumberModel(80, 0, 100, 5));
    final JSpinner song = new JSpinner(new SpinnerNumberModel(1, 1, 1, 1)),
            duration =
                    new JSpinner(
                            new SpinnerNumberModel(
                                    Integer.valueOf(600),
                                    Integer.valueOf(10),
                                    null,
                                    Integer.valueOf(30)));
    final JComboBox<String>
            profile =
                    new JComboBox<String>(
                            new String[] {
                                "SID-like", "SID Expressive", "SID Noise Gate", "Original", "Metal"
                            }),
            format = new JComboBox<String>(new String[] {"DSK - CPC 128K", "CPR - Plus 64K"}),
            routing = new JComboBox<String>(new String[] {"Manual voices", "Automatic 6 -> 3"});
    final JComboBox<String> voiceA = new JComboBox<String>(),
            voiceB = new JComboBox<String>(),
            voiceC = new JComboBox<String>();
    final JTextArea log = new JTextArea();
    final JProgressBar progress = new JProgressBar(0, 100);
    final StudioSettings preferences = new StudioSettings();
    final AudioPreview audio = new AudioPreview();
    final OriginalPreview original = new OriginalPreview();
    final ChannelDisplay meter = new ChannelDisplay();
    Path input;
    Conversion.Result result;
    SwingWorker<Conversion.Result, Void> worker;
    boolean busy, updating;
    int chips = 1;

    public static void theme() {
        Color bg = new Color(25, 29, 35),
                fg = new Color(229, 235, 240),
                field = new Color(39, 45, 54);
        for (String k :
                new String[] {"Panel.background", "OptionPane.background", "Viewport.background"})
            UIManager.put(k, bg);
        for (String k :
                new String[] {
                    "Label.foreground",
                    "Button.foreground",
                    "TextField.foreground",
                    "TextArea.foreground",
                    "ComboBox.foreground",
                    "FormattedTextField.foreground"
                }) UIManager.put(k, fg);
        for (String k :
                new String[] {
                    "Button.background",
                    "TextField.background",
                    "TextArea.background",
                    "ComboBox.background",
                    "FormattedTextField.background",
                    "ScrollPane.background"
                }) UIManager.put(k, field);
        UIManager.put("TextField.caretForeground", fg);
        UIManager.put("TextArea.caretForeground", fg);
        UIManager.put("ProgressBar.foreground", new Color(63, 191, 163));
        UIManager.put("OptionPane.messageForeground", fg);
        UIManager.put("OptionPane.foreground", fg);
        UIManager.put("Label.font", new Font("SansSerif", Font.PLAIN, 13));
    }

    public Studio() {
        super("SID2CPC Studio - Devil-System");
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setMinimumSize(new Dimension(850, 750));
        setSize(980, 960);
        setLocationRelativeTo(null);
        audio.setDisplay(meter);
        original.setDisplay(meter);
        if (!preferences.getBoolean("sidLevel80Migrated", false)) {
            preferences.putInt("sidPreviewLevel", 80);
            preferences.putBoolean("sidLevel80Migrated", true);
        }
        sidLevel.setValue(Math.max(0, Math.min(100, preferences.getInt("sidPreviewLevel", 80))));
        original.setGain((Integer) sidLevel.getValue() / 100.0);
        JPanel root = new JPanel(new BorderLayout(16, 16));
        root.setBorder(new EmptyBorder(24, 24, 20, 24));
        setContentPane(root);
        JPanel header = new JPanel(new BorderLayout());
        JLabel brand = new JLabel("SID2CPC");
        brand.setFont(new Font("SansSerif", Font.BOLD, 32));
        brand.setForeground(new Color(63, 191, 163));
        header.add(brand, BorderLayout.WEST);
        header.add(new JLabel("C64 MUSIC, CPC VOICES / JAVA 8"), BorderLayout.EAST);
        root.add(header, BorderLayout.NORTH);
        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        root.add(body, BorderLayout.CENTER);
        JPanel info = new JPanel(new BorderLayout(12, 8));
        info.setBorder(card("SOURCE"));
        title.setFont(new Font("SansSerif", Font.BOLD, 21));
        JPanel labels = new JPanel(new GridLayout(2, 1, 0, 7));
        labels.add(title);
        labels.add(details);
        info.add(labels, BorderLayout.CENTER);
        JPanel ow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 10));
        ow.add(open);
        info.add(ow, BorderLayout.EAST);
        info.setMaximumSize(new Dimension(Integer.MAX_VALUE, 100));
        body.add(info);
        body.add(Box.createVerticalStrut(12));
        JPanel settings =
                grid(
                        "CONVERSION",
                        new String[] {
                            "Subtune", "Maximum seconds", "Sound profile", "Export target"
                        },
                        song,
                        duration,
                        profile,
                        format);
        body.add(settings);
        body.add(Box.createVerticalStrut(12));
        body.add(
                grid(
                        "SID VOICES -> AY",
                        new String[] {"Routing", "AY A", "AY B", "AY C"},
                        routing,
                        voiceA,
                        voiceB,
                        voiceC));
        body.add(Box.createVerticalStrut(12));
        updateVoices(1);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        for (JButton b : new JButton[] {convert, cancel, originalButton, listen, stop, export})
            buttons.add(b);
        buttons.add(time);
        buttons.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));
        body.add(buttons);
        body.add(Box.createVerticalStrut(10));
        body.add(summary);
        body.add(Box.createVerticalStrut(8));
        meter.setMaximumSize(new Dimension(Integer.MAX_VALUE, 145));
        meter.setPreferredSize(new Dimension(700, 145));
        body.add(meter);
        JComboBox<String> effect = new JComboBox<String>(ChannelDisplay.MODES);
        effect.setSelectedIndex(Math.max(0, Math.min(4, preferences.getInt("channelEffect", 0))));
        meter.setMode(effect.getSelectedIndex());
        effect.addActionListener(
                e -> {
                    meter.setMode(effect.getSelectedIndex());
                    preferences.putInt("channelEffect", effect.getSelectedIndex());
                });
        JPanel visualControls = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        visualControls.add(new JLabel("Channel display"));
        visualControls.add(effect);
        visualControls.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
        body.add(visualControls);
        progress.setStringPainted(true);
        progress.setMaximumSize(new Dimension(Integer.MAX_VALUE, 22));
        body.add(progress);
        body.add(Box.createVerticalStrut(10));
        JPanel levelPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        levelPanel.add(new JLabel("Original SID level"));
        levelPanel.add(sidLevel);
        levelPanel.add(new JLabel("%"));
        levelPanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
        body.add(levelPanel);
        body.add(Box.createVerticalStrut(8));
        log.setEditable(false);
        log.setFont(new Font("Monospaced", Font.PLAIN, 12));
        log.setLineWrap(true);
        log.setWrapStyleWord(true);
        JScrollPane scroll = new JScrollPane(log);
        scroll.setBorder(card("ACTIVITY"));
        scroll.setPreferredSize(new Dimension(800, 190));
        scroll.setMinimumSize(new Dimension(200, 120));
        body.add(scroll);
        JPanel footer = new JPanel(new BorderLayout());
        footer.add(new JLabel("EMBEDDED JEMU / JAVA Z80 ASSEMBLER"), BorderLayout.WEST);
        root.add(footer, BorderLayout.SOUTH);
        for (Component c : body.getComponents())
            if (c instanceof JComponent) ((JComponent) c).setAlignmentX(Component.LEFT_ALIGNMENT);
        open.addActionListener(e -> openFile());
        convert.addActionListener(e -> capture());
        cancel.addActionListener(
                e -> {
                    if (worker != null) worker.cancel(true);
                });
        listen.addActionListener(
                e -> {
                    original.stop();
                    if (result != null) audio.play(result, this::append);
                });
        originalButton.addActionListener(
                e -> {
                    audio.stop();
                    if (input != null) {
                        original.setVoices(
                                new int[] {
                                    voiceA.getSelectedIndex(),
                                    voiceB.getSelectedIndex(),
                                    voiceC.getSelectedIndex()
                                });
                        original.play(input, (Integer) song.getValue(), this::append);
                    }
                });
        stop.addActionListener(
                e -> {
                    audio.stop();
                    original.stop();
                });
        export.addActionListener(e -> save());
        sidLevel.addChangeListener(
                e -> {
                    int level = (Integer) sidLevel.getValue();
                    original.setGain(level / 100.0);
                    preferences.putInt("sidPreviewLevel", level);
                });
        song.addChangeListener(e -> invalidateResult());
        duration.addChangeListener(e -> invalidateResult());
        profile.addActionListener(e -> invalidateResult());
        routing.addActionListener(
                e -> {
                    invalidateResult();
                    voiceState();
                });
        voiceA.addActionListener(e -> invalidateResult());
        voiceB.addActionListener(e -> invalidateResult());
        voiceC.addActionListener(e -> invalidateResult());
        uiTimer =
                new javax.swing.Timer(
                        40,
                        e -> {
                            meter.repaint();
                            if (result != null) {
                                int frame = Math.min(audio.frame(), result.count() - 1);
                                time.setText(
                                        String.format(
                                                "%02d:%02d", frame / 3000, (frame / 50) % 60));
                            }
                            stop.setEnabled(audio.isPlaying() || original.isPlaying());
                            listen.setEnabled(result != null && !busy && !audio.isPlaying());
                        });
        uiTimer.start();
        addWindowListener(
                new WindowAdapter() {
                    public void windowClosing(WindowEvent e) {
                        audio.stop();
                        original.stop();
                        if (worker != null) worker.cancel(true);
                    }
                });
        stop.setEnabled(false);
        state(false);
        append(
                "Open a PSID file. Dual SID: choose three voices or automatic reduction. RSID/triple-SID and ROM-dependent IRQ routines remain unsupported.");
    }

    JPanel grid(String caption, String[] names, JComponent... fields) {
        JPanel p = new JPanel(new GridLayout(2, 4, 16, 6));
        p.setBorder(card(caption));
        for (String s : names) p.add(new JLabel(s));
        for (JComponent c : fields) p.add(c);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, 95));
        return p;
    }

    @Override
    public void dispose() {
        disposed = true;
        if (uiTimer != null) uiTimer.stop();
        audio.stop();
        original.stop();
        if (worker != null) worker.cancel(true);
        super.dispose();
    }

    Border card(String name) {
        TitledBorder b =
                BorderFactory.createTitledBorder(
                        BorderFactory.createLineBorder(UIManager.getColor("Separator.foreground")),
                        name);
        b.setTitleColor(UIManager.getColor("Label.foreground"));
        return new CompoundBorder(b, new EmptyBorder(12, 12, 12, 12));
    }

    void append(String s) {
        SwingUtilities.invokeLater(
                () -> {
                    if (disposed) return;
                    log.append(s + "\n");
                    log.setCaretPosition(log.getDocument().getLength());
                });
    }

    void invalidateResult() {
        if (!busy && !updating) {
            audio.stop();
            original.stop();
            result = null;
            summary.setText("Settings changed - convert to update preview");
            state(false);
        }
    }

    void updateVoices(int count) {
        updating = true;
        chips = count;
        voiceA.removeAllItems();
        voiceB.removeAllItems();
        voiceC.removeAllItems();
        for (int i = 0; i < count * 3; i++) {
            String s = "SID " + (i / 3 + 1) + " / " + (char) ('A' + i % 3);
            voiceA.addItem(s);
            voiceB.addItem(s);
            voiceC.addItem(s);
        }
        voiceA.setSelectedIndex(0);
        voiceB.setSelectedIndex(1);
        voiceC.setSelectedIndex(2);
        routing.setSelectedIndex(0);
        updating = false;
        voiceState();
    }

    void voiceState() {
        routing.setEnabled(!busy && chips == 2);
        boolean manual = !busy && routing.getSelectedIndex() == 0;
        voiceA.setEnabled(manual);
        voiceB.setEnabled(manual);
        voiceC.setEnabled(manual);
    }

    void state(boolean work) {
        busy = work;
        open.setEnabled(!work);
        originalButton.setEnabled(!work && input != null);
        song.setEnabled(!work);
        duration.setEnabled(!work);
        profile.setEnabled(!work);
        format.setEnabled(!work);
        convert.setEnabled(!work && input != null);
        cancel.setEnabled(work && worker != null);
        listen.setEnabled(!work && result != null);
        export.setEnabled(!work && result != null);
        voiceState();
    }

    void openFile() {
        JFileChooser c =
                new JFileChooser(preferences.get("sidDirectory", System.getProperty("user.home")));
        c.setFileFilter(new FileNameExtensionFilter("SID music", "sid"));
        if (c.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            Path p = c.getSelectedFile().toPath();
            SIDFile s = Conversion.inspect(p);
            int count = Conversion.chipCount(p);
            audio.stop();
            original.stop();
            result = null;
            input = p;
            preferences.put("sidDirectory", p.toAbsolutePath().getParent().toString());
            updateVoices(count);
            title.setText(s.getTitle());
            details.setText(
                    s.getAuthor() + " / " + s.getReleased() + " / " + count + " SID chip(s)");
            song.setModel(new SpinnerNumberModel(s.getStartSong(), 1, s.getSongs(), 1));
            summary.setText("Ready: " + p.getFileName());
            state(false);
        } catch (Exception e) {
            fail(e);
        }
    }

    void capture() {
        audio.stop();
        original.stop();
        final Path p = input;
        final int tune = (Integer) song.getValue(), seconds = (Integer) duration.getValue();
        final String quality = (String) profile.getSelectedItem();
        final boolean auto = routing.getSelectedIndex() == 1;
        final int[] selected =
                auto
                        ? new int[] {0, 1, 2}
                        : new int[] {
                            voiceA.getSelectedIndex(),
                            voiceB.getSelectedIndex(),
                            voiceC.getSelectedIndex()
                        };
        result = null;
        progress.setValue(0);
        worker =
                new SwingWorker<Conversion.Result, Void>() {
                    protected Conversion.Result doInBackground() throws Exception {
                        return Conversion.convert(
                                p,
                                tune,
                                seconds,
                                quality,
                                selected,
                                auto,
                                Studio.this::append,
                                v -> SwingUtilities.invokeLater(() -> progress.setValue(v)));
                    }

                    protected void done() {
                        if (disposed) return;
                        try {
                            result = get();
                            summary.setText(
                                    String.format(
                                            "%.2f s / %,d frames / %,d packed bytes / %s",
                                            result.count() / 50.0,
                                            result.count(),
                                            result.packed.length,
                                            result.packed.length <= 65536
                                                    ? "DSK or CPR"
                                                    : "CPR recommended"));
                            if (result.packed.length > 65536) format.setSelectedIndex(1);
                        } catch (CancellationException e) {
                            append("Cancelled.");
                        } catch (Exception e) {
                            fail(e);
                        } finally {
                            worker = null;
                            Studio.this.state(false);
                        }
                    }
                };
        state(true);
        worker.execute();
    }

    void save() {
        final boolean cpr = format.getSelectedIndex() == 1;
        JFileChooser c = new JFileChooser();
        c.setSelectedFile(
                new java.io.File(
                        input.getFileName().toString().replaceFirst("(?i)\\.sid$", "")
                                + (cpr ? ".cpr" : ".dsk")));
        if (c.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path path = c.getSelectedFile().toPath();
        String ext = cpr ? ".cpr" : ".dsk";
        if (!path.toString().toLowerCase().endsWith(ext))
            path = path.resolveSibling(path.getFileName() + ext);
        final Path out = path;
        if (Files.exists(out)
                && JOptionPane.showConfirmDialog(
                                this,
                                "Replace " + out.getFileName() + "?",
                                "Existing export",
                                JOptionPane.YES_NO_OPTION)
                        != JOptionPane.YES_OPTION) return;
        final Conversion.Result r = result;
        audio.stop();
        original.stop();
        state(true);
        cancel.setEnabled(false);
        new SwingWorker<Void, Void>() {
            protected Void doInBackground() throws Exception {
                Exporter.export(r, out, cpr, null, Studio.this::append);
                return null;
            }

            protected void done() {
                if (disposed) return;
                try {
                    get();
                    append(
                            cpr
                                    ? "Ready: Plus/GX4000 cartridge (64K)."
                                    : "Ready: CPC 128K disk, RUN\"MUSIC\".");
                } catch (Exception e) {
                    fail(e);
                } finally {
                    Studio.this.state(false);
                }
            }
        }.execute();
    }

    void fail(Exception e) {
        if (disposed) return;
        Throwable c = e instanceof ExecutionException ? e.getCause() : e;
        append("ERROR: " + c.getMessage());
        JTextArea message = new JTextArea(c.getMessage() == null ? c.toString() : c.getMessage());
        message.setEditable(false);
        message.setLineWrap(true);
        message.setWrapStyleWord(true);
        message.setForeground(new Color(229, 235, 240));
        message.setBackground(new Color(25, 29, 35));
        message.setFont(new Font("SansSerif", Font.PLAIN, 14));
        message.setColumns(52);
        message.setRows(4);
        JOptionPane.showMessageDialog(this, message, "SID2CPC", JOptionPane.ERROR_MESSAGE);
    }
}
