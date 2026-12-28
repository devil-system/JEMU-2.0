/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Active-low 8x8 matrix, independent modifier lines and analogue joystick.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.einstein;

import java.awt.event.KeyEvent;
import java.util.HashSet;
import java.util.Set;
/** Active-low 8x8 matrix, independent modifier lines and analogue joystick. */
public final class EinsteinKeyboard {
    private final Set<Integer> pressed = new HashSet<Integer>();
    private static final int[][] KEYS = {
        {
            KeyEvent.VK_ALT,
            -1,
            KeyEvent.VK_F1,
            KeyEvent.VK_F8,
            KeyEvent.VK_CAPS_LOCK,
            KeyEvent.VK_ENTER,
            KeyEvent.VK_SPACE,
            KeyEvent.VK_ESCAPE
        },
        {
            KeyEvent.VK_I,
            KeyEvent.VK_O,
            KeyEvent.VK_P,
            KeyEvent.VK_LEFT,
            KeyEvent.VK_MINUS,
            KeyEvent.VK_DOWN,
            KeyEvent.VK_BACK_SLASH,
            KeyEvent.VK_0
        },
        {
            KeyEvent.VK_K,
            KeyEvent.VK_L,
            KeyEvent.VK_SEMICOLON,
            KeyEvent.VK_QUOTE,
            KeyEvent.VK_RIGHT,
            KeyEvent.VK_TAB,
            KeyEvent.VK_9,
            KeyEvent.VK_F6
        },
        {
            KeyEvent.VK_COMMA,
            KeyEvent.VK_PERIOD,
            KeyEvent.VK_SLASH,
            KeyEvent.VK_8,
            KeyEvent.VK_BACK_SPACE,
            KeyEvent.VK_EQUALS,
            KeyEvent.VK_UP,
            KeyEvent.VK_F5
        },
        {
            KeyEvent.VK_7,
            KeyEvent.VK_6,
            KeyEvent.VK_5,
            KeyEvent.VK_4,
            KeyEvent.VK_3,
            KeyEvent.VK_2,
            KeyEvent.VK_1,
            KeyEvent.VK_F4
        },
        {
            KeyEvent.VK_U,
            KeyEvent.VK_Y,
            KeyEvent.VK_T,
            KeyEvent.VK_R,
            KeyEvent.VK_E,
            KeyEvent.VK_W,
            KeyEvent.VK_Q,
            KeyEvent.VK_F3
        },
        {
            KeyEvent.VK_J,
            KeyEvent.VK_H,
            KeyEvent.VK_G,
            KeyEvent.VK_F,
            KeyEvent.VK_D,
            KeyEvent.VK_S,
            KeyEvent.VK_A,
            KeyEvent.VK_F2
        },
        {
            KeyEvent.VK_M,
            KeyEvent.VK_N,
            KeyEvent.VK_B,
            KeyEvent.VK_V,
            KeyEvent.VK_C,
            KeyEvent.VK_X,
            KeyEvent.VK_Z,
            KeyEvent.VK_F7
        }
    };

    public synchronized void key(int k, boolean down) {
        if (k == KeyEvent.VK_PAUSE || k == KeyEvent.VK_CLEAR) k = KeyEvent.VK_ALT;
        if (down) pressed.add(k);
        else pressed.remove(k);
    }

    public synchronized void clear() {
        pressed.clear();
    }

    public synchronized int read(int select) {
        int v = 255;
        for (int row = 0; row < 8; row++)
            if ((select & (1 << row)) == 0)
                for (int bit = 0; bit < 8; bit++)
                    if (pressed.contains(KEYS[row][bit])
                            || (KEYS[row][bit] == KeyEvent.VK_SEMICOLON
                                    && pressed.contains(KeyEvent.VK_PLUS))) v &= ~(1 << bit);
        return v;
    }

    public synchronized int extra() {
        return (pressed.contains(KeyEvent.VK_F9) ? 0 : 32)
                | (pressed.contains(KeyEvent.VK_CONTROL) ? 0 : 64)
                | (pressed.contains(KeyEvent.VK_SHIFT) || pressed.contains(KeyEvent.VK_PLUS)
                        ? 0
                        : 128);
    }

    public synchronized int fire() {
        return pressed.contains(KeyEvent.VK_NUMPAD0)
                        || pressed.contains(KeyEvent.VK_NUMPAD5)
                        || pressed.contains(KeyEvent.VK_DECIMAL)
                ? 2
                : 3;
    }

    public synchronized int axis(int ch) {
        if (ch >= 2) return 128;
        if (ch == 0)
            return pressed.contains(KeyEvent.VK_NUMPAD4)
                    ? 0
                    : pressed.contains(KeyEvent.VK_NUMPAD6) ? 255 : 128;
        return pressed.contains(KeyEvent.VK_NUMPAD8)
                ? 0
                : pressed.contains(KeyEvent.VK_NUMPAD2) ? 255 : 128;
    }
}
