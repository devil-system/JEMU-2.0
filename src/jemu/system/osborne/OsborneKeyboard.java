/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Eight active-low matrix rows, including the original numeric-pad aliases.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.osborne;

import java.awt.event.KeyEvent;
import java.util.Arrays;
/** Eight active-low matrix rows, including the original numeric-pad aliases. */
final class OsborneKeyboard {
    final int[] rows = new int[8];
    boolean caps;
    private static final int[][] KEYS = {
        {
            KeyEvent.VK_ESCAPE,
            KeyEvent.VK_TAB,
            KeyEvent.VK_CONTROL,
            0,
            KeyEvent.VK_SHIFT,
            KeyEvent.VK_ENTER,
            KeyEvent.VK_QUOTE,
            KeyEvent.VK_OPEN_BRACKET
        },
        {
            KeyEvent.VK_1,
            KeyEvent.VK_2,
            KeyEvent.VK_3,
            KeyEvent.VK_4,
            KeyEvent.VK_5,
            KeyEvent.VK_6,
            KeyEvent.VK_7,
            KeyEvent.VK_8
        },
        {
            KeyEvent.VK_Q,
            KeyEvent.VK_W,
            KeyEvent.VK_E,
            KeyEvent.VK_R,
            KeyEvent.VK_T,
            KeyEvent.VK_Y,
            KeyEvent.VK_U,
            KeyEvent.VK_I
        },
        {
            KeyEvent.VK_A,
            KeyEvent.VK_S,
            KeyEvent.VK_D,
            KeyEvent.VK_F,
            KeyEvent.VK_G,
            KeyEvent.VK_H,
            KeyEvent.VK_J,
            KeyEvent.VK_K
        },
        {
            KeyEvent.VK_Z,
            KeyEvent.VK_X,
            KeyEvent.VK_C,
            KeyEvent.VK_V,
            KeyEvent.VK_B,
            KeyEvent.VK_N,
            KeyEvent.VK_M,
            KeyEvent.VK_COMMA
        },
        {
            KeyEvent.VK_UP,
            KeyEvent.VK_LEFT,
            KeyEvent.VK_0,
            KeyEvent.VK_SPACE,
            KeyEvent.VK_PERIOD,
            KeyEvent.VK_P,
            KeyEvent.VK_O,
            KeyEvent.VK_9
        },
        {
            KeyEvent.VK_RIGHT,
            KeyEvent.VK_DOWN,
            KeyEvent.VK_MINUS,
            KeyEvent.VK_SLASH,
            KeyEvent.VK_SEMICOLON,
            KeyEvent.VK_BACK_SLASH,
            KeyEvent.VK_L,
            KeyEvent.VK_EQUALS
        },
        {0, 0, 0, KeyEvent.VK_CAPS_LOCK, 0, 0, 0, 0}
    };

    OsborneKeyboard() {
        clear();
    }

    void clear() {
        Arrays.fill(rows, 255);
        if (caps) rows[7] &= ~8;
    }

    int read(int select) {
        int v = 255;
        for (int i = 0; i < 8; i++) if ((select & (1 << i)) != 0) v &= rows[i];
        return v;
    }

    void key(int code, boolean down) {
        if (code == KeyEvent.VK_BACK_SPACE) code = KeyEvent.VK_LEFT;
        if (code == KeyEvent.VK_CLOSE_BRACKET) code = KeyEvent.VK_OPEN_BRACKET;
        if (code >= KeyEvent.VK_NUMPAD0 && code <= KeyEvent.VK_NUMPAD9)
            code = KeyEvent.VK_0 + code - KeyEvent.VK_NUMPAD0;
        if (code == KeyEvent.VK_DECIMAL) code = KeyEvent.VK_PERIOD;
        if (code == KeyEvent.VK_CAPS_LOCK) {
            if (!down) return;
            caps = !caps;
            down = caps;
        }
        for (int r = 0; r < 8; r++)
            for (int b = 0; b < 8; b++)
                if (KEYS[r][b] != 0 && KEYS[r][b] == code) {
                    if (down) rows[r] &= ~(1 << b);
                    else rows[r] |= 1 << b;
                }
    }
}
