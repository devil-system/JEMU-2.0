/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Commodore 1571 double-sided disk image.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c128;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import jemu.system.c64.D64DiscImage;

/**
 * Commodore 1571 double-sided disk image.
 *
 * <p>A D71 image contains 70 logical tracks: Tracks 1-35: Side 1 (identical layout to a D64) Tracks
 * 36-70: Side 2 (same sector layout repeated)
 *
 * <p>The raw image stores all sectors sequentially: Side 1 tracks 1-35 first (683 sectors = 174848
 * bytes), then side 2 tracks 36-70 (683 sectors = 174848 bytes).
 *
 * <p>Total: 1366 sectors = 349696 bytes (without error info).
 *
 * <p>BAM for side 2 is stored differently from side 1: Side 1 BAM: Track 18, Sector 0, offsets
 * $04-$8F (4 bytes per track) Side 2 BAM free counts: Track 18, Sector 0, offsets $DD-$FF (1 byte
 * per track) Side 2 BAM bitmaps: Track 53, Sector 0, offsets $00-$89 (3 bytes per track)
 */
public class D71DiscImage extends D64DiscImage {

    public static final int TRACKS = 70;
    public static final int SIDE1_TRACKS = 35;
    public static final int BLOCKS_PER_SIDE = 683;
    public static final int BLOCKS = BLOCKS_PER_SIDE * 2; // 1366
    public static final int FILE_SIZE = BLOCKS * SECTOR_SIZE; // 349696
    public static final int FILE_SIZE_WITH_ERRORS = FILE_SIZE + BLOCKS;

    /**
     * Pre-computed sector offset table for one side (tracks 1-35). sideOffset[t] = total number of
     * sectors in tracks 1..(t-1). This is identical for both sides since side 2 has the same
     * layout.
     */
    private static final int[] SIDE_SECTOR_OFFSET = new int[SIDE1_TRACKS + 1];

    static {
        int offset = 0;
        SIDE_SECTOR_OFFSET[0] = 0; // unused (tracks are 1-based)
        for (int t = 1; t <= SIDE1_TRACKS; t++) {
            SIDE_SECTOR_OFFSET[t] = offset;
            offset += SECTORS_PER_TRACK[t];
        }
        // offset should now be BLOCKS_PER_SIDE (683)
    }

    @Override
    public void load(InputStream in, String filename) throws Exception {
        reset();
        this.sourceFilename = filename;

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) != -1) {
            baos.write(buffer, 0, read);
        }

        data = baos.toByteArray();
        int size = data.length;
        if (size == FILE_SIZE) {
            hasErrorInfo = false;
        } else if (size == FILE_SIZE_WITH_ERRORS) {
            hasErrorInfo = true;
        } else {
            throw new Exception(
                    "Invalid D71 file size: "
                            + size
                            + " (expected "
                            + FILE_SIZE
                            + " or "
                            + FILE_SIZE_WITH_ERRORS
                            + ")");
        }

        numTracks = TRACKS;

        System.out.println(
                "D71 loaded: "
                        + numTracks
                        + " tracks, "
                        + BLOCKS
                        + " blocks, "
                        + (hasErrorInfo ? "with" : "no")
                        + " error info");

        byte[] bam = readSector(BAM_TRACK, BAM_SECTOR);
        if (bam != null) {
            diskName = readPETSCII(bam, BAM_DISK_NAME, 16);
            diskID = readPETSCII(bam, BAM_DISK_ID, 5);
            System.out.println("Disk: \"" + diskName + "\" " + diskID);
        }

        readDirectory();
        modified = false;
    }

    /**
     * Calculate the byte offset of a sector in the D71 image.
     *
     * <p>For side 1 (tracks 1-35): offset = sum of sectors in tracks 1..(track-1) * 256 + sector *
     * 256
     *
     * <p>For side 2 (tracks 36-70): The relative track on side 2 is (track - 35), which has the
     * same sector layout as the corresponding side 1 track. offset = (683 + sum of sectors in
     * tracks 1..(relTrack-1)) * 256 + sector * 256
     *
     * @param track logical track number (1-70)
     * @param sector sector number within the track
     * @return byte offset into the image, or -1 if invalid
     */
    @Override
    public int getSectorOffset(int track, int sector) {
        if (track < 1 || track > numTracks) {
            return -1;
        }

        int relativeTrack;
        int sideBaseSectors;

        if (track <= SIDE1_TRACKS) {
            // Side 1: tracks 1-35
            relativeTrack = track;
            sideBaseSectors = 0;
        } else {
            // Side 2: tracks 36-70 → relative track 1-35
            relativeTrack = track - SIDE1_TRACKS;
            sideBaseSectors = BLOCKS_PER_SIDE;
        }

        // Validate sector number
        if (sector < 0 || sector >= SECTORS_PER_TRACK[relativeTrack]) {
            return -1;
        }

        // Use pre-computed offset table
        int sectorIndex = sideBaseSectors + SIDE_SECTOR_OFFSET[relativeTrack] + sector;
        return sectorIndex * SECTOR_SIZE;
    }

    /**
     * Get the number of free blocks on the disk.
     *
     * <p>Side 1 free counts: BAM at track 18 sector 0, offsets $04-$8F, 4 bytes per track, first
     * byte is free count.
     *
     * <p>Side 2 free counts: BAM at track 18 sector 0, offsets $DD-$FF, 1 byte per track (just the
     * free count, bitmaps are elsewhere).
     */
    @Override
    public int getBlocksFree() {
        byte[] bam = readSector(BAM_TRACK, BAM_SECTOR);
        if (bam == null) {
            return 0;
        }

        int free = 0;

        // Side 1: tracks 1-35
        for (int track = 1; track <= SIDE1_TRACKS; track++) {
            if (track == DIR_TRACK) {
                continue;
            }
            int bamOffset = BAM_ENTRIES + (track - 1) * 4;
            if (bamOffset < bam.length) {
                free += bam[bamOffset] & 0xff;
            }
        }

        // Side 2: tracks 36-70
        // Free counts are at offsets $DD + (track - 36)
        for (int track = 36; track <= TRACKS; track++) {
            int rel = track - 36;
            int bamOffset = 0xDD + rel;
            if (bamOffset < bam.length) {
                free += bam[bamOffset] & 0xff;
            }
        }

        return free;
    }

    /** Check if this image is a D71 (double-sided). */
    public boolean isDoubleSided() {
        return numTracks > SIDE1_TRACKS;
    }

    /**
     * Get the side number for a given track.
     *
     * @param track logical track (1-70)
     * @return 0 for side 1, 1 for side 2
     */
    public int getSide(int track) {
        return track > SIDE1_TRACKS ? 1 : 0;
    }

    /**
     * Get the relative track number within a side.
     *
     * @param track logical track (1-70)
     * @return track number 1-35
     */
    public int getRelativeTrack(int track) {
        return track > SIDE1_TRACKS ? track - SIDE1_TRACKS : track;
    }
}
