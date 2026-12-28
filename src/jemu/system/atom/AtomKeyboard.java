/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Atom's ten-row, six-column keyboard; CTRL/SHIFT are independent inputs.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atom;

import java.awt.event.KeyEvent;
import java.util.Arrays;

/** Atom's ten-row, six-column keyboard; CTRL/SHIFT are independent inputs. */
public final class AtomKeyboard {
    private final boolean[][] keys = new boolean[10][6];
    private final boolean[] held = new boolean[65536];
    private boolean shift, control, repeat, automaticShift;
    private int automaticRow = -1, automaticColumn;
    private static final int[][] MAP = {
        {-1, KeyEvent.VK_3, KeyEvent.VK_MINUS, KeyEvent.VK_G, KeyEvent.VK_Q, KeyEvent.VK_ESCAPE},
        {-1, KeyEvent.VK_2, KeyEvent.VK_COMMA, KeyEvent.VK_F, KeyEvent.VK_P, KeyEvent.VK_Z},
        {
            KeyEvent.VK_DOWN,
            KeyEvent.VK_1,
            KeyEvent.VK_SEMICOLON,
            KeyEvent.VK_E,
            KeyEvent.VK_O,
            KeyEvent.VK_Y
        },
        {
            KeyEvent.VK_RIGHT,
            KeyEvent.VK_0,
            KeyEvent.VK_QUOTE,
            KeyEvent.VK_D,
            KeyEvent.VK_N,
            KeyEvent.VK_X
        },
        {
            KeyEvent.VK_CAPS_LOCK,
            KeyEvent.VK_BACK_SPACE,
            KeyEvent.VK_9,
            KeyEvent.VK_C,
            KeyEvent.VK_M,
            KeyEvent.VK_W
        },
        {
            KeyEvent.VK_TAB,
            KeyEvent.VK_END,
            KeyEvent.VK_8,
            KeyEvent.VK_B,
            KeyEvent.VK_L,
            KeyEvent.VK_V
        },
        {
            KeyEvent.VK_CLOSE_BRACKET,
            KeyEvent.VK_ENTER,
            KeyEvent.VK_7,
            KeyEvent.VK_A,
            KeyEvent.VK_K,
            KeyEvent.VK_U
        },
        {
            KeyEvent.VK_BACK_SLASH,
            -1,
            KeyEvent.VK_6,
            KeyEvent.VK_EQUALS,
            KeyEvent.VK_J,
            KeyEvent.VK_T
        },
        {
            KeyEvent.VK_OPEN_BRACKET,
            -1,
            KeyEvent.VK_5,
            KeyEvent.VK_SLASH,
            KeyEvent.VK_I,
            KeyEvent.VK_S
        },
        {KeyEvent.VK_SPACE, -1, KeyEvent.VK_4, KeyEvent.VK_PERIOD, KeyEvent.VK_H, KeyEvent.VK_R}
    };

    public void clear() {
        for (boolean[] row : keys) Arrays.fill(row, false);
        Arrays.fill(held, false);
        shift = control = repeat = false;
        releaseCharacter();
    }

    public void key(KeyEvent event, boolean down) {
        int code = event.getKeyCode();
        if (code < 0 || code >= held.length) return;
        held[code] = down;
        // The original has two cursor keys; SHIFT reverses their direction.
        shift = held[KeyEvent.VK_SHIFT] || held[KeyEvent.VK_UP] || held[KeyEvent.VK_LEFT];
        control = held[KeyEvent.VK_CONTROL];
        repeat = held[KeyEvent.VK_ALT] || held[KeyEvent.VK_ALT_GRAPH];
        for (int r = 0; r < 10; r++)
            for (int c = 0; c < 6; c++) keys[r][c] = MAP[r][c] >= 0 && held[MAP[r][c]];
        keys[2][0] |= held[KeyEvent.VK_UP];
        keys[3][0] |= held[KeyEvent.VK_LEFT];
        keys[4][1] |= held[KeyEvent.VK_DELETE];
    }

    public int read(int row) {
        int value = 255;
        if (row < 10)
            for (int col = 0; col < 6; col++)
                if (keys[row][col] || (row == automaticRow && col == automaticColumn))
                    value &= ~(1 << col);
        if (control) value &= ~64;
        if (shift || automaticShift) value &= ~128;
        return value;
    }

    public boolean repeat() {
        return repeat;
    }

    public void releaseCharacter() {
        automaticRow = -1;
        automaticShift = false;
    }

    public void character(char ch) {
        releaseCharacter();
        ch = Character.toUpperCase(ch);
        int code = 0;
        if (ch >= 'A' && ch <= 'Z') code = KeyEvent.VK_A + (ch - 'A');
        else if (ch >= '0' && ch <= '9') code = KeyEvent.VK_0 + (ch - '0');
        else if (ch >= '!' && ch <= ')') {
            code = KeyEvent.VK_1 + ch - '!';
            automaticShift = true;
        } else
            switch (ch) {
                case '\n':
                case '\r':
                    code = KeyEvent.VK_ENTER;
                    break;
                case ' ':
                    code = KeyEvent.VK_SPACE;
                    break;
                case '-':
                    code = KeyEvent.VK_MINUS;
                    break;
                case '=':
                    code = KeyEvent.VK_MINUS;
                    automaticShift = true;
                    break;
                case '+':
                    code = KeyEvent.VK_SEMICOLON;
                    automaticShift = true;
                    break;
                case ';':
                    code = KeyEvent.VK_SEMICOLON;
                    break;
                case ':':
                    code = KeyEvent.VK_QUOTE;
                    break;
                case '*':
                    code = KeyEvent.VK_QUOTE;
                    automaticShift = true;
                    break;
                case '@':
                    code = KeyEvent.VK_EQUALS;
                    break;
                case ',':
                    code = KeyEvent.VK_COMMA;
                    break;
                case '<':
                    code = KeyEvent.VK_COMMA;
                    automaticShift = true;
                    break;
                case '.':
                    code = KeyEvent.VK_PERIOD;
                    break;
                case '>':
                    code = KeyEvent.VK_PERIOD;
                    automaticShift = true;
                    break;
                case '/':
                    code = KeyEvent.VK_SLASH;
                    break;
                case '?':
                    code = KeyEvent.VK_SLASH;
                    automaticShift = true;
                    break;
                case '[':
                    code = KeyEvent.VK_OPEN_BRACKET;
                    break;
                case ']':
                    code = KeyEvent.VK_CLOSE_BRACKET;
                    break;
                case '\\':
                    code = KeyEvent.VK_BACK_SLASH;
                    break;
                case '^':
                    code = KeyEvent.VK_TAB;
                    break;
                case '\b':
                    code = KeyEvent.VK_BACK_SPACE;
                    break;
                default:
                    return;
            }
        for (int r = 0; r < 10; r++)
            for (int c = 0; c < 6; c++)
                if (MAP[r][c] == code) {
                    automaticRow = r;
                    automaticColumn = c;
                    return;
                }
    }
}
