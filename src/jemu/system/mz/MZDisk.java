/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Raw Sharp sector images.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.mz;

import jemu.core.device.storage.floppy.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
/** Raw Sharp sector images. Nonstandard/encoded formats are rejected. */
public final class MZDisk extends DiscImage {
    final byte[] bytes;
    final int tracks, heads, sectors, size, n;
    private final Path file;

    public MZDisk(String name, byte[] image) throws IOException {
        super(name);
        int t = 0, h = 2, s = 16, z = 256;
        int[][] geometries = {
            {40, 2, 16, 256},
            {80, 2, 16, 256},
            {80, 2, 9, 512},
            {40, 2, 9, 512},
            {80, 2, 10, 512},
            {40, 1, 16, 256},
            {80, 1, 16, 256}
        };
        for (int[] g : geometries)
            if (g[0] * g[1] * g[2] * g[3] == image.length) {
                t = g[0];
                h = g[1];
                s = g[2];
                z = g[3];
                break;
            }
        if (t == 0) throw new IOException("Unsupported raw MZ disk size: " + image.length);
        tracks = t;
        heads = h;
        sectors = s;
        size = z;
        n = size == 256 ? 1 : 2;
        bytes = image.clone();
        file = Paths.get(name);
    }

    public int getSectorCount(int c, int h) {
        return c >= 0 && c < tracks && h >= 0 && h < heads ? sectors : 0;
    }

    public int[] getSectorID(int c, int h, int index) {
        return index >= 0 && index < getSectorCount(c, h) ? new int[] {c, h, index + 1, n} : null;
    }

    private int offset(int cylinder, int head, int c, int h, int r, int n) {
        return getSectorCount(cylinder, head) > 0
                        && c == cylinder
                        && h == head
                        && r >= 1
                        && r <= sectors
                        && n == this.n
                ? ((cylinder * heads + head) * sectors + r - 1) * size
                : -1;
    }

    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        int p = offset(cylinder, head, c, h, r, n);
        return p < 0 ? null : Arrays.copyOfRange(bytes, p, p + size);
    }

    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] data) {
        int p = offset(cylinder, head, c, h, r, n);
        if (p < 0 || data.length != size) return;
        System.arraycopy(data, 0, bytes, p, size);
        try {
            Files.write(file, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
