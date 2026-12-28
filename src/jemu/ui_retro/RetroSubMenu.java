/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Stylisches Retro SubMenu.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;

/** Stylisches Retro SubMenu */
public class RetroSubMenu extends JMenu {

    private static final Color BG_COLOR = RetroPalette.color(0x2A2A2E);
    private static final Color BG_HOVER = RetroPalette.color(0x3A3A4E);
    private static final Color FG_COLOR = RetroPalette.color(0xCCCCCC);
    private static final Color BORDER_COLOR = RetroPalette.color(0x3A3A3A);
    private static final Color ARROW_COLOR = RetroPalette.color(0x888888);

    private boolean hovered = false;

    public RetroSubMenu(String text) {
        super(text);
        setupStyle();
    }

    private void setupStyle() {
        setForeground(FG_COLOR);
        setBackground(BG_COLOR);
        setFont(new Font("Segoe UI", Font.PLAIN, 12));
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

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

        // Popup-Menu stylen
        JPopupMenu popup = getPopupMenu();
        popup.setBackground(BG_COLOR);
        popup.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(BORDER_COLOR, 1),
                        BorderFactory.createEmptyBorder(4, 0, 4, 0)));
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
        if (hovered || isSelected()) {
            g2.setColor(BG_HOVER);
            g2.fillRect(4, 2, w - 8, h - 4);
        }

        // Folder-Icon
        g2.setColor(hovered ? RetroPalette.color(0x6A8ABA) : RetroPalette.color(0x5A7AAA));
        int iconX = 14;
        int iconY = h / 2 - 5;
        g2.fillRoundRect(iconX, iconY, 12, 10, 2, 2);
        g2.fillRect(iconX, iconY + 2, 5, 2);

        // Text
        g2.setFont(getFont());
        g2.setColor(hovered ? Color.WHITE : FG_COLOR);
        FontMetrics fm = g2.getFontMetrics();
        int textX = iconX + 18;
        int textY = (h + fm.getAscent() - fm.getDescent()) / 2;
        g2.drawString(getText(), textX, textY);

        // Pfeil rechts
        g2.setColor(ARROW_COLOR);
        int arrowX = w - 16;
        int arrowY = h / 2;
        int[] xPoints = {arrowX, arrowX, arrowX + 5};
        int[] yPoints = {arrowY - 4, arrowY + 4, arrowY};
        g2.fillPolygon(xPoints, yPoints, 3);

        g2.dispose();
    }

    @Override
    public Dimension getPreferredSize() {
        Dimension d = super.getPreferredSize();
        d.width += 40;
        d.height = Math.max(d.height, 30);
        return d;
    }
}
