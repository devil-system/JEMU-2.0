/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps controller buttons and input registers for Game Boy/Game Boy Color.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gbc;

import java.awt.event.KeyEvent;

/**
 * GBC Joypad mit SGB-Unterstützung.
 *
 * <p>KRITISCH: doBitTransfer wird NUR aufgerufen wenn sich der geschriebene P1-Wert (Bits 4+5)
 * geändert hat. Normales Joypad-Polling (wiederholtes Schreiben desselben Werts) darf die SGB
 * State-Machine NICHT stören.
 */
public class GBCJoypad {

    public static final int BTN_RIGHT = 0;
    public static final int BTN_LEFT = 1;
    public static final int BTN_UP = 2;
    public static final int BTN_DOWN = 3;
    public static final int BTN_A = 4;
    public static final int BTN_B = 5;
    public static final int BTN_SELECT = 6;
    public static final int BTN_START = 7;

    protected int dirState = 0x0F;
    protected int btnState = 0x0F;
    protected int select = 0x30;

    // Letzter geschriebener P1-Wert (Bits 4+5) fuer Change-Detection
    protected int lastP1Bits = 0x30;

    protected int keyRight = KeyEvent.VK_RIGHT;
    protected int keyLeft = KeyEvent.VK_LEFT;
    protected int keyUp = KeyEvent.VK_UP;
    protected int keyDown = KeyEvent.VK_DOWN;
    protected int keyA = KeyEvent.VK_X;
    protected int keyB = KeyEvent.VK_Z;
    protected int keySelect = KeyEvent.VK_SHIFT;
    protected int keyStart = KeyEvent.VK_ENTER;

    protected GBCSgb sgb = null;

    public void setSGB(GBCSgb sgb) {
        this.sgb = sgb;
    }

    public void reset() {
        dirState = 0x0F;
        btnState = 0x0F;
        select = 0x30;
        lastP1Bits = 0x30;
    }

    public void write(int value) {
        int newBits = value & 0x30;

        // SGB: Bit-Transfer NUR bei Änderung der P14/P15-Leitungen
        if (sgb != null && newBits != lastP1Bits) {
            sgb.doBitTransfer(value);
        }

        lastP1Bits = newBits;
        select = newBits;
    }

    public int read() {
        // SGB Multiplayer-Modus: Bei select=0x30 Controller-ID liefern
        if (sgb != null && sgb.getMultiplayer() != 0) {
            if ((select & 0x30) == 0x30) {
                // Bits 0-3: Controller-ID (aktiver Controller)
                // Bits 4-5: select (0x30)
                // Bits 6-7: immer 1 (open-bus)
                return 0xC0 | 0x30 | (sgb.getNextController() & 0x0F);
            }
        }

        int result = 0xC0 | select;

        if ((select & 0x30) == 0x30) {
            result |= 0x0F;
            return result;
        }

        int buttons = 0x0F;
        if ((select & 0x10) == 0) {
            buttons &= dirState;
        }
        if ((select & 0x20) == 0) {
            buttons &= btnState;
        }

        result |= buttons & 0x0F;
        return result;
    }

    public void keyPressed(int keyCode) {
        if (keyCode == keyRight) dirState &= ~(1 << BTN_RIGHT);
        else if (keyCode == keyLeft) dirState &= ~(1 << BTN_LEFT);
        else if (keyCode == keyUp) dirState &= ~(1 << BTN_UP);
        else if (keyCode == keyDown) dirState &= ~(1 << BTN_DOWN);
        else if (keyCode == keyA) btnState &= ~(1 << 0);
        else if (keyCode == keyB) btnState &= ~(1 << 1);
        else if (keyCode == keySelect) btnState &= ~(1 << 2);
        else if (keyCode == keyStart) btnState &= ~(1 << 3);
    }

    public void keyReleased(int keyCode) {
        if (keyCode == keyRight) dirState |= (1 << BTN_RIGHT);
        else if (keyCode == keyLeft) dirState |= (1 << BTN_LEFT);
        else if (keyCode == keyUp) dirState |= (1 << BTN_UP);
        else if (keyCode == keyDown) dirState |= (1 << BTN_DOWN);
        else if (keyCode == keyA) btnState |= (1 << 0);
        else if (keyCode == keyB) btnState |= (1 << 1);
        else if (keyCode == keySelect) btnState |= (1 << 2);
        else if (keyCode == keyStart) btnState |= (1 << 3);
    }

    public void setKeyMappings(
            int right, int left, int up, int down, int a, int b, int select, int start) {
        this.keyRight = right;
        this.keyLeft = left;
        this.keyUp = up;
        this.keyDown = down;
        this.keyA = a;
        this.keyB = b;
        this.keySelect = select;
        this.keyStart = start;
    }
}
