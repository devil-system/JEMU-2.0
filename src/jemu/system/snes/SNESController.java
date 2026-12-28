/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the SNES Controller hardware component for Super Nintendo.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.snes;

import java.awt.event.KeyEvent;

/**
 * SNES Controller Emulation
 *
 * <p>SNES hardware joypad register format ($4218/$4219):
 *
 * <p>$4219 (high byte, bits 15-8): Bit 15: B Bit 14: Y Bit 13: Select Bit 12: Start Bit 11: Up Bit
 * 10: Down Bit 9: Left Bit 8: Right
 *
 * <p>$4218 (low byte, bits 7-0): Bit 7: A Bit 6: X Bit 5: L Bit 4: R Bits 3-0: 0 (controller ID for
 * standard pad)
 *
 * <p>This matches the serial bit order: B,Y,Sel,Start,Up,Down,Left,Right,A,X,L,R
 *
 * <p>On real SNES hardware there are TWO ways to read the controller:
 *
 * <p>1. Auto-Joypad Read (enabled via $4200 bit 0): During VBlank, the hardware automatically
 * strobes the controller latch line and shifts 16 bits into registers $4218-$421F. This uses the
 * SAME physical latch line as manual reading, so it DOES reset the serial shift register. However,
 * the 16-bit result is stored in dedicated hardware registers.
 *
 * <p>2. Manual/Old-style Serial Read ($4016/$4017): Software writes $01 then $00 to $4016 to
 * strobe, then reads $4016 repeatedly to shift out bits one at a time.
 *
 * <p>Key hardware behavior: - Auto-joypad read strobes the latch line, which resets the serial
 * shift register (same physical line) - After auto-read completes, the serial shift register has
 * been fully shifted out (all 16 bits consumed by the hardware) - If software then reads $4016
 * without re-strobing, it gets 1s (shift register exhausted) - Software that uses manual reads must
 * strobe again via $4016 write - Games using auto-read just read $4218-$4219 and don't care about
 * $4016
 */
public class SNESController {

    // Button bit masks in SNES hardware format
    public static final int BTN_B = 0x8000;
    public static final int BTN_Y = 0x4000;
    public static final int BTN_SELECT = 0x2000;
    public static final int BTN_START = 0x1000;
    public static final int BTN_UP = 0x0800;
    public static final int BTN_DOWN = 0x0400;
    public static final int BTN_LEFT = 0x0200;
    public static final int BTN_RIGHT = 0x0100;
    public static final int BTN_A = 0x0080;
    public static final int BTN_X = 0x0040;
    public static final int BTN_L = 0x0020;
    public static final int BTN_R = 0x0010;

    // All button masks for each index (for key mapping)
    protected static final int[] BUTTON_MASKS = {
        BTN_B, BTN_Y, BTN_SELECT, BTN_START,
        BTN_UP, BTN_DOWN, BTN_LEFT, BTN_RIGHT,
        BTN_A, BTN_X, BTN_L, BTN_R
    };

    protected static final String[] BUTTON_NAMES = {
        "B", "Y", "Select", "Start",
        "Up", "Down", "Left", "Right",
        "A", "X", "L", "R"
    };

    // Controller state (1 = pressed, in hardware format)
    protected int[] buttonState = new int[2];

    // Serial shift registers for old-style reading ($4016/$4017)
    protected int[] shiftRegister = new int[2];
    protected int[] shiftCount = new int[2];
    protected boolean strobed = false;

    // Keyboard mappings (index 0-11 for each button)
    protected int[][] keyMap = new int[2][12];

    // Controller enabled flags
    protected boolean[] enabled = new boolean[2];

    // Debug
    protected boolean debug = false;

    public SNESController() {
        setupDefaultKeymap();
        enabled[0] = true;
        enabled[1] = false;
        reset();
    }

    protected void setupDefaultKeymap() {
        keyMap[0][0] = KeyEvent.VK_Z; // B
        keyMap[0][1] = KeyEvent.VK_A; // Y
        keyMap[0][2] = KeyEvent.VK_SHIFT; // Select
        keyMap[0][3] = KeyEvent.VK_ENTER; // Start
        keyMap[0][4] = KeyEvent.VK_UP; // Up
        keyMap[0][5] = KeyEvent.VK_DOWN; // Down
        keyMap[0][6] = KeyEvent.VK_LEFT; // Left
        keyMap[0][7] = KeyEvent.VK_RIGHT; // Right
        keyMap[0][8] = KeyEvent.VK_X; // A
        keyMap[0][9] = KeyEvent.VK_S; // X
        keyMap[0][10] = KeyEvent.VK_Q; // L
        keyMap[0][11] = KeyEvent.VK_W; // R

        keyMap[1][0] = KeyEvent.VK_NUMPAD1; // B
        keyMap[1][1] = KeyEvent.VK_NUMPAD7; // Y
        keyMap[1][2] = KeyEvent.VK_NUMPAD0; // Select
        keyMap[1][3] = KeyEvent.VK_ADD; // Start
        keyMap[1][4] = KeyEvent.VK_NUMPAD8; // Up
        keyMap[1][5] = KeyEvent.VK_NUMPAD2; // Down
        keyMap[1][6] = KeyEvent.VK_NUMPAD4; // Left
        keyMap[1][7] = KeyEvent.VK_NUMPAD6; // Right
        keyMap[1][8] = KeyEvent.VK_NUMPAD3; // A
        keyMap[1][9] = KeyEvent.VK_NUMPAD5; // X
        keyMap[1][10] = KeyEvent.VK_DIVIDE; // L
        keyMap[1][11] = KeyEvent.VK_MULTIPLY; // R
    }

    public void reset() {
        buttonState[0] = 0;
        buttonState[1] = 0;
        shiftRegister[0] = 0;
        shiftRegister[1] = 0;
        shiftCount[0] = 0;
        shiftCount[1] = 0;
        strobed = false;
    }

    /**
     * Read 16-bit controller data for auto-joypad read ($4218-$421F). Returns data in SNES hardware
     * format.
     *
     * <p>On real hardware, auto-joypad read strobes the latch line and shifts all 16 bits
     * internally. This has the side effect of consuming the serial shift register (same physical
     * latch line). After auto-read, the serial shift register is exhausted (reads via $4016 return
     * 1).
     *
     * <p>However, games using auto-read don't care about $4016 serial state. Games using manual
     * reads will re-strobe via $4016 write before reading.
     */
    public int read16(int controller) {
        if (controller < 0 || controller > 1) {
            return 0x0000;
        }
        if (!enabled[controller]) {
            return 0x0000;
        }
        int x = buttonState[controller] & 0xFFF0;
        return x;
    }

    /**
     * Perform auto-joypad latch. Called by the SNES during VBlank auto-read.
     *
     * <p>On real hardware this strobes the same physical latch line, which resets the serial shift
     * register. After auto-read completes, the shift register is fully consumed (16 bits shifted
     * out by hardware).
     *
     * <p>This means any subsequent $4016 reads without a manual re-strobe will return 1
     * (exhausted). This is correct hardware behavior.
     */
    public void autoLatch() {
        // Mark serial shift registers as exhausted
        // (auto-read consumed all 16 bits via hardware)
        shiftRegister[0] = 0;
        shiftRegister[1] = 0;
        shiftCount[0] = 16;
        shiftCount[1] = 16;
    }

    /** Get raw button state. */
    public int getButtonState(int controller) {
        if (controller < 0 || controller > 1) {
            return 0;
        }
        if (!enabled[controller]) {
            return 0;
        }
        return buttonState[controller];
    }

    /**
     * Latch controller state for serial reading (strobe high->low transition). Loads the shift
     * registers with current button state. Called when $4016 transitions from 1 to 0.
     */
    public void latch() {
        shiftRegister[0] = buttonState[0] & 0xFFF0;
        shiftRegister[1] = buttonState[1] & 0xFFF0;
        shiftCount[0] = 0;
        shiftCount[1] = 0;
    }

    /**
     * Read one bit from controller (old-style serial read via $4016/$4017).
     *
     * <p>While strobe is HIGH: always returns the current state of B button (bit 15) without
     * advancing the shift register. While strobe is LOW: shifts out bits MSB first one at a time.
     *
     * <p>Bit order: B, Y, Select, Start, Up, Down, Left, Right, A, X, L, R, 0, 0, 0, 0 After all 16
     * bits are read, returns 1.
     */
    public int readSerial(int controller) {
        if (controller < 0 || controller > 1) {
            return 0;
        }
        if (!enabled[controller]) {
            return 0;
        }

        if (strobed) {
            return (buttonState[controller] >> 15) & 1;
        }

        if (shiftCount[controller] >= 16) {
            return 1;
        }

        int bit = (shiftRegister[controller] >> 15) & 1;
        shiftRegister[controller] = (shiftRegister[controller] << 1) & 0xFFFF;
        shiftCount[controller]++;

        return bit;
    }

    /**
     * Set strobe state from $4016 write. When strobe transitions from HIGH to LOW, the shift
     * register is loaded.
     */
    public void setStrobe(boolean strobe) {
        if (this.strobed && !strobe) {
            latch();
        }
        if (strobe) {
            shiftRegister[0] = buttonState[0] & 0xFFF0;
            shiftRegister[1] = buttonState[1] & 0xFFF0;
            shiftCount[0] = 0;
            shiftCount[1] = 0;
        }
        this.strobed = strobe;
    }

    public boolean isStrobed() {
        return strobed;
    }

    // ==================== Keyboard Input ====================
    public void keyPressed(int keyCode) {
        boolean found = false;

        for (int ctrl = 0; ctrl < 2; ctrl++) {
            if (!enabled[ctrl]) {
                continue;
            }

            for (int btn = 0; btn < 12; btn++) {
                if (keyMap[ctrl][btn] == keyCode) {
                    int oldState = buttonState[ctrl];
                    buttonState[ctrl] |= BUTTON_MASKS[btn];
                    found = true;

                    if (debug && oldState != buttonState[ctrl]) {
                        System.out.println(
                                "CTRL: P"
                                        + (ctrl + 1)
                                        + " "
                                        + BUTTON_NAMES[btn]
                                        + " PRESSED (state=$"
                                        + Integer.toHexString(buttonState[ctrl])
                                        + ")");
                    }
                }
            }
        }

        if (debug && !found) {
            System.out.println(
                    "CTRL: Unmapped key " + keyCode + " (" + KeyEvent.getKeyText(keyCode) + ")");
        }
    }

    public void keyReleased(int keyCode) {
        for (int ctrl = 0; ctrl < 2; ctrl++) {
            if (!enabled[ctrl]) {
                continue;
            }

            for (int btn = 0; btn < 12; btn++) {
                if (keyMap[ctrl][btn] == keyCode) {
                    int oldState = buttonState[ctrl];
                    buttonState[ctrl] &= ~BUTTON_MASKS[btn];

                    if (debug && oldState != buttonState[ctrl]) {
                        System.out.println(
                                "CTRL: P"
                                        + (ctrl + 1)
                                        + " "
                                        + BUTTON_NAMES[btn]
                                        + " RELEASED (state=$"
                                        + Integer.toHexString(buttonState[ctrl])
                                        + ")");
                    }
                }
            }
        }
    }

    // ==================== Configuration ====================
    public void setEnabled(int controller, boolean enable) {
        if (controller >= 0 && controller < 2) {
            enabled[controller] = enable;
        }
    }

    public boolean isEnabled(int controller) {
        return (controller >= 0 && controller < 2) ? enabled[controller] : false;
    }

    public void setKeyMapping(int controller, int button, int keyCode) {
        if (controller >= 0 && controller < 2 && button >= 0 && button < 12) {
            keyMap[controller][button] = keyCode;
        }
    }

    public int getKeyMapping(int controller, int button) {
        if (controller >= 0 && controller < 2 && button >= 0 && button < 12) {
            return keyMap[controller][button];
        }
        return 0;
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    public void setButton(int controller, int buttonMask, boolean pressed) {
        if (controller >= 0 && controller < 2) {
            if (pressed) {
                buttonState[controller] |= buttonMask;
            } else {
                buttonState[controller] &= ~buttonMask;
            }
        }
    }

    public String getStateInfo() {
        StringBuilder sb = new StringBuilder();
        for (int c = 0; c < 2; c++) {
            sb.append("P").append(c + 1).append(": ");
            if (!enabled[c]) {
                sb.append("DISABLED");
            } else {
                int state = buttonState[c];
                if (state == 0) {
                    sb.append("(none)");
                } else {
                    if ((state & BTN_UP) != 0) {
                        sb.append("U");
                    }
                    if ((state & BTN_DOWN) != 0) {
                        sb.append("D");
                    }
                    if ((state & BTN_LEFT) != 0) {
                        sb.append("L");
                    }
                    if ((state & BTN_RIGHT) != 0) {
                        sb.append("R");
                    }
                    if ((state & BTN_A) != 0) {
                        sb.append(" A");
                    }
                    if ((state & BTN_B) != 0) {
                        sb.append(" B");
                    }
                    if ((state & BTN_X) != 0) {
                        sb.append(" X");
                    }
                    if ((state & BTN_Y) != 0) {
                        sb.append(" Y");
                    }
                    if ((state & BTN_L) != 0) {
                        sb.append(" L");
                    }
                    if ((state & BTN_R) != 0) {
                        sb.append(" R");
                    }
                    if ((state & BTN_START) != 0) {
                        sb.append(" START");
                    }
                    if ((state & BTN_SELECT) != 0) {
                        sb.append(" SEL");
                    }
                }
            }
            if (c == 0) {
                sb.append(" | ");
            }
        }
        return sb.toString();
    }
}
