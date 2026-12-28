/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MTX byte stream -> tape edges (LSB first, two half-cycles per bit).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.mtx;

import java.io.IOException;
/**
 * MTX byte stream -> tape edges (LSB first, two half-cycles per bit). Periods: 840/1680 CPU clocks.
 * Each motor start supplies a fresh leader.
 */
final class MTXTape {
    private final byte[] data;
    private int pos, leader, delay, phase, bit, half, current;
    private boolean motor;
    boolean paused;

    MTXTape(byte[] b) throws IOException {
        if (b.length < 18 || (b[0] & 255) != 255) throw new IOException("Invalid MTX tape header");
        data = b.clone();
    }

    void rewind() {
        pos = 0;
        motor = false;
    }

    void motor(boolean on) {
        motor = on;
        if (on) {
            leader = 1500;
            delay = 840;
            phase = 0;
            bit = half = 0;
        }
    }

    int percent() {
        return data.length == 0 ? 0 : (int) ((long) pos * 100 / data.length);
    }

    int position() {
        return pos;
    }

    boolean running() {
        return motor && !paused;
    }

    boolean cycle() {
        if (paused || !motor || --delay > 0) return false;
        if (phase == 0) {
            if (--leader == 0) {
                delay = 1680;
                phase = 1;
            } else delay = 840;
        } else if (phase == 1) {
            delay = 840;
            phase = 2;
            bit = 8;
            half = 1;
        } else {
            if (half == 1) {
                half = 0;
                if (++bit >= 8) {
                    if (pos >= data.length) {
                        motor = false;
                        return true;
                    }
                    current = data[pos++] & 255;
                    bit = 0;
                }
            } else half = 1;
            delay = (current & (1 << bit)) != 0 ? 1680 : 840;
        }
        return true;
    }
}
