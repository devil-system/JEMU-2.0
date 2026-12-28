/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Active-high NC keyboard; right-hand modifier positions are model-specific.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nc;

import java.awt.event.KeyEvent;
import java.util.*;
/** Active-high NC keyboard; right-hand modifier positions are model-specific. */
final class NCKeyboard {
    boolean capsOn = true, capsDown;
    final int[] rows = new int[10];
    final Map<Integer, Integer> map = new HashMap<Integer, Integer>();

    NCKeyboard(boolean enhanced) {
        int[][] keys = {
            {KeyEvent.VK_SHIFT, 0, 0, KeyEvent.VK_LEFT, KeyEvent.VK_ENTER, 0, 0, 0},
            {
                KeyEvent.VK_ALT,
                KeyEvent.VK_CONTROL,
                KeyEvent.VK_ESCAPE,
                KeyEvent.VK_SPACE,
                0,
                0,
                KeyEvent.VK_5,
                0
            },
            {
                KeyEvent.VK_CAPS_LOCK,
                KeyEvent.VK_ALT_GRAPH,
                KeyEvent.VK_1,
                KeyEvent.VK_TAB,
                0,
                0,
                0,
                0
            },
            {
                KeyEvent.VK_3,
                KeyEvent.VK_2,
                KeyEvent.VK_Q,
                KeyEvent.VK_W,
                KeyEvent.VK_E,
                0,
                KeyEvent.VK_S,
                KeyEvent.VK_D
            },
            {
                KeyEvent.VK_4,
                0,
                KeyEvent.VK_Z,
                KeyEvent.VK_X,
                KeyEvent.VK_A,
                0,
                KeyEvent.VK_R,
                KeyEvent.VK_F
            },
            {
                0,
                0,
                KeyEvent.VK_B,
                KeyEvent.VK_V,
                KeyEvent.VK_T,
                KeyEvent.VK_Y,
                KeyEvent.VK_G,
                KeyEvent.VK_C
            },
            {
                KeyEvent.VK_6,
                KeyEvent.VK_DOWN,
                KeyEvent.VK_DELETE,
                KeyEvent.VK_RIGHT,
                KeyEvent.VK_BACK_SLASH,
                KeyEvent.VK_SLASH,
                KeyEvent.VK_H,
                KeyEvent.VK_N
            },
            {
                KeyEvent.VK_EQUALS,
                KeyEvent.VK_7,
                0,
                KeyEvent.VK_UP,
                KeyEvent.VK_CONTEXT_MENU,
                KeyEvent.VK_U,
                KeyEvent.VK_M,
                KeyEvent.VK_K
            },
            {
                KeyEvent.VK_8,
                KeyEvent.VK_MINUS,
                KeyEvent.VK_CLOSE_BRACKET,
                KeyEvent.VK_OPEN_BRACKET,
                KeyEvent.VK_QUOTE,
                KeyEvent.VK_I,
                KeyEvent.VK_J,
                KeyEvent.VK_COMMA
            },
            {
                KeyEvent.VK_0,
                KeyEvent.VK_9,
                KeyEvent.VK_BACK_SPACE,
                KeyEvent.VK_P,
                KeyEvent.VK_SEMICOLON,
                KeyEvent.VK_L,
                KeyEvent.VK_O,
                KeyEvent.VK_PERIOD
            }
        };
        if (enhanced) {
            keys[0][2] = KeyEvent.VK_4;
            keys[1][6] = 0;
            keys[1][7] = KeyEvent.VK_9;
            keys[2][4] = KeyEvent.VK_5;
            keys[2][6] = KeyEvent.VK_6;
            keys[4][0] = KeyEvent.VK_8;
            keys[4][1] = KeyEvent.VK_7;
            keys[6][0] = 0;
            keys[7][0] = 0;
            keys[7][1] = KeyEvent.VK_EQUALS;
            keys[8][0] = 0;
            keys[9][0] = 0;
            keys[9][1] = KeyEvent.VK_0;
        }
        for (int r = 0; r < 10; r++)
            for (int b = 0; b < 8; b++) if (keys[r][b] != 0) map.put(keys[r][b], r * 8 + b);
    }

    void key(int code, int location, boolean down) {
        if (code == KeyEvent.VK_CAPS_LOCK) {
            if (down && !capsDown) capsOn = !capsOn;
            capsDown = down;
        }
        if (code == KeyEvent.VK_SHIFT && location == KeyEvent.KEY_LOCATION_RIGHT) {
            bit(1, down);
            return;
        }
        if (code == KeyEvent.VK_CONTROL && location == KeyEvent.KEY_LOCATION_RIGHT)
            code = KeyEvent.VK_CONTEXT_MENU;
        if (code == KeyEvent.VK_ALT && location == KeyEvent.KEY_LOCATION_RIGHT)
            code = KeyEvent.VK_ALT_GRAPH;
        Integer pos = map.get(code);
        if (pos != null) bit(pos, down);
    }

    void bit(int pos, boolean down) {
        int r = pos / 8, mask = 1 << (pos % 8);
        if (down) rows[r] |= mask;
        else rows[r] &= ~mask;
    }

    void clear() {
        Arrays.fill(rows, 0);
    }

    int position(int code) {
        Integer pos = map.get(code);
        return pos == null ? -1 : pos;
    }
}
