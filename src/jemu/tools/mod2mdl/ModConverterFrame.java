/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      JEMU-style Swing frontend, Java 8, no external converter.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.mod2mdl;

import java.awt.*;
import java.nio.file.*;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;
import javax.sound.sampled.*;
import jemu.ui.Settings;

/** JEMU-style Swing frontend, Java 8, no external converter. */
public final class ModConverterFrame extends JFrame {
    private ModConverter.Module module;
    private Path file;
    private int[] channelMasks = new int[0];
    private boolean[] automaticallyExcluded = new boolean[0];
    private boolean updatingChannelSelection;
    private byte[] loadedMdl;
    private ModPreviewPlayer.ModPlayer modPlayer;
    private MdlPreviewPlayer mdlPlayer;
    private final JButton playMod = new JButton("Play MOD"),
            playMdl = new JButton("Play MDL (PCM)"),
            pauseSong = new JButton("Pause / Resume"),
            stopSong = new JButton("Stop playback"),
            openMdl = new JButton("Open MDL...");
    private final JLabel playerStatus = new JLabel("Independent Java playback");
    private final Timer playbackTimer = new Timer(30, e -> updatePlaybackStatus());
    private final TrackerPanel tracker = new TrackerPanel();
    private final JLabel summary = new JLabel("Open a four-channel MOD (15 or 31 instruments).");
    private final JComboBox<String> omitted =
            new JComboBox<String>(
                    new String[] {"Channel 1", "Channel 2", "Channel 3", "Channel 4"});
    private final JComboBox<String> mix =
            new JComboBox<String>(
                    new String[] {
                        "Omit notes; keep global commands",
                        "Fill empty cells in MDL channel 1",
                        "Fill empty cells in MDL channel 2",
                        "Fill empty cells in MDL channel 3"
                    });
    private final JComboBox<String> format =
            new JComboBox<String>(
                    new String[] {
                        "Digitracker512k (D512, 64 patterns)",
                        "Original Digitracker (MDL, 34 patterns)"
                    });
    private final JCheckBox half = new JCheckBox("1:2 resampling"),
            volume = new JCheckBox("Integrate instrument volumes");
    private final JTextArea report = new JTextArea(6, 60);
    private final DefaultTableModel samples =
            new DefaultTableModel(
                    new Object[] {
                        "Include",
                        "#",
                        "Instrument",
                        "Bytes",
                        "Used channels",
                        "Volume",
                        "Loop start",
                        "Loop length"
                    },
                    0) {
                public boolean isCellEditable(int r, int c) {
                    return c == 0 && module != null && module.lengths[r] > 0;
                }

                public Class<?> getColumnClass(int c) {
                    return c == 0 ? Boolean.class : Object.class;
                }
            };
    private final JTable table = new JTable(samples);
    private final JLabel selection = new JLabel("Select an instrument to preview it.");
    private final JLabel includedCount =
            new JLabel("Unused instruments and identical samples are removed automatically.");
    private final JButton preview = new JButton("Preview sample"),
            stop = new JButton("Stop"),
            exclude = new JButton("Exclude selected"),
            include = new JButton("Include selected");
    private final JSpinner sampleRate =
            new JSpinner(new SpinnerNumberModel(8287, 1000, 48000, 100));
    private byte[] previewWave = new byte[0];
    private Clip sampleClip;
    private final JPanel waveform =
            new JPanel() {
                protected void paintComponent(Graphics g) {
                    super.paintComponent(g);
                    int w = getWidth(), h = getHeight();
                    g.setColor(getForeground());
                    g.drawLine(0, h / 2, w, h / 2);
                    if (previewWave.length == 0) return;
                    g.setColor(new Color(60, 155, 210));
                    for (int x = 0; x < w; x++) {
                        int from = x * previewWave.length / w,
                                to = Math.max(from + 1, (x + 1) * previewWave.length / w),
                                min = 64,
                                max = 64;
                        for (int i = from; i < Math.min(to, previewWave.length); i++) {
                            min = Math.min(min, previewWave[i] & 255);
                            max = Math.max(max, previewWave[i] & 255);
                        }
                        g.drawLine(
                                x,
                                h / 2 - (max - 64) * (h - 8) / 128,
                                x,
                                h / 2 - (min - 64) * (h - 8) / 128);
                    }
                }
            };
    private final JButton open = new JButton("Open MOD..."),
            save = new JButton("Convert and save MDL...");

    public ModConverterFrame() {
        super("JEMU - MOD to MDL");
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setLayout(new BorderLayout(8, 8));
        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        JPanel files = new JPanel(new FlowLayout(FlowLayout.LEFT));
        files.add(open);
        files.add(save);
        top.add(files);
        top.add(summary);
        JPanel channels = new JPanel(new FlowLayout(FlowLayout.LEFT));
        channels.add(new JLabel("Remove MOD channel:"));
        channels.add(omitted);
        omitted.setSelectedIndex(2);
        channels.add(mix);
        top.add(channels);
        JPanel options = new JPanel(new FlowLayout(FlowLayout.LEFT));
        options.add(format);
        options.add(half);
        options.add(volume);
        top.add(options);
        top.add(includedCount);
        add(top, BorderLayout.NORTH);
        JPanel playback = new JPanel(new FlowLayout(FlowLayout.LEFT));
        playback.add(playMod);
        playback.add(playMdl);
        playback.add(pauseSong);
        playback.add(stopSong);
        playback.add(openMdl);
        playback.add(playerStatus);
        top.add(playback);
        table.setFillsViewportHeight(true);
        JPanel middle = new JPanel(new BorderLayout(5, 5));
        JSplitPane split =
                new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(table), tracker);
        split.setResizeWeight(0.5);
        split.setDividerLocation(190);
        middle.add(split, BorderLayout.CENTER);
        JPanel audition = new JPanel(new BorderLayout());
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        controls.add(include);
        controls.add(exclude);
        controls.add(preview);
        controls.add(stop);
        controls.add(new JLabel("Sample rate (Hz):"));
        controls.add(sampleRate);
        controls.add(selection);
        audition.add(controls, BorderLayout.NORTH);
        waveform.setPreferredSize(new Dimension(600, 70));
        audition.add(waveform, BorderLayout.CENTER);
        middle.add(audition, BorderLayout.SOUTH);
        add(middle, BorderLayout.CENTER);
        report.setEditable(false);
        report.setLineWrap(true);
        report.setWrapStyleWord(true);
        report.setBorder(BorderFactory.createEmptyBorder(5, 8, 5, 8));
        add(new JScrollPane(report), BorderLayout.SOUTH);
        save.setEnabled(false);
        preview.setEnabled(false);
        playMod.setEnabled(false);
        playMdl.setEnabled(false);
        pauseSong.setEnabled(false);
        open.addActionListener(e -> open());
        save.addActionListener(e -> save());
        preview.addActionListener(e -> preview());
        stop.addActionListener(e -> stopPlayers());
        exclude.addActionListener(e -> selectIncluded(false));
        include.addActionListener(e -> selectIncluded(true));
        table.getSelectionModel()
                .addListSelectionListener(
                        e -> {
                            if (!e.getValueIsAdjusting()) updatePreview();
                        });
        half.addActionListener(e -> updatePreview());
        volume.addActionListener(e -> updatePreview());
        setSize(1040, 720);
        setLocationByPlatform(true);
        playMod.addActionListener(e -> playMod());
        playMdl.addActionListener(e -> playMdl());
        pauseSong.addActionListener(
                e -> {
                    if (modPlayer != null) modPlayer.togglePause();
                    if (mdlPlayer != null) mdlPlayer.togglePause();
                });
        stopSong.addActionListener(e -> stopPlayers());
        openMdl.addActionListener(e -> openMdl());
        samples.addTableModelListener(
                e -> {
                    if (!updatingChannelSelection && e.getColumn() == 0)
                        for (int r = Math.max(0, e.getFirstRow());
                                r <= e.getLastRow() && r < automaticallyExcluded.length;
                                r++) automaticallyExcluded[r] = false;
                    int n = 0;
                    for (int r = 0; r < samples.getRowCount(); r++)
                        if (Boolean.TRUE.equals(samples.getValueAt(r, 0))) n++;
                    includedCount.setText(
                            n
                                    + " instruments selected; unused instruments and identical samples are removed automatically (maximum 16 distinct).");
                });
        omitted.addActionListener(e -> updateChannelSelection());
        mix.addActionListener(e -> updateChannelSelection());
    }

    private JFileChooser chooser() {
        return new JFileChooser(Settings.get("MOD2MDL_DIRECTORY", System.getProperty("user.dir")));
    }

    private void remember(Path p) {
        Settings.set("MOD2MDL_DIRECTORY", p.toAbsolutePath().getParent().toString());
    }

    private void open() {
        JFileChooser c = chooser();
        c.setFileFilter(new FileNameExtensionFilter("Amiga MOD (*.mod)", "mod"));
        if (c.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            Path p = c.getSelectedFile().toPath();
            ModConverter.Module m = ModConverter.read(Files.readAllBytes(p));
            stopPlayers();
            loadedMdl = null;
            file = p;
            module = m;
            tracker.setMod(m);
            remember(p);
            samples.setRowCount(0);
            playMod.setEnabled(true);
            playMdl.setEnabled(true);
            channelMasks = new int[m.instruments];
            automaticallyExcluded = new boolean[m.instruments];
            stopPreview();
            for (int i = 0; i < m.instruments; i++) {
                channelMasks[i] = usedChannelMask(m, i);
                samples.addRow(
                        new Object[] {
                            m.lengths[i] > 0,
                            i + 1,
                            m.names[i],
                            m.lengths[i],
                            usedChannels(channelMasks[i]),
                            m.volumes[i],
                            m.loops[i],
                            m.loopLengths[i]
                        });
            }
            updateChannelSelection();
            summary.setText(
                    String.format(
                            "%s — %d instruments, %d positions, %d patterns, %,d sample bytes",
                            m.title, m.instruments, m.positions, m.patterns, m.sampleBytes));
            report.setText(
                    "Loaded "
                            + p
                            + "\nOutput is headerless MDL, ready for CPCDOS/M4. D512 requires the Digitracker512k player.");
            save.setEnabled(true);
        } catch (Exception ex) {
            error(ex);
        }
    }

    private void save() {
        if (module == null) return;
        JFileChooser c = chooser();
        c.setFileFilter(new FileNameExtensionFilter("Digitracker module (*.mdl)", "mdl"));
        String base = file.getFileName().toString().replaceFirst("(?i)\\.mod$", "");
        c.setSelectedFile(new java.io.File(base + ".MDL"));
        if (c.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path path = c.getSelectedFile().toPath();
        if (!path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".mdl"))
            path = Paths.get(path.toString() + ".MDL");
        if (Files.exists(path)
                && JOptionPane.showConfirmDialog(
                                this,
                                "Replace " + path.getFileName() + "?",
                                "Existing file",
                                JOptionPane.YES_NO_OPTION)
                        != JOptionPane.YES_OPTION) return;
        final Path output = path;
        final ModConverter.Module source = module;
        final ModConverter.Options options = conversionOptions();
        open.setEnabled(false);
        save.setEnabled(false);
        report.setText("Converting...");
        new SwingWorker<ModConverter.Result, Void>() {
            long start = System.nanoTime();

            protected ModConverter.Result doInBackground() throws Exception {
                ModConverter.Result result = ModConverter.convert(source, base, options);
                Files.write(output, result.bytes);
                return result;
            }

            protected void done() {
                try {
                    ModConverter.Result r = get();
                    remember(output);
                    StringBuilder text =
                            new StringBuilder(
                                    String.format(
                                            "Saved %s\n%d instruments, %d patterns, %,d sample bytes; %.1f ms\n",
                                            output,
                                            r.samples,
                                            r.patterns,
                                            r.sampleBytes,
                                            (System.nanoTime() - start) / 1e6));
                    for (String warning : r.warnings) text.append(warning).append('\n');
                    report.setText(text.toString());
                } catch (Exception ex) {
                    error(ex.getCause() == null ? ex : ex.getCause());
                } finally {
                    open.setEnabled(true);
                    save.setEnabled(true);
                }
            }
        }.execute();
    }

    private int usedChannelMask(ModConverter.Module m, int instrument) {
        int mask = 0;
        for (int position = 0; position < m.positions; position++)
            for (int row = 0; row < 64; row++)
                for (int channel = 0; channel < 4; channel++) {
                    int at = m.header + m.orders[position] * 1024 + row * 16 + channel * 4,
                            id = (m.bytes[at] & 240) | ((m.bytes[at + 2] & 240) >>> 4);
                    if (id == instrument + 1) mask |= 1 << channel;
                }
        return mask;
    }

    private String usedChannels(int mask) {
        StringBuilder s = new StringBuilder();
        for (int c = 0; c < 4; c++)
            if ((mask & (1 << c)) != 0) {
                if (s.length() > 0) s.append(", ");
                s.append(c + 1);
            }
        return s.length() == 0 ? "Unused" : s.toString();
    }

    private void updateChannelSelection() {
        if (module == null) return;
        updatingChannelSelection = true;
        try {
            int removed = 1 << omitted.getSelectedIndex();
            for (int r = 0; r < samples.getRowCount(); r++) {
                if (automaticallyExcluded[r]) {
                    samples.setValueAt(true, r, 0);
                    automaticallyExcluded[r] = false;
                }
                if (mix.getSelectedIndex() == 0
                        && channelMasks[r] == removed
                        && Boolean.TRUE.equals(samples.getValueAt(r, 0))) {
                    samples.setValueAt(false, r, 0);
                    automaticallyExcluded[r] = true;
                }
            }
        } finally {
            updatingChannelSelection = false;
        }
    }

    private void selectIncluded(boolean yes) {
        for (int row : table.getSelectedRows())
            if (module != null && module.lengths[row] > 0) samples.setValueAt(yes, row, 0);
    }

    private void updatePreview() {
        int row = table.getSelectedRow();
        ModConverter.Options o = new ModConverter.Options();
        o.halfRate = half.isSelected();
        o.integrateVolumes = volume.isSelected();
        previewWave =
                module != null && row >= 0 && row < module.instruments
                        ? ModConverter.samplePCM(module, row, o)
                        : new byte[0];
        preview.setEnabled(previewWave.length > 0);
        selection.setText(
                row >= 0 && module != null && row < module.instruments
                        ? "Instrument " + (row + 1) + " (converted PCM)"
                        : "Select an instrument to preview it.");
        waveform.repaint();
    }

    private void preview() {
        stopPlayers();
        if (previewWave.length == 0) return;
        try {
            byte[] pcm = new byte[previewWave.length];
            for (int i = 0; i < pcm.length; i++)
                pcm[i] = (byte) (((previewWave[i] & 255) - 64) * 2);
            sampleClip = AudioSystem.getClip();
            sampleClip.open(
                    new AudioFormat(
                            ((Number) sampleRate.getValue()).floatValue(), 8, 1, true, false),
                    pcm,
                    0,
                    pcm.length);
            sampleClip.start();
        } catch (Exception ex) {
            stopPreview();
            error(ex);
        }
    }

    private void stopPreview() {
        if (sampleClip != null) {
            sampleClip.stop();
            sampleClip.close();
            sampleClip = null;
        }
    }

    private ModConverter.Options conversionOptions() {
        ModConverter.Options o = new ModConverter.Options();
        o.omittedChannel = omitted.getSelectedIndex();
        o.mixInto = mix.getSelectedIndex() - 1;
        o.extended = format.getSelectedIndex() == 0;
        o.halfRate = half.isSelected();
        o.integrateVolumes = volume.isSelected();
        if (module != null) {
            o.excludedInstruments = new boolean[module.instruments];
            for (int i = 0; i < module.instruments; i++)
                o.excludedInstruments[i] = !Boolean.TRUE.equals(samples.getValueAt(i, 0));
        }
        return o;
    }

    private void playMod() {
        if (module == null) return;
        stopPlayers();
        try {
            tracker.setMod(module);
            modPlayer = ModPreviewPlayer.fromModule(module);
            modPlayer.start();
            if (!modPlayer.isPlaying())
                throw new IllegalStateException("Cannot open the audio device for MOD preview.");
            playbackTimer.start();
            updatePlaybackStatus();
        } catch (Exception ex) {
            stopPlayers();
            error(ex);
        }
    }

    private void playMdl() {
        stopPlayers();
        try {
            byte[] data = loadedMdl;
            if (module != null) {
                ModConverter.Result converted =
                        ModConverter.convert(
                                module, file.getFileName().toString(), conversionOptions());
                data = converted.bytes;
                StringBuilder details =
                        new StringBuilder("MDL preview uses the current conversion options.\n");
                for (String message : converted.warnings) details.append(message).append('\n');
                report.setText(details.toString());
            }
            if (data == null) return;
            mdlPlayer = new MdlPreviewPlayer(data);
            String[] labels = null;
            if (module != null) {
                labels = new String[3];
                int c = 0;
                for (int original = 0; original < 4; original++)
                    if (original != omitted.getSelectedIndex()) {
                        labels[c] =
                                "MDL "
                                        + (c + 1)
                                        + " (MOD "
                                        + (original + 1)
                                        + (mix.getSelectedIndex() - 1 == c
                                                ? " + " + (omitted.getSelectedIndex() + 1)
                                                : "")
                                        + ")";
                        c++;
                    }
            }
            tracker.setMdl(mdlPlayer, labels);
            mdlPlayer.start();
            playbackTimer.start();
            updatePlaybackStatus();
        } catch (Exception ex) {
            stopPlayers();
            error(ex);
        }
    }

    private void openMdl() {
        JFileChooser c = chooser();
        c.setFileFilter(new FileNameExtensionFilter("Digitracker MDL (*.mdl)", "mdl"));
        if (c.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            Path p = c.getSelectedFile().toPath();
            byte[] data = Files.readAllBytes(p);
            MdlPreviewPlayer display = new MdlPreviewPlayer(data);
            stopPlayers();
            tracker.setMdl(display);
            module = null;
            loadedMdl = data;
            file = p;
            samples.setRowCount(0);
            previewWave = new byte[0];
            waveform.repaint();
            preview.setEnabled(false);
            save.setEnabled(false);
            playMod.setEnabled(false);
            playMdl.setEnabled(true);
            remember(p);
            summary.setText("MDL: " + p.getFileName());
            report.setText("Loaded MDL for independent Java playback.");
        } catch (Exception ex) {
            error(ex);
        }
    }

    private void updatePlaybackStatus() {
        boolean active =
                modPlayer != null && modPlayer.isPlaying()
                        || mdlPlayer != null && mdlPlayer.isPlaying();
        pauseSong.setEnabled(active);
        String failure =
                modPlayer != null
                        ? modPlayer.getError()
                        : mdlPlayer != null ? mdlPlayer.getError() : null;
        if (failure != null) {
            report.setText("Playback error: " + failure);
            stopPlayers();
            return;
        }
        if (!active) {
            playbackTimer.stop();
            playerStatus.setText("Stopped");
            return;
        }
        boolean paused = modPlayer != null ? modPlayer.isPaused() : mdlPlayer.isPaused();
        int order = modPlayer != null ? modPlayer.getOrder() : mdlPlayer.getDisplayOrder(),
                row = modPlayer != null ? modPlayer.getRow() : mdlPlayer.getDisplayRow();
        tracker.follow(order, row);
        playerStatus.setText(
                (modPlayer != null ? "MOD" : "MDL")
                        + (paused ? " paused" : " playing")
                        + " · Position "
                        + order
                        + " / Row "
                        + row);
    }

    private void stopPlayers() {
        playbackTimer.stop();
        stopPreview();
        if (modPlayer != null) {
            modPlayer.stop();
            modPlayer = null;
        }
        if (mdlPlayer != null) {
            mdlPlayer.stop();
            mdlPlayer = null;
        }
        pauseSong.setEnabled(false);
        playerStatus.setText("Stopped");
    }

    @Override
    public void dispose() {
        stopPlayers();
        super.dispose();
    }

    private void error(Throwable ex) {
        report.setText(ex.getMessage());
        JOptionPane.showMessageDialog(
                this, ex.getMessage(), "MOD to MDL", JOptionPane.ERROR_MESSAGE);
    }
}
