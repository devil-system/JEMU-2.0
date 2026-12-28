/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Handles D64 disk image files with full read/write support.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// D64DiscImage.java
package jemu.system.c64;

import java.io.*;
import java.util.*;

/**
 * Handles D64 disk image files with full read/write support.
 *
 * <p>D64 Format: - 35 tracks (or 40 for extended) - Variable sectors per track - 256 bytes per
 * sector - Track 18 = Directory + BAM
 *
 * <p>Auto-Save: When enabled, changes are automatically written to disk.
 */
public class D64DiscImage {

    public int getLastTrackOfFile(DirEntry entry) {
        if (entry == null || !isLoaded()) {
            return -1;
        }

        int track = entry.startTrack;
        int sector = entry.startSector;
        int lastTrack = track;
        int maxChain = 800; // Schutz vor Endlosschleife

        while (track != 0 && maxChain-- > 0) {
            lastTrack = track;
            byte[] sectorData = readSector(track, sector);
            if (sectorData == null) {
                break;
            }

            int nextTrack = sectorData[0] & 0xFF;
            int nextSector = sectorData[1] & 0xFF;

            if (nextTrack == 0) {
                break; // Letzter Sektor der Datei
            }
            track = nextTrack;
            sector = nextSector;
        }

        return lastTrack;
    }

    /** Gets raw PETSCII bytes of disk name (for C64 rendering). */
    public byte[] getDiskNameRaw() {
        if (!this.isLoaded()) {
            return new byte[16];
        }

        byte[] sector = readSector(18, 0);
        byte[] name = new byte[16];
        System.arraycopy(sector, 0x90, name, 0, 16);
        return name;
    }

    /** Gets raw PETSCII bytes of disk ID (for C64 rendering). */
    public byte[] getDiskIDRaw() {
        if (!this.isLoaded()) {
            return new byte[5];
        }

        byte[] sector = readSector(18, 0);
        byte[] id = new byte[5];
        System.arraycopy(sector, 0xA2, id, 0, 5);
        return id;
    }

    // Sectors per track for standard 1541
    public static final int[] SECTORS_PER_TRACK = {
        0, // Track 0 doesn't exist
        21,
        21,
        21,
        21,
        21,
        21,
        21,
        21,
        21,
        21,
        21,
        21,
        21,
        21,
        21,
        21,
        21, // 1-17
        19,
        19,
        19,
        19,
        19,
        19,
        19, // 18-24
        18,
        18,
        18,
        18,
        18,
        18, // 25-30
        17,
        17,
        17,
        17,
        17, // 31-35
        17,
        17,
        17,
        17,
        17 // 36-40 (extended)
    };

    // Sector offset for each track
    protected static final int[] TRACK_OFFSET = new int[41];

    static {
        int offset = 0;
        for (int t = 0; t <= 40; t++) {
            TRACK_OFFSET[t] = offset;
            if (t > 0 && t <= 40) {
                offset += SECTORS_PER_TRACK[t];
            }
        }
    }

    public static final int DEFAULT_INTERLEAVE = 10;
    public static final int SECTOR_SIZE = 256;
    public static final int DIR_TRACK = 18;
    public static final int DIR_SECTOR = 1;
    public static final int BAM_TRACK = 18;
    public static final int BAM_SECTOR = 0;
    public static final int DIR_ENTRIES_PER_SECTOR = 8;
    public static final int DIR_ENTRY_SIZE = 32;

    // BAM offsets
    public static final int BAM_DIR_TRACK = 0x00;
    public static final int BAM_DIR_SECTOR = 0x01;
    public static final int BAM_DOS_VERSION = 0x02;
    public static final int BAM_ENTRIES = 0x04;
    public static final int BAM_DISK_NAME = 0x90;
    public static final int BAM_DISK_ID = 0xA2;
    public static final int BAM_DOS_TYPE = 0xA5;

    // File types
    public static final int FILE_DEL = 0;
    public static final int FILE_SEQ = 1;
    public static final int FILE_PRG = 2;
    public static final int FILE_USR = 3;
    public static final int FILE_REL = 4;

    public static final String[] FILE_TYPE_NAMES = {"DEL", "SEQ", "PRG", "USR", "REL"};

    /** Directory entry. */
    public static class DirEntry {

        public byte[] filenameRaw;
        public int fileType;
        public boolean locked;
        public boolean closed;
        public int startTrack;
        public int startSector;
        public String filename;
        public int sizeInBlocks;

        // For REL files
        public int sideTrack;
        public int sideSector;
        public int recordLength;

        // Internal: position in directory
        public int dirTrack;
        public int dirSector;
        public int dirIndex;

        public String getTypeString() {
            StringBuilder sb = new StringBuilder();
            if (!closed) {
                sb.append("*");
            }
            if (fileType >= 0 && fileType < FILE_TYPE_NAMES.length) {
                sb.append(FILE_TYPE_NAMES[fileType]);
            } else {
                sb.append("???");
            }
            if (locked) {
                sb.append("<");
            }
            return sb.toString();
        }

        @Override
        public String toString() {
            return String.format(
                    "%-16s %s %4d", "\"" + filename + "\"", getTypeString(), sizeInBlocks);
        }
    }

    protected byte[] data;
    protected int numTracks;
    protected String diskName;
    protected String diskID;
    protected DirEntry[] directory;
    protected boolean hasErrorInfo;
    protected boolean modified = false;
    protected String sourceFilename;

    // Auto-Save functionality
    protected boolean autoSave = true;
    protected boolean autoSaveInProgress = false;

    public D64DiscImage() {
        reset();
    }

    public void reset() {
        data = null;
        numTracks = 0;
        diskName = "";
        diskID = "";
        directory = null;
        hasErrorInfo = false;
        modified = false;
        sourceFilename = null;
    }

    // ==================== Auto-Save ====================
    public boolean isAutoSave() {
        return autoSave;
    }

    public void setAutoSave(boolean autoSave) {
        this.autoSave = autoSave;
        System.out.println("D64 Auto-Save: " + (autoSave ? "ENABLED" : "DISABLED"));
    }

    protected void performAutoSave() {
        if (!autoSave || sourceFilename == null || autoSaveInProgress) {
            return;
        }

        autoSaveInProgress = true;
        try {
            FileOutputStream fos = new FileOutputStream(sourceFilename);
            try {
                fos.write(data);
                System.out.println("D64 auto-saved: " + sourceFilename);
            } finally {
                fos.close();
            }
        } catch (IOException e) {
            System.err.println("D64 auto-save FAILED: " + e.getMessage());
        } finally {
            autoSaveInProgress = false;
        }
    }

    // ==================== Loading ====================
    /** Loads a D64 file. */
    public void load(String filename) throws Exception {
        this.sourceFilename = filename;
        FileInputStream fis = new FileInputStream(filename);
        try {
            load(fis, filename);
            modified = false;
        } finally {
            fis.close();
        }
    }

    /** Loads a D64 file from InputStream. */
    public void load(InputStream in, String filename) throws Exception {
        reset();
        this.sourceFilename = filename;

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) != -1) {
            baos.write(buffer, 0, read);
        }
        data = baos.toByteArray();

        int size = data.length;
        if (size == 174848) {
            numTracks = 35;
            hasErrorInfo = false;
        } else if (size == 175531) {
            numTracks = 35;
            hasErrorInfo = true;
        } else if (size == 196608) {
            numTracks = 40;
            hasErrorInfo = false;
        } else if (size == 197376) {
            numTracks = 40;
            hasErrorInfo = true;
        } else {
            throw new Exception("Invalid D64 file size: " + size);
        }

        System.out.println(
                "D64 loaded: "
                        + numTracks
                        + " tracks, "
                        + (hasErrorInfo ? "with" : "no")
                        + " error info");

        byte[] bam = readSector(BAM_TRACK, BAM_SECTOR);
        if (bam != null) {
            diskName = readPETSCII(bam, BAM_DISK_NAME, 16);
            diskID = readPETSCII(bam, BAM_DISK_ID, 5);
            System.out.println("Disk: \"" + diskName + "\" " + diskID);
        }

        readDirectory();
    }

    /**
     * Loads a D64 image from raw sector data. Used by D64DiskImage.toD64File() for converting
     * between formats.
     *
     * @param rawData the raw sector data (174848 bytes for 35 tracks)
     * @param filename optional source filename for auto-save (may be null)
     */
    public void loadFromRawData(byte[] rawData, String filename) {
        reset();

        if (rawData == null || rawData.length == 0) {
            return;
        }

        this.sourceFilename = filename;

        int size = rawData.length;
        if (size >= 196608) {
            numTracks = 40;
            hasErrorInfo = size > 196608;
        } else if (size >= 174848) {
            numTracks = 35;
            hasErrorInfo = size > 174848;
        } else {
            // Partial data - assume 35 tracks, pad with zeros
            numTracks = 35;
            hasErrorInfo = false;
        }

        // Calculate expected data size (without error info)
        int expectedSize = 0;
        for (int t = 1; t <= numTracks; t++) {
            expectedSize += SECTORS_PER_TRACK[t] * SECTOR_SIZE;
        }

        // Copy data, padding if necessary
        data = new byte[expectedSize];
        System.arraycopy(rawData, 0, data, 0, Math.min(rawData.length, expectedSize));

        // Read BAM info
        byte[] bam = readSector(BAM_TRACK, BAM_SECTOR);
        if (bam != null) {
            diskName = readPETSCII(bam, BAM_DISK_NAME, 16);
            diskID = readPETSCII(bam, BAM_DISK_ID, 5);
        }

        // Read directory
        readDirectory();

        modified = false;

        System.out.println(
                "D64 loaded from raw data: \""
                        + diskName
                        + "\" "
                        + diskID
                        + " ("
                        + numTracks
                        + " tracks, "
                        + data.length
                        + " bytes)");
    }

    /**
     * Creates a D64DiscImage from raw sector data with a given number of tracks. Convenience method
     * for explicit track count.
     */
    public void loadFromRawData(byte[] rawData, int tracks, String filename) {
        reset();

        if (rawData == null || rawData.length == 0) {
            return;
        }

        this.sourceFilename = filename;
        this.numTracks = tracks;
        this.hasErrorInfo = false;

        int expectedSize = 0;
        for (int t = 1; t <= numTracks; t++) {
            expectedSize += SECTORS_PER_TRACK[t] * SECTOR_SIZE;
        }

        data = new byte[expectedSize];
        System.arraycopy(rawData, 0, data, 0, Math.min(rawData.length, expectedSize));

        byte[] bam = readSector(BAM_TRACK, BAM_SECTOR);
        if (bam != null) {
            diskName = readPETSCII(bam, BAM_DISK_NAME, 16);
            diskID = readPETSCII(bam, BAM_DISK_ID, 5);
        }

        readDirectory();
        modified = false;
    }

    // ==================== Sector Access ====================
    /** Calculates byte offset for a track/sector. */
    public int getSectorOffset(int track, int sector) {
        if (track < 1 || track > numTracks) {
            return -1;
        }
        if (sector < 0 || sector >= SECTORS_PER_TRACK[track]) {
            return -1;
        }
        return (TRACK_OFFSET[track] + sector) * SECTOR_SIZE;
    }

    /** Reads a sector. */
    public byte[] readSector(int track, int sector) {
        int offset = getSectorOffset(track, sector);
        if (offset < 0 || data == null || offset + SECTOR_SIZE > data.length) {
            return null;
        }
        byte[] sectorData = new byte[SECTOR_SIZE];
        System.arraycopy(data, offset, sectorData, 0, SECTOR_SIZE);
        return sectorData;
    }

    /** Writes a sector. */
    public boolean writeSector(int track, int sector, byte[] sectorData) {
        int offset = getSectorOffset(track, sector);
        if (offset < 0 || data == null || offset + SECTOR_SIZE > data.length) {
            return false;
        }
        System.arraycopy(sectorData, 0, data, offset, Math.min(sectorData.length, SECTOR_SIZE));
        modified = true;
        performAutoSave();
        return true;
    }

    // ==================== BAM Operations ====================
    /** Checks if a sector is free in the BAM. */
    public boolean isSectorFree(int track, int sector) {
        if (track < 1 || track > numTracks) {
            return false;
        }
        if (sector < 0 || sector >= SECTORS_PER_TRACK[track]) {
            return false;
        }

        byte[] bam = readSector(BAM_TRACK, BAM_SECTOR);
        if (bam == null) {
            return false;
        }

        int bamOffset = BAM_ENTRIES + (track - 1) * 4;
        int byteIndex = 1 + (sector / 8);
        int bitMask = 1 << (sector % 8);

        return (bam[bamOffset + byteIndex] & bitMask) != 0;
    }

    /** Allocates a sector in the BAM. */
    public boolean allocateSector(int track, int sector) {
        if (track < 1 || track > numTracks) {
            return false;
        }
        if (sector < 0 || sector >= SECTORS_PER_TRACK[track]) {
            return false;
        }

        byte[] bam = readSector(BAM_TRACK, BAM_SECTOR);
        if (bam == null) {
            return false;
        }

        int bamOffset = BAM_ENTRIES + (track - 1) * 4;
        int byteIndex = 1 + (sector / 8);
        int bitMask = 1 << (sector % 8);

        if ((bam[bamOffset + byteIndex] & bitMask) == 0) {
            return false; // Already allocated
        }

        bam[bamOffset + byteIndex] &= ~bitMask;
        bam[bamOffset]--;

        writeSector(BAM_TRACK, BAM_SECTOR, bam);
        return true;
    }

    /** Frees a sector in the BAM. */
    public boolean freeSector(int track, int sector) {
        if (track < 1 || track > numTracks) {
            return false;
        }
        if (sector < 0 || sector >= SECTORS_PER_TRACK[track]) {
            return false;
        }

        byte[] bam = readSector(BAM_TRACK, BAM_SECTOR);
        if (bam == null) {
            return false;
        }

        int bamOffset = BAM_ENTRIES + (track - 1) * 4;
        int byteIndex = 1 + (sector / 8);
        int bitMask = 1 << (sector % 8);

        if ((bam[bamOffset + byteIndex] & bitMask) != 0) {
            return true; // Already free
        }

        bam[bamOffset + byteIndex] |= bitMask;
        bam[bamOffset]++;

        writeSector(BAM_TRACK, BAM_SECTOR, bam);
        return true;
    }

    /** Finds a free sector on a given track. */
    public int findFreeSectorOnTrack(int track) {
        if (track < 1 || track > numTracks) {
            return -1;
        }
        if (track == DIR_TRACK) {
            return -1;
        }

        for (int s = 0; s < SECTORS_PER_TRACK[track]; s++) {
            if (isSectorFree(track, s)) {
                return s;
            }
        }
        return -1;
    }

    /** Finds a free sector, starting from given track with interleave. */
    public int[] findFreeSector(int startTrack, int lastSector) {
        // Try current track first with interleave
        if (startTrack >= 1 && startTrack <= numTracks && startTrack != DIR_TRACK) {
            int sector = (lastSector + DEFAULT_INTERLEAVE) % SECTORS_PER_TRACK[startTrack];
            for (int i = 0; i < SECTORS_PER_TRACK[startTrack]; i++) {
                if (isSectorFree(startTrack, sector)) {
                    return new int[] {startTrack, sector};
                }
                sector = (sector + 1) % SECTORS_PER_TRACK[startTrack];
            }
        }

        // Search outward from directory track
        for (int delta = 1; delta <= numTracks; delta++) {
            int track = DIR_TRACK - delta;
            if (track >= 1) {
                int sector = findFreeSectorOnTrack(track);
                if (sector >= 0) {
                    return new int[] {track, sector};
                }
            }

            track = DIR_TRACK + delta;
            if (track <= numTracks) {
                int sector = findFreeSectorOnTrack(track);
                if (sector >= 0) {
                    return new int[] {track, sector};
                }
            }
        }

        return null;
    }

    /** Gets the number of free blocks on the disk. */
    public int getBlocksFree() {
        byte[] bam = readSector(BAM_TRACK, BAM_SECTOR);
        if (bam == null) {
            return 0;
        }

        int free = 0;
        for (int track = 1; track <= numTracks; track++) {
            if (track == DIR_TRACK) {
                continue;
            }
            int bamOffset = BAM_ENTRIES + (track - 1) * 4;
            free += bam[bamOffset] & 0xFF;
        }
        return free;
    }

    // ==================== Directory ====================
    /** Reads the directory. */
    protected void readDirectory() {
        ArrayList<DirEntry> entries = new ArrayList<DirEntry>();

        int track = DIR_TRACK;
        int sector = DIR_SECTOR;
        int safety = 0;

        while (track != 0 && safety++ < 20) {
            byte[] sec = readSector(track, sector);
            if (sec == null) {
                break;
            }

            int nextTrack = sec[0] & 0xFF;
            int nextSector = sec[1] & 0xFF;

            for (int i = 0; i < DIR_ENTRIES_PER_SECTOR; i++) {
                int offset = i * DIR_ENTRY_SIZE;

                int fileType = sec[offset + 2] & 0xFF;
                if (fileType == 0) {
                    continue;
                }

                DirEntry entry = new DirEntry();
                entry.fileType = fileType & 0x07;
                entry.locked = (fileType & 0x40) != 0;
                entry.closed = (fileType & 0x80) != 0;
                entry.startTrack = sec[offset + 3] & 0xFF;
                entry.startSector = sec[offset + 4] & 0xFF;

                // Store raw PETSCII filename bytes for C64-style rendering
                entry.filenameRaw = new byte[16];
                System.arraycopy(sec, offset + 5, entry.filenameRaw, 0, 16);

                // Also store converted string version
                entry.filename = readPETSCII(sec, offset + 5, 16);

                entry.sideTrack = sec[offset + 21] & 0xFF;
                entry.sideSector = sec[offset + 22] & 0xFF;
                entry.recordLength = sec[offset + 23] & 0xFF;
                entry.sizeInBlocks = (sec[offset + 30] & 0xFF) | ((sec[offset + 31] & 0xFF) << 8);

                entry.dirTrack = track;
                entry.dirSector = sector;
                entry.dirIndex = i;

                entries.add(entry);
            }

            track = nextTrack;
            sector = nextSector;
        }

        directory = entries.toArray(new DirEntry[0]);
    }

    /** Finds a free directory entry slot. */
    protected int[] findFreeDirEntry() {
        int track = DIR_TRACK;
        int sector = DIR_SECTOR;
        int safety = 0;

        while (track != 0 && safety++ < 20) {
            byte[] sec = readSector(track, sector);
            if (sec == null) {
                break;
            }

            int nextTrack = sec[0] & 0xFF;
            int nextSector = sec[1] & 0xFF;

            for (int i = 0; i < DIR_ENTRIES_PER_SECTOR; i++) {
                int offset = i * DIR_ENTRY_SIZE;
                int fileType = sec[offset + 2] & 0xFF;

                if (fileType == 0) {
                    return new int[] {track, sector, i};
                }
            }

            if (nextTrack == 0) {
                // Need to allocate a new directory sector
                for (int s = 0; s < SECTORS_PER_TRACK[DIR_TRACK]; s++) {
                    if (s != BAM_SECTOR && isSectorFree(DIR_TRACK, s)) {
                        allocateSector(DIR_TRACK, s);

                        // Link from current last sector
                        sec[0] = (byte) DIR_TRACK;
                        sec[1] = (byte) s;
                        writeSector(track, sector, sec);

                        // Initialize new sector
                        byte[] newSec = new byte[SECTOR_SIZE];
                        newSec[0] = 0;
                        newSec[1] = (byte) 0xFF;
                        writeSector(DIR_TRACK, s, newSec);

                        return new int[] {DIR_TRACK, s, 0};
                    }
                }
                return null; // Directory full
            }

            track = nextTrack;
            sector = nextSector;
        }

        return null;
    }

    /** Writes a directory entry. */
    protected boolean writeDirEntry(int track, int sector, int index, DirEntry entry) {
        byte[] sec = readSector(track, sector);
        if (sec == null) {
            return false;
        }

        int offset = index * DIR_ENTRY_SIZE;

        int fileType = entry.fileType;
        if (entry.locked) {
            fileType |= 0x40;
        }
        if (entry.closed) {
            fileType |= 0x80;
        }
        sec[offset + 2] = (byte) fileType;

        sec[offset + 3] = (byte) entry.startTrack;
        sec[offset + 4] = (byte) entry.startSector;

        byte[] nameBytes = stringToPETSCII(entry.filename, 16);
        System.arraycopy(nameBytes, 0, sec, offset + 5, 16);

        sec[offset + 21] = (byte) entry.sideTrack;
        sec[offset + 22] = (byte) entry.sideSector;
        sec[offset + 23] = (byte) entry.recordLength;

        sec[offset + 30] = (byte) (entry.sizeInBlocks & 0xFF);
        sec[offset + 31] = (byte) ((entry.sizeInBlocks >> 8) & 0xFF);

        return writeSector(track, sector, sec);
    }

    // ==================== File Operations ====================
    /** Finds a file by name. */
    public DirEntry findFile(String name) {
        if (directory == null) {
            return null;
        }

        String searchName = name.toUpperCase().trim();
        boolean hasWildcard = searchName.contains("*") || searchName.contains("?");

        for (DirEntry entry : directory) {
            if (entry.fileType == FILE_DEL) {
                continue;
            }

            String entryName = entry.filename.toUpperCase();

            if (hasWildcard) {
                if (matchWildcard(searchName, entryName)) {
                    return entry;
                }
            } else if (entryName.equals(searchName)) {
                return entry;
            }
        }
        return null;
    }

    /** Simple wildcard matching. */
    protected boolean matchWildcard(String pattern, String name) {
        int starPos = pattern.indexOf('*');
        if (starPos >= 0) {
            return name.startsWith(pattern.substring(0, starPos));
        }

        if (pattern.length() != name.length()) {
            return false;
        }
        for (int i = 0; i < pattern.length(); i++) {
            char p = pattern.charAt(i);
            if (p != '?' && p != name.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /** Reads a file's data. */
    public byte[] readFile(DirEntry entry) {
        if (entry == null) {
            return null;
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int track = entry.startTrack;
        int sector = entry.startSector;
        int safety = 0;

        while (track != 0 && safety++ < 800) {
            byte[] sec = readSector(track, sector);
            if (sec == null) {
                break;
            }

            int nextTrack = sec[0] & 0xFF;
            int nextSector = sec[1] & 0xFF;

            if (nextTrack == 0) {
                // Last sector - nextSector contains byte count
                int bytesUsed = nextSector;
                if (bytesUsed > 1) {
                    baos.write(sec, 2, bytesUsed - 1);
                }
            } else {
                baos.write(sec, 2, 254);
            }

            track = nextTrack;
            sector = nextSector;
        }

        return baos.toByteArray();
    }

    /** Reads a file by name. */
    public byte[] readFile(String filename) {
        return readFile(findFile(filename));
    }

    /** Saves a file to the disk image. */
    public boolean saveFile(String filename, byte[] fileData, int fileType) {
        if (data == null) {
            return false;
        }
        if (filename == null || filename.isEmpty()) {
            return false;
        }
        if (fileData == null || fileData.length == 0) {
            return false;
        }

        if (filename.length() > 16) {
            filename = filename.substring(0, 16);
        }
        filename = filename.toUpperCase();

        System.out.println("D64 saveFile: \"" + filename + "\", " + fileData.length + " bytes");

        // Delete existing file with same name
        DirEntry existing = findFile(filename);
        if (existing != null) {
            if (!deleteFile(existing)) {
                System.out.println("  Failed to delete existing file");
                return false;
            }
        }

        int blocksNeeded = (fileData.length + 253) / 254;

        if (blocksNeeded > getBlocksFree()) {
            System.out.println("  Disk full! Need " + blocksNeeded + ", have " + getBlocksFree());
            return false;
        }

        int[] dirSlot = findFreeDirEntry();
        if (dirSlot == null) {
            System.out.println("  Directory full!");
            return false;
        }

        int firstTrack = 0, firstSector = 0;
        int currentTrack = 0, currentSector = 0;
        int prevTrack = 0, prevSector = 0;
        int dataOffset = 0;
        int blocksWritten = 0;

        while (dataOffset < fileData.length) {
            int[] freeSector = findFreeSector(currentTrack > 0 ? currentTrack : 17, currentSector);
            if (freeSector == null) {
                System.out.println("  Disk full during write!");
                return false;
            }

            currentTrack = freeSector[0];
            currentSector = freeSector[1];

            if (firstTrack == 0) {
                firstTrack = currentTrack;
                firstSector = currentSector;
            }

            if (!allocateSector(currentTrack, currentSector)) {
                System.out.println("  Failed to allocate sector!");
                return false;
            }

            // Update previous sector's chain link
            if (prevTrack != 0) {
                byte[] prevSec = readSector(prevTrack, prevSector);
                if (prevSec != null) {
                    prevSec[0] = (byte) currentTrack;
                    prevSec[1] = (byte) currentSector;
                    writeSector(prevTrack, prevSector, prevSec);
                }
            }

            // Write data to this sector
            byte[] sectorData = new byte[SECTOR_SIZE];
            int bytesToWrite = Math.min(254, fileData.length - dataOffset);

            if (dataOffset + bytesToWrite >= fileData.length) {
                // Last sector
                sectorData[0] = 0;
                sectorData[1] = (byte) (bytesToWrite + 1);
            } else {
                // Not last - will be updated when next sector is known
                sectorData[0] = 0;
                sectorData[1] = 0;
            }

            System.arraycopy(fileData, dataOffset, sectorData, 2, bytesToWrite);
            writeSector(currentTrack, currentSector, sectorData);

            dataOffset += bytesToWrite;
            blocksWritten++;

            prevTrack = currentTrack;
            prevSector = currentSector;
        }

        // Create directory entry
        DirEntry newEntry = new DirEntry();
        newEntry.fileType = fileType;
        newEntry.locked = false;
        newEntry.closed = true;
        newEntry.startTrack = firstTrack;
        newEntry.startSector = firstSector;
        newEntry.filename = filename;
        newEntry.sizeInBlocks = blocksWritten;
        newEntry.dirTrack = dirSlot[0];
        newEntry.dirSector = dirSlot[1];
        newEntry.dirIndex = dirSlot[2];

        if (!writeDirEntry(dirSlot[0], dirSlot[1], dirSlot[2], newEntry)) {
            System.out.println("  Failed to write directory entry!");
            return false;
        }

        readDirectory();

        System.out.println(
                "  Saved "
                        + blocksWritten
                        + " blocks, starting at T"
                        + firstTrack
                        + "/S"
                        + firstSector);
        return true;
    }

    /** Deletes a file (scratches it). */
    public boolean deleteFile(DirEntry entry) {
        if (entry == null) {
            return false;
        }

        System.out.println("D64 deleteFile: \"" + entry.filename + "\"");

        // Free all sectors in the chain
        int track = entry.startTrack;
        int sector = entry.startSector;
        int freedBlocks = 0;
        int safety = 0;

        while (track != 0 && safety++ < 800) {
            byte[] sec = readSector(track, sector);
            if (sec == null) {
                break;
            }

            int nextTrack = sec[0] & 0xFF;
            int nextSector = sec[1] & 0xFF;

            freeSector(track, sector);
            freedBlocks++;

            track = nextTrack;
            sector = nextSector;
        }

        // Clear directory entry
        byte[] dirSec = readSector(entry.dirTrack, entry.dirSector);
        if (dirSec != null) {
            int offset = entry.dirIndex * DIR_ENTRY_SIZE;
            dirSec[offset + 2] = 0; // File type = DEL (deleted)
            writeSector(entry.dirTrack, entry.dirSector, dirSec);
        }

        readDirectory();

        System.out.println("  Freed " + freedBlocks + " blocks");
        return true;
    }

    /** Deletes a file by name. */
    public boolean deleteFile(String filename) {
        return deleteFile(findFile(filename));
    }

    /** Renames a file. */
    public boolean renameFile(String oldName, String newName) {
        DirEntry entry = findFile(oldName);
        if (entry == null) {
            return false;
        }

        // Check if new name already exists
        if (findFile(newName) != null) {
            return false;
        }

        entry.filename = newName.toUpperCase();
        if (entry.filename.length() > 16) {
            entry.filename = entry.filename.substring(0, 16);
        }

        boolean result = writeDirEntry(entry.dirTrack, entry.dirSector, entry.dirIndex, entry);
        if (result) {
            readDirectory();
        }
        return result;
    }

    // ==================== Formatting ====================
    /** Creates a new formatted disk image. */
    public void formatDisk(String name, String id) {
        numTracks = 35;
        hasErrorInfo = false;

        // Calculate total size
        int totalSectors = 0;
        for (int t = 1; t <= numTracks; t++) {
            totalSectors += SECTORS_PER_TRACK[t];
        }
        data = new byte[totalSectors * SECTOR_SIZE];

        // Initialize BAM
        byte[] bam = new byte[SECTOR_SIZE];
        bam[BAM_DIR_TRACK] = DIR_TRACK;
        bam[BAM_DIR_SECTOR] = DIR_SECTOR;
        bam[BAM_DOS_VERSION] = 'A';
        bam[0x03] = 0;

        // Set all sectors as free
        for (int track = 1; track <= numTracks; track++) {
            int bamOffset = BAM_ENTRIES + (track - 1) * 4;
            int sectors = SECTORS_PER_TRACK[track];

            bam[bamOffset] = (byte) sectors;

            for (int s = 0; s < sectors; s++) {
                int byteIndex = 1 + (s / 8);
                int bitMask = 1 << (s % 8);
                bam[bamOffset + byteIndex] |= bitMask;
            }
        }

        // Disk name
        diskName = name.toUpperCase();
        if (diskName.length() > 16) {
            diskName = diskName.substring(0, 16);
        }
        byte[] nameBytes = stringToPETSCII(diskName, 16);
        System.arraycopy(nameBytes, 0, bam, BAM_DISK_NAME, 16);

        // Disk ID
        diskID = id.toUpperCase();
        if (diskID.length() > 2) {
            diskID = diskID.substring(0, 2);
        }
        bam[BAM_DISK_ID] = (byte) (diskID.length() > 0 ? diskID.charAt(0) : '0');
        bam[BAM_DISK_ID + 1] = (byte) (diskID.length() > 1 ? diskID.charAt(1) : '0');

        // Padding bytes
        bam[0xA0] = (byte) 0xA0;
        bam[0xA1] = (byte) 0xA0;
        bam[0xA4] = (byte) 0xA0;

        // DOS type
        bam[BAM_DOS_TYPE] = '2';
        bam[BAM_DOS_TYPE + 1] = 'A';

        for (int i = 0xA7; i <= 0xAA; i++) {
            bam[i] = (byte) 0xA0;
        }

        // Write BAM and allocate it
        writeSector(BAM_TRACK, BAM_SECTOR, bam);
        allocateSector(BAM_TRACK, BAM_SECTOR);

        // Initialize first directory sector
        byte[] dirSec = new byte[SECTOR_SIZE];
        dirSec[0] = 0;
        dirSec[1] = (byte) 0xFF;
        writeSector(DIR_TRACK, DIR_SECTOR, dirSec);
        allocateSector(DIR_TRACK, DIR_SECTOR);

        // Re-read BAM info
        byte[] checkBam = readSector(BAM_TRACK, BAM_SECTOR);
        if (checkBam != null) {
            this.diskName = readPETSCII(checkBam, BAM_DISK_NAME, 16);
            this.diskID = readPETSCII(checkBam, BAM_DISK_ID, 5);
        }

        directory = new DirEntry[0];
        modified = true;

        System.out.println(
                "Formatted disk: \""
                        + diskName
                        + "\" "
                        + diskID
                        + ", "
                        + getBlocksFree()
                        + " blocks free");
    }

    // ==================== Saving ====================
    /** Saves the disk image to a file (explicit save). */
    public boolean save(String filename) throws IOException {
        if (data == null) {
            return false;
        }

        FileOutputStream fos = new FileOutputStream(filename);
        try {
            fos.write(data);
            modified = false;
            sourceFilename = filename;
            System.out.println("D64 saved: " + filename);
            return true;
        } finally {
            fos.close();
        }
    }

    /** Saves to original filename (explicit save). */
    public boolean save() throws IOException {
        if (sourceFilename == null) {
            return false;
        }
        return save(sourceFilename);
    }

    /** Sets the source filename for auto-save functionality. */
    public void setSourceFilename(String filename) {
        this.sourceFilename = filename;
        System.out.println("D64 source filename set: " + filename);
    }

    // ==================== PETSCII Conversion ====================
    protected String readPETSCII(byte[] data, int offset, int maxLen) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < maxLen && offset + i < data.length; i++) {
            int c = data[offset + i] & 0xFF;
            if (c == 0xA0) {
                break;
            }
            if (c >= 0x41 && c <= 0x5A) {
                sb.append((char) (c + 32)); // PETSCII uppercase -> ASCII lowercase
            } else if (c >= 0xC1 && c <= 0xDA) {
                sb.append((char) (c - 0x80)); // Shifted uppercase
            } else if (c >= 32 && c < 127) {
                sb.append((char) c);
            }
        }
        return sb.toString().trim();
    }

    protected byte[] stringToPETSCII(String s, int length) {
        byte[] result = new byte[length];
        Arrays.fill(result, (byte) 0xA0);

        for (int i = 0; i < s.length() && i < length; i++) {
            char c = s.charAt(i);
            if (c >= 'a' && c <= 'z') {
                result[i] = (byte) (c - 32); // ASCII lowercase -> PETSCII uppercase
            } else if (c >= 'A' && c <= 'Z') {
                result[i] = (byte) c;
            } else if (c >= 32 && c < 127) {
                result[i] = (byte) c;
            }
        }
        return result;
    }

    // ==================== Directory Listing ====================
    /** Gets the directory listing as string array. */
    public String[] getDirectoryListing() {
        if (directory == null) {
            return new String[0];
        }

        ArrayList<String> lines = new ArrayList<String>();
        lines.add("0 \"" + diskName + "\" " + diskID);

        for (DirEntry entry : directory) {
            if (entry.fileType != FILE_DEL && entry.closed) {
                lines.add(
                        String.format(
                                "%d \"%s\" %s",
                                entry.sizeInBlocks, entry.filename, entry.getTypeString()));
            }
        }

        lines.add(getBlocksFree() + " BLOCKS FREE.");

        return lines.toArray(new String[0]);
    }

    /** Prints the directory. */
    public void printDirectory() {
        for (String line : getDirectoryListing()) {
            System.out.println(line);
        }
    }

    // ==================== Getters ====================
    public boolean isLoaded() {
        return data != null;
    }

    public int getNumTracks() {
        return numTracks;
    }

    public String getDiskName() {
        return diskName;
    }

    public String getDiskID() {
        return diskID;
    }

    public DirEntry[] getDirectory() {
        return directory != null ? directory : new DirEntry[0];
    }

    public int getDirectoryCount() {
        return directory != null ? directory.length : 0;
    }

    public boolean isModified() {
        return modified;
    }

    public String getSourceFilename() {
        return sourceFilename;
    }

    /**
     * Updates the disk header (name and ID) in the BAM.
     *
     * @param name New disk name (max 16 chars)
     * @param id New disk ID (2 chars)
     * @return true if successful
     */
    public boolean setDiskHeader(String name, String id) {
        if (!isLoaded()) {
            return false;
        }

        // Validate and truncate
        name = name.toUpperCase().trim();
        if (name.length() > 16) {
            name = name.substring(0, 16);
        }

        id = id.toUpperCase().trim();
        if (id.length() > 2) {
            id = id.substring(0, 2);
        }
        while (id.length() < 2) {
            id += "0"; // Pad with zeros
        }

        // Read BAM sector
        byte[] bam = readSector(BAM_TRACK, BAM_SECTOR);
        if (bam == null) {
            return false;
        }

        // Write disk name (16 bytes at offset 0x90)
        byte[] nameBytes = stringToPETSCII(name, 16);
        System.arraycopy(nameBytes, 0, bam, BAM_DISK_NAME, 16);

        // Write disk ID (2 bytes at offset 0xA2)
        bam[BAM_DISK_ID] = (byte) id.charAt(0);
        bam[BAM_DISK_ID + 1] = (byte) id.charAt(1);

        // Write back to disk
        if (!writeSector(BAM_TRACK, BAM_SECTOR, bam)) {
            return false;
        }

        // Update internal fields
        this.diskName = name;
        this.diskID = id;

        System.out.println("Disk header updated: \"" + diskName + "\" " + diskID);
        return true;
    }

    public byte[] getRawData() {
        return data;
    }
}
