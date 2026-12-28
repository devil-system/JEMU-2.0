/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Stylisches Retro MenuItem.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;

/** Stylisches Retro MenuItem */
public class RetroMenuItem extends JMenuItem {

    private static final Color BG_COLOR = RetroPalette.color(0x2A2A2E);
    private static final Color BG_HOVER = RetroPalette.color(0x3A3A4E);
    private static final Color FG_COLOR = RetroPalette.color(0xCCCCCC);
    private static final Color FG_DISABLED = RetroPalette.color(0x666666);

    private boolean hovered = false;

    public RetroMenuItem(String text) {
        super(text);
        setupStyle();
    }

    public RetroMenuItem(String text, Icon icon) {
        super(text, icon);
        setupStyle();
    }

    private void setupStyle() {
        setForeground(FG_COLOR);
        setBackground(BG_COLOR);
        setFont(new Font("Segoe UI", Font.PLAIN, 12));
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setDoubleBuffered(true);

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
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(
                RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);

        int w = getWidth();
        int h = getHeight();

        // Hintergrund
        if (hovered && isEnabled()) {
            g2.setColor(BG_HOVER);
            g2.fillRect(4, 2, w - 8, h - 4);
        }

        // Text
        g2.setFont(getFont());
        g2.setColor(isEnabled() ? (hovered ? Color.WHITE : FG_COLOR) : FG_DISABLED);
        FontMetrics fm = g2.getFontMetrics();
        int textX = 16;
        int textY = (h + fm.getAscent() - fm.getDescent()) / 2;
        g2.drawString(getText(), textX, textY);

        g2.dispose();
    }

    @Override
    public Dimension getPreferredSize() {
        Dimension d = super.getPreferredSize();
        d.height = Math.max(d.height, 28);
        return d;
    }
}
