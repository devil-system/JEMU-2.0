/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      PCW keyboard matrix, mirrored by the keyboard controller at 3FF0-3FFF.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw;

import java.awt.event.KeyEvent;
import java.util.Arrays;

/**
 * PCW keyboard matrix, mirrored by the keyboard controller at 3FF0-3FFF.
 *
 * <p>The mapping follows the PCW/Joyce matrix used by the reference keyboard implementation in
 * 1985/src/kbd.c. Matrix bits are active high: a set bit means that the corresponding key is
 * pressed.
 */
public final class PCWKeyboard {
    private static final int KBD_ROWS = 16;
    private static final int KEYBOARD_BASE = 0x0fff0;

    private final byte[] matrix = new byte[KBD_ROWS];
    private int ticker;

    private static final class MatrixPos {
        final int row;
        final int bit;

        MatrixPos(int row, int bit) {
            this.row = row;
            this.bit = bit;
        }
    }

    public synchronized void reset() {
        Arrays.fill(matrix, (byte) 0);
        ticker = 0;
    }

    /** Compatibility entry point for callers that only have a key code. */
    public synchronized void keyPressed(int keyCode) {
        if (isFunctionKey(keyCode)) {
            /* PCW F1-F8 are Shift+F1..Shift+F8, not bare host F-keys. */
            return;
        }
        press(position(keyCode, false));
    }

    /** Compatibility entry point for callers that only have a key code. */
    public synchronized void keyReleased(int keyCode) {
        release(position(keyCode, false));
    }

    /** Processes a host key-down event, including Shift+F1..Shift+F8. */
    public synchronized void keyPressed(KeyEvent event) {
        int keyCode = event.getKeyCode();
        if (isFunctionKey(keyCode) && (event.getModifiersEx() & KeyEvent.SHIFT_DOWN_MASK) == 0) {
            return;
        }
        press(position(keyCode, event.getKeyLocation() == KeyEvent.KEY_LOCATION_NUMPAD));
    }

    /** Processes a host key-up event. The Shift modifier is intentionally ignored. */
    public synchronized void keyReleased(KeyEvent event) {
        release(
                position(
                        event.getKeyCode(),
                        event.getKeyLocation() == KeyEvent.KEY_LOCATION_NUMPAD));
    }

    /** Advance the keyboard-controller heartbeat, as the 300 Hz ASIC tick does. */
    public synchronized void tick() {
        ticker++;
    }

    /**
     * Writes the complete 16-byte controller-visible matrix at 3FF0-3FFF. The final four bytes also
     * contain the PCW's keyboard/joystick chord inputs, matching kbd_synth_joystick_chords() in the
     * reference model.
     */
    public synchronized void scanInto(PCWMemory memory) {
        for (int row = 0; row < KBD_ROWS; row++) {
            memory.writePhysical(KEYBOARD_BASE + row, matrixByte(row));
        }
        synthesizeJoystickChords(memory);
    }

    private int matrixByte(int row) {
        int value = matrix[row] & 0xff;
        if (row == 13) {
            /* LK2 is absent on a stock PCW: bit 7 is therefore high. */
            value |= 0x80;
        } else if (row == 15) {
            /* Keyboard is transmitting; bit 6 is the serial heartbeat. */
            value = (value & 0x3f) | 0x80 | ((ticker & 1) != 0 ? 0x40 : 0);
        }
        return value;
    }

    private void synthesizeJoystickChords(PCWMemory memory) {
        /* 3FFCh — inverted T around F1/F3, ESC and keypad 0. */
        int b = 0;
        if (isDown(0, 0)) b |= 1 << 0; // F3/F4 -> down
        if (isDown(0, 2)) b |= 1 << 1; // F1/F2 -> up
        if (isDown(1, 0)) b |= 1 << 2; // Escape -> left
        if (isDown(0, 1)) b |= 1 << 3; // keypad 0 -> right
        if (isDown(5, 7)) b |= 1 << 4; // Space -> fire 1
        if (isDown(10, 5)) b |= 1 << 5; // keypad Enter -> fire 2
        orJoystickBits(memory, 0x0c, b);

        /* 3FFDh — numeric keypad inverted T. */
        b = 0;
        if (isDown(10, 2)) b |= 1 << 0; // keypad decimal -> down
        if (isDown(0, 7)) b |= 1 << 1; // keypad 5 -> up
        if (isDown(2, 4)) b |= 1 << 2; // keypad 1 -> left
        if (isDown(0, 4)) b |= 1 << 3; // keypad 3 -> right
        if (isDown(10, 6)) b |= 1 << 4;
        if (isDown(5, 7)) b |= 1 << 5; // Space -> fire 1
        orJoystickBits(memory, 0x0d, b);

        /* 3FFEh — ASDFGHJ=up, ZXCVBNM=down, QEO[L,/=left,
         * WRP];.\\=right. */
        b = 0;
        b = chordOr(b, 0, new int[][] {{8, 5}, {7, 4}, {7, 5}, {6, 5}, {6, 4}, {5, 4}, {5, 5}});
        b = chordOr(b, 1, new int[][] {{8, 7}, {7, 7}, {7, 6}, {6, 7}, {6, 6}, {5, 6}, {4, 6}});
        b = chordOr(b, 2, new int[][] {{8, 3}, {7, 2}, {4, 2}, {3, 2}, {4, 4}, {4, 7}, {3, 6}});
        b = chordOr(b, 3, new int[][] {{7, 3}, {6, 2}, {3, 3}, {2, 1}, {3, 5}, {3, 7}, {2, 6}});
        if (isDown(5, 7)) b |= 1 << 4;
        orJoystickBits(memory, 0x0e, b);

        /* 3FFFh — HJKL;=up, BNM,./\\=down, QEO[ADZC=left,
         * WRP]SFXV=right. */
        b = 0;
        b = chordOr(b, 0, new int[][] {{5, 4}, {5, 5}, {4, 5}, {4, 4}, {3, 5}});
        b = chordOr(b, 1, new int[][] {{6, 6}, {5, 6}, {4, 6}, {4, 7}, {3, 7}, {3, 6}, {2, 6}});
        b =
                chordOr(
                        b,
                        2,
                        new int[][] {
                            {8, 3}, {7, 2}, {4, 2}, {3, 2}, {8, 5}, {7, 5}, {8, 7}, {7, 6}
                        });
        b =
                chordOr(
                        b,
                        3,
                        new int[][] {
                            {7, 3}, {6, 2}, {3, 3}, {2, 1}, {7, 4}, {6, 5}, {7, 7}, {6, 7}
                        });
        if (isDown(5, 7)) b |= 1 << 4;
        orJoystickBits(memory, 0x0f, b);
    }

    private void orJoystickBits(PCWMemory memory, int row, int bits) {
        int address = KEYBOARD_BASE + row;
        memory.writePhysical(address, memory.readPhysical(address) | (bits & 0x3f));
    }

    private int chordOr(int value, int bit, int[][] positions) {
        for (int[] position : positions) {
            if (isDown(position[0], position[1])) {
                return value | (1 << bit);
            }
        }
        return value;
    }

    private boolean isDown(int row, int bit) {
        return (matrix[row] & (1 << bit)) != 0;
    }

    private void press(MatrixPos position) {
        if (position != null) {
            matrix[position.row] |= (byte) (1 << position.bit);
        }
    }

    private void release(MatrixPos position) {
        if (position != null) {
            matrix[position.row] &= (byte) ~(1 << position.bit);
        }
    }

    private static boolean isFunctionKey(int keyCode) {
        return keyCode >= KeyEvent.VK_F1 && keyCode <= KeyEvent.VK_F8;
    }

    private static MatrixPos position(int keyCode, boolean numpadEnter) {
        if (keyCode >= KeyEvent.VK_F1 && keyCode <= KeyEvent.VK_F8) {
            return functionPosition(keyCode);
        }
        if (keyCode == KeyEvent.VK_ENTER && numpadEnter) {
            return p(10, 5);
        }

        switch (keyCode) {
            case KeyEvent.VK_A:
                return p(8, 5);
            case KeyEvent.VK_B:
                return p(6, 6);
            case KeyEvent.VK_C:
                return p(7, 6);
            case KeyEvent.VK_D:
                return p(7, 5);
            case KeyEvent.VK_E:
                return p(7, 2);
            case KeyEvent.VK_F:
                return p(6, 5);
            case KeyEvent.VK_G:
                return p(6, 4);
            case KeyEvent.VK_H:
                return p(5, 4);
            case KeyEvent.VK_I:
                return p(4, 3);
            case KeyEvent.VK_J:
                return p(5, 5);
            case KeyEvent.VK_K:
                return p(4, 5);
            case KeyEvent.VK_L:
                return p(4, 4);
            case KeyEvent.VK_M:
                return p(4, 6);
            case KeyEvent.VK_N:
                return p(5, 6);
            case KeyEvent.VK_O:
                return p(4, 2);
            case KeyEvent.VK_P:
                return p(3, 3);
            case KeyEvent.VK_Q:
                return p(8, 3);
            case KeyEvent.VK_R:
                return p(6, 2);
            case KeyEvent.VK_S:
                return p(7, 4);
            case KeyEvent.VK_T:
                return p(6, 3);
            case KeyEvent.VK_U:
                return p(5, 2);
            case KeyEvent.VK_V:
                return p(6, 7);
            case KeyEvent.VK_W:
                return p(7, 3);
            case KeyEvent.VK_X:
                return p(7, 7);
            case KeyEvent.VK_Y:
                return p(5, 3);
            case KeyEvent.VK_Z:
                return p(8, 7);

            case KeyEvent.VK_0:
                return p(4, 0);
            case KeyEvent.VK_1:
                return p(8, 0);
            case KeyEvent.VK_2:
                return p(8, 1);
            case KeyEvent.VK_3:
                return p(7, 1);
            case KeyEvent.VK_4:
                return p(7, 0);
            case KeyEvent.VK_5:
                return p(6, 1);
            case KeyEvent.VK_6:
                return p(6, 0);
            case KeyEvent.VK_7:
                return p(5, 1);
            case KeyEvent.VK_8:
                return p(5, 0);
            case KeyEvent.VK_9:
                return p(4, 1);

            case KeyEvent.VK_SPACE:
                return p(5, 7);
            case KeyEvent.VK_QUOTE:
                return p(3, 4);
            case KeyEvent.VK_COMMA:
                return p(4, 7);
            case KeyEvent.VK_MINUS:
                return p(3, 1);
            case KeyEvent.VK_PERIOD:
                return p(3, 7);
            case KeyEvent.VK_SLASH:
                return p(3, 6);
            case KeyEvent.VK_BACK_SLASH:
                return p(2, 6);
            case KeyEvent.VK_SEMICOLON:
                return p(3, 5);
            case KeyEvent.VK_EQUALS:
                return p(3, 0);
            case KeyEvent.VK_OPEN_BRACKET:
                return p(3, 2);
            case KeyEvent.VK_CLOSE_BRACKET:
                return p(2, 1);
            case KeyEvent.VK_BACK_QUOTE:
                return p(8, 2);

            case KeyEvent.VK_ENTER:
                return p(2, 2);
            case KeyEvent.VK_BACK_SPACE:
                return p(9, 7);
            case KeyEvent.VK_TAB:
                return p(8, 4);
            case KeyEvent.VK_ESCAPE:
                return p(1, 0);
            case KeyEvent.VK_DELETE:
                return p(2, 0);
            case KeyEvent.VK_INSERT:
                return p(1, 2);
            case KeyEvent.VK_HOME:
                return p(1, 3);
            case KeyEvent.VK_END:
                return p(10, 2);
            case KeyEvent.VK_PAGE_UP:
                return p(0, 3);
            case KeyEvent.VK_PAGE_DOWN:
                return p(1, 4);
            case KeyEvent.VK_CAPS_LOCK:
                return p(8, 6);
            case KeyEvent.VK_PRINTSCREEN:
                return p(1, 1);

            case KeyEvent.VK_NUMPAD0:
                return p(0, 1);
            case KeyEvent.VK_NUMPAD1:
                return p(2, 4);
            case KeyEvent.VK_NUMPAD2:
                return p(10, 6);
            case KeyEvent.VK_NUMPAD3:
                return p(0, 4);
            case KeyEvent.VK_NUMPAD4:
                return p(1, 7);
            case KeyEvent.VK_NUMPAD5:
                return p(0, 7);
            case KeyEvent.VK_NUMPAD6:
                return p(0, 6);
            case KeyEvent.VK_NUMPAD7:
                return p(1, 5);
            case KeyEvent.VK_NUMPAD8:
                return p(1, 6);
            case KeyEvent.VK_NUMPAD9:
                return p(0, 5);
            case KeyEvent.VK_DECIMAL:
                return p(10, 2);
            case KeyEvent.VK_DIVIDE:
                return p(3, 6);
            case KeyEvent.VK_MULTIPLY:
                return p(1, 1);
            case KeyEvent.VK_SUBTRACT:
                return p(10, 3);
            case KeyEvent.VK_ADD:
                return p(2, 7);

            case KeyEvent.VK_UP:
                return p(1, 6);
            case KeyEvent.VK_DOWN:
                return p(10, 6);
            case KeyEvent.VK_LEFT:
                return p(1, 7);
            case KeyEvent.VK_RIGHT:
                return p(0, 6);

            case KeyEvent.VK_SHIFT:
                return p(2, 5);
            case KeyEvent.VK_CONTROL:
                return p(10, 1);
                /* JEMU's KeyTranslator rewrites VK_ALT to VK_CLEAR before the
                 * event reaches a system (JaC64 legacy convention shared by the
                 * C64 and others), so both codes must land on the Alt position
                 * (row 10, bit 7 — LALT/RALT in the reference model). */
            case KeyEvent.VK_ALT:
            case KeyEvent.VK_CLEAR:
                return p(10, 7);
            default:
                return null;
        }
    }

    private static MatrixPos functionPosition(int keyCode) {
        switch (keyCode) {
            case KeyEvent.VK_F1:
            case KeyEvent.VK_F2:
                return p(0, 2);
            case KeyEvent.VK_F3:
            case KeyEvent.VK_F4:
                return p(0, 0);
            case KeyEvent.VK_F5:
            case KeyEvent.VK_F6:
                return p(10, 0);
            case KeyEvent.VK_F7:
            case KeyEvent.VK_F8:
                return p(10, 4);
            default:
                return null;
        }
    }

    private static MatrixPos p(int row, int bit) {
        return new MatrixPos(row, bit);
    }
}
