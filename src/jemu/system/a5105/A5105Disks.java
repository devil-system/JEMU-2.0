/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Lossless sector conversion to JEMU's existing extended-DSK controller path.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a5105;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
/** Lossless sector conversion to JEMU's existing extended-DSK controller path. */
final class A5105Disks {
    static byte[] decode(String name, byte[] input) throws IOException {
        byte[] b = input;
        if (b.length >= 2 && (b[0] & 255) == 31 && (b[1] & 255) == 139) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(b))) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) >= 0) o.write(buf, 0, n);
            }
            b = o.toByteArray();
        }
        String magic = b.length >= 8 ? new String(b, 0, 8, "US-ASCII") : "";
        if (magic.equals("EXTENDED") || magic.equals("MV - CPC")) return b;
        ArrayList<byte[]> records = new ArrayList<byte[]>();
        ArrayList<int[]> ids = new ArrayList<int[]>();
        int cylinders = 0, heads = 0;
        if (b.length == 819200 || b.length == 737280) {
            int size = b.length == 819200 ? 1024 : 512,
                    sectors = b.length == 819200 ? 5 : 9,
                    n = size == 1024 ? 3 : 2;
            for (int c = 0, off = 0; c < 80; c++)
                for (int h = 0; h < 2; h++)
                    for (int r = 1; r <= sectors; r++, off += size) {
                        records.add(Arrays.copyOfRange(b, off, off + size));
                        ids.add(new int[] {c, h, c, h, r, n});
                    }
            cylinders = 80;
            heads = 2;
        } else {
            int off = 0;
            while (off < b.length) {
                if (off + 8 > b.length) throw new IOException("Truncated AnaDisk header");
                int[] id = new int[6];
                for (int i = 0; i < 6; i++) id[i] = b[off + i] & 255;
                int len = (b[off + 6] & 255) | ((b[off + 7] & 255) << 8);
                off += 8;
                if (id[0] >= 80
                        || id[1] >= 2
                        || id[5] > 6
                        || len != (128 << id[5])
                        || off + len > b.length)
                    throw new IOException("Unsupported A5105 disk geometry");
                ids.add(id);
                records.add(Arrays.copyOfRange(b, off, off + len));
                off += len;
                cylinders = Math.max(cylinders, id[0] + 1);
                heads = Math.max(heads, id[1] + 1);
            }
        }
        if (cylinders == 0 || heads == 0) throw new IOException("No sectors in A5105 disk");
        byte[] header = new byte[256];
        put(header, 0, "EXTENDED CPC DSK File\r\nDisk-Info\r\n");
        put(header, 0x22, "JEMU A5105");
        header[0x30] = (byte) cylinders;
        header[0x31] = (byte) heads;
        ByteArrayOutputStream tracks = new ByteArrayOutputStream();
        for (int c = 0; c < cylinders; c++)
            for (int h = 0; h < heads; h++) {
                ArrayList<Integer> list = new ArrayList<Integer>();
                int length = 256;
                for (int i = 0; i < ids.size(); i++)
                    if (ids.get(i)[0] == c && ids.get(i)[1] == h) {
                        list.add(i);
                        length += records.get(i).length;
                    }
                if (list.size() > 29) throw new IOException("Too many sectors per track");
                int padded = (length + 255) & ~255;
                header[0x34 + c * heads + h] = (byte) (padded / 256);
                byte[] track = new byte[padded];
                put(track, 0, "Track-Info\r\n");
                track[0x10] = (byte) c;
                track[0x11] = (byte) h;
                track[0x14] = (byte) (list.isEmpty() ? 3 : ids.get(list.get(0))[5]);
                track[0x15] = (byte) list.size();
                track[0x16] = 0x1b;
                track[0x17] = (byte) 0xe5;
                int pos = 256, n = 0;
                for (int i : list) {
                    int[] id = ids.get(i);
                    byte[] data = records.get(i);
                    int at = 0x18 + n++ * 8;
                    for (int j = 0; j < 4; j++) track[at + j] = (byte) id[j + 2];
                    track[at + 6] = (byte) data.length;
                    track[at + 7] = (byte) (data.length >> 8);
                    System.arraycopy(data, 0, track, pos, data.length);
                    pos += data.length;
                }
                tracks.write(track);
            }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(header);
        tracks.writeTo(out);
        return out.toByteArray();
    }

    private static void put(byte[] b, int at, String s) throws UnsupportedEncodingException {
        byte[] v = s.getBytes("US-ASCII");
        System.arraycopy(v, 0, b, at, v.length);
    }
}
