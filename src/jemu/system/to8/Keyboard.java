/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Thomson TO8 Keyboard Based on reference Keyboard.java.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.to8;

import java.awt.event.KeyEvent;
import jemu.core.device.keyboard.MatrixKeyboard;

/**
 * Thomson TO8 Keyboard
 *
 * <p>Based on reference Keyboard.java. Uses ftable[shift][scancode] = javaKeyCode lookup.
 */
public class Keyboard extends MatrixKeyboard {

    protected int[][] ftable = new int[4][256];
    protected TO8 computer;
    protected int shift = 0;

    public Keyboard() {
        super("TO8 Keyboard", 1, 1);
        initTables();
    }

    protected void initTables() {
        for (int i = 0; i < 256; i++) {
            ftable[0][i] = 0;
            ftable[1][i] = 0;
            ftable[2][i] = 0;
            ftable[3][i] = 0;
        }

        // Shift + numbers
        ftable[1][0xA9] = KeyEvent.VK_1;
        ftable[1][0xA1] = KeyEvent.VK_2;
        ftable[1][0x99] = KeyEvent.VK_3;
        ftable[1][0x91] = KeyEvent.VK_4;
        ftable[1][0x89] = KeyEvent.VK_5;
        ftable[1][0x81] = KeyEvent.VK_6;
        ftable[1][0xB1] = KeyEvent.VK_7;
        ftable[1][0xB9] = KeyEvent.VK_8;
        ftable[1][0xC1] = KeyEvent.VK_9;
        ftable[1][0xC9] = KeyEvent.VK_0;

        // Normal numbers
        ftable[0][0x29] = KeyEvent.VK_1;
        ftable[0][0x21] = KeyEvent.VK_2;
        ftable[0][0x19] = KeyEvent.VK_3;
        ftable[0][0x11] = KeyEvent.VK_4;
        ftable[0][0x09] = KeyEvent.VK_5;
        ftable[0][0x01] = KeyEvent.VK_6;
        ftable[0][0x31] = KeyEvent.VK_7;
        ftable[0][0x39] = KeyEvent.VK_8;
        ftable[0][0x41] = KeyEvent.VK_9;
        ftable[0][0x49] = KeyEvent.VK_0;

        // Special keys
        ftable[0][0x4C] = KeyEvent.VK_MINUS;
        ftable[0][0x0C] = KeyEvent.VK_EQUALS;
        ftable[0][0x96] = KeyEvent.VK_BACK_SPACE;
        ftable[1][0xCC] = KeyEvent.VK_MINUS;
        ftable[1][0x8C] = KeyEvent.VK_EQUALS;
        ftable[1][0x96] = KeyEvent.VK_BACK_SPACE;

        // Shift + letters
        ftable[1][0xAA] = KeyEvent.VK_A;
        ftable[1][0x8F] = KeyEvent.VK_B;
        ftable[1][0x9F] = KeyEvent.VK_C;
        ftable[1][0x9B] = KeyEvent.VK_D;
        ftable[1][0x9A] = KeyEvent.VK_E;
        ftable[1][0x93] = KeyEvent.VK_F;
        ftable[1][0x8B] = KeyEvent.VK_G;
        ftable[1][0x83] = KeyEvent.VK_H;
        ftable[1][0xBA] = KeyEvent.VK_I;
        ftable[1][0xB3] = KeyEvent.VK_J;
        ftable[1][0xBB] = KeyEvent.VK_K;
        ftable[1][0xC3] = KeyEvent.VK_L;
        ftable[1][0xCB] = KeyEvent.VK_M;
        ftable[1][0x87] = KeyEvent.VK_N;
        ftable[1][0xC2] = KeyEvent.VK_O;
        ftable[1][0xCA] = KeyEvent.VK_P;
        ftable[1][0xAB] = KeyEvent.VK_Q;
        ftable[1][0x92] = KeyEvent.VK_R;
        ftable[1][0xA3] = KeyEvent.VK_S;
        ftable[1][0x8A] = KeyEvent.VK_T;
        ftable[1][0xB2] = KeyEvent.VK_U;
        ftable[1][0x97] = KeyEvent.VK_V;
        ftable[1][0xAF] = KeyEvent.VK_W;
        ftable[1][0xA7] = KeyEvent.VK_X;
        ftable[1][0x82] = KeyEvent.VK_Y;
        ftable[1][0xA2] = KeyEvent.VK_Z;

        // Normal letters
        ftable[0][0x2A] = KeyEvent.VK_A;
        ftable[0][0x0F] = KeyEvent.VK_B;
        ftable[0][0x1F] = KeyEvent.VK_C;
        ftable[0][0x1B] = KeyEvent.VK_D;
        ftable[0][0x1A] = KeyEvent.VK_E;
        ftable[0][0x13] = KeyEvent.VK_F;
        ftable[0][0x0B] = KeyEvent.VK_G;
        ftable[0][0x03] = KeyEvent.VK_H;
        ftable[0][0x3A] = KeyEvent.VK_I;
        ftable[0][0x33] = KeyEvent.VK_J;
        ftable[0][0x3B] = KeyEvent.VK_K;
        ftable[0][0x43] = KeyEvent.VK_L;
        ftable[0][0x4B] = KeyEvent.VK_M;
        ftable[0][0x07] = KeyEvent.VK_N;
        ftable[0][0x42] = KeyEvent.VK_O;
        ftable[0][0x4A] = KeyEvent.VK_P;
        ftable[0][0x2B] = KeyEvent.VK_Q;
        ftable[0][0x12] = KeyEvent.VK_R;
        ftable[0][0x23] = KeyEvent.VK_S;
        ftable[0][0x0A] = KeyEvent.VK_T;
        ftable[0][0x32] = KeyEvent.VK_U;
        ftable[0][0x17] = KeyEvent.VK_V;
        ftable[0][0x2F] = KeyEvent.VK_W;
        ftable[0][0x27] = KeyEvent.VK_X;
        ftable[0][0x02] = KeyEvent.VK_Y;
        ftable[0][0x22] = KeyEvent.VK_Z;

        // Space and Enter
        ftable[0][0x34] = KeyEvent.VK_SPACE;
        ftable[1][0x34] = KeyEvent.VK_SPACE;
        ftable[0][0x46] = KeyEvent.VK_ENTER;
        ftable[1][0x46] = KeyEvent.VK_ENTER;

        // Cursor keys
        ftable[0][0x04] = KeyEvent.VK_UP;
        ftable[0][0x0D] = KeyEvent.VK_LEFT;
        ftable[0][0x05] = KeyEvent.VK_RIGHT;
        ftable[0][0x3D] = KeyEvent.VK_DOWN;
        ftable[1][0x04] = KeyEvent.VK_UP;
        ftable[1][0x0D] = KeyEvent.VK_LEFT;
        ftable[1][0x05] = KeyEvent.VK_RIGHT;
        ftable[1][0x3D] = KeyEvent.VK_DOWN;

        // Function keys
        ftable[0][0x20] = KeyEvent.VK_F1;
        ftable[1][0xA0] = KeyEvent.VK_F1;
        ftable[0][0x00] = KeyEvent.VK_F2;
        ftable[1][0x80] = KeyEvent.VK_F2;
        ftable[0][0x08] = KeyEvent.VK_F3;
        ftable[1][0x88] = KeyEvent.VK_F3;
        ftable[0][0x10] = KeyEvent.VK_F4;
        ftable[1][0x90] = KeyEvent.VK_F4;
        ftable[0][0x18] = KeyEvent.VK_F5;
        ftable[1][0x98] = KeyEvent.VK_F5;

        // Joystick
        ftable[3][0x01] = KeyEvent.VK_NUMPAD8;
        ftable[3][0x02] = KeyEvent.VK_NUMPAD4;
        ftable[3][0x03] = KeyEvent.VK_NUMPAD6;
        ftable[3][0x04] = KeyEvent.VK_NUMPAD2;
        ftable[3][0x05] = KeyEvent.VK_NUMPAD5;

        // --- Fehlende Satzzeichen (Thomson TO8 Matrix) ---
        // Komma (,) und Fragezeichen (?) -> TO8 Scancodes: 0x37 und 0xB7
        ftable[0][0x37] = KeyEvent.VK_COMMA;
        ftable[1][0xB7] = KeyEvent.VK_COMMA;

        // Semikolon (;) -> TO8 Scancodes: 0x3F
        ftable[0][0x3F] = KeyEvent.VK_SEMICOLON;
        ftable[1][0xBF] = KeyEvent.VK_SEMICOLON;

        // Doppelpunkt (:) -> TO8 Scancodes: 0x47
        ftable[1][0x3F] = KeyEvent.VK_COMMA; // ;
        ftable[1][0x47] = KeyEvent.VK_PERIOD; // :

        // Direkte PC-Tasten-Zuordnungen für Punkt (.) und Schrägstrich (/)
        // Auf modernen Tastaturen drückt man "." ohne Shift.
        // Der Emulator sendet dann den TO8-Scancode 0xBF (was beim TO8 "Shift + ;" entspricht).
        ftable[0][0xBF] = KeyEvent.VK_PERIOD;
        ftable[1][0xBF] = KeyEvent.VK_PERIOD; // Falls Shift auf dem PC versehentlich gehalten wird

        // Gleiches Prinzip für den Schrägstrich (/) -> TO8 Scancode 0xC7
        ftable[0][0xC7] = KeyEvent.VK_SLASH;
        ftable[1][0xC7] = KeyEvent.VK_SLASH;
    }

    public void setComputer(TO8 computer) {
        this.computer = computer;
    }

    @Override
    public void reset() {
        super.reset();
        shift = 0;
    }

    @Override
    public void keyPressed(int javaKeyCode) {
        if (javaKeyCode == KeyEvent.VK_SHIFT) {
            shift = 1;
            return;
        }

        if (computer == null || computer.memory == null) {
            return;
        }

        // Scan joystick table first
        for (int i = 0; i < 256; i++) {
            if (ftable[3][i] == javaKeyCode) {
                computer.memory.setJoy(i);
                return;
            }
        }

        // Scan keyboard table
        for (int i = 0; i < 256; i++) {
            if (ftable[shift][i] == javaKeyCode) {
                computer.memory.setKey(i);
                return;
            }
        }
    }

    @Override
    public void keyReleased(int javaKeyCode) {
        if (javaKeyCode == KeyEvent.VK_SHIFT) {
            shift = 0;
            return;
        }

        if (computer == null || computer.memory == null) {
            return;
        }

        // Scan joystick table first
        for (int i = 0; i < 256; i++) {
            if (ftable[3][i] == javaKeyCode) {
                computer.memory.remJoy(i);
                return;
            }
        }

        // Scan keyboard table
        for (int i = 0; i < 256; i++) {
            if (ftable[shift][i] == javaKeyCode) {
                computer.memory.remKey(i);
                return;
            }
        }
    }

    @Override
    protected void keyChanged(int col, int row, int oldValue, int newValue) {}

    @Override
    public int readPort(int port) {
        return 0xFF;
    }

    @Override
    public void writePort(int port, int value) {}
}
