/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Confirm repeated SID control traces over two further full periods.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc;

import java.util.*;
/** Confirm repeated SID control traces over two further full periods. */
final class MusicalLoopDetector {
    static final class Match {
        int start, end;

        Match(int start, int end) {
            this.start = start;
            this.end = end;
        }
    }

    static final class Candidate {
        int first, second, period;

        Candidate(int a, int b) {
            first = a;
            second = b;
            period = b - a;
        }
    }

    long[] trace = new long[32768];
    int[] frames = new int[32768];
    int count;
    final int window;
    long rolling, power = 1;
    final long base = 0x100000001b3L;
    final Map<Long, Integer> anchors = new HashMap<Long, Integer>();
    final List<Candidate> candidates = new ArrayList<Candidate>();

    MusicalLoopDetector(double rate) {
        window = Math.max(32, (int) Math.round(rate));
        for (int i = 0; i < window; i++) power *= base;
    }

    Match add(long event, int frame) {
        int at = count++;
        if (at == trace.length) {
            trace = Arrays.copyOf(trace, trace.length * 2);
            frames = Arrays.copyOf(frames, frames.length * 2);
        }
        trace[at] = event;
        frames[at] = frame;
        rolling = rolling * base + event;
        if (at >= window) rolling -= trace[at - window] * power;
        for (Iterator<Candidate> it = candidates.iterator(); it.hasNext(); ) {
            Candidate c = it.next();
            int reference = c.first + at - c.second;
            if (trace[reference] != event) {
                it.remove();
                continue;
            }
            if (at - c.second >= 2 * c.period) return new Match(frames[c.first], frames[c.second]);
        }
        if (at < window - 1) return null;
        Integer previous = anchors.get(rolling);
        if (previous == null) {
            anchors.put(rolling, at);
            return null;
        }
        int lag = at - previous;
        if (frame - frames[previous] < 800 || candidates.size() >= 64) return null;
        for (Candidate c : candidates) if (Math.abs(c.period - lag) <= 2) return null;
        // Hashes only identify candidates. Compare actual trace hashes and require
        // varied musical events so sustained notes/silence are not mistaken for songs.
        for (int k = 0; k < window; k++) if (trace[at - k] != trace[previous - k]) return null;
        Set<Long> varied = new HashSet<Long>();
        for (int k = previous; k < at && varied.size() < 16; k++) varied.add(trace[k]);
        if (varied.size() < 16) return null;
        candidates.add(new Candidate(previous, at));
        return null;
    }

    static long event(Conversion.Memory m, int interval) {
        long hash = 0xcbf29ce484222325L;
        for (int chip = 0; chip < (m.second == null ? 1 : 2); chip++) {
            byte[] ram = chip == 0 ? m.ram : m.second.ram;
            for (int r = 0; r < 25; r++) {
                hash ^= ram[0xd400 + r] & 255;
                hash *= 0x100000001b3L;
            }
        }
        return hash ^ (interval * 0x9e3779b97f4a7c15L);
    }
}
