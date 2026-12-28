/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Normalizes numeric and navigation events from the host keypad.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.keyboard;

import java.awt.event.KeyEvent;

/** Normalizes numeric and navigation events from the host keypad. */
public final class HostKeypad {
    private HostKeypad() {}

    public static int digit(KeyEvent event) {
        int key = event.getKeyCode();
        if (key >= KeyEvent.VK_NUMPAD0 && key <= KeyEvent.VK_NUMPAD9) {
            return key - KeyEvent.VK_NUMPAD0;
        }
        if (event.getKeyLocation() != KeyEvent.KEY_LOCATION_NUMPAD) {
            return -1;
        }
        switch (key) {
            case KeyEvent.VK_INSERT:
                return 0;
            case KeyEvent.VK_END:
                return 1;
            case KeyEvent.VK_DOWN:
            case KeyEvent.VK_KP_DOWN:
                return 2;
            case KeyEvent.VK_PAGE_DOWN:
                return 3;
            case KeyEvent.VK_LEFT:
            case KeyEvent.VK_KP_LEFT:
                return 4;
            case KeyEvent.VK_CLEAR:
            case KeyEvent.VK_BEGIN:
                return 5;
            case KeyEvent.VK_RIGHT:
            case KeyEvent.VK_KP_RIGHT:
                return 6;
            case KeyEvent.VK_HOME:
                return 7;
            case KeyEvent.VK_UP:
            case KeyEvent.VK_KP_UP:
                return 8;
            case KeyEvent.VK_PAGE_UP:
                return 9;
            default:
                return -1;
        }
    }

    public static boolean numLockEnabled(KeyEvent event) {
        try {
            return java.awt.Toolkit.getDefaultToolkit().getLockingKeyState(KeyEvent.VK_NUM_LOCK);
        } catch (UnsupportedOperationException | SecurityException ex) {
            return event.getKeyCode() >= KeyEvent.VK_NUMPAD0
                    && event.getKeyCode() <= KeyEvent.VK_NUMPAD9;
        }
    }
}
