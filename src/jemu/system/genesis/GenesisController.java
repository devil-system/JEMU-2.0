/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Genesis Controller hardware component for Sega Mega
 *               Drive/Genesis.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.genesis;

import java.awt.event.KeyEvent;

public final class GenesisController implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    private static final int BUTTON_UP = 0;
    private static final int BUTTON_DOWN = 1;
    private static final int BUTTON_LEFT = 2;
    private static final int BUTTON_RIGHT = 3;
    private static final int BUTTON_A = 4;
    private static final int BUTTON_B = 5;
    private static final int BUTTON_C = 6;
    private static final int BUTTON_START = 7;

    private final int[] buttons = new int[2];
    private final int[] data = {0x40, 0x40, 0x40};
    private final int[] control = {0x40, 0x40, 0x00};

    public void reset() {
        buttons[0] = 0;
        buttons[1] = 0;
        data[0] = 0x40;
        data[1] = 0x40;
        data[2] = 0x40;
        control[0] = 0x40;
        control[1] = 0x40;
        control[2] = 0x00;
    }

    public int readData(int port) {
        boardRegisters.transfer(1);
        if (port < 0 || port >= 2) {
            return 0x7F;
        }

        boolean th = (data[port] & 0x40) != 0;
        int result = 0x7F;
        int state = buttons[port];

        if (pressed(state, BUTTON_UP)) {
            result &= ~0x01;
        }
        if (pressed(state, BUTTON_DOWN)) {
            result &= ~0x02;
        }

        if (th) {
            if (pressed(state, BUTTON_LEFT)) {
                result &= ~0x04;
            }
            if (pressed(state, BUTTON_RIGHT)) {
                result &= ~0x08;
            }
            if (pressed(state, BUTTON_B)) {
                result &= ~0x10;
            }
            if (pressed(state, BUTTON_C)) {
                result &= ~0x20;
            }
            result |= 0x40;
        } else {
            result &= ~0x0C;
            if (pressed(state, BUTTON_A)) {
                result &= ~0x10;
            }
            if (pressed(state, BUTTON_START)) {
                result &= ~0x20;
            }
            result &= ~0x40;
        }

        return result;
    }

    public void writeData(int port, int value) {
        boardRegisters.transfer(-1);
        if (port < 0 || port >= data.length) {
            return;
        }
        data[port] = value & 0x7F;
    }

    public int readControl(int port) {
        boardRegisters.transfer(1);
        if (port < 0 || port >= control.length) {
            return 0x00;
        }
        return control[port] & 0x7F;
    }

    public void writeControl(int port, int value) {
        boardRegisters.transfer(-1);
        if (port < 0 || port >= control.length) {
            return;
        }
        control[port] = value & 0x7F;
    }

    public void keyPressed(int keyCode) {
        setKey(0, keyCode, true);
        setKey(1, keyCode, true);
    }

    public void keyReleased(int keyCode) {
        setKey(0, keyCode, false);
        setKey(1, keyCode, false);
    }

    private void setKey(int pad, int keyCode, boolean pressed) {
        int button = -1;
        if (pad == 0) {
            switch (keyCode) {
                case KeyEvent.VK_UP:
                    button = BUTTON_UP;
                    break;
                case KeyEvent.VK_DOWN:
                    button = BUTTON_DOWN;
                    break;
                case KeyEvent.VK_LEFT:
                    button = BUTTON_LEFT;
                    break;
                case KeyEvent.VK_RIGHT:
                    button = BUTTON_RIGHT;
                    break;
                case KeyEvent.VK_Z:
                    button = BUTTON_A;
                    break;
                case KeyEvent.VK_X:
                    button = BUTTON_B;
                    break;
                case KeyEvent.VK_C:
                    button = BUTTON_C;
                    break;
                case KeyEvent.VK_ENTER:
                    button = BUTTON_START;
                    break;
                default:
                    return;
            }
        } else {
            switch (keyCode) {
                case KeyEvent.VK_NUMPAD8:
                    button = BUTTON_UP;
                    break;
                case KeyEvent.VK_NUMPAD5:
                    button = BUTTON_DOWN;
                    break;
                case KeyEvent.VK_NUMPAD4:
                    button = BUTTON_LEFT;
                    break;
                case KeyEvent.VK_NUMPAD6:
                    button = BUTTON_RIGHT;
                    break;
                case KeyEvent.VK_NUMPAD1:
                    button = BUTTON_A;
                    break;
                case KeyEvent.VK_NUMPAD2:
                    button = BUTTON_B;
                    break;
                case KeyEvent.VK_NUMPAD3:
                    button = BUTTON_C;
                    break;
                case KeyEvent.VK_NUMPAD0:
                    button = BUTTON_START;
                    break;
                default:
                    return;
            }
        }

        if (pressed) {
            buttons[pad] |= 1 << button;
        } else {
            buttons[pad] &= ~(1 << button);
        }
    }

    private static boolean pressed(int state, int button) {
        return (state & (1 << button)) != 0;
    }
}
