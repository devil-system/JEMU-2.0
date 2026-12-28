/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Startup hardware configuration window for the PC486 emulator.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GraphicsEnvironment;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;

/**
 * Startup hardware configuration window for the PC486 emulator.
 *
 * <p>The dialog is intentionally self-contained and package-private, so PC486 can show it before
 * constructing optional devices. The selected values are then applied to device
 * routing/configuration.
 */
public final class PC486HardwareOptions {

    private PC486HardwareOptions() {}

    private static final String THREADED_AUDIO_KEY = "EXTRAS_PC486_THREADED_AUDIO";

    static boolean isThreadedAudioConfigured() {
        return jemu.ui.Settings.getBoolean(THREADED_AUDIO_KEY, false);
    }

    public static final class Options {
        boolean soundBlasterEnabled = true;
        boolean interWaveEnabled;
        boolean threadedAudio;
        boolean fast486Timing;
        boolean runtimeProfile;
        int runtimeDeviceTicks;
        private static final String PROFILE_KEY = "EXTRAS_PC486_RUNTIME_PROFILE";
        private static final String FAST_TIMING_KEY = "EXTRAS_PC486_FAST_486_TIMING";
        private static final String RUNTIME_TICKS_KEY = "EXTRAS_PC486_RUNTIME_DEVICE_TICKS";
        boolean adlibEnabled = true;
        boolean mpuEnabled = true;
        int soundBlasterIrq = 5;
        int soundBlasterDma8 = 1;
        int soundBlasterDma16 = 5;

        boolean mouseEnabled = true;
        boolean serialMouseEnabled = !PC486Mouse.IS_PS2;

        boolean cgaEnabled;
        boolean egaEnabled;
        boolean s3ExtensionsEnabled = true;
        boolean svgaBankingEnabled = true;

        boolean cdromEnabled = true;

        int effectiveRuntimeDeviceTicks() {
            return fast486Timing
                            || System.getProperty("jemu.pc486.extraDeviceTicks.runtime") != null
                    ? runtimeDeviceTicks
                    : 4;
        }

        static Options defaults() {
            Options o = new Options();
            o.threadedAudio = isThreadedAudioConfigured();
            o.interWaveEnabled =
                    getBoolean(
                            "jemu.pc486.experimentalInterWave",
                            jemu.ui.Settings.getBoolean("EXTRAS_PC486_INTERWAVE", false));
            o.runtimeProfile =
                    getBoolean(
                            "jemu.pc486.profile", jemu.ui.Settings.getBoolean(PROFILE_KEY, false));
            o.fast486Timing =
                    getBoolean(
                            "jemu.pc486.shortBranchTiming",
                            jemu.ui.Settings.getBoolean(FAST_TIMING_KEY, false));
            o.runtimeDeviceTicks =
                    Math.max(
                            0,
                            getInt(
                                    "jemu.pc486.extraDeviceTicks.runtime",
                                    jemu.ui.Settings.getInt(RUNTIME_TICKS_KEY, 4)));
            o.soundBlasterEnabled = getBoolean("jemu.pc486.hw.soundBlaster", true);
            o.adlibEnabled = getBoolean("jemu.pc486.hw.adlib", true);
            o.mpuEnabled = getBoolean("jemu.pc486.hw.mpu401", true);
            o.soundBlasterIrq = getInt("jemu.pc486.hw.sbIrq", 5);
            o.soundBlasterDma8 = getInt("jemu.pc486.hw.sbDma8", 1);
            o.soundBlasterDma16 = getInt("jemu.pc486.hw.sbDma16", 5);
            o.mouseEnabled = getBoolean("jemu.pc486.hw.mouse", true);
            o.serialMouseEnabled = getBoolean("jemu.pc486.mouse.serial", !PC486Mouse.IS_PS2);
            o.egaEnabled =
                    getBoolean(
                            "jemu.pc486.video.ega",
                            jemu.ui.Settings.getBoolean("EXTRAS_PC486_EGA", false));
            o.cgaEnabled =
                    getBoolean(
                            "jemu.pc486.video.cga",
                            jemu.ui.Settings.getBoolean("EXTRAS_PC486_CGA", false));
            o.s3ExtensionsEnabled = getBoolean("jemu.pc486.hw.s3", true);
            o.svgaBankingEnabled = getBoolean("jemu.pc486.hw.svga", true);
            o.cdromEnabled = getBoolean("jemu.pc486.hw.cdrom", true);
            o.normalize();
            return o;
        }

        void normalize() {
            if (egaEnabled) cgaEnabled = false;
            if (soundBlasterIrq != 2
                    && soundBlasterIrq != 5
                    && soundBlasterIrq != 7
                    && soundBlasterIrq != 10) {
                soundBlasterIrq = 5;
            }
            if (soundBlasterDma8 != 0 && soundBlasterDma8 != 1 && soundBlasterDma8 != 3) {
                soundBlasterDma8 = 1;
            }
            if (soundBlasterDma16 != 5 && soundBlasterDma16 != 6 && soundBlasterDma16 != 7) {
                soundBlasterDma16 = 5;
            }
            if (!soundBlasterEnabled) {
                adlibEnabled = false;
                mpuEnabled = false;
            }
            if (!s3ExtensionsEnabled) {
                svgaBankingEnabled = false;
            }
        }

        void applySystemProperties() {
            System.setProperty("jemu.pc486.video.ega", Boolean.toString(egaEnabled));
            System.setProperty("jemu.pc486.video.cga", Boolean.toString(cgaEnabled));
            System.setProperty("jemu.pc486.mouse.serial", Boolean.toString(serialMouseEnabled));
        }

        private static boolean getBoolean(String key, boolean def) {
            return Boolean.parseBoolean(System.getProperty(key, Boolean.toString(def)));
        }

        private static int getInt(String key, int def) {
            try {
                return Integer.parseInt(System.getProperty(key, Integer.toString(def)));
            } catch (NumberFormatException ex) {
                return def;
            }
        }
    }

    public static Options defaultsAndApplyProperties() {
        Options options = Options.defaults();
        options.applySystemProperties();
        return options;
    }

    /**
     * Compatibility overload for older PC486.java revisions that expected a returned Options
     * object. It now returns defaults immediately and opens the window non-blocking when requested.
     */
    public static Options showIfRequested(boolean enabled) {
        Options options = defaultsAndApplyProperties();
        showIfRequested(enabled, options, null, null);
        return options;
    }

    public static void showIfRequested(
            boolean enabled,
            final Options options,
            final Runnable applyAction,
            final Runnable resetAction) {
        if (!enabled || GraphicsEnvironment.isHeadless()) {
            return;
        }

        Runnable ui =
                new Runnable() {
                    @Override
                    public void run() {
                        createFrame(options, applyAction, resetAction);
                    }
                };

        if (SwingUtilities.isEventDispatchThread()) {
            ui.run();
        } else {
            SwingUtilities.invokeLater(ui);
        }
    }

    private static void createFrame(
            final Options options, final Runnable applyAction, final Runnable resetAction) {
        final JFrame frame = new JFrame("Hardware-Options");
        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);

        final JCheckBox sbEnabled =
                new JCheckBox("Sound Blaster 16 aktivieren", options.soundBlasterEnabled);
        final JCheckBox interWave =
                new JCheckBox(
                        "Gravis UltraSound PnP (8 MB, experimentell)", options.interWaveEnabled);
        final JCheckBox threadedAudio =
                new JCheckBox(
                        "Audio-Thread (experimentell, PC-Emulator neu starten)",
                        options.threadedAudio);
        final JCheckBox adlibEnabled =
                new JCheckBox("AdLib / OPL2 Ports 388h-38Bh aktivieren", options.adlibEnabled);
        final JCheckBox mpuEnabled =
                new JCheckBox("MPU-401 MIDI 330h/331h aktivieren", options.mpuEnabled);
        final JComboBox irqCombo = new JComboBox(new Integer[] {2, 5, 7, 10});
        irqCombo.setSelectedItem(Integer.valueOf(options.soundBlasterIrq));
        final JComboBox dma8Combo = new JComboBox(new Integer[] {0, 1, 3});
        dma8Combo.setSelectedItem(Integer.valueOf(options.soundBlasterDma8));
        final JComboBox dma16Combo = new JComboBox(new Integer[] {5, 6, 7});
        dma16Combo.setSelectedItem(Integer.valueOf(options.soundBlasterDma16));

        final JCheckBox mouseEnabled =
                new JCheckBox("Maus-Geraet aktivieren", options.mouseEnabled);
        final JCheckBox serialMouseEnabled =
                new JCheckBox("Serielle Maus (COM1) statt PS/2", options.serialMouseEnabled);

        final JComboBox videoCard =
                new JComboBox(
                        new String[] {
                            "S3 VGA/SVGA",
                            "IBM CGA / RGBI (experimentell)",
                            "IBM EGA 256 KB / 5154 (experimentell)"
                        });
        videoCard.setSelectedIndex(options.egaEnabled ? 2 : options.cgaEnabled ? 1 : 0);
        final JCheckBox s3Enabled =
                new JCheckBox("S3 86C864 Erweiterungen aktivieren", options.s3ExtensionsEnabled);
        final JCheckBox openGL =
                new JCheckBox(
                        "Java2D OpenGL (experimentell, JEMU neu starten)",
                        jemu.ui.Settings.getBoolean(jemu.ui.JEMULauncher.OPENGL_SETTING, false));
        final JCheckBox svgaEnabled =
                new JCheckBox("SVGA banked memory aktivieren", options.svgaBankingEnabled);

        final JCheckBox cdromEnabled =
                new JCheckBox("ATAPI CD-ROM aktivieren", options.cdromEnabled);

        final JCheckBox fast486Timing =
                new JCheckBox(
                        "486-Timing für Sprünge und INC/DEC (experimentell)",
                        options.fast486Timing);
        final javax.swing.JSpinner runtimeTicks =
                new javax.swing.JSpinner(
                        new javax.swing.SpinnerNumberModel(
                                options.runtimeDeviceTicks, 0, Integer.MAX_VALUE, 1));
        final JCheckBox runtimeProfile =
                new JCheckBox("CPU-/Video-Profil in der Konsole", options.runtimeProfile);
        JPanel cpuPanel = gridPanel();
        add(cpuPanel, fast486Timing, 0, 0, 2);
        add(
                cpuPanel,
                new JLabel("Zusätzliche Gerätetakte pro Instruktion nach dem BIOS-Start"),
                0,
                1,
                1);
        add(cpuPanel, runtimeTicks, 1, 1, 1);
        add(cpuPanel, runtimeProfile, 0, 2, 2);
        runtimeTicks.setEnabled(fast486Timing.isSelected());
        fast486Timing.addItemListener(e -> runtimeTicks.setEnabled(fast486Timing.isSelected()));
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("CPU", cpuPanel);
        tabs.addTab(
                "Sound",
                soundPanel(
                        sbEnabled,
                        interWave,
                        threadedAudio,
                        adlibEnabled,
                        mpuEnabled,
                        irqCombo,
                        dma8Combo,
                        dma16Combo));
        tabs.addTab("Maus", mousePanel(mouseEnabled, serialMouseEnabled));
        tabs.addTab("Grafik", vgaPanel(videoCard, s3Enabled, svgaEnabled, openGL));
        tabs.addTab("Storage", storagePanel(cdromEnabled));

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton defaults = new JButton("Defaults");
        JButton apply = new JButton("Übernehmen");
        JButton reset = new JButton("Reset & Übernehmen");
        JButton close = new JButton("Schließen");
        buttons.add(defaults);
        buttons.add(apply);
        buttons.add(reset);
        buttons.add(close);

        ActionListener syncEnable =
                new ActionListener() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        boolean sb = sbEnabled.isSelected();
                        adlibEnabled.setEnabled(sb);
                        mpuEnabled.setEnabled(sb);
                        irqCombo.setEnabled(sb);
                        dma8Combo.setEnabled(sb);
                        dma16Combo.setEnabled(sb);
                        serialMouseEnabled.setEnabled(mouseEnabled.isSelected());
                        s3Enabled.setEnabled(videoCard.getSelectedIndex() == 0);
                        svgaEnabled.setEnabled(
                                videoCard.getSelectedIndex() == 0 && s3Enabled.isSelected());
                    }
                };
        sbEnabled.addActionListener(syncEnable);
        mouseEnabled.addActionListener(syncEnable);
        s3Enabled.addActionListener(syncEnable);
        videoCard.addActionListener(syncEnable);
        syncEnable.actionPerformed(null);

        defaults.addActionListener(
                new ActionListener() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        sbEnabled.setSelected(true);
                        interWave.setSelected(false);
                        threadedAudio.setSelected(false);
                        fast486Timing.setSelected(false);
                        runtimeTicks.setValue(4);
                        runtimeProfile.setSelected(false);
                        adlibEnabled.setSelected(true);
                        mpuEnabled.setSelected(true);
                        irqCombo.setSelectedItem(Integer.valueOf(7));
                        dma8Combo.setSelectedItem(Integer.valueOf(1));
                        dma16Combo.setSelectedItem(Integer.valueOf(5));
                        mouseEnabled.setSelected(true);
                        serialMouseEnabled.setSelected(!PC486Mouse.IS_PS2);
                        videoCard.setSelectedIndex(0);
                        s3Enabled.setSelected(true);
                        svgaEnabled.setSelected(true);
                        openGL.setSelected(false);
                        cdromEnabled.setSelected(true);
                        syncEnable.actionPerformed(null);
                    }
                });

        final Runnable storeOptions =
                new Runnable() {
                    @Override
                    public void run() {
                        options.soundBlasterEnabled = sbEnabled.isSelected();
                        options.interWaveEnabled = interWave.isSelected();
                        options.threadedAudio = threadedAudio.isSelected();
                        jemu.ui.Settings.set(
                                THREADED_AUDIO_KEY, Boolean.toString(options.threadedAudio));
                        options.fast486Timing = fast486Timing.isSelected();
                        options.runtimeProfile = runtimeProfile.isSelected();
                        jemu.ui.Settings.set(
                                Options.PROFILE_KEY, Boolean.toString(options.runtimeProfile));
                        options.runtimeDeviceTicks = ((Number) runtimeTicks.getValue()).intValue();
                        jemu.ui.Settings.setBoolean(Options.FAST_TIMING_KEY, options.fast486Timing);
                        jemu.ui.Settings.set(
                                Options.RUNTIME_TICKS_KEY,
                                Integer.toString(options.runtimeDeviceTicks));
                        jemu.ui.Settings.setBoolean(
                                "EXTRAS_PC486_INTERWAVE", options.interWaveEnabled);
                        System.setProperty(
                                "jemu.pc486.experimentalInterWave",
                                Boolean.toString(options.interWaveEnabled));
                        options.adlibEnabled = adlibEnabled.isSelected();
                        options.mpuEnabled = mpuEnabled.isSelected();
                        options.soundBlasterIrq = ((Integer) irqCombo.getSelectedItem()).intValue();
                        options.soundBlasterDma8 =
                                ((Integer) dma8Combo.getSelectedItem()).intValue();
                        options.soundBlasterDma16 =
                                ((Integer) dma16Combo.getSelectedItem()).intValue();
                        options.mouseEnabled = mouseEnabled.isSelected();
                        options.serialMouseEnabled = serialMouseEnabled.isSelected();
                        options.egaEnabled = videoCard.getSelectedIndex() == 2;
                        jemu.ui.Settings.setBoolean("EXTRAS_PC486_EGA", options.egaEnabled);
                        options.cgaEnabled = videoCard.getSelectedIndex() == 1;
                        jemu.ui.Settings.setBoolean("EXTRAS_PC486_CGA", options.cgaEnabled);
                        options.s3ExtensionsEnabled = s3Enabled.isSelected();
                        options.svgaBankingEnabled = svgaEnabled.isSelected();
                        jemu.ui.Settings.set(
                                jemu.ui.JEMULauncher.OPENGL_SETTING,
                                Boolean.toString(openGL.isSelected()));
                        options.cdromEnabled = cdromEnabled.isSelected();
                        options.normalize();
                        options.applySystemProperties();
                    }
                };

        apply.addActionListener(
                new ActionListener() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        storeOptions.run();
                        if (applyAction != null) {
                            applyAction.run();
                        }
                    }
                });

        reset.addActionListener(
                new ActionListener() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        storeOptions.run();
                        if (applyAction != null) {
                            applyAction.run();
                        }
                        if (resetAction != null) {
                            resetAction.run();
                        }
                    }
                });

        close.addActionListener(
                new ActionListener() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        frame.dispose();
                    }
                });

        frame.getContentPane().setLayout(new BorderLayout(8, 8));
        frame.getContentPane().add(tabs, BorderLayout.CENTER);
        frame.getContentPane().add(buttons, BorderLayout.SOUTH);
        frame.pack();
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    private static JPanel soundPanel(
            JCheckBox sb,
            JCheckBox interWave,
            JCheckBox threadedAudio,
            JCheckBox adlib,
            JCheckBox mpu,
            JComboBox irq,
            JComboBox dma8,
            JComboBox dma16) {
        JPanel p = gridPanel();
        add(p, sb, 0, 0, 2);
        add(p, adlib, 0, 1, 2);
        add(p, mpu, 0, 2, 2);
        add(p, new JLabel("SB IRQ:"), 0, 3, 1);
        add(p, irq, 1, 3, 1);
        add(p, new JLabel("8-bit DMA:"), 0, 4, 1);
        add(p, dma8, 1, 4, 1);
        add(p, new JLabel("16-bit DMA:"), 0, 5, 1);
        add(p, dma16, 1, 5, 1);
        add(p, interWave, 0, 6, 2);
        add(p, threadedAudio, 0, 7, 2);
        return p;
    }

    private static JPanel mousePanel(JCheckBox mouse, JCheckBox serial) {
        JPanel p = gridPanel();
        add(p, mouse, 0, 0, 2);
        add(p, serial, 0, 1, 2);
        add(
                p,
                new JLabel("Hinweis: Ohne Maus werden PS/2 und COM1-Mausports nicht geroutet."),
                0,
                2,
                2);
        return p;
    }

    private static JPanel vgaPanel(JComboBox card, JCheckBox s3, JCheckBox svga, JCheckBox openGL) {
        JPanel p = gridPanel();
        add(p, card, 0, 0, 2);
        add(p, s3, 0, 1, 2);
        add(p, svga, 0, 2, 2);
        add(p, openGL, 0, 4, 2);
        add(p, new JLabel("Grafikkartenwechsel: Reset & Übernehmen."), 0, 3, 2);
        return p;
    }

    private static JPanel storagePanel(JCheckBox cdrom) {
        JPanel p = gridPanel();
        add(p, cdrom, 0, 0, 2);
        return p;
    }

    private static JPanel gridPanel() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        return p;
    }

    private static void add(JPanel p, java.awt.Component c, int x, int y, int w) {
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = x;
        gbc.gridy = y;
        gbc.gridwidth = w;
        gbc.anchor = GridBagConstraints.WEST;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.insets = new Insets(4, 4, 4, 4);
        p.add(c, gbc);
    }
}
