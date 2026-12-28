/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the PC486 CD Rom hardware component for PC 386/486.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import jemu.core.device.Device;
import jemu.core.device.storage.floppy.Drive;

/**
 * ATAPI CD-ROM Emulation (SFF-8020i / MMC-1) fuer den PC486 IDE-Controller.
 *
 * <p>Unterstuetzt: - ISO-9660 Images (.iso) - BIN/CUE Images (.cue Datei laden, verweist auf .bin)
 * - Dual-Mode CDs (Daten + Audio Tracks, Mixed-Mode) - OAKCDROM.SYS und alle gaengigen DOS CD-ROM
 * Treiber (MSCDEX kompatibel)
 *
 * <p>ATAPI-Kommandos (SCSI/MMC Subset): - TEST UNIT READY (0x00) - REQUEST SENSE (0x03) - INQUIRY
 * (0x12) - MODE SENSE (6) (0x1A) - MODE SENSE (10) (0x5A) - START/STOP UNIT (0x1B) - PREVENT/ALLOW
 * MEDIUM REMOVAL (0x1E) - READ CAPACITY (0x25) - READ (10) (0x28) - READ (12) (0xA8) - READ
 * SUB-CHANNEL (0x42) - READ TOC (0x43) - GET CONFIGURATION (0x46) - GET EVENT/STATUS NOTIFICATION
 * (0x4A) - READ DISC INFORMATION (0x51) - MODE SELECT (6) (0x15) - MODE SELECT (10) (0x55) -
 * MECHANISM STATUS (0xBD) - READ CD (0xBE)
 *
 * <p>IDE-Protokoll: Der Controller sendet ATA-Befehle. Kommando 0xA0 = ATAPI PACKET leitet eine
 * 12-Byte CDB-Phase ein. 0xA1 = IDENTIFY PACKET DEVICE. Die Registerbelegung folgt SFF-8020i
 * (Cylinder = Byte Count, Sector Count = Interrupt Reason, etc.)
 *
 * <p>Kompatibilitaet: - OAKCDROM.SYS (Oak Technology) - VIDE-CDD.SYS (Oak-kompatibel) - MSCDEX.EXE
 * (Microsoft CD-ROM Extensions) - Beliebige ATAPI-konforme DOS-Treiber
 */
final class PC486CDRom extends Device {

    // ── Konstanten ──────────────────────────────────────────────────────

    /** CD-ROM Sektor-Groesse (Mode 1 / Mode 2 Form 1 User Data) */
    static final int SECTOR_SIZE_DATA = 2048;

    /** Raw-Sektor-Groesse (inkl. Sync, Header, ECC) */
    static final int SECTOR_SIZE_RAW = 2352;

    /** Subchannel-Daten pro Sektor */
    private static final int SUBCHANNEL_SIZE = 96;

    /** Maximale ATAPI Transfer-Groesse pro DRQ-Block (64KB) */
    private static final int MAX_TRANSFER_SIZE = 65534;

    // ── ATA Status/Error Bits ───────────────────────────────────────────

    private static final int STATUS_ERR = 0x01;
    private static final int STATUS_DRQ = 0x08;
    private static final int STATUS_DSC = 0x10; // "Service" for ATAPI
    private static final int STATUS_DF = 0x20;
    private static final int STATUS_DRDY = 0x40;
    private static final int STATUS_BSY = 0x80;

    // ATAPI Interrupt Reason (Sector Count register)
    private static final int IR_CD = 0x01; // 1 = Command/Status, 0 = Data
    private static final int IR_IO = 0x02; // 1 = Transfer to Host, 0 = to Device
    private static final int IR_REL = 0x04; // Release (not used)

    // ATAPI Sense Keys
    private static final int SENSE_NONE = 0x00;
    private static final int SENSE_NOT_READY = 0x02;
    private static final int SENSE_MEDIUM_ERROR = 0x03;
    private static final int SENSE_ILLEGAL_REQUEST = 0x05;
    private static final int SENSE_UNIT_ATTENTION = 0x06;

    // ASC/ASCQ codes
    private static final int ASC_NO_ADDITIONAL_SENSE = 0x00;
    private static final int ASC_MEDIUM_NOT_PRESENT = 0x3A;
    private static final int ASC_NOT_READY_BECOMING_READY = 0x04;
    private static final int ASCQ_NOT_READY_BECOMING_READY = 0x01;
    private static final int ASC_MEDIUM_CHANGED = 0x28;
    private static final int ASC_INVALID_COMMAND = 0x20;
    private static final int ASC_INVALID_FIELD_IN_CDB = 0x24;
    private static final int ASC_ILLEGAL_MODE_FOR_TRACK = 0x64;

    // ── Track-Typen ─────────────────────────────────────────────────────

    /** Track-Typ: Daten (Mode 1 oder Mode 2 Form 1) */
    static final int TRACK_TYPE_DATA = 0;
    /** Track-Typ: Audio (CD-DA) */
    static final int TRACK_TYPE_AUDIO = 1;

    // ── Datenfelder ─────────────────────────────────────────────────────

    interface IRQSink {
        void irqStateChanged();
    }

    private final int driveSelect;
    private IRQSink irqSink;
    private Drive activityDrive;

    // ── Disc-Image ──────────────────────────────────────────────────────

    private RandomAccessFile imageFile;
    private File imageFilePath;
    private String imageName;
    private boolean isCueBin;

    /** Gesamt-Sektoranzahl aller Daten-Tracks (fuer READ CAPACITY) */
    private int totalSectors;

    /** Track-Tabelle (TOC) */
    private final List<TrackInfo> tracks = new ArrayList<TrackInfo>();

    /** Lead-Out Position (LBA) */
    private int leadOutLba;

    // ── ATAPI-Zustand ───────────────────────────────────────────────────

    /** ATA Task-File Register */
    private int features; // 0x1F1 (Feature Register)

    private int error; // 0x1F1 (Error Register)
    private int sectorCount; // 0x1F2 (Interrupt Reason)
    private int sectorNumber; // 0x1F3 (reserved for ATAPI)
    private int cylinderLow; // 0x1F4 (Byte Count Low)
    private int cylinderHigh; // 0x1F5 (Byte Count High)
    private int driveHead; // 0x1F6
    private int status; // 0x1F7
    private int deviceControl; // 0x3F6
    private boolean irqPending;

    /** ATAPI Packet Command Buffer (12 Byte CDB) */
    private final byte[] packetBuffer = new byte[12];

    private int packetIndex;
    private boolean expectingPacket;

    /** Daten-Transfer Puffer */
    private byte[] dataBuffer;

    private int dataIndex;
    private int dataLength;
    private boolean dataToHost; // true = read from device, false = write to device

    /** DRQ-Block Verwaltung fuer grosse Transfers */
    private int transferBytesRemaining;

    private int currentBlockOffset;

    /** Sense-Daten (fuer REQUEST SENSE) */
    private int senseKey;

    private int senseAsc;
    private int senseAscq;

    /** Medium-Changed Flag */
    private boolean mediumChanged;

    /** Medium geladen */
    private boolean mediumPresent;

    /** Locked (PREVENT MEDIUM REMOVAL) */
    private boolean locked;

    /** CD Audio Playback Engine */
    private final PC486CDAudio cdAudio = new PC486CDAudio();

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                        Track-Info                               ║
    // ╚══════════════════════════════════════════════════════════════════╝

    /** Beschreibt einen Track auf der CD. */
    static final class TrackInfo {
        final int number; // Track-Nummer (1..99)
        final int type; // TRACK_TYPE_DATA oder TRACK_TYPE_AUDIO
        final int startLba; // Start-LBA
        int endLba; // End-LBA (exklusiv, = Start des naechsten Tracks)
        final long fileOffset; // Byte-Offset in der Image-Datei
        final int sectorSize; // Sektor-Groesse in der Datei (2048 oder 2352)
        final int
                dataOffset; // Offset der User-Data innerhalb des Raw-Sektors (0 fuer 2048, 16 fuer
        // 2352-Mode1)

        TrackInfo(
                int number,
                int type,
                int startLba,
                long fileOffset,
                int sectorSize,
                int dataOffset) {
            this.number = number;
            this.type = type;
            this.startLba = startLba;
            this.endLba = startLba; // wird spaeter gesetzt
            this.fileOffset = fileOffset;
            this.sectorSize = sectorSize;
            this.dataOffset = dataOffset;
        }

        int sectorCount() {
            return endLba - startLba;
        }
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                      Konstruktor                                ║
    // ╚══════════════════════════════════════════════════════════════════╝

    PC486CDRom(int driveSelect) {
        super("PC ATAPI CD-ROM");
        this.driveSelect = driveSelect & 1;
        status = 0;
        senseKey = SENSE_NOT_READY;
        senseAsc = ASC_MEDIUM_NOT_PRESENT;
        senseAscq = 0x00;
        cdAudio.setCdrom(this);
    }

    void setIRQSink(IRQSink sink) {
        this.irqSink = sink;
    }

    void setActivityDrive(Drive drive) {
        this.activityDrive = drive;
        setActive(false);
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                    Image-Management                             ║
    // ╚══════════════════════════════════════════════════════════════════╝

    /** Laedt ein ISO-Image. */
    void loadIso(File file, String name) throws IOException {
        closeImage();
        if (file == null || !file.isFile()) {
            throw new IOException("ISO file does not exist: " + file);
        }

        imageFile = new RandomAccessFile(file, "r");
        imageFilePath = file;
        imageName = name;
        isCueBin = false;

        long fileSize = imageFile.length();
        totalSectors = (int) (fileSize / SECTOR_SIZE_DATA);
        leadOutLba = totalSectors;

        // Ein einzelner Daten-Track
        tracks.clear();
        TrackInfo dataTrack = new TrackInfo(1, TRACK_TYPE_DATA, 0, 0, SECTOR_SIZE_DATA, 0);
        dataTrack.endLba = totalSectors;
        tracks.add(dataTrack);

        mediumPresent = true;
        mediumChanged = true;
        senseKey = SENSE_UNIT_ATTENTION;
        senseAsc = ASC_MEDIUM_CHANGED;
        senseAscq = 0x00;
        cdAudio.setImageFile(imageFile);

        System.out.println(
                "[CDROM] ISO loaded: " + name + " size=" + fileSize + " sectors=" + totalSectors);
    }

    /**
     * Laedt ein CUE/BIN Image. Die .cue Datei wird geparsed und verweist auf die zugehoerige .bin
     * Datei.
     */
    void loadCue(File cueFile, String name) throws IOException {
        closeImage();
        if (cueFile == null || !cueFile.isFile()) {
            throw new IOException("CUE file does not exist: " + cueFile);
        }

        CueSheet cue = parseCueSheet(cueFile);
        File binFile = cue.binFile;
        if (binFile == null || !binFile.isFile()) {
            throw new IOException("BIN file referenced by CUE not found: " + cue.binFileName);
        }

        imageFile = new RandomAccessFile(binFile, "r");
        imageFilePath = binFile;
        imageName = name;
        isCueBin = true;

        long fileSize = imageFile.length();

        // Tracks aus CUE uebernehmen
        tracks.clear();
        tracks.addAll(cue.tracks);

        // End-LBAs berechnen
        for (int i = 0; i < tracks.size(); i++) {
            TrackInfo track = tracks.get(i);
            if (i + 1 < tracks.size()) {
                TrackInfo next = tracks.get(i + 1);
                track.endLba = next.startLba;
            } else {
                // Letzter Track: Ende anhand der Dateigroesse berechnen
                long remainingBytes = fileSize - track.fileOffset;
                int sectorsInTrack = (int) (remainingBytes / track.sectorSize);
                track.endLba = track.startLba + sectorsInTrack;
            }
        }

        // Lead-Out und Gesamt-Sektoranzahl
        if (!tracks.isEmpty()) {
            TrackInfo lastTrack = tracks.get(tracks.size() - 1);
            leadOutLba = lastTrack.endLba;
        } else {
            leadOutLba = 0;
        }
        totalSectors = leadOutLba;

        mediumPresent = true;
        mediumChanged = true;
        senseKey = SENSE_UNIT_ATTENTION;
        senseAsc = ASC_MEDIUM_CHANGED;
        senseAscq = 0x00;
        cdAudio.setImageFile(imageFile);

        System.out.println(
                "[CDROM] CUE/BIN loaded: "
                        + name
                        + " binSize="
                        + fileSize
                        + " tracks="
                        + tracks.size()
                        + " totalSectors="
                        + totalSectors);
        for (TrackInfo t : tracks) {
            System.out.println(
                    "[CDROM]   Track "
                            + t.number
                            + " type="
                            + (t.type == TRACK_TYPE_AUDIO ? "AUDIO" : "DATA")
                            + " LBA="
                            + t.startLba
                            + "-"
                            + t.endLba
                            + " sectorSize="
                            + t.sectorSize);
        }
    }

    void closeImage() {
        cdAudio.stop();
        cdAudio.setImageFile(null);
        if (imageFile != null) {
            try {
                imageFile.close();
            } catch (IOException ignored) {
            }
        }
        imageFile = null;
        imageFilePath = null;
        imageName = null;
        tracks.clear();
        totalSectors = 0;
        leadOutLba = 0;
        isCueBin = false;
        mediumPresent = false;
        mediumChanged = false;
        locked = false;

        senseKey = SENSE_NOT_READY;
        senseAsc = ASC_MEDIUM_NOT_PRESENT;
        senseAscq = 0x00;

        resetTransferState();
        setActive(false);
    }

    boolean hasImage() {
        return imageFile != null && mediumPresent;
    }

    String getImageName() {
        return imageName;
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                     CUE-Sheet Parser                            ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private static final class CueSheet {
        File binFile;
        String binFileName;
        final List<TrackInfo> tracks = new ArrayList<TrackInfo>();
    }

    private CueSheet parseCueSheet(File cueFile) throws IOException {
        CueSheet cue = new CueSheet();
        BufferedReader reader = new BufferedReader(new FileReader(cueFile));
        try {
            String line;
            int currentTrackNumber = -1;
            int currentTrackType = TRACK_TYPE_DATA;
            int currentSectorSize = SECTOR_SIZE_RAW;
            int currentDataOffset = 16; // Default: Mode1/2352 -> 16 Byte Header
            long runningFileOffset = 0;
            int runningLba = 0;

            while ((line = reader.readLine()) != null) {
                line = line.trim();
                String upper = line.toUpperCase();

                if (upper.startsWith("FILE ")) {
                    // FILE "filename.bin" BINARY
                    String fileName = extractQuotedString(line);
                    if (fileName == null) {
                        // Ohne Anfuehrungszeichen: zweites Token
                        String[] parts = line.split("\\s+");
                        if (parts.length >= 2) {
                            fileName = parts[1];
                        }
                    }
                    cue.binFileName = fileName;
                    if (fileName != null) {
                        File binCandidate = new File(cueFile.getParentFile(), fileName);
                        if (!binCandidate.isFile()) {
                            // Versuche gleichen Verzeichnisnamen
                            binCandidate = new File(fileName);
                        }
                        cue.binFile = binCandidate;
                    }
                } else if (upper.startsWith("TRACK ")) {
                    // TRACK 01 MODE1/2352  oder  TRACK 02 AUDIO
                    String[] parts = upper.split("\\s+");
                    if (parts.length >= 3) {
                        currentTrackNumber = parseInt(parts[1], -1);
                        String typeStr = parts[2];
                        if (typeStr.equals("AUDIO")) {
                            currentTrackType = TRACK_TYPE_AUDIO;
                            currentSectorSize = SECTOR_SIZE_RAW;
                            currentDataOffset = 0;
                        } else if (typeStr.startsWith("MODE1/2352")
                                || typeStr.startsWith("MODE2/2352")) {
                            currentTrackType = TRACK_TYPE_DATA;
                            currentSectorSize = SECTOR_SIZE_RAW;
                            currentDataOffset = 16; // Sync(12) + Header(4)
                        } else if (typeStr.startsWith("MODE1/2048")
                                || typeStr.startsWith("MODE2/2048")) {
                            currentTrackType = TRACK_TYPE_DATA;
                            currentSectorSize = SECTOR_SIZE_DATA;
                            currentDataOffset = 0;
                        } else if (typeStr.startsWith("MODE2/2336")) {
                            currentTrackType = TRACK_TYPE_DATA;
                            currentSectorSize = 2336;
                            currentDataOffset = 8; // Subheader(8)
                        } else {
                            // Fallback: Raw
                            currentTrackType = TRACK_TYPE_DATA;
                            currentSectorSize = SECTOR_SIZE_RAW;
                            currentDataOffset = 16;
                        }
                    }
                } else if (upper.startsWith("INDEX ")) {
                    // INDEX 01 MM:SS:FF
                    String[] parts = upper.split("\\s+");
                    if (parts.length >= 3 && currentTrackNumber > 0) {
                        int indexNum = parseInt(parts[1], -1);
                        int msfLba = parseMSF(parts[2]);

                        if (indexNum == 1) {
                            // Berechne File-Offset: MSF beschreibt die Position
                            // relativ zum Beginn der FILE-Direktive
                            long fileOffset = (long) msfLba * currentSectorSize;

                            TrackInfo track =
                                    new TrackInfo(
                                            currentTrackNumber,
                                            currentTrackType,
                                            msfLba,
                                            fileOffset,
                                            currentSectorSize,
                                            currentDataOffset);
                            cue.tracks.add(track);
                        }
                    }
                }
                // PREGAP, POSTGAP, FLAGS, REM etc. werden ignoriert
            }
        } finally {
            reader.close();
        }

        if (cue.tracks.isEmpty()) {
            throw new IOException("CUE sheet contains no tracks");
        }
        return cue;
    }

    private static String extractQuotedString(String line) {
        int first = line.indexOf('"');
        if (first < 0) return null;
        int second = line.indexOf('"', first + 1);
        if (second < 0) return null;
        return line.substring(first + 1, second);
    }

    private static int parseInt(String s, int defaultVal) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return defaultVal;
        }
    }

    /**
     * Parsed MM:SS:FF (MSF-Format) und gibt den LBA-Wert zurueck. LBA = (MM * 60 + SS) * 75 + FF
     */
    private static int parseMSF(String msf) {
        String[] parts = msf.split(":");
        if (parts.length != 3) return 0;
        int mm = parseInt(parts[0], 0);
        int ss = parseInt(parts[1], 0);
        int ff = parseInt(parts[2], 0);
        return (mm * 60 + ss) * 75 + ff;
    }

    /** Konvertiert LBA zu MSF. MSF hat 2-Sekunden Offset (LBA 0 = 00:02:00). */
    private static int[] lbaToMsf(int lba) {
        int adjusted = lba + 150; // 2 Sekunden = 150 Frames
        int f = adjusted % 75;
        adjusted /= 75;
        int s = adjusted % 60;
        int m = adjusted / 60;
        return new int[] {m, s, f};
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                         Reset                                   ║
    // ╚══════════════════════════════════════════════════════════════════╝

    @Override
    public void reset() {
        cdAudio.stop();

        features = 0;
        error = 0x01;
        sectorCount = 0x01; // ATA/ATAPI reset signature (not a packet completion)
        sectorNumber = 0x01;
        // ATAPI Signature: cylinderLow=0x14, cylinderHigh=0xEB
        cylinderLow = 0x14;
        cylinderHigh = 0xEB;
        driveHead = 0xA0;
        status = 0;
        deviceControl = 0;
        irqPending = false;
        expectingPacket = false;
        locked = false;

        resetTransferState();
        setActive(false);

        if (mediumPresent) {
            mediumChanged = true;
            senseKey = SENSE_UNIT_ATTENTION;
            senseAsc = ASC_MEDIUM_CHANGED;
            senseAscq = 0x00;
        }
    }

    /** Gibt alle Audio-Ressourcen frei. Wird beim Herunterfahren aufgerufen. */
    void dispose() {
        cdAudio.dispose();
    }

    private void resetTransferState() {
        dataBuffer = null;
        dataIndex = 0;
        dataLength = 0;
        dataToHost = false;
        transferBytesRemaining = 0;
        currentBlockOffset = 0;
        expectingPacket = false;
        packetIndex = 0;
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                     Port I/O (8-Bit)                            ║
    // ╚══════════════════════════════════════════════════════════════════╝

    @Override
    public int readPort(int port) {
        switch (port & 0xFFFF) {
            case 0x1F0:
                return readDataLow();
            case 0x1F1:
                return error & 0xFF;
            case 0x1F2:
                return sectorCount & 0xFF;
            case 0x1F3:
                return sectorNumber & 0xFF;
            case 0x1F4:
                return cylinderLow & 0xFF;
            case 0x1F5:
                return cylinderHigh & 0xFF;
            case 0x1F6:
                return driveHead & 0xFF;
            case 0x1F7:
                clearIRQ();
                if (!selectedDrivePresent()) {
                    return 0x00;
                }
                return status & 0xFF;
            case 0x3F6:
                // Alternate Status: IRQ nicht loeschen
                if (!selectedDrivePresent()) {
                    return 0x00;
                }
                return status & 0xFF;
            default:
                return 0xFF;
        }
    }

    @Override
    public void writePort(int port, int value) {
        value &= 0xFF;
        switch (port & 0xFFFF) {
            case 0x1F0:
                writeDataLow(value);
                break;
            case 0x1F1:
                features = value;
                break;
            case 0x1F2:
                sectorCount = value;
                break;
            case 0x1F3:
                sectorNumber = value;
                break;
            case 0x1F4:
                cylinderLow = value;
                break;
            case 0x1F5:
                cylinderHigh = value;
                break;
            case 0x1F6:
                driveHead = value | 0xA0;
                break;
            case 0x1F7:
                executeATACommand(value);
                break;
            case 0x3F6:
                writeDeviceControl(value);
                break;
        }
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                   Port I/O (16-Bit)                             ║
    // ╚══════════════════════════════════════════════════════════════════╝

    public int readPortWord(int port) {
        if ((port & 0xFFFF) == 0x1F0) {
            return readDataWord();
        }
        return (readPort(port) & 0xFF) | ((readPort(port + 1) & 0xFF) << 8);
    }

    public void writePortWord(int port, int value) {
        if ((port & 0xFFFF) == 0x1F0) {
            writeDataWord(value & 0xFFFF);
            return;
        }
        writePort(port, value & 0xFF);
        writePort(port + 1, (value >>> 8) & 0xFF);
    }

    @Override
    public int readPortDword(int port) {
        if ((port & 0xFFFF) == 0x1F0) {
            int lo = readDataWord();
            int hi = readDataWord();
            return lo | (hi << 16);
        }
        return super.readPortDword(port);
    }

    @Override
    public void writePortDword(int port, int value) {
        if ((port & 0xFFFF) == 0x1F0) {
            writeDataWord(value & 0xFFFF);
            writeDataWord((value >>> 16) & 0xFFFF);
            return;
        }
        super.writePortDword(port, value);
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                     Data Port Read                              ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private int readDataLow() {
        // 8-Bit-Zugriff auf den ATAPI-Datenport darf nur EIN Byte verbrauchen.
        // Vorher wurde readDataWord() benutzt; bei Treibern, die INSB/byteweise
        // PIO verwenden, wurde dadurch jedes zweite Byte uebersprungen.
        if (dataBuffer == null || !dataToHost) {
            return 0xFF;
        }
        if (dataIndex >= dataLength) {
            return 0xFF;
        }

        int value = dataBuffer[dataIndex++] & 0xFF;

        // Pruefen ob aktueller DRQ-Block fertig
        if (dataIndex >= dataLength) {
            // Weiterer Transfer noetig?
            if (transferBytesRemaining > 0) {
                loadNextDataBlock();
            } else {
                // Transfer komplett
                commandComplete();
            }
        }

        return value;
    }

    private int readDataWord() {
        if (dataBuffer == null || !dataToHost) {
            return 0xFFFF;
        }
        if (dataIndex >= dataLength) {
            return 0xFFFF;
        }

        int lo = dataBuffer[dataIndex++] & 0xFF;
        int hi = 0;
        if (dataIndex < dataLength) {
            hi = dataBuffer[dataIndex++] & 0xFF;
        }

        // Pruefen ob aktueller DRQ-Block fertig
        if (dataIndex >= dataLength) {
            // Weiterer Transfer noetig?
            if (transferBytesRemaining > 0) {
                loadNextDataBlock();
            } else {
                // Transfer komplett
                commandComplete();
            }
        }

        return lo | (hi << 8);
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                     Data Port Write                             ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void writeDataLow(int value) {
        // 8-Bit-Zugriff auf den ATAPI-Datenport darf nur EIN Byte liefern.
        // Das alte writeDataWord(value) hat bei OUTSB/byteweisem PIO pro Host-
        // Byte zwei Bytes in den Packet-/Datenpuffer geschrieben (zweites Byte
        // immer 0). Dadurch wurden 12-Byte-ATAPI-CDBs nach 6 OUTB bereits
        // falsch ausgefuehrt und Parameterdaten korrumpiert.
        value &= 0xFF;

        if (expectingPacket) {
            // Packet-Daten byteweise empfangen (12 Byte CDB)
            if (packetIndex < 12) {
                packetBuffer[packetIndex++] = (byte) value;
            }
            if (packetIndex >= 12) {
                expectingPacket = false;
                executePacketCommand();
            }
            return;
        }

        // Normaler Daten-Write (MODE SELECT etc.) byteweise
        if (dataBuffer != null && !dataToHost) {
            if (dataIndex < dataLength) {
                dataBuffer[dataIndex++] = (byte) value;
            }
            if (dataIndex >= dataLength) {
                commandComplete();
            }
        }
    }

    private void writeDataWord(int value) {
        if (expectingPacket) {
            // Packet-Daten empfangen (12 Byte CDB)
            if (packetIndex < 12) {
                packetBuffer[packetIndex++] = (byte) (value & 0xFF);
            }
            if (packetIndex < 12) {
                packetBuffer[packetIndex++] = (byte) ((value >>> 8) & 0xFF);
            }
            if (packetIndex >= 12) {
                expectingPacket = false;
                executePacketCommand();
            }
            return;
        }

        // Normaler Daten-Write (MODE SELECT etc.)
        if (dataBuffer != null && !dataToHost) {
            if (dataIndex < dataLength) {
                dataBuffer[dataIndex++] = (byte) (value & 0xFF);
            }
            if (dataIndex < dataLength) {
                dataBuffer[dataIndex++] = (byte) ((value >>> 8) & 0xFF);
            }
            if (dataIndex >= dataLength) {
                commandComplete();
            }
        }
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                    ATA Command Execution                        ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void executeATACommand(int command) {
        if (!selectedDrivePresent()) {
            return;
        }

        clearIRQ();
        error = 0;

        int cmd = command & 0xFF;

        switch (cmd) {
            case 0x08: // DEVICE RESET
                atapiReset();
                break;

            case 0xA0: // PACKET (ATAPI)
                startPacketPhase();
                break;

            case 0xA1: // IDENTIFY PACKET DEVICE
                identifyPacketDevice();
                break;

            case 0x90: // EXECUTE DEVICE DIAGNOSTIC
                error = 0x01; // No error, device 0
                // ATAPI signature
                sectorCount = 0x01;
                sectorNumber = 0x01;
                cylinderLow = 0x14;
                cylinderHigh = 0xEB;
                status = 0;
                raiseIRQ();
                break;

            case 0xEC: // IDENTIFY DEVICE (ATA) - ATAPI soll ABRT setzen
                atapiAbortWithSignature();
                break;

            case 0xEF: // SET FEATURES
                // Akzeptieren, nichts tun
                status = STATUS_DRDY;
                raiseIRQ();
                break;

                // NOP / Power Management - akzeptieren
            case 0x00:
            case 0xE0:
            case 0xE1:
            case 0xE2:
            case 0xE3:
            case 0xE5:
            case 0xE6:
                status = STATUS_DRDY;
                raiseIRQ();
                break;

            default:
                // Unbekannter ATA-Befehl → Abort
                error = 0x04; // ABRT
                status = STATUS_DRDY | STATUS_ERR;
                raiseIRQ();
                break;
        }
    }

    private void atapiReset() {
        resetTransferState();
        error = 0x01;
        sectorCount = IR_CD | IR_IO;
        sectorNumber = 0x01;
        cylinderLow = 0x14;
        cylinderHigh = 0xEB;
        status = 0;
        raiseIRQ();
    }

    /**
     * IDENTIFY DEVICE (0xEC) auf ATAPI-Geraet: Laut ATAPI-Spec ABRT setzen und Signatur setzen,
     * damit der Host erkennt dass es ein ATAPI-Geraet ist.
     */
    private void atapiAbortWithSignature() {
        error = 0x04; // ABRT
        sectorCount = 0x01; // IDENTIFY abort re-establishes the ATAPI signature
        sectorNumber = 0x01;
        cylinderLow = 0x14;
        cylinderHigh = 0xEB;
        status = STATUS_ERR;
        raiseIRQ();
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                    ATAPI PACKET Phase                           ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void startPacketPhase() {
        // Warte auf 12 Byte CDB vom Host
        packetIndex = 0;
        expectingPacket = true;

        // Interrupt Reason: Command (C/D = 1), To Device (I/O = 0)
        sectorCount = IR_CD;

        // Byte Count aus Features (DMA bit etc.) - wir ignorieren DMA
        // cylinderLow/High bleiben als "requested byte count"

        status = STATUS_DRDY | STATUS_DRQ;
        // IDENTIFY word 0 reports microprocessor DRQ, not interrupt DRQ.
        // Consequently the command-packet request is polled and must not
        // generate an IRQ. Data/completion phases still raise IRQ15.
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                  ATAPI Packet Command                           ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void executePacketCommand() {
        int opcode = packetBuffer[0] & 0xFF;

        if (false) { // Debug
            StringBuilder sb = new StringBuilder("[CDROM] PACKET: ");
            for (int i = 0; i < 12; i++) {
                sb.append(String.format("%02X ", packetBuffer[i] & 0xFF));
            }
            System.out.println(sb.toString());
        }

        setActive(true);

        switch (opcode) {
            case 0x00:
                scsiTestUnitReady();
                break;
            case 0x03:
                scsiRequestSense();
                break;
            case 0x12:
                scsiInquiry();
                break;
            case 0x15:
                scsiModeSelect6();
                break;
            case 0x1A:
                scsiModeSense6();
                break;
            case 0x1B:
                scsiStartStopUnit();
                break;
            case 0x1E:
                scsiPreventAllowRemoval();
                break;
            case 0x25:
                scsiReadCapacity();
                break;
            case 0x28:
                scsiRead10();
                break;
            case 0x2B:
                scsiSeek();
                break;
            case 0x42:
                scsiReadSubChannel();
                break;
            case 0x45:
                scsiPlayAudio10();
                break;
            case 0x47:
                scsiPlayAudioMsf();
                break;
            case 0x4B:
                scsiPauseResume();
                break;
            case 0x43:
                scsiReadToc();
                break;
            case 0x44:
                scsiReadHeader();
                break;
            case 0x46:
                scsiGetConfiguration();
                break;
            case 0x4A:
                scsiGetEventStatusNotification();
                break;
            case 0x51:
                scsiReadDiscInformation();
                break;
            case 0x55:
                scsiModeSelect10();
                break;
            case 0x5A:
                scsiModeSense10();
                break;
            case 0xA5:
                scsiPlayAudio12();
                break;
            case 0xA8:
                scsiRead12();
                break;
            case 0xBD:
                scsiMechanismStatus();
                break;
            case 0xBE:
                scsiReadCD();
                break;
            case 0xBB:
                commandComplete();
                break; // SET CD SPEED; transfers are not mechanically throttled
            default:
                scsiError(SENSE_ILLEGAL_REQUEST, ASC_INVALID_COMMAND, 0x00);
                break;
        }
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                    SCSI/MMC Commands                             ║
    // ╚══════════════════════════════════════════════════════════════════╝

    // ── TEST UNIT READY (0x00) ──────────────────────────────────────────

    private void scsiTestUnitReady() {
        if (!checkMedium()) return;
        commandComplete();
    }

    // ── REQUEST SENSE (0x03) ────────────────────────────────────────────

    private void scsiRequestSense() {
        int allocLen = packetBuffer[4] & 0xFF;
        if (allocLen == 0) allocLen = 18;

        byte[] sense = new byte[18];
        sense[0] = (byte) 0xF0; // Valid + Current errors
        sense[2] = (byte) (senseKey & 0x0F);
        sense[7] = 10; // Additional sense length
        sense[12] = (byte) senseAsc;
        sense[13] = (byte) senseAscq;

        // Sense nach Lesen zuruecksetzen
        senseKey = SENSE_NONE;
        senseAsc = ASC_NO_ADDITIONAL_SENSE;
        senseAscq = 0x00;

        int len = Math.min(allocLen, sense.length);
        sendDataToHost(sense, 0, len);
    }

    // ── INQUIRY (0x12) ─────────────────────────────────────────────────

    private void scsiInquiry() {
        int allocLen = ((packetBuffer[3] & 0xFF) << 8) | (packetBuffer[4] & 0xFF);
        if (allocLen == 0) allocLen = 36;

        byte[] inq = new byte[36];
        inq[0] = 0x05; // Peripheral device type: CD-ROM
        inq[1] = (byte) 0x80; // Removable media
        inq[2] = 0x02; // ATAPI Version (SPC-1)
        inq[3] = 0x02; // Response data format (SPC)
        inq[4] = 31; // Additional length

        // Vendor (8 Bytes)
        fillAscii(inq, 8, 8, "JEMU    ");
        // Product (16 Bytes)
        fillAscii(inq, 16, 16, "ATAPI CD-ROM    ");
        // Revision (4 Bytes)
        fillAscii(inq, 32, 4, "1.0 ");

        int len = Math.min(allocLen, inq.length);
        sendDataToHost(inq, 0, len);
    }

    // ── MODE SENSE (6) (0x1A) ──────────────────────────────────────────

    private void scsiModeSense6() {
        int pageCode = packetBuffer[2] & 0x3F;
        int allocLen = packetBuffer[4] & 0xFF;
        if (allocLen == 0) allocLen = 256;

        byte[] response;
        switch (pageCode) {
            case 0x01: // Error Recovery
                response = modeSenseErrorRecovery(false);
                break;
            case 0x0D:
                response = buildModeSenseResponse(4, new byte[] {0x0d, 6, 0, 5, 0, 60, 0, 75});
                break;
            case 0x0E: // CD-ROM Audio Control
                response = modeSenseAudioControl(false);
                break;
            case 0x2A: // Capabilities & Mechanical Status
                response = modeSenseCapabilities(false);
                break;
            case 0x3F: // All pages
                response = modeSenseAllPages(false);
                break;
            default:
                scsiError(SENSE_ILLEGAL_REQUEST, ASC_INVALID_FIELD_IN_CDB, 0x00);
                return;
        }

        int len = Math.min(allocLen, response.length);
        sendDataToHost(response, 0, len);
    }

    // ── MODE SENSE (10) (0x5A) ─────────────────────────────────────────

    private void scsiModeSense10() {
        int pageCode = packetBuffer[2] & 0x3F;
        int allocLen = ((packetBuffer[7] & 0xFF) << 8) | (packetBuffer[8] & 0xFF);
        if (allocLen == 0) allocLen = 256;

        byte[] response;
        switch (pageCode) {
            case 0x01:
                response = modeSenseErrorRecovery(true);
                break;
            case 0x0D:
                response = buildModeSenseResponse(8, new byte[] {0x0d, 6, 0, 5, 0, 60, 0, 75});
                break;
            case 0x0E:
                response = modeSenseAudioControl(true);
                break;
            case 0x2A:
                response = modeSenseCapabilities(true);
                break;
            case 0x3F:
                response = modeSenseAllPages(true);
                break;
            default:
                scsiError(SENSE_ILLEGAL_REQUEST, ASC_INVALID_FIELD_IN_CDB, 0x00);
                return;
        }

        int len = Math.min(allocLen, response.length);
        sendDataToHost(response, 0, len);
    }

    // ── MODE SELECT (0x15 / 0x55) ──────────────────────────────────────

    private void scsiModeSelect6() {
        // Akzeptieren, Daten verwerfen
        commandComplete();
    }

    private void scsiModeSelect10() {
        commandComplete();
    }

    // ── START/STOP UNIT (0x1B) ─────────────────────────────────────────

    private void scsiStartStopUnit() {
        int loej = (packetBuffer[4] & 0x02) != 0 ? 1 : 0;
        int start = (packetBuffer[4] & 0x01);

        if (loej != 0 && start == 0) {
            // Eject
            if (!locked) {
                // Medium auswerfen (simuliert)
                System.out.println("[CDROM] Eject requested");
            }
        }
        commandComplete();
    }

    // ── PREVENT/ALLOW MEDIUM REMOVAL (0x1E) ────────────────────────────

    private void scsiPreventAllowRemoval() {
        locked = (packetBuffer[4] & 0x01) != 0;
        commandComplete();
    }

    // ── READ CAPACITY (0x25) ───────────────────────────────────────────

    private void scsiReadHeader() {
        if (!checkMedium()) return;
        int lba =
                ((packetBuffer[2] & 255) << 24)
                        | ((packetBuffer[3] & 255) << 16)
                        | ((packetBuffer[4] & 255) << 8)
                        | (packetBuffer[5] & 255);
        int length = ((packetBuffer[7] & 255) << 8) | (packetBuffer[8] & 255);
        if (lba < 0 || lba >= totalSectors) {
            scsiError(SENSE_ILLEGAL_REQUEST, 0x21, 0);
            return;
        }
        if (length == 0) {
            commandComplete();
            return;
        }
        byte[] header = new byte[8];
        header[0] = 1; // Mode 1 data track
        if ((packetBuffer[1] & 2) != 0) {
            int msf = lba + 150;
            header[5] = (byte) (msf / 4500);
            header[6] = (byte) (msf / 75 % 60);
            header[7] = (byte) (msf % 75);
        } else {
            header[4] = (byte) (lba >>> 24);
            header[5] = (byte) (lba >>> 16);
            header[6] = (byte) (lba >>> 8);
            header[7] = (byte) lba;
        }
        sendDataToHost(header, 0, Math.min(length, header.length));
    }

    private void scsiReadCapacity() {
        if (!checkMedium()) return;

        byte[] data = new byte[8];
        int lastLba = totalSectors > 0 ? totalSectors - 1 : 0;

        // Last LBA (Big-Endian)
        data[0] = (byte) ((lastLba >>> 24) & 0xFF);
        data[1] = (byte) ((lastLba >>> 16) & 0xFF);
        data[2] = (byte) ((lastLba >>> 8) & 0xFF);
        data[3] = (byte) (lastLba & 0xFF);

        // Block size (Big-Endian) = 2048
        data[4] = 0x00;
        data[5] = 0x00;
        data[6] = 0x08;
        data[7] = 0x00;

        sendDataToHost(data, 0, 8);
    }

    // ── READ (10) (0x28) ───────────────────────────────────────────────

    private void scsiRead10() {
        if (!checkMedium()) return;

        int lba =
                ((packetBuffer[2] & 0xFF) << 24)
                        | ((packetBuffer[3] & 0xFF) << 16)
                        | ((packetBuffer[4] & 0xFF) << 8)
                        | (packetBuffer[5] & 0xFF);

        int count = ((packetBuffer[7] & 0xFF) << 8) | (packetBuffer[8] & 0xFF);

        if (count == 0) {
            commandComplete();
            return;
        }

        readSectors(lba, count);
    }

    // ── READ (12) (0xA8) ───────────────────────────────────────────────

    private void scsiRead12() {
        if (!checkMedium()) return;

        int lba =
                ((packetBuffer[2] & 0xFF) << 24)
                        | ((packetBuffer[3] & 0xFF) << 16)
                        | ((packetBuffer[4] & 0xFF) << 8)
                        | (packetBuffer[5] & 0xFF);

        int count =
                ((packetBuffer[6] & 0xFF) << 24)
                        | ((packetBuffer[7] & 0xFF) << 16)
                        | ((packetBuffer[8] & 0xFF) << 8)
                        | (packetBuffer[9] & 0xFF);

        if (count == 0) {
            commandComplete();
            return;
        }

        readSectors(lba, count);
    }

    // ── SEEK (0x2B) ────────────────────────────────────────────────────

    private void scsiSeek() {
        if (!checkMedium()) return;
        commandComplete();
    }

    // ── READ SUB-CHANNEL (0x42) ────────────────────────────────────────

    private void scsiReadSubChannel() {
        if (!checkMedium()) return;

        int msf = (packetBuffer[1] & 0x02) != 0 ? 1 : 0;
        int subQ = (packetBuffer[2] & 0x40) != 0 ? 1 : 0;
        int dataFormat = packetBuffer[3] & 0xFF;
        int allocLen = ((packetBuffer[7] & 0xFF) << 8) | (packetBuffer[8] & 0xFF);

        if (allocLen == 0) {
            commandComplete();
            return;
        }

        // Audio-Status abfragen
        int audioStat = cdAudio.getAudioStatus();
        int curLba = cdAudio.getCurrentLba();

        byte[] data;
        if (subQ != 0 && dataFormat == 0x01) {
            // Current Position
            data = new byte[16];
            data[0] = 0x00; // Reserved
            data[1] = (byte) audioStat; // Audio status (from CDAudio engine)
            data[2] = 0x00; // Sub-channel data length MSB
            data[3] = 0x0C; // Sub-channel data length LSB (12)
            data[4] = 0x01; // Sub-channel data format code

            // Find current track for position info
            TrackInfo curTrack = findTrack(curLba);
            int trackNum = curTrack != null ? curTrack.number : 1;
            int trackRelLba = curTrack != null ? (curLba - curTrack.startLba) : 0;
            boolean isAudio = curTrack != null && curTrack.type == TRACK_TYPE_AUDIO;

            // ADR/Control: ADR=1 (Sub-Q current pos), Control=0x00(Audio)/0x04(Data)
            data[5] = (byte) (isAudio ? 0x10 : 0x14);
            data[6] = (byte) trackNum; // Track number
            data[7] = 0x01; // Index number

            if (msf != 0) {
                // Absolute address in MSF
                int[] absM = lbaToMsf(curLba);
                data[8] = 0x00;
                data[9] = (byte) absM[0];
                data[10] = (byte) absM[1];
                data[11] = (byte) absM[2];
                // Track-relative in MSF
                int[] relM = lbaToMsf(trackRelLba);
                data[12] = 0x00;
                data[13] = (byte) relM[0];
                data[14] = (byte) relM[1];
                data[15] = (byte) relM[2];
            } else {
                // Absolute address in LBA
                data[8] = (byte) ((curLba >>> 24) & 0xFF);
                data[9] = (byte) ((curLba >>> 16) & 0xFF);
                data[10] = (byte) ((curLba >>> 8) & 0xFF);
                data[11] = (byte) (curLba & 0xFF);
                // Track-relative in LBA
                data[12] = (byte) ((trackRelLba >>> 24) & 0xFF);
                data[13] = (byte) ((trackRelLba >>> 16) & 0xFF);
                data[14] = (byte) ((trackRelLba >>> 8) & 0xFF);
                data[15] = (byte) (trackRelLba & 0xFF);
            }
        } else {
            // Minimal header
            data = new byte[4];
            data[0] = 0x00;
            data[1] = (byte) audioStat;
            data[2] = 0x00;
            data[3] = 0x00;
        }

        int len = Math.min(allocLen, data.length);
        sendDataToHost(data, 0, len);
    }

    // ── PLAY AUDIO (10) (0x45) ─────────────────────────────────────────

    private void scsiPlayAudio10() {
        if (!checkMedium()) return;

        int startLba =
                ((packetBuffer[2] & 0xFF) << 24)
                        | ((packetBuffer[3] & 0xFF) << 16)
                        | ((packetBuffer[4] & 0xFF) << 8)
                        | (packetBuffer[5] & 0xFF);

        int transferLen = ((packetBuffer[7] & 0xFF) << 8) | (packetBuffer[8] & 0xFF);

        if (transferLen == 0) {
            cdAudio.stop();
            commandComplete();
            return;
        }

        int endLba = startLba + transferLen;
        if (endLba > leadOutLba) endLba = leadOutLba;

        cdAudio.play(startLba, endLba);
        commandComplete();
    }

    // ── PLAY AUDIO MSF (0x47) ──────────────────────────────────────────

    private void scsiPlayAudioMsf() {
        if (!checkMedium()) return;

        int startM = packetBuffer[3] & 0xFF;
        int startS = packetBuffer[4] & 0xFF;
        int startF = packetBuffer[5] & 0xFF;
        int endM = packetBuffer[6] & 0xFF;
        int endS = packetBuffer[7] & 0xFF;
        int endF = packetBuffer[8] & 0xFF;

        // MSF to LBA: LBA = (M * 60 + S) * 75 + F - 150
        int startLba = (startM * 60 + startS) * 75 + startF - 150;
        int endLba = (endM * 60 + endS) * 75 + endF - 150;

        if (startLba < 0) startLba = 0;
        if (endLba < startLba) endLba = startLba;
        if (endLba > leadOutLba) endLba = leadOutLba;

        if (startLba == endLba) {
            cdAudio.stop();
            commandComplete();
            return;
        }

        cdAudio.play(startLba, endLba);
        commandComplete();
    }

    // ── PLAY AUDIO (12) (0xA5) ─────────────────────────────────────────

    private void scsiPlayAudio12() {
        if (!checkMedium()) return;

        int startLba =
                ((packetBuffer[2] & 0xFF) << 24)
                        | ((packetBuffer[3] & 0xFF) << 16)
                        | ((packetBuffer[4] & 0xFF) << 8)
                        | (packetBuffer[5] & 0xFF);

        int transferLen =
                ((packetBuffer[6] & 0xFF) << 24)
                        | ((packetBuffer[7] & 0xFF) << 16)
                        | ((packetBuffer[8] & 0xFF) << 8)
                        | (packetBuffer[9] & 0xFF);

        if (transferLen == 0) {
            cdAudio.stop();
            commandComplete();
            return;
        }

        int endLba = startLba + transferLen;
        if (endLba > leadOutLba) endLba = leadOutLba;

        cdAudio.play(startLba, endLba);
        commandComplete();
    }

    // ── PAUSE/RESUME (0x4B) ────────────────────────────────────────────

    private void scsiPauseResume() {
        if (!checkMedium()) return;

        int resume = packetBuffer[8] & 0x01;
        if (resume != 0) {
            cdAudio.resume();
        } else {
            cdAudio.pause();
        }
        commandComplete();
    }

    // ── READ TOC (0x43) ────────────────────────────────────────────────

    private void scsiReadToc() {
        if (!checkMedium()) return;

        int msf = (packetBuffer[1] & 0x02) != 0 ? 1 : 0;
        int format = (packetBuffer[2] >>> 6) & 0x03;
        // Some drivers put format in byte 9 bits 6-7 too
        if (format == 0) {
            format = (packetBuffer[9] >>> 6) & 0x03;
        }
        int startTrack = packetBuffer[6] & 0xFF;
        int allocLen = ((packetBuffer[7] & 0xFF) << 8) | (packetBuffer[8] & 0xFF);

        if (allocLen == 0) {
            commandComplete();
            return;
        }

        byte[] toc;

        switch (format) {
            case 0x00: // TOC
                toc = buildTocFormat0(msf, startTrack);
                break;
            case 0x01: // Session Info
                toc = buildTocFormat1(msf);
                break;
            case 0x02: // Full TOC (Raw)
                toc = buildTocFormat2(msf);
                break;
            default:
                scsiError(SENSE_ILLEGAL_REQUEST, ASC_INVALID_FIELD_IN_CDB, 0x00);
                return;
        }

        int len = Math.min(allocLen, toc.length);
        sendDataToHost(toc, 0, len);
    }

    // ── GET CONFIGURATION (0x46) ───────────────────────────────────────

    private void scsiGetConfiguration() {
        int allocLen = ((packetBuffer[7] & 0xFF) << 8) | (packetBuffer[8] & 0xFF);
        if (allocLen == 0) allocLen = 8;

        // Minimal Feature Header
        byte[] data = new byte[8];
        // Data Length (Big-Endian, excl. itself)
        int dataLen = data.length - 4;
        data[0] = (byte) ((dataLen >>> 24) & 0xFF);
        data[1] = (byte) ((dataLen >>> 16) & 0xFF);
        data[2] = (byte) ((dataLen >>> 8) & 0xFF);
        data[3] = (byte) (dataLen & 0xFF);
        // Current Profile: CD-ROM (0x0008)
        data[6] = 0x00;
        data[7] = 0x08;

        int len = Math.min(allocLen, data.length);
        sendDataToHost(data, 0, len);
    }

    // ── GET EVENT/STATUS NOTIFICATION (0x4A) ───────────────────────────

    private void scsiGetEventStatusNotification() {
        int polled = (packetBuffer[1] & 0x01);
        int allocLen = ((packetBuffer[7] & 0xFF) << 8) | (packetBuffer[8] & 0xFF);

        if (polled == 0) {
            // Asynchronous mode nicht unterstuetzt
            scsiError(SENSE_ILLEGAL_REQUEST, ASC_INVALID_FIELD_IN_CDB, 0x00);
            return;
        }

        // Event Header + Media event
        byte[] data = new byte[8];
        data[0] = 0x00; // Event Descriptor Length MSB
        data[1] = 0x06; // Event Descriptor Length LSB
        data[2] = 0x04; // Notification Class: Media
        data[3] = 0x10; // Supported Events: Media

        if (mediumChanged) {
            data[4] = 0x02; // Media Event: New Media
            mediumChanged = false;
        } else if (mediumPresent) {
            data[4] = 0x00; // Media Event: No Change
        } else {
            data[4] = 0x03; // Media Event: Media Removal
        }
        data[5] = (byte) (mediumPresent ? 0x02 : 0x00); // Media Status: door closed, media present
        data[6] = 0x00;
        data[7] = 0x00;

        int len = Math.min(allocLen, data.length);
        sendDataToHost(data, 0, len);
    }

    // ── READ DISC INFORMATION (0x51) ───────────────────────────────────

    private void scsiReadDiscInformation() {
        if (!checkMedium()) return;

        int allocLen = ((packetBuffer[7] & 0xFF) << 8) | (packetBuffer[8] & 0xFF);

        byte[] data = new byte[34];
        data[0] = 0x00; // Disc Information Length MSB
        data[1] = 0x20; // Disc Information Length LSB (32)
        data[2] = 0x0E; // Disc Status: Complete, Last Session Complete
        data[3] = 0x01; // First track number
        data[4] = 0x01; // Number of sessions LSB
        data[5] = 0x01; // First track in last session LSB
        data[6] = (byte) (tracks.isEmpty() ? 1 : tracks.get(tracks.size() - 1).number);

        int len = Math.min(allocLen, data.length);
        sendDataToHost(data, 0, len);
    }

    // ── MECHANISM STATUS (0xBD) ────────────────────────────────────────

    private void scsiMechanismStatus() {
        int allocLen = ((packetBuffer[8] & 0xFF) << 8) | (packetBuffer[9] & 0xFF);

        byte[] data = new byte[8];
        data[0] = 0x00; // Fault=0, Changer State=0, Current Slot=0
        data[1] = 0x00; // Mechanism State: Idle (Bits 7-5 = 000)
        // Current LBA = 0
        data[2] = 0x00;
        data[3] = 0x00;
        data[4] = 0x00;
        // Number of slots available
        data[5] = 0x01;
        // Slot table length
        data[6] = 0x00;
        data[7] = 0x00;

        int len = Math.min(allocLen, data.length);
        sendDataToHost(data, 0, len);
    }

    // ── READ CD (0xBE) ─────────────────────────────────────────────────

    private void scsiReadCD() {
        if (!checkMedium()) return;

        int lba =
                ((packetBuffer[2] & 0xFF) << 24)
                        | ((packetBuffer[3] & 0xFF) << 16)
                        | ((packetBuffer[4] & 0xFF) << 8)
                        | (packetBuffer[5] & 0xFF);

        int count =
                ((packetBuffer[6] & 0xFF) << 16)
                        | ((packetBuffer[7] & 0xFF) << 8)
                        | (packetBuffer[8] & 0xFF);

        int flags = packetBuffer[9] & 0xFF;
        // Bits 7-5: Expected sector type (0=all, 1=CD-DA, 2=Mode1, 3=Mode2...)
        // Bit 4: SYNC field
        // Bit 3: Sub-header
        // Bit 2: Header
        // Bit 1: User Data
        // Bit 0: EDC/ECC

        if (count == 0) {
            commandComplete();
            return;
        }

        boolean wantUserData = (flags & 0x10) != 0; // F1 bit
        // Vereinfachung: wir liefern immer 2048 Byte User Data
        readSectors(lba, count);
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                   Sector Read Engine                            ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void readSectors(int startLba, int sectorCount) {
        if (startLba < 0 || startLba >= totalSectors) {
            scsiError(SENSE_ILLEGAL_REQUEST, ASC_INVALID_FIELD_IN_CDB, 0x00);
            return;
        }
        if (startLba + sectorCount > totalSectors) {
            sectorCount = totalSectors - startLba;
        }

        int totalBytes = sectorCount * SECTOR_SIZE_DATA;
        byte[] allData = new byte[totalBytes];

        for (int i = 0; i < sectorCount; i++) {
            int lba = startLba + i;
            if (!readSectorData(lba, allData, i * SECTOR_SIZE_DATA)) {
                scsiError(SENSE_MEDIUM_ERROR, 0x11, 0x00); // Unrecovered Read Error
                return;
            }
        }

        sendLargeDataToHost(allData, totalBytes);
    }

    /** Liest die User-Data (2048 Bytes) eines Sektors an der gegebenen LBA-Position. */
    private boolean readSectorData(int lba, byte[] dest, int destOffset) {
        if (imageFile == null || lba < 0 || lba >= totalSectors) {
            return false;
        }

        TrackInfo track = findTrack(lba);
        if (track == null) {
            // Ausserhalb aller Tracks → Nullen liefern
            Arrays.fill(dest, destOffset, destOffset + SECTOR_SIZE_DATA, (byte) 0);
            return true;
        }

        if (track.type == TRACK_TYPE_AUDIO) {
            // Audio-Sektor als Daten lesen → Daten-Sektor-Request auf Audio-Track
            // OAKCDROM und MSCDEX erwarten hier keinen Fehler, sondern leere/stille Daten
            // Einige Mixed-Mode CDs haben Audio-Tracks, die man nicht als Daten lesen kann
            // Wir liefern die Raw-Audio-Daten (oder Stille wenn das nicht gewuenscht ist)
            Arrays.fill(dest, destOffset, destOffset + SECTOR_SIZE_DATA, (byte) 0);
            return true;
        }

        int sectorInTrack = lba - track.startLba;
        long fileOffset =
                track.fileOffset + (long) sectorInTrack * track.sectorSize + track.dataOffset;

        try {
            synchronized (imageFile) {
                imageFile.seek(fileOffset);
                int bytesToRead =
                        Math.min(SECTOR_SIZE_DATA, (int) (imageFile.length() - fileOffset));
                if (bytesToRead < SECTOR_SIZE_DATA) {
                    Arrays.fill(dest, destOffset, destOffset + SECTOR_SIZE_DATA, (byte) 0);
                    if (bytesToRead > 0) {
                        imageFile.readFully(dest, destOffset, bytesToRead);
                    }
                } else {
                    imageFile.readFully(dest, destOffset, SECTOR_SIZE_DATA);
                }
            }
            return true;
        } catch (IOException ex) {
            System.out.println("[CDROM] Read error at LBA " + lba + ": " + ex.getMessage());
            return false;
        }
    }

    /** Findet den Track fuer Audio-Wiedergabe. Package-sichtbar fuer PC486CDAudio. */
    TrackInfo findTrackForAudio(int lba) {
        return findTrack(lba);
    }

    /** Findet den Track, der den gegebenen LBA enthaelt. Package-sichtbar fuer PC486CDAudio. */
    TrackInfo findTrack(int lba) {
        for (int i = tracks.size() - 1; i >= 0; i--) {
            TrackInfo t = tracks.get(i);
            if (lba >= t.startLba && lba < t.endLba) {
                return t;
            }
        }
        return null;
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                    TOC Building                                 ║
    // ╚══════════════════════════════════════════════════════════════════╝

    /** Format 0: Standard TOC - Track-Eintraege + Lead-Out */
    private byte[] buildTocFormat0(int msf, int startTrack) {
        // Sammle relevante Tracks
        List<TrackInfo> relevantTracks = new ArrayList<TrackInfo>();
        for (TrackInfo t : tracks) {
            if (t.number >= startTrack) {
                relevantTracks.add(t);
            }
        }

        int firstTrack = tracks.isEmpty() ? 1 : tracks.get(0).number;
        int lastTrack = tracks.isEmpty() ? 1 : tracks.get(tracks.size() - 1).number;

        // Jeder Eintrag = 8 Bytes. Header = 4 Bytes.
        int numEntries = relevantTracks.size() + 1; // +1 fuer Lead-Out (Track 0xAA)
        int totalLen = 4 + numEntries * 8;
        byte[] toc = new byte[totalLen];

        // Header
        int dataLen = totalLen - 2;
        toc[0] = (byte) ((dataLen >>> 8) & 0xFF);
        toc[1] = (byte) (dataLen & 0xFF);
        toc[2] = (byte) firstTrack;
        toc[3] = (byte) lastTrack;

        int offset = 4;
        for (TrackInfo t : relevantTracks) {
            toc[offset + 0] = 0x00; // Reserved
            // ADR (bits 7-4) + Control (bits 3-0)
            // Control: 0x04 = Data, 0x00 = Audio (2-channel)
            toc[offset + 1] = (byte) ((t.type == TRACK_TYPE_DATA) ? 0x14 : 0x10);
            toc[offset + 2] = (byte) t.number;
            toc[offset + 3] = 0x00; // Reserved

            if (msf != 0) {
                int[] m = lbaToMsf(t.startLba);
                toc[offset + 4] = 0x00;
                toc[offset + 5] = (byte) m[0];
                toc[offset + 6] = (byte) m[1];
                toc[offset + 7] = (byte) m[2];
            } else {
                toc[offset + 4] = (byte) ((t.startLba >>> 24) & 0xFF);
                toc[offset + 5] = (byte) ((t.startLba >>> 16) & 0xFF);
                toc[offset + 6] = (byte) ((t.startLba >>> 8) & 0xFF);
                toc[offset + 7] = (byte) (t.startLba & 0xFF);
            }
            offset += 8;
        }

        // Lead-Out entry (Track 0xAA)
        toc[offset + 0] = 0x00;
        toc[offset + 1] = 0x14; // Data Lead-Out
        toc[offset + 2] = (byte) 0xAA;
        toc[offset + 3] = 0x00;

        if (msf != 0) {
            int[] m = lbaToMsf(leadOutLba);
            toc[offset + 4] = 0x00;
            toc[offset + 5] = (byte) m[0];
            toc[offset + 6] = (byte) m[1];
            toc[offset + 7] = (byte) m[2];
        } else {
            toc[offset + 4] = (byte) ((leadOutLba >>> 24) & 0xFF);
            toc[offset + 5] = (byte) ((leadOutLba >>> 16) & 0xFF);
            toc[offset + 6] = (byte) ((leadOutLba >>> 8) & 0xFF);
            toc[offset + 7] = (byte) (leadOutLba & 0xFF);
        }

        return toc;
    }

    /** Format 1: Session Info */
    private byte[] buildTocFormat1(int msf) {
        byte[] toc = new byte[12];
        int dataLen = 10;
        toc[0] = (byte) ((dataLen >>> 8) & 0xFF);
        toc[1] = (byte) (dataLen & 0xFF);
        toc[2] = 0x01; // First session
        toc[3] = 0x01; // Last session

        // First track in last session
        int firstTrack = tracks.isEmpty() ? 1 : tracks.get(0).number;
        int firstLba = tracks.isEmpty() ? 0 : tracks.get(0).startLba;

        toc[4] = 0x00;
        toc[5] = 0x14; // ADR/Control
        toc[6] = (byte) firstTrack;
        toc[7] = 0x00;

        if (msf != 0) {
            int[] m = lbaToMsf(firstLba);
            toc[8] = 0x00;
            toc[9] = (byte) m[0];
            toc[10] = (byte) m[1];
            toc[11] = (byte) m[2];
        } else {
            toc[8] = (byte) ((firstLba >>> 24) & 0xFF);
            toc[9] = (byte) ((firstLba >>> 16) & 0xFF);
            toc[10] = (byte) ((firstLba >>> 8) & 0xFF);
            toc[11] = (byte) (firstLba & 0xFF);
        }

        return toc;
    }

    /** Format 2: Full/Raw TOC */
    private byte[] buildTocFormat2(int msf) {
        // Vereinfachte Antwort mit A0, A1, A2 Eintraegen + Track-Eintraege
        int firstTrack = tracks.isEmpty() ? 1 : tracks.get(0).number;
        int lastTrack = tracks.isEmpty() ? 1 : tracks.get(tracks.size() - 1).number;

        int numEntries = 3 + tracks.size(); // A0, A1, A2 + Tracks
        int totalLen = 4 + numEntries * 11;
        byte[] toc = new byte[totalLen];

        int dataLen = totalLen - 2;
        toc[0] = (byte) ((dataLen >>> 8) & 0xFF);
        toc[1] = (byte) (dataLen & 0xFF);
        toc[2] = 0x01; // First session
        toc[3] = 0x01; // Last session

        int offset = 4;

        // A0: First track number
        toc[offset + 0] = 0x01; // Session
        toc[offset + 1] = 0x14; // ADR/Control
        toc[offset + 2] = 0x00; // TNO
        toc[offset + 3] = (byte) 0xA0; // POINT
        toc[offset + 4] = 0;
        toc[offset + 5] = 0;
        toc[offset + 6] = 0; // PMSF (Min/Sec/Frame of POINT)
        toc[offset + 7] = 0; // Zero
        toc[offset + 8] = (byte) firstTrack; // PMIN = First Track
        toc[offset + 9] = 0x00; // PSEC = Disc Type (0=CD-DA/Data)
        toc[offset + 10] = 0x00;
        offset += 11;

        // A1: Last track number
        toc[offset + 0] = 0x01;
        toc[offset + 1] = 0x14;
        toc[offset + 2] = 0x00;
        toc[offset + 3] = (byte) 0xA1;
        toc[offset + 4] = 0;
        toc[offset + 5] = 0;
        toc[offset + 6] = 0;
        toc[offset + 7] = 0;
        toc[offset + 8] = (byte) lastTrack;
        toc[offset + 9] = 0;
        toc[offset + 10] = 0;
        offset += 11;

        // A2: Lead-Out
        int[] leadOutMsf = lbaToMsf(leadOutLba);
        toc[offset + 0] = 0x01;
        toc[offset + 1] = 0x14;
        toc[offset + 2] = 0x00;
        toc[offset + 3] = (byte) 0xA2;
        toc[offset + 4] = 0;
        toc[offset + 5] = 0;
        toc[offset + 6] = 0;
        toc[offset + 7] = 0;
        toc[offset + 8] = (byte) leadOutMsf[0];
        toc[offset + 9] = (byte) leadOutMsf[1];
        toc[offset + 10] = (byte) leadOutMsf[2];
        offset += 11;

        // Track entries
        for (TrackInfo t : tracks) {
            int[] tmf = lbaToMsf(t.startLba);
            toc[offset + 0] = 0x01;
            toc[offset + 1] = (byte) ((t.type == TRACK_TYPE_DATA) ? 0x14 : 0x10);
            toc[offset + 2] = 0x00;
            toc[offset + 3] = (byte) t.number;
            toc[offset + 4] = 0;
            toc[offset + 5] = 0;
            toc[offset + 6] = 0;
            toc[offset + 7] = 0;
            toc[offset + 8] = (byte) tmf[0];
            toc[offset + 9] = (byte) tmf[1];
            toc[offset + 10] = (byte) tmf[2];
            offset += 11;
        }

        return toc;
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                   MODE SENSE Pages                              ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private byte[] modeSenseErrorRecovery(boolean is10Byte) {
        int headerLen = is10Byte ? 8 : 4;
        byte[] page =
                new byte[] {
                    0x01, // Page code
                    0x06, // Page length
                    (byte) 0xC0, // AWRE + ARRE
                    0x01, // Read retry count
                    0x00,
                    0x00,
                    0x00,
                    0x00
                };
        return buildModeSenseResponse(headerLen, page);
    }

    private byte[] modeSenseAudioControl(boolean is10Byte) {
        int headerLen = is10Byte ? 8 : 4;
        byte[] page =
                new byte[] {
                    0x0E, // Page code
                    0x0E, // Page length
                    0x04, // IMMED | SOTC
                    0x00, // Reserved
                    0x00,
                    0x00, // Obsolete
                    0x00,
                    0x00, // Obsolete
                    0x01, // Port 0 channel selection (L)
                    (byte) 0xFF, // Port 0 volume
                    0x02, // Port 1 channel selection (R)
                    (byte) 0xFF, // Port 1 volume
                    0x00,
                    0x00, // Port 2 (disabled)
                    0x00,
                    0x00 // Port 3 (disabled)
                };
        return buildModeSenseResponse(headerLen, page);
    }

    private byte[] modeSenseCapabilities(boolean is10Byte) {
        int headerLen = is10Byte ? 8 : 4;
        byte[] page =
                new byte[] {
                    0x2A, // Page code
                    0x14, // Page length (20 bytes)
                    0x03, // CD-R read + CD-RW read  (read capabilities)
                    0x00, // No write capabilities
                    0x71, // Audio play, Composite, Digital port 1, Mode 2 Form 1, Multi-Session
                    0x00, // No CD-RW
                    0x29, // Lock, Eject, Tray type
                    0x00, // Reserved
                    0x02,
                    (byte) 0xC2, // Obsolete (max speed = 706 KB/s = ~4x)
                    0x00,
                    0x02, // Number of volume levels
                    0x00,
                    0x00, // Buffer size
                    0x02,
                    (byte) 0xC2, // Current speed
                    0x00,
                    0x00, // Reserved
                    0x00,
                    0x00, // Reserved
                    0x00,
                    0x00 // Reserved
                };
        return buildModeSenseResponse(headerLen, page);
    }

    private byte[] modeSenseAllPages(boolean is10Byte) {
        int headerLen = is10Byte ? 8 : 4;
        byte[] errPage = {0x01, 0x06, (byte) 0xC0, 0x01, 0x00, 0x00, 0x00, 0x00};
        byte[] audioPage = {
            0x0E,
            0x0E,
            0x04,
            0x00,
            0x00,
            0x00,
            0x00,
            0x00,
            0x01,
            (byte) 0xFF,
            0x02,
            (byte) 0xFF,
            0x00,
            0x00,
            0x00,
            0x00
        };
        byte[] capPage = {
            0x2A,
            0x14,
            0x03,
            0x00,
            0x71,
            0x00,
            0x29,
            0x00,
            0x02,
            (byte) 0xC2,
            0x00,
            0x02,
            0x00,
            0x00,
            0x02,
            (byte) 0xC2,
            0x00,
            0x00,
            0x00,
            0x00,
            0x00,
            0x00
        };

        byte[] cdPage = {0x0d, 6, 0, 5, 0, 60, 0, 75};
        int totalPages = errPage.length + cdPage.length + audioPage.length + capPage.length;
        byte[] allPages = new byte[totalPages];
        int off = 0;
        System.arraycopy(errPage, 0, allPages, off, errPage.length);
        off += errPage.length;
        System.arraycopy(cdPage, 0, allPages, off, cdPage.length);
        off += cdPage.length;
        System.arraycopy(audioPage, 0, allPages, off, audioPage.length);
        off += audioPage.length;
        System.arraycopy(capPage, 0, allPages, off, capPage.length);

        return buildModeSenseResponse(headerLen, allPages);
    }

    private byte[] buildModeSenseResponse(int headerLen, byte[] pageData) {
        byte[] response = new byte[headerLen + pageData.length];

        if (headerLen == 4) {
            // Mode Sense (6) header
            response[0] = (byte) (response.length - 1); // Mode Data Length
            response[1] = 0x00; // Medium type: 0 (default)
            response[2] = 0x00; // Device-specific parameter
            response[3] = 0x00; // Block descriptor length = 0
        } else {
            // Mode Sense (10) header
            int len = response.length - 2;
            response[0] = (byte) ((len >>> 8) & 0xFF);
            response[1] = (byte) (len & 0xFF);
            response[2] = 0x00; // Medium type
            response[3] = 0x00; // Device-specific
            response[4] = 0x00; // Reserved
            response[5] = 0x00; // Reserved
            response[6] = 0x00; // Block descriptor length MSB
            response[7] = 0x00; // Block descriptor length LSB
        }

        System.arraycopy(pageData, 0, response, headerLen, pageData.length);
        return response;
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                  IDENTIFY PACKET DEVICE                         ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void identifyPacketDevice() {
        byte[] id = new byte[512];

        // Word 0: General Configuration
        // Bit 15-14: 10 = ATAPI device
        // Bit 12-8: 00101 = CD-ROM device
        // Bit 7: 1 = removable media
        // Bit 6: 0
        // Bit 5: 0
        // Bit 1-0: 00 = 12-byte command packet, Microprocessor DRQ
        putWord(id, 0, 0x8580);

        // Words 10-19: Serial number (20 ASCII chars)
        putString(id, 10, 20, "JEMU-CDROM-00001    ");

        // Words 23-26: Firmware revision (8 ASCII chars)
        putString(id, 23, 8, "1.0     ");

        // Words 27-46: Model number (40 ASCII chars)
        putString(id, 27, 40, "JEMU ATAPI CD-ROM Drive                 ");

        // Word 47: Reserved
        putWord(id, 47, 0x0000);

        // Word 48: Reserved (=1 fuer Trust)
        putWord(id, 48, 0x0000);

        // Word 49: Capabilities
        //   Bit 9 = LBA supported
        //   Bit 8 = DMA supported (0)
        putWord(id, 49, 0x0200);

        // Word 50: Reserved
        putWord(id, 50, 0x0000);

        // Word 51: PIO timing mode
        putWord(id, 51, 0x0200);

        // Word 53: words 64-70 (advanced PIO timing) are valid. Bit 0 must
        // remain clear for ATAPI because no current CHS words 54-58 exist.
        putWord(id, 53, 0x0002);

        // Word 62: Single-word DMA
        putWord(id, 62, 0x0000);

        // Word 63: Multiword DMA
        putWord(id, 63, 0x0000);

        // Word 64: PIO modes supported (mode 3 + 4)
        putWord(id, 64, 0x0003);

        // Word 80: ATA/ATAPI-4
        putWord(id, 80, 0x001E);

        // Word 82-84: Command sets
        putWord(id, 82, 0x0000);
        putWord(id, 83, 0x0000);
        putWord(id, 84, 0x0000);

        // Daten an Host senden
        dataBuffer = id;
        dataIndex = 0;
        dataLength = 512;
        dataToHost = true;
        transferBytesRemaining = 0;

        sectorCount = IR_IO; // Data phase, to host
        cylinderLow = (byte) (512 & 0xFF);
        cylinderHigh = (byte) ((512 >>> 8) & 0xFF);
        status = STATUS_DRQ | STATUS_DRDY;
        raiseIRQ();
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║              Data Transfer / Command Completion                  ║
    // ╚══════════════════════════════════════════════════════════════════╝

    /** Sendet eine kleine Datenmenge (< MAX_TRANSFER_SIZE) an den Host. */
    private void sendDataToHost(byte[] data, int offset, int length) {
        if (length <= 0) {
            commandComplete();
            return;
        }

        int actualLen = Math.min(length, MAX_TRANSFER_SIZE);
        if (offset != 0 || data.length != actualLen) {
            byte[] buf = new byte[actualLen];
            System.arraycopy(data, offset, buf, 0, actualLen);
            dataBuffer = buf;
        } else {
            dataBuffer = data;
        }
        dataIndex = 0;
        dataLength = actualLen;
        dataToHost = true;
        transferBytesRemaining = 0;

        // Interrupt Reason: Data, To Host
        sectorCount = IR_IO;

        // Byte Count
        cylinderLow = (byte) (actualLen & 0xFF);
        cylinderHigh = (byte) ((actualLen >>> 8) & 0xFF);

        status = STATUS_DRQ;
        raiseIRQ();
    }

    /** Sendet groessere Datenmengen in Bloecken an den Host. */
    private void sendLargeDataToHost(byte[] allData, int totalLength) {
        if (totalLength <= 0) {
            commandComplete();
            return;
        }

        dataBuffer = allData;
        dataToHost = true;

        if (totalLength <= MAX_TRANSFER_SIZE) {
            // Passt in einen Block
            dataIndex = 0;
            dataLength = totalLength;
            transferBytesRemaining = 0;
        } else {
            // Erster Block
            dataIndex = 0;
            dataLength = MAX_TRANSFER_SIZE;
            transferBytesRemaining = totalLength - MAX_TRANSFER_SIZE;
            currentBlockOffset = MAX_TRANSFER_SIZE;
        }

        sectorCount = IR_IO;
        cylinderLow = (byte) (dataLength & 0xFF);
        cylinderHigh = (byte) ((dataLength >>> 8) & 0xFF);
        status = STATUS_DRQ;
        raiseIRQ();
    }

    /** Wird aufgerufen wenn ein DRQ-Block komplett gelesen wurde und es noch mehr Daten gibt. */
    private void loadNextDataBlock() {
        if (dataBuffer == null || transferBytesRemaining <= 0) {
            commandComplete();
            return;
        }

        int blockSize = Math.min(transferBytesRemaining, MAX_TRANSFER_SIZE);

        // Wir benutzen denselben Puffer, verschieben aber den Index
        dataIndex = currentBlockOffset;
        dataLength = currentBlockOffset + blockSize;
        currentBlockOffset += blockSize;
        transferBytesRemaining -= blockSize;

        sectorCount = IR_IO;
        cylinderLow = (byte) (blockSize & 0xFF);
        cylinderHigh = (byte) ((blockSize >>> 8) & 0xFF);
        status = STATUS_DRQ;
        raiseIRQ();
    }

    /** Beendet einen ATAPI-Befehl erfolgreich. */
    private void commandComplete() {
        dataBuffer = null;
        dataIndex = 0;
        dataLength = 0;
        dataToHost = false;
        transferBytesRemaining = 0;

        sectorCount = IR_CD | IR_IO; // Command complete, to host
        error = 0;
        status = STATUS_DRDY;
        setActive(false);
        raiseIRQ();
    }

    /** Meldet einen SCSI-Fehler. */
    private void scsiError(int key, int asc, int ascq) {
        senseKey = key;
        senseAsc = asc;
        senseAscq = ascq;

        dataBuffer = null;
        dataIndex = 0;
        dataLength = 0;
        dataToHost = false;
        transferBytesRemaining = 0;

        sectorCount = 0x01; // ATA/ATAPI reset signature (not a packet completion)
        error = (key << 4) | 0x04; // Sense Key in upper nibble, ABRT
        status = STATUS_ERR | STATUS_DRDY;
        setActive(false);
        raiseIRQ();
    }

    /** Prueft ob ein Medium eingelegt ist und ob ein UNIT ATTENTION (Medium Changed) ansteht. */
    private boolean checkMedium() {
        if (!mediumPresent) {
            scsiError(SENSE_NOT_READY, ASC_MEDIUM_NOT_PRESENT, 0x00);
            return false;
        }
        if (mediumChanged) {
            mediumChanged = false;
            scsiError(SENSE_UNIT_ATTENTION, ASC_MEDIUM_CHANGED, 0x00);
            return false;
        }
        return true;
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                    Device Control                               ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void writeDeviceControl(int value) {
        int old = deviceControl;
        deviceControl = value & 0xFF;

        boolean sRST = (deviceControl & 0x04) != 0;
        if (sRST) {
            status = STATUS_BSY;
            resetTransferState();
            setActive(false);
            clearIRQ();
            return;
        }

        if ((old & 0x04) != 0 && !sRST) {
            // Reset flanke 1→0
            reset();
            return;
        }

        if (((old ^ deviceControl) & 0x02) != 0) {
            notifyIRQChanged();
        }
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                      IRQ Management                             ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void raiseIRQ() {
        irqPending = true;
        notifyIRQChanged();
    }

    private void clearIRQ() {
        irqPending = false;
        notifyIRQChanged();
    }

    boolean isIRQAsserted() {
        return irqPending && (deviceControl & 0x02) == 0;
    }

    private void notifyIRQChanged() {
        if (irqSink != null) {
            irqSink.irqStateChanged();
        }
    }

    private void setActive(boolean active) {
        if (activityDrive != null) {
            activityDrive.setActive(active);
        }
    }

    private boolean selectedDrivePresent() {
        return ((driveHead >>> 4) & 1) == driveSelect;
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                    Identify Helpers                              ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private static void putWord(byte[] buf, int word, int value) {
        int offset = word * 2;
        if (offset + 1 < buf.length) {
            buf[offset] = (byte) (value & 0xFF);
            buf[offset + 1] = (byte) ((value >>> 8) & 0xFF);
        }
    }

    private static void putString(byte[] buf, int startWord, int byteLength, String value) {
        int offset = startWord * 2;
        StringBuilder sb = new StringBuilder(value);
        while (sb.length() < byteLength) sb.append(' ');
        String padded = sb.toString();

        for (int i = 0; i < byteLength; i += 2) {
            if (offset + i + 1 >= buf.length) break;
            char c0 = padded.charAt(i);
            char c1 = (i + 1) < padded.length() ? padded.charAt(i + 1) : ' ';
            // ATA byte-swap: high byte first
            buf[offset + i] = (byte) c1;
            buf[offset + i + 1] = (byte) c0;
        }
    }

    private static void fillAscii(byte[] buf, int offset, int length, String text) {
        for (int i = 0; i < length; i++) {
            buf[offset + i] = (byte) (i < text.length() ? text.charAt(i) : ' ');
        }
    }
}
