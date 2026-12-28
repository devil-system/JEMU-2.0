/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Printer output retained independently of the emulator's reset state.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;
/** Printer output retained independently of the emulator's reset state. */
public final class CPCPrinter {
    public final CPCMatrixPrinter matrix = new CPCMatrixPrinter();
    private final StringBuilder text = new StringBuilder();
    private boolean online = true, previousCR;
    private int busyTStates;
    private volatile long revision;

    public synchronized boolean isOnline() {
        return online;
    }

    public synchronized void setOnline(boolean value) {
        online = value;
        busyTStates = 0;
        revision++;
    }

    public synchronized boolean isBusy() {
        return !online || busyTStates > 0;
    }

    public synchronized void cycle() {
        if (busyTStates > 0) busyTStates = Math.max(0, busyTStates - 4);
    }

    public synchronized void resetHandshake() {
        busyTStates = 0;
    }

    public long getRevision() {
        return revision;
    }

    public synchronized void accept(int value, boolean graphics) {
        if (!online) return;
        int ch = value & 127;
        busyTStates = graphics ? 0 : 4000;
        if (graphics) matrix.writeByte(ch);
        else if (ch >= 32 || ch == 10 || ch == 13) {
            if (ch == 13) {
                text.append('\n');
                previousCR = true;
            } else if (ch == 10) {
                if (!previousCR) text.append('\n');
                previousCR = false;
            } else {
                text.append((char) ch);
                previousCR = false;
            }
        }
        revision++;
    }

    public synchronized String getText() {
        return text.toString();
    }

    public synchronized void clear() {
        text.setLength(0);
        previousCR = false;
        matrix.clear();
        revision++;
    }

    public synchronized void selfTest(boolean graphics) {
        if (graphics) {
            for (char c : "JEMU Matrix Printer\r\nNearlyQ / ESC-P self test\r\n".toCharArray())
                matrix.writeByte(c);
            int[] bytes = {27, 'E'};
            for (int b : bytes) matrix.writeByte(b);
            for (char c : "BOLD text 0123456789\r\n".toCharArray()) matrix.writeByte(c);
            matrix.writeByte(27);
            matrix.writeByte('F');
            matrix.writeByte(27);
            matrix.writeByte('K');
            matrix.writeByte(64);
            matrix.writeByte(0);
            for (int i = 0; i < 64; i++) matrix.writeByte(64 >> (i % 7));
        } else text.append("JEMU Text Printer\nABCDEFGHIJKLMNOPQRSTUVWXYZ\n0123456789\n");
        revision++;
    }
}
