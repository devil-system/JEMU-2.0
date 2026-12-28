/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Three independently clocked 8253 channels, including gate and count latches.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.mz;
/** Three independently clocked 8253 channels, including gate and count latches. */
final class MZPIT {
    final Channel[] channels = {new Channel(), new Channel(), new Channel()};

    static final class Channel {
        int reload, count, mode, access = 3, lo, phase, latched = -1, readPhase;
        boolean high, gate = true, enabled, lowPulse, bcd;
    }

    void reset() {
        for (int i = 0; i < 3; i++) channels[i] = new Channel();
        channels[0].gate = false;
    }

    MZPIT() {
        reset();
    }

    int read(int n) {
        Channel c = channels[n];
        int v = c.latched >= 0 ? c.latched : c.count & 65535;
        if (c.bcd) {
            int x = c.latched >= 0 ? c.latched : c.count;
            v = (x % 10) | ((x / 10 % 10) << 4) | ((x / 100 % 10) << 8) | ((x / 1000 % 10) << 12);
        }
        if (c.access == 1) {
            c.latched = -1;
            return v & 255;
        }
        if (c.access == 2) {
            c.latched = -1;
            return v >> 8 & 255;
        }
        int result = c.readPhase == 0 ? v & 255 : v >> 8 & 255;
        c.readPhase ^= 1;
        if (c.readPhase == 0) c.latched = -1;
        return result;
    }

    void write(int n, int value) {
        value &= 255;
        if (n == 3) {
            int ch = value >> 6;
            if (ch == 3) return;
            Channel c = channels[ch];
            int access = value >> 4 & 3;
            if (access == 0) {
                if (c.latched < 0) c.latched = c.count;
                c.readPhase = 0;
                return;
            }
            c.access = access;
            c.mode = value >> 1 & 7;
            if (c.mode > 5) c.mode -= 4;
            c.bcd = (value & 1) != 0;
            c.enabled = false;
            c.high = c.mode != 0;
            c.phase = c.readPhase = 0;
            c.latched = -1;
            return;
        }
        Channel c = channels[n];
        int v;
        if (c.access == 3) {
            if (c.phase == 0) {
                c.lo = value;
                c.phase = 1;
                return;
            }
            v = c.lo | (value << 8);
            c.phase = 0;
        } else v = c.access == 1 ? value : value << 8;
        if (c.bcd) v = (v & 15) + 10 * (v >> 4 & 15) + 100 * (v >> 8 & 15) + 1000 * (v >> 12 & 15);
        c.reload = v == 0 ? (c.bcd ? 10000 : 65536) : v;
        c.count = c.reload;
        c.enabled = true;
        c.lowPulse = false;
        c.high = c.mode != 0;
    }

    void gate(int n, boolean on) {
        Channel c = channels[n];
        boolean rising = on && !c.gate;
        c.gate = on;
        if (!on && (c.mode == 2 || c.mode == 3)) c.high = true;
        if (rising && (c.mode == 1 || c.mode == 2 || c.mode == 3 || c.mode == 5)) {
            c.count = c.reload;
            c.enabled = c.reload > 0;
            if (c.mode == 1) c.high = false;
        }
    }

    boolean tick(int n) {
        Channel c = channels[n];
        boolean old = c.high;
        if (!c.enabled || !c.gate) return false;
        if (c.mode == 3) {
            if (c.count > 0) c.count--;
            int half = (c.reload + 1) / 2;
            if (c.high && c.count == c.reload - half) c.high = false;
            if (c.count <= 0) {
                c.count = c.reload;
                c.high = true;
            }
        } else if (c.mode == 2) {
            c.high = true;
            if (--c.count <= 1) c.high = false;
            if (c.count <= 0) {
                c.count = c.reload;
                c.high = true;
            }
        } else if (c.mode == 4 || c.mode == 5) {
            if (c.lowPulse) {
                c.high = true;
                c.enabled = false;
                c.lowPulse = false;
            } else if (--c.count <= 0) {
                c.high = false;
                c.lowPulse = true;
            }
        } else if (--c.count <= 0) {
            c.high = true;
            c.enabled = false;
        }
        return !old && c.high;
    }
}
