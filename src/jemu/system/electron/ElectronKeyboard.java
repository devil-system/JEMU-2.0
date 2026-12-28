/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Acorn Electron 14-row by 4-column keyboard matrix.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.electron;

import java.awt.event.KeyEvent;
import jemu.core.device.keyboard.MatrixKeyboard;

/**
 * Acorn Electron 14-row by 4-column keyboard matrix.
 *
 * <p>The ULA drives one or more active-low row lines with A13..A0 while the four column inputs are
 * returned through sideways-ROM slots 8 and 9. The matrix wiring below follows
 * ElectronFpga/src/common/ps2kybrd/keyboard.vhd.
 */
public final class ElectronKeyboard extends MatrixKeyboard {

    public ElectronKeyboard() {
        super("Acorn Electron Keyboard", 4, 14);
        addKeyMapping(KeyEvent.VK_RIGHT, 0, 0);
        addKeyMapping(KeyEvent.VK_END, 1, 0);
        addKeyMapping(KeyEvent.VK_SPACE, 3, 0);

        addKeyMapping(KeyEvent.VK_LEFT, 0, 1);
        addKeyMapping(KeyEvent.VK_DOWN, 1, 1);
        addKeyMapping(KeyEvent.VK_CLOSE_BRACKET, 1, 1);
        addKeyMapping(KeyEvent.VK_ENTER, 2, 1);
        addKeyMapping(KeyEvent.VK_BACK_SPACE, 3, 1);
        addKeyMapping(KeyEvent.VK_DELETE, 3, 1);

        addKeyMapping(KeyEvent.VK_MINUS, 0, 2);
        addKeyMapping(KeyEvent.VK_EQUALS, 0, 2);
        addKeyMapping(KeyEvent.VK_UP, 1, 2);
        addKeyMapping(KeyEvent.VK_OPEN_BRACKET, 1, 2);
        addKeyMapping(KeyEvent.VK_QUOTE, 2, 2);

        addKeyMapping(KeyEvent.VK_0, 0, 3);
        addKeyMapping(KeyEvent.VK_P, 1, 3);
        addKeyMapping(KeyEvent.VK_SEMICOLON, 2, 3);
        addKeyMapping(KeyEvent.VK_SLASH, 3, 3);

        addKeyMapping(KeyEvent.VK_9, 0, 4);
        addKeyMapping(KeyEvent.VK_O, 1, 4);
        addKeyMapping(KeyEvent.VK_L, 2, 4);
        addKeyMapping(KeyEvent.VK_PERIOD, 3, 4);

        addKeyMapping(KeyEvent.VK_8, 0, 5);
        addKeyMapping(KeyEvent.VK_I, 1, 5);
        addKeyMapping(KeyEvent.VK_K, 2, 5);
        addKeyMapping(KeyEvent.VK_COMMA, 3, 5);

        addKeyMapping(KeyEvent.VK_7, 0, 6);
        addKeyMapping(KeyEvent.VK_U, 1, 6);
        addKeyMapping(KeyEvent.VK_J, 2, 6);
        addKeyMapping(KeyEvent.VK_M, 3, 6);

        addKeyMapping(KeyEvent.VK_6, 0, 7);
        addKeyMapping(KeyEvent.VK_Y, 1, 7);
        addKeyMapping(KeyEvent.VK_H, 2, 7);
        addKeyMapping(KeyEvent.VK_N, 3, 7);

        addKeyMapping(KeyEvent.VK_5, 0, 8);
        addKeyMapping(KeyEvent.VK_T, 1, 8);
        addKeyMapping(KeyEvent.VK_G, 2, 8);
        addKeyMapping(KeyEvent.VK_B, 3, 8);

        addKeyMapping(KeyEvent.VK_4, 0, 9);
        addKeyMapping(KeyEvent.VK_R, 1, 9);
        addKeyMapping(KeyEvent.VK_F, 2, 9);
        addKeyMapping(KeyEvent.VK_V, 3, 9);

        addKeyMapping(KeyEvent.VK_3, 0, 10);
        addKeyMapping(KeyEvent.VK_E, 1, 10);
        addKeyMapping(KeyEvent.VK_D, 2, 10);
        addKeyMapping(KeyEvent.VK_C, 3, 10);

        addKeyMapping(KeyEvent.VK_2, 0, 11);
        addKeyMapping(KeyEvent.VK_W, 1, 11);
        addKeyMapping(KeyEvent.VK_S, 2, 11);
        addKeyMapping(KeyEvent.VK_X, 3, 11);

        addKeyMapping(KeyEvent.VK_1, 0, 12);
        addKeyMapping(KeyEvent.VK_Q, 1, 12);
        addKeyMapping(KeyEvent.VK_A, 2, 12);
        addKeyMapping(KeyEvent.VK_Z, 3, 12);

        addKeyMapping(KeyEvent.VK_ESCAPE, 0, 13);
        addKeyMapping(KeyEvent.VK_CAPS_LOCK, 1, 13);
        addKeyMapping(KeyEvent.VK_CONTROL, 2, 13);
        addKeyMapping(KeyEvent.VK_SHIFT, 3, 13);
        reset();
    }

    /** Return the four active-low column inputs for CPU address A13..A0. */
    public int readColumns(int rowAddress) {
        rowAddress &= 0x3fff;
        int columns = 0x0f;
        for (int row = 0; row < 14; row++) {
            if ((rowAddress & (1 << row)) == 0) {
                for (int col = 0; col < 4; col++) {
                    if (isKeyPressed(col, row)) {
                        columns &= ~(1 << col);
                    }
                }
            }
        }
        return columns & 0x0f;
    }

    /** The ULA returns one in a low-nibble bit when that key is depressed. */
    public int readULA(int rowAddress) {
        return readColumns(rowAddress) ^ 0x0f;
    }
}
