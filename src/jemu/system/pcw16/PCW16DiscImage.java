/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Reads and represents the supported media image for Amstrad PCW16.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw16;

import jemu.core.device.storage.floppy.DiscImage;

/**
 * Raw PC-style 1.44 MB floppy image (80 cylinders, 2 heads, 18 sectors of 512 bytes) as used by the
 * PcW16's MS-DOS-geometry drive, in the sector order the uPD765A expects (head 0 sectors, then head
 * 1, per cylinder).
 */
public final class PCW16DiscImage extends DiscImage {
    public static final int CYLINDERS = 80;
    public static final int HEADS = 2;
    public static final int SECTORS = 18;
    public static final int SECTOR_SIZE = 512;
    public static final int IMAGE_SIZE = CYLINDERS * HEADS * SECTORS * SECTOR_SIZE;

    private final byte[] data;

    public PCW16DiscImage(String name, byte[] image) {
        super(name);
        data = new byte[IMAGE_SIZE];
        System.arraycopy(image, 0, data, 0, Math.min(image.length, IMAGE_SIZE));
    }

    @Override
    public int getSectorCount(int cylinder, int head) {
        return SECTORS;
    }

    @Override
    public int[] getSectorID(int cylinder, int head, int index) {
        return new int[] {cylinder, head, index + 1, 2};
    }

    private int offset(int c, int h, int r) {
        return ((c * HEADS + h) * SECTORS + (r - 1)) * SECTOR_SIZE;
    }

    @Override
    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        byte[] sector = new byte[SECTOR_SIZE];
        System.arraycopy(data, offset(c, h, r), sector, 0, SECTOR_SIZE);
        return sector;
    }

    @Override
    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] value) {
        System.arraycopy(value, 0, data, offset(c, h, r), Math.min(value.length, SECTOR_SIZE));
    }
}
