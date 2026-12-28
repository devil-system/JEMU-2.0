/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MSX Keyboard Matrix Emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx;

import java.awt.event.*;
import jemu.core.device.keyboard.*;

/**
 * MSX Keyboard Matrix Emulation
 *
 * @author JEMU Team
 */
public class MSXKeyboard extends MatrixKeyboard {

    // Keyboard matrix state (11 rows x 8 columns)
    protected int[] rows = new int[11];
    protected int selectedRow = 0;

    // PSG Joystick state (active low)
    protected int joystick1 = 0xFF;
    protected int joystick2 = 0xFF;

    // Track which joystick bits are from numpad
    protected int joystickKeysPressed = 0;

    // Debug
    protected boolean debug = false;

    public MSXKeyboard() {
        super("MSX Keyboard", 8, 11); // 8 columns, 11 rows
        reset();
    }

    @Override
    public void reset() {
        super.reset();
        for (int i = 0; i < rows.length; i++) {
            rows[i] = 0xFF;
        }
        selectedRow = 0;
        joystick1 = 0xFF;
        joystick2 = 0xFF;
        joystickKeysPressed = 0;
    }

    /** Key pressed event */
    public void keyPressed(int keyCode) {
        processKey(keyCode, true);
    }

    /** Key released event */
    public void keyReleased(int keyCode) {
        processKey(keyCode, false);
    }

    /** Process key input */
    protected void processKey(int keyCode, boolean pressed) {
        // Check if this is a joystick key (Numpad)
        if (processJoystickKey(keyCode, pressed)) {
            return;
        }

        // Normal keyboard matrix
        int[] pos = getKeyPosition(keyCode);
        if (pos != null) {
            setMatrixBit(pos[0], pos[1], pressed);
        }
    }

    /**
     * Process numpad as joystick
     *
     * <p>WICHTIG: Numpad wird NUR auf Keyboard-Matrix gemappt, NICHT auf PSG-Joystick! Die meisten
     * Spiele (inkl. Aliens) lesen die Keyboard-Matrix, nicht PSG Port A.
     *
     * <p>Row 8 Layout: Bit 0: SPACE (Fire) Bit 1: HOME Bit 2: INS Bit 3: DEL Bit 4: LEFT Bit 5: UP
     * Bit 6: DOWN Bit 7: RIGHT
     */
    protected boolean processJoystickKey(int keyCode, boolean pressed) {
        switch (keyCode) {
            case KeyEvent.VK_NUMPAD8: // Up
                setMatrixBit(8, 5, pressed);
                updatePSGJoystick(0, pressed);
                return true;

            case KeyEvent.VK_NUMPAD2: // Down
                setMatrixBit(8, 6, pressed);
                updatePSGJoystick(1, pressed);
                return true;

            case KeyEvent.VK_NUMPAD4: // Left
                setMatrixBit(8, 4, pressed);
                updatePSGJoystick(2, pressed);
                return true;

            case KeyEvent.VK_NUMPAD6: // Right
                setMatrixBit(8, 7, pressed);
                updatePSGJoystick(3, pressed);
                return true;

            case KeyEvent.VK_NUMPAD0: // Fire
            case KeyEvent.VK_NUMPAD5: // Fire (alternative)
                setMatrixBit(8, 0, pressed); // SPACE
                updatePSGJoystick(4, pressed);
                return true;

            case KeyEvent.VK_NUMPAD7: // Up-Left
                setMatrixBit(8, 5, pressed); // UP
                setMatrixBit(8, 4, pressed); // LEFT
                updatePSGJoystick(0, pressed);
                updatePSGJoystick(2, pressed);
                return true;

            case KeyEvent.VK_NUMPAD9: // Up-Right
                setMatrixBit(8, 5, pressed); // UP
                setMatrixBit(8, 7, pressed); // RIGHT
                updatePSGJoystick(0, pressed);
                updatePSGJoystick(3, pressed);
                return true;

            case KeyEvent.VK_NUMPAD1: // Down-Left
                setMatrixBit(8, 6, pressed); // DOWN
                setMatrixBit(8, 4, pressed); // LEFT
                updatePSGJoystick(1, pressed);
                updatePSGJoystick(2, pressed);
                return true;

            case KeyEvent.VK_NUMPAD3: // Down-Right
                setMatrixBit(8, 6, pressed); // DOWN
                setMatrixBit(8, 7, pressed); // RIGHT
                updatePSGJoystick(1, pressed);
                updatePSGJoystick(3, pressed);
                return true;

            default:
                return false;
        }
    }

    /** Update PSG Joystick state Separate tracking to avoid conflicts */
    protected void updatePSGJoystick(int bit, boolean pressed) {
        if (pressed) {
            joystickKeysPressed |= (1 << bit);
            joystick1 &= ~(1 << bit);
        } else {
            joystickKeysPressed &= ~(1 << bit);
            joystick1 |= (1 << bit);
        }
    }

    /** Set keyboard matrix bit */
    protected void setMatrixBit(int row, int col, boolean pressed) {
        if (row < 0 || row >= 11 || col < 0 || col >= 8) return;

        if (pressed) {
            rows[row] &= ~(1 << col);
        } else {
            rows[row] |= (1 << col);
        }

        if (debug) {
            System.out.println(
                    "Matrix["
                            + row
                            + "]["
                            + col
                            + "] = "
                            + (pressed ? "1" : "0")
                            + " -> Row "
                            + row
                            + " = 0x"
                            + Integer.toHexString(rows[row] & 0xFF));
        }
    }

    /** Get keyboard matrix position for a key */
    protected int[] getKeyPosition(int keyCode) {
        switch (keyCode) {
                // Row 0: 0-7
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

                // Row 1: 8, 9, -, =, \, [, ], ;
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

                // Row 2: ', `, ,, ., /, DEAD, A, B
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
            case KeyEvent.VK_A:
                return new int[] {2, 6};
            case KeyEvent.VK_B:
                return new int[] {2, 7};

                // Row 3: C-J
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

                // Row 4: K-R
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

                // Row 5: S-Z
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

                // Row 6: Modifiers + F1-F3
            case KeyEvent.VK_SHIFT:
                return new int[] {6, 0};
            case KeyEvent.VK_CONTROL:
                return new int[] {6, 1};
            case KeyEvent.VK_ALT:
                return new int[] {6, 2};
            case KeyEvent.VK_CAPS_LOCK:
                return new int[] {6, 3};
            case KeyEvent.VK_F1:
                return new int[] {6, 5};
            case KeyEvent.VK_F2:
                return new int[] {6, 6};
            case KeyEvent.VK_F3:
                return new int[] {6, 7};

                // Row 7: F4-F5, special keys
            case KeyEvent.VK_F4:
                return new int[] {7, 0};
            case KeyEvent.VK_F5:
                return new int[] {7, 1};
            case KeyEvent.VK_ESCAPE:
                return new int[] {7, 2};
            case KeyEvent.VK_TAB:
                return new int[] {7, 3};
            case KeyEvent.VK_PAUSE:
                return new int[] {7, 4};
            case KeyEvent.VK_END:
                return new int[] {7, 4};
            case KeyEvent.VK_BACK_SPACE:
                return new int[] {7, 5};
            case KeyEvent.VK_F6:
                return new int[] {7, 6};
            case KeyEvent.VK_ENTER:
                return new int[] {7, 7};

                // Row 8: SPACE, cursor keys (directly mapped, NOT via joystick)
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

                // Numpad math keys (directions handled separately as joystick)
            case KeyEvent.VK_MULTIPLY:
                return new int[] {9, 0};
            case KeyEvent.VK_ADD:
                return new int[] {9, 1};
            case KeyEvent.VK_DIVIDE:
                return new int[] {9, 2};
            case KeyEvent.VK_SUBTRACT:
                return new int[] {10, 5};
            case KeyEvent.VK_DECIMAL:
                return new int[] {10, 7};

            default:
                return null;
        }
    }

    /** Select keyboard row */
    public void selectRow(int row) {
        selectedRow = row & 0x0F;
    }

    /** Read selected keyboard row */
    public int readRow() {
        if (selectedRow < 11) {
            return rows[selectedRow];
        }
        return 0xFF;
    }

    /** Read joystick 1 (PSG Port A) */
    public int readJoystick1() {
        return joystick1 | 0xC0;
    }

    /** Read joystick 2 */
    public int readJoystick2() {
        return joystick2 | 0xC0;
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    @Override
    protected void keyChanged(int col, int row, int oldValue, int newValue) {
        // Not used - we handle everything in processKey
    }
}
