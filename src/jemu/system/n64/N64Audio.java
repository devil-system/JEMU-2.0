/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      N64 AI PCM output and JEMU audio-clock integration.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.n64;

import jemu.core.device.sound.SoundDevice;
import jemu.core.device.sound.SoundPlayer;

/** N64 AI PCM output and JEMU audio-clock integration. */
public final class N64Audio extends SoundDevice {
    private static final int AUDIO_TEST = 0x40000000;
    private final N64Memory memory;
    private int audioAdd, audioCount;
    private long outputSampleCount, activeSampleCount;
    private int peak, lastLeft = 128, lastRight = 128;

    public N64Audio(N64Memory memory) {
        this(memory, Boolean.getBoolean("jemu.n64.noAudio") ? null : new N64SoundPlayer());
    }

    N64Audio(N64Memory memory, SoundPlayer output) {
        super("N64 Audio Interface");
        this.memory = memory;
        player = output;
        audioAdd =
                player != null
                        ? player.getClockAdder(AUDIO_TEST, (int) R4300i.CLOCK)
                        : (int) ((long) AUDIO_TEST * 44100L / R4300i.CLOCK);
    }

    @Override
    public void cycle() {
        if (audioAdd == 0) return;
        audioCount += audioAdd;
        if ((audioCount & AUDIO_TEST) != 0) {
            audioCount -= AUDIO_TEST;
            writeSample();
        }
    }

    int cyclesUntilSample() {
        if (audioAdd <= 0) return Integer.MAX_VALUE;
        return (int) (((long) AUDIO_TEST - audioCount + audioAdd - 1L) / audioAdd);
    }

    void advanceCycles(int cycles) {
        if (audioAdd == 0 || cycles <= 0) return;
        long total = (audioCount & 0xffffffffL) + (long) audioAdd * cycles;
        while (total >= AUDIO_TEST) {
            total -= AUDIO_TEST;
            writeSample();
        }
        audioCount = (int) total;
    }

    private void writeSample() {
        int address = memory.getAIPlaybackAddress();
        int left = 128, right = 128, pcmLeft = 0, pcmRight = 0;
        if (address >= 0) {
            pcmLeft = (short) memory.read16(address);
            pcmRight = (short) memory.read16(address + 2);
            left = clamp8((pcmLeft >> 8) + 128);
            right = clamp8((pcmRight >> 8) + 128);
            activeSampleCount++;
            peak = Math.max(peak, Math.max(Math.abs(pcmLeft), Math.abs(pcmRight)));
        }
        lastLeft = left;
        lastRight = right;
        outputSampleCount++;
        if (player != null) player.writeStereo16(pcmLeft, pcmRight);
    }

    private static int clamp8(int value) {
        return value < 0 ? 0 : value > 255 ? 255 : value;
    }

    public void resetTiming() {
        audioCount = 0;
        outputSampleCount = activeSampleCount = 0;
        peak = 0;
        lastLeft = lastRight = 128;
        if (player != null) player.resync();
    }

    public void resyncOutput() {
        if (player != null) player.resync();
    }

    public void play() {
        if (player != null) player.play();
    }

    public void stop() {
        if (player != null) player.stop();
    }

    public void disposePlayer() {
        if (player != null) player.dispose();
    }

    public long getOutputSampleCount() {
        return outputSampleCount;
    }

    public long getActiveSampleCount() {
        return activeSampleCount;
    }

    public int getPeak() {
        return peak;
    }

    public int getLastLeft() {
        return lastLeft;
    }

    public int getLastRight() {
        return lastRight;
    }

    public int getQueuedFrames() {
        return player instanceof N64SoundPlayer ? ((N64SoundPlayer) player).queuedFrames() : 0;
    }

    public long getDroppedFrames() {
        return player instanceof N64SoundPlayer ? ((N64SoundPlayer) player).droppedFrames() : 0;
    }

    public long getUnderruns() {
        return player instanceof N64SoundPlayer ? ((N64SoundPlayer) player).underruns() : 0;
    }

    SoundPlayer playerForTest() {
        return player;
    }
}
