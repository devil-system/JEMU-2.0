/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      An abstract class designed to play sound and provide emulation timing.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.sound;

import jemu.core.device.*;

/**
 * An abstract class designed to play sound and provide emulation timing.
 *
 * @author Richard Wilson
 */
public abstract class SoundPlayer
        implements ComputerTimer { // Probably should be an interface, but how efficient are they?

    protected int format = SoundUtil.ULAW;
    protected volatile boolean unrestrictedPlayback;
    private volatile double playbackSpeed = 1.0;
    private double playbackPhase;

    /** Opt-in host output mode. Chip synthesis and emulated clocks keep running. */
    public void setUnrestrictedPlayback(boolean enabled) {
        unrestrictedPlayback = enabled;
        playbackSpeed = enabled ? 2.0 : 1.0;
        playbackPhase = 0;
    }

    public void setPlaybackSpeed(double speed) {
        playbackSpeed = Double.isFinite(speed) ? Math.max(1.0, speed) : 1.0;
    }

    protected final boolean acceptPlaybackFrame() {
        if (!unrestrictedPlayback) return true;
        playbackPhase += 1.0;
        if (playbackPhase < playbackSpeed) return false;
        playbackPhase -= playbackSpeed;
        return true;
    }

    public int getClockAdder(int test, int cyclesPerSecond) {
        return (int) ((long) test * (long) getSampleRate() / (long) cyclesPerSecond);
    }

    public abstract int getSampleRate();

    public abstract void writeMono(int value);

    public abstract void writeStereo(int a, int b);

    /** Signed PCM16 path; older backends retain an unsigned 8-bit fallback. */
    public void writeStereo16(int left, int right) {
        writeStereo(
                Math.max(0, Math.min(255, 128 + (left >> 8))),
                Math.max(0, Math.min(255, 128 + (right >> 8))));
    }

    /** Optional non-blocking host output, used by unrestricted emulation. */
    public boolean tryWriteStereo16(int left, int right) {
        return false;
    }

    public abstract void play();

    public abstract void stop();

    public abstract void resync();

    public abstract void dispose();

    public void setFormat(int value) {
        format = value;
    }

    public int getFormat() {
        return format;
    }
}
