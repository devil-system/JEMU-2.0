/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the Retro Small Button component for the retro user interface.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;

/** Kleiner Retro-Button für Panels */
public class RetroSmallButton extends JComponent {

    private String text;
    private Color accentColor;
    private boolean hovered = false;
    private boolean pressed = false;
    private boolean enabled = true;
    private ActionListener actionListener;

    private final Color BG = DebuggerPalette.color(0x3A3A3C);
    private final Color BG_HOVER = DebuggerPalette.color(0x4A4A4E);
    private final Color BG_PRESS = DebuggerPalette.color(0x2A2A2E);
    private final Color BG_DISABLED = DebuggerPalette.color(0x2A2A2C);
    private final Color TEXT_DISABLED = DebuggerPalette.color(0x5A5A5C);

    public RetroSmallButton(String text, Color accentColor) {
        this.text = text;
        this.accentColor = accentColor;
        setPreferredSize(new Dimension(65, 24));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setFocusable(false);
        setDoubleBuffered(true);

        addMouseListener(
                new MouseAdapter() {
                    @Override
                    public void mouseEntered(MouseEvent e) {
                        if (enabled) {
                            hovered = true;
                            repaint();
                        }
                    }

                    @Override
                    public void mouseExited(MouseEvent e) {
                        hovered = false;
                        pressed = false;
                        repaint();
                    }

                    @Override
                    public void mousePressed(MouseEvent e) {
                        if (enabled) {
                            pressed = true;
                            repaint();
                        }
                    }

                    @Override
                    public void mouseReleased(MouseEvent e) {
                        if (pressed && hovered && enabled && actionListener != null) {
                            actionListener.actionPerformed(
                                    new ActionEvent(
                                            RetroSmallButton.this,
                                            ActionEvent.ACTION_PERFORMED,
                                            text));
                        }
                        pressed = false;
                        repaint();
                    }
                });
    }

    public void addActionListener(ActionListener l) {
        this.actionListener = l;
    }

    @Override
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        setCursor(
                enabled
                        ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                        : Cursor.getDefaultCursor());
        repaint();
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(
                RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);

        int w = getWidth();
        int h = getHeight();
        int offset = pressed ? 1 : 0;

        // Background
        Color bg;
        if (!enabled) {
            bg = BG_DISABLED;
        } else if (pressed) {
            bg = BG_PRESS;
        } else if (hovered) {
            bg = BG_HOVER;
        } else {
            bg = BG;
        }
        g2.setColor(bg);
        g2.fillRoundRect(0, offset, w - 1, h - 1 - offset, 4, 4);

        // Accent line at left
        if (enabled) {
            g2.setColor(accentColor);
            g2.fillRoundRect(0, offset + 2, 3, h - 5 - offset, 2, 2);
        }

        // Border
        g2.setColor(enabled ? RetroPalette.color(0x555558) : RetroPalette.color(0x404042));
        g2.setStroke(new BasicStroke(1f));
        g2.drawRoundRect(0, offset, w - 2, h - 2 - offset, 4, 4);

        // Text
        g2.setFont(new Font("Segoe UI", Font.PLAIN, 10));
        g2.setColor(
                enabled ? (hovered ? Color.WHITE : RetroPalette.color(0xCCCCCC)) : TEXT_DISABLED);
        FontMetrics fm = g2.getFontMetrics();
        int textX = 8;
        int textY = (h + fm.getAscent() - fm.getDescent()) / 2 + offset;
        g2.drawString(text, textX, textY);

        g2.dispose();
    }
}
