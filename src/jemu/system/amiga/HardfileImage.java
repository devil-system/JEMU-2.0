/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Amiga Hardfile Image (HDF).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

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
 * <p>Gayle exposes these images through Kickstart's scsi.device. DOS0..DOS5 partition images get a
 * read-only virtual RDB prefix in memory.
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
    private byte[] virtualRdb;
    private final boolean readOnly;

    // ----------------------------------------------------------------
    //  Erzeugen / Laden
    // ----------------------------------------------------------------

    /** Lädt eine bestehende HDF-Datei. */
    public HardfileImage(String path) throws IOException {
        this(path, false);
    }

    /**
     * Opens an image with an emulator-side write-protect switch. A host-file write protection
     * always wins, even when {@code forceReadOnly} is false.
     */
    public HardfileImage(String path, boolean forceReadOnly) throws IOException {
        if (!new File(path).isFile()) throw new IOException("HDF does not exist: " + path);
        this.path = new File(path).getCanonicalPath();
        this.readOnly = forceReadOnly || !new File(path).canWrite();
        this.raf = new RandomAccessFile(path, readOnly ? "r" : "rw");
        if (raf.length() < SECTOR_SIZE || raf.length() % SECTOR_SIZE != 0) {
            raf.close();
            throw new IOException("HDF size must be a positive multiple of 512 bytes");
        }
        this.sectorCount = raf.length() / SECTOR_SIZE;
        try {
            detectGeometry();
            if (!hasRdb) {
                raf.seek(0);
                int dosType = raf.readInt();
                if ((dosType & 0xffffff00) == 0x444f5300 && (dosType & 255) <= 5)
                    createVirtualRdb(dosType);
            }
        } catch (IOException | RuntimeException ex) {
            raf.close();
            throw ex;
        }
    }

    /** Erstellt eine neue, leere HDF-Datei mit der angegebenen Größe. */
    public static HardfileImage create(String path, long sizeBytes) throws IOException {
        if (sizeBytes < SECTOR_SIZE || sizeBytes % SECTOR_SIZE != 0)
            throw new IOException("Invalid HDF size");
        // CREATE_NEW is atomic: never truncate an existing disk image.
        try (java.nio.channels.FileChannel channel =
                java.nio.channels.FileChannel.open(
                        new File(path).toPath(),
                        java.nio.file.StandardOpenOption.CREATE_NEW,
                        java.nio.file.StandardOpenOption.WRITE)) {
            channel.position(sizeBytes - 1);
            channel.write(java.nio.ByteBuffer.wrap(new byte[1]));
        }
        return new HardfileImage(path);
    }

    /** Create an unpartitioned RDB disk with explicit, persistent CHS geometry. */
    public static HardfileImage create(String path, int cylinders, int heads, int sectors)
            throws IOException {
        if (cylinders < 2
                || cylinders > 65535
                || heads < 1
                || heads > 16
                || sectors < 1
                || sectors > 255
                || heads * sectors < 2) throw new IOException("Invalid IDE geometry");
        long bytes = (long) cylinders * heads * sectors * SECTOR_SIZE;
        if (bytes > 2048L * 1024 * 1024)
            throw new IOException("Maximum supported new image size is 2 GiB");
        HardfileImage image = create(path, bytes);
        try {
            byte[] rdb = new byte[512];
            put(rdb, 0, 0x5244534b);
            put(rdb, 1, 64);
            put(rdb, 3, 7);
            put(rdb, 4, 512);
            for (int i = 6; i <= 15; i++) put(rdb, i, -1);
            put(rdb, 16, cylinders);
            put(rdb, 17, sectors);
            put(rdb, 18, heads);
            put(rdb, 19, 1);
            put(rdb, 20, cylinders + 1);
            put(rdb, 24, cylinders);
            put(rdb, 25, cylinders);
            put(rdb, 33, heads * sectors - 1);
            put(rdb, 34, 1);
            put(rdb, 35, cylinders - 1);
            put(rdb, 36, heads * sectors);
            checksum(rdb);
            image.writeSector(0, rdb);
            image.flush();
            image.detectGeometry();
            return image;
        } catch (IOException | RuntimeException ex) {
            image.close();
            throw ex;
        }
    }

    // ----------------------------------------------------------------
    //  Sektor I/O
    // ----------------------------------------------------------------

    public synchronized void readSector(long lba, byte[] buf) throws IOException {
        checkSector(lba, buf);
        if (virtualRdb != null) {
            if (lba < virtualRdb.length / SECTOR_SIZE) {
                System.arraycopy(virtualRdb, (int) lba * SECTOR_SIZE, buf, 0, SECTOR_SIZE);
                return;
            }
            lba -= virtualRdb.length / SECTOR_SIZE;
        }
        raf.seek(lba * SECTOR_SIZE);
        raf.readFully(buf, 0, SECTOR_SIZE);
    }

    public synchronized void writeSector(long lba, byte[] buf) throws IOException {
        if (readOnly) throw new IOException("HDF is write protected");
        checkSector(lba, buf);
        if (virtualRdb != null) {
            if (lba < virtualRdb.length / SECTOR_SIZE)
                throw new IOException(
                        "Virtual RDB is read-only; do not repartition a partition HDF");
            lba -= virtualRdb.length / SECTOR_SIZE;
        }
        raf.seek(lba * SECTOR_SIZE);
        raf.write(buf, 0, SECTOR_SIZE);
    }

    private void checkSector(long lba, byte[] buf) throws IOException {
        if (raf == null) throw new IOException("HDF is closed");
        if (lba < 0 || lba >= getSectorCount())
            throw new IOException("HDF sector out of range: " + lba);
        if (buf.length < SECTOR_SIZE) throw new IOException("Sector buffer too small");
    }

    public synchronized void flush() throws IOException {
        if (!readOnly) raf.getFD().sync();
    }

    public boolean isReadOnly() {
        return readOnly;
    }

    public synchronized void close() {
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
        return sectorCount + (virtualRdb == null ? 0 : virtualRdb.length / SECTOR_SIZE);
    }

    public boolean isPartitionImage() {
        return virtualRdb != null;
    }

    void setIdeUnit(int unit) {
        if (virtualRdb == null) return;
        byte[] part = Arrays.copyOfRange(virtualRdb, 512, 1024);
        part[39] = (byte) ('0' + unit);
        put(part, 2, 0);
        checksum(part);
        System.arraycopy(part, 0, virtualRdb, 512, 512);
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
                cylinders = readInt32(sector, 64);
                heads = readInt32(sector, 72);
                sectorsPerTrack = readInt32(sector, 68);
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

    /**
     * Supply a bootable RDB view, keeping all filesystem offsets in the file unchanged. Layout
     * follows WinUAE create_virtual_rdb; no driver or OS data is injected.
     */
    private void createVirtualRdb(int dosType) throws IOException {
        heads = 1;
        sectorsPerTrack = 32;
        while (sectorCount % sectorsPerTrack != 0) sectorsPerTrack /= 2;
        if (sectorCount / sectorsPerTrack + 1 > 65535)
            throw new IOException("Partition HDF geometry exceeds supported IDE cylinder range");
        cylinders = (int) (sectorCount / sectorsPerTrack) + 1;
        int reserved = Math.max(2, sectorsPerTrack);
        // One-cylinder prefix; with tiny/nonstandard geometries reserve whole cylinders.
        int lowCylinder = (reserved + sectorsPerTrack - 1) / sectorsPerTrack;
        cylinders += lowCylinder - 1;
        virtualRdb = new byte[lowCylinder * sectorsPerTrack * SECTOR_SIZE];
        byte[] rdb = new byte[512];
        put(rdb, 0, 0x5244534b);
        put(rdb, 1, 64);
        put(rdb, 3, 7);
        put(rdb, 4, 512);
        put(rdb, 6, -1);
        put(rdb, 7, 1);
        put(rdb, 8, -1);
        put(rdb, 9, -1);
        put(rdb, 16, cylinders);
        put(rdb, 17, sectorsPerTrack);
        put(rdb, 18, heads);
        put(rdb, 19, 1);
        put(rdb, 33, virtualRdb.length / 512 - 1);
        put(rdb, 34, lowCylinder);
        put(rdb, 35, cylinders - 1);
        put(rdb, 36, sectorsPerTrack);
        put(rdb, 38, 1);
        checksum(rdb);
        System.arraycopy(rdb, 0, virtualRdb, 0, 512);
        Arrays.fill(rdb, (byte) 0);
        put(rdb, 0, 0x50415254);
        put(rdb, 1, 64);
        put(rdb, 3, 7);
        put(rdb, 4, -1);
        put(rdb, 5, 1);
        rdb[36] = 3;
        rdb[37] = 'D';
        rdb[38] = 'H';
        rdb[39] = '0';
        put(rdb, 32, 16);
        put(rdb, 33, 128);
        put(rdb, 35, heads);
        put(rdb, 36, 1);
        put(rdb, 37, sectorsPerTrack);
        put(rdb, 38, 2);
        put(rdb, 40, 1);
        put(rdb, 41, lowCylinder);
        put(rdb, 42, cylinders - 1);
        put(rdb, 43, 30);
        put(rdb, 44, 1);
        put(rdb, 45, 0x1fe00);
        put(rdb, 46, 0x7ffffffe);
        put(rdb, 48, dosType);
        checksum(rdb);
        System.arraycopy(rdb, 0, virtualRdb, 512, 512);
    }

    private static void put(byte[] data, int word, int value) {
        int off = word * 4;
        data[off] = (byte) (value >>> 24);
        data[off + 1] = (byte) (value >>> 16);
        data[off + 2] = (byte) (value >>> 8);
        data[off + 3] = (byte) value;
    }

    private static void checksum(byte[] data) {
        int sum = 0;
        for (int off = 0; off < 256; off += 4) sum += readInt32(data, off);
        put(data, 2, -sum);
    }
}
