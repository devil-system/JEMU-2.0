/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Amiga Hardfile Image (HDF).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a500;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;

/**
 * Amiga Hardfile Image (HDF).
 *
 * <p>Unterstützt: - Rohe HDF-Dateien (ohne Partitionierung) - RDB (Rigid Disk Block) -
 * Standard-Amiga-Partitionierungsformat
 *
 * <p>Sektorgröße ist immer 512 Bytes, wie auf echter Amiga-Hardware.
 *
 * <p>OS-Zugriff erfordert einen Gerätetreiber (scsi.device o.ä.). Siehe HardfileController für die
 * Emulator-seitige Schnittstelle.
 */
public final class HardfileImage {

    public static final int SECTOR_SIZE = 512;
    private static final int RDB_MAGIC = 0x5244534B; // 'RDSK'
    private static final int RDB_LOC_LIMIT = 16; // RDB muss in den ersten 16 Sektoren liegen

    private final String path;
    private RandomAccessFile raf;
    private long sectorCount;

    // Geometrie (aus RDB oder berechnet)
    private int cylinders;
    private int heads;
    private int sectorsPerTrack;
    private boolean hasRdb;

    // ----------------------------------------------------------------
    //  Erzeugen / Laden
    // ----------------------------------------------------------------

    /** Lädt eine bestehende HDF-Datei. */
    public HardfileImage(String path) throws IOException {
        this.path = path;
        this.raf = new RandomAccessFile(path, "rw");
        this.sectorCount = raf.length() / SECTOR_SIZE;
        detectGeometry();
    }

    /** Erstellt eine neue, leere HDF-Datei mit der angegebenen Größe. */
    public static HardfileImage create(String path, long sizeBytes) throws IOException {
        long aligned = (sizeBytes / SECTOR_SIZE) * SECTOR_SIZE;
        if (aligned < SECTOR_SIZE) aligned = SECTOR_SIZE;
        RandomAccessFile tmp = new RandomAccessFile(path, "rw");
        tmp.setLength(aligned);
        tmp.close();
        return new HardfileImage(path);
    }

    // ----------------------------------------------------------------
    //  Sektor I/O
    // ----------------------------------------------------------------

    public void readSector(long lba, byte[] buf) throws IOException {
        Arrays.fill(buf, (byte) 0);
        if (lba < 0 || lba >= sectorCount) return;
        raf.seek(lba * SECTOR_SIZE);
        raf.readFully(buf, 0, SECTOR_SIZE);
    }

    public void writeSector(long lba, byte[] buf) throws IOException {
        if (lba < 0 || lba >= sectorCount) return;
        raf.seek(lba * SECTOR_SIZE);
        raf.write(buf, 0, SECTOR_SIZE);
    }

    public void close() {
        try {
            if (raf != null) raf.close();
        } catch (IOException ignored) {
        }
        raf = null;
    }

    // ----------------------------------------------------------------
    //  Getter
    // ----------------------------------------------------------------

    public String getPath() {
        return path;
    }

    public long getSectorCount() {
        return sectorCount;
    }

    public int getCylinders() {
        return cylinders;
    }

    public int getHeads() {
        return heads;
    }

    public int getSectorsPerTrack() {
        return sectorsPerTrack;
    }

    public boolean hasRdb() {
        return hasRdb;
    }

    public String getFileName() {
        File f = new File(path);
        return f.getName();
    }

    public long getSizeBytes() {
        return sectorCount * SECTOR_SIZE;
    }

    public long getSizeMB() {
        return getSizeBytes() / (1024 * 1024);
    }

    @Override
    public String toString() {
        return String.format(
                "%s [%dMB C:%d H:%d S:%d%s]",
                getFileName(),
                getSizeMB(),
                cylinders,
                heads,
                sectorsPerTrack,
                hasRdb ? " RDB" : "");
    }

    // ----------------------------------------------------------------
    //  Interne Hilfsmethoden
    // ----------------------------------------------------------------

    private void detectGeometry() throws IOException {
        hasRdb = false;
        byte[] sector = new byte[SECTOR_SIZE];

        // Suche RDB in den ersten 16 Sektoren
        for (int i = 0; i < Math.min(RDB_LOC_LIMIT, sectorCount); i++) {
            raf.seek((long) i * SECTOR_SIZE);
            raf.readFully(sector);
            int magic = readInt32(sector, 0);
            if (magic == RDB_MAGIC) {
                hasRdb = true;
                cylinders = readInt32(sector, 16);
                heads = readInt32(sector, 20);
                sectorsPerTrack = readInt32(sector, 24);
                break;
            }
        }

        if (!hasRdb || cylinders <= 0 || heads <= 0 || sectorsPerTrack <= 0) {
            // Standard-CHS-Geometrie nach IDE-Konvention
            sectorsPerTrack = 63;
            heads = 16;
            cylinders = (int) Math.max(1, sectorCount / (sectorsPerTrack * heads));
        }
    }

    private static int readInt32(byte[] buf, int off) {
        return ((buf[off] & 0xFF) << 24)
                | ((buf[off + 1] & 0xFF) << 16)
                | ((buf[off + 2] & 0xFF) << 8)
                | (buf[off + 3] & 0xFF);
    }
}
