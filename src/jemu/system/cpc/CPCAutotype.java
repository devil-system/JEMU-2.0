package jemu.system.cpc;

import java.awt.event.KeyEvent;

/** Keyboard typing paced by emulated frames, including in warp mode. */
public final class CPCAutotype {
    private final Keyboard keyboard;
    private String text = "";
    private int index, frame, delay, key;
    private boolean shift;

    public CPCAutotype(Keyboard keyboard) { this.keyboard = keyboard; }
    public synchronized void type(String text) {
        cancel();
        this.text = text.replace("\r\n", "\n").replace('\r', '\n');
        delay = 20;
    }
    public synchronized void cancel() {
        release();
        text = ""; index = frame = delay = 0;
    }
    public synchronized boolean isTyping() { return index < text.length(); }
    private void release() {
        if (key != 0) keyboard.keyReleased(key);
        if (shift) keyboard.keyReleased(KeyEvent.VK_SHIFT);
        key = 0; shift = false;
    }
    public synchronized void tick() {
        if (delay > 0) { delay--; return; }
        if (!isTyping()) return;
        if (frame == 0) {
            char c = text.charAt(index);
            shift = c == '&' || c == '"' || c == '|';
            key = c == '\n' ? KeyEvent.VK_ENTER : c == '&' ? KeyEvent.VK_6
                : c == '"' ? KeyEvent.VK_2 : c == '|' ? KeyEvent.VK_OPEN_BRACKET
                : KeyEvent.getExtendedKeyCodeForChar(Character.toUpperCase(c));
            if (shift) keyboard.keyPressed(KeyEvent.VK_SHIFT);
            keyboard.keyPressed(key);
        }
        if (++frame == 2) release();
        if (frame == 4) {
            if (text.charAt(index) == '\n') delay = 15;
            index++; frame = 0;
        }
    }
}
