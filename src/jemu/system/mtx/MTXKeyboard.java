/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps keyboard events to emulated key states for Memotech MTX.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.mtx;

import java.awt.event.KeyEvent;
import java.util.HashSet;
import java.util.Set;
/** Eight rows of ten keys. Separate upper two bits and English country code. */
final class MTXKeyboard {
    private static final int[][] KEYS = {
        {
            49,
            51,
            53,
            55,
            57,
            KeyEvent.VK_MINUS,
            KeyEvent.VK_BACK_SLASH,
            KeyEvent.VK_NUMPAD7,
            KeyEvent.VK_NUMPAD9,
            KeyEvent.VK_F1
        },
        {
            KeyEvent.VK_ESCAPE,
            50,
            52,
            54,
            56,
            48,
            KeyEvent.VK_EQUALS,
            KeyEvent.VK_NUMPAD8,
            KeyEvent.VK_BACK_SPACE,
            KeyEvent.VK_F5
        },
        {
            KeyEvent.VK_CONTROL,
            87,
            82,
            89,
            73,
            80,
            KeyEvent.VK_OPEN_BRACKET,
            KeyEvent.VK_UP,
            KeyEvent.VK_TAB,
            KeyEvent.VK_F2
        },
        {
            81,
            69,
            84,
            85,
            79,
            KeyEvent.VK_BACK_QUOTE,
            KeyEvent.VK_PRINTSCREEN,
            KeyEvent.VK_LEFT,
            KeyEvent.VK_DELETE,
            KeyEvent.VK_F6
        },
        {
            KeyEvent.VK_CAPS_LOCK,
            83,
            70,
            72,
            75,
            KeyEvent.VK_SEMICOLON,
            KeyEvent.VK_CLOSE_BRACKET,
            KeyEvent.VK_RIGHT,
            -1,
            KeyEvent.VK_F7
        },
        {
            65,
            68,
            71,
            74,
            76,
            KeyEvent.VK_QUOTE,
            KeyEvent.VK_ENTER,
            KeyEvent.VK_HOME,
            -1,
            KeyEvent.VK_F3
        },
        {
            KeyEvent.VK_SHIFT,
            88,
            86,
            78,
            KeyEvent.VK_COMMA,
            KeyEvent.VK_SLASH,
            -1,
            KeyEvent.VK_DOWN,
            -1,
            KeyEvent.VK_F8
        },
        {
            90,
            67,
            66,
            77,
            KeyEvent.VK_PERIOD,
            -1,
            KeyEvent.VK_INSERT,
            KeyEvent.VK_F24,
            KeyEvent.VK_SPACE,
            KeyEvent.VK_F4
        }
    };
    private final Set<Integer> held = new HashSet<Integer>();

    synchronized void key(int k, boolean down) {
        if (down) held.add(k);
        else held.remove(k);
    }

    synchronized void clear() {
        held.clear();
    }

    synchronized int read(int sense) {
        int value = 0x3ff;
        for (int r = 0; r < 8; r++)
            if ((sense & (1 << r)) == 0) {
                for (int c = 0; c < 10; c++)
                    if (KEYS[r][c] >= 0 && held.contains(KEYS[r][c])) value &= ~(1 << c);
                if (r == 2 && held.contains(KeyEvent.VK_NUMPAD5)) value &= ~128;
                if (r == 3 && held.contains(KeyEvent.VK_NUMPAD1)) value &= ~128;
                if (r == 4 && held.contains(KeyEvent.VK_NUMPAD3)) value &= ~128;
                if (r == 5 && held.contains(KeyEvent.VK_NUMPAD2)) value &= ~128;
                if (r == 6
                        && (held.contains(KeyEvent.VK_DECIMAL)
                                || held.contains(KeyEvent.VK_NUMPAD0))) value &= ~128;
            }
        return value;
    }
}
