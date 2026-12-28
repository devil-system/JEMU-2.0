/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps keyboard events to emulated key states for Atari XL/XE.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.axl;

import java.awt.event.KeyEvent;
import java.util.*;

public class AtariKeyboard {

    protected static final int[] KEY_CODE_TABLE = new int[512];

    static {
        java.util.Arrays.fill(KEY_CODE_TABLE, 255);
        KEY_CODE_TABLE['a'] = 63;
        KEY_CODE_TABLE['b'] = 21;
        KEY_CODE_TABLE['c'] = 18;
        KEY_CODE_TABLE['d'] = 58;
        KEY_CODE_TABLE['e'] = 42;
        KEY_CODE_TABLE['f'] = 56;
        KEY_CODE_TABLE['g'] = 61;
        KEY_CODE_TABLE['h'] = 57;
        KEY_CODE_TABLE['i'] = 13;
        KEY_CODE_TABLE['j'] = 1;
        KEY_CODE_TABLE['k'] = 5;
        KEY_CODE_TABLE['l'] = 0;
        KEY_CODE_TABLE['m'] = 37;
        KEY_CODE_TABLE['n'] = 35;
        KEY_CODE_TABLE['o'] = 8;
        KEY_CODE_TABLE['p'] = 10;
        KEY_CODE_TABLE['q'] = 47;
        KEY_CODE_TABLE['r'] = 40;
        KEY_CODE_TABLE['s'] = 62;
        KEY_CODE_TABLE['t'] = 45;
        KEY_CODE_TABLE['u'] = 11;
        KEY_CODE_TABLE['v'] = 16;
        KEY_CODE_TABLE['w'] = 46;
        KEY_CODE_TABLE['x'] = 22;
        KEY_CODE_TABLE['y'] = 43;
        KEY_CODE_TABLE['z'] = 23;
        KEY_CODE_TABLE['0'] = 50;
        KEY_CODE_TABLE['1'] = 31;
        KEY_CODE_TABLE['2'] = 30;
        KEY_CODE_TABLE['3'] = 26;
        KEY_CODE_TABLE['4'] = 24;
        KEY_CODE_TABLE['5'] = 29;
        KEY_CODE_TABLE['6'] = 27;
        KEY_CODE_TABLE['7'] = 51;
        KEY_CODE_TABLE['8'] = 53;
        KEY_CODE_TABLE['9'] = 48;
        KEY_CODE_TABLE[' '] = 33;
        KEY_CODE_TABLE[','] = 32;
        KEY_CODE_TABLE['.'] = 34;
        KEY_CODE_TABLE['/'] = 38;
        KEY_CODE_TABLE[';'] = 2;
        KEY_CODE_TABLE['='] = 55;
        KEY_CODE_TABLE['-'] = 54;
        KEY_CODE_TABLE['\''] = 6;
        KEY_CODE_TABLE['['] = 14;
        KEY_CODE_TABLE[']'] = 15;
        KEY_CODE_TABLE['\\'] = 7;
    }

    protected Set<Integer> heldKeys = new HashSet<>();
    protected int joystickMask = 0;
    protected int consolState = 0x07;

    public void keyPressed(KeyEvent e, Atari800XL atari) {
        int vk = e.getKeyCode();
        byte[] ram = atari.getAtariMemory().getRam();

        switch (vk) {
            case KeyEvent.VK_UP:
                if (e.isShiftDown()) {
                    fireKey(atari, 54, true, false);
                    return;
                }
                joystickMask |= 0x01;
                ram[PIA.IO_PORTA] &= ~0x01;
                return;
            case KeyEvent.VK_DOWN:
                if (e.isShiftDown()) {
                    fireKey(atari, 55, true, false);
                    return;
                }
                joystickMask |= 0x02;
                ram[PIA.IO_PORTA] &= ~0x02;
                return;
            case KeyEvent.VK_LEFT:
                if (e.isShiftDown()) {
                    fireKey(atari, 6, true, false);
                    return;
                }
                joystickMask |= 0x04;
                ram[PIA.IO_PORTA] &= ~0x04;
                return;
            case KeyEvent.VK_RIGHT:
                if (e.isShiftDown()) {
                    fireKey(atari, 7, true, false);
                    return;
                }
                joystickMask |= 0x08;
                ram[PIA.IO_PORTA] &= ~0x08;
                return;
        }

        switch (vk) {
            case KeyEvent.VK_F2:
                consolState &= ~0x04;
                updateConsol(atari);
                return;
            case KeyEvent.VK_F3:
                consolState &= ~0x02;
                updateConsol(atari);
                return;
            case KeyEvent.VK_F4:
                consolState &= ~0x01;
                updateConsol(atari);
                return;
            case KeyEvent.VK_F5:
                atari.reset();
                return;
            case KeyEvent.VK_F11:
                atari.reset(true);
                return;
        }

        if (vk == KeyEvent.VK_F8 || vk == KeyEvent.VK_PAUSE) {
            ram[POKEY.IO_IRQST] &= ~Atari800XL.IRQ_BREAK_KEY;
            if ((atari.getPOKEY().getIrqen() & Atari800XL.IRQ_BREAK_KEY) != 0) {
                atari.getCPU().setIRQ(1);
            }
            return;
        }

        if (vk == KeyEvent.VK_SHIFT) {
            ram[POKEY.IO_SKSTAT] &= ~0x08;
            return;
        }

        if (vk == KeyEvent.VK_CONTROL) {
            atari.getGTIA().setTrigger(0, true);
            return;
        }
        if (vk == KeyEvent.VK_ALT) {
            atari.getGTIA().setTrigger(0, true);
            return;
        }

        int kc = mapKeyToAtari(e);
        if (kc != 255) {
            if (!heldKeys.contains(vk)) {
                heldKeys.add(vk);
                fireKey(atari, kc, e.isControlDown(), e.isShiftDown());
            }
        }
    }

    public void keyReleased(KeyEvent e, Atari800XL atari) {
        int vk = e.getKeyCode();
        byte[] ram = atari.getAtariMemory().getRam();

        switch (vk) {
            case KeyEvent.VK_UP:
                joystickMask &= ~0x01;
                ram[PIA.IO_PORTA] |= 0x01;
                return;
            case KeyEvent.VK_DOWN:
                joystickMask &= ~0x02;
                ram[PIA.IO_PORTA] |= 0x02;
                return;
            case KeyEvent.VK_LEFT:
                joystickMask &= ~0x04;
                ram[PIA.IO_PORTA] |= 0x04;
                return;
            case KeyEvent.VK_RIGHT:
                joystickMask &= ~0x08;
                ram[PIA.IO_PORTA] |= 0x08;
                return;
        }

        if (vk == KeyEvent.VK_ALT) {
            atari.getGTIA().setTrigger(0, false);
            return;
        }
        if (vk == KeyEvent.VK_CONTROL) {
            atari.getGTIA().setTrigger(0, false);
            return;
        }

        switch (vk) {
            case KeyEvent.VK_F2:
                consolState |= 0x04;
                updateConsol(atari);
                return;
            case KeyEvent.VK_F3:
                consolState |= 0x02;
                updateConsol(atari);
                return;
            case KeyEvent.VK_F4:
                consolState |= 0x01;
                updateConsol(atari);
                return;
        }

        if (vk == KeyEvent.VK_SHIFT) {
            ram[POKEY.IO_SKSTAT] |= 0x08;
            return;
        }

        heldKeys.remove(vk);

        if (heldKeys.isEmpty()) {
            ram[POKEY.IO_SKSTAT] |= 0x04;
        }
    }

    protected void fireKey(Atari800XL atari, int kc, boolean ctrl, boolean shift) {
        if (ctrl) kc |= 0x80;
        if (shift) kc |= 0x40;

        byte[] ram = atari.getAtariMemory().getRam();

        ram[POKEY.IO_KBCODE] = (byte) (kc & 0xFF);
        ram[POKEY.IO_SKSTAT] &= ~0x04;
        ram[POKEY.IO_IRQST] &= ~Atari800XL.IRQ_OTHER_KEY;

        if ((atari.getPOKEY().getIrqen() & Atari800XL.IRQ_OTHER_KEY) != 0) {
            atari.getCPU().setIRQ(1);
        }
    }

    protected void updateConsol(Atari800XL atari) {
        atari.getGTIA().setConsolDirect(consolState);
    }

    public void releaseAll(Atari800XL atari) {
        joystickMask = 0;
        heldKeys.clear();
        consolState = 0x07;

        byte[] ram = atari.getAtariMemory().getRam();
        ram[PIA.IO_PORTA] |= 0x0F;
        ram[POKEY.IO_SKSTAT] |= 0x0C;

        atari.getGTIA().setTrigger(0, false);
        atari.getGTIA().setConsolDirect(0x07);
    }

    protected int mapKeyToAtari(KeyEvent e) {
        char c = e.getKeyChar();
        if (c >= 'A' && c <= 'Z') c = (char) (c + 32);
        if (c > 0 && c < KEY_CODE_TABLE.length && KEY_CODE_TABLE[c] != 255)
            return KEY_CODE_TABLE[c];

        switch (e.getKeyCode()) {
            case KeyEvent.VK_BACK_SPACE:
            case KeyEvent.VK_DELETE:
                return 52;
            case KeyEvent.VK_TAB:
                return 44;
            case KeyEvent.VK_ENTER:
                return 12;
            case KeyEvent.VK_ESCAPE:
                return 28;
            case KeyEvent.VK_CAPS_LOCK:
                return 60;
        }
        return 255;
    }
}
