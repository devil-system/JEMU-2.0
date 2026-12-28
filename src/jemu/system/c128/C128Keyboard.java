/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      C128 Keyboard — standalone (does not extend C64 Keyboard).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c128;

import java.awt.event.KeyEvent;
import jemu.core.device.keyboard.MatrixKeyboard;

/**
 * C128 Keyboard — standalone (does not extend C64 Keyboard).
 *
 * <p>Contains the full C64 8×8 keyboard matrix plus C128-specific keys (HELP, ESC, CAPS LOCK, 40/80
 * DISPLAY, etc.).
 *
 * <p>The keyboard is an 8×8 matrix scanned via CIA1: - Port A (output): Column selection + Joystick
 * 2 - Port B (input): Row data + Joystick 1
 *
 * <p>C64/C128 Keyboard Matrix: Col 0 Col 1 Col 2 Col 3 Col 4 Col 5 Col 6 Col 7 Row 0: DEL RETURN
 * CRS→ F7 F1 F3 F5 CRS↓ Row 1: 3 W A 4 Z S E LSHFT Row 2: 5 R D 6 C F T X Row 3: 7 Y G 8 B H U V
 * Row 4: 9 I J 0 M K O N Row 5: + P L - . : @ , Row 6: £ * ; HOME RSHFT = ↑ / Row 7: 1 ← CTRL 2
 * SPACE C= Q STOP
 */
public class C128Keyboard extends MatrixKeyboard {

    // ================================================================
    //  Constants
    // ================================================================

    /** Auto-shift flag for keys that need shift automatically. */
    protected static final int AUTO_SHIFT = 1024;

    // C128-specific virtual key codes (above normal VK range)
    public static final int KEY_HELP = 0x1000;
    public static final int KEY_CAPS = 0x1001;
    public static final int KEY_4080 = 0x1002;
    public static final int KEY_RESTORE = 0x1003;
    public static final int KEY_RUNSTOP = 0x1004;
    public static final int KEY_ESC = 0x1005;

    // ================================================================
    //  Matrix state
    // ================================================================

    /** 8 rows of the keyboard matrix; bit = 0 means key pressed. */
    protected int[] bytes = new int[8];

    /** CIA1 Port A output latch (column select). */
    protected int rows = 0xFF;

    /** CIA1 Port B output latch (reverse scan). */
    protected int reverseRows = 0xFF;

    // ================================================================
    //  Joystick
    // ================================================================
    protected C128Joystick joystick;

    // ================================================================
    //  Shift / auto-shift tracking
    // ================================================================
    protected int keyShift = 0;
    protected boolean shiftPressed = false;
    protected boolean ctrlPressed = false;

    // ================================================================
    //  Key table: [keyCode] → { row, col, flags }
    // ================================================================
    protected int[][] keytable = new int[1024][3];

    /**
     * Default key mapping definition. Each entry: { hostKeyCode, matrixRow, matrixCol, flags }.
     * Based on a US/English keyboard layout.
     */
    protected static final int[][] KEYTABLE_DEF = {
        // Letters A–Z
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

        // Numbers 0–9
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

        // Punctuation — US keyboard layout
        {',', 5, 7, 0},
        {'.', 5, 4, 0},
        {'/', 6, 7, 0},
        {';', 5, 5, 0},
        {'\'', 6, 2, 0},
        {'[', 5, 6, 0},
        {']', 6, 1, 0},
        {'\\', 6, 5, 0},
        {'`', 7, 1, 0},
        {'-', 5, 0, 0},
        {'=', 5, 3, 0},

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
        {KeyEvent.VK_TAB, 7, 2, 0},

        // Cursor keys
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

        // C128-specific keys
        {KeyEvent.VK_ESCAPE, 7, 7, 0}, // ESC → RUN/STOP position
        {KeyEvent.VK_CONTROL, 7, 5, 0}, // CTRL
        {KeyEvent.VK_CAPS_LOCK, 6, 4, 0}, // CAPS LOCK
        {KeyEvent.VK_PAUSE, 0, 0, 0}, // RESTORE → Pause
    };

    // ================================================================
    //  Constructor
    // ================================================================

    public C128Keyboard() {
        super("C128 Keyboard", 8, 10);

        // Initialise bytes array (all keys released)
        for (int i = 0; i < bytes.length; i++) bytes[i] = 0xFF;

        // Initialise keytable with -1 (no mapping)
        for (int i = 0; i < keytable.length; i++) {
            keytable[i][0] = -1;
            keytable[i][1] = -1;
            keytable[i][2] = 0;
        }

        // Load key mappings
        for (int[] def : KEYTABLE_DEF) {
            int key = def[0];
            if (key >= 0 && key < keytable.length) {
                keytable[key][0] = def[1]; // row
                keytable[key][1] = def[2]; // col
                keytable[key][2] = def[3]; // flags
            }
        }

        reset();
    }

    // ================================================================
    //  Joystick
    // ================================================================

    public void setJoystick(C128Joystick joy) {
        this.joystick = joy;
    }

    public C128Joystick getJoystick() {
        return joystick;
    }

    // ================================================================
    //  MatrixKeyboard callback
    // ================================================================

    @Override
    protected void keyChanged(int col, int row, int oldValue, int newValue) {
        if (oldValue == 0) {
            if (newValue != 0) bytes[row] &= ~(1 << col);
        } else if (newValue == 0) {
            bytes[row] |= (1 << col);
        }
    }

    // ================================================================
    //  Key press / release entry points
    // ================================================================

    @Override
    public void keyPressed(int keyCode, int keyLocation) {
        if (keyCode == KeyEvent.VK_SHIFT) shiftPressed = true;
        if (keyCode == KeyEvent.VK_CONTROL) ctrlPressed = true;

        if (joystick != null) joystick.keyPressed(keyCode, keyLocation);
        if (isJoystickKey(keyCode, keyLocation)) return;

        handleKeyPress(keyCode, keyLocation);
    }

    @Override
    public void keyReleased(int keyCode, int keyLocation) {
        if (keyCode == KeyEvent.VK_SHIFT) shiftPressed = false;
        if (keyCode == KeyEvent.VK_CONTROL) ctrlPressed = false;

        if (joystick != null) joystick.keyReleased(keyCode, keyLocation);
        if (isJoystickKey(keyCode, keyLocation)) return;

        handleKeyRelease(keyCode, keyLocation);
    }

    // ================================================================
    //  Key handling (with C128-specific filtering)
    // ================================================================

    protected void handleKeyPress(int key, int location) {
        // F7 (40/80 toggle) is handled directly by C128D → ignore here
        if (key == KeyEvent.VK_F7) return;

        if (key < 0 || key >= keytable.length) return;

        int maprow = keytable[key][0];
        int mapcol = keytable[key][1];
        int flags = keytable[key][2];
        if (maprow == -1 || mapcol == -1) return;

        // Auto-shift
        if ((flags & AUTO_SHIFT) != 0) {
            keyShift++;
            if (keyShift == 1) pressKey(1, 7);
        } else if (key == KeyEvent.VK_SHIFT) {
            keyShift++;
        }

        pressKey(maprow, mapcol);
    }

    protected void handleKeyRelease(int key, int location) {
        if (key == KeyEvent.VK_F7) return;

        if (key < 0 || key >= keytable.length) return;

        int maprow = keytable[key][0];
        int mapcol = keytable[key][1];
        int flags = keytable[key][2];
        if (maprow == -1 || mapcol == -1) return;

        // Auto-shift
        if ((flags & AUTO_SHIFT) != 0) {
            keyShift--;
            if (keyShift == 0) releaseKey(1, 7);
        } else if (key == KeyEvent.VK_SHIFT) {
            keyShift--;
            if (keyShift > 0) return; // auto-shift still active
        }

        releaseKey(maprow, mapcol);
    }

    // ================================================================
    //  Joystick-key detection
    // ================================================================

    protected boolean isJoystickKey(int keyCode, int keyLocation) {
        if (joystick == null) return false;
        for (int port = 0; port < 2; port++) {
            if (!joystick.isEnabled(port)) continue;
            int[][] joyMap = joystick.getKeyMap();
            for (int i = 0; i < 5; i++) {
                if (keyCode == joyMap[port][i]) {
                    if (keyCode == KeyEvent.VK_CONTROL && port == C128Joystick.PORT_1) {
                        if (keyLocation == KeyEvent.KEY_LOCATION_RIGHT) return true;
                        continue;
                    }
                    return true;
                }
            }
            if (port == C128Joystick.PORT_2 && keyCode == joystick.getAltFire()) return true;
        }
        return false;
    }

    // ================================================================
    //  CIA1 port interface
    // ================================================================

    /** CIA1 Port A write (column selection) / Port B write (reverse scan). */
    public void writePort(int port, int value) {
        if ((port & 1) == 0) rows = value;
        else reverseRows = value;
    }

    /** CIA1 Port B keyboard row read. */
    public int readPort(int port) {
        return readColumnsForRowMask(rows);
    }

    /**
     * Read CIA1 Port B rows for the given Port A column-select mask.
     *
     * <p>CIA1 Port A selects keyboard columns (active low), CIA1 Port B returns row bits (active
     * low). Internally bytes[] is stored by row, so this method performs the hardware-direction
     * transpose explicitly.
     */
    public int readRowsForColumnMask(int columnMask) {
        int result = 0xFF;
        columnMask &= 0xFF;
        if (columnMask != 0xFF) {
            for (int col = 0; col < 8; col++) {
                if ((columnMask & (1 << col)) == 0) {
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

    /** Reverse-scan read (CIA1 Port A, keyboard contribution). */
    public int readPortAKeyboard() {
        return readRowsForColumnMask(reverseRows);
    }

    /** Read CIA1 Port A columns for the given Port B row-select mask. */
    public int readColumnsForRowMask(int rowMask) {
        int result = 0xFF;
        rowMask &= 0xFF;
        if (rowMask != 0xFF) {
            for (int row = 0; row < 8; row++) {
                if ((rowMask & (1 << row)) == 0) {
                    result &= bytes[row];
                }
            }
        }
        return result;
    }

    public boolean hasMultipleRowsPressedInColumn(int col) {
        if (col < 0 || col >= 8) return false;
        int count = 0;
        int mask = 1 << col;
        for (int row = 0; row < 8; row++) {
            if ((bytes[row] & mask) == 0 && ++count > 1) return true;
        }
        return false;
    }

    public boolean hasMultipleColumnsPressedInRow(int row) {
        if (row < 0 || row >= 8) return false;
        int v = (~bytes[row]) & 0xFF;
        return (v & (v - 1)) != 0;
    }

    /** Joystick 2 state for CIA1 Port A reading. */
    public int readPortA() {
        int result = 0xFF;
        if (joystick != null) result &= joystick.getState(C128Joystick.PORT_2);
        return result;
    }

    /** Joystick 1 state for CIA1 Port B reading. */
    public int getJoystick1State() {
        return joystick != null ? joystick.getState(C128Joystick.PORT_1) : 0xFF;
    }

    /** Joystick 2 state for CIA1 Port A reading. */
    public int getJoystick2State() {
        return joystick != null ? joystick.getState(C128Joystick.PORT_2) : 0xFF;
    }

    // ================================================================
    //  Direct matrix manipulation
    // ================================================================

    public void pressKey(int row, int col) {
        if (row >= 0 && row < 8 && col >= 0 && col < 8) bytes[row] &= ~(1 << col);
    }

    public void releaseKey(int row, int col) {
        if (row >= 0 && row < 8 && col >= 0 && col < 8) bytes[row] |= (1 << col);
    }

    public void pressShift() {
        bytes[1] &= ~(1 << 7);
    }

    public void releaseShift() {
        bytes[1] |= (1 << 7);
    }

    // ================================================================
    //  Programmatic typing
    // ================================================================

    /**
     * Type a single character programmatically.
     *
     * @return true if the character was recognised.
     */
    public boolean typeChar(char c) {
        int row = -1, col = -1;
        boolean shift = false;

        if (c >= 'A' && c <= 'Z') {
            shift = true;
            c = (char) (c + 32);
        }

        if (c >= 'a' && c <= 'z') {
            int[] rc = letterRowCol(c);
            if (rc != null) {
                row = rc[0];
                col = rc[1];
            }
        } else if (c >= '0' && c <= '9') {
            int[] rc = digitRowCol(c);
            if (rc != null) {
                row = rc[0];
                col = rc[1];
            }
        } else {
            int[] rc = symbolRowCol(c);
            if (rc != null) {
                row = rc[0];
                col = rc[1];
                shift = rc[2] != 0;
            }
        }

        if (row >= 0) {
            if (shift) pressShift();
            pressKey(row, col);
            return true;
        }
        return false;
    }

    /** Release a typed character. */
    public void releaseTypedChar(char c) {
        int row = -1, col = -1;
        boolean shift = false;

        if (c >= 'A' && c <= 'Z') {
            shift = true;
            c = (char) (c + 32);
        }

        if (c >= 'a' && c <= 'z') {
            int[] rc = letterRowCol(c);
            if (rc != null) {
                row = rc[0];
                col = rc[1];
            }
        } else if (c >= '0' && c <= '9') {
            int[] rc = digitRowCol(c);
            if (rc != null) {
                row = rc[0];
                col = rc[1];
            }
        } else {
            int[] rc = symbolRowCol(c);
            if (rc != null) {
                row = rc[0];
                col = rc[1];
                shift = rc[2] != 0;
            }
        }

        if (row >= 0) {
            releaseKey(row, col);
            if (shift) releaseShift();
        }
    }

    public void releaseAllTypedKeys() {
        for (int i = 0; i < 8; i++) bytes[i] = 0xFF;
        keyShift = 0;
    }

    // ================================================================
    //  Lookup helpers for typeChar / releaseTypedChar
    // ================================================================

    private int[] letterRowCol(char c) {
        switch (c) {
            case 'a':
                return new int[] {1, 2};
            case 'b':
                return new int[] {3, 4};
            case 'c':
                return new int[] {2, 4};
            case 'd':
                return new int[] {2, 2};
            case 'e':
                return new int[] {1, 6};
            case 'f':
                return new int[] {2, 5};
            case 'g':
                return new int[] {3, 2};
            case 'h':
                return new int[] {3, 5};
            case 'i':
                return new int[] {4, 1};
            case 'j':
                return new int[] {4, 2};
            case 'k':
                return new int[] {4, 5};
            case 'l':
                return new int[] {5, 2};
            case 'm':
                return new int[] {4, 4};
            case 'n':
                return new int[] {4, 7};
            case 'o':
                return new int[] {4, 6};
            case 'p':
                return new int[] {5, 1};
            case 'q':
                return new int[] {7, 6};
            case 'r':
                return new int[] {2, 1};
            case 's':
                return new int[] {1, 5};
            case 't':
                return new int[] {2, 6};
            case 'u':
                return new int[] {3, 6};
            case 'v':
                return new int[] {3, 7};
            case 'w':
                return new int[] {1, 1};
            case 'x':
                return new int[] {2, 7};
            case 'y':
                return new int[] {3, 1};
            case 'z':
                return new int[] {1, 4};
            default:
                return null;
        }
    }

    private int[] digitRowCol(char c) {
        switch (c) {
            case '0':
                return new int[] {4, 3};
            case '1':
                return new int[] {7, 0};
            case '2':
                return new int[] {7, 3};
            case '3':
                return new int[] {1, 0};
            case '4':
                return new int[] {1, 3};
            case '5':
                return new int[] {2, 0};
            case '6':
                return new int[] {2, 3};
            case '7':
                return new int[] {3, 0};
            case '8':
                return new int[] {3, 3};
            case '9':
                return new int[] {4, 0};
            default:
                return null;
        }
    }

    /** Returns {row, col, shiftFlag}. */
    private int[] symbolRowCol(char c) {
        switch (c) {
            case ' ':
                return new int[] {7, 4, 0};
            case '\n':
            case '\r':
                return new int[] {0, 1, 0};
            case '*':
                return new int[] {6, 1, 0};
            case '+':
                return new int[] {5, 0, 0};
            case '-':
                return new int[] {5, 3, 0};
            case '/':
                return new int[] {6, 7, 0};
            case '.':
                return new int[] {5, 4, 0};
            case ',':
                return new int[] {5, 7, 0};
            case ':':
                return new int[] {5, 5, 0};
            case ';':
                return new int[] {6, 2, 0};
            case '=':
                return new int[] {6, 5, 0};
            case '@':
                return new int[] {5, 6, 0};
            case '"':
                return new int[] {7, 3, 1};
            case '!':
                return new int[] {7, 0, 1};
            case '#':
                return new int[] {1, 0, 1};
            case '$':
                return new int[] {1, 3, 1};
            case '%':
                return new int[] {2, 0, 1};
            case '&':
                return new int[] {2, 3, 1};
            case '\'':
                return new int[] {3, 0, 1};
            case '(':
                return new int[] {3, 3, 1};
            case ')':
                return new int[] {4, 0, 1};
            case '<':
                return new int[] {5, 7, 1};
            case '>':
                return new int[] {5, 4, 1};
            case '?':
                return new int[] {6, 7, 1};
            case '[':
                return new int[] {5, 5, 1};
            case ']':
                return new int[] {6, 2, 1};
            default:
                return null;
        }
    }

    // ================================================================
    //  Reset
    // ================================================================

    @Override
    public void reset() {
        super.reset();
        for (int i = 0; i < bytes.length; i++) bytes[i] = 0xFF;
        rows = 0xFF;
        reverseRows = 0xFF;
        shiftPressed = false;
        ctrlPressed = false;
        keyShift = 0;
        if (joystick != null) joystick.reset();
    }
}
