/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Einfache Floppy-LED ohne Animation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import javax.swing.*;
import java.awt.*;

/** Einfache Floppy-LED ohne Animation */
public class RetroFloppyLED extends JComponent {

    private boolean active = false;
    private boolean hardDisk;

    public void setHardDisk(boolean value) {
        if (hardDisk != value) {
            hardDisk = value;
            repaint();
        }
    }

    private String label;
    private int driveNumber;

    private static final Color LED_OFF = RetroPalette.color(0x401010);
    private static final Color LED_ON = RetroPalette.color(0xFF3030);
    private static final Color LABEL_COLOR = RetroPalette.color(0xAAAAAA);
    private static final Color HOUSING_COLOR = RetroPalette.color(0x2A2A2A);
    private static final Color HOUSING_BORDER = RetroPalette.color(0x3A3A3A);

    public RetroFloppyLED(int driveNumber) {
        this.driveNumber = driveNumber;
        this.label = "FD" + driveNumber;
        setPreferredSize(new Dimension(54, 32));
        setMinimumSize(new Dimension(54, 32));
        setMaximumSize(new Dimension(54, 32));
        setSize(new Dimension(54, 32));
        setOpaque(false);
    }

    public void setDriveNumber(String drive, int driveNumber) {
        this.label = drive;
        int width =
                Math.max(
                        46,
                        getFontMetrics(new Font("Consolas", Font.BOLD, 11)).stringWidth(drive)
                                + 35);
        Dimension size = new Dimension(width, 32);
        setPreferredSize(size);
        setMinimumSize(size);
        setMaximumSize(size);
        setToolTipText(drive);
        revalidate();
        repaint();
        this.driveNumber = driveNumber;
    }

    public void setActive(boolean active) {
        if (this.active != active) {
            this.active = active;
            this.repaint();
        }
    }

    public boolean isActive() {
        return active;
    }

    public int getDriveNumber() {
        return driveNumber;
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        int w = getWidth();
        int h = getHeight();
        int ledSize = 12;
        int ledX = w - ledSize - 10;
        int ledY = (h - ledSize) / 2;

        // Housing
        g2.setColor(HOUSING_COLOR);
        g2.fillRoundRect(2, 2, w - 4, h - 4, 8, 8);
        g2.setColor(HOUSING_BORDER);
        g2.setStroke(new BasicStroke(1.5f));
        g2.drawRoundRect(2, 2, w - 4, h - 4, 8, 8);

        // Glow wenn aktiv
        if (active) {
            g2.setColor(hardDisk ? new Color(48, 128, 255, 60) : new Color(255, 50, 30, 60));
            g2.fillOval(ledX - 6, ledY - 6, ledSize + 12, ledSize + 12);
            g2.setColor(hardDisk ? new Color(48, 128, 255, 30) : new Color(255, 50, 30, 30));
            g2.fillOval(ledX - 10, ledY - 10, ledSize + 20, ledSize + 20);
        }

        // LED Shadow
        g2.setColor(new Color(0, 0, 0, 100));
        g2.fillOval(ledX + 1, ledY + 1, ledSize, ledSize);

        // LED
        Color ledColor =
                hardDisk ? new Color(active ? 0x3080ff : 0x102040) : active ? LED_ON : LED_OFF;
        GradientPaint ledGradient =
                new GradientPaint(
                        ledX,
                        ledY,
                        brighter(ledColor, 1.3f),
                        ledX + ledSize,
                        ledY + ledSize,
                        darker(ledColor, 0.7f));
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
        g2.setColor(active ? ledColor : LABEL_COLOR);
        FontMetrics fm = g2.getFontMetrics();
        int labelX = 9;
        g2.drawString(label, labelX, (h - fm.getHeight()) / 2 + fm.getAscent());

        g2.dispose();
    }

    private Color brighter(Color c, float factor) {
        return new Color(
                Math.min(255, (int) (c.getRed() * factor)),
                Math.min(255, (int) (c.getGreen() * factor)),
                Math.min(255, (int) (c.getBlue() * factor)));
    }

    private Color darker(Color c, float factor) {
        return new Color(
                (int) (c.getRed() * factor),
                (int) (c.getGreen() * factor),
                (int) (c.getBlue() * factor));
    }
}
