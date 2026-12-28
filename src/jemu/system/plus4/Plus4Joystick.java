/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Plus/4 Joystick Emulation The Plus/4 joysticks are read through the keyboard
 *               matrix via TED.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.plus4;

import jemu.core.device.keyboard.*;

/**
 * Plus/4 Joystick Emulation
 *
 * <p>The Plus/4 joysticks are read through the keyboard matrix via TED.
 *
 * <p>Joystick signals are active-low and mixed into the keyboard scan: - Joy0 (Port 1): Active when
 * $FD30 bit 2 is low (column select) Read via $FF08 bits: Up=0, Down=1, Left=2, Right=3, Fire=6 -
 * Joy1 (Port 2): Active when $FD30 bit 1 is low Read via $FF08 bits: Up=0, Down=1, Left=2, Right=3,
 * Fire=7
 *
 * <p>Actually on Plus/4: Joy0 directly affects keyboard row bits in specific columns Joy1 directly
 * affects keyboard row bits in specific columns
 *
 * <p>The real mapping (accent accent accent accent from TED docs): $FD30 selects columns. Joystick
 * bits are ORed into the matrix result.
 *
 * <p>Joy 1: directly on port pins, active low Bit 0: Up Bit 1: Down Bit 2: Left Bit 3: Right Bit 6:
 * Fire Read when appropriate column of $FD30 is selected.
 *
 * <p>Joy 0: Bit 0: Up Bit 1: Down Bit 2: Left Bit 3: Right Bit 7: Fire
 */
public class Plus4Joystick {

    // Joystick direction/button states (active high internally, converted to active low for
    // reading)
    protected int[] joyState = new int[2]; // [0]=joy0, [1]=joy1
    protected boolean[] enabled = new boolean[2];
    protected boolean swapped = false;

    // Keyboard key mappings for joystick emulation
    // Default: Numpad keys
    public static final int JOY_UP = 0x01;
    public static final int JOY_DOWN = 0x02;
    public static final int JOY_LEFT = 0x04;
    public static final int JOY_RIGHT = 0x08;
    public static final int JOY_FIRE = 0x10;

    public Plus4Joystick() {
        reset();
    }

    public void reset() {
        joyState[0] = 0;
        joyState[1] = 0;
        enabled[0] = true;
        enabled[1] = false; // Joy1 enabled by default (most games use port 1)
    }

    public boolean isEnabled(int port) {
        return enabled[port & 1];
    }

    public void setEnabled(int port, boolean value) {
        enabled[port & 1] = value;
        if (!value) {
            joyState[port & 1] = 0;
        }
    }

    public boolean isSwapped() {
        return swapped;
    }

    public void setSwapped(boolean value) {
        swapped = value;
    }

    public void swap() {
        swapped = !swapped;
        // Swap current states too
        int tmp = joyState[0];
        joyState[0] = joyState[1];
        joyState[1] = tmp;
    }

    /**
     * Set joystick direction/button state.
     *
     * @param port 0 or 1
     * @param direction JOY_UP/DOWN/LEFT/RIGHT/FIRE
     * @param pressed true if pressed
     */
    public void setDirection(int port, int direction, boolean pressed) {
        int p = swapped ? (port ^ 1) : port;
        if (!enabled[p]) return;

        if (pressed) {
            joyState[p] |= direction;
        } else {
            joyState[p] &= ~direction;
        }
    }

    /**
     * Get the joystick contribution to keyboard matrix reading. Called when TED reads keyboard
     * matrix at $FF08.
     *
     * <p>On the Plus/4, joystick signals are active-low and appear on specific bits of the keyboard
     * read register ($FF08).
     *
     * <p>Joy 0 bits map to: bit0=Up, bit1=Down, bit2=Left, bit3=Right, bit6=Fire Joy 1 bits map to:
     * bit0=Up, bit1=Down, bit2=Left, bit3=Right, bit7=Fire
     *
     * <p>The joystick values are ANDed with the keyboard matrix result (both are active-low).
     *
     * @param columnSelect the value written to $FD30 (active-low column select)
     * @return active-low joystick bits to AND with keyboard result
     */
    public int readJoystick(int columnSelect) {
        int result = 0xFF;

        // Joy 1 (directly active, active-low bits)
        if (enabled[1]) {
            int state = joyState[1];
            if ((state & JOY_UP) != 0) result &= ~0x01;
            if ((state & JOY_DOWN) != 0) result &= ~0x02;
            if ((state & JOY_LEFT) != 0) result &= ~0x04;
            if ((state & JOY_RIGHT) != 0) result &= ~0x08;
            if ((state & JOY_FIRE) != 0) result &= ~0x40; // bit 6
        }

        // Joy 0 (directly active, active-low bits)
        if (enabled[0]) {
            int state = joyState[0];
            if ((state & JOY_UP) != 0) result &= ~0x01;
            if ((state & JOY_DOWN) != 0) result &= ~0x02;
            if ((state & JOY_LEFT) != 0) result &= ~0x04;
            if ((state & JOY_RIGHT) != 0) result &= ~0x08;
            if ((state & JOY_FIRE) != 0) result &= ~0x80; // bit 7
        }

        return result;
    }

    /**
     * Process keyboard event for joystick emulation. Uses numpad for joystick directions.
     *
     * @return true if the key was consumed by joystick
     */
    public boolean keyPressed(int keyCode) {
        int dir = mapKeyToDirection(keyCode);
        if (dir != 0) {
            // Send to whichever port is enabled (prefer port 1)
            if (enabled[1]) {
                setDirection(1, dir, true);
                return true;
            } else if (enabled[0]) {
                setDirection(0, dir, true);
                return true;
            }
        }
        return false;
    }

    public boolean keyReleased(int keyCode) {
        int dir = mapKeyToDirection(keyCode);
        if (dir != 0) {
            if (enabled[1]) {
                setDirection(1, dir, false);
                return true;
            } else if (enabled[0]) {
                setDirection(0, dir, false);
                return true;
            }
        }
        return false;
    }

    protected int mapKeyToDirection(int keyCode) {
        switch (keyCode) {
            case java.awt.event.KeyEvent.VK_NUMPAD8:
                return JOY_UP;
            case java.awt.event.KeyEvent.VK_NUMPAD2:
                return JOY_DOWN;
            case java.awt.event.KeyEvent.VK_NUMPAD4:
                return JOY_LEFT;
            case java.awt.event.KeyEvent.VK_NUMPAD6:
                return JOY_RIGHT;
            case java.awt.event.KeyEvent.VK_NUMPAD0:
            case java.awt.event.KeyEvent.VK_NUMPAD5:
                return JOY_FIRE;
                // Diagonals
            case java.awt.event.KeyEvent.VK_NUMPAD7:
                return JOY_UP | JOY_LEFT;
            case java.awt.event.KeyEvent.VK_NUMPAD9:
                return JOY_UP | JOY_RIGHT;
            case java.awt.event.KeyEvent.VK_NUMPAD1:
                return JOY_DOWN | JOY_LEFT;
            case java.awt.event.KeyEvent.VK_NUMPAD3:
                return JOY_DOWN | JOY_RIGHT;
            default:
                return 0;
        }
    }
}
