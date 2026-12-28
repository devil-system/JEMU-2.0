/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MSX relative mouse, connected through the DSE X7 adapter's PIO A pins.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a5105;

/**
 * MSX relative mouse, connected through the DSE X7 adapter's PIO A pins. Protocol cross-checked
 * against openMSX src/input/Mouse.cc (no copied code). Deltas are signed bytes, high X, low X, high
 * Y, low Y. The alternate scan returns zero to distinguish a mouse from an MSX trackball.
 */
final class MSXMouseProtocol {
    private static final long TIMEOUT = A5105.CLOCK_HZ * 1500L / 1000000L;
    private boolean enabled = true;
    private int phase = 7, buttons = 0x30, pendingX, pendingY, x, y;
    private long lastWrite = Long.MIN_VALUE;

    synchronized boolean isEnabled() {
        return enabled;
    }

    synchronized void setEnabled(boolean value) {
        enabled = value;
        reset();
    }

    synchronized void reset() {
        phase = 7;
        buttons = 0x30;
        pendingX = pendingY = x = y = 0;
        lastWrite = Long.MIN_VALUE;
    }

    synchronized void releaseHostInput() {
        buttons = 0x30;
        pendingX = pendingY = 0;
    }

    synchronized void clearPointerMotion() {
        pendingX = pendingY = 0;
    }

    synchronized void move(int dx, int dy) {
        // MSX deltas are opposite to host screen coordinates.
        pendingX = (int) Math.max(-32767, Math.min(32767, (long) pendingX - dx));
        pendingY = (int) Math.max(-32767, Math.min(32767, (long) pendingY - dy));
    }

    synchronized void button(int button, boolean released) {
        int mask = button == 0 ? 0x10 : button == 2 ? 0x20 : 0;
        if (released) buttons |= mask;
        else buttons &= ~mask;
    }

    synchronized void write(int value, long cycles) {
        if (!enabled) return;
        if (lastWrite == Long.MIN_VALUE || cycles < lastWrite || cycles - lastWrite > TIMEOUT)
            phase = 7;
        lastWrite = cycles;
        boolean high = (value & 0x40) != 0;
        if ((phase & 1) == 0) {
            if (!high) phase++;
        } else if (high) {
            phase = (phase + 1) & 7;
            if (phase == 0) {
                x = Math.max(-127, Math.min(127, pendingX));
                y = Math.max(-127, Math.min(127, pendingY));
                pendingX -= x;
                pendingY -= y;
            } else if (phase == 4) {
                x = y = 0;
            }
        }
    }

    synchronized int read() {
        if (!enabled) return 0x3f;
        int axis = (phase & 3) < 2 ? x : y;
        return buttons | (((phase & 1) == 0 ? axis >> 4 : axis) & 15);
    }
}
