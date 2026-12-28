/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Reads and represents the supported media image for Apple IIGS.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iigs;

import jemu.core.device.storage.floppy.*;
import java.io.*;

/**
 * Apple IIGS Disc Image.
 *
 * <p>Supports: - DSK format (143,360 bytes, 5.25" disks) - NIB format (232,960 bytes, pre-nibblized
 * 5.25" disks) - 2IMG format (with header, various types) - PO format (ProDOS order, 5.25" or 3.5")
 */
public class IIGSDiscImage extends DiscImage {

    // 5.25" disk constants
    public static final int TRACKS_525 = 35;
    public static final int TRACK_SIZE_NIB = 0x1A00;
    public static final int SECTORS_PER_TRACK_525 = 16;
    public static final int SECTOR_SIZE_525 = 256;
    public static final int DSK_SIZE = 143360;
    public static final int NIB_SIZE = 232960;

    // 3.5" disk constants
    public static final int BLOCK_SIZE = 512;
    public static final int DISK_SIZE_800K = 819200;
    public static final int DISK_SIZE_400K = 409600;
    public static final int BLOCKS_800K = 1600;
    public static final int BLOCKS_400K = 800;

    // Image types
    public static final int TYPE_525_DSK = 0;
    public static final int TYPE_525_NIB = 1;
    public static final int TYPE_35_800K = 2;
    public static final int TYPE_35_400K = 3;

    protected byte[] rawData;
    protected byte[] originalData;
    protected int diskType;
    protected boolean proDosOrder;
    protected boolean modified;
    protected boolean has2IMGHeader;
    protected int headerSize;
    protected int imageFormat;

    public IIGSDiscImage(String name) {
        super(name);
        this.rawData = null;
        this.diskType = TYPE_525_DSK;
        this.modified = false;
    }

    public IIGSDiscImage(String name, byte[] data) throws Exception {
        super(name);
        this.modified = false;
        loadData(data);
    }

    public static IIGSDiscImage load(String filename) throws Exception {
        File file = new File(filename);
        if (!file.exists()) {
            throw new FileNotFoundException("File not found: " + filename);
        }

        byte[] data = new byte[(int) file.length()];
        try (FileInputStream fis = new FileInputStream(file)) {
            int total = 0;
            while (total < data.length) {
                int read = fis.read(data, total, data.length - total);
                if (read < 0) break;
                total += read;
            }
        }

        String name = file.getName();
        return new IIGSDiscImage(name, data);
    }

    protected void loadData(byte[] data) throws Exception {
        originalData = data.clone();

        // 2IMG Header?
        if (data.length >= 64
                && data[0] == '2'
                && data[1] == 'I'
                && data[2] == 'M'
                && data[3] == 'G') {
            load2IMG(data);
            return;
        }

        // Format nach Größe
        if (data.length == DSK_SIZE) {
            rawData = data;
            diskType = TYPE_525_DSK;
            proDosOrder = detectProDosOrder(data);
        } else if (data.length == NIB_SIZE) {
            rawData = data;
            diskType = TYPE_525_NIB;
        } else if (data.length == DISK_SIZE_800K) {
            rawData = data;
            diskType = TYPE_35_800K;
            proDosOrder = true; // .po files sind immer ProDOS order
        } else if (data.length == DISK_SIZE_400K) {
            rawData = data;
            diskType = TYPE_35_400K;
            proDosOrder = true;
        } else {
            throw new Exception("Unknown disc format. Size: " + data.length);
        }

        System.out.println("IIGSDiscImage: Loaded " + getName());
        System.out.println("  Type: " + getTypeString());
        System.out.println("  Size: " + rawData.length + " bytes");
        System.out.println("  Blocks: " + getTotalBlocks());
    }

    protected void load2IMG(byte[] data) throws Exception {
        has2IMGHeader = true;
        headerSize = (data[8] & 0xFF) | ((data[9] & 0xFF) << 8);
        imageFormat =
                (data[12] & 0xFF)
                        | ((data[13] & 0xFF) << 8)
                        | ((data[14] & 0xFF) << 16)
                        | ((data[15] & 0xFF) << 24);
        int blocks =
                (data[16] & 0xFF)
                        | ((data[17] & 0xFF) << 8)
                        | ((data[18] & 0xFF) << 16)
                        | ((data[19] & 0xFF) << 24);
        int dataOffset =
                (data[24] & 0xFF)
                        | ((data[25] & 0xFF) << 8)
                        | ((data[26] & 0xFF) << 16)
                        | ((data[27] & 0xFF) << 24);
        int dataLength =
                (data[28] & 0xFF)
                        | ((data[29] & 0xFF) << 8)
                        | ((data[30] & 0xFF) << 16)
                        | ((data[31] & 0xFF) << 24);

        if (dataOffset + dataLength > data.length) {
            throw new Exception("Invalid 2IMG data bounds");
        }

        rawData = new byte[dataLength];
        System.arraycopy(data, dataOffset, rawData, 0, dataLength);

        // Typ bestimmen
        if (dataLength == DSK_SIZE || blocks == 280) {
            diskType = TYPE_525_DSK;
            proDosOrder = (imageFormat == 1);
        } else if (dataLength == NIB_SIZE) {
            diskType = TYPE_525_NIB;
        } else if (dataLength == DISK_SIZE_800K || blocks == 1600) {
            diskType = TYPE_35_800K;
            proDosOrder = true;
        } else if (dataLength == DISK_SIZE_400K || blocks == 800) {
            diskType = TYPE_35_400K;
            proDosOrder = true;
        } else {
            throw new Exception("Unknown 2IMG format");
        }

        System.out.println("IIGSDiscImage: Loaded 2IMG " + getName());
        System.out.println("  Format: " + imageFormat + " Blocks: " + blocks);
        System.out.println("  Type: " + getTypeString());
    }

    protected boolean detectProDosOrder(byte[] data) {
        if (data.length < 512) return false;

        // Prüfe auf ProDOS Boot Block Signatur
        // ProDOS: Byte 0 = $01, Byte 1 = $38 (SEC), Byte 2 = $B0 (BCS)
        if ((data[0] & 0xFF) == 0x01 && (data[1] & 0xFF) == 0x38) {
            return true;
        }

        // Dateiname prüfen
        String name = getName().toLowerCase();
        return name.endsWith(".po");
    }

    // ==================== Block-basierte Zugriffe (für 3.5" / SmartPort) ====================

    /** Liest einen 512-Byte Block. */
    public byte[] readBlock(int blockNum) {
        if (rawData == null) return null;

        int offset = blockNum * BLOCK_SIZE;
        if (offset < 0 || offset + BLOCK_SIZE > rawData.length) {
            return null;
        }

        byte[] block = new byte[BLOCK_SIZE];
        System.arraycopy(rawData, offset, block, 0, BLOCK_SIZE);
        return block;
    }

    /** Schreibt einen 512-Byte Block. */
    public boolean writeBlock(int blockNum, byte[] data) {
        if (rawData == null || data == null || data.length < BLOCK_SIZE) {
            return false;
        }

        int offset = blockNum * BLOCK_SIZE;
        if (offset < 0 || offset + BLOCK_SIZE > rawData.length) {
            return false;
        }

        System.arraycopy(data, 0, rawData, offset, BLOCK_SIZE);
        modified = true;
        return true;
    }

    /** Gibt die Anzahl der Blöcke zurück. */
    public int getTotalBlocks() {
        if (rawData == null) return 0;
        return rawData.length / BLOCK_SIZE;
    }

    // ==================== Getter ====================

    public String getTypeString() {
        switch (diskType) {
            case TYPE_525_DSK:
                return "5.25\" DSK" + (proDosOrder ? " (ProDOS)" : " (DOS)");
            case TYPE_525_NIB:
                return "5.25\" NIB";
            case TYPE_35_800K:
                return "3.5\" 800K";
            case TYPE_35_400K:
                return "3.5\" 400K";
            default:
                return "Unknown";
        }
    }

    public byte[] getRawData() {
        return rawData;
    }

    public int getDiskType() {
        return diskType;
    }

    public boolean is525Disk() {
        return diskType == TYPE_525_DSK || diskType == TYPE_525_NIB;
    }

    public boolean is35Disk() {
        return diskType == TYPE_35_800K || diskType == TYPE_35_400K;
    }

    public boolean isNibblized() {
        return diskType == TYPE_525_NIB;
    }

    public boolean isProDosOrder() {
        return proDosOrder;
    }

    public boolean isModified() {
        return modified;
    }

    // ==================== DiscImage Interface (für Kompatibilität) ====================

    @Override
    public int getSectorCount(int cylinder, int head) {
        if (head != 0) return 0;
        if (is525Disk()) {
            return (cylinder >= 0 && cylinder < TRACKS_525) ? SECTORS_PER_TRACK_525 : 0;
        }
        return 0;
    }

    @Override
    public int[] getSectorID(int cylinder, int head, int index) {
        if (head != 0) return null;
        int sectors = getSectorCount(cylinder, head);
        if (index < 0 || index >= sectors) return null;
        return new int[] {cylinder, head, index, 1};
    }

    @Override
    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        if (rawData == null || head != 0 || !is525Disk()) return null;
        if (cylinder < 0 || cylinder >= TRACKS_525) return null;
        if (r < 0 || r >= SECTORS_PER_TRACK_525) return null;

        int offset = (cylinder * SECTORS_PER_TRACK_525 + r) * SECTOR_SIZE_525;
        if (offset + SECTOR_SIZE_525 > rawData.length) return null;

        byte[] data = new byte[SECTOR_SIZE_525];
        System.arraycopy(rawData, offset, data, 0, SECTOR_SIZE_525);
        return data;
    }

    @Override
    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] data) {
        if (rawData == null || head != 0 || data == null || !is525Disk()) return;
        if (cylinder < 0 || cylinder >= TRACKS_525) return;
        if (r < 0 || r >= SECTORS_PER_TRACK_525) return;

        int offset = (cylinder * SECTORS_PER_TRACK_525 + r) * SECTOR_SIZE_525;
        if (offset + SECTOR_SIZE_525 > rawData.length) return;

        System.arraycopy(data, 0, rawData, offset, Math.min(data.length, SECTOR_SIZE_525));
        modified = true;
    }

    public void save(String filename) throws Exception {
        byte[] dataToSave;

        if (has2IMGHeader && originalData != null) {
            dataToSave = originalData.clone();
            int dataOffset =
                    (originalData[24] & 0xFF)
                            | ((originalData[25] & 0xFF) << 8)
                            | ((originalData[26] & 0xFF) << 16)
                            | ((originalData[27] & 0xFF) << 24);
            System.arraycopy(rawData, 0, dataToSave, dataOffset, rawData.length);
        } else {
            dataToSave = rawData;
        }

        try (FileOutputStream fos = new FileOutputStream(filename)) {
            fos.write(dataToSave);
        }
        modified = false;
    }

    public void save() throws Exception {
        save(getName());
    }
}
