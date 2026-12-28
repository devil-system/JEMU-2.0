/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Enterprise cassette input.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.enterprise;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;

/**
 * Enterprise cassette input. DAVE samples the tape on port B6 while port B5 controls the remote
 * relay. WAV input is converted to signed 16-bit mono and advanced at its native sample rate from
 * the 4 MHz machine clock.
 */
final class EnterpriseTape {
    private short[] samples = new short[0];
    private int sampleRate;
    private int position;
    private long phase;
    private boolean motor;
    boolean paused;
    private boolean feedback;
    private boolean input;
    private boolean level;
    private String name;

    void load(byte[] data, String fileName) throws Exception {
        try (AudioInputStream source =
                AudioSystem.getAudioInputStream(new ByteArrayInputStream(data))) {
            AudioFormat src = source.getFormat();
            AudioFormat pcm =
                    new AudioFormat(
                            AudioFormat.Encoding.PCM_SIGNED,
                            src.getSampleRate(),
                            16,
                            1,
                            2,
                            src.getSampleRate(),
                            false);
            try (AudioInputStream decoded = AudioSystem.getAudioInputStream(pcm, source);
                    ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                for (int n; (n = decoded.read(buffer)) >= 0; ) {
                    out.write(buffer, 0, n);
                }
                byte[] bytes = out.toByteArray();
                short[] converted = new short[bytes.length / 2];
                for (int i = 0; i < converted.length; i++) {
                    converted[i] = (short) ((bytes[i * 2] & 0xff) | (bytes[i * 2 + 1] << 8));
                }
                samples = converted;
                sampleRate = Math.round(pcm.getSampleRate());
            }
        }
        name = fileName;
        paused = false;
        position = 0;
        phase = 0;
        input = false;
        level = false;
    }

    void cycle() {
        if (paused || !motor || samples.length == 0 || position >= samples.length) return;
        phase += sampleRate;
        /* The cassette is an external, wall-clock time base.  The EXOS tape
         * routines were calibrated against a 3.125 MHz Z80, so the number of
         * CPU cycles per tape second must match the real machine even when
         * the emulated CPU clock differs. */
        while (phase >= Enterprise.CLOCK_HZ && position < samples.length) {
            phase -= Enterprise.CLOCK_HZ;
            int value = samples[position++];
            /* ep128emu feeds the same demodulated value into DAVE's tape
             * input and tape input level lines; EXOS relies on both edges
             * tracking each other. */
            input = value >= 0;
            level = input;
        }
        if (position >= samples.length) {
            motor = false;
            input = false;
            level = false;
        }
    }

    void resetTransport() {
        motor = false;
        feedback = false;
        input = false;
        level = false;
    }

    void setMotor(boolean value) {
        motor = value && position < samples.length;
    }

    void setFeedback(boolean value) {
        feedback = value;
    }

    boolean inputSignal() {
        return input;
    }

    boolean inputLevel() {
        return level;
    }

    boolean isMotorOn() {
        return motor;
    }

    boolean isFeedbackEnabled() {
        return feedback;
    }

    int getPosition() {
        return position;
    }

    String getName() {
        return name;
    }

    boolean isInserted() {
        return samples.length > 0;
    }

    int percent() {
        return samples.length == 0 ? 0 : (int) ((long) position * 100 / samples.length);
    }

    void rewind() {
        position = 0;
        phase = 0;
        input = level = false;
    }

    void eject() {
        samples = new short[0];
        name = null;
        rewind();
        resetTransport();
    }
}
