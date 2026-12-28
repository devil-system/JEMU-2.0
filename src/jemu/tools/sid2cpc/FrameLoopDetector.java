/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Conservative musical fallback: verify three cycles, allowing 40 ms timing
 *               jitter.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc;

import java.util.*;
/** Conservative musical fallback: verify three cycles, allowing 40 ms timing jitter. */
final class FrameLoopDetector {
    static MusicalLoopDetector.Match find(byte[] raw) {
        int n = raw.length / 11;
        if (n < 2400) return null;
        int[][] keys = new int[3][n];
        for (int i = 0; i < n; i++)
            for (int v = 0; v < 3; v++) {
                int p = (raw[i * 11 + v * 2] & 255) | ((raw[i * 11 + v * 2 + 1] & 255) << 8),
                        mix = raw[i * 11 + 7] & 255;
                int note =
                        (int)
                                Math.round(
                                        69
                                                + 12
                                                        * Math.log(62500.0 / Math.max(1, p) / 440)
                                                        / Math.log(2));
                keys[v][i] =
                        (raw[i * 11 + 8 + v] & 15) < 2
                                ? 0
                                : 512
                                        + ((mix & (1 << v)) == 0
                                                ? Math.max(0, Math.min(127, note)) + 1
                                                : 0)
                                        + ((mix & (8 << v)) == 0 ? 256 : 0);
            }
        List<int[]> best = new ArrayList<int[]>();
        for (int lag = 800; lag <= n / 3; lag++) {
            int start = n - 2 * lag;
            int[] hits = new int[3];
            for (int s = 0; s < 384; s++) {
                int at = start + (int) ((long) s * (2 * lag - 1) / 383);
                for (int v = 0; v < 3; v++) if (equal(keys[v], at, lag)) hits[v]++;
            }
            int score = Math.min(hits[0], Math.min(hits[1], hits[2]));
            if (score < 360) continue;
            best.add(new int[] {lag, score});
        }
        Collections.sort(best, (a, b) -> Integer.compare(b[1], a[1]));
        for (int c = 0; c < Math.min(32, best.size()); c++) {
            int lag = best.get(c)[0], start = n - 3 * lag;
            boolean ok = true;
            Set<Integer> varied = new HashSet<Integer>();
            for (int v = 0; v < 3 && ok; v++) {
                int hits = 0, active = 0;
                for (int at = start + lag; at < n; at++) {
                    if (equal(keys[v], at, lag)) hits++;
                    if (keys[v][at] != 0) active++;
                    varied.add(v * 1024 + keys[v][at]);
                }
                if (hits < 2 * lag * .95) ok = false;
            }
            if (ok && varied.size() >= 24) return new MusicalLoopDetector.Match(start, start + lag);
        }
        return null;
    }

    static boolean equal(int[] keys, int at, int lag) {
        int reference = at - lag;
        for (int d = -2; d <= 2; d++)
            if (reference + d >= 0
                    && reference + d < keys.length
                    && keys[at] == keys[reference + d]) return true;
        return false;
    }
}
