/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Independent 4-bpp V9990 B1/B3 stream, bounded strips and 15-bit palettes.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.awt.image.BufferedImage;
/** Independent 4-bpp V9990 B1/B3 stream, bounded strips and 15-bit palettes. */
public final class V9990Video {
    private V9990Video() {}

    public static final int HEIGHT = 212, STRIP = 8192;

    static int channel(int code, int axis) {
        return ((code >> (axis == 0 ? 5 : axis == 1 ? 10 : 0)) & 31) * 255 / 31;
    }

    public static int color(int c) {
        return channel(c, 0) << 16 | channel(c, 1) << 8 | channel(c, 2);
    }

    public static BufferedImage image(PlusVideoCodec.Frame f) {
        BufferedImage im = new BufferedImage(f.width, f.height, BufferedImage.TYPE_INT_RGB);
        int[] pixels = new int[f.width * f.height];
        for (int i = 0; i < f.screen.length; i++) {
            int v = f.screen[i] & 255;
            pixels[2 * i] = color(f.palette[v >>> 4]);
            pixels[2 * i + 1] = color(f.palette[v & 15]);
        }
        im.setRGB(0, 0, f.width, f.height, pixels, 0, f.width);
        return im;
    }

    static int nearest(int r, int g, int b, int[] palette) {
        int best = 0, score = Integer.MAX_VALUE;
        for (int i = 0; i < 16; i++) {
            int c = palette[i],
                    dr = r - channel(c, 0),
                    dg = g - channel(c, 1),
                    db = b - channel(c, 2),
                    d = 2 * dr * dr + 3 * dg * dg + db * db;
            if (d < score) {
                score = d;
                best = i;
            }
        }
        return best;
    }

    static long error(byte[] rgb, int[] palette) {
        long sum = 0;
        int samples = 0;
        for (int at = 0; at < rgb.length; at += 24) {
            int r = rgb[at] & 255,
                    g = rgb[at + 1] & 255,
                    b = rgb[at + 2] & 255,
                    c = palette[nearest(r, g, b, palette)],
                    dr = r - channel(c, 0),
                    dg = g - channel(c, 1),
                    db = b - channel(c, 2);
            sum += dr * dr + dg * dg + db * db;
            samples++;
        }
        return sum / Math.max(1, samples);
    }

    private static final class Box {
        List<Integer> colors;
        int axis, range, weight;

        Box(List<Integer> colors, int[] hist) {
            this.colors = colors;
            for (int a = 0; a < 3; a++) {
                int lo = 255, hi = 0;
                for (int c : colors) {
                    int v = channel(c, a);
                    lo = Math.min(lo, v);
                    hi = Math.max(hi, v);
                }
                if (hi - lo > range) {
                    range = hi - lo;
                    axis = a;
                }
            }
            for (int c : colors) weight += hist[c];
        }
    }

    public static int[] palette(byte[] rgb, int[] previous, boolean mono) {
        if (mono) {
            int[] p = new int[16];
            for (int i = 0; i < 16; i++) {
                int n = (i * 31 + 7) / 15;
                p[i] = n << 10 | n << 5 | n;
            }
            return p;
        }
        int[] hist = new int[32768];
        for (int i = 0; i < rgb.length; i += 3) {
            int r = ((rgb[i] & 255) * 31 + 127) / 255,
                    g = ((rgb[i + 1] & 255) * 31 + 127) / 255,
                    b = ((rgb[i + 2] & 255) * 31 + 127) / 255;
            hist[g << 10 | r << 5 | b]++;
        }
        List<Integer> colors = new ArrayList<>();
        for (int i = 1; i < 32768; i++) if (hist[i] > 0) colors.add(i);
        List<Box> boxes = new ArrayList<>();
        if (!colors.isEmpty()) boxes.add(new Box(colors, hist));
        while (boxes.size() < 15) {
            Box split = null;
            for (Box b : boxes)
                if (b.colors.size() > 1
                        && (split == null
                                || (long) b.range * b.weight > (long) split.range * split.weight))
                    split = b;
            if (split == null) break;
            final int axis = split.axis;
            split.colors.sort(Comparator.comparingInt(c -> channel(c, axis)));
            int half = split.weight / 2, sum = 0, cut = 1;
            for (int i = 0; i < split.colors.size() - 1; i++) {
                sum += hist[split.colors.get(i)];
                cut = i + 1;
                if (sum >= half) break;
            }
            boxes.remove(split);
            boxes.add(new Box(new ArrayList<>(split.colors.subList(0, cut)), hist));
            boxes.add(
                    new Box(new ArrayList<>(split.colors.subList(cut, split.colors.size())), hist));
        }
        int[] result = new int[16];
        int at = 1;
        for (Box b : boxes) {
            long r = 0, g = 0, blue = 0;
            for (int c : b.colors) {
                r += (long) channel(c, 0) * hist[c];
                g += (long) channel(c, 1) * hist[c];
                blue += (long) channel(c, 2) * hist[c];
            }
            result[at++] =
                    (int) ((g * 31 / b.weight + 127) / 255) << 10
                            | (int) ((r * 31 / b.weight + 127) / 255) << 5
                            | (int) ((blue * 31 / b.weight + 127) / 255);
        }
        if (previous == null) return result;
        int[] stable = new int[16];
        boolean[] used = new boolean[16];
        used[0] = true;
        for (int i = 1; i < 16; i++) {
            int best = 1, score = Integer.MAX_VALUE;
            for (int j = 1; j < 16; j++)
                if (!used[j]) {
                    int dr = channel(previous[i], 0) - channel(result[j], 0),
                            dg = channel(previous[i], 1) - channel(result[j], 1),
                            db = channel(previous[i], 2) - channel(result[j], 2),
                            d = dr * dr + dg * dg + db * db;
                    if (d < score) {
                        score = d;
                        best = j;
                    }
                }
            used[best] = true;
            stable[i] = result[best];
        }
        return stable;
    }

    private static final int[] BAYER = {0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5};

    public static PlusVideoCodec.Frame frame(byte[] rgb, int[] palette, int width, boolean dither) {
        byte[] data = new byte[width * HEIGHT / 2];
        for (int y = 0; y < HEIGHT; y++)
            for (int x = 0; x < width; x++) {
                int at = (y * width + x) * 3,
                        delta = dither ? BAYER[(y & 3) * 4 + (x & 3)] * 2 - 15 : 0,
                        r = rgb[at] & 255,
                        g = rgb[at + 1] & 255,
                        b = rgb[at + 2] & 255;
                if ((r | g | b) == 0) delta = 0;
                int
                        pen =
                                nearest(
                                        Math.max(0, Math.min(255, r + delta)),
                                        Math.max(0, Math.min(255, g + delta)),
                                        Math.max(0, Math.min(255, b + delta)),
                                        palette),
                        i = (y * width + x) / 2;
                data[i] |= pen << (x % 2 == 0 ? 4 : 0);
            }
        return new PlusVideoCodec.Frame(data, palette, false, width, HEIGHT, true);
    }
    /**
     * Trade a few more stream bytes for long OUTI bursts. Tiny RLE runs cost more Z80
     * dispatch/cursor work than sending their bytes literally. The same RLE token grammar is used
     * in JPV9 versions 1 and 2.
     */
    static byte[] pack(byte[] data, int start, int length) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int end = start + length, p = start;
        while (p < end) {
            int run = 1;
            while (p + run < end && run < 128 && data[p + run] == data[p]) run++;
            if (run >= 32) {
                o.write(128 | run - 1);
                o.write(data[p]);
                p += run;
            } else {
                int first = p;
                p += run;
                while (p < end && p - first < 128) {
                    run = 1;
                    while (p + run < end && run < 32 && data[p + run] == data[p]) run++;
                    if (run >= 32) break;
                    p++;
                }
                int n = p - first;
                o.write(n - 1);
                o.write(data, first, n);
            }
        }
        return o.toByteArray();
    }

    static byte[] unpack(byte[] packed, int expected) throws IOException {
        byte[] out = new byte[expected];
        int p = 0, d = 0;
        while (p < packed.length) {
            int t = packed[p++] & 255, n = (t & 127) + 1;
            if (d > expected - n) throw new IOException("V9990 strip overrun");
            if (t < 128) {
                if (p > packed.length - n) throw new IOException("Truncated V9990 literal");
                System.arraycopy(packed, p, out, d, n);
                p += n;
            } else {
                if (p == packed.length) throw new IOException("Truncated V9990 run");
                Arrays.fill(out, d, d + n, packed[p++]);
            }
            d += n;
        }
        if (d != expected) throw new IOException("Short V9990 strip");
        return out;
    }
    // Estimate guest transfer cost, not just compressed byte count. OUTI/INC B
    // costs 24 CPC clocks/byte; short RLE commands add dispatch/cursor overhead.
    static boolean rawFaster(byte[] packed, int length) {
        long cost = 0;
        for (int p = 0; p < packed.length; ) {
            int t = packed[p++] & 255, n = (t & 127) + 1;
            if (t < 128) {
                cost += 350 + 24L * n;
                p += n;
            } else {
                int value = packed[p++] & 255;
                cost += value == 0 ? 500 : 300 + 16L * n;
            }
        }
        return cost + packed.length > 25L * length + 180L * ((length + 255) / 256);
    }

    public static final class Writer implements Closeable {
        private final RandomAccessFile out;
        private final int width;
        private int count;

        public Writer(Path file, int width, int fps, int hold) throws IOException {
            if ((width != 256 && width != 512) || fps < 5 || fps > 8 || hold < 0 || hold > 255)
                throw new IOException("Invalid V9990 export settings");
            this.width = width;
            out = new RandomAccessFile(file.toFile(), "rw");
            out.setLength(0);
            out.write(
                    new byte[] {
                        'J',
                        'P',
                        'V',
                        '9',
                        2,
                        (byte) (width == 512 ? 1 : 0),
                        (byte) width,
                        (byte) (width >>> 8),
                        0,
                        0,
                        (byte) (8 - fps),
                        (byte) hold,
                        (byte) HEIGHT,
                        0,
                        4,
                        0
                    });
        }

        public void append(PlusVideoCodec.Frame f) throws IOException {
            if (count == 4800) throw new IOException("V9990 stream exceeds 4800 frames");
            if (!f.v9990 || f.width != width)
                throw new IOException("V9990 frame dimensions differ");
            for (int c : f.palette) {
                out.write(c >> 5 & 31);
                out.write(c >> 10 & 31);
                out.write(c & 31);
            }
            out.write((f.screen.length + STRIP - 1) / STRIP);
            for (int at = 0; at < f.screen.length; at += STRIP) {
                int n = Math.min(STRIP, f.screen.length - at);
                byte[] packed = pack(f.screen, at, n);
                boolean raw = rawFaster(packed, n);
                int size = raw ? n | 0x8000 : packed.length;
                out.write(size);
                out.write(size >>> 8);
                out.write(n);
                out.write(n >>> 8);
                if (raw) out.write(f.screen, at, n);
                else out.write(packed);
            }
            count++;
        }

        public void close() throws IOException {
            try {
                out.seek(8);
                out.write(count);
                out.write(count >>> 8);
            } finally {
                out.close();
            }
        }
    }

    public static PlusVideoCodec.Clip read(Path path) throws IOException {
        try (InputStream head = Files.newInputStream(path)) {
            byte[] signature = new byte[5];
            if (head.read(signature) == 5 && signature[4] == 3) return V9990PatternVideo.read(path);
        }
        try (DataInputStream in =
                new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            byte[] h = new byte[16];
            in.readFully(h);
            int width = PlusVideoCodec.u16(h, 6), count = PlusVideoCodec.u16(h, 8);
            if (!new String(h, 0, 4, "US-ASCII").equals("JPV9")
                    || (h[4] != 1 && h[4] != 2)
                    || (width != 256 && width != 512)
                    || h[5] != (width == 512 ? 1 : 0)
                    || (h[10] & 255) > 3
                    || (h[12] & 255) != HEIGHT
                    || h[13] != 0
                    || h[14] != 4
                    || count < 1
                    || count > 4800) throw new IOException("Unsupported V9990 video header");
            List<PlusVideoCodec.Frame> frames = new ArrayList<>();
            for (int frame = 0; frame < count; frame++) {
                int[] palette = new int[16];
                for (int i = 0; i < 16; i++) {
                    int r = in.readUnsignedByte(),
                            g = in.readUnsignedByte(),
                            b = in.readUnsignedByte();
                    if ((r | g | b) > 31) throw new IOException("Invalid V9990 colour");
                    palette[i] = g << 10 | r << 5 | b;
                }
                byte[] data = new byte[width * HEIGHT / 2];
                int strips = in.readUnsignedByte(), at = 0;
                if (strips != (data.length + STRIP - 1) / STRIP)
                    throw new IOException("Invalid V9990 strip count");
                for (int i = 0; i < strips; i++) {
                    int n = in.readUnsignedByte() | in.readUnsignedByte() << 8,
                            len = in.readUnsignedByte() | in.readUnsignedByte() << 8;
                    boolean raw = (n & 0x8000) != 0;
                    n &= 0x7fff;
                    if ((raw && (h[4] != 2 || n != len))
                            || n < 2
                            || n > STRIP + 64
                            || len < 1
                            || len > STRIP
                            || len > data.length - at)
                        throw new IOException("Invalid V9990 strip length");
                    byte[] packed = new byte[n];
                    in.readFully(packed);
                    System.arraycopy(raw ? packed : unpack(packed, len), 0, data, at, len);
                    at += len;
                }
                if (at != data.length) throw new IOException("Incomplete V9990 frame");
                frames.add(new PlusVideoCodec.Frame(data, palette, false, width, HEIGHT, true));
            }
            if (in.read() != -1) throw new IOException("Trailing V9990 data");
            return new PlusVideoCodec.Clip(
                    frames, h[10], h[11] & 255, 0, "V9990 " + width + "x212 / 16 colours");
        }
    }

    public static void installPlayer(Path folder) throws IOException {
        installPlayer(folder, false);
    }

    public static void installPlayer(Path folder, boolean pattern) throws IOException {
        byte[] code =
                jemu.util.assembler.Z80Assembler.assembleText(
                                Paths.get("v9990-video.asm"),
                                (pattern
                                        ? V9990VideoPlayer.patternSource()
                                        : V9990VideoPlayer.source()))
                        .bytes;
        if (code.length > 16384) throw new IOException("V9990 player too large");
        byte[] file = new byte[16512];
        System.arraycopy(code, 0, file, 128, code.length);
        System.arraycopy("PLAYER  BIN".getBytes("US-ASCII"), 0, file, 1, 11);
        file[18] = 2;
        PlusVideoCodec.word(file, 21, 0x5000);
        PlusVideoCodec.word(file, 24, 0x4000);
        PlusVideoCodec.word(file, 26, 0x5000);
        PlusVideoCodec.word(file, 64, 0x4000);
        int sum = 0;
        for (int i = 0; i < 67; i++) sum += file[i] & 255;
        PlusVideoCodec.word(file, 67, sum);
        Files.write(folder.resolve("PLAYER.BIN"), file);
        Files.write(
                folder.resolve("README.txt"),
                Arrays.asList(
                        "V9990 video: CPC/Plus + M4 + PowerGraph-compatible V9990.",
                        "Keep PLAYER.BIN and VIDEO.JMV together, select their M4 folder, RUN\"PLAYER.BIN\".",
                        pattern
                                ? "P1 256x212, 16 colours from RGB555. Lossless tile dictionary; two name-table pages."
                                : "B1 256x212 or B3 512x212, 16 colours from RGB555. VRAM double buffering.",
                        "Native packet/VDP port driver. Playback is unrestricted; encoding FPS controls source sampling.",
                        "Higher resolution transfers more data and may play slower. Reset to exit."),
                java.nio.charset.StandardCharsets.UTF_8);
    }
}
