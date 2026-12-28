/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Retro-styled ScrollBar UI.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import javax.swing.*;
import javax.swing.plaf.basic.BasicScrollBarUI;
import java.awt.*;

/** Retro-styled ScrollBar UI */
public class RetroScrollBarUI extends BasicScrollBarUI {

    private final Color TRACK_COLOR = DebuggerPalette.color(0x1E1E1E);
    private final Color THUMB_COLOR = DebuggerPalette.color(0x4A4A4E);
    private final Color THUMB_HOVER = DebuggerPalette.color(0x5A5A5E);

    @Override
    protected void configureScrollBarColors() {
        thumbColor = THUMB_COLOR;
        thumbDarkShadowColor = THUMB_COLOR;
        thumbHighlightColor = THUMB_HOVER;
        thumbLightShadowColor = THUMB_COLOR;
        trackColor = TRACK_COLOR;
        trackHighlightColor = TRACK_COLOR;
    }

    @Override
    protected JButton createDecreaseButton(int orientation) {
        return createZeroButton();
    }

    @Override
    protected JButton createIncreaseButton(int orientation) {
        return createZeroButton();
    }

    private JButton createZeroButton() {
        JButton button = new JButton();
        button.setPreferredSize(new Dimension(0, 0));
        button.setMinimumSize(new Dimension(0, 0));
        button.setMaximumSize(new Dimension(0, 0));
        button.setDoubleBuffered(true);
        return button;
    }

    @Override
    protected void paintTrack(Graphics g, JComponent c, Rectangle trackBounds) {
        g.setColor(TRACK_COLOR);
        g.fillRect(trackBounds.x, trackBounds.y, trackBounds.width, trackBounds.height);
    }

    @Override
    protected void paintThumb(Graphics g, JComponent c, Rectangle thumbBounds) {
        if (thumbBounds.isEmpty() || !scrollbar.isEnabled()) {
            return;
        }

        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        boolean isHovered = isThumbRollover();
        g2.setColor(isHovered ? THUMB_HOVER : THUMB_COLOR);

        int arc = 4;
        int inset = 2;

        if (scrollbar.getOrientation() == JScrollBar.VERTICAL) {
            g2.fillRoundRect(
                    thumbBounds.x + inset,
                    thumbBounds.y,
                    thumbBounds.width - inset * 2,
                    thumbBounds.height,
                    arc,
                    arc);
        } else {
            g2.fillRoundRect(
                    thumbBounds.x,
                    thumbBounds.y + inset,
                    thumbBounds.width,
                    thumbBounds.height - inset * 2,
                    arc,
                    arc);
        }

        g2.dispose();
    }
}
