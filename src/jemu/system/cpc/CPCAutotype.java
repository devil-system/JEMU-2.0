/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Keyboard typing paced by emulated frames, including in warp mode.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import java.awt.event.KeyEvent;

/** Keyboard typing paced by emulated frames, including in warp mode. */
public final class CPCAutotype {
    private final Keyboard keyboard;
    private String text = "";
    private int index, frame, delay, key;
    private boolean shift;

    public CPCAutotype(Keyboard keyboard) {
        this.keyboard = keyboard;
    }

    public synchronized void type(String text) {
        cancel();
        this.text = text.replace("\r\n", "\n").replace('\r', '\n');
        delay = 20;
    }

    public synchronized void cancel() {
        release();
        text = "";
        index = frame = delay = 0;
    }

    public synchronized boolean isTyping() {
        return index < text.length();
    }

    private void release() {
        if (key != 0) keyboard.keyReleased(key);
        if (shift) keyboard.keyReleased(KeyEvent.VK_SHIFT);
        key = 0;
        shift = false;
    }

    public synchronized void tick() {
        if (delay > 0) {
            delay--;
            return;
        }
        if (!isTyping()) return;
        if (frame == 0) {
            char c = text.charAt(index);
            shift = false;
            switch (c) {
                case '\n':
                    key = KeyEvent.VK_ENTER;
                    break;
                case '!':
                    key = KeyEvent.VK_1;
                    shift = true;
                    break;
                case '"':
                    key = KeyEvent.VK_2;
                    shift = true;
                    break;
                case '#':
                    key = KeyEvent.VK_3;
                    shift = true;
                    break;
                case '$':
                    key = KeyEvent.VK_4;
                    shift = true;
                    break;
                case '%':
                    key = KeyEvent.VK_5;
                    shift = true;
                    break;
                case '&':
                    key = KeyEvent.VK_6;
                    shift = true;
                    break;
                case '\'':
                    key = KeyEvent.VK_7;
                    shift = true;
                    break;
                case '(':
                    key = KeyEvent.VK_8;
                    shift = true;
                    break;
                case ')':
                    key = KeyEvent.VK_9;
                    shift = true;
                    break;
                case '_':
                    key = KeyEvent.VK_0;
                    shift = true;
                    break;
                case '=':
                    key = KeyEvent.VK_MINUS;
                    shift = true;
                    break;
                case ':':
                    key = KeyEvent.VK_QUOTE;
                    break;
                case '*':
                    key = KeyEvent.VK_QUOTE;
                    shift = true;
                    break;
                case '+':
                    key = KeyEvent.VK_SEMICOLON;
                    shift = true;
                    break;
                case '|':
                    key = KeyEvent.VK_OPEN_BRACKET;
                    shift = true;
                    break;
                case '@':
                    key = KeyEvent.VK_OPEN_BRACKET;
                    break;
                case '^':
                    key = KeyEvent.VK_EQUALS;
                    break;
                case '[':
                    key = KeyEvent.VK_CLOSE_BRACKET;
                    break;
                case ']':
                    key = KeyEvent.VK_BACK_SLASH;
                    break;
                case '<':
                    key = KeyEvent.VK_COMMA;
                    shift = true;
                    break;
                case '>':
                    key = KeyEvent.VK_PERIOD;
                    shift = true;
                    break;
                case '?':
                    key = KeyEvent.VK_SLASH;
                    shift = true;
                    break;
                default:
                    key = KeyEvent.getExtendedKeyCodeForChar(Character.toUpperCase(c));
            }
            if (shift) keyboard.keyPressed(KeyEvent.VK_SHIFT);
            keyboard.keyPressed(key);
        }
        if (++frame == 2) release();
        if (frame == 4) {
            if (text.charAt(index) == '\n') delay = 15;
            index++;
            frame = 0;
        }
    }
}
