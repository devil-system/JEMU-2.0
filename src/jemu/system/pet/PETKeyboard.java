/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps keyboard events to emulated key states for Commodore PET.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pet;

import java.awt.event.*;
import jemu.core.device.keyboard.*;

/**
 * PET 2001 Keyboard Handler - Graphics Keyboard Layout
 *
 * <p>Two modes: - COMFORT MODE (default): Symbols like !"#$ work as expected from PC keyboard -
 * AUTHENTIC MODE: Original PET behavior where SHIFT produces graphics characters
 *
 * <p>Toggle with F12
 */
public class PETKeyboard extends MatrixKeyboard {

    public enum KeyboardMode {
        COMFORT("Comfort (PC-like)"),
        AUTHENTIC("Authentic (Original PET)");

        private final String displayName;

        KeyboardMode(String displayName) {
            this.displayName = displayName;
        }

        public String getDisplayName() {
            return displayName;
        }
    }

    private PETIO io;
    private int[] keyrows = new int[10];
    private boolean leftShiftPressed = false;
    private boolean rightShiftPressed = false;
    private boolean shiftSuppressed = false;
    private boolean shiftForced = false;

    // Default: Comfort Mode (PC-like behavior)
    private KeyboardMode mode = KeyboardMode.COMFORT;
    private Runnable modeChangeListener;

    private static final boolean DEBUG = false;

    // ==================== Constructor ====================
    public PETKeyboard() {
        super("PET Keyboard", 10, 8);
        reset();
    }

    public void setIO(PETIO io) {
        this.io = io;
    }

    @Override
    public void reset() {
        super.reset();
        for (int i = 0; i < 10; i++) {
            keyrows[i] = 0xFF;
        }
        leftShiftPressed = false;
        rightShiftPressed = false;
        shiftSuppressed = false;
        shiftForced = false;
        syncKeyboard();
    }

    // ==================== Mode Management ====================
    public KeyboardMode getMode() {
        return mode;
    }

    public void setMode(KeyboardMode mode) {
        this.mode = mode;
        if (modeChangeListener != null) {
            modeChangeListener.run();
        }
        System.out.println("Keyboard mode: " + mode.getDisplayName());
    }

    public void toggleMode() {
        setMode(mode == KeyboardMode.COMFORT ? KeyboardMode.AUTHENTIC : KeyboardMode.COMFORT);
    }

    public void setModeChangeListener(Runnable listener) {
        this.modeChangeListener = listener;
    }

    public boolean isComfortMode() {
        return mode == KeyboardMode.COMFORT;
    }

    // ==================== Keyboard Sync ====================
    public void sync() {
        // Called at VBLANK
    }

    private void syncKeyboard() {
        if (io != null) {
            io.setKeyrows(keyrows);
        }
    }

    private void pressKey(int row, int col) {
        if (row >= 0 && row < 10 && col >= 0 && col < 8) {
            keyrows[row] &= ~(1 << col);
            if (DEBUG) {
                System.out.println("  -> Matrix press row=" + row + " col=" + col);
            }
            syncKeyboard();
        }
    }

    private void releaseKey(int row, int col) {
        if (row >= 0 && row < 10 && col >= 0 && col < 8) {
            keyrows[row] |= (1 << col);
            syncKeyboard();
        }
    }

    private void suppressShift() {
        if (mode == KeyboardMode.COMFORT && (leftShiftPressed || rightShiftPressed)) {
            keyrows[8] |= (1 << 0);
            keyrows[8] |= (1 << 5);
            shiftSuppressed = true;
            if (DEBUG) {
                System.out.println("  -> Shift suppressed");
            }
            syncKeyboard();
        }
    }

    private void restoreShift() {
        if (shiftSuppressed) {
            if (leftShiftPressed) {
                keyrows[8] &= ~(1 << 0);
            }
            if (rightShiftPressed) {
                keyrows[8] &= ~(1 << 5);
            }
            shiftSuppressed = false;
            if (DEBUG) {
                System.out.println("  -> Shift restored");
            }
            syncKeyboard();
        }
    }

    private void forceShift() {
        keyrows[8] &= ~(1 << 0);
        shiftForced = true;
        syncKeyboard();
    }

    private void releaseForceShift() {
        if (shiftForced) {
            if (!leftShiftPressed) {
                keyrows[8] |= (1 << 0);
            }
            if (!rightShiftPressed) {
                keyrows[8] |= (1 << 5);
            }
            shiftForced = false;
            syncKeyboard();
        }
    }

    // ==================== MatrixKeyboard Interface ====================
    @Override
    protected void keyChanged(int col, int row, int oldValue, int newValue) {
        // Not used
    }

    @Override
    public void keyPressed(int keyCode, int keyLocation) {
        if (DEBUG) {
            System.out.println(
                    "keyPressed: code="
                            + keyCode
                            + " shift="
                            + (leftShiftPressed || rightShiftPressed)
                            + " mode="
                            + mode);
        }

        // F12 toggles keyboard mode
        if (keyCode == KeyEvent.VK_F12) {
            toggleMode();
            return;
        }

        // Handle SHIFT keys
        if (keyCode == KeyEvent.VK_SHIFT) {
            if (keyLocation == KeyEvent.KEY_LOCATION_LEFT) {
                leftShiftPressed = true;
                if (!shiftSuppressed) {
                    keyrows[8] &= ~(1 << 0);
                    syncKeyboard();
                }
            } else {
                rightShiftPressed = true;
                if (!shiftSuppressed) {
                    keyrows[8] &= ~(1 << 5);
                    syncKeyboard();
                }
            }
            return;
        }

        // Handle special keys
        if (handleSpecialKey(keyCode, true)) {
            return;
        }

        // Handle letters
        if (keyCode >= KeyEvent.VK_A && keyCode <= KeyEvent.VK_Z) {
            int[] pos = getLetterPosition(keyCode);
            if (pos != null) {
                pressKey(pos[0], pos[1]);
            }
            return;
        }

        // Handle numbers with Comfort Mode logic
        if (keyCode >= KeyEvent.VK_0
                && keyCode <= KeyEvent.VK_9
                && keyLocation != KeyEvent.KEY_LOCATION_NUMPAD) {

            boolean shiftHeld = leftShiftPressed || rightShiftPressed;

            if (mode == KeyboardMode.COMFORT && shiftHeld) {
                suppressShift();
                int[] pos = getShiftedNumberSymbol(keyCode - KeyEvent.VK_0);
                if (pos != null) {
                    pressKey(pos[0], pos[1]);
                }
            } else {
                int[] pos = getNumberPosition(keyCode - KeyEvent.VK_0);
                if (pos != null) {
                    pressKey(pos[0], pos[1]);
                }
            }
            return;
        }

        // Handle punctuation/symbol keys
        if (handlePunctuationKey(keyCode, true)) {
            return;
        }

        // Numpad
        if (keyLocation == KeyEvent.KEY_LOCATION_NUMPAD) {
            handleNumpad(keyCode, true);
        }
    }

    @Override
    public void keyReleased(int keyCode, int keyLocation) {
        if (keyCode == KeyEvent.VK_F12) {
            return;
        }

        // Handle SHIFT keys
        if (keyCode == KeyEvent.VK_SHIFT) {
            if (keyLocation == KeyEvent.KEY_LOCATION_LEFT) {
                leftShiftPressed = false;
                if (!shiftForced) {
                    keyrows[8] |= (1 << 0);
                }
                syncKeyboard();
            } else {
                rightShiftPressed = false;
                if (!shiftForced) {
                    keyrows[8] |= (1 << 5);
                }
                syncKeyboard();
            }
            shiftSuppressed = false;
            return;
        }

        restoreShift();

        // Handle special keys
        if (handleSpecialKey(keyCode, false)) {
            return;
        }

        // Handle letters
        if (keyCode >= KeyEvent.VK_A && keyCode <= KeyEvent.VK_Z) {
            int[] pos = getLetterPosition(keyCode);
            if (pos != null) {
                releaseKey(pos[0], pos[1]);
            }
            return;
        }

        // Handle numbers
        if (keyCode >= KeyEvent.VK_0
                && keyCode <= KeyEvent.VK_9
                && keyLocation != KeyEvent.KEY_LOCATION_NUMPAD) {

            int[] pos = getNumberPosition(keyCode - KeyEvent.VK_0);
            if (pos != null) {
                releaseKey(pos[0], pos[1]);
            }
            pos = getShiftedNumberSymbol(keyCode - KeyEvent.VK_0);
            if (pos != null) {
                releaseKey(pos[0], pos[1]);
            }
            return;
        }

        // Handle punctuation/symbol keys
        if (handlePunctuationKey(keyCode, false)) {
            return;
        }

        // Numpad
        if (keyLocation == KeyEvent.KEY_LOCATION_NUMPAD) {
            handleNumpad(keyCode, false);
        }

        releaseForceShift();
    }

    /** Handle typed character for direct symbol input */
    public void keyTyped(char c) {
        if (DEBUG) {
            System.out.println("keyTyped: '" + c + "' (" + (int) c + ")");
        }

        if (mode == KeyboardMode.COMFORT) {
            handleTypedCharacter(c);
        }
    }

    // ==================== Typed Character Handler ====================
    boolean needsSuppressShift = false;

    private void handleTypedCharacter(char c) {
        int row = -1, col = -1;
        needsSuppressShift = false;
        switch (c) {
                // Shifted number symbols (PC keyboard)
            case '!':
                row = 0;
                col = 0;
                needsSuppressShift = true;
                break;
            case '"':
                row = 1;
                col = 0;
                needsSuppressShift = true;
                break;
            case '#':
                row = 0;
                col = 1;
                needsSuppressShift = true;
                break;
            case '$':
                row = 1;
                col = 1;
                needsSuppressShift = true;
                break;
            case '%':
                row = 0;
                col = 2;
                needsSuppressShift = true;
                break;
            case '&':
                row = 0;
                col = 3;
                needsSuppressShift = true;
                break;
            case '\'':
                row = 1;
                col = 2;
                needsSuppressShift = true;
                break;
            case '(':
                row = 0;
                col = 4;
                needsSuppressShift = true;
                break;
            case ')':
                row = 1;
                col = 4;
                needsSuppressShift = true;
                break;

                // Math operators
            case '*':
                row = 5;
                col = 7;
                break;
            case '+':
                row = 7;
                col = 7;
                break;
            case '-':
                row = 8;
                col = 7;
                break;
            case '/':
                row = 3;
                col = 7;
                break;
            case '=':
                row = 9;
                col = 7;
                break;

                // Punctuation
            case '.':
                row = 9;
                col = 6;
                break;
            case ',':
                row = 7;
                col = 3;
                break;
            case ':':
                row = 5;
                col = 4;
                break;
            case ';':
                row = 6;
                col = 4;
                break;
            case '?':
                row = 7;
                col = 4;
                break;

                // Brackets and special
            case '@':
                row = 8;
                col = 1;
                break;
            case '[':
                row = 9;
                col = 1;
                break;
            case ']':
                row = 8;
                col = 2;
                break;
            case '\\':
                row = 1;
                col = 3;
                break;
            case '^':
                row = 2;
                col = 5;
                break;
            case '<':
                row = 9;
                col = 3;
                break;
            case '>':
                row = 8;
                col = 4;
                break;
            case '_':
                row = 0;
                col = 5;
                break; // Left arrow on PET

                // German keyboard support
            case 'ä':
            case 'Ä':
                row = 9;
                col = 1;
                break; // -> [
            case 'ö':
            case 'Ö':
                row = 6;
                col = 4;
                break; // -> ;
            case 'ü':
            case 'Ü':
                row = 8;
                col = 2;
                break; // -> ]
            case 'ß':
                row = 7;
                col = 4;
                break; // -> ?
            case '§':
                row = 0;
                col = 1;
                break; // -> #
            case '´':
            case '`':
                row = 1;
                col = 2;
                break; // -> '
            case '°':
                row = 2;
                col = 5;
                break; // -> ^
            case '€':
                row = 1;
                col = 1;
                break; // -> $
            case 'µ':
                row = 5;
                col = 7;
                break; // -> *

            default:
                return;
        }

        if (row >= 0) {
            if (needsSuppressShift) {
                suppressShift();
            }

            final int r = row, c2 = col;
            pressKey(r, c2);

            new Thread(
                            () -> {
                                try {
                                    Thread.sleep(30);
                                } catch (InterruptedException ignored) {
                                }
                                releaseKey(r, c2);
                                if (needsSuppressShift) {
                                    restoreShift();
                                }
                            })
                    .start();
        }
    }

    // ==================== Special Key Handling ====================
    private boolean handleSpecialKey(int keyCode, boolean press) {
        int row = -1, col = -1;
        boolean needsShift = false;

        switch (keyCode) {
            case KeyEvent.VK_ESCAPE:
                row = 9;
                col = 4;
                break;
            case KeyEvent.VK_BACK_SPACE:
            case KeyEvent.VK_DELETE:
                row = 1;
                col = 7;
                break;
            case KeyEvent.VK_ENTER:
                row = 6;
                col = 5;
                break;
            case KeyEvent.VK_HOME:
                row = 0;
                col = 6;
                break;
            case KeyEvent.VK_SPACE:
                row = 9;
                col = 2;
                break;
            case KeyEvent.VK_TAB:
                row = 9;
                col = 0;
                break;

            case KeyEvent.VK_DOWN:
                row = 1;
                col = 6;
                break;
            case KeyEvent.VK_UP:
                row = 1;
                col = 6;
                needsShift = true;
                break;
            case KeyEvent.VK_RIGHT:
                row = 0;
                col = 7;
                break;
            case KeyEvent.VK_LEFT:
                row = 0;
                col = 7;
                needsShift = true;
                break;

            case KeyEvent.VK_INSERT:
                row = 1;
                col = 7;
                needsShift = true;
                break;

            case KeyEvent.VK_F1:
                row = 0;
                col = 5;
                break;
            case KeyEvent.VK_F2:
                row = 2;
                col = 5;
                break;
            case KeyEvent.VK_F3:
                row = 9;
                col = 0;
                break;
            case KeyEvent.VK_F4:
                row = 0;
                col = 6;
                needsShift = true;
                break;

            default:
                return false;
        }

        if (press) {
            if (needsShift) {
                forceShift();
            }
            pressKey(row, col);
        } else {
            releaseKey(row, col);
            if (needsShift) {
                releaseForceShift();
            }
        }
        return true;
    }

    // ==================== Punctuation Key Handling ====================
    private boolean handlePunctuationKey(int keyCode, boolean press) {
        int row = -1, col = -1;
        boolean shiftHeld = leftShiftPressed || rightShiftPressed;

        switch (keyCode) {
                // Period / >
            case KeyEvent.VK_PERIOD:
                if (mode == KeyboardMode.COMFORT && shiftHeld) {
                    suppressShift();
                    row = 8;
                    col = 4; // >
                } else {
                    row = 9;
                    col = 6; // .
                }
                break;

                // Comma / <
            case KeyEvent.VK_COMMA:
                if (mode == KeyboardMode.COMFORT && shiftHeld) {
                    suppressShift();
                    row = 9;
                    col = 3; // <
                } else {
                    row = 7;
                    col = 3; // ,
                }
                break;

                // Semicolon / Colon
            case KeyEvent.VK_SEMICOLON:
                if (mode == KeyboardMode.COMFORT && shiftHeld) {
                    suppressShift();
                    row = 5;
                    col = 4; // :
                } else {
                    row = 6;
                    col = 4; // ;
                }
                break;

                // Slash / ?
            case KeyEvent.VK_SLASH:
                if (mode == KeyboardMode.COMFORT && shiftHeld) {
                    suppressShift();
                    row = 7;
                    col = 4; // ?
                } else {
                    row = 3;
                    col = 7; // /
                }
                break;

                // Quote / "
            case KeyEvent.VK_QUOTE:
                if (mode == KeyboardMode.COMFORT && shiftHeld) {
                    suppressShift();
                    row = 1;
                    col = 0; // "
                } else {
                    row = 1;
                    col = 2; // '
                }
                break;

                // Minus / Underscore
            case KeyEvent.VK_MINUS:
                if (mode == KeyboardMode.COMFORT && shiftHeld) {
                    suppressShift();
                    row = 0;
                    col = 5; // _ (left arrow)
                } else {
                    row = 8;
                    col = 7; // -
                }
                break;

                // Equals / Plus
            case KeyEvent.VK_EQUALS:
                if (mode == KeyboardMode.COMFORT && shiftHeld) {
                    suppressShift();
                    row = 7;
                    col = 7; // +
                } else {
                    row = 9;
                    col = 7; // =
                }
                break;

                // Backslash
            case KeyEvent.VK_BACK_SLASH:
                row = 1;
                col = 3;
                break;

                // Open bracket [
            case KeyEvent.VK_OPEN_BRACKET:
                row = 9;
                col = 1;
                break;

                // Close bracket ]
            case KeyEvent.VK_CLOSE_BRACKET:
                row = 8;
                col = 2;
                break;

                // Backquote/Tilde `
            case KeyEvent.VK_BACK_QUOTE:
                if (mode == KeyboardMode.COMFORT && shiftHeld) {
                    suppressShift();
                    row = 2;
                    col = 5; // ^ (up arrow)
                } else {
                    row = 1;
                    col = 2; // '
                }
                break;

            default:
                return false;
        }

        if (row >= 0) {
            if (press) {
                pressKey(row, col);
            } else {
                releaseKey(row, col);
                restoreShift();
            }
            return true;
        }

        return false;
    }

    // ==================== Position Lookup ====================
    private int[] getLetterPosition(int keyCode) {
        switch (keyCode) {
            case KeyEvent.VK_A:
                return new int[] {4, 0};
            case KeyEvent.VK_B:
                return new int[] {6, 2};
            case KeyEvent.VK_C:
                return new int[] {6, 1};
            case KeyEvent.VK_D:
                return new int[] {4, 1};
            case KeyEvent.VK_E:
                return new int[] {2, 1};
            case KeyEvent.VK_F:
                return new int[] {5, 1};
            case KeyEvent.VK_G:
                return new int[] {4, 2};
            case KeyEvent.VK_H:
                return new int[] {5, 2};
            case KeyEvent.VK_I:
                return new int[] {3, 3};
            case KeyEvent.VK_J:
                return new int[] {4, 3};
            case KeyEvent.VK_K:
                return new int[] {5, 3};
            case KeyEvent.VK_L:
                return new int[] {4, 4};
            case KeyEvent.VK_M:
                return new int[] {6, 3};
            case KeyEvent.VK_N:
                return new int[] {7, 2};
            case KeyEvent.VK_O:
                return new int[] {2, 4};
            case KeyEvent.VK_P:
                return new int[] {3, 4};
            case KeyEvent.VK_Q:
                return new int[] {2, 0};
            case KeyEvent.VK_R:
                return new int[] {3, 1};
            case KeyEvent.VK_S:
                return new int[] {5, 0};
            case KeyEvent.VK_T:
                return new int[] {2, 2};
            case KeyEvent.VK_U:
                return new int[] {2, 3};
            case KeyEvent.VK_V:
                return new int[] {7, 1};
            case KeyEvent.VK_W:
                return new int[] {3, 0};
            case KeyEvent.VK_X:
                return new int[] {7, 0};
            case KeyEvent.VK_Y:
                return new int[] {3, 2};
            case KeyEvent.VK_Z:
                return new int[] {6, 0};
        }
        return null;
    }

    private int[] getNumberPosition(int num) {
        switch (num) {
            case 0:
                return new int[] {8, 6};
            case 1:
                return new int[] {6, 6};
            case 2:
                return new int[] {7, 6};
            case 3:
                return new int[] {6, 7};
            case 4:
                return new int[] {4, 6};
            case 5:
                return new int[] {5, 6};
            case 6:
                return new int[] {4, 7};
            case 7:
                return new int[] {2, 6};
            case 8:
                return new int[] {3, 6};
            case 9:
                return new int[] {2, 7};
        }
        return null;
    }

    private int[] getShiftedNumberSymbol(int num) {
        switch (num) {
            case 1:
                return new int[] {0, 0}; // !
            case 2:
                return new int[] {1, 0}; // "
            case 3:
                return new int[] {0, 1}; // #
            case 4:
                return new int[] {1, 1}; // $
            case 5:
                return new int[] {0, 2}; // %
            case 6:
                return new int[] {0, 3}; // &
            case 7:
                return new int[] {1, 2}; // '
            case 8:
                return new int[] {0, 4}; // (
            case 9:
                return new int[] {1, 4}; // )
            case 0:
                return new int[] {9, 7}; // = (for Shift+0)
        }
        return null;
    }

    private void handleNumpad(int keyCode, boolean press) {
        int row = -1, col = -1;
        switch (keyCode) {
            case KeyEvent.VK_NUMPAD0:
                row = 8;
                col = 6;
                break;
            case KeyEvent.VK_NUMPAD1:
                row = 6;
                col = 6;
                break;
            case KeyEvent.VK_NUMPAD2:
                row = 7;
                col = 6;
                break;
            case KeyEvent.VK_NUMPAD3:
                row = 6;
                col = 7;
                break;
            case KeyEvent.VK_NUMPAD4:
                row = 4;
                col = 6;
                break;
            case KeyEvent.VK_NUMPAD5:
                row = 5;
                col = 6;
                break;
            case KeyEvent.VK_NUMPAD6:
                row = 4;
                col = 7;
                break;
            case KeyEvent.VK_NUMPAD7:
                row = 2;
                col = 6;
                break;
            case KeyEvent.VK_NUMPAD8:
                row = 3;
                col = 6;
                break;
            case KeyEvent.VK_NUMPAD9:
                row = 2;
                col = 7;
                break;
            case KeyEvent.VK_ADD:
                row = 7;
                col = 7;
                break;
            case KeyEvent.VK_SUBTRACT:
                row = 8;
                col = 7;
                break;
            case KeyEvent.VK_MULTIPLY:
                row = 5;
                col = 7;
                break;
            case KeyEvent.VK_DIVIDE:
                row = 3;
                col = 7;
                break;
            case KeyEvent.VK_DECIMAL:
                row = 9;
                col = 6;
                break;
            case KeyEvent.VK_ENTER:
                row = 6;
                col = 5;
                break;
            default:
                return;
        }
        if (press) {
            pressKey(row, col);
        } else {
            releaseKey(row, col);
        }
    }

    // ==================== Utility ====================
    public void typeString(String text) {
        for (char c : text.toCharArray()) {
            int row = -1, col = -1;

            if (c >= 'A' && c <= 'Z') {
                int[] pos = getLetterPosition(KeyEvent.VK_A + (c - 'A'));
                if (pos != null) {
                    row = pos[0];
                    col = pos[1];
                }
            } else if (c >= 'a' && c <= 'z') {
                int[] pos = getLetterPosition(KeyEvent.VK_A + (c - 'a'));
                if (pos != null) {
                    row = pos[0];
                    col = pos[1];
                }
            } else if (c >= '0' && c <= '9') {
                int[] pos = getNumberPosition(c - '0');
                if (pos != null) {
                    row = pos[0];
                    col = pos[1];
                }
            } else {
                switch (c) {
                    case ' ':
                        row = 9;
                        col = 2;
                        break;
                    case '\n':
                    case '\r':
                        row = 6;
                        col = 5;
                        break;
                    case '.':
                        row = 9;
                        col = 6;
                        break;
                    case ',':
                        row = 7;
                        col = 3;
                        break;
                    case ':':
                        row = 5;
                        col = 4;
                        break;
                    case ';':
                        row = 6;
                        col = 4;
                        break;
                    case '?':
                        row = 7;
                        col = 4;
                        break;
                    case '!':
                        row = 0;
                        col = 0;
                        break;
                    case '"':
                        row = 1;
                        col = 0;
                        break;
                    case '#':
                        row = 0;
                        col = 1;
                        break;
                    case '$':
                        row = 1;
                        col = 1;
                        break;
                    case '%':
                        row = 0;
                        col = 2;
                        break;
                    case '&':
                        row = 0;
                        col = 3;
                        break;
                    case '\'':
                        row = 1;
                        col = 2;
                        break;
                    case '(':
                        row = 0;
                        col = 4;
                        break;
                    case ')':
                        row = 1;
                        col = 4;
                        break;
                    case '*':
                        row = 5;
                        col = 7;
                        break;
                    case '+':
                        row = 7;
                        col = 7;
                        break;
                    case '-':
                        row = 8;
                        col = 7;
                        break;
                    case '/':
                        row = 3;
                        col = 7;
                        break;
                    case '=':
                        row = 9;
                        col = 7;
                        break;
                    case '<':
                        row = 9;
                        col = 3;
                        break;
                    case '>':
                        row = 8;
                        col = 4;
                        break;
                    case '@':
                        row = 8;
                        col = 1;
                        break;
                    case '[':
                        row = 9;
                        col = 1;
                        break;
                    case ']':
                        row = 8;
                        col = 2;
                        break;
                    case '\\':
                        row = 1;
                        col = 3;
                        break;
                    case '^':
                        row = 2;
                        col = 5;
                        break;
                }
            }

            if (row >= 0) {
                pressKey(row, col);
                try {
                    Thread.sleep(50);
                } catch (InterruptedException ignored) {
                }
                releaseKey(row, col);
                try {
                    Thread.sleep(50);
                } catch (InterruptedException ignored) {
                }
            }
        }
    }

    public String getDebugInfo() {
        StringBuilder sb = new StringBuilder();
        sb.append("Keyboard Mode: ").append(mode.getDisplayName()).append("\n");
        sb.append("Left Shift: ").append(leftShiftPressed).append("\n");
        sb.append("Right Shift: ").append(rightShiftPressed).append("\n");
        sb.append("Shift Suppressed: ").append(shiftSuppressed).append("\n");
        sb.append("Shift Forced: ").append(shiftForced).append("\n");
        sb.append("Matrix:\n");
        for (int i = 0; i < 10; i++) {
            sb.append("  Row ").append(i).append(": ");
            sb.append(
                    String.format("%8s", Integer.toBinaryString(keyrows[i] & 0xFF))
                            .replace(' ', '0'));
            sb.append("\n");
        }
        return sb.toString();
    }
}
