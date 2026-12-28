/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Models a floppy drive and mounted disk media for Amiga 1200.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a1200;

import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.storage.floppy.Samples;

final class AmigaFloppyDrive extends Drive {

    private static final boolean DEBUG = Boolean.getBoolean("jemu.amiga500.floppyTrace");

    // Every instantiated object represents a physically configured DD drive.
    private static final int DRIVE_ID_PRESENT = 0x00000000;

    /**
     * Anzahl tick()-Aufrufe nach dem letzten Step, bevor der Seek als beendet gilt und der
     * Loop-Sound gestoppt wird. Bei ~709 kHz CIA-Takt entsprechen 3000 Ticks ca. 4 ms, was etwa der
     * minimalen Step-Rate eines Amiga-Laufwerks entspricht.
     */
    private static final int SEEK_TIMEOUT_TICKS = 500;

    private static final int MOTOR_SPINDOWN_TICKS = Amiga1200.CHIPSET_CLOCK / 2;

    private final int unitNumber;

    // Retained for save-state compatibility; media history must not affect
    // whether the physical drive itself is reported as present.
    private boolean everHadDisk = false;
    private ADFImage disk;
    private int side;
    private boolean latchedMotorOn;
    private boolean selected;
    private boolean directionOut;
    private int lastStep = 1;
    private String currentDiskPath = "";
    private byte[] trackBytes = new byte[0];
    private int byteIndex;
    private int previousByte;
    private int indexTicks;
    private boolean indexPulsePending;
    private int diskChangeClearDelayTicks;
    private int motorSpinDownTicks;

    private long selectTransitions;
    private long motorTransitions;
    private long stepPulses;

    private int motorDelay;
    private boolean trackDirty = false;
    private boolean imageDirty = false;

    // Drive-ID State
    private int idShiftCounter;
    private boolean idActive;
    private boolean idBitOut;

    // Seek-Sound State
    private boolean seeking;
    private boolean seekDirectionIn; // true = steigende Cylinder
    private int seekStepCount;
    private int seekTimeoutCounter;

    AmigaFloppyDrive(int unitNumber) {
        super(2);
        this.unitNumber = unitNumber;
        setWriteProtected(false);
    }

    int getUnitNumber() {
        return unitNumber;
    }

    @Override
    public void reset() {
        setCylinder(0);
        setHead(0);
        side = 0;
        latchedMotorOn = false;
        selected = false;
        directionOut = false;
        lastStep = 1;
        byteIndex = 0;
        previousByte = 0;
        indexTicks = 0;
        indexPulsePending = false;
        diskChangeClearDelayTicks = 0;
        selectTransitions = 0;
        motorTransitions = 0;
        stepPulses = 0;
        motorDelay = 0;
        motorSpinDownTicks = 0;

        idShiftCounter = 0;
        idActive = false;
        idBitOut = false;

        seeking = false;
        seekDirectionIn = false;
        seekStepCount = 0;
        seekTimeoutCounter = 0;

        stopAllSeekSounds();
        updateActiveLed();

        if (!hasDisk()) {
            diskChanged = true;
        }

        reloadTrack();
    }

    void insert(ADFImage newDisk) {
        saveDisk();
        this.disk = newDisk;
        this.everHadDisk = true;
        setDisc(BOTH_HEADS, newDisk);
        diskChanged = true;
        diskChangeClearDelayTicks = 0;
        byteIndex = 0;
        previousByte = 0;
        indexPulsePending = false;
        setHead(side);
        reloadTrack();
        this.currentDiskPath = disk.getName();
        imageDirty = false;
        // Host access checks are not the Amiga disk's write-protect notch.
        // A normally inserted ADF remains writable to the emulated machine.
        setWriteProtected(false);
        if (DEBUG) {
            System.out.printf(
                    "[DF%d] Disk inserted: %s cyl=%d side=%d writeProtected=%s%n",
                    unitNumber, getDiskName(), getCylinder(), side, yn(isWriteProtected()));
        }
    }

    void restoreDiskImage(ADFImage restoredDisk, String path) {
        saveDisk();
        boolean restoredDiskChanged = diskChanged;

        this.disk = restoredDisk;
        if (restoredDisk != null) {
            this.everHadDisk = true;
        }
        setDisc(BOTH_HEADS, restoredDisk);
        diskChanged = restoredDiskChanged;

        if (restoredDisk == null) {
            this.currentDiskPath = "";
            imageDirty = false;
            trackBytes = new byte[0];
            byteIndex = 0;
            previousByte = 0;
            indexTicks = 0;
            indexPulsePending = false;
        } else {
            this.currentDiskPath = path == null || path.isEmpty() ? restoredDisk.getName() : path;
            imageDirty = false;
            setWriteProtected(false);
            setHead(side);
            reloadTrack();
        }

        if (DEBUG) {
            System.out.printf(
                    "[DF%d] Disk restored: %s cyl=%d side=%d changed=%s writeProtected=%s%n",
                    unitNumber,
                    getDiskName(),
                    getCylinder(),
                    side,
                    diskChanged,
                    yn(isWriteProtected()));
        }
    }

    void restoreEmbeddedDiskImage(ADFImage restoredDisk, String originalPath) {
        restoreDiskImage(restoredDisk, originalPath);
        if (originalPath == null
                || originalPath.isEmpty()
                || !new java.io.File(originalPath).exists()) {
            // The snapshot remains fully usable without its former host
            // file.  Do not invent a relative save target on dispose.
            currentDiskPath = "";
        }
        // An embedded image without a writable backing file remains writable
        // inside the emulated machine.  Its changes are carried by the next
        // save state instead of being written to an invented relative path.
        if (currentDiskPath.isEmpty() && restoredDisk != null) {
            setWriteProtected(false);
        }
    }

    public String getDiskPath() {
        return currentDiskPath;
    }

    void eject() {
        saveDisk();
        this.disk = null;
        this.currentDiskPath = "";
        setDisc(BOTH_HEADS, null);
        diskChanged = true;
        diskChangeClearDelayTicks = 0;
        trackBytes = new byte[0];
        byteIndex = 0;
        previousByte = 0;
        indexTicks = 0;
        indexPulsePending = false;

        if (DEBUG) {
            System.out.printf(
                    "[DF%d] Disk ejected cyl=%d side=%d%n", unitNumber, getCylinder(), side);
        }
    }

    ADFImage getDisk() {
        return disk;
    }

    String getDiskName() {
        if (disk == null) return "";
        String name = disk.getName();
        if (name == null) return "";
        int sep = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        return sep >= 0 ? name.substring(sep + 1) : name;
    }

    boolean hasDisk() {
        return disk != null && disk.isValid();
    }

    void setSelected(boolean sel) {
        boolean wasSelected = selected;
        selected = sel;

        if (selected != wasSelected) {
            selectTransitions++;
            if (DEBUG) {
                System.out.printf(
                        "[DF%d] SEL %s->%s motor=%s%n",
                        unitNumber,
                        wasSelected ? "LOW" : "HIGH",
                        selected ? "LOW" : "HIGH",
                        latchedMotorOn);
            }
        }

        updateActiveLed();
    }

    void latchMotor(boolean motorOn) {
        boolean oldMotor = latchedMotorOn;
        latchedMotorOn = motorOn;

        if (latchedMotorOn && motorDelay == 0) {
            Samples.MOTOR2.loop2();
            motorDelay = 20000000;
        }
        if (latchedMotorOn) {
            motorSpinDownTicks = 0;
        } else if (oldMotor) {
            motorSpinDownTicks = MOTOR_SPINDOWN_TICKS;
        }

        if (latchedMotorOn != oldMotor) {
            motorTransitions++;
            if (DEBUG) {
                System.out.printf("[DF%d] Motor: %s->%s%n", unitNumber, oldMotor, latchedMotorOn);
            }
        }

        // The ID sequence describes the physical drive, not its medium.
        // All drive objects instantiated by the selected AMIGA/AMIGA2/AMIGA4
        // preset must therefore return the DD-drive ID even while empty.
        // Workbench only creates and polls units which were present at boot.
        if (oldMotor && !latchedMotorOn) {
            idActive = true;
            idShiftCounter = 0;
            int driveId = DRIVE_ID_PRESENT;
            idBitOut = ((driveId >>> 31) & 1) != 0;
            if (DEBUG) {
                System.out.printf("[DF%d] Drive ID started (id=$%08X)%n", unitNumber, driveId);
            }
        } else if (!oldMotor && latchedMotorOn) {
            idActive = false;
            idBitOut = false;
            byteIndex = 0;
            previousByte = 0;
            indexTicks = 0;
            if (DEBUG) {
                System.out.printf("[DF%d] Drive ID ended%n", unitNumber);
            }
        }

        updateActiveLed();
    }

    void clockIdBit() {
        // FIX 6.1 (Folge): clockIdBit muss auch für DF0 funktionieren.
        if (!idActive) {
            return;
        }

        idShiftCounter = (idShiftCounter + 1) & 31;
        int driveId = DRIVE_ID_PRESENT;
        idBitOut = ((driveId >>> (31 - idShiftCounter)) & 1) != 0;

        if (DEBUG) {
            System.out.printf(
                    "[DF%d] Drive ID bit %d = %s%n", unitNumber, idShiftCounter, idBitOut);
        }
    }

    @Override
    public boolean isReady() {
        // FIX 6.1: Drive-ID-Sequenz auch für DF0.
        //
        // Reihenfolge ist wichtig:
        //   1. Wenn ID-Shift aktiv → ID-Bit liefern (egal welches Drive)
        //   2. Sonst wenn Motor an + Disk drin → ready
        //   3. Sonst nicht ready
        //
        // Das alte Verhalten "DF0 ist immer ready wenn motor && disk"
        // hat die ID-Shift-Sequenz für DF0 komplett kaputt gemacht
        // (siehe processSignals FIX 6.1).
        if (idActive) {
            // RDY ist active-low: PRA bit 5 = 0 wenn "ready".
            // ID-Pattern wird über RDY ausgeschoben:
            //   driveID bit = 1 → RDY soll inactive sein → isReady=false
            //   driveID bit = 0 → RDY soll active   sein → isReady=true
            return !idBitOut;
        }

        if (latchedMotorOn) {
            return hasDisk();
        }

        return false;
    }

    void processSignals(boolean newDir, int newSide, int newStep) {
        directionOut = newDir;

        if (newSide != side) {
            side = newSide;
            setHead(side);
            reloadTrack();

            if (DEBUG) {
                System.out.printf("[DF%d] Side -> %d%n", unitNumber, side);
            }
        }

        boolean fallingStepEdge = (lastStep != 0 && newStep == 0);

        if (selected && fallingStepEdge) {

            if (diskChanged && hasDisk()) {
                diskChanged = false;
                if (DEBUG) {
                    System.out.printf("[DF%d] diskChanged CLEARED by step%n", unitNumber);
                }
            }

            stepPulses++;

            int max = disk == null ? ADFImage.MAX_CYLINDERS - 1 : disk.getCylinders() - 1;

            int oldCyl = getCylinder();

            setCylinder(directionOut ? Math.max(0, oldCyl - 1) : Math.min(max, oldCyl + 1));

            int newCyl = getCylinder();

            // Seek-Sound-Logik
            if (newCyl != oldCyl) {
                boolean stepIn = newCyl > oldCyl;
                handleStepSound(stepIn);
            }

            reloadTrack();

            if (DEBUG) {
                System.out.printf(
                        "[DF%d] Step %s: cyl %d->%d changed=%s%n",
                        unitNumber,
                        directionOut ? "OUT" : "IN",
                        oldCyl,
                        getCylinder(),
                        diskChanged);
            }
        }

        lastStep = newStep;
        updateActiveLed();
    }

    /**
     * Seek-Sound State Machine.
     *
     * <p>Beim ersten Step wird der Seek gestartet und der Timeout-Zähler gesetzt. Bei jedem
     * weiteren Step wird der Timeout zurückgesetzt. Wenn der Timeout in tick() abläuft, wird der
     * Seek beendet: - War es nur 1 Step: Einzelklick (TRACK/TRACKBACK) abspielen - Waren es mehrere
     * Steps: Loop (SEEK/SEEKBACK) stoppen
     */
    private void handleStepSound(boolean stepIn) {
        if (!seeking) {
            // Erster Step: Seek beginnt
            seeking = true;
            seekDirectionIn = stepIn;
            seekStepCount = 1;
            seekTimeoutCounter = SEEK_TIMEOUT_TICKS;

            // Noch keinen Sound abspielen — wir wissen noch nicht,
            // ob es ein Einzel-Step oder ein Multi-Seek wird.
            // Der Sound wird beim zweiten Step oder beim Timeout entschieden.

        } else {
            // Weiterer Step während eines laufenden Seeks
            seekStepCount++;
            seekTimeoutCounter = SEEK_TIMEOUT_TICKS;

            // Ab dem 2. Step: Loop-Sound starten (falls noch nicht)
            if (seekStepCount == 2) {
                // Wechsel von "vielleicht Einzel-Step" zu "definitiv Seek"
                if (seekDirectionIn) {
                    //                    Samples.SEEKW.loop2();
                } else {
                    //                    Samples.SEEKBACKW.loop2();
                }
            }

            // Richtungswechsel mitten im Seek?
            if (stepIn != seekDirectionIn) {
                stopAllSeekSounds();
                seekDirectionIn = stepIn;
                if (seekStepCount >= 2) {
                    if (seekDirectionIn) {
                        //                        Samples.SEEKW.loop2();
                    } else {
                        //                        Samples.SEEKBACKW.loop2();
                    }
                }
            }
        }
    }

    /**
     * Wird aufgerufen wenn der Seek-Timeout abläuft. Spielt den passenden Endsound und räumt auf.
     */
    private void finishSeek() {
        if (seekStepCount == 1) {
            // Es war nur ein einzelner Step -> Klick abspielen
            if (seekDirectionIn) {
                Samples.TRACK2UP.play();
            } else {
                Samples.TRACK2DOWN.play();
            }
        } else {
            // Multi-Step Seek -> Loop stoppen
            stopAllSeekSounds();
        }

        seeking = false;
        seekStepCount = 0;
        seekTimeoutCounter = 0;
        updateActiveLed();
    }

    private void stopAllSeekSounds() {
        Samples.SEEKW.stop();
        Samples.SEEKBACKW.stop();
    }

    void trackStepState(int newStep) {
        lastStep = newStep;
    }

    void writeWord(int word) {
        if (!isSpinning() || !selected || trackBytes.length == 0 || isWriteProtected()) {
            return;
        }
        trackBytes[byteIndex++] = (byte) ((word >>> 8) & 0xFF);
        if (byteIndex >= trackBytes.length) {
            wrapTrack();
        }
        trackBytes[byteIndex++] = (byte) (word & 0xFF);
        if (byteIndex >= trackBytes.length) {
            wrapTrack();
        }
        previousByte = (byte) (word & 0xFF);
        trackDirty = true;
        imageDirty = true;
    }

    void flushTrack() {
        if (trackDirty && hasDisk()) {
            disk.decodeTrack(getCylinder(), side, trackBytes);
            trackDirty = false;
        }
    }

    public void saveDisk() {
        if (!hasDisk()
                || !imageDirty
                || isWriteProtected()
                || currentDiskPath == null
                || currentDiskPath.isEmpty()) {
            return;
        }
        flushTrack();
        try {
            disk.save(currentDiskPath);
            imageDirty = false;
            if (DEBUG) {
                System.out.printf("[DF%d] ADF saved: %s%n", unitNumber, currentDiskPath);
            }
        } catch (java.io.IOException ex) {
            System.out.printf("[DF%d] ADF save skipped: %s%n", unitNumber, ex.getMessage());
        }
    }

    int readNextWord(int syncWord, boolean syncEnabled) {
        if (!isSpinning() || !selected || trackBytes.length == 0) {
            return 0xAAAA;
        }

        int first = readNextByte();
        int word = ((previousByte & 0xFF) << 8) | first;

        if (!syncEnabled || word != (syncWord & 0xFFFF)) {
            int second = readNextByte();
            word = (first << 8) | second;
        }
        previousByte = word & 0xFF;

        return word & 0xFFFF;
    }

    private int readNextByte() {
        int value = trackBytes[byteIndex++] & 0xFF;
        if (byteIndex >= trackBytes.length) {
            wrapTrack();
        }

        return value & 0xFFFF;
    }

    void tick() {
        // Motor-Sound Timeout
        if (motorDelay > 0) {
            motorDelay--;
            if (motorDelay < 1) {
                Samples.MOTOR2.stop();
            }
        }

        // Index-Pulse
        if (indexTicks < 512) {
            indexTicks++;
        }

        if (diskChangeClearDelayTicks > 0) {
            diskChangeClearDelayTicks--;
        }

        if (motorSpinDownTicks > 0) {
            motorSpinDownTicks--;
            if (motorSpinDownTicks == 0) {
                updateActiveLed();
            }
        }

        // Seek-Timeout: wenn kein weiterer Step kommt, Seek beenden
        if (seeking && seekTimeoutCounter > 0) {
            seekTimeoutCounter--;
            if (seekTimeoutCounter == 0) {
                finishSeek();
            }
        }
    }

    @Override
    public int getCylinder() {
        return super.getCylinder();
    }

    int getSide() {
        return side;
    }

    boolean isMotorOn() {
        return latchedMotorOn;
    }

    boolean isSpinning() {
        return latchedMotorOn || motorSpinDownTicks > 0;
    }

    private void updateActiveLed() {
        setActive(latchedMotorOn || motorSpinDownTicks > 0 || seeking);
    }

    boolean isSelected() {
        return selected;
    }

    boolean isTrack0() {
        return getCylinder() == 0;
    }

    boolean isChanged() {
        return !hasDisk() || diskChanged;
    }

    boolean isIndexPulse() {
        return indexTicks < 24;
    }

    /** Returns one pending active-low INDEX edge and consumes its latch. */
    boolean consumeIndexPulse() {
        boolean pending = indexPulsePending;
        indexPulsePending = false;
        return pending;
    }

    private void wrapTrack() {
        byteIndex = 0;
        indexTicks = 0;
        indexPulsePending = true;
    }

    String debugState() {
        return String.format(
                        "DF%d: sel=%s mtr=%s cyl=%02d side=%d disk=%s chg=%s rdy=%s "
                                + "idAct=%s idCnt=%d steps=%d seek=%s seekSteps=%d",
                        unitNumber,
                        yn(selected),
                        yn(latchedMotorOn),
                        getCylinder(),
                        side,
                        yn(hasDisk()),
                        yn(isChanged()),
                        yn(isReady()),
                        yn(idActive),
                        idShiftCounter,
                        stepPulses,
                        yn(seeking),
                        seekStepCount)
                + String.format(" spin=%d", motorSpinDownTicks);
    }

    private static String yn(boolean b) {
        return b ? "Y" : "N";
    }

    private void reloadTrack() {
        flushTrack();
        trackBytes = hasDisk() ? disk.getTrackBytes(getCylinder(), side) : new byte[0];
        if (trackBytes.length == 0) {
            byteIndex = 0;
        } else if (byteIndex >= trackBytes.length) {
            byteIndex %= trackBytes.length;
        }
    }
}
