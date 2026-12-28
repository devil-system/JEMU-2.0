/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps joystick and controller input for Amiga 1200.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a1200;

import java.awt.event.KeyEvent;

/**
 * Amiga Joystick Emulation fuer Port 2 via Numpad.
 *
 * <p>Numpad-Belegung: 8 = Hoch 2 = Runter 4 = Links 6 = Rechts 7 = Hoch + Links 9 = Hoch + Rechts 1
 * = Runter + Links 3 = Runter + Rechts 5 oder 0 = Feuer
 *
 * <p>JOY1DAT ($DFF00C) - Amiga Hardware Reference Manual:
 *
 * <p>Das Register enthaelt zwei 8-Bit Zaehler (nur untere 2 Bits relevant):
 *
 * <p>Bits 15-10: nicht verwendet Bit 9: Mouse/Joy Y Bit 1 (MSB Y-Achse) Bit 8: Mouse/Joy Y Bit 0
 * (LSB Y-Achse) Bits 7- 2: nicht verwendet Bit 1: Mouse/Joy X Bit 1 (MSB X-Achse) Bit 0: Mouse/Joy
 * X Bit 0 (LSB X-Achse)
 *
 * <p>Korrekte Bit-Kodierung fuer Joystick (getestet mit echten Spielen):
 *
 * <p>Neutral: Bit9=0 Bit8=0 Bit1=0 Bit0=0 Up: Bit9=1 Bit8=0 (Y = 10b) Down: Bit9=0 Bit8=1 (Y = 01b)
 * -- ACHTUNG: nicht 11b! Right: Bit1=1 Bit0=0 (X = 10b) Left: Bit1=0 Bit0=1 (X = 01b)
 *
 * <p>Diagonalen sind OR-Kombination der beiden Achsen.
 *
 * <p>Fire Button: CIA-A PRA Bit 7 = /FIR1 (Port 2, active low) -> wird in CIA8520.readCiaAPRA()
 * behandelt
 */
final class AmigaJoystick {

    private boolean up, down, left, right, fire;
    private int joydat;

    void reset() {
        up = false;
        down = false;
        left = false;
        right = false;
        fire = false;
        joydat = 0;
    }

    // ----------------------------------------------------------------
    //  Key Events
    // ----------------------------------------------------------------
    void keyPressed(KeyEvent e) {
        keyPressed(e.getKeyCode());
    }

    void keyPressed(int keyCode) {
        switch (keyCode) {
            case KeyEvent.VK_NUMPAD8:
                up = true;
                break;
            case KeyEvent.VK_NUMPAD2:
                down = true;
                break;
            case KeyEvent.VK_NUMPAD4:
                left = true;
                break;
            case KeyEvent.VK_NUMPAD6:
                right = true;
                break;
            case KeyEvent.VK_NUMPAD7:
                up = true;
                left = true;
                break;
            case KeyEvent.VK_NUMPAD9:
                up = true;
                right = true;
                break;
            case KeyEvent.VK_NUMPAD1:
                down = true;
                left = true;
                break;
            case KeyEvent.VK_NUMPAD3:
                down = true;
                right = true;
                break;
            case KeyEvent.VK_NUMPAD5:
                fire = true;
                break;
            case KeyEvent.VK_NUMPAD0:
                fire = true;
                break;
        }
    }

    void keyReleased(KeyEvent e) {
        keyReleased(e.getKeyCode());
    }

    void keyReleased(int keyCode) {
        switch (keyCode) {
            case KeyEvent.VK_NUMPAD8:
                up = false;
                break;
            case KeyEvent.VK_NUMPAD2:
                down = false;
                break;
            case KeyEvent.VK_NUMPAD4:
                left = false;
                break;
            case KeyEvent.VK_NUMPAD6:
                right = false;
                break;
                // Diagonalen: beide Richtungen einzeln freigeben
                // damit nach Diagonal-Release die andere Richtung
                // noch aktiv sein kann wenn sie separat gedrueckt wurde
            case KeyEvent.VK_NUMPAD7:
                up = false;
                left = false;
                break;
            case KeyEvent.VK_NUMPAD9:
                up = false;
                right = false;
                break;
            case KeyEvent.VK_NUMPAD1:
                down = false;
                left = false;
                break;
            case KeyEvent.VK_NUMPAD3:
                down = false;
                right = false;
                break;
            case KeyEvent.VK_NUMPAD5:
                fire = false;
                break;
            case KeyEvent.VK_NUMPAD0:
                fire = false;
                break;
        }
    }

    // ----------------------------------------------------------------
    //  JOY1DAT Register ($DFF00C)
    //
    //  Gelesen von Agnus. Kodierung:
    //
    //  Bit 9,8 = Y-Achse (vertikal):
    //    Up   -> 10b (Bit9=1, Bit8=0) -> $0200
    //    Down -> 01b (Bit9=0, Bit8=1) -> $0100
    //
    //  Bit 1,0 = X-Achse (horizontal):
    //    Right -> 10b (Bit1=1, Bit0=0) -> $0002
    //    Left  -> 01b (Bit1=0, Bit0=1) -> $0001
    //
    //  Diagonal = OR beider Achsen
    // ----------------------------------------------------------------
    int readJoy1dat() {
        joydat &= ~0x0303;

        if (left && !right) {
            joydat |= 0x0300;
        }
        if (right && !left) {
            joydat |= 0x0003;
        }
        if (up && !down) {
            joydat ^= 0x0100;
        }
        if (down && !up) {
            joydat ^= 0x0001;
        }

        return joydat & 0xFFFF;
    }

    void writeJoytest(int value) {
        joydat &= 0x0303;
        joydat |= value & 0xFCFC;
    }

    // ----------------------------------------------------------------
    //  Fire Button
    //  CIA-A PRA Bit 7 = /FIR1 (active low = Port 2 Fire)
    // ----------------------------------------------------------------
    boolean isFireDown() {
        return fire;
    }

    // ----------------------------------------------------------------
    //  Getter (fuer Debug/Test)
    // ----------------------------------------------------------------
    boolean isUp() {
        return up;
    }

    boolean isDown() {
        return down;
    }

    boolean isLeft() {
        return left;
    }

    boolean isRight() {
        return right;
    }

    // ----------------------------------------------------------------
    //  Direkte Setter (fuer Cursor-Modus)
    // ----------------------------------------------------------------
    void setUp(boolean pressed) {
        up = pressed;
    }

    void setDown(boolean pressed) {
        down = pressed;
    }

    void setLeft(boolean pressed) {
        left = pressed;
    }

    void setRight(boolean pressed) {
        right = pressed;
    }

    void setFire(boolean pressed) {
        fire = pressed;
    }

    @Override
    public String toString() {
        return String.format(
                "Joy2[up=%b dn=%b lf=%b rt=%b fire=%b dat=$%04X]",
                up, down, left, right, fire, readJoy1dat());
    }
}
