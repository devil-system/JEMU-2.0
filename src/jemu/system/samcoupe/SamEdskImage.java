/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Extended CPC/SAM DSK image ("EXTENDED CPC DSK File", as written by the SamDisk
 *               utilities).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.samcoupe;

import jemu.core.device.storage.floppy.DiscImage;

/**
 * Extended CPC/SAM DSK image ("EXTENDED CPC DSK File", as written by the SamDisk utilities). Each
 * track carries its own sector list with real CHRN ids and per-sector lengths. Transfers use the
 * size encoded in N; stored padding or additional weak-sector copies are not extra FDC bytes.
 */
public final class SamEdskImage extends DiscImage {

    private static final int MAX_TRACKS = 204;

    private final byte[] data;
    private final int tracks;
    private final int sides;

    /* per physical track (cyl * sides + side): sector tables */
    private final int[][] secC, secH, secR, secN, secLen, secOff;

    public static boolean isEdsk(byte[] d) {
        return d.length > 0x100 && startsWith(d, "EXTENDED CPC DSK File\r\nDisk-Info\r\n")
                || d.length > 0x100 && startsWith(d, "MV - CPC");
    }

    private static boolean startsWith(byte[] d, String s) {
        if (d.length < s.length()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (d[i] != (byte) s.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    public SamEdskImage(String name, byte[] image) {
        super(name);
        this.data = image;
        boolean extended = startsWith(image, "EXTENDED CPC DSK File");
        int t = image[0x30] & 0xff;
        int s = image[0x31] & 0xff;
        if (t < 1 || t > MAX_TRACKS || s < 1 || s > 2) {
            throw new IllegalArgumentException("Bad EDSK geometry: " + t + "/" + s);
        }
        this.tracks = t;
        this.sides = s;
        int stdSize = (image[0x32] & 0xff) | ((image[0x33] & 0xff) << 8);

        this.secC = new int[t * s][];
        this.secH = new int[t * s][];
        this.secR = new int[t * s][];
        this.secN = new int[t * s][];
        this.secLen = new int[t * s][];
        this.secOff = new int[t * s][];

        int off = 0x100;
        for (int tr = 0; tr < t * s; tr++) {
            int blockSize;
            if (extended) {
                /* one byte per track, value * 256 */
                blockSize = (image[0x34 + tr] & 0xff) << 8;
            } else {
                blockSize = stdSize;
            }
            if (blockSize == 0 || off + 0x18 > image.length) {
                off += blockSize;
                continue; /* empty / unformatted */
            }
            if (!startsWithAt(image, off, "Track-Info")) {
                off += blockSize;
                continue;
            }
            int count = image[off + 0x15] & 0xff;
            int[] c = new int[count],
                    h = new int[count],
                    r = new int[count],
                    n = new int[count],
                    len = new int[count],
                    so = new int[count];
            // Sector data starts after the padded track header, not directly
            // after its descriptor list (SimCoupe EDSKDisk).
            int p = off + ((0x18 + 8 * count + 0xff) & ~0xff);
            int used = 0;
            for (int i = 0; i < count; i++) {
                int e = off + 0x18 + 8 * i;
                c[i] = image[e] & 0xff;
                h[i] = image[e + 1] & 0xff;
                r[i] = image[e + 2] & 0xff;
                n[i] = image[e + 3] & 0xff;
                int l = (image[e + 6] & 0xff) | ((image[e + 7] & 0xff) << 8);
                if (l == 0) {
                    l = 0x80 << n[i]; /* length via N */
                }
                len[i] = l;
                so[i] = p;
                p += l;
                used++;
            }
            if (used > 0) {
                secC[tr] = c;
                secH[tr] = h;
                secR[tr] = r;
                secN[tr] = n;
                secLen[tr] = len;
                secOff[tr] = so;
            }
            off += blockSize;
        }
    }

    private static boolean startsWithAt(byte[] d, int off, String s) {
        if (off + s.length() > d.length) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (d[off + i] != (byte) s.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private int trackIndex(int cylinder, int head) {
        if (cylinder < 0 || cylinder >= tracks) {
            return -1;
        }
        int ti = cylinder * sides + (sides == 2 ? (head & 1) : 0);
        return ti < secC.length ? ti : -1;
    }

    public int getSectorCount(int cylinder, int head) {
        int ti = trackIndex(cylinder, head);
        return ti < 0 || secC[ti] == null ? 0 : secC[ti].length;
    }

    public int[] getSectorID(int cylinder, int head, int index) {
        int ti = trackIndex(cylinder, head);
        if (ti < 0 || secC[ti] == null || index < 0 || index >= secC[ti].length) {
            return new int[] {cylinder, head, index + 1, 2};
        }
        return new int[] {secC[ti][index], secH[ti][index], secR[ti][index], secN[ti][index]};
    }

    private int find(int cylinder, int head, int r) {
        int ti = trackIndex(cylinder, head);
        if (ti < 0 || secC[ti] == null) {
            return -1;
        }
        for (int i = 0; i < secR[ti].length; i++) {
            if (secR[ti][i] == r) {
                return i;
            }
        }
        return -1;
    }

    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        int ti = trackIndex(cylinder, head);
        int i = find(cylinder, head, r);
        if (ti < 0 || i < 0) {
            return null;
        }
        byte[] out = new byte[128 << (secN[ti][i] & 7)];
        int len = Math.min(secLen[ti][i], out.length);
        int so = secOff[ti][i];
        if (so >= 0 && so + len <= data.length) {
            System.arraycopy(data, so, out, 0, len);
        }
        return out;
    }

    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] sectorData) {
        int ti = trackIndex(cylinder, head);
        int i = find(cylinder, head, r);
        if (ti < 0 || i < 0 || secLen[ti][i] < SamDiskImage.SECTOR_SIZE) {
            return;
        }
        int so = secOff[ti][i];
        if (so >= 0 && so + SamDiskImage.SECTOR_SIZE <= data.length) {
            System.arraycopy(sectorData, 0, data, so, SamDiskImage.SECTOR_SIZE);
        }
    }

    public int getTracks() {
        return tracks;
    }

    public int getSides() {
        return sides;
    }

    public int getSectorsPerTrack() {
        for (int ti = 0; ti < secC.length; ti++) {
            if (secC[ti] != null) {
                return secC[ti].length;
            }
        }
        return 10;
    }
}
