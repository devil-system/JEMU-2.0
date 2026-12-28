/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the Retro Menu component for the retro user interface.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import javax.swing.*;
import javax.swing.border.*;
import javax.swing.plaf.basic.BasicMenuUI;
import java.awt.*;
import java.awt.event.*;

/** Stylisches Retro Menu */
public class RetroMenu extends JMenu {

    private static final Color BG_COLOR = RetroPalette.color(0x252528);
    private static final Color BG_HOVER = RetroPalette.color(0x3A3A3E);
    private static final Color POPUP_BG = RetroPalette.color(0x2A2A2E);
    private static final Color FG_COLOR = RetroPalette.color(0xCCCCCC);
    private static final Color ACCENT_COLOR = RetroPalette.color(0x4A6A9A);
    private static final Color BORDER_COLOR = RetroPalette.color(0x3A3A3A);

    private boolean hovered = false;

    public RetroMenu(String text) {
        super(text);
        setupStyle();
    }

    private void setupStyle() {
        setForeground(FG_COLOR);
        setFont(new Font("Segoe UI", Font.PLAIN, 12));
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        // Custom UI um Standard-Rendering zu überschreiben
        setUI(
                new BasicMenuUI() {
                    @Override
                    protected void paintBackground(Graphics g, JMenuItem menuItem, Color bgColor) {
                        // Nicht den Standard-Hintergrund malen
                    }
                });

        // Hover-Effekt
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

        // Popup-Menu komplett stylen
        JPopupMenu popup = getPopupMenu();
        popup.setBackground(POPUP_BG);
        popup.setOpaque(true);
        popup.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(BORDER_COLOR, 1),
                        BorderFactory.createEmptyBorder(4, 0, 4, 0)));

        // PopupMenu UI überschreiben
        popup.setUI(
                new javax.swing.plaf.basic.BasicPopupMenuUI() {
                    @Override
                    public void paint(Graphics g, JComponent c) {
                        g.setColor(POPUP_BG);
                        g.fillRect(0, 0, c.getWidth(), c.getHeight());
                    }
                });
    }

    @Override
    public JPopupMenu getPopupMenu() {
        JPopupMenu popup = super.getPopupMenu();
        popup.setBackground(POPUP_BG);
        popup.setOpaque(true);
        return popup;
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
        if (isSelected() || isPopupMenuVisible() || hovered) {
            g2.setColor(BG_HOVER);
            g2.fillRoundRect(2, 2, w - 4, h - 4, 6, 6);

            // Accent-Linie unten wenn selected/open
            if (isSelected() || isPopupMenuVisible()) {
                g2.setColor(ACCENT_COLOR);
                g2.fillRect(4, h - 3, w - 8, 2);
            }
        }

        // Text
        g2.setFont(getFont());
        g2.setColor(hovered || isSelected() || isPopupMenuVisible() ? Color.WHITE : FG_COLOR);
        FontMetrics fm = g2.getFontMetrics();
        int textX = (w - fm.stringWidth(getText())) / 2;
        int textY = (h + fm.getAscent() - fm.getDescent()) / 2;
        g2.drawString(getText(), textX, textY);

        g2.dispose();
    }

    @Override
    public void updateUI() {
        // Verhindert dass L&F die Styles überschreibt
        setupStyle();
    }
}
