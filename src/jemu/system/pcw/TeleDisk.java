/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Strict, read-only TD0 import to an in-memory Extended DSK.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw;

import java.io.*;
import java.util.*;

/**
 * Strict, read-only TD0 import to an in-memory Extended DSK. Format reference: LibDsk drvtele.c and
 * the TeleDisk format notes. Originals are never rewritten; advanced compression uses TeleDiskLzh.
 */
final class TeleDisk {
    static boolean matches(byte[] b) {
        return b.length >= 12 && ((b[0] == 'T' && b[1] == 'D') || (b[0] == 't' && b[1] == 'd'));
    }

    static byte[] decode(byte[] file) throws IOException {
        if (!matches(file)) throw new IOException("Invalid TD0 header");
        if (file[2] != 0) throw new IOException("Multi-volume TD0 is not supported");
        if (crc(file, 0, 10) != word(file, 10)) throw new IOException("TD0 header CRC mismatch");
        InputStream in = new ByteArrayInputStream(file, 12, file.length - 12);
        if (file[0] == 't') {
            if ((file[4] & 255) < 20)
                throw new IOException("Old TD0 advanced compression is not supported");
            in = new TeleDiskLzh(in);
        }
        if ((file[7] & 128) != 0) {
            byte[] comment = bytes(in, 10);
            bytes(in, word(comment, 2));
        }
        byte[][] tracks = new byte[160][];
        int cylinders = 0, heads = 1, total = 256;
        while (true) {
            int sectors = one(in);
            if (sectors == 255) break;
            byte[] rest = bytes(in, 3);
            int cylinder = rest[0] & 255, head = rest[1] & 127;
            if (cylinder >= 80 || head > 1 || sectors > 29)
                throw new IOException("TD0 geometry exceeds PCW drive limits");
            byte[] th = {(byte) sectors, rest[0], rest[1]};
            if ((crc(th, 0, 3) & 255) != (rest[2] & 255))
                throw new IOException("TD0 track CRC mismatch");
            byte[] header = new byte[256];
            putText(header, "Track-Info\r\n");
            header[16] = (byte) cylinder;
            header[17] = (byte) head;
            header[20] = 2;
            header[21] = (byte) sectors;
            header[22] = 0x2a;
            header[23] = (byte) 0xe5;
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            for (int s = 0; s < sectors; s++) {
                byte[] sh = bytes(in, 6);
                int n = sh[3] & 255, flags = sh[4] & 255;
                if (n > 6) throw new IOException("Unsupported TD0 sector size");
                byte[] data = new byte[128 << n];
                if ((flags & 0x30) != 0) Arrays.fill(data, (byte) 0xf6);
                else {
                    int packedSize = one(in) | one(in) << 8;
                    byte[] packed = bytes(in, packedSize);
                    unpack(packed, data);
                    if ((crc(data, 0, data.length) & 255) != (sh[5] & 255))
                        throw new IOException(
                                "TD0 sector CRC mismatch at "
                                        + cylinder
                                        + "/"
                                        + head
                                        + "/"
                                        + (sh[2] & 255));
                }
                int id = 24 + s * 8;
                System.arraycopy(sh, 0, header, id, 4);
                if ((flags & 2) != 0) header[id + 5] |= 0x20;
                if ((flags & 4) != 0) header[id + 5] |= 0x40;
                if ((flags & 0x20) != 0) header[id + 4] |= 4;
                header[id + 6] = (byte) data.length;
                header[id + 7] = (byte) (data.length >>> 8);
                body.write(data);
            }
            int length = (256 + body.size() + 255) & ~255;
            if (length > 65280 || tracks[cylinder * 2 + head] != null)
                throw new IOException("Invalid or duplicate TD0 track");
            byte[] track = Arrays.copyOf(header, length);
            System.arraycopy(body.toByteArray(), 0, track, 256, body.size());
            tracks[cylinder * 2 + head] = track;
            cylinders = Math.max(cylinders, cylinder + 1);
            heads = Math.max(heads, head + 1);
            total += length;
        }
        if (cylinders == 0) throw new IOException("TD0 contains no tracks");
        byte[] result = new byte[total];
        putText(result, "EXTENDED CPC DSK File\r\nDisk-Info\r\n");
        result[48] = (byte) cylinders;
        result[49] = (byte) heads;
        int pos = 256;
        for (int c = 0; c < cylinders; c++)
            for (int h = 0; h < heads; h++) {
                byte[] track = tracks[c * 2 + h];
                if (track == null) continue;
                result[52 + c * heads + h] = (byte) (track.length >>> 8);
                System.arraycopy(track, 0, result, pos, track.length);
                pos += track.length;
            }
        return result;
    }

    private static void unpack(byte[] source, byte[] dest) throws IOException {
        ByteArrayInputStream in = new ByteArrayInputStream(source);
        int mode = one(in), pos = 0;
        if (mode == 0) {
            byte[] data = bytes(in, dest.length);
            System.arraycopy(data, 0, dest, 0, dest.length);
            pos = dest.length;
        } else if (mode == 1) {
            int repeats = one(in) | one(in) << 8;
            byte[] pattern = bytes(in, 2);
            if (repeats * 2 != dest.length) throw new IOException("Invalid TD0 word run");
            while (pos < dest.length) {
                dest[pos] = pattern[pos & 1];
                pos++;
            }
        } else if (mode == 2) {
            while (pos < dest.length) {
                int power = one(in), repeats = one(in);
                if (power > 8 || repeats == 0) throw new IOException("Invalid TD0 run");
                int length = power == 0 ? repeats : 1 << power;
                int count = power == 0 ? 1 : repeats;
                if (length * count > dest.length - pos)
                    throw new IOException("TD0 run exceeds sector");
                byte[] pattern = bytes(in, length);
                for (int r = 0; r < count; r++) {
                    System.arraycopy(pattern, 0, dest, pos, length);
                    pos += length;
                }
            }
        } else throw new IOException("Unknown TD0 sector compression " + mode);
        if (pos != dest.length || in.available() != 0)
            throw new IOException("Invalid TD0 sector length");
    }

    static int crc(byte[] b, int pos, int length) {
        int crc = 0;
        for (int end = pos + length; pos < end; pos++) {
            crc ^= (b[pos] & 255) << 8;
            for (int i = 0; i < 8; i++)
                crc = ((crc << 1) ^ ((crc & 0x8000) != 0 ? 0xa097 : 0)) & 65535;
        }
        return crc;
    }

    private static int word(byte[] b, int p) {
        return (b[p] & 255) | (b[p + 1] & 255) << 8;
    }

    private static int one(InputStream in) throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException("Truncated TD0 image");
        return b;
    }

    private static byte[] bytes(InputStream in, int n) throws IOException {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) b[i] = (byte) one(in);
        return b;
    }

    private static void putText(byte[] b, String s) throws IOException {
        byte[] text = s.getBytes("US-ASCII");
        System.arraycopy(text, 0, b, 0, text.length);
    }
}
