package jemu.ui_retro;

import javax.swing.*;
import java.awt.*;
import javax.swing.Timer;
import java.awt.event.*;

/**
 * Stylisches Checkbox MenuItem mit Retro-Switch Look
 */
public class RetroCheckMenuItem extends JCheckBoxMenuItem {
    
    private static final Color BG_COLOR = RetroPalette.color(0x2A2A2E);
    private static final Color BG_HOVER = RetroPalette.color(0x3A3A4E);
    private static final Color FG_COLOR = RetroPalette.color(0xCCCCCC);
    
    private static final Color SWITCH_ON = RetroPalette.color(0x4A9A4A);
    private static final Color SWITCH_OFF = RetroPalette.color(0x4A4A4A);
    private static final Color SWITCH_KNOB = RetroPalette.color(0xDDDDDD);
    
    private boolean hovered = false;
    private float animProgress = 0;
    private Timer animTimer;
    
    public RetroCheckMenuItem(String text) {
        super(text);
        setupStyle();
    }
    
    public RetroCheckMenuItem(String text, boolean selected) {
        super(text, selected);
        animProgress = selected ? 1f : 0f;
        setupStyle();
    }
    
    private void setupStyle() {
        setForeground(FG_COLOR);
        setBackground(BG_COLOR);
        setFont(new Font("Segoe UI", Font.PLAIN, 12));
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setIcon(null);
        
        addMouseListener(new MouseAdapter() {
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
        
        // Animation Timer
        animTimer = new Timer(16, e -> {
            float target = isSelected() ? 1f : 0f;
            float diff = target - animProgress;
            if (Math.abs(diff) < 0.05f) {
                animProgress = target;
                animTimer.stop();
            } else {
                animProgress += diff * 0.3f;
            }
            repaint();
        });
        
        addActionListener(e -> animTimer.start());
    }
    
    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
        
        int w = getWidth();
        int h = getHeight();
        
        // Hintergrund bei Hover
        if (hovered) {
            g2.setColor(BG_HOVER);
            g2.fillRect(4, 2, w - 8, h - 4);
        }
        
        // Switch zeichnen
        int switchWidth = 32;
        int switchHeight = 16;
        int switchX = w - switchWidth - 12;
        int switchY = (h - switchHeight) / 2;
        
        drawSwitch(g2, switchX, switchY, switchWidth, switchHeight);
        
        // Text
        g2.setFont(getFont());
        g2.setColor(hovered ? Color.WHITE : FG_COLOR);
        FontMetrics fm = g2.getFontMetrics();
        int textX = 16;
        int textY = (h + fm.getAscent() - fm.getDescent()) / 2;
        g2.drawString(getText(), textX, textY);
        
        g2.dispose();
    }
    
    private void drawSwitch(Graphics2D g2, int x, int y, int w, int h) {
        // Track
        Color trackColor = interpolateColor(SWITCH_OFF, SWITCH_ON, animProgress);
        g2.setColor(trackColor);
        g2.fillRoundRect(x, y, w, h, h, h);
        
        // Track Border
        g2.setColor(new Color(0, 0, 0, 80));
        g2.setStroke(new BasicStroke(1f));
        g2.drawRoundRect(x, y, w, h, h, h);
        
        // Knob
        int knobSize = h - 4;
        int knobTravel = w - knobSize - 4;
        int knobX = x + 2 + (int)(knobTravel * animProgress);
        int knobY = y + 2;
        
        // Knob Shadow
        g2.setColor(new Color(0, 0, 0, 60));
        g2.fillOval(knobX + 1, knobY + 1, knobSize, knobSize);
        
        // Knob
        GradientPaint knobGradient = new GradientPaint(
            knobX, knobY, SWITCH_KNOB,
            knobX, knobY + knobSize, RetroPalette.color(0xBBBBBB)
        );
        g2.setPaint(knobGradient);
        g2.fillOval(knobX, knobY, knobSize, knobSize);
    }
    
    private Color interpolateColor(Color c1, Color c2, float ratio) {
        int r = (int)(c1.getRed() + (c2.getRed() - c1.getRed()) * ratio);
        int g = (int)(c1.getGreen() + (c2.getGreen() - c1.getGreen()) * ratio);
        int b = (int)(c1.getBlue() + (c2.getBlue() - c1.getBlue()) * ratio);
        return new Color(r, g, b);
    }
    
    @Override
    public Dimension getPreferredSize() {
        Dimension d = super.getPreferredSize();
        d.width += 50; // Extra Platz für Switch
        d.height = Math.max(d.height, 30);
        return d;
    }
}