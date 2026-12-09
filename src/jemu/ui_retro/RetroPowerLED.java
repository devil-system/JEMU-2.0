package jemu.ui_retro;

import javax.swing.*;
import java.awt.*;

/**
 * Einfache Power-LED mit grüner Farbe
 */
public class RetroPowerLED extends JComponent {
    
    private boolean active = false;
    private String label;
    
    private static final Color LED_OFF = new Color(0x104010);
    private static final Color LED_ON = new Color(0x30FF30);
    private static final Color LABEL_COLOR = new Color(0xAAAAAA);
    private static final Color HOUSING_COLOR = new Color(0x2A2A2A);
    private static final Color HOUSING_BORDER = new Color(0x3A3A3A);
    
    public RetroPowerLED() {
        this.label = "Power";
        setPreferredSize(new Dimension(36, 50));
        setMinimumSize(new Dimension(36, 50));
        setMaximumSize(new Dimension(36, 50));
        setOpaque(false);
        setDoubleBuffered(true);
    }
    
    public void setActive(boolean active) {
        if (this.active != active) {
            this.active = active;
            repaint();
        }
    }
    
    public boolean isActive() {
        return active;
    }
        
    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        
        int w = getWidth();
        int h = getHeight();
        int ledSize = 12;
        int ledX = (w - ledSize) / 2;
        int ledY = 8;
        
        // Housing
        g2.setColor(HOUSING_COLOR);
        g2.fillRoundRect(2, 2, w - 4, h - 4, 8, 8);
        g2.setColor(HOUSING_BORDER);
        g2.setStroke(new BasicStroke(1.5f));
        g2.drawRoundRect(2, 2, w - 4, h - 4, 8, 8);
        
        // Glow wenn aktiv
        if (active) {
            g2.setColor(new Color(30, 255, 50, 60));
            g2.fillOval(ledX - 6, ledY - 6, ledSize + 12, ledSize + 12);
            g2.setColor(new Color(30, 255, 50, 30));
            g2.fillOval(ledX - 10, ledY - 10, ledSize + 20, ledSize + 20);
        }
        
        // LED Shadow
        g2.setColor(new Color(0, 0, 0, 100));
        g2.fillOval(ledX + 1, ledY + 1, ledSize, ledSize);
        
        // LED
        Color ledColor = active ? LED_ON : LED_OFF;
        GradientPaint ledGradient = new GradientPaint(
            ledX, ledY, brighter(ledColor, 1.3f),
            ledX + ledSize, ledY + ledSize, darker(ledColor, 0.7f)
        );
        g2.setPaint(ledGradient);
        g2.fillOval(ledX, ledY, ledSize, ledSize);
        
        // LED Highlight
        if (active) {
            g2.setColor(new Color(255, 255, 255, 150));
        } else {
            g2.setColor(new Color(255, 255, 255, 40));
        }
        g2.fillOval(ledX + 2, ledY + 2, 4, 4);
        
        // LED Border
        g2.setColor(new Color(0, 0, 0, 150));
        g2.setStroke(new BasicStroke(1f));
        g2.drawOval(ledX, ledY, ledSize, ledSize);
        
        // Label
        g2.setFont(new Font("Consolas", Font.BOLD, 11));
        g2.setColor(active ? LED_ON : LABEL_COLOR);
        FontMetrics fm = g2.getFontMetrics();
        int labelX = (w - fm.stringWidth(label)) / 2;
        g2.drawString(label, labelX, h - 10);
        
        g2.dispose();
    }
    
    private Color brighter(Color c, float factor) {
        return new Color(
            Math.min(255, (int)(c.getRed() * factor)),
            Math.min(255, (int)(c.getGreen() * factor)),
            Math.min(255, (int)(c.getBlue() * factor))
        );
    }
    
    private Color darker(Color c, float factor) {
        return new Color(
            (int)(c.getRed() * factor),
            (int)(c.getGreen() * factor),
            (int)(c.getBlue() * factor)
        );
    }
}