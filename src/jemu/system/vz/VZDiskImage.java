/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      VZ Disk Image - holds the raw DSK file data.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.vz;

import jemu.core.device.storage.floppy.DiscImage;

/**
 * VZ Disk Image - holds the raw DSK file data.
 *
 * <p>The DSK format stores 40 tracks × 16 sectors × 154 bytes = 98560 bytes. Some images have
 * padding between tracks.
 *
 * <p>The FM encoding into the bitstream is handled by VZFloppyController.
 */
public class VZDiskImage extends DiscImage {

    public static final int TRACK_COUNT = 40;
    public static final int SECTOR_COUNT = 16;

    public static final int SECTOR_SIZE = 154;
    public static final int TRACK_SIZE_NO_PAD = SECTOR_COUNT * SECTOR_SIZE; // 2464

    public static final int SIZE_TYPE1 = 98560;

    private byte[] data;
    private boolean writeProtected;

    public VZDiskImage(String name, byte[] rawData) {
        super(name != null ? name : "disk.dsk");
        this.data = rawData != null ? rawData : new byte[0];
        this.writeProtected = false;
        System.out.println(
                "VZDiskImage: Loaded '" + getName() + "', size=" + data.length + " bytes");
    }

    public boolean isValid() {
        return data.length >= TRACK_SIZE_NO_PAD;
    }

    public boolean isWriteProtected() {
        return writeProtected;
    }

    public void setWriteProtected(boolean writeProtected) {
        this.writeProtected = writeProtected;
    }

    public byte[] getRawData() {
        return data;
    }

    public void setRawData(byte[] newData) {
        if (newData != null) {
            this.data = newData;
        }
    }

    @Override
    public int getSectorCount(int cylinder, int head) {
        if (head != 0 || cylinder < 0 || cylinder >= TRACK_COUNT) {
            return 0;
        }
        return SECTOR_COUNT;
    }

    @Override
    public int[] getSectorID(int cylinder, int head, int index) {
        if (head != 0 || index < 0 || index >= SECTOR_COUNT) {
            return null;
        }
        return new int[] {cylinder, 0, index, 0};
    }

    @Override
    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        return null;
    }

    @Override
    public void writeSector(
            int cylinder, int head, int c, int h, int r, int n, byte[] sectorData) {}
}
