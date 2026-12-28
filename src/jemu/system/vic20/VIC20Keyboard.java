/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      VIC-20 Keyboard - Direct implementation for VIA #2.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.vic20;

import java.awt.event.KeyEvent;

/**
 * VIC-20 Keyboard - Direct implementation for VIA #2.
 *
 * <p>VIC-20 Keyboard Matrix (8x8): Col 0 Col 1 Col 2 Col 3 Col 4 Col 5 Col 6 Col 7 Row 0: 1 3 5 7 9
 * + £ DEL Row 1: ? W R Y I P * RETURN Row 2: CTRL A D G J L ; CRSR-R Row 3: STOP LSHFT X V N , /
 * CRSR-D Row 4: SPACE Z C B M . RSHFT F1 Row 5: C= S F H K : = F3 Row 6: Q E T U O @ ? F5 Row 7: 2
 * 4 6 8 0 - HOME F7
 *
 * <p>Connection: VIA #2 Port B = Column Select (active low) VIA #2 Port A = Row Read (active low)
 *
 * <p>Joystick port mapping: VIA #1 Port A bit 2 = Up (active low) VIA #1 Port A bit 3 = Down
 * (active low) VIA #1 Port A bit 4 = Left (active low) VIA #1 Port A bit 5 = Fire (active low) VIA
 * #2 Port B bit 7 = Right (active low) ? shared with keyboard column select!
 */
public class VIC20Keyboard {

    // VicKey constants - encoded as (row << 4) | col
    private static final int KEY_1 = 0x00, KEY_3 = 0x10, KEY_5 = 0x20, KEY_7 = 0x30;
    private static final int KEY_9 = 0x40, KEY_PLUS = 0x50, KEY_POUND = 0x60, KEY_DEL = 0x70;
    private static final int KEY_ARROW_LEFT = 0x01, KEY_W = 0x11, KEY_R = 0x21, KEY_Y = 0x31;
    private static final int KEY_I = 0x41, KEY_P = 0x51, KEY_ASTERISK = 0x61, KEY_RETURN = 0x71;
    private static final int KEY_CTRL = 0x02, KEY_A = 0x12, KEY_D = 0x22, KEY_G = 0x32;
    private static final int KEY_J = 0x42,
            KEY_L = 0x52,
            KEY_SEMICOLON = 0x62,
            KEY_CURSOR_RIGHT = 0x72;
    private static final int KEY_RUNSTOP = 0x03, KEY_LSHIFT = 0x13, KEY_X = 0x23, KEY_V = 0x33;
    private static final int KEY_N = 0x43,
            KEY_COMMA = 0x53,
            KEY_SLASH = 0x63,
            KEY_CURSOR_DOWN = 0x73;
    private static final int KEY_SPACE = 0x04, KEY_Z = 0x14, KEY_C = 0x24, KEY_B = 0x34;
    private static final int KEY_M = 0x44, KEY_PERIOD = 0x54, KEY_RSHIFT = 0x64, KEY_F1 = 0x74;
    private static final int KEY_COMMODORE = 0x05, KEY_S = 0x15, KEY_F = 0x25, KEY_H = 0x35;
    private static final int KEY_K = 0x45, KEY_COLON = 0x55, KEY_EQUALS = 0x65, KEY_F3 = 0x75;
    private static final int KEY_Q = 0x06, KEY_E = 0x16, KEY_T = 0x26, KEY_U = 0x36;
    private static final int KEY_O = 0x46, KEY_AT = 0x56, KEY_ARROW_UP = 0x66, KEY_F5 = 0x76;
    private static final int KEY_2 = 0x07, KEY_4 = 0x17, KEY_6 = 0x27, KEY_8 = 0x37;
    private static final int KEY_0 = 0x47, KEY_MINUS = 0x57, KEY_HOME = 0x67, KEY_F7 = 0x77;

    // Flags
    private static final int AUTO_SHIFT = 1024;
    private static final int LOC_LEFT = 2;
    private static final int LOC_RIGHT = 3;

    // Joystick bits on VIA #1 Port A (active low)
    private static final int STICK_UP = 0x04;
    private static final int STICK_DOWN = 0x08;
    private static final int STICK_LEFT = 0x10;
    private static final int STICK_FIRE = 0x20;

    // Joystick Right on VIA #2 Port B bit 7 (active low)
    private static final int STICK_RIGHT_VIA2 = 0x80;

    // Matrix state: keyrow[row] = column bits, keycol[col] = row bits
    private int[] keyrow = new int[8];
    private int[] keycol = new int[8];

    // Key mapping table: [javaKeyCode][0]=row, [1]=col, [2]=flags
    private int[][] keytable = new int[512][3];

    // Column select from VIA #2 Port B
    private int columnSelect = 0xFF;

    // Joystick state - VIA #1 bits (up/down/left/fire)
    private int joystickVia1 = 0xFF;

    // Joystick right state - VIA #2 Port B bit 7
    private boolean joystickRight = false;

    private boolean joystickEnabled = true;

    // RESTORE key state
    private boolean restorePressed = false;

    // Shift tracking for auto-shift
    private int shiftCount = 0;

    // Key mapping definition
    private static final int[][] KEY_MAP_DEF = {
        // Letters
        {KeyEvent.VK_A, KEY_A, 0},
        {KeyEvent.VK_B, KEY_B, 0},
        {KeyEvent.VK_C, KEY_C, 0},
        {KeyEvent.VK_D, KEY_D, 0},
        {KeyEvent.VK_E, KEY_E, 0},
        {KeyEvent.VK_F, KEY_F, 0},
        {KeyEvent.VK_G, KEY_G, 0},
        {KeyEvent.VK_H, KEY_H, 0},
        {KeyEvent.VK_I, KEY_I, 0},
        {KeyEvent.VK_J, KEY_J, 0},
        {KeyEvent.VK_K, KEY_K, 0},
        {KeyEvent.VK_L, KEY_L, 0},
        {KeyEvent.VK_M, KEY_M, 0},
        {KeyEvent.VK_N, KEY_N, 0},
        {KeyEvent.VK_O, KEY_O, 0},
        {KeyEvent.VK_P, KEY_P, 0},
        {KeyEvent.VK_Q, KEY_Q, 0},
        {KeyEvent.VK_R, KEY_R, 0},
        {KeyEvent.VK_S, KEY_S, 0},
        {KeyEvent.VK_T, KEY_T, 0},
        {KeyEvent.VK_U, KEY_U, 0},
        {KeyEvent.VK_V, KEY_V, 0},
        {KeyEvent.VK_W, KEY_W, 0},
        {KeyEvent.VK_X, KEY_X, 0},
        {KeyEvent.VK_Y, KEY_Y, 0},
        {KeyEvent.VK_Z, KEY_Z, 0},

        // Digits
        {KeyEvent.VK_0, KEY_0, 0},
        {KeyEvent.VK_1, KEY_1, 0},
        {KeyEvent.VK_2, KEY_2, 0},
        {KeyEvent.VK_3, KEY_3, 0},
        {KeyEvent.VK_4, KEY_4, 0},
        {KeyEvent.VK_5, KEY_5, 0},
        {KeyEvent.VK_6, KEY_6, 0},
        {KeyEvent.VK_7, KEY_7, 0},
        {KeyEvent.VK_8, KEY_8, 0},
        {KeyEvent.VK_9, KEY_9, 0},

        // Special keys
        {KeyEvent.VK_ENTER, KEY_RETURN, 0},
        {KeyEvent.VK_SPACE, KEY_SPACE, 0},
        {KeyEvent.VK_COMMA, KEY_COMMA, 0},
        {KeyEvent.VK_PERIOD, KEY_PERIOD, 0},
        {KeyEvent.VK_EQUALS, KEY_EQUALS, 0},
        {KeyEvent.VK_SEMICOLON, KEY_SEMICOLON, 0},
        {KeyEvent.VK_QUOTE, KEY_COLON, 0},
        {KeyEvent.VK_MINUS, KEY_MINUS, 0},
        {KeyEvent.VK_BACK_QUOTE, KEY_ARROW_LEFT, 0},
        {KeyEvent.VK_BACK_SLASH, KEY_ARROW_UP, 0},
        {KeyEvent.VK_SLASH, KEY_SLASH, 0},
        {KeyEvent.VK_DELETE, KEY_DEL, 0},
        {KeyEvent.VK_BACK_SPACE, KEY_DEL, 0},

        // Modifier keys
        {KeyEvent.VK_SHIFT, KEY_LSHIFT, LOC_LEFT},
        {KeyEvent.VK_SHIFT, KEY_RSHIFT, LOC_RIGHT},
        {KeyEvent.VK_ESCAPE, KEY_RUNSTOP, 0},
        {KeyEvent.VK_CONTROL, KEY_CTRL, 0},
        {KeyEvent.VK_TAB, KEY_COMMODORE, 0},
        {KeyEvent.VK_ALT, KEY_COMMODORE, 0},

        // Cursor keys
        {KeyEvent.VK_DOWN, KEY_CURSOR_DOWN, 0},
        {KeyEvent.VK_UP, KEY_CURSOR_DOWN, AUTO_SHIFT},
        {KeyEvent.VK_RIGHT, KEY_CURSOR_RIGHT, 0},
        {KeyEvent.VK_LEFT, KEY_CURSOR_RIGHT, AUTO_SHIFT},

        // Function keys
        {KeyEvent.VK_F1, KEY_F1, 0},
        {KeyEvent.VK_F2, KEY_F1, AUTO_SHIFT},
        {KeyEvent.VK_F3, KEY_F3, 0},
        {KeyEvent.VK_F4, KEY_F3, AUTO_SHIFT},
        {KeyEvent.VK_F5, KEY_F5, 0},
        {KeyEvent.VK_F6, KEY_F5, AUTO_SHIFT},
        {KeyEvent.VK_F7, KEY_F7, 0},
        {KeyEvent.VK_F8, KEY_F7, AUTO_SHIFT},

        // Other
        {KeyEvent.VK_HOME, KEY_HOME, 0},
        {KeyEvent.VK_INSERT, KEY_DEL, AUTO_SHIFT},

        // Numpad (as keyboard keys, not joystick)
        {KeyEvent.VK_ADD, KEY_PLUS, 0},
        {KeyEvent.VK_SUBTRACT, KEY_MINUS, 0},
        {KeyEvent.VK_MULTIPLY, KEY_ASTERISK, 0},
        {KeyEvent.VK_DIVIDE, KEY_SLASH, 0},
        {KeyEvent.VK_DECIMAL, KEY_PERIOD, 0},
    };

    public VIC20Keyboard() {
        // Initialize keytable
        for (int i = 0; i < keytable.length; i++) {
            keytable[i][0] = -1;
            keytable[i][1] = -1;
            keytable[i][2] = 0;
        }

        // Load mappings
        for (int[] mapping : KEY_MAP_DEF) {
            int key = mapping[0];
            int vicKey = mapping[1];
            int flags = mapping[2];

            if (key < keytable.length) {
                keytable[key][0] = vicKey >> 4; // row
                keytable[key][1] = vicKey & 0x0F; // col
                keytable[key][2] = flags;
            }
        }

        reset();
    }

    public void reset() {
        shiftCount = 0;
        joystickVia1 = 0xFF;
        joystickRight = false;
        restorePressed = false;
        columnSelect = 0xFF;

        for (int i = 0; i < 8; i++) {
            keyrow[i] = 0xFF;
            keycol[i] = 0xFF;
        }
    }

    /** Handle key press. */
    public void keyPressed(int keyCode, int location) {
        // RESTORE key
        if (keyCode == KeyEvent.VK_PAGE_UP) {
            restorePressed = true;
            return;
        }

        // Joystick
        if (joystickEnabled && handleJoystickPress(keyCode)) {
            return;
        }

        // Matrix key
        if (keyCode < keytable.length && keytable[keyCode][0] != -1) {
            int flags = keytable[keyCode][2];

            // Shift key with location
            if (keyCode == KeyEvent.VK_SHIFT) {
                if (location == KeyEvent.KEY_LOCATION_RIGHT) {
                    pressKey(KEY_RSHIFT >> 4, KEY_RSHIFT & 0x0F);
                } else {
                    pressKey(KEY_LSHIFT >> 4, KEY_LSHIFT & 0x0F);
                }
                shiftCount++;
                return;
            }

            // Auto-shift
            if ((flags & AUTO_SHIFT) != 0) {
                shiftCount++;
                if (shiftCount == 1) {
                    pressKey(KEY_LSHIFT >> 4, KEY_LSHIFT & 0x0F);
                }
            }

            // Press key
            pressKey(keytable[keyCode][0], keytable[keyCode][1]);
        }
    }

    /** Handle key release. */
    public void keyReleased(int keyCode, int location) {
        // RESTORE
        if (keyCode == KeyEvent.VK_PAGE_UP) {
            restorePressed = false;
            return;
        }

        // Joystick
        if (joystickEnabled && handleJoystickRelease(keyCode)) {
            return;
        }

        // Matrix key
        if (keyCode < keytable.length && keytable[keyCode][0] != -1) {
            int flags = keytable[keyCode][2];

            // Shift key
            if (keyCode == KeyEvent.VK_SHIFT) {
                if (location == KeyEvent.KEY_LOCATION_RIGHT) {
                    releaseKey(KEY_RSHIFT >> 4, KEY_RSHIFT & 0x0F);
                } else {
                    releaseKey(KEY_LSHIFT >> 4, KEY_LSHIFT & 0x0F);
                }
                shiftCount--;
                if (shiftCount < 0) shiftCount = 0;
                return;
            }

            // Auto-shift
            if ((flags & AUTO_SHIFT) != 0) {
                shiftCount--;
                if (shiftCount == 0) {
                    releaseKey(KEY_LSHIFT >> 4, KEY_LSHIFT & 0x0F);
                }
                if (shiftCount < 0) shiftCount = 0;
            }

            // Release key
            releaseKey(keytable[keyCode][0], keytable[keyCode][1]);
        }
    }

    private void pressKey(int row, int col) {
        if (row >= 0 && row < 8 && col >= 0 && col < 8) {
            keyrow[row] &= ~(1 << col);
            keycol[col] &= ~(1 << row);
        }
    }

    private void releaseKey(int row, int col) {
        if (row >= 0 && row < 8 && col >= 0 && col < 8) {
            keyrow[row] |= (1 << col);
            keycol[col] |= (1 << row);
        }
    }

    private boolean handleJoystickPress(int keyCode) {
        switch (keyCode) {
            case KeyEvent.VK_NUMPAD8:
                joystickVia1 &= ~STICK_UP;
                return true;
            case KeyEvent.VK_NUMPAD2:
                joystickVia1 &= ~STICK_DOWN;
                return true;
            case KeyEvent.VK_NUMPAD4:
                joystickVia1 &= ~STICK_LEFT;
                return true;
            case KeyEvent.VK_NUMPAD6:
                joystickRight = true;
                return true;
            case KeyEvent.VK_NUMPAD0:
            case KeyEvent.VK_NUMPAD5:
                joystickVia1 &= ~STICK_FIRE;
                return true;
            default:
                return false;
        }
    }

    private boolean handleJoystickRelease(int keyCode) {
        switch (keyCode) {
            case KeyEvent.VK_NUMPAD8:
                joystickVia1 |= STICK_UP;
                return true;
            case KeyEvent.VK_NUMPAD2:
                joystickVia1 |= STICK_DOWN;
                return true;
            case KeyEvent.VK_NUMPAD4:
                joystickVia1 |= STICK_LEFT;
                return true;
            case KeyEvent.VK_NUMPAD6:
                joystickRight = false;
                return true;
            case KeyEvent.VK_NUMPAD0:
            case KeyEvent.VK_NUMPAD5:
                joystickVia1 |= STICK_FIRE;
                return true;
            default:
                return false;
        }
    }

    /** Set column select (from VIA #2 Port B write). */
    public void setColumnSelect(int value) {
        this.columnSelect = value;
    }

    /**
     * Read keyboard rows (for VIA #2 Port A read). Returns active-low row values for selected
     * columns.
     */
    public int readRows() {
        int result = 0xFF;

        // For each selected column (active low)
        for (int col = 0; col < 8; col++) {
            if ((columnSelect & (1 << col)) == 0) {
                result &= keycol[col];
            }
        }

        return result;
    }

    /**
     * Read VIA #2 Port B with joystick right applied. Joystick RIGHT is active-low on bit 7 of VIA
     * #2 Port B. This should be called when reading VIA #2 Port B to merge the joystick right
     * signal with the current port value.
     */
    public int applyJoystickRightToPortB(int portBValue) {
        if (joystickEnabled && joystickRight) {
            return portBValue & ~STICK_RIGHT_VIA2; // clear bit 7 = active
        }
        return portBValue;
    }

    /** Is joystick right currently pressed? */
    public boolean isJoystickRightPressed() {
        return joystickEnabled && joystickRight;
    }

    /**
     * Get joystick state for VIA #1 Port A (up/down/left/fire only). Bits: 2=up, 3=down, 4=left,
     * 5=fire (all active low). Bits 0,1,6,7 are not joystick and returned as 1 (inactive).
     */
    public int getJoystickState() {
        return joystickEnabled ? joystickVia1 : 0xFF;
    }

    /** Is RESTORE key pressed? */
    public boolean isRestorePressed() {
        return restorePressed;
    }

    /** Enable/disable joystick. */
    public void setJoystickEnabled(boolean enabled) {
        this.joystickEnabled = enabled;
        if (!enabled) {
            joystickVia1 = 0xFF;
            joystickRight = false;
        }
    }

    public boolean isJoystickEnabled() {
        return joystickEnabled;
    }
}
