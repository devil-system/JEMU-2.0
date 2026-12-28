/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps keyboard events to emulated key states for Apple IIe.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iie;

import java.awt.event.KeyEvent;

/**
 * Apple IIe Keyboard handler mit Numpad-Joystick Emulation.
 *
 * <p>Apple II keyboard is memory-mapped: - $C000: Read keyboard data (bit 7 = strobe, bits 0-6 =
 * ASCII) - $C010: Read/Write clears strobe (any access clears bit 7)
 *
 * <p>Cursor Keys auf dem Apple IIe: - Links: $08 (CTRL+H / Backspace) - Rechts: $15 (CTRL+U) -
 * Hoch: $0B (CTRL+K) - Runter: $0A (CTRL+J / Linefeed)
 *
 * <p>Joystick Emulation via Numpad (wenn NumLock AN): - Numpad 4/6: Links/Rechts - Numpad 8/2:
 * Hoch/Runter - Numpad 7/9/1/3: Diagonalen - Numpad 0: Button 0 - Numpad ./+: Button 1
 *
 * @author Markus
 */
public class AppleIIeKeyboard {

    // === KEYBOARD STATE ===
    private int keyData = 0x00; // Full key data including strobe (bit 7)
    private boolean keyDown = false; // Track if a key is currently held

    // Key repeat
    private boolean enableRepeat = true; // Apple IIe has auto-repeat
    private int repeatCounter = 0;
    private int repeatDelay = 30; // Frames before repeat starts
    private int repeatRate = 4; // Frames between repeats
    private int currentKey = -1;
    private boolean shiftHeld = false;
    private boolean ctrlHeld = false;

    // Open Apple / Closed Apple keys (active accent keys on IIe keyboard)
    private boolean openApple = false; // Left Alt or Numpad Enter
    private boolean closedApple = false; // Right Alt or Numpad +

    // === JOYSTICK EMULATION via Numpad ===
    private boolean joystickEnabled = true;
    private int joystickX = 128; // Center (0-255)
    private int joystickY = 128; // Center (0-255)
    private boolean button0 = false;
    private boolean button1 = false;

    // Numpad state tracking for smooth joystick movement
    private boolean numpad4 = false; // Left
    private boolean numpad6 = false; // Right
    private boolean numpad8 = false; // Up
    private boolean numpad2 = false; // Down

    // Joystick range constants
    private static final int JOY_MIN = 0;
    private static final int JOY_MAX = 255;
    private static final int JOY_CENTER = 128;

    public AppleIIeKeyboard() {
        reset();
    }

    public void reset() {
        keyData = 0x00;
        keyDown = false;
        repeatCounter = 0;
        currentKey = -1;
        shiftHeld = false;
        ctrlHeld = false;
        openApple = false;
        closedApple = false;
        resetJoystick();
    }

    private void resetJoystick() {
        joystickX = JOY_CENTER;
        joystickY = JOY_CENTER;
        button0 = false;
        button1 = false;
        numpad4 = numpad6 = numpad8 = numpad2 = false;
    }

    // ==================== KEY EVENT HANDLERS ====================

    /** Handle key press - convert to Apple II ASCII and set strobe. */
    public void keyPressed(int javaKey, boolean shift, boolean ctrl) {
        // === Modifier keys ===
        if (javaKey == KeyEvent.VK_SHIFT) {
            shiftHeld = true;
            return;
        }
        if (javaKey == KeyEvent.VK_CONTROL) {
            ctrlHeld = true;
            return;
        }

        // Open Apple (Left Alt)
        if (javaKey == KeyEvent.VK_ALT) {
            openApple = true;
            button0 = true; // Open Apple = Button 0
            return;
        }

        // Closed Apple (Right Alt / AltGr) - VK_ALT_GRAPH
        if (javaKey == KeyEvent.VK_ALT_GRAPH) {
            closedApple = true;
            button1 = true; // Closed Apple = Button 1
            return;
        }

        // === JOYSTICK auf Numpad ===
        if (joystickEnabled && isNumpadJoystickKey(javaKey)) {
            handleNumpadJoystick(javaKey, true);
            return; // Don't process as keyboard
        }

        // === Normal key processing ===
        int appleCode = convertToAppleASCII(javaKey, shift || shiftHeld, ctrl || ctrlHeld);

        if (appleCode >= 0) {
            if (!keyDown || currentKey != javaKey) {
                // Set key data WITH strobe (bit 7)
                keyData = (appleCode & 0x7F) | 0x80;
                keyDown = true;
                currentKey = javaKey;
                repeatCounter = 0;
            }
        }
    }

    /** Handle key release. */
    public void keyReleased(int javaKey) {
        // === Modifier keys ===
        if (javaKey == KeyEvent.VK_SHIFT) {
            shiftHeld = false;
            return;
        }
        if (javaKey == KeyEvent.VK_CONTROL) {
            ctrlHeld = false;
            return;
        }
        if (javaKey == KeyEvent.VK_ALT) {
            openApple = false;
            button0 = false;
            return;
        }
        if (javaKey == KeyEvent.VK_ALT_GRAPH) {
            closedApple = false;
            button1 = false;
            return;
        }

        // === Joystick release ===
        if (joystickEnabled && isNumpadJoystickKey(javaKey)) {
            handleNumpadJoystick(javaKey, false);
            return;
        }

        // === Normal key release ===
        if (javaKey == currentKey) {
            keyDown = false;
            currentKey = -1;
            repeatCounter = 0;
        }
    }

    /** Call every frame for key repeat. */
    public void update() {
        if (enableRepeat && keyDown && currentKey >= 0) {
            repeatCounter++;
            if (repeatCounter >= repeatDelay) {
                if ((repeatCounter - repeatDelay) % repeatRate == 0) {
                    // Re-set strobe for repeat
                    keyData |= 0x80;
                }
            }
        }
    }

    // ==================== JOYSTICK HANDLING ====================

    /** Check if key is a numpad joystick key. */
    private boolean isNumpadJoystickKey(int key) {
        switch (key) {
            case KeyEvent.VK_NUMPAD0:
            case KeyEvent.VK_NUMPAD1:
            case KeyEvent.VK_NUMPAD2:
            case KeyEvent.VK_NUMPAD3:
            case KeyEvent.VK_NUMPAD4:
            case KeyEvent.VK_NUMPAD5:
            case KeyEvent.VK_NUMPAD6:
            case KeyEvent.VK_NUMPAD7:
            case KeyEvent.VK_NUMPAD8:
            case KeyEvent.VK_NUMPAD9:
            case KeyEvent.VK_DECIMAL:
            case KeyEvent.VK_ADD:
                return true;
            default:
                return false;
        }
    }

    /** Handle numpad joystick input. */
    private void handleNumpadJoystick(int key, boolean pressed) {
        switch (key) {
                // === Cardinal directions ===
            case KeyEvent.VK_NUMPAD4: // Left
                numpad4 = pressed;
                break;
            case KeyEvent.VK_NUMPAD6: // Right
                numpad6 = pressed;
                break;
            case KeyEvent.VK_NUMPAD8: // Up
                numpad8 = pressed;
                break;
            case KeyEvent.VK_NUMPAD2: // Down
                numpad2 = pressed;
                break;

                // === Diagonals ===
            case KeyEvent.VK_NUMPAD7: // Up-Left
                numpad8 = pressed;
                numpad4 = pressed;
                break;
            case KeyEvent.VK_NUMPAD9: // Up-Right
                numpad8 = pressed;
                numpad6 = pressed;
                break;
            case KeyEvent.VK_NUMPAD1: // Down-Left
                numpad2 = pressed;
                numpad4 = pressed;
                break;
            case KeyEvent.VK_NUMPAD3: // Down-Right
                numpad2 = pressed;
                numpad6 = pressed;
                break;

                // === Center / Neutral ===
            case KeyEvent.VK_NUMPAD5:
                if (pressed) {
                    // Reset to center
                    numpad4 = numpad6 = numpad8 = numpad2 = false;
                }
                break;

                // === Buttons ===
            case KeyEvent.VK_NUMPAD0:
                button0 = pressed;
                break;
            case KeyEvent.VK_DECIMAL: // Numpad "."
            case KeyEvent.VK_ADD: // Numpad "+"
                button1 = pressed;
                break;
        }

        updateJoystickPosition();
    }

    /** Update joystick position based on keys held. */
    private void updateJoystickPosition() {
        // X-Axis
        if (numpad4 && !numpad6) {
            joystickX = JOY_MIN; // Full left
        } else if (numpad6 && !numpad4) {
            joystickX = JOY_MAX; // Full right
        } else {
            joystickX = JOY_CENTER; // Center
        }

        // Y-Axis
        if (numpad8 && !numpad2) {
            joystickY = JOY_MIN; // Full up
        } else if (numpad2 && !numpad8) {
            joystickY = JOY_MAX; // Full down
        } else {
            joystickY = JOY_CENTER; // Center
        }
    }

    // ==================== KEYBOARD CONVERSION ====================

    /** Convert Java KeyEvent to Apple II ASCII code. */
    private int convertToAppleASCII(int key, boolean shift, boolean ctrl) {

        // === Control key combinations (Ctrl+A = 0x01, Ctrl+Z = 0x1A) ===
        if (ctrl) {
            if (key >= KeyEvent.VK_A && key <= KeyEvent.VK_Z) {
                return key - KeyEvent.VK_A + 1;
            }
            switch (key) {
                case KeyEvent.VK_2:
                case KeyEvent.VK_SPACE:
                    return 0x00; // Ctrl+@ / NUL
                case KeyEvent.VK_6:
                    return 0x1E; // Ctrl+^
                case KeyEvent.VK_MINUS:
                    return 0x1F; // Ctrl+_
                case KeyEvent.VK_OPEN_BRACKET:
                    return 0x1B; // Ctrl+[ = ESC
                case KeyEvent.VK_BACK_SLASH:
                    return 0x1C; // Ctrl+\
                case KeyEvent.VK_CLOSE_BRACKET:
                    return 0x1D; // Ctrl+]
            }
        }

        // === Letters ===
        // Apple II: Uppercase by default, Shift for lowercase
        if (key >= KeyEvent.VK_A && key <= KeyEvent.VK_Z) {
            if (shift) {
                return key - KeyEvent.VK_A + 'a'; // Lowercase
            } else {
                return key - KeyEvent.VK_A + 'A'; // Uppercase (default)
            }
        }

        // === Digits ===
        if (key >= KeyEvent.VK_0 && key <= KeyEvent.VK_9) {
            if (!shift) {
                return '0' + (key - KeyEvent.VK_0);
            } else {
                // Shift+Digits = Symbols (US Layout)
                switch (key) {
                    case KeyEvent.VK_0:
                        return ')';
                    case KeyEvent.VK_1:
                        return '!';
                    case KeyEvent.VK_2:
                        return '@';
                    case KeyEvent.VK_3:
                        return '#';
                    case KeyEvent.VK_4:
                        return '$';
                    case KeyEvent.VK_5:
                        return '%';
                    case KeyEvent.VK_6:
                        return '^';
                    case KeyEvent.VK_7:
                        return '&';
                    case KeyEvent.VK_8:
                        return '*';
                    case KeyEvent.VK_9:
                        return '(';
                }
            }
        }

        // === Special keys ===
        switch (key) {
            case KeyEvent.VK_SPACE:
                return 0x20;
            case KeyEvent.VK_ENTER:
                return 0x0D;
            case KeyEvent.VK_ESCAPE:
                return 0x1B;
            case KeyEvent.VK_TAB:
                return 0x09;

                // === CURSOR KEYS ===
                // These are the standard Apple IIe cursor codes
            case KeyEvent.VK_LEFT:
                return 0x08; // Backspace/Left
            case KeyEvent.VK_RIGHT:
                return 0x15; // CTRL+U / Right
            case KeyEvent.VK_UP:
                return 0x0B; // CTRL+K / Up
            case KeyEvent.VK_DOWN:
                return 0x0A; // CTRL+J / Down (Linefeed)

                // Backspace = LEFT on Apple II (same code)
            case KeyEvent.VK_BACK_SPACE:
                return 0x08;

                // DELETE (Forward Delete) - not standard on Apple II
                // but some software uses DEL (0x7F)
            case KeyEvent.VK_DELETE:
                return 0x7F;

                // === Punctuation ===
            case KeyEvent.VK_COMMA:
                return shift ? '<' : ',';
            case KeyEvent.VK_PERIOD:
                return shift ? '>' : '.';
            case KeyEvent.VK_SLASH:
                return shift ? '?' : '/';
            case KeyEvent.VK_SEMICOLON:
                return shift ? ':' : ';';
            case KeyEvent.VK_QUOTE:
                return shift ? '"' : '\'';
            case KeyEvent.VK_OPEN_BRACKET:
                return shift ? '{' : '[';
            case KeyEvent.VK_CLOSE_BRACKET:
                return shift ? '}' : ']';
            case KeyEvent.VK_BACK_SLASH:
                return shift ? '|' : '\\';
            case KeyEvent.VK_MINUS:
                return shift ? '_' : '-';
            case KeyEvent.VK_EQUALS:
                return shift ? '+' : '=';
            case KeyEvent.VK_BACK_QUOTE:
                return shift ? '~' : '`';

                // === Function keys (some software uses these) ===
                // Map to control codes that some programs expect
            case KeyEvent.VK_F1:
                return 0x01; // Ctrl+A
            case KeyEvent.VK_F2:
                return 0x02; // Ctrl+B
                // etc.
        }

        return -1; // Unknown key - ignore
    }

    // ==================== MEMORY-MAPPED I/O =====================

    /**
     * Read keyboard data ($C000). Returns ASCII code with bit 7 = strobe. Does NOT clear strobe.
     */
    public int read() {
        return keyData;
    }

    /** Clear keyboard strobe ($C010). Only clears bit 7, keeps the key data. */
    public void clearStrobe() {
        keyData &= 0x7F;
    }

    /** Read and clear strobe ($C010). Returns data then clears strobe. */
    public int readAndClearStrobe() {
        int value = keyData;
        keyData &= 0x7F;
        return value;
    }

    // ==================== JOYSTICK GETTERS ====================

    /** Get joystick X position (0-255). Used for paddle 0 ($C064). */
    public int getJoystickX() {
        return joystickX;
    }

    /** Get joystick Y position (0-255). Used for paddle 1 ($C065). */
    public int getJoystickY() {
        return joystickY;
    }

    /** Get button 0 state. Used for $C061 (also Open Apple key). */
    public boolean getButton0() {
        return button0 || openApple;
    }

    /** Get button 1 state. Used for $C062 (also Closed Apple key). */
    public boolean getButton1() {
        return button1 || closedApple;
    }

    /** Get button 2 state (active accent for some games). Used for $C063. */
    public boolean getButton2() {
        return shiftHeld; // Some games use shift as button 2
    }

    // ==================== UTILITY METHODS ====================

    /**
     * Inject a key press programmatically (for AutoType/Paste).
     *
     * @param appleChar Apple II character code (0x00-0x7F)
     */
    public void injectKey(int appleChar) {
        keyData = (appleChar & 0x7F) | 0x80; // Set strobe
        keyDown = false;
        currentKey = -1;
    }

    /** Check if a key strobe is pending (not yet read/cleared). */
    public boolean isStrobePending() {
        return (keyData & 0x80) != 0;
    }

    /** Check if any key is currently held down. */
    public boolean isAnyKeyDown() {
        return keyDown;
    }

    // === State queries ===
    public boolean isShiftHeld() {
        return shiftHeld;
    }

    public boolean isCtrlHeld() {
        return ctrlHeld;
    }

    public boolean isOpenAppleHeld() {
        return openApple;
    }

    public boolean isClosedAppleHeld() {
        return closedApple;
    }

    // === Configuration ===
    public void setRepeatEnabled(boolean enabled) {
        this.enableRepeat = enabled;
    }

    public void setRepeatDelay(int frames) {
        this.repeatDelay = frames;
    }

    public void setRepeatRate(int frames) {
        this.repeatRate = frames;
    }

    public void setJoystickEnabled(boolean enabled) {
        this.joystickEnabled = enabled;
        if (!enabled) {
            resetJoystick();
        }
    }

    public boolean isJoystickEnabled() {
        return joystickEnabled;
    }
}
