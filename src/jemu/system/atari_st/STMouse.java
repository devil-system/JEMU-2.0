/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Processes emulated mouse input for Atari ST.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atari_st;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import jemu.core.device.Device;
import jemu.ui.Display;

public class STMouse extends Device implements MouseListener, MouseMotionListener {

    private final STKeyboard keyboard;
    private Display display;

    private int lastX = -1;
    private int lastY = -1;
    private int accX = 0;
    private int accY = 0;

    private boolean leftButton = false;
    private boolean rightButton = false;
    private boolean lastLeft = false;
    private boolean lastRight = false;
    private boolean enabled = true;
    private boolean relativeMode = true;

    private boolean captured = false;
    private boolean pointerInsideDisplay = false;
    private boolean escapeVisible = false;
    private boolean warping = false;

    private int captureCenterX = 0;
    private int captureCenterY = 0;

    private int cycleAccum = 0;
    private static final int MOUSE_THROTTLE = 200;

    private Robot robot;
    private Cursor invisibleCursor;

    public STMouse(STKeyboard keyboard) {
        super("ST Mouse");
        this.keyboard = keyboard;
        if (!GraphicsEnvironment.isHeadless()) {
            try {
                robot = new Robot();
            } catch (AWTException ex) {
                robot = null;
            }
        }
    }

    private Cursor getInvisibleCursor() {
        if (invisibleCursor == null) {
            BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
            invisibleCursor =
                    Toolkit.getDefaultToolkit()
                            .createCustomCursor(img, new Point(0, 0), "invisible");
        }
        return invisibleCursor;
    }

    private void updateCursor() {
        if (display == null) return;
        if ((captured || pointerInsideDisplay) && !escapeVisible) {
            display.setCursor(getInvisibleCursor());
        } else {
            display.setCursor(Cursor.getDefaultCursor());
        }
    }

    public void setDisplay(Display display) {
        if (this.display != null) {
            this.display.removeMouseListener(this);
            this.display.removeMouseMotionListener(this);
        }
        this.display = display;
        if (display != null) {
            display.addMouseListener(this);
            display.addMouseMotionListener(this);
        }
    }

    @Override
    public void reset() {
        lastX = -1;
        lastY = -1;
        accX = 0;
        accY = 0;
        leftButton = false;
        rightButton = false;
        lastLeft = false;
        lastRight = false;
        enabled = true;
        relativeMode = true;
        captured = false;
        pointerInsideDisplay = false;
        escapeVisible = false;
        warping = false;
        captureCenterX = 0;
        captureCenterY = 0;
        cycleAccum = 0;
        updateCursor();
    }

    public void tick() {
        if (!enabled || !relativeMode) return;
        if (++cycleAccum < MOUSE_THROTTLE) return;
        cycleAccum = 0;
        sendPendingPacket();
    }

    public synchronized void setEnabled(boolean value) {
        enabled = value;
        if (!enabled) {
            accX = 0;
            accY = 0;
        }
    }

    public synchronized void setRelativeMode(boolean value) {
        relativeMode = value;
    }

    private synchronized void sendPendingPacket() {
        boolean buttonsChanged = (leftButton != lastLeft) || (rightButton != lastRight);
        boolean moved = (accX != 0 || accY != 0);
        if (!moved && !buttonsChanged) return;

        int dx = clampDelta(accX);
        int dy = clampDelta(accY);
        accX -= dx;
        accY -= dy;

        int header = 0xF8 | (leftButton ? 0x02 : 0x00) | (rightButton ? 0x01 : 0x00);

        keyboard.queueMousePacket(header, dx, dy);

        lastLeft = leftButton;
        lastRight = rightButton;
    }

    // ?? MouseListener / MouseMotionListener ??????????????????????????

    @Override
    public void mousePressed(MouseEvent e) {
        updateButtons(e, true);
        if (e.getButton() == MouseEvent.BUTTON2) {
            captured = false;
            escapeVisible = true;
            lastX = -1;
            lastY = -1;
        } else {
            captured = true;
            escapeVisible = false;
            centerCapture(e);
            updateCursor();
            cycleAccum = MOUSE_THROTTLE;
            return;
        }
        updateCursor();
        updatePosition(e);
        cycleAccum = MOUSE_THROTTLE;
    }

    @Override
    public void mouseReleased(MouseEvent e) {
        updateButtons(e, false);
        updatePosition(e);
        cycleAccum = MOUSE_THROTTLE;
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
    public void mouseClicked(MouseEvent e) {}

    @Override
    public void mouseEntered(MouseEvent e) {
        pointerInsideDisplay = true;
        updatePosition(e);
        updateCursor();
    }

    @Override
    public void mouseExited(MouseEvent e) {
        if (!captured) {
            pointerInsideDisplay = false;
            escapeVisible = false;
            updateCursor();
        }
        confinePointer(e);
    }

    // ?? interne Hilfsmethoden ????????????????????????????????????????

    private void updatePosition(MouseEvent e) {
        if (warping) return;
        if (!enabled || !relativeMode) return;

        if (captured && display != null) {
            if (captureCenterX <= 0 || captureCenterY <= 0) {
                centerCapture(e);
            }
            int dx = e.getX() - captureCenterX;
            int dy = e.getY() - captureCenterY;
            if (dx != 0 || dy != 0) {
                accX += clampDelta(dx);
                accY += clampDelta(dy);
                recenterPointer();
            }
            lastX = captureCenterX;
            lastY = captureCenterY;
            return;
        }

        int x = e.getX();
        int y = e.getY();
        if (lastX >= 0) {
            accX += clampDelta(x - lastX);
            accY += clampDelta(y - lastY);
        }
        lastX = x;
        lastY = y;
    }

    private void updateButtons(MouseEvent e, boolean down) {
        int button = e.getButton();
        if (button == MouseEvent.BUTTON1) {
            leftButton = down;
        } else if (button == MouseEvent.BUTTON3) {
            rightButton = down;
        }
    }

    private Point confinePointer(MouseEvent e) {
        if (captured) {
            recenterPointer();
            return new Point(captureCenterX, captureCenterY);
        }
        return new Point(e.getX(), e.getY());
    }

    private void centerCapture(MouseEvent e) {
        if (display == null) {
            captureCenterX = e.getX();
            captureCenterY = e.getY();
            return;
        }
        captureCenterX = Math.max(1, display.getWidth() / 2);
        captureCenterY = Math.max(1, display.getHeight() / 2);
        lastX = captureCenterX;
        lastY = captureCenterY;
        recenterPointer();
    }

    private void recenterPointer() {
        if (!captured || display == null || robot == null || !display.isShowing()) return;
        try {
            Point screen = display.getLocationOnScreen();
            warping = true;
            robot.mouseMove(screen.x + captureCenterX, screen.y + captureCenterY);
        } catch (IllegalComponentStateException ex) {
            // Component not yet visible
        } finally {
            warping = false;
        }
    }

    private static int clampDelta(int d) {
        return d < -127 ? -127 : (d > 127 ? 127 : d);
    }
}
