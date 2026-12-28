/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the floppy-disk interface for PC 386/486.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import jemu.core.device.Device;
import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.storage.floppy.Samples;

final class PC486Floppy extends Device {

    private boolean enabled = true;

    void setEnabled(boolean value) {
        enabled = value;
        if (!value) for (Drive d : activityDrives) if (d != null) d.setActive(false);
    }

    private static final int MSR_RQM = 0x80;
    private static final int MSR_DIO = 0x40;
    private static final int MSR_CB = 0x10;

    private static final boolean DEBUG = false;

    private final PC486PIC pic;
    private PC486DMA dma;
    private final Drive[] activityDrives = new Drive[2];

    private byte[] disk;
    private String diskName;

    private int dor;

    private int fifoCommand = -1;
    private final int[] params = new int[16];
    private int paramCount;
    private int expectedParams;

    private final int[] result = new int[16];
    private int resultRead;
    private int resultCount;

    private int currentCylinder;
    private int currentHead;
    private int lastSt0 = 0x00;

    private int senseAfterReset;
    private boolean inResultPhase;

    private int configByte;

    /**
     * Disk-Change-Flag. Wird bei loadDisk() gesetzt und durch den ersten erfolgreichen Seek (oder
     * Recalibrate) auf einen gueltigen Track zurueckgesetzt.
     *
     * <p>DOS liest dieses Flag ueber Port 0x3F7 Bit 7. Solange es gesetzt ist, verwirft DOS seinen
     * internen Cache und liest FAT/Directory frisch vom Medium.
     */
    private boolean diskChanged;

    /**
     * Merkt sich, ob ueberhaupt schon einmal ein Image geladen war. Beim allerersten Laden soll
     * diskChanged nicht unbedingt sofort gesetzt sein (haengt vom BIOS-Verhalten ab), aber fuer
     * Sicherheit setzen wir es trotzdem.
     */
    private boolean everLoaded;

    // Disk-Geometrie
    private int diskBytesPerSector = 512;
    private int diskSectorsPerTrack = 18;
    private int diskHeads = 2;

    PC486Floppy(PC486PIC pic) {
        super("PC AT Floppy Controller");
        this.pic = pic;
    }

    void setDMA(PC486DMA dma) {
        this.dma = dma;
    }

    void setActivityDrive(int unit, Drive drive) {
        if (unit >= 0 && unit < activityDrives.length) {
            activityDrives[unit] = drive;
            updateDriveActivityFromDor();
        }
    }

    void loadDisk(byte[] data, String name) {
        byte[] oldDisk = disk;
        boolean wasLoaded = (disk != null);
        disk = data;
        diskName = name;
        currentCylinder = 0;
        currentHead = 0;
        detectGeometryFromImage();
        if (data != null && data != oldDisk) {
            Samples.INSERT.play();
        }

        /*
         * Disk-Change-Signal setzen.
         *
         * Bei einem echten PC wird das DSKCHG-Signal auf der
         * Floppy-Leitung aktiv, sobald die Diskette entnommen wird.
         * Es bleibt aktiv, bis ein erfolgreicher Seek auf einen
         * gueltigen Zylinder durchgefuehrt wird.
         *
         * Wir setzen es bei jedem Image-Wechsel UND auch beim
         * Entfernen (data == null).
         */
        if (wasLoaded || everLoaded) {
            diskChanged = true;
        }

        if (data != null) {
            everLoaded = true;
            /*
             * Auch beim ersten Laden setzen, damit DOS
             * beim allerersten Zugriff sicher frisch liest.
             */
            diskChanged = true;
        } else {
            // Disk entfernt
            diskChanged = true;
        }

        if (DEBUG) {
            System.out.printf(
                    "[FDC] loadDisk: name=%s size=%d diskChanged=%b%n",
                    name, data == null ? 0 : data.length, diskChanged);
        }
    }

    /** Entfernt die eingelegte Diskette. */
    void ejectDisk() {
        loadDisk(null, null);
    }

    boolean hasDisk() {
        return disk != null && disk.length >= 512;
    }

    boolean isEnabled() {
        return enabled;
    }

    boolean getInt13Geometry(int[] values) {
        if (!enabled || values == null || values.length < 4) return false;
        // INT13/AH08 describes the installed drive, not an inserted medium.
        // DOS uses this even with an empty drive to construct Win95's BPB.
        values[0] = 80;
        values[1] = 2;
        values[2] = 18;
        values[3] = 2880;
        return true;
    }

    boolean readInt13Sectors(
            int cylinder,
            int head,
            int sector,
            int count,
            byte[] destination,
            int destinationOffset) {
        return transferInt13Sectors(
                false, cylinder, head, sector, count, destination, destinationOffset);
    }

    boolean writeInt13Sectors(
            int cylinder, int head, int sector, int count, byte[] source, int sourceOffset) {
        return transferInt13Sectors(true, cylinder, head, sector, count, source, sourceOffset);
    }

    private boolean transferInt13Sectors(
            boolean write,
            int cylinder,
            int head,
            int sector,
            int count,
            byte[] buffer,
            int bufferOffset) {
        if (!hasDisk() || buffer == null || count < 1) {
            return false;
        }
        int bps = diskBytesPerSector > 0 ? diskBytesPerSector : 512;
        int spt = Math.max(1, diskSectorsPerTrack);
        int heads = Math.max(1, diskHeads);
        int totalSectors = disk.length / bps;

        if (sector < 1
                || sector > spt
                || head < 0
                || head >= heads
                || cylinder < 0
                || bufferOffset < 0
                || bufferOffset + count * bps > buffer.length) {
            return false;
        }

        int lba = ((cylinder * heads) + head) * spt + (sector - 1);
        if (lba < 0 || lba + count > totalSectors) {
            return false;
        }

        int diskOffset = lba * bps;
        int byteCount = count * bps;
        if (write) {
            System.arraycopy(buffer, bufferOffset, disk, diskOffset, byteCount);
        } else {
            System.arraycopy(disk, diskOffset, buffer, bufferOffset, byteCount);
        }
        diskChanged = false;
        currentCylinder = cylinder;
        currentHead = head;
        updateDrivePosition(0, currentCylinder, currentHead);
        return true;
    }

    @Override
    public void reset() {
        // Hardware-Reset-Zustand des PC/AT-FDC: DOR = 0.
        // Der Controller ist damit im Reset, Motoren und DMA/IRQ sind aus.
        // Viele BIOSe erwarten beim ersten Schreiben von DOR.Bit2 (nRESET)
        // eine echte 0->1-Flanke und quittieren danach per Sense Interrupt.
        dor = 0x00;

        fifoCommand = -1;
        paramCount = 0;
        expectedParams = 0;

        resultRead = 0;
        resultCount = 0;
        inResultPhase = false;

        currentCylinder = 0;
        currentHead = 0;
        lastSt0 = 0x00;

        senseAfterReset = 0;
        configByte = 0;
        Samples.MOTOR.stop();
        Samples.SEEK.stop();
        Samples.SEEKBACK.stop();
        Samples.TRACK.stop();
        for (int i = 0; i < activityDrives.length; i++) {
            if (activityDrives[i] != null) {
                activityDrives[i].setActive(false);
            }
        }

        /*
         * Bei Reset: diskChanged setzen, damit DOS nach
         * einem Reboot die Diskette frisch einliest.
         */
        diskChanged = true;
    }

    // ================================================================
    //  Port I/O
    // ================================================================

    @Override
    public int readPort(int port) {
        if (!enabled) return 0xff;
        switch (port & 0xFFFF) {
            case 0x3F4:
                return readMainStatusRegister();

            case 0x3F5:
                return readDataRegister();

            case 0x3F7:
                return readDigitalInputRegister();

            default:
                return 0xFF;
        }
    }

    @Override
    public void writePort(int port, int value) {
        if (!enabled) return;
        value &= 0xFF;

        switch (port & 0xFFFF) {
            case 0x3F2:
                writeDor(value);
                break;

            case 0x3F5:
                writeFifo(value);
                break;

            case 0x3F7:
                /*
                 * Configuration Control Register / Data Rate Select.
                 * Ignorieren fuer Raw-Image-Emulation.
                 */
                break;
        }
    }

    // ================================================================
    //  Digital Input Register (0x3F7 read)
    // ================================================================

    /**
     * Liest das Digital Input Register.
     *
     * <p>Bit 7: DSKCHG (Disk Changed) 1 = Diskette wurde seit dem letzten erfolgreichen Seek
     * gewechselt 0 = Keine Aenderung
     *
     * <p>Bits 0-6: Auf einem PC/AT normalerweise 0 oder reflektieren den Data Rate.
     *
     * <p>WICHTIG: Dieses Bit wird NUR durch einen Seek-Befehl (einschliesslich Recalibrate)
     * zurueckgesetzt, NICHT durch das Lesen selbst!
     */
    private int readDigitalInputRegister() {
        int dir = 0x00;

        if (diskChanged) {
            dir |= 0x80;
        }

        if (DEBUG && diskChanged) {
            System.out.printf("[FDC] DIR read: diskChanged=%b -> 0x%02X%n", diskChanged, dir);
        }

        return dir;
    }

    // ================================================================
    //  Main Status Register (0x3F4 read)
    // ================================================================

    private int readMainStatusRegister() {
        int msr = MSR_RQM;

        if (inResultPhase && resultRead < resultCount) {
            msr |= MSR_DIO | MSR_CB;
        } else if (fifoCommand >= 0 || paramCount > 0) {
            msr |= MSR_CB;
        }

        return msr & 0xFF;
    }

    // ================================================================
    //  Data Register (0x3F5 read)
    // ================================================================

    private int readDataRegister() {
        if (resultRead < resultCount) {
            int value = result[resultRead++] & 0xFF;

            if (resultRead >= resultCount) {
                resultRead = 0;
                resultCount = 0;
                inResultPhase = false;
            }

            return value;
        }

        return 0xFF;
    }

    // ================================================================
    //  Digital Output Register (0x3F2 write)
    // ================================================================

    private void writeDor(int value) {
        int oldDor = dor;
        dor = value & 0xFF;
        updateMotorSound(oldDor, dor);
        updateDriveActivityFromDor();

        /*
         * DOR Bit 2 = nRESET.
         * 0 -> Controller im Reset.
         * 1 -> Controller aktiv.
         *
         * Flanke 0->1 erzeugt IRQ 6 und 4x Sense Interrupt Status.
         */
        if ((oldDor & 0x04) == 0 && (dor & 0x04) != 0) {
            fifoCommand = -1;
            paramCount = 0;
            expectedParams = 0;

            resultRead = 0;
            resultCount = 0;
            inResultPhase = false;

            senseAfterReset = 4;
            lastSt0 = 0xC0;

            raiseIRQ();
        } else if ((dor & 0x04) == 0) {
            fifoCommand = -1;
            paramCount = 0;
            expectedParams = 0;

            resultRead = 0;
            resultCount = 0;
            inResultPhase = false;
        }
    }

    // ================================================================
    //  FIFO Command Processing
    // ================================================================

    private void writeFifo(int value) {
        value &= 0xFF;

        if (fifoCommand < 0) {
            fifoCommand = value;
            paramCount = 0;
            expectedParams = expectedParamCount(value);

            if (DEBUG) {
                System.out.printf("[FDC] CMD %02X expectedParams=%d%n", value, expectedParams);
            }

            if (expectedParams == 0) {
                executeCommand();
            }

            return;
        }

        if (paramCount < params.length) {
            params[paramCount++] = value;
        }

        if (paramCount >= expectedParams) {
            executeCommand();
        }
    }

    private int expectedParamCount(int command) {
        switch (command & 0x1F) {
            case 0x02:
                return 8; // Read Track
            case 0x03:
                return 2; // Specify
            case 0x04:
                return 1; // Sense Drive Status
            case 0x05:
                return 8; // Write Data
            case 0x06:
                return 8; // Read Data
            case 0x07:
                return 1; // Recalibrate
            case 0x08:
                return 0; // Sense Interrupt Status
            case 0x0A:
                return 1; // Read ID
            case 0x0C:
                return 8; // Read Deleted Data
            case 0x0D:
                return 5; // Format Track
            case 0x0F:
                return 2; // Seek
            case 0x10:
                return 0; // Version
            case 0x12:
                return 1; // Perpendicular Mode
            case 0x13:
                return 3; // Configure
            case 0x14:
                return 0; // Lock
            default:
                return 0;
        }
    }

    // ================================================================
    //  Command Execution
    // ================================================================

    private void executeCommand() {
        int command = fifoCommand & 0xFF;
        int cmdLow = command & 0x1F;
        int savedParamCount = paramCount;

        if (DEBUG) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < savedParamCount; i++) {
                if (i > 0) sb.append(' ');
                sb.append(String.format("%02X", params[i] & 0xFF));
            }
            System.out.printf("[FDC] EXEC %02X params=[%s]%n", command, sb);
        }

        fifoCommand = -1;
        paramCount = 0;
        expectedParams = 0;

        switch (cmdLow) {
            case 0x02:
                executeReadData(false, true, (command & 0x80) != 0);
                break;

            case 0x03:
                // Specify - no result, no IRQ
                break;

            case 0x04:
                executeSenseDriveStatus();
                break;

            case 0x05:
                executeReadData(true, false, (command & 0x80) != 0);
                break;

            case 0x06:
                executeReadData(false, false, (command & 0x80) != 0);
                break;

            case 0x07:
                executeRecalibrate();
                break;

            case 0x08:
                executeSenseInterruptStatus();
                break;

            case 0x0A:
                executeReadId();
                break;

            case 0x0C:
                executeReadData(false, false, (command & 0x80) != 0);
                break;

            case 0x0D:
                executeFormatTrack();
                break;

            case 0x0F:
                executeSeek();
                break;

            case 0x10:
                setResult(0x90);
                break;

            case 0x12:
                // Perpendicular Mode - ignore
                break;

            case 0x13:
                if (savedParamCount >= 2) {
                    configByte = params[1] & 0xFF;
                }
                break;

            case 0x14:
                setResult(0x00);
                break;

            default:
                setResult(0x80);
                break;
        }
    }

    // ================================================================
    //  Sense Drive Status
    // ================================================================

    private void executeSenseDriveStatus() {
        int drive = params[0] & 0x03;
        int head = (params[0] >>> 2) & 0x01;

        int st3 = 0x08 | drive | (head << 2);

        if (hasDisk()) {
            st3 |= 0x20; // Ready
        }

        if (currentCylinder == 0) {
            st3 |= 0x10; // Track 0
        }

        setResult(st3);
    }

    // ================================================================
    //  Recalibrate
    // ================================================================

    private void executeRecalibrate() {
        int drive = params[0] & 0x03;

        currentCylinder = 0;
        currentHead = 0;
        updateDrivePosition(drive, currentCylinder, currentHead);
        Samples.SEEKBACK.play();

        /*
         * Recalibrate ist ein Seek auf Zylinder 0.
         * Daher wird das diskChanged-Flag zurueckgesetzt,
         * ABER nur wenn tatsaechlich eine Disk eingelegt ist.
         *
         * Bei einem echten FDC wird DSKCHG durch jeden
         * erfolgreichen Step-Puls zurueckgesetzt.
         */
        clearDiskChangedOnSeek();

        lastSt0 = 0x20 | drive;
        raiseIRQ();
    }

    // ================================================================
    //  Sense Interrupt Status
    // ================================================================

    private void executeSenseInterruptStatus() {
        if (senseAfterReset > 0) {
            int drive = 4 - senseAfterReset;
            int st0 = 0xC0 | drive;

            setResult(st0, 0);

            senseAfterReset--;

            if (senseAfterReset == 0) {
                pic.cancelIRQ(6);
            }

            return;
        }

        setResult(lastSt0, currentCylinder);
        pic.cancelIRQ(6);
    }

    // ================================================================
    //  Read ID
    // ================================================================

    private void executeReadId() {
        int drive = params[0] & 0x03;
        int head = (params[0] >>> 2) & 0x01;

        currentHead = head;

        int st0;
        if (disk == null) {
            // Kein Medium -> Abnormal Termination
            st0 = 0x40 | drive | (head << 2);
            setResult(st0, 0x01, 0x00, currentCylinder & 0xFF, head & 0xFF, 0, 0);
        } else {
            st0 = 0x00 | drive | (head << 2);
            setResult(st0, 0x00, 0x00, currentCylinder & 0xFF, head & 0xFF, 1, 2);
        }

        raiseIRQ();
    }

    // ================================================================
    //  Format Track
    // ================================================================

    private void executeFormatTrack() {
        int drive = params[0] & 0x03;
        int head = (params[0] >>> 2) & 0x01;

        int st0 = drive | (head << 2);

        setResult(st0, 0x00, 0x00, currentCylinder & 0xFF, head & 0xFF, 1, 2);

        raiseIRQ();
    }

    // ================================================================
    //  Seek
    // ================================================================

    private void executeSeek() {
        int drive = params[0] & 0x03;
        int head = (params[0] >>> 2) & 0x01;
        int newCylinder = params[1] & 0xFF;
        int oldCylinder = currentCylinder;

        if (DEBUG) {
            System.out.printf(
                    "[FDC] SEEK drv=%d head=%d cyl=%d->%d diskChanged=%b%n",
                    drive, head, currentCylinder, newCylinder, diskChanged);
        }

        currentCylinder = newCylinder;
        currentHead = head;
        updateDrivePosition(drive, currentCylinder, currentHead);
        if (newCylinder < oldCylinder) {
            Samples.SEEKBACK.play();
        } else if (newCylinder > oldCylinder) {
            Samples.SEEK.play();
        } else {
            Samples.TRACK.play();
        }

        /*
         * Seek loescht das Disk-Changed-Flag.
         *
         * Auf einem echten PC passiert das durch den Step-Puls,
         * der die DSKCHG-Leitung zuruecksetzt.
         *
         * WICHTIG: Nur loeschen, wenn eine Disk eingelegt ist!
         * Wenn keine Disk eingelegt ist, bleibt DSKCHG aktiv.
         */
        clearDiskChangedOnSeek();

        lastSt0 = 0x20 | drive | (head << 2);
        raiseIRQ();
    }

    // ================================================================
    //  Disk Changed Flag Management
    // ================================================================

    /**
     * Loescht das diskChanged-Flag nach einem erfolgreichen Seek.
     *
     * <p>Auf echter Hardware wird das DSKCHG-Signal durch einen Step-Puls des Kopfes
     * zurueckgesetzt. Das bedeutet:
     *
     * <p>1. DOS liest DIR (0x3F7) -> Bit 7 gesetzt 2. DOS fuehrt einen Seek durch (typisch: Seek to
     * Cyl 1, then Seek to Cyl 0) 3. DOS liest DIR erneut -> Bit 7 jetzt 0 4. DOS weiss: neue Disk
     * eingelegt, Cache verwerfen
     *
     * <p>Wenn NACH dem Seek das Bit immer noch gesetzt waere, bedeutet das: keine Disk eingelegt
     * (oder Laufwerk offen).
     */
    private void clearDiskChangedOnSeek() {
        if (hasDisk()) {
            if (DEBUG && diskChanged) {
                System.out.printf(
                        "[FDC] Clearing diskChanged flag (seek to cyl %d)%n", currentCylinder);
            }
            diskChanged = false;
        }
        /*
         * Wenn kein Medium eingelegt ist, bleibt diskChanged == true.
         * Das ist korrekt: kein Medium -> DSKCHG bleibt aktiv.
         */
    }

    // ================================================================
    //  Read / Write Data
    // ================================================================

    private void executeReadData(boolean isWrite, boolean readTrack, boolean multiTrack) {
        setDriveActive(true);
        int drive = params[0] & 0x03;
        int selectedHead = (params[0] >>> 2) & 0x01;
        int cylinder = params[1] & 0xFF;
        int idHead = params[2] & 0x01;
        int head = idHead;

        if (head >= diskHeads) {
            head = selectedHead;
        }

        int sector = params[3] & 0xFF;
        int sizeCode = params[4] & 0xFF;
        int eot = params[5] & 0xFF;
        int dtl = params[7] & 0xFF;

        int sectorSize;
        if (sizeCode == 0) {
            sectorSize = dtl > 0 ? dtl : 128;
        } else {
            sectorSize = 128 << Math.min(sizeCode, 7);
        }

        if (sectorSize <= 0) {
            sectorSize = diskBytesPerSector > 0 ? diskBytesPerSector : 512;
        }

        int spt = Math.max(1, diskSectorsPerTrack);
        int heads = Math.max(1, diskHeads);

        if (eot <= 0 || eot > spt) {
            eot = spt;
        }

        int trackEnd = readTrack ? spt : eot;
        int requestedSectors = trackEnd - sector + 1;

        if (requestedSectors < 1) {
            requestedSectors = 1;
        }

        // A multi-track command continues on the other head. DOS relies on
        // this for DMA reads that cross the head boundary, notably FAT reads.
        if (multiTrack && heads > 1) {
            requestedSectors += trackEnd;
        }

        int lba = ((cylinder * heads) + head) * spt + (sector - 1);
        int offset = lba * sectorSize;
        int requestedBytes = requestedSectors * sectorSize;

        if (DEBUG) {
            System.out.printf(
                    "[FDC] %s%s drv=%d C=%d H=%d S=%d-%d N=%d "
                            + "spt=%d heads=%d LBA=%d off=%d reqBytes=%d%n",
                    isWrite ? "WR" : "RD",
                    multiTrack ? "/MT" : "",
                    drive,
                    cylinder,
                    head,
                    sector,
                    eot,
                    sizeCode,
                    spt,
                    heads,
                    lba,
                    offset,
                    requestedBytes);
        }

        boolean ok =
                hasDisk()
                        && sector >= 1
                        && sector <= spt
                        && head >= 0
                        && head < heads
                        && cylinder >= 0
                        && offset >= 0
                        && offset + sectorSize <= disk.length;

        int transferred = 0;

        if (ok && dma != null) {
            int availableBytes = Math.max(0, disk.length - offset);
            int wantedBytes = Math.min(requestedBytes, availableBytes);

            if (isWrite) {
                transferred = dma.transferFromMemory(2, disk, offset, wantedBytes);
            } else {
                transferred = dma.transferToMemory(2, disk, offset, wantedBytes);
            }

            if (DEBUG) {
                System.out.printf("[FDC] DMA wanted=%d transferred=%d%n", wantedBytes, transferred);
            }
        }

        if (ok && transferred > 0) {
            int sectorsTransferred = (transferred + sectorSize - 1) / sectorSize;

            if (sectorsTransferred < 1) {
                sectorsTransferred = 1;
            }

            if (sectorsTransferred > requestedSectors) {
                sectorsTransferred = requestedSectors;
            }

            int[] next =
                    advanceChs(cylinder, head, sector, sectorsTransferred, trackEnd, multiTrack);
            int endCylinder = next[0];
            int endHead = next[1];
            int endSector = next[2];

            currentCylinder = endCylinder;
            currentHead = endHead;
            updateDrivePosition(drive, currentCylinder, currentHead);

            int st0 = drive | (endHead << 2);
            int st1 = 0x00;
            int st2 = 0x00;

            lastSt0 = st0;

            if (DEBUG) {
                System.out.printf(
                        "[FDC] OK sectorsTransferred=%d -> result C=%d H=%d R=%d%n",
                        sectorsTransferred, endCylinder, endHead, endSector);
            }

            setResult(
                    st0,
                    st1,
                    st2,
                    endCylinder & 0xFF,
                    endHead & 0xFF,
                    endSector & 0xFF,
                    sizeCode & 0xFF);
        } else {
            currentCylinder = cylinder;
            currentHead = head;

            // Kein Medium muss als "not ready" enden, nicht als "no data".
            // Sonst interpretieren DOS/Windows das Laufwerk als bereit und melden
            // nur "Datei/Sektor nicht gefunden" statt den Benutzer zum Einlegen
            // bzw. Aendern des Quellpfads aufzufordern.
            int st0 = 0x40 | drive | (selectedHead << 2);
            int st1 = 0x04;
            int st2 = 0x00;
            if (!hasDisk()) {
                st0 |= 0x08; // ST0.NR = Not Ready
                st1 = 0x00;
            }

            lastSt0 = st0;

            if (DEBUG) {
                System.out.printf(
                        "[FDC] FAILED disk=%s C=%d H=%d S=%d "
                                + "off=%d diskLen=%d transferred=%d%n",
                        disk == null ? "null" : "ok",
                        cylinder,
                        head,
                        sector,
                        offset,
                        disk == null ? 0 : disk.length,
                        transferred);
            }

            setResult(st0, st1, st2, cylinder & 0xFF, head & 0xFF, sector & 0xFF, sizeCode & 0xFF);
        }

        raiseIRQ();
        setDriveActive(false);
    }

    private void raiseIRQ() {
        if ((dor & 0x08) != 0) {
            pic.pulseIRQ(6);
        }
    }

    private void setDriveActive(boolean active) {
        int unit = dor & 0x03;
        if (unit >= 0 && unit < activityDrives.length && activityDrives[unit] != null) {
            activityDrives[unit].setActive(active || isMotorOn(unit));
        }
    }

    private void updateDrivePosition(int unit, int cylinder, int head) {
        if (unit >= 0 && unit < activityDrives.length && activityDrives[unit] != null) {
            activityDrives[unit].setCylinder(cylinder);
            activityDrives[unit].setHead(head);
        }
    }

    private boolean isMotorOn(int unit) {
        return unit >= 0 && unit < 4 && (dor & (0x10 << unit)) != 0;
    }

    private void updateDriveActivityFromDor() {
        for (int i = 0; i < activityDrives.length; i++) {
            if (activityDrives[i] != null) {
                activityDrives[i].setActive(isMotorOn(i));
            }
        }
    }

    private void updateMotorSound(int oldDor, int newDor) {
        boolean oldMotor = (oldDor & 0xF0) != 0;
        boolean newMotor = (newDor & 0xF0) != 0;
        if (!oldMotor && newMotor) {
            Samples.MOTOR.loop2();
        } else if (oldMotor && !newMotor) {
            Samples.MOTOR.stop();
        }
    }

    // ================================================================
    //  CHS Advance Helper
    // ================================================================

    private int[] advanceChs(
            int cylinder, int head, int sector, int sectors, int endOfTrack, boolean multiTrack) {
        int c = cylinder;
        int h = head;
        int s = sector;

        int eot = Math.max(1, endOfTrack);
        int heads = Math.max(1, diskHeads);

        for (int i = 0; i < sectors; i++) {
            s++;

            if (s > eot) {
                s = 1;
                if (multiTrack && heads > 1 && h == 0) {
                    h = 1;
                } else {
                    h = 0;
                    c++;
                }
            }
        }

        return new int[] {c, h, s};
    }

    // ================================================================
    //  Result Helper
    // ================================================================

    private void setResult(int... values) {
        resultRead = 0;
        resultCount = Math.min(values.length, result.length);

        for (int i = 0; i < resultCount; i++) {
            result[i] = values[i] & 0xFF;
        }

        inResultPhase = resultCount > 0;
    }

    // ================================================================
    //  Geometry Detection
    // ================================================================

    private void detectGeometryFromImage() {
        diskBytesPerSector = 512;
        diskSectorsPerTrack = sectorsPerTrackBySize();
        diskHeads = 2;

        if (disk == null || disk.length < 512) {
            return;
        }

        int bps = le16(11);
        int spt = le16(24);
        int heads = le16(26);

        if (isPowerOfTwo(bps) && bps >= 128 && bps <= 4096) {
            diskBytesPerSector = bps;
        }

        if (spt >= 1 && spt <= 63) {
            diskSectorsPerTrack = spt;
        }

        if (heads >= 1 && heads <= 2) {
            diskHeads = heads;
        }
    }

    private int sectorsPerTrackBySize() {
        if (disk == null) {
            return 18;
        }

        int len = disk.length;

        if (len == 163840) return 8;
        if (len == 184320) return 9;
        if (len == 327680) return 8;
        if (len == 368640) return 9;
        if (len == 737280) return 9;
        if (len == 1228800) return 15;
        if (len == 1474560) return 18;
        if (len == 1720320) return 21;
        if (len == 2949120) return 36;

        if (len <= 737280) return 9;
        if (len <= 1228800) return 15;

        return 18;
    }

    private int le16(int offset) {
        if (disk == null || offset < 0 || offset + 1 >= disk.length) {
            return 0;
        }

        return (disk[offset] & 0xFF) | ((disk[offset + 1] & 0xFF) << 8);
    }

    private boolean isPowerOfTwo(int value) {
        return value > 0 && (value & (value - 1)) == 0;
    }
}
