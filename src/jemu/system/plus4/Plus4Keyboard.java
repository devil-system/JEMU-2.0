package jemu.system.plus4;

import java.awt.event.*;
import jemu.core.device.keyboard.*;

/**
 * Plus/4 (C16) Keyboard Emulation
 *
 * The Plus/4 has an 8x8 keyboard matrix scanned through:
 * - $FD30: Column select (active low)
 * - $FF08: Row data (active low)
 *
 * Matrix layout (accent via $FD30):
 *         Col0($FE) Col1($FD) Col2($FB) Col3($F7) Col4($EF) Col5($DF) Col6($BF) Col7($7F)
 * Row0($FE): Inst/Del  3        5         7         9         Down      Left      1
 * Row1($FD): Return    W        R         Y         I         P         *         Clr/Home
 * Row2($FB): £         A        D         G         J         L         ;         Ctrl
 * Row3($F7): Help/F7   4        6         8         0         Up        Right     2
 * Row4($EF): F1/F4     Z        C         B         M         .         Esc       Space
 * Row5($DF): F2/F5     S        F         H         K         :         =         C=
 * Row6($BF): F3/F6     E        T         U         O         -         +         Q
 * Row7($7F): @         Shift    X         V         N         ,         /         Run/Stop
 */
public class Plus4Keyboard extends MatrixKeyboard {

    // Key map: maps Java VK codes to (col, row) positions
    // Layout: row0col0, row0col1, ... row0col7, row1col0, ... row7col7
    protected static final int[] KEY_MAP = {
        // Row 0: Inst/Del, 3, 5, 7, 9, Down, Left, 1
        KeyEvent.VK_BACK_SPACE, KeyEvent.VK_3, KeyEvent.VK_5, KeyEvent.VK_7,
        KeyEvent.VK_9, KeyEvent.VK_DOWN, KeyEvent.VK_LEFT, KeyEvent.VK_1,

        // Row 1: Return, W, R, Y, I, P, *, Clr/Home
        KeyEvent.VK_ENTER, KeyEvent.VK_W, KeyEvent.VK_R, KeyEvent.VK_Y,
        KeyEvent.VK_I, KeyEvent.VK_P, KeyEvent.VK_INSERT, KeyEvent.VK_HOME,

        // Row 2: £, A, D, G, J, L, ;, Ctrl
        KeyEvent.VK_DELETE, KeyEvent.VK_A, KeyEvent.VK_D, KeyEvent.VK_G,
        KeyEvent.VK_J, KeyEvent.VK_L, KeyEvent.VK_SEMICOLON, KeyEvent.VK_CONTROL,

        // Row 3: Help/F7, 4, 6, 8, 0, Up, Right, 2
        KeyEvent.VK_F7, KeyEvent.VK_4, KeyEvent.VK_6, KeyEvent.VK_8,
        KeyEvent.VK_0, KeyEvent.VK_UP, KeyEvent.VK_RIGHT, KeyEvent.VK_2,

        // Row 4: F1/F4, Z, C, B, M, ., Esc, Space
        KeyEvent.VK_F1, KeyEvent.VK_Z, KeyEvent.VK_C, KeyEvent.VK_B,
        KeyEvent.VK_M, KeyEvent.VK_PERIOD, KeyEvent.VK_ESCAPE, KeyEvent.VK_SPACE,

        // Row 5: F2/F5, S, F, H, K, :, =, C= (Alt)
        KeyEvent.VK_F2, KeyEvent.VK_S, KeyEvent.VK_F, KeyEvent.VK_H,
        KeyEvent.VK_K, KeyEvent.VK_QUOTE, KeyEvent.VK_EQUALS, KeyEvent.VK_ALT,

        // Row 6: F3/F6, E, T, U, O, -, +, Q
        KeyEvent.VK_F3, KeyEvent.VK_E, KeyEvent.VK_T, KeyEvent.VK_U,
        KeyEvent.VK_O, KeyEvent.VK_MINUS, KeyEvent.VK_CLOSE_BRACKET, KeyEvent.VK_Q,

        // Row 7: @, Shift, X, V, N, ,, /, Run/Stop
        KeyEvent.VK_OPEN_BRACKET, KeyEvent.VK_SHIFT, KeyEvent.VK_X, KeyEvent.VK_V,
        KeyEvent.VK_N, KeyEvent.VK_COMMA, KeyEvent.VK_SLASH, KeyEvent.VK_END
    };

    // ==================== Internal keyboard matrix ====================
    protected int[] matrixBytes = new int[8];

    // ==================== Constructor ====================
    public Plus4Keyboard() {
        super("Plus/4 Keyboard", 8, 8);

        // Initialize matrix to all released
        for (int i = 0; i < 8; i++) {
            matrixBytes[i] = 0xFF;
        }

        addKeyMappings(KEY_MAP);

        // Add additional key mappings
        addKeyMapping(KeyEvent.VK_F4, 0, 4);  // F4 = Shift+F1
        addKeyMapping(KeyEvent.VK_F5, 0, 5);  // F5 = Shift+F2
        addKeyMapping(KeyEvent.VK_F6, 0, 6);  // F6 = Shift+F3
        addKeyMapping(KeyEvent.VK_F8, 0, 3);  // F8 = Shift+Help
        addKeyMapping(KeyEvent.VK_TAB, 7, 5); // Tab = C= key alternative
    }

    // ==================== Matrix reading for TED ====================
    /**
     * Read keyboard matrix based on column selection.
     * columnSelect: active-low column bits written to $FD30
     * Returns: active-low row data (0 = pressed)
     */
    public int readMatrix(int columnSelect) {
        int result = 0xFF;

        for (int col = 0; col < 8; col++) {
            if ((columnSelect & (1 << col)) == 0) {
                // This column is selected (active low)
                result &= matrixBytes[col];
            }
        }

        return result;
    }

    // ==================== Key state changes ====================
    @Override
    protected void keyChanged(int col, int row, int oldValue, int newValue) {
        if (col >= 0 && col < 8 && row >= 0 && row < 8) {
            if (newValue != 0) {
                // Key pressed: clear the bit
                matrixBytes[col] &= ~(1 << row);
            } else {
                // Key released: set the bit
                matrixBytes[col] |= (1 << row);
            }
        }
    }

    // ==================== Reset ====================
    @Override
    public void reset() {
        super.reset();
        for (int i = 0; i < 8; i++) {
            matrixBytes[i] = 0xFF;
        }
    }
}