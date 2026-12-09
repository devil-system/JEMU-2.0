// =============================================================================
// FILE: jemu/system/c16/C16Keyboard.java
// =============================================================================
package jemu.system.c16;

import java.awt.event.*;
import jemu.core.device.keyboard.*;

/**
 * C16/Plus4 8×8 keyboard matrix.
 *
 * PIO2 at $FD30 selects columns (active low).
 * TED $FF08 read returns rows (active low).
 *
 * Matrix (accent keys omitted):
 *
 *         Col0     Col1     Col2     Col3     Col4     Col5     Col6     Col7
 * Row 0:  DEL      RETURN   £(F4)    HELP     F1       F2       F3       @
 * Row 1:  3        W        A        4        Z        S        E        SHIFT
 * Row 2:  5        R        D        6        C        F        T        X
 * Row 3:  7        Y        G        8        B        H        U        V
 * Row 4:  9        I        J        0        M        K        O        N
 * Row 5:  DOWN     P        L        UP       .        :        -        ,
 * Row 6:  LEFT     *        ;        RIGHT    ESC      =        +        /
 * Row 7:  1        HOME     CTRL     2        SPACE    C=       Q        RUN/STOP
 */
public class C16Keyboard extends MatrixKeyboard {

    protected int[] rowState = new int[8];

    protected static final int[] KEY_MAP = {
        // Row 0
        KeyEvent.VK_BACK_SPACE, KeyEvent.VK_ENTER, KeyEvent.VK_F4, KeyEvent.VK_F8,
        KeyEvent.VK_F1, KeyEvent.VK_F2, KeyEvent.VK_F3, KeyEvent.VK_AT,

        // Row 1
        KeyEvent.VK_3, KeyEvent.VK_W, KeyEvent.VK_A, KeyEvent.VK_4,
        KeyEvent.VK_Z, KeyEvent.VK_S, KeyEvent.VK_E, KeyEvent.VK_SHIFT,

        // Row 2
        KeyEvent.VK_5, KeyEvent.VK_R, KeyEvent.VK_D, KeyEvent.VK_6,
        KeyEvent.VK_C, KeyEvent.VK_F, KeyEvent.VK_T, KeyEvent.VK_X,

        // Row 3
        KeyEvent.VK_7, KeyEvent.VK_Y, KeyEvent.VK_G, KeyEvent.VK_8,
        KeyEvent.VK_B, KeyEvent.VK_H, KeyEvent.VK_U, KeyEvent.VK_V,

        // Row 4
        KeyEvent.VK_9, KeyEvent.VK_I, KeyEvent.VK_J, KeyEvent.VK_0,
        KeyEvent.VK_M, KeyEvent.VK_K, KeyEvent.VK_O, KeyEvent.VK_N,

        // Row 5
        KeyEvent.VK_DOWN, KeyEvent.VK_P, KeyEvent.VK_L, KeyEvent.VK_UP,
        KeyEvent.VK_PERIOD, KeyEvent.VK_SEMICOLON, KeyEvent.VK_MINUS, KeyEvent.VK_COMMA,

        // Row 6
        KeyEvent.VK_LEFT, KeyEvent.VK_CLOSE_BRACKET, KeyEvent.VK_QUOTE, KeyEvent.VK_RIGHT,
        KeyEvent.VK_ESCAPE, KeyEvent.VK_EQUALS, KeyEvent.VK_OPEN_BRACKET, KeyEvent.VK_SLASH,

        // Row 7
        KeyEvent.VK_1, KeyEvent.VK_HOME, KeyEvent.VK_CONTROL, KeyEvent.VK_2,
        KeyEvent.VK_SPACE, KeyEvent.VK_ALT, KeyEvent.VK_Q, KeyEvent.VK_END
    };

    public C16Keyboard() {
        super("C16/Plus4 Keyboard", 8, 8);
        for (int i = 0; i < 8; i++) rowState[i] = 0xff;
        addKeyMappings(KEY_MAP);
    }

    @Override
    protected void keyChanged(int col, int row, int oldValue, int newValue) {
        if (row < 0 || row >= 8 || col < 0 || col >= 8) return;

        if (newValue != 0) {
            rowState[row] &= ~(1 << col);
        } else {
            rowState[row] |= (1 << col);
        }
    }

    public int getRowState(int row) {
        return (row >= 0 && row < 8) ? rowState[row] : 0xff;
    }

    @Override
    public void reset() {
        super.reset();
        for (int i = 0; i < 8; i++) rowState[i] = 0xff;
    }
}