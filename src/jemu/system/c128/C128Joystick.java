/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps joystick and controller input for Commodore 128.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c128;

import jemu.system.c64.*;
import java.awt.event.*;

/**
 * C64 Joystick Emulation.
 *
 * <p>Joystick bits (active low - 0 = pressed): - Bit 0: Up - Bit 1: Down - Bit 2: Left - Bit 3:
 * Right - Bit 4: Fire
 *
 * <p>C64 Joystick ports: - Joystick 1: CIA1 Port B / $DC01 (shared with keyboard rows) - Joystick
 * 2: CIA1 Port A / $DC00 (shared with keyboard columns)
 */
public class C128Joystick {

    public static final boolean DEBUG = false;

    // Joystick direction/fire bits
    public static final int UP = 0x01;
    public static final int DOWN = 0x02;
    public static final int LEFT = 0x04;
    public static final int RIGHT = 0x08;
    public static final int FIRE = 0x10;

    // Joystick port selection
    public static final int PORT_1 = 0;
    public static final int PORT_2 = 1;

    // Current state for both joysticks (0 = pressed, active low)
    protected int[] state = new int[] {0xff, 0xff};

    // Key mappings: [port][0=up, 1=down, 2=left, 3=right, 4=fire]
    protected int[][] keyMap = new int[2][5];

    // Alternate fire key for port 2
    protected int altFire = KeyEvent.VK_NUMPAD5;

    // Enabled state
    protected boolean[] enabled = new boolean[] {true, true};

    public C128Joystick() {
        setDefaultMapping();
    }

    /**
     * Sets the default key mapping. Numpad (with NumLock ON) for Joystick 2: - 8: Up, 2: Down, 4:
     * Left, 6: Right, 0/5: Fire
     */
    public void setDefaultMapping() {
        // Joystick 1: Arrow keys + Right Ctrl
        keyMap[PORT_1][0] = KeyEvent.VK_UP;
        keyMap[PORT_1][1] = KeyEvent.VK_DOWN;
        keyMap[PORT_1][2] = KeyEvent.VK_LEFT;
        keyMap[PORT_1][3] = KeyEvent.VK_RIGHT;
        keyMap[PORT_1][4] = KeyEvent.VK_CONTROL; // Right Ctrl for fire

        // Joystick 2: Numpad
        keyMap[PORT_2][0] = KeyEvent.VK_NUMPAD8;
        keyMap[PORT_2][1] = KeyEvent.VK_NUMPAD2;
        keyMap[PORT_2][2] = KeyEvent.VK_NUMPAD4;
        keyMap[PORT_2][3] = KeyEvent.VK_NUMPAD6;
        keyMap[PORT_2][4] = KeyEvent.VK_NUMPAD0; // Fire

        altFire = KeyEvent.VK_NUMPAD5; // Alternate fire
    }

    /** Sets key mapping for a joystick port. */
    public void setMapping(
            int port, int upKey, int downKey, int leftKey, int rightKey, int fireKey) {
        if (port >= 0 && port <= 1) {
            keyMap[port][0] = upKey;
            keyMap[port][1] = downKey;
            keyMap[port][2] = leftKey;
            keyMap[port][3] = rightKey;
            keyMap[port][4] = fireKey;
        }
    }

    /** Returns the key mapping array. */
    public int[][] getKeyMap() {
        return keyMap;
    }

    /** Returns the alternate fire key code. */
    public int getAltFire() {
        return altFire;
    }

    /** Sets the alternate fire key for port 2. */
    public void setAlternateFire(int keyCode) {
        altFire = keyCode;
    }

    /** Enables or disables a joystick port. */
    public void setEnabled(int port, boolean enable) {
        if (port >= 0 && port <= 1) {
            enabled[port] = enable;
            if (!enable) {
                state[port] = 0xff; // Release all
            }
        }
    }

    /** Returns true if joystick port is enabled. */
    public boolean isEnabled(int port) {
        return port >= 0 && port <= 1 && enabled[port];
    }

    /** Handles key press events. Returns true if the key was handled by joystick. */
    public boolean keyPressed(int keyCode, int keyLocation) {
        boolean handled = false;

        for (int port = 0; port < 2; port++) {
            if (!enabled[port]) {
                continue;
            }

            // Check alternate fire for port 2
            if (port == PORT_2 && keyCode == altFire) {
                state[port] &= ~FIRE;
                handled = true;
                if (DEBUG) {
                    System.out.println("Joystick " + (port + 1) + " FIRE pressed (alt)");
                }
                continue;
            }

            // Check mapped keys
            for (int i = 0; i < 5; i++) {
                if (keyCode == keyMap[port][i]) {
                    // For control key, check location
                    if (keyCode == KeyEvent.VK_CONTROL && port == PORT_1) {
                        if (keyLocation != KeyEvent.KEY_LOCATION_RIGHT) {
                            continue;
                        }
                    }

                    int bit;
                    switch (i) {
                        case 0:
                            bit = UP;
                            break;
                        case 1:
                            bit = DOWN;
                            break;
                        case 2:
                            bit = LEFT;
                            break;
                        case 3:
                            bit = RIGHT;
                            break;
                        default:
                            bit = FIRE;
                            break;
                    }
                    state[port] &= ~bit;
                    handled = true;

                    if (DEBUG) {
                        String[] names = {"UP", "DOWN", "LEFT", "RIGHT", "FIRE"};
                        System.out.println("Joystick " + (port + 1) + " " + names[i] + " pressed");
                    }
                }
            }
        }

        return handled;
    }

    /** Handles key release events. Returns true if the key was handled by joystick. */
    public boolean keyReleased(int keyCode, int keyLocation) {
        boolean handled = false;

        for (int port = 0; port < 2; port++) {
            if (!enabled[port]) {
                continue;
            }

            // Check alternate fire for port 2
            if (port == PORT_2 && keyCode == altFire) {
                state[port] |= FIRE;
                handled = true;
                continue;
            }

            // Check mapped keys
            for (int i = 0; i < 5; i++) {
                if (keyCode == keyMap[port][i]) {
                    // For control key, check location
                    if (keyCode == KeyEvent.VK_CONTROL && port == PORT_1) {
                        if (keyLocation != KeyEvent.KEY_LOCATION_RIGHT) {
                            continue;
                        }
                    }

                    int bit;
                    switch (i) {
                        case 0:
                            bit = UP;
                            break;
                        case 1:
                            bit = DOWN;
                            break;
                        case 2:
                            bit = LEFT;
                            break;
                        case 3:
                            bit = RIGHT;
                            break;
                        default:
                            bit = FIRE;
                            break;
                    }
                    state[port] |= bit;
                    handled = true;
                }
            }
        }

        return handled;
    }

    /** Returns the current state of a joystick port. Bits are active low (0 = pressed). */
    public int getState(int port) {
        if (port >= 0 && port <= 1 && enabled[port]) {
            return state[port];
        }
        return 0xff; // All released
    }

    /** Resets both joysticks to released state. */
    public void reset() {
        state[0] = 0xff;
        state[1] = 0xff;
    }

    /** Swaps the joystick ports. */
    public void swapPorts() {
        int[] tempMap = keyMap[0];
        keyMap[0] = keyMap[1];
        keyMap[1] = tempMap;

        int tempState = state[0];
        state[0] = state[1];
        state[1] = tempState;

        boolean tempEnabled = enabled[0];
        enabled[0] = enabled[1];
        enabled[1] = tempEnabled;
    }
}
