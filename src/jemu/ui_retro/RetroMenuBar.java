package jemu.ui_retro;

import javax.swing.*;
import java.awt.*;

/**
 * Stylische Retro MenuBar
 */
public class RetroMenuBar extends JMenuBar {
    
    private static final Color BG_COLOR = new Color(0x252528);
    private static final Color BORDER_COLOR = new Color(0x3A3A3A);
    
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
        GradientPaint gradient = new GradientPaint(
            0, 0, new Color(0x2A2A2E),
            0, getHeight(), new Color(0x222225)
        );
        g2.setPaint(gradient);
        g2.fillRect(0, 0, getWidth(), getHeight());
        
        g2.dispose();
    }
}