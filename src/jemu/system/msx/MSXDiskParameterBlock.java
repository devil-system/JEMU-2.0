/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Builds the 18 bytes written by the MSX Disk-ROM GETDPB routine at HL+1.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx;

import jemu.core.device.storage.floppy.WD2793;

/** Builds the 18 bytes written by the MSX Disk-ROM GETDPB routine at HL+1. */
public final class MSXDiskParameterBlock {
    private static final int SECTOR_SIZE = 512;

    private MSXDiskParameterBlock() {}

    public static int[] build(WD2793 fdc, int drive, int mediaHint) {
        byte[] boot = fdc == null ? null : fdc.readSectorsLBA(drive, 0, 1);
        int media = mediaHint & 0xFF;
        if (boot != null && boot.length > 27 && (boot[21] & 0xFF) >= 0xF8) {
            media = boot[21] & 0xFF;
        }
        if (media < 0xF8) media = 0xF9;

        int bytesPerSector = word(boot, 11, SECTOR_SIZE);
        if (bytesPerSector != SECTOR_SIZE) bytesPerSector = SECTOR_SIZE;
        int sectorsPerCluster = byteValue(boot, 13, 2);
        if (!isPowerOfTwo(sectorsPerCluster) || sectorsPerCluster > 16) sectorsPerCluster = 2;
        int reserved = word(boot, 14, 1);
        if (reserved <= 0) reserved = 1;
        int fatCount = byteValue(boot, 16, 2);
        if (fatCount <= 0 || fatCount > 4) fatCount = 2;
        int rootEntries = word(boot, 17, 112);
        if (rootEntries <= 0 || rootEntries > 254) rootEntries = 112;
        int totalSectors = word(boot, 19, totalSectorsForMedia(media));
        if (totalSectors <= 0) totalSectors = totalSectorsForMedia(media);
        int fatSectors = word(boot, 22, 0);
        int rootSectors = (rootEntries * 32 + bytesPerSector - 1) / bytesPerSector;
        if (fatSectors <= 0) {
            fatSectors =
                    calculateFatSectors(
                            totalSectors,
                            reserved,
                            fatCount,
                            rootSectors,
                            sectorsPerCluster,
                            bytesPerSector);
        }

        int firstFat = reserved;
        int firstDir = firstFat + fatCount * fatSectors;
        int firstData = firstDir + rootSectors;
        int clusters = Math.max(0, (totalSectors - firstData) / sectorsPerCluster);
        int maxClusterPlusOne = clusters + 1;
        int dirMask = bytesPerSector / 32 - 1;
        int dirShift = Integer.numberOfTrailingZeros(bytesPerSector / 32);
        int clusterMask = sectorsPerCluster - 1;
        int clusterShift = Integer.numberOfTrailingZeros(sectorsPerCluster) + 1;

        return new int[] {
            media,
            bytesPerSector & 0xFF,
            (bytesPerSector >> 8) & 0xFF,
            dirMask,
            dirShift,
            clusterMask,
            clusterShift,
            firstFat & 0xFF,
            (firstFat >> 8) & 0xFF,
            fatCount,
            rootEntries,
            firstData & 0xFF,
            (firstData >> 8) & 0xFF,
            maxClusterPlusOne & 0xFF,
            (maxClusterPlusOne >> 8) & 0xFF,
            fatSectors,
            firstDir & 0xFF,
            (firstDir >> 8) & 0xFF
        };
    }

    private static int byteValue(byte[] data, int offset, int fallback) {
        return data != null && offset < data.length ? data[offset] & 0xFF : fallback;
    }

    private static int word(byte[] data, int offset, int fallback) {
        return data != null && offset + 1 < data.length
                ? (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8)
                : fallback;
    }

    private static boolean isPowerOfTwo(int value) {
        return value > 0 && (value & (value - 1)) == 0;
    }

    private static int totalSectorsForMedia(int media) {
        int tracks = (media & 0x04) != 0 ? 40 : 80;
        int sectorsPerTrack = (media & 0x02) != 0 ? 8 : 9;
        int sides = (media & 0x01) != 0 ? 2 : 1;
        return tracks * sectorsPerTrack * sides;
    }

    private static int calculateFatSectors(
            int totalSectors,
            int reserved,
            int fatCount,
            int rootSectors,
            int sectorsPerCluster,
            int bytesPerSector) {
        int fatSectors = 1;
        for (int i = 0; i < 8; i++) {
            int dataSectors =
                    Math.max(0, totalSectors - reserved - rootSectors - fatCount * fatSectors);
            int clusters = dataSectors / sectorsPerCluster;
            int fatBytes = ((clusters + 2) * 3 + 1) / 2;
            int needed = Math.max(1, (fatBytes + bytesPerSector - 1) / bytesPerSector);
            if (needed == fatSectors) break;
            fatSectors = needed;
        }
        return fatSectors;
    }
}
