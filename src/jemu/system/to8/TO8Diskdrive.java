/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Thomson TO8 Floppy Disk Drive Controller Handles SAP and FD format disk
 *               operations.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.to8;

import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.storage.floppy.Samples;

/** Thomson TO8 Floppy Disk Drive Controller Handles SAP and FD format disk operations */
public class TO8Diskdrive {

    private static final int SAP_HEADER_SIZE = 66;
    private static final int SAP_SECT_SIZE = 262;
    private static final int SECTOR_SIZE = 256;
    private static final int NBTRACK = 80;
    private static final int NBSECT = 16;
    private static final int NBDRIVE = 4;

    // LED timeout
    private static final int LED_TIMEOUT_FRAMES = 10;

    private TO8 computer;
    private Drive[] drives = new Drive[NBDRIVE];
    private int[] ledTimeout = new int[NBDRIVE];

    // Direct data storage
    private byte[][] discFiles = new byte[NBDRIVE][];
    private String[] discNames = new String[NBDRIVE];
    private DiscFormat[] discFormats = new DiscFormat[NBDRIVE];

    /** Disc format type */
    private enum DiscFormat {
        SAP,
        FD
    }

    // CRC calculation (for SAP only)
    private int crcTemp;
    private static final int[] PUK_TABLE = {
        0x0000, 0x1081, 0x2102, 0x3183,
        0x4204, 0x5285, 0x6306, 0x7387,
        0x8408, 0x9489, 0xa50a, 0xb58b,
        0xc60c, 0xd68d, 0xe70e, 0xf78f
    };

    public TO8Diskdrive(TO8 computer) {
        this.computer = computer;
        for (int i = 0; i < NBDRIVE; i++) {
            drives[i] = new Drive(1);
            ledTimeout[i] = 0;
            discFiles[i] = null;
            discNames[i] = null;
            discFormats[i] = null;
        }
    }

    public Drive[] getDrives() {
        return drives;
    }

    /** Detect disc format from filename and data */
    private DiscFormat detectFormat(String name, byte[] data) {
        String lower = (name != null) ? name.toLowerCase() : "";

        // Check file extension first
        if (lower.endsWith(".fd")) {
            return DiscFormat.FD;
        }
        if (lower.endsWith(".sap")) {
            return DiscFormat.SAP;
        }

        // Heuristic: check for SAP header signature
        // SAP files typically start with a specific header
        if (data.length > SAP_HEADER_SIZE) {
            // Check if data looks like SAP (has valid header)
            // SAP header starts with "SYSTEME D'ARCHIVAGE PUKALL S.A.P."
            // or similar signature
            String headerCheck = "";
            try {
                headerCheck = new String(data, 0, Math.min(33, data.length), "ASCII");
            } catch (Exception e) {
                // ignore
            }
            if (headerCheck.contains("PUKALL") || headerCheck.contains("S.A.P")) {
                return DiscFormat.SAP;
            }
        }

        // Check by size: FD images are exact multiples of track size
        int fdSingleSided = 80 * 16 * 256; // 327680
        int fdDoubleSided = 80 * 16 * 256 * 2; // 655360
        int fdSingle40 = 40 * 16 * 256; // 163840

        if (data.length == fdSingleSided
                || data.length == fdDoubleSided
                || data.length == fdSingle40) {
            return DiscFormat.FD;
        }

        // SAP size check: header + tracks * sectors * sap_sector_size
        int sapExpected = SAP_HEADER_SIZE + 80 * 16 * SAP_SECT_SIZE;
        if (Math.abs(data.length - sapExpected) < 100) {
            return DiscFormat.SAP;
        }

        // Default: try FD for raw images, SAP otherwise
        if (data.length % (16 * 256) == 0) {
            return DiscFormat.FD;
        }

        return DiscFormat.SAP;
    }

    /** Load a disc image into a drive (auto-detects format) */
    public void loadDisc(int drive, String name, byte[] data) {
        if (drive < 0 || drive >= NBDRIVE) {
            System.out.println("TO8Diskdrive.loadDisc: Invalid drive " + drive);
            return;
        }

        if (data == null) {
            System.out.println("TO8Diskdrive.loadDisc: No data");
            return;
        }

        DiscFormat format = detectFormat(name, data);

        discFiles[drive] = data;
        discNames[drive] = name;
        discFormats[drive] = format;

        // Create appropriate disc image for Drive class
        switch (format) {
            case FD:
                TO8FdDiscImage fdImage = new TO8FdDiscImage(name, data);
                drives[drive].setDisc(Drive.BOTH_HEADS, fdImage);
                System.out.println(
                        "TO8Diskdrive: Loaded FD disc '"
                                + name
                                + "' into drive "
                                + drive
                                + " ("
                                + data.length
                                + " bytes)");
                break;

            case SAP:
            default:
                drives[drive].setDisc(Drive.BOTH_HEADS, new TO8DiscImage(name, data));
                System.out.println(
                        "TO8Diskdrive: Loaded SAP disc '"
                                + name
                                + "' into drive "
                                + drive
                                + " ("
                                + data.length
                                + " bytes)");
                break;
        }
    }

    /** Check if a disc is loaded in a drive */
    public boolean hasDisc(int drive) {
        return drive >= 0 && drive < NBDRIVE && discFiles[drive] != null;
    }

    /** Get disc name */
    public String getDiscName(int drive) {
        if (drive >= 0 && drive < NBDRIVE) {
            return discNames[drive];
        }
        return null;
    }

    /** Get disc format */
    public DiscFormat getDiscFormat(int drive) {
        if (drive >= 0 && drive < NBDRIVE) {
            return discFormats[drive];
        }
        return null;
    }

    public void reset() {
        for (int d = 0; d < NBDRIVE; d++) {
            ledTimeout[d] = 0;
            if (drives[d] != null) {
                drives[d].setActive(false);
            }
        }
    }

    /** Initialize disk controller (BIOS call at $E0FE) */
    public void initController() {
        computer.getCPU().andcc(0xFE); // Clear carry = success
        computer.memory.writeByte(0x604E, 'D'); // Drive type
        activateLED(0);
        System.out.println("TO8Diskdrive: Controller initialized");
    }

    int oldTrack = -1;
    /** Read sector (BIOS call at $E3A7) */
    public void readSector() {
        int drive = computer.memory.readByte(0x6049) & 0xFF;
        int track =
                ((computer.memory.readByte(0x604A) & 0xFF) << 8)
                        | (computer.memory.readByte(0x604B) & 0xFF);
        int sector = computer.memory.readByte(0x604C) & 0xFF;
        int destAddr =
                ((computer.memory.readByte(0x604F) & 0xFF) << 8)
                        | (computer.memory.readByte(0x6050) & 0xFF);
        if (oldTrack < track) {
            Samples.TRACK2UP.play();
        } else if (oldTrack > track) {
            Samples.TRACK2DOWN.play();
        }
        oldTrack = track;

        System.out.println(
                "TO8Diskdrive.readSector: drive="
                        + drive
                        + " track="
                        + track
                        + " sector="
                        + sector
                        + " dest=$"
                        + Integer.toHexString(destAddr));

        // Activate LED
        if (drive < NBDRIVE) {
            activateLED(drive);
            drives[drive].setCylinder(track);
        }

        // Validate parameters
        if (drive >= NBDRIVE || track >= NBTRACK || sector < 1 || sector > NBSECT) {
            computer.getCPU().orcc(0x01);
            computer.memory.writeByte(0x604E, 0x10);
            System.out.println("  -> ERROR: Invalid parameters");
            return;
        }

        // Check if disc is loaded
        if (discFiles[drive] == null) {
            computer.getCPU().orcc(0x01);
            computer.memory.writeByte(0x604E, 0x10);
            System.out.println("  -> ERROR: No disc in drive " + drive);
            return;
        }

        // Dispatch based on format
        if (discFormats[drive] == DiscFormat.FD) {
            readSectorFd(drive, track, sector, destAddr);
        } else {
            readSectorSap(drive, track, sector, destAddr);
        }
    }

    /** Read sector from FD (raw) image */
    private void readSectorFd(int drive, int track, int sector, int destAddr) {
        byte[] fdData = discFiles[drive];

        // Calculate offset: no header, no encoding
        int offset = (track * NBSECT + (sector - 1)) * SECTOR_SIZE;

        if (offset + SECTOR_SIZE > fdData.length) {
            computer.getCPU().orcc(0x01);
            computer.memory.writeByte(0x604E, 0x10);
            System.out.println(
                    "  -> ERROR: FD offset "
                            + offset
                            + " out of bounds (length="
                            + fdData.length
                            + ")");
            return;
        }

        // Direct copy - no XOR decoding needed for FD
        for (int i = 0; i < SECTOR_SIZE; i++) {
            int value = fdData[offset + i] & 0xFF;
            computer.memory.writeByte((destAddr + i) & 0xFFFF, value);
        }

        computer.memory.writeByte(0x604E, 0x00);
        computer.getCPU().andcc(0xFE);
        System.out.println("  -> SUCCESS (FD format, offset=" + offset + ")");
    }

    /** Read sector from SAP image */
    private void readSectorSap(int drive, int track, int sector, int destAddr) {
        SapSector sapSector = new SapSector();
        sapSector.piste = track;
        sapSector.secteur = sector;

        int result = getSector(drive, sapSector);
        if (result != 0) {
            computer.getCPU().orcc(0x01);
            computer.memory.writeByte(0x604E, result);
            System.out.println("  -> ERROR: Read failed with code " + result);
            return;
        }

        result = verifySectorRead(sapSector);
        if (result != 0) {
            computer.getCPU().orcc(0x01);
            computer.memory.writeByte(0x604E, result);
            System.out.println("  -> ERROR: CRC/format error, code " + result);
            return;
        }

        // Copy decoded data to memory (XOR with 0xB3 to decode SAP)
        for (int i = 0; i < SECTOR_SIZE; i++) {
            int value = (sapSector.data[i] & 0xFF) ^ 0xB3;
            computer.memory.writeByte((destAddr + i) & 0xFFFF, value);
        }

        computer.memory.writeByte(0x604E, 0x00);
        computer.getCPU().andcc(0xFE);
        System.out.println("  -> SUCCESS (SAP format)");
    }

    /** Write sector (BIOS call at $E177) */
    public void writeSector() {
        int drive = computer.memory.readByte(0x6049) & 0xFF;
        int track =
                ((computer.memory.readByte(0x604A) & 0xFF) << 8)
                        | (computer.memory.readByte(0x604B) & 0xFF);
        int sector = computer.memory.readByte(0x604C) & 0xFF;
        int srcAddr =
                ((computer.memory.readByte(0x604F) & 0xFF) << 8)
                        | (computer.memory.readByte(0x6050) & 0xFF);

        System.out.println(
                "TO8Diskdrive.writeSector: drive="
                        + drive
                        + " track="
                        + track
                        + " sector="
                        + sector
                        + " src=$"
                        + Integer.toHexString(srcAddr));

        // Activate LED
        if (drive < NBDRIVE) {
            activateLED(drive);
            drives[drive].setCylinder(track);
        }

        // Validate parameters
        if (drive >= NBDRIVE || track >= NBTRACK || sector < 1 || sector > NBSECT) {
            computer.getCPU().orcc(0x01);
            computer.memory.writeByte(0x604E, 0x10);
            System.out.println("  -> ERROR: Invalid parameters");
            return;
        }

        // Check if disc is loaded
        if (discFiles[drive] == null) {
            computer.getCPU().orcc(0x01);
            computer.memory.writeByte(0x604E, 0x10);
            System.out.println("  -> ERROR: No disc in drive " + drive);
            return;
        }

        // Dispatch based on format
        if (discFormats[drive] == DiscFormat.FD) {
            writeSectorFd(drive, track, sector, srcAddr);
        } else {
            writeSectorSap(drive, track, sector, srcAddr);
        }
    }

    /** Write sector to FD (raw) image */
    private void writeSectorFd(int drive, int track, int sector, int srcAddr) {
        byte[] fdData = discFiles[drive];

        int offset = (track * NBSECT + (sector - 1)) * SECTOR_SIZE;

        if (offset + SECTOR_SIZE > fdData.length) {
            computer.getCPU().orcc(0x01);
            computer.memory.writeByte(0x604E, 0x10);
            System.out.println("  -> ERROR: FD offset out of bounds");
            return;
        }

        // Direct copy - no XOR encoding needed for FD
        for (int i = 0; i < SECTOR_SIZE; i++) {
            int value = computer.memory.readByte((srcAddr + i) & 0xFFFF);
            fdData[offset + i] = (byte) value;
        }

        computer.memory.writeByte(0x604E, 0x00);
        computer.getCPU().andcc(0xFE);
        System.out.println("  -> SUCCESS (FD format, offset=" + offset + ")");
    }

    /** Write sector to SAP image */
    private void writeSectorSap(int drive, int track, int sector, int srcAddr) {
        SapSector sapSector = new SapSector();
        sapSector.piste = track;
        sapSector.secteur = sector;

        int result = getSector(drive, sapSector);
        if (result != 0) {
            computer.getCPU().orcc(0x01);
            computer.memory.writeByte(0x604E, result);
            System.out.println("  -> ERROR: Read existing sector failed");
            return;
        }

        result = verifySectorWrite(sapSector);
        if (result != 0) {
            computer.getCPU().orcc(0x01);
            computer.memory.writeByte(0x604E, result);
            System.out.println("  -> ERROR: Write protected or bad format");
            return;
        }

        // Copy data from memory and encode with XOR 0xB3 for SAP
        for (int i = 0; i < SECTOR_SIZE; i++) {
            int value = computer.memory.readByte((srcAddr + i) & 0xFFFF);
            sapSector.data[i] = (byte) (value ^ 0xB3);
        }

        updateSectorCRC(sapSector);

        result = putSector(drive, sapSector);
        if (result != 0) {
            computer.getCPU().orcc(0x01);
            computer.memory.writeByte(0x604E, result);
            System.out.println("  -> ERROR: Write failed");
            return;
        }

        computer.memory.writeByte(0x604E, 0x00);
        computer.getCPU().andcc(0xFE);
        System.out.println("  -> SUCCESS (SAP format)");
    }

    // ========================================================================
    // SAP-specific methods (unchanged from original)
    // ========================================================================

    /** Get sector from SAP image */
    private int getSector(int drive, SapSector sapSector) {
        if (drive < 0 || drive >= NBDRIVE || discFiles[drive] == null) {
            return 0x04;
        }

        byte[] sapData = discFiles[drive];

        int posInSAP =
                SAP_HEADER_SIZE
                        + (sapSector.piste * NBSECT + (sapSector.secteur - 1)) * SAP_SECT_SIZE;

        if (posInSAP + SAP_SECT_SIZE > sapData.length) {
            System.out.println(
                    "  getSector: Position "
                            + posInSAP
                            + " out of bounds (length="
                            + sapData.length
                            + ")");
            return 0x04;
        }

        sapSector.format = sapData[posInSAP];
        sapSector.protection = sapData[posInSAP + 1];

        int filePiste = sapData[posInSAP + 2] & 0xFF;
        int fileSecteur = sapData[posInSAP + 3] & 0xFF;

        if (sapSector.piste != filePiste || sapSector.secteur != fileSecteur) {
            System.out.println(
                    "  getSector: Track/sector mismatch: requested "
                            + sapSector.piste
                            + "/"
                            + sapSector.secteur
                            + " file has "
                            + filePiste
                            + "/"
                            + fileSecteur);
            return 0x04;
        }

        for (int i = 0; i < SECTOR_SIZE; i++) {
            sapSector.data[i] = sapData[posInSAP + 4 + i];
        }

        sapSector.crc1sect = sapData[posInSAP + 260] & 0xFF;
        sapSector.crc2sect = sapData[posInSAP + 261] & 0xFF;

        return 0;
    }

    /** Put sector to SAP image */
    private int putSector(int drive, SapSector sapSector) {
        if (drive < 0 || drive >= NBDRIVE || discFiles[drive] == null) {
            return 0x04;
        }

        byte[] sapData = discFiles[drive];

        int posInSAP =
                SAP_HEADER_SIZE
                        + (sapSector.piste * NBSECT + (sapSector.secteur - 1)) * SAP_SECT_SIZE;

        if (posInSAP + SAP_SECT_SIZE > sapData.length) {
            return 0x04;
        }

        sapData[posInSAP] = sapSector.format;
        sapData[posInSAP + 1] = sapSector.protection;
        sapData[posInSAP + 2] = (byte) sapSector.piste;
        sapData[posInSAP + 3] = (byte) sapSector.secteur;

        for (int i = 0; i < SECTOR_SIZE; i++) {
            sapData[posInSAP + 4 + i] = sapSector.data[i];
        }

        sapData[posInSAP + 260] = (byte) sapSector.crc1sect;
        sapData[posInSAP + 261] = (byte) sapSector.crc2sect;

        return 0;
    }

    private int verifySectorRead(SapSector sapSector) {
        crcTemp = 0xFFFF;

        crcPukall(sapSector.format & 0xFF);
        crcPukall(sapSector.protection & 0xFF);
        crcPukall(sapSector.piste);
        crcPukall(sapSector.secteur);

        for (int i = 0; i < SECTOR_SIZE; i++) {
            crcPukall((sapSector.data[i] & 0xFF) ^ 0xB3);
        }

        int calculatedCrc = crcTemp;
        int storedCrc = (sapSector.crc1sect << 8) | sapSector.crc2sect;

        if (calculatedCrc != storedCrc) {
            System.out.println(
                    "  verifySectorRead: CRC mismatch: calculated=$"
                            + Integer.toHexString(calculatedCrc)
                            + " stored=$"
                            + Integer.toHexString(storedCrc));
            return 0x08;
        }

        int format = sapSector.format & 0xFF;
        if (format == 4 || format == 5) {
            System.out.println("  verifySectorRead: Bad format " + format);
            return 0x04;
        }

        return 0;
    }

    private int verifySectorWrite(SapSector sapSector) {
        int protection = sapSector.protection & 0xFF;
        if (protection == 1 || protection == 3) {
            return 0x01;
        }

        int format = sapSector.format & 0xFF;
        if (format == 5) {
            return 0x04;
        }

        return 0;
    }

    private void updateSectorCRC(SapSector sapSector) {
        crcTemp = 0xFFFF;

        crcPukall(sapSector.format & 0xFF);
        crcPukall(sapSector.protection & 0xFF);
        crcPukall(sapSector.piste);
        crcPukall(sapSector.secteur);

        for (int i = 0; i < SECTOR_SIZE; i++) {
            crcPukall((sapSector.data[i] & 0xFF) ^ 0xB3);
        }

        sapSector.crc1sect = (crcTemp >> 8) & 0xFF;
        sapSector.crc2sect = crcTemp & 0xFF;
    }

    private void crcPukall(int c) {
        int index = (crcTemp ^ c) & 0xF;
        crcTemp = ((crcTemp >> 4) & 0xFFF) ^ PUK_TABLE[index];

        c >>= 4;

        index = (crcTemp ^ c) & 0xF;
        crcTemp = ((crcTemp >> 4) & 0xFFF) ^ PUK_TABLE[index];
    }

    // ========================================================================
    // LED management
    // ========================================================================

    private void activateLED(int drive) {
        if (drive >= 0 && drive < NBDRIVE && drives[drive] != null) {
            drives[drive].setActive(true);
            ledTimeout[drive] = LED_TIMEOUT_FRAMES;
        }
    }

    public void updateLEDs() {
        for (int d = 0; d < NBDRIVE; d++) {
            if (ledTimeout[d] > 0) {
                ledTimeout[d]--;
                if (ledTimeout[d] == 0 && drives[d] != null) {
                    drives[d].setActive(false);
                }
            }
        }
    }

    /** SAP Sector structure */
    private static class SapSector {
        byte format;
        byte protection;
        int piste;
        int secteur;
        byte[] data = new byte[SECTOR_SIZE];
        int crc1sect;
        int crc2sect;
    }
}
