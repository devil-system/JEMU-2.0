/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Three explicit voices, or stable amplitude-based reduction from six.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc;

import java.util.*;
/** Three explicit voices, or stable amplitude-based reduction from six. */
final class VoiceSelector {
    final int[] manual;
    final boolean automatic;
    final int[] slots = {-1, -1, -1};

    VoiceSelector(int[] voices, boolean auto) {
        manual = voices.clone();
        automatic = auto;
    }

    byte[] select(byte[] first, byte[] second) {
        byte[][] chips = {first, second};
        int[] chosen = manual;
        if (automatic) {
            List<Integer> ranked = new ArrayList<Integer>();
            for (int v = 0; v < 6; v++) if (volume(chips, v) > 0) ranked.add(v);
            Collections.sort(ranked, (a, b) -> Double.compare(score(chips, b), score(chips, a)));
            List<Integer> selected = new ArrayList<Integer>();
            for (int v : ranked) {
                boolean duplicate = false;
                for (int old : selected)
                    if (sameNote(chips, v, old)) {
                        duplicate = true;
                        break;
                    }
                if (!duplicate) selected.add(v);
                if (selected.size() == 3) break;
            }
            for (int slot = 0; slot < 3; slot++)
                if (!selected.contains(slots[slot])) slots[slot] = -1;
            for (int v : selected) {
                boolean present = false;
                for (int old : slots) if (old == v) present = true;
                if (!present)
                    for (int slot = 0; slot < 3; slot++)
                        if (slots[slot] < 0) {
                            slots[slot] = v;
                            break;
                        }
            }
            chosen = slots;
        }
        byte[] out = new byte[11];
        int mixer = 0xb8, noise = 31, best = -1;
        for (int ay = 0; ay < 3; ay++) {
            int id = chosen[ay];
            if (id < 0) {
                mixer |= 1 << ay;
                continue;
            }
            byte[] src = chips[id / 3];
            int v = id % 3;
            out[ay * 2] = src[v * 2];
            out[ay * 2 + 1] = src[v * 2 + 1];
            out[8 + ay] = src[8 + v];
            if ((src[7] & (1 << v)) != 0) mixer |= 1 << ay;
            if ((src[7] & (8 << v)) == 0) {
                mixer &= ~(8 << ay);
                int vol = src[8 + v] & 15;
                if (vol > best) {
                    best = vol;
                    noise = src[6] & 31;
                }
            }
        }
        out[6] = (byte) noise;
        out[7] = (byte) mixer;
        return out;
    }

    int volume(byte[][] f, int v) {
        return f[v / 3][8 + v % 3] & 15;
    }

    int period(byte[][] f, int v) {
        byte[] a = f[v / 3];
        int p = v % 3;
        return (a[p * 2] & 255) | ((a[p * 2 + 1] & 255) << 8);
    }

    int mode(byte[][] f, int v) {
        int m = f[v / 3][7] & 255, p = v % 3;
        return ((m >> p) & 1) | (((m >> (p + 3)) & 1) << 1);
    }

    double score(byte[][] f, int v) {
        double score = volume(f, v);
        for (int old : slots) if (old == v) score += 2;
        return score;
    }

    boolean sameNote(byte[][] f, int a, int b) {
        int p = period(f, a), q = period(f, b), m = mode(f, a);
        if (m != mode(f, b)) return false;
        if ((m & 2) == 0 && f[a / 3][6] != f[b / 3][6]) return false;
        return Math.abs(p - q) <= Math.max(1, Math.min(p, q) / 100);
    }
}
