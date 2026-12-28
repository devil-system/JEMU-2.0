/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      IMD (including compressed/error/deleted sectors), CPC DSK, and raw Osborne
 *               media.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.osborne;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import jemu.core.device.storage.floppy.*;
import jemu.system.cpc.CPCDiscImage;
/** IMD (including compressed/error/deleted sectors), CPC DSK, and raw Osborne media. */
public final class OsborneDisk extends DiscImage {
    static final class Sector {
        int c, h, r, n, type;
        byte[] data;

        Sector(int c, int h, int r, int n, int t, byte[] d) {
            this.c = c;
            this.h = h;
            this.r = r;
            this.n = n;
            type = t;
            data = d;
        }
    }

    final List<Sector>[][] tracks;
    final boolean[][] fm;
    final int cylinders, heads;
    final Path path;
    final boolean imd, dsk;
    private long writes;

    @SuppressWarnings("unchecked")
    public OsborneDisk(String name, byte[] data) throws IOException {
        super(name);
        path = Paths.get(name).toAbsolutePath();
        imd = data.length > 4 && data[0] == 'I' && data[1] == 'M' && data[2] == 'D';
        dsk =
                data.length > 256
                        && (new String(data, 0, 8, "US-ASCII").equals("EXTENDED")
                                || new String(data, 0, 8, "US-ASCII").equals("MV - CPC"));
        List<Sector>[][] temp = (List<Sector>[][]) new List[85][2];
        boolean[][] density = new boolean[85][2];
        int maxC = 39, maxH = 0;
        if (imd) {
            int p = 0;
            while (p < data.length && data[p] != 26) p++;
            if (p++ >= data.length) throw new IOException("IMD header terminator missing");
            while (p < data.length) {
                if (p + 5 > data.length) throw new IOException("Truncated IMD track");
                int mode = data[p++] & 255,
                        c = data[p++] & 255,
                        hf = data[p++] & 255,
                        num = data[p++] & 255,
                        n = data[p++] & 255,
                        h = hf & 1;
                if (c >= 85 || num > 64 || n > 6 || mode > 5)
                    throw new IOException("Unsupported IMD track geometry");
                int[] ids = new int[num], cs = new int[num], hs = new int[num];
                if (p + num > data.length) throw new IOException("IMD sector map");
                for (int i = 0; i < num; i++) {
                    ids[i] = data[p++] & 255;
                    cs[i] = c;
                    hs[i] = h;
                }
                if ((hf & 128) != 0) for (int i = 0; i < num; i++) cs[i] = data[p++] & 255;
                if ((hf & 64) != 0) for (int i = 0; i < num; i++) hs[i] = data[p++] & 255;
                List<Sector> t = new ArrayList<Sector>();
                for (int i = 0; i < num; i++) {
                    if (p >= data.length) throw new IOException("IMD sector type");
                    int type = data[p++] & 255, size = 128 << n;
                    byte[] bytes = new byte[size];
                    if (type > 8) throw new IOException("IMD sector type " + type);
                    if (type != 0) {
                        if ((type & 1) == 0) {
                            if (p >= data.length) throw new IOException("IMD compressed sector");
                            Arrays.fill(bytes, data[p++]);
                        } else {
                            if (p + size > data.length)
                                throw new IOException("IMD sector truncated");
                            System.arraycopy(data, p, bytes, 0, size);
                            p += size;
                        }
                    }
                    t.add(new Sector(cs[i], hs[i], ids[i], n, type, bytes));
                }
                temp[c][h] = t;
                density[c][h] = mode < 3;
                maxC = Math.max(maxC, c);
                maxH = Math.max(maxH, h);
            }
        } else if (dsk) {
            CPCDiscImage image = new CPCDiscImage(name, data);
            maxC = Math.max(0, (data[0x30] & 255) - 1);
            maxH = Math.max(0, (data[0x31] & 255) - 1);
            if (maxC >= 85 || maxH > 1) throw new IOException("DSK geometry");
            for (int c = 0; c <= maxC; c++)
                for (int h = 0; h <= maxH; h++) {
                    List<Sector> t = new ArrayList<Sector>();
                    for (int s = 0; s < image.getSectorCount(c, h); s++) {
                        int[] id = image.getSectorID(c, h, s);
                        t.add(
                                new Sector(
                                        id[0],
                                        id[1],
                                        id[2],
                                        id[3],
                                        1,
                                        image.readSector(c, h, id[0], id[1], id[2], id[3])));
                    }
                    temp[c][h] = t;
                    density[c][h] = t.size() == 10 && t.get(0).n == 1;
                }
        } else {
            int sectors, n;
            if (data.length == 102400) {
                sectors = 10;
                n = 1;
            } else if (data.length == 204800) {
                sectors = 5;
                n = 3;
            } else if (data.length == 163840) {
                sectors = 8;
                n = 2;
            } else if (data.length == 184320) {
                sectors = 9;
                n = 2;
            } else if (data.length == 92160) {
                sectors = 18;
                n = 0;
            } else throw new IOException("Use IMD, DSK, or a supported 40-track raw disk image");
            int size = 128 << n, p = 0;
            for (int c = 0; c < 40; c++) {
                temp[c][0] = new ArrayList<Sector>();
                density[c][0] = n == 1 || n == 0;
                for (int s = 1; s <= sectors; s++) {
                    temp[c][0].add(
                            new Sector(c, 0, s, n, 1, Arrays.copyOfRange(data, p, p + size)));
                    p += size;
                }
            }
        }
        cylinders = maxC + 1;
        heads = maxH + 1;
        tracks = (List<Sector>[][]) new List[cylinders][heads];
        fm = new boolean[cylinders][heads];
        for (int c = 0; c < cylinders; c++)
            for (int h = 0; h < heads; h++) {
                tracks[c][h] = temp[c][h] == null ? new ArrayList<Sector>() : temp[c][h];
                fm[c][h] = density[c][h];
            }
    }

    List<Sector> track(int c, int h) {
        return c >= 0 && c < cylinders && h >= 0 && h < heads
                ? tracks[c][h]
                : Collections.<Sector>emptyList();
    }

    Sector sector(int c, int h, int r) {
        for (Sector s : track(c, h)) if (s.r == r) return s;
        return null;
    }

    boolean isFM(int c, int h) {
        return c >= 0 && c < cylinders && h >= 0 && h < heads && fm[c][h];
    }

    public int getSectorCount(int c, int h) {
        return track(c, h).size();
    }

    public int[] getSectorID(int c, int h, int i) {
        List<Sector> t = track(c, h);
        if (i < 0 || i >= t.size()) return null;
        Sector s = t.get(i);
        return new int[] {s.c, s.h, s.r, s.n};
    }

    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        for (Sector s : track(cylinder, head))
            if (s.c == c && s.h == h && s.r == r && s.n == n && s.type != 0) return s.data.clone();
        return null;
    }

    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] bytes) {
        Sector s = sector(cylinder, head, r);
        if (s == null) return;
        if (!isWritable())
            throw new UncheckedIOException(new IOException("Disk is read-only: " + path));
        s.data = Arrays.copyOf(bytes, 128 << s.n);
        s.type = 1;
        writes++;
        persist();
    }

    public byte[] encodeIMD() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] hdr =
                "IMD 1.18: JEMU Osborne 1\r\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        o.write(hdr, 0, hdr.length);
        o.write(26);
        for (int c = 0; c < cylinders; c++)
            for (int h = 0; h < heads; h++) {
                List<Sector> t = track(c, h);
                if (t.isEmpty()) continue;
                o.write(fm[c][h] ? 2 : 5);
                o.write(c);
                o.write(h | 192);
                o.write(t.size());
                o.write(t.get(0).n);
                for (Sector s : t) o.write(s.r);
                for (Sector s : t) o.write(s.c);
                for (Sector s : t) o.write(s.h);
                for (Sector s : t) {
                    if (s.type == 0) {
                        o.write(0);
                        continue;
                    }
                    int base = (s.type - 1) / 2 * 2 + 1;
                    boolean same = true;
                    for (byte b : s.data)
                        if (b != s.data[0]) {
                            same = false;
                            break;
                        }
                    o.write(base + (same ? 1 : 0));
                    if (same) o.write(s.data[0]);
                    else o.write(s.data, 0, s.data.length);
                }
            }
        return o.toByteArray();
    }

    public boolean formatTrack(int c, int h, byte[] stream) {
        if (c < 0 || c >= cylinders || h < 0 || h >= heads) return false;
        List<Sector> result = new ArrayList<Sector>();
        int[] id = null;
        for (int p = 3; p < stream.length - 5; p++) {
            int mark = stream[p] & 255;
            boolean sync =
                    fm[c][h]
                            || ((stream[p - 1] & 255) == 0xf5
                                    && (stream[p - 2] & 255) == 0xf5
                                    && (stream[p - 3] & 255) == 0xf5);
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
                result.add(
                        new Sector(
                                id[0],
                                id[1],
                                id[2],
                                id[3],
                                1,
                                Arrays.copyOfRange(stream, p + 1, p + 1 + size)));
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
            pad(out, fm[c][h] ? 16 : 32, fm[c][h] ? 255 : 0x4e);
            pad(out, fm[c][h] ? 6 : 12, 0);
            ByteArrayOutputStream field = new ByteArrayOutputStream();
            if (!fm[c][h]) pad(field, 3, 0xa1);
            field.write(0xfe);
            for (int v : new int[] {s.c, s.h, s.r, s.n}) field.write(v);
            byte[] f = field.toByteArray();
            out.write(f, 0, f.length);
            int check = crc(f);
            out.write(check >> 8);
            out.write(check);
            pad(out, fm[c][h] ? 11 : 22, fm[c][h] ? 255 : 0x4e);
            pad(out, fm[c][h] ? 6 : 12, 0);
            field.reset();
            if (!fm[c][h]) pad(field, 3, 0xa1);
            field.write(0xfb);
            field.write(s.data, 0, s.data.length);
            f = field.toByteArray();
            out.write(f, 0, f.length);
            check = crc(f);
            out.write(check >> 8);
            out.write(check);
        }
        byte[] r = Arrays.copyOf(out.toByteArray(), (fm[c][h] ? 3120 : 6240));
        Arrays.fill(
                r,
                Math.min(out.size(), (fm[c][h] ? 3120 : 6240)),
                (fm[c][h] ? 3120 : 6240),
                (byte) 0x4e);
        return r;
    }

    public byte[] encodeDSK() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] header = new byte[256];
        byte[] sig =
                "EXTENDED CPC DSK File\r\nDisk-Info\r\n"
                        .getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        System.arraycopy(sig, 0, header, 0, sig.length);
        header[0x30] = (byte) cylinders;
        header[0x31] = (byte) heads;
        List<byte[]> blocks = new ArrayList<byte[]>();
        for (int c = 0; c < cylinders; c++)
            for (int h = 0; h < heads; h++) {
                List<Sector> t = track(c, h);
                int len = 256;
                for (Sector a : t) len += a.data.length;
                len = (len + 255) & ~255;
                byte[] b = new byte[len],
                        tag = "Track-Info\r\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                System.arraycopy(tag, 0, b, 0, tag.length);
                b[0x10] = (byte) c;
                b[0x11] = (byte) h;
                b[0x14] = (byte) (t.isEmpty() ? 1 : t.get(0).n);
                b[0x15] = (byte) t.size();
                b[0x16] = 0x4e;
                b[0x17] = (byte) 0xe5;
                int pos = 256, i = 0;
                for (Sector a : t) {
                    int q = 0x18 + 8 * i++;
                    b[q] = (byte) a.c;
                    b[q + 1] = (byte) a.h;
                    b[q + 2] = (byte) a.r;
                    b[q + 3] = (byte) a.n;
                    b[q + 6] = (byte) a.data.length;
                    b[q + 7] = (byte) (a.data.length >> 8);
                    System.arraycopy(a.data, 0, b, pos, a.data.length);
                    pos += a.data.length;
                }
                header[0x34 + c * heads + h] = (byte) (len >> 8);
                blocks.add(b);
            }
        o.write(header, 0, 256);
        for (byte[] b : blocks) o.write(b, 0, b.length);
        return o.toByteArray();
    }

    private byte[] encode() {
        if (imd) return encodeIMD();
        if (dsk) return encodeDSK();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (int c = 0; c < cylinders; c++)
            for (int h = 0; h < heads; h++)
                for (Sector s : track(c, h)) o.write(s.data, 0, s.data.length);
        return o.toByteArray();
    }

    private void persist() {
        try {
            Files.write(path, encode());
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot save " + path, e);
        }
    }

    public boolean isWritable() {
        try {
            return !Files.readAttributes(path, java.nio.file.attribute.DosFileAttributes.class)
                    .isReadOnly();
        } catch (IOException | UnsupportedOperationException ex) {
            return Files.isWritable(path);
        }
    }

    public long getWrites() {
        return writes;
    }
}
