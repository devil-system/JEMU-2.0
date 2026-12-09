package jemu.system.trs80;

import java.awt.event.*;
import jemu.core.device.keyboard.*;

/**
 * TRS-80 Model I Keyboard.
 * 
 * Memory-mapped at 0x3800-0x3BFF.
 * 8 rows x 8 columns, address bits select rows.
 *
 * @author Richard Wilson
 */
public class Keyboard extends MatrixKeyboard {
    
    // Keyboard layout: 8 rows x 8 columns
    // Row 0: @  A  B  C  D  E  F  G
    // Row 1: H  I  J  K  L  M  N  O
    // Row 2: P  Q  R  S  T  U  V  W
    // Row 3: X  Y  Z  -  -  -  -  -
    // Row 4: 0  1  2  3  4  5  6  7
    // Row 5: 8  9  :  ;  ,  -  .  /
    // Row 6: ENTER  CLEAR  BREAK  UP  DOWN  LEFT  RIGHT  SPACE
    // Row 7: SHIFT  -  -  -  -  -  -  -
    
    protected static final int[] KEY_MAP = {
        // Row 0: @, A-G
        KeyEvent.VK_AT,      KeyEvent.VK_A,       KeyEvent.VK_B,       KeyEvent.VK_C,
        KeyEvent.VK_D,       KeyEvent.VK_E,       KeyEvent.VK_F,       KeyEvent.VK_G,
        
        // Row 1: H-O
        KeyEvent.VK_H,       KeyEvent.VK_I,       KeyEvent.VK_J,       KeyEvent.VK_K,
        KeyEvent.VK_L,       KeyEvent.VK_M,       KeyEvent.VK_N,       KeyEvent.VK_O,
        
        // Row 2: P-W
        KeyEvent.VK_P,       KeyEvent.VK_Q,       KeyEvent.VK_R,       KeyEvent.VK_S,
        KeyEvent.VK_T,       KeyEvent.VK_U,       KeyEvent.VK_V,       KeyEvent.VK_W,
        
        // Row 3: X, Y, Z, (unused)
        KeyEvent.VK_X,       KeyEvent.VK_Y,       KeyEvent.VK_Z,       -1,
        -1,                  -1,                  -1,                  -1,
        
        // Row 4: 0-7
        KeyEvent.VK_0,       KeyEvent.VK_1,       KeyEvent.VK_2,       KeyEvent.VK_3,
        KeyEvent.VK_4,       KeyEvent.VK_5,       KeyEvent.VK_6,       KeyEvent.VK_7,
        
        // Row 5: 8, 9, :, ;, ,, -, ., /
        KeyEvent.VK_8,       KeyEvent.VK_9,       KeyEvent.VK_COLON,   KeyEvent.VK_SEMICOLON,
        KeyEvent.VK_COMMA,   KeyEvent.VK_MINUS,   KeyEvent.VK_PERIOD,  KeyEvent.VK_SLASH,
        
        // Row 6: ENTER, CLEAR, BREAK, UP, DOWN, LEFT, RIGHT, SPACE
        KeyEvent.VK_ENTER,   KeyEvent.VK_HOME,    KeyEvent.VK_ESCAPE,  KeyEvent.VK_UP,
        KeyEvent.VK_DOWN,    KeyEvent.VK_LEFT,    KeyEvent.VK_RIGHT,   KeyEvent.VK_SPACE,
        
        // Row 7: SHIFT, (unused)
        KeyEvent.VK_SHIFT,   -1,                  -1,                  -1,
        -1,                  -1,                  -1,                  -1
    };
    
    protected int[] rowState = new int[8];
    
    public Keyboard() {
        super("TRS-80 Keyboard", 8, 8);
        
        // Add standard key mappings
        addKeyMappings(KEY_MAP);
        
        // ========================================
        // Additional convenience mappings
        // ========================================
        
        // Navigation keys
        addKeyMapping(KeyEvent.VK_BACK_SPACE, 5, 6);  // LEFT ARROW
        addKeyMapping(KeyEvent.VK_DELETE, 1, 6);      // CLEAR
        addKeyMapping(KeyEvent.VK_TAB, 6, 6);         // RIGHT ARROW
        
        // Function keys
        addKeyMapping(KeyEvent.VK_F1, 1, 6);          // CLEAR
        addKeyMapping(KeyEvent.VK_F2, 2, 6);          // BREAK
        
        // Modifier keys
        addKeyMapping(KeyEvent.VK_CONTROL, 0, 7);     // SHIFT
        addKeyMapping(KeyEvent.VK_ALT, 0, 7);         // SHIFT
        
        // ========================================
        // Numpad numbers
        // ========================================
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
        
        // Numpad operators
        addKeyMapping(KeyEvent.VK_SUBTRACT, 5, 5);    // -
        addKeyMapping(KeyEvent.VK_ADD, 3, 5);         // + -> ; (SHIFT+; = +)
        addKeyMapping(KeyEvent.VK_MULTIPLY, 2, 5);    // * -> : (SHIFT+: = *)
        addKeyMapping(KeyEvent.VK_DIVIDE, 7, 5);      // /
        addKeyMapping(KeyEvent.VK_DECIMAL, 6, 5);     // .
        
        // ========================================
        // Symbol alternatives for German/UK keyboards
        // ========================================
        
        // Backquote/Grave -> @ (für Tastaturen ohne @ Taste)
        addKeyMapping(KeyEvent.VK_BACK_QUOTE, 0, 0);  // ` -> @
        
        // German ß -> -
        addKeyMapping(0xDF, 5, 5);                    // ß -> -
        
        // Brackets (keine direkte TRS-80 Entsprechung)
        addKeyMapping(KeyEvent.VK_OPEN_BRACKET, 0, 5);   // [ -> 8
        addKeyMapping(KeyEvent.VK_CLOSE_BRACKET, 1, 5);  // ] -> 9
        
        // Equals -> ; (SHIFT+; = +, aber = selbst nicht verfügbar)
        addKeyMapping(KeyEvent.VK_EQUALS, 5, 5);      // = -> -
        
        // Quote keys
        addKeyMapping(KeyEvent.VK_QUOTE, 7, 4);       // ' -> 7
        
        // Page navigation
        addKeyMapping(KeyEvent.VK_PAGE_UP, 3, 6);     // PageUp -> UP
        addKeyMapping(KeyEvent.VK_PAGE_DOWN, 4, 6);   // PageDown -> DOWN
        addKeyMapping(KeyEvent.VK_END, 1, 6);         // End -> CLEAR
        addKeyMapping(KeyEvent.VK_INSERT, 6, 6);      // Insert -> RIGHT
        
        // Less/Greater than (German keyboard)
        addKeyMapping(KeyEvent.VK_LESS, 4, 5);        // < -> ,
        addKeyMapping(KeyEvent.VK_GREATER, 6, 5);     // > -> .
        
        // Number sign (German keyboard # key)
        addKeyMapping(KeyEvent.VK_NUMBER_SIGN, 3, 4); // # -> 3
        
        reset();
    }
    
    @Override
    public void reset() {
        for (int i = 0; i < rowState.length; i++) {
            rowState[i] = 0;
        }
        super.reset();
    }
    
    @Override
    protected void keyChanged(int col, int row, int oldValue, int newValue) {
        if (oldValue == 0 && newValue != 0) {
            // Key pressed
            rowState[row] |= (1 << col);
        } else if (oldValue != 0 && newValue == 0) {
            // Key released
            rowState[row] &= ~(1 << col);
        }
    }
    
    /**
     * Read keyboard state via memory-mapped I/O.
     * Address bits A0-A7 select which rows to scan.
     * Returns active-high key states.
     * 
     * @param addr Address in range 0x3800-0x3BFF
     * @return Combined row data (active high)
     */
    public int readMemory(int addr) {
        int rowSelect = addr & 0xFF;
        int result = 0;
        
        // Combine all selected rows with OR
        for (int row = 0; row < 8; row++) {
            if ((rowSelect & (1 << row)) != 0) {
                result |= rowState[row];
            }
        }
        
        return result;
    }
    
    @Override
    public int readPort(int port) {
        // TRS-80 uses memory-mapped keyboard, not I/O ports
        return 0xFF;
    }
}