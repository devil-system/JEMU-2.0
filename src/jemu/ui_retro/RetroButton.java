/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the Retro Button component for the retro user interface.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;

/** Retro-Style Button mit Hover und Click Effekten */
public class RetroButton extends JComponent {

    private String text;
    private boolean hovered = false;
    private boolean pressed = false;
    private ActionListener actionListener;
    private Color baseColor;
    private Color hoverColor;
    private Color pressColor;

    public RetroButton(String text) {
        this(text, RetroPalette.color(0x4A4A5A));
    }

    public RetroButton(String text, Color baseColor) {
        this.text = text;
        this.baseColor = baseColor;
        this.hoverColor = brighter(baseColor, 1.2f);
        this.pressColor = darker(baseColor, 0.8f);

        setPreferredSize(new Dimension(80, 32));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setFocusable(false);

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
                        pressed = false;
                        repaint();
                    }

                    @Override
                    public void mousePressed(MouseEvent e) {
                        pressed = true;
                        repaint();
                    }

                    @Override
                    public void mouseReleased(MouseEvent e) {
                        if (pressed && hovered && actionListener != null) {
                            actionListener.actionPerformed(
                                    new ActionEvent(
                                            RetroButton.this, ActionEvent.ACTION_PERFORMED, text));
                        }
                        pressed = false;
                        repaint();
                    }
                });
    }

    public void addActionListener(ActionListener l) {
        this.actionListener = l;
    }

    public void setText(String text) {
        this.text = text;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(
                RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);

        int w = getWidth();
        int h = getHeight();
        int arc = 8;
        int offset = pressed ? 1 : 0;

        // Schatten (nur wenn nicht gedrückt)
        if (!pressed) {
            g2.setColor(new Color(0, 0, 0, 60));
            g2.fillRoundRect(2, 3, w - 2, h - 2, arc, arc);
        }

        // Button Hintergrund
        Color bgColor = pressed ? pressColor : (hovered ? hoverColor : baseColor);
        GradientPaint gradient =
                new GradientPaint(
                        0, offset, brighter(bgColor, 1.1f), 0, h + offset, darker(bgColor, 0.9f));
        g2.setPaint(gradient);
        g2.fillRoundRect(0, offset, w - 2, h - 3, arc, arc);

        // Border
        g2.setColor(new Color(255, 255, 255, 30));
        g2.setStroke(new BasicStroke(1f));
        g2.drawRoundRect(0, offset, w - 3, h - 4, arc, arc);

        // Inner Highlight
        g2.setColor(new Color(255, 255, 255, 20));
        g2.drawLine(4, offset + 2, w - 7, offset + 2);

        // Text
        g2.setFont(new Font("Segoe UI", Font.BOLD, 12));
        g2.setColor(RetroPalette.color(0xEEEEEE));
        FontMetrics fm = g2.getFontMetrics();
        int textX = (w - fm.stringWidth(text)) / 2;
        int textY = (h + fm.getAscent() - fm.getDescent()) / 2 + offset;

        // Text Shadow
        g2.setColor(new Color(0, 0, 0, 100));
        g2.drawString(text, textX + 1, textY + 1);

        g2.setColor(RetroPalette.color(0xEEEEEE));
        g2.drawString(text, textX, textY);

        g2.dispose();
    }

    private Color brighter(Color c, float factor) {
        return new Color(
                Math.min(255, (int) (c.getRed() * factor)),
                Math.min(255, (int) (c.getGreen() * factor)),
                Math.min(255, (int) (c.getBlue() * factor)));
    }

    private Color darker(Color c, float factor) {
        return new Color(
                (int) (c.getRed() * factor),
                (int) (c.getGreen() * factor),
                (int) (c.getBlue() * factor));
    }
}
