/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Raw 512-byte sector image used by EXDOS (normally 80x2x9, 720 KiB).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.enterprise;

import jemu.core.device.storage.floppy.DiscImage;

/** Raw 512-byte sector image used by EXDOS (normally 80x2x9, 720 KiB). */
public final class EnterpriseDiscImage extends DiscImage {
    private static final int SECTOR_SIZE = 512;
    private final byte[] data;
    private final int tracks;
    private final int sides;
    private final int sectorsPerTrack;

    public EnterpriseDiscImage(String name, byte[] image) {
        super(name);
        if (image == null || image.length < SECTOR_SIZE || (image.length % SECTOR_SIZE) != 0) {
            throw new IllegalArgumentException("Invalid Enterprise raw disk size");
        }
        data = image.clone();
        int totalSectors = data.length / SECTOR_SIZE;

        int bpbSides = word(0x1a);
        int bpbSectors = word(0x18);
        boolean validBpb =
                word(0x0b) == SECTOR_SIZE
                        && (bpbSides == 1 || bpbSides == 2)
                        && bpbSectors > 0
                        && totalSectors % (bpbSides * bpbSectors) == 0;
        if (validBpb) {
            sides = bpbSides;
            sectorsPerTrack = bpbSectors;
        } else {
            /* ep128emu defaults to two sides and nine sectors per track. */
            sectorsPerTrack = (totalSectors % 18 == 0) ? 9 : (totalSectors % 20 == 0) ? 10 : 9;
            sides = (totalSectors % (sectorsPerTrack * 2) == 0) ? 2 : 1;
        }
        tracks = totalSectors / (sides * sectorsPerTrack);
        if (tracks < 1 || tracks > 254 || tracks * sides * sectorsPerTrack != totalSectors) {
            throw new IllegalArgumentException(
                    "Cannot determine Enterprise disk geometry for " + data.length + " bytes");
        }
    }

    private int word(int offset) {
        if (offset + 1 >= data.length) return 0;
        return (data[offset] & 0xff) | ((data[offset + 1] & 0xff) << 8);
    }

    private boolean valid(int cylinder, int head) {
        return cylinder >= 0 && cylinder < tracks && head >= 0 && head < sides;
    }

    private int offset(int cylinder, int head, int sector) {
        return ((cylinder * sides + head) * sectorsPerTrack + sector - 1) * SECTOR_SIZE;
    }

    @Override
    public int getSectorCount(int cylinder, int head) {
        return valid(cylinder, head) ? sectorsPerTrack : 0;
    }

    @Override
    public int[] getSectorID(int cylinder, int head, int index) {
        if (!valid(cylinder, head) || index < 0 || index >= sectorsPerTrack) return null;
        return new int[] {cylinder, head, index + 1, 2};
    }

    @Override
    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        if (!valid(cylinder, head)
                || c != cylinder
                || h != head
                || r < 1
                || r > sectorsPerTrack
                || n != 2) return null;
        byte[] result = new byte[SECTOR_SIZE];
        System.arraycopy(data, offset(cylinder, head, r), result, 0, SECTOR_SIZE);
        return result;
    }

    @Override
    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] sectorData) {
        if (!valid(cylinder, head)
                || c != cylinder
                || h != head
                || r < 1
                || r > sectorsPerTrack
                || n != 2
                || sectorData == null) return;
        System.arraycopy(
                sectorData,
                0,
                data,
                offset(cylinder, head, r),
                Math.min(SECTOR_SIZE, sectorData.length));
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
}
