/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Host capture; guest input passes through the MSX protocol and X7 PIO.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a5105;

import java.awt.AWTException;
import java.awt.Cursor;
import java.awt.GraphicsEnvironment;
import java.awt.IllegalComponentStateException;
import java.awt.Point;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.awt.image.BufferedImage;
import javax.swing.JMenuBar;
import javax.swing.JRootPane;
import javax.swing.MenuSelectionManager;
import javax.swing.SwingUtilities;
import javax.swing.event.ChangeListener;
import jemu.ui.Display;

/** Host capture; guest input passes through the MSX protocol and X7 PIO. */
final class A5105Mouse extends ComponentAdapter
        implements MouseListener, MouseMotionListener, FocusListener {
    interface Pointer {
        void move(int screenX, int screenY);
    }

    private final MSXMouseProtocol protocol;
    private final Pointer pointer;
    private final java.util.function.LongSupplier clock;
    private javax.swing.Timer middleHoldTimer;
    private long middleHoldStart;
    private boolean middleHeld;

    private Display display;
    private Cursor invisibleCursor;
    private boolean captured, resumeOnFocus;
    private int centerX, centerY, lastX = -1, lastY = -1;
    private double fractionX, fractionY;
    private final ChangeListener menuListener =
            e -> {
                if (menuActive()) release(true);
                else
                    SwingUtilities.invokeLater(
                            () -> {
                                if (display != null && display.isFocusOwner() && !menuActive())
                                    focusGained(null);
                            });
            };

    A5105Mouse(MSXMouseProtocol protocol) {
        this(protocol, createPointer());
    }

    A5105Mouse(MSXMouseProtocol protocol, Pointer pointer) {
        this(protocol, pointer, System::nanoTime);
    }

    A5105Mouse(MSXMouseProtocol protocol, Pointer pointer, java.util.function.LongSupplier clock) {
        this.protocol = protocol;
        this.pointer = pointer;
        this.clock = clock;
    }

    private void cancelMiddleHold() {
        middleHeld = false;
        if (middleHoldTimer != null) {
            middleHoldTimer.stop();
            middleHoldTimer = null;
        }
    }

    private void startMiddleHold() {
        cancelMiddleHold();
        middleHeld = true;
        middleHoldStart = clock.getAsLong();
        middleHoldTimer =
                new javax.swing.Timer(
                        1000,
                        e -> {
                            if (e.getSource() == middleHoldTimer) checkMiddleHold();
                        });
        middleHoldTimer.setRepeats(false);
        middleHoldTimer.start();
    }

    void checkMiddleHold() {
        if (middleHeld
                && captured
                && display != null
                && display.isFocusOwner()
                && !menuActive()
                && clock.getAsLong() - middleHoldStart >= 1000000000L) release(false);
    }

    private static Pointer createPointer() {
        if (GraphicsEnvironment.isHeadless()) return null;
        try {
            final Robot robot = new Robot();
            return robot::mouseMove;
        } catch (AWTException | SecurityException e) {
            return null;
        }
    }

    private static boolean menuActive() {
        return MenuSelectionManager.defaultManager().getSelectedPath().length != 0;
    }

    boolean isCaptured() {
        return captured;
    }

    void setDisplay(Display value) {
        release(false);
        if (display != null) {
            display.removeMouseListener(this);
            display.removeMouseMotionListener(this);
            display.removeFocusListener(this);
            display.removeComponentListener(this);
            MenuSelectionManager.defaultManager().removeChangeListener(menuListener);
        }
        display = value;
        if (display != null) {
            display.addMouseListener(this);
            display.addMouseMotionListener(this);
            display.addFocusListener(this);
            display.addComponentListener(this);
            MenuSelectionManager.defaultManager().addChangeListener(menuListener);
            cursor();
        }
    }

    void reset() {
        release(false);
    }

    void dispose() {
        setDisplay(null);
    }

    private void cursor() {
        if (display == null) return;
        if (captured && !GraphicsEnvironment.isHeadless()) {
            if (invisibleCursor == null)
                invisibleCursor =
                        Toolkit.getDefaultToolkit()
                                .createCustomCursor(
                                        new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB),
                                        new Point(),
                                        "a5105-msx-captured");
            display.setCursor(invisibleCursor);
        } else display.setCursor(Cursor.getDefaultCursor());
    }

    private void release(boolean remember) {
        cancelMiddleHold();
        resumeOnFocus = remember && (captured || resumeOnFocus);
        captured = false;
        lastX = lastY = -1;
        fractionX = fractionY = 0;
        protocol.releaseHostInput();
        cursor();
    }

    private void center() {
        if (display == null) return;
        centerX = Math.max(1, display.getWidth() / 2);
        centerY = Math.max(1, display.getHeight() / 2);
        if (pointer == null) {
            lastX = lastY = -1;
            return;
        }
        lastX = centerX;
        lastY = centerY;
        warp();
    }

    private void warp() {
        if (!captured
                || pointer == null
                || display == null
                || !display.isShowing()
                || !display.isFocusOwner()
                || menuActive()) return;
        try {
            Point screen = display.getLocationOnScreen();
            pointer.move(screen.x + centerX, screen.y + centerY);
        } catch (IllegalComponentStateException | SecurityException e) {
            release(false);
        }
    }

    private void relativeMove(int dx, int dy) {
        java.awt.Dimension viewport = display.getPointerViewportSize();
        fractionX += dx * 320.0 / Math.max(1, viewport.width);
        fractionY += dy * 250.0 / Math.max(1, viewport.height);
        int x = (int) fractionX, y = (int) fractionY;
        fractionX -= x;
        fractionY -= y;
        protocol.move(x, y);
    }

    private void motion(MouseEvent e) {
        if (!captured
                || display == null
                || !display.isFocusOwner()
                || menuActive()
                || !protocol.isEnabled()) return;
        int dx = e.getX() - (pointer != null ? centerX : lastX),
                dy = e.getY() - (pointer != null ? centerY : lastY);
        if (lastX >= 0 && (dx != 0 || dy != 0)) {
            cancelMiddleHold();
            relativeMove(dx, dy);
        }
        lastX = e.getX();
        lastY = e.getY();
        if (pointer != null && (dx != 0 || dy != 0)) warp();
    }

    public void mousePressed(MouseEvent e) {
        if (display == null || menuActive() || !protocol.isEnabled()) return;

        if (!captured && e.getButton() == MouseEvent.BUTTON2) return;
        display.setFocusable(true);
        display.requestFocusInWindow();
        if (!captured) {
            captured = true;
            resumeOnFocus = false;
            protocol.clearPointerMotion();
            center();
            if (pointer == null) {
                lastX = e.getX();
                lastY = e.getY();
            }
            cursor();
            return;
        }
        if (!captured) return;
        int button = button(e);
        if (button >= 0) {
            protocol.button(button, false);
            if (button == 1) startMiddleHold();
            else cancelMiddleHold();
        }
    }

    public void mouseReleased(MouseEvent e) {
        if (e.getButton() == MouseEvent.BUTTON2) cancelMiddleHold();
        if (!captured) return;
        int button = button(e);
        if (button >= 0) protocol.button(button, true);
    }

    private int button(MouseEvent e) {
        switch (e.getButton()) {
            case MouseEvent.BUTTON1:
                return 0;
            case MouseEvent.BUTTON2:
                return 1;
            case MouseEvent.BUTTON3:
                return 2;
            default:
                return -1;
        }
    }

    public void mouseMoved(MouseEvent e) {
        motion(e);
    }

    public void mouseDragged(MouseEvent e) {
        motion(e);
    }

    public void mouseClicked(MouseEvent e) {}

    public void mouseEntered(MouseEvent e) {
        if (resumeOnFocus && display != null && display.isFocusOwner() && !menuActive())
            focusGained(null);
    }

    public void mouseExited(MouseEvent e) {
        if (!captured) return;
        JRootPane root = SwingUtilities.getRootPane(display);
        JMenuBar bar = root == null ? null : root.getJMenuBar();
        if (bar != null
                && bar.isVisible()
                && bar.contains(SwingUtilities.convertPoint(display, e.getPoint(), bar)))
            release(true);
        else warp();
    }

    public void focusLost(FocusEvent e) {
        release(true);
    }

    public void focusGained(FocusEvent e) {
        if ((!resumeOnFocus && !captured)
                || display == null
                || menuActive()
                || !display.isFocusOwner()) return;
        captured = true;
        resumeOnFocus = false;
        protocol.clearPointerMotion();
        center();
        cursor();
    }

    public void componentResized(ComponentEvent e) {
        if (captured) center();
    }

    public void componentHidden(ComponentEvent e) {
        release(false);
    }
}
