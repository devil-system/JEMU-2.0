/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TI-99/4A 8 by 8 keyboard matrix on the TMS9901 CRU.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ti99;

import java.awt.event.KeyEvent;
import java.util.Arrays;

/** TI-99/4A 8 by 8 keyboard matrix on the TMS9901 CRU. */
public class TI99Keyboard {
    /*
     * The 9901 selects the keyboard columns with CRU bits 18-20.  The
     * resulting value is the physical column number used by the console ROM:
     * column zero contains the punctuation/control keys, not the joystick
     * column.  Keeping the ROM's numbering here is important: the startup
     * menu scans this matrix before it accepts a key.
     */
    private static final char[][] MATRIX = {
        {'=', ' ', '\n', 0, 0, 0, 0, 0},
        {'.', 'L', 'O', '9', '2', 'S', 'W', 'X'},
        {',', 'K', 'I', '8', '3', 'D', 'E', 'C'},
        {'M', 'J', 'U', '7', '4', 'F', 'R', 'V'},
        {'N', 'H', 'Y', '6', '5', 'G', 'T', 'B'},
        {'/', ';', 'P', '0', '1', 'A', 'Q', 'Z'},
        {0, 0, 0, 0, 0, 0, 0, 0},
        {0, 0, 0, 0, 0, 0, 0, 0}
    };

    private final boolean[][] pressed = new boolean[8][8];
    private final boolean[] cruBits = new boolean[32];
    private final java.util.Map<Integer, Chord> hostKeys = new java.util.HashMap<Integer, Chord>();
    private boolean alphaLock = true;

    private static final class Chord {
        final char key;
        final int modifiers;
        final boolean text;

        Chord(char key, int modifiers, boolean text) {
            this.key = key;
            this.modifiers = modifiers;
            this.text = text;
        }
    }

    public void reset() {
        for (int i = 0; i < pressed.length; i++) Arrays.fill(pressed[i], false);
        Arrays.fill(cruBits, false);
        hostKeys.clear();
        alphaLock = true;
    }

    public void keyPressed(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.VK_CAPS_LOCK
                && !hostKeys.containsKey(event.getKeyCode())) alphaLock = !alphaLock;
        hostKeys.put(event.getKeyCode(), translate(event));
        rebuild();
    }

    public void keyReleased(KeyEvent event) {
        hostKeys.remove(event.getKeyCode());
        rebuild();
    }

    public boolean isAlphaLockDown() {
        return alphaLock;
    }

    private Chord translate(KeyEvent event) {
        int code = event.getKeyCode();
        switch (code) {
            case KeyEvent.VK_NUMPAD0:
                return new Chord((char) 0, 0, false);
            case KeyEvent.VK_SHIFT:
                return new Chord((char) 0, 1, false);
            case KeyEvent.VK_ALT:
                return new Chord((char) 0, 2, false);
            case KeyEvent.VK_CONTROL:
                return new Chord((char) 0, 4, false);
            case KeyEvent.VK_ENTER:
                return new Chord('\n', 0, true);
            case KeyEvent.VK_BACK_SPACE:
            case KeyEvent.VK_LEFT:
                return new Chord('S', 2, false);
            case KeyEvent.VK_RIGHT:
                return new Chord('D', 2, false);
            case KeyEvent.VK_UP:
                return new Chord('E', 2, false);
            case KeyEvent.VK_DOWN:
                return new Chord('X', 2, false);
            case KeyEvent.VK_DELETE:
                return new Chord('1', 2, false);
            case KeyEvent.VK_INSERT:
                return new Chord('2', 2, false);
            case KeyEvent.VK_ESCAPE:
                return new Chord('9', 2, false);
        }
        if (code >= KeyEvent.VK_F1 && code <= KeyEvent.VK_F9)
            return new Chord((char) ('1' + code - KeyEvent.VK_F1), 2, false);
        if (code == KeyEvent.VK_F10) return new Chord('=', 2, false);
        char c = event.getKeyChar();
        String shifted = "!@#$%^&*()+-:<>";
        String bases = "1234567890=/;,.";
        int index = shifted.indexOf(c);
        if (index >= 0) return new Chord(bases.charAt(index), 1, true);
        String function = "\"'?[]\\_`{|}~";
        String keys = "POIRTZUC FAGW".replace(" ", "");
        index = function.indexOf(c);
        if (index >= 0) return new Chord(keys.charAt(index), 2, true);
        if (c == KeyEvent.CHAR_UNDEFINED && code >= KeyEvent.VK_A && code <= KeyEvent.VK_Z)
            c = (char) code;
        return new Chord(c, Character.isUpperCase(c) ? 1 : 0, c >= 32 && c < 127);
    }

    private void rebuild() {
        for (boolean[] row : pressed) Arrays.fill(row, false);
        int modifiers = 0;
        boolean text = false;
        for (Chord chord : hostKeys.values()) if (chord.text) text = true;
        for (Chord chord : hostKeys.values()) {
            if (chord.key != 0) setKey(chord.key, true);
            // A translated host character already encodes its Shift/AltGr state.
            if (!text || chord.key != 0) modifiers |= chord.modifiers;
            else if (chord.modifiers == 4 && !hostKeys.containsKey(KeyEvent.VK_ALT_GRAPH))
                modifiers |= 4;
        }
        pressed[0][5] = (modifiers & 1) != 0;
        pressed[0][4] = (modifiers & 2) != 0;
        pressed[0][6] = (modifiers & 4) != 0;
        // Joystick 1: active-low CRU lines 3..7, selected by column 6.
        // Rebuild from held host keys so releasing one of two fire keys does
        // not release the other, and focus loss clears the entire joystick.
        pressed[6][0] =
                hostKeys.containsKey(KeyEvent.VK_CONTROL)
                        || hostKeys.containsKey(KeyEvent.VK_NUMPAD0);
        pressed[6][1] = hostKeys.containsKey(KeyEvent.VK_LEFT);
        pressed[6][2] = hostKeys.containsKey(KeyEvent.VK_RIGHT);
        pressed[6][3] = hostKeys.containsKey(KeyEvent.VK_DOWN);
        pressed[6][4] = hostKeys.containsKey(KeyEvent.VK_UP);
    }

    private void setSpecial(int code, boolean value) {
        if (code == KeyEvent.VK_SPACE) setKey(' ', value);
        else if (code == KeyEvent.VK_ENTER) setKey('\n', value);
        // Column zero, rows 7-9 in the 9901 naming convention correspond to
        // FCTN, SHIFT and CTRL.  The matrix array is indexed from row zero
        // (CRU line 3), hence indices 4, 5 and 6 here.
        else if (code == KeyEvent.VK_SHIFT) pressed[0][5] = value;
        else if (code == KeyEvent.VK_CONTROL) pressed[0][6] = value;
        else if (code == KeyEvent.VK_ALT) pressed[0][4] = value;
    }

    private void setKey(char key, boolean value) {
        char upper = Character.toUpperCase(key);
        for (int column = 0; column < MATRIX.length; column++) {
            for (int row = 0; row < MATRIX[column].length; row++) {
                if (MATRIX[column][row] == upper
                        || (upper == '\r' && MATRIX[column][row] == '\n')) {
                    pressed[column][row] = value;
                }
            }
        }
    }

    /** CRU writes select one of the eight keyboard columns (bits 18-20). */
    public void writeCRU(int address, int value) {
        if (address >= 0 && address < cruBits.length) cruBits[address] = (value & 1) != 0;
    }

    /** Returns active-low keyboard row bits for CRU lines 3 through 10. */
    public int readCRU(int address) {
        if (address >= 3 && address <= 10) {
            int column = 0;
            if (cruBits[18]) column |= 1;
            if (cruBits[19]) column |= 2;
            if (cruBits[20]) column |= 4;
            int row = address - 3;
            return pressed[column][row] ? 0 : 1;
        }
        if (address == 21) return 1;
        if (address >= 0 && address < cruBits.length) return cruBits[address] ? 1 : 0;
        return 1;
    }

    public boolean isPressed(int column, int row) {
        return pressed[column & 7][row & 7];
    }
}
