/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides a CPC Extended DSK Image.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import jemu.core.device.*;
import jemu.core.device.storage.floppy.*;

/**
 * Provides a CPC Extended DSK Image.
 *
 * @author Richard Wilson
 */
public class CPCDiscImage extends DiscImage {

    int[][][][] ids;
    byte[][][][] sectors;
    int lastCylinder = 79;
    private int imageCylinders;
    private int imageHeads;
    private final boolean pcwSectorMatch;
    private final boolean doubleStepMedia;

    /** Creates a new instance of CPCDiscImage */
    public CPCDiscImage(String name, byte[] data) {
        this(name, data, false);
    }

    /**
     * Creates an image with optional PCW uPD765 sector matching. PCW CP/M images can command a
     * logical C/H that differs from the physical CHRN stored in the ID field (for example because
     * of reserved tracks). The controller still selects the sector by R/N, so PCW mode deliberately
     * follows that hardware behaviour. The normal CPC path remains exact.
     */
    public CPCDiscImage(String name, byte[] data, boolean pcwSectorMatch) {
        this(name, data, pcwSectorMatch, false);
    }

    /**
     * Creates an image for a drive whose 80-track mechanism double-steps 40-track media. The
     * PCW9512 accepts CF2 disks from an 8256 this way; the physical cylinder selected by the FDC
     * maps to mediaCylinder / 2.
     */
    public CPCDiscImage(String name, byte[] data, boolean pcwSectorMatch, boolean doubleStepMedia) {
        super(name);
        this.pcwSectorMatch = pcwSectorMatch;
        this.doubleStepMedia = doubleStepMedia;
        ids = new int[2][80][0][];
        sectors = new byte[2][80][][];
        boolean ok = data.length >= 0x100;
        String id = new String(data, 0, 8).toUpperCase();
        boolean extended = "EXTENDED".equals(id);
        if (extended || "MV - CPC".equals(id)) {
            boolean winape = "Win APE 32 1.0".equalsIgnoreCase(new String(data, 0x22, 0x0e));
            int cyls = data[0x30] & 0xff;
            int heads = data[0x31] & 0xff;
            imageCylinders = Math.min(cyls, 80);
            imageHeads = Math.min(heads, 2);
            lastCylinder =
                    doubleStepMedia
                            ? Math.max(0, imageCylinders * 2 - 1)
                            : Math.max(0, imageCylinders - 1);
            int trackLength = Device.getWord(data, 0x32);
            byte[] trackSizes = new byte[256];
            if (extended) System.arraycopy(data, 0x34, trackSizes, 0, cyls * heads);
            int offs = 0x100;
            for (int cyl = 0; cyl < cyls; cyl++) {
                for (int head = 0; head < heads; head++) {
                    if (extended)
                        trackLength =
                                winape ? 0xffff : (trackSizes[cyl * heads + head] & 0xff) * 0x100;
                    if (trackLength != 0 && offs < data.length) {
                        int sot = offs;
                        int sects = data[offs + 0x15] & 0xff;
                        int idPos = offs + 0x18;
                        ids[head][cyl] = new int[sects][4];
                        sectors[head][cyl] = new byte[sects][];
                        offs += 0x100;
                        for (int sect = 0; sect < sects; sect++) {
                            int[] sectId = ids[head][cyl][sect];
                            sectId[0] = data[idPos++] & 0xff; // C
                            sectId[1] = data[idPos++] & 0xff; // H
                            sectId[2] = data[idPos++] & 0xff; // R
                            sectId[3] = data[idPos++] & 0xff; // N
                            int size = sectorSize(sectId[3]);
                            if (extended && !winape) {
                                int sz = Device.getWord(data, idPos + 2);
                                if (sz != 0) size = sz;
                            }
                            byte[] sectData = sectors[head][cyl][sect] = new byte[size];
                            System.arraycopy(data, offs, sectData, 0, size);
                            offs += sectId[3] > 0 ? size : 0x100;
                            idPos += 4;
                        }
                        if (!winape) offs = sot + trackLength;
                    }
                }
            }
        } else ; // throw new RuntimeException("Invalid DSK image");
    }

    protected static int sectorSize(int n) {
        return n > 5 ? 0x1800 : 0x80 << n;
    }

    protected int getSectorIndex(int[][] ids, int c, int h, int r, int n) {
        for (int i = 0; i < ids.length; i++) {
            int[] id = ids[i];
            if (pcwSectorMatch
                    ? id[2] == r && id[3] == n
                    : id[0] == c && id[1] == h && id[2] == r && id[3] == n) return i;
        }
        return -1;
    }

    private int mediaCylinder(int cylinder) {
        if (cylinder < 0) return -1;
        return doubleStepMedia ? cylinder / 2 : cylinder;
    }

    private boolean validTrack(int cylinder, int head) {
        int media = mediaCylinder(cylinder);
        return media >= 0
                && media < imageCylinders
                && head >= 0
                && head < imageHeads
                && ids[head][media] != null;
    }

    public int getSectorCount(int cylinder, int head) {
        if (!validTrack(cylinder, head)) return 0;
        return ids[head][mediaCylinder(cylinder)].length;
    }

    public int[] getSectorID(int cylinder, int head, int index) {
        if (!validTrack(cylinder, head)) return null;
        int media = mediaCylinder(cylinder);
        if (index < 0 || index >= ids[head][media].length) return null;
        return ids[head][media][index];
    }

    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        byte[] result = null;
        if (validTrack(cylinder, head)) {
            int media = mediaCylinder(cylinder);
            int index = getSectorIndex(ids[head][media], c, h, r, n);
            if (index != -1) result = sectors[head][media][index];
            if (Boolean.getBoolean("pcw.imgTrace"))
                System.out.printf(
                        "IMGREAD cyl=%d media=%d C=%d R=%d -> %s%n",
                        cylinder, media, c, r, result == null ? "MISS" : "ok");
        } else if (Boolean.getBoolean("pcw.imgTrace")) {
            System.out.printf("IMGREAD cyl=%d INVALID C=%d R=%d%n", cylinder, c, r);
        }
        return result;
    }

    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] data) {
        if (validTrack(cylinder, head)) {
            int media = mediaCylinder(cylinder);
            int index = getSectorIndex(ids[head][media], c, h, r, n);
            if (index != -1) sectors[head][media][index] = data;
        }
    }

    public int getImageCylinders() {
        return imageCylinders;
    }

    public int getImageHeads() {
        return imageHeads;
    }

    public boolean isDoubleStepMedia() {
        return doubleStepMedia;
    }
}
