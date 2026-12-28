/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      The Lee two-buffer video bytecode, inside normal 16K CPR banks.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import jemu.util.assembler.Z80Assembler;

/** The Lee two-buffer video bytecode, inside normal 16K CPR banks. */
public final class PlusVideoCodec {
    public static final int WIDTH = 160, HEIGHT = 200, SCREEN = 16384, MAX_FRAMES = 240;

    private PlusVideoCodec() {}

    public static final class Frame {
        public final byte[] screen;
        public final int[] palette;
        public final boolean classic;
        public final boolean v9990;
        public final int width, height;

        public Frame(byte[] screen, int[] palette) {
            this(screen, palette, false);
        }

        public Frame(byte[] screen, int[] palette, boolean classic) {
            this(screen, palette, classic, 160, 200, false);
        }

        Frame(byte[] screen, int[] palette, boolean classic, int width, int height, boolean v9990) {
            this.classic = classic;
            this.v9990 = v9990;
            this.width = width;
            this.height = height;
            if (screen.length != (v9990 ? width * height / 2 : SCREEN) || palette.length != 16)
                throw new IllegalArgumentException("Invalid frame size");
            this.screen = screen.clone();
            this.palette = palette.clone();
        }

        public BufferedImage image() {
            if (v9990) return V9990Video.image(this);
            BufferedImage im = new BufferedImage(320, 200, BufferedImage.TYPE_INT_RGB);
            int[] rgb = new int[64000];
            for (int y = 0; y < 200; y++)
                for (int x = 0; x < 80; x++) {
                    int v = screen[(y & 7) * 2048 + (y >> 3) * 80 + x] & 255;
                    int a = ((v >> 7) & 1) | ((v >> 2) & 2) | ((v >> 3) & 4) | ((v << 2) & 8);
                    int b = ((v >> 6) & 1) | ((v >> 1) & 2) | ((v >> 2) & 4) | ((v << 3) & 8);
                    int at = y * 320 + x * 4;
                    rgb[at] =
                            rgb[at + 1] =
                                    (classic
                                            ? ClassicVideoPalette.color(palette[a])
                                            : color(palette[a]));
                    rgb[at + 2] =
                            rgb[at + 3] =
                                    (classic
                                            ? ClassicVideoPalette.color(palette[b])
                                            : color(palette[b]));
                }
            im.setRGB(0, 0, 320, 200, rgb, 0, 320);
            return im;
        }
    }

    public static final class Clip {
        public final List<Frame> frames;
        public final int ticks, hold, bankCount;
        public final String kind;

        Clip(List<Frame> frames, int ticks, int hold, int banks, String kind) {
            this.frames = Collections.unmodifiableList(frames);
            this.ticks = ticks;
            this.hold = hold;
            bankCount = banks;
            this.kind = kind;
        }

        public double fps() {
            return ticks < 4 ? 8.0 - ticks : 300.0 / ticks;
        }
    }

    public static int level(int n) {
        int v = (n & 15) << 4;
        return v + (v >>> 5);
    }

    public static int color(int c) {
        return level(c >> 4) << 16 | level(c >> 8) << 8 | level(c);
    }

    static int u16(byte[] d, int p) throws IOException {
        bounds(d, p, 2);
        return (d[p] & 255) | ((d[p + 1] & 255) << 8);
    }

    static long u32(byte[] d, int p) throws IOException {
        return (long) u16(d, p) | ((long) u16(d, p + 2) << 16);
    }

    static void bounds(byte[] d, int p, int n) throws IOException {
        if (p < 0 || n < 0 || p > d.length - n)
            throw new IOException("Truncated or invalid video stream at " + p);
    }

    static void word(byte[] d, int p, int v) {
        d[p] = (byte) v;
        d[p + 1] = (byte) (v >>> 8);
    }

    static void le32(OutputStream o, int v) throws IOException {
        for (int i = 0; i < 4; i++) o.write(v >>> (i * 8));
    }

    public static Clip read(Path path) throws IOException {
        if (path.toString().toLowerCase(Locale.ROOT).endsWith(".jmv"))
            return PlusVideoM4.read(path);
        if (Files.size(path) > 1048576)
            throw new IOException("CPR exceeds supported cartridge size");
        return decode(Files.readAllBytes(path));
    }

    public static Clip decode(byte[] riff) throws IOException {
        bounds(riff, 0, 12);
        if (!new String(riff, 0, 4, "US-ASCII").equals("RIFF")
                || !new String(riff, 8, 4, "US-ASCII").equals("AMS!")
                || u32(riff, 4) != riff.length - 8)
            throw new IOException("Not a complete RIFF/AMS! cartridge");
        byte[][] banks = new byte[32][];
        int bankCount = 0;
        for (int p = 12; p < riff.length; ) {
            bounds(riff, p, 8);
            String tag = new String(riff, p, 4, "US-ASCII");
            long len = u32(riff, p + 4);
            p += 8;
            if (len > Integer.MAX_VALUE) throw new IOException("Oversized CPR chunk");
            bounds(riff, p, (int) len);
            if (tag.matches("cb[0-9]{2}")) {
                int n = Integer.parseInt(tag.substring(2));
                if (n >= 32 || banks[n] != null || len < 1 || len > SCREEN)
                    throw new IOException("Invalid or duplicate CPR bank " + tag);
                banks[n] = new byte[SCREEN];
                Arrays.fill(banks[n], (byte) 255);
                System.arraycopy(riff, p, banks[n], 0, (int) len);
                bankCount++;
            }
            p += (int) len + ((int) len & 1);
            if (p > riff.length) throw new IOException("Missing RIFF alignment byte");
        }
        byte[] boot = banks[0];
        if (boot == null) throw new IOException("No boot bank");
        int count, ticks, hold, table, pals, palCount;
        String kind;
        if (new String(boot, 0x400, 4, "US-ASCII").equals("JPCV")) {
            if (boot[0x404] != 1
                    || boot[0x405] != 0
                    || (boot[0x406] & 255) != 160
                    || (boot[0x407] & 255) != 200)
                throw new IOException("Unsupported JEMU video version/mode");
            count = u16(boot, 0x408);
            ticks = boot[0x40a] & 255;
            hold = boot[0x40b] & 255;
            table = u16(boot, 0x40c);
            pals = u16(boot, 0x40e);
            palCount = u16(boot, 0x410);
            kind = "JEMU Plus Video v1";
        } else if ((boot[0] & 255) == 0xf3
                && (boot[0xaa] & 255) == 0xdd
                && (boot[0xab] & 255) == 0x21
                && u16(boot, 0xac) == 0x415
                && (boot[0xae] & 255) == 0x3e
                && u16(boot, 0xf5) == 0x0535) {
            count = boot[0xaf] & 255;
            ticks = boot[0xcf] & 255;
            hold = boot[0x10f] & 255;
            table = 0x415;
            pals = 0x535;
            palCount = (0x5f5 - pals) / 32;
            kind = "Lee video layout";
        } else
            throw new IOException(
                    "This CPR is not a recognized video cartridge (games are not video files)");
        if (count < 1
                || count > MAX_FRAMES
                || (ticks > 3 && ticks < 6)
                || ticks > 252
                || palCount < 1
                || palCount > 255) throw new IOException("Invalid video metadata");
        bounds(boot, table, count * 4);
        bounds(boot, pals, palCount * 32);
        byte[][] ram = {new byte[SCREEN], new byte[SCREEN]};
        List<Frame> frames = new ArrayList<>();
        int[] palette = new int[16];
        for (int i = 0; i < count; i++) {
            int at = table + i * 4,
                    bank = boot[at] & 255,
                    pointer = u16(boot, at + 1),
                    pal = boot[at + 3] & 255;
            if (bank >= 32 || banks[bank] == null || pointer < 0xc000)
                throw new IOException("Frame " + i + " points outside cartridge ROM");
            decodeFrame(banks[bank], pointer - 0xc000, ram[i & 1], ram[(i & 1) ^ 1]);
            if (pal != 255) {
                if (pal >= palCount) throw new IOException("Invalid palette index");
                for (int k = 0; k < 16; k++) palette[k] = u16(boot, pals + pal * 32 + k * 2) & 4095;
            }
            frames.add(new Frame(ram[i & 1], palette));
        }
        return new Clip(frames, ticks, hold, bankCount, kind);
    }

    static int decodeFrame(byte[] src, int pos, byte[] out, byte[] previous) throws IOException {
        int dest = 0, start = pos;
        while (true) {
            bounds(src, pos, 1);
            int token = src[pos++] & 255, n = token & 63, type = token >>> 6;
            if (n == 0) {
                bounds(src, pos, 1);
                n = src[pos++] & 255;
                if (n == 0) return pos - start;
            }
            if (dest > SCREEN - n) throw new IOException("Frame command overruns 16K screen");
            if (type == 1) System.arraycopy(previous, dest, out, dest, n);
            else if (type == 2) {
                bounds(src, pos, n);
                System.arraycopy(src, pos, out, dest, n);
                pos += n;
            } else if (type == 3) {
                bounds(src, pos, 1);
                int distance = src[pos++] & 255;
                if (distance >= 128) {
                    bounds(src, pos, 1);
                    distance = ((distance & 127) << 8) | (src[pos++] & 255);
                }
                if (distance < 1 || distance > dest) throw new IOException("Invalid LZ distance");
                for (int k = 0; k < n; k++) out[dest + k] = out[dest + k - distance];
            }
            dest += n;
        }
    }

    static void command(ByteArrayOutputStream o, int type, int n) {
        if (n <= 63) o.write(type * 64 + n);
        else {
            o.write(type * 64);
            o.write(n);
        }
    }

    static int hash(byte[] d, int p) {
        return ((d[p] & 255) * 251 + (d[p + 1] & 255) * 31 + (d[p + 2] & 255)) & 65535;
    }

    private static final class Match {
        int type, n, dist;
    }

    static Match match(byte[] now, byte[] old, byte[] prev, int p, int[] head, int[] next) {
        Match best = new Match();
        int max = Math.min(255, SCREEN - p);
        for (int type = 0; type < 2; type++) {
            byte[] data = type == 0 ? old : prev;
            int n = 0;
            while (n < max && now[p + n] == data[p + n]) n++;
            if (n >= (type == 0 ? 3 : 4) && n > best.n) {
                best.type = type;
                best.n = n;
            }
        }
        if (p + 2 < SCREEN) {
            int q = head[hash(now, p)], tries = 0;
            while (q >= 0 && tries++ < 64) {
                int distance = p - q, n = 0;
                while (n < max && now[q + n] == now[p + n]) n++;
                int cost = distance < 128 ? 1 : 2;
                if (n >= 3 + cost && n - cost > best.n) {
                    best.type = 3;
                    best.n = n;
                    best.dist = distance;
                }
                q = next[q];
            }
        }
        return best;
    }

    static void index(byte[] d, int p, int n, int[] head, int[] next) {
        for (int i = p; i < p + n && i + 2 < SCREEN; i++) {
            int h = hash(d, i);
            next[i] = head[h];
            head[h] = i;
        }
    }

    public static byte[] encodeFrame(byte[] now, byte[] old, byte[] previous) {
        int[] head = new int[65536], next = new int[SCREEN];
        Arrays.fill(head, -1);
        Arrays.fill(next, -1);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int end = SCREEN;
        while (end > 0 && now[end - 1] == old[end - 1]) end--;
        int p = 0;
        while (p < end) {
            Match m = match(now, old, previous, p, head, next);
            if (m.n > 0) {
                command(o, m.type, m.n);
                if (m.type == 3) {
                    if (m.dist < 128) o.write(m.dist);
                    else {
                        o.write(128 | (m.dist >>> 8));
                        o.write(m.dist);
                    }
                }
                index(now, p, m.n, head, next);
                p += m.n;
            } else {
                int start = p;
                do {
                    index(now, p, 1, head, next);
                    p++;
                } while (p < SCREEN
                        && p - start < 255
                        && match(now, old, previous, p, head, next).n == 0);
                command(o, 2, p - start);
                o.write(now, start, p - start);
            }
        }
        o.write(0);
        o.write(0);
        return o.toByteArray();
    }
    /** Incremental packer: a rejected frame never changes the already valid cartridge. */
    public static final class CartridgeBuilder {
        private final int vsyncs, hold, table = 0x440, pals = (0x440 + MAX_FRAMES * 4 + 31) & ~31;
        private final byte[] boot = new byte[SCREEN];
        private final List<byte[]> banks = new ArrayList<>();
        private final byte[][] buffers = {new byte[SCREEN], new byte[SCREEN]};
        // Reserve the full table/palette capacity; bank 0 tail cannot overlap metadata.
        private final int[] bankUsed = new int[32];
        private int count, palCount;
        private int[] last;

        public CartridgeBuilder(int vsyncs, int hold) throws IOException {
            if (vsyncs < -3 || vsyncs > 42 || hold < 0 || hold > 255)
                throw new IOException("Invalid playback interval");
            this.vsyncs = vsyncs;
            this.hold = hold;
            byte[] code =
                    Z80Assembler.assembleText(
                                    Paths.get("plus-video-player.asm"), PlusVideoPlayer.source())
                            .bytes;
            if (code.length > 0x440) throw new IOException("Player exceeds boot code area");
            System.arraycopy(code, 0, boot, 0, code.length);
            banks.add(boot);
            banks.add(new byte[SCREEN]);
            bankUsed[0] = pals + MAX_FRAMES * 32;
        }

        public int count() {
            return count;
        }

        public boolean append(Frame f) throws IOException {
            if (count == MAX_FRAMES) return false;
            byte[] packed = encodeFrame(f.screen, buffers[count & 1], buffers[(count & 1) ^ 1]);
            if (packed.length > SCREEN)
                throw new IOException("Frame " + count + " is too large for one cartridge bank");
            int bank = -1, space = SCREEN + 1;
            for (int n = 0; n < banks.size(); n++) {
                int left = SCREEN - bankUsed[n] - packed.length;
                if (left >= 0 && left < space) {
                    space = left;
                    bank = n;
                }
            }
            boolean next = bank < 0;
            if (next && banks.size() == 32) return false;
            boolean changed = !Arrays.equals(last, f.palette);
            if (changed && (palCount >= 255 || pals + (palCount + 1) * 32 > SCREEN)) return false;
            if (next) {
                bank = banks.size();
                banks.add(new byte[SCREEN]);
            }
            int used = bankUsed[bank];
            int at = table + count * 4;
            boot[at] = (byte) bank;
            word(boot, at + 1, 0xc000 + used);
            int palette = 255;
            if (changed) {
                palette = palCount++;
                for (int k = 0; k < 16; k++)
                    word(boot, pals + palette * 32 + k * 2, f.palette[k] & 4095);
                last = f.palette.clone();
            }
            boot[at + 3] = (byte) palette;
            System.arraycopy(packed, 0, banks.get(bank), used, packed.length);
            bankUsed[bank] = used + packed.length;
            buffers[count & 1] = f.screen.clone();
            count++;
            return true;
        }

        public byte[] finish() throws IOException {
            if (count == 0) throw new IOException("No video frames fit in the cartridge");
            System.arraycopy(
                    new byte[] {'J', 'P', 'C', 'V', 1, 0, (byte) 160, (byte) 200},
                    0,
                    boot,
                    0x400,
                    8);
            word(boot, 0x408, count);
            boot[0x40a] = (byte) (vsyncs < 0 ? -vsyncs : vsyncs * 6);
            boot[0x40b] = (byte) hold;
            word(boot, 0x40c, table);
            word(boot, 0x40e, pals);
            word(boot, 0x410, palCount);
            ByteArrayOutputStream chunks = new ByteArrayOutputStream();
            chunks.write("AMS!".getBytes("US-ASCII"));
            for (int i = 0; i < banks.size(); i++) {
                chunks.write(String.format(Locale.ROOT, "cb%02d", i).getBytes("US-ASCII"));
                le32(chunks, SCREEN);
                chunks.write(banks.get(i));
            }
            ByteArrayOutputStream riff = new ByteArrayOutputStream();
            riff.write("RIFF".getBytes("US-ASCII"));
            le32(riff, chunks.size());
            chunks.writeTo(riff);
            return riff.toByteArray();
        }
    }

    public static byte[] cartridge(List<Frame> frames, int vsyncs, int hold) throws IOException {
        if (frames.isEmpty() || frames.size() > MAX_FRAMES)
            throw new IOException("Invalid frame count");
        CartridgeBuilder builder = new CartridgeBuilder(vsyncs, hold);
        for (Frame f : frames)
            if (!builder.append(f)) throw new IOException("Cartridge capacity exceeded");
        return builder.finish();
    }
}
