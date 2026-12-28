/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Panel that displays D64 directory in authentic C64 style.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c64;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;

/** Panel that displays D64 directory in authentic C64 style. */
public class C64DirectoryPanel extends JPanel {

    private C64CharRenderer renderer;
    private D64DiscImage disk;
    private BufferedImage directoryImage;
    private int scale = 1;

    // Selection
    private int selectedIndex = -1;
    private int hoveredIndex = -1;

    public C64DirectoryPanel(C64 c64) {
        this.renderer = new C64CharRenderer(c64);
        renderer.setScale(scale);

        setBackground(C64CharRenderer.DEFAULT_BORDER);

        // Mouse handling for selection
        addMouseListener(
                new java.awt.event.MouseAdapter() {
                    @Override
                    public void mouseClicked(java.awt.event.MouseEvent e) {
                        int lineHeight = renderer.getCharHeight();
                        int y = e.getY() - 8; // Account for border

                        if (y > 0 && y < directoryImage.getHeight() - 16) {
                            int line = y / lineHeight;
                            if (line > 0 && disk != null) { // Skip header line
                                int fileIndex = line - 1;
                                if (fileIndex < disk.getDirectoryCount()) {
                                    selectedIndex = fileIndex;
                                    repaint();

                                    if (e.getClickCount() == 2) {
                                        firePropertyChange("fileDoubleClicked", -1, fileIndex);
                                    }
                                }
                            }
                        }
                    }
                });
    }

    public C64DirectoryPanel(byte[] chargenRom) {
        this.renderer = new C64CharRenderer(chargenRom);
        renderer.setScale(scale);
        setBackground(C64CharRenderer.DEFAULT_BORDER);
    }

    public void setDisk(D64DiscImage disk) {
        this.disk = disk;
        this.selectedIndex = -1;
        updateImage();
        repaint();
    }

    public void setScale(int scale) {
        this.scale = scale;
        renderer.setScale(scale);
        updateImage();
        repaint();
    }

    public int getSelectedIndex() {
        return selectedIndex;
    }

    public void setSelectedIndex(int index) {
        this.selectedIndex = index;
        repaint();
    }

    private void updateImage() {
        if (disk != null) {
            directoryImage = renderer.renderDirectory(disk);
        } else {
            directoryImage = null;
        }

        if (directoryImage != null) {
            setPreferredSize(new Dimension(directoryImage.getWidth(), directoryImage.getHeight()));
        }
        revalidate();
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);

        if (directoryImage != null) {
            // Center the image
            int x = (getWidth() - directoryImage.getWidth()) / 2;
            int y = 0;

            g.drawImage(directoryImage, x, y, null);

            // Draw selection highlight
            if (selectedIndex >= 0 && disk != null) {
                int lineHeight = renderer.getCharHeight();
                int selY = y + 8 + (selectedIndex + 1) * lineHeight; // +1 for header

                g.setColor(new Color(255, 255, 255, 80));
                g.fillRect(x + 8, selY, directoryImage.getWidth() - 16, lineHeight);
            }
        } else {
            // Draw "NO DISK" message
            g.setColor(C64CharRenderer.DEFAULT_FG);
            g.setFont(new Font(Font.MONOSPACED, Font.BOLD, 14));
            String msg = "NO DISK LOADED";
            FontMetrics fm = g.getFontMetrics();
            int x = (getWidth() - fm.stringWidth(msg)) / 2;
            int y = getHeight() / 2;
            g.drawString(msg, x, y);
        }
    }
}
