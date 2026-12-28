/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Serial keyboard reset, ID, two-byte key transactions and host acknowledgements.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.archimedes;

import java.awt.event.KeyEvent;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Serial keyboard reset, ID, two-byte key transactions and host acknowledgements. */
final class ArchimedesKeyboard {
    private final ConcurrentLinkedQueue<Integer> queue = new ConcurrentLinkedQueue<Integer>();
    private final java.util.Set<Integer> heldKeys = new java.util.HashSet<Integer>();
    private final boolean[] heldButtons = new boolean[3];
    private int pending = -1, second = -1, state;
    private boolean enabled, mouseEnabled;
    private int dx, dy;

    synchronized void reset() {
        queue.clear();
        heldKeys.clear();
        java.util.Arrays.fill(heldButtons, false);
        pending = 255;
        second = -1;
        state = 0;
        enabled = mouseEnabled = false;
        dx = dy = 0;
    }

    synchronized void command(int value) {
        if (Boolean.getBoolean("jemu.archimedes.traceKeys"))
            System.out.printf("KEY command %02x state%d%n", value, state);
        if (value == 255) {
            reset();
            pending = 255;
            return;
        }
        if (value == 254 || value == 253) {
            pending = value;
            return;
        }
        if (value == 32) {
            pending = 129;
            return;
        }
        if (value == 63 && state == 1) {
            pending = second;
            second = -1;
            state = 2;
            return;
        }
        if (value >= 48 && value <= 51) {
            enabled = (value & 1) != 0;
            mouseEnabled = (value & 2) != 0;
            state = 0;
        }
    }

    synchronized void move(int x, int y) {
        dx += x;
        dy += y;
    }

    synchronized void button(int button, boolean up) {
        if (button >= 0 && button < 3 && heldButtons[button] != !up) {
            heldButtons[button] = !up;
            queue.add(0x70 + button | (up ? 256 : 0));
        }
    }

    synchronized void clearPointerMotion() {
        dx = dy = 0;
    }

    synchronized void releaseHostInput() {
        for (int key : heldKeys) {
            int matrix = matrix(key);
            if (matrix >= 0) queue.add(matrix | 256);
        }
        heldKeys.clear();
        for (int b = 0; b < 3; b++)
            if (heldButtons[b]) {
                heldButtons[b] = false;
                queue.add(0x170 + b);
            }
        clearPointerMotion();
    }

    synchronized int next() {
        if (pending >= 0) {
            int p = pending;
            pending = -1;
            return p;
        }
        if (state != 0) return -1;
        Integer event = enabled ? queue.poll() : null;
        if (event == null) {
            if (!mouseEnabled || (dx == 0 && dy == 0)) return -1;
            int x = Math.max(-64, Math.min(63, dx)), y = Math.max(-64, Math.min(63, dy));
            dx -= x;
            dy -= y;
            second = y & 127;
            state = 1;
            return x & 127;
        }
        int prefix = (event & 256) != 0 ? 0xd0 : 0xc0;
        second = prefix | (event & 15);
        state = 1;
        return prefix | ((event >>> 4) & 15);
    }

    synchronized void event(int code, boolean up) {
        int matrix = matrix(code);
        if (matrix < 0) return;
        if (up ? heldKeys.remove(code) : heldKeys.add(code)) queue.add(matrix | (up ? 256 : 0));
    }

    private int matrix(int code) {
        String letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        int[] positions = {
            0x3c, 0x52, 0x50, 0x3e, 0x29, 0x3f, 0x40, 0x41, 0x2e, 0x42, 0x43, 0x44, 0x54, 0x53,
            0x2f, 0x30, 0x27, 0x2a, 0x3d, 0x2b, 0x2d, 0x51, 0x28, 0x4f, 0x2c, 0x4e
        };
        if (code >= KeyEvent.VK_A && code <= KeyEvent.VK_Z) return positions[code - KeyEvent.VK_A];
        if (code >= KeyEvent.VK_1 && code <= KeyEvent.VK_9) return 0x11 + code - KeyEvent.VK_1;
        if (code >= KeyEvent.VK_F1 && code <= KeyEvent.VK_F12) return 1 + code - KeyEvent.VK_F1;
        switch (code) {
            case KeyEvent.VK_0:
                return 0x1a;
            case KeyEvent.VK_ENTER:
                return 0x47;
            case KeyEvent.VK_SPACE:
                return 0x5f;
            case KeyEvent.VK_ESCAPE:
                return 0;
            case KeyEvent.VK_BACK_SPACE:
                return 0x1e;
            case KeyEvent.VK_TAB:
                return 0x26;
            case KeyEvent.VK_SHIFT:
                return 0x4c;
            case KeyEvent.VK_CONTROL:
                return 0x3b;
            case KeyEvent.VK_ALT:
                return 0x5e;
            case KeyEvent.VK_UP:
                return 0x59;
            case KeyEvent.VK_LEFT:
                return 0x62;
            case KeyEvent.VK_DOWN:
                return 0x63;
            case KeyEvent.VK_RIGHT:
                return 0x64;
            case KeyEvent.VK_PERIOD:
                return 0x56;
            case KeyEvent.VK_COMMA:
                return 0x55;
            case KeyEvent.VK_SLASH:
                return 0x57;
            case KeyEvent.VK_MINUS:
                return 0x1b;
            case KeyEvent.VK_EQUALS:
                return 0x1c;
            case KeyEvent.VK_SEMICOLON:
                return 0x45;
            case KeyEvent.VK_QUOTE:
                return 0x46;
            case KeyEvent.VK_OPEN_BRACKET:
                return 0x31;
            case KeyEvent.VK_CLOSE_BRACKET:
                return 0x32;
            case KeyEvent.VK_BACK_SLASH:
                return 0x33;
            default:
                return -1;
        }
    }
}
