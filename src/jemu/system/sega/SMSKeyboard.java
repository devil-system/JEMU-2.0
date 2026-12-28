/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Sega Master System / Game Gear controller emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.sega;

import java.awt.event.KeyEvent;
import jemu.core.device.keyboard.MatrixKeyboard;

/** Sega Master System / Game Gear controller emulation. */
public class SMSKeyboard extends MatrixKeyboard {

    protected int controller1 = 0xFF;
    protected int controller2 = 0xFF;
    protected int ggStart = 0xFF; // Game Gear start button

    protected static final int[] KEY_MAP = {
        KeyEvent.VK_UP,
        KeyEvent.VK_DOWN,
        KeyEvent.VK_LEFT,
        KeyEvent.VK_RIGHT,
        KeyEvent.VK_Z,
        KeyEvent.VK_X,
    };

    public SMSKeyboard() {
        super("SMS Controller", 6, 1);
        addKeyMappings(KEY_MAP);
    }

    @Override
    public void reset() {
        super.reset();
        controller1 = 0xFF;
        controller2 = 0xFF;
        ggStart = 0xFF;
    }

    @Override
    public void keyPressed(int keyCode) {
        if (keyCode == KeyEvent.VK_UP) controller1 &= ~0x01;
        if (keyCode == KeyEvent.VK_DOWN) controller1 &= ~0x02;
        if (keyCode == KeyEvent.VK_LEFT) controller1 &= ~0x04;
        if (keyCode == KeyEvent.VK_RIGHT) controller1 &= ~0x08;
        if (keyCode == KeyEvent.VK_Z) controller1 &= ~0x10;
        if (keyCode == KeyEvent.VK_X) controller1 &= ~0x20;
    }

    @Override
    public void keyReleased(int keyCode) {
        if (keyCode == KeyEvent.VK_UP) controller1 |= 0x01;
        if (keyCode == KeyEvent.VK_DOWN) controller1 |= 0x02;
        if (keyCode == KeyEvent.VK_LEFT) controller1 |= 0x04;
        if (keyCode == KeyEvent.VK_RIGHT) controller1 |= 0x08;
        if (keyCode == KeyEvent.VK_Z) controller1 |= 0x10;
        if (keyCode == KeyEvent.VK_X) controller1 |= 0x20;
    }

    /** Set Game Gear start button state. */
    public void setGameGearStart(boolean pressed) {
        if (pressed) {
            ggStart &= ~0x80;
        } else {
            ggStart |= 0x80;
        }
    }

    public int getController1() {
        return controller1;
    }

    public int getController2() {
        return controller2;
    }

    /** Get Game Gear start button and serial status. Bit 7: Start button (active low) */
    public int getGameGearStart() {
        return ggStart;
    }

    @Override
    protected void keyChanged(int col, int row, int oldValue, int newValue) {}

    @Override
    public int readPort(int port) {
        return 0xFF;
    }
}
