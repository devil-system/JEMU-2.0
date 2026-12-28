/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Produces and buffers emulated audio (Sun Audio).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.sound;

import javax.sound.sampled.*;
import jemu.core.*;

/**
 * Title: JEMU Description: The Java Emulation Platform Copyright: Copyright (c) 2002 Company:
 *
 * @author
 * @version 1.0
 *     <p>Migrated from deprecated sun.audio.AudioPlayer/AudioStream to javax.sound.sampled API.
 */
public class SunAudio extends SoundPlayer implements Runnable {

    protected SourceDataLine line;
    protected boolean playing = false;
    protected int samples;
    protected boolean stereo;
    protected int writeAhead = Util.determineJVM() == Util.JVM_UNKNOWN ? 800 : 600;
    protected int updates;

    // Interner Ringpuffer
    protected byte[] buffer;
    protected int pos = 0;
    protected int wrPos = 0;
    protected int size = 0;
    protected final Object lock = new Object();

    private static final int SAMPLE_RATE = 8000;

    public SunAudio(int samples, boolean stereo) {
        this.samples = samples;
        this.stereo = stereo;
        buffer = new byte[samples];
        init();
    }

    protected void init() {
        try {
            // µ-Law, 8000 Hz, 8 Bit, Mono – entspricht dem alten sun.audio-Format
            AudioFormat format =
                    new AudioFormat(
                            AudioFormat.Encoding.ULAW,
                            SAMPLE_RATE, // sampleRate
                            8, // sampleSizeInBits
                            1, // channels (mono)
                            1, // frameSize
                            SAMPLE_RATE, // frameRate
                            true // bigEndian (irrelevant bei 8 Bit)
                            );

            DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);

            if (!AudioSystem.isLineSupported(info)) {
                // Fallback: PCM signed 8-bit versuchen
                AudioFormat pcmFormat =
                        new AudioFormat(
                                AudioFormat.Encoding.PCM_SIGNED,
                                SAMPLE_RATE,
                                8,
                                1,
                                1,
                                SAMPLE_RATE,
                                true);
                DataLine.Info pcmInfo = new DataLine.Info(SourceDataLine.class, pcmFormat);
                line = (SourceDataLine) AudioSystem.getLine(pcmInfo);
            } else {
                line = (SourceDataLine) AudioSystem.getLine(info);
            }

            line.open(line.getFormat(), samples);
        } catch (LineUnavailableException e) {
            e.printStackTrace();
            line = null;
        }
    }

    public int getSampleRate() {
        return SAMPLE_RATE;
    }

    public long getRate() {
        return getSampleRate();
    }

    public long getDeviation() {
        return 1600;
    }

    public long getUpdates() {
        int result = updates;
        updates = 0;
        return result;
    }

    public long getCount() {
        return System.currentTimeMillis();
    }

    public void play() {
        if (!playing && line != null) {
            playing = true;
            Thread thread = new Thread(this);
            thread.setPriority(Thread.MAX_PRIORITY);
            thread.start();
        }
    }

    public void stop() {
        if (playing) {
            playing = false;
            if (line != null) {
                line.stop();
                line.flush();
            }
        }
    }

    public void dispose() {
        stop();
        if (line != null) {
            line.close();
            line = null;
        }
    }

    public void resync() {
        synchronized (lock) {
            pos = 0;
            wrPos = 0;
            size = 0;
        }
    }

    public void run() {
        if (line == null) return;

        line.start();

        byte[] outBuf = new byte[256];

        while (playing) {
            int available;
            synchronized (lock) {
                available = size;
            }

            if (available > 0) {
                int toWrite = Math.min(available, outBuf.length);
                synchronized (lock) {
                    for (int i = 0; i < toWrite; i++) {
                        outBuf[i] = buffer[pos];
                        pos = (pos + 1) % buffer.length;
                    }
                    size -= toWrite;
                    lock.notifyAll();
                }
                line.write(outBuf, 0, toWrite);
            } else {
                try {
                    Thread.sleep(1);
                } catch (InterruptedException e) {
                    e.printStackTrace();
                }
            }
        }
    }

    public void writeMono(int value) {
        byte ulaw;
        switch (format) {
            case SoundUtil.ULAW:
                ulaw = (byte) value;
                break;
            case SoundUtil.PCM8:
                ulaw = SoundUtil.pcm8ToULaw((byte) value);
                break;
            case SoundUtil.UPCM8:
                ulaw = SoundUtil.upcm8ToULaw((byte) value);
                break;
            case SoundUtil.PCM16:
                ulaw = SoundUtil.pcm16ToULaw(value);
                break;
            case SoundUtil.UPCM16:
                ulaw = SoundUtil.upcm16ToULaw(value);
                break;
            default:
                ulaw = (byte) value;
                break;
        }
        writeToBuffer(ulaw);
        updates++;
    }

    public void writeStereo(int a, int b) {
        byte ulaw;
        switch (format) {
            case SoundUtil.ULAW:
                ulaw = (byte) (a | b);
                break;
            case SoundUtil.PCM8:
                ulaw = SoundUtil.pcm8ToULaw((byte) (a | b));
                break;
            case SoundUtil.UPCM8:
                ulaw = SoundUtil.upcm8ToULaw((byte) (a | b));
                break;
            case SoundUtil.PCM16:
                ulaw = SoundUtil.pcm16ToULaw(a + b);
                break;
            case SoundUtil.UPCM16:
                ulaw = SoundUtil.upcm16ToULaw(a + b);
                break;
            default:
                ulaw = (byte) (a | b);
                break;
        }
        writeToBuffer(ulaw);
        updates++;
    }

    /** Schreibt ein µ-Law-Byte in den Ringpuffer. Blockiert, falls der Puffer voll ist. */
    private void writeToBuffer(byte value) {
        synchronized (lock) {
            // Warten, falls Puffer voll
            while (size >= buffer.length && playing) {
                try {
                    lock.wait(1);
                } catch (InterruptedException e) {
                    e.printStackTrace();
                }
            }
            buffer[wrPos] = value;
            wrPos = (wrPos + 1) % buffer.length;
            size++;
            lock.notifyAll();
        }
    }

    public void setWriteAhead(int value) {
        writeAhead = value;
    }
}
