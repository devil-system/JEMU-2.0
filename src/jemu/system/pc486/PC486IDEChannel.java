/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      One ATA/ATAPI channel with independent master and slave devices.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.io.File;
import java.io.IOException;
import jemu.core.device.Device;
import jemu.core.device.storage.floppy.Drive;

/**
 * One ATA/ATAPI channel with independent master and slave devices.
 *
 * <p>Each slot can hold either a PC486IDE (ATA hard disk) or a PC486CDRom (ATAPI CD-ROM). The
 * channel forwards port I/O to the currently selected device. A slot's device type is determined by
 * what is attached to it.
 *
 * <p>ATAPI-Erkennung: Wenn ein CD-ROM angeschlossen ist, liefert der Slot bei IDENTIFY DEVICE
 * (0xEC) ABRT + die ATAPI-Signatur (Cyl = 0xEB14). Treiber wie OAKCDROM.SYS und Linux erkennen das
 * und senden dann IDENTIFY PACKET DEVICE (0xA1) und PACKET (0xA0) Befehle.
 */
final class PC486IDEChannel extends Device implements PC486IDE.IRQSink, PC486CDRom.IRQSink {

    static final int MASTER = 0;
    static final int SLAVE = 1;

    private final PC486PIC pic;
    private final int commandBase;
    private final int controlPort;
    private final int irq;

    /** ATA hard disk devices (one per slot). Null if slot has CD-ROM. */
    private final PC486IDE[] ideDevices = new PC486IDE[2];

    /** ATAPI CD-ROM devices (one per slot). Null if slot has HDD. */
    private final PC486CDRom[] cdromDevices = new PC486CDRom[2];

    /** Which type occupies each slot: false = HDD (default), true = CDROM */
    private final boolean[] isCdrom = new boolean[2];

    private int selected;
    private PC486CMOS cmos;
    private int cmosDriveBase = -1;

    PC486IDEChannel(PC486PIC pic, String name, int commandBase, int controlPort, int irq) {
        super(name);
        this.pic = pic;
        this.commandBase = commandBase & 0xffff;
        this.controlPort = controlPort & 0xffff;
        this.irq = irq;

        // Default: both slots are HDD
        for (int i = 0; i < 2; i++) {
            ideDevices[i] = new PC486IDE(i);
            ideDevices[i].setIRQSink(this);
            cdromDevices[i] = null;
            isCdrom[i] = false;
        }
    }

    // ── Slot Configuration ──────────────────────────────────────────────

    /** Konfiguriert einen Slot als ATAPI CD-ROM. Muss vor dem ersten Zugriff aufgerufen werden. */
    void configureCdrom(int slot) {
        slot &= 1;
        if (!isCdrom[slot]) {
            // HDD entfernen, CD-ROM erstellen
            ideDevices[slot] = null;
            PC486CDRom cdrom = new PC486CDRom(slot);
            cdrom.setIRQSink(this);
            cdromDevices[slot] = cdrom;
            isCdrom[slot] = true;
        }
    }

    /** Konfiguriert einen Slot als ATA Hard Disk (Standard). */
    void configureHdd(int slot) {
        slot &= 1;
        if (isCdrom[slot]) {
            // CD-ROM entfernen, HDD erstellen
            if (cdromDevices[slot] != null) {
                cdromDevices[slot].closeImage();
            }
            cdromDevices[slot] = null;
            PC486IDE ide = new PC486IDE(slot);
            ide.setIRQSink(this);
            ideDevices[slot] = ide;
            isCdrom[slot] = false;
            attachCmos(slot);
        }
    }

    boolean isCdromSlot(int slot) {
        return isCdrom[slot & 1];
    }

    PC486CDRom getCdrom(int slot) {
        return cdromDevices[slot & 1];
    }

    // ── CMOS / Activity ─────────────────────────────────────────────────

    void setMasterCmos(PC486CMOS cmos) {
        setCmos(cmos, 0);
    }

    void setCmos(PC486CMOS cmos, int firstDriveIndex) {
        this.cmos = cmos;
        this.cmosDriveBase = firstDriveIndex;
        for (int slot = 0; slot < 2; slot++) {
            attachCmos(slot);
        }
    }

    private void attachCmos(int slot) {
        if (cmos == null || cmosDriveBase < 0 || isCdrom[slot] || ideDevices[slot] == null) {
            return;
        }
        int drive = cmosDriveBase + slot;
        if (drive < 0 || drive > 1) {
            return;
        }
        ideDevices[slot].setCmos(cmos, drive);
    }

    void setActivityDrive(int slot, Drive drive) {
        slot &= 1;
        if (isCdrom[slot]) {
            if (cdromDevices[slot] != null) {
                cdromDevices[slot].setActivityDrive(drive);
            }
        } else {
            if (ideDevices[slot] != null) {
                ideDevices[slot].setActivityDrive(drive);
            }
        }
    }

    // ── HDD Image Management ────────────────────────────────────────────

    void afterStateRestore(Drive masterDrive, Drive slaveDrive, PC486CMOS cmos) {
        selected &= 1;
        for (int slot = 0; slot < 2; slot++) {
            Drive drive = slot == MASTER ? masterDrive : slaveDrive;
            if (isCdrom[slot]) {
                if (cdromDevices[slot] == null) {
                    cdromDevices[slot] = new PC486CDRom(slot);
                }
                cdromDevices[slot].setIRQSink(this);
                cdromDevices[slot].setActivityDrive(drive);
                ideDevices[slot] = null;
            } else {
                if (ideDevices[slot] == null) {
                    ideDevices[slot] = new PC486IDE(slot);
                }
                ideDevices[slot].setIRQSink(this);
                ideDevices[slot].setActivityDrive(drive);
                attachCmos(slot);
                ideDevices[slot].afterStateRestore();
                cdromDevices[slot] = null;
            }
        }
    }

    void loadImage(int slot, byte[] data, String name) {
        slot &= 1;
        if (isCdrom[slot]) return; // Nicht fuer CD-ROM
        if (ideDevices[slot] != null) {
            ideDevices[slot].loadImage(data, name);
        }
    }

    void loadImage(int slot, File file, String name) {
        slot &= 1;
        if (isCdrom[slot]) return;
        if (ideDevices[slot] != null) {
            ideDevices[slot].loadImage(file, name);
        }
    }

    void closeImage(int slot) {
        slot &= 1;
        if (isCdrom[slot]) {
            if (cdromDevices[slot] != null) {
                cdromDevices[slot].closeImage();
            }
        } else {
            if (ideDevices[slot] != null) {
                ideDevices[slot].closeImage();
            }
        }
    }

    void closeImages() {
        for (int i = 0; i < 2; i++) {
            closeImage(i);
        }
    }

    void flushImages() {
        for (int i = 0; i < 2; i++) {
            if (!isCdrom[i] && ideDevices[i] != null) {
                ideDevices[i].flushImage();
            }
        }
    }

    boolean hasImage(int slot) {
        slot &= 1;
        if (isCdrom[slot]) {
            return cdromDevices[slot] != null && cdromDevices[slot].hasImage();
        }
        return ideDevices[slot] != null && ideDevices[slot].hasImage();
    }

    boolean hasHardDiskImage(int slot) {
        slot &= 1;
        return !isCdrom[slot] && ideDevices[slot] != null && ideDevices[slot].hasImage();
    }

    boolean readHardDiskSectors(
            int slot, long lba, int count, byte[] destination, int destinationOffset) {
        slot &= 1;
        return !isCdrom[slot]
                && ideDevices[slot] != null
                && ideDevices[slot].readSectorsRaw(lba, count, destination, destinationOffset);
    }

    boolean writeHardDiskSectors(int slot, long lba, int count, byte[] source, int sourceOffset) {
        slot &= 1;
        return !isCdrom[slot]
                && ideDevices[slot] != null
                && ideDevices[slot].writeSectorsRaw(lba, count, source, sourceOffset);
    }

    int getHardDiskSectorCount(int slot) {
        slot &= 1;
        return !isCdrom[slot] && ideDevices[slot] != null
                ? ideDevices[slot].getTotalLbaSectors()
                : 0;
    }

    boolean getHardDiskGeometry(int slot, int[] values) {
        slot &= 1;
        if (isCdrom[slot] || ideDevices[slot] == null || !ideDevices[slot].hasImage()) {
            return false;
        }
        ideDevices[slot].getInt13Geometry(values);
        return true;
    }

    String getImageName(int slot) {
        slot &= 1;
        if (isCdrom[slot]) {
            return cdromDevices[slot] != null ? cdromDevices[slot].getImageName() : null;
        }
        return ideDevices[slot] != null ? ideDevices[slot].getImageName() : null;
    }

    // ── CD-ROM Image Management ─────────────────────────────────────────

    void loadCdromIso(int slot, File file, String name) throws IOException {
        slot &= 1;
        if (!isCdrom[slot] || cdromDevices[slot] == null) return;
        cdromDevices[slot].loadIso(file, name);
    }

    void loadCdromCue(int slot, File cueFile, String name) throws IOException {
        slot &= 1;
        if (!isCdrom[slot] || cdromDevices[slot] == null) return;
        cdromDevices[slot].loadCue(cueFile, name);
    }

    // ── Port Handling ───────────────────────────────────────────────────

    boolean handlesPort(int port) {
        int p = port & 0xffff;
        return (p >= commandBase && p <= commandBase + 7) || p == controlPort;
    }

    boolean isDataPort(int port) {
        return (port & 0xffff) == commandBase;
    }

    @Override
    public void reset() {
        selected = MASTER;
        for (int i = 0; i < 2; i++) {
            if (isCdrom[i]) {
                if (cdromDevices[i] != null) cdromDevices[i].reset();
            } else {
                if (ideDevices[i] != null) ideDevices[i].reset();
            }
        }
        updateIRQLine();
    }

    @Override
    public void cycle() {
        advanceCycles(1);
    }

    void advanceCycles(int cycles) {
        if (cycles <= 0) return;
        for (int i = 0; i < 2; i++) {
            if (isCdrom[i]) {
                if (cdromDevices[i] != null) {
                    // ATAPI currently has no cycle-driven command delay.
                    cdromDevices[i].cycle();
                }
            } else if (ideDevices[i] != null) {
                ideDevices[i].advanceCycles(cycles);
            }
        }
    }

    @Override
    public int readPort(int port) {
        int canonical = canonicalPort(port);
        if (canonical < 0) return 0xff;
        return selectedReadPort(canonical);
    }

    @Override
    public void writePort(int port, int value) {
        int canonical = canonicalPort(port);
        if (canonical < 0) return;

        if (canonical == 0x1f6) {
            // Drive/Head Register: wird an BEIDE Devices weitergeleitet
            for (int i = 0; i < 2; i++) {
                if (isCdrom[i]) {
                    if (cdromDevices[i] != null) cdromDevices[i].writePort(canonical, value);
                } else {
                    if (ideDevices[i] != null) ideDevices[i].writePort(canonical, value);
                }
            }
            selected = (value >>> 4) & 1;
            return;
        }

        if (canonical == 0x3f6) {
            // Device Control: an BEIDE
            for (int i = 0; i < 2; i++) {
                if (isCdrom[i]) {
                    if (cdromDevices[i] != null) cdromDevices[i].writePort(canonical, value);
                } else {
                    if (ideDevices[i] != null) ideDevices[i].writePort(canonical, value);
                }
            }
            return;
        }

        if (canonical >= 0x1f1 && canonical <= 0x1f5) {
            // Task-File-Register werden auf einem ATA-Kanal geteilt
            // (PCem/86Box-Verhalten). Dadurch funktionieren BIOS-/DOS-Pfade,
            // die Teile des Task-Files VOR der Drive-Select-Umschaltung
            // programmieren: das neu selektierte Geraet hat dann bereits
            // die korrekten CHS/LBA-Werte.
            //
            // Wichtig: ATAPI-Geraete werden ebenfalls angeschrieben, weil
            // sie CylinderLow/CylinderHigh als Byte-Count fuer PACKET-
            // Kommandos interpretieren. Wenn das BIOS vor einem PACKET-
            // Kommando die Byte-Count-Register programmiert, muss der
            // CD-ROM diese Werte sehen, sonst scheitern alle ATAPI-
            // Datenuebertagungen (falsche Erwartung der Transferlaenge).
            for (int i = 0; i < 2; i++) {
                if (isCdrom[i]) {
                    if (cdromDevices[i] != null) cdromDevices[i].writePort(canonical, value);
                } else {
                    if (ideDevices[i] != null) ideDevices[i].writePort(canonical, value);
                }
            }
            return;
        }

        selectedWritePort(canonical, value);
    }

    @Override
    public int readPortWord(int port) {
        if (isDataPort(port)) {
            return selectedReadPortWord(0x1f0);
        }
        return super.readPortWord(port);
    }

    @Override
    public void writePortWord(int port, int value) {
        if (isDataPort(port)) {
            selectedWritePortWord(0x1f0, value);
            return;
        }
        super.writePortWord(port, value);
    }

    @Override
    public int readPortDword(int port) {
        if (isDataPort(port)) {
            return selectedReadPortDword(0x1f0);
        }
        return super.readPortDword(port);
    }

    @Override
    public void writePortDword(int port, int value) {
        if (isDataPort(port)) {
            selectedWritePortDword(0x1f0, value);
            return;
        }
        super.writePortDword(port, value);
    }

    // ── IRQ Callbacks ───────────────────────────────────────────────────

    @Override
    public void irqStateChanged() {
        updateIRQLine();
    }

    private void updateIRQLine() {
        boolean asserted = false;
        for (int i = 0; i < 2; i++) {
            if (isCdrom[i]) {
                if (cdromDevices[i] != null && cdromDevices[i].isIRQAsserted()) {
                    asserted = true;
                }
            } else {
                if (ideDevices[i] != null && ideDevices[i].isIRQAsserted()) {
                    asserted = true;
                }
            }
        }

        if (asserted) {
            pic.requestIRQ(irq);
        } else {
            // IDE IRQ14/15 are edge-triggered on the AT bus. Dropping the
            // device line must not erase an edge already latched in the 8259
            // IRR; the CPU/PIC acknowledge path consumes that request.
            pic.clearIRQ(irq);
        }
    }

    // ── Selected Device Forwarding ──────────────────────────────────────

    private int selectedReadPort(int canonical) {
        if (isCdrom[selected]) {
            return cdromDevices[selected] != null
                    ? cdromDevices[selected].readPort(canonical)
                    : 0xFF;
        }
        return ideDevices[selected] != null ? ideDevices[selected].readPort(canonical) : 0xFF;
    }

    private void selectedWritePort(int canonical, int value) {
        if (isCdrom[selected]) {
            if (cdromDevices[selected] != null) cdromDevices[selected].writePort(canonical, value);
        } else {
            if (ideDevices[selected] != null) ideDevices[selected].writePort(canonical, value);
        }
    }

    private int selectedReadPortWord(int canonical) {
        if (isCdrom[selected]) {
            return cdromDevices[selected] != null
                    ? cdromDevices[selected].readPortWord(canonical)
                    : 0xFFFF;
        }
        return ideDevices[selected] != null ? ideDevices[selected].readPortWord(canonical) : 0xFFFF;
    }

    private void selectedWritePortWord(int canonical, int value) {
        if (isCdrom[selected]) {
            if (cdromDevices[selected] != null)
                cdromDevices[selected].writePortWord(canonical, value);
        } else {
            if (ideDevices[selected] != null) ideDevices[selected].writePortWord(canonical, value);
        }
    }

    private int selectedReadPortDword(int canonical) {
        if (isCdrom[selected]) {
            return cdromDevices[selected] != null
                    ? cdromDevices[selected].readPortDword(canonical)
                    : 0xFFFFFFFF;
        }
        return ideDevices[selected] != null
                ? ideDevices[selected].readPortDword(canonical)
                : 0xFFFFFFFF;
    }

    private void selectedWritePortDword(int canonical, int value) {
        if (isCdrom[selected]) {
            if (cdromDevices[selected] != null)
                cdromDevices[selected].writePortDword(canonical, value);
        } else {
            if (ideDevices[selected] != null) ideDevices[selected].writePortDword(canonical, value);
        }
    }

    // ── Helper ──────────────────────────────────────────────────────────

    private int canonicalPort(int port) {
        int p = port & 0xffff;
        if (p == controlPort) return 0x3f6;
        if (p >= commandBase && p <= commandBase + 7) return 0x1f0 + (p - commandBase);
        return -1;
    }
}
