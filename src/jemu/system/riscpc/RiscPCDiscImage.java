/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Raw interleaved-cylinder ADFS/DOS images; writes stay in memory until explicitly
 *               exported.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.riscpc;

import java.util.Arrays;
import jemu.core.device.storage.floppy.DiscImage;

/** Raw interleaved-cylinder ADFS/DOS images; writes stay in memory until explicitly exported. */
public final class RiscPCDiscImage extends DiscImage {
    private final byte[] data;
    private final int cylinders, heads, sectors, size, base, n;

    public RiscPCDiscImage(String name, byte[] bytes) {
        super(name);
        // Some E-format dumps omit the last 5 KiB track side. Trust only the
        // matching on-disc record; keep the supplied file untouched.
        boolean shortE =
                bytes.length == 814080
                        && (bytes[4] & 255) == 10
                        && (bytes[5] & 255) == 5
                        && (bytes[6] & 255) == 2
                        && (bytes[20] & 255) == 0
                        && (bytes[21] & 255) == 0x80
                        && (bytes[22] & 255) == 0x0c
                        && bytes[23] == 0;
        data = shortE ? Arrays.copyOf(bytes, 819200) : bytes.clone();
        switch (data.length) {
            case 1638400:
                cylinders = 80;
                heads = 2;
                sectors = 10;
                size = 1024;
                base = 0;
                break;
            case 1474560:
                cylinders = 80;
                heads = 2;
                sectors = 18;
                size = 512;
                base = 1;
                break;
            case 819200:
                cylinders = 80;
                heads = 2;
                sectors = 5;
                size = 1024;
                base = 0;
                break;
            case 655360:
                cylinders = 80;
                heads = 2;
                sectors = 16;
                size = 256;
                base = 0;
                break;
            case 327680:
                cylinders = 80;
                heads = 1;
                sectors = 16;
                size = 256;
                base = 0;
                break;
            case 163840:
                cylinders = 40;
                heads = 1;
                sectors = 16;
                size = 256;
                base = 0;
                break;
            case 737280:
                cylinders = 80;
                heads = 2;
                sectors = 9;
                size = 512;
                base = 1;
                break;
            case 368640:
                cylinders = 40;
                heads = 2;
                sectors = 9;
                size = 512;
                base = 1;
                break;
            default:
                throw new IllegalArgumentException(
                        "Unsupported raw Archimedes floppy size: "
                                + bytes.length
                                + " (800 KB ADFS recommended)");
        }
        n = Integer.numberOfTrailingZeros(size) - 7;
    }

    int dataRate() {
        return data.length == 1638400 || data.length == 1474560 ? 0 : 2;
    }

    public int getSectorCount(int cylinder, int head) {
        return cylinder >= 0 && cylinder < cylinders && head >= 0 && head < heads ? sectors : 0;
    }

    public int[] getSectorID(int cylinder, int head, int index) {
        return index >= 0 && index < getSectorCount(cylinder, head)
                ? new int[] {cylinder, head, base + index, n}
                : null;
    }

    private int offset(int cylinder, int head, int c, int h, int r, int code) {
        if (c != cylinder
                || h != head
                || code != n
                || getSectorCount(cylinder, head) == 0
                || r < base
                || r >= base + sectors) return -1;
        return ((cylinder * heads + head) * sectors + r - base) * size;
    }

    public byte[] readSector(int cylinder, int head, int c, int h, int r, int code) {
        int at = offset(cylinder, head, c, h, r, code);
        return at < 0 ? null : Arrays.copyOfRange(data, at, at + size);
    }

    public void writeSector(int cylinder, int head, int c, int h, int r, int code, byte[] bytes) {
        int at = offset(cylinder, head, c, h, r, code);
        if (at < 0 || bytes.length != size)
            throw new IllegalArgumentException("Floppy sector geometry mismatch");
        System.arraycopy(bytes, 0, data, at, size);
    }

    public byte[] export() {
        return data.clone();
    }
}
