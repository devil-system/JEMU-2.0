/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps keyboard events to emulated key states for Atari 520ST.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// a520ex/AlesteKeyboard.java
package jemu.system.a520ex;

import java.awt.event.*;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicIntegerArray;
import jemu.core.device.keyboard.*;

/** Aleste 520EX Keyboard. Same matrix layout as CPC6128. */
public class AlesteKeyboard extends MatrixKeyboard {

    protected static final int[] KEY_MAP = {
        // Row 0
        KeyEvent.VK_UP,
        KeyEvent.VK_RIGHT,
        KeyEvent.VK_DOWN,
        KeyEvent.VK_F9,
        KeyEvent.VK_F6,
        KeyEvent.VK_F3,
        KeyEvent.VK_END,
        KeyEvent.VK_DECIMAL,

        // Row 1
        KeyEvent.VK_LEFT,
        KeyEvent.VK_CLEAR,
        KeyEvent.VK_F7,
        KeyEvent.VK_F8,
        KeyEvent.VK_F5,
        KeyEvent.VK_F1,
        KeyEvent.VK_F2,
        KeyEvent.VK_F12,

        // Row 2
        KeyEvent.VK_DELETE,
        KeyEvent.VK_ALT_GRAPH,
        KeyEvent.VK_ENTER,
        KeyEvent.VK_CLOSE_BRACKET,
        KeyEvent.VK_F4,
        KeyEvent.VK_SHIFT,
        KeyEvent.VK_BACK_SLASH,
        KeyEvent.VK_CONTROL,

        // Row 3
        KeyEvent.VK_EQUALS,
        KeyEvent.VK_MINUS,
        KeyEvent.VK_OPEN_BRACKET,
        KeyEvent.VK_P,
        KeyEvent.VK_QUOTE,
        KeyEvent.VK_SEMICOLON,
        KeyEvent.VK_SLASH,
        KeyEvent.VK_PERIOD,

        // Row 4
        KeyEvent.VK_0,
        KeyEvent.VK_9,
        KeyEvent.VK_O,
        KeyEvent.VK_I,
        KeyEvent.VK_L,
        KeyEvent.VK_K,
        KeyEvent.VK_M,
        KeyEvent.VK_COMMA,

        // Row 5
        KeyEvent.VK_8,
        KeyEvent.VK_7,
        KeyEvent.VK_U,
        KeyEvent.VK_Y,
        KeyEvent.VK_H,
        KeyEvent.VK_J,
        KeyEvent.VK_N,
        KeyEvent.VK_SPACE,

        // Row 6
        KeyEvent.VK_6,
        KeyEvent.VK_5,
        KeyEvent.VK_R,
        KeyEvent.VK_T,
        KeyEvent.VK_G,
        KeyEvent.VK_F,
        KeyEvent.VK_B,
        KeyEvent.VK_V,

        // Row 7
        KeyEvent.VK_4,
        KeyEvent.VK_3,
        KeyEvent.VK_E,
        KeyEvent.VK_W,
        KeyEvent.VK_S,
        KeyEvent.VK_D,
        KeyEvent.VK_C,
        KeyEvent.VK_X,

        // Row 8
        KeyEvent.VK_1,
        KeyEvent.VK_2,
        KeyEvent.VK_ESCAPE,
        KeyEvent.VK_Q,
        KeyEvent.VK_TAB,
        KeyEvent.VK_A,
        KeyEvent.VK_CAPS_LOCK,
        KeyEvent.VK_Z,

        // Row 9
        KeyEvent.VK_NUMPAD8,
        KeyEvent.VK_NUMPAD2,
        KeyEvent.VK_NUMPAD4,
        KeyEvent.VK_NUMPAD6,
        KeyEvent.VK_NUMPAD5,
        KeyEvent.VK_NUMPAD0,
        -1,
        KeyEvent.VK_BACK_SPACE,

        // Native Aleste matrix row 10
        -1,
        -1,
        -1,
        -1,
        -1,
        KeyEvent.VK_HOME,
        KeyEvent.VK_INSERT,
        -1
    };

    private final AtomicIntegerArray rows = new AtomicIntegerArray(16);
    protected int row = 0;

    public AlesteKeyboard() {
        super("Aleste 520EX Keyboard", 8, 11);
        for (int i = 0; i < rows.length(); i++) rows.set(i, 0xFF);
        addKeyMappings(KEY_MAP);
    }

    @Override
    public void reset() {
        super.reset();
        // Focus can leave the display before Java sends the release event.
        Arrays.fill(pressMap, 0);
    }

    @Override
    protected void keyChanged(int col, int row, int oldValue, int newValue) {
        if (oldValue == 0) {
            if (newValue != 0) {
                rows.set(row, rows.get(row) & ~(1 << col));
            }
        } else if (newValue == 0) {
            rows.set(row, rows.get(row) | (1 << col));
        }
    }

    public void setSelectedRow(int value) {
        row = value;
    }

    static int matrixKey(KeyEvent event) {
        int key = event.getKeyCode();
        if (event.getKeyLocation() != KeyEvent.KEY_LOCATION_NUMPAD) return key;
        switch (key) {
            case KeyEvent.VK_UP:
            case KeyEvent.VK_KP_UP:
                return KeyEvent.VK_NUMPAD8;
            case KeyEvent.VK_DOWN:
            case KeyEvent.VK_KP_DOWN:
                return KeyEvent.VK_NUMPAD2;
            case KeyEvent.VK_LEFT:
            case KeyEvent.VK_KP_LEFT:
                return KeyEvent.VK_NUMPAD4;
            case KeyEvent.VK_RIGHT:
            case KeyEvent.VK_KP_RIGHT:
                return KeyEvent.VK_NUMPAD6;
            case KeyEvent.VK_CLEAR:
                return KeyEvent.VK_NUMPAD5;
            case KeyEvent.VK_INSERT:
                return KeyEvent.VK_NUMPAD0;
            default:
                return key;
        }
    }

    public int readSelectedRow() {
        return rows.get(row);
    }
}
