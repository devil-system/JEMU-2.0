/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Dragon 32/64 keyboard matrix.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.dragon;

import java.awt.event.KeyEvent;
import jemu.system.coco.CocoKeyboard;
import jemu.system.coco.CocoMemory;

/**
 * Dragon 32/64 keyboard matrix.
 *
 * <p>Dragon and CoCo use the same PIA matrix wiring but arrange the first six rows differently.
 * PIA0 PB selects a column and PIA0 PA reads the row.
 */
public class DragonKeyboard extends CocoKeyboard {

    public DragonKeyboard() {
        // Reuse the CoCo keyboard device type so it can be attached to the
        // common CoCo/Dragon computer core, then replace its mappings with
        // the Dragon row order.
        super(CocoMemory.MODEL_1);
        mappings.clear();
        reset();

        // Dragon row 0: 0 1 2 3 4 5 6 7
        addKeyMapping(KeyEvent.VK_0, 0, 0);
        addKeyMapping(KeyEvent.VK_1, 1, 0);
        addKeyMapping(KeyEvent.VK_2, 2, 0);
        addKeyMapping(KeyEvent.VK_3, 3, 0);
        addKeyMapping(KeyEvent.VK_4, 4, 0);
        addKeyMapping(KeyEvent.VK_5, 5, 0);
        addKeyMapping(KeyEvent.VK_6, 6, 0);
        addKeyMapping(KeyEvent.VK_7, 7, 0);

        // Dragon row 1: 8 9 : ; , - . /
        addKeyMapping(KeyEvent.VK_8, 0, 1);
        addKeyMapping(KeyEvent.VK_9, 1, 1);
        addKeyMapping(KeyEvent.VK_COLON, 2, 1);
        addKeyMapping(KeyEvent.VK_SEMICOLON, 3, 1);
        addKeyMapping(KeyEvent.VK_COMMA, 4, 1);
        addKeyMapping(KeyEvent.VK_MINUS, 5, 1);
        addKeyMapping(KeyEvent.VK_PERIOD, 6, 1);
        addKeyMapping(KeyEvent.VK_SLASH, 7, 1);

        // Dragon row 2: @ A B C D E F G
        addKeyMapping(KeyEvent.VK_AT, 0, 2);
        addKeyMapping(KeyEvent.VK_A, 1, 2);
        addKeyMapping(KeyEvent.VK_B, 2, 2);
        addKeyMapping(KeyEvent.VK_C, 3, 2);
        addKeyMapping(KeyEvent.VK_D, 4, 2);
        addKeyMapping(KeyEvent.VK_E, 5, 2);
        addKeyMapping(KeyEvent.VK_F, 6, 2);
        addKeyMapping(KeyEvent.VK_G, 7, 2);

        // Dragon row 3: H I J K L M N O
        addKeyMapping(KeyEvent.VK_H, 0, 3);
        addKeyMapping(KeyEvent.VK_I, 1, 3);
        addKeyMapping(KeyEvent.VK_J, 2, 3);
        addKeyMapping(KeyEvent.VK_K, 3, 3);
        addKeyMapping(KeyEvent.VK_L, 4, 3);
        addKeyMapping(KeyEvent.VK_M, 5, 3);
        addKeyMapping(KeyEvent.VK_N, 6, 3);
        addKeyMapping(KeyEvent.VK_O, 7, 3);

        // Dragon row 4: P Q R S T U V W
        addKeyMapping(KeyEvent.VK_P, 0, 4);
        addKeyMapping(KeyEvent.VK_Q, 1, 4);
        addKeyMapping(KeyEvent.VK_R, 2, 4);
        addKeyMapping(KeyEvent.VK_S, 3, 4);
        addKeyMapping(KeyEvent.VK_T, 4, 4);
        addKeyMapping(KeyEvent.VK_U, 5, 4);
        addKeyMapping(KeyEvent.VK_V, 6, 4);
        addKeyMapping(KeyEvent.VK_W, 7, 4);

        // Dragon row 5: X Y Z arrows Space
        addKeyMapping(KeyEvent.VK_X, 0, 5);
        addKeyMapping(KeyEvent.VK_Y, 1, 5);
        addKeyMapping(KeyEvent.VK_Z, 2, 5);
        addKeyMapping(KeyEvent.VK_UP, 3, 5);
        addKeyMapping(KeyEvent.VK_DOWN, 4, 5);
        addKeyMapping(KeyEvent.VK_LEFT, 5, 5);
        addKeyMapping(KeyEvent.VK_RIGHT, 6, 5);
        addKeyMapping(KeyEvent.VK_SPACE, 7, 5);

        // Dragon row 6: Enter, Clear, Break, unused, Shift
        addKeyMapping(KeyEvent.VK_ENTER, 0, 6);
        addKeyMapping(KeyEvent.VK_HOME, 1, 6);
        addKeyMapping(KeyEvent.VK_ESCAPE, 2, 6);
        addKeyMapping(KeyEvent.VK_SHIFT, 7, 6);

        // Convenience mappings used by JEMU's host keyboard layouts.
        addKeyMapping(KeyEvent.VK_BACK_SPACE, 5, 5);
        addKeyMapping(KeyEvent.VK_NUMPAD0, 0, 0);
        addKeyMapping(KeyEvent.VK_NUMPAD1, 1, 0);
        addKeyMapping(KeyEvent.VK_NUMPAD2, 2, 0);
        addKeyMapping(KeyEvent.VK_NUMPAD3, 3, 0);
        addKeyMapping(KeyEvent.VK_NUMPAD4, 4, 0);
        addKeyMapping(KeyEvent.VK_NUMPAD5, 5, 0);
        addKeyMapping(KeyEvent.VK_NUMPAD6, 6, 0);
        addKeyMapping(KeyEvent.VK_NUMPAD7, 7, 0);
        addKeyMapping(KeyEvent.VK_NUMPAD8, 0, 1);
        addKeyMapping(KeyEvent.VK_NUMPAD9, 1, 1);
        addKeyMapping(KeyEvent.VK_BACK_QUOTE, 0, 2);
        reset();
    }
}
