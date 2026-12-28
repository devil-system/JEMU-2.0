/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Processes emulated mouse input for Enterprise.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.enterprise;

import java.awt.AWTException;
import java.awt.Cursor;
import java.awt.GraphicsEnvironment;
import java.awt.IllegalComponentStateException;
import java.awt.Point;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.awt.image.BufferedImage;
import jemu.ui.Display;

/**
 * Host mouse forwarded to the guest through the EnterMice interface (the Enterprise has no native
 * mouse; SymbOS EP and EXOS extensions query it via port 0xB7 RTS / port 0xB6 data nibbles).
 *
 * <p>Pointer capture follows the PCW16 pattern: click to capture with an invisible cursor and robot
 * recentering, the recapturing click is swallowed, middle button releases the capture and never
 * reaches the guest. Movement is accumulated as EnterMice packet deltas (positive left/up, like
 * ep128emu's prv-pos convention).
 */
public class EnterpriseMouse implements MouseListener, MouseMotionListener {

    private final Enterprise machine;
    private Display display;
    private Robot robot;
    private Cursor invisibleCursor;

    private int captureCenterX;
    private int captureCenterY;
    private boolean captured;
    private boolean swallowedPress;
    private boolean warping;

    /** Remaining guest deltas in EnterMice units (left+, up+). */
    private int accX, accY;

    private double fracX, fracY;

    /** host pixels to EnterMice units, -Denterprise.mouseScale (0.5). */
    private final double scale =
            Double.parseDouble(System.getProperty("enterprise.mouseScale", "0.5"));

    EnterpriseMouse(Enterprise machine) {
        this.machine = machine;
        if (!GraphicsEnvironment.isHeadless()) {
            try {
                robot = new Robot();
            } catch (AWTException ex) {
                robot = null;
            }
        }
    }

    void setDisplay(Display value) {
        if (display == value) {
            return;
        }
        if (display != null) {
            display.removeMouseListener(this);
            display.removeMouseMotionListener(this);
        }
        display = value;
        if (display != null) {
            display.setFocusable(true);
            display.addMouseListener(this);
            display.addMouseMotionListener(this);
        }
    }

    void reset() {
        captured = false;
        accX = 0;
        accY = 0;
        fracX = 0;
        fracY = 0;
        updateCursor();
    }

    /** Headless/test feed: queue EnterMice deltas directly. */
    void injectMove(int dx, int dy) {
        accX += dx;
        accY += dy;
        machine.hostMouseDelta(dx, dy);
    }

    /** Headless/test feed: button 1 = left, 2 = right. */
    void injectButton(int button, boolean down) {
        if (button == 1) {
            machine.hostMouseButtons(0x01, down);
        } else if (button == 2) {
            machine.hostMouseButtons(0x02, down);
        }
    }

    @Override
    public void mousePressed(MouseEvent e) {
        requestDisplayFocus();
        swallowedPress = false;
        if (e.getButton() != MouseEvent.BUTTON2 && !captured) {
            /* The click that recaptures the pointer is consumed by the
             * host UI and must not reach the guest as a button press. */
            captured = true;
            centerCapture(e);
            updateCursor();
            swallowedPress = true;
            return;
        }
        if (e.getButton() == MouseEvent.BUTTON2) {
            captured = false;
            updateCursor();
            return;
        }
        updateButtons(e, true);
        captured = true;
        centerCapture(e);
        updateCursor();
    }

    @Override
    public void mouseReleased(MouseEvent e) {
        requestDisplayFocus();
        if (swallowedPress) {
            swallowedPress = false;
            return;
        }
        updateButtons(e, false);
    }

    @Override
    public void mouseDragged(MouseEvent e) {
        if (captured) {
            updatePosition(e);
        }
    }

    @Override
    public void mouseMoved(MouseEvent e) {
        if (captured) {
            updatePosition(e);
        }
    }

    @Override
    public void mouseEntered(MouseEvent e) {}

    @Override
    public void mouseExited(MouseEvent e) {
        if (captured) {
            recenterPointer();
        }
    }

    @Override
    public void mouseClicked(MouseEvent e) {}

    private void updateButtons(MouseEvent e, boolean down) {
        if (e.getButton() == MouseEvent.BUTTON1) {
            machine.hostMouseButtons(0x01, down);
        } else if (e.getButton() == MouseEvent.BUTTON3) {
            machine.hostMouseButtons(0x02, down);
        }
    }

    private void updatePosition(MouseEvent e) {
        if (warping || !captured) {
            return;
        }
        if (captureCenterX <= 0 || captureCenterY <= 0) {
            centerCapture(e);
        }
        int dx = e.getX() - captureCenterX;
        int dy = e.getY() - captureCenterY;
        if (dx != 0 || dy != 0) {
            /* EnterMice deltas are positive left/up. */
            fracX += -dx * scale;
            fracY += -dy * scale;
            int gx = (int) fracX;
            int gy = (int) fracY;
            if (gx != 0 || gy != 0) {
                fracX -= gx;
                fracY -= gy;
                machine.hostMouseDelta(gx, gy);
            }
            recenterPointer();
        }
    }

    private void centerCapture(MouseEvent e) {
        if (display == null) {
            captureCenterX = e.getX();
            captureCenterY = e.getY();
            return;
        }
        captureCenterX = Math.max(1, display.getWidth() / 2);
        captureCenterY = Math.max(1, display.getHeight() / 2);
        recenterPointer();
    }

    private void recenterPointer() {
        if (!captured || display == null || robot == null || !display.isShowing()) {
            return;
        }
        try {
            Point screen = display.getLocationOnScreen();
            warping = true;
            robot.mouseMove(screen.x + captureCenterX, screen.y + captureCenterY);
        } catch (IllegalComponentStateException ex) {
            // display not visible yet
        } finally {
            warping = false;
        }
    }

    private void requestDisplayFocus() {
        if (display == null) {
            return;
        }
        display.setFocusable(true);
        display.requestFocus();
        display.requestFocusInWindow();
    }

    private Cursor getInvisibleCursor() {
        if (invisibleCursor == null) {
            BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
            invisibleCursor =
                    Toolkit.getDefaultToolkit()
                            .createCustomCursor(img, new Point(0, 0), "enterprise-mouse");
        }
        return invisibleCursor;
    }

    private void updateCursor() {
        if (display == null) {
            return;
        }
        if (captured) {
            display.setCursor(getInvisibleCursor());
        } else {
            display.setCursor(Cursor.getDefaultCursor());
        }
    }
}
