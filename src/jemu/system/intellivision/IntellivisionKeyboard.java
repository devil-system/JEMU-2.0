/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      PC-keyboard adapter for the Intellivision hand controller and ECS keyboard.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.intellivision;

import java.awt.event.KeyEvent;
import java.util.Arrays;

/**
 * PC-keyboard adapter for the Intellivision hand controller and ECS keyboard.
 *
 * <p>The hand controller disc and keypad are resistor networks encoded as active-low PSG port
 * values. The ECS expansion keyboard is an 8-row matrix scanned via the ECS PSG I/O ports.
 */
public final class IntellivisionKeyboard {
    // Exact active-low byte encodings for hand controller keypad & action buttons
    // Column 0 (Left):   1 (0x7E), 4 (0x7D), 7 (0x7B), Clear (0x77)
    // Column 1 (Middle): 2 (0xBE), 5 (0xBD), 8 (0xBB), 0 (0xB7)
    // Column 2 (Right):  3 (0xDE), 6 (0xDD), 9 (0xDB), Enter (0xD7)
    public static final int CODE_TOP_ACTION = 0x5f;
    public static final int CODE_BOT_LEFT = 0x9f;
    public static final int CODE_BOT_RIGHT = 0x3f;
    public static final int CODE_KEY_1 = 0x7e;
    public static final int CODE_KEY_2 = 0xbe;
    public static final int CODE_KEY_3 = 0xde;
    public static final int CODE_KEY_4 = 0x7d;
    public static final int CODE_KEY_5 = 0xbd;
    public static final int CODE_KEY_6 = 0xdd;
    public static final int CODE_KEY_7 = 0x7b;
    public static final int CODE_KEY_8 = 0xbb;
    public static final int CODE_KEY_9 = 0xdb;
    public static final int CODE_KEY_CLEAR = 0x77;
    public static final int CODE_KEY_0 = 0xb7;
    public static final int CODE_KEY_ENTER = 0xd7;

    private static final int[] DISC_TABLE = {
        0xf3, 0xe3, 0xe7, 0xf7, 0xf6, 0xe6, 0xee, 0xfe,
        0xfc, 0xec, 0xed, 0xfd, 0xf9, 0xe9, 0xeb, 0xfb
    };

    private final IntellivisionPSG psg;
    private final IntellivisionPSG ecsPsg;
    private final boolean[] controllerKeys = new boolean[16];
    private final int[] ecsRows = new int[8];
    private boolean up;
    private boolean down;
    private boolean left;
    private boolean right;

    public IntellivisionKeyboard(IntellivisionPSG psg, IntellivisionPSG ecsPsg) {
        this.psg = psg;
        this.ecsPsg = ecsPsg;
        ecsPsg.setPortBInput(this::readEcsKeyboardPortB);
        ecsPsg.setPortAInput(this::readEcsKeyboardPortA);
        reset();
    }

    public void keyPressed(int keyCode) {
        setKey(keyCode, true);
    }

    public void keyReleased(int keyCode) {
        setKey(keyCode, false);
    }

    public void reset() {
        Arrays.fill(controllerKeys, false);
        Arrays.fill(ecsRows, 0xff);
        up = down = left = right = false;
        updateController();
    }

    private void setKey(int code, boolean pressed) {
        setEcsKey(code, pressed);
        switch (code) {
            case KeyEvent.VK_UP:
                up = pressed;
                break;
            case KeyEvent.VK_DOWN:
                down = pressed;
                break;
            case KeyEvent.VK_LEFT:
                left = pressed;
                break;
            case KeyEvent.VK_RIGHT:
                right = pressed;
                break;

                // Side Action Buttons (Fire / Jump / Action)
            case KeyEvent.VK_SPACE:
            case KeyEvent.VK_Z:
            case KeyEvent.VK_A:
                controllerKeys[0] = pressed; // Top Action
                break;
            case KeyEvent.VK_X:
            case KeyEvent.VK_S:
                controllerKeys[1] = pressed; // Bottom Left Action
                break;
            case KeyEvent.VK_C:
            case KeyEvent.VK_D:
                controllerKeys[2] = pressed; // Bottom Right Action
                break;

                // Keypad Enter & Clear
            case KeyEvent.VK_ENTER:
                controllerKeys[3] = pressed; // Keypad Enter (0x7E)
                break;
            case KeyEvent.VK_ESCAPE:
            case KeyEvent.VK_BACK_SPACE:
            case KeyEvent.VK_DELETE:
                controllerKeys[4] = pressed; // Keypad Clear (0xB7)
                break;

                // Keypad Digits 0 - 9
            case KeyEvent.VK_0:
            case KeyEvent.VK_NUMPAD0:
                controllerKeys[5] = pressed;
                break;
            case KeyEvent.VK_1:
            case KeyEvent.VK_NUMPAD1:
                controllerKeys[6] = pressed;
                break;
            case KeyEvent.VK_2:
            case KeyEvent.VK_NUMPAD2:
                controllerKeys[7] = pressed;
                break;
            case KeyEvent.VK_3:
            case KeyEvent.VK_NUMPAD3:
                controllerKeys[8] = pressed;
                break;
            case KeyEvent.VK_4:
            case KeyEvent.VK_NUMPAD4:
                controllerKeys[9] = pressed;
                break;
            case KeyEvent.VK_5:
            case KeyEvent.VK_NUMPAD5:
                controllerKeys[10] = pressed;
                break;
            case KeyEvent.VK_6:
            case KeyEvent.VK_NUMPAD6:
                controllerKeys[11] = pressed;
                break;
            case KeyEvent.VK_7:
            case KeyEvent.VK_NUMPAD7:
                controllerKeys[12] = pressed;
                break;
            case KeyEvent.VK_8:
            case KeyEvent.VK_NUMPAD8:
                controllerKeys[13] = pressed;
                break;
            case KeyEvent.VK_9:
            case KeyEvent.VK_NUMPAD9:
                controllerKeys[14] = pressed;
                break;
            default:
                return;
        }
        updateController();
    }

    private void updateController() {
        int value = 0xff;
        if (controllerKeys[0]) value &= CODE_TOP_ACTION;
        if (controllerKeys[1]) value &= CODE_BOT_LEFT;
        if (controllerKeys[2]) value &= CODE_BOT_RIGHT;
        if (controllerKeys[3]) value &= CODE_KEY_ENTER;
        if (controllerKeys[4]) value &= CODE_KEY_CLEAR;
        if (controllerKeys[5]) value &= CODE_KEY_0;
        if (controllerKeys[6]) value &= CODE_KEY_1;
        if (controllerKeys[7]) value &= CODE_KEY_2;
        if (controllerKeys[8]) value &= CODE_KEY_3;
        if (controllerKeys[9]) value &= CODE_KEY_4;
        if (controllerKeys[10]) value &= CODE_KEY_5;
        if (controllerKeys[11]) value &= CODE_KEY_6;
        if (controllerKeys[12]) value &= CODE_KEY_7;
        if (controllerKeys[13]) value &= CODE_KEY_8;
        if (controllerKeys[14]) value &= CODE_KEY_9;

        // Physical disc order: 15=N, 13=NE, 11=E, 9=SE,
        // 7=S, 5=SW, 3=W, 1=NW.
        int disc = -1;
        if (up && right) disc = 13;
        else if (down && right) disc = 9;
        else if (down && left) disc = 5;
        else if (up && left) disc = 1;
        else if (up) disc = 15;
        else if (right) disc = 11;
        else if (down) disc = 7;
        else if (left) disc = 3;
        if (disc >= 0) value &= DISC_TABLE[disc];

        // Left controller (Player 1) receives the active inputs;
        // Right controller (Player 2) remains idle unless separately controlled.
        psg.setLeftController(value);
        psg.setRightController(0xff);
    }

    private int readEcsKeyboardPortB() {
        int selectedRows = (~ecsPsg.getRegister(14)) & 0xff;
        int result = 0xff;
        for (int row = 0; row < ecsRows.length; row++) {
            if ((selectedRows & (1 << row)) != 0) {
                result &= ecsRows[row];
            }
        }
        return result;
    }

    private int readEcsKeyboardPortA() {
        int selectedCols = (~ecsPsg.getRegister(15)) & 0xff;
        int result = 0xff;
        for (int row = 0; row < ecsRows.length; row++) {
            int pressedColsInRow = (~ecsRows[row]) & 0xff;
            if ((pressedColsInRow & selectedCols) != 0) {
                result &= ~(1 << row);
            }
        }
        return result;
    }

    /**
     * Maps host keyboard input to the 8x8 ECS keyboard matrix according to the official Mattel ECS
     * ROM matrix table ($7C1D..$7C7C). Port A ($00FE) selects rows 0..7; Port B ($00FF) reads
     * columns 0..7.
     */
    private void setEcsKey(int code, boolean pressed) {
        int row = -1;
        int bit = -1;
        switch (code) {
                // Row 0 ($404C, scanned with Port A bit 0 low)
            case KeyEvent.VK_BACK_SPACE:
            case KeyEvent.VK_DELETE:
            case KeyEvent.VK_LEFT:
                row = 0;
                bit = 0;
                break;
            case KeyEvent.VK_PERIOD:
            case KeyEvent.VK_DECIMAL:
                row = 0;
                bit = 1;
                break;
            case KeyEvent.VK_SEMICOLON:
                row = 0;
                bit = 2;
                break;
            case KeyEvent.VK_P:
                row = 0;
                bit = 3;
                break;
            case KeyEvent.VK_ESCAPE:
                row = 0;
                bit = 4;
                break;
            case KeyEvent.VK_0:
            case KeyEvent.VK_NUMPAD0:
                row = 0;
                bit = 5;
                break;
            case KeyEvent.VK_ENTER:
                row = 0;
                bit = 6;
                break;

                // Row 1 ($404D, scanned with Port A bit 1 low)
            case KeyEvent.VK_COMMA:
                row = 1;
                bit = 0;
                break;
            case KeyEvent.VK_M:
                row = 1;
                bit = 1;
                break;
            case KeyEvent.VK_K:
                row = 1;
                bit = 2;
                break;
            case KeyEvent.VK_I:
                row = 1;
                bit = 3;
                break;
            case KeyEvent.VK_9:
            case KeyEvent.VK_NUMPAD9:
                row = 1;
                bit = 4;
                break;
            case KeyEvent.VK_8:
            case KeyEvent.VK_NUMPAD8:
                row = 1;
                bit = 5;
                break;
            case KeyEvent.VK_O:
                row = 1;
                bit = 6;
                break;
            case KeyEvent.VK_L:
                row = 1;
                bit = 7;
                break;

                // Row 2 ($404E, scanned with Port A bit 2 low)
            case KeyEvent.VK_N:
                row = 2;
                bit = 0;
                break;
            case KeyEvent.VK_B:
                row = 2;
                bit = 1;
                break;
            case KeyEvent.VK_H:
                row = 2;
                bit = 2;
                break;
            case KeyEvent.VK_Y:
                row = 2;
                bit = 3;
                break;
            case KeyEvent.VK_7:
            case KeyEvent.VK_NUMPAD7:
                row = 2;
                bit = 4;
                break;
            case KeyEvent.VK_6:
            case KeyEvent.VK_NUMPAD6:
                row = 2;
                bit = 5;
                break;
            case KeyEvent.VK_U:
                row = 2;
                bit = 6;
                break;
            case KeyEvent.VK_J:
                row = 2;
                bit = 7;
                break;

                // Row 3 ($404F, scanned with Port A bit 3 low)
            case KeyEvent.VK_V:
                row = 3;
                bit = 0;
                break;
            case KeyEvent.VK_C:
                row = 3;
                bit = 1;
                break;
            case KeyEvent.VK_F:
                row = 3;
                bit = 2;
                break;
            case KeyEvent.VK_R:
                row = 3;
                bit = 3;
                break;
            case KeyEvent.VK_5:
            case KeyEvent.VK_NUMPAD5:
                row = 3;
                bit = 4;
                break;
            case KeyEvent.VK_4:
            case KeyEvent.VK_NUMPAD4:
                row = 3;
                bit = 5;
                break;
            case KeyEvent.VK_T:
                row = 3;
                bit = 6;
                break;
            case KeyEvent.VK_G:
                row = 3;
                bit = 7;
                break;

                // Row 4 ($4050, scanned with Port A bit 4 low)
            case KeyEvent.VK_X:
                row = 4;
                bit = 0;
                break;
            case KeyEvent.VK_Z:
                row = 4;
                bit = 1;
                break;
            case KeyEvent.VK_S:
                row = 4;
                bit = 2;
                break;
            case KeyEvent.VK_W:
                row = 4;
                bit = 3;
                break;
            case KeyEvent.VK_3:
            case KeyEvent.VK_NUMPAD3:
                row = 4;
                bit = 4;
                break;
            case KeyEvent.VK_2:
            case KeyEvent.VK_NUMPAD2:
                row = 4;
                bit = 5;
                break;
            case KeyEvent.VK_E:
                row = 4;
                bit = 6;
                break;
            case KeyEvent.VK_D:
                row = 4;
                bit = 7;
                break;

                // Row 5 ($4051, scanned with Port A bit 5 low)
            case KeyEvent.VK_SPACE:
                row = 5;
                bit = 0;
                break;
            case KeyEvent.VK_DOWN:
                row = 5;
                bit = 1;
                break;
            case KeyEvent.VK_UP:
                row = 5;
                bit = 2;
                break;
            case KeyEvent.VK_Q:
                row = 5;
                bit = 3;
                break;
            case KeyEvent.VK_1:
            case KeyEvent.VK_NUMPAD1:
                row = 5;
                bit = 4;
                break;
            case KeyEvent.VK_RIGHT:
                row = 5;
                bit = 5;
                break;
            case KeyEvent.VK_A:
                row = 5;
                bit = 7;
                break;

                // Row 7 (Modifier keys, scanned with Port A bit 7 low)
            case KeyEvent.VK_CONTROL:
                row = 7;
                bit = 6;
                break;
            case KeyEvent.VK_SHIFT:
                row = 7;
                bit = 7;
                break;

            default:
                break;
        }
        if (row < 0) return;
        if (pressed) {
            ecsRows[row] &= ~(1 << bit);
        } else {
            ecsRows[row] |= (1 << bit);
        }
    }
}
