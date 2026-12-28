/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the Styled Toggle Button component for the retro user interface.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import javax.swing.*;
import java.awt.*;
import javax.swing.Timer;
import java.awt.event.*;
import java.awt.geom.*;

/** Moderner Toggle-Button mit Animation */
public class StyledToggleButton extends JComponent {

    private boolean selected = false;
    private boolean enabled = true;
    private float animProgress = 0f;
    private Timer animTimer;
    private String textOn;
    private String textOff;
    private ActionListener actionListener;

    private static final Color BG_OFF = RetroPalette.color(0x3A3A3A);
    private static final Color BG_ON = RetroPalette.color(0x2A6A9A);
    private static final Color BG_DISABLED = RetroPalette.color(0x3A4A5A);
    private static final Color KNOB_COLOR = new Color(0xEEEEEE);
    private static final Color TEXT_COLOR = RetroPalette.color(0xCCCCCC);

    public StyledToggleButton(String textOff, String textOn) {
        this.textOff = textOff.trim();
        this.textOn = textOn.trim();
        setFont(new Font("Segoe UI", Font.BOLD, 10));
        FontMetrics metrics = getFontMetrics(getFont());
        int labelWidth =
                Math.max(metrics.stringWidth(this.textOff), metrics.stringWidth(this.textOn));
        Dimension size = new Dimension(Math.max(120, labelWidth + 8 + 8 + 44 + 4), 32);
        setPreferredSize(size);
        setMinimumSize(size);
        setMaximumSize(size);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        animTimer =
                new Timer(
                        16,
                        e -> {
                            float target = selected ? 1f : 0f;
                            float diff = target - animProgress;
                            if (Math.abs(diff) < 0.05f) {
                                animProgress = target;
                                animTimer.stop();
                            } else {
                                animProgress += diff * 0.25f;
                            }
                            repaint();
                        });

        addMouseListener(
                new MouseAdapter() {
                    @Override
                    public void mouseClicked(MouseEvent e) {
                        toggle();
                    }
                });
    }

    public void toggle() {
        if (!enabled) {
            return;
        }
        selected = !selected;
        animTimer.start();
        if (actionListener != null) {
            actionListener.actionPerformed(
                    new ActionEvent(this, ActionEvent.ACTION_PERFORMED, "toggle"));
        }
    }

    public boolean isSelected() {
        return selected;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void setSelected(boolean selected) {
        if (this.selected != selected) {
            this.selected = selected;
            animTimer.start();
        }
    }

    public void addActionListener(ActionListener l) {
        this.actionListener = l;
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        int w = getWidth();
        int h = getHeight();
        int trackWidth = 44;
        int trackHeight = 22;
        int knobSize = 18;
        int trackX = w - trackWidth - 4;
        int trackY = (h - trackHeight) / 2;

        // Hintergrund
        g2.setColor(RetroPalette.color(0x252525));
        g2.fillRoundRect(0, 0, w, h, 8, 8);

        // Track
        Color trackColor = interpolateColor(BG_OFF, enabled ? BG_ON : BG_DISABLED, animProgress);
        g2.setColor(trackColor);
        g2.fillRoundRect(trackX, trackY, trackWidth, trackHeight, trackHeight, trackHeight);

        // Track Border
        g2.setColor(new Color(0, 0, 0, 80));
        g2.setStroke(new BasicStroke(1f));
        g2.drawRoundRect(trackX, trackY, trackWidth, trackHeight, trackHeight, trackHeight);

        // Knob Position
        int knobTravel = trackWidth - knobSize - 4;
        int knobX = trackX + 2 + (int) (knobTravel * animProgress);
        int knobY = trackY + 2;

        // Knob Shadow
        g2.setColor(new Color(0, 0, 0, 60));
        g2.fillOval(knobX + 1, knobY + 1, knobSize, knobSize);

        // Knob
        GradientPaint knobGradient =
                new GradientPaint(
                        knobX,
                        knobY,
                        KNOB_COLOR,
                        knobX,
                        knobY + knobSize,
                        RetroPalette.color(0xBBBBBB));
        g2.setPaint(knobGradient);
        g2.fillOval(knobX, knobY, knobSize, knobSize);

        // Text
        g2.setFont(getFont());
        g2.setColor(TEXT_COLOR);
        String text = selected ? textOn : textOff;
        FontMetrics fm = g2.getFontMetrics();
        int textX = trackX - 8 - fm.stringWidth(text);
        g2.drawString(text, textX, (h + fm.getAscent() - fm.getDescent()) / 2);

        g2.dispose();
    }

    private Color interpolateColor(Color c1, Color c2, float ratio) {
        int r = (int) (c1.getRed() + (c2.getRed() - c1.getRed()) * ratio);
        int gr = (int) (c1.getGreen() + (c2.getGreen() - c1.getGreen()) * ratio);
        int b = (int) (c1.getBlue() + (c2.getBlue() - c1.getBlue()) * ratio);
        return new Color(r, gr, b);
    }
}
