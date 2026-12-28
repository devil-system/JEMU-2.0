/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      NC200 720K raw sector image, 80 cylinders, two heads, nine 512-byte sectors.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nc;

import jemu.core.device.storage.floppy.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
/** NC200 720K raw sector image, 80 cylinders, two heads, nine 512-byte sectors. */
final class NCDisk extends DiscImage {
    final byte[] bytes;
    final Path path;
    final boolean writable;

    NCDisk(String name, byte[] data) throws IOException {
        super(name);
        if (data.length != 737280)
            throw new IOException("NC200 floppy image must be 720 KB (737280 bytes)");
        bytes = data.clone();
        path = Paths.get(name);
        writable = Files.isWritable(path);
    }

    public int getSectorCount(int c, int h) {
        return c >= 0 && c < 80 && h >= 0 && h < 2 ? 9 : 0;
    }

    public int[] getSectorID(int c, int h, int index) {
        return index >= 0 && index < getSectorCount(c, h) ? new int[] {c, h, index + 1, 2} : null;
    }

    int offset(int cylinder, int head, int c, int h, int r, int n) {
        return c == cylinder && h == head && getSectorCount(c, h) > 0 && r >= 1 && r <= 9 && n == 2
                ? ((c * 2 + h) * 9 + r - 1) * 512
                : -1;
    }

    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        int p = offset(cylinder, head, c, h, r, n);
        return p < 0 ? null : Arrays.copyOfRange(bytes, p, p + 512);
    }

    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] data) {
        int p = offset(cylinder, head, c, h, r, n);
        if (p < 0 || !writable || data.length != 512) return;
        System.arraycopy(data, 0, bytes, p, 512);
        try {
            Files.write(path, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
