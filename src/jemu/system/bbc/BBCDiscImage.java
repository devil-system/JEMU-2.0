/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Reads and represents the supported media image for Acorn BBC Micro.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.bbc;

import jemu.core.device.storage.floppy.*;

import java.io.*;

/**
 * Provide a BBC Model B Single Sided (SSD) or TODO: Double Sided (DSD) disc image.
 *
 * @author Richard Wilson
 */
public class BBCDiscImage extends DiscImage {

    protected byte[][][] sectors;
    protected boolean modified = false;
    protected String filePath; // Path for saving back to file

    /**
     * Creates a new BBCDiscImage from existing data.
     *
     * @param name Display name
     * @param data Raw SSD file contents
     */
    public BBCDiscImage(String name, byte[] data) {
        super(name);
        this.filePath = name;
        // 10 sectors per track assumed for now (SSD)
        sectors = new byte[80][10][256];
        int index = 0;
        for (int c = 0; c < 80; c++) {
            for (int r = 0; r < 10; r++) {
                if (index < data.length) {
                    int size = Math.min(256, data.length - index);
                    System.arraycopy(data, index, sectors[c][r], 0, size);
                    index += size;
                }
            }
        }
    }

    /**
     * Creates a new blank formatted disc image. All sectors are initialized to zero. A minimal
     * Acorn DFS catalogue is written to track 0, sectors 0 and 1.
     *
     * @param name Display name / file path
     * @param tracks Number of tracks (typically 40 or 80)
     * @param sectorsPerTrack Number of sectors per track (typically 10)
     * @param sectorSize Sector size in bytes (typically 256)
     * @return A new blank BBCDiscImage
     */
    public static BBCDiscImage createNew(
            String name, int tracks, int sectorsPerTrack, int sectorSize) {
        byte[] data = new byte[tracks * sectorsPerTrack * sectorSize];

        if (sectorSize >= 256 && sectorsPerTrack >= 2) {
            // Fill sector 0 title area with spaces
            for (int i = 0; i < 8; i++) {
                data[i] = 0x20;
            }
            // Sector 1 at offset 256
            for (int i = 0; i < 4; i++) {
                data[256 + i] = 0x20;
            }
            data[256 + 4] = 0x00; // Write counter
            data[256 + 5] = 0x00; // 0 catalogue entries
            int totalSectors = tracks * sectorsPerTrack;
            data[256 + 6] = (byte) ((totalSectors >> 8) & 0x03);
            data[256 + 7] = (byte) (totalSectors & 0xFF);
        }

        BBCDiscImage image = new BBCDiscImage(name, data);
        image.filePath = name;
        image.modified = true;
        return image;
    }

    /**
     * Creates a new blank 80-track, 10 sectors/track, 256 bytes/sector disc.
     *
     * @param name File path / display name
     * @return A new blank BBCDiscImage
     */
    public static BBCDiscImage createNew(String name) {
        return createNew(name, 80, 10, 256);
    }

    /** Set the file path for saving. */
    public void setFilePath(String path) {
        this.filePath = path;
    }

    /** Get the file path. */
    public String getFilePath() {
        return filePath;
    }

    /** Check if the disc image has been modified since last save. */
    public boolean isModified() {
        return modified;
    }

    /** Clear the modified flag (e.g. after saving). */
    public void clearModified() {
        modified = false;
    }

    @Override
    public int[] getSectorID(int cylinder, int head, int index) {
        return new int[] {0, 0, 0, 0};
    }

    @Override
    public int getSectorCount(int cylinder, int head) {
        return (cylinder >= 0 && cylinder < sectors.length) ? sectors[cylinder].length : 0;
    }

    @Override
    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        if (cylinder >= 0 && cylinder < sectors.length && r >= 0 && r < sectors[cylinder].length) {
            return sectors[cylinder][r];
        }
        return null;
    }

    @Override
    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] data) {
        if (cylinder >= 0 && cylinder < sectors.length && r >= 0 && r < sectors[cylinder].length) {
            byte[] sectorData = new byte[256];
            int copyLen = Math.min(data.length, 256);
            System.arraycopy(data, 0, sectorData, 0, copyLen);
            sectors[cylinder][r] = sectorData;
            modified = true;

            // Auto-save to host file after each sector write
            if (filePath != null && !filePath.isEmpty()) {
                try {
                    save();
                } catch (IOException ex) {
                    System.err.println("Auto-save failed: " + ex.getMessage());
                }
            }
        }
    }

    /**
     * Convert the disc image back to a raw byte array (SSD format).
     *
     * @return Raw disc image data
     */
    public byte[] toByteArray() {
        int totalSize = sectors.length * sectors[0].length * 256;
        byte[] data = new byte[totalSize];
        int index = 0;
        for (int c = 0; c < sectors.length; c++) {
            for (int r = 0; r < sectors[c].length; r++) {
                System.arraycopy(sectors[c][r], 0, data, index, 256);
                index += 256;
            }
        }
        return data;
    }

    /**
     * Save the disc image to the specified file.
     *
     * @param file The file to save to
     * @throws IOException If an I/O error occurs
     */
    public void save(File file) throws IOException {
        byte[] data = toByteArray();
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(data);
            fos.flush();
        }
        filePath = file.getAbsolutePath();
        modified = false;
        System.out.println("Disc image saved: " + filePath + " (" + data.length + " bytes)");
    }

    /**
     * Save the disc image to the current file path.
     *
     * @throws IOException If an I/O error occurs or no path is set
     */
    public void save() throws IOException {
        if (filePath == null || filePath.isEmpty()) {
            throw new IOException("No file path set for disc image");
        }
        save(new File(filePath));
    }

    /**
     * Save the disc image to a new file path (Save As).
     *
     * @param path The new file path
     * @throws IOException If an I/O error occurs
     */
    public void saveAs(String path) throws IOException {
        save(new File(path));
    }
}
