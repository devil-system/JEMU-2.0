/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps keyboard events to emulated key states for Amstrad CPC/Plus.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import java.awt.event.*;
import jemu.core.device.keyboard.*;

/**
 * Title: JEMU Description: The Java Emulation Platform Copyright: Copyright (c) 2002 Company:
 *
 * <p>Emulate the CPC keyboard.
 *
 * @author Richard Wilson
 * @version 1.0
 */
public class Keyboard extends MatrixKeyboard {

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
        KeyEvent.VK_BACK_SPACE
    };

    protected int[] bytes = new int[16];
    protected int[] KeyboardData = new int[16];
    protected int row = 0;

    // CPC keypad digits 0-9 are the guest function-key matrix positions.
    private static final int[] CPC_DIGITS = {15, 13, 14, 5, 20, 12, 4, 10, 11, 3};
    private static final int[] JOYSTICK_DIGITS = {77, -1, 73, -1, 74, 76, 75, -1, 72, -1};
    private final int[] heldKeypadPositions = new int[11];

    public boolean handleKeypad(KeyEvent event, boolean pressed) {
        int digit = HostKeypad.digit(event);
        boolean enter =
                event.getKeyCode() == KeyEvent.VK_ENTER
                        && event.getKeyLocation() == KeyEvent.KEY_LOCATION_NUMPAD;
        if (digit < 0 && !enter) {
            return false;
        }
        int slot = enter ? 10 : digit;
        int position = heldKeypadPositions[slot] - 1;
        if (pressed && position < 0) {
            position = enter ? 6 : CPC_DIGITS[digit];
            if (!enter && !HostKeypad.numLockEnabled(event) && JOYSTICK_DIGITS[digit] >= 0) {
                position = JOYSTICK_DIGITS[digit];
            }
            heldKeypadPositions[slot] = position + 1;
            setKeyMap(position & 7, position >>> 3, keyMap[position >>> 3][position & 7] + 1);
        } else if (!pressed && position >= 0) {
            heldKeypadPositions[slot] = 0;
            setKeyMap(
                    position & 7,
                    position >>> 3,
                    Math.max(0, keyMap[position >>> 3][position & 7] - 1));
        }
        return true;
    }

    @Override
    public void reset() {
        super.reset();
        java.util.Arrays.fill(heldKeypadPositions, 0);
    }

    public Keyboard() {
        super("CPC Keyboard", 8, 10);
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = 0xff;
            KeyboardData[i] = 0xff;
        }
        addKeyMappings(KEY_MAP);
    }

    public void setKeyMapping(int map) {
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = 0xff;
            KeyboardData[i] = 0xff;
        }
        addKeyMappings(KEY_MAP);
        System.out.println("Setting CPC plus keyboard");
    }

    protected void keyChanged(int col, int row, int oldValue, int newValue) {
        if (oldValue == 0) {
            if (newValue != 0) {
                KeyboardData[row] &= (0x01 << col) ^ 0xff;
            }
        } else if (newValue == 0) {
            KeyboardData[row] |= (0x01 << col);
        }
        System.arraycopy(KeyboardData, 0, bytes, 0, 16);
    }

    public void setSelectedRow(int value) {
        row = value;
    }

    public int readSelectedRow() {
        return bytes[row];
    }
}
