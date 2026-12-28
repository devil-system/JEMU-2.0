/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MSX disk image format handler.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx;

import jemu.core.device.storage.floppy.*;

/** MSX disk image format handler. Supports standard MSX disk formats. */
public class MSXDiscImage extends DiscImage {

    protected byte[] data;
    protected int tracks;
    protected int sides;
    protected int sectorsPerTrack;
    protected int bytesPerSector;
    protected int trackSize;

    public MSXDiscImage(String name, byte[] data) {
        super(name);
        this.data = data;
        detectFormat(data);
    }

    protected void detectFormat(byte[] data) {
        bytesPerSector = 512;
        sectorsPerTrack = 9;
        int size = data.length;

        // Try to read media descriptor from boot sector (offset 21)
        int mediaDesc = (size > 21) ? (data[21] & 0xFF) : 0;

        // Also check if it looks like a valid boot sector
        boolean validBoot =
                (size >= 512)
                        && (data[0] == (byte) 0xEB
                                || data[0] == (byte) 0xE9
                                || (data[0] == (byte) 0x00 && mediaDesc >= 0xF8));

        if (validBoot && mediaDesc >= 0xF8) {
            // Read geometry from BPB (BIOS Parameter Block)
            int bpbBytesPerSector =
                    (size >= 12) ? ((data[11] & 0xFF) | ((data[12] & 0xFF) << 8)) : 512;
            int bpbSectorsPerTrack =
                    (size >= 25) ? ((data[24] & 0xFF) | ((data[25] & 0xFF) << 8)) : 0;
            int bpbHeads = (size >= 27) ? ((data[26] & 0xFF) | ((data[27] & 0xFF) << 8)) : 0;
            int bpbTotalSectors = (size >= 20) ? ((data[19] & 0xFF) | ((data[20] & 0xFF) << 8)) : 0;

            if (bpbBytesPerSector == 512
                    && bpbSectorsPerTrack > 0
                    && bpbSectorsPerTrack <= 18
                    && bpbHeads > 0
                    && bpbHeads <= 2) {
                // Use BPB geometry
                bytesPerSector = bpbBytesPerSector;
                sectorsPerTrack = bpbSectorsPerTrack;
                sides = bpbHeads;
                if (bpbTotalSectors > 0) {
                    tracks = bpbTotalSectors / (sectorsPerTrack * sides);
                } else {
                    tracks = size / (sectorsPerTrack * sides * bytesPerSector);
                }

                System.out.println(
                        "Disk BPB: "
                                + tracks
                                + "T "
                                + sides
                                + "S "
                                + sectorsPerTrack
                                + "SPT media=0x"
                                + Integer.toHexString(mediaDesc)
                                + " totalSectors="
                                + bpbTotalSectors);
            } else {
                // BPB looks invalid, use media descriptor
                applyMediaDescriptor(mediaDesc);
                verifyGeometry(size);
            }
        } else {
            // No valid boot sector, detect by size
            detectBySize(size);
        }

        trackSize = sectorsPerTrack * bytesPerSector;

        // Final validation
        int expectedSize = tracks * sides * sectorsPerTrack * bytesPerSector;
        if (expectedSize != size && expectedSize > 0) {
            System.out.println(
                    "Disk size mismatch: expected "
                            + expectedSize
                            + " got "
                            + size
                            + ", adjusting tracks");
            tracks = size / (sides * sectorsPerTrack * bytesPerSector);
            if (tracks <= 0) tracks = 1;
        }

        System.out.println(
                "Disk format: "
                        + tracks
                        + " tracks, "
                        + sides
                        + " sides, "
                        + sectorsPerTrack
                        + " sectors/track"
                        + " ("
                        + (tracks * sides * sectorsPerTrack * bytesPerSector / 1024)
                        + "KB)");
    }

    protected void applyMediaDescriptor(int mediaDesc) {
        switch (mediaDesc) {
            case 0xF8:
                tracks = 80;
                sides = 1;
                sectorsPerTrack = 9;
                break;
            case 0xF9:
                tracks = 80;
                sides = 2;
                sectorsPerTrack = 9;
                break;
            case 0xFA:
                tracks = 80;
                sides = 1;
                sectorsPerTrack = 8;
                break;
            case 0xFB:
                tracks = 80;
                sides = 2;
                sectorsPerTrack = 8;
                break;
            case 0xFC:
                tracks = 40;
                sides = 1;
                sectorsPerTrack = 9;
                break;
            case 0xFD:
                tracks = 40;
                sides = 2;
                sectorsPerTrack = 9;
                break;
            case 0xFE:
                tracks = 40;
                sides = 1;
                sectorsPerTrack = 8;
                break;
            case 0xFF:
                tracks = 40;
                sides = 2;
                sectorsPerTrack = 8;
                break;
            default:
                tracks = 80;
                sides = 2;
                sectorsPerTrack = 9;
                break;
        }
    }

    protected void verifyGeometry(int size) {
        int expectedSize = tracks * sides * sectorsPerTrack * bytesPerSector;
        if (Math.abs(expectedSize - size) > bytesPerSector) {
            detectBySize(size);
        }
    }

    protected void detectBySize(int size) {
        switch (size) {
            case 737280:
                tracks = 80;
                sides = 2;
                sectorsPerTrack = 9;
                break;
            case 368640:
                tracks = 80;
                sides = 1;
                sectorsPerTrack = 9;
                break;
            case 655360:
                tracks = 80;
                sides = 2;
                sectorsPerTrack = 8;
                break;
            case 327680:
                tracks = 80;
                sides = 1;
                sectorsPerTrack = 8;
                break;
            case 360448:
                tracks = 80;
                sides = 2;
                sectorsPerTrack = 9;
                break; // 360KB variant
            case 184320:
                tracks = 40;
                sides = 1;
                sectorsPerTrack = 9;
                break;
            case 163840:
                tracks = 40;
                sides = 1;
                sectorsPerTrack = 8;
                break;
            default:
                if (size >= 737280) {
                    tracks = 80;
                    sides = 2;
                    sectorsPerTrack = 9;
                } else if (size >= 368640) {
                    tracks = 80;
                    sides = 1;
                    sectorsPerTrack = 9;
                } else if (size >= 327680) {
                    tracks = 40;
                    sides = 2;
                    sectorsPerTrack = 8;
                } else {
                    tracks = 40;
                    sides = 1;
                    sectorsPerTrack = 9;
                }

                int totalSectors = size / bytesPerSector;
                int sectorsPerCyl = sectorsPerTrack * sides;
                if (sectorsPerCyl > 0) {
                    tracks = totalSectors / sectorsPerCyl;
                    if (tracks <= 0) tracks = 1;
                }
                break;
        }
    }

    @Override
    public int getSectorCount(int cylinder, int head) {
        if (cylinder < 0 || cylinder >= tracks) return 0;
        if (head < 0 || head >= sides) return 0;
        return sectorsPerTrack;
    }

    @Override
    public int[] getSectorID(int cylinder, int head, int index) {
        return new int[] {cylinder, head, index + 1, 2};
    }

    @Override
    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        if (cylinder < 0 || cylinder >= tracks) return null;

        // For single-sided disks, force head to 0
        if (sides == 1) head = 0;

        if (head < 0 || head >= sides) return null;
        if (r < 1 || r > sectorsPerTrack) return null;

        int offset = calculateOffset(cylinder, head, r);
        if (offset < 0 || offset + bytesPerSector > data.length) return null;

        byte[] sector = new byte[bytesPerSector];
        System.arraycopy(data, offset, sector, 0, bytesPerSector);
        return sector;
    }

    @Override
    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] sectorData) {
        if (cylinder < 0 || cylinder >= tracks) return;
        if (sides == 1) head = 0;
        if (head < 0 || head >= sides) return;
        if (r < 1 || r > sectorsPerTrack) return;

        int offset = calculateOffset(cylinder, head, r);
        if (offset < 0 || offset + bytesPerSector > data.length) return;

        int len = Math.min(sectorData.length, bytesPerSector);
        System.arraycopy(sectorData, 0, data, offset, len);
    }

    protected int calculateOffset(int cylinder, int head, int sector) {
        int trackNum = cylinder * sides + head;
        int sectorOffset = (sector - 1) * bytesPerSector;
        return trackNum * trackSize + sectorOffset;
    }

    public byte[] getData() {
        return data;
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

    public int getTotalSectors() {
        return tracks * sides * sectorsPerTrack;
    }
}
