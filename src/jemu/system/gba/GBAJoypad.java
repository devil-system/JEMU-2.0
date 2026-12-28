/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      GBA Joypad (10 buttons).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gba;

import java.awt.event.KeyEvent;

/** GBA Joypad (10 buttons). KEYINPUT register: 0=pressed, 1=released (inverted logic). */
public class GBAJoypad {

    // Bit positions in KEYINPUT
    public static final int BTN_A = 0;
    public static final int BTN_B = 1;
    public static final int BTN_SELECT = 2;
    public static final int BTN_START = 3;
    public static final int BTN_RIGHT = 4;
    public static final int BTN_LEFT = 5;
    public static final int BTN_UP = 6;
    public static final int BTN_DOWN = 7;
    public static final int BTN_R = 8;
    public static final int BTN_L = 9;

    // Default key mapping
    private int keyA = KeyEvent.VK_X;
    private int keyB = KeyEvent.VK_Z;
    private int keySelect = KeyEvent.VK_SHIFT;
    private int keyStart = KeyEvent.VK_ENTER;
    private int keyRight = KeyEvent.VK_RIGHT;
    private int keyLeft = KeyEvent.VK_LEFT;
    private int keyUp = KeyEvent.VK_UP;
    private int keyDown = KeyEvent.VK_DOWN;
    private int keyR = KeyEvent.VK_S;
    private int keyL = KeyEvent.VK_A;

    // Current state (1 = released, 0 = pressed)
    private int state = 0x3FF;

    private GBAMemory memory;

    public GBAJoypad() {}

    public void setMemory(GBAMemory m) {
        this.memory = m;
    }

    public void reset() {
        state = 0x3FF;
        updateIO();
    }

    /** Returns true if interrupt should be requested. */
    public boolean keyPressed(int keyCode) {
        int bit = keyToBit(keyCode);
        if (bit >= 0) {
            state &= ~(1 << bit);
            updateIO();
            return checkKeypadIRQ();
        }
        return false;
    }

    public void keyReleased(int keyCode) {
        int bit = keyToBit(keyCode);
        if (bit >= 0) {
            state |= (1 << bit);
            updateIO();
        }
    }

    private void updateIO() {
        if (memory != null) memory.getIO().setKeyinput(state & 0x3FF);
    }

    private boolean checkKeypadIRQ() {
        if (memory == null) return false;
        GBAIORegisters io = memory.getIO();
        if ((io.keycnt & 0x4000) == 0) return false;
        int pressed = (~state) & 0x3FF;
        int mask = io.keycnt & 0x3FF;
        boolean cond = (io.keycnt & 0x8000) != 0;
        if (cond) {
            return (pressed & mask) == mask; // AND condition
        } else {
            return (pressed & mask) != 0; // OR condition
        }
    }

    private int keyToBit(int keyCode) {
        if (keyCode == keyA) return BTN_A;
        if (keyCode == keyB) return BTN_B;
        if (keyCode == keySelect) return BTN_SELECT;
        if (keyCode == keyStart) return BTN_START;
        if (keyCode == keyRight) return BTN_RIGHT;
        if (keyCode == keyLeft) return BTN_LEFT;
        if (keyCode == keyUp) return BTN_UP;
        if (keyCode == keyDown) return BTN_DOWN;
        if (keyCode == keyR) return BTN_R;
        if (keyCode == keyL) return BTN_L;
        return -1;
    }

    public int getState() {
        return state;
    }

    public void setKeyMappings(
            int a, int b, int sel, int start, int right, int left, int up, int down, int r, int l) {
        keyA = a;
        keyB = b;
        keySelect = sel;
        keyStart = start;
        keyRight = right;
        keyLeft = left;
        keyUp = up;
        keyDown = down;
        keyR = r;
        keyL = l;
    }
}
