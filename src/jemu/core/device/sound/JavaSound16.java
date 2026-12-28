/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the shared Java Sound16 emulation component.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.sound;

import javax.sound.sampled.*;
import java.util.Arrays;
/** 44.1-kHz signed 16-bit stereo backend with JavaSound's existing frame clock. */
public final class JavaSound16 extends JavaSound {
    public JavaSound16() {
        super(44, true);
    }

    @Override
    protected void init() {
        fallbackStartNanos = System.nanoTime();
        format = SoundUtil.PCM16;
        channels = 2;
        data = new byte[samples * 4];
        AudioFormat pcm = new AudioFormat(SAMPLE_RATE, 16, 2, true, false);
        try {
            line = AudioSystem.getSourceDataLine(pcm);
            line.open(pcm, SAMPLE_RATE / 12 * 4);
        } catch (Exception e) {
            line = null;
            System.err.println("JavaSound PCM16 unavailable: " + e.getMessage());
        }
    }

    @Override
    public void writeStereo(int left, int right) {
        writeStereo16((left - 128) << 8, (right - 128) << 8);
    }

    @Override
    public void writeMono(int value) {
        writeStereo(value, value);
    }

    @Override
    public void writeStereo16(int left, int right) {
        if (acceptPlaybackFrame()) writeFrame(left, right, !unrestrictedPlayback);
    }

    @Override
    public boolean tryWriteStereo16(int left, int right) {
        return writeFrame(left, right, false);
    }

    private boolean writeFrame(int left, int right, boolean blocking) {
        left = Math.max(-32768, Math.min(32767, left));
        right = Math.max(-32768, Math.min(32767, right));
        data[offset++] = (byte) left;
        data[offset++] = (byte) (left >>> 8);
        data[offset++] = (byte) right;
        data[offset++] = (byte) (right >>> 8);
        if (offset == data.length) {
            offset = 0;
            if (line != null && line.isRunning()) {
                // Only this thread writes to the line; available capacity can
                // only increase until the write, so this cannot wait for audio.
                if (!blocking && line.available() < data.length) return false;
                line.write(data, 0, data.length);
            }
        }
        updates++;
        return true;
    }

    @Override
    public void resync() {
        offset = 0;
        fallbackStartNanos = System.nanoTime();
        Arrays.fill(data, (byte) 0);
        if (line == null) return;
        line.flush();
        startCount = line.getLongFramePosition();
        for (int remaining = SAMPLE_RATE / 10 * 4; remaining > 0; ) {
            int count = Math.min(data.length, remaining);
            line.write(data, 0, count);
            remaining -= count;
        }
    }
}
