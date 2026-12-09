package jemu.system.iie;

import java.io.*;

/**
 * Apple IIe Disk II Controller Emulation.
 * 
 * Emulates the Disk II interface card with two drives.
 * Handles DSK (DO order) disk image format with proper
 * 6-and-2 encoding (nibblization).
 *
 * Based on the classic DiskII emulator implementation.
 *
 * @author Markus
 */
public class AppleIIeDisk implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters = new jemu.core.device.RegisterBusActivity();
    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() { return boardRegisters; }


    protected AppleIIe apple;

    // Constants
    protected static final int NUM_DRIVES = 2;
    protected static final int NUM_TRACKS = 35;
    protected static final int TRACK_SIZE = 0x1A00;    // 6656 bytes per nibblized track
    protected static final int SECTOR_SIZE = 383;       // nibblized sector size
    protected static final int RAW_TRACK_SIZE = 256 * 16; // 4096 bytes per raw track
    protected static final int DSK_SIZE = NUM_TRACKS * RAW_TRACK_SIZE; // 143360 bytes

    // Drive state
    protected int[] track;                  // Current half-track position for each drive
    protected byte[][] trackData;           // Current nibblized track data for each drive
    protected boolean[] readMode;           // true = read mode, false = write mode
    protected boolean[] writeProtect;       // Write protection status
    protected int[] trackIndex;             // Read/write head position along track
    protected byte[][][] data;              // Nibblized data: [drive][track][bytes]
    protected byte[][][] rawData;           // Raw sector data: [drive][track][sector*256 bytes]
    protected boolean[] diskLoaded;         // Whether a disk is loaded in each drive
    protected String[] diskFilename;        // Filename of loaded disk

    // Controller state
    protected int currentDrive;             // Currently selected drive (0 or 1)
    protected boolean motorOn;              // Motor state
    protected int dataLatch;                // Data latch for writes

    // Volume number (usually 254 for DOS 3.3)
    protected static final int VOLUME = 254;

    /**
     * Normal byte (lower six bits only) -> disk byte translation table.
     * Maps 6-bit values (0-63) to valid disk bytes (bytes with specific bit patterns).
     */
    protected static final int[] BYTE_TRANSLATION = {
        0x96, 0x97, 0x9A, 0x9B, 0x9D, 0x9E, 0x9F, 0xA6,
        0xA7, 0xAB, 0xAC, 0xAD, 0xAE, 0xAF, 0xB2, 0xB3,
        0xB4, 0xB5, 0xB6, 0xB7, 0xB9, 0xBA, 0xBB, 0xBC,
        0xBD, 0xBE, 0xBF, 0xCB, 0xCD, 0xCE, 0xCF, 0xD3,
        0xD6, 0xD7, 0xD9, 0xDA, 0xDB, 0xDC, 0xDD, 0xDE,
        0xDF, 0xE5, 0xE6, 0xE7, 0xE9, 0xEA, 0xEB, 0xEC,
        0xED, 0xEE, 0xEF, 0xF2, 0xF3, 0xF4, 0xF5, 0xF6,
        0xF7, 0xF9, 0xFA, 0xFB, 0xFC, 0xFD, 0xFE, 0xFF
    };

    /**
     * DOS 3.3 sector skewing table.
     * Maps logical sector numbers to physical sector positions.
     * This is essential for correctly reading DSK format images.
     */
    protected static final int[] SKEWING_TABLE = {
        0, 7, 14, 6, 13, 5, 12, 4, 11, 3, 10, 2, 9, 1, 8, 15
    };

    /**
     * Constructor.
     *
     * @param apple The Apple IIe computer instance
     */
    public AppleIIeDisk(AppleIIe apple) {
        this.apple = apple;

        track = new int[NUM_DRIVES];
        trackIndex = new int[NUM_DRIVES];
        trackData = new byte[NUM_DRIVES][];
        readMode = new boolean[NUM_DRIVES];
        writeProtect = new boolean[NUM_DRIVES];
        data = new byte[NUM_DRIVES][NUM_TRACKS][];
        rawData = new byte[NUM_DRIVES][][];
        diskLoaded = new boolean[NUM_DRIVES];
        diskFilename = new String[NUM_DRIVES];

        reset();
    }

    /**
     * Reset the disk controller to initial state.
     */
    public void reset() {
        currentDrive = 0;
        motorOn = false;
        dataLatch = 0;

        for (int d = 0; d < NUM_DRIVES; d++) {
            track[d] = 0;
            trackIndex[d] = 0;
            readMode[d] = true;
            // Don't clear disk data on reset - keep loaded disks
        }
    }

    // ==================== I/O Register Access ====================

    /**
     * Handle a read from the Disk II I/O space ($C0E0-$C0EF).
     *
     * @param address The I/O address
     * @return The byte read
     */
    public int readRegister(int address) {
        boardRegisters.transfer(1);
        return doIO(address, -1);
    }

    /**
     * Handle a write to the Disk II I/O space ($C0E0-$C0EF).
     *
     * @param address The I/O address
     * @param value The byte to write
     */
    public void writeRegister(int address, int value) {
        boardRegisters.transfer(-1);
        doIO(address, value);
    }

    /**
     * Main I/O dispatcher for the Disk II controller.
     * Implements all soft switches for the disk controller.
     *
     * The Disk II uses 16 soft switches at $C0E0-$C0EF (for slot 6):
     *   $C0E0-$C0E7: Stepper motor phases 0-3 (even=off, odd=on)
     *   $C0E8: Motor off
     *   $C0E9: Motor on
     *   $C0EA: Select drive 1
     *   $C0EB: Select drive 2
     *   $C0EC: Read/shift data register
     *   $C0ED: Write data / check write protect
     *   $C0EE: Set read mode / check write protect
     *   $C0EF: Set write mode
     *
     * @param address The I/O address ($C0E0-$C0EF)
     * @param value The value to write (-1 for reads)
     * @return The byte read (or noise for non-data switches)
     */
    protected int doIO(int address, int value) {
        switch (address & 0x0F) {
            // Phase switches: even = off, odd = on
            // Only "on" phases cause head movement
            case 0x0:   // Phase 0 off
            case 0x2:   // Phase 1 off
            case 0x4:   // Phase 2 off
            case 0x6:   // Phase 3 off
                // Phase off - no action needed for basic emulation
                break;

            case 0x1:   // Phase 0 on
            case 0x3:   // Phase 1 on
            case 0x5:   // Phase 2 on
            case 0x7:   // Phase 3 on
                handlePhaseOn(address);
                break;

            // Motor off
            case 0x8:
                motorOn = false;
                break;

            // Motor on
            case 0x9:
                motorOn = true;
                break;

            // Select drive 1
            case 0xA:
                currentDrive = 0;
                break;

            // Select drive 2
            case 0xB:
                currentDrive = 1;
                break;

            // Q6L: Shift data register (read data if Q7L)
            case 0xC:
                if (readMode[currentDrive]) {
                    return readLatch();
                }
                break;

            // Q6H: Load data register (write data if Q7L, check write protect if Q7H)
            case 0xD:
                if (value >= 0 && !readMode[currentDrive] && !writeProtect[currentDrive]) {
                    writeLatch(value);
                }
                return writeProtect[currentDrive] ? 0x80 : 0x00;

            // Q7L: Set read mode, also returns write protect status
            case 0xE:
                readMode[currentDrive] = true;
                return writeProtect[currentDrive] ? 0x80 : 0x00;

            // Q7H: Set write mode
            case 0xF:
                readMode[currentDrive] = false;
                break;
        }

        return noise();
    }

    /**
     * Handle a stepper motor phase being turned on.
     * The disk head moves based on the relationship between
     * the new phase and the current track position.
     *
     * The stepper motor has 4 phases (0-3). Each track corresponds
     * to two half-tracks. Moving between adjacent phases in order
     * moves the head by one half-track.
     *
     * @param address The phase switch address
     */
    protected void handlePhaseOn(int address) {
        int phase = (address >> 1) & 3;
        int currentTrack = track[currentDrive];
        int newTrack = currentTrack;

        // Check if this phase is one step behind current position
        if (phase == ((currentTrack - 1) & 3)) {
            if (newTrack > 0) {
                newTrack--;
            }
        }
        // Check if this phase is one step ahead of current position
        else if (phase == ((currentTrack + 1) & 3)) {
            if (newTrack < NUM_TRACKS * 2 - 1) {
                newTrack++;
            }
        }

        // Update track data pointer
        if ((newTrack & 1) == 0) {
            // On a whole track - point to track data
            trackData[currentDrive] = data[currentDrive][newTrack >> 1];
        } else {
            // On a half track - no data available
            trackData[currentDrive] = null;
        }

        track[currentDrive] = newTrack;

        System.out.println("Disk: Drive " + currentDrive
                + " phase $" + Integer.toHexString(address & 0x0F)
                + " -> track " + (newTrack / 2.0f));
    }

    /**
     * Read a byte from the current track at the current head position.
     * Advances the head position by one byte.
     *
     * @return The disk byte read, or random noise if no disk/track data
     */
    protected int readLatch() {
        trackIndex[currentDrive] = (trackIndex[currentDrive] + 1) % TRACK_SIZE;

        if (trackData[currentDrive] != null) {
            return trackData[currentDrive][trackIndex[currentDrive]] & 0xFF;
        } else {
            return noise() | 0x80;
        }
    }

    /**
     * Write a byte to the current track at the current head position.
     * Advances the head position by one byte.
     *
     * @param value The byte to write
     */
    protected void writeLatch(int value) {
        trackIndex[currentDrive] = (trackIndex[currentDrive] + 1) % TRACK_SIZE;

        if (trackData[currentDrive] != null) {
            trackData[currentDrive][trackIndex[currentDrive]] = (byte) value;
        }
    }

    /**
     * Generate a "noise" byte for floating bus reads.
     *
     * @return A pseudo-random byte with bit 7 set
     */
    protected int noise() {
        return (int) (Math.random() * 256) | 0x80;
    }

    // ==================== Disk Image Loading ====================

    /**
     * Load a DSK disk image into the specified drive.
     *
     * DSK format: 35 tracks × 16 sectors × 256 bytes = 143,360 bytes
     * The sectors are in DOS 3.3 order and need to be nibblized
     * (converted to the 6-and-2 encoded format used by the Disk II hardware).
     *
     * @param drive Drive number (0 or 1)
     * @param filename Path to the DSK file
     * @throws Exception if the file cannot be loaded
     */
    public void loadDisk(int drive, String filename) throws Exception {
        if (drive < 0 || drive >= NUM_DRIVES) {
            throw new IllegalArgumentException("Invalid drive number: " + drive);
        }

        File file = new File(filename);
        if (!file.exists()) {
            throw new FileNotFoundException("Disk image not found: " + filename);
        }

        long fileSize = file.length();
        System.out.println("Loading disk image: " + filename);
        System.out.println("  File size: " + fileSize + " bytes");

        byte[] rawBytes = new byte[(int) fileSize];

        FileInputStream fis = new FileInputStream(file);
        try {
            int totalRead = 0;
            while (totalRead < rawBytes.length) {
                int read = fis.read(rawBytes, totalRead, rawBytes.length - totalRead);
                if (read < 0) break;
                totalRead += read;
            }
            if (totalRead != rawBytes.length) {
                throw new IOException("Could not read entire file. Read " + totalRead + " of " + rawBytes.length);
            }
        } finally {
            fis.close();
        }

        // Determine format based on file size
        if (fileSize == DSK_SIZE) {
            // Standard DSK format (143,360 bytes) - needs nibblization
            loadDSK(drive, rawBytes);
        } else if (fileSize == NUM_TRACKS * TRACK_SIZE) {
            // Already nibblized format (NIB)
            loadNIB(drive, rawBytes);
        } else {
            throw new Exception("Unknown disk image format. Size: " + fileSize
                    + " (expected " + DSK_SIZE + " for DSK or "
                    + (NUM_TRACKS * TRACK_SIZE) + " for NIB)");
        }

        diskLoaded[drive] = true;
        diskFilename[drive] = filename;
        writeProtect[drive] = !file.canWrite();

        // Position head at track 0
        track[drive] = 0;
        trackIndex[drive] = 0;
        trackData[drive] = data[drive][0];

        System.out.println("  Disk loaded in drive " + (drive + 1));
        System.out.println("  Write protected: " + writeProtect[drive]);
    }

    /**
     * Load a standard DSK format image (143,360 bytes).
     * Converts raw sector data to nibblized track format.
     *
     * @param drive Drive number
     * @param rawBytes Raw DSK file contents
     */
    protected void loadDSK(int drive, byte[] rawBytes) {
        System.out.println("  Format: DSK (DOS 3.3 order)");
        System.out.println("  Nibblizing " + NUM_TRACKS + " tracks...");

        // Store raw data for potential later use (saving back)
        rawData[drive] = new byte[NUM_TRACKS][];

        for (int trk = 0; trk < NUM_TRACKS; trk++) {
            // Extract raw track data (16 sectors × 256 bytes = 4096 bytes)
            int trackOffset = trk * RAW_TRACK_SIZE;
            byte[] rawTrack = new byte[RAW_TRACK_SIZE];
            System.arraycopy(rawBytes, trackOffset, rawTrack, 0, RAW_TRACK_SIZE);

            // Store raw data
            rawData[drive][trk] = rawTrack;

            // Nibblize the track
            data[drive][trk] = nibblizeTrack(VOLUME, trk, rawTrack);
        }

        System.out.println("  Nibblization complete.");
    }

    /**
     * Load a NIB format image (already nibblized).
     *
     * @param drive Drive number
     * @param rawBytes Raw NIB file contents
     */
    protected void loadNIB(int drive, byte[] rawBytes) {
        System.out.println("  Format: NIB (pre-nibblized)");

        for (int trk = 0; trk < NUM_TRACKS; trk++) {
            data[drive][trk] = new byte[TRACK_SIZE];
            System.arraycopy(rawBytes, trk * TRACK_SIZE, data[drive][trk], 0, TRACK_SIZE);
        }
    }

    /**
     * Eject the disk from the specified drive.
     *
     * @param drive Drive number (0 or 1)
     */
    public void ejectDisk(int drive) {
        if (drive < 0 || drive >= NUM_DRIVES) {
            return;
        }

        // Clear all data for this drive
        for (int trk = 0; trk < NUM_TRACKS; trk++) {
            data[drive][trk] = null;
        }
        rawData[drive] = null;
        trackData[drive] = null;
        diskLoaded[drive] = false;
        diskFilename[drive] = null;
        writeProtect[drive] = false;

        System.out.println("Disk ejected from drive " + (drive + 1));
    }

    // ==================== Track Nibblization ====================

    /**
     * Nibblize an entire track (16 sectors) from raw 256-byte sectors
     * into the 6-and-2 encoded format used by the Disk II hardware.
     *
     * The output track contains 16 nibblized sectors plus gap bytes,
     * totaling TRACK_SIZE (6656) bytes.
     *
     * @param vol Volume number (usually 254)
     * @param trk Track number (0-34)
     * @param rawTrackData Raw track data (4096 bytes = 16 × 256)
     * @return Nibblized track data (TRACK_SIZE bytes)
     */
    public static byte[] nibblizeTrack(int vol, int trk, byte[] rawTrackData) {
        byte[] out = new byte[TRACK_SIZE];
        int outPos = 0;

        for (int sector = 0; sector < 16; sector++) {
            // Use skewing table to map logical sector to physical position
            int physicalSector = SKEWING_TABLE[sector];
            int dataOffset = physicalSector * 256;

            nibblizeSector(vol, trk, sector, rawTrackData, dataOffset, out, outPos);
            outPos += SECTOR_SIZE;
        }

        // Fill remaining space with sync bytes
        while (outPos < TRACK_SIZE) {
            out[outPos++] = (byte) 0xFF;
        }

        return out;
    }

    /**
     * Nibblize a single 256-byte sector into SECTOR_SIZE (383) disk bytes.
     *
     * The nibblized sector format:
     *   14 sync bytes (0xFF)
     *    3 address header bytes (D5 AA 96)
     *    8 address block bytes (4-and-4 encoded vol/trk/sec/checksum)
     *    3 address trailer bytes (DE AA EB)
     *    6 sync bytes (0xFF)
     *    3 data header bytes (D5 AA AD)
     *  343 data block bytes (6-and-2 encoded sector data)
     *    3 data trailer bytes (DE AA EB)
     * ----
     *  383 total bytes per sector
     *
     * 6-and-2 Encoding:
     * Each 256-byte sector is split into:
     * - 86 bytes containing the bottom 2 bits of each sector byte
     * - 256 bytes containing the top 6 bits of each sector byte
     * All values are XOR'd with the previous value (running checksum)
     * and translated through the byte_translation table.
     *
     * @param vol Volume number
     * @param trk Track number
     * @param sector Sector number (logical)
     * @param in Input raw sector data
     * @param inOfs Offset into input array for this sector's 256 bytes
     * @param out Output nibblized data
     * @param i Starting offset in output array
     */
    public static void nibblizeSector(int vol, int trk, int sector,
                                       byte[] in, int inOfs, byte[] out, int i) {
        int loop, checksum, prevValue, value;
        int[] sectorBuffer = new int[258];
        value = 0;

        // Step 1: Write 14 sync bytes
        for (loop = 0; loop < 14; loop++) {
            out[i++] = (byte) 0xFF;
        }

        // Step 2: Write 3-byte address header (D5 AA 96)
        out[i++] = (byte) 0xD5;
        out[i++] = (byte) 0xAA;
        out[i++] = (byte) 0x96;

        // Step 3: Write address block using 4-and-4 encoding
        // Volume
        out[i++] = (byte) ((vol >> 1) | 0xAA);
        out[i++] = (byte) (vol | 0xAA);
        checksum = vol;

        // Track
        out[i++] = (byte) ((trk >> 1) | 0xAA);
        out[i++] = (byte) (trk | 0xAA);
        checksum ^= trk;

        // Sector
        out[i++] = (byte) ((sector >> 1) | 0xAA);
        out[i++] = (byte) (sector | 0xAA);
        checksum ^= sector;

        // Checksum
        out[i++] = (byte) ((checksum >> 1) | 0xAA);
        out[i++] = (byte) (checksum | 0xAA);

        // Step 4: Write 3-byte address trailer (DE AA EB)
        out[i++] = (byte) 0xDE;
        out[i++] = (byte) 0xAA;
        out[i++] = (byte) 0xEB;

        // Step 5: Write 6 sync bytes
        for (loop = 0; loop < 6; loop++) {
            out[i++] = (byte) 0xFF;
        }

        // Step 6: Write 3-byte data header (D5 AA AD)
        out[i++] = (byte) 0xD5;
        out[i++] = (byte) 0xAA;
        out[i++] = (byte) 0xAD;

        // Step 7: Read 256-byte sector into buffer, pad to 258
        for (loop = 0; loop < 256; loop++) {
            sectorBuffer[loop] = in[loop + inOfs] & 0xFF;
        }
        sectorBuffer[256] = 0;
        sectorBuffer[257] = 0;

        // Step 8: Write first 86 disk bytes (bottom 2 bits of each sector byte)
        // 
        // Encoding scheme:
        //   disk byte n, bit 0 = sector byte n,       bit 1
        //   disk byte n, bit 1 = sector byte n,       bit 0
        //   disk byte n, bit 2 = sector byte n +  86, bit 1
        //   disk byte n, bit 3 = sector byte n +  86, bit 0
        //   disk byte n, bit 4 = sector byte n + 172, bit 1
        //   disk byte n, bit 5 = sector byte n + 172, bit 0
        prevValue = 0;
        for (loop = 0; loop < 86; loop++) {
            value  = (sectorBuffer[loop] & 0x01) << 1;
            value |= (sectorBuffer[loop] & 0x02) >> 1;
            value |= (sectorBuffer[loop + 86] & 0x01) << 3;
            value |= (sectorBuffer[loop + 86] & 0x02) << 1;
            value |= (sectorBuffer[loop + 172] & 0x01) << 5;
            value |= (sectorBuffer[loop + 172] & 0x02) << 3;
            out[i++] = (byte) BYTE_TRANSLATION[value ^ prevValue];
            prevValue = value;
        }

        // Step 9: Write 256 disk bytes (top 6 bits of each sector byte)
        for (loop = 0; loop < 256; loop++) {
            value = sectorBuffer[loop] >> 2;
            out[i++] = (byte) BYTE_TRANSLATION[value ^ prevValue];
            prevValue = value;
        }

        // Step 10: Write checksum byte
        out[i++] = (byte) BYTE_TRANSLATION[value];

        // Step 11: Write 3-byte data trailer (DE AA EB)
        out[i++] = (byte) 0xDE;
        out[i++] = (byte) 0xAA;
        out[i++] = (byte) 0xEB;
    }

    // ==================== Status / Query Methods ====================

    /**
     * Check if a disk is loaded in the specified drive.
     *
     * @param drive Drive number (0 or 1)
     * @return true if a disk is loaded
     */
    public boolean isDiskLoaded(int drive) {
        return drive >= 0 && drive < NUM_DRIVES && diskLoaded[drive];
    }

    /**
     * Get the filename of the disk in the specified drive.
     *
     * @param drive Drive number (0 or 1)
     * @return Filename, or null if no disk loaded
     */
    public String getDiskFilename(int drive) {
        return drive >= 0 && drive < NUM_DRIVES ? diskFilename[drive] : null;
    }

    /**
     * Check if the motor is currently on.
     *
     * @return true if motor is running
     */
    public boolean isMotorOn() {
        return motorOn;
    }

    /**
     * Get the current drive number.
     *
     * @return 0 or 1
     */
    public int getCurrentDrive() {
        return currentDrive;
    }

    /**
     * Get the current track number (whole tracks) for the specified drive.
     *
     * @param drive Drive number
     * @return Track number (0-34), or -1 on half-track
     */
    public int getCurrentTrack(int drive) {
        if (drive < 0 || drive >= NUM_DRIVES) return 0;
        int halfTrack = track[drive];
        return (halfTrack & 1) == 0 ? halfTrack >> 1 : -1;
    }

    /**
     * Get the current half-track position for the specified drive.
     *
     * @param drive Drive number
     * @return Half-track number (0-69)
     */
    public int getCurrentHalfTrack(int drive) {
        if (drive < 0 || drive >= NUM_DRIVES) return 0;
        return track[drive];
    }

    /**
     * Get the current track position as a float (for display).
     *
     * @param drive Drive number
     * @return Track number (e.g., 17.5 for half-track)
     */
    public float getCurrentTrackFloat(int drive) {
        if (drive < 0 || drive >= NUM_DRIVES) return 0;
        return track[drive] / 2.0f;
    }

    /**
     * Check if the specified drive is in read mode.
     *
     * @param drive Drive number
     * @return true if in read mode
     */
    public boolean isReadMode(int drive) {
        return drive >= 0 && drive < NUM_DRIVES && readMode[drive];
    }

    /**
     * Check if the disk in the specified drive is write protected.
     *
     * @param drive Drive number
     * @return true if write protected
     */
    public boolean isWriteProtected(int drive) {
        return drive >= 0 && drive < NUM_DRIVES && writeProtect[drive];
    }

    /**
     * Set write protection for a drive.
     *
     * @param drive Drive number
     * @param protect true to write protect
     */
    public void setWriteProtected(int drive, boolean protect) {
        if (drive >= 0 && drive < NUM_DRIVES) {
            writeProtect[drive] = protect;
        }
    }

    /**
     * Returns a status string for display/debugging.
     *
     * @return Status string
     */
    public String getStatusString() {
        StringBuilder sb = new StringBuilder();
        sb.append("Disk II: ");
        sb.append("Drive ").append(currentDrive + 1);
        sb.append(motorOn ? " [ON]" : " [OFF]");
        sb.append(" T").append(String.format("%.1f", getCurrentTrackFloat(currentDrive)));
        sb.append(readMode[currentDrive] ? " R" : " W");

        for (int d = 0; d < NUM_DRIVES; d++) {
            sb.append(" | D").append(d + 1).append(":");
            if (diskLoaded[d]) {
                String name = diskFilename[d];
                int lastSep = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
                if (lastSep >= 0) name = name.substring(lastSep + 1);
                sb.append(name);
                if (writeProtect[d]) sb.append(" [WP]");
            } else {
                sb.append("empty");
            }
        }

        return sb.toString();
    }
}