/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Sector-level reader for headerless and JVC-headered CoCo disk images.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.coco;

import jemu.core.device.storage.floppy.DiscImage;

/** Sector-level reader for headerless and JVC-headered CoCo disk images. */
public class CocoDiscImage extends DiscImage {
    protected byte[] data;
    protected int dataOffset, tracks, sides, sectorsPerTrack, bytesPerSector;
    protected int firstSector, sectorStride;
    protected boolean sectorAttributes;

    public CocoDiscImage(String name, byte[] data) {
        super(name);
        if (data == null || data.length == 0)
            throw new IllegalArgumentException("Empty CoCo disk image");
        detectFormat(data);
    }

    /* JVC stores its optional header at the START.  Its length is the file
    size modulo 128; bytes after the first five are permitted padding. */
    protected void detectFormat(byte[] raw) {
        data = raw;
        int headerSize = raw.length & 127;
        dataOffset = headerSize;
        sectorsPerTrack = 18;
        sides = 1;
        bytesPerSector = 256;
        firstSector = 1;
        sectorAttributes = false;

        if (headerSize != 0) {
            sectorsPerTrack = raw[0] & 0xff;
            if (headerSize >= 2) sides = raw[1] & 0xff;
            if (headerSize >= 3) bytesPerSector = 128 << (raw[2] & 3);
            if (headerSize >= 4) firstSector = raw[3] & 0xff;
            if (headerSize >= 5) sectorAttributes = raw[4] != 0;
            if (sectorsPerTrack == 0 || sides < 1 || sides > 2)
                throw new IllegalArgumentException("Invalid JVC disk header");
        } else {
            detectHeaderlessOs9(raw);
        }

        sectorStride = bytesPerSector + (sectorAttributes ? 1 : 0);
        int bytesPerCylinder = sectorsPerTrack * sides * sectorStride;
        int payload = raw.length - dataOffset;
        tracks = payload / bytesPerCylinder;
        if ((payload % bytesPerCylinder) >= sectorStride) tracks++;
        if (tracks >= 88 && sides == 1) {
            sides = 2;
            bytesPerCylinder = sectorsPerTrack * sides * sectorStride;
            tracks = payload / bytesPerCylinder;
            if ((payload % bytesPerCylinder) >= sectorStride) tracks++;
        }
        if (tracks == 0) throw new IllegalArgumentException("Disk image has no sectors");
        System.out.println(
                "CoCo DSK: "
                        + name
                        + " -> "
                        + tracks
                        + "T "
                        + sides
                        + "S "
                        + sectorsPerTrack
                        + "SPT "
                        + bytesPerSector
                        + "BPS (header="
                        + headerSize
                        + ", first="
                        + firstSector
                        + ")");
    }

    protected void detectHeaderlessOs9(byte[] raw) {
        if (raw.length < 256) return;
        int total = ((raw[0] & 0xff) << 16) | ((raw[1] & 0xff) << 8) | (raw[2] & 0xff);
        int spt = ((raw[0x11] & 0xff) << 8) | (raw[0x12] & 0xff);
        int tks = raw[3] & 0xff;
        long declared = (long) total * 256L;
        if (spt > 0
                && spt <= 64
                && tks == spt
                && declared >= raw.length
                && declared <= raw.length + 65536L) {
            sectorsPerTrack = spt;
            sides = (raw[0x10] & 1) + 1;
        }
    }

    @Override
    public int getSectorCount(int c, int h) {
        return c >= 0 && c < tracks && h >= 0 && h < sides ? sectorsPerTrack : 0;
    }

    @Override
    public int[] getSectorID(int c, int h, int index) {
        return new int[] {c, h, firstSector + index, sizeCode()};
    }

    protected int sizeCode() {
        switch (bytesPerSector) {
            case 128:
                return 0;
            case 256:
                return 1;
            case 512:
                return 2;
            case 1024:
                return 3;
            default:
                return 1;
        }
    }

    protected int sectorOffset(int cylinder, int head, int c, int h, int r, int n) {
        if (cylinder < 0 || cylinder >= tracks || c != cylinder) return -1;
        if (head < 0 || head >= sides || h != head) return -1;
        int index = r - firstSector;
        if (index < 0 || index >= sectorsPerTrack || (n & 3) != sizeCode()) return -1;
        long linear = ((long) cylinder * sides + head) * sectorsPerTrack + index;
        long off = dataOffset + linear * sectorStride + (sectorAttributes ? 1 : 0);
        return off >= 0 && off + bytesPerSector <= data.length ? (int) off : -1;
    }

    @Override
    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        int off = sectorOffset(cylinder, head, c, h, r, n);
        if (off < 0) return null;
        byte[] result = new byte[bytesPerSector];
        System.arraycopy(data, off, result, 0, result.length);
        return result;
    }

    @Override
    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] src) {
        int off = sectorOffset(cylinder, head, c, h, r, n);
        if (off < 0 || src == null) return;
        System.arraycopy(src, 0, data, off, Math.min(src.length, bytesPerSector));
    }

    public byte[] getData() {
        return data;
    }

    public int getDataOffset() {
        return dataOffset;
    }

    public int getTracks() {
        return tracks;
    }

    public int getSides() {
        return sides;
    }

    public int getSectorsPerTrack() {
        return sectorsPerTrack;
    }

    public int getBytesPerSector() {
        return bytesPerSector;
    }

    public int getFirstSector() {
        return firstSector;
    }
}
