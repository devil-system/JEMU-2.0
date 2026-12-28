/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps keyboard events to emulated key states for MSX2.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// MSX2Keyboard.java - FIXED VERSION
package jemu.system.msx2;

import java.awt.event.*;
import jemu.core.device.keyboard.*;

public class MSX2Keyboard extends MatrixKeyboard {

    // 12 rows: 0-8 standard, 9-10 numpad, 11 MSXturboR YES/NO
    protected int[] rows = new int[12];
    protected int joystick1 = 0xFF;
    protected int joystick2 = 0xFF;

    public MSX2Keyboard() {
        super("MSX2 Keyboard", 8, 12);
        reset();
    }

    @Override
    public void reset() {
        super.reset();
        for (int i = 0; i < rows.length; i++) {
            rows[i] = 0xFF;
        }
        joystick1 = 0xFF;
        joystick2 = 0xFF;
    }

    public void keyPressed(int keyCode) {
        processKey(keyCode, true);
    }

    public void keyReleased(int keyCode) {
        processKey(keyCode, false);
    }

    protected void processKey(int keyCode, boolean pressed) {
        if (processJoystickKey(keyCode, pressed)) {
            return;
        }
        int[] pos = getKeyPosition(keyCode);
        if (pos != null) {
            setMatrixBit(pos[0], pos[1], pressed);
        }
    }

    /**
     * Process joystick keys. MSX joystick port bits (accent bits accent accent accent accent
     * accent): bit 0 = UP bit 1 = DOWN bit 2 = LEFT bit 3 = RIGHT bit 4 = Trigger A (fire button 1)
     * bit 5 = Trigger B (fire button 2) bits 6-7 = always 1
     *
     * <p>Keyboard arrows also set the corresponding keyboard matrix bits (row 8). Numpad maps to
     * joystick + keyboard matrix simultaneously.
     */
    protected boolean processJoystickKey(int keyCode, boolean pressed) {
        switch (keyCode) {
                // --- Joystick directional via numpad ---
            case KeyEvent.VK_NUMPAD8: // Up
                updateJoystick(0, pressed);
                return true;
            case KeyEvent.VK_NUMPAD2: // Down
                updateJoystick(1, pressed);
                return true;
            case KeyEvent.VK_NUMPAD4: // Left
                updateJoystick(2, pressed);
                return true;
            case KeyEvent.VK_NUMPAD6: // Right
                updateJoystick(3, pressed);
                return true;

                // --- Diagonals ---
            case KeyEvent.VK_NUMPAD7: // Up+Left
                updateJoystick(0, pressed);
                updateJoystick(2, pressed);
                return true;
            case KeyEvent.VK_NUMPAD9: // Up+Right
                updateJoystick(0, pressed);
                updateJoystick(3, pressed);
                return true;
            case KeyEvent.VK_NUMPAD1: // Down+Left
                updateJoystick(1, pressed);
                updateJoystick(2, pressed);
                return true;
            case KeyEvent.VK_NUMPAD3: // Down+Right
                updateJoystick(1, pressed);
                updateJoystick(3, pressed);
                return true;

                // --- TRIGGER A (fire button 1) = bit 4 ---
                // Numpad 0 or Numpad 5 as Trigger A
            case KeyEvent.VK_NUMPAD5:
                updateJoystick(4, pressed); // Trigger A
                return true;

                // --- TRIGGER B (fire button 2) = bit 5 ---
                // Use NUMPAD_DECIMAL (Del/period on numpad) as Trigger B
            case KeyEvent.VK_NUMPAD0:
            case KeyEvent.VK_DECIMAL:
                updateJoystick(5, pressed); // Trigger B
                return true;

            default:
                return false;
        }
    }

    /**
     * Update joystick bit. bit 0=UP, 1=DOWN, 2=LEFT, 3=RIGHT, 4=TRIGGER_A, 5=TRIGGER_B Active low:
     * pressed = clear bit, released = set bit.
     */
    protected void updateJoystick(int bit, boolean pressed) {
        if (pressed) {
            joystick1 &= ~(1 << bit);
        } else {
            joystick1 |= (1 << bit);
        }
    }

    protected void setMatrixBit(int row, int col, boolean pressed) {
        if (row < 0 || row >= rows.length || col < 0 || col >= 8) {
            return;
        }
        if (pressed) {
            rows[row] &= ~(1 << col);
        } else {
            rows[row] |= (1 << col);
        }
    }

    /**
     * MSX keyboard matrix mapping. Reference: WebMSX wmsx.KeyboardKeys
     *
     * <p>Row 0: 0 1 2 3 4 5 6 7 Row 1: 8 9 - = \ [ ] ; Row 2: ' ` , . / DEAD A B Row 3: C D E F G H
     * I J Row 4: K L M N O P Q R Row 5: S T U V W X Y Z Row 6: SHIFT CTRL GRAPH CAPS CODE F1 F2 F3
     * Row 7: F4 F5 ESC TAB STOP BS SELECT ENTER Row 8: SPACE HOME INS DEL LEFT UP DOWN RIGHT Row 9:
     * NUM* NUM+ NUM/ NUM0 NUM1 NUM2 NUM3 NUM4 Row10: NUM5 NUM6 NUM7 NUM8 NUM9 NUM- NUM, NUM. Row11:
     * (turboR) - YES - NO - - -
     */
    protected int[] getKeyPosition(int keyCode) {
        switch (keyCode) {
                // Row 0
            case KeyEvent.VK_0:
                return new int[] {0, 0};
            case KeyEvent.VK_1:
                return new int[] {0, 1};
            case KeyEvent.VK_2:
                return new int[] {0, 2};
            case KeyEvent.VK_3:
                return new int[] {0, 3};
            case KeyEvent.VK_4:
                return new int[] {0, 4};
            case KeyEvent.VK_5:
                return new int[] {0, 5};
            case KeyEvent.VK_6:
                return new int[] {0, 6};
            case KeyEvent.VK_7:
                return new int[] {0, 7};

                // Row 1
            case KeyEvent.VK_8:
                return new int[] {1, 0};
            case KeyEvent.VK_9:
                return new int[] {1, 1};
            case KeyEvent.VK_MINUS:
                return new int[] {1, 2};
            case KeyEvent.VK_EQUALS:
                return new int[] {1, 3};
            case KeyEvent.VK_BACK_SLASH:
                return new int[] {1, 4};
            case KeyEvent.VK_OPEN_BRACKET:
                return new int[] {1, 5};
            case KeyEvent.VK_CLOSE_BRACKET:
                return new int[] {1, 6};
            case KeyEvent.VK_SEMICOLON:
                return new int[] {1, 7};

                // Row 2
            case KeyEvent.VK_QUOTE:
                return new int[] {2, 0};
            case KeyEvent.VK_BACK_QUOTE:
                return new int[] {2, 1};
            case KeyEvent.VK_COMMA:
                return new int[] {2, 2};
            case KeyEvent.VK_PERIOD:
                return new int[] {2, 3};
            case KeyEvent.VK_SLASH:
                return new int[] {2, 4};
                // 2,5 = DEAD key (mapped below)
            case KeyEvent.VK_A:
                return new int[] {2, 6};
            case KeyEvent.VK_B:
                return new int[] {2, 7};

                // Row 3
            case KeyEvent.VK_C:
                return new int[] {3, 0};
            case KeyEvent.VK_D:
                return new int[] {3, 1};
            case KeyEvent.VK_E:
                return new int[] {3, 2};
            case KeyEvent.VK_F:
                return new int[] {3, 3};
            case KeyEvent.VK_G:
                return new int[] {3, 4};
            case KeyEvent.VK_H:
                return new int[] {3, 5};
            case KeyEvent.VK_I:
                return new int[] {3, 6};
            case KeyEvent.VK_J:
                return new int[] {3, 7};

                // Row 4
            case KeyEvent.VK_K:
                return new int[] {4, 0};
            case KeyEvent.VK_L:
                return new int[] {4, 1};
            case KeyEvent.VK_M:
                return new int[] {4, 2};
            case KeyEvent.VK_N:
                return new int[] {4, 3};
            case KeyEvent.VK_O:
                return new int[] {4, 4};
            case KeyEvent.VK_P:
                return new int[] {4, 5};
            case KeyEvent.VK_Q:
                return new int[] {4, 6};
            case KeyEvent.VK_R:
                return new int[] {4, 7};

                // Row 5
            case KeyEvent.VK_S:
                return new int[] {5, 0};
            case KeyEvent.VK_T:
                return new int[] {5, 1};
            case KeyEvent.VK_U:
                return new int[] {5, 2};
            case KeyEvent.VK_V:
                return new int[] {5, 3};
            case KeyEvent.VK_W:
                return new int[] {5, 4};
            case KeyEvent.VK_X:
                return new int[] {5, 5};
            case KeyEvent.VK_Y:
                return new int[] {5, 6};
            case KeyEvent.VK_Z:
                return new int[] {5, 7};

                // Row 6
            case KeyEvent.VK_SHIFT:
                return new int[] {6, 0};
            case KeyEvent.VK_CONTROL:
                return new int[] {6, 1};
            case KeyEvent.VK_ALT:
                return new int[] {6, 2}; // GRAPH
            case KeyEvent.VK_CAPS_LOCK:
                return new int[] {6, 3};
                // 6,4 = CODE key (no standard PC mapping, could use AltGr/right Alt)
            case KeyEvent.VK_F1:
                return new int[] {6, 5};
            case KeyEvent.VK_F2:
                return new int[] {6, 6};
            case KeyEvent.VK_F3:
                return new int[] {6, 7};

                // Row 7
            case KeyEvent.VK_F4:
                return new int[] {7, 0};
            case KeyEvent.VK_F5:
                return new int[] {7, 1};
            case KeyEvent.VK_ESCAPE:
                return new int[] {7, 2};
            case KeyEvent.VK_TAB:
                return new int[] {7, 3};
            case KeyEvent.VK_PAUSE:
                return new int[] {7, 4}; // STOP
            case KeyEvent.VK_END:
                return new int[] {7, 4}; // STOP alt
            case KeyEvent.VK_BACK_SPACE:
                return new int[] {7, 5};
            case KeyEvent.VK_F6:
                return new int[] {7, 6}; // SELECT
            case KeyEvent.VK_ENTER:
                return new int[] {7, 7};

                // Row 8
            case KeyEvent.VK_SPACE:
                return new int[] {8, 0};
            case KeyEvent.VK_HOME:
                return new int[] {8, 1};
            case KeyEvent.VK_INSERT:
                return new int[] {8, 2};
            case KeyEvent.VK_DELETE:
                return new int[] {8, 3};
            case KeyEvent.VK_LEFT:
                return new int[] {8, 4};
            case KeyEvent.VK_UP:
                return new int[] {8, 5};
            case KeyEvent.VK_DOWN:
                return new int[] {8, 6};
            case KeyEvent.VK_RIGHT:
                return new int[] {8, 7};

                // Row 9 - Numpad operators and NUM0-NUM4
            case KeyEvent.VK_MULTIPLY:
                return new int[] {9, 0};
            case KeyEvent.VK_ADD:
                return new int[] {9, 1};
            case KeyEvent.VK_DIVIDE:
                return new int[] {9, 2};
                // Note: VK_NUMPAD0-9 are handled by joystick;
                // if we want numpad keys to also register in keyboard matrix,
                // we must NOT return true from processJoystickKey for them,
                // or handle both. For now numpad is joystick-only.

                // Row 10
            case KeyEvent.VK_SUBTRACT:
                return new int[] {10, 5};

            default:
                return null;
        }
    }

    public int readRow(int row) {
        if (row >= 0 && row < rows.length) {
            return rows[row];
        }
        return 0xFF;
    }

    /**
     * Joystick port read. Returns bits: 7,6 always 1; 5=TrigB, 4=TrigA, 3=Right, 2=Left, 1=Down,
     * 0=Up Active low (0 = pressed).
     */
    public int readJoystick1() {
        return joystick1 | 0xC0;
    }

    public int readJoystick2() {
        return joystick2 | 0xC0;
    }

    @Override
    protected void keyChanged(int col, int row, int oldValue, int newValue) {
        // Not used - we handle key state directly
    }
}
