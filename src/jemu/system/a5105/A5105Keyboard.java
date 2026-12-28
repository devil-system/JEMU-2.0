/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps keyboard events to emulated key states for Robotron A5105.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a5105;

import java.awt.event.KeyEvent;
import java.util.*;
/** Physical matrix. Releasing one key preserves all other held keys. */
final class A5105Keyboard {
    private final Map<Integer, Character> held = new HashMap<Integer, Character>();
    private static final String[] NORMAL = {
        "01234567", "89<+\u00f6\u00e4\u00fc#", "'?,.-\u0000ab", "cdefghij", "klmnopqr", "stuvwxyz"
    };
    private static final String[] SHIFT = {
        "=!\"\\$%&/", "()>*\u00d6\u00c4\u00dc^", "`\u00df;:_=AB", "CDEFGHIJ", "KLMNOPQR", "STUVWXYZ"
    };

    synchronized void press(KeyEvent e) {
        char c = e.getKeyChar();
        if (e.isControlDown() && e.getKeyCode() >= 65 && e.getKeyCode() <= 90)
            c = (char) (e.getKeyCode() + 32);
        held.put(e.getKeyCode(), c);
    }

    synchronized void release(KeyEvent e) {
        held.remove(e.getKeyCode());
    }

    synchronized void clear() {
        held.clear();
    }

    synchronized int read(int row) {
        int[] m = new int[9];
        for (Map.Entry<Integer, Character> e : held.entrySet()) {
            int k = e.getKey();
            switch (k) {
                case KeyEvent.VK_SHIFT:
                    m[6] |= 1;
                    continue;
                case KeyEvent.VK_CONTROL:
                    m[6] |= 4;
                    continue;
                case KeyEvent.VK_ALT:
                    m[6] |= 16;
                    continue;
                case KeyEvent.VK_CAPS_LOCK:
                    m[6] |= 8;
                    continue;
                case KeyEvent.VK_ESCAPE:
                    m[6] |= 2;
                    continue;
                case KeyEvent.VK_ENTER:
                    m[7] |= 128;
                    continue;
                case KeyEvent.VK_SPACE:
                    m[8] |= 1;
                    continue;
                case KeyEvent.VK_HOME:
                case KeyEvent.VK_F6:
                    m[8] |= 2;
                    continue;
                case KeyEvent.VK_INSERT:
                    m[8] |= 4;
                    continue;
                case KeyEvent.VK_DELETE:
                    m[8] |= 8;
                    continue;
                case KeyEvent.VK_BACK_SPACE:
                case KeyEvent.VK_LEFT:
                    m[8] |= 16;
                    continue;
                case KeyEvent.VK_UP:
                    m[8] |= 32;
                    continue;
                case KeyEvent.VK_DOWN:
                    m[8] |= 64;
                    continue;
                case KeyEvent.VK_RIGHT:
                    m[8] |= 128;
                    continue;
                case KeyEvent.VK_F1:
                    m[7] |= 2;
                    continue;
                case KeyEvent.VK_F2:
                    m[7] |= 1;
                    continue;
                case KeyEvent.VK_F3:
                    m[6] |= 128;
                    continue;
                case KeyEvent.VK_F4:
                    m[6] |= 64;
                    continue;
                case KeyEvent.VK_F5:
                    m[6] |= 32;
                    continue;
                case KeyEvent.VK_F7:
                    m[7] |= 16;
                    continue;
                case KeyEvent.VK_F8:
                    m[7] |= 4;
                    continue;
                default:
            }
            char c = e.getValue();
            for (int r = 0; r < 6; r++) {
                int bit = NORMAL[r].indexOf(c);
                if (bit >= 0) {
                    m[r] |= 1 << bit;
                    break;
                }
                bit = SHIFT[r].indexOf(c);
                if (bit >= 0) {
                    m[r] |= 1 << bit;
                    m[6] |= 1;
                    break;
                }
            }
        }
        return row < 9 ? (~m[row]) & 255 : 255;
    }
}
