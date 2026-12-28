/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Two independent 15-bit divider tones.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nc;

import jemu.core.device.sound.JavaSound16;
/** Two independent 15-bit divider tones. Source clock is approximately 614.4 kHz. */
final class NCSound {
    final JavaSound16 player = new JavaSound16();
    final int[] period = {65535, 65535};
    final double[] phase = new double[2];
    double dc, last;

    void reset() {
        period[0] = period[1] = 65535;
        phase[0] = phase[1] = dc = last = 0;
    }

    void write(int port, int value) {
        int channel = (port >>> 1) & 1;
        period[channel] =
                (port & 1) == 0
                        ? (period[channel] & 65280) | value
                        : (period[channel] & 255) | (value << 8);
    }

    int sample() {
        int total = 0;
        for (int ch = 0; ch < 2; ch++) {
            int p = period[ch] & 32767;
            if ((period[ch] & 32768) != 0 || p == 0) continue;
            phase[ch] += 614400.0 / (player.getSampleRate() * p * 2.0);
            phase[ch] -= Math.floor(phase[ch]);
            total += phase[ch] < .5 ? 6000 : -6000;
        }
        dc = total - last + .995 * dc;
        last = total;
        int s = (int) dc;
        if (!java.awt.GraphicsEnvironment.isHeadless()) player.writeStereo16(s, s);
        return s;
    }
}
