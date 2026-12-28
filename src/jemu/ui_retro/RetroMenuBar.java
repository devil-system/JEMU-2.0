/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the Retro Menu Bar component for the retro user interface.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import javax.swing.*;
import java.awt.*;

/** Stylische Retro MenuBar */
public class RetroMenuBar extends JMenuBar {

    private static final Color BG_COLOR = RetroPalette.color(0x252528);
    private static final Color BORDER_COLOR = RetroPalette.color(0x3A3A3A);

    public RetroMenuBar() {
        setBackground(BG_COLOR);
        setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, BORDER_COLOR));
        setOpaque(true);
        setDoubleBuffered(true);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        // Gradient Background
        GradientPaint gradient =
                new GradientPaint(
                        0,
                        0,
                        RetroPalette.color(0x2A2A2E),
                        0,
                        getHeight(),
                        RetroPalette.color(0x222225));
        g2.setPaint(gradient);
        g2.fillRect(0, 0, getWidth(), getHeight());

        g2.dispose();
    }
}
