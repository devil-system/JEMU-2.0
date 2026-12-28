/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulation of the Oric 8x8 keyboard matrix.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.oric;

import java.awt.event.KeyEvent;
import java.util.HashMap;
import java.util.Map;

/**
 * Emulation of the Oric 8x8 keyboard matrix.
 *
 * <p>The Oric scans its keys by selecting a row (VIA port B, PB0-PB2) and a set of columns
 * (AY-3-8912 I/O port A), then testing PB3 ("key pressed"). This class keeps the matrix state set
 * from {@link java.awt.event.KeyEvent}s and answers the scans.
 *
 * <p>The mapping is the reference Oric keyboard layout (the logical matrix used by the Oric
 * technical documentation).
 */
public class OricKeyboard {

    // row -> bitmask of currently pressed columns (column 0 is the LSB).
    private final int[] keyMatrix = new int[8];

    // Map of Java AWT key codes to Oric matrix (row, column-bit).
    private final Map<Integer, int[]> keyMap = new HashMap<Integer, int[]>();

    public OricKeyboard() {
        addMapping(KeyEvent.VK_3, 0, 0x80);
        addMapping(KeyEvent.VK_X, 0, 0x40);
        addMapping(KeyEvent.VK_1, 0, 0x20);
        addMapping(KeyEvent.VK_V, 0, 0x08);
        addMapping(KeyEvent.VK_5, 0, 0x04);
        addMapping(KeyEvent.VK_N, 0, 0x02);
        addMapping(KeyEvent.VK_7, 0, 0x01);

        addMapping(KeyEvent.VK_D, 1, 0x80);
        addMapping(KeyEvent.VK_Q, 1, 0x40);
        addMapping(KeyEvent.VK_ESCAPE, 1, 0x20);
        addMapping(KeyEvent.VK_F, 1, 0x08);
        addMapping(KeyEvent.VK_R, 1, 0x04);
        addMapping(KeyEvent.VK_T, 1, 0x02);
        addMapping(KeyEvent.VK_J, 1, 0x01);

        addMapping(KeyEvent.VK_C, 2, 0x80);
        addMapping(KeyEvent.VK_2, 2, 0x40);
        addMapping(KeyEvent.VK_Z, 2, 0x20);
        addMapping(KeyEvent.VK_CONTROL, 2, 0x10);
        addMapping(KeyEvent.VK_4, 2, 0x08);
        addMapping(KeyEvent.VK_B, 2, 0x04);
        addMapping(KeyEvent.VK_6, 2, 0x02);
        addMapping(KeyEvent.VK_M, 2, 0x01);

        addMapping(KeyEvent.VK_QUOTE, 3, 0x80);
        addMapping(KeyEvent.VK_BACK_SLASH, 3, 0x40);
        addMapping(KeyEvent.VK_MINUS, 3, 0x08);
        addMapping(KeyEvent.VK_SEMICOLON, 3, 0x04);
        addMapping(KeyEvent.VK_9, 3, 0x02);
        addMapping(KeyEvent.VK_K, 3, 0x01);

        addMapping(KeyEvent.VK_RIGHT, 4, 0x80);
        addMapping(KeyEvent.VK_DOWN, 4, 0x40);
        addMapping(KeyEvent.VK_LEFT, 4, 0x20);
        addMapping(KeyEvent.VK_SHIFT, 4, 0x10);
        addMapping(KeyEvent.VK_UP, 4, 0x08);
        addMapping(KeyEvent.VK_PERIOD, 4, 0x04);
        addMapping(KeyEvent.VK_COMMA, 4, 0x02);
        addMapping(KeyEvent.VK_SPACE, 4, 0x01);

        addMapping(KeyEvent.VK_OPEN_BRACKET, 5, 0x80);
        addMapping(KeyEvent.VK_CLOSE_BRACKET, 5, 0x40);
        addMapping(KeyEvent.VK_DELETE, 5, 0x20);
        addMapping(KeyEvent.VK_BACK_SPACE, 5, 0x20);
        addMapping(KeyEvent.VK_ALT, 5, 0x10);
        addMapping(KeyEvent.VK_P, 5, 0x08);
        addMapping(KeyEvent.VK_O, 5, 0x04);
        addMapping(KeyEvent.VK_I, 5, 0x02);
        addMapping(KeyEvent.VK_U, 5, 0x01);

        addMapping(KeyEvent.VK_W, 6, 0x80);
        addMapping(KeyEvent.VK_S, 6, 0x40);
        addMapping(KeyEvent.VK_A, 6, 0x20);
        addMapping(KeyEvent.VK_E, 6, 0x08);
        addMapping(KeyEvent.VK_G, 6, 0x04);
        addMapping(KeyEvent.VK_H, 6, 0x02);
        addMapping(KeyEvent.VK_Y, 6, 0x01);

        addMapping(KeyEvent.VK_EQUALS, 7, 0x80);
        addMapping(KeyEvent.VK_ENTER, 7, 0x20);
        addMapping(KeyEvent.VK_SLASH, 7, 0x08);
        addMapping(KeyEvent.VK_0, 7, 0x04);
        addMapping(KeyEvent.VK_L, 7, 0x02);
        addMapping(KeyEvent.VK_8, 7, 0x01);
    }

    private void addMapping(int awtKey, int row, int columnBit) {
        keyMap.put(Integer.valueOf(awtKey), new int[] {row, columnBit});
    }

    public void keyPressed(int keyCode) {
        int[] mapping = keyMap.get(Integer.valueOf(keyCode));
        if (mapping != null) {
            keyMatrix[mapping[0]] |= mapping[1];
        }
    }

    public void keyReleased(int keyCode) {
        int[] mapping = keyMap.get(Integer.valueOf(keyCode));
        if (mapping != null) {
            keyMatrix[mapping[0]] &= ~mapping[1];
        }
    }

    public void releaseAll() {
        for (int i = 0; i < keyMatrix.length; i++) keyMatrix[i] = 0;
    }

    /**
     * Returns true if any of the keys in the given row are pressed on one of the columns selected
     * by the AY-3-8912 I/O port A.
     *
     * @param selectedRow the row (0-7) selected on VIA port B
     * @param portA AY-3-8912 I/O port A (column scanner output)
     */
    public boolean isKeyPressed(int selectedRow, int portA) {
        int selectedColumns = (~portA) & 0xFF;
        return (keyMatrix[selectedRow & 7] & selectedColumns) != 0;
    }

    /** Direct row value (for debugging / testing). */
    public int getMatrixRow(int row) {
        return keyMatrix[row & 7];
    }
}
