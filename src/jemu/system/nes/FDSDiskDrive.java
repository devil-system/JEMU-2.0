/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the FDS Disk Drive hardware component for Nintendo Entertainment
 *               System.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes;

import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.storage.floppy.Samples;

public class FDSDiskDrive extends Drive {

    protected static final int DISK_SIDE_SIZE = FDSCartridge.DISK_SIDE_SIZE;

    // $4030 bits
    protected static final int S0_TIMER_IRQ = 0x01;
    protected static final int S0_BYTE_TRANSFER = 0x02;
    protected static final int S0_CRC_OK = 0x10;
    protected static final int S0_END_OF_HEAD = 0x40;

    // $4032 bits
    protected static final int S1_DISK_EJECTED = 0x01;
    protected static final int S1_NOT_READY = 0x02;
    protected static final int S1_WRITE_PROTECT = 0x04;

    // -------------------------------------------------------------------------
    // FDS Timing-Konstanten (realistisch)
    // -------------------------------------------------------------------------

    // FDS Bit-Rate: 96386 bps ? 12048 Bytes/s
    // @ 1.789773 MHz ? 1789773 / 12048 ? 149 Cycles/Byte
    protected static final int BYTE_TRANSFER_DELAY = 149;

    // FDS Geometrie: ~80 Tracks, ~818 Bytes/Track
    protected static final int BYTES_PER_TRACK = 818;

    // Track-Seek: echtes FDS ~3ms/Track = ~5369 Cycles/Track
    protected static final int CYCLES_PER_TRACK = 5369;

    // Zwischen-Block Gap: ~200 Bytes * 149 Cycles = ~99800 Cycles (~16ms)
    protected static final int GAP_CYCLES = 99800;

    // Spin-up + Einlege-Delay: ~1 Sekunde
    protected static final int INSERT_DELAY_CYCLES = 1789773;

    // Activity LED: bleibt an solange Zugriffe stattfinden
    protected static final int ACTIVITY_TIMEOUT = 2000; // ~280ms

    // Seek-Sound Intervall: 1 Sound pro Track-Überquerung
    protected static final int SEEK_SOUND_INTERVAL = CYCLES_PER_TRACK;

    // -------------------------------------------------------------------------

    protected NES nes;
    protected FDSCartridge fdsCartridge;

    // Disk state
    protected int side = 0;
    protected int head = 0;
    protected int currentTrack = 0;
    protected boolean diskInserted = false;
    protected boolean writeProtected = true;

    // Motor state
    protected boolean motorRunning = false;

    // $4025 state
    protected boolean motorOn = false;
    protected boolean transferReset = false;
    protected boolean readMode = true;
    protected boolean readWriteReady = false;
    protected boolean crcControl = false;
    protected boolean irqByteTransferEnabled = false;

    // $4023
    protected boolean diskIOEnabled = false;
    protected boolean soundIOEnabled = false;

    // IRQ sources
    protected boolean irqTimerOccurred = false;
    protected boolean irqByteTransferOccurred = false;

    // Timer ($4020/$4021/$4022)
    protected int irqTimerResetValue = 0;
    protected int irqTimer = 0;
    protected boolean irqTimerEnabled = false;
    protected boolean irqLoopTimer = false;

    // Disk seek / byte-transfer delay
    // Realistisch: 149 Cycles pro Byte statt 150
    protected int irqDiskSeek = 0;

    // Write helper
    protected int writeSkip = 0;

    // Disk insert delay
    protected int insertDelay = 0;
    protected int targetSide = 0;

    // Activity timer
    protected int activityTimer = 0;

    // Seek-Sound Timer: feuert alle SEEK_SOUND_INTERVAL Cycles
    // während der Kopf sich bewegt
    protected int seekSoundTimer = 0;
    protected int seekFromTrack = 0;
    protected int seekToTrack = 0;

    protected boolean debug = false;
    protected int debugCounter4032 = 0;

    public FDSDiskDrive(NES nes) {
        super(1);
        this.nes = nes;
        this.name = "Famicom Disk Drive";
    }

    // =========================================================================
    // Drive overrides
    // =========================================================================

    @Override
    public boolean isReady() {
        return diskInserted && fdsCartridge != null;
    }

    // =========================================================================
    // Track-Berechnung & Seek-Sounds
    // =========================================================================

    protected int headToTrack(int headPos) {
        return Math.min(headPos / BYTES_PER_TRACK, 79);
    }

    /**
     * Startet einen Seek von aktuellem Track zu Ziel-Track. Sounds werden über seekSoundTimer in
     * cycle() abgefeuert.
     */
    protected void startSeek(int newHead) {
        int newTrack = headToTrack(newHead);
        if (newTrack != currentTrack && motorRunning) {
            seekFromTrack = currentTrack;
            seekToTrack = newTrack;
            // Erster Sound sofort
            if (newTrack > currentTrack) {
                Samples.TRACK.play();
            } else {
                Samples.TRACKBACK.play();
            }
            // Timer für weitere Sounds falls mehrere Tracks überquert werden
            int trackDiff = Math.abs(newTrack - currentTrack);
            if (trackDiff > 1) {
                seekSoundTimer = SEEK_SOUND_INTERVAL;
            } else {
                seekSoundTimer = 0;
            }
        }
        currentTrack = newTrack;
        head = newHead;
    }

    // =========================================================================
    // Motor-Steuerung
    // =========================================================================

    protected void startMotor() {
        if (!motorRunning) {
            motorRunning = true;
            Samples.MOTOR.loop2();
            if (debug) System.out.println("FDS: Motor AN");
        }
    }

    protected void stopMotor() {
        if (motorRunning) {
            motorRunning = false;
            Samples.MOTOR.stop();
            if (debug) System.out.println("FDS: Motor AUS");
        }
    }

    // =========================================================================
    // Public API
    // =========================================================================

    public void setCartridge(FDSCartridge cartridge) {
        this.fdsCartridge = cartridge;
        if (cartridge != null && cartridge.getSideCount() > 0) {
            side = 0;
            head = 0;
            currentTrack = 0;
            diskInserted = true;
            diskChanged = true;
            startMotor();
            System.out.println("FDS: Disk eingelegt, " + cartridge.getSideCount() + " Seite(n)");
        }
    }

    public void insertDisk(int sideNum) {
        if (fdsCartridge != null && sideNum >= 0 && sideNum < fdsCartridge.getSideCount()) {
            targetSide = sideNum;
            insertDelay = INSERT_DELAY_CYCLES;
            diskInserted = false;
            diskChanged = true;
            activityTimer = 0;
            seekSoundTimer = 0;
            stopMotor();
            setActive(false);
            System.out.println(
                    "FDS: Disk-Seite " + (char) ('A' + sideNum) + " wird eingelegt (~1s Delay)");
        }
    }

    public void ejectDisk() {
        diskInserted = false;
        diskChanged = true;
        activityTimer = 0;
        seekSoundTimer = 0;
        stopMotor();
        setActive(false);
        System.out.println("FDS: Disk ausgeworfen");
    }

    public void reset() {
        head = 0;
        currentTrack = 0;
        seekSoundTimer = 0;
        seekFromTrack = 0;
        seekToTrack = 0;
        irqTimerOccurred = false;
        irqByteTransferOccurred = false;
        irqTimerResetValue = 0;
        irqTimer = 0;
        irqTimerEnabled = false;
        irqLoopTimer = false;
        irqDiskSeek = 0;
        motorOn = false;
        transferReset = false;
        readMode = true;
        readWriteReady = false;
        crcControl = false;
        irqByteTransferEnabled = false;
        diskIOEnabled = false;
        soundIOEnabled = false;
        writeSkip = 0;
        insertDelay = 0;
        activityTimer = 0;
        if (diskInserted) {
            startMotor();
        } else {
            stopMotor();
        }
        setActive(false);
        updateIRQ();
    }

    // =========================================================================
    // Register reads
    // =========================================================================

    public int readRegister(int address) {
        switch (address) {
            case 0x4030:
                return readDiskStatusRegister0();
            case 0x4031:
                return readDataRegister();
            case 0x4032:
                return readDiskDriveStatus();
            case 0x4033:
                return 0x80;
            default:
                return 0x00;
        }
    }

    private int readDiskStatusRegister0() {
        int value = 0;
        if (irqTimerOccurred) value |= S0_TIMER_IRQ;
        if (irqByteTransferOccurred) value |= S0_BYTE_TRANSFER;
        irqTimerOccurred = false;
        irqByteTransferOccurred = false;
        updateIRQ();
        return value;
    }

    private int readDataRegister() {
        int value = 0;
        if (diskInserted && fdsCartridge != null) {
            byte[] sideData = fdsCartridge.getDiskSide(side);
            if (sideData != null && head >= 0 && head < sideData.length) {
                value = sideData[head] & 0xFF;
                if (head < DISK_SIDE_SIZE - 1) {
                    // Head vorwärts: prüfe ob neuer Track erreicht
                    startSeek(head + 1);
                }
                setActive(true);
                activityTimer = ACTIVITY_TIMEOUT;
            }
            // Realistisches Byte-Transfer-Delay
            irqDiskSeek = BYTE_TRANSFER_DELAY;
            irqByteTransferOccurred = false;
            updateIRQ();
        }
        return value;
    }

    private int readDiskDriveStatus() {
        int value = 0x40;
        if (!diskInserted) {
            value = 0x47;
        } else if (!motorOn || transferReset) {
            value |= S1_NOT_READY;
        }
        if (diskInserted && writeProtected) {
            value |= S1_WRITE_PROTECT;
        }
        if (debug && (++debugCounter4032 % 5000 == 0)) {
            System.out.println(
                    String.format(
                            "FDS $4032=$%02X motor=%s reset=%s head=%d track=%d",
                            value, motorOn, transferReset, head, currentTrack));
        }
        return value;
    }

    // =========================================================================
    // Register writes
    // =========================================================================

    public void writeRegister(int address, int value) {
        switch (address) {
            case 0x4020:
                writeIrqTimerLow(value);
                break;
            case 0x4021:
                writeIrqTimerHigh(value);
                break;
            case 0x4022:
                writeIrqTimerEnable(value);
                break;
            case 0x4023:
                writeMasterIOEnable(value);
                break;
            case 0x4024:
                writeDataRegister(value);
                break;
            case 0x4025:
                writeFdsControls(value);
                break;
            case 0x4026:
                break;
        }
    }

    private void writeIrqTimerLow(int value) {
        irqTimerOccurred = false;
        updateIRQ();
        irqTimerResetValue = (irqTimerResetValue & 0xFF00) | value;
    }

    private void writeIrqTimerHigh(int value) {
        irqTimerOccurred = false;
        updateIRQ();
        irqTimerResetValue = (irqTimerResetValue & 0x00FF) | (value << 8);
    }

    private void writeIrqTimerEnable(int value) {
        irqTimerOccurred = false;
        updateIRQ();
        irqTimer = irqTimerResetValue;
        irqLoopTimer = (value & 0x01) != 0;
        irqTimerEnabled = (value & 0x02) != 0;
    }

    private void writeMasterIOEnable(int value) {
        diskIOEnabled = (value & 0x01) != 0;
        soundIOEnabled = (value & 0x02) != 0;
    }

    private void writeDataRegister(int value) {
        if (diskInserted
                && !readMode
                && diskIOEnabled
                && fdsCartridge != null
                && head >= 0
                && head < DISK_SIDE_SIZE) {
            if (writeSkip > 0) {
                writeSkip--;
            } else if (head >= 2) {
                byte[] sideData = fdsCartridge.getDiskSide(side);
                if (sideData != null && !writeProtected) {
                    sideData[head - 2] = (byte) value;
                    setActive(true);
                    activityTimer = ACTIVITY_TIMEOUT;
                }
            }
        }
    }

    private void writeFdsControls(int value) {
        irqByteTransferOccurred = false;
        updateIRQ();

        boolean priorReadWriteReady = readWriteReady;
        boolean priorMotorOn = motorOn;

        motorOn = (value & 0x01) != 0;
        transferReset = (value & 0x02) != 0;
        readMode = (value & 0x04) != 0;
        crcControl = (value & 0x10) != 0;
        readWriteReady = (value & 0x40) != 0;
        irqByteTransferEnabled = (value & 0x80) != 0;

        if (nes != null && nes.getPPU() != null) {
            if ((value & 0x08) != 0) {
                nes.getPPU().setMirroring(NESCartridge.MIRROR_HORIZONTAL);
            } else {
                nes.getPPU().setMirroring(NESCartridge.MIRROR_VERTICAL);
            }
        }

        if (diskInserted) {
            if (motorOn && !priorMotorOn) {
                startMotor();
            }

            if (!readWriteReady) {
                if (priorReadWriteReady && !crcControl) {
                    // Gap zwischen Blöcken: realistisches Delay
                    irqDiskSeek = GAP_CYCLES;
                    int newHead = Math.max(0, head - 2);
                    startSeek(newHead);
                }
                if (head < 0) head = 0;
            } else {
                irqDiskSeek = GAP_CYCLES;
            }
            if (!readMode) {
                writeSkip = 2;
            }
            if (transferReset) {
                // Zurück zu Track 0
                if (head > 0) {
                    startSeek(0);
                }
                irqDiskSeek = GAP_CYCLES;
            }
        }

        if (debug) {
            System.out.println(
                    String.format(
                            "FDS $4025=%02X motor=%s reset=%s read=%s rw=%s "
                                    + "irqByte=%s head=%d track=%d seek=%d",
                            value,
                            motorOn,
                            transferReset,
                            readMode,
                            readWriteReady,
                            irqByteTransferEnabled,
                            head,
                            currentTrack,
                            irqDiskSeek));
        }
    }

    // =========================================================================
    // Per-CPU-cycle update
    // =========================================================================

    public void cycle() {
        // Activity-Timer
        if (activityTimer > 0) {
            activityTimer--;
            if (activityTimer == 0) {
                setActive(false);
                if (!motorOn) {
                    stopMotor();
                }
            }
        }

        // Seek-Sound-Timer: feuert für jeden weiteren Track
        // bei Multi-Track-Seeks (z.B. transferReset ? Track 0)
        if (seekSoundTimer > 0) {
            seekSoundTimer--;
            if (seekSoundTimer == 0) {
                // Sind wir noch nicht am Ziel?
                if (currentTrack != seekToTrack) {
                    if (seekToTrack > currentTrack) {
                        currentTrack++;
                        Samples.TRACK.play();
                    } else {
                        currentTrack--;
                        Samples.TRACKBACK.play();
                    }
                    // Noch weitere Tracks?
                    if (currentTrack != seekToTrack) {
                        seekSoundTimer = SEEK_SOUND_INTERVAL;
                    }
                }
            }
        }

        // Timer countdown
        if (irqTimerEnabled && irqTimer > 0) {
            irqTimer--;
            if (irqTimer == 0) {
                irqTimerOccurred = true;
                if (irqLoopTimer) {
                    irqTimer = irqTimerResetValue;
                } else {
                    irqTimerEnabled = false;
                }
                updateIRQ();
            }
        }

        // Disk seek / byte-transfer delay
        if (irqDiskSeek > 0) {
            irqDiskSeek--;
            if (irqDiskSeek == 0 && irqByteTransferEnabled) {
                irqByteTransferOccurred = true;
                updateIRQ();
            }
        }

        // Insert delay
        if (insertDelay > 0) {
            insertDelay--;
            if (insertDelay == 0) {
                side = targetSide;
                diskInserted = true;
                head = 0;
                currentTrack = 0;
                diskChanged = true;
                startMotor();
                System.out.println(
                        "FDS: Disk-Seite " + (char) ('A' + side) + " eingelegt (bereit)");
            }
        }
    }

    // =========================================================================
    // IRQ
    // =========================================================================

    protected void updateIRQ() {
        if (nes != null && nes.getCPU() != null && isIRQActive()) {
            nes.getCPU().irq();
        }
    }

    public boolean isIRQActive() {
        return irqByteTransferOccurred || irqTimerOccurred;
    }

    // =========================================================================
    // Accessors
    // =========================================================================

    public int getCurrentSide() {
        return side;
    }

    public int getHead() {
        return head;
    }

    public int getCurrentTrack() {
        return currentTrack;
    }

    public boolean isDiskInserted() {
        return diskInserted;
    }

    public boolean isMotorOn() {
        return motorOn;
    }

    public boolean isMotorRunning() {
        return motorRunning;
    }

    public boolean isReadMode() {
        return readMode;
    }

    public boolean isWriteProtected() {
        return writeProtected;
    }

    public void setCurrentSide(int sideNum) {
        if (fdsCartridge == null) return;
        if (sideNum < 0 || sideNum >= fdsCartridge.getSideCount()) return;
        targetSide = sideNum;
        insertDelay = INSERT_DELAY_CYCLES;
        diskInserted = false;
        diskChanged = true;
        activityTimer = 0;
        seekSoundTimer = 0;
        stopMotor();
        setActive(false);
        System.out.println("FDS: Seite " + (char) ('A' + sideNum) + " wird eingelegt (~1s)...");
    }

    public void setWriteProtected(boolean wp) {
        this.writeProtected = wp;
    }

    public void setDebug(boolean d) {
        this.debug = d;
    }
}
