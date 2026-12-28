/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Apple II nibblized disk image (DSK, NIB formats).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iie;

import jemu.core.device.storage.floppy.*;
import java.io.*;

/**
 * Apple II nibblized disk image (DSK, NIB formats).
 *
 * <p>Unlike sector-based disc images (used by FDCs like the uPD765), Apple II disks are accessed as
 * continuous streams of nibblized bytes per track. The Disk II controller has no sector-level
 * intelligence — the software (DOS/ProDOS) is responsible for finding sectors.
 *
 * <p>Supports: - DSK format (143,360 bytes, DOS 3.3 sector order, requires nibblization) - NIB
 * format (232,960 bytes, pre-nibblized)
 *
 * @author Markus
 */
public class AppleDiscImage extends DiscImage {

    // Constants
    public static final int NUM_TRACKS = 35;
    public static final int TRACK_SIZE = 0x1A00; // 6656 bytes per nibblized track
    public static final int SECTOR_SIZE = 383; // nibblized sector size
    public static final int RAW_TRACK_SIZE = 256 * 16; // 4096 bytes per raw track
    public static final int DSK_SIZE = NUM_TRACKS * RAW_TRACK_SIZE; // 143360 bytes
    public static final int NIB_SIZE = NUM_TRACKS * TRACK_SIZE; // 232960 bytes
    public static final int DEFAULT_VOLUME = 254;

    /** 6-bit value -> disk byte translation table. */
    protected static final int[] BYTE_TRANSLATION = {
        0x96, 0x97, 0x9A, 0x9B, 0x9D, 0x9E, 0x9F, 0xA6,
        0xA7, 0xAB, 0xAC, 0xAD, 0xAE, 0xAF, 0xB2, 0xB3,
        0xB4, 0xB5, 0xB6, 0xB7, 0xB9, 0xBA, 0xBB, 0xBC,
        0xBD, 0xBE, 0xBF, 0xCB, 0xCD, 0xCE, 0xCF, 0xD3,
        0xD6, 0xD7, 0xD9, 0xDA, 0xDB, 0xDC, 0xDD, 0xDE,
        0xDF, 0xE5, 0xE6, 0xE7, 0xE9, 0xEA, 0xEB, 0xEC,
        0xED, 0xEE, 0xEF, 0xF2, 0xF3, 0xF4, 0xF5, 0xF6,
        0xF7, 0xF9, 0xFA, 0xFB, 0xFC, 0xFD, 0xFE, 0xFF
    };

    /** DOS 3.3 sector skewing table. */
    protected static final int[] SKEWING_TABLE = {
        0, 7, 14, 6, 13, 5, 12, 4, 11, 3, 10, 2, 9, 1, 8, 15
    };

    // Track data
    protected byte[][] trackData; // Nibblized track data [track][bytes]
    protected byte[][] rawTrackData; // Raw sector data (for DSK save-back)
    protected int volume = DEFAULT_VOLUME;

    /**
     * Create an Apple disc image from raw data.
     *
     * @param name Filename/identifier
     * @param data Raw file contents (DSK or NIB format)
     * @throws Exception if format is unknown
     */
    public AppleDiscImage(String name, byte[] data) throws Exception {
        super(name);
        trackData = new byte[NUM_TRACKS][];

        if (data.length >= DSK_SIZE && data.length < NIB_SIZE) {
            loadDSK(data);
        } else if (data.length >= NIB_SIZE) {
            loadNIB(data);
        } else {
            throw new Exception(
                    "Unknown Apple disk format. Size: "
                            + data.length
                            + " (expected "
                            + DSK_SIZE
                            + " for DSK or "
                            + NIB_SIZE
                            + " for NIB)");
        }
    }

    /** Load DSK format (143,360 bytes) - needs nibblization. */
    protected void loadDSK(byte[] data) {
        System.out.println("  Format: DSK (DOS 3.3 order)");
        rawTrackData = new byte[NUM_TRACKS][];

        for (int trk = 0; trk < NUM_TRACKS; trk++) {
            int trackOffset = trk * RAW_TRACK_SIZE;
            byte[] rawTrack = new byte[RAW_TRACK_SIZE];
            System.arraycopy(data, trackOffset, rawTrack, 0, RAW_TRACK_SIZE);

            rawTrackData[trk] = rawTrack;
            trackData[trk] = nibblizeTrack(volume, trk, rawTrack);
        }
    }

    /** Load NIB format (232,960 bytes) - already nibblized. */
    protected void loadNIB(byte[] data) {
        System.out.println("  Format: NIB (pre-nibblized)");

        for (int trk = 0; trk < NUM_TRACKS; trk++) {
            trackData[trk] = new byte[TRACK_SIZE];
            System.arraycopy(data, trk * TRACK_SIZE, trackData[trk], 0, TRACK_SIZE);
        }
    }

    // ==================== Track Access (for DiskII controller) ====================

    /**
     * Get the nibblized data for a track.
     *
     * @param track Track number (0-34)
     * @return Nibblized track data, or null if out of range
     */
    public byte[] getTrackData(int track) {
        if (track < 0 || track >= NUM_TRACKS) return null;
        return trackData[track];
    }

    public int getTrackCount() {
        return NUM_TRACKS;
    }

    public int getTrackSize() {
        return TRACK_SIZE;
    }

    public void setVolume(int vol) {
        this.volume = vol & 0xFF;
    }

    public int getVolume() {
        return volume;
    }

    // ==================== DiscImage interface (sector-level) ====================

    @Override
    public int getSectorCount(int cylinder, int head) {
        if (head != 0 || cylinder < 0 || cylinder >= NUM_TRACKS) return 0;
        return 16;
    }

    @Override
    public int[] getSectorID(int cylinder, int head, int index) {
        if (head != 0 || cylinder < 0 || cylinder >= NUM_TRACKS) return null;
        if (index < 0 || index >= 16) return null;
        return new int[] {cylinder, head, index, 1};
    }

    @Override
    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        if (rawTrackData == null
                || head != 0
                || cylinder < 0
                || cylinder >= NUM_TRACKS
                || r < 0
                || r >= 16) {
            return null;
        }
        int physSector = SKEWING_TABLE[r];
        byte[] sector = new byte[256];
        System.arraycopy(rawTrackData[cylinder], physSector * 256, sector, 0, 256);
        return sector;
    }

    @Override
    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] data) {
        if (rawTrackData == null
                || head != 0
                || cylinder < 0
                || cylinder >= NUM_TRACKS
                || r < 0
                || r >= 16) {
            return;
        }
        int physSector = SKEWING_TABLE[r];
        System.arraycopy(
                data, 0, rawTrackData[cylinder], physSector * 256, Math.min(data.length, 256));
        trackData[cylinder] = nibblizeTrack(volume, cylinder, rawTrackData[cylinder]);
    }

    // ==================== Track Nibblization ====================

    public static byte[] nibblizeTrack(int vol, int trk, byte[] rawTrackBytes) {
        byte[] out = new byte[TRACK_SIZE];
        int outPos = 0;

        for (int sector = 0; sector < 16; sector++) {
            int physicalSector = SKEWING_TABLE[sector];
            int dataOffset = physicalSector * 256;
            nibblizeSector(vol, trk, sector, rawTrackBytes, dataOffset, out, outPos);
            outPos += SECTOR_SIZE;
        }

        while (outPos < TRACK_SIZE) {
            out[outPos++] = (byte) 0xFF;
        }

        return out;
    }

    public static void nibblizeSector(
            int vol, int trk, int sector, byte[] in, int inOfs, byte[] out, int i) {
        int loop, checksum, prevValue, value;
        int[] sectorBuffer = new int[258];
        value = 0;

        // 14 sync bytes
        for (loop = 0; loop < 14; loop++) out[i++] = (byte) 0xFF;

        // Address header (D5 AA 96)
        out[i++] = (byte) 0xD5;
        out[i++] = (byte) 0xAA;
        out[i++] = (byte) 0x96;

        // Address block (4-and-4 encoding)
        out[i++] = (byte) ((vol >> 1) | 0xAA);
        out[i++] = (byte) (vol | 0xAA);
        checksum = vol;

        out[i++] = (byte) ((trk >> 1) | 0xAA);
        out[i++] = (byte) (trk | 0xAA);
        checksum ^= trk;

        out[i++] = (byte) ((sector >> 1) | 0xAA);
        out[i++] = (byte) (sector | 0xAA);
        checksum ^= sector;

        out[i++] = (byte) ((checksum >> 1) | 0xAA);
        out[i++] = (byte) (checksum | 0xAA);

        // Address trailer (DE AA EB)
        out[i++] = (byte) 0xDE;
        out[i++] = (byte) 0xAA;
        out[i++] = (byte) 0xEB;

        // 6 sync bytes
        for (loop = 0; loop < 6; loop++) out[i++] = (byte) 0xFF;

        // Data header (D5 AA AD)
        out[i++] = (byte) 0xD5;
        out[i++] = (byte) 0xAA;
        out[i++] = (byte) 0xAD;

        // Read sector into buffer, pad to 258
        for (loop = 0; loop < 256; loop++) {
            sectorBuffer[loop] = in[loop + inOfs] & 0xFF;
        }
        sectorBuffer[256] = 0;
        sectorBuffer[257] = 0;

        // 86 disk bytes (bottom 2 bits)
        prevValue = 0;
        for (loop = 0; loop < 86; loop++) {
            value = (sectorBuffer[loop] & 0x01) << 1;
            value |= (sectorBuffer[loop] & 0x02) >> 1;
            value |= (sectorBuffer[loop + 86] & 0x01) << 3;
            value |= (sectorBuffer[loop + 86] & 0x02) << 1;
            value |= (sectorBuffer[loop + 172] & 0x01) << 5;
            value |= (sectorBuffer[loop + 172] & 0x02) << 3;
            out[i++] = (byte) BYTE_TRANSLATION[value ^ prevValue];
            prevValue = value;
        }

        // 256 disk bytes (top 6 bits)
        for (loop = 0; loop < 256; loop++) {
            value = sectorBuffer[loop] >> 2;
            out[i++] = (byte) BYTE_TRANSLATION[value ^ prevValue];
            prevValue = value;
        }

        // Checksum byte
        out[i++] = (byte) BYTE_TRANSLATION[value];

        // Data trailer (DE AA EB)
        out[i++] = (byte) 0xDE;
        out[i++] = (byte) 0xAA;
        out[i++] = (byte) 0xEB;
    }
}
