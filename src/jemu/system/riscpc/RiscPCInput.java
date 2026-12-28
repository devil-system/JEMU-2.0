/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      PS/2 scan-code set 2 keyboard and IOMD quadrature mouse input.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.riscpc;

import java.awt.event.KeyEvent;
import java.util.*;
/** PS/2 scan-code set 2 keyboard and IOMD quadrature mouse input. */
final class RiscPCInput {
    private final RiscPCIOMD io;
    private final Set<Integer> held = new HashSet<>();
    private static final int[] LETTERS = {
        0x1c, 0x32, 0x21, 0x23, 0x24, 0x2b, 0x34, 0x33, 0x43, 0x3b, 0x42, 0x4b, 0x3a, 0x31, 0x44,
        0x4d, 0x15, 0x2d, 0x1b, 0x2c, 0x3c, 0x2a, 0x1d, 0x22, 0x35, 0x1a
    };

    RiscPCInput(RiscPCIOMD io) {
        this.io = io;
    }

    int scan(int key) {
        if (key >= KeyEvent.VK_A && key <= KeyEvent.VK_Z) return LETTERS[key - KeyEvent.VK_A];
        if (key >= KeyEvent.VK_0 && key <= KeyEvent.VK_9)
            return new int[] {0x45, 0x16, 0x1e, 0x26, 0x25, 0x2e, 0x36, 0x3d, 0x3e, 0x46}
                    [key - KeyEvent.VK_0];
        if (key >= KeyEvent.VK_F1 && key <= KeyEvent.VK_F12)
            return new int[] {5, 6, 4, 12, 3, 11, 0x83, 10, 1, 9, 0x78, 7}[key - KeyEvent.VK_F1];
        switch (key) {
            case KeyEvent.VK_ENTER:
                return 0x5a;
            case KeyEvent.VK_ESCAPE:
                return 0x76;
            case KeyEvent.VK_SPACE:
                return 0x29;
            case KeyEvent.VK_SHIFT:
                return 0x12;
            case KeyEvent.VK_CONTROL:
                return 0x14;
            case KeyEvent.VK_ALT:
                return 0x11;
            case KeyEvent.VK_BACK_SPACE:
                return 0x66;
            case KeyEvent.VK_TAB:
                return 13;
            case KeyEvent.VK_CAPS_LOCK:
                return 0x58;
            case KeyEvent.VK_MINUS:
                return 0x4e;
            case KeyEvent.VK_EQUALS:
                return 0x55;
            case KeyEvent.VK_COMMA:
                return 0x41;
            case KeyEvent.VK_PERIOD:
                return 0x49;
            case KeyEvent.VK_SLASH:
                return 0x4a;
            case KeyEvent.VK_SEMICOLON:
                return 0x4c;
            case KeyEvent.VK_QUOTE:
                return 0x52;
            case KeyEvent.VK_OPEN_BRACKET:
                return 0x54;
            case KeyEvent.VK_CLOSE_BRACKET:
                return 0x5b;
            case KeyEvent.VK_BACK_SLASH:
                return 0x5d;
            case KeyEvent.VK_UP:
                return 0x175;
            case KeyEvent.VK_DOWN:
                return 0x172;
            case KeyEvent.VK_LEFT:
                return 0x16b;
            case KeyEvent.VK_RIGHT:
                return 0x174;
            case KeyEvent.VK_HOME:
                return 0x16c;
            case KeyEvent.VK_END:
                return 0x169;
            case KeyEvent.VK_DELETE:
                return 0x171;
            case KeyEvent.VK_PAGE_UP:
                return 0x17d;
            case KeyEvent.VK_PAGE_DOWN:
                return 0x17a;
            default:
                return -1;
        }
    }

    void event(int key, boolean released) {
        int code = scan(key);
        if (code < 0) return;
        if (released) {
            if (!held.remove(key)) return;
        } else if (!held.add(key)) return;
        synchronized (io.keys) {
            if ((code & 256) != 0) io.keys.add(0xe0);
            if (released) io.keys.add(0xf0);
            io.keys.add(code & 255);
        }
    }

    void move(int dx, int dy) {
        io.mx = (io.mx + dx) & 65535;
        io.my = (io.my + dy) & 65535;
    }

    void button(int n, boolean released) {
        int bit = 0x40 >>> n;
        if (released) io.buttons |= bit;
        else io.buttons &= ~bit;
    }

    void clearPointerMotion() {}

    void releaseHostInput() {
        for (int key : new ArrayList<Integer>(held)) event(key, true);
        io.buttons = 0x70;
    }
}
