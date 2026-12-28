/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Einstein Serial hardware component for Tatung Einstein.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.einstein;

import java.util.ArrayDeque;
/** 8251 register state and disconnected RS232 endpoint; no imaginary received bytes. */
public final class EinsteinSerial {
    private int mode, command;
    private boolean expectMode = true;
    private final ArrayDeque<Integer> rx = new ArrayDeque<Integer>();
    private final StringBuilder tx = new StringBuilder();

    public void reset() {
        mode = command = 0;
        expectMode = true;
        rx.clear();
    }

    public int read(int r) {
        if ((r & 1) == 0) return rx.isEmpty() ? 0 : rx.removeFirst();
        return 5 | (rx.isEmpty() ? 0 : 2);
    }

    public void write(int r, int v) {
        v &= 255;
        if ((r & 1) == 0) {
            if ((command & 1) != 0) tx.append((char) v);
        } else if (expectMode) {
            mode = v;
            expectMode = false;
        } else if ((v & 64) != 0) reset();
        else command = v;
    }

    public void receive(int v) {
        if ((command & 4) != 0) rx.add(v & 255);
    }

    public String getTransmittedText() {
        return tx.toString();
    }
}
