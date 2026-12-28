/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MZF blocks are synthesized as normal ROM-readable cassette waveforms.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.mz;

import java.io.*;
import java.util.*;
import javax.sound.sampled.*;
/** MZF blocks are synthesized as normal ROM-readable cassette waveforms. */
final class MZTape {
    final byte[] samples, source;
    final int rate;
    int pos;
    long phase;
    boolean playing = true, motor, high;
    final String directory;

    MZTape(byte[] source, boolean wave) throws Exception {
        this.source = source;
        if (wave) {
            try (AudioInputStream in =
                            AudioSystem.getAudioInputStream(new ByteArrayInputStream(source));
                    AudioInputStream pcm =
                            AudioSystem.getAudioInputStream(
                                    new AudioFormat(44100, 16, 1, true, false), in)) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                for (int n; (n = pcm.read(chunk)) >= 0; ) b.write(chunk, 0, n);
                byte[] raw = b.toByteArray();
                samples = new byte[raw.length / 2];
                for (int i = 0; i < samples.length; i++) {
                    short value = (short) ((raw[i * 2] & 255) | (raw[i * 2 + 1] << 8));
                    samples[i] = (byte) (value > 512 ? 1 : value < -512 ? -1 : 0);
                }
            }
            rate = 44100;
            directory = "WAV cassette";
            return;
        }
        rate = 4400;
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        StringBuilder names = new StringBuilder();
        int start =
                source.length > 4
                                && source[0] == 'M'
                                && source[1] == 'Z'
                                && source[2] == 'F'
                                && source[3] == '1'
                        ? 4
                        : 0;
        for (int p = start; p < source.length; ) {
            if (p + 128 > source.length) throw new IOException("Truncated MZF header");
            int length = word(source, p + 18);
            if (p + 128 + length > source.length) throw new IOException("Truncated MZF data");
            String name =
                    new String(source, p + 1, 17, "ISO-8859-1")
                            .replace('\r', ' ')
                            .replace('\0', ' ')
                            .trim();
            names.append(name).append(" / ").append(length).append(" bytes\n");
            leader(b, 22000, 40);
            block(b, source, p, 128);
            for (int i = 0; i < 8000; i++) b.write(0);
            leader(b, 11000, 20);
            block(b, source, p + 128, length);
            for (int i = 0; i < 8000; i++) b.write(0);
            p += 128 + length;
        }
        if (b.size() == 0) throw new IOException("Empty cassette");
        samples = b.toByteArray();
        directory = names.toString();
    }

    static int word(byte[] b, int p) {
        return (b[p] & 255) | ((b[p + 1] & 255) << 8);
    }

    static void pulse(ByteArrayOutputStream b, boolean one) {
        int n = one ? 2 : 1;
        for (int i = 0; i < n; i++) b.write(1);
        for (int i = 0; i < n; i++) b.write(255);
    }

    static void leader(ByteArrayOutputStream b, int count, int mark) {
        for (int i = 0; i < count; i++) pulse(b, false);
        for (int i = 0; i < mark; i++) pulse(b, true);
        for (int i = 0; i < mark; i++) pulse(b, false);
        pulse(b, true);
    }

    static void emit(ByteArrayOutputStream b, int value) {
        pulse(b, true);
        for (int bit = 7; bit >= 0; bit--) pulse(b, (value & (1 << bit)) != 0);
    }

    static void block(ByteArrayOutputStream b, byte[] source, int p, int count) {
        int checksum = 0;
        for (int n = 0; n < count; n++) checksum += Integer.bitCount(source[p + n] & 255);
        for (int copy = 0; copy < 2; copy++) {
            for (int n = 0; n < count; n++) emit(b, source[p + n] & 255);
            emit(b, checksum >> 8 & 255);
            emit(b, checksum & 255);
            pulse(b, true);
            if (copy == 0) for (int n = 0; n < 256; n++) pulse(b, false);
        }
    }
    // PLAY is latched mechanically; PC3 clocks the separate motor flip-flop.
    // Insertion arms virtual PLAY without starting the tape before a load request.
    void motorPulse() {
        if (playing && pos < samples.length) motor = !motor;
    }

    void play(boolean on) {
        playing = on;
        motor = on && pos < samples.length;
    }

    boolean running() {
        return playing && motor;
    }

    void resetMotor() {
        motor = false;
    }

    void rewind() {
        pos = 0;
        phase = 0;
        high = false;
    }

    void cycle() {
        if (!running()) return;
        phase += rate;
        if (phase >= MZ.CLOCK_HZ) {
            phase -= MZ.CLOCK_HZ;
            if (pos < samples.length) high = samples[pos++] > 0;
            else {
                playing = motor = high = false;
            }
        }
    }

    int percent() {
        return samples.length == 0 ? 0 : 100 * pos / samples.length;
    }
}
