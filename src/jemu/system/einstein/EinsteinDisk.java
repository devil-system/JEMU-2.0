/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Sector-backed DSK media.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.einstein;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import jemu.core.device.storage.floppy.DiscImage;
import jemu.system.cpc.CPCDiscImage;

/** Sector-backed DSK media. Guest writes are persisted to the mounted file. */
public final class EinsteinDisk extends DiscImage {
    private static final class Sector {
        int[] id;
        byte[] data;

        Sector(int[] i, byte[] d) {
            id = i.clone();
            data = d.clone();
        }
    }

    private final List<Sector>[][] tracks;
    private final int cylinders, heads;
    private final Path backing;
    private long writes;

    @SuppressWarnings("unchecked")
    public EinsteinDisk(String name, byte[] bytes) throws IOException {
        super(name);
        backing = Files.isRegularFile(Paths.get(name)) ? Paths.get(name) : null;
        if (bytes.length < 256) throw new IOException("Truncated disk image");
        String magic = new String(bytes, 0, 8, "US-ASCII");
        if (magic.equals("EXTENDED") || magic.equals("MV - CPC")) {
            CPCDiscImage parsed;
            try {
                parsed = new CPCDiscImage(name, bytes);
            } catch (RuntimeException e) {
                throw new IOException("Invalid DSK", e);
            }
            cylinders = parsed.getImageCylinders();
            heads = parsed.getImageHeads();
            if (cylinders < 1 || cylinders > 80 || heads < 1 || heads > 2)
                throw new IOException("Invalid disk geometry");
            tracks = (List<Sector>[][]) new List[cylinders][heads];
            for (int c = 0; c < cylinders; c++)
                for (int h = 0; h < heads; h++) {
                    tracks[c][h] = new ArrayList<Sector>();
                    for (int s = 0; s < parsed.getSectorCount(c, h); s++) {
                        int[] id = parsed.getSectorID(c, h, s);
                        byte[] data = parsed.readSector(c, h, id[0], id[1], id[2], id[3]);
                        if (data == null) throw new IOException("Invalid sector");
                        tracks[c][h].add(new Sector(id, data));
                    }
                }
        } else {
            // Common TC01 raw image: 40 tracks, single side, ten 512-byte sectors numbered 0..9.
            if (bytes.length != 204800)
                throw new IOException("Expected standard/extended DSK or 200K raw TC01 disk");
            cylinders = 40;
            heads = 1;
            tracks = (List<Sector>[][]) new List[cylinders][heads];
            for (int c = 0; c < 40; c++) {
                tracks[c][0] = new ArrayList<Sector>();
                for (int s = 0; s < 10; s++)
                    tracks[c][0].add(
                            new Sector(
                                    new int[] {c, 0, s, 2},
                                    Arrays.copyOfRange(
                                            bytes, (c * 10 + s) * 512, (c * 10 + s + 1) * 512)));
            }
        }
    }

    private List<Sector> track(int c, int h) {
        return c >= 0 && c < cylinders && h >= 0 && h < heads
                ? tracks[c][h]
                : Collections.<Sector>emptyList();
    }

    public int getSectorCount(int c, int h) {
        return track(c, h).size();
    }

    public int[] getSectorID(int c, int h, int i) {
        List<Sector> t = track(c, h);
        return i >= 0 && i < t.size() ? t.get(i).id.clone() : null;
    }

    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        for (Sector s : track(cylinder, head))
            if (s.id[0] == c && s.id[1] == h && s.id[2] == r && s.id[3] == n) return s.data.clone();
        return null;
    }

    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] data) {
        for (Sector s : track(cylinder, head))
            if (s.id[0] == c && s.id[1] == h && s.id[2] == r && s.id[3] == n) {
                s.data = Arrays.copyOf(data, 128 << Math.min(n, 6));
                writes++;
                persist();
                return;
            }
    }

    public boolean formatTrack(int c, int h, byte[] stream) {
        if (c < 0 || c >= cylinders || h < 0 || h >= heads) return false;
        List<Sector> result = new ArrayList<Sector>();
        int[] id = null;
        for (int p = 3; p < stream.length - 5; p++) {
            int mark = stream[p] & 255;
            boolean sync =
                    (stream[p - 1] & 255) == 0xf5
                            && (stream[p - 2] & 255) == 0xf5
                            && (stream[p - 3] & 255) == 0xf5;
            if (sync && mark == 0xfe) {
                id =
                        new int[] {
                            stream[p + 1] & 255,
                            stream[p + 2] & 255,
                            stream[p + 3] & 255,
                            stream[p + 4] & 255
                        };
                p += 4;
            } else if (sync && (mark == 0xfb || mark == 0xf8) && id != null) {
                int size = 128 << Math.min(id[3], 6);
                if (id[3] > 6 || p + 1 + size > stream.length) return false;
                result.add(new Sector(id, Arrays.copyOfRange(stream, p + 1, p + 1 + size)));
                p += size;
                id = null;
            }
        }
        if (result.isEmpty() || result.size() > 29) return false;
        tracks[c][h] = result;
        writes++;
        persist();
        return true;
    }

    private static int crc(byte[] bytes) {
        int c = 65535;
        for (byte b : bytes) {
            c ^= (b & 255) << 8;
            for (int k = 0; k < 8; k++) c = ((c << 1) ^ ((c & 0x8000) != 0 ? 0x1021 : 0)) & 65535;
        }
        return c;
    }

    private static void pad(ByteArrayOutputStream o, int n, int value) {
        for (int i = 0; i < n; i++) o.write(value);
    }

    public byte[] readTrack(int c, int h) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Sector s : track(c, h)) {
            pad(out, 32, 0x4e);
            pad(out, 12, 0);
            ByteArrayOutputStream field = new ByteArrayOutputStream();
            pad(field, 3, 0xa1);
            field.write(0xfe);
            for (int v : s.id) field.write(v);
            byte[] f = field.toByteArray();
            out.write(f, 0, f.length);
            int check = crc(f);
            out.write(check >> 8);
            out.write(check);
            pad(out, 22, 0x4e);
            pad(out, 12, 0);
            field.reset();
            pad(field, 3, 0xa1);
            field.write(0xfb);
            field.write(s.data, 0, s.data.length);
            f = field.toByteArray();
            out.write(f, 0, f.length);
            check = crc(f);
            out.write(check >> 8);
            out.write(check);
        }
        byte[] r = Arrays.copyOf(out.toByteArray(), 6250);
        Arrays.fill(r, Math.min(out.size(), 6250), 6250, (byte) 0x4e);
        return r;
    }

    public byte[] encode() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] header = new byte[256];
        byte[] sig =
                "EXTENDED CPC DSK File\r\nDisk-Info\r\n"
                        .getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        System.arraycopy(sig, 0, header, 0, sig.length);
        header[0x30] = (byte) cylinders;
        header[0x31] = (byte) heads;
        List<byte[]> encoded = new ArrayList<byte[]>();
        for (int c = 0; c < cylinders; c++)
            for (int h = 0; h < heads; h++) {
                List<Sector> t = track(c, h);
                int len = 256;
                for (Sector s : t) len += s.data.length;
                len = (len + 255) & ~255;
                byte[] b = new byte[len];
                byte[] tag = "Track-Info\r\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                System.arraycopy(tag, 0, b, 0, tag.length);
                b[0x10] = (byte) c;
                b[0x11] = (byte) h;
                b[0x14] = 2;
                b[0x15] = (byte) t.size();
                b[0x16] = 0x4e;
                b[0x17] = (byte) 0xe5;
                int p = 256, i = 0;
                for (Sector s : t) {
                    int q = 0x18 + i++ * 8;
                    for (int k = 0; k < 4; k++) b[q + k] = (byte) s.id[k];
                    b[q + 6] = (byte) s.data.length;
                    b[q + 7] = (byte) (s.data.length >> 8);
                    System.arraycopy(s.data, 0, b, p, s.data.length);
                    p += s.data.length;
                }
                header[0x34 + c * heads + h] = (byte) (len >> 8);
                encoded.add(b);
            }
        out.write(header, 0, header.length);
        for (byte[] b : encoded) out.write(b, 0, b.length);
        return out.toByteArray();
    }

    private void persist() {
        if (backing != null)
            try {
                Files.write(backing, encode());
            } catch (IOException e) {
                throw new UncheckedIOException("Cannot save Einstein disk " + backing, e);
            }
    }

    public boolean isWritable() {
        if (backing == null) return true;
        try {
            return !Files.readAttributes(backing, java.nio.file.attribute.DosFileAttributes.class)
                    .isReadOnly();
        } catch (IOException | UnsupportedOperationException e) {
            return Files.isWritable(backing);
        }
    }

    public long getWrites() {
        return writes;
    }
}
