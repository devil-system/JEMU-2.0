package jemu.system.coco;

import java.awt.event.KeyEvent;
import jemu.core.device.keyboard.MatrixKeyboard;

/**
 * TRS-80 Color Computer keyboard.
 *
 * Matrix layout (rows = PIA0 PA0-PA6, columns = PIA0 PB0-PB7):
 *
 *          PB0   PB1   PB2   PB3   PB4   PB5   PB6   PB7
 *   PA0:   @     A     B     C     D     E     F     G
 *   PA1:   H     I     J     K     L     M     N     O
 *   PA2:   P     Q     R     S     T     U     V     W
 *   PA3:   X     Y     Z     Up    Dwn   Lft   Rgt   Space
 *   PA4:   0     1     2     3     4     5     6     7
 *   PA5:   8     9     :     ;     ,     -     .     /
 *   PA6:   Ent   Clr   Brk   Alt   Ctr   F1    F2    Shift
 *
 * (CoCo 1/2: columns 3-6 of row PA6 do not exist.)
 */
public class CocoKeyboard extends MatrixKeyboard {

    public CocoKeyboard(int model) {
        super("CoCo Keyboard", 8, 7);

        // Row 0: @ A B C D E F G
        addKeyMapping(KeyEvent.VK_AT, 0, 0);
        addKeyMapping(KeyEvent.VK_A, 1, 0);
        addKeyMapping(KeyEvent.VK_B, 2, 0);
        addKeyMapping(KeyEvent.VK_C, 3, 0);
        addKeyMapping(KeyEvent.VK_D, 4, 0);
        addKeyMapping(KeyEvent.VK_E, 5, 0);
        addKeyMapping(KeyEvent.VK_F, 6, 0);
        addKeyMapping(KeyEvent.VK_G, 7, 0);

        // Row 1: H I J K L M N O
        addKeyMapping(KeyEvent.VK_H, 0, 1);
        addKeyMapping(KeyEvent.VK_I, 1, 1);
        addKeyMapping(KeyEvent.VK_J, 2, 1);
        addKeyMapping(KeyEvent.VK_K, 3, 1);
        addKeyMapping(KeyEvent.VK_L, 4, 1);
        addKeyMapping(KeyEvent.VK_M, 5, 1);
        addKeyMapping(KeyEvent.VK_N, 6, 1);
        addKeyMapping(KeyEvent.VK_O, 7, 1);

        // Row 2: P Q R S T U V W
        addKeyMapping(KeyEvent.VK_P, 0, 2);
        addKeyMapping(KeyEvent.VK_Q, 1, 2);
        addKeyMapping(KeyEvent.VK_R, 2, 2);
        addKeyMapping(KeyEvent.VK_S, 3, 2);
        addKeyMapping(KeyEvent.VK_T, 4, 2);
        addKeyMapping(KeyEvent.VK_U, 5, 2);
        addKeyMapping(KeyEvent.VK_V, 6, 2);
        addKeyMapping(KeyEvent.VK_W, 7, 2);

        // Row 3: X Y Z Up Dwn Lft Rgt Space
        addKeyMapping(KeyEvent.VK_X, 0, 3);
        addKeyMapping(KeyEvent.VK_Y, 1, 3);
        addKeyMapping(KeyEvent.VK_Z, 2, 3);
        addKeyMapping(KeyEvent.VK_UP, 3, 3);
        addKeyMapping(KeyEvent.VK_DOWN, 4, 3);
        addKeyMapping(KeyEvent.VK_LEFT, 5, 3);
        addKeyMapping(KeyEvent.VK_RIGHT, 6, 3);
        addKeyMapping(KeyEvent.VK_SPACE, 7, 3);

        // Row 4: 0 1 2 3 4 5 6 7
        addKeyMapping(KeyEvent.VK_0, 0, 4);
        addKeyMapping(KeyEvent.VK_1, 1, 4);
        addKeyMapping(KeyEvent.VK_2, 2, 4);
        addKeyMapping(KeyEvent.VK_3, 3, 4);
        addKeyMapping(KeyEvent.VK_4, 4, 4);
        addKeyMapping(KeyEvent.VK_5, 5, 4);
        addKeyMapping(KeyEvent.VK_6, 6, 4);
        addKeyMapping(KeyEvent.VK_7, 7, 4);

        // Row 5: 8 9 : ; , - . /
        addKeyMapping(KeyEvent.VK_8, 0, 5);
        addKeyMapping(KeyEvent.VK_9, 1, 5);
        addKeyMapping(KeyEvent.VK_COLON, 2, 5);
        addKeyMapping(KeyEvent.VK_SEMICOLON, 3, 5);
        addKeyMapping(KeyEvent.VK_COMMA, 4, 5);
        addKeyMapping(KeyEvent.VK_MINUS, 5, 5);
        addKeyMapping(KeyEvent.VK_PERIOD, 6, 5);
        addKeyMapping(KeyEvent.VK_SLASH, 7, 5);

        // Row 6: Enter Clear Break [Alt Ctr F1 F2] Shift
        addKeyMapping(KeyEvent.VK_ENTER, 0, 6);
        addKeyMapping(KeyEvent.VK_HOME, 1, 6);      // CLEAR
        addKeyMapping(KeyEvent.VK_ESCAPE, 2, 6);    // BREAK
        if (model == CocoMemory.MODEL_3) {
            addKeyMapping(KeyEvent.VK_ALT, 3, 6);
            addKeyMapping(KeyEvent.VK_CONTROL, 4, 6);
            addKeyMapping(KeyEvent.VK_F1, 5, 6);
            addKeyMapping(KeyEvent.VK_F2, 6, 6);
        }
        addKeyMapping(KeyEvent.VK_SHIFT, 7, 6);
        addKeyMapping(KeyEvent.VK_SHIFT, 7, 6);     // both shifts hit the same key

        // Convenience mappings
        // Backspace behaves like the LEFT (rubout) key on the CoCo
        addKeyMapping(KeyEvent.VK_BACK_SPACE, 5, 3);
        // Numpad -> main row
        addKeyMapping(KeyEvent.VK_NUMPAD0, 0, 4);
        addKeyMapping(KeyEvent.VK_NUMPAD1, 1, 4);
        addKeyMapping(KeyEvent.VK_NUMPAD2, 2, 4);
        addKeyMapping(KeyEvent.VK_NUMPAD3, 3, 4);
        addKeyMapping(KeyEvent.VK_NUMPAD4, 4, 4);
        addKeyMapping(KeyEvent.VK_NUMPAD5, 5, 4);
        addKeyMapping(KeyEvent.VK_NUMPAD6, 6, 4);
        addKeyMapping(KeyEvent.VK_NUMPAD7, 7, 4);
        addKeyMapping(KeyEvent.VK_NUMPAD8, 0, 5);
        addKeyMapping(KeyEvent.VK_NUMPAD9, 1, 5);
        // German keyboard help
        addKeyMapping(KeyEvent.VK_BACK_QUOTE, 0, 0);  // ` -> @
        addKeyMapping(0xDF, 5, 5);                     // ss -> -
        addKeyMapping(KeyEvent.VK_LESS, 4, 5);         // < -> ,
        addKeyMapping(KeyEvent.VK_GREATER, 6, 5);      // > -> .
        addKeyMapping(KeyEvent.VK_QUOTE, 7, 4);        // ' -> 7

        reset();
    }
}
