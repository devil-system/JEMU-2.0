/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Expose JEMU's own mixed/filter output without converting it to AY.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc;

import jemu.tools.sid2cpc.emulation.core.device.sound.SID;
/** Expose JEMU's own mixed/filter output without converting it to AY. */
final class NativeSID extends SID {
    NativeSID(int clock, boolean model8580) {
        super(clock, model8580);
    }

    double voiceSample(int index) {
        return voice[index].getOutput() / 32768.0;
    }

    double filterFrequency() {
        return filterW0 * clockSpeed / (2 * Math.PI);
    }

    int sample() {
        int value =
                outputSampleCount > 0 ? (int) (outputAccumulator / outputSampleCount) : lastOutput;
        outputAccumulator = 0;
        outputSampleCount = 0;
        dcFilterState += ((value - dcFilterState) >> 8);
        value -= dcFilterState;
        return (toAudioByte(value) - 128) << 8;
    }
}
