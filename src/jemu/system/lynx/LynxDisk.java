/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Raw LDF: 40x1 or 80x2 tracks, ten 512-byte sectors (IDs 1..10).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.lynx;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import jemu.core.device.storage.floppy.DiscImage;
/** Raw LDF: 40x1 or 80x2 tracks, ten 512-byte sectors (IDs 1..10). */
public final class LynxDisk extends DiscImage {
    private final byte[] data;
    private final int tracks, heads;
    private Path backing;

    public LynxDisk(String name, byte[] bytes) throws IOException {
        super(name);
        if (bytes.length != 204800 && bytes.length != 819200)
            throw new IOException("LDF must be 200 KB or 800 KB");
        data = bytes.clone();
        tracks = bytes.length == 204800 ? 40 : 80;
        heads = bytes.length == 204800 ? 1 : 2;
        Path p = Paths.get(name);
        if (Files.isRegularFile(p)) backing = p;
    }

    public boolean writable() {
        if (backing == null) return true;
        try {
            return !Files.readAttributes(backing, java.nio.file.attribute.DosFileAttributes.class)
                    .isReadOnly();
        } catch (IOException | UnsupportedOperationException e) {
            return Files.isWritable(backing);
        }
    }

    public int getSectorCount(int c, int h) {
        return c >= 0 && c < tracks && h >= 0 && h < heads ? 10 : 0;
    }

    public int[] getSectorID(int c, int h, int i) {
        return i >= 0 && i < getSectorCount(c, h) ? new int[] {c, h, i + 1, 2} : null;
    }

    private int offset(int cylinder, int head, int c, int h, int r, int n) {
        return c == cylinder
                        && h == head
                        && r >= 1
                        && r <= 10
                        && n == 2
                        && getSectorCount(cylinder, head) > 0
                ? ((cylinder * heads + head) * 10 + r - 1) * 512
                : -1;
    }

    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        int p = offset(cylinder, head, c, h, r, n);
        return p < 0 ? null : Arrays.copyOfRange(data, p, p + 512);
    }

    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] b) {
        int p = offset(cylinder, head, c, h, r, n);
        if (p < 0 || b.length != 512 || !writable()) return;
        System.arraycopy(b, 0, data, p, 512);
        if (backing != null)
            try {
                Files.write(backing, data);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
    }

    private static int crc(byte[] b) {
        int v = 65535;
        for (byte x : b) {
            v ^= (x & 255) << 8;
            for (int n = 0; n < 8; n++) v = ((v << 1) ^ ((v & 0x8000) != 0 ? 0x1021 : 0)) & 65535;
        }
        return v;
    }

    private static void pad(ByteArrayOutputStream b, int n, int value) {
        while (n-- > 0) b.write(value);
    }

    byte[] readTrack(int c, int h) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        if (getSectorCount(c, h) == 0) return new byte[0];
        for (int sector = 1; sector <= 10; sector++) {
            pad(b, 32, 0x4e);
            pad(b, 12, 0);
            ByteArrayOutputStream f = new ByteArrayOutputStream();
            pad(f, 3, 0xa1);
            f.write(0xfe);
            f.write(c);
            f.write(h);
            f.write(sector);
            f.write(2);
            byte[] v = f.toByteArray();
            b.write(v, 0, v.length);
            int check = crc(v);
            b.write(check >>> 8);
            b.write(check);
            pad(b, 22, 0x4e);
            pad(b, 12, 0);
            f.reset();
            pad(f, 3, 0xa1);
            f.write(0xfb);
            byte[] payload = readSector(c, h, c, h, sector, 2);
            f.write(payload, 0, payload.length);
            v = f.toByteArray();
            b.write(v, 0, v.length);
            check = crc(v);
            b.write(check >>> 8);
            b.write(check);
        }
        byte[] result = Arrays.copyOf(b.toByteArray(), 6250);
        Arrays.fill(result, Math.min(b.size(), 6250), 6250, (byte) 0x4e);
        return result;
    }

    boolean formatTrack(int c, int h, byte[] stream) {
        if (!writable() || getSectorCount(c, h) == 0) return false;
        byte[][] sectors = new byte[10][];
        int[] id = null;
        for (int p = 3; p < stream.length - 5; p++) {
            int mark = stream[p] & 255;
            boolean sync = true;
            for (int n = 1; n <= 3; n++) {
                int v = stream[p - n] & 255;
                sync &= v == 0xf5 || v == 0xa1;
            }
            if (!sync) continue;
            if (mark == 0xfe) {
                id =
                        new int[] {
                            stream[p + 1] & 255,
                            stream[p + 2] & 255,
                            stream[p + 3] & 255,
                            stream[p + 4] & 255
                        };
                p += 4;
            } else if ((mark == 0xfb || mark == 0xf8) && id != null) {
                if (id[0] != c
                        || id[1] != h
                        || id[2] < 1
                        || id[2] > 10
                        || id[3] != 2
                        || p + 513 > stream.length
                        || sectors[id[2] - 1] != null) return false;
                sectors[id[2] - 1] = Arrays.copyOfRange(stream, p + 1, p + 513);
                p += 512;
                id = null;
            }
        }
        for (byte[] sector : sectors) if (sector == null) return false;
        int start = ((c * heads + h) * 10) * 512;
        for (int n = 0; n < 10; n++) System.arraycopy(sectors[n], 0, data, start + n * 512, 512);
        if (backing != null)
            try {
                Files.write(backing, data);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        return true;
    }
}
