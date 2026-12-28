/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Cassette edges delivered to the real ROM decoder, without OS-byte traps.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atom;

import java.io.*;
import java.util.*;
import java.util.zip.*;
import javax.sound.sampled.*;

/** Cassette edges delivered to the real ROM decoder, without OS-byte traps. */
public final class AtomTape {
    private final int[] edges;
    private int index, remaining;
    private boolean level, playing = true;
    private final String name;

    private AtomTape(int[] edges, String name) {
        this.edges = edges;
        this.name = name;
        rewind();
    }

    public void rewind() {
        index = 0;
        level = false;
        remaining = edges.length == 0 ? 0 : edges[0];
    }

    public void play(boolean on) {
        playing = on;
    }

    public boolean isPlaying() {
        return playing && index < edges.length;
    }

    public boolean high() {
        return level;
    }

    public int percent() {
        return edges.length == 0 ? 0 : (int) ((long) index * 100 / edges.length);
    }

    public String name() {
        return name;
    }

    public void cycle() {
        if (isPlaying() && --remaining <= 0) {
            level = !level;
            if (++index < edges.length) remaining = edges[index];
        }
    }

    private static int u16(byte[] d, int p) {
        return (d[p] & 255) | ((d[p + 1] & 255) << 8);
    }

    private static long u32(byte[] d, int p) {
        return (u16(d, p) & 65535L) | ((long) u16(d, p + 2) << 16);
    }

    private static byte[] unzip(byte[] data) throws IOException {
        if (data.length > 2 && (data[0] & 255) == 31 && (data[1] & 255) == 139) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            InputStream in = new GZIPInputStream(new ByteArrayInputStream(data));
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) {
                o.write(b, 0, n);
                if (o.size() > 64 * 1024 * 1024) throw new IOException("Cassette too large");
            }
            return o.toByteArray();
        }
        return data;
    }

    private static final class Builder {
        int[] values = new int[8192];
        int size;
        double fraction;
        double baud = 300, frequency = 1200;

        void edge(double cycles) throws IOException {
            if (size >= 16000000) throw new IOException("Cassette too long");
            if (size == values.length) values = Arrays.copyOf(values, values.length * 2);
            cycles += fraction;
            int n = Math.max(1, (int) cycles);
            fraction = cycles - n;
            values[size++] = n;
        }

        void tone(int count, double hz) throws IOException {
            if (count < 0 || count > 4000000) throw new IOException("Invalid carrier length");
            for (int i = 0; i < count * 2; i++) edge(1000000.0 / (hz * 2));
        }

        void bit(int bit) throws IOException {
            bit(bit, 1.0);
        }

        void bit(int bit, double length) throws IOException {
            double hz = frequency * (bit != 0 ? 2 : 1);
            int half = Math.max(1, (int) Math.round(hz * 2 * length / baud));
            for (int i = 0; i < half; i++) edge(1000000.0 / (hz * 2));
        }

        void data(int value, int bits, boolean parity, int stop) throws IOException {
            bit(0);
            int p = 0;
            for (int i = 0; i < bits; i++) {
                int b = (value >> i) & 1;
                p ^= b;
                bit(b);
            }
            if (parity) bit(p);
            for (int i = 0; i < stop; i++) bit(1);
        }

        int[] done() {
            return Arrays.copyOf(values, size);
        }
    }

    public static AtomTape load(byte[] original, String name) throws Exception {
        byte[] d = unzip(original);
        Builder b = new Builder();
        if (d.length >= 12 && new String(d, 0, 9, "US-ASCII").equals("UEF File!")) {
            int p = 12;
            while (p + 6 <= d.length) {
                int id = u16(d, p);
                long length = u32(d, p + 2);
                p += 6;
                if (length > d.length - p) throw new IOException("Truncated UEF chunk");
                int end = p + (int) length;
                switch (id) {
                    case 0x100:
                        for (int i = p; i < end; i++) b.data(d[i] & 255, 8, false, 1);
                        break;
                    case 0x104:
                        if (length < 3) throw new IOException("Invalid UEF data chunk");
                        int bits = d[p] & 255;
                        int parity = d[p + 1] & 255;
                        int stop = d[p + 2];
                        if (bits < 1 || bits > 8 || stop == 0)
                            throw new IOException("Invalid UEF serial format");
                        for (int i = p + 3; i < end; i++) {
                            int value = d[i] & 255;
                            b.bit(0);
                            int sum = 0;
                            for (int j = 0; j < bits; j++) {
                                int bit = (value >> j) & 1;
                                sum ^= bit;
                                b.bit(bit);
                            }
                            if (parity == 'E' || parity == 'O')
                                b.bit(sum ^ (parity == 'O' ? 1 : 0));
                            if (stop < 0) b.bit(1, Math.abs(stop) * 0.5);
                            else for (int j = 0; j < stop; j++) b.bit(1);
                        }
                        break;
                    case 0x110:
                        if (length >= 2) b.tone(u16(d, p), b.frequency * 2);
                        break;
                    case 0x111:
                        if (length >= 4) {
                            b.tone(u16(d, p), b.frequency * 2);
                            b.data(0xaa, 8, false, 1);
                            b.tone(u16(d, p + 2), b.frequency * 2);
                        }
                        break;
                    case 0x112:
                        if (length >= 2) {
                            b.edge(u16(d, p) * 1000000.0 / (b.frequency * 2));
                            b.edge(1);
                        }
                        break;
                    case 0x113:
                        if (length >= 4) {
                            float baud = Float.intBitsToFloat((int) u32(d, p));
                            if (!Float.isFinite(baud) || baud < 50 || baud > 4800)
                                throw new IOException("Invalid UEF baud rate");
                            b.frequency = baud;
                        }
                        break;
                    case 0x116:
                        if (length >= 4) {
                            float seconds = Float.intBitsToFloat((int) u32(d, p));
                            if (!Float.isFinite(seconds) || seconds < 0 || seconds > 3600)
                                throw new IOException("Invalid UEF gap");
                            b.edge(seconds * 1000000.0);
                            b.edge(1);
                        }
                        break;
                    case 0x117:
                        if (length >= 2) {
                            int baud = u16(d, p);
                            if (baud < 50 || baud > 4800)
                                throw new IOException("Invalid UEF data rate");
                            b.baud = baud;
                        }
                        break;
                    case 0x114:
                        if (length >= 5) {
                            int waves =
                                    (d[p] & 255)
                                            | ((d[p + 1] & 255) << 8)
                                            | ((d[p + 2] & 255) << 16);
                            if (waves > (length - 5) * 8)
                                throw new IOException("Truncated UEF security waves");
                            for (int i = 0; i < waves; i++)
                                b.tone(
                                        1,
                                        b.frequency
                                                * (((d[p + 5 + i / 8] >>> (i & 7)) & 1) != 0
                                                        ? 2
                                                        : 1));
                        }
                        break;
                    case 0x102:
                        if (length >= 1) {
                            int bitCount = ((int) length - 1) * 8 - (d[p] & 7);
                            for (int i = 0; i < bitCount; i++)
                                b.bit((d[p + 1 + i / 8] >>> (i & 7)) & 1);
                        }
                        break;
                    default:
                        break;
                }
                p = end;
            }
        } else if (d.length > 32
                && new String(d, 0, 22, "US-ASCII").equals("Compressed Square Wave")) {
            int major = d[23] & 255, offset, compression;
            long rate;
            if (major == 1) {
                rate = u16(d, 25);
                compression = d[27] & 255;
                offset = 32;
            } else if (major == 2 && d.length >= 52) {
                rate = u32(d, 25);
                compression = d[33] & 255;
                offset = 52 + (d[35] & 255);
            } else throw new IOException("Unsupported CSW version");
            if (rate <= 0 || offset > d.length) throw new IOException("Invalid CSW header");
            InputStream in = new ByteArrayInputStream(d, offset, d.length - offset);
            if (compression == 2) in = new InflaterInputStream(in);
            else if (compression != 1) throw new IOException("Unsupported CSW compression");
            int v;
            while ((v = in.read()) >= 0) {
                long n = v;
                if (n == 0) {
                    n = 0;
                    for (int i = 0; i < 4; i++) {
                        v = in.read();
                        if (v < 0) throw new IOException("Truncated CSW pulse");
                        n |= (long) v << (8 * i);
                    }
                }
                b.edge(n * 1000000.0 / rate);
            }
        } else {
            AudioInputStream originalAudio =
                    AudioSystem.getAudioInputStream(new ByteArrayInputStream(d));
            AudioFormat fmt =
                    new AudioFormat(
                            AudioFormat.Encoding.PCM_SIGNED,
                            originalAudio.getFormat().getSampleRate(),
                            16,
                            1,
                            2,
                            originalAudio.getFormat().getSampleRate(),
                            false);
            try (AudioInputStream in = AudioSystem.getAudioInputStream(fmt, originalAudio)) {
                int count = 0;
                boolean level = false;
                byte[] frame = new byte[2];
                while (in.read(frame) == 2) {
                    int value = (short) ((frame[0] & 255) | (frame[1] << 8));
                    boolean next = value > 1200 ? true : value < -1200 ? false : level;
                    count++;
                    if (next != level) {
                        b.edge(count * 1000000.0 / fmt.getSampleRate());
                        count = 0;
                        level = next;
                    }
                }
                if (count > 0) b.edge(count * 1000000.0 / fmt.getSampleRate());
            }
        }
        if (b.size == 0) throw new IOException("No cassette pulses found");
        return new AtomTape(b.done(), new File(name).getName());
    }
}
