/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Ace matrix (Symbol Shift is next to Caps Shift, not on the bottom right).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ace;

import java.awt.event.KeyEvent;
import java.util.HashSet;
import java.util.Set;

/** Ace matrix (Symbol Shift is next to Caps Shift, not on the bottom right). */
final class AceKeyboard {
    private static final String[] ROWS = {
        "  ZXC", "ASDFG", "QWERT", "12345", "09876", "POIUY", " LKJH", " MNBV"
    };
    private final Set<Integer> held = new HashSet<Integer>();

    synchronized void key(int k, boolean down) {
        if (down) held.add(k);
        else held.remove(k);
    }

    synchronized void clear() {
        held.clear();
    }

    synchronized int read(int port) {
        int[] rows = {255, 255, 255, 255, 255, 255, 255, 255};
        for (int k : held) {
            if (k == KeyEvent.VK_SHIFT) rows[0] &= ~1;
            else if (k == KeyEvent.VK_CONTROL || k == KeyEvent.VK_ALT || k == KeyEvent.VK_CLEAR)
                rows[0] &= ~2;
            else if (k == KeyEvent.VK_ENTER) rows[6] &= ~1;
            else if (k == KeyEvent.VK_SPACE) rows[7] &= ~1;
            else if (k == KeyEvent.VK_BACK_SPACE) {
                rows[0] &= ~1;
                rows[4] &= ~1;
            } else if (k == KeyEvent.VK_ESCAPE) {
                rows[0] &= ~1;
                rows[7] &= ~1;
            } else if (k == KeyEvent.VK_LEFT) {
                rows[0] &= ~1;
                rows[3] &= ~16;
            } else if (k == KeyEvent.VK_RIGHT) {
                rows[0] &= ~1;
                rows[4] &= ~4;
            } else if (k == KeyEvent.VK_UP) {
                rows[0] &= ~1;
                rows[4] &= ~16;
            } else if (k == KeyEvent.VK_DOWN) {
                rows[0] &= ~1;
                rows[4] &= ~8;
            } else if (k == KeyEvent.VK_PERIOD) {
                rows[0] &= ~2;
                rows[7] &= ~2;
            } else if (k == KeyEvent.VK_COMMA) {
                rows[0] &= ~2;
                rows[7] &= ~4;
            } else
                for (int r = 0; r < 8; r++) {
                    int col = ROWS[r].indexOf((char) k);
                    if (k != 32 && col >= 0) rows[r] &= ~(1 << col);
                }
        }
        int value = 255;
        for (int r = 0; r < 8; r++) if ((port & (256 << r)) == 0) value &= rows[r];
        return value;
    }
}
