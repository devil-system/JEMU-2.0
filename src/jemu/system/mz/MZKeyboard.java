/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Active-low ten-row Sharp keyboard matrix.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.mz;

import java.awt.event.KeyEvent;
import java.util.*;
/** Active-low ten-row Sharp keyboard matrix. */
final class MZKeyboard {
    final int[] rows = new int[10];
    private final Map<Integer, Integer> map = new HashMap<Integer, Integer>();

    MZKeyboard() {
        clear();
        int[][] keys = {
            {
                KeyEvent.VK_ENTER,
                KeyEvent.VK_QUOTE,
                KeyEvent.VK_SEMICOLON,
                0,
                KeyEvent.VK_TAB,
                KeyEvent.VK_BACK_QUOTE,
                KeyEvent.VK_ESCAPE,
                KeyEvent.VK_PAGE_UP
            },
            {
                0,
                0,
                0,
                KeyEvent.VK_BACK_SLASH,
                KeyEvent.VK_CLOSE_BRACKET,
                KeyEvent.VK_OPEN_BRACKET,
                KeyEvent.VK_Z,
                KeyEvent.VK_Y
            },
            {
                KeyEvent.VK_X,
                KeyEvent.VK_W,
                KeyEvent.VK_V,
                KeyEvent.VK_U,
                KeyEvent.VK_T,
                KeyEvent.VK_S,
                KeyEvent.VK_R,
                KeyEvent.VK_Q
            },
            {
                KeyEvent.VK_P,
                KeyEvent.VK_O,
                KeyEvent.VK_N,
                KeyEvent.VK_M,
                KeyEvent.VK_L,
                KeyEvent.VK_K,
                KeyEvent.VK_J,
                KeyEvent.VK_I
            },
            {
                KeyEvent.VK_H,
                KeyEvent.VK_G,
                KeyEvent.VK_F,
                KeyEvent.VK_E,
                KeyEvent.VK_D,
                KeyEvent.VK_C,
                KeyEvent.VK_B,
                KeyEvent.VK_A
            },
            {
                KeyEvent.VK_8,
                KeyEvent.VK_7,
                KeyEvent.VK_6,
                KeyEvent.VK_5,
                KeyEvent.VK_4,
                KeyEvent.VK_3,
                KeyEvent.VK_2,
                KeyEvent.VK_1
            },
            {
                KeyEvent.VK_PERIOD,
                KeyEvent.VK_COMMA,
                KeyEvent.VK_9,
                KeyEvent.VK_0,
                KeyEvent.VK_SPACE,
                KeyEvent.VK_MINUS,
                KeyEvent.VK_EQUALS,
                KeyEvent.VK_PAGE_DOWN
            },
            {
                KeyEvent.VK_SLASH,
                KeyEvent.VK_END,
                KeyEvent.VK_LEFT,
                KeyEvent.VK_RIGHT,
                KeyEvent.VK_DOWN,
                KeyEvent.VK_UP,
                KeyEvent.VK_DELETE,
                KeyEvent.VK_INSERT
            },
            {KeyEvent.VK_SHIFT, 0, 0, 0, 0, 0, KeyEvent.VK_CONTROL, KeyEvent.VK_HOME},
            {
                0,
                0,
                0,
                KeyEvent.VK_F5,
                KeyEvent.VK_F4,
                KeyEvent.VK_F3,
                KeyEvent.VK_F2,
                KeyEvent.VK_F1
            }
        };
        for (int r = 0; r < 10; r++)
            for (int b = 0; b < 8; b++) if (keys[r][b] != 0) map.put(keys[r][b], r * 8 + b);
        map.put(KeyEvent.VK_BACK_SPACE, 7 * 8 + 6);
        map.put(KeyEvent.VK_F8, 8 * 8 + 7);
    }

    void clear() {
        Arrays.fill(rows, 255);
    }

    void key(int code, boolean down) {
        Integer pos = map.get(code);
        if (pos != null) {
            int r = pos / 8, mask = 1 << (pos % 8);
            if (down) rows[r] &= ~mask;
            else rows[r] |= mask;
        }
    }

    int read(int row) {
        return row < 10 ? rows[row] : 255;
    }
}
