/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TI sector-dump images: side 0 ascending tracks, side 1 descending tracks.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ti99;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import jemu.core.device.storage.floppy.DiscImage;

/** TI sector-dump images: side 0 ascending tracks, side 1 descending tracks. */
final class TI99DiskImage extends DiscImage implements AutoCloseable {
    static void create(Path path, boolean doubleSided) throws IOException {
        int count = doubleSided ? 720 : 360;
        byte[] bytes = new byte[count * 256];
        java.util.Arrays.fill(bytes, 0, 10, (byte) ' ');
        byte[] name = "JEMU".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        System.arraycopy(name, 0, bytes, 0, name.length);
        bytes[10] = (byte) (count >>> 8);
        bytes[11] = (byte) count;
        bytes[12] = 9;
        bytes[13] = 'D';
        bytes[14] = 'S';
        bytes[15] = 'K';
        bytes[16] = ' ';
        bytes[17] = 40;
        bytes[18] = (byte) (doubleSided ? 2 : 1);
        bytes[19] = 1;
        bytes[0x38] = 3;
        for (int sector = count; sector < 1600; sector++)
            bytes[0x38 + (sector >>> 3)] |= 1 << (sector & 7);
        java.nio.file.Files.write(
                path,
                bytes,
                java.nio.file.StandardOpenOption.CREATE_NEW,
                java.nio.file.StandardOpenOption.WRITE);
    }

    final boolean readOnly;
    final int tracks, sides, sectors;
    private final RandomAccessFile file;

    TI99DiskImage(Path path, boolean readOnly) throws IOException {
        super(path.getFileName().toString());
        if (!java.nio.file.Files.isRegularFile(path))
            throw new IOException("Disk image does not exist: " + path);
        this.readOnly = readOnly;
        file = new RandomAccessFile(path.toFile(), readOnly ? "r" : "rw");
        try {
            byte[] header = new byte[256];
            file.readFully(header);
            if (header[13] != 'D' || header[14] != 'S' || header[15] != 'K')
                throw new IOException("Not a TI sector-dump DSK image");
            sectors = header[12] & 255;
            tracks = header[17] & 255;
            sides = header[18] & 255;
            if (sectors != 9
                    || (tracks != 40 && tracks != 80)
                    || sides < 1
                    || sides > 2
                    || file.length() != (long) sectors * tracks * sides * 256)
                throw new IOException(
                        "TI controller requires a 9-sector, 40/80-track single-density DSK image");
        } catch (IOException ex) {
            file.close();
            throw ex;
        }
    }

    private int offset(int c, int h, int r) {
        if (c < 0 || c >= tracks || h < 0 || h >= sides || r < 0 || r >= sectors) return -1;
        return ((h == 0 ? c : 2 * tracks - 1 - c) * sectors + r) * 256;
    }

    public int getSectorCount(int c, int h) {
        return offset(c, h, 0) < 0 ? 0 : sectors;
    }

    public int[] getSectorID(int c, int h, int i) {
        return offset(c, h, i) < 0 ? null : new int[] {c, h, i, 1};
    }

    public synchronized byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        int position = offset(cylinder, head, r);
        if (position < 0 || c != cylinder || n != 1) return null;
        try {
            byte[] data = new byte[256];
            file.seek(position);
            file.readFully(data);
            return data;
        } catch (IOException ex) {
            throw new java.io.UncheckedIOException(ex);
        }
    }

    public synchronized void writeSector(
            int cylinder, int head, int c, int h, int r, int n, byte[] data) {
        int position = offset(cylinder, head, r);
        if (readOnly || position < 0 || c != cylinder || n != 1 || data.length != 256)
            throw new IllegalArgumentException("Invalid or protected sector write");
        try {
            file.seek(position);
            file.write(data);
            file.getFD().sync();
        } catch (IOException ex) {
            throw new java.io.UncheckedIOException(ex);
        }
    }

    public synchronized void close() throws IOException {
        file.close();
    }
}
