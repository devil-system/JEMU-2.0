/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Reads and represents the supported media image for SAM Coupe.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.samcoupe;

import jemu.core.device.storage.floppy.DiscImage;

/**
 * Raw SAM disk image (MGT/SAMDOS layout, as in SimCoupe Disk.cpp MGTDisk): 80 cylinders, 2 heads,
 * 10 sectors of 512 bytes per track for .mgt/.sdf (800K) or 9 sectors for the DOS variant (720K),
 * stored linearly as (cyl*2+head)*sectors + index. Plain .sbt boot images use 10 sectors.
 */
public final class SamDiskImage extends DiscImage {

    static final int CYLS = 80;
    static final int HEADS = 2;
    static final int SECTOR_SIZE = 512;

    private final byte[] data;
    private final int sectors;

    public SamDiskImage(String name, byte[] image) {
        super(name);
        /* Standard MGT/SAMDOS images are 80 cyls x 2 heads with 10 sectors
         * (800K) or 9 for the CP/M variant (720K); extended formats such as
         * the 12-sector 960K dumps also circulate, and 40-track/1-side
         * images alias into the same linear layout.  Accept any size that
         * divides evenly into 80x2 tracks with a sane sector count. */
        int trackBytes = CYLS * HEADS * SECTOR_SIZE;
        if (image.length == 0 || image.length % trackBytes != 0) {
            throw new IllegalArgumentException(
                    "Not a SAM disk image (" + image.length + " bytes): " + name);
        }
        int s = image.length / trackBytes;
        if (s < 1 || s > 16) {
            throw new IllegalArgumentException(
                    "Not a SAM disk image (" + image.length + " bytes): " + name);
        }
        this.sectors = s;
        this.data = image;
    }

    public int getSectorCount(int cylinder, int head) {
        return sectors;
    }

    public int[] getSectorID(int cylinder, int head, int index) {
        return new int[] {cylinder, head, index + 1, 2};
    }

    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        int index = r - 1;
        if (c < 0 || c >= CYLS || h < 0 || h >= HEADS || index < 0 || index >= sectors) {
            return null;
        }
        int off = ((c * HEADS + h) * sectors + index) * SECTOR_SIZE;
        byte[] out = new byte[SECTOR_SIZE];
        System.arraycopy(data, off, out, 0, SECTOR_SIZE);
        return out;
    }

    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] sectorData) {
        int index = r - 1;
        if (c < 0 || c >= CYLS || h < 0 || h >= HEADS || index < 0 || index >= sectors) {
            return;
        }
        int off = ((c * HEADS + h) * sectors + index) * SECTOR_SIZE;
        System.arraycopy(sectorData, 0, data, off, Math.min(SECTOR_SIZE, sectorData.length));
    }

    public int getTracks() {
        return CYLS;
    }

    public int getSides() {
        return HEADS;
    }

    public int getSectorsPerTrack() {
        return sectors;
    }
}
