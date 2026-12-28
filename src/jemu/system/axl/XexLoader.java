/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      XEX to ATR converter for Atari executable files.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// === FILE: jemu/system/axl/XEXLoader.java ===
package jemu.system.axl;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;

/**
 * XEX to ATR converter for Atari executable files. Converts .XEX files into bootable .ATR disk
 * images.
 */
public class XexLoader {
    static final int MAX_DISK_SIZE = 64 * 1024 * 256;
    static final byte[] XEX_BOOT_LOADER = {
        (byte) 0x00,
        (byte) 0x03,
        (byte) 0x00,
        (byte) 0x07,
        (byte) 0x07,
        (byte) 0x07,
        (byte) 0x60,
        (byte) 0xA9,
        (byte) 0x00,
        (byte) 0x8D,
        (byte) 0xE0,
        (byte) 0x02,
        (byte) 0x8D,
        (byte) 0xE1,
        (byte) 0x02,
        (byte) 0x8D,
        (byte) 0xE2,
        (byte) 0x02,
        (byte) 0x8D,
        (byte) 0xE3,
        (byte) 0x02,
        (byte) 0x85,
        (byte) 0x48,
        (byte) 0xA9,
        (byte) 0x04,
        (byte) 0x85,
        (byte) 0x49,
        (byte) 0xA9,
        (byte) 0x00,
        (byte) 0x85,
        (byte) 0x4A,
        (byte) 0x20,
        (byte) 0x7E,
        (byte) 0x07,
        (byte) 0xC9,
        (byte) 0xFF,
        (byte) 0xD0,
        (byte) 0x4F,
        (byte) 0x20,
        (byte) 0x7E,
        (byte) 0x07,
        (byte) 0xC9,
        (byte) 0xFF,
        (byte) 0xD0,
        (byte) 0x48,
        (byte) 0x20,
        (byte) 0x7E,
        (byte) 0x07,
        (byte) 0x85,
        (byte) 0x43,
        (byte) 0x20,
        (byte) 0x7E,
        (byte) 0x07,
        (byte) 0x85,
        (byte) 0x44,
        (byte) 0x20,
        (byte) 0x7E,
        (byte) 0x07,
        (byte) 0x85,
        (byte) 0x45,
        (byte) 0x20,
        (byte) 0x7E,
        (byte) 0x07,
        (byte) 0x85,
        (byte) 0x46,
        (byte) 0x20,
        (byte) 0x7E,
        (byte) 0x07,
        (byte) 0xA0,
        (byte) 0x00,
        (byte) 0x91,
        (byte) 0x43,
        (byte) 0xE6,
        (byte) 0x43,
        (byte) 0xD0,
        (byte) 0x02,
        (byte) 0xE6,
        (byte) 0x44,
        (byte) 0xA5,
        (byte) 0x44,
        (byte) 0xC5,
        (byte) 0x46,
        (byte) 0x90,
        (byte) 0xED,
        (byte) 0xD0,
        (byte) 0x06,
        (byte) 0xA5,
        (byte) 0x45,
        (byte) 0xC5,
        (byte) 0x43,
        (byte) 0xB0,
        (byte) 0xE5,
        (byte) 0xAD,
        (byte) 0xE3,
        (byte) 0x02,
        (byte) 0xF0,
        (byte) 0xBE,
        (byte) 0xA9,
        (byte) 0x07,
        (byte) 0x48,
        (byte) 0xA9,
        (byte) 0x69,
        (byte) 0x48,
        (byte) 0x6C,
        (byte) 0xE2,
        (byte) 0x02,
        (byte) 0xA9,
        (byte) 0x00,
        (byte) 0x8D,
        (byte) 0xE2,
        (byte) 0x02,
        (byte) 0x8D,
        (byte) 0xE3,
        (byte) 0x02,
        (byte) 0x4C,
        (byte) 0x1F,
        (byte) 0x07,
        (byte) 0xAD,
        (byte) 0xE1,
        (byte) 0x02,
        (byte) 0xF0,
        (byte) 0x03,
        (byte) 0x6C,
        (byte) 0xE0,
        (byte) 0x02,
        (byte) 0x60,
        (byte) 0xA5,
        (byte) 0x48,
        (byte) 0xD0,
        (byte) 0x03,
        (byte) 0x20,
        (byte) 0x8F,
        (byte) 0x07,
        (byte) 0xA6,
        (byte) 0x47,
        (byte) 0xBD,
        (byte) 0x00,
        (byte) 0x06,
        (byte) 0xE6,
        (byte) 0x47,
        (byte) 0xC6,
        (byte) 0x48,
        (byte) 0x60,
        (byte) 0xA9,
        (byte) 0x31,
        (byte) 0x8D,
        (byte) 0x00,
        (byte) 0x03,
        (byte) 0xA9,
        (byte) 0x01,
        (byte) 0x8D,
        (byte) 0x01,
        (byte) 0x03,
        (byte) 0xA9,
        (byte) 0x52,
        (byte) 0x8D,
        (byte) 0x02,
        (byte) 0x03,
        (byte) 0xA9,
        (byte) 0x40,
        (byte) 0x8D,
        (byte) 0x03,
        (byte) 0x03,
        (byte) 0xA9,
        (byte) 0x00,
        (byte) 0x8D,
        (byte) 0x04,
        (byte) 0x03,
        (byte) 0xA9,
        (byte) 0x06,
        (byte) 0x8D,
        (byte) 0x05,
        (byte) 0x03,
        (byte) 0xA9,
        (byte) 0x07,
        (byte) 0x8D,
        (byte) 0x06,
        (byte) 0x03,
        (byte) 0xA9,
        (byte) 0x80,
        (byte) 0x8D,
        (byte) 0x08,
        (byte) 0x03,
        (byte) 0xA9,
        (byte) 0x00,
        (byte) 0x8D,
        (byte) 0x09,
        (byte) 0x03,
        (byte) 0xA5,
        (byte) 0x49,
        (byte) 0x8D,
        (byte) 0x0A,
        (byte) 0x03,
        (byte) 0xA5,
        (byte) 0x4A,
        (byte) 0x8D,
        (byte) 0x0B,
        (byte) 0x03,
        (byte) 0x20,
        (byte) 0x59,
        (byte) 0xE4,
        (byte) 0xE6,
        (byte) 0x49,
        (byte) 0xD0,
        (byte) 0x02,
        (byte) 0xE6,
        (byte) 0x4A,
        (byte) 0xA9,
        (byte) 0x00,
        (byte) 0x85,
        (byte) 0x47,
        (byte) 0xA9,
        (byte) 0x80,
        (byte) 0x85,
        (byte) 0x48,
        (byte) 0x60
    };

    /** Liest ein unsigned Byte aus dem Array (0-255). */
    private static int byteToInt(byte b) {
        return b & 0xFF;
    }

    static void writeXexToAtr(byte[] xex, String file) {
        byte[] array = XexLoader.xexToAtr(xex);
        System.out.println("Got ATR disk with " + array.length + " bytes.");
        try {
            String outfile = file.replace(".xex", ".atr");
            outfile = outfile.replace(".XEX", ".atr");
            BufferedOutputStream bos =
                    new BufferedOutputStream(new FileOutputStream(new File(outfile)));
            bos.write(array);
            bos.close();
            System.out.println("Written as " + outfile);
        } catch (Exception ex) {
            ex.printStackTrace();
        }
    }

    static byte[] xexToAtr(byte[] xex) {
        int xexSize = xex.length;
        int normalizedSize = xexGetNormalizedSize(xex, xexSize);
        if (normalizedSize <= 0) {
            return null;
        }
        int dataSectors = (normalizedSize + 127) / 128;
        int totalDataBytes = 16 + 384 + dataSectors * 128;
        if (totalDataBytes > MAX_DISK_SIZE) {
            return null;
        }
        byte[] normalized = new byte[normalizedSize];
        if (!xexNormalize(xex, xexSize, normalized, normalizedSize)) {
            return null;
        }
        int paragraphs = (totalDataBytes - 16) / 16;
        byte[] disk = new byte[totalDataBytes];
        Arrays.fill(disk, (byte) 0);

        // ATR Header
        disk[0] = (byte) 0x96;
        disk[1] = (byte) 0x02;
        disk[2] = (byte) (paragraphs & 0xFF);
        disk[3] = (byte) ((paragraphs >> 8) & 0xFF);
        disk[4] = (byte) 128;
        disk[5] = (byte) 0;
        disk[6] = (byte) ((paragraphs >> 16) & 0xFF);
        disk[7] = (byte) ((paragraphs >> 24) & 0xFF);

        // Boot Loader kopieren
        System.arraycopy(XEX_BOOT_LOADER, 0, disk, 16, XEX_BOOT_LOADER.length);

        // Buffer-Adresse patchen
        int buf = 0x0600;
        disk[16 + 0x88] = (byte) (buf & 0xFF);
        disk[16 + 0x89] = (byte) ((buf >> 8) & 0xFF);
        disk[16 + 0xA4] = (byte) (buf & 0xFF);
        disk[16 + 0xA9] = (byte) ((buf >> 8) & 0xFF);

        // Normalisierte XEX-Daten kopieren
        System.arraycopy(normalized, 0, disk, 16 + 384, normalizedSize);
        return disk;
    }

    static int xexGetNormalizedSize(byte[] data, int size) {
        int out = 0, pos = 0;
        boolean found = false;
        while (pos < size) {
            while (pos + 1 < size
                    && byteToInt(data[pos]) == 0xFF
                    && byteToInt(data[pos + 1]) == 0xFF) {
                pos += 2;
            }
            if (pos >= size) {
                break;
            }
            if (pos + 3 >= size) {
                break;
            }
            int s = byteToInt(data[pos]) | (byteToInt(data[pos + 1]) << 8);
            int e = byteToInt(data[pos + 2]) | (byteToInt(data[pos + 3]) << 8);
            if (e < s) {
                return -1;
            }
            int ss = e - s + 1;
            pos += 4;
            if (pos + ss > size) {
                return -1;
            }
            out += 6 + ss;
            pos += ss;
            found = true;
        }
        return found ? out : -1;
    }

    static boolean xexNormalize(byte[] data, int size, byte[] out, int outSize) {
        int pos = 0, op = 0;
        while (pos < size) {
            while (pos + 1 < size
                    && byteToInt(data[pos]) == 0xFF
                    && byteToInt(data[pos + 1]) == 0xFF) {
                pos += 2;
            }
            if (pos >= size) {
                break;
            }
            if (pos + 3 >= size) {
                break;
            }
            byte sl = data[pos], sh = data[pos + 1], el = data[pos + 2], eh = data[pos + 3];
            int s = byteToInt(sl) | (byteToInt(sh) << 8);
            int e = byteToInt(el) | (byteToInt(eh) << 8);
            if (e < s) {
                return false;
            }
            int ss = e - s + 1;
            pos += 4;
            if (pos + ss > size || op + 6 + ss > outSize) {
                return false;
            }
            out[op++] = (byte) 0xFF;
            out[op++] = (byte) 0xFF;
            out[op++] = sl;
            out[op++] = sh;
            out[op++] = el;
            out[op++] = eh;
            System.arraycopy(data, pos, out, op, ss);
            op += ss;
            pos += ss;
        }
        return op == outSize;
    }
}
