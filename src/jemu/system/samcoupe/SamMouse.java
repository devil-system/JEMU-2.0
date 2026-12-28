/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Processes emulated mouse input for SAM Coupe.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.samcoupe;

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
 * Blue Alpha SAM Mouse. Ported from SimCoupe's Mouse.cpp (Simon Owen, based on Allan Skillman) for
 * the guest protocol side; pointer capture follows the proven EnterMice/PCW16 pattern (click to
 * capture with an invisible cursor and robot recentering, the recapturing click is swallowed,
 * middle button releases the capture and never reaches the guest).
 *
 * <p>Protocol: sequential nibble reads through port 0xFE with the high byte 0xFF, ANDed onto the
 * F-key row. The 9-byte sequence is strobe 0xFF, dummy 0xFF, buttons (active low, bit0 left, bit1
 * middle, bit2 right), then three nibbles of Y movement and three of X (12-bit two's complement
 * deltas, up+/right+, clamped to +/-127 per epoch). Any read gap longer than ~38 us (228 T-states
 * at 6 MHz) re-arms the strobe (SimCoupe's MouseReset event, evaluated lazily here).
 */
final class SamMouse implements MouseListener, MouseMotionListener {

    /** Lazy MOUSE_RESET_TIME: usecs_to_tstates(38) at 6 MHz. */
    private static final int RESET_CYCLES = 228;

    private static final int LIMIT = 127;

    private final SamCoupe machine;
    private Display display;
    private Robot robot;
    private Cursor invisibleCursor;

    private int captureCenterX;
    private int captureCenterY;
    private boolean captured;
    private boolean swallowedPress;
    private boolean warping;

    /* ---------------- guest protocol state ---------------- */

    private int deltaX, deltaY; /* tracked, clamped +/-127 */
    private int readX, readY; /* latched for the current epoch */
    private int buttons; /* bit0 left, bit1 middle, bit2 right */
    private final int[] buffer = new int[9];
    private int bufPos;
    private long lastIn = -RESET_CYCLES * 2L;

    /**
     * Host pixels to SAM mouse units, -Dsamcoupe.mouseScale (0.3 = SimCoupe's default
     * mousemult=30).
     */
    private final double scale =
            Double.parseDouble(System.getProperty("samcoupe.mouseScale", "0.3"));

    private double fracX, fracY;

    SamMouse(SamCoupe machine) {
        this.machine = machine;
        buffer[0] = 0xff;
        buffer[1] = 0xff;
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
        bufPos = 0;
        deltaX = deltaY = 0;
        readX = readY = 0;
        buttons = 0;
        captured = false;
        swallowedPress = false;
        fracX = fracY = 0;
        updateCursor();
    }

    /* ---------------- guest side ---------------- */

    /** Serves the next mouse nibble; ANDed onto port 0xFE/0xFF reads. */
    synchronized int in(long totalCycles) {
        if (totalCycles - lastIn > RESET_CYCLES) {
            bufPos = 0; /* strobe re-arm after >38 us */
        }
        lastIn = totalCycles;

        if (bufPos == 2) {
            buffer[2] = ~buttons;
            buffer[3] = (deltaY & 0xf00) >> 8;
            buffer[4] = (deltaY & 0x0f0) >> 4;
            buffer[5] = deltaY & 0x00f;
            buffer[6] = (deltaX & 0xf00) >> 8;
            buffer[7] = (deltaX & 0x0f0) >> 4;
            buffer[8] = deltaX & 0x00f;
            readX = deltaX;
            readY = deltaY;
        }

        int offset = bufPos++ % 9;
        int value = buffer[offset];
        if (offset == 8) {
            /* epoch end: report only NEW movement in the next epoch */
            buffer[3] = buffer[4] = buffer[5] = 0;
            buffer[6] = buffer[7] = buffer[8] = 0;
            deltaX -= readX;
            deltaY -= readY;
            readX = readY = 0;
            bufPos++; /* next epoch starts at dummy */
        }
        return 0xf0 | value;
    }

    /* host movement in SAM units: right+, up+ (SimCoupe MoveNative) */
    synchronized void hostMouseDelta(int dx, int dy) {
        fracX += dx * scale;
        fracY += dy * scale;
        int gx = fracX >= 0 ? (int) Math.floor(fracX) : (int) Math.ceil(fracX);
        int gy = fracY >= 0 ? (int) Math.floor(fracY) : (int) Math.ceil(fracY);
        fracX -= gx;
        fracY -= gy;
        deltaX += gx;
        deltaY += gy;
        if (deltaX > LIMIT) deltaX = LIMIT;
        if (deltaX < -LIMIT) deltaX = -LIMIT;
        if (deltaY > LIMIT) deltaY = LIMIT;
        if (deltaY < -LIMIT) deltaY = -LIMIT;
    }

    synchronized void hostMouseButton(int bit, boolean down) {
        if (down) {
            buttons |= bit;
        } else {
            buttons &= ~bit;
        }
    }

    /* ---------------- host side (capture, PCW16/Enterprise pattern) ---------------- */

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
        /* SimCoupe SetButton: bit0 = left, bit1 = middle, bit2 = right.
         * The middle button releases the capture and never reaches the
         * guest (PCW16 constraint). */
        if (e.getButton() == MouseEvent.BUTTON1) {
            hostMouseButton(0x01, down);
        } else if (e.getButton() == MouseEvent.BUTTON3) {
            hostMouseButton(0x04, down);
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
            /* SAM mouse counts right/up positive (MoveNative(dx, -dy)). */
            hostMouseDelta(dx, -dy);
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
                            .createCustomCursor(img, new Point(0, 0), "sam-mouse");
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
