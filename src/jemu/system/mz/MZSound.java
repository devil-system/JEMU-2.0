/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      SN76489A square-wave and noise divider, clocked at CPU / 16.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.mz;

import java.util.Arrays;
import jemu.core.device.sound.*;
/** SN76489A square-wave and noise divider, clocked at CPU / 16. */
final class MZSound {
    SoundPlayer player = SoundUtil.getSoundPlayer(false);
    private final int[] periods = {0, 0, 0}, volumes = new int[4], counts = {1, 1, 1};
    private final boolean[] levels = new boolean[3];
    private int latch, noise, shift = 0x4000, noiseCount = 16, clock, audio;
    private static final int[] AMP = new int[16];

    static {
        for (int i = 0; i < 15; i++) AMP[i] = (int) Math.round(24 * Math.pow(10, -i / 10.0));
    }

    MZSound() {
        player.setFormat(SoundUtil.UPCM8);
        reset();
    }

    void reset() {
        Arrays.fill(periods, 0);
        Arrays.fill(volumes, 15);
        Arrays.fill(counts, 1);
        Arrays.fill(levels, false);
        latch = noise = clock = audio = 0;
        shift = 0x4000;
        noiseCount = 16;
    }

    void write(int v) {
        v &= 255;
        if ((v & 128) != 0) latch = (v >>> 4) & 7;
        int ch = latch >>> 1;
        if ((latch & 1) != 0) volumes[ch] = v & 15;
        else if (ch == 3) {
            noise = v & 7;
            shift = 0x4000;
        } else
            periods[ch] =
                    (v & 128) != 0
                            ? (periods[ch] & 0x3f0) | (v & 15)
                            : (periods[ch] & 15) | ((v & 63) << 4);
    }

    boolean speaker;

    void cycle() {
        if (++clock == 16) {
            clock = 0;
            for (int i = 0; i < 3; i++)
                if (--counts[i] <= 0) {
                    counts[i] = periods[i] == 0 ? 1024 : periods[i];
                    levels[i] = !levels[i];
                }
            int n = (noise & 3) == 3 ? (periods[2] == 0 ? 1024 : periods[2]) : 16 << (noise & 3);
            if (--noiseCount <= 0) {
                noiseCount = n * 2;
                int bit = (noise & 4) != 0 ? ((shift ^ (shift >>> 1)) & 1) : shift & 1;
                shift = (shift >>> 1) | (bit << 14);
            }
        }
        if ((audio += player.getSampleRate()) >= MZ.CLOCK_HZ) {
            audio -= MZ.CLOCK_HZ;
            int sample = 0;
            for (int i = 0; i < 3; i++) sample += levels[i] ? AMP[volumes[i]] : -AMP[volumes[i]];
            sample += (shift & 1) != 0 ? AMP[volumes[3]] : -AMP[volumes[3]];
            if (!java.awt.GraphicsEnvironment.isHeadless())
                player.writeMono(Math.max(0, Math.min(255, 128 + sample + (speaker ? 20 : -20))));
        }
    }
}
