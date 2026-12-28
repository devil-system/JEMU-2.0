/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      C64 Keyboard with Joystick Integration (English/US layout only).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c64;

import java.awt.event.*;
import jemu.core.device.keyboard.*;

/**
 * C64 Keyboard with Joystick Integration (English/US layout only).
 *
 * <p>The keyboard is an 8x8 matrix scanned via CIA1: - Port A (output): Column selection + Joystick
 * 1 - Port B (input): Row data + Joystick 2
 *
 * <p>C64 Keyboard Matrix: Col 0 Col 1 Col 2 Col 3 Col 4 Col 5 Col 6 Col 7 Row 0: DEL RETURN CRSR?
 * F7 F1 F3 F5 CRSR? Row 1: 3 W A 4 Z S E LSHFT Row 2: 5 R D 6 C F T X Row 3: 7 Y G 8 B H U V Row 4:
 * 9 I J 0 M K O N Row 5: + P L - . : @ , Row 6: £ * ; HOME RSHFT = ? / Row 7: 1 ? CTRL 2 SPACE C= Q
 * STOP
 */
public class Keyboard extends MatrixKeyboard {

    // Auto-shift flag for keys that need shift automatically
    protected static final int AUTO_SHIFT = 1024;

    // Key location modifier for right-side keys
    protected static final int KEY_RIGHT = 0x10000;

    protected int[] bytes = new int[8];
    protected int rows = 0xff;
    protected int reverseRows = 0xff;

    // Joystick reference
    protected Joystick joystick;

    // Track shift state for auto-shift handling
    protected int keyShift = 0;
    protected boolean shiftPressed = false;
    protected boolean ctrlPressed = false;

    // Key table: [keyCode][0]=row, [1]=col, [2]=flags (AUTO_SHIFT etc.)
    protected int[][] keytable = new int[1024][3];

    // The C64 key-table - key to map, then row + col + auto "shift" / flag
    // Based on JaC64 keytableDef - English/US layout
    protected static final int[][] KEYTABLE_DEF = {
        // Letters A-Z
        {'A', 1, 2, 0},
        {'B', 3, 4, 0},
        {'C', 2, 4, 0},
        {'D', 2, 2, 0},
        {'E', 1, 6, 0},
        {'F', 2, 5, 0},
        {'G', 3, 2, 0},
        {'H', 3, 5, 0},
        {'I', 4, 1, 0},
        {'J', 4, 2, 0},
        {'K', 4, 5, 0},
        {'L', 5, 2, 0},
        {'M', 4, 4, 0},
        {'N', 4, 7, 0},
        {'O', 4, 6, 0},
        {'P', 5, 1, 0},
        {'Q', 7, 6, 0},
        {'R', 2, 1, 0},
        {'S', 1, 5, 0},
        {'T', 2, 6, 0},
        {'U', 3, 6, 0},
        {'V', 3, 7, 0},
        {'W', 1, 1, 0},
        {'X', 2, 7, 0},
        {'Y', 3, 1, 0},
        {'Z', 1, 4, 0},

        // Numbers 0-9
        {'0', 4, 3, 0},
        {'1', 7, 0, 0},
        {'2', 7, 3, 0},
        {'3', 1, 0, 0},
        {'4', 1, 3, 0},
        {'5', 2, 0, 0},
        {'6', 2, 3, 0},
        {'7', 3, 0, 0},
        {'8', 3, 3, 0},
        {'9', 4, 0, 0},

        // Basic keys
        {'\n', 0, 1, 0},
        {KeyEvent.VK_ENTER, 0, 1, 0},
        {' ', 7, 4, 0},
        {'\r', 0, 1, 0},

        // Punctuation - US keyboard layout
        {',', 5, 7, 0},
        {'.', 5, 4, 0},
        {'/', 6, 7, 0},
        {';', 5, 5, 0}, // ; -> C64 : (colon)
        {'\'', 6, 2, 0}, // ' -> C64 ; (semicolon)
        {'[', 5, 6, 0}, // [ -> C64 @
        {']', 6, 1, 0}, // ] -> C64 *
        {'\\', 6, 5, 0}, // \ -> C64 =
        {'`', 7, 1, 0}, // ` -> C64 ? (left arrow)
        {'-', 5, 0, 0}, // - -> C64 +
        {'=', 5, 3, 0}, // = -> C64 -

        // VK codes for punctuation
        {KeyEvent.VK_COMMA, 5, 7, 0},
        {KeyEvent.VK_PERIOD, 5, 4, 0},
        {KeyEvent.VK_SLASH, 6, 7, 0},
        {KeyEvent.VK_SEMICOLON, 5, 5, 0},
        {KeyEvent.VK_QUOTE, 6, 2, 0},
        {KeyEvent.VK_OPEN_BRACKET, 5, 6, 0},
        {KeyEvent.VK_CLOSE_BRACKET, 6, 1, 0},
        {KeyEvent.VK_BACK_SLASH, 6, 5, 0},
        {KeyEvent.VK_BACK_QUOTE, 7, 1, 0},
        {KeyEvent.VK_MINUS, 5, 0, 0},
        {KeyEvent.VK_EQUALS, 5, 3, 0},

        // Numpad
        {KeyEvent.VK_SUBTRACT, 5, 3, 0},
        {KeyEvent.VK_DIVIDE, 6, 7, 0},
        {KeyEvent.VK_MULTIPLY, 6, 1, 0},
        {KeyEvent.VK_ADD, 5, 0, 0},
        {KeyEvent.VK_DECIMAL, 5, 4, 0},

        // Special characters with auto-shift
        {'?', 6, 7, AUTO_SHIFT},

        // Control keys
        {KeyEvent.VK_DELETE, 0, 0, 0},
        {KeyEvent.VK_BACK_SPACE, 0, 0, 0},
        {KeyEvent.VK_SHIFT, 1, 7, 0},
        {KeyEvent.VK_CAPS_LOCK, 6, 4, 0},
        {KeyEvent.VK_ESCAPE, 7, 7, 0},
        {KeyEvent.VK_CONTROL, 7, 5, 0},
        {KeyEvent.VK_TAB, 7, 2, 0},

        // Cursor keys (DOWN and RIGHT are direct, UP and LEFT need auto-shift)
        {KeyEvent.VK_DOWN, 0, 7, 0},
        {KeyEvent.VK_UP, 0, 7, AUTO_SHIFT},
        {KeyEvent.VK_RIGHT, 0, 2, 0},
        {KeyEvent.VK_LEFT, 0, 2, AUTO_SHIFT},

        // Function keys
        {KeyEvent.VK_F1, 0, 4, 0},
        {KeyEvent.VK_F2, 0, 4, AUTO_SHIFT},
        {KeyEvent.VK_F3, 0, 5, 0},
        {KeyEvent.VK_F4, 0, 5, AUTO_SHIFT},
        {KeyEvent.VK_F5, 0, 6, 0},
        {KeyEvent.VK_F6, 0, 6, AUTO_SHIFT},
        {KeyEvent.VK_F7, 0, 3, 0},
        {KeyEvent.VK_F8, 0, 3, AUTO_SHIFT},

        // Special keys
        {KeyEvent.VK_HOME, 6, 3, 0},
        {KeyEvent.VK_END, 6, 6, 0},
        {KeyEvent.VK_INSERT, 6, 0, 0},
    };

    public Keyboard() {
        super("C64 Keyboard", 8, 10);

        // Initialize bytes array
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = 0xff;
        }

        // Initialize keytable with -1 (no mapping)
        for (int i = 0; i < keytable.length; i++) {
            keytable[i][0] = -1;
            keytable[i][1] = -1;
            keytable[i][2] = 0;
        }

        // Load key mappings from definition table
        for (int i = 0; i < KEYTABLE_DEF.length; i++) {
            int key = KEYTABLE_DEF[i][0];
            if (key >= 0 && key < keytable.length) {
                keytable[key][0] = KEYTABLE_DEF[i][1]; // row
                keytable[key][1] = KEYTABLE_DEF[i][2]; // col
                keytable[key][2] = KEYTABLE_DEF[i][3]; // flags
            }
        }

        reset();
    }

    public void setJoystick(Joystick joy) {
        this.joystick = joy;
    }

    public Joystick getJoystick() {
        return joystick;
    }

    @Override
    protected void keyChanged(int col, int row, int oldValue, int newValue) {
        if (oldValue == 0) {
            if (newValue != 0) bytes[row] &= (0x01 << col) ^ 0xff;
        } else if (newValue == 0) bytes[row] |= (0x01 << col);
    }

    /** Checks if the given key code is currently mapped to an active joystick port. */
    protected boolean isJoystickKey(int keyCode, int keyLocation) {
        if (joystick == null) {
            return false;
        }

        for (int port = 0; port < 2; port++) {
            if (!joystick.isEnabled(port)) {
                continue;
            }

            int[][] joyKeyMap = joystick.getKeyMap();
            for (int i = 0; i < 5; i++) {
                if (keyCode == joyKeyMap[port][i]) {
                    if (keyCode == KeyEvent.VK_CONTROL && port == Joystick.PORT_1) {
                        if (keyLocation == KeyEvent.KEY_LOCATION_RIGHT) {
                            return true;
                        }
                        continue;
                    }
                    return true;
                }
            }

            if (port == Joystick.PORT_2 && keyCode == joystick.getAltFire()) {
                return true;
            }
        }

        return false;
    }

    @Override
    public void keyPressed(int keyCode, int keyLocation) {
        if (keyCode == KeyEvent.VK_SHIFT) {
            shiftPressed = true;
        } else if (keyCode == KeyEvent.VK_CONTROL) {
            ctrlPressed = true;
        }

        // Forward to joystick
        if (joystick != null) {
            joystick.keyPressed(keyCode, keyLocation);
        }

        // Skip keyboard handling if this is a joystick key
        if (isJoystickKey(keyCode, keyLocation)) {
            return;
        }

        // Handle key press
        handleKeyPress(keyCode, keyLocation);
    }

    @Override
    public void keyReleased(int keyCode, int keyLocation) {
        if (keyCode == KeyEvent.VK_SHIFT) {
            shiftPressed = false;
        } else if (keyCode == KeyEvent.VK_CONTROL) {
            ctrlPressed = false;
        }

        // Forward to joystick
        if (joystick != null) {
            joystick.keyReleased(keyCode, keyLocation);
        }

        // Skip keyboard handling if this is a joystick key
        if (isJoystickKey(keyCode, keyLocation)) {
            return;
        }

        // Handle key release
        handleKeyRelease(keyCode, keyLocation);
    }

    protected void handleKeyPress(int key, int location) {
        if (key < 0 || key >= keytable.length) {
            return;
        }

        int maprow = keytable[key][0];
        int mapcol = keytable[key][1];
        int flags = keytable[key][2];

        if (maprow == -1 || mapcol == -1) {
            return;
        }

        // Auto-shift handling
        if ((flags & AUTO_SHIFT) != 0) {
            keyShift++;
            if (keyShift == 1) {
                // Press shift automatically
                pressKey(1, 7);
            }
        } else if (key == KeyEvent.VK_SHIFT) {
            keyShift++;
        }

        // Press the key
        pressKey(maprow, mapcol);
    }

    protected void handleKeyRelease(int key, int location) {
        if (key < 0 || key >= keytable.length) {
            return;
        }

        int maprow = keytable[key][0];
        int mapcol = keytable[key][1];
        int flags = keytable[key][2];

        if (maprow == -1 || mapcol == -1) {
            return;
        }

        // Auto-shift handling
        if ((flags & AUTO_SHIFT) != 0) {
            keyShift--;
            if (keyShift == 0) {
                // Release shift automatically
                releaseKey(1, 7);
            }
        } else if (key == KeyEvent.VK_SHIFT) {
            keyShift--;
            if (keyShift > 0) {
                // Don't release shift if auto-shift is still active
                return;
            }
        }

        // Release the key
        releaseKey(maprow, mapcol);
    }

    /** CIA1 Port A write (column selection). */
    public void writePort(int port, int value) {
        if ((port & 1) == 0) {
            rows = value;
        } else {
            reverseRows = value;
        }
    }

    /** CIA1 Port B keyboard row read. Joystick lines are mixed in CIA1. */
    public int readPort(int port) {
        int result = 0xff;

        if (rows != 0xff) {
            for (int row = 0; row < 8; row++) {
                if ((rows & (1 << row)) == 0) {
                    result &= bytes[row];
                }
            }
        }

        return result;
    }

    public int readPortAKeyboard() {
        int result = 0xff;

        if (reverseRows != 0xff) {
            for (int col = 0; col < 8; col++) {
                if ((reverseRows & (1 << col)) == 0) {
                    for (int row = 0; row < 8; row++) {
                        if ((bytes[row] & (1 << col)) == 0) {
                            result &= ~(1 << row);
                        }
                    }
                }
            }
        }

        return result;
    }

    /** Returns Joystick 2 state for CIA1 Port A reading. */
    public int readPortA() {
        int result = 0xff;

        // Apply Joystick 2 state
        if (joystick != null) {
            result &= joystick.getState(Joystick.PORT_2);
        }

        return result;
    }

    /** Returns Joystick 1 state for CIA1 Port B reading. */
    public int getJoystick1State() {
        if (joystick != null) {
            return joystick.getState(Joystick.PORT_1);
        }
        return 0xff;
    }

    /** Returns Joystick 2 state for CIA1 Port A reading. */
    public int getJoystick2State() {
        if (joystick != null) {
            return joystick.getState(Joystick.PORT_2);
        }
        return 0xff;
    }

    public void pressKey(int row, int col) {
        if (row >= 0 && row < 8 && col >= 0 && col < 8) {
            bytes[row] &= ~(1 << col);
        }
    }

    public void releaseKey(int row, int col) {
        if (row >= 0 && row < 8 && col >= 0 && col < 8) {
            bytes[row] |= (1 << col);
        }
    }

    public void pressShift() {
        bytes[1] &= ~(1 << 7);
    }

    public void releaseShift() {
        bytes[1] |= (1 << 7);
    }

    /** Type a single character programmatically. Returns true if the character was recognized. */
    public boolean typeChar(char c) {
        int row = -1;
        int col = -1;
        boolean shift = false;

        // Handle uppercase letters
        if (c >= 'A' && c <= 'Z') {
            shift = true;
            c = (char) (c + 32);
        }

        // Letters
        if (c >= 'a' && c <= 'z') {
            switch (c) {
                case 'a':
                    row = 1;
                    col = 2;
                    break;
                case 'b':
                    row = 3;
                    col = 4;
                    break;
                case 'c':
                    row = 2;
                    col = 4;
                    break;
                case 'd':
                    row = 2;
                    col = 2;
                    break;
                case 'e':
                    row = 1;
                    col = 6;
                    break;
                case 'f':
                    row = 2;
                    col = 5;
                    break;
                case 'g':
                    row = 3;
                    col = 2;
                    break;
                case 'h':
                    row = 3;
                    col = 5;
                    break;
                case 'i':
                    row = 4;
                    col = 1;
                    break;
                case 'j':
                    row = 4;
                    col = 2;
                    break;
                case 'k':
                    row = 4;
                    col = 5;
                    break;
                case 'l':
                    row = 5;
                    col = 2;
                    break;
                case 'm':
                    row = 4;
                    col = 4;
                    break;
                case 'n':
                    row = 4;
                    col = 7;
                    break;
                case 'o':
                    row = 4;
                    col = 6;
                    break;
                case 'p':
                    row = 5;
                    col = 1;
                    break;
                case 'q':
                    row = 7;
                    col = 6;
                    break;
                case 'r':
                    row = 2;
                    col = 1;
                    break;
                case 's':
                    row = 1;
                    col = 5;
                    break;
                case 't':
                    row = 2;
                    col = 6;
                    break;
                case 'u':
                    row = 3;
                    col = 6;
                    break;
                case 'v':
                    row = 3;
                    col = 7;
                    break;
                case 'w':
                    row = 1;
                    col = 1;
                    break;
                case 'x':
                    row = 2;
                    col = 7;
                    break;
                case 'y':
                    row = 3;
                    col = 1;
                    break;
                case 'z':
                    row = 1;
                    col = 4;
                    break;
            }
        }
        // Numbers
        else if (c >= '0' && c <= '9') {
            switch (c) {
                case '0':
                    row = 4;
                    col = 3;
                    break;
                case '1':
                    row = 7;
                    col = 0;
                    break;
                case '2':
                    row = 7;
                    col = 3;
                    break;
                case '3':
                    row = 1;
                    col = 0;
                    break;
                case '4':
                    row = 1;
                    col = 3;
                    break;
                case '5':
                    row = 2;
                    col = 0;
                    break;
                case '6':
                    row = 2;
                    col = 3;
                    break;
                case '7':
                    row = 3;
                    col = 0;
                    break;
                case '8':
                    row = 3;
                    col = 3;
                    break;
                case '9':
                    row = 4;
                    col = 0;
                    break;
            }
        }
        // Special characters
        else {
            switch (c) {
                case ' ':
                    row = 7;
                    col = 4;
                    break;
                case '\n':
                case '\r':
                    row = 0;
                    col = 1;
                    break;
                case '*':
                    row = 6;
                    col = 1;
                    break;
                case '+':
                    row = 5;
                    col = 0;
                    break;
                case '-':
                    row = 5;
                    col = 3;
                    break;
                case '/':
                    row = 6;
                    col = 7;
                    break;
                case '.':
                    row = 5;
                    col = 4;
                    break;
                case ',':
                    row = 5;
                    col = 7;
                    break;
                case ':':
                    row = 5;
                    col = 5;
                    break;
                case ';':
                    row = 6;
                    col = 2;
                    break;
                case '=':
                    row = 6;
                    col = 5;
                    break;
                case '@':
                    row = 5;
                    col = 6;
                    break;
                case '"':
                    row = 7;
                    col = 3;
                    shift = true;
                    break;
                case '!':
                    row = 7;
                    col = 0;
                    shift = true;
                    break;
                case '#':
                    row = 1;
                    col = 0;
                    shift = true;
                    break;
                case '$':
                    row = 1;
                    col = 3;
                    shift = true;
                    break;
                case '%':
                    row = 2;
                    col = 0;
                    shift = true;
                    break;
                case '&':
                    row = 2;
                    col = 3;
                    shift = true;
                    break;
                case '\'':
                    row = 3;
                    col = 0;
                    shift = true;
                    break;
                case '(':
                    row = 3;
                    col = 3;
                    shift = true;
                    break;
                case ')':
                    row = 4;
                    col = 0;
                    shift = true;
                    break;
                case '<':
                    row = 5;
                    col = 7;
                    shift = true;
                    break;
                case '>':
                    row = 5;
                    col = 4;
                    shift = true;
                    break;
                case '?':
                    row = 6;
                    col = 7;
                    shift = true;
                    break;
                case '[':
                    row = 5;
                    col = 5;
                    shift = true;
                    break;
                case ']':
                    row = 6;
                    col = 2;
                    shift = true;
                    break;
                default:
                    return false;
            }
        }

        if (row >= 0) {
            if (shift) {
                pressShift();
            }
            pressKey(row, col);
            return true;
        }
        return false;
    }

    /** Release a typed character. */
    public void releaseTypedChar(char c) {
        int row = -1;
        int col = -1;
        boolean shift = false;

        if (c >= 'A' && c <= 'Z') {
            shift = true;
            c = (char) (c + 32);
        }

        if (c >= 'a' && c <= 'z') {
            switch (c) {
                case 'a':
                    row = 1;
                    col = 2;
                    break;
                case 'b':
                    row = 3;
                    col = 4;
                    break;
                case 'c':
                    row = 2;
                    col = 4;
                    break;
                case 'd':
                    row = 2;
                    col = 2;
                    break;
                case 'e':
                    row = 1;
                    col = 6;
                    break;
                case 'f':
                    row = 2;
                    col = 5;
                    break;
                case 'g':
                    row = 3;
                    col = 2;
                    break;
                case 'h':
                    row = 3;
                    col = 5;
                    break;
                case 'i':
                    row = 4;
                    col = 1;
                    break;
                case 'j':
                    row = 4;
                    col = 2;
                    break;
                case 'k':
                    row = 4;
                    col = 5;
                    break;
                case 'l':
                    row = 5;
                    col = 2;
                    break;
                case 'm':
                    row = 4;
                    col = 4;
                    break;
                case 'n':
                    row = 4;
                    col = 7;
                    break;
                case 'o':
                    row = 4;
                    col = 6;
                    break;
                case 'p':
                    row = 5;
                    col = 1;
                    break;
                case 'q':
                    row = 7;
                    col = 6;
                    break;
                case 'r':
                    row = 2;
                    col = 1;
                    break;
                case 's':
                    row = 1;
                    col = 5;
                    break;
                case 't':
                    row = 2;
                    col = 6;
                    break;
                case 'u':
                    row = 3;
                    col = 6;
                    break;
                case 'v':
                    row = 3;
                    col = 7;
                    break;
                case 'w':
                    row = 1;
                    col = 1;
                    break;
                case 'x':
                    row = 2;
                    col = 7;
                    break;
                case 'y':
                    row = 3;
                    col = 1;
                    break;
                case 'z':
                    row = 1;
                    col = 4;
                    break;
            }
        } else if (c >= '0' && c <= '9') {
            switch (c) {
                case '0':
                    row = 4;
                    col = 3;
                    break;
                case '1':
                    row = 7;
                    col = 0;
                    break;
                case '2':
                    row = 7;
                    col = 3;
                    break;
                case '3':
                    row = 1;
                    col = 0;
                    break;
                case '4':
                    row = 1;
                    col = 3;
                    break;
                case '5':
                    row = 2;
                    col = 0;
                    break;
                case '6':
                    row = 2;
                    col = 3;
                    break;
                case '7':
                    row = 3;
                    col = 0;
                    break;
                case '8':
                    row = 3;
                    col = 3;
                    break;
                case '9':
                    row = 4;
                    col = 0;
                    break;
            }
        } else {
            switch (c) {
                case ' ':
                    row = 7;
                    col = 4;
                    break;
                case '\n':
                case '\r':
                    row = 0;
                    col = 1;
                    break;
                case '*':
                    row = 6;
                    col = 1;
                    break;
                case '+':
                    row = 5;
                    col = 0;
                    break;
                case '-':
                    row = 5;
                    col = 3;
                    break;
                case '/':
                    row = 6;
                    col = 7;
                    break;
                case '.':
                    row = 5;
                    col = 4;
                    break;
                case ',':
                    row = 5;
                    col = 7;
                    break;
                case ':':
                    row = 5;
                    col = 5;
                    break;
                case ';':
                    row = 6;
                    col = 2;
                    break;
                case '=':
                    row = 6;
                    col = 5;
                    break;
                case '@':
                    row = 5;
                    col = 6;
                    break;
                case '"':
                    row = 7;
                    col = 3;
                    shift = true;
                    break;
                case '!':
                    row = 7;
                    col = 0;
                    shift = true;
                    break;
                case '#':
                    row = 1;
                    col = 0;
                    shift = true;
                    break;
                case '$':
                    row = 1;
                    col = 3;
                    shift = true;
                    break;
                case '%':
                    row = 2;
                    col = 0;
                    shift = true;
                    break;
                case '&':
                    row = 2;
                    col = 3;
                    shift = true;
                    break;
                case '\'':
                    row = 3;
                    col = 0;
                    shift = true;
                    break;
                case '(':
                    row = 3;
                    col = 3;
                    shift = true;
                    break;
                case ')':
                    row = 4;
                    col = 0;
                    shift = true;
                    break;
                case '<':
                    row = 5;
                    col = 7;
                    shift = true;
                    break;
                case '>':
                    row = 5;
                    col = 4;
                    shift = true;
                    break;
                case '?':
                    row = 6;
                    col = 7;
                    shift = true;
                    break;
                case '[':
                    row = 5;
                    col = 5;
                    shift = true;
                    break;
                case ']':
                    row = 6;
                    col = 2;
                    shift = true;
                    break;
            }
        }

        if (row >= 0) {
            releaseKey(row, col);
            if (shift) {
                releaseShift();
            }
        }
    }

    public void releaseAllTypedKeys() {
        for (int i = 0; i < 8; i++) {
            bytes[i] = 0xff;
        }
        keyShift = 0;
    }

    @Override
    public void reset() {
        super.reset();
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = 0xff;
        }
        rows = 0xff;
        reverseRows = 0xff;
        shiftPressed = false;
        ctrlPressed = false;
        keyShift = 0;

        if (joystick != null) {
            joystick.reset();
        }
    }
}
