/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Sam File Disk hardware component for SAM Coupe.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.samcoupe;

import jemu.core.device.storage.floppy.DiscImage;

/**
 * SAM file disk (.sbt), 1:1 port of SimCoupe Base/Disk.cpp FileDisk: a single CODE file presented
 * as an MGT disk whose directory entry is named "autoExec", so a resident DOS (or the ROM's
 * auto-run path) executes it. Used to boot the bundled SAMDOS2 onto machines whose inserted disk
 * carries no boot block of its own.
 */
public final class SamFileDisk extends DiscImage {

    private static final int CYLS = 80, HEADS = 2, SECTORS = 10;
    private static final int SECTOR_SIZE = 512;
    private static final int DIR_TRACKS = 4;
    private static final int HEADER_SIZE = 9;

    private final byte[] data; /* 9-byte header + file content */

    public SamFileDisk(String name, byte[] file) {
        super(name);
        data = new byte[HEADER_SIZE + file.length];
        int size = file.length;
        data[0] = 19; /* CODE */
        data[1] = (byte) (size & 0xff);
        data[2] = (byte) ((size >> 8) & 0x3f);
        data[3] = 0;
        data[4] = (byte) 0x80; /* start 0x8000 */
        data[5] = (byte) 0xff;
        data[6] = (byte) 0xff;
        data[7] = (byte) ((size >> 14) & 0x1f);
        data[8] = 1;
        System.arraycopy(file, 0, data, HEADER_SIZE, size);
    }

    public int getSectorCount(int cylinder, int head) {
        return SECTORS;
    }

    public int[] getSectorID(int cylinder, int head, int index) {
        return new int[] {cylinder, head, index + 1, 2};
    }

    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        if (c < 0 || c >= CYLS || h < 0 || h >= HEADS) {
            return null;
        }
        int index = r - 1;
        if (index < 0 || index >= SECTORS) {
            return null;
        }
        byte[] out = new byte[SECTOR_SIZE];
        if (c == 0 && h == 0 && index == 0) {
            out[0] = data[0];
            byte[] fn = "autoExec  ".getBytes();
            System.arraycopy(fn, 0, out, 1, 10);
            int numSectors = (data.length + SECTOR_SIZE - 3) / (SECTOR_SIZE - 2);
            out[11] = (byte) (numSectors >> 8);
            out[12] = (byte) (numSectors & 0xff);
            out[13] = DIR_TRACKS;
            out[14] = 1;
            for (int i = 0; i < numSectors / 8; i++) {
                out[15 + i] = (byte) 0xff;
            }
            if ((numSectors & 7) != 0) {
                out[15 + numSectors / 8] = (byte) ((1 << (numSectors & 7)) - 1);
            }
            out[236] = data[8];
            out[237] = data[3];
            out[238] = data[4];
            out[239] = data[7];
            out[240] = data[1];
            out[241] = data[2];
            out[242] = 2; /* auto-execute, normal paging */
            out[243] = data[3];
            out[244] = data[4];
        } else if (c >= DIR_TRACKS) {
            int offset =
                    (h * CYLS + c - DIR_TRACKS) * (SECTORS * (SECTOR_SIZE - 2))
                            + index * (SECTOR_SIZE - 2);
            int len = Math.min(SECTOR_SIZE - 2, data.length - offset);
            if (len > 0) {
                System.arraycopy(data, offset, out, 0, len);
            }
            if (offset + SECTOR_SIZE < data.length) {
                int nextSector = 1 + (index + 1) % SECTORS;
                int nextCyl = ((nextSector == 1) ? c + 1 : c) % CYLS;
                int nextHead = ((nextCyl == 0) ? h + 1 : h) % HEADS;
                out[510] = (byte) (nextCyl + (nextHead != 0 ? 0x80 : 0));
                out[511] = (byte) nextSector;
            }
        }
        return out;
    }

    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] sectorData) {
        /* read-only synthetic disk */
    }

    public int getTracks() {
        return CYLS;
    }

    public int getSides() {
        return HEADS;
    }

    public int getSectorsPerTrack() {
        return SECTORS;
    }
}
