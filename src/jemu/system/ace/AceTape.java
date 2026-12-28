/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Ace TAP chunks converted to cassette edges.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ace;

import java.io.IOException;
import java.util.ArrayList;

/**
 * Ace TAP chunks converted to cassette edges. Durations use 44.1kHz units. Timing reference: MAME
 * ace_tap.cpp (Wilbert Pol, BSD-3-Clause). Ace TAP omits the on-tape block-type byte; it is
 * inserted here.
 */
final class AceTape {
    private final int[] pulses;
    private int index, remaining;
    private long clock;
    private boolean playing, high;

    AceTape(byte[] bytes) throws IOException {
        if (bytes.length < 28 || (bytes[0] & 255) != 26 || bytes[1] != 0)
            throw new IOException("Not an Ace TAP header");
        ArrayList<Integer> p = new ArrayList<Integer>();
        int blocks = 0;
        for (int pos = 0; pos < bytes.length; ) {
            if (pos + 2 > bytes.length) throw new IOException("Truncated TAP length");
            int n = (bytes[pos] & 255) | ((bytes[pos + 1] & 255) << 8);
            pos += 2;
            if (n < 1 || pos + n > bytes.length) throw new IOException("Truncated TAP block");
            p.add(-88200);
            for (int i = 0; i < (n == 26 ? 4096 : 512); i++) {
                p.add(27);
                p.add(-27);
            }
            p.add(8);
            p.add(-11);
            emit(p, n == 26 ? 0 : 255);
            for (int j = 0; j < n; j++) emit(p, bytes[pos + j] & 255);
            p.add(12);
            p.add(-57);
            p.add(-132300);
            pos += n;
            blocks++;
        }
        if ((blocks & 1) != 0) throw new IOException("TAP needs header/data pairs");
        pulses = new int[p.size()];
        for (int i = 0; i < p.size(); i++) pulses[i] = p.get(i);
        rewind();
    }

    private static void emit(ArrayList<Integer> p, int b) {
        for (int i = 7; i >= 0; i--) {
            boolean one = (b & (1 << i)) != 0;
            p.add(one ? 21 : 10);
            p.add(one ? -22 : -11);
        }
    }

    void rewind() {
        index = 0;
        clock = 0;
        remaining = Math.abs(pulses[0]);
        high = pulses[0] > 0;
    }

    void setPlaying(boolean p) {
        playing = p;
    }

    boolean isPlaying() {
        return playing;
    }

    boolean high() {
        return playing && high;
    }

    void cycle() {
        if (!playing) return;
        clock += 44100;
        if (clock >= Ace.CLOCK_HZ) {
            clock -= Ace.CLOCK_HZ;
            if (--remaining == 0) {
                if (++index == pulses.length) {
                    playing = false;
                    high = false;
                    return;
                }
                remaining = Math.abs(pulses[index]);
                high = pulses[index] > 0;
            }
        }
    }

    int percent() {
        return pulses.length == 0 ? 0 : (int) ((long) index * 100 / pulses.length);
    }
}
