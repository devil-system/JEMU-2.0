/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Exact 8-column by 6-row matrix used by the Mattel Aquarius ROM.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.aquarius;

import java.awt.event.KeyEvent;
import java.util.Arrays;
import jemu.core.device.keyboard.MatrixKeyboard;

/** Exact 8-column by 6-row matrix used by the Mattel Aquarius ROM. */
public final class AquariusKeyboard extends MatrixKeyboard {
    private static final int[] KEY_MAP = new int[48];

    static {
        Arrays.fill(KEY_MAP, -1);
        // D0: = - 9 8 6 5 3 2
        mapRow(
                0,
                KeyEvent.VK_EQUALS,
                KeyEvent.VK_MINUS,
                KeyEvent.VK_9,
                KeyEvent.VK_8,
                KeyEvent.VK_6,
                KeyEvent.VK_5,
                KeyEvent.VK_3,
                KeyEvent.VK_2);
        // D1: backspace / O I Y T E W
        mapRow(
                1,
                KeyEvent.VK_BACK_SPACE,
                KeyEvent.VK_SLASH,
                KeyEvent.VK_O,
                KeyEvent.VK_I,
                KeyEvent.VK_Y,
                KeyEvent.VK_T,
                KeyEvent.VK_E,
                KeyEvent.VK_W);
        // D2: : 0 K 7 G 4 S 1
        mapRow(
                2,
                KeyEvent.VK_QUOTE,
                KeyEvent.VK_0,
                KeyEvent.VK_K,
                KeyEvent.VK_7,
                KeyEvent.VK_G,
                KeyEvent.VK_4,
                KeyEvent.VK_S,
                KeyEvent.VK_1);
        // D3: RETURN P M U V R Z Q
        mapRow(
                3,
                KeyEvent.VK_ENTER,
                KeyEvent.VK_P,
                KeyEvent.VK_M,
                KeyEvent.VK_U,
                KeyEvent.VK_V,
                KeyEvent.VK_R,
                KeyEvent.VK_Z,
                KeyEvent.VK_Q);
        // D4: ; L N H C D SPACE SHIFT
        mapRow(
                4,
                KeyEvent.VK_SEMICOLON,
                KeyEvent.VK_L,
                KeyEvent.VK_N,
                KeyEvent.VK_H,
                KeyEvent.VK_C,
                KeyEvent.VK_D,
                KeyEvent.VK_SPACE,
                KeyEvent.VK_SHIFT);
        // D5: . , J B F X A CTRL
        mapRow(
                5,
                KeyEvent.VK_PERIOD,
                KeyEvent.VK_COMMA,
                KeyEvent.VK_J,
                KeyEvent.VK_B,
                KeyEvent.VK_F,
                KeyEvent.VK_X,
                KeyEvent.VK_A,
                KeyEvent.VK_CONTROL);
    }

    private static void mapRow(int row, int... keys) {
        for (int col = 0; col < keys.length; col++) KEY_MAP[row * 8 + col] = keys[col];
    }

    public AquariusKeyboard() {
        super("Aquarius Keyboard", 8, 6);
        addKeyMappings(KEY_MAP);
        reset();
    }

    /**
     * @param highAddress upper eight address lines; a zero bit selects the corresponding matrix
     *     column.
     * @return active-low rows on D0..D5 and pulled-up D6/D7.
     */
    public int readRows(int highAddress) {
        int result = 0x3f;
        boolean selected = false;
        for (int col = 0; col < 8; col++) {
            if ((highAddress & (1 << col)) != 0) continue;
            selected = true;
            for (int row = 0; row < 6; row++) if (isKeyPressed(col, row)) result &= ~(1 << row);
        }
        return selected ? result | 0xc0 : 0xff;
    }
}
