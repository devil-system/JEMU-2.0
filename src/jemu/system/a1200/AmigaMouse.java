/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Processes emulated mouse input for Amiga 1200.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a1200;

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
import jemu.core.device.Device;
import jemu.ui.Display;

final class AmigaMouse extends Device implements MouseListener, MouseMotionListener {

    private Display display;
    private int lastX = -1;
    private int lastY = -1;
    private int counterX;
    private int counterY;
    private int pendingX;
    private int pendingY;
    private volatile boolean leftButton;
    private volatile boolean rightButton;
    private volatile boolean middleButton;
    private boolean captured = false;
    private boolean pointerInsideDisplay;
    private boolean escapeVisible;
    private boolean warping;
    private int captureCenterX;
    private int captureCenterY;
    private Robot robot;

    /*
     * Host mouse events can contain many pixels at once (and may be scaled by
     * the window manager).  A real Amiga mouse reaches JOY0DAT through its
     * quadrature signals over time.  Feeding the complete host delta directly
     * into the 8-bit counters makes software which polls JOY0DAT see huge,
     * sometimes wrapping jumps.  Drain a bounded queue at raster cadence.
     */
    private static final int COUNTS_PER_SCANLINE = 2;
    private static final int MAX_PENDING_COUNTS = 512;

    AmigaMouse() {
        super("Amiga Mouse");
        if (!GraphicsEnvironment.isHeadless()) {
            try {
                robot = new Robot();
            } catch (AWTException ex) {
                robot = null;
            }
        }
    }

    private Cursor invisibleCursor;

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
        if (display == null) {
            return;
        }

        if ((captured || pointerInsideDisplay) && !escapeVisible) {
            display.setCursor(getInvisibleCursor());
        } else {
            display.setCursor(Cursor.getDefaultCursor());
        }
    }

    void setDisplay(Display display) {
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

    synchronized int readJoy0Dat() {
        return ((counterY & 0xFF) << 8) | (counterX & 0xFF);
    }

    /** Applies JOYTEST to both mouse counter bytes, preserving phase bits. */
    synchronized void writeJoytest(int value) {
        counterX = (counterX & 0x03) | (value & 0xFC);
        counterY = (counterY & 0x03) | ((value >>> 8) & 0xFC);
        pendingX = 0;
        pendingY = 0;
    }

    /** Advances the quadrature counters at Amiga raster cadence. */
    synchronized void tickScanline() {
        int dx = drainAxis(pendingX);
        int dy = drainAxis(pendingY);
        pendingX -= dx;
        pendingY -= dy;
        counterX = (counterX + dx) & 0xFF;
        counterY = (counterY + dy) & 0xFF;
    }

    synchronized void addRelativeMovement(int dx, int dy) {
        pendingX = clampPending(pendingX + dx);
        pendingY = clampPending(pendingY + dy);
    }

    private static int drainAxis(int value) {
        return Math.max(-COUNTS_PER_SCANLINE, Math.min(COUNTS_PER_SCANLINE, value));
    }

    private static int clampPending(int value) {
        return Math.max(-MAX_PENDING_COUNTS, Math.min(MAX_PENDING_COUNTS, value));
    }

    int readPotInp() {
        int v = 0xFFFF;
        if (rightButton) {
            v &= ~0x0400;
        }
        if (middleButton) {
            v &= ~0x0100;
        }
        return v;
    }

    boolean isLeftButtonDown() {
        return leftButton;
    }

    @Override
    public void reset() {
        lastX = -1;
        lastY = -1;
        counterX = 0;
        counterY = 0;
        pendingX = 0;
        pendingY = 0;
        leftButton = false;
        rightButton = false;
        middleButton = false;
        captured = false;
        pointerInsideDisplay = false;
        escapeVisible = false;
        warping = false;
        captureCenterX = 0;
        captureCenterY = 0;
        this.updateCursor();
    }

    @Override
    public void mousePressed(MouseEvent e) {
        updateButtons(e, true);
        if (e.getButton() == MouseEvent.BUTTON2) {
            captured = false;
            escapeVisible = true;
            lastX = -1;
            lastY = -1;
            clearPendingMovement();
        } else {
            captured = true;
            escapeVisible = false;
            clearPendingMovement();
            centerCapture(e);
            this.updateCursor();
            return;
        }
        this.updateCursor();
        updatePosition(e);
    }

    @Override
    public void mouseReleased(MouseEvent e) {
        updateButtons(e, false);
        updatePosition(e);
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
        this.updateCursor();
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

    private void updatePosition(MouseEvent e) {
        if (warping || !captured) {
            return;
        }

        if (captured && !middleButton && display != null) {
            if (captureCenterX <= 0 || captureCenterY <= 0) {
                centerCapture(e);
            }
            int dx = e.getX() - captureCenterX;
            int dy = e.getY() - captureCenterY;
            if (dx != 0 || dy != 0) {
                addRelativeMovement(clampDelta(dx), clampDelta(dy));
                recenterPointer();
            }
            lastX = captureCenterX;
            lastY = captureCenterY;
            return;
        }

        int x = e.getX();
        int y = e.getY();
        if (lastX >= 0) {
            addRelativeMovement(clampDelta(x - lastX), clampDelta(y - lastY));
        }
        lastX = x;
        lastY = y;
    }

    private void updateButtons(MouseEvent e, boolean down) {
        int button = e.getButton();
        if (button == MouseEvent.BUTTON1) {
            leftButton = down;
        } else if (button == MouseEvent.BUTTON2) {
            middleButton = down;
        } else if (button == MouseEvent.BUTTON3) {
            rightButton = down;
        }
    }

    private Point confinePointer(MouseEvent e) {
        if (captured && !middleButton) {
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
        if (!captured || middleButton || display == null || robot == null || !display.isShowing()) {
            return;
        }
        try {
            Point screen = display.getLocationOnScreen();
            warping = true;
            robot.mouseMove(screen.x + captureCenterX, screen.y + captureCenterY);
        } catch (IllegalComponentStateException ex) {
            // Component is not visible yet.
        } finally {
            warping = false;
        }
    }

    private int clampDelta(int delta) {
        return delta < -127 ? -127 : (delta > 127 ? 127 : delta);
    }

    private synchronized void clearPendingMovement() {
        pendingX = 0;
        pendingY = 0;
    }
}
