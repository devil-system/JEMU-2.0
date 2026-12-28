/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Reads and represents the supported media image for Amiga 1200.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a1200;

import java.io.IOException;
import java.io.RandomAccessFile;

import jemu.core.device.storage.floppy.DiscImage;

public final class ADFImage extends DiscImage {

    public static final int SECTOR_SIZE = 512;
    public static final int SECTORS_PER_TRACK = 11;
    public static final int HEADS = 2;
    public static final int DEFAULT_CYLINDERS = 80;
    public static final int MAX_CYLINDERS = 84;

    public static final int ADF_SIZE = DEFAULT_CYLINDERS * HEADS * SECTORS_PER_TRACK * SECTOR_SIZE;

    private static final int RAW_BYTES_PER_SECTOR = 1088;
    // PAL DD rotation: 6334 MFM words / 12668 bytes (WinUAE FLOPPY_WRITE_LEN_PAL).
    // Eleven AmigaDOS sectors occupy 11 * 1088 bytes, leaving a 700-byte gap.
    private static final int RAW_GAP_BYTES = 700;
    private static final int MFM_FILL = 0xAA;
    private static final int MFM_MASK = 0x55555555;

    private static final int TRACK_COUNT = MAX_CYLINDERS * HEADS;

    private final String name;
    private final byte[] data;
    private final int cylinders;
    private final byte[][] trackCache = new byte[TRACK_COUNT][];

    public ADFImage(String name, byte[] data) {
        super(name == null ? "disk.adf" : name);
        this.name = name == null ? "disk.adf" : name;
        this.data = data == null ? new byte[0] : data;
        this.cylinders = determineCylinders(this.data);
    }

    private static int determineCylinders(byte[] image) {
        int bytesPerCylinder = HEADS * SECTORS_PER_TRACK * SECTOR_SIZE;
        int physicalCylinders = (image.length + bytesPerCylinder - 1) / bytesPerCylinder;
        int logicalCylinders = physicalCylinders;

        /*
         * Some old ADF sets contain underdumps: the trailing unused blocks
         * were omitted although the AmigaDOS boot block still describes a
         * normal 80-cylinder disk (root block 880). Real drives and UAE keep
         * the physical geometry and return an empty track in the missing
         * tail. Shrinking the drive made track seeks clamp to the last stored
         * cylinder, so Kickstart repeatedly read the wrong filesystem block.
         */
        if (image.length >= 12 && image[0] == 'D' && image[1] == 'O' && image[2] == 'S') {
            int rootBlock = readLong(image, 8);
            if (rootBlock > 0 && rootBlock <= MAX_CYLINDERS * HEADS * SECTORS_PER_TRACK) {
                int logicalBlocks = rootBlock * 2;
                logicalCylinders =
                        Math.max(
                                logicalCylinders,
                                (logicalBlocks + HEADS * SECTORS_PER_TRACK - 1)
                                        / (HEADS * SECTORS_PER_TRACK));
            }
        }
        return Math.max(1, Math.min(MAX_CYLINDERS, logicalCylinders));
    }

    public String getName() {
        return name;
    }

    public boolean isValid() {
        return data.length >= SECTORS_PER_TRACK * SECTOR_SIZE;
    }

    public int getCylinders() {
        return cylinders;
    }

    byte[] getDataCopy() {
        return data.clone();
    }

    public byte[] getTrackBytes(int cylinder, int side) {
        int track = trackIndex(cylinder, side);
        byte[] cached = trackCache[track];
        if (cached == null) {
            cached = buildTrackBytes(track);
            trackCache[track] = cached;
        }
        return cached.clone();
    }

    public int[] getTrackWords(int cylinder, int side) {
        byte[] bytes = getTrackBytes(cylinder, side);
        int[] words = new int[bytes.length >>> 1];
        for (int i = 0, p = 0; i < words.length; i++, p += 2) {
            words[i] = ((bytes[p] & 0xFF) << 8) | (bytes[p + 1] & 0xFF);
        }
        return words;
    }

    private byte[] buildTrackBytes(int track) {
        byte[] out = new byte[SECTORS_PER_TRACK * RAW_BYTES_PER_SECTOR + RAW_GAP_BYTES];
        byte[] sector = new byte[SECTOR_SIZE];

        for (int s = 0; s < SECTORS_PER_TRACK; s++) {
            int src = (track * SECTORS_PER_TRACK + s) * SECTOR_SIZE;
            int len = Math.max(0, Math.min(SECTOR_SIZE, data.length - src));
            if (len > 0) {
                System.arraycopy(data, src, sector, 0, len);
            }
            if (len < SECTOR_SIZE) {
                java.util.Arrays.fill(sector, len, SECTOR_SIZE, (byte) 0);
            }
            encodeSector(track, s, sector, out, s * RAW_BYTES_PER_SECTOR);
        }

        java.util.Arrays.fill(
                out, SECTORS_PER_TRACK * RAW_BYTES_PER_SECTOR, out.length, (byte) MFM_FILL);
        return out;
    }

    private int trackIndex(int cylinder, int side) {
        int cyl = clamp(cylinder, 0, cylinders - 1);
        return cyl * HEADS + (side & 1);
    }

    private void invalidateTrackCache(int cylinder, int side) {
        trackCache[trackIndex(cylinder, side)] = null;
    }

    public void save(String path) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(path, "rw")) {
            raf.setLength(data.length);
            raf.write(data);
        }
    }

    public void decodeTrack(int cylinder, int side, byte[] trackBytes) {
        if (trackBytes == null || trackBytes.length < RAW_BYTES_PER_SECTOR) {
            return;
        }
        int cyl = clamp(cylinder, 0, cylinders - 1);
        int expectedTrack = cyl * HEADS + (side & 1);
        boolean[] written = new boolean[SECTORS_PER_TRACK];
        int found = 0;

        // Dupliziere die ersten RAW_BYTES_PER_SECTOR Bytes ans Ende, damit
        // Sektoren, die ueber das Trackende hinauslaufen, trotzdem decodiert
        // werden koennen.
        byte[] buf = new byte[trackBytes.length + RAW_BYTES_PER_SECTOR];
        System.arraycopy(trackBytes, 0, buf, 0, trackBytes.length);
        System.arraycopy(trackBytes, 0, buf, trackBytes.length, RAW_BYTES_PER_SECTOR);

        for (int pos = 0; pos < trackBytes.length && found < SECTORS_PER_TRACK; pos++) {
            if (isSync(buf, pos)) {
                int sectorNo = decodeSectorAt(buf, pos, cyl, side, expectedTrack);
                if (sectorNo >= 0 && !written[sectorNo]) {
                    written[sectorNo] = true;
                    found++;
                }
            }
        }
        invalidateTrackCache(cyl, side);
    }

    private static boolean isSync(byte[] buf, int pos) {
        return pos + 4 <= buf.length
                && (buf[pos] & 0xFF) == 0x44
                && (buf[pos + 1] & 0xFF) == 0x89
                && (buf[pos + 2] & 0xFF) == 0x44
                && (buf[pos + 3] & 0xFF) == 0x89;
    }

    private int decodeSectorAt(byte[] buf, int syncPos, int cylinder, int side, int expectedTrack) {
        if (syncPos + 60 + (SECTOR_SIZE * 2) > buf.length) {
            return -1;
        }
        int headerOdd = readLong(buf, syncPos + 4);
        int headerEven = readLong(buf, syncPos + 8);
        int header = decodeMfmLong(headerOdd, headerEven);
        if ((header & 0xFF000000) != 0xFF000000) {
            return -1;
        }
        int track = (header >>> 16) & 0xFF;
        int sectorNo = (header >>> 8) & 0xFF;
        if (track != expectedTrack || sectorNo < 0 || sectorNo >= SECTORS_PER_TRACK) {
            return -1;
        }

        // Header-Checksum pruefen
        int hckStored = decodeMfmLong(readLong(buf, syncPos + 44), readLong(buf, syncPos + 48));
        int hckCalc = 0;
        for (int i = 4; i < 44; i += 4) {
            hckCalc ^= readLong(buf, syncPos + i) & MFM_MASK;
        }
        if (hckStored != hckCalc) {
            return -1;
        }

        // Daten-Checksum pruefen
        int dckStored = decodeMfmLong(readLong(buf, syncPos + 52), readLong(buf, syncPos + 56));
        int dckCalc = 0;
        for (int i = 60; i < 60 + (SECTOR_SIZE * 2); i += 4) {
            dckCalc ^= readLong(buf, syncPos + i) & MFM_MASK;
        }
        if (dckStored != dckCalc) {
            return -1;
        }

        byte[] sector = new byte[SECTOR_SIZE];
        for (int i = 0; i < SECTOR_SIZE; i++) {
            int odd = buf[syncPos + 60 + i] & 0xFF;
            int even = buf[syncPos + 60 + SECTOR_SIZE + i] & 0xFF;
            sector[i] = (byte) (((odd & 0x55) << 1) | (even & 0x55));
        }

        writeSector(cylinder, side, cylinder, side, sectorNo, 2, sector);
        return sectorNo;
    }

    private static int decodeMfmLong(int odd, int even) {
        return ((odd & MFM_MASK) << 1) | (even & MFM_MASK);
    }

    @Override
    public int getSectorCount(int cylinder, int head) {
        return isValid() && cylinder >= 0 && cylinder < cylinders && head >= 0 && head < HEADS
                ? SECTORS_PER_TRACK
                : 0;
    }

    @Override
    public int[] getSectorID(int cylinder, int head, int index) {
        if (index < 0 || index >= getSectorCount(cylinder, head)) return null;
        return new int[] {cylinder, head & 1, index, 2};
    }

    @Override
    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        if (n != 2
                || c < 0
                || c >= cylinders
                || h < 0
                || h >= HEADS
                || r < 0
                || r >= SECTORS_PER_TRACK) {
            return null;
        }
        byte[] sector = new byte[SECTOR_SIZE];
        int src = ((c * HEADS + (h & 1)) * SECTORS_PER_TRACK + r) * SECTOR_SIZE;
        if (src >= data.length) return sector;
        System.arraycopy(data, src, sector, 0, Math.min(SECTOR_SIZE, data.length - src));
        return sector;
    }

    @Override
    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] sector) {
        if (sector == null
                || n != 2
                || c < 0
                || c >= cylinders
                || h < 0
                || h >= HEADS
                || r < 0
                || r >= SECTORS_PER_TRACK) {
            return;
        }
        int dst = ((c * HEADS + (h & 1)) * SECTORS_PER_TRACK + r) * SECTOR_SIZE;
        if (dst >= data.length) return;
        System.arraycopy(
                sector,
                0,
                data,
                dst,
                Math.min(SECTOR_SIZE, Math.min(sector.length, data.length - dst)));
        invalidateTrackCache(c, h);
    }

    private static void encodeSector(int track, int sectorNo, byte[] sector, byte[] dst, int p) {
        dst[p] = (byte) MFM_FILL;
        dst[p + 1] = (byte) MFM_FILL;
        dst[p + 2] = (byte) MFM_FILL;
        dst[p + 3] = (byte) MFM_FILL;
        dst[p + 4] = 0x44;
        dst[p + 5] = (byte) 0x89;
        dst[p + 6] = 0x44;
        dst[p + 7] = (byte) 0x89;

        int header =
                0xFF000000
                        | ((track & 0xFF) << 16)
                        | ((sectorNo & 0xFF) << 8)
                        | (SECTORS_PER_TRACK - sectorNo);
        writeOddEvenLong(dst, p + 8, header);

        // Unformatted sector labels contain zero data bits.  Clock bits are
        // added for the complete encoded block below; they must not take
        // part in the AmigaDOS header checksum.
        for (int i = 16; i < 48; i++) dst[p + i] = 0;

        int hck = 0;
        for (int i = 8; i < 48; i += 4) hck ^= readLong(dst, p + i);
        writeOddEvenLong(dst, p + 48, hck);

        for (int i = 0; i < SECTOR_SIZE; i++) {
            int v = sector[i] & 0xFF;
            dst[p + 64 + i] = (byte) ((v >>> 1) & 0x55);
            dst[p + 64 + SECTOR_SIZE + i] = (byte) (v & 0x55);
        }

        int dck = 0;
        for (int i = 64; i < RAW_BYTES_PER_SECTOR; i += 4) dck ^= readLong(dst, p + i);
        writeOddEvenLong(dst, p + 56, dck);

        // WinUAE disk.cpp::mfmcode(): insert a clock bit only between two
        // zero data bits.  Filling every clock position with one creates an
        // invalid raw track and breaks loaders which validate raw MFM.
        mfmCode(dst, p + 8, RAW_BYTES_PER_SECTOR - 8);
    }

    private static void writeOddEvenLong(byte[] dst, int p, int value) {
        int even = value & MFM_MASK;
        int odd = (value >>> 1) & MFM_MASK;
        writeLong(dst, p, odd);
        writeLong(dst, p + 4, even);
    }

    private static void mfmCode(byte[] dst, int offset, int length) {
        int lastWord = 0;
        int end = offset + (length & ~1);
        for (int p = offset; p < end; p += 2) {
            int value = (((dst[p] & 0xFF) << 8) | (dst[p + 1] & 0xFF)) & 0x5555;
            int combined = (lastWord << 16) | value;
            int zeroData = 0x55555555 & ~combined;
            int clockBits = (zeroData << 1) & (zeroData >>> 1);
            int encoded = value | (clockBits & 0xFFFF);
            dst[p] = (byte) (encoded >>> 8);
            dst[p + 1] = (byte) encoded;
            lastWord = value;
        }
    }

    private static int readLong(byte[] src, int p) {
        return ((src[p] & 0xFF) << 24)
                | ((src[p + 1] & 0xFF) << 16)
                | ((src[p + 2] & 0xFF) << 8)
                | (src[p + 3] & 0xFF);
    }

    private static void writeLong(byte[] dst, int p, int value) {
        dst[p] = (byte) (value >>> 24);
        dst[p + 1] = (byte) (value >>> 16);
        dst[p + 2] = (byte) (value >>> 8);
        dst[p + 3] = (byte) value;
    }

    private static int clamp(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }
}
