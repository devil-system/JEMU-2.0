/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TO8 Sound System - 1-bit DAC via MC6846 Timer Based on ThomSound reference
 *               implementation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.to8;

import jemu.core.device.sound.SoundDevice;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.sound.SoundUtil;

/**
 * TO8 Sound System - 1-bit DAC via MC6846 Timer
 *
 * <p>Based on ThomSound reference implementation. Sound is produced by toggling output at different
 * frequencies.
 */
public class TO8Sound extends SoundDevice {

    protected TO8 computer;

    // Frame timing
    protected int frameSize; // CPU cycles per frame
    protected int samplesPerFrame; // Audio samples per frame

    // Sound events collected during frame
    protected int[] eventClock; // Clock position of each event
    protected int[] eventValue; // Sound value at each event
    protected int eventCount;
    protected int lastValue;

    // Pseudo-stereo delay buffer
    protected boolean pseudoStereo = false;
    protected int[] delayBuffer;
    protected int delayWritePos;
    protected int delayReadPos;
    protected static final int DELAY_SIZE = 1600;

    public TO8Sound(TO8 computer) {
        super("TO8 Sound");
        this.computer = computer;

        // Create sound player (stereo for pseudo-stereo support)
        player = SoundUtil.getSoundPlayer(true);
        player.setFormat(SoundUtil.UPCM8);

        // TO8: 1MHz CPU, 50Hz frame rate
        frameSize = TO8.CYCLES_PER_FRAME;
        samplesPerFrame = (player.getSampleRate() / 50) * 2; // *2 for stereo

        // Allocate event buffers
        eventClock = new int[frameSize];
        eventValue = new int[frameSize];

        // Delay buffer for pseudo-stereo
        delayBuffer = new int[DELAY_SIZE];

        reset();
    }

    @Override
    public void reset() {
        eventCount = 0;
        lastValue = 0x80; // Center value (unsigned 8-bit)
        delayWritePos = DELAY_SIZE - 1;
        delayReadPos = 0;
        for (int i = 0; i < DELAY_SIZE; i++) {
            delayBuffer[i] = 0x80;
        }
        if (player != null) {
            player.resync();
        }
    }

    /** Start a new frame - clear event buffer */
    public void startFrame() {
        eventCount = 0;
    }

    /**
     * Add a sound event at a specific clock position
     *
     * @param clock CPU clock position within frame
     * @param value Sound value (0x00 = low, 0xFF = high for 1-bit DAC)
     */
    public void addEvent(int clock, int value) {
        if (eventCount < eventClock.length) {
            // Convert CPU clock to sample position
            eventClock[eventCount] = (clock * samplesPerFrame) / frameSize;
            eventValue[eventCount] = value;
            eventCount++;
        }
    }

    /** Generate audio samples for the completed frame. Called at end of each video frame. */
    public void updateSamples() {
        if (player == null) {
            return;
        }

        int eventIndex = 0;
        int currentValue = lastValue;

        // Generate samples for this frame
        for (int i = 0; i < samplesPerFrame - 1; i += 2) {
            // Check for events at this sample position
            while (eventIndex < eventCount && eventClock[eventIndex] <= i) {
                currentValue = eventValue[eventIndex];
                eventIndex++;
            }

            // Left channel
            int left = currentValue;

            // Right channel (with optional pseudo-stereo delay)
            int right;
            if (pseudoStereo) {
                writeDelay(currentValue);
                right = readDelay();
            } else {
                right = currentValue;
            }

            // Write stereo sample
            player.writeStereo(left, right);
        }

        lastValue = currentValue;
    }

    /** Write value to pseudo-stereo delay buffer */
    protected void writeDelay(int value) {
        delayBuffer[delayWritePos] = value;
        delayWritePos = (delayWritePos + 1) % DELAY_SIZE;
    }

    /** Read value from pseudo-stereo delay buffer */
    protected int readDelay() {
        int value = delayBuffer[delayReadPos];
        delayReadPos = (delayReadPos + 1) % DELAY_SIZE;
        return value;
    }

    public void setPseudoStereo(boolean enabled) {
        pseudoStereo = enabled;
    }

    public boolean isPseudoStereo() {
        return pseudoStereo;
    }

    public void play() {
        if (player != null) {
            player.play();
        }
    }

    public void stop() {
        if (player != null) {
            player.stop();
        }
    }
}
