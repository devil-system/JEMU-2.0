/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Raw disk image for Aleste 520EX.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// a520ex/AlesteRawDiscImage.java
package jemu.system.a520ex;

import jemu.core.device.storage.floppy.*;

/**
 * Raw disk image for Aleste 520EX. Supports 3.5" DD: 80 tracks, 2 sides, 9 sectors per track, 512
 * bytes per sector (720KB).
 */
public class AlesteRawDiscImage extends DiscImage {

    private static final int TRACKS = 80;
    private static final int SIDES = 2;
    private static final int SECTORS = 9;
    private static final int SECTOR_SIZE = 512;
    private static final int TRACK_SIZE = SECTORS * SECTOR_SIZE;

    private int[][][][] ids;
    private byte[][][][] sectors;

    public AlesteRawDiscImage(String name, byte[] data) {
        super(name);
        ids = new int[SIDES][TRACKS][SECTORS][4];
        sectors = new byte[SIDES][TRACKS][SECTORS][];

        int offset = 0;
        for (int track = 0; track < TRACKS; track++) {
            for (int side = 0; side < SIDES; side++) {
                for (int sector = 0; sector < SECTORS; sector++) {
                    ids[side][track][sector][0] = track; // C
                    ids[side][track][sector][1] = side; // H
                    ids[side][track][sector][2] = sector + 1; // R (1-based)
                    ids[side][track][sector][3] = 2; // N (512 bytes)

                    byte[] sectorData = new byte[SECTOR_SIZE];
                    if (offset + SECTOR_SIZE <= data.length) {
                        System.arraycopy(data, offset, sectorData, 0, SECTOR_SIZE);
                    }
                    sectors[side][track][sector] = sectorData;
                    offset += SECTOR_SIZE;
                }
            }
        }
    }

    public int getSectorCount(int cylinder, int head) {
        if (cylinder >= TRACKS || head >= SIDES) return 0;
        return SECTORS;
    }

    public int[] getSectorID(int cylinder, int head, int index) {
        return ids[head][cylinder][index];
    }

    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        if (cylinder >= TRACKS || head >= SIDES) return null;
        for (int i = 0; i < SECTORS; i++) {
            int[] id = ids[head][cylinder][i];
            if (id[0] == c && id[1] == h && id[2] == r && id[3] == n) {
                return sectors[head][cylinder][i];
            }
        }
        return null;
    }

    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] data) {
        if (cylinder >= TRACKS || head >= SIDES) return;
        for (int i = 0; i < SECTORS; i++) {
            int[] id = ids[head][cylinder][i];
            if (id[0] == c && id[1] == h && id[2] == r && id[3] == n) {
                sectors[head][cylinder][i] = data;
                return;
            }
        }
    }
}
