/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      WD1770/WD2793 Floppy Controller Emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.storage.floppy;

import jemu.core.device.Device;

/**
 * WD1770/WD2793 Floppy Controller Emulation.
 *
 * <p>Complete implementation with all command types: - Type I: Restore, Seek, Step, Step-In,
 * Step-Out - Type II: Read Sector, Write Sector - Type III: Read Address, Read Track, Write Track -
 * Type IV: Force Interrupt
 *
 * @author Richard Wilson (original), extended for full emulation
 */
public class WD1770 extends Device
        implements jemu.core.device.RegisterBusActivity.Source,
                jemu.core.device.MediaBusActivity.Source {
    private final transient jemu.core.device.MediaBusActivity boardMedia =
            new jemu.core.device.MediaBusActivity();

    public jemu.core.device.MediaBusActivity getMediaBusActivity() {
        return boardMedia;
    }

    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    // Timing constants (in CPU cycles at 1MHz)
    public static final int MOTOR_ON_DELAY = 500000; // 500ms
    public static final int MOTOR_OFF_DELAY = 1500000; // 1.5s
    public static final int BYTE_TIME = 32; // ~32µs per byte at 250kbps
    public static final int SECTOR_TIME = 6400; // Time to find sector
    public static final int SETTLE_TIME = 30000; // 30ms head settle

    // Status Register bits
    public static final int STATUS_MOTOR_ON = 0x80;
    public static final int STATUS_WRITE_PROTECT = 0x40;
    public static final int STATUS_SPIN_UP = 0x20; // Type I
    public static final int STATUS_RECORD_TYPE = 0x20; // Type II/III (deleted data mark)
    public static final int STATUS_NOT_FOUND = 0x10;
    public static final int STATUS_CRC_ERROR = 0x08;
    public static final int STATUS_TRACK_ZERO = 0x04; // Type I
    public static final int STATUS_LOST_DATA = 0x04; // Type II/III
    public static final int STATUS_INDEX = 0x02; // Type I
    public static final int STATUS_DATA_REQUEST = 0x02; // Type II/III
    public static final int STATUS_BUSY = 0x01;

    // Controller modes
    protected static final int MODE_IDLE = 0;
    protected static final int MODE_SPIN_UP = 1;
    protected static final int MODE_SEEK = 2;
    protected static final int MODE_SETTLE = 3;
    protected static final int MODE_SEARCH = 4;
    protected static final int MODE_READ = 5;
    protected static final int MODE_WRITE = 6;
    protected static final int MODE_SPIN_DOWN = 7;

    // Registers
    protected int status;
    protected int trackReg;
    protected int sectorReg;
    protected int dataReg;
    protected int command;

    // Internal state
    protected int mode = MODE_IDLE;
    protected int count;
    protected int pendingCount;
    protected int currentTrack = 0;
    protected int direction = 1;
    protected int stepRate;
    protected int[] stepRates = {6000, 12000, 20000, 30000};

    // Data transfer state
    protected byte[] sectorBuffer;
    protected int bufferIndex;
    protected int bufferSize;
    protected boolean writing;
    protected boolean multiSector;
    protected int transferC;
    protected int transferH;
    protected int transferR;
    protected int transferN = 1;
    // Drives
    protected Drive[] drives = new Drive[4];
    protected int selectedDrive = 0;
    protected int selectedHead = 0;

    // Interrupt/DRQ devices
    protected Device interruptDevice;
    protected int interruptMask;
    protected Device dataRequestDevice;
    protected int dataRequestMask;

    // Cycle divider (for slower cycle calls)
    protected int cycleDivider = 1;
    protected int cycleCounter = 0;
    private int mechanicalDelayDivisor = 1;

    // Floppy mechanism audio.  The motor and seek samples are loops; the
    // track samples are short arrival clicks.  Keeping these states in the
    // controller prevents a loop from being started on every polling write.
    protected boolean motorSoundOn;
    protected int seekSoundDirection;

    public WD1770() {
        super("WD1770 Floppy Controller");
    }

    public WD1770(int cycleDivider) {
        super("WD1770 Floppy Controller");
        this.cycleDivider = cycleDivider;
    }

    /**
     * Speeds up only mechanical delays. Data-byte timing is deliberately unchanged so software
     * polling DRQ cannot lose bytes.
     */
    public void setMechanicalDelayDivisor(int value) {
        mechanicalDelayDivisor = Math.max(1, value);
    }

    private int mechanicalDelay(int cycles) {
        return Math.max(1, cycles / mechanicalDelayDivisor);
    }

    // ========================================================================
    // Configuration
    // ========================================================================
    public void setDrive(int index, Drive drive) {
        if (index >= 0 && index < 4) {
            drives[index] = drive;
        }
    }

    public Drive getDrive(int index) {
        if (index >= 0 && index < 4) {
            return drives[index];
        }
        return null;
    }

    public void selectDrive(int drive, int head) {
        selectedDrive = drive & 3;
        selectedHead = head & 1;
    }

    public void selectDrive(int drive) {
        selectedDrive = drive & 3;
    }

    public void selectHead(int head) {
        selectedHead = head & 1;
    }

    public int getSelectedDriveIndex() {
        return selectedDrive;
    }

    public int getSelectedHead() {
        return selectedHead;
    }

    public Drive getSelectedDrive() {
        return drives[selectedDrive];
    }

    public void setInterruptDevice(Device device, int mask) {
        interruptDevice = device;
        interruptMask = mask;
    }

    public void setDataRequestDevice(Device device, int mask) {
        dataRequestDevice = device;
        dataRequestMask = mask;
    }

    // ========================================================================
    // Interrupt/DRQ handling
    // ========================================================================
    protected void setInterrupt(boolean set) {
        if (interruptDevice != null) {
            if (set) {
                interruptDevice.setInterrupt(interruptMask);
            } else {
                interruptDevice.clearInterrupt(interruptMask);
            }
        }
    }

    protected void setDataRequest(boolean set) {
        if (set) {
            status |= STATUS_DATA_REQUEST;
        } else {
            status &= ~STATUS_DATA_REQUEST;
        }
        if (dataRequestDevice != null) {
            if (set) {
                dataRequestDevice.setInterrupt(dataRequestMask);
            } else {
                dataRequestDevice.clearInterrupt(dataRequestMask);
            }
        }
    }

    protected void startMotorSound() {
        if (!motorSoundOn) {
            Samples.MOTOR.loop2();
            motorSoundOn = true;
        }
    }

    protected void stopMotorSound() {
        if (motorSoundOn) {
            Samples.MOTOR.stop();
            motorSoundOn = false;
        }
    }

    protected void startSeekSound(int direction) {
        if (direction == 0) {
            return;
        }
        if (seekSoundDirection == direction) {
            return;
        }
        Samples.SEEK.stop();
        Samples.SEEKBACK.stop();
        if (direction > 0) {
            Samples.SEEK.loop2();
        } else {
            Samples.SEEKBACK.loop2();
        }
        seekSoundDirection = direction;
    }

    protected void finishSeekSound() {
        Samples.SEEK.stop();
        Samples.SEEKBACK.stop();
        seekSoundDirection = 0;
    }

    protected void stopAllSounds() {
        Samples.MOTOR.stop();
        Samples.SEEK.stop();
        Samples.SEEKBACK.stop();
        Samples.TRACK.stop();
        Samples.TRACKBACK.stop();
        motorSoundOn = false;
        seekSoundDirection = 0;
    }

    // ========================================================================
    // Port access
    // ========================================================================
    public int readPort(int port) {
        boardRegisters.transfer(1);
        switch (port & 3) {
            case 0: // Status register
                setInterrupt(false);
                return getStatus();

            case 1: // Track register
                return trackReg;

            case 2: // Sector register
                return sectorReg;

            case 3: // Data register
                if (mode == MODE_READ) {
                    setDataRequest(false);
                    if (bufferIndex < bufferSize) {
                        dataReg = sectorBuffer[bufferIndex++] & 0xFF;
                        if (bufferIndex < bufferSize) {
                            // More data available, set DRQ after delay
                            count = BYTE_TIME;
                        } else {
                            // Sector complete
                            if (multiSector) {
                                sectorReg++;
                                startSectorSearch();
                            } else {
                                finishCommand();
                            }
                        }
                    }
                }
                return dataReg;
        }
        return 0xFF;
    }

    public void writePort(int port, int value) {
        boardRegisters.transfer(-1);
        value &= 0xFF;
        switch (port & 3) {
            case 0: // Command register
                if ((status & STATUS_BUSY) == 0 || (value & 0xF0) == 0xD0) {
                    executeCommand(value);
                }
                break;

            case 1: // Track register
                if ((status & STATUS_BUSY) == 0) {
                    trackReg = value;
                }
                break;

            case 2: // Sector register
                if ((status & STATUS_BUSY) == 0) {
                    sectorReg = value;
                }
                break;

            case 3: // Data register
                dataReg = value;
                if (mode == MODE_WRITE) {
                    setDataRequest(false);
                    if (bufferIndex < bufferSize) {
                        sectorBuffer[bufferIndex++] = (byte) value;
                        if (bufferIndex < bufferSize) {
                            // Need more data
                            count = BYTE_TIME;
                        } else {
                            // Buffer full, write to disk
                            writeSectorToDisk();
                            if (multiSector) {
                                sectorReg++;
                                startSectorSearch();
                            } else {
                                finishCommand();
                            }
                        }
                    }
                }
                break;
        }
    }

    // ========================================================================
    // Status
    // ========================================================================
    protected int getStatus() {
        int result = status;

        Drive drive = getSelectedDrive();
        if (drive != null) {
            // Type I commands use different status bits
            if ((command & 0x80) == 0) {
                // Type I status
                if (drive.getCylinder() == 0) {
                    result |= STATUS_TRACK_ZERO;
                }
                // Index pulse simulation
                // result |= STATUS_INDEX; // Could be toggled
            }
            if (drive.isWriteProtected()) {
                result |= STATUS_WRITE_PROTECT;
            }
        }

        return result;
    }

    // ========================================================================
    // Command execution
    // ========================================================================
    protected void executeCommand(int cmd) {
        command = cmd;
        setInterrupt(false);

        // Type IV: Force Interrupt
        if ((cmd & 0xF0) == 0xD0) {
            forceInterrupt(cmd);
            return;
        }

        status = STATUS_BUSY;

        int cmdType = cmd & 0xF0;

        if (cmdType <= 0x70) {
            // Type I commands
            executeTypeI(cmd);
        } else if (cmdType <= 0xB0) {
            // Type II commands
            executeTypeII(cmd);
        } else {
            // Type III commands
            executeTypeIII(cmd);
        }
    }

    protected void playTrack(int direction) {
        if (direction > 0) {
            Samples.TRACK.play();
        } else {
            Samples.TRACKBACK.play();
        }
    }

    // ========================================================================
    // Type I Commands: Restore, Seek, Step, Step-In, Step-Out
    // ========================================================================
    protected void executeTypeI(int cmd) {
        stepRate = stepRates[cmd & 0x03];
        boolean updateTrack = (cmd & 0x10) != 0;

        int targetTrack;

        switch (cmd & 0xF0) {
            case 0x00: // Restore
                targetTrack = 0;
                updateTrack = true;
                break;
            case 0x10: // Seek
                targetTrack = dataReg;
                updateTrack = true;
                break;
            case 0x20: // Step (don't update)
                targetTrack = currentTrack + direction;
                playTrack(direction);
                break;
            case 0x30: // Step (update)
                targetTrack = currentTrack + direction;
                playTrack(direction);
                updateTrack = true;
                break;
            case 0x40: // Step-In (don't update)
                direction = 1;
                targetTrack = currentTrack + 1;
                playTrack(direction);
                break;
            case 0x50: // Step-In (update)
                direction = 1;
                targetTrack = currentTrack + 1;
                playTrack(direction);
                updateTrack = true;
                break;
            case 0x60: // Step-Out (don't update)
                direction = -1;
                targetTrack = currentTrack - 1;
                playTrack(direction);
                break;
            case 0x70: // Step-Out (update)
                direction = -1;
                targetTrack = currentTrack - 1;
                playTrack(direction);
                updateTrack = true;
                break;
            default:
                targetTrack = currentTrack;
        }

        // Clamp target track
        if (targetTrack < 0) {
            targetTrack = 0;
        }
        if (targetTrack > 79) {
            targetTrack = 79;
        }

        // Calculate seek time
        int movement = targetTrack - currentTrack;
        int steps = Math.abs(movement);
        Drive drive = getSelectedDrive();
        if (drive != null) {
            if (movement != 0) {
                startSeekSound(movement > 0 ? 1 : -1);
            }
            startMotorSound();
        }
        int seekTime = mechanicalDelay(steps * stepRate);

        // Head settle time
        if ((cmd & 0x04) != 0 && steps > 0) {
            seekTime += mechanicalDelay(SETTLE_TIME);
        }

        currentTrack = targetTrack;
        if (updateTrack) {
            trackReg = currentTrack;
            playTrack(direction);
        }

        // Update drive position
        if (drive != null) {
            drive.setCylinder(currentTrack);
            drive.setActive(true);
        }

        // Motor spin-up if needed
        if ((cmd & 0x08) == 0 && (status & STATUS_MOTOR_ON) == 0) {
            mode = MODE_SPIN_UP;
            count = mechanicalDelay(MOTOR_ON_DELAY);
            pendingCount = seekTime > 0 ? seekTime : 1;
        } else {
            status |= STATUS_MOTOR_ON;
            mode = MODE_SEEK;
            count = seekTime > 0 ? seekTime : 1;
        }
    }

    // ========================================================================
    // Type II Commands: Read Sector, Write Sector
    // ========================================================================
    protected void executeTypeII(int cmd) {
        Drive drive = getSelectedDrive();

        if (drive == null || !drive.isReady()) {
            status |= STATUS_NOT_FOUND;
            status &= ~STATUS_BUSY;
            setInterrupt(true);
            return;
        }

        drive.setActive(true);
        drive.setCylinder(currentTrack);
        drive.setHead(selectedHead);
        startMotorSound();

        writing = (cmd & 0x20) != 0;
        multiSector = (cmd & 0x10) != 0;

        // Check write protect for write commands
        if (writing && drive.isWriteProtected()) {
            status |= STATUS_WRITE_PROTECT;
            status &= ~STATUS_BUSY;
            setInterrupt(true);
            drive.setActive(false);
            return;
        }

        // Motor spin-up if needed
        if ((cmd & 0x08) == 0 && (status & STATUS_MOTOR_ON) == 0) {
            mode = MODE_SPIN_UP;
            count = mechanicalDelay(MOTOR_ON_DELAY);
        } else {
            status |= STATUS_MOTOR_ON;
            startSectorSearch();
        }
    }

    protected void startSectorSearch() {
        mode = MODE_SEARCH;
        count = mechanicalDelay(SECTOR_TIME);
    }

    protected void startSectorTransfer() {
        Drive drive = getSelectedDrive();
        if ((command & 0xf0) == 0xc0) {
            int[] id = drive == null || !drive.isReady() ? null : drive.getNextSectorID();
            if (id == null) {
                status |= STATUS_NOT_FOUND;
                finishCommand();
                return;
            }
            sectorBuffer = new byte[6];
            int crc = 0xffff;
            int[] field = {0xa1, 0xa1, 0xa1, 0xfe, id[0], id[1], id[2], id[3]};
            for (int value : field) {
                crc ^= (value & 0xff) << 8;
                for (int bit = 0; bit < 8; bit++) {
                    crc = ((crc << 1) ^ ((crc & 0x8000) != 0 ? 0x1021 : 0)) & 0xffff;
                }
            }
            for (int i = 0; i < 4; i++) sectorBuffer[i] = (byte) id[i];
            sectorBuffer[4] = (byte) (crc >>> 8);
            sectorBuffer[5] = (byte) crc;
            sectorReg = id[0] & 0xff;
            bufferIndex = 0;
            bufferSize = 6;
            multiSector = false;
            writing = false;
            mode = MODE_READ;
            setDataRequest(true);
            count = BYTE_TIME * 10;
            return;
        }
        if (drive == null) {
            System.out.println("WD1770: No drive selected!");
            status |= STATUS_NOT_FOUND;
            finishCommand();
            return;
        }

        int[] sectorId = findSectorId(drive, sectorReg);
        if (sectorId == null) {
            status |= STATUS_NOT_FOUND;
            finishCommand();
            drive.setActive(false);
            return;
        }
        transferC = sectorId[0];
        transferH = sectorId[1];
        transferR = sectorId[2];
        transferN = sectorId[3];

        if (writing) {
            // Write sector - prepare buffer
            if (drive.isWriteProtected()) {
                status |= STATUS_WRITE_PROTECT;
                finishCommand();
                return;
            }

            int size = transferN > 5 ? 0x1800 : 0x80 << transferN;
            sectorBuffer = new byte[size];
            bufferIndex = 0;
            bufferSize = 256;
            mode = MODE_WRITE;
            setDataRequest(true);
            count = BYTE_TIME * 10;
        } else {
            // Read sector
            sectorBuffer = drive.getSector(transferC, transferH, transferR, transferN);

            if (sectorBuffer == null) {
                status |= STATUS_NOT_FOUND;
                finishCommand();
                drive.setActive(false);
                return;
            }

            bufferIndex = 0;
            bufferSize = sectorBuffer.length;
            boardMedia.transfer(sectorBuffer.length);
            mode = MODE_READ;
            setDataRequest(true);
            count = BYTE_TIME * 10;
        }
    }

    private int[] findSectorId(Drive drive, int requestedSector) {
        int count = drive.getSectorCount();
        drive.resetSector();
        for (int i = 0; i < count; i++) {
            int[] id = drive.getNextSectorID();
            if (id != null && id.length >= 4 && id[2] == (requestedSector & 0xff)) {
                return id;
            }
        }
        return null;
    }

    protected void writeSectorToDisk() {
        Drive drive = getSelectedDrive();
        if (drive != null && sectorBuffer != null) {
            drive.writeSector(transferC, transferH, transferR, transferN, sectorBuffer);
            boardMedia.transfer(-sectorBuffer.length);
        }
    }

    // ========================================================================
    // Type III Commands: Read Address, Read Track, Write Track
    // ========================================================================
    protected void executeTypeIII(int cmd) {
        Drive drive = getSelectedDrive();

        if (drive != null) {
            drive.setActive(true);
            startMotorSound();
        }

        // Motor spin-up if needed
        if ((cmd & 0x08) == 0 && (status & STATUS_MOTOR_ON) == 0) {
            mode = MODE_SPIN_UP;
            count = mechanicalDelay(MOTOR_ON_DELAY);
        } else {
            status |= STATUS_MOTOR_ON;
            // READ ADDRESS transfers C/H/R/N and CRC through DRQ.
            mode = (cmd & 0xf0) == 0xc0 ? MODE_SEARCH : MODE_SEEK;
            count = mechanicalDelay(SECTOR_TIME);
        }
    }

    // ========================================================================
    // Type IV Command: Force Interrupt
    // ========================================================================
    protected void forceInterrupt(int cmd) {
        Samples.SEEK.stop();
        Samples.SEEKBACK.stop();
        seekSoundDirection = 0;
        stopMotorSound();
        mode = MODE_IDLE;
        status &= ~STATUS_BUSY;
        setDataRequest(false);

        Drive drive = getSelectedDrive();
        if (drive != null) {
            drive.setActive(false);
        }

        if ((cmd & 0x0F) != 0) {
            setInterrupt(true);
        }
    }

    // ========================================================================
    // Finish command
    // ========================================================================
    protected void finishCommand() {
        if ((command & 0x80) == 0 && seekSoundDirection != 0) {
            finishSeekSound();
        }
        status &= ~STATUS_BUSY;
        // Bit 5 is the spin-up indication for Type-I commands.  It is not
        // latched after the seek has completed; Type-II/III commands reuse
        // the same bit for record/deleted-data status.
        if ((command & 0x80) == 0) {
            status &= ~STATUS_SPIN_UP;
        }
        setDataRequest(false);
        setInterrupt(true);
        mode = MODE_SPIN_DOWN;
        count = mechanicalDelay(MOTOR_OFF_DELAY);
    }

    // ========================================================================
    // Cycle - called every CPU cycle (or N cycles with divider)
    // ========================================================================
    public void cycle() {
        if (mode == MODE_IDLE) {
            return;
        }

        // Handle cycle divider
        if (cycleDivider > 1) {
            if (++cycleCounter < cycleDivider) {
                return;
            }
            cycleCounter = 0;
        }

        if (--count > 0) {
            return;
        }

        switch (mode) {
            case MODE_SPIN_UP:
                status |= STATUS_MOTOR_ON | STATUS_SPIN_UP;
                startMotorSound();
                if ((command & 0x80) == 0) {
                    // Type I - continue with seek
                    mode = MODE_SEEK;
                    count = pendingCount > 0 ? pendingCount : 1;
                } else {
                    // Type II/III - the spin-up indication is not the
                    // deleted-data/record-type status used by these commands.
                    status &= ~STATUS_SPIN_UP;
                    startSectorSearch();
                }
                break;

            case MODE_SEEK:
            case MODE_SETTLE:
                // Type I complete or Type III complete
                finishCommand();
                break;

            case MODE_SEARCH:
                // Sector found, start transfer
                startSectorTransfer();
                break;

            case MODE_READ:
                if (bufferIndex < bufferSize) {
                    if ((status & STATUS_DATA_REQUEST) != 0) {
                        // The host left the previous byte pending.
                        status |= STATUS_LOST_DATA;
                        finishCommand();
                    } else {
                        // A byte was consumed.  Present the next byte after
                        // the controller's byte time instead of ending the
                        // whole sector transfer after the first byte.
                        setDataRequest(true);
                        count = BYTE_TIME;
                    }
                } else {
                    finishCommand();
                }
                break;

            case MODE_WRITE:
                if (bufferIndex < bufferSize) {
                    if ((status & STATUS_DATA_REQUEST) != 0) {
                        // The host left the previous byte pending.
                        status |= STATUS_LOST_DATA;
                        finishCommand();
                    } else {
                        setDataRequest(true);
                        count = BYTE_TIME;
                    }
                } else {
                    finishCommand();
                }
                break;

            case MODE_SPIN_DOWN:
                status &= ~STATUS_MOTOR_ON;
                stopMotorSound();
                mode = MODE_IDLE;
                Drive drive = getSelectedDrive();
                if (drive != null) {
                    drive.setActive(false);
                }
                break;
        }
    }

    // ========================================================================
    // Reset
    // ========================================================================
    @Override
    public void reset() {
        stopAllSounds();
        status = 0;
        trackReg = 0;
        sectorReg = 1;
        dataReg = 0;
        command = 0;
        mode = MODE_IDLE;
        count = 0;
        pendingCount = 0;
        currentTrack = 0;
        direction = 1;
        bufferIndex = 0;
        bufferSize = 0;
        sectorBuffer = null;
        transferC = 0;
        transferH = 0;
        transferR = 0;
        transferN = 1;
        cycleCounter = 0;

        for (int i = 0; i < 4; i++) {
            if (drives[i] != null) {
                drives[i].setActive(false);
            }
        }
    }

    // ========================================================================
    // Status queries
    // ========================================================================
    public boolean isMotorOn() {
        return (status & STATUS_MOTOR_ON) != 0;
    }

    public boolean isBusy() {
        return (status & STATUS_BUSY) != 0;
    }

    public boolean isDataRequest() {
        return (status & STATUS_DATA_REQUEST) != 0;
    }

    public int getTrack() {
        return trackReg;
    }

    public int getSector() {
        return sectorReg;
    }

    public int getData() {
        return dataReg;
    }
}
