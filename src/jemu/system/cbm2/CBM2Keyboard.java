/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Original 16-by-6 CBM-II keyboard matrix, including independent cursor keys.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cbm2;

import java.awt.event.KeyEvent;
/** Original 16-by-6 CBM-II keyboard matrix, including independent cursor keys. */
final class CBM2Keyboard {
    final int[] pressed = new int[16];
    boolean shiftLock;
    static final int[][] KEYS = {
        {
            KeyEvent.VK_F9,
            KeyEvent.VK_9,
            KeyEvent.VK_O,
            KeyEvent.VK_L,
            KeyEvent.VK_SEMICOLON,
            KeyEvent.VK_SLASH
        },
        {
            KeyEvent.VK_F10,
            KeyEvent.VK_0,
            KeyEvent.VK_MINUS,
            KeyEvent.VK_P,
            KeyEvent.VK_OPEN_BRACKET,
            KeyEvent.VK_QUOTE
        },
        {
            KeyEvent.VK_DOWN,
            KeyEvent.VK_EQUALS,
            KeyEvent.VK_BACK_SLASH,
            KeyEvent.VK_CLOSE_BRACKET,
            KeyEvent.VK_ENTER,
            0
        },
        {
            KeyEvent.VK_UP,
            KeyEvent.VK_LEFT,
            KeyEvent.VK_RIGHT,
            KeyEvent.VK_BACK_SPACE,
            KeyEvent.VK_ALT,
            0
        },
        {
            KeyEvent.VK_HOME,
            KeyEvent.VK_PAGE_UP,
            KeyEvent.VK_NUMPAD7,
            KeyEvent.VK_NUMPAD4,
            KeyEvent.VK_NUMPAD1,
            KeyEvent.VK_NUMPAD0
        },
        {
            KeyEvent.VK_INSERT,
            KeyEvent.VK_DIVIDE,
            KeyEvent.VK_NUMPAD8,
            KeyEvent.VK_NUMPAD5,
            KeyEvent.VK_NUMPAD2,
            KeyEvent.VK_DECIMAL
        },
        {
            KeyEvent.VK_END,
            KeyEvent.VK_MULTIPLY,
            KeyEvent.VK_NUMPAD9,
            KeyEvent.VK_NUMPAD6,
            KeyEvent.VK_NUMPAD3,
            KeyEvent.VK_DELETE
        },
        {KeyEvent.VK_PAUSE, KeyEvent.VK_SUBTRACT, KeyEvent.VK_ADD, KeyEvent.VK_PAGE_DOWN, 0, 0},
        {
            KeyEvent.VK_F1,
            KeyEvent.VK_ESCAPE,
            KeyEvent.VK_TAB,
            0,
            KeyEvent.VK_SHIFT,
            KeyEvent.VK_CONTROL
        },
        {KeyEvent.VK_F2, KeyEvent.VK_1, KeyEvent.VK_Q, KeyEvent.VK_A, KeyEvent.VK_Z, 0},
        {KeyEvent.VK_F3, KeyEvent.VK_2, KeyEvent.VK_W, KeyEvent.VK_S, KeyEvent.VK_X, KeyEvent.VK_C},
        {KeyEvent.VK_F4, KeyEvent.VK_3, KeyEvent.VK_E, KeyEvent.VK_D, KeyEvent.VK_F, KeyEvent.VK_V},
        {KeyEvent.VK_F5, KeyEvent.VK_4, KeyEvent.VK_R, KeyEvent.VK_T, KeyEvent.VK_G, KeyEvent.VK_B},
        {KeyEvent.VK_F6, KeyEvent.VK_5, KeyEvent.VK_6, KeyEvent.VK_Y, KeyEvent.VK_H, KeyEvent.VK_N},
        {
            KeyEvent.VK_F7,
            KeyEvent.VK_7,
            KeyEvent.VK_U,
            KeyEvent.VK_J,
            KeyEvent.VK_M,
            KeyEvent.VK_SPACE
        },
        {
            KeyEvent.VK_F8,
            KeyEvent.VK_8,
            KeyEvent.VK_I,
            KeyEvent.VK_K,
            KeyEvent.VK_COMMA,
            KeyEvent.VK_PERIOD
        }
    };

    private static final class Stroke {
        final int code, shift;
        final boolean altGraph;

        Stroke(int code, int shift) {
            this(code, shift, false);
        }

        Stroke(int code, int shift, boolean altGraph) {
            this.code = code;
            this.shift = shift;
            this.altGraph = altGraph;
        }
    }

    private final java.util.Map<Integer, Stroke> active = new java.util.HashMap<>();
    private final java.util.Set<Integer> raw = new java.util.HashSet<>();

    void clear() {
        active.clear();
        raw.clear();
        rebuild();
    }

    private void matrix(int code) {
        for (int row = 0; row < 16; row++)
            for (int col = 0; col < 6; col++)
                if (KEYS[row][col] != 0 && KEYS[row][col] == code) pressed[row] |= 1 << col;
    }

    private void rebuild() {
        java.util.Arrays.fill(pressed, 0);
        boolean shifted = shiftLock || raw.contains(KeyEvent.VK_SHIFT), suppress = false;
        boolean composed = false;
        for (Stroke stroke : active.values()) composed |= stroke.altGraph;
        for (int code : raw)
            if (code != KeyEvent.VK_SHIFT
                    && (!composed || code != KeyEvent.VK_CONTROL && code != KeyEvent.VK_ALT))
                matrix(code);
        for (Stroke stroke : active.values()) {
            if (stroke.code == KeyEvent.VK_SHIFT) shifted = true;
            else if (!composed
                    || stroke.code != KeyEvent.VK_CONTROL && stroke.code != KeyEvent.VK_ALT)
                matrix(stroke.code);
            if (stroke.shift == 1) shifted = true;
            if (stroke.shift == 0) suppress = true;
        }
        if (shifted && !suppress) matrix(KeyEvent.VK_SHIFT);
    }

    void key(int code, boolean down) {
        if (code == KeyEvent.VK_CAPS_LOCK) {
            if (down) shiftLock = !shiftLock;
        } else if (down) raw.add(code);
        else raw.remove(code);
        rebuild();
    }

    void key(java.awt.event.KeyEvent event, boolean down) {
        int code = event.getKeyCode(), id = code | (event.getKeyLocation() << 16);
        if (!down) {
            active.remove(id);
            rebuild();
            return;
        }
        if (code == KeyEvent.VK_CAPS_LOCK) {
            if (!active.containsKey(id)) shiftLock = !shiftLock;
            active.put(id, new Stroke(0, -1));
            rebuild();
            return;
        }
        Stroke stroke = null;
        char ch = event.getKeyChar();
        if ((!event.isControlDown() || event.isAltGraphDown())
                && (!event.isAltDown() || event.isAltGraphDown())
                && event.getKeyLocation() != KeyEvent.KEY_LOCATION_NUMPAD) stroke = symbol(ch);
        if (stroke == null) {
            switch (code) {
                case KeyEvent.VK_PLUS:
                    stroke = symbol('+');
                    break;
                case KeyEvent.VK_ASTERISK:
                    stroke = symbol('*');
                    break;
                case KeyEvent.VK_COLON:
                    stroke = symbol(':');
                    break;
                case KeyEvent.VK_AT:
                    stroke = symbol('@');
                    break;
                case KeyEvent.VK_QUOTEDBL:
                    stroke = symbol('"');
                    break;
                case KeyEvent.VK_INSERT:
                case KeyEvent.VK_DELETE:
                    stroke = new Stroke(KeyEvent.VK_BACK_SPACE, 1);
                    break;
                default:
                    stroke = new Stroke(code, -1);
            }
        }
        if (event.isAltGraphDown()) stroke = new Stroke(stroke.code, stroke.shift, true);
        active.put(id, stroke);
        rebuild();
    }

    private Stroke symbol(char ch) {
        String plain = "1234567890-=[];'\\,./ ";
        String shifted = "!@#$%^&*()+{}:\"|<>?";
        int[] codes = {
            KeyEvent.VK_1,
            KeyEvent.VK_2,
            KeyEvent.VK_3,
            KeyEvent.VK_4,
            KeyEvent.VK_5,
            KeyEvent.VK_6,
            KeyEvent.VK_7,
            KeyEvent.VK_8,
            KeyEvent.VK_9,
            KeyEvent.VK_0,
            KeyEvent.VK_MINUS,
            KeyEvent.VK_EQUALS,
            KeyEvent.VK_OPEN_BRACKET,
            KeyEvent.VK_CLOSE_BRACKET,
            KeyEvent.VK_SEMICOLON,
            KeyEvent.VK_QUOTE,
            KeyEvent.VK_BACK_SLASH,
            KeyEvent.VK_COMMA,
            KeyEvent.VK_PERIOD,
            KeyEvent.VK_SLASH,
            KeyEvent.VK_SPACE
        };
        int i = plain.indexOf(ch);
        if (i >= 0) return new Stroke(codes[i], 0);
        String shiftBase = "1234567890=[];'\\,./";
        i = shifted.indexOf(ch);
        if (i >= 0) {
            char base = shiftBase.charAt(i);
            return new Stroke(codes[plain.indexOf(base)], 1);
        }
        return null;
    }

    int scan(int mask) {
        int data = 63;
        for (int row = 0; row < 16; row++) if ((mask & (1 << row)) == 0) data &= ~pressed[row];
        return data;
    }
}
