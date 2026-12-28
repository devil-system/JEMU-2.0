/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulation eines ATA-1/ATA-2 IDE-Festplatten-Controllers (Primary Channel, Drive
 *               0 only).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import jemu.core.device.Device;
import jemu.core.device.storage.floppy.Drive;

/**
 * Emulation eines ATA-1/ATA-2 IDE-Festplatten-Controllers (Primary Channel, Drive 0 only).
 * Unterstützt CHS- und LBA-Modus, READ/WRITE SECTORS, READ/WRITE MULTIPLE, READ VERIFY, IDENTIFY
 * DEVICE, INITIALIZE DRIVE PARAMETERS, SET MULTIPLE MODE, RECALIBRATE, SEEK und SET FEATURES.
 *
 * <p>Wesentliche Korrekturen gegenüber der vorherigen Version: • Die Geometrie wird nicht mehr
 * starr 16/63 vorgegeben; statt dessen wird beim Laden eines Image eine "BIOS-freundliche"
 * Geometrie berechnet, die das CHS-Limit (16·63·1024) einhält und das gesamte Image abdeckt, ohne
 * darüber hinaus zu zeigen. • INITIALIZE DRIVE PARAMETERS (0x91) übernimmt jetzt tatsächlich die
 * vom BIOS gewünschte Translation (heads/sectors-per-track). Die folgende IDENTIFY-Antwort spiegelt
 * diese Werte in den "current CHS"-Words 54-56 + 57-58 wider – sonst schlägt INT-13h fehl. •
 * READ/WRITE MULTIPLE arbeiten jetzt korrekt in Blöcken von 'multipleSectorCount' Sektoren mit IRQ
 * pro Block (statt das ganze Kommando als ein riesiger Puffer). • Word 0/49/53/82/83 in IDENTIFY
 * werden mit BIOS-tauglichen Werten gefüllt (LBA + IORDY-Bits, ATA-2-Konformität). •
 * currentLba()/updateTaskFileFromLba() benutzen jetzt die *aktuell vom BIOS programmierte*
 * Translation – nicht mehr die feste Default-Geometrie. Dadurch funktionieren auch kleinere Images
 * (z.B. 10 MB FreeDOS-Boot) zuverlässig. • Beim Laden eines Image wird der CMOS-HDD-Type-Slot auf
 * "User defined" (Type 47/0xF) gesetzt und die Geometrie in die entsprechenden NVRAM-Bytes
 * geschrieben, damit das AMI/Award-BIOS die Platte überhaupt erkennt.
 */
final class PC486IDE extends Device {

    interface IRQSink {
        void irqStateChanged();
    }

    private static final int STATUS_ERR = 0x01;
    private static final int STATUS_IDX = 0x02;
    private static final int STATUS_CORR = 0x04;
    private static final int STATUS_DRQ = 0x08;
    private static final int STATUS_DSC = 0x10;
    private static final int STATUS_DF = 0x20;
    private static final int STATUS_DRDY = 0x40;
    private static final int STATUS_BSY = 0x80;

    private static final int ERR_AMNF = 0x01; // Address Mark Not Found
    private static final int ERR_ABRT = 0x04; // Aborted Command
    private static final int ERR_IDNF = 0x10; // ID Not Found
    private static final int ERR_UNC = 0x40; // Uncorrectable Data Error

    /** Sektor-Größe in Bytes (ATA-Standard). */
    private static final int SECTOR_SIZE = 512;

    private static final int MAX_MULTIPLE_SECTORS = 16;
    private static final int COMMAND_READY_TICKS =
            Integer.getInteger("jemu.pc486.ide.commandReadyTicks", 64);
    private static final boolean IOS_TRACE =
            Boolean.parseBoolean(System.getProperty("jemu.pc486.ide.iosTrace", "false"));
    private static final int IOS_TRACE_LIMIT =
            Integer.getInteger("jemu.pc486.ide.iosTraceLimit", 8000);
    private int iosTraceCount;

    /** Maximaler INT-13h-CHS-Wert (BIOS-Limit): 1024 Zyl · 256 Köpfe · 63 Sektoren */
    private static final int MAX_CYLINDERS = 16383;

    private static final int MAX_HEADS = 16;
    private static final int MAX_BIOS_HEADS = 255;
    private static final int MAX_SECTORS_PER_TRACK = 63;

    private final int driveSelect;
    private IRQSink irqSink;
    private Drive activityDrive;
    private PC486RawHardDisk image;
    private String imageName;

    /** Optionale Rückverknüpfung zum CMOS, damit wir die HDD-Geometrie eintragen können. */
    private PC486CMOS cmos;

    private int cmosDriveIndex;

    // ── Task File Registers ────────────────────────────────────────────────
    private int features; // 0x1F1 write (Feature Register)
    private int error; // 0x1F1 read  (Error Register)
    private int sectorCount; // 0x1F2
    private int sectorNumber; // 0x1F3
    private int cylinderLow; // 0x1F4
    private int cylinderHigh; // 0x1F5
    private int driveHead; // 0x1F6
    private int status; // 0x1F7 read  (Status Register)
    private int deviceControl; // 0x3F6 write (Device Control Register)
    private boolean irqPending;
    private boolean completionAwaitingStatusRead;
    private int activeCommand = -1;
    private boolean tracedStatusForCommand;
    private boolean tracedDataForCommand;

    // ── Daten-Transfer-Zustand ─────────────────────────────────────────────
    private byte[] dataBuffer;
    private int dataLength;
    private int dataIndex;
    private boolean writeTransfer;
    private int writeLba;
    /** Anzahl der Sektoren, die der aktuelle Puffer logisch repräsentiert. */
    private int bufferSectors;

    private int multipleBlockProgress;

    /** Multi-Sektor-Read: Anzahl noch zu liefernder Sektoren. */
    private int readLba;

    private int readSectorsRemaining;
    private int readCommandTicks;

    /** Multi-Sektor-Write: Anzahl noch ausstehender Sektoren. */
    private int writeSectorsRemaining;

    /** SET MULTIPLE MODE – Default 1 (ATA-Spec) bis BIOS etwas anderes setzt. */
    private int multipleSectorCount = MAX_MULTIPLE_SECTORS;

    /** True, wenn READ/WRITE MULTIPLE aktiv ist (Blocktransfer). */
    private boolean multipleActive;

    // ── BIOS-programmierte Translation ─────────────────────────────────────
    /** Vom BIOS via INIT DRIVE PARAMS gesetzte Heads (1..16). */
    private int currentHeads = 16;
    /** Vom BIOS via INIT DRIVE PARAMS gesetzte Sectors/Track (1..63). */
    private int currentSectorsPerTrack = 63;
    /** Default-Geometrie (aus Image-Größe abgeleitet). */
    private int defaultCylinders = 1;

    private int defaultHeads = 16;
    private int defaultSectorsPerTrack = 63;
    private int int13Cylinders = 1;
    private int int13Heads = 16;
    private int int13SectorsPerTrack = 63;
    /** Wahre Gesamt-Sektorzahl (für LBA-Cap). */
    private int totalLbaSectors;

    PC486IDE(int driveSelect) {
        super("PC ATA device");
        this.driveSelect = driveSelect & 1;
        status = readyStatus();
    }

    void setIRQSink(IRQSink irqSink) {
        this.irqSink = irqSink;
    }

    void setActivityDrive(Drive drive) {
        activityDrive = drive;
        setActive(false);
    }

    /** Optionale CMOS-Verknüpfung, damit Geometrie ins NVRAM eingetragen werden kann. */
    void setCmos(PC486CMOS cmos) {
        setCmos(cmos, driveSelect);
    }

    void setCmos(PC486CMOS cmos, int cmosDriveIndex) {
        this.cmos = cmos;
        this.cmosDriveIndex = cmosDriveIndex & 1;
        // Falls bereits ein Image vor setCmos() geladen wurde: nachtragen.
        if (image != null && cmos != null) {
            cmos.setHardDiskGeometry(
                    this.cmosDriveIndex, defaultCylinders, defaultHeads, defaultSectorsPerTrack);
        }
    }

    /** Native non-PC disk geometries (e.g. an ADFS disc record), set after mounting. */
    void setNativeGeometry(int heads, int sectors) {
        if (heads < 1 || heads > 16 || sectors < 1 || sectors > 63)
            throw new IllegalArgumentException("ATA geometry");
        defaultHeads = currentHeads = heads;
        defaultSectorsPerTrack = currentSectorsPerTrack = sectors;
        defaultCylinders = Math.max(1, (totalLbaSectors + heads * sectors - 1) / (heads * sectors));
        resetInt13GeometryToDefault();
    }

    void loadImage(byte[] data, String name) {
        // Wenn die UI ein Image als byte[] liefert, aber der Name auf eine
        // echte lokale Datei zeigt, unbedingt diese Datei als Backing verwenden.
        // Sonst laufen alle Schreibzugriffe nur gegen eine RAM-Kopie: DOS sieht
        // FDISK/FORMAT bis zum Neustart korrekt, nach Emulator-Neustart ist das
        // Image aber wieder leer/alt.
        File backingFile = resolveWritableBackingFile(name, data);
        if (backingFile != null) {
            try {
                replaceImage(PC486RawHardDisk.openOrCreate(backingFile, data), name);
                return;
            } catch (IOException ex) {
                System.out.println(
                        "[IDE] WARNING: Cannot use persistent backing file "
                                + backingFile
                                + ": "
                                + ex.getMessage()
                                + " -- falling back to volatile memory image");
            }
        }
        replaceImage(PC486RawHardDisk.memory(data), name);
    }

    void loadImage(File file, String name) {
        try {
            replaceImage(file == null ? null : PC486RawHardDisk.open(file), name);
        } catch (IOException ex) {
            throw new IllegalArgumentException("Cannot open IDE image: " + file, ex);
        }
    }

    private File resolveWritableBackingFile(String name, byte[] data) {
        if (name == null || name.length() == 0) {
            return null;
        }

        File direct = new File(name);
        if (direct.isFile()) {
            // Wenn die Datei existiert und zur Image-Groesse passt, ist sie mit
            // hoher Wahrscheinlichkeit das gewuenschte persistente Backing.
            if (data == null || direct.length() == data.length) {
                return direct;
            }
        }
        if (direct.isAbsolute()) {
            File parent = direct.getParentFile();
            if (parent != null && parent.isDirectory()) {
                return direct;
            }
        }

        // Fallback fuer UI-/Resource-Images: Manche Loader liefern nur byte[]
        // plus Anzeigenamen (z.B. "SYSTEM [img]"). Ohne echte Datei waere die
        // HDD volatil. Wir legen deshalb eine deterministische persistente
        // Kopie im lokalen State-Verzeichnis an und verwenden diese fortan als
        // Backing. Existiert sie bereits, wird sie NICHT ueberschrieben.
        if (data != null && data.length > 0) {
            File stateDir = new File("system/pc486/state/hdd");
            String fileName = sanitizeImageFileName(name);
            if (fileName.length() == 0) {
                fileName = "disk.img";
            }
            if (!fileName.toLowerCase().endsWith(".img")
                    && !fileName.toLowerCase().endsWith(".hdd")
                    && !fileName.toLowerCase().endsWith(".ima")) {
                fileName = fileName + ".img";
            }
            return new File(stateDir, fileName);
        }

        return null;
    }

    private static String sanitizeImageFileName(String name) {
        String base = new File(name).getName();
        base = base.replaceAll("\\[[^\\]]*\\]", "");
        base = base.replaceAll("[^A-Za-z0-9._-]+", "_");
        base = base.replaceAll("_+", "_");
        while (base.startsWith("_")) {
            base = base.substring(1);
        }
        while (base.endsWith("_")) {
            base = base.substring(0, base.length() - 1);
        }
        return base;
    }

    private void replaceImage(PC486RawHardDisk newImage, String name) {
        PC486RawHardDisk oldImage = image;
        image = newImage;
        imageName = name;
        totalLbaSectors =
                image == null ? 0 : (int) Math.min(0x0FFFFFFFL, image.length() / SECTOR_SIZE);
        computeDefaultGeometry();
        resetInt13GeometryToDefault();
        // Wenn die Disk bereits ein Dateisystem enthaelt (MBR + Partition),
        // koennen wir die *tatsaechliche* CHS-Geometrie aus der BPB des
        // aktiven Boot-Sektors auslesen. Das ist KRITISCH: DOS berechnet
        // FAT-Sektoren basierend auf der BPB-Geometrie, und wenn unsere
        // CMOS-/BIOS-Geometrie davon abweicht, landen alle DOS-Schreib-
        // zugriffe auf der falschen LBA-Position - was nach einem Win95-
        // Setup den Boot-Sektor "korrumpiert" hinterlaesst, obwohl der
        // Emulator selbst korrekt geschrieben hat.
        detectBpbGeometry();
        // Beim Laden wird die BIOS-Translation auf die Default-Werte
        // zurückgesetzt; das BIOS kann sie via INIT DRIVE PARAMS überschreiben.
        currentHeads = defaultHeads;
        currentSectorsPerTrack = defaultSectorsPerTrack;
        status = readyStatus();
        error = 0;
        resetTransferState();
        clearIRQ();
        setActive(false);
        iosTraceCount = 0;
        if (cmos != null) {
            if (image != null) {
                cmos.setHardDiskGeometry(
                        cmosDriveIndex, defaultCylinders, defaultHeads, defaultSectorsPerTrack);
            } else {
                cmos.clearHardDiskGeometry(cmosDriveIndex);
            }
        }
        System.out.println(
                "[IDE] Image loaded: "
                        + name
                        + " size="
                        + (image == null ? 0 : image.length())
                        + " geometry C/H/S="
                        + defaultCylinders
                        + "/"
                        + defaultHeads
                        + "/"
                        + defaultSectorsPerTrack
                        + " total_lba="
                        + totalLbaSectors
                        + " backing="
                        + backingDescription());
        if (oldImage != null && oldImage != newImage) {
            oldImage.close();
        }
    }

    /**
     * Liest die BPB (BIOS Parameter Block) aus dem Boot-Sektor der aktiven Partition (oder bei
     * Superfloppy-Images direkt aus LBA 0) und ueberschreibt damit die aus der Image-Groesse
     * berechnete Geometrie.
     *
     * <p>Hintergrund: Die Image-Groesse passt haeufig nicht exakt zu einer klassischen
     * CHS-Geometrie (z.B. 250-MB-Images, deren Sektorzahl 512000 sich nicht restfrei durch 16x63,
     * 16x32, 8x63 etc. teilt). Unsere computeDefaultGeometry() faellt dann auf eine "beste
     * Annäherung" zurueck (z.B. 507/16/63 fuer 250 MB). Wenn MSDOS aber bei der Installation mit
     * einer anderen Geometrie (z.B. 1024/16/32 oder 1024/8/63) partitioniert und formatiert wurde,
     * steht diese in der BPB des Boot-Sektors - und genau diese Geometrie nutzt DOS spaeter fuer
     * alle INT-13h-Aufrufe. Weicht unsere CMOS-Geometrie davon ab, schreibt DOS in die "falschen"
     * LBAs und das Dateisystem wird inkonsistent.
     *
     * <p>Konsequenz beim Win95-Setup: Win95 ersetzt IO.SYS durch eine grosse neue Datei. Wenn die
     * FAT-Eintraege an die "falsche" Position geschrieben werden, ist nach dem Reboot das IO.SYS
     * nicht mehr lesbar und der Boot-Sektor bleibt in einem unbenutzbaren Zustand stehen
     * (blinkender Cursor oder "Press a key to restart").
     *
     * <p>Diese Funktion liest die BPB direkt aus dem Image und korrigiert damit die Geometrie VOR
     * dem ersten CMOS-Save.
     */
    private void detectBpbGeometry() {
        if (image == null || image.length() < SECTOR_SIZE) {
            return;
        }

        try {
            // Schritt 1: LBA 0 lesen - entweder MBR oder Super-Floppy-BPB.
            byte[] firstSector = new byte[SECTOR_SIZE];
            if (!image.read(0L, firstSector, 0, SECTOR_SIZE)) {
                return;
            }

            int sig = (firstSector[510] & 0xFF) | ((firstSector[511] & 0xFF) << 8);
            int bpbLba;
            if (sig == 0xAA55) {
                // MBR gefunden -> aktive Partition suchen
                int activeLba = -1;
                for (int i = 0; i < 4; i++) {
                    int entryOffset = 446 + i * 16;
                    int status = firstSector[entryOffset] & 0xFF;
                    if (status == 0x80) {
                        activeLba =
                                (firstSector[entryOffset + 8] & 0xFF)
                                        | ((firstSector[entryOffset + 9] & 0xFF) << 8)
                                        | ((firstSector[entryOffset + 10] & 0xFF) << 16)
                                        | ((firstSector[entryOffset + 11] & 0xFF) << 24);
                        break;
                    }
                }
                if (activeLba < 0) {
                    // Keine aktive Partition, aber gueltige MBR-Signatur -
                    // nichts zu korrigieren.
                    return;
                }
                bpbLba = activeLba;
            } else {
                // Kein MBR -> Super-Floppy mit direktem BPB bei LBA 0.
                bpbLba = 0;
            }

            // Schritt 2: BPB aus dem Boot-Sektor der aktiven Partition lesen.
            byte[] bootSector = new byte[SECTOR_SIZE];
            long bootSectorOffset = (long) bpbLba * SECTOR_SIZE;
            if (bootSectorOffset + SECTOR_SIZE > image.length()) {
                return;
            }
            if (!image.read(bootSectorOffset, bootSector, 0, SECTOR_SIZE)) {
                return;
            }

            sig = (bootSector[510] & 0xFF) | ((bootSector[511] & 0xFF) << 8);
            if (sig != 0xAA55) {
                // Boot-Sektor ohne gueltige Signatur -> nichts zu korrigieren.
                return;
            }

            // Schritt 3: Heads (Offset 0x1A) und SPT (Offset 0x18) aus BPB.
            int bpbHeads = (bootSector[0x1A] & 0xFF) | ((bootSector[0x1B] & 0xFF) << 8);
            int bpbSpt = (bootSector[0x18] & 0xFF) | ((bootSector[0x19] & 0xFF) << 8);

            // INT-13h-Translation darf mehr Koepfe verwenden als das
            // 4-Bit-Head-Feld des ATA-Taskfiles. Win9x/DOS-Images sind oft
            // mit 32/63, 64/63 oder 255/63 formatiert. IDENTIFY/CMOS duerfen
            // diese Werte aber nicht ungefiltert melden, sonst lehnt das
            // Award-BIOS die Platte bei der Autodetection ab.
            if (bpbHeads < 1
                    || bpbHeads > MAX_BIOS_HEADS
                    || bpbSpt < 1
                    || bpbSpt > MAX_SECTORS_PER_TRACK) {
                return;
            }

            // Schritt 4: BPB-Geometrie als INT-13h-Translation merken.
            // Nur Werte mit <=16 Koepfen sind auch als ATA/CMOS-Default
            // geeignet. Damit bleibt die HDD-Erkennung wie in der alten
            // funktionierenden Version, aber DOS/Win9x-Images mit 32/63
            // koennen weiterhin ueber INT13 korrekt adressiert werden.
            long sectorsPerCylinder = (long) bpbHeads * bpbSpt;
            int newCylinders = (int) (totalLbaSectors / sectorsPerCylinder);
            if (newCylinders < 1) newCylinders = 1;
            if (newCylinders > MAX_CYLINDERS) newCylinders = MAX_CYLINDERS;
            int13Cylinders = newCylinders;
            int13Heads = bpbHeads;
            int13SectorsPerTrack = bpbSpt;
            if (bpbHeads <= MAX_HEADS) {
                defaultCylinders = newCylinders;
                defaultHeads = bpbHeads;
                defaultSectorsPerTrack = bpbSpt;
            }

            System.out.println(
                    "[IDE] BPB geometry detected at LBA "
                            + bpbLba
                            + ": H="
                            + bpbHeads
                            + " S="
                            + bpbSpt
                            + " -> INT13 C/H/S="
                            + int13Cylinders
                            + "/"
                            + int13Heads
                            + "/"
                            + int13SectorsPerTrack
                            + " ATA C/H/S="
                            + defaultCylinders
                            + "/"
                            + defaultHeads
                            + "/"
                            + defaultSectorsPerTrack);
        } catch (Exception ex) {
            // BPB-Detection ist "best effort" - Fehler hier duerfen den
            // Image-Load nicht abbrechen.
            System.out.println("[IDE] BPB detection failed: " + ex.getMessage());
        }
    }

    void closeImage() {
        PC486RawHardDisk oldImage = image;
        image = null;
        imageName = null;
        totalLbaSectors = 0;
        resetTransferState();
        setActive(false);
        if (oldImage != null) {
            oldImage.close();
        }
        if (cmos != null) {
            cmos.clearHardDiskGeometry(cmosDriveIndex);
        }
    }

    void flushImage() {
        if (image != null) {
            image.flush();
        }
    }

    String getImageName() {
        return imageName;
    }

    boolean hasImage() {
        return image != null;
    }

    boolean readSectorsRaw(long lba, int count, byte[] destination, int destinationOffset) {
        if (image == null || destination == null || count < 0 || destinationOffset < 0) {
            return false;
        }
        if (count == 0) {
            return true;
        }
        if (lba < 0 || lba > totalLbaSectors || lba + count > totalLbaSectors) {
            return false;
        }
        int bytes = count * SECTOR_SIZE;
        if (bytes < 0 || destinationOffset > destination.length - bytes) {
            return false;
        }
        return image.read(lba * (long) SECTOR_SIZE, destination, destinationOffset, bytes);
    }

    boolean writeSectorsRaw(long lba, int count, byte[] source, int sourceOffset) {
        if (image == null || source == null || count < 0 || sourceOffset < 0) {
            return false;
        }
        if (count == 0) {
            return true;
        }
        if (lba < 0 || lba > totalLbaSectors || lba + count > totalLbaSectors) {
            return false;
        }
        int bytes = count * SECTOR_SIZE;
        if (bytes < 0 || sourceOffset > source.length - bytes) {
            return false;
        }
        return image.write(lba * (long) SECTOR_SIZE, source, sourceOffset, bytes);
    }

    int getTotalLbaSectors() {
        return totalLbaSectors;
    }

    void getInt13Geometry(int[] values) {
        if (values == null || values.length < 4) {
            return;
        }
        values[0] = int13Cylinders;
        values[1] = int13Heads;
        values[2] = int13SectorsPerTrack;
        values[3] = totalLbaSectors;
    }

    private void resetInt13GeometryToDefault() {
        int13Cylinders = defaultCylinders;
        int13Heads = defaultHeads;
        int13SectorsPerTrack = defaultSectorsPerTrack;
    }

    private String backingDescription() {
        if (image == null) {
            return "none";
        }
        if (image.getFile() == null) {
            return "memory";
        }
        return image.isReadOnly() ? "file-read-only" : "file-read-write";
    }

    @Override
    public void reset() {
        features = 0;
        error = 0x01; // Diagnostic: no error (= 0x01 per ATA-1)
        sectorCount = 1;
        sectorNumber = 1;
        cylinderLow = 0;
        cylinderHigh = 0;
        driveHead = 0xA0; // Drive 0, CHS mode, Bits 7+5 immer 1 (ATA-1)
        status = readyStatus();
        deviceControl = 0;
        // Real ATA drives expose their configured maximum block size after
        // reset. 86Box does the same; clearing this made Win95 WRITE MULTIPLE
        // commands fail with ABRT and enter a very slow retry loop.
        multipleSectorCount = MAX_MULTIPLE_SECTORS;
        multipleActive = false;
        // Translation: zurück auf Default
        currentHeads = defaultHeads;
        currentSectorsPerTrack = defaultSectorsPerTrack;
        resetTransferState();
        clearIRQ();
        setActive(false);

        // Falls ein Image schon geladen ist und CMOS bekannt: HDD-Eintrag
        // im CMOS *nach* einem Reset (resetDevices() loescht ihn) erneuern.
        if (image != null && cmos != null) {
            cmos.setHardDiskGeometry(
                    cmosDriveIndex, defaultCylinders, defaultHeads, defaultSectorsPerTrack);
        }
    }

    private void resetTransferState() {
        dataBuffer = null;
        dataLength = 0;
        dataIndex = 0;
        writeTransfer = false;
        writeLba = 0;
        readLba = 0;
        readSectorsRemaining = 0;
        readCommandTicks = 0;
        writeSectorsRemaining = 0;
        bufferSectors = 0;
        multipleBlockProgress = 0;
    }

    void afterStateRestore() {
        // Older P4S files were captured while reset() incorrectly cleared the
        // block size. Migrate those states to the drive's power-on setting.
        if (multipleSectorCount <= 0 || multipleSectorCount > MAX_MULTIPLE_SECTORS) {
            multipleSectorCount = MAX_MULTIPLE_SECTORS;
        }

        // A state may be captured after a read command entered BSY but before
        // its first DRQ block was prepared.  Leaving the restored delay at
        // zero makes cycle() return forever and strands DOS in its IDE wait
        // loop.  Resume that pending command on the next device tick.  An
        // already prepared data block must remain untouched.
        if (readSectorsRemaining > 0 && dataBuffer == null && !writeTransfer) {
            readCommandTicks = Math.max(1, readCommandTicks);
            status = STATUS_BSY;
        } else if (readCommandTicks < 0) {
            readCommandTicks = 0;
        }
    }

    @Override
    public void cycle() {
        advanceCycles(1);
    }

    void advanceCycles(int cycles) {
        if (cycles <= 0) {
            return;
        }
        if (readCommandTicks <= 0) {
            return;
        }
        readCommandTicks -= cycles;
        if (readCommandTicks <= 0) {
            readCommandTicks = 0;
        }
        if (readCommandTicks == 0
                && readSectorsRemaining > 0
                && dataBuffer == null
                && !writeTransfer) {
            loadNextReadBlock();
        }
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                  Default-Geometrie aus Image                    ║
    // ╚══════════════════════════════════════════════════════════════════╝

    /**
     * Berechnet eine "BIOS-freundliche" C/H/S-Geometrie aus der Image-Größe. Wir verwenden
     * möglichst 16 Köpfe und 63 Sektoren/Spur (Standard für INT-13h-Erweiterungen) und passen die
     * Zylinderzahl an. Bei sehr kleinen Images (< einem Track) reduzieren wir Heads/Sectors. Die
     * Geometrie deckt mindestens das gesamte Image ab, ohne die gemeldete Sektorzahl über die
     * tatsächliche Image-Größe hinaus zu schieben (die echte Größe wird zusätzlich via Words 60/61
     * als LBA-Total geliefert).
     */
    private void computeDefaultGeometry() {
        if (totalLbaSectors <= 0) {
            defaultCylinders = 1;
            defaultHeads = 1;
            defaultSectorsPerTrack = 1;
            return;
        }

        // Award-BIOS "LBA"-Translation: 16 Heads × 63 SPT = 1008 Sektoren/Zylinder.
        //
        // Das ist die Standard-Translation die Award-BIOS (und kompatible
        // BIOSe) bei der HDD-Detektion fuer Disks > 504 MB verwenden.
        // Beispiel: ein 512-MB-Image mit 1.048.320 Sektoren liefert
        // genau 1040 Zylinder bei 16/63 - das ist exakt was das BIOS
        // erwartet und was eine "normale" MSDOS-Installation mit FDISK
        // + FORMAT in die BPB schreibt.
        //
        // Wenn die Sektorzahl restfrei durch 1008 teilbar ist, nehmen
        // wir diese Geometrie IMMER - auch wenn findExactGeometry()
        // unten ein Ergebnis mit "mehr Zylindern" finden wuerde (z.B.
        // 13440/3/26 fuer ein 512-MB-Image). Solche ungewoehnlichen
        // Geometrien fuehren dazu dass das BIOS intern eine andere
        // Translation anwendet, was zu CHS/LBA-Mismatch und damit zu
        // "Press a key to restart" oder blinkenden Cursor nach Win95-
        // Setup fuehrt.
        long lbaSectorsPerCylinder = (long) MAX_HEADS * MAX_SECTORS_PER_TRACK;
        if (totalLbaSectors % lbaSectorsPerCylinder == 0) {
            long lbaCyl = totalLbaSectors / lbaSectorsPerCylinder;
            if (lbaCyl >= 1 && lbaCyl <= MAX_CYLINDERS) {
                defaultCylinders = (int) lbaCyl;
                defaultHeads = MAX_HEADS;
                defaultSectorsPerTrack = MAX_SECTORS_PER_TRACK;
                return;
            }
        }

        // Raw images contain no geometry metadata. Prefer an exact classic
        // geometry before falling back to the common translated 16/63 shape.
        // For example, 141100 sectors is exactly 830 cylinders, 10 heads,
        // and 17 sectors per track, matching PCem's autodetect result.
        int[] legacySectorsPerTrack = {17, 26, 31, 34, 63};
        int[] translatedSectorsPerTrack = {63, 34, 31, 26, 17};
        if (findExactGeometry(legacySectorsPerTrack, 1024)
                || findExactGeometry(translatedSectorsPerTrack, MAX_CYLINDERS)) {
            return;
        }

        int h = MAX_HEADS;
        int s = MAX_SECTORS_PER_TRACK;
        while (h > 1 && totalLbaSectors < (long) h * s) {
            h--;
        }

        long sectorsPerCylinder = (long) h * s;
        int c = (int) (totalLbaSectors / sectorsPerCylinder);
        if (c < 1) c = 1;
        if (c > MAX_CYLINDERS) c = MAX_CYLINDERS;

        defaultCylinders = c;
        defaultHeads = h;
        defaultSectorsPerTrack = s;
    }

    private boolean findExactGeometry(int[] sectorsPerTrackValues, int maxCylinders) {
        int bestCylinders = 0;
        int bestHeads = 0;
        int bestSectors = 0;

        for (int s : sectorsPerTrackValues) {
            for (int h = 1; h <= MAX_HEADS; h++) {
                long sectorsPerCylinder = (long) h * s;
                if ((totalLbaSectors % sectorsPerCylinder) != 0) {
                    continue;
                }
                long cylinders = totalLbaSectors / sectorsPerCylinder;
                if (cylinders < 1 || cylinders > maxCylinders) {
                    continue;
                }

                // PCem/Award bevorzugt bei klassischen CHS-Geometrien die
                // hoechstmoegliche Zylinderzahl bis 1024 und nicht blind die
                // hoechstmoegliche Kopfzahl. Beispiel 127/133-MB-Image:
                // 1024/15/17 ist die erwartete Geometrie; die alte Schleife
                // fand vorher 960/16/17, weil sie Heads ab 16 abwaerts testete.
                if (cylinders > bestCylinders || (cylinders == bestCylinders && h > bestHeads)) {
                    bestCylinders = (int) cylinders;
                    bestHeads = h;
                    bestSectors = s;
                }
            }
        }

        if (bestCylinders > 0) {
            defaultCylinders = bestCylinders;
            defaultHeads = bestHeads;
            defaultSectorsPerTrack = bestSectors;
            return true;
        }
        return false;
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                       8-Bit Port I/O                            ║
    // ╚══════════════════════════════════════════════════════════════════╝

    @Override
    public int readPort(int port) {
        switch (port & 0xFFFF) {
            case 0x1F0:
                if (!selectedDrivePresent()) {
                    return 0xFF;
                }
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
                // Lesen des Status löscht pending IRQ.
                if (completionAwaitingStatusRead) {
                    traceIde(
                            "WRITE completion acknowledged status=%02X irq=%s",
                            status & 0xFF, Boolean.toString(irqPending));
                    completionAwaitingStatusRead = false;
                }
                if (!tracedStatusForCommand && activeCommand >= 0) {
                    traceIde(
                            "STATUS cmd=%02X value=%02X irq=%s data=%d/%d write=%s",
                            activeCommand,
                            status & 0xFF,
                            Boolean.toString(irqPending),
                            dataIndex,
                            dataLength,
                            Boolean.toString(writeTransfer));
                    tracedStatusForCommand = true;
                }
                clearIRQ();
                if (!selectedDrivePresent()) {
                    return 0x00;
                }
                return status & 0xFF;
            case 0x3F6:
                // Alternate Status – löscht IRQ NICHT.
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
                if (selectedDrivePresent()) {
                    writeDataLow(value);
                }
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
                // Bits 7 und 5 sind ATA-1-Pflicht ("1"); Bit 6 = LBA-Mode,
                // Bit 4 = Drive-Select, Bits 3-0 = Head/LBA-bits.
                driveHead = value | 0xA0;
                break;
            case 0x1F7:
                executeCommand(value);
                break;
            case 0x3F6:
                writeDeviceControl(value);
                break;
        }
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                     16-/32-Bit Port I/O                         ║
    // ╚══════════════════════════════════════════════════════════════════╝

    public int readPortWord(int port) {
        if ((port & 0xFFFF) == 0x1F0) {
            if (!selectedDrivePresent()) {
                return 0xFFFF;
            }
            return readDataWord();
        }
        return (readPort(port) & 0xFF) | ((readPort(port + 1) & 0xFF) << 8);
    }

    public void writePortWord(int port, int value) {
        if ((port & 0xFFFF) == 0x1F0) {
            if (selectedDrivePresent()) {
                writeDataWord(value & 0xFFFF);
            }
            return;
        }
        writePort(port, value & 0xFF);
        writePort(port + 1, (value >>> 8) & 0xFF);
    }

    @Override
    public int readPortDword(int port) {
        if ((port & 0xFFFF) == 0x1F0) {
            if (!selectedDrivePresent()) {
                return 0xFFFFFFFF;
            }
            int lo = readDataWord();
            int hi = readDataWord();
            return lo | (hi << 16);
        }
        return super.readPortDword(port);
    }

    @Override
    public void writePortDword(int port, int value) {
        if ((port & 0xFFFF) == 0x1F0) {
            if (selectedDrivePresent()) {
                writeDataWord(value & 0xFFFF);
                writeDataWord((value >>> 16) & 0xFFFF);
            }
            return;
        }
        super.writePortDword(port, value);
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                     Data-Port Read                              ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private int readDataLow() {
        // 8-Bit-Zugriff auf den ATA-Datenport darf nur EIN Byte verbrauchen.
        // Vorher wurde hier readDataWord() verwendet; dadurch gingen bei INSB
        // und byteweisem PIO jedes zweite Byte verloren. Das korrumpiert u. a.
        // geladene EXE-Dateien und kann sich als DOS/16M "cannot open file ''"
        // zeigen.
        if (dataBuffer == null || writeTransfer) {
            return 0xFF;
        }
        if (dataIndex >= dataLength) {
            return 0xFF;
        }

        if (!tracedDataForCommand) {
            traceIde(
                    "DATA8 cmd=%02X begin index=%d length=%d status=%02X",
                    activeCommand, dataIndex, dataLength, status & 0xFF);
            tracedDataForCommand = true;
        }
        int value = dataBuffer[dataIndex++] & 0xFF;
        checkSectorComplete();
        return value;
    }

    private int readDataWord() {
        if (dataBuffer == null || writeTransfer) {
            return 0xFFFF;
        }
        if (dataIndex >= dataLength) {
            return 0xFFFF;
        }

        if (!tracedDataForCommand) {
            traceIde(
                    "DATA16 cmd=%02X begin index=%d length=%d status=%02X",
                    activeCommand, dataIndex, dataLength, status & 0xFF);
            tracedDataForCommand = true;
        }
        int lo = dataBuffer[dataIndex++] & 0xFF;
        int hi = 0xFF;
        if (dataIndex < dataLength) {
            hi = dataBuffer[dataIndex++] & 0xFF;
        }

        checkSectorComplete();

        return lo | (hi << 8);
    }

    /**
     * Prüft, ob der aktuelle Block (1 Sektor bei READ SECTORS, N Sektoren bei READ MULTIPLE)
     * vollständig vom Host abgeholt wurde. Lädt gegebenenfalls den nächsten Block und löst einen
     * IRQ aus.
     */
    private void checkSectorComplete() {
        if (dataBuffer == null || dataIndex < dataLength) {
            return;
        }

        // Aktueller Puffer komplett gelesen → DRQ löschen.
        status = readyStatus();
        if (bufferSectors > 0) {
            traceIde(
                    "READ SECTOR complete lba=%d remaining=%d SC=%02X",
                    readLba, readSectorsRemaining, sectorCount & 0xFF);
            readLba++;
            readSectorsRemaining--;
            multipleBlockProgress++;
            finishTransferredSectors(1, readLba);
            if (multipleActive && multipleBlockProgress >= multipleSectorCount) {
                multipleBlockProgress = 0;
            }
        }

        if (readSectorsRemaining > 0) {
            loadNextReadBlock();
        } else {
            dataBuffer = null;
            dataLength = 0;
            dataIndex = 0;
            bufferSectors = 0;
            setActive(false);
        }
    }

    private void ensureDataBuffer(int size) {
        if (dataBuffer == null || dataBuffer.length < size) {
            dataBuffer = new byte[size];
        }
        dataLength = size;
    }

    /** Lädt den nächsten Sektor- oder Mehrsektor-Block bei Multi-Sektor-Reads. */
    private void loadNextReadBlock() {
        if (image == null) {
            commandError(ERR_ABRT);
            return;
        }

        long offset = (long) readLba * SECTOR_SIZE;
        int bytesToRead = SECTOR_SIZE;
        long endOffset = offset + bytesToRead;

        if (offset < 0 || endOffset > image.length()) {
            commandError(ERR_IDNF);
            return;
        }

        ensureDataBuffer(bytesToRead);
        if (!image.read(offset, dataBuffer, 0, dataLength)) {
            commandError(ERR_UNC);
            return;
        }
        dataIndex = 0;
        bufferSectors = 1;

        status = readyStatus() | STATUS_DRQ;
        setActive(true);
        if (!multipleActive || multipleBlockProgress == 0) {
            raiseIRQ();
        }
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                     Data-Port Write                             ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void writeDataLow(int value) {
        // 8-Bit-Zugriff auf den ATA-Datenport darf nur EIN Byte schreiben.
        // Das fruehere Spiegeln des Bytes in beide Worthälften verdoppelte bei
        // OUTSB/byteweisem PIO alle Bytes und korrumpierte Schreibdaten.
        if (!writeTransfer || dataBuffer == null) {
            return;
        }
        if (dataIndex < dataLength) {
            dataBuffer[dataIndex++] = (byte) (value & 0xFF);
        }
        if (dataIndex >= dataLength) {
            finishWriteBlock();
        }
    }

    private void writeDataWord(int value) {
        if (!writeTransfer || dataBuffer == null) {
            return;
        }
        if (dataIndex < dataLength) {
            dataBuffer[dataIndex++] = (byte) (value & 0xFF);
        }
        if (dataIndex < dataLength) {
            dataBuffer[dataIndex++] = (byte) ((value >>> 8) & 0xFF);
        }
        if (dataIndex >= dataLength) {
            finishWriteBlock();
        }
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                      Command Execution                          ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void traceIde(String format, Object... args) {
        if (!IOS_TRACE || iosTraceCount >= IOS_TRACE_LIMIT) {
            return;
        }
        iosTraceCount++;
        Object[] fullArgs = new Object[args.length + 1];
        fullArgs[0] = driveSelect;
        System.arraycopy(args, 0, fullArgs, 1, args.length);
        System.out.printf("[PC486/IDE%d] " + format + "%n", fullArgs);
    }

    private void executeCommand(int command) {
        if (!selectedDrivePresent()) {
            // Kein Laufwerk ausgewählt → Abort
            return;
        }

        int cmd = command & 0xFF;
        if (dataBuffer != null && dataIndex < dataLength) {
            traceIde(
                    "COMMAND %02X replaces cmd=%02X pending=%d/%d status=%02X irq=%s",
                    cmd,
                    activeCommand,
                    dataIndex,
                    dataLength,
                    status & 0xFF,
                    Boolean.toString(irqPending));
        }

        setActive(true);
        clearIRQ();

        dataBuffer = null;
        dataLength = 0;
        dataIndex = 0;
        writeTransfer = false;
        readSectorsRemaining = 0;
        writeSectorsRemaining = 0;
        bufferSectors = 0;
        multipleBlockProgress = 0;
        multipleActive = false;
        error = 0;
        status = STATUS_BSY;

        activeCommand = cmd;
        tracedStatusForCommand = false;
        tracedDataForCommand = false;
        traceIde(
                "CMD %02X SC=%02X SN=%02X CYL=%02X%02X DH=%02X LBA=%d status=%02X features=%02X",
                cmd,
                sectorCount & 0xFF,
                sectorNumber & 0xFF,
                cylinderHigh & 0xFF,
                cylinderLow & 0xFF,
                driveHead & 0xFF,
                currentLba(),
                status & 0xFF,
                features & 0xFF);

        // Recalibrate: 0x10 - 0x1F
        if (cmd >= 0x10 && cmd <= 0x1F) {
            cmdRecalibrate();
            return;
        }

        // Seek: 0x70 - 0x7F
        if (cmd >= 0x70 && cmd <= 0x7F) {
            cmdSeek();
            return;
        }

        switch (cmd) {
            case 0x08:
                cmdDeviceReset();
                break;
            case 0x20:
            case 0x21:
                cmdReadSectors(false);
                break;
            case 0x30:
            case 0x31:
                cmdWriteSectors(false);
                break;
            case 0x40:
            case 0x41:
                cmdReadVerify();
                break;
            case 0x50:
                cmdFormatTrack();
                break;
            case 0x90:
                cmdDiagnostic();
                break;
            case 0x91:
                cmdInitDriveParams();
                break;
            case 0xC4:
                cmdReadSectors(true);
                break; // Read Multiple
            case 0xC5:
                cmdWriteSectors(true);
                break; // Write Multiple
            case 0xC6:
                cmdSetMultipleMode();
                break;
            case 0xE7:
                cmdFlushCache();
                break;
            case 0xEC:
                cmdIdentify();
                break;
            case 0xEF:
                cmdSetFeatures();
                break;
            case 0xE0: // Standby Immediate
            case 0xE1: // Idle Immediate
            case 0xE2: // Standby (with timer)
            case 0xE3: // Idle (with timer)
            case 0xE6: // Sleep
                status = readyStatus();
                raiseIRQ();
                break;
            case 0xE5: // Check Power Mode
                sectorCount = 0xFF;
                status = readyStatus();
                raiseIRQ();
                break;
            default:
                commandError(ERR_ABRT);
                break;
        }
    }

    // ---------- Recalibrate ----------
    private void cmdRecalibrate() {
        cylinderLow = 0;
        cylinderHigh = 0;
        sectorNumber = 1;
        status = readyStatus();
        error = 0;
        raiseIRQ();
    }

    // ---------- Seek ----------
    private void cmdSeek() {
        long lba = currentLba();
        if (lba < 0 || lba >= totalSectors()) {
            commandError(ERR_IDNF);
            return;
        }
        status = readyStatus();
        error = 0;
        raiseIRQ();
    }

    // ---------- Read Sectors / Read Multiple ----------
    private void cmdReadSectors(boolean multiple) {
        if (image == null) {
            commandError(ERR_ABRT);
            return;
        }
        if (multiple && multipleSectorCount <= 0) {
            commandError(ERR_ABRT);
            return;
        }

        int count = sectorCount == 0 ? 256 : (sectorCount & 0xFF);
        long lba = currentLba();
        traceIde(
                "READ%s lba=%d count=%d total=%d",
                multiple ? " MULT" : "", lba, count, totalSectors());

        if (lba < 0 || lba >= totalSectors() || lba + count > totalSectors()) {
            commandError(ERR_IDNF);
            return;
        }

        multipleActive = multiple;
        multipleBlockProgress = 0;
        readLba = (int) lba;
        readSectorsRemaining = count;
        writeTransfer = false;
        status = STATUS_BSY;
        readCommandTicks = Math.max(1, COMMAND_READY_TICKS);
        if (readCommandTicks > 0) {
            return;
        }

        // Ersten Block laden – das setzt DRQ + IRQ.
        loadNextReadBlock();
    }

    // ---------- Write Sectors / Write Multiple ----------
    private void cmdWriteSectors(boolean multiple) {
        if (image == null) {
            commandError(ERR_ABRT);
            return;
        }
        if (multiple && multipleSectorCount <= 0) {
            commandError(ERR_ABRT);
            return;
        }

        int count = sectorCount == 0 ? 256 : (sectorCount & 0xFF);
        long lba = currentLba();
        traceIde(
                "WRITE%s lba=%d count=%d total=%d",
                multiple ? " MULT" : "", lba, count, totalSectors());

        if (lba < 0 || lba >= totalSectors() || lba + count > totalSectors()) {
            commandError(ERR_IDNF);
            return;
        }

        multipleActive = multiple;
        multipleBlockProgress = 0;
        writeLba = (int) lba;
        writeSectorsRemaining = count;
        prepareNextWriteBlock();
        // WICHTIG: kein IRQ vor dem ersten Daten-Transfer (ATA-Spec).
    }

    /** Bereitet den nächsten Schreib-Block vor (DRQ setzen, Puffer allokieren). */
    private void prepareNextWriteBlock() {
        if (writeSectorsRemaining <= 0) {
            // Nichts mehr zu schreiben → Kommando beenden.
            dataBuffer = null;
            dataLength = 0;
            dataIndex = 0;
            writeTransfer = false;
            bufferSectors = 0;
            status = readyStatus();
            error = 0;
            setActive(false);
            raiseIRQ();
            return;
        }
        ensureDataBuffer(SECTOR_SIZE);
        dataIndex = 0;
        writeTransfer = true;
        bufferSectors = 1;
        status = readyStatus() | STATUS_DRQ;
        setActive(true);
    }

    // ---------- Read Verify ----------
    private void cmdReadVerify() {
        if (image == null) {
            commandError(ERR_ABRT);
            return;
        }
        int count = sectorCount == 0 ? 256 : (sectorCount & 0xFF);
        long lba = currentLba();
        traceIde("VERIFY lba=%d count=%d total=%d", lba, count, totalSectors());
        if (lba < 0 || lba + count > totalSectors()) {
            commandError(ERR_IDNF);
            return;
        }
        finishTransferredSectors(count, (int) (lba + count));
        status = readyStatus();
        error = 0;
        raiseIRQ();
    }

    // ---------- Format Track (akzeptieren, nichts tun) ----------
    private void cmdFormatTrack() {
        // Wir simulieren: empfangen einen Sektor lang Daten (Format-Liste)
        // und werfen sie weg. Reicht für BIOS-Setup.
        if (image == null) {
            commandError(ERR_ABRT);
            return;
        }
        ensureDataBuffer(SECTOR_SIZE);
        dataIndex = 0;
        writeTransfer = true;
        bufferSectors = 1;
        writeSectorsRemaining = 0; // Keine echten Schreibvorgänge.
        writeLba = 0;
        multipleActive = false;
        status = readyStatus() | STATUS_DRQ;
    }

    // ---------- Diagnostic ----------
    private void cmdDiagnostic() {
        error = 0x01; // No error (Drive 0 passed)
        status = readyStatus();
        // ATA-1: Diagnostic löst IRQ nur aus, wenn nIEN=0 – das macht raiseIRQ().
        raiseIRQ();
    }

    private void cmdDeviceReset() {
        softReset();
        raiseIRQ();
    }

    // ---------- Initialize Drive Parameters ----------
    /**
     * Das BIOS programmiert die gewünschte CHS-Translation: sectorCount = Sektoren pro Spur
     * (1..255) driveHead & 0x0F = Anzahl Köpfe - 1 (0..15 → 1..16 Köpfe)
     *
     * <p>Diese Werte müssen ab jetzt für alle CHS→LBA-Berechnungen verwendet werden, sonst zeigt
     * INT-13h auf falsche Sektoren.
     */
    private void cmdInitDriveParams() {
        int newSpt = sectorCount & 0x3F;
        int newHeads = (driveHead & 0x0F) + 1;

        if (newSpt < 1 || newSpt > 63 || newHeads < 1 || newHeads > 16) {
            commandError(ERR_ABRT);
            return;
        }
        currentSectorsPerTrack = newSpt;
        currentHeads = newHeads;

        status = readyStatus();
        error = 0;
        raiseIRQ();
    }

    // ---------- Set Multiple Mode ----------
    private void cmdSetMultipleMode() {
        int count = sectorCount & 0xFF;
        // ATA permits 1, 2, 4, 8, ... up to the maximum advertised in word
        // 47. In particular, Windows 9x uses a block size of one while
        // probing/falling back to plain PIO. Rejecting it leaves the previous
        // block size active and can make every following C4/C5 transfer fail.
        if (count < 1 || count > MAX_MULTIPLE_SECTORS || (count & (count - 1)) != 0) {
            commandError(ERR_ABRT);
            return;
        }
        multipleSectorCount = count;
        status = readyStatus();
        error = 0;
        raiseIRQ();
    }

    // ---------- Flush Cache ----------
    private void cmdFlushCache() {
        status = readyStatus();
        error = 0;
        raiseIRQ();
    }

    // ---------- Identify Device ----------
    private void cmdIdentify() {
        ensureDataBuffer(SECTOR_SIZE);
        Arrays.fill(dataBuffer, 0, SECTOR_SIZE, (byte) 0);

        // Default-Geometrie (was die Platte "von sich aus" hat)
        int defC = defaultCylinders;
        int defH = defaultHeads;
        int defS = defaultSectorsPerTrack;

        // Aktuell vom BIOS programmierte Geometrie
        int curC;
        int curH = clamp(currentHeads, 1, 16);
        int curS = clamp(currentSectorsPerTrack, 1, 63);
        if (curH * curS > 0) {
            curC = totalLbaSectors / (curH * curS);
            if (curC < 1) curC = 1;
            if (curC > MAX_CYLINDERS) curC = MAX_CYLINDERS;
        } else {
            curC = defC;
        }
        int curCapacity = Math.min(totalLbaSectors, curC * curH * curS);

        // ── Word 0: General configuration ─────────────────────────────────
        // 0x045A = 0000 0100 0101 1010 (fixed disk, removable=0, MFM, soft sect,
        //          spindle motor option, fixed=1, ATA device)
        // Viele BIOSes prüfen explizit Bit 6 (Fixed Disk) und Bit 15 (=0 für ATA).
        putWord(0, 0x0040);

        // Word 1: Default logical cylinders
        putWord(1, defC);
        putWord(2, 0x0000);
        // Word 3: Default logical heads
        putWord(3, defH);
        putWord(4, defS * SECTOR_SIZE);
        putWord(5, SECTOR_SIZE);
        // Word 6: Default logical sectors per track
        putWord(6, defS);

        // Word 7-9: Vendor specific
        putWord(7, 0);
        putWord(8, 0);
        putWord(9, 0);

        // Words 10-19: Serial number (20 ASCII chars, padded right)
        putString(10, 20, "JEMU-PC486-IDE-0001 ");

        putWord(20, 0x0003); // Buffer type: dual-port multi-sector
        putWord(21, 0x0080); // Buffer size 64 KB
        putWord(22, 0x0004); // ECC bytes

        // Words 23-26: Firmware revision (8 chars)
        putString(23, 8, "1.0     ");
        // Words 27-46: Model number (40 chars) - inkl. Image-Groesse
        putString(27, 40, buildModelString());

        // Word 47: Max sectors per READ/WRITE MULTIPLE.
        // Bits 7-0 = max block size (16).
        putWord(47, 0x8000 | MAX_MULTIPLE_SECTORS);

        // Word 48: Double-word I/O supported
        putWord(48, 0x0001);

        // Word 49: Capabilities
        //   Bit 8  = DMA supported   (0 – wir können kein DMA)
        //   Bit 9  = LBA supported   (1)
        putWord(49, 0x0200);

        putWord(50, 0x4000); // Capabilities (Reserved=1, Bit 14)

        // Word 51: PIO Mode 2; Word 52: DMA Mode (retired, 0)
        putWord(51, 0x0200);
        putWord(52, 0x0000);

        // Word 53: 0 → "Current CHS not validated".
        // Windows 95 ESDI_506.PDR reads this word and, if bit 0
        // is set, trusts words 54‑58 for geometry. Wrong values
        // there → wrong sector → data corruption → GPF.
        putWord(53, 0x0001);
        putWord(54, curC);
        putWord(55, curH);
        putWord(56, curS);
        putDword(57, curCapacity);

        // Word 59: Multiple sector setting (Bit 8 = valid, Bits 7-0 = count)
        putWord(59, multipleSectorCount > 0 ? (0x0100 | (multipleSectorCount & 0xFF)) : 0x0000);

        // Words 60-61: Total addressable LBA sectors
        putDword(60, totalLbaSectors);

        putWord(62, 0x0000); // Single-word DMA (retired)
        putWord(63, 0x0000); // Multiword DMA (nicht unterstützt)

        // Keine erweiterten PIO-Modi oder DMA-Timings bewerben.
        putWord(64, 0x0000);

        // Word 65-68: Timing (in ns)
        putWord(65, 0);
        putWord(66, 0);
        putWord(67, 0);
        putWord(68, 0);

        // Words 80/81: ATA Major/Minor version (ATA-1..ATA-3)
        putWord(80, 0x000E); // Bit 1=ATA-1, 2=ATA-2, 3=ATA-3
        putWord(81, 0x0000);

        // Word 82: Command set supported – Bit 14 = NOP, Bit 9 = DEVICE RESET (we say no)
        // Bit 14 muss laut Spec 1 sein.
        putWord(82, 0x4000);

        // Word 83: Bit 14 = 1 (fixed)
        putWord(83, 0x4000);
        // Word 84: Bit 14 = 1 (fixed)
        putWord(84, 0x4000);

        // Word 85: Bit 14 = 1
        putWord(85, 0x4000);
        putWord(86, 0x0000);
        putWord(87, 0x4000);

        // Word 88: UDMA modes – nicht unterstützt
        putWord(88, 0x0000);

        // Word 93: Hardware reset result (Drive 0)
        //   Bit 0 = 1 (required), Bits 1-2 = 01 (Drive 0 responds), Bit 14 = 1
        putWord(93, 0x4001);

        dataIndex = 0;
        writeTransfer = false;
        readSectorsRemaining = 0;
        bufferSectors = 0;

        status = readyStatus() | STATUS_DRQ;
        setActive(true);
        raiseIRQ();
    }

    /**
     * Baut den 40 Zeichen langen ATA-Model-String inklusive Image-Groesse. Beispiele: "JEMU PC486
     * Virtual IDE HDD 10 MB " "JEMU PC486 Virtual IDE HDD 504 MB " "JEMU PC486 Virtual IDE HDD 2048
     * MB " "JEMU PC486 Virtual IDE HDD 8.4 GB " Der String wird auf exakt 40 Zeichen normiert
     * (rechts mit Spaces aufgefuellt oder abgeschnitten), wie es die ATA-Spec verlangt.
     */
    private String buildModelString() {
        String size = formatImageSize();
        String base = "JEMU AT-2 IDE";
        String full = size.isEmpty() ? base : (base + " " + size);

        // Auf 40 Zeichen normieren
        if (full.length() > 40) {
            return full.substring(0, 40);
        }
        StringBuilder sb = new StringBuilder(full);
        while (sb.length() < 40) {
            sb.append(' ');
        }
        return sb.toString();
    }

    /** Formatiert die Image-Groesse als "<n> MB" bzw. "<x.y> GB". */
    private String formatImageSize() {
        if (image == null || image.length() <= 0) {
            return "";
        }
        long bytes = image.length();
        // Wir verwenden die "Marketing-MB" (1.000.000 Byte) NICHT, sondern
        // 1 MB = 1024 * 1024 Byte, wie die meisten ATA-Hersteller damals.
        long mb = bytes / (1024L * 1024L);

        if (mb < 1) {
            // Sehr kleines Image: in KB anzeigen
            long kb = bytes / 1024L;
            return kb + " KB";
        }
        if (mb < 1024) {
            return mb + " MB";
        }
        // >= 1 GB: eine Nachkommastelle
        long tenthsGb = (bytes * 10L) / (1024L * 1024L * 1024L);
        long whole = tenthsGb / 10;
        long frac = tenthsGb % 10;
        return whole + "." + frac + " GB";
    }

    // ---------- Set Features ----------
    private void cmdSetFeatures() {
        // 0x02 = Enable Write Cache, 0x82 = Disable; 0x03 = Set Transfer Mode, ...
        // Wir akzeptieren alles geräuschlos.
        status = readyStatus();
        error = 0;
        raiseIRQ();
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                     Write-Block-Abschluss                        ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void finishWriteBlock() {
        if (image == null) {
            commandError(ERR_ABRT);
            return;
        }

        int bytesToWrite = bufferSectors * SECTOR_SIZE;
        if (bytesToWrite > dataLength) {
            bytesToWrite = dataLength;
        }

        // FORMAT TRACK: writeSectorsRemaining bleibt 0, dann nichts ins Image kippen.
        if (writeSectorsRemaining > 0) {
            long offset = (long) writeLba * SECTOR_SIZE;
            if (offset < 0 || offset + bytesToWrite > image.length()) {
                commandError(ERR_IDNF);
                return;
            }
            if (!image.write(offset, dataBuffer, 0, bytesToWrite)) {
                commandError(ERR_UNC);
                return;
            }

            traceIde(
                    "WRITE SECTOR complete lba=%d bytes=%d remaining(before)=%d",
                    writeLba, bytesToWrite, writeSectorsRemaining);

            writeLba++;
            writeSectorsRemaining--;
            multipleBlockProgress++;
            finishTransferredSectors(1, writeLba);
        }

        if (writeSectorsRemaining > 0) {
            // Nächsten Block vorbereiten + IRQ
            boolean interruptBlockBoundary =
                    !multipleActive || multipleBlockProgress >= multipleSectorCount;
            if (interruptBlockBoundary) {
                multipleBlockProgress = 0;
            }
            prepareNextWriteBlock();
            if (interruptBlockBoundary) {
                raiseIRQ();
            }
        } else {
            // Fertig: Kommando-Ende
            dataBuffer = null;
            dataLength = 0;
            dataIndex = 0;
            writeTransfer = false;
            bufferSectors = 0;
            status = readyStatus();
            error = 0;
            setActive(false);
            completionAwaitingStatusRead = true;
            raiseIRQ();
        }
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                       Device Control                            ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void writeDeviceControl(int value) {
        int old = deviceControl;
        deviceControl = value & 0xFF;

        boolean sRST = (deviceControl & 0x04) != 0; // Software reset

        if (sRST) {
            status = STATUS_BSY;
            resetTransferState();
            setActive(false);
            clearIRQ();
            return;
        }

        if ((old & 0x04) != 0 && !sRST) {
            // Reset-Flanke 1→0 → echter Software-Reset
            softReset();
            return;
        }

        if (((old ^ deviceControl) & 0x02) != 0) {
            notifyIRQChanged();
        }
    }

    private void softReset() {
        error = 0x01;
        sectorCount = 1;
        sectorNumber = 1;
        cylinderLow = 0;
        cylinderHigh = 0;
        driveHead = (driveHead & 0x10) | 0xA0; // Drive-Auswahl behalten
        // Translation NICHT zurücksetzen – wäre BIOS-feindlich, weil das BIOS
        // gerade erst INIT DRIVE PARAMS gemacht haben könnte.
        resetTransferState();
        setActive(false);

        if (image != null) {
            status = readyStatus();
        } else {
            status = 0x00;
        }
        clearIRQ();
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                       Helper Methods                            ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void commandError(int errorCode) {
        traceIde(
                "ERROR err=%02X status(before)=%02X SC=%02X SN=%02X CYL=%02X%02X DH=%02X LBA=%d",
                errorCode & 0xFF,
                status & 0xFF,
                sectorCount & 0xFF,
                sectorNumber & 0xFF,
                cylinderHigh & 0xFF,
                cylinderLow & 0xFF,
                driveHead & 0xFF,
                currentLba());
        error = errorCode;
        status = selectedDrivePresent() ? (readyStatus() | STATUS_ERR) : 0x00;
        dataBuffer = null;
        dataLength = 0;
        dataIndex = 0;
        writeTransfer = false;
        readSectorsRemaining = 0;
        writeSectorsRemaining = 0;
        bufferSectors = 0;
        multipleBlockProgress = 0;
        setActive(false);
        raiseIRQ();
    }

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

    private void finishTransferredSectors(int transferred, int nextLba) {
        sectorCount = (sectorCount - transferred) & 0xFF;
        updateTaskFileFromLba(nextLba);
    }

    private void setActive(boolean active) {
        if (activityDrive != null) {
            activityDrive.setActive(active);
        }
    }

    /**
     * Berechnet die LBA-Adresse aus den aktuellen Task-File-Registern, unter Verwendung der vom
     * BIOS programmierten Translation (currentHeads, currentSectorsPerTrack).
     */
    private long currentLba() {
        if ((driveHead & 0x40) != 0) {
            // LBA-Modus: 28-Bit
            return ((long) (driveHead & 0x0F) << 24)
                    | ((long) (cylinderHigh & 0xFF) << 16)
                    | ((long) (cylinderLow & 0xFF) << 8)
                    | (long) (sectorNumber & 0xFF);
        }
        // CHS-Modus mit BIOS-Translation
        int c = ((cylinderHigh & 0xFF) << 8) | (cylinderLow & 0xFF);
        int h = driveHead & 0x0F;
        int s = sectorNumber & 0xFF;
        int spt = currentSectorsPerTrack > 0 ? currentSectorsPerTrack : defaultSectorsPerTrack;
        int hds = currentHeads > 0 ? currentHeads : defaultHeads;
        if (s < 1 || s > spt || h >= hds) {
            return -1;
        }
        return ((long) (c * hds) + h) * spt + (s - 1);
    }

    /**
     * Aktualisiert die Task-File-Register, sodass sie auf die übergebene LBA-Adresse zeigen –
     * verwendet die aktive Translation.
     */
    private void updateTaskFileFromLba(int lba) {
        if ((driveHead & 0x40) != 0) {
            // LBA-Modus
            sectorNumber = lba & 0xFF;
            cylinderLow = (lba >>> 8) & 0xFF;
            cylinderHigh = (lba >>> 16) & 0xFF;
            driveHead = (driveHead & 0xF0) | ((lba >>> 24) & 0x0F);
        } else {
            int spt = currentSectorsPerTrack > 0 ? currentSectorsPerTrack : defaultSectorsPerTrack;
            int hds = currentHeads > 0 ? currentHeads : defaultHeads;
            if (spt < 1) spt = 1;
            if (hds < 1) hds = 1;
            int s = (lba % spt) + 1;
            int temp = lba / spt;
            int h = temp % hds;
            int c = temp / hds;
            sectorNumber = s & 0xFF;
            cylinderLow = c & 0xFF;
            cylinderHigh = (c >>> 8) & 0xFF;
            driveHead = (driveHead & 0xF0) | (h & 0x0F);
        }
    }

    private int totalSectors() {
        return totalLbaSectors;
    }

    private boolean selectedDrivePresent() {
        return image != null && ((driveHead >>> 4) & 1) == driveSelect;
    }

    private static int readyStatus() {
        return STATUS_DRDY | STATUS_DSC;
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                    Identify-Daten-Helpers                        ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void putWord(int word, int value) {
        int offset = word * 2;
        if (offset + 1 < dataLength) {
            dataBuffer[offset] = (byte) (value & 0xFF);
            dataBuffer[offset + 1] = (byte) ((value >>> 8) & 0xFF);
        }
    }

    private void putDword(int startWord, int value) {
        putWord(startWord, value & 0xFFFF);
        putWord(startWord + 1, (value >>> 16) & 0xFFFF);
    }

    /** ATA verlangt Byte-Swap innerhalb jedes Wortes für ASCII-Felder. */
    private void putString(int startWord, int byteLength, String value) {
        int offset = startWord * 2;
        StringBuilder sb = new StringBuilder(value);
        while (sb.length() < byteLength) {
            sb.append(' ');
        }
        String padded = sb.toString();

        for (int i = 0; i < byteLength; i += 2) {
            if (offset + i + 1 >= dataLength) break;
            char c0 = padded.charAt(i);
            char c1 = (i + 1) < padded.length() ? padded.charAt(i + 1) : ' ';
            // High byte first im Wort
            dataBuffer[offset + i] = (byte) c1;
            dataBuffer[offset + i + 1] = (byte) c0;
        }
    }
}
