/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      RTFM dual digital joystick interface in IOC bank 2 (Arculator joystick.c
 *               reference).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.archimedes;

import java.awt.event.*;
import java.util.HashSet;
import java.util.Set;
/** RTFM dual digital joystick interface in IOC bank 2 (Arculator joystick.c reference). */
final class ArchimedesJoystick implements FocusListener {
    private final Set<Integer> held = new HashSet<>();
    private volatile int port, state;

    void configure(int value) {
        if (value < 0 || value > 2) throw new IllegalArgumentException("Joystick port");
        reset();
        port = value;
    }

    int getPort() {
        return port;
    }

    synchronized void reset() {
        held.clear();
        state = 0;
    }

    private int key(KeyEvent e) {
        int k = e.getKeyCode();
        if (e.getKeyLocation() == KeyEvent.KEY_LOCATION_NUMPAD) {
            switch (k) {
                case KeyEvent.VK_HOME:
                    k = KeyEvent.VK_NUMPAD7;
                    break;
                case KeyEvent.VK_UP:
                case KeyEvent.VK_KP_UP:
                    k = KeyEvent.VK_NUMPAD8;
                    break;
                case KeyEvent.VK_PAGE_UP:
                    k = KeyEvent.VK_NUMPAD9;
                    break;
                case KeyEvent.VK_LEFT:
                case KeyEvent.VK_KP_LEFT:
                    k = KeyEvent.VK_NUMPAD4;
                    break;
                case KeyEvent.VK_CLEAR:
                    k = KeyEvent.VK_NUMPAD5;
                    break;
                case KeyEvent.VK_RIGHT:
                case KeyEvent.VK_KP_RIGHT:
                    k = KeyEvent.VK_NUMPAD6;
                    break;
                case KeyEvent.VK_END:
                    k = KeyEvent.VK_NUMPAD1;
                    break;
                case KeyEvent.VK_DOWN:
                case KeyEvent.VK_KP_DOWN:
                    k = KeyEvent.VK_NUMPAD2;
                    break;
                case KeyEvent.VK_PAGE_DOWN:
                    k = KeyEvent.VK_NUMPAD3;
                    break;
                case KeyEvent.VK_INSERT:
                    k = KeyEvent.VK_NUMPAD0;
                    break;
            }
        }
        return k >= KeyEvent.VK_NUMPAD0 && k <= KeyEvent.VK_NUMPAD9 ? k : -1;
    }

    synchronized boolean event(KeyEvent e, boolean up) {
        if (port == 0) return false;
        int k = key(e);
        if (k < 0) return false;
        if (up) held.remove(k);
        else held.add(k);
        int bits = 0;
        for (int n : held)
            switch (n) {
                case KeyEvent.VK_NUMPAD8:
                    bits |= 8;
                    break;
                case KeyEvent.VK_NUMPAD2:
                    bits |= 4;
                    break;
                case KeyEvent.VK_NUMPAD4:
                    bits |= 2;
                    break;
                case KeyEvent.VK_NUMPAD6:
                    bits |= 1;
                    break;
                case KeyEvent.VK_NUMPAD7:
                    bits |= 10;
                    break;
                case KeyEvent.VK_NUMPAD9:
                    bits |= 9;
                    break;
                case KeyEvent.VK_NUMPAD1:
                    bits |= 6;
                    break;
                case KeyEvent.VK_NUMPAD3:
                    bits |= 5;
                    break;
                case KeyEvent.VK_NUMPAD0:
                case KeyEvent.VK_NUMPAD5:
                    bits |= 16;
                    break;
            }
        state = bits;
        return true;
    }

    int read(int address) {
        if (port == 0) return 255;
        switch (address & 12) {
            case 4:
                return port == 1 ? state : 0;
            case 8:
                if (port != 2) return 0;
                int b = state;
                return ((b & 1) << 3) | ((b & 2) << 4) | ((b & 4) << 4) | ((b & 8) << 4) | (b & 16);
            default:
                return 255;
        }
    }

    public void focusLost(FocusEvent e) {
        reset();
    }

    public void focusGained(FocusEvent e) {}
}
