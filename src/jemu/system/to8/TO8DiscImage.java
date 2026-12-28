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
 * Thomson SAP disc image format
 *
 * <p>Format: 66 byte header + (80 tracks × 16 sectors × 262 bytes) Each SAP sector: format(1) +
 * protection(1) + track(1) + sector(1) + data(256) + crc(2)
 */
public class TO8DiscImage extends DiscImage {

    private static final int SAP_HEADER_SIZE = 66;
    private static final int SAP_SECT_SIZE = 262;
    private static final int SECTOR_SIZE = 256;
    private static final int NBTRACK = 80;
    private static final int NBSECT = 16;

    private byte[] sapData;

    // CRC calculation
    private int crcTemp;
    private static final int[] PUK_TABLE = {
        0x0000, 0x1081, 0x2102, 0x3183,
        0x4204, 0x5285, 0x6306, 0x7387,
        0x8408, 0x9489, 0xa50a, 0xb58b,
        0xc60c, 0xd68d, 0xe70e, 0xf78f
    };

    public TO8DiscImage(String name, byte[] data) {
        super(name);
        this.sapData = data;
        System.out.println("TO8DiscImage created: " + name + " (" + data.length + " bytes)");
    }

    public byte[] getSapData() {
        return sapData;
    }

    @Override
    public int getSectorCount(int cylinder, int head) {
        if (sapData == null || cylinder >= NBTRACK) {
            return 0;
        }
        return NBSECT;
    }

    @Override
    public int[] getSectorID(int cylinder, int head, int index) {
        if (cylinder >= NBTRACK || index >= NBSECT) {
            return null;
        }
        // Return C, H, R, N
        return new int[] {cylinder, head, index + 1, 1};
    }

    @Override
    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        System.out.println(
                "TO8DiscImage.readSector: cylinder="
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

        if (sapData == null) {
            System.out.println("  -> ERROR: sapData is null");
            return null;
        }

        // Verwende 'c' als Track (vom FDC) falls cylinder 0 ist
        int track = (c > 0) ? c : cylinder;
        int sector = r;

        if (track >= NBTRACK || sector < 1 || sector > NBSECT) {
            System.out.println(
                    "  -> ERROR: track=" + track + " sector=" + sector + " out of range");
            return null;
        }

        int posInSAP = SAP_HEADER_SIZE + (track * NBSECT + (sector - 1)) * SAP_SECT_SIZE;

        System.out.println("  -> posInSAP=" + posInSAP + " sapData.length=" + sapData.length);

        if (posInSAP + SAP_SECT_SIZE > sapData.length) {
            System.out.println("  -> ERROR: position out of bounds");
            return null;
        }

        // Check format byte
        int format = sapData[posInSAP] & 0xFF;
        int protection = sapData[posInSAP + 1] & 0xFF;
        int fileTrack = sapData[posInSAP + 2] & 0xFF;
        int fileSector = sapData[posInSAP + 3] & 0xFF;

        System.out.println(
                "  -> SAP header: format="
                        + format
                        + " protection="
                        + protection
                        + " fileTrack="
                        + fileTrack
                        + " fileSector="
                        + fileSector);

        if (format == 4 || format == 5) {
            System.out.println("  -> ERROR: bad format");
            return null;
        }

        // Read and decode data (XOR with 0xB3)
        byte[] data = new byte[SECTOR_SIZE];
        for (int i = 0; i < SECTOR_SIZE; i++) {
            data[i] = (byte) ((sapData[posInSAP + 4 + i] & 0xFF) ^ 0xB3);
        }

        System.out.println("  -> SUCCESS: read " + SECTOR_SIZE + " bytes");
        return data;
    }

    @Override
    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] data) {
        System.out.println(
                "TO8DiscImage.writeSector: cylinder="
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

        if (sapData == null || data == null || data.length < SECTOR_SIZE) {
            System.out.println("  -> ERROR: invalid data");
            return;
        }

        int track = (c > 0) ? c : cylinder;
        int sector = r;

        if (track >= NBTRACK || sector < 1 || sector > NBSECT) {
            System.out.println("  -> ERROR: out of range");
            return;
        }

        int posInSAP = SAP_HEADER_SIZE + (track * NBSECT + (sector - 1)) * SAP_SECT_SIZE;

        if (posInSAP + SAP_SECT_SIZE > sapData.length) {
            return;
        }

        // Check protection
        int protection = sapData[posInSAP + 1] & 0xFF;
        if (protection == 1 || protection == 3) {
            System.out.println("  -> ERROR: write protected");
            return;
        }

        // Encode and write data (XOR with 0xB3)
        for (int i = 0; i < SECTOR_SIZE; i++) {
            sapData[posInSAP + 4 + i] = (byte) ((data[i] & 0xFF) ^ 0xB3);
        }

        // Update CRC
        updateSectorCRC(posInSAP);
        System.out.println("  -> SUCCESS");
    }

    private void updateSectorCRC(int posInSAP) {
        crcTemp = 0xFFFF;

        crcPukall(sapData[posInSAP] & 0xFF);
        crcPukall(sapData[posInSAP + 1] & 0xFF);
        crcPukall(sapData[posInSAP + 2] & 0xFF);
        crcPukall(sapData[posInSAP + 3] & 0xFF);

        for (int i = 0; i < SECTOR_SIZE; i++) {
            crcPukall((sapData[posInSAP + 4 + i] & 0xFF) ^ 0xB3);
        }

        sapData[posInSAP + 260] = (byte) ((crcTemp >> 8) & 0xFF);
        sapData[posInSAP + 261] = (byte) (crcTemp & 0xFF);
    }

    private void crcPukall(int c) {
        int index = (crcTemp ^ c) & 0xF;
        crcTemp = ((crcTemp >> 4) & 0xFFF) ^ PUK_TABLE[index];

        c >>= 4;

        index = (crcTemp ^ c) & 0xF;
        crcTemp = ((crcTemp >> 4) & 0xFFF) ^ PUK_TABLE[index];
    }
}
