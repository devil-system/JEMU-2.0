/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulates Apple IIGS Disk II drive control and disk data access.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iigs;

import java.io.*;

/** Apple IIGS Disk II Controller - DEBUG VERSION */
public class IIGSDiskII implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    protected static final int NUM_DRIVES = 2;
    protected static final int NUM_TRACKS = 35;
    protected static final int TRACK_SIZE = 0x1A00;
    protected static final int RAW_TRACK_SIZE = 256 * 16;
    protected static final int DSK_SIZE = NUM_TRACKS * RAW_TRACK_SIZE;
    protected static final int NIB_SIZE = NUM_TRACKS * TRACK_SIZE;

    // IMMER Debug an für Diagnose
    protected static final boolean DEBUG = Boolean.getBoolean("jemu.iigs.traceDisk");

    protected int[] halfTrack;
    protected byte[][] currentTrackData;
    protected boolean[] writeProtect;
    protected int[] trackPosition;
    protected byte[][][] nibblizedData;
    protected byte[][][] rawSectorData;
    protected boolean[] diskLoaded;
    protected String[] diskFilename;
    protected boolean[] diskModified;

    protected int currentDrive;
    protected boolean motorOn;
    protected int dataLatch;
    protected boolean[] phaseState;

    protected boolean q6State;
    protected boolean q7State;

    protected long totalReads;
    protected long totalAccesses;
    protected long lastDebugTime;
    private final IIGSDiskIIDrive[] drives = new IIGSDiskIIDrive[NUM_DRIVES];
    private boolean controllerSelected = true;

    // Interleave Tables
    public static final int[] PHYS_TO_DOS33 = {
        0, 7, 14, 6, 13, 5, 12, 4, 11, 3, 10, 2, 9, 1, 8, 15
    };

    public static final int[] PHYS_TO_PRODOS = {
        0, 8, 1, 9, 2, 10, 3, 11, 4, 12, 5, 13, 6, 14, 7, 15
    };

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

    public IIGSDiskII() {
        for (int i = 0; i < NUM_DRIVES; i++) drives[i] = new IIGSDiskIIDrive(this, i);
        halfTrack = new int[NUM_DRIVES];
        trackPosition = new int[NUM_DRIVES];
        currentTrackData = new byte[NUM_DRIVES][];
        writeProtect = new boolean[NUM_DRIVES];
        nibblizedData = new byte[NUM_DRIVES][NUM_TRACKS][];
        rawSectorData = new byte[NUM_DRIVES][][];
        diskLoaded = new boolean[NUM_DRIVES];
        diskFilename = new String[NUM_DRIVES];
        diskModified = new boolean[NUM_DRIVES];
        phaseState = new boolean[4];

        reset();
    }

    public void reset() {
        currentDrive = 0;
        motorOn = false;
        dataLatch = 0;
        q6State = false;
        q7State = false;
        totalReads = 0;
        totalAccesses = 0;
        lastDebugTime = System.currentTimeMillis();

        for (int i = 0; i < 4; i++) {
            phaseState[i] = false;
        }

        for (int d = 0; d < NUM_DRIVES; d++) {
            halfTrack[d] = 0;
            trackPosition[d] = 0;
            updateCurrentTrack(d);
        }
        updateDriveActivity();

        if (DEBUG) System.out.println("========================================");
        if (DEBUG) System.out.println("IIGSDiskII: RESET");
        if (DEBUG) System.out.println("  Drive 0 loaded: " + diskLoaded[0]);
        if (DEBUG) System.out.println("  Drive 1 loaded: " + diskLoaded[1]);
        if (DEBUG) System.out.println("========================================");
    }

    public void cycle() {
        // Nichts tun - Position wird beim Lesen weitergeschaltet
    }

    public int readRegister(int address) {
        boardRegisters.transfer(1);
        totalAccesses++;
        int reg = address & 0x0F;
        int result = accessRegister(reg, -1);

        // Periodische Status-Ausgabe
        long now = System.currentTimeMillis();
        if (now - lastDebugTime > 2000) {
            lastDebugTime = now;
            if (DEBUG) System.out.println("--- Disk II Status ---");
            if (DEBUG) System.out.println("  Total accesses: " + totalAccesses);
            if (DEBUG) System.out.println("  Total reads: " + totalReads);
            if (DEBUG) System.out.println("  Motor: " + motorOn);
            if (DEBUG) System.out.println("  Drive: " + currentDrive);
            if (DEBUG) System.out.println("  Track: " + (halfTrack[currentDrive] / 2.0f));
            if (DEBUG) System.out.println("  Position: " + trackPosition[currentDrive]);
            if (DEBUG) System.out.println("  Q6=" + q6State + " Q7=" + q7State);
            if (DEBUG)
                System.out.println("  Has track data: " + (currentTrackData[currentDrive] != null));
            if (DEBUG) System.out.println("----------------------");
        }

        return result;
    }

    public void writeRegister(int address, int value) {
        boardRegisters.transfer(-1);
        totalAccesses++;
        accessRegister(address & 0x0F, value & 0xFF);
    }

    protected int accessRegister(int reg, int writeValue) {
        int result = 0;

        // Debug für jeden Zugriff (außer Q6L read, das ist zu häufig)
        if (reg != 0x0C || totalAccesses < 100) {
            if (DEBUG)
                System.out.println(
                        "Disk II: reg=$"
                                + Integer.toHexString(reg)
                                + (writeValue >= 0
                                        ? " WRITE=$" + Integer.toHexString(writeValue)
                                        : " READ")
                                + " motor="
                                + motorOn
                                + " drive="
                                + currentDrive);
        }

        switch (reg) {
            case 0x0:
                phaseState[0] = false;
                if (DEBUG) System.out.println("  Phase 0 OFF");
                break;
            case 0x1:
                phaseState[0] = true;
                if (DEBUG) System.out.println("  Phase 0 ON -> moveHead(0)");
                moveHead(0);
                break;

            case 0x2:
                phaseState[1] = false;
                if (DEBUG) System.out.println("  Phase 1 OFF");
                break;
            case 0x3:
                phaseState[1] = true;
                if (DEBUG) System.out.println("  Phase 1 ON -> moveHead(1)");
                moveHead(1);
                break;

            case 0x4:
                phaseState[2] = false;
                if (DEBUG) System.out.println("  Phase 2 OFF");
                break;
            case 0x5:
                phaseState[2] = true;
                if (DEBUG) System.out.println("  Phase 2 ON -> moveHead(2)");
                moveHead(2);
                break;

            case 0x6:
                phaseState[3] = false;
                if (DEBUG) System.out.println("  Phase 3 OFF");
                break;
            case 0x7:
                phaseState[3] = true;
                if (DEBUG) System.out.println("  Phase 3 ON -> moveHead(3)");
                moveHead(3);
                break;

            case 0x8:
                if (motorOn) {
                    if (DEBUG) System.out.println("  >>> MOTOR OFF <<<");
                }
                motorOn = false;
                break;

            case 0x9:
                if (!motorOn) {
                    if (DEBUG)
                        System.out.println(
                                "  >>> MOTOR ON <<< drive="
                                        + currentDrive
                                        + " diskLoaded="
                                        + diskLoaded[currentDrive]);
                }
                motorOn = true;
                break;

            case 0xA:
                if (currentDrive != 0) {
                    if (DEBUG) System.out.println("  >>> SELECT DRIVE 0 <<<");
                }
                currentDrive = 0;
                updateCurrentTrack(0);
                break;

            case 0xB:
                if (currentDrive != 1) {
                    if (DEBUG) System.out.println("  >>> SELECT DRIVE 1 <<<");
                }
                currentDrive = 1;
                updateCurrentTrack(1);
                break;

            case 0xC: // Q6L
                q6State = false;
                if (!q7State) {
                    result = readDataByte();
                } else {
                    result = dataLatch;
                }
                break;

            case 0xD: // Q6H
                q6State = true;
                if (!q7State) {
                    result =
                            diskLoaded[currentDrive]
                                    ? (writeProtect[currentDrive] ? 0x80 : 0x00)
                                    : 0x00;
                    if (DEBUG)
                        System.out.println(
                                "  Write protect sense: $" + Integer.toHexString(result));
                } else {
                    if (writeValue >= 0) {
                        writeDataByte(writeValue);
                    }
                    result = dataLatch;
                }
                break;

            case 0xE: // Q7L
                q7State = false;
                if (DEBUG) System.out.println("  Q7L -> Read mode");
                break;

            case 0xF: // Q7H
                q7State = true;
                if (DEBUG) System.out.println("  Q7H -> Write mode");
                break;
        }

        if (reg >= 8 && reg <= 11) updateDriveActivity();
        return result;
    }

    public void setControllerSelected(boolean value) {
        controllerSelected = value;
        updateDriveActivity();
    }

    private void updateDriveActivity() {
        for (int i = 0; i < NUM_DRIVES; i++)
            drives[i].setActive(controllerSelected && motorOn && currentDrive == i);
    }

    protected int readDataByte() {
        if (!motorOn) {
            return 0x00;
        }

        if (!diskLoaded[currentDrive]) {
            if (totalReads < 10) {
                if (DEBUG) System.out.println("  READ: No disk loaded!");
            }
            return 0xff;
        }

        if (currentTrackData[currentDrive] == null) {
            if (totalReads < 10) {
                if (DEBUG)
                    System.out.println(
                            "  READ: No track data for track " + (halfTrack[currentDrive] / 2.0f));
            }
            return 0x00;
        }

        int pos = trackPosition[currentDrive];
        int data = currentTrackData[currentDrive][pos] & 0xFF;

        trackPosition[currentDrive] = (pos + 1) % TRACK_SIZE;
        totalReads++;

        // Debug: Zeige Marker-Bytes
        if (data == 0xD5 || data == 0xAA || data == 0x96 || data == 0xAD || data == 0xDE) {
            if (DEBUG)
                System.out.println(
                        "  READ @" + pos + ": $" + Integer.toHexString(data) + " (MARKER)");
        } else if (totalReads <= 20) {
            if (DEBUG) System.out.println("  READ @" + pos + ": $" + Integer.toHexString(data));
        }

        return data;
    }

    protected void writeDataByte(int value) {
        dataLatch = value & 0xFF;
        if (DEBUG) System.out.println("  WRITE: $" + Integer.toHexString(value));

        if (!motorOn || writeProtect[currentDrive] || !diskLoaded[currentDrive]) {
            return;
        }

        if (currentTrackData[currentDrive] != null) {
            int pos = trackPosition[currentDrive];
            currentTrackData[currentDrive][pos] = (byte) value;
            diskModified[currentDrive] = true;
            trackPosition[currentDrive] = (pos + 1) % TRACK_SIZE;
        }
    }

    protected void moveHead(int newPhase) {
        int currentPhase = halfTrack[currentDrive] & 3;
        int diff = (newPhase - currentPhase + 4) & 3;
        int delta;

        switch (diff) {
            case 1:
                delta = 1;
                break;
            case 3:
                delta = -1;
                break;
            default:
                delta = 0;
                break;
        }

        if (DEBUG)
            System.out.println(
                    "  moveHead: phase="
                            + newPhase
                            + " currentPhase="
                            + currentPhase
                            + " diff="
                            + diff
                            + " delta="
                            + delta);

        if (delta != 0) {
            int newHalfTrack = halfTrack[currentDrive] + delta;
            if (newHalfTrack < 0) newHalfTrack = 0;
            if (newHalfTrack >= NUM_TRACKS * 2) newHalfTrack = NUM_TRACKS * 2 - 1;

            halfTrack[currentDrive] = newHalfTrack;
            updateCurrentTrack(currentDrive);

            if (DEBUG)
                System.out.println(
                        "  >>> HEAD MOVED to track "
                                + (halfTrack[currentDrive] / 2.0f)
                                + " (halfTrack="
                                + halfTrack[currentDrive]
                                + ")");
        }
    }

    protected void updateCurrentTrack(int drive) {
        int track = halfTrack[drive] / 2;
        boolean isHalfTrack = (halfTrack[drive] & 1) != 0;

        if (!isHalfTrack
                && track < NUM_TRACKS
                && diskLoaded[drive]
                && nibblizedData[drive][track] != null) {
            currentTrackData[drive] = nibblizedData[drive][track];
            if (DEBUG)
                System.out.println(
                        "  updateCurrentTrack: drive="
                                + drive
                                + " track="
                                + track
                                + " -> DATA OK ("
                                + currentTrackData[drive].length
                                + " bytes)");
        } else {
            currentTrackData[drive] = null;
            if (DEBUG)
                System.out.println(
                        "  updateCurrentTrack: drive="
                                + drive
                                + " track="
                                + track
                                + " isHalfTrack="
                                + isHalfTrack
                                + " diskLoaded="
                                + diskLoaded[drive]
                                + " -> NO DATA");
        }
    }

    // ==================== Disk Loading ====================

    public void loadDisk(int drive, String filename) throws Exception {
        if (DEBUG) System.out.println("========================================");
        if (DEBUG) System.out.println("IIGSDiskII: loadDisk(" + drive + ", " + filename + ")");

        if (drive < 0 || drive >= NUM_DRIVES) {
            throw new IllegalArgumentException("Invalid drive: " + drive);
        }

        File file = new File(filename);
        if (!file.exists()) {
            throw new FileNotFoundException("Disk not found: " + filename);
        }

        if (DEBUG) System.out.println("  File exists: " + file.exists());
        if (DEBUG) System.out.println("  File size: " + file.length() + " bytes");
        if (DEBUG) System.out.println("  Expected DSK: " + DSK_SIZE + " bytes");
        if (DEBUG) System.out.println("  Expected NIB: " + NIB_SIZE + " bytes");

        byte[] data = new byte[(int) file.length()];
        try (FileInputStream fis = new FileInputStream(file)) {
            int total = 0;
            while (total < data.length) {
                int read = fis.read(data, total, data.length - total);
                if (read < 0) break;
                total += read;
            }
            if (DEBUG) System.out.println("  Bytes read: " + total);
        }

        loadDiskData(drive, filename, data);
        diskFilename[drive] = filename;
        writeProtect[drive] = !file.canWrite();

        if (DEBUG) System.out.println("  Write protect: " + writeProtect[drive]);
        if (DEBUG) System.out.println("========================================");
    }

    public void loadDiskData(int drive, String name, byte[] data) throws Exception {
        if (DEBUG) System.out.println("  loadDiskData: " + data.length + " bytes");

        // 2IMG Header?
        if (data.length > 64
                && data[0] == '2'
                && data[1] == 'I'
                && data[2] == 'M'
                && data[3] == 'G') {
            if (DEBUG) System.out.println("  Format: 2IMG");
            load2IMG(drive, data);
        } else if (data.length == DSK_SIZE) {
            boolean proDosOrder = name.toLowerCase().endsWith(".po");
            if (DEBUG)
                System.out.println(
                        "  Format: DSK (" + (proDosOrder ? "ProDOS" : "DOS 3.3") + " order)");
            loadDSK(drive, data, proDosOrder);
        } else if (data.length == NIB_SIZE) {
            if (DEBUG) System.out.println("  Format: NIB");
            loadNIB(drive, data);
        } else {
            throw new Exception(
                    "Unknown disk format. Size: "
                            + data.length
                            + " (expected "
                            + DSK_SIZE
                            + " or "
                            + NIB_SIZE
                            + ")");
        }

        diskLoaded[drive] = true;
        diskFilename[drive] = name;
        diskModified[drive] = false;

        halfTrack[drive] = 0;
        trackPosition[drive] = 0;
        updateCurrentTrack(drive);

        // Validierung
        if (DEBUG) System.out.println("  Validating Track 0...");
        validateTrack(drive, 0);
    }

    protected void validateTrack(int drive, int track) {
        byte[] data = nibblizedData[drive][track];
        if (data == null) {
            System.err.println("  ERROR: Track " + track + " is null!");
            return;
        }

        if (DEBUG) System.out.println("  Track " + track + " size: " + data.length + " bytes");

        // Zeige erste 64 Bytes
        StringBuilder sb = new StringBuilder("  First 64 bytes:\n    ");
        for (int i = 0; i < 64 && i < data.length; i++) {
            sb.append(String.format("%02X ", data[i] & 0xFF));
            if ((i + 1) % 16 == 0) sb.append("\n    ");
        }
        if (DEBUG) System.out.println(sb.toString());

        // Zähle Marker
        int addressMarkers = 0;
        int dataMarkers = 0;
        int syncBytes = 0;

        for (int i = 0; i < data.length - 2; i++) {
            int b = data[i] & 0xFF;
            if (b == 0xFF) syncBytes++;

            if (b == 0xD5 && (data[i + 1] & 0xFF) == 0xAA) {
                int b2 = data[i + 2] & 0xFF;
                if (b2 == 0x96) {
                    addressMarkers++;
                    if (addressMarkers <= 3 && i + 10 < data.length) {
                        // Decode 4-and-4
                        int vol = (((data[i + 3] & 0xFF) << 1) | 1) & (data[i + 4] & 0xFF);
                        int trk = (((data[i + 5] & 0xFF) << 1) | 1) & (data[i + 6] & 0xFF);
                        int sec = (((data[i + 7] & 0xFF) << 1) | 1) & (data[i + 8] & 0xFF);
                        if (DEBUG)
                            System.out.println(
                                    "  Address marker @"
                                            + i
                                            + ": vol="
                                            + vol
                                            + " trk="
                                            + trk
                                            + " sec="
                                            + sec);
                    }
                } else if (b2 == 0xAD) {
                    dataMarkers++;
                }
            }
        }

        if (DEBUG) System.out.println("  Sync bytes (0xFF): " + syncBytes);
        if (DEBUG) System.out.println("  Address markers (D5 AA 96): " + addressMarkers);
        if (DEBUG) System.out.println("  Data markers (D5 AA AD): " + dataMarkers);

        if (addressMarkers != 16) {
            System.err.println("  WARNING: Expected 16 address markers!");
        }
        if (dataMarkers != 16) {
            System.err.println("  WARNING: Expected 16 data markers!");
        }
    }

    protected void load2IMG(int drive, byte[] data) throws Exception {
        int format =
                (data[12] & 0xFF)
                        | ((data[13] & 0xFF) << 8)
                        | ((data[14] & 0xFF) << 16)
                        | ((data[15] & 0xFF) << 24);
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

        if (DEBUG) System.out.println("  2IMG format: " + format);
        if (DEBUG) System.out.println("  2IMG dataOffset: " + dataOffset);
        if (DEBUG) System.out.println("  2IMG dataLength: " + dataLength);

        if (dataOffset + dataLength > data.length) {
            throw new Exception("Invalid 2IMG bounds");
        }

        byte[] diskData = new byte[dataLength];
        System.arraycopy(data, dataOffset, diskData, 0, dataLength);

        if (format == 2 && dataLength == NIB_SIZE) {
            loadNIB(drive, diskData);
        } else if (dataLength == DSK_SIZE) {
            loadDSK(drive, diskData, format == 1);
        } else {
            throw new Exception("Unsupported 2IMG format=" + format + " size=" + dataLength);
        }
    }

    protected void loadDSK(int drive, byte[] data, boolean proDosOrder) {
        if (DEBUG) System.out.println("  loadDSK: proDosOrder=" + proDosOrder);

        rawSectorData[drive] = new byte[NUM_TRACKS][];

        for (int track = 0; track < NUM_TRACKS; track++) {
            int offset = track * RAW_TRACK_SIZE;
            byte[] rawTrack = new byte[RAW_TRACK_SIZE];
            System.arraycopy(data, offset, rawTrack, 0, RAW_TRACK_SIZE);
            rawSectorData[drive][track] = rawTrack;
            nibblizedData[drive][track] = nibblizeTrack(254, track, rawTrack, proDosOrder);
        }

        if (DEBUG) System.out.println("  Nibblized " + NUM_TRACKS + " tracks");
    }

    protected void loadNIB(int drive, byte[] data) {
        if (DEBUG) System.out.println("  loadNIB");
        rawSectorData[drive] = null;

        for (int track = 0; track < NUM_TRACKS; track++) {
            nibblizedData[drive][track] = new byte[TRACK_SIZE];
            int srcOffset = track * TRACK_SIZE;
            int len = Math.min(TRACK_SIZE, data.length - srcOffset);
            if (len > 0) {
                System.arraycopy(data, srcOffset, nibblizedData[drive][track], 0, len);
            }
        }
    }

    // ==================== Nibblization ====================

    public static byte[] nibblizeTrack(int volume, int track, byte[] rawData, boolean proDosOrder) {
        byte[] output = new byte[TRACK_SIZE];
        int pos = 0;

        // Initial gap
        for (int i = 0; i < 48 && pos < TRACK_SIZE; i++) {
            output[pos++] = (byte) 0xFF;
        }

        for (int physSector = 0; physSector < 16; physSector++) {
            int imageSector;
            if (proDosOrder) {
                imageSector = PHYS_TO_PRODOS[physSector];
            } else {
                imageSector = PHYS_TO_DOS33[physSector];
            }

            int dataOffset = imageSector * 256;

            if (pos + 400 > TRACK_SIZE) break;

            pos = nibblizeSector(volume, track, physSector, rawData, dataOffset, output, pos);
        }

        while (pos < TRACK_SIZE) {
            output[pos++] = (byte) 0xFF;
        }

        return output;
    }

    public static int nibblizeSector(
            int volume,
            int track,
            int sector,
            byte[] input,
            int inputOffset,
            byte[] output,
            int pos) {
        // Inter-sector gap
        for (int i = 0; i < 6; i++) {
            output[pos++] = (byte) 0xFF;
        }

        // Address Field
        output[pos++] = (byte) 0xD5;
        output[pos++] = (byte) 0xAA;
        output[pos++] = (byte) 0x96;

        // 4-and-4 encode
        output[pos++] = (byte) ((volume >> 1) | 0xAA);
        output[pos++] = (byte) (volume | 0xAA);
        output[pos++] = (byte) ((track >> 1) | 0xAA);
        output[pos++] = (byte) (track | 0xAA);
        output[pos++] = (byte) ((sector >> 1) | 0xAA);
        output[pos++] = (byte) (sector | 0xAA);
        int checksum = volume ^ track ^ sector;
        output[pos++] = (byte) ((checksum >> 1) | 0xAA);
        output[pos++] = (byte) (checksum | 0xAA);

        output[pos++] = (byte) 0xDE;
        output[pos++] = (byte) 0xAA;
        output[pos++] = (byte) 0xEB;

        // Gap
        for (int i = 0; i < 6; i++) {
            output[pos++] = (byte) 0xFF;
        }

        // Data Field
        output[pos++] = (byte) 0xD5;
        output[pos++] = (byte) 0xAA;
        output[pos++] = (byte) 0xAD;

        // 6-and-2 encode
        int[] nib = new int[342];
        for (int i = 0; i < 86; i++) nib[i] = 0;

        for (int i = 0; i < 256; i++) {
            int val = input[inputOffset + i] & 0xFF;
            nib[86 + i] = val >> 2;
            int twoBits = ((val & 0x01) << 1) | ((val & 0x02) >> 1);
            int auxIdx = i % 86;
            switch (i / 86) {
                case 0:
                    nib[auxIdx] |= twoBits;
                    break;
                case 1:
                    nib[auxIdx] |= twoBits << 2;
                    break;
                case 2:
                    nib[auxIdx] |= twoBits << 4;
                    break;
            }
        }

        int prev = 0;
        for (int i = 0; i < 86; i++) {
            int val = nib[i] & 0x3F;
            output[pos++] = (byte) BYTE_TRANSLATION[val ^ prev];
            prev = val;
        }
        for (int i = 86; i < 342; i++) {
            int val = nib[i] & 0x3F;
            output[pos++] = (byte) BYTE_TRANSLATION[val ^ prev];
            prev = val;
        }
        output[pos++] = (byte) BYTE_TRANSLATION[prev & 0x3F];

        output[pos++] = (byte) 0xDE;
        output[pos++] = (byte) 0xAA;
        output[pos++] = (byte) 0xEB;

        return pos;
    }

    // ==================== Status Methods ====================

    public boolean isDiskLoaded(int drive) {
        return drive >= 0 && drive < NUM_DRIVES && diskLoaded[drive];
    }

    public String getDiskFilename(int drive) {
        return drive >= 0 && drive < NUM_DRIVES ? diskFilename[drive] : null;
    }

    public boolean isMotorOn() {
        return motorOn;
    }

    public int getCurrentDrive() {
        return currentDrive;
    }

    public float getCurrentTrack(int drive) {
        if (drive < 0 || drive >= NUM_DRIVES) return 0;
        return halfTrack[drive] / 2.0f;
    }

    public boolean isWriteProtected(int drive) {
        return drive >= 0 && drive < NUM_DRIVES && writeProtect[drive];
    }

    public void setWriteProtected(int drive, boolean protect) {
        if (drive >= 0 && drive < NUM_DRIVES) {
            writeProtect[drive] = protect;
        }
    }

    public void ejectDisk(int drive) {
        if (drive < 0 || drive >= NUM_DRIVES) return;
        for (int t = 0; t < NUM_TRACKS; t++) {
            nibblizedData[drive][t] = null;
        }
        rawSectorData[drive] = null;
        currentTrackData[drive] = null;
        diskLoaded[drive] = false;
        diskFilename[drive] = null;
        diskModified[drive] = false;
        if (DEBUG) System.out.println("IIGSDiskII: Ejected drive " + drive);
    }

    public void saveDisk(int drive) throws Exception {
        // TODO
    }

    public IIGSDiskIIDrive getDrive(int driveNum) {
        return drives[driveNum];
    }
}
