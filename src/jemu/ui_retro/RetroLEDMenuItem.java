/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the Retro LED Menu Item component for the retro user interface.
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

/** Menu Item mit LED-Indikator für Auswahl */
public class RetroLEDMenuItem extends JRadioButtonMenuItem {

    private static final Color BG_COLOR = RetroPalette.color(0x2A2A2E);
    private static final Color BG_HOVER = RetroPalette.color(0x3A3A4E);
    private static final Color FG_COLOR = RetroPalette.color(0xCCCCCC);

    // LED Farben
    private static final Color LED_ON = RetroPalette.color(0x44DD44);
    private static final Color LED_ON_GLOW = RetroPalette.color(0x66FF66);
    private static final Color LED_ON_DARK = RetroPalette.color(0x228822);
    private static final Color LED_OFF = RetroPalette.color(0xDD4444);
    private static final Color LED_OFF_GLOW = RetroPalette.color(0xFF6666);
    private static final Color LED_OFF_DARK = RetroPalette.color(0x882222);
    private static final Color LED_HOUSING = RetroPalette.color(0x1A1A1A);

    private boolean hovered = false;
    private float glowPhase = 0;
    private Timer glowTimer;

    public RetroLEDMenuItem(String text) {
        super(text);
        setupStyle();
    }

    private void setupStyle() {
        setForeground(FG_COLOR);
        setBackground(BG_COLOR);
        setFont(new Font("Segoe UI", Font.BOLD, 12));
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setIcon(null); // Kein Standard-Icon

        addMouseListener(
                new MouseAdapter() {
                    @Override
                    public void mouseEntered(MouseEvent e) {
                        hovered = true;
                        repaint();
                    }

                    @Override
                    public void mouseExited(MouseEvent e) {
                        hovered = false;
                        repaint();
                    }
                });

        // Subtiler Glow-Animations-Timer für aktive LED
        glowTimer =
                new Timer(
                        50,
                        e -> {
                            if (isSelected()) {
                                glowPhase += 0.15f;
                                if (glowPhase > Math.PI * 2) {
                                    glowPhase -= Math.PI * 2;
                                }
                                repaint();
                            }
                        });
        glowTimer.start();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(
                RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);

        int w = getWidth();
        int h = getHeight();

        // Hintergrund bei Hover
        if (hovered) {
            g2.setColor(BG_HOVER);
            g2.fillRect(4, 2, w - 8, h - 4);
        }

        // LED zeichnen
        int ledSize = 10;
        int ledX = 14;
        int ledY = (h - ledSize) / 2;

        drawLED(g2, ledX, ledY, ledSize, isSelected());

        // Text
        g2.setFont(getFont());
        g2.setColor(hovered ? Color.WHITE : FG_COLOR);
        FontMetrics fm = g2.getFontMetrics();
        int textX = ledX + ledSize + 10;
        int textY = (h + fm.getAscent() - fm.getDescent()) / 2;
        g2.drawString(getText(), textX, textY);

        // Checkmark für ausgewähltes Item
        if (isSelected()) {
            g2.setColor(LED_ON);
            g2.setFont(new Font("Segoe UI", Font.BOLD, 10));
            //            g2.drawString("?", w - 20, textY);
        }

        g2.dispose();
    }

    private void drawLED(Graphics2D g2, int x, int y, int size, boolean on) {
        // LED-Gehäuse (Schatten)
        g2.setColor(LED_HOUSING);
        g2.fillOval(x - 1, y - 1, size + 2, size + 2);

        // Glow-Effekt wenn an
        if (on) {
            float glowIntensity = 0.3f + 0.2f * (float) Math.sin(glowPhase);
            for (int i = 4; i >= 1; i--) {
                float alpha = glowIntensity / i;
                g2.setColor(new Color(0.3f, 1f, 0.3f, alpha));
                g2.fillOval(x - i * 2, y - i * 2, size + i * 4, size + i * 4);
            }
        }

        // LED Körper mit Gradient
        Color ledTop = on ? LED_ON_GLOW : LED_OFF_GLOW;
        Color ledBottom = on ? LED_ON_DARK : LED_OFF_DARK;
        GradientPaint ledGradient = new GradientPaint(x, y, ledTop, x, y + size, ledBottom);
        g2.setPaint(ledGradient);
        g2.fillOval(x, y, size, size);

        // Highlight (Glanzpunkt)
        g2.setColor(new Color(255, 255, 255, on ? 180 : 80));
        g2.fillOval(x + 2, y + 2, 3, 3);

        // Rand
        g2.setColor(new Color(0, 0, 0, 100));
        g2.setStroke(new BasicStroke(0.5f));
        g2.drawOval(x, y, size, size);
    }

    @Override
    public Dimension getPreferredSize() {
        Dimension d = super.getPreferredSize();
        d.width += 30; // Extra Platz für LED
        d.height = 22;
        return d;
    }

    public void stopAnimation() {
        if (glowTimer != null) {
            glowTimer.stop();
        }
    }
}
