/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Silent cartridge-video inspector/player and MP4 conversion front end.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import jemu.core.device.Computer;
import jemu.system.cpc.CPCPlus;
import jemu.system.cpc.CPC;
import jemu.ui.Settings;
import jemu.ui.ToolTheme;

/** Silent cartridge-video inspector/player and MP4 conversion front end. */
public final class PlusVideoFrame extends JFrame {
    private final Supplier<Computer> target;
    private final Consumer<String> load;
    private final JTextField source = new JTextField(),
            output = new JTextField(),
            ffmpeg = new JTextField(Settings.get("PLUS_VIDEO_FFMPEG", "ffmpeg"));
    private final JSpinner start = new JSpinner(new SpinnerNumberModel(0.0, 0.0, 86400.0, .1)),
            duration = new JSpinner(new SpinnerNumberModel(5.0, .1, null, .1)),
            paletteInterval = new JSpinner(new SpinnerNumberModel(12, 1, 120, 1));
    private final int[] intervals = {0, -1, -2, -3};
    private final JComboBox<String> fps =
            new JComboBox<>(new String[] {"8 fps", "7 fps", "6 fps", "5 fps"});
    private final JComboBox<String> format =
            new JComboBox<>(
                    new String[] {
                        "CPR (Plus / GX4000)",
                        "M4 folder (CPC Plus)",
                        "M4 folder (classic CPC)",
                        "V9990 + M4 (256 x 212)",
                        "V9990 + M4 (512 x 212)",
                        "V9990 P1 Patterns + M4 (256 x 212)"
                    });
    private final JSlider brightness = new JSlider(-100, 100, 0),
            saturation = new JSlider(0, 200, 100),
            contrast = new JSlider(0, 200, 100);
    private final JButton resetPicture = new JButton("Reset picture");
    private final JCheckBox monochrome = new JCheckBox("Black & white", false);
    private final JCheckBox halfRows = new JCheckBox("Alternate rows (scanlines)", false);
    private final JCheckBox dithering = new JCheckBox("Ordered dithering", true),
            hold = new JCheckBox("Hold last frame 1 second", true);
    private final JButton previewButton = new JButton("Preview selection");
    private final JButton convert = new JButton("Convert video"),
            open = new JButton("Open CPR / JMV..."),
            play = new JButton("Play / Pause"),
            loadButton = new JButton("Run in emulator"),
            extract = new JButton("Extract frames...");
    private final JProgressBar progress = new JProgressBar();
    private final JLabel status =
            new JLabel("CPC / Plus / V9990 video. Silent output; MP4 audio is omitted.");
    private final JLabel frameInfo = new JLabel(" ");
    private long workVersion;
    private boolean settingRange, fullAfterDuration, convertAfterDuration;
    private String durationInput = "";
    private boolean sourcePreviewFull, previewDirty, previewKeepPosition;
    private String previewInput = "";
    private double previewInputStart;
    private final javax.swing.Timer previewRefresh =
            new javax.swing.Timer(
                    400,
                    e -> {
                        if (convertAfterDuration) {
                            convertAfterDuration = false;
                            convert();
                            return;
                        }
                        if (!source.getText().trim().isEmpty()) {
                            boolean full = fullAfterDuration;
                            fullAfterDuration = false;
                            previewSource(full);
                        }
                    });
    private final JSlider position = new JSlider(0, 0, 0);
    private final Preview preview = new Preview();
    private final javax.swing.Timer timer = new javax.swing.Timer(120, e -> advance());
    private SwingWorker<?, ?> worker;
    private PlusVideoConverter converter;
    private PlusVideoCodec.Clip clip;
    private Path cartridge, runCartridge;
    private PlusVideoCodec.Clip runClip;
    private int frame;
    private boolean updating, holding;
    private long nextFrame;

    public PlusVideoFrame(Supplier<Computer> target, Consumer<String> load) {
        super("JEMU - CPC / Plus / GX4000 video");
        this.target = target;
        this.load = load;
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setLayout(new BorderLayout(6, 6));
        JPanel fields = new JPanel(new GridLayout(0, 1, 3, 3));
        fields.add(pathRow("MP4 / video", source, () -> chooseSource()));
        fields.add(pathRow("Output", output, () -> chooseOutput()));
        fields.add(pathRow("FFmpeg", ffmpeg, () -> chooseFfmpeg()));
        JPanel settings = new JPanel(new FlowLayout(FlowLayout.LEFT));
        fps.setSelectedIndex(0);
        settings.add(new JLabel("Start (s)"));
        settings.add(start);
        settings.add(new JLabel("Length (s)"));
        settings.add(duration);
        settings.add(new JLabel("Encode"));
        settings.add(fps);
        settings.add(format);
        settings.add(new JLabel("Palette interval"));
        settings.add(paletteInterval);
        settings.add(dithering);
        settings.add(hold);
        fields.add(settings);
        JPanel picture = new JPanel(new FlowLayout(FlowLayout.LEFT));
        picture.add(pictureControl("Brightness", brightness));
        picture.add(pictureControl("Saturation", saturation));
        picture.add(pictureControl("Contrast", contrast));
        picture.add(resetPicture);
        picture.add(halfRows);
        picture.add(monochrome);
        monochrome.setToolTipText(
                "16 grayscale levels on Plus/GX4000/V9990; 3 grayscale levels on classic CPC. Applied to preview and export.");
        halfRows.setToolTipText(
                "Encode every other video line; the intervening lines stay black. Full 320x200 display, less transfer and decode work.");
        resetPicture.addActionListener(
                e -> {
                    brightness.setValue(0);
                    saturation.setValue(100);
                    contrast.setValue(100);
                });
        fields.add(picture);
        add(fields, BorderLayout.NORTH);
        preview.setPreferredSize(new Dimension(720, 420));
        add(preview, BorderLayout.CENTER);
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(position, BorderLayout.NORTH);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        buttons.add(previewButton);
        buttons.add(convert);
        buttons.add(open);
        buttons.add(play);
        buttons.add(loadButton);
        buttons.add(extract);
        JButton cancel = new JButton("Cancel conversion");
        buttons.add(cancel);
        bottom.add(buttons, BorderLayout.CENTER);
        JPanel messages = new JPanel(new GridLayout(0, 1));
        messages.add(frameInfo);
        messages.add(progress);
        messages.add(status);
        bottom.add(messages, BorderLayout.SOUTH);
        add(bottom, BorderLayout.SOUTH);
        paletteInterval.setToolTipText(
                "Maximum frames between palettes; scene changes can refresh earlier. Longer intervals reduce colour flicker and cartridge size.");
        fps.setToolTipText(
                "Encoding rate only: 5-8 fps source sampling and preview. Native playback runs as fast as loading/decoding allows.");
        previewButton.addActionListener(e -> previewSource(true));
        convert.addActionListener(e -> convert());
        open.addActionListener(e -> open());
        play.addActionListener(
                e -> {
                    if ((previewDirty
                                    || previewRefresh.isRunning()
                                    || cartridge == null && !sourcePreviewFull)
                            && !source.getText().trim().isEmpty()) {
                        previewSource(true);
                        return;
                    }
                    if (clip != null) {
                        if (timer.isRunning()) timer.stop();
                        else {
                            nextFrame = System.nanoTime();
                            timer.start();
                        }
                    }
                });
        loadButton.addActionListener(e -> runVideo());
        extract.addActionListener(e -> extract());
        cancel.addActionListener(e -> cancel());
        position.addChangeListener(
                e -> {
                    if (!updating && clip != null) {
                        timer.stop();
                        holding = false;
                        if (previewDirty) {
                            frame = position.getValue();
                            updateFrameInfo();
                            schedulePreview(true);
                        } else showFrame(position.getValue());
                    }
                });
        addWindowListener(
                new WindowAdapter() {
                    public void windowClosing(WindowEvent e) {
                        previewRefresh.stop();
                        cancel();
                        timer.stop();
                        dispose();
                    }
                });
        previewRefresh.setRepeats(false);
        fps.addActionListener(e -> schedulePreview(true));
        start.addChangeListener(e -> schedulePreview(false));
        duration.addChangeListener(e -> schedulePreview(false));
        paletteInterval.addChangeListener(e -> schedulePreview(true));
        dithering.addActionListener(e -> schedulePreview(true));
        halfRows.addActionListener(e -> schedulePreview(true));
        monochrome.addActionListener(e -> schedulePreview(true));
        source.getDocument()
                .addDocumentListener(
                        new javax.swing.event.DocumentListener() {
                            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                                durationInput = "";
                                schedulePreview(false);
                            }

                            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                                durationInput = "";
                                schedulePreview(false);
                            }

                            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                                durationInput = "";
                                schedulePreview(false);
                            }
                        });
        timer.setDelay(10);
        buttons();
        ToolTheme.apply(this);
        pack();
        setLocationByPlatform(true);
        format.addActionListener(
                e -> {
                    String text = output.getText();
                    if (format.getSelectedIndex() > 0 && text.endsWith(".cpr"))
                        output.setText(text.substring(0, text.length() - 4) + "-m4");
                    schedulePreview(true);
                });
        if (target.get() instanceof CPC) format.setSelectedIndex(2);
    }

    private PlusVideoConverter configuredConverter() {
        return new PlusVideoConverter()
                .v9990(
                        format.getSelectedIndex() == 3
                                ? 256
                                : format.getSelectedIndex() == 4 ? 512 : 0)
                .v9990Pattern(format.getSelectedIndex() == 5)
                .monochrome(monochrome.isSelected())
                .halfRows(halfRows.isSelected())
                .frameRate(8 - fps.getSelectedIndex())
                .settings(
                        format.getSelectedIndex() == 2,
                        brightness.getValue(),
                        saturation.getValue(),
                        contrast.getValue());
    }

    private JPanel pictureControl(String name, JSlider slider) {
        JPanel p = new JPanel(new BorderLayout(3, 0));
        JLabel value = new JLabel(slider.getValue() + "%");
        value.setPreferredSize(new Dimension(38, 22));
        slider.setPreferredSize(new Dimension(135, 22));
        p.add(new JLabel(name), BorderLayout.WEST);
        p.add(slider, BorderLayout.CENTER);
        p.add(value, BorderLayout.EAST);
        slider.addChangeListener(
                e -> {
                    value.setText(slider.getValue() + "%");
                    if (!slider.getValueIsAdjusting()) schedulePreview(true);
                });
        return p;
    }
    /**
     * Pauses only the mounted export while its open M4 files are replaced. Queue restoration on the
     * EDT even if cancellation interrupts invokeAndWait. That ordering also covers a release
     * callback which is still pending there.
     */
    private final class M4ExportPause implements AutoCloseable {
        private Computer computer;
        private boolean resume;

        void release(Path folder) {
            try {
                SwingUtilities.invokeAndWait(
                        () -> {
                            try {
                                Computer c = target.get();
                                jemu.system.cpc.CPCExtensions extensions =
                                        c instanceof CPC
                                                ? ((CPC) c).getExtensions()
                                                : c instanceof CPCPlus
                                                        ? ((CPCPlus) c).getExtensions()
                                                        : null;
                                if (extensions != null
                                        && extensions.m4.isEnabled()
                                        && extensions.m4.getRoot() != null
                                        && Files.exists(folder)
                                        && Files.isSameFile(extensions.m4.getRoot(), folder)) {
                                    computer = c;
                                    resume = c.isRunning();
                                    c.stop();
                                    extensions.m4.reset();
                                }
                            } catch (IOException ex) {
                                throw new java.io.UncheckedIOException(ex);
                            }
                        });
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new java.util.concurrent.CancellationException();
            } catch (java.lang.reflect.InvocationTargetException ex) {
                throw new IllegalStateException(
                        "Cannot release the active M4 export", ex.getCause());
            }
        }

        @Override
        public void close() {
            SwingUtilities.invokeLater(
                    () -> {
                        if (resume && target.get() == computer) computer.start();
                        resume = false;
                        computer = null;
                    });
        }
    }

    private void runVideo() {
        if (runCartridge == null) return;
        Path saved = runCartridge;
        try {
            if (!Files.isRegularFile(saved))
                throw new IOException("Saved video no longer exists: " + saved);
            Computer computer = target.get();
            if (!(computer instanceof CPC) && !(computer instanceof CPCPlus))
                throw new IOException("Select a CPC or CPC Plus/GX4000 first");
            if (!saved.toString().toLowerCase(Locale.ROOT).endsWith(".jmv")) {
                if (!(computer instanceof CPCPlus))
                    throw new IOException("Classic CPC requires M4 video output");
                load.accept(saved.toAbsolutePath().toString());
                computer.start();
                return;
            }
            if (computer instanceof CPCPlus && ((CPCPlus) computer).isGX4000())
                throw new IOException("Use CPR output on a standalone GX4000");
            if (computer instanceof CPC
                    && !runClip.frames.get(0).classic
                    && !runClip.frames.get(0).v9990)
                throw new IOException(
                        "Re-export using M4 folder (classic CPC) for the normal CPC palette");
            Path folder = saved.toAbsolutePath().getParent();
            byte[] bin = Files.readAllBytes(folder.resolve("PLAYER.BIN"));
            if (bin.length != 16512) throw new IOException("Missing or invalid PLAYER.BIN");
            computer.stop();
            computer.reset();
            jemu.system.cpc.CPCExtensions extensions =
                    computer instanceof CPC
                            ? ((CPC) computer).getExtensions()
                            : ((CPCPlus) computer).getExtensions();
            extensions.m4.mount(folder);
            extensions.setM4Enabled(true);
            if (runClip.frames.get(0).v9990) {
                extensions.v9990.setEnabled(true);
                extensions.setDisplaySource(jemu.system.cpc.CPCExtensions.DisplaySource.V9990);
                extensions.setV9990Stretched(true);
            }
            byte[] payload = Arrays.copyOfRange(bin, 128, bin.length);
            if (computer instanceof CPC)
                ((jemu.system.cpc.CPCMemory) computer.getMemory())
                        .writePhysicalRAM(0, 0x5000, payload);
            else
                ((jemu.system.cpc.CPCPlusMemory) computer.getMemory())
                        .writePhysicalRAM(0, 0x5000, payload);
            ((jemu.core.cpu.Z80) computer.getProcessor()).setPC(0x5000);
            computer.start();
        } catch (Exception ex) {
            error(ex);
        }
    }

    private JPanel pathRow(String title, JTextField field, Runnable choose) {
        JPanel p = new JPanel(new BorderLayout(5, 0));
        JLabel label = new JLabel(title);
        label.setPreferredSize(new Dimension(95, 22));
        p.add(label, BorderLayout.WEST);
        p.add(field, BorderLayout.CENTER);
        JButton browse = new JButton("Browse...");
        browse.addActionListener(
                e -> {
                    if (worker == null) choose.run();
                });
        p.add(browse, BorderLayout.EAST);
        return p;
    }

    private JFileChooser chooser() {
        return new JFileChooser(
                Settings.get("PLUS_VIDEO_DIRECTORY", System.getProperty("user.dir")));
    }

    private void chooseSource() {
        JFileChooser c = chooser();
        c.setFileFilter(
                new FileNameExtensionFilter("Video files", "mp4", "mkv", "avi", "mov", "webm"));
        if (c.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            source.setText(c.getSelectedFile().getAbsolutePath());
            if (output.getText().trim().isEmpty())
                output.setText(
                        source.getText().replaceFirst("(?i)\\.[^.]+$", "")
                                + (format.getSelectedIndex() == 0
                                        ? "-plus.cpr"
                                        : format.getSelectedIndex() == 2
                                                ? "-cpc-m4"
                                                : format.getSelectedIndex() == 3
                                                        ? "-v9990-256"
                                                        : format.getSelectedIndex() == 4
                                                                ? "-v9990-512"
                                                                : format.getSelectedIndex() == 5
                                                                        ? "-v9990-p1"
                                                                        : "-plus-m4"));
            Settings.set("PLUS_VIDEO_DIRECTORY", c.getSelectedFile().getParent());
            previewSource(false);
        }
    }

    private void chooseOutput() {
        JFileChooser c = chooser();
        c.setSelectedFile(
                new File(output.getText().trim().isEmpty() ? "clip.cpr" : output.getText()));
        if (c.showSaveDialog(this) == JFileChooser.APPROVE_OPTION)
            output.setText(c.getSelectedFile().getAbsolutePath());
    }

    private void chooseFfmpeg() {
        JFileChooser c = chooser();
        c.setDialogTitle("Select FFmpeg executable");
        if (c.showOpenDialog(this) == JFileChooser.APPROVE_OPTION)
            ffmpeg.setText(c.getSelectedFile().getAbsolutePath());
    }

    private void open() {
        if (worker != null) return;
        previewRefresh.stop();
        JFileChooser c = chooser();
        c.setFileFilter(new FileNameExtensionFilter("Plus video", "cpr", "jmv"));
        if (c.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path path = c.getSelectedFile().toPath();
        task(
                () -> {
                    PlusVideoCodec.Clip decoded = PlusVideoCodec.read(path);
                    SwingUtilities.invokeLater(() -> setClip(decoded, path));
                    return null;
                },
                "Reading video cartridge...");
    }

    private void schedulePreview(boolean preservePosition) {
        if (settingRange) return;
        timer.stop();
        previewKeepPosition = preservePosition;
        if (preservePosition && clip != null) previewDirty = true;
        previewRefresh.restart();
    }

    private void readDuration(Path input, boolean full) {
        fullAfterDuration = full;
        final PlusVideoConverter job = new PlusVideoConverter();
        final String binary = ffmpeg.getText().trim();
        final long version = workVersion + 1;
        converter = job;
        task(
                () -> {
                    Double seconds = null;
                    try {
                        seconds =
                                job.sourceDuration(
                                        binary,
                                        input,
                                        () -> Thread.currentThread().isInterrupted());
                    } catch (IOException ignored) {
                    }
                    final Double value = seconds;
                    SwingUtilities.invokeLater(
                            () -> {
                                if (workVersion != version || !isDisplayable()) return;
                                durationInput = input.toString();
                                if (value != null) {
                                    settingRange = true;
                                    try {
                                        start.setValue(0.0);
                                        duration.setValue(value);
                                    } finally {
                                        settingRange = false;
                                    }
                                }
                                schedulePreview(false);
                            });
                    return null;
                },
                "Reading video duration...");
    }

    private void previewSource(boolean full) {
        if (worker != null) return;
        previewRefresh.stop();
        try {
            final Path input = Paths.get(source.getText().trim()).toAbsolutePath().normalize();
            if (!Files.isRegularFile(input)) return;
            if (!input.toString().equals(durationInput)) {
                readDuration(input, full);
                return;
            }
            final double from = ((Number) start.getValue()).doubleValue(),
                    selectionLength = ((Number) duration.getValue()).doubleValue();
            final int rate = 8 - fps.getSelectedIndex();
            final boolean sameSource =
                    input.toString().equals(previewInput)
                            && Math.abs(from - previewInputStart) < .000001;
            final boolean keep = clip != null && sameSource && (full || previewKeepPosition);
            final double cursor =
                    keep ? Math.min(frame / clip.fps(), Math.max(0, selectionLength - .000001)) : 0;
            final double readStart = from + (full ? 0 : cursor),
                    length = full ? selectionLength : 1.0 / rate;
            final int pal = ((Number) paletteInterval.getValue()).intValue();
            final boolean dither = dithering.isSelected();
            final String binary = ffmpeg.getText().trim();
            final PlusVideoConverter job = configuredConverter();
            final long version = workVersion + 1;
            converter = job;
            progress.setMaximum((int) Math.ceil(length * rate));
            progress.setValue(0);
            task(
                    () -> {
                        PlusVideoCodec.Clip decoded =
                                job.preview(
                                        binary,
                                        input,
                                        readStart,
                                        length,
                                        pal,
                                        dither,
                                        () -> Thread.currentThread().isInterrupted(),
                                        n ->
                                                SwingUtilities.invokeLater(
                                                        () -> progress.setValue(n)));
                        SwingUtilities.invokeLater(
                                () -> {
                                    if (workVersion != version || !isDisplayable()) return;
                                    if (!full && keep) {
                                        java.util.List<PlusVideoCodec.Frame> edited =
                                                new ArrayList<>(clip.frames);
                                        edited.set(frame, decoded.frames.get(0));
                                        clip =
                                                new PlusVideoCodec.Clip(
                                                        edited,
                                                        clip.ticks,
                                                        0,
                                                        0,
                                                        "Source preview (edited)");
                                        cartridge = null;
                                        previewDirty = true;
                                        preview.image = decoded.frames.get(0).image();
                                        preview.v9990 = decoded.frames.get(0).v9990;
                                        updateFrameInfo();
                                        preview.repaint();
                                        status.setText(
                                                String.format(
                                                        Locale.ROOT,
                                                        "Preview updated at %.3f s; Play resumes from this position.",
                                                        cursor));
                                    } else {
                                        sourcePreviewFull = full;
                                        previewDirty = false;
                                        setClip(decoded, null);
                                        if (full)
                                            showFrame(
                                                    Math.min(
                                                            decoded.frames.size() - 1,
                                                            (int)
                                                                    Math.round(
                                                                            cursor
                                                                                    * decoded
                                                                                            .fps())));
                                    }
                                    previewInput = input.toString();
                                    previewInputStart = from;
                                    previewKeepPosition = true;
                                    if (full) {
                                        nextFrame =
                                                System.nanoTime() + (long) (1e9 / decoded.fps());
                                        timer.start();
                                    }
                                });
                        return null;
                    },
                    String.format(
                            Locale.ROOT,
                            full
                                    ? "Preparing selected preview..."
                                    : "Updating preview at %.3f s...",
                            cursor));
        } catch (Exception ex) {
            error(ex);
        }
    }

    private void convert() {
        if (worker != null) return;
        previewRefresh.stop();
        try {
            if (source.getText().trim().isEmpty()) {
                chooseSource();
                if (source.getText().trim().isEmpty()) return;
                if (worker != null) {
                    convertAfterDuration = true;
                    return;
                }
            }
            if (output.getText().trim().isEmpty()) {
                chooseOutput();
                if (output.getText().trim().isEmpty()) return;
            }
            Path input = Paths.get(source.getText().trim()),
                    out = Paths.get(output.getText().trim());
            final boolean m4 = format.getSelectedIndex() > 0;
            if (!m4 && !out.toString().toLowerCase(Locale.ROOT).endsWith(".cpr"))
                out = Paths.get(out + ".cpr");
            final Path destination = out;
            if (input.toAbsolutePath().normalize().equals(destination.toAbsolutePath().normalize()))
                throw new IOException("Input and output must differ");
            if (Files.exists(destination)
                    && JOptionPane.showConfirmDialog(
                                    this,
                                    m4
                                            ? "Replace PLAYER.BIN, VIDEO.JMV and README.txt in "
                                                    + destination.getFileName()
                                                    + "? Other files are kept."
                                            : "Replace " + destination.getFileName() + "?",
                                    m4 ? "Existing M4 export" : "Existing file",
                                    JOptionPane.YES_NO_OPTION)
                            != JOptionPane.YES_OPTION) return;
            final double from = ((Number) start.getValue()).doubleValue(),
                    length = ((Number) duration.getValue()).doubleValue();
            final int rate = 8 - fps.getSelectedIndex(),
                    interval = intervals[fps.getSelectedIndex()],
                    pal = ((Number) paletteInterval.getValue()).intValue(),
                    end = hold.isSelected() ? 50 : 0;
            final boolean dither = dithering.isSelected();
            final String binary = ffmpeg.getText().trim();
            Settings.set("PLUS_VIDEO_FFMPEG", binary);
            final PlusVideoConverter jobConverter = configuredConverter();
            final long version = workVersion + 1;
            converter = jobConverter;
            progress.setMaximum((int) Math.ceil(length * (8 - fps.getSelectedIndex())));
            progress.setValue(0);
            task(
                    () -> {
                        if (m4) {
                            try (M4ExportPause pause = new M4ExportPause()) {
                                jobConverter.convertM4(
                                        binary,
                                        input,
                                        destination,
                                        from,
                                        length,
                                        pal,
                                        dither,
                                        end,
                                        () -> Thread.currentThread().isInterrupted(),
                                        n -> SwingUtilities.invokeLater(() -> progress.setValue(n)),
                                        () -> pause.release(destination));
                            }
                            PlusVideoCodec.Clip decoded =
                                    PlusVideoM4.read(destination.resolve("VIDEO.JMV"));
                            SwingUtilities.invokeLater(
                                    () -> {
                                        if (workVersion == version && isDisplayable())
                                            setClip(decoded, destination.resolve("VIDEO.JMV"));
                                    });
                            return null;
                        }
                        byte[] data =
                                jobConverter.convert(
                                        binary,
                                        input,
                                        from,
                                        length,
                                        interval,
                                        pal,
                                        dither,
                                        end,
                                        () -> Thread.currentThread().isInterrupted(),
                                        n ->
                                                SwingUtilities.invokeLater(
                                                        () -> progress.setValue(n)));
                        if (Thread.currentThread().isInterrupted())
                            throw new java.util.concurrent.CancellationException();
                        PlusVideoCodec.Clip decoded = PlusVideoCodec.decode(data);
                        PlusVideoConverter.writeAtomic(destination, data);
                        SwingUtilities.invokeLater(
                                () -> {
                                    if (workVersion != version || !isDisplayable()) return;
                                    setClip(decoded, destination);
                                    int wanted = (int) Math.ceil(length * rate);
                                    if (decoded.frames.size() < wanted)
                                        status.setText(
                                                String.format(
                                                        Locale.ROOT,
                                                        "CPR saved: %d / %d requested frames (%.3f s). Stopped at cartridge/frame limit or source end. %s",
                                                        decoded.frames.size(),
                                                        wanted,
                                                        decoded.frames.size() / decoded.fps(),
                                                        destination.getFileName()));
                                });
                        return null;
                    },
                    "Converting silent video at " + rate + " fps for the selected output...");
        } catch (Exception ex) {
            error(ex);
        }
    }

    private interface Work {
        Object run() throws Exception;
    }

    private void task(Work work, String text) {
        workVersion++;
        timer.stop();
        status.setText(text);
        worker =
                new SwingWorker<Object, Void>() {
                    protected Object doInBackground() throws Exception {
                        return work.run();
                    }

                    protected void done() {
                        if (worker != this) return;
                        try {
                            get();
                        } catch (java.util.concurrent.CancellationException ex) {
                            status.setText("Cancelled");
                        } catch (Exception ex) {
                            Throwable cause =
                                    ex instanceof java.util.concurrent.ExecutionException
                                            ? ex.getCause()
                                            : ex;
                            if (cause instanceof java.util.concurrent.CancellationException)
                                status.setText("Cancelled");
                            else error(cause);
                        } finally {
                            if (worker == this) {
                                worker = null;
                                converter = null;
                                buttons();
                            }
                        }
                    }
                };
        buttons();
        worker.execute();
    }

    private void cancel() {
        previewRefresh.stop();
        fullAfterDuration = false;
        convertAfterDuration = false;
        workVersion++;
        if (converter != null) converter.cancel();
        if (worker != null) worker.cancel(true);
    }

    private void setClip(PlusVideoCodec.Clip clip, Path file) {
        this.clip = clip;
        cartridge = file;
        previewDirty = false;
        if (file != null) {
            runCartridge = file.toAbsolutePath();
            runClip = clip;
            try {
                previewInput =
                        Paths.get(source.getText().trim()).toAbsolutePath().normalize().toString();
                previewInputStart = ((Number) start.getValue()).doubleValue();
            } catch (Exception ignored) {
                previewInput = "";
            }
        }
        frame = 0;
        holding = false;
        updating = true;
        position.setMaximum(clip.frames.size() - 1);
        updating = false;
        showFrame(0);
        status.setText(
                String.format(
                        Locale.ROOT,
                        "%s | %d frames | %.2f fps encoded | %d ROM banks (M4: 0) | silent | %s",
                        clip.kind,
                        clip.frames.size(),
                        clip.fps(),
                        clip.bankCount,
                        file == null ? "source preview" : file.getFileName()));
        buttons();
    }

    private void buttons() {
        boolean idle = worker == null;
        monochrome.setEnabled(idle);
        position.setEnabled(idle && clip != null);
        halfRows.setEnabled(idle);
        fps.setEnabled(idle);
        brightness.setEnabled(idle);
        saturation.setEnabled(idle);
        contrast.setEnabled(idle);
        resetPicture.setEnabled(idle);
        previewButton.setEnabled(idle);
        start.setEnabled(idle);
        duration.setEnabled(idle);
        paletteInterval.setEnabled(idle);
        dithering.setEnabled(idle);
        hold.setEnabled(idle);
        convert.setEnabled(idle);
        open.setEnabled(idle);
        play.setEnabled(idle && clip != null);
        loadButton.setEnabled(idle && runCartridge != null);
        loadButton.setToolTipText(
                runCartridge == null
                        ? "Convert or open a saved video first"
                        : "Run saved video: " + runCartridge);
        extract.setEnabled(idle && clip != null && cartridge != null);
        format.setEnabled(idle);
        source.setEditable(idle);
        output.setEditable(idle);
        ffmpeg.setEditable(idle);
    }

    private void showFrame(int n) {
        frame = n;
        preview.image = clip.frames.get(n).image();
        preview.v9990 = clip.frames.get(n).v9990;
        updateFrameInfo();
        updating = true;
        position.setValue(n);
        updating = false;
        preview.repaint();
    }

    private void updateFrameInfo() {
        frameInfo.setText(
                String.format(
                        Locale.ROOT,
                        "Frame %d / %d | %.3f s | %s",
                        frame + 1,
                        clip.frames.size(),
                        frame / clip.fps(),
                        preview.image != null && clip.frames.get(frame).v9990
                                ? preview.image.getWidth()
                                        + " x "
                                        + preview.image.getHeight()
                                        + " V9990"
                                : "320 x 200 preview / 160 x 200 MODE 0"));
    }

    private void advance() {
        if (clip == null || worker != null || previewDirty) return;
        long now = System.nanoTime();
        if (now < nextFrame) return;
        int n = frame + 1;
        long step = (long) (1e9 / clip.fps());
        if (n == clip.frames.size()) {
            if (!holding && clip.hold > 0) {
                holding = true;
                nextFrame = now + (long) clip.hold * 20000000L;
                return;
            }
            holding = false;
            showFrame(0);
            nextFrame = now + step;
        } else {
            showFrame(n);
            nextFrame = now + step;
        }
    }

    private void extract() {
        if (clip == null || worker != null) return;
        JFileChooser c = chooser();
        c.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        c.setDialogTitle("Choose parent folder for a new extraction directory");
        if (c.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path parent = c.getSelectedFile().toPath(),
                dir = parent.resolve(cartridge.getFileName().toString() + "-extracted");
        PlusVideoCodec.Clip decoded = clip;
        Path input = cartridge;
        task(
                () -> {
                    Files.createDirectory(dir);
                    byte[] riff = Files.readAllBytes(input);
                    java.util.List<String> manifest = new ArrayList<>();
                    manifest.add(
                            "frame,pen0,pen1,pen2,pen3,pen4,pen5,pen6,pen7,pen8,pen9,pen10,pen11,pen12,pen13,pen14,pen15");
                    for (int i = 0; i < decoded.frames.size(); i++) {
                        PlusVideoCodec.Frame f = decoded.frames.get(i);
                        String stem = String.format(Locale.ROOT, "frame-%03d", i);
                        Files.write(dir.resolve(stem + ".scr"), f.screen);
                        javax.imageio.ImageIO.write(
                                f.image(), "png", dir.resolve(stem + ".png").toFile());
                        StringBuilder line = new StringBuilder(Integer.toString(i));
                        for (int color : f.palette)
                            line.append(',').append(String.format(Locale.ROOT, "%03X", color));
                        manifest.add(line.toString());
                    }
                    for (int at = 12;
                            !input.toString().toLowerCase(Locale.ROOT).endsWith(".jmv")
                                    && at < riff.length; ) {
                        int len = (int) PlusVideoCodec.u32(riff, at + 4);
                        String tag = new String(riff, at, 4, "US-ASCII");
                        if (tag.matches("cb[0-9]{2}"))
                            Files.write(
                                    dir.resolve(tag + ".bin"),
                                    Arrays.copyOfRange(riff, at + 8, at + 8 + len));
                        at += 8 + len + (len & 1);
                    }
                    Files.write(
                            dir.resolve("frames.csv"),
                            manifest,
                            java.nio.charset.StandardCharsets.UTF_8);
                    SwingUtilities.invokeLater(
                            () ->
                                    status.setText(
                                            "Extracted banks, screens, palettes and PNGs to "
                                                    + dir));
                    return null;
                },
                "Extracting cartridge...");
    }

    private void error(Throwable ex) {
        status.setText("Failed: " + ex.getMessage());
        JOptionPane.showMessageDialog(
                this, ex.getMessage(), "Plus video", JOptionPane.ERROR_MESSAGE);
    }

    private static final class Preview extends JPanel {
        BufferedImage image;
        boolean v9990;

        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            g.setColor(Color.BLACK);
            g.fillRect(0, 0, getWidth(), getHeight());
            if (image != null) {
                int aspectWidth = v9990 ? 4 : image.getWidth(),
                        aspectHeight = v9990 ? 3 : image.getHeight();
                int width = Math.min(getWidth(), getHeight() * aspectWidth / aspectHeight),
                        height = width * aspectHeight / aspectWidth;
                Graphics2D out = (Graphics2D) g.create();
                out.setRenderingHint(
                        RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
                out.drawImage(
                        image,
                        (getWidth() - width) / 2,
                        (getHeight() - height) / 2,
                        width,
                        height,
                        null);
                out.dispose();
            }
        }
    }
}
