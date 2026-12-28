/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      SAM Coupé keyboard: 9 matrix rows, active low (SimCoupe Keyboard.cpp asKeyMatrix
 *               / eSamKey).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.samcoupe;

import java.awt.event.KeyEvent;

/**
 * SAM Coupé keyboard: 9 matrix rows, active low (SimCoupe Keyboard.cpp asKeyMatrix / eSamKey). Rows
 * 0-7 carry five keys each, row 8 the CNTRL/cursor cluster. Function keys live in the matrix like
 * ordinary keys (F1=5 ... F9=23, F0=47) and are scanned by the ROM - on a real SAM, F9 in BASIC
 * boots the DOS, so mapping them onto the host's real F-key row makes that work here too.
 */
final class SamKeyboard {

    private final int[] matrix = new int[9];
    private int joystickKeys;

    SamKeyboard() {
        reset();
    }

    void reset() {
        java.util.Arrays.fill(matrix, 0xff);
        joystickKeys = 0;
    }

    void press(int k) {
        if (k >= 0 && k < 72) {
            matrix[k >> 3] &= ~(1 << (k & 7));
        }
    }

    void release(int k) {
        if (k >= 0 && k < 72) {
            matrix[k >> 3] |= 1 << (k & 7);
        }
    }

    /** Active-low row image for the keyboard port reads. */
    int rowValue(int row) {
        // SAM joystick 1 shares the 6-0 keyboard row (Sinclair 2 layout).
        int pressed = (joystickKeys & 15) | ((joystickKeys & 48) != 0 ? 16 : 0);
        int bits =
                ((pressed & 16) != 0 ? 1 : 0)
                        | ((pressed & 2) != 0 ? 2 : 0)
                        | ((pressed & 8) != 0 ? 4 : 0)
                        | ((pressed & 4) != 0 ? 8 : 0)
                        | ((pressed & 1) != 0 ? 16 : 0);
        return matrix[row] & (row == 4 ? ~bits : 0xff);
    }

    boolean joystickKey(KeyEvent e, boolean down) {
        int bit;
        switch (e.getKeyCode()) {
            case KeyEvent.VK_NUMPAD4:
            case KeyEvent.VK_KP_LEFT:
                bit = 1;
                break;
            case KeyEvent.VK_NUMPAD8:
            case KeyEvent.VK_KP_UP:
                bit = 2;
                break;
            case KeyEvent.VK_NUMPAD6:
            case KeyEvent.VK_KP_RIGHT:
                bit = 4;
                break;
            case KeyEvent.VK_NUMPAD2:
            case KeyEvent.VK_KP_DOWN:
                bit = 8;
                break;
            case KeyEvent.VK_NUMPAD5:
                bit = 16;
                break;
            case KeyEvent.VK_NUMPAD0:
                bit = 32;
                break;
            default:
                if (e.getKeyLocation() != KeyEvent.KEY_LOCATION_NUMPAD) return false;
                switch (e.getKeyCode()) {
                    case KeyEvent.VK_LEFT:
                        bit = 1;
                        break;
                    case KeyEvent.VK_UP:
                        bit = 2;
                        break;
                    case KeyEvent.VK_RIGHT:
                        bit = 4;
                        break;
                    case KeyEvent.VK_DOWN:
                        bit = 8;
                        break;
                    case KeyEvent.VK_CLEAR:
                        bit = 16;
                        break;
                    case KeyEvent.VK_INSERT:
                        bit = 32;
                        break;
                    default:
                        return false;
                }
        }
        if (down) joystickKeys |= bit;
        else joystickKeys &= ~bit;
        return true;
    }

    /** Host key to SAM matrix index; -1 when unmapped. */
    static int samKey(KeyEvent e) {
        switch (e.getKeyCode()) {
            case KeyEvent.VK_SHIFT:
                return 0;
            case KeyEvent.VK_Z:
                return 1;
            case KeyEvent.VK_X:
                return 2;
            case KeyEvent.VK_C:
                return 3;
            case KeyEvent.VK_V:
                return 4;
            case KeyEvent.VK_F1:
                return 5;
            case KeyEvent.VK_F2:
                return 6;
            case KeyEvent.VK_F3:
                return 7;
            case KeyEvent.VK_A:
                return 8;
            case KeyEvent.VK_S:
                return 9;
            case KeyEvent.VK_D:
                return 10;
            case KeyEvent.VK_F:
                return 11;
            case KeyEvent.VK_G:
                return 12;
            case KeyEvent.VK_F4:
                return 13;
            case KeyEvent.VK_F5:
                return 14;
            case KeyEvent.VK_F6:
                return 15;
            case KeyEvent.VK_Q:
                return 16;
            case KeyEvent.VK_W:
                return 17;
            case KeyEvent.VK_E:
                return 18;
            case KeyEvent.VK_R:
                return 19;
            case KeyEvent.VK_T:
                return 20;
            case KeyEvent.VK_F7:
                return 21;
            case KeyEvent.VK_F8:
                return 22;
            case KeyEvent.VK_F9:
                return 23;
            case KeyEvent.VK_1:
                return 24;
            case KeyEvent.VK_2:
                return 25;
            case KeyEvent.VK_3:
                return 26;
            case KeyEvent.VK_4:
                return 27;
            case KeyEvent.VK_5:
                return 28;
            case KeyEvent.VK_ESCAPE:
                return 29;
            case KeyEvent.VK_TAB:
                return 30;
            case KeyEvent.VK_CAPS_LOCK:
                return 31;
            case KeyEvent.VK_0:
                return 32;
            case KeyEvent.VK_9:
                return 33;
            case KeyEvent.VK_8:
                return 34;
            case KeyEvent.VK_7:
                return 35;
            case KeyEvent.VK_6:
                return 36;
            case KeyEvent.VK_MINUS:
                return 37;
            case KeyEvent.VK_PLUS:
                return 38;
            case KeyEvent.VK_BACK_SPACE:
            case KeyEvent.VK_DELETE:
                return 39;
            case KeyEvent.VK_P:
                return 40;
            case KeyEvent.VK_O:
                return 41;
            case KeyEvent.VK_I:
                return 42;
            case KeyEvent.VK_U:
                return 43;
            case KeyEvent.VK_Y:
                return 44;
            case KeyEvent.VK_EQUALS:
                return 45;
            case KeyEvent.VK_QUOTE:
                return 46;
            case KeyEvent.VK_F10:
                return 47; /* SAM F0 */
            case KeyEvent.VK_ENTER:
                return 48;
            case KeyEvent.VK_L:
                return 49;
            case KeyEvent.VK_K:
                return 50;
            case KeyEvent.VK_J:
                return 51;
            case KeyEvent.VK_H:
                return 52;
            case KeyEvent.VK_SEMICOLON:
                return 53;
            case KeyEvent.VK_COLON:
                return 54;
            case KeyEvent.VK_ALT_GRAPH:
                return 55; /* SAM EDIT */
            case KeyEvent.VK_SPACE:
                return 56;
            case KeyEvent.VK_ALT:
                return 57; /* SYMBOL */
            case KeyEvent.VK_M:
                return 58;
            case KeyEvent.VK_N:
                return 59;
            case KeyEvent.VK_B:
                return 60;
            case KeyEvent.VK_COMMA:
                return 61;
            case KeyEvent.VK_PERIOD:
                return 62;
            case KeyEvent.VK_CONTROL:
                return e.getKeyLocation() == KeyEvent.KEY_LOCATION_RIGHT
                        ? 64
                        : 57; /* right Ctrl = CONTROL */
            case KeyEvent.VK_UP:
                return 65;
            case KeyEvent.VK_DOWN:
                return 66;
            case KeyEvent.VK_LEFT:
                return 67;
            case KeyEvent.VK_RIGHT:
                return 68;
            default:
                return -1;
        }
    }
}
