/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      NES Controller (Standard Joypad) 8 buttons: A, B, Select, Start, Up, Down, Left,
 *               Right.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes;

import java.awt.event.KeyEvent;

/**
 * NES Controller (Standard Joypad)
 *
 * <p>8 buttons: A, B, Select, Start, Up, Down, Left, Right
 */
public class NESController {

    // Button indices
    public static final int BUTTON_A = 0;
    public static final int BUTTON_B = 1;
    public static final int BUTTON_SELECT = 2;
    public static final int BUTTON_START = 3;
    public static final int BUTTON_UP = 4;
    public static final int BUTTON_DOWN = 5;
    public static final int BUTTON_LEFT = 6;
    public static final int BUTTON_RIGHT = 7;

    // Controller state
    protected int[] buttonState = new int[2]; // 2 controllers
    protected int[] shiftRegister = new int[2];
    protected boolean strobe = false;

    // Key mappings for controller 1
    protected int keyA = KeyEvent.VK_X;
    protected int keyB = KeyEvent.VK_Z;
    protected int keySelect = KeyEvent.VK_SHIFT;
    protected int keyStart = KeyEvent.VK_ENTER;
    protected int keyUp = KeyEvent.VK_UP;
    protected int keyDown = KeyEvent.VK_DOWN;
    protected int keyLeft = KeyEvent.VK_LEFT;
    protected int keyRight = KeyEvent.VK_RIGHT;

    public void reset() {
        buttonState[0] = 0;
        buttonState[1] = 0;
        shiftRegister[0] = 0;
        shiftRegister[1] = 0;
        strobe = false;
    }

    /** Write to $4016 (controller strobe) */
    public void write(int value) {
        boolean newStrobe = (value & 0x01) != 0;

        // On strobe falling edge, latch button states
        if (strobe && !newStrobe) {
            shiftRegister[0] = buttonState[0];
            shiftRegister[1] = buttonState[1];
        }

        strobe = newStrobe;
    }

    /** Read from $4016 (controller 1) or $4017 (controller 2) */
    public int read(int controller) {
        if (controller < 0 || controller > 1) return 0;

        if (strobe) {
            // While strobe is high, continuously reload and return A button
            return buttonState[controller] & 0x01;
        }

        // Return current bit and shift
        int result = shiftRegister[controller] & 0x01;
        shiftRegister[controller] =
                (shiftRegister[controller] >> 1) | 0x80; // Feed 1s after 8 reads

        return result;
    }

    /** Press a button */
    public void pressButton(int controller, int button) {
        if (controller >= 0 && controller < 2 && button >= 0 && button < 8) {
            buttonState[controller] |= (1 << button);
        }
    }

    /** Release a button */
    public void releaseButton(int controller, int button) {
        if (controller >= 0 && controller < 2 && button >= 0 && button < 8) {
            buttonState[controller] &= ~(1 << button);
        }
    }

    /** Handle key press */
    public void keyPressed(int keyCode) {
        // Controller 1
        if (keyCode == keyA) pressButton(0, BUTTON_A);
        else if (keyCode == keyB) pressButton(0, BUTTON_B);
        else if (keyCode == keySelect) pressButton(0, BUTTON_SELECT);
        else if (keyCode == keyStart) pressButton(0, BUTTON_START);
        else if (keyCode == keyUp) pressButton(0, BUTTON_UP);
        else if (keyCode == keyDown) pressButton(0, BUTTON_DOWN);
        else if (keyCode == keyLeft) pressButton(0, BUTTON_LEFT);
        else if (keyCode == keyRight) pressButton(0, BUTTON_RIGHT);

        // Controller 2 (numpad)
        else if (keyCode == KeyEvent.VK_NUMPAD2) pressButton(1, BUTTON_A);
        else if (keyCode == KeyEvent.VK_NUMPAD1) pressButton(1, BUTTON_B);
        else if (keyCode == KeyEvent.VK_NUMPAD3) pressButton(1, BUTTON_SELECT);
        else if (keyCode == KeyEvent.VK_NUMPAD0) pressButton(1, BUTTON_START);
        else if (keyCode == KeyEvent.VK_NUMPAD8) pressButton(1, BUTTON_UP);
        else if (keyCode == KeyEvent.VK_NUMPAD5) pressButton(1, BUTTON_DOWN);
        else if (keyCode == KeyEvent.VK_NUMPAD4) pressButton(1, BUTTON_LEFT);
        else if (keyCode == KeyEvent.VK_NUMPAD6) pressButton(1, BUTTON_RIGHT);
    }

    /** Handle key release */
    public void keyReleased(int keyCode) {
        // Controller 1
        if (keyCode == keyA) releaseButton(0, BUTTON_A);
        else if (keyCode == keyB) releaseButton(0, BUTTON_B);
        else if (keyCode == keySelect) releaseButton(0, BUTTON_SELECT);
        else if (keyCode == keyStart) releaseButton(0, BUTTON_START);
        else if (keyCode == keyUp) releaseButton(0, BUTTON_UP);
        else if (keyCode == keyDown) releaseButton(0, BUTTON_DOWN);
        else if (keyCode == keyLeft) releaseButton(0, BUTTON_LEFT);
        else if (keyCode == keyRight) releaseButton(0, BUTTON_RIGHT);

        // Controller 2 (numpad)
        else if (keyCode == KeyEvent.VK_NUMPAD2) releaseButton(1, BUTTON_A);
        else if (keyCode == KeyEvent.VK_NUMPAD1) releaseButton(1, BUTTON_B);
        else if (keyCode == KeyEvent.VK_NUMPAD3) releaseButton(1, BUTTON_SELECT);
        else if (keyCode == KeyEvent.VK_NUMPAD0) releaseButton(1, BUTTON_START);
        else if (keyCode == KeyEvent.VK_NUMPAD8) releaseButton(1, BUTTON_UP);
        else if (keyCode == KeyEvent.VK_NUMPAD5) releaseButton(1, BUTTON_DOWN);
        else if (keyCode == KeyEvent.VK_NUMPAD4) releaseButton(1, BUTTON_LEFT);
        else if (keyCode == KeyEvent.VK_NUMPAD6) releaseButton(1, BUTTON_RIGHT);
    }

    /** Set key mappings for controller 1 */
    public void setKeyMappings(
            int a, int b, int select, int start, int up, int down, int left, int right) {
        this.keyA = a;
        this.keyB = b;
        this.keySelect = select;
        this.keyStart = start;
        this.keyUp = up;
        this.keyDown = down;
        this.keyLeft = left;
        this.keyRight = right;
    }
}
