/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Processes emulated mouse input for Thomson TO8.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.to8;

import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import jemu.core.device.Device;
import jemu.ui.Display;

/** Thomson TO8/TO8D Mouse */
public class Mouse extends Device implements MouseListener, MouseMotionListener {

    protected TO8 to8;
    protected Display display;
    protected int pixelSize = 2;
    protected int pixelOffsetX = 0;
    protected int pixelOffsetY = 0;

    public Mouse() {
        super("TO8 Mouse");
    }

    public void setComputer(TO8 to8) {
        this.to8 = to8;
    }

    public void setDisplay(Display display) {
        this.display = display;
        if (display != null) {
            display.addMouseListener(this);
            display.addMouseMotionListener(this);
        }
    }

    public void setPixelSize(int size, int x, int y) {
        this.pixelSize = size;
        this.pixelOffsetX = x;
        this.pixelOffsetY = y;
    }

    protected void updatePosition(MouseEvent e) {
        if (to8 == null || to8.memory == null || to8.getDisplay() == null) {
            return;
        }

        int x = e.getX() - pixelOffsetX;
        int y = e.getY() - pixelOffsetY;
        if (to8.getDisplay().isLarge()) {
            x /= 2;
            y /= 2;
        }

        // In 80-column mode (0x2A), use full resolution
        if (to8.video != null && to8.video.getMode() == 0x2A) {
            x = x;
            y = y / pixelSize;
        } else {
            x = x / pixelSize;
            y = y / pixelSize;
        }

        to8.memory.setMouseXY(x, y);
        to8.memory.mouseMove();
    }

    @Override
    public void mouseClicked(MouseEvent e) {}

    @Override
    public void mouseEntered(MouseEvent e) {}

    @Override
    public void mouseExited(MouseEvent e) {}

    @Override
    public void mousePressed(MouseEvent e) {
        if (to8 != null && to8.memory != null) {
            to8.memory.mouseButtons(0x03);
        }
    }

    @Override
    public void mouseReleased(MouseEvent e) {
        if (to8 != null && to8.memory != null) {
            to8.memory.mouseButtons(0x00);
        }
    }

    @Override
    public void mouseDragged(MouseEvent e) {
        updatePosition(e);
    }

    @Override
    public void mouseMoved(MouseEvent e) {
        updatePosition(e);
    }

    @Override
    public void reset() {}
}
