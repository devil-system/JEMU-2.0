/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the IIGS Disk II Drive hardware component for Apple IIGS.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iigs;

import jemu.core.device.storage.floppy.*;

/**
 * Drive-Adapter für den IIGSDiskII Controller.
 *
 * <p>Diese Klasse erweitert die standard Drive-Klasse und delegiert die eigentliche Disk-Steuerung
 * an den IIGSDiskII Controller.
 *
 * <p>Besonderheit: Apple II Disk II arbeitet nicht wie ein FDC mit Sektoren, sondern liest/schreibt
 * einen kontinuierlichen Nibble-Stream. Die Sector-Methoden sind hier hauptsächlich für
 * Kompatibilität mit dem jemu-Framework implementiert.
 */
public class IIGSDiskIIDrive extends Drive {

    protected IIGSDiskII controller;
    protected int driveNumber;
    protected IIGSDiscImage currentImage;

    /**
     * Konstruktor.
     *
     * @param controller Der Disk II Controller
     * @param driveNumber Laufwerksnummer (0 oder 1)
     */
    public IIGSDiskIIDrive(IIGSDiskII controller, int driveNumber) {
        super(1); // Single-sided für 5.25" Disks
        this.controller = controller;
        this.driveNumber = driveNumber;
        this.name = "Apple II Disk II Drive " + (driveNumber + 1);
    }

    /**
     * Setzt ein Disc-Image in das Laufwerk.
     *
     * @param heads HEAD_0, HEAD_1 oder BOTH_HEADS
     * @param value Das DiscImage (sollte IIGSDiscImage sein)
     */
    @Override
    public void setDisc(int heads, DiscImage value) {
        // Für Apple II nur Head 0 relevant
        if ((heads & HEAD_0) != 0) {
            if (value instanceof IIGSDiscImage) {
                currentImage = (IIGSDiscImage) value;
                try {
                    controller.loadDiskData(
                            driveNumber, currentImage.getName(), currentImage.getRawData());
                } catch (Exception e) {
                    System.err.println("Error loading disc: " + e.getMessage());
                    currentImage = null;
                }
            } else if (value == null) {
                // Eject
                controller.ejectDisk(driveNumber);
                currentImage = null;
            } else {
                System.err.println(
                        "IIGSDiskIIDrive requires IIGSDiscImage, got: "
                                + value.getClass().getName());
            }
            discs[0] = value;
        }
    }

    /** Holt das aktuelle Disc-Image. */
    @Override
    public DiscImage getDisc(int headFlag) {
        if ((headFlag & HEAD_0) != 0) {
            return currentImage;
        }
        return null;
    }

    /** Prüft ob das Laufwerk bereit ist (Disk eingelegt). */
    @Override
    public boolean isReady() {
        return controller.isDiskLoaded(driveNumber);
    }

    /** Prüft ob das Laufwerk aktiv ist (Motor läuft). */
    @Override
    public boolean isActive() {
        return super.isActive();
    }

    /** Prüft ob die Disk schreibgeschützt ist. */
    @Override
    public boolean isWriteProtected() {
        if (!controller.isDiskLoaded(driveNumber)) {
            return true;
        }
        return controller.isWriteProtected(driveNumber);
    }

    /** Setzt den Schreibschutz. */
    @Override
    public void setWriteProtected(boolean value) {
        controller.setWriteProtected(driveNumber, value);
        this.writeProtected = value;
    }

    /**
     * Setzt die aktuelle Spur.
     *
     * <p>Hinweis: Der Disk II Controller verwendet Half-Tracks intern, hier wird auf ganze Spuren
     * gemappt.
     */
    @Override
    public void setCylinder(int value) {
        // Apple II 5.25" hat 35 Tracks (0-34)
        cylinder = Math.max(0, Math.min(value, 34));
        // Der eigentliche Track-Wechsel geschieht über die Phase-Switches
        // des Controllers, nicht direkt hier
    }

    /** Holt die aktuelle Spur. */
    @Override
    public int getCylinder() {
        // Aktuelle Position vom Controller holen
        float track = controller.getCurrentTrack(driveNumber);
        return (int) track;
    }

    /**
     * Bewegt den Kopf um eine Spur.
     *
     * @param dir -1 für nach innen, +1 für nach außen
     * @return true wenn Track 0 erreicht
     */
    @Override
    public boolean step(int dir) {
        // Der Disk II Controller steuert das selbst über Phasen
        // Diese Methode ist hauptsächlich für Kompatibilität
        int currentTrack = getCylinder();
        currentTrack += dir;
        if (currentTrack < 0) {
            currentTrack = 0;
        }
        if (currentTrack > 34) {
            currentTrack = 34;
        }
        cylinder = currentTrack;
        return currentTrack == 0;
    }

    // ==================== Sector Access (für Kompatibilität) ====================

    /** Holt die Anzahl der Sektoren auf der aktuellen Spur. */
    @Override
    public int getSectorCount() {
        if (!isReady()) {
            return 0;
        }
        // Apple II 5.25" Disks haben 16 Sektoren pro Track
        return 16;
    }

    /**
     * Holt die nächste Sektor-ID.
     *
     * <p>Hinweis: Apple II Disk II hat keine Hardware-Sektor-Suche, die Software sucht Sektoren im
     * Nibble-Stream.
     */
    @Override
    public int[] getNextSectorID() {
        if (!isReady()) {
            return null;
        }
        int count = getSectorCount();
        if (count == 0) {
            return null;
        }
        sector = (sector + 1) % count;
        // Format: {cylinder, head, sector, size_code}
        // Size code 1 = 256 bytes
        return new int[] {getCylinder(), 0, sector, 1};
    }

    /**
     * Liest einen Sektor.
     *
     * <p>Hinweis: Dies verwendet die Sektor-Level-Lesefunktion, nicht die Nibble-basierte
     * Hardware-Emulation.
     */
    @Override
    public byte[] getSector(int c, int h, int r, int n) {
        if (currentImage == null) {
            return null;
        }
        return currentImage.readSector(c, h, c, h, r, n);
    }

    /** Schreibt einen Sektor. */
    @Override
    public void writeSector(int c, int h, int r, int n, byte[] data) {
        if (currentImage != null && !isWriteProtected()) {
            currentImage.writeSector(c, h, c, h, r, n, data);
        }
    }

    // ==================== Zusätzliche Apple II spezifische Methoden ====================

    /** Holt die aktuelle Track-Position als Float (für Half-Tracks). */
    public float getCurrentTrackFloat() {
        return controller.getCurrentTrack(driveNumber);
    }

    /** Holt den Dateinamen der eingelegten Disk. */
    public String getDiskFilename() {
        return controller.getDiskFilename(driveNumber);
    }

    /** Wirft die Disk aus. */
    public void eject() {
        controller.ejectDisk(driveNumber);
        currentImage = null;
        discs[0] = null;
    }

    /** Speichert die Disk (falls modifiziert). */
    public void save() throws Exception {
        controller.saveDisk(driveNumber);
    }

    /**
     * Lädt eine Disk-Datei direkt.
     *
     * @param filename Pfad zur Disk-Datei
     */
    public void loadDisk(String filename) throws Exception {
        controller.loadDisk(driveNumber, filename);
        // Erstelle ein DiscImage-Objekt für Kompatibilität
        currentImage = IIGSDiscImage.load(filename);
        discs[0] = currentImage;
    }

    /** Gibt den zugehörigen Controller zurück. */
    public IIGSDiskII getController() {
        return controller;
    }

    /** Gibt die Laufwerksnummer zurück. */
    public int getDriveNumber() {
        return driveNumber;
    }
}
