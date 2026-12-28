/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Native tape signal, MSB first.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.lynx;

import java.io.*;
import java.util.*;
import javax.sound.sampled.*;

/** Native tape signal, MSB first. TAP stores files, not Spectrum-style blocks. */
final class LynxTape {
    private final int[] pulses;
    private int position, remaining, baseSpeed, speed;
    private boolean playing = true, high;
    final String directory;

    private LynxTape(int[] pulses, String names) {
        this.pulses = pulses;
        directory = names;
        rewind();
    }

    void speed(int desired) {
        if (baseSpeed == 0 || speed == desired) return;
        remaining = Math.max(1, (int) ((long) remaining * speed / desired));
        speed = desired;
    }

    static LynxTape tap(byte[] bytes, int clock, int speed) throws IOException {
        List<Integer> wave = new ArrayList<Integer>();
        StringBuilder names = new StringBuilder();
        int p = 0;
        while (p < bytes.length) {
            while (p < bytes.length && ((bytes[p] & 255) == 0xa5 || bytes[p] == 0)) p++;
            if (p == bytes.length) break;
            leader(wave, clock, speed);
            int start = p;
            if (bytes[p] == '"') {
                p++;
                int name = p;
                while (p < bytes.length && bytes[p] != '"' && p - name < 256) p++;
                if (p >= bytes.length || bytes[p] != '"')
                    throw new IOException("Invalid Lynx tape filename");
                String title =
                        new String(
                                bytes,
                                name,
                                p - name,
                                java.nio.charset.StandardCharsets.ISO_8859_1);
                p++;
                if (names.length() > 0) names.append('\n');
                names.append(title);
                for (int i = start; i < p; i++) emit(wave, bytes[i] & 255, clock, speed);
                leader(wave, clock, speed);
            }
            if (p + 5 > bytes.length) throw new IOException("Truncated Lynx TAP header");
            int type = bytes[p] & 255,
                    head = type == 'A' ? 5 : 3,
                    tail = type == 'A' ? 12 : type == 'B' ? 3 : type == 'M' ? 7 : -1;
            if (tail < 0) throw new IOException("Unknown Lynx TAP block type");
            int n = (bytes[p + head - 2] & 255) | ((bytes[p + head - 1] & 255) << 8);
            int end = p + head + n + tail;
            if (end > bytes.length) throw new IOException("Truncated Lynx TAP payload");
            for (; p < end; p++) emit(wave, bytes[p] & 255, clock, speed);
        }
        if (wave.isEmpty()) throw new IOException("Empty Lynx tape");
        int[] data = new int[wave.size()];
        for (int i = 0; i < data.length; i++) data[i] = wave.get(i);
        LynxTape tape = new LynxTape(data, names.toString());
        tape.baseSpeed = tape.speed = speed;
        return tape;
    }

    private static void leader(List<Integer> w, int clock, int speed) {
        for (int i = 0; i < 768; i++) emit(w, 0, clock, speed);
        emit(w, 0xa5, clock, speed);
    }

    private static void emit(List<Integer> w, int v, int clock, int speed) {
        for (int b = 7; b >= 0; b--) {
            int half = (int) ((long) clock * ((v & (1 << b)) == 0 ? 1 : 2) / 2000 * 600 / speed);
            w.add(-Math.max(1, half));
            w.add(Math.max(1, half));
        }
    }

    static LynxTape wav(byte[] bytes, int clock) throws Exception {
        AudioInputStream source = AudioSystem.getAudioInputStream(new ByteArrayInputStream(bytes));
        AudioFormat input = source.getFormat(),
                fmt = new AudioFormat(input.getSampleRate(), 16, 1, true, false);
        AudioInputStream pcm = AudioSystem.getAudioInputStream(fmt, source);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = pcm.read(buf)) >= 0; ) out.write(buf, 0, n);
        pcm.close();
        source.close();
        byte[] b = out.toByteArray();
        List<Integer> pulses = new ArrayList<Integer>();
        boolean level = false;
        int count = 0;
        for (int i = 0; i + 1 < b.length; i += 2) {
            short sample = (short) ((b[i] & 255) | (b[i + 1] << 8));
            boolean next = sample > 512 ? true : sample < -512 ? false : level;
            if (next != level && count > 0) {
                int cycles =
                        Math.max(1, (int) Math.round(count * (double) clock / fmt.getSampleRate()));
                pulses.add(level ? -cycles : cycles);
                count = 0;
            }
            level = next;
            count++;
        }
        pulses.add(
                (level ? -1 : 1)
                        * Math.max(
                                1, (int) Math.round(count * (double) clock / fmt.getSampleRate())));
        int[] data = new int[pulses.size()];
        for (int i = 0; i < data.length; i++) data[i] = pulses.get(i);
        return new LynxTape(data, "WAV cassette");
    }

    private int duration(int pulse) {
        return baseSpeed == 0
                ? Math.abs(pulse)
                : Math.max(1, (int) ((long) Math.abs(pulse) * baseSpeed / speed));
    }

    void rewind() {
        position = 0;
        remaining = pulses.length == 0 ? 0 : duration(pulses[0]);
        high = pulses.length > 0 && pulses[0] > 0;
    }

    void cycle() {
        if (!playing || position >= pulses.length) return;
        if (--remaining <= 0) {
            position++;
            if (position < pulses.length) {
                remaining = duration(pulses[position]);
                high = pulses[position] > 0;
            }
        }
    }

    int bit() {
        return high ? 1 : 0;
    }

    void play(boolean on) {
        playing = on;
    }

    boolean playing() {
        return playing && position < pulses.length;
    }

    int percent() {
        return pulses.length == 0 ? 0 : position * 100 / pulses.length;
    }

    boolean isPlaying() {
        return playing && position < pulses.length;
    }
}
