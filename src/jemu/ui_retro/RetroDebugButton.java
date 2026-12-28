/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Kompakter Debug-Toolbar Button.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;

/** Kompakter Debug-Toolbar Button */
public class RetroDebugButton extends JComponent {

    private String text;
    private Color accentColor;
    private String shortcutText;
    private boolean hovered = false;
    private boolean pressed = false;
    private ActionListener actionListener;

    private final Color BG = DebuggerPalette.color(0x3A3A3C);
    private final Color BG_HOVER = DebuggerPalette.color(0x4A4A4E);
    private final Color BG_PRESS = DebuggerPalette.color(0x2A2A2E);

    public RetroDebugButton(String text, Color accentColor, String shortcut) {
        this.text = text;
        this.accentColor = accentColor;
        this.shortcutText = shortcut;
        setPreferredSize(new Dimension(80, 28));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setFocusable(false);

        if (shortcut != null) {
            setToolTipText(text + " (" + shortcut + ")");
        }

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
                                            RetroDebugButton.this,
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
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(
                RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);

        int w = getWidth();
        int h = getHeight();
        int offset = pressed ? 1 : 0;

        // Background
        Color bg = pressed ? BG_PRESS : (hovered ? BG_HOVER : BG);
        g2.setColor(bg);
        g2.fillRoundRect(0, offset, w - 1, h - 2, 4, 4);

        // Accent line at top
        g2.setColor(accentColor);
        g2.fillRect(4, offset, w - 8, 2);

        // Border
        g2.setColor(new Color(0x555558));
        g2.setStroke(new BasicStroke(1f));
        g2.drawRoundRect(0, offset, w - 2, h - 3, 4, 4);

        // Text
        g2.setFont(new Font("Segoe UI", Font.BOLD, 11));
        g2.setColor(hovered ? Color.WHITE : new Color(0xDDDDDD));
        FontMetrics fm = g2.getFontMetrics();
        int textX = (w - fm.stringWidth(text)) / 2;
        int textY = (h + fm.getAscent() - fm.getDescent()) / 2 + offset;
        g2.drawString(text, textX, textY);

        g2.dispose();
    }
}
