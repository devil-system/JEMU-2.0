/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Atari ST Disk Image handler Supports .ST (raw sector image) and .MSA (Magic
 *               Shadow Archiver) formats.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atari_st;

/**
 * Atari ST Disk Image handler Supports .ST (raw sector image) and .MSA (Magic Shadow Archiver)
 * formats
 */
public class STDiscImage {

    protected String name;
    protected byte[] data;
    protected int sectorsPerTrack;
    protected int sides;
    protected int tracks;
    protected int sectorSize = 512;
    protected boolean isProtected = false;

    public STDiscImage(String name, byte[] rawData) {
        this.name = name;

        if (name.toUpperCase().endsWith(".MSA")) {
            this.data = decompressMSA(rawData);
        } else if (name.toUpperCase().endsWith(".DIM")) {
            // DIM format: 32-byte header + raw data
            if (rawData.length > 32 && rawData[0] == 0x42 && rawData[1] == 0x42) {
                this.data = new byte[rawData.length - 32];
                System.arraycopy(rawData, 32, this.data, 0, this.data.length);
            } else {
                this.data = rawData;
            }
        } else {
            // .ST format: raw sector data
            this.data = rawData;
        }

        detectGeometry();
    }

    /** Detect disk geometry from boot sector or image size */
    protected void detectGeometry() {
        if (data == null || data.length < 512) {
            sectorsPerTrack = 9;
            sides = 1;
            tracks = 80;
            return;
        }

        // Try to read from boot sector
        sectorsPerTrack = (data[24] & 0xFF) | ((data[25] & 0xFF) << 8);
        sides = (data[26] & 0xFF) | ((data[27] & 0xFF) << 8);

        // Validate
        if (sectorsPerTrack < 1 || sectorsPerTrack > 20 || sides < 1 || sides > 2) {
            // Fall back to image size detection
            long totalSectors = data.length / 512;
            if (totalSectors <= 720) {
                sectorsPerTrack = 9;
                sides = 1;
                tracks = (int) (totalSectors / sectorsPerTrack / sides);
            } else if (totalSectors <= 1440) {
                sectorsPerTrack = 9;
                sides = 2;
                tracks = (int) (totalSectors / sectorsPerTrack / sides);
            } else if (totalSectors <= 1600) {
                sectorsPerTrack = 10;
                sides = 2;
                tracks = (int) (totalSectors / sectorsPerTrack / sides);
            } else if (totalSectors <= 1760) {
                sectorsPerTrack = 11;
                sides = 2;
                tracks = (int) (totalSectors / sectorsPerTrack / sides);
            } else {
                sectorsPerTrack = 9;
                sides = 2;
                tracks = (int) (totalSectors / sectorsPerTrack / sides);
            }
        } else {
            tracks = (int) (data.length / 512 / sectorsPerTrack / sides);
        }
    }

    /** Read a sector (1-based sector number) */
    public byte[] readSector(int track, int side, int sector) {
        if (data == null || sector < 1 || sector > sectorsPerTrack) return null;
        if (track < 0 || track >= tracks) return null;
        if (side < 0 || side >= sides) return null;

        int bytesPerTrack = sectorsPerTrack * sectorSize;
        int offset = (track * sides + side) * bytesPerTrack + (sector - 1) * sectorSize;

        if (offset + sectorSize > data.length) return null;

        byte[] result = new byte[sectorSize];
        System.arraycopy(data, offset, result, 0, sectorSize);
        return result;
    }

    /** Write a sector */
    public void writeSector(int track, int side, int sector, byte[] sectorData) {
        if (data == null || isProtected || sector < 1 || sector > sectorsPerTrack) return;
        if (track < 0 || track >= tracks) return;
        if (side < 0 || side >= sides) return;

        int bytesPerTrack = sectorsPerTrack * sectorSize;
        int offset = (track * sides + side) * bytesPerTrack + (sector - 1) * sectorSize;

        if (offset + sectorSize > data.length) return;

        System.arraycopy(sectorData, 0, data, offset, Math.min(sectorData.length, sectorSize));
    }

    /** Decompress MSA format */
    protected byte[] decompressMSA(byte[] msaData) {
        if (msaData.length < 10) return msaData;

        int id = ((msaData[0] & 0xFF) << 8) | (msaData[1] & 0xFF);
        if (id != 0x0E0F) return msaData; // Not MSA

        int spt = ((msaData[2] & 0xFF) << 8) | (msaData[3] & 0xFF);
        int numSides = ((msaData[4] & 0xFF) << 8) | (msaData[5] & 0xFF);
        int startTrack = ((msaData[6] & 0xFF) << 8) | (msaData[7] & 0xFF);
        int endTrack = ((msaData[8] & 0xFF) << 8) | (msaData[9] & 0xFF);

        int totalTracks = endTrack - startTrack + 1;
        int bytesPerTrack = spt * 512;
        byte[] output = new byte[totalTracks * (numSides + 1) * bytesPerTrack];
        int outPos = 0;
        int inPos = 10;

        for (int track = startTrack; track <= endTrack; track++) {
            for (int side = 0; side <= numSides; side++) {
                if (inPos + 2 > msaData.length) break;

                int dataLen = ((msaData[inPos] & 0xFF) << 8) | (msaData[inPos + 1] & 0xFF);
                inPos += 2;

                if (dataLen == bytesPerTrack) {
                    // Uncompressed track
                    if (inPos + bytesPerTrack <= msaData.length
                            && outPos + bytesPerTrack <= output.length) {
                        System.arraycopy(msaData, inPos, output, outPos, bytesPerTrack);
                    }
                    inPos += dataLen;
                    outPos += bytesPerTrack;
                } else {
                    // RLE compressed
                    int trackEnd = outPos + bytesPerTrack;
                    int compEnd = inPos + dataLen;
                    while (outPos < trackEnd && inPos < compEnd && inPos < msaData.length) {
                        int b = msaData[inPos++] & 0xFF;
                        if (b == 0xE5 && inPos + 3 <= compEnd) {
                            int fillByte = msaData[inPos++] & 0xFF;
                            int count =
                                    ((msaData[inPos] & 0xFF) << 8) | (msaData[inPos + 1] & 0xFF);
                            inPos += 2;
                            for (int i = 0;
                                    i < count && outPos < trackEnd && outPos < output.length;
                                    i++) {
                                output[outPos++] = (byte) fillByte;
                            }
                        } else {
                            if (outPos < output.length) {
                                output[outPos++] = (byte) b;
                            }
                        }
                    }
                    outPos = trackEnd; // Ensure alignment
                }
            }
        }

        return output;
    }

    public String getName() {
        return name;
    }

    public int getSectorsPerTrack() {
        return sectorsPerTrack;
    }

    public int getSides() {
        return sides;
    }

    public int getTracks() {
        return tracks;
    }
}
