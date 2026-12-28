/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Processes emulated mouse input for Amstrad PCW.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw;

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

/**
 * Host mouse exposed through one of the PCW mouse protocols modelled after the reference emulator
 * "1985" (salvogendut/1985, src/pcwmouse.c):
 *
 * <pre>
 *  amx      - AMX mouse at ports A0-A3
 *              A0 vertical movement: low nibble up, high nibble down
 *              A1 horizontal movement: low nibble right, high nibble left
 *              A2 buttons in bits 0..2, active-low: left, middle, right;
 *                 write FF then 00 to reset the movement counters
 *              A3 8255 mode control
 *  kempston - Kempston mouse at ports D0-D4
 *              D0/D2 X counter, D1/D3 Y counter, D4 active-low L/R buttons
 *  keymouse - keyboard-matrix overlay at 0x3FFB-0x3FFE (no I/O ports)
 *              3FFB b7=middle button, b6-b0=signed 7-bit X position
 *              3FFC b7-b6=Y[6:5], 3FFD b4-b0=Y[4:0]
 *              3FFE b7=left button, b6=right button
 * </pre>
 *
 * The selection is made with {@code -Djemu.pcw.mouse=amx|kempston|keymouse|off} (default: kempston
 * — its absolute counters track smoothly under SymbOS, while the AMX relative counters are polled
 * slowly by the SymbOS driver, which makes the cursor advance in visible steps; 1985 behaves the
 * same).
 */
final class PCWMouse extends Device implements MouseListener, MouseMotionListener {

    static final int TYPE_OFF = 0;
    static final int TYPE_AMX = 1;
    static final int TYPE_KEMPSTON = 2;
    static final int TYPE_KEYMOUSE = 3;

    /* Tuning constants taken from 1985/src/pcwmouse.c. The per-poll drain
     * cap is raised from 1985's value of 3 to the nibble maximum: guest
     * drivers poll A0/A1 only about 50x per second, and a small cap makes
     * the cursor advance in visible multi-pixel steps instead of smoothly.
     * Both values are tunable via system properties. */
    private static final float AMX_MAX_PENDING = 32767.0f;
    private static final float DEFAULT_AMX_SENSITIVITY = 0.50f;
    private static final int DEFAULT_AMX_MAX_PER_POLL = 15;
    private static final float KEYMOUSE_SENSITIVITY = 0.125f;

    private final int type;
    private final float amxSensitivity;
    private final int amxMaxPerPoll;

    private Display display;
    private Robot robot;
    private Cursor invisibleCursor;

    private float amxX;
    private float amxY;

    private float kempstonFracX;
    private float kempstonFracY;
    private int kempstonX;
    private int kempstonY;

    private float keymouseFracX;
    private float keymouseFracY;
    private int keymouseX;
    private int keymouseY;

    private int buttons; // active-high host state: L/M/R bits 0..2
    private int control;
    private boolean resetArmed;

    /* Capture bookkeeping, same UX as jemu.system.amiga.AmigaMouse. */
    private int lastX = -1;
    private int lastY = -1;
    private boolean captured;
    private boolean swallowedPress;
    private boolean pointerInsideDisplay;
    private boolean escapeVisible;
    private boolean warping;
    private int captureCenterX;
    private int captureCenterY;

    PCWMouse() {
        super("PCW Mouse");
        /* Kempston is the default: its absolute 8-bit counters give smooth
         * tracking, while SymbOS's AMX driver polls the relative counters
         * slowly, so the cursor advances in visible multi-pixel steps there
         * (the reference emulator 1985 shows the same AMX behaviour). */
        String wanted = System.getProperty("jemu.pcw.mouse", "kempston").toLowerCase();
        int t = TYPE_KEMPSTON;
        if (wanted.equals("off") || wanted.equals("none")) {
            t = TYPE_OFF;
        } else if (wanted.equals("amx")) {
            t = TYPE_AMX;
        } else if (wanted.equals("keymouse")) {
            t = TYPE_KEYMOUSE;
        }
        type = t;
        amxSensitivity = floatProp("jemu.pcw.mouse.sensitivity", DEFAULT_AMX_SENSITIVITY);
        amxMaxPerPoll = intProp("jemu.pcw.mouse.maxperpoll", DEFAULT_AMX_MAX_PER_POLL);
        if (!GraphicsEnvironment.isHeadless()) {
            try {
                robot = new Robot();
            } catch (AWTException ex) {
                robot = null;
            }
        }
    }

    private static float floatProp(String key, float def) {
        try {
            float v = Float.parseFloat(System.getProperty(key));
            return v > 0 ? v : def;
        } catch (Exception ex) {
            return def;
        }
    }

    private static int intProp(String key, int def) {
        try {
            int v = Integer.parseInt(System.getProperty(key));
            return v >= 1 && v <= 15 ? v : def;
        } catch (Exception ex) {
            return def;
        }
    }

    boolean isPresent() {
        return type != TYPE_OFF;
    }

    void setDisplay(Display value) {
        if (display != null) {
            display.removeMouseListener(this);
            display.removeMouseMotionListener(this);
        }
        display = value;
        if (display != null && type != TYPE_OFF) {
            display.addMouseListener(this);
            display.addMouseMotionListener(this);
        }
        updateCursor();
    }

    @Override
    public void reset() {
        synchronized (this) {
            amxX = amxY = 0;
            kempstonFracX = kempstonFracY = 0;
            kempstonX = kempstonY = 0;
            keymouseFracX = keymouseFracY = 0;
            keymouseX = keymouseY = 0;
            buttons = 0;
            control = 0;
            resetArmed = false;
        }
        lastX = -1;
        lastY = -1;
        captured = false;
        pointerInsideDisplay = false;
        escapeVisible = false;
        captureCenterX = 0;
        captureCenterY = 0;
        updateCursor();
    }

    /* ------------------------------------------------------------------ *
     *  Port interface, called from PCW.readPort/writePort                *
     * ------------------------------------------------------------------ */

    boolean handlesPort(int low) {
        if (type == TYPE_AMX) {
            return low >= 0xa0 && low <= 0xa3;
        }
        if (type == TYPE_KEMPSTON) {
            return low >= 0xd0 && low <= 0xd4;
        }
        return false;
    }

    synchronized int read(int low) {
        if (type == TYPE_AMX) {
            return readAmx(low);
        }
        if (type == TYPE_KEMPSTON) {
            return readKempston(low);
        }
        return 0xff;
    }

    synchronized void write(int low, int value) {
        if (type != TYPE_AMX) {
            return;
        }
        if (low == 0xa2) {
            if (value == 0xff) {
                resetArmed = true;
            } else {
                if (value == 0x00 && resetArmed) {
                    amxX = 0;
                    amxY = 0;
                }
                resetArmed = false;
            }
        } else if (low == 0xa3) {
            control = value & 0xff;
        }
    }

    private int readAmx(int low) {
        switch (low) {
            case 0xa0:
                if (amxY <= -1.0f) {
                    return consumeNegative(this, false);
                }
                if (amxY >= 1.0f) {
                    return consumePositive(this, false) << 4;
                }
                return 0;
            case 0xa1:
                if (amxX >= 1.0f) {
                    return consumePositive(this, true);
                }
                if (amxX <= -1.0f) {
                    return consumeNegative(this, true) << 4;
                }
                return 0;
            case 0xa2:
                /* Only the low three 8255 port-C lines are button inputs;
                 * the unused upper lines stay low so PCW software can tell
                 * an AMX interface from an absent device returning FF. */
                return 0x07 & ~buttons;
            case 0xa3:
                return 0;
            default:
                return 0xff;
        }
    }

    private int readKempston(int low) {
        switch (low) {
            case 0xd0:
            case 0xd2:
                return kempstonX & 0xff;
            case 0xd1:
            case 0xd3:
                return kempstonY & 0xff;
            case 0xd4:
                {
                    /* Spectrum-Kempston convention: bit 0 = right, bit 1 = left,
                     * active-low (as in 1985 and ZEsarUX). */
                    int value = 0xff;
                    if ((buttons & (1 << 2)) != 0) {
                        value &= ~(1 << 0);
                    }
                    if ((buttons & (1 << 0)) != 0) {
                        value &= ~(1 << 1);
                    }
                    return value;
                }
            default:
                return 0xff;
        }
    }

    private int consumePositive(PCWMouse m, boolean x) {
        float pending = x ? m.amxX : m.amxY;
        int n = (int) pending;
        if (n > amxMaxPerPoll) {
            n = amxMaxPerPoll;
        }
        pending -= n;
        if (x) {
            m.amxX = pending;
        } else {
            m.amxY = pending;
        }
        return n;
    }

    private int consumeNegative(PCWMouse m, boolean x) {
        float pending = x ? m.amxX : m.amxY;
        int n = (int) -pending;
        if (n > amxMaxPerPoll) {
            n = amxMaxPerPoll;
        }
        pending += n;
        if (x) {
            m.amxX = pending;
        } else {
            m.amxY = pending;
        }
        return n;
    }

    /**
     * Keymouse: overlay X/Y/button bytes onto rows 11-14 of the keyboard scan window. The reference
     * emulator places the window at 0x3FF0; JEMU keeps it at PCWKeyboard.KEYBOARD_BASE (0x0FFF0),
     * so the overlay bytes live at 0x0FFFB-0x0FFFE here.
     */
    synchronized void overlayKeyboard(PCWMemory memory) {
        if (type != TYPE_KEYMOUSE) {
            return;
        }
        int x = keymouseX & 0x7f;
        int y = keymouseY & 0x7f;
        int mb = (buttons >> 1) & 1;
        int lb = buttons & 1;
        int rb = (buttons >> 2) & 1;
        memory.writePhysical(0x0fffb, (mb << 7) | x);
        int c = memory.readPhysical(0x0fffc);
        memory.writePhysical(0x0fffc, (c & 0x3f) | ((y & 0x60) << 1));
        int d = memory.readPhysical(0x0fffd);
        memory.writePhysical(0x0fffd, (d & 0xe0) | (y & 0x1f));
        int e = memory.readPhysical(0x0fffe);
        memory.writePhysical(0x0fffe, (e & 0x3f) | (lb << 7) | (rb << 6));
    }

    /* ------------------------------------------------------------------ *
     *  Host mouse capture, same behaviour as the other JEMU systems      *
     * ------------------------------------------------------------------ */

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

    /** Package-visible for diagnostics: feed host pixel deltas. */
    synchronized void addRelativeMovement(int dx, int dy) {
        amxX = clampPending(amxX + dx * amxSensitivity);
        amxY = clampPending(amxY + dy * amxSensitivity);

        kempstonFracX += dx;
        kempstonFracY -= dy;
        int wholeX = (int) kempstonFracX;
        int wholeY = (int) kempstonFracY;
        if (wholeX != 0) {
            kempstonX = (kempstonX + wholeX) & 0xff;
            kempstonFracX -= wholeX;
        }
        if (wholeY != 0) {
            kempstonY = (kempstonY + wholeY) & 0xff;
            kempstonFracY -= wholeY;
        }

        keymouseFracX += dx * KEYMOUSE_SENSITIVITY;
        keymouseFracY += dy * KEYMOUSE_SENSITIVITY;
        int kmDx = (int) keymouseFracX;
        int kmDy = (int) keymouseFracY;
        if (kmDx != 0) {
            keymouseX = (keymouseX + kmDx) & 0x7f;
            keymouseFracX -= kmDx;
        }
        if (kmDy != 0) {
            keymouseY = (keymouseY + kmDy) & 0x7f;
            keymouseFracY -= kmDy;
        }
    }

    /** Package-visible for diagnostics: button 0=left, 1=middle, 2=right. */
    synchronized void setButtonHost(int button, boolean down) {
        if (down) {
            buttons |= 1 << button;
        } else {
            buttons &= ~(1 << button);
        }
    }

    private static float clampPending(float v) {
        if (v > AMX_MAX_PENDING) {
            return AMX_MAX_PENDING;
        }
        if (v < -AMX_MAX_PENDING) {
            return -AMX_MAX_PENDING;
        }
        return v;
    }

    private synchronized void clearPendingMovement() {
        amxX = 0;
        amxY = 0;
    }

    @Override
    public void mousePressed(MouseEvent e) {
        swallowedPress = false;
        if (e.getButton() != MouseEvent.BUTTON2 && !captured) {
            /* The click that recaptures the pointer is consumed by the
             * host UI and must not reach the guest as a button press. */
            captured = true;
            escapeVisible = false;
            clearPendingMovement();
            centerCapture(e);
            updateCursor();
            swallowedPress = true;
            return;
        }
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
            updateCursor();
            return;
        }
        updateCursor();
        updatePosition(e);
    }

    @Override
    public void mouseReleased(MouseEvent e) {
        if (swallowedPress) {
            swallowedPress = false;
            return;
        }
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
        updateCursor();
    }

    @Override
    public void mouseExited(MouseEvent e) {
        if (!captured) {
            pointerInsideDisplay = false;
            escapeVisible = false;
            updateCursor();
        }
        if (captured && !middleButton()) {
            recenterPointer();
        }
    }

    private synchronized boolean middleButton() {
        return (buttons & (1 << 1)) != 0;
    }

    private void updateButtons(MouseEvent e, boolean down) {
        int button = e.getButton();
        int mask = button == MouseEvent.BUTTON1 ? 1 : button == MouseEvent.BUTTON2 ? 2 : 4;
        synchronized (this) {
            if (down) {
                buttons |= mask;
            } else {
                buttons &= ~mask;
            }
        }
    }

    private void updatePosition(MouseEvent e) {
        if (warping || !captured) {
            return;
        }
        if (!middleButton() && display != null) {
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
        if (!captured
                || middleButton()
                || display == null
                || robot == null
                || !display.isShowing()) {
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

    private static int clampDelta(int delta) {
        return delta < -127 ? -127 : (delta > 127 ? 127 : delta);
    }
}
