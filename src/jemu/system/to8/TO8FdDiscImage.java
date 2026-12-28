/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Reads and represents the supported media image for Thomson TO8.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.to8;

import jemu.core.device.storage.floppy.DiscImage;

/**
 * Thomson FD (raw) disc image format
 *
 * <p>Format: Raw sector data without headers or encoding Layout: tracks × sectors × 256 bytes
 *
 * <p>Standard sizes: - Single-sided 80 tracks: 80 × 16 × 256 = 327680 bytes - Double-sided 80
 * tracks: 80 × 16 × 256 × 2 = 655360 bytes - Single-sided 40 tracks: 40 × 16 × 256 = 163840 bytes
 */
public class TO8FdDiscImage extends DiscImage {

    private static final int SECTOR_SIZE = 256;
    private static final int SECTORS_PER_TRACK = 16;

    private byte[] rawData;
    private int numTracks;
    private int numHeads;
    private boolean readOnly;

    public TO8FdDiscImage(String name, byte[] data) {
        this(name, data, false);
    }

    public TO8FdDiscImage(String name, byte[] data, boolean readOnly) {
        super(name);
        this.rawData = data;
        this.readOnly = readOnly;

        // Determine geometry from file size
        int totalSectors = data.length / SECTOR_SIZE;
        int totalTracks = totalSectors / SECTORS_PER_TRACK;

        if (totalTracks > 80) {
            // Double-sided
            this.numHeads = 2;
            this.numTracks = totalTracks / 2;
        } else {
            // Single-sided
            this.numHeads = 1;
            this.numTracks = totalTracks;
        }

        // Clamp to reasonable values
        if (this.numTracks > 80) {
            this.numTracks = 80;
        }
        if (this.numTracks == 0) {
            this.numTracks = 80;
        }

        System.out.println(
                "TO8FdDiscImage created: "
                        + name
                        + " ("
                        + data.length
                        + " bytes, "
                        + numTracks
                        + " tracks, "
                        + numHeads
                        + " head(s), "
                        + SECTORS_PER_TRACK
                        + " sectors/track)");
    }

    public byte[] getRawData() {
        return rawData;
    }

    public int getNumTracks() {
        return numTracks;
    }

    public int getNumHeads() {
        return numHeads;
    }

    @Override
    public int getSectorCount(int cylinder, int head) {
        if (rawData == null || cylinder >= numTracks || head >= numHeads) {
            return 0;
        }
        return SECTORS_PER_TRACK;
    }

    @Override
    public int[] getSectorID(int cylinder, int head, int index) {
        if (cylinder >= numTracks || head >= numHeads || index >= SECTORS_PER_TRACK) {
            return null;
        }
        // Return C, H, R, N  (R is 1-based sector number)
        return new int[] {cylinder, head, index + 1, 1};
    }

    @Override
    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        System.out.println(
                "TO8FdDiscImage.readSector: cylinder="
                        + cylinder
                        + " head="
                        + head
                        + " c="
                        + c
                        + " h="
                        + h
                        + " r="
                        + r
                        + " n="
                        + n);

        if (rawData == null) {
            System.out.println("  -> ERROR: rawData is null");
            return null;
        }

        int track = (c > 0) ? c : cylinder;
        int side = (numHeads > 1) ? h : 0;
        int sector = r;

        if (track >= numTracks || sector < 1 || sector > SECTORS_PER_TRACK || side >= numHeads) {
            System.out.println(
                    "  -> ERROR: track="
                            + track
                            + " side="
                            + side
                            + " sector="
                            + sector
                            + " out of range");
            return null;
        }

        int offset = calculateOffset(track, side, sector);

        if (offset + SECTOR_SIZE > rawData.length) {
            System.out.println(
                    "  -> ERROR: offset "
                            + offset
                            + " out of bounds (length="
                            + rawData.length
                            + ")");
            return null;
        }

        // Raw copy - no XOR encoding in FD format
        byte[] data = new byte[SECTOR_SIZE];
        System.arraycopy(rawData, offset, data, 0, SECTOR_SIZE);

        System.out.println("  -> SUCCESS: read " + SECTOR_SIZE + " bytes from offset " + offset);
        return data;
    }

    @Override
    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] data) {
        System.out.println(
                "TO8FdDiscImage.writeSector: cylinder="
                        + cylinder
                        + " head="
                        + head
                        + " c="
                        + c
                        + " h="
                        + h
                        + " r="
                        + r
                        + " n="
                        + n);

        if (readOnly) {
            System.out.println("  -> ERROR: disc is read-only");
            return;
        }

        if (rawData == null || data == null || data.length < SECTOR_SIZE) {
            System.out.println("  -> ERROR: invalid data");
            return;
        }

        int track = (c > 0) ? c : cylinder;
        int side = (numHeads > 1) ? h : 0;
        int sector = r;

        if (track >= numTracks || sector < 1 || sector > SECTORS_PER_TRACK || side >= numHeads) {
            System.out.println("  -> ERROR: out of range");
            return;
        }

        int offset = calculateOffset(track, side, sector);

        if (offset + SECTOR_SIZE > rawData.length) {
            System.out.println("  -> ERROR: offset out of bounds");
            return;
        }

        // Raw copy - no XOR encoding in FD format
        System.arraycopy(data, 0, rawData, offset, SECTOR_SIZE);

        System.out.println("  -> SUCCESS: wrote " + SECTOR_SIZE + " bytes at offset " + offset);
    }

    /**
     * Calculate byte offset in raw image.
     *
     * <p>For single-sided: offset = (track * 16 + (sector-1)) * 256 For double-sided: offset =
     * ((track * 2 + side) * 16 + (sector-1)) * 256
     */
    private int calculateOffset(int track, int side, int sector) {
        if (numHeads > 1) {
            return ((track * 2 + side) * SECTORS_PER_TRACK + (sector - 1)) * SECTOR_SIZE;
        } else {
            return (track * SECTORS_PER_TRACK + (sector - 1)) * SECTOR_SIZE;
        }
    }
}
