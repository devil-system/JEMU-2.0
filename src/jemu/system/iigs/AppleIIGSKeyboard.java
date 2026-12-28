/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Apple IIGS Keyboard with ADB emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iigs;

import java.awt.event.KeyEvent;

/**
 * Apple IIGS Keyboard with ADB emulation.
 *
 * <p>The IIGS uses the Apple Desktop Bus (ADB) for keyboard and mouse input.
 */
public class AppleIIGSKeyboard {

    // Key state
    protected int lastKey = 0;
    protected boolean keyStrobe = false;
    protected boolean[] keyState = new boolean[256];

    // ADB state
    protected int adbStatus = 0;
    protected int adbData = 0;
    protected int adbCommand = 0;
    protected boolean adbDataReady = false;

    // Mouse state
    protected int mouseX = 0;
    protected int mouseY = 0;
    protected boolean mouseButton = false;
    protected int mouseData = 0;

    // Buttons (Open Apple, Closed Apple, etc.)
    protected boolean button0 = false; // Open Apple / Joystick button 0
    protected boolean button1 = false; // Closed Apple / Joystick button 1
    protected boolean button2 = false; // Shift key state for button 2

    // Paddle/Joystick
    protected int[] paddleValue = {128, 128, 128, 128};
    protected int[] paddleCounter = {0, 0, 0, 0};
    protected boolean[] paddleTriggered = {false, false, false, false};
    protected static final int PADDLE_CYCLES_PER_UNIT = 11;

    // Joystick position from numpad
    protected int joystickX = 128;
    protected int joystickY = 128;

    public AppleIIGSKeyboard() {
        reset();
    }

    public void reset() {
        lastKey = 0;
        keyStrobe = false;
        for (int i = 0; i < keyState.length; i++) {
            keyState[i] = false;
        }

        adbStatus = 0;
        adbData = 0;
        adbCommand = 0;
        adbDataReady = false;

        mouseX = 0;
        mouseY = 0;
        mouseButton = false;

        button0 = false;
        button1 = false;
        button2 = false;

        joystickX = 128;
        joystickY = 128;

        for (int i = 0; i < 4; i++) {
            paddleValue[i] = 128;
            paddleCounter[i] = 0;
            paddleTriggered[i] = false;
        }
    }

    public int read() {
        return lastKey | (keyStrobe ? 0x80 : 0x00);
    }

    public void clearStrobe() {
        keyStrobe = false;
    }

    public void keyPressed(int keyCode, boolean shift, boolean ctrl) {
        keyState[keyCode & 0xFF] = true;

        // Handle special keys
        switch (keyCode) {
            case KeyEvent.VK_ALT:
            case KeyEvent.VK_META:
                button0 = true;
                return;
            case KeyEvent.VK_CONTROL:
                button1 = true;
                return;
            case KeyEvent.VK_SHIFT:
                button2 = true;
                return;

                // Numpad for joystick
            case KeyEvent.VK_NUMPAD4:
                joystickX = 0;
                return;
            case KeyEvent.VK_NUMPAD6:
                joystickX = 255;
                return;
            case KeyEvent.VK_NUMPAD8:
                joystickY = 0;
                return;
            case KeyEvent.VK_NUMPAD2:
                joystickY = 255;
                return;
            case KeyEvent.VK_NUMPAD5:
                joystickX = 128;
                joystickY = 128;
                return;
            case KeyEvent.VK_NUMPAD7:
                joystickX = 0;
                joystickY = 0;
                return;
            case KeyEvent.VK_NUMPAD9:
                joystickX = 255;
                joystickY = 0;
                return;
            case KeyEvent.VK_NUMPAD1:
                joystickX = 0;
                joystickY = 255;
                return;
            case KeyEvent.VK_NUMPAD3:
                joystickX = 255;
                joystickY = 255;
                return;
        }

        // Convert to Apple II key code
        int appleKey = translateKey(keyCode, shift, ctrl);
        if (appleKey >= 0) {
            lastKey = appleKey & 0x7F;
            keyStrobe = true;
        }
    }

    public void keyReleased(int keyCode) {
        keyState[keyCode & 0xFF] = false;

        switch (keyCode) {
            case KeyEvent.VK_ALT:
            case KeyEvent.VK_META:
                button0 = false;
                break;
            case KeyEvent.VK_CONTROL:
                button1 = false;
                break;
            case KeyEvent.VK_SHIFT:
                button2 = false;
                break;

                // Reset joystick to center when keys released
            case KeyEvent.VK_NUMPAD4:
            case KeyEvent.VK_NUMPAD6:
                joystickX = 128;
                break;
            case KeyEvent.VK_NUMPAD8:
            case KeyEvent.VK_NUMPAD2:
                joystickY = 128;
                break;
        }
    }

    protected int translateKey(int keyCode, boolean shift, boolean ctrl) {
        // Control key combinations
        if (ctrl) {
            if (keyCode >= KeyEvent.VK_A && keyCode <= KeyEvent.VK_Z) {
                return keyCode - KeyEvent.VK_A + 1;
            }
        }

        // Standard ASCII keys
        switch (keyCode) {
            case KeyEvent.VK_ENTER:
                return 0x0D;
            case KeyEvent.VK_BACK_SPACE:
                return 0x08;
            case KeyEvent.VK_ESCAPE:
                return 0x1B;
            case KeyEvent.VK_TAB:
                return 0x09;
            case KeyEvent.VK_SPACE:
                return 0x20;
            case KeyEvent.VK_DELETE:
                return 0x7F;

                // Arrow keys
            case KeyEvent.VK_LEFT:
                return 0x08;
            case KeyEvent.VK_RIGHT:
                return 0x15;
            case KeyEvent.VK_UP:
                return 0x0B;
            case KeyEvent.VK_DOWN:
                return 0x0A;

                // Letters
            case KeyEvent.VK_A:
                return shift ? 'A' : 'a';
            case KeyEvent.VK_B:
                return shift ? 'B' : 'b';
            case KeyEvent.VK_C:
                return shift ? 'C' : 'c';
            case KeyEvent.VK_D:
                return shift ? 'D' : 'd';
            case KeyEvent.VK_E:
                return shift ? 'E' : 'e';
            case KeyEvent.VK_F:
                return shift ? 'F' : 'f';
            case KeyEvent.VK_G:
                return shift ? 'G' : 'g';
            case KeyEvent.VK_H:
                return shift ? 'H' : 'h';
            case KeyEvent.VK_I:
                return shift ? 'I' : 'i';
            case KeyEvent.VK_J:
                return shift ? 'J' : 'j';
            case KeyEvent.VK_K:
                return shift ? 'K' : 'k';
            case KeyEvent.VK_L:
                return shift ? 'L' : 'l';
            case KeyEvent.VK_M:
                return shift ? 'M' : 'm';
            case KeyEvent.VK_N:
                return shift ? 'N' : 'n';
            case KeyEvent.VK_O:
                return shift ? 'O' : 'o';
            case KeyEvent.VK_P:
                return shift ? 'P' : 'p';
            case KeyEvent.VK_Q:
                return shift ? 'Q' : 'q';
            case KeyEvent.VK_R:
                return shift ? 'R' : 'r';
            case KeyEvent.VK_S:
                return shift ? 'S' : 's';
            case KeyEvent.VK_T:
                return shift ? 'T' : 't';
            case KeyEvent.VK_U:
                return shift ? 'U' : 'u';
            case KeyEvent.VK_V:
                return shift ? 'V' : 'v';
            case KeyEvent.VK_W:
                return shift ? 'W' : 'w';
            case KeyEvent.VK_X:
                return shift ? 'X' : 'x';
            case KeyEvent.VK_Y:
                return shift ? 'Y' : 'y';
            case KeyEvent.VK_Z:
                return shift ? 'Z' : 'z';

                // Numbers
            case KeyEvent.VK_0:
                return shift ? ')' : '0';
            case KeyEvent.VK_1:
                return shift ? '!' : '1';
            case KeyEvent.VK_2:
                return shift ? '@' : '2';
            case KeyEvent.VK_3:
                return shift ? '#' : '3';
            case KeyEvent.VK_4:
                return shift ? '$' : '4';
            case KeyEvent.VK_5:
                return shift ? '%' : '5';
            case KeyEvent.VK_6:
                return shift ? '^' : '6';
            case KeyEvent.VK_7:
                return shift ? '&' : '7';
            case KeyEvent.VK_8:
                return shift ? '*' : '8';
            case KeyEvent.VK_9:
                return shift ? '(' : '9';

                // Punctuation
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
        }

        return -1;
    }

    public void update() {
        // Update paddle counters
        for (int i = 0; i < 4; i++) {
            if (paddleTriggered[i] && paddleCounter[i] > 0) {
                paddleCounter[i]--;
            }
        }
    }

    // === ADB Interface ===

    public int getADBStatus() {
        int status = 0;
        if (adbDataReady) status |= 0x20;
        if (keyStrobe) status |= 0x08;
        return status;
    }

    public int getADBData() {
        adbDataReady = false;
        return adbData;
    }

    public void writeADBCommand(int cmd) {
        adbCommand = cmd;
        // Process ADB command
        processADBCommand();
    }

    public void writeADBData(int data) {
        adbData = data;
    }

    protected void processADBCommand() {
        // Simplified ADB command processing
        // Full implementation would handle device addressing, etc.
    }

    // === Mouse Interface ===

    public int getMouseData() {
        return mouseData;
    }

    public void setMousePosition(int x, int y) {
        mouseX = x;
        mouseY = y;
    }

    public void setMouseButton(boolean pressed) {
        mouseButton = pressed;
    }

    // === Button/Paddle Interface ===

    public boolean getButton0() {
        return button0;
    }

    public boolean getButton1() {
        return button1;
    }

    public boolean getButton2() {
        return button2;
    }

    public int getJoystickX() {
        return joystickX;
    }

    public int getJoystickY() {
        return joystickY;
    }

    public int getPaddle(int index) {
        if (index < 0 || index >= 4) return 0;
        return paddleTriggered[index] && paddleCounter[index] > 0 ? 0x80 : 0x00;
    }

    public void triggerPaddles() {
        paddleValue[0] = joystickX;
        paddleValue[1] = joystickY;
        paddleValue[2] = 128;
        paddleValue[3] = 128;

        for (int i = 0; i < 4; i++) {
            paddleTriggered[i] = true;
            paddleCounter[i] = paddleValue[i] * PADDLE_CYCLES_PER_UNIT;
        }
    }
}
