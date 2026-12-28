/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Host-only pacing for unrestricted execution; never changes device clocks.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device;

import jemu.core.device.sound.SoundPlayer;

/** Host-only pacing for unrestricted execution; never changes device clocks. */
public final class WarpTiming {
    private final java.util.function.LongSupplier clock;
    private long measuredAt, measuredCycles, nextDisplay;
    private volatile double speed = 2.0;

    public WarpTiming() {
        this(System::nanoTime);
    }

    WarpTiming(java.util.function.LongSupplier clock) {
        this.clock = clock;
    }

    public void start(long cycles) {
        measuredAt = clock.getAsLong();
        measuredCycles = cycles;
        nextDisplay = measuredAt;
        speed = 2.0;
    }

    public double getSpeed() {
        return speed;
    }

    /** Called at every emulated frame, including frames not sent to Swing. */
    public boolean frame(long cycles, int clockRate, SoundPlayer sound) {
        long now = clock.getAsLong();
        long elapsed = now - measuredAt;
        if (cycles < measuredCycles) {
            start(cycles); // Reset/load-state can rewind the emulated clock.
        } else if (elapsed >= 100_000_000L) {
            speed =
                    Math.max(
                            1.0,
                            (cycles - measuredCycles)
                                    * 1_000_000_000.0
                                    / (elapsed * (double) clockRate));
            measuredAt = now;
            measuredCycles = cycles;
        }
        if (sound != null) sound.setPlaybackSpeed(speed);
        if (now < nextDisplay) return false;
        nextDisplay = now + 20_000_000L;
        return true;
    }
}
