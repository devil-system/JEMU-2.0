/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      The Mouse-Systems mouse hanging off serial port 1 of the PCW16 (MAME pcw16.cpp:
 *               com1 = mouse, 1200 baud, 5-byte packets: 0x80 | ~buttons, dx/2, dy/2, dx-dx/2,
 *               dy-dy/2).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw16;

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
 * The Mouse-Systems mouse hanging off serial port 1 of the PCW16 (MAME pcw16.cpp: com1 = mouse,
 * 1200 baud, 5-byte packets: 0x80 | ~buttons, dx/2, dy/2, dx-dx/2, dy-dy/2).
 *
 * <p>Host capture follows the same pattern as PC486Mouse: click to capture with an invisible cursor
 * and robot recentering, middle button releases.
 */
final class PCW16Mouse implements MouseListener, MouseMotionListener {

    private final PCW16 machine;
    private Display display;
    private Robot robot;
    private Cursor invisibleCursor;

    private int lastX = -1;
    private int lastY = -1;
    private int captureCenterX;
    private int captureCenterY;
    private boolean captured;
    private boolean swallowedPress;
    private boolean warping;
    private boolean leftButton;
    private boolean rightButton;

    /* Remaining guest deltas (guest units: x right+, y up+), accumulated
     * until the 1200-baud stream reports them, like MAME's m_x_delta. */
    private final int[] g = new int[2];
    private int btnSent = -1;
    private int phase;
    private final int[] pbuf = new int[5];

    PCW16Mouse(PCW16 machine) {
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
        lastX = -1;
        lastY = -1;
        captured = false;
        leftButton = false;
        rightButton = false;
        g[0] = 0;
        g[1] = 0;
        btnSent = -1;
        phase = 0;
        updateCursor();
    }

    /** Headless/test feed: move the guest pointer by (dx, dy). */
    void injectMove(int dx, int dy) {
        queueMotion(dx, dy);
    }

    /**
     * Headless/test feed: press or release a button (1 = left, 3 = right). The middle button never
     * reaches the guest: the host UI uses it to release the pointer capture.
     */
    void injectButton(int button, boolean down) {
        if (button == 1) {
            leftButton = down;
        } else if (button == 3) {
            rightButton = down;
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
        updateButtons(e, true);
        if (e.getButton() == MouseEvent.BUTTON2) {
            captured = false;
            lastX = -1;
            lastY = -1;
            updateCursor();
            return;
        }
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
            leftButton = down;
        } else if (e.getButton() == MouseEvent.BUTTON3) {
            rightButton = down;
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
            queueMotion(dx, dy);
            recenterPointer();
        }
    }

    private void queueMotion(int dx, int dy) {
        g[0] += dx;
        g[1] -= dy; // Mouse-Systems: positive delta is rightwards/upwards
        if (g[0] > 2047) {
            g[0] = 2047;
        }
        if (g[0] < -2048) {
            g[0] = -2048;
        }
        if (g[1] > 2047) {
            g[1] = 2047;
        }
        if (g[1] < -2048) {
            g[1] = -2048;
        }
    }

    /**
     * One byte time at 1200 baud, 8N1 (MAME hlemouse set_rate(1'200)). Called from PCW16.cycle() at
     * 120 Hz byte rate; streams the 5-byte report phase by phase exactly like the reference device.
     */
    void serialTick() {
        switch (phase) {
            case 0:
                {
                    int btn = buttonBits();
                    boolean dirty = g[0] != 0 || g[1] != 0 || btn != btnSent;
                    if (!dirty) {
                        return; // idle mouse transmits nothing
                    }
                    btnSent = btn;
                    pbuf[0] = 0x80 | (btn & 0x07);
                    pbuf[1] = take(0);
                    pbuf[2] = take(1);
                    pbuf[3] = take(0);
                    pbuf[4] = take(1);
                    emit(pbuf[0]);
                    phase = 1;
                    break;
                }
            default:
                emit(pbuf[phase]);
                phase = (phase >= 4) ? 0 : phase + 1;
                break;
        }
    }

    /* Deltas are clamped to -120..127 per half so no data byte can ever
     * equal the 0x80 lead-byte pattern and desynchronise the driver;
     * the remainder stays queued for the next report (MAME report_axis). */
    private int take(int axis) {
        int v = g[axis];
        if (v > 127) {
            v = 127;
        }
        if (v < -120) {
            v = -120;
        }
        g[axis] -= v;
        return v & 0xff;
    }

    /* Active-low button bits: bit2 = left, bit1 = right, bit0 = middle
     * (MAME msystems INPUT_PORTS: 0x04 BUTTON1, 0x02 right, 0x01 middle);
     * clear bit = pressed.  The middle bit always reads released - the
     * host middle button releases the pointer capture and must never
     * appear as a guest click. */
    private int buttonBits() {
        int b = 0x01;
        if (!leftButton) {
            b |= 0x04;
        }
        if (!rightButton) {
            b |= 0x02;
        }
        return b;
    }

    private void emit(int byteValue) {
        machine.serial().receive(0, byteValue);
        machine.refreshInterrupts();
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
                            .createCustomCursor(img, new Point(0, 0), "pcw16-mouse");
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
