/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Effective sample rates of CPCSamplePlayer at the CPC's 4 MHz clock.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.wav2cpc;

/** Effective sample rates of CPCSamplePlayer at the CPC's 4 MHz clock. */
public final class SamplePlaybackRates {
    private SamplePlaybackRates() {}

    // Measured DAC write intervals, including CPC bus waits and the ESC check.
    // Presets correspond to RSX selectors 14, 12, 11, 8, 6, 5, 4, 16.
    private static final int[] MONO_CYCLES = {296, 344, 376, 512, 680, 812, 1012, 264};
    private static final float[] STEREO = {13600F, 12000F, 11025F, 8000F, 6000F, 5513F, 4000F};

    public static float mono(int preset) {
        return 4000000F / MONO_CYCLES[preset];
    }

    public static void configure(float[] rates, boolean mono, boolean reducedRate) {
        for (int i = 0; i < rates.length; i++) {
            rates[i] = mono ? mono(i == 0 && !reducedRate ? 7 : i) : STEREO[i];
        }
    }
}
