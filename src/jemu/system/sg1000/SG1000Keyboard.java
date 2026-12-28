/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Active-low joystick input for the two SG-1000 controller ports.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.sg1000;

import java.awt.event.KeyEvent;
import jemu.core.device.keyboard.MatrixKeyboard;

/** Active-low joystick input for the two SG-1000 controller ports. */
public class SG1000Keyboard extends MatrixKeyboard {

    private int controller1 = 0xFF;
    private int controller2 = 0xFF;

    public SG1000Keyboard() {
        super("SG-1000 Controllers", 8, 2);
        reset();
    }

    @Override
    public void reset() {
        super.reset();
        controller1 = 0xFF;
        controller2 = 0xFF;
    }

    @Override
    public void keyPressed(int keyCode) {
        setKey(keyCode, true);
    }

    @Override
    public void keyReleased(int keyCode) {
        setKey(keyCode, false);
    }

    private void setKey(int keyCode, boolean pressed) {
        int bit = -1;
        switch (keyCode) {
                // Player 1: cursor keys, Z/X fire buttons.
            case KeyEvent.VK_UP:
                bit = 0;
                break;
            case KeyEvent.VK_DOWN:
                bit = 1;
                break;
            case KeyEvent.VK_LEFT:
                bit = 2;
                break;
            case KeyEvent.VK_RIGHT:
                bit = 3;
                break;
            case KeyEvent.VK_Z:
                bit = 4;
                break;
            case KeyEvent.VK_X:
                bit = 5;
                break;
            default:
                break;
        }
        if (bit >= 0) {
            controller1 = updateBit(controller1, bit, pressed);
            return;
        }

        // A second, convenient keyboard layout for player 2.
        switch (keyCode) {
            case KeyEvent.VK_W:
                bit = 0;
                break;
            case KeyEvent.VK_S:
                bit = 1;
                break;
            case KeyEvent.VK_A:
                bit = 2;
                break;
            case KeyEvent.VK_D:
                bit = 3;
                break;
            case KeyEvent.VK_N:
                bit = 4;
                break;
            case KeyEvent.VK_M:
                bit = 5;
                break;
            default:
                return;
        }
        controller2 = updateBit(controller2, bit, pressed);
    }

    private int updateBit(int value, int bit, boolean pressed) {
        return pressed ? value & ~(1 << bit) : value | (1 << bit);
    }

    /** SG-1000 port DC: player 1 plus player 2 up/down. */
    public int getPortDC() {
        int value = controller1 & 0x3F;
        if ((controller2 & 0x01) != 0) value |= 0x40;
        if ((controller2 & 0x02) != 0) value |= 0x80;
        return value | 0x00;
    }

    /** SG-1000 port DD: player 2 left/right and fire buttons. */
    public int getPortDD() {
        int value = 0xF0;
        if ((controller2 & 0x04) != 0) value |= 0x01;
        if ((controller2 & 0x08) != 0) value |= 0x02;
        if ((controller2 & 0x10) != 0) value |= 0x04;
        if ((controller2 & 0x20) != 0) value |= 0x08;
        return value;
    }

    /**
     * Compatibility accessors for callers that treat each controller as a single six-bit active-low
     * value.
     */
    public int getController1() {
        return controller1;
    }

    public int getController2() {
        return controller2;
    }

    @Override
    protected void keyChanged(int col, int row, int oldValue, int newValue) {
        // Joysticks are represented by the two port values above.
    }

    @Override
    public int readPort(int port) {
        return (port & 1) == 0 ? controller1 : controller2;
    }
}
