/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps keyboard events to emulated key states for Atari 2600.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atari2600;

import java.awt.event.KeyEvent;

/**
 * Atari 2600 Input Handler
 *
 * <p>Maps PC keyboard to Atari 2600 controls:
 *
 * <p>Player 0 (Joystick): Arrow Keys - Directions Space / Z - Fire Button
 *
 * <p>Player 1 (Joystick): Numpad 8/2/4/6 - Directions Numpad 0 - Fire Button
 *
 * <p>Console Switches: F1 - Select F2 - Reset (Game Reset, not CPU reset) F3 - Color/BW toggle F5 -
 * P0 Difficulty A/B toggle F6 - P1 Difficulty A/B toggle
 *
 * @author Markus
 */
public class Atari2600Keyboard {

    // === PLAYER 0 ===
    protected boolean p0Up = false;
    protected boolean p0Down = false;
    protected boolean p0Left = false;
    protected boolean p0Right = false;
    protected boolean p0Fire = false;

    // === PLAYER 1 ===
    protected boolean p1Up = false;
    protected boolean p1Down = false;
    protected boolean p1Left = false;
    protected boolean p1Right = false;
    protected boolean p1Fire = false;

    // === CONSOLE SWITCHES ===
    protected boolean selectSwitch = false;
    protected boolean resetSwitch = false;
    protected boolean colorMode = true; // true = Color, false = BW
    protected boolean p0DifficultyA = false; // false = B (Novice), true = A (Expert)
    protected boolean p1DifficultyA = false;

    public Atari2600Keyboard() {
        reset();
    }

    public void reset() {
        p0Up = p0Down = p0Left = p0Right = p0Fire = false;
        p1Up = p1Down = p1Left = p1Right = p1Fire = false;
        selectSwitch = resetSwitch = false;
        colorMode = true;
        p0DifficultyA = false;
        p1DifficultyA = false;
    }

    // === KEY EVENTS ===
    public void keyPressed(int keyCode) {
        switch (keyCode) {
                // Player 0 - Arrow keys
            case KeyEvent.VK_UP:
                p0Up = true;
                break;
            case KeyEvent.VK_DOWN:
                p0Down = true;
                break;
            case KeyEvent.VK_LEFT:
                p0Left = true;
                break;
            case KeyEvent.VK_RIGHT:
                p0Right = true;
                break;
            case KeyEvent.VK_SPACE:
            case KeyEvent.VK_Z:
                p0Fire = true;
                break;

                // Player 1 - Numpad
            case KeyEvent.VK_NUMPAD8:
                p1Up = true;
                break;
            case KeyEvent.VK_NUMPAD2:
                p1Down = true;
                break;
            case KeyEvent.VK_NUMPAD4:
                p1Left = true;
                break;
            case KeyEvent.VK_NUMPAD6:
                p1Right = true;
                break;
            case KeyEvent.VK_NUMPAD0:
                p1Fire = true;
                break;

                // Numpad diagonals
            case KeyEvent.VK_NUMPAD7:
                p1Up = true;
                p1Left = true;
                break;
            case KeyEvent.VK_NUMPAD9:
                p1Up = true;
                p1Right = true;
                break;
            case KeyEvent.VK_NUMPAD1:
                p1Down = true;
                p1Left = true;
                break;
            case KeyEvent.VK_NUMPAD3:
                p1Down = true;
                p1Right = true;
                break;

                // Console switches
            case KeyEvent.VK_F1:
                selectSwitch = true;
                break;
            case KeyEvent.VK_F2:
                resetSwitch = true;
                break;
            case KeyEvent.VK_F3:
                colorMode = !colorMode;
                break;
            case KeyEvent.VK_F5:
                p0DifficultyA = !p0DifficultyA;
                break;
            case KeyEvent.VK_F6:
                p1DifficultyA = !p1DifficultyA;
                break;
        }
    }

    public void keyReleased(int keyCode) {
        switch (keyCode) {
                // Player 0
            case KeyEvent.VK_UP:
                p0Up = false;
                break;
            case KeyEvent.VK_DOWN:
                p0Down = false;
                break;
            case KeyEvent.VK_LEFT:
                p0Left = false;
                break;
            case KeyEvent.VK_RIGHT:
                p0Right = false;
                break;
            case KeyEvent.VK_SPACE:
            case KeyEvent.VK_Z:
                p0Fire = false;
                break;

                // Player 1
            case KeyEvent.VK_NUMPAD8:
                p1Up = false;
                break;
            case KeyEvent.VK_NUMPAD2:
                p1Down = false;
                break;
            case KeyEvent.VK_NUMPAD4:
                p1Left = false;
                break;
            case KeyEvent.VK_NUMPAD6:
                p1Right = false;
                break;
            case KeyEvent.VK_NUMPAD0:
                p1Fire = false;
                break;

            case KeyEvent.VK_NUMPAD7:
                p1Up = false;
                p1Left = false;
                break;
            case KeyEvent.VK_NUMPAD9:
                p1Up = false;
                p1Right = false;
                break;
            case KeyEvent.VK_NUMPAD1:
                p1Down = false;
                p1Left = false;
                break;
            case KeyEvent.VK_NUMPAD3:
                p1Down = false;
                p1Right = false;
                break;

                // Console switches (momentary)
            case KeyEvent.VK_F1:
                selectSwitch = false;
                break;
            case KeyEvent.VK_F2:
                resetSwitch = false;
                break;
        }
    }

    // === JOYSTICK QUERIES (used by RIOT) ===
    public boolean isJoystickUp(int player) {
        return player == 0 ? p0Up : p1Up;
    }

    public boolean isJoystickDown(int player) {
        return player == 0 ? p0Down : p1Down;
    }

    public boolean isJoystickLeft(int player) {
        return player == 0 ? p0Left : p1Left;
    }

    public boolean isJoystickRight(int player) {
        return player == 0 ? p0Right : p1Right;
    }

    public boolean isJoystickButton(int player) {
        return player == 0 ? p0Fire : p1Fire;
    }

    // === CONSOLE SWITCH QUERIES (used by RIOT) ===
    public boolean isSelect() {
        return selectSwitch;
    }

    public boolean isConsoleReset() {
        return resetSwitch;
    }

    public boolean isColorMode() {
        return colorMode;
    }

    public boolean isDifficultyA(int player) {
        return player == 0 ? p0DifficultyA : p1DifficultyA;
    }
}
