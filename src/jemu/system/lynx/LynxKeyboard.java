/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps keyboard events to emulated key states for Camputers Lynx.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.lynx;

import java.awt.event.KeyEvent;
import java.util.*;

final class LynxKeyboard {
    private static final int[][] KEYS = {
        {
            KeyEvent.VK_1,
            0,
            0,
            0,
            KeyEvent.VK_UP,
            KeyEvent.VK_DOWN,
            KeyEvent.VK_ESCAPE,
            KeyEvent.VK_SHIFT
        },
        {KeyEvent.VK_3, KeyEvent.VK_4, KeyEvent.VK_E, KeyEvent.VK_X, KeyEvent.VK_D, KeyEvent.VK_C},
        {
            KeyEvent.VK_2,
            KeyEvent.VK_Q,
            KeyEvent.VK_W,
            KeyEvent.VK_Z,
            KeyEvent.VK_S,
            KeyEvent.VK_A,
            KeyEvent.VK_CONTROL
        },
        {KeyEvent.VK_5, KeyEvent.VK_R, KeyEvent.VK_T, KeyEvent.VK_V, KeyEvent.VK_G, KeyEvent.VK_F},
        {
            KeyEvent.VK_6,
            KeyEvent.VK_Y,
            KeyEvent.VK_H,
            KeyEvent.VK_SPACE,
            KeyEvent.VK_N,
            KeyEvent.VK_B
        },
        {KeyEvent.VK_7, KeyEvent.VK_8, KeyEvent.VK_U, KeyEvent.VK_M, 0, KeyEvent.VK_J},
        {KeyEvent.VK_9, KeyEvent.VK_I, KeyEvent.VK_O, KeyEvent.VK_COMMA, 0, KeyEvent.VK_K},
        {KeyEvent.VK_0, KeyEvent.VK_P, KeyEvent.VK_L, KeyEvent.VK_PERIOD, 0, KeyEvent.VK_SEMICOLON},
        {
            KeyEvent.VK_MINUS,
            KeyEvent.VK_EQUALS,
            KeyEvent.VK_OPEN_BRACKET,
            KeyEvent.VK_SLASH,
            0,
            KeyEvent.VK_QUOTE
        },
        {
            KeyEvent.VK_BACK_SPACE,
            KeyEvent.VK_CLOSE_BRACKET,
            KeyEvent.VK_LEFT,
            KeyEvent.VK_ENTER,
            KeyEvent.VK_END,
            KeyEvent.VK_RIGHT
        }
    };
    private final Set<Integer> held = new HashSet<Integer>();

    synchronized void key(int key, boolean down) {
        if (down) held.add(key);
        else held.remove(key);
    }

    synchronized void clear() {
        held.clear();
    }

    synchronized int read(int row) {
        if (row >= 10) return 255;
        int v = 255;
        for (int bit = 0; bit < KEYS[row].length; bit++)
            if (KEYS[row][bit] != 0 && held.contains(KEYS[row][bit])) v &= ~(1 << bit);
        return v;
    }
}
