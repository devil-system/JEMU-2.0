/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      An abstract class designed to play sound and provide emulation timing.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc.emulation.core.device.sound;

import jemu.tools.sid2cpc.emulation.core.device.*;

/**
 * An abstract class designed to play sound and provide emulation timing.
 *
 * @author Richard Wilson
 */
public abstract class SoundPlayer
        implements ComputerTimer { // Probably should be an interface, but how efficient are they?

    protected int format = 0; // Legacy sink API; SID2CPC owns JavaSound output.

    public int getClockAdder(int test, int cyclesPerSecond) {
        return (int) ((long) test * (long) getSampleRate() / (long) cyclesPerSecond);
    }

    public abstract int getSampleRate();

    public abstract void writeMono(int value);

    public abstract void writeStereo(int a, int b);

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
