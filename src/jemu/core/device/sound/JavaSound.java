/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Sends emulated audio samples to the host Java Sound output device.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.sound;

import java.util.Arrays;
import javax.sound.sampled.*;

/**
 * Provides Mono or Stereo sound using the javax.sound.sampled API.
 *
 * @author Richard Wilson
 */
public class JavaSound extends SunAudio {

    public static final int SAMPLE_RATE = 44100;

    protected static AudioFormat STEREO_FORMAT = new AudioFormat(SAMPLE_RATE, 8, 2, false, false);
    protected static AudioFormat MONO_FORMAT = new AudioFormat(SAMPLE_RATE, 8, 1, false, false);

    protected SourceDataLine line;
    protected byte[] data;
    protected int offset = 0;
    protected int channels;
    protected long startCount;
    /** Host-clock fallback used when no native SourceDataLine is available. */
    protected long fallbackStartNanos;

    /**
     * Creates a new instance of JavaSound.
     *
     * @samples Number of samples written to DataLine at a time. Keep low ~32
     * @stereo true for Stereo, false for Mono
     */
    public JavaSound(int samples, boolean stereo) {
        super(samples, stereo);
    }

    @Override
    public int getSampleRate() {
        return SAMPLE_RATE;
    }

    @Override
    @SuppressWarnings("CallToThreadDumpStack")
    protected void init() {
        fallbackStartNanos = System.nanoTime();
        format = SoundUtil.UPCM8;
        channels = stereo ? 2 : 1;
        data = new byte[samples * channels];
        AudioFormat fmt = stereo ? STEREO_FORMAT : MONO_FORMAT;
        try {
            line = AudioSystem.getSourceDataLine(fmt);
            line.open(fmt, SAMPLE_RATE / 12 * channels);
            System.out.println("JavaSound: " + samples + " x " + channels);
            System.out.println("Line Buffer: " + line.getBufferSize() + " for " + line.getClass());
        } catch (Exception e) {
            System.err.println("JavaSound unavailable for " + fmt + ": " + e.getMessage());
            line = null;
        }
    }

    @Override
    public void resync() {
        // Discard a partially filled block before touching the native line. The
        // old implementation flushed JavaSound and then primed it with `data`,
        // which still contained the last music block. Reset therefore replayed
        // roughly 100 ms of obsolete AY/DMA samples as a loud crackle.
        offset = 0;
        fallbackStartNanos = System.nanoTime();
        if (data != null) {
            Arrays.fill(data, (byte) 0);
        }
        if (line == null) {
            return;
        }
        line.flush();

        startCount = line.getLongFramePosition();
        int count = SAMPLE_RATE / 10 * channels; // 1/10 sec (100 ms) delay
        while (count > 0) {
            int len = Math.min(data.length, count);
            line.write(data, 0, len);
            count -= len;
        }
    }

    @Override
    public long getUpdates() {
        /* if (offset != 0 && line.available() >= offset) {
          line.write(data, 0, offset);
          offset = 0;
        } */
        return super.getUpdates();
    }

    @Override
    public long getCount() {
        if (line == null) {
            // Keep Computer.syncProcessor usable on headless systems and hosts
            // without a JavaSound mixer. The unit is still audio frames, matching
            // SourceDataLine.getLongFramePosition() in the normal path.
            long elapsedNanos = System.nanoTime() - fallbackStartNanos;
            return (elapsedNanos / 1_000_000L) * SAMPLE_RATE / 1000L - (getDeviation() / 2);
        }
        return line.getLongFramePosition() - startCount - (getDeviation() / 2);
    }

    @Override
    public long getDeviation() {
        return SAMPLE_RATE / 25; // 40 ms
    }

    @Override
    public void play() {
        if (line == null) {
            return;
        }
        line.start();
        resync();
    }

    @Override
    public void stop() {
        if (line != null) {
            line.stop();
        }
    }

    @Override
    public void dispose() {
        if (line != null) {
            line.close();
        }
    }

    @Override
    public void writeMono(int value) {
        if (!acceptPlaybackFrame()) return;
        switch (format) {
            case SoundUtil.ULAW:
                data[offset % 44] = SoundUtil.ulawToUPCM8((byte) value);
                break;
            case SoundUtil.UPCM8:
                data[offset % 44] = (byte) value;
                break;
        }
        if (++offset == data.length) {
            if (line == null) {
                offset = 0;
            } else {
                /*
                 * Never discard an emulated block merely because the native line is
                 * momentarily full.  Computer uses this line as its master clock; if a
                 * block is dropped, getUpdates() still advances while getCount() has no
                 * corresponding audio.  A short sample fragment is then skipped and a
                 * backend underrun can repeat its last fragment (very audible with
                 * streamed Paula music).  The blocks are only about 1 ms, so letting the
                 * SourceDataLine apply back-pressure gives continuous audio and smooth
                 * pacing without a frame-sized stall.
                 */
                if (line.isRunning()
                        && (!unrestrictedPlayback || line.available() >= data.length)) {
                    line.write(data, 0, data.length);
                }
                offset = 0;
            }
        }
        updates++;
    }

    @Override
    public void writeStereo(int a, int b) {
        if (!acceptPlaybackFrame()) return;
        if (offset > data.length - 2) {
            offset = 0;
        }
        switch (format) {
            case SoundUtil.ULAW:
                data[offset] = SoundUtil.ulawToUPCM8((byte) a);
                data[offset + 1] = SoundUtil.ulawToUPCM8((byte) b);
                break;

            case SoundUtil.UPCM8:
                data[offset] = (byte) a;
                data[offset + 1] = (byte) b;
                break;
        }
        if ((offset += 2) == data.length) {
            if (line == null) {
                offset = 0;
            } else {
                submitStereoBlock();
                offset = 0;
            }
        }
        updates++;
    }

    protected void submitStereoBlock() {
        if (line.isRunning() && (!unrestrictedPlayback || line.available() >= data.length)) {
            line.write(data, 0, data.length);
        }
    }
}
