/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      JPV9 v3: lossless P1 tile dictionary and addressed VRAM delta packets.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * JPV9 v3: lossless P1 tile dictionary and addressed VRAM delta packets. Only the encoder searches
 * tiles. The CPC performs bounded copies/RLE writes. Pattern banks use the Yamaha P1 layout, 32
 * tiles per 1024-byte bank.
 */
public final class V9990PatternVideo {
    private V9990PatternVideo() {}

    private static final int WIDTH = 256, HEIGHT = 212, SLOTS = 4096;

    private static final class Tile {
        final byte[] data;
        final int hash;

        Tile(byte[] data) {
            this.data = data;
            hash = Arrays.hashCode(data);
        }

        public int hashCode() {
            return hash;
        }

        public boolean equals(Object other) {
            return other instanceof Tile && Arrays.equals(data, ((Tile) other).data);
        }
    }

    private static final class Packet {
        final int address;
        final byte[] raw, packed;

        Packet(int address, byte[] data, int from, int end) {
            this.address = address + from;
            raw = Arrays.copyOfRange(data, from, end);
            byte[] rle = V9990Video.pack(raw, 0, raw.length);
            // P1 has no implicit clear: zero runs are written just like others.
            long cost = 0;
            for (int p = 0; p < rle.length; ) {
                int t = rle[p++] & 255, n = (t & 127) + 1;
                if (t < 128) {
                    cost += 350 + 24L * n;
                    p += n;
                } else {
                    cost += 300 + 16L * n;
                    p++;
                }
            }
            packed =
                    cost + rle.length < 25L * raw.length + 180L * ((raw.length + 255) / 256)
                            ? rle
                            : null;
        }

        int size() {
            return 7 + (packed == null ? raw.length : packed.length);
        }

        void write(DataOutput out) throws IOException {
            out.writeByte(address);
            out.writeByte(address >>> 8);
            out.writeByte(address >>> 16);
            word(out, (packed == null ? raw.length | 0x8000 : packed.length));
            word(out, raw.length);
            out.write(packed == null ? raw : packed);
        }
    }

    private static void word(DataOutput out, int n) throws IOException {
        out.writeByte(n);
        out.writeByte(n >>> 8);
    }

    private static int word(DataInput in) throws IOException {
        return in.readUnsignedByte() | in.readUnsignedByte() << 8;
    }

    private static void delta(List<Packet> packets, int address, byte[] before, byte[] after) {
        List<Packet> small = new ArrayList<>();
        int first = -1, last = 0;
        for (int p = 0; p < after.length; ) {
            if (before != null && before[p] == after[p]) {
                p++;
                continue;
            }
            int begin = p, end = ++p;
            while (p < after.length) {
                if (before == null || before[p] != after[p]) end = p + 1;
                else if (p - end >= 16) break;
                p++;
            }
            if (first < 0) first = begin;
            last = end;
            small.add(new Packet(address, after, begin, end));
        }
        if (first < 0) return;
        Packet large = new Packet(address, after, first, last);
        int cost = 0;
        for (Packet p : small) cost += p.size() + 48; // discourage expensive tiny writes
        if (large.size() + 48 <= cost) packets.add(large);
        else packets.addAll(small);
    }

    public static final class Writer implements Closeable {
        private final RandomAccessFile out;
        private final Map<Tile, Integer> dictionary = new HashMap<>();
        private final Tile[] tiles = new Tile[SLOTS];
        private final byte[] patterns = new byte[SLOTS * 32];
        private final boolean[] initialized = new boolean[SLOTS / 32];
        private final byte[][] maps = new byte[2][];
        private Set<Integer> visible = Collections.emptySet();
        private int count, next;

        public Writer(Path file, int fps, int hold) throws IOException {
            if (fps < 5 || fps > 8 || hold < 0 || hold > 255)
                throw new IOException("Invalid P1 settings");
            out = new RandomAccessFile(file.toFile(), "rw");
            out.setLength(0);
            out.write(
                    new byte[] {
                        'J',
                        'P',
                        'V',
                        '9',
                        3,
                        2,
                        0,
                        1,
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

        public void append(PlusVideoCodec.Frame frame) throws IOException {
            if (count >= 4800 || !frame.v9990 || frame.width != WIDTH || frame.height != HEIGHT)
                throw new IOException("Invalid P1 frame");
            Tile[] current = new Tile[32 * 27];
            Set<Integer> pinned = new HashSet<>(visible);
            for (int i = 0; i < current.length; i++) {
                byte[] pixels = new byte[32];
                int x = i % 32, y = i / 32 * 8;
                for (int line = 0; line < 8 && y + line < HEIGHT; line++)
                    System.arraycopy(frame.screen, (y + line) * 128 + x * 4, pixels, line * 4, 4);
                current[i] = new Tile(pixels);
                Integer slot = dictionary.get(current[i]);
                if (slot != null) pinned.add(slot);
            }
            byte[] old = patterns.clone(), map = new byte[27 * 128];
            boolean[] touched = new boolean[SLOTS / 32];
            Set<Integer> used = new HashSet<>();
            for (int i = 0; i < current.length; i++) {
                Tile tile = current[i];
                Integer slot = dictionary.get(tile);
                if (slot == null) {
                    int attempts = 0;
                    while (pinned.contains(next)) {
                        next = (next + 1) % SLOTS;
                        if (++attempts == SLOTS) throw new IOException("P1 dictionary exhausted");
                    }
                    slot = next;
                    next = (next + 1) % SLOTS;
                    if (tiles[slot] != null) dictionary.remove(tiles[slot]);
                    tiles[slot] = tile;
                    dictionary.put(tile, slot);
                    pinned.add(slot);
                    touched[slot / 32] = true;
                    for (int line = 0; line < 8; line++)
                        System.arraycopy(
                                tile.data,
                                line * 4,
                                patterns,
                                (slot / 32) * 1024 + line * 128 + (slot % 32) * 4,
                                4);
                }
                used.add(slot);
                int at = i / 32 * 128 + i % 32 * 2;
                map[at] = (byte) (int) slot;
                map[at + 1] = (byte) (slot >>> 8);
            }
            List<Packet> packets = new ArrayList<>();
            if (count == 0) {
                // Deterministic transparent background B even after another VDP program.
                packets.add(new Packet(0x40000, new byte[1024], 0, 1024));
                packets.add(new Packet(0x7e000, new byte[8192], 0, 8192));
            }
            for (int bank = 0; bank < patterns.length; bank += 1024) {
                if (!touched[bank / 1024]) continue;
                delta(
                        packets,
                        bank,
                        initialized[bank / 1024]
                                ? Arrays.copyOfRange(old, bank, bank + 1024)
                                : null,
                        Arrays.copyOfRange(patterns, bank, bank + 1024));
                initialized[bank / 1024] = true;
            }
            int page = count & 1;
            delta(packets, 0x7c000 + page * 4096, maps[page], map);
            for (int color : frame.palette) {
                out.write(color >>> 5 & 31);
                out.write(color >>> 10 & 31);
                out.write(color & 31);
            }
            word(out, packets.size());
            for (Packet packet : packets) packet.write(out);
            maps[page] = map;
            visible = used;
            count++;
        }

        public void close() throws IOException {
            try {
                out.seek(8);
                word(out, count);
            } finally {
                out.close();
            }
        }
    }

    static PlusVideoCodec.Clip read(Path path) throws IOException {
        try (DataInputStream in =
                new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            byte[] h = new byte[16];
            in.readFully(h);
            int frames = PlusVideoCodec.u16(h, 8);
            if (!Arrays.equals(Arrays.copyOf(h, 8), new byte[] {'J', 'P', 'V', '9', 3, 2, 0, 1})
                    || frames < 1
                    || frames > 4800
                    || (h[10] & 255) > 3
                    || (h[12] & 255) != HEIGHT
                    || h[13] != 0
                    || h[14] != 4
                    || h[15] != 0) throw new IOException("Invalid P1 video header");
            byte[] vram = new byte[0x80000];
            List<PlusVideoCodec.Frame> result = new ArrayList<>();
            for (int f = 0; f < frames; f++) {
                int[] palette = new int[16];
                for (int i = 0; i < 16; i++) {
                    int r = in.readUnsignedByte(),
                            g = in.readUnsignedByte(),
                            b = in.readUnsignedByte();
                    if ((r | g | b) > 31) throw new IOException("Invalid P1 palette");
                    palette[i] = g << 10 | r << 5 | b;
                }
                int commands = word(in);
                if (commands > 8192) throw new IOException("Too many P1 packets");
                for (int c = 0; c < commands; c++) {
                    int address =
                            in.readUnsignedByte()
                                    | in.readUnsignedByte() << 8
                                    | in.readUnsignedByte() << 16;
                    int size = word(in), length = word(in);
                    boolean raw = (size & 0x8000) != 0;
                    size &= 0x7fff;
                    if (length < 1
                            || length > 8192
                            || size < 1
                            || size > 8256
                            || address > vram.length - length
                            || (raw && size != length)) throw new IOException("Invalid P1 packet");
                    byte[] data = new byte[size];
                    in.readFully(data);
                    System.arraycopy(
                            raw ? data : V9990Video.unpack(data, length), 0, vram, address, length);
                }
                byte[] screen = new byte[WIDTH * HEIGHT / 2];
                int base = 0x7c000 + (f & 1) * 4096;
                for (int y = 0; y < HEIGHT; y++)
                    for (int x = 0; x < 32; x++) {
                        int at = base + (y / 8) * 128 + x * 2,
                                slot = (vram[at] & 255) | (vram[at + 1] & 255) << 8;
                        if (slot >= SLOTS) throw new IOException("Invalid P1 tile reference");
                        System.arraycopy(
                                vram,
                                slot / 32 * 1024 + (y & 7) * 128 + (slot % 32) * 4,
                                screen,
                                y * 128 + x * 4,
                                4);
                    }
                result.add(new PlusVideoCodec.Frame(screen, palette, false, WIDTH, HEIGHT, true));
            }
            if (in.read() != -1) throw new IOException("Trailing P1 video data");
            return new PlusVideoCodec.Clip(
                    result, h[10], h[11] & 255, 0, "V9990 P1 / lossless tile dictionary / 256x212");
        }
    }
}
