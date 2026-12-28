/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the settings or tool dialog (Crt Settings Dialog).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.*;
import javax.swing.*;

/** Live monitor preview. Only Save writes preferences; Cancel restores the display. */
final class CrtSettingsDialog extends JDialog {
    private final EmulatorMenuHost host;
    private final Display display;
    private final CrtProfile original;
    private final boolean originalEnabled;
    private CrtProfile working;
    private boolean updating;
    private final JCheckBox enabled = new JCheckBox("Enable CRT effects"),
            lines = new JCheckBox("Scanlines"),
            mask = new JCheckBox("RGB mask"),
            glow = new JCheckBox("Afterglow"),
            blur = new JCheckBox("PAL blur"),
            bloom = new JCheckBox("Bloom"),
            curved = new JCheckBox("Curvature"),
            skip = new JCheckBox("Process every second frame"),
            vhs = new JCheckBox("VHS / tape artifacts");
    private final JSlider scanline = slider("scanlines", 0, 80),
            maskStrength = slider("mask", 0, 100),
            decay = slider("afterglow", 0, 80),
            blurAmount = slider("blur", 0, 100),
            brightness = slider("brightness", 50, 180),
            contrast = slider("contrast", 50, 150),
            curve = slider("curvature", 0, 12),
            corners = slider("corners", 0, 10);
    private final JComboBox<String> presets =
            new JComboBox<String>(new String[] {"Custom", "Natural", "Soft", "Sharp"});
    private final Preview preview = new Preview();
    private final javax.swing.Timer timer;

    static void show(EmulatorMenuHost host) {
        CrtSettingsDialog d = new CrtSettingsDialog(host);
        d.setLocationRelativeTo(host.menuComponent());
        d.setVisible(true);
    }

    CrtSettingsDialog(EmulatorMenuHost host) {
        super(
                SwingUtilities.getWindowAncestor(host.menuComponent()),
                "CRT settings",
                ModalityType.DOCUMENT_MODAL);
        this.host = host;
        display = host.menuDisplay();
        original = display.getCrtProfile();
        working = original.copy();
        originalEnabled = display.isCRTFilterEnabled();
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        JPanel content = new JPanel(new BorderLayout(16, 12));
        content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        setContentPane(content);
        JPanel left = new JPanel(new BorderLayout(0, 8));
        left.add(preview, BorderLayout.CENTER);
        left.add(
                new JLabel(
                        "<html>Live test pattern and game preview.<br>Save applies these settings to all systems.</html>"),
                BorderLayout.SOUTH);
        content.add(left, BorderLayout.CENTER);
        JPanel controls = new JPanel(new GridBagLayout());
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(2, 3, 2, 3);
        g.fill = GridBagConstraints.HORIZONTAL;
        g.weightx = 1;
        int row = 0;
        g.gridx = 0;
        g.gridy = row++;
        g.gridwidth = 3;
        controls.add(enabled, g);
        g.gridy = row++;
        controls.add(presets, g);
        g.gridwidth = 1;
        row = addRow(controls, g, row, lines, scanline);
        row = addRow(controls, g, row, mask, maskStrength);
        row = addRow(controls, g, row, glow, decay);
        row = addRow(controls, g, row, blur, blurAmount);
        row = addRow(controls, g, row, new JLabel("Brightness"), brightness);
        row = addRow(controls, g, row, new JLabel("Contrast"), contrast);
        row = addRow(controls, g, row, curved, curve);
        row = addRow(controls, g, row, new JLabel("Rounded corners"), corners);
        g.gridx = 0;
        g.gridwidth = 3;
        g.gridy = row++;
        controls.add(bloom, g);
        g.gridy = row++;
        controls.add(skip, g);
        g.gridy = row;
        controls.add(vhs, g);
        skip.setToolTipText("Reduces host rendering work. Afterglow duration stays the same.");
        decay.setToolTipText("Remaining brightness after 20 ms. Lower values give shorter trails.");
        vhs.setToolTipText(
                "Optional recording artifacts; these are separate from the CRT monitor.");
        content.add(controls, BorderLayout.EAST);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton defaults = new JButton("Reset defaults"),
                cancel = new JButton("Cancel"),
                save = new JButton("Save");
        defaults.setName("CRT defaults");
        cancel.setName("CRT cancel");
        save.setName("CRT save");
        buttons.add(defaults);
        buttons.add(cancel);
        buttons.add(save);
        content.add(buttons, BorderLayout.SOUTH);
        enabled.setSelected(originalEnabled);
        for (JCheckBox box :
                new JCheckBox[] {enabled, lines, mask, glow, blur, bloom, curved, skip, vhs})
            box.addActionListener(e -> changed());
        for (JSlider s :
                new JSlider[] {
                    scanline, maskStrength, decay, blurAmount, brightness, contrast, curve, corners
                }) s.addChangeListener(e -> changed());
        presets.addActionListener(
                e -> {
                    if (updating || presets.getSelectedIndex() == 0) return;
                    working =
                            presets.getSelectedIndex() == 1
                                    ? new CrtProfile()
                                    : presets.getSelectedIndex() == 2
                                            ? CrtProfile.soft()
                                            : CrtProfile.sharp();
                    syncControls();
                    applyPreview();
                });
        defaults.addActionListener(
                e -> {
                    working = new CrtProfile();
                    syncControls();
                    applyPreview();
                });
        cancel.addActionListener(e -> cancel());
        save.addActionListener(e -> save());
        addWindowListener(
                new WindowAdapter() {
                    public void windowClosing(WindowEvent e) {
                        cancel();
                    }

                    public void windowClosed(WindowEvent e) {
                        timer.stop();
                    }
                });
        getRootPane().setDefaultButton(save);
        getRootPane()
                .registerKeyboardAction(
                        e -> cancel(),
                        KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                        JComponent.WHEN_IN_FOCUSED_WINDOW);
        syncControls();
        working.apply(preview.effects);
        preview.effects.vhsEffectEnabled = working.vhs;
        timer =
                new javax.swing.Timer(
                        40,
                        e -> {
                            preview.render(enabled.isSelected());
                        });
        timer.start();
        ToolTheme.apply(this);
        pack();
        setMinimumSize(getSize());
    }

    private static JSlider slider(String name, int min, int max) {
        JSlider s = new JSlider(min, max);
        s.setName("CRT " + name);
        s.setPreferredSize(new Dimension(165, 24));
        return s;
    }

    private int addRow(JPanel p, GridBagConstraints g, int row, JComponent label, JSlider slider) {
        g.gridy = row;
        g.gridx = 0;
        g.weightx = 0;
        p.add(label, g);
        g.gridx = 1;
        g.weightx = 1;
        p.add(slider, g);
        JLabel value = new JLabel("", SwingConstants.RIGHT);
        value.setPreferredSize(new Dimension(42, 24));
        slider.addChangeListener(e -> value.setText(slider.getValue() + "%"));
        g.gridx = 2;
        g.weightx = 0;
        p.add(value, g);
        value.setText(slider.getValue() + "%");
        return row + 1;
    }

    private void syncControls() {
        updating = true;
        lines.setSelected(working.scanlines);
        mask.setSelected(working.mask);
        glow.setSelected(working.afterglow);
        blur.setSelected(working.blur);
        bloom.setSelected(working.bloom);
        curved.setSelected(working.curved);
        skip.setSelected(working.skip);
        vhs.setSelected(working.vhs);
        scanline.setValue(Math.round(working.scanline * 100));
        maskStrength.setValue(Math.round((1 - working.bleed) * 100));
        decay.setValue(Math.round(working.decay * 100));
        blurAmount.setValue(Math.round(working.blurAmount * 100));
        brightness.setValue(Math.round(working.brightness * 100));
        contrast.setValue(Math.round(working.contrast * 100));
        curve.setValue(Math.round(working.curve * 100));
        corners.setValue(Math.round(working.corners * 100));
        updating = false;
    }

    private void changed() {
        if (updating) return;
        working.scanlines = lines.isSelected();
        working.mask = mask.isSelected();
        working.afterglow = glow.isSelected();
        working.blur = blur.isSelected();
        working.bloom = bloom.isSelected();
        working.curved = curved.isSelected();
        working.skip = skip.isSelected();
        working.vhs = vhs.isSelected();
        working.scanline = scanline.getValue() / 100f;
        working.bleed = 1 - maskStrength.getValue() / 100f;
        working.decay = decay.getValue() / 100f;
        working.blurAmount = blurAmount.getValue() / 100f;
        working.brightness = brightness.getValue() / 100f;
        working.contrast = contrast.getValue() / 100f;
        working.curve = curve.getValue() / 100f;
        working.corners = corners.getValue() / 100f;
        updating = true;
        presets.setSelectedIndex(0);
        updating = false;
        applyPreview();
    }

    private void applyPreview() {
        display.setCrtProfile(working);
        display.setCRTFilter(enabled.isSelected());
        working.apply(preview.effects);
        preview.effects.vhsEffectEnabled = working.vhs;
        preview.render(enabled.isSelected());
    }

    private void save() {
        working.save();
        display.setCrtProfile(working);
        host.setMenuCrt(enabled.isSelected());
        Settings.setBoolean("CRT", enabled.isSelected());
        dispose();
        host.focusDisplay();
    }

    private void cancel() {
        display.setCrtProfile(original);
        display.setCRTFilter(originalEnabled);
        dispose();
        host.focusDisplay();
    }

    @Override
    public void dispose() {
        if (timer != null) timer.stop();
        super.dispose();
    }

    private static final class Preview extends JPanel {
        final DisplayEffects effects = new DisplayEffects();
        final BufferedImage image = new BufferedImage(320, 200, BufferedImage.TYPE_INT_RGB);
        final int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        final long start = System.nanoTime();

        Preview() {
            setPreferredSize(new Dimension(320, 200));
            effects.initBuffers(320, 200, pixels, new int[pixels.length]);
        }

        void render(boolean enabled) {
            Graphics2D g = image.createGraphics();
            g.setColor(Color.BLACK);
            g.fillRect(0, 0, 320, 200);
            Color[] colors = {
                Color.WHITE,
                Color.YELLOW,
                Color.CYAN,
                Color.GREEN,
                Color.MAGENTA,
                Color.RED,
                Color.BLUE
            };
            for (int i = 0; i < colors.length; i++) {
                g.setColor(colors[i]);
                g.fillRect(20 + i * 40, 16, 40, 44);
            }
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.MONOSPACED, Font.BOLD, 22));
            g.drawString("JEMU CRT", 96, 94);
            for (int y = 110; y < 138; y += 4) {
                g.setColor((y & 4) == 0 ? Color.WHITE : Color.DARK_GRAY);
                g.drawLine(20, y, 299, y);
            }
            int x = 20 + (int) (((System.nanoTime() - start) / 1_000_000L / 8) % 256);
            g.setColor(Color.WHITE);
            g.fillRect(x, 157, 24, 24);
            g.dispose();
            if (enabled) {
                effects.applyCRTFilter();
                if (effects.vhsEffectEnabled) effects.applyVHSEffectOptimized();
            }
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            int x = (getWidth() - 320) / 2, y = (getHeight() - 200) / 2;
            g.drawImage(image, x, y, null);
        }
    }
}
