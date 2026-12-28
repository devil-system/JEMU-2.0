/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      WD2793 Floppy Disk Controller emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.storage.floppy;

import jemu.core.device.Device;

/**
 * WD2793 Floppy Disk Controller emulation. Provides direct FDC register access AND high-level
 * sector API.
 */
public class WD2793 extends Device {

    protected int cycleDivider = 4;
    protected int cycleCounter = 0;

    protected static final int TICKS_PER_MS = 875;
    protected static final int STEP_RATE_6MS = 6 * TICKS_PER_MS;
    protected static final int STEP_RATE_12MS = 12 * TICKS_PER_MS;
    protected static final int STEP_RATE_20MS = 20 * TICKS_PER_MS;
    protected static final int STEP_RATE_30MS = 30 * TICKS_PER_MS;
    protected static final int HEAD_SETTLE = 10 * TICKS_PER_MS;

    protected static final int STATUS_NOT_READY = 0x80;
    protected static final int STATUS_WRITE_PROTECT = 0x40;
    protected static final int STATUS_HEAD_LOADED = 0x20;
    protected static final int STATUS_RNF = 0x10;
    protected static final int STATUS_CRC_ERROR = 0x08;
    protected static final int STATUS_TRACK_00 = 0x04;
    protected static final int STATUS_LOST_DATA = 0x04;
    protected static final int STATUS_INDEX = 0x02;
    protected static final int STATUS_DRQ = 0x02;
    protected static final int STATUS_BUSY = 0x01;

    protected static final int STATE_IDLE = 0;
    protected static final int STATE_SEEKING = 1;
    protected static final int STATE_READING = 2;
    protected static final int STATE_WRITING = 3;

    protected int statusReg;
    protected int commandReg;
    protected int trackReg;
    protected int sectorReg;
    protected int dataReg;

    protected int state = STATE_IDLE;
    protected int tickCount;
    protected int currentTrack = 0;
    protected int stepDirection = 1;
    protected int stepRate;
    protected int[] stepRates = {STEP_RATE_6MS, STEP_RATE_12MS, STEP_RATE_20MS, STEP_RATE_30MS};

    protected byte[] sectorBuffer;
    protected int bufferIndex;
    protected int bufferSize;
    protected boolean isWriteOperation;
    protected boolean multiSector;

    protected boolean drqActive;
    protected int drqDelayCount;
    protected static final int DRQ_DELAY_TICKS = 2;

    protected Drive[] drives = new Drive[4];
    protected int selectedDrive = 0;
    protected int selectedSide = 0;
    protected boolean motorOn = false;
    protected int driveControlReg = 0;

    protected boolean debug = false;

    public WD2793() {
        super("WD2793 Floppy Disk Controller");
        reset();
    }

    public WD2793(int cycleDivider) {
        super("WD2793 Floppy Disk Controller");
        this.cycleDivider = cycleDivider;
        reset();
    }

    public void setDrive(int index, Drive drive) {
        if (index >= 0 && index < 4) drives[index] = drive;
    }

    public Drive getDrive(int index) {
        return (index >= 0 && index < 4) ? drives[index] : null;
    }

    public Drive getSelectedDrive() {
        return (selectedDrive >= 0 && selectedDrive < 4) ? drives[selectedDrive] : null;
    }

    public void setDriveControl(int value) {
        driveControlReg = value;
        selectedDrive = value & 0x01;
        selectedSide = ((value & 0x04) != 0) ? 0 : 1;
        motorOn = (value & 0x08) != 0;
        Drive drive = getSelectedDrive();
        if (drive != null) drive.setHead(selectedSide);
    }

    public int getDriveControl() {
        return driveControlReg;
    }

    public boolean isBusy() {
        return (statusReg & STATUS_BUSY) != 0;
    }

    public boolean isDataRequestActive() {
        return drqActive;
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    // ========================================================================
    // Port I/O
    // ========================================================================

    public int readPort(int port) {
        switch (port & 7) {
            case 0:
                return readStatus();
            case 1:
                return trackReg & 0xFF;
            case 2:
                return sectorReg & 0xFF;
            case 3:
                return readData();
            case 4:
                return driveControlReg & 0xFF;
            default:
                return 0xFF;
        }
    }

    public void writePort(int port, int value) {
        value &= 0xFF;
        switch (port & 7) {
            case 0:
                writeCommand(value);
                break;
            case 1:
                if ((statusReg & STATUS_BUSY) == 0) trackReg = value;
                break;
            case 2:
                if ((statusReg & STATUS_BUSY) == 0) sectorReg = value;
                break;
            case 3:
                writeData(value);
                break;
            case 4:
                setDriveControl(value);
                break;
        }
    }

    protected int readStatus() {
        int result = statusReg;
        Drive drive = getSelectedDrive();
        boolean isTypeI = (commandReg & 0x80) == 0 || (commandReg & 0xF0) == 0xD0;

        if (isTypeI) {
            result &= ~(STATUS_INDEX | STATUS_TRACK_00 | STATUS_HEAD_LOADED);
            if (drive != null && drive.getCylinder() == 0) result |= STATUS_TRACK_00;
            result |= STATUS_HEAD_LOADED;
        } else {
            result &= ~STATUS_DRQ;
            if (drqActive) result |= STATUS_DRQ;
        }

        if (drive == null || !drive.isReady() || !motorOn) result |= STATUS_NOT_READY;
        else result &= ~STATUS_NOT_READY;

        if (drive != null && drive.isWriteProtected()) result |= STATUS_WRITE_PROTECT;
        else result &= ~STATUS_WRITE_PROTECT;

        return result & 0xFF;
    }

    protected void writeCommand(int cmd) {
        commandReg = cmd;
        if ((cmd & 0xF0) == 0xD0) {
            forceInterrupt(cmd);
            return;
        }
        if ((statusReg & STATUS_BUSY) != 0) return;

        statusReg = STATUS_BUSY;
        drqActive = false;
        drqDelayCount = 0;

        int cmdHigh = cmd & 0xF0;
        if (cmdHigh <= 0x70) executeTypeI(cmd);
        else if (cmdHigh >= 0x80 && cmdHigh <= 0xB0) executeTypeII(cmd);
        else executeTypeIII(cmd);
    }

    protected void executeTypeI(int cmd) {
        stepRate = stepRates[cmd & 0x03];
        int targetTrack = currentTrack;
        switch (cmd & 0xF0) {
            case 0x00:
                targetTrack = 0;
                trackReg = 0;
                currentTrack = 0;
                break;
            case 0x10:
                targetTrack = dataReg;
                break;
            case 0x20:
            case 0x30:
                targetTrack = currentTrack + stepDirection;
                break;
            case 0x40:
            case 0x50:
                stepDirection = 1;
                targetTrack = currentTrack + 1;
                break;
            case 0x60:
            case 0x70:
                stepDirection = -1;
                targetTrack = currentTrack - 1;
                break;
        }
        if (targetTrack < 0) targetTrack = 0;
        if (targetTrack > 85) targetTrack = 85;

        int steps = Math.abs(targetTrack - currentTrack);
        int seekTime = steps * stepRate;
        if ((cmd & 0x04) != 0 && steps > 0) seekTime += HEAD_SETTLE;
        if (seekTime < TICKS_PER_MS) seekTime = TICKS_PER_MS;

        currentTrack = targetTrack;
        if ((cmd & 0x10) != 0 || (cmd & 0xF0) == 0x00 || (cmd & 0xF0) == 0x10)
            trackReg = currentTrack;

        Drive drive = getSelectedDrive();
        if (drive != null) {
            drive.setCylinder(currentTrack);
            drive.setActive(true);
        }
        state = STATE_SEEKING;
        tickCount = seekTime;
    }

    protected void executeTypeII(int cmd) {
        isWriteOperation = (cmd & 0x20) != 0;
        multiSector = (cmd & 0x10) != 0;
        Drive drive = getSelectedDrive();
        if (drive == null || !drive.isReady() || !motorOn) {
            statusReg = STATUS_NOT_READY;
            state = STATE_IDLE;
            return;
        }
        drive.setActive(true);
        drive.setCylinder(trackReg);
        drive.setHead(selectedSide);
        startSectorTransfer();
    }

    protected void startSectorTransfer() {
        Drive drive = getSelectedDrive();
        if (drive == null) {
            statusReg |= STATUS_RNF;
            finishCommand();
            return;
        }
        if (isWriteOperation) {
            sectorBuffer = new byte[512];
            bufferIndex = 0;
            bufferSize = 512;
            state = STATE_WRITING;
            drqActive = true;
        } else {
            sectorBuffer = drive.getSector(trackReg, selectedSide, sectorReg, 2);
            if (sectorBuffer == null) {
                statusReg |= STATUS_RNF;
                finishCommand();
                return;
            }
            bufferIndex = 0;
            bufferSize = sectorBuffer.length;
            state = STATE_READING;
            dataReg = sectorBuffer[bufferIndex++] & 0xFF;
            drqActive = true;
        }
    }

    protected void executeTypeIII(int cmd) {
        Drive drive = getSelectedDrive();
        if (drive == null || !drive.isReady() || !motorOn) {
            statusReg = STATUS_NOT_READY;
            state = STATE_IDLE;
            return;
        }

        switch (cmd & 0xF0) {
            case 0xC0: // READ ADDRESS
                drive.setCylinder(trackReg);
                drive.setHead(selectedSide);
                int[] id = drive.getNextSectorID();
                if (id == null || id.length < 4) {
                    statusReg |= STATUS_RNF;
                    finishCommand();
                    return;
                }
                // C, H, R, N and two CRC bytes. The BIOS relies on CHRN.
                sectorBuffer =
                        new byte[] {(byte) id[0], (byte) id[1], (byte) id[2], (byte) id[3], 0, 0};
                sectorReg = id[0] & 0xFF;
                bufferIndex = 0;
                bufferSize = sectorBuffer.length;
                state = STATE_READING;
                dataReg = sectorBuffer[bufferIndex++] & 0xFF;
                drqActive = true;
                break;

            default:
                // Do not leave BUSY asserted for unsupported track commands.
                finishCommand();
                break;
        }
    }

    protected void forceInterrupt(int cmd) {
        state = STATE_IDLE;
        statusReg &= ~STATUS_BUSY;
        drqActive = false;
        drqDelayCount = 0;
        tickCount = 0;
    }

    protected int readData() {
        int result = dataReg;
        if (state == STATE_READING && drqActive) {
            drqActive = false;
            if (bufferIndex < bufferSize) {
                dataReg = sectorBuffer[bufferIndex++] & 0xFF;
                drqDelayCount = DRQ_DELAY_TICKS;
            } else {
                if (multiSector) {
                    sectorReg++;
                    startSectorTransfer();
                } else finishCommand();
            }
        }
        return result & 0xFF;
    }

    protected void writeData(int value) {
        dataReg = value & 0xFF;
        if (state == STATE_WRITING && drqActive) {
            drqActive = false;
            if (bufferIndex < bufferSize) {
                sectorBuffer[bufferIndex++] = (byte) value;
                if (bufferIndex >= bufferSize) {
                    writeSectorToDisk();
                    if (multiSector) {
                        sectorReg++;
                        startSectorTransfer();
                    } else finishCommand();
                } else {
                    drqDelayCount = DRQ_DELAY_TICKS;
                }
            }
        }
    }

    protected void writeSectorToDisk() {
        Drive drive = getSelectedDrive();
        if (drive != null && sectorBuffer != null)
            drive.writeSector(trackReg, selectedSide, sectorReg, 2, sectorBuffer);
    }

    protected void finishCommand() {
        statusReg &= ~STATUS_BUSY;
        drqActive = false;
        drqDelayCount = 0;
        state = STATE_IDLE;
        tickCount = 0;
    }

    @Override
    public void cycle() {
        if (++cycleCounter < cycleDivider) return;
        cycleCounter = 0;
        if (tickCount > 0) {
            tickCount--;
            if (tickCount == 0 && state == STATE_SEEKING) finishCommand();
        }
        if (drqDelayCount > 0) {
            drqDelayCount--;
            if (drqDelayCount == 0) drqActive = true;
        }
    }

    @Override
    public void reset() {
        statusReg = 0;
        commandReg = 0;
        trackReg = 0;
        sectorReg = 1;
        dataReg = 0;
        state = STATE_IDLE;
        tickCount = 0;
        cycleCounter = 0;
        currentTrack = 0;
        stepDirection = 1;
        bufferIndex = 0;
        bufferSize = 0;
        sectorBuffer = null;
        drqActive = false;
        drqDelayCount = 0;
        motorOn = false;
        selectedDrive = 0;
        selectedSide = 0;
        driveControlReg = 0;
        for (int i = 0; i < 4; i++) {
            if (drives[i] != null) {
                drives[i].setActive(false);
                drives[i].resetSector();
            }
        }
    }

    // ========================================================================
    // HIGH-LEVEL SECTOR API
    // ========================================================================

    public boolean isDiskInserted(int driveNum) {
        if (driveNum < 0 || driveNum >= 4 || drives[driveNum] == null) return false;
        return drives[driveNum].isReady();
    }

    public boolean hasDiskChanged(int driveNum) {
        if (driveNum < 0 || driveNum >= 4 || drives[driveNum] == null) return true;
        return drives[driveNum].hasDiskChanged();
    }

    public DiscImage getDiscImage(int driveNum) {
        if (driveNum < 0 || driveNum >= 4 || drives[driveNum] == null) return null;
        return drives[driveNum].getDisc(0);
    }

    /** Convert LBA to CHS using actual disk geometry. */
    protected int[] lbaToCHS(int driveNum, int logicalSector) {
        DiscImage disc = getDiscImage(driveNum);
        if (disc == null) return null;

        int spt = disc.getSectorCount(0, 0);
        if (spt <= 0) spt = 9;
        int sides = disc.getSectorCount(0, 1) > 0 ? 2 : 1;

        int sectorsPerCyl = spt * sides;
        int track = logicalSector / sectorsPerCyl;
        int rem = logicalSector % sectorsPerCyl;
        int head = rem / spt;
        int sector = (rem % spt) + 1;

        return new int[] {track, head, sector};
    }

    public byte[] readSectorsLBA(int driveNum, int logicalSector, int count) {
        if (driveNum < 0 || driveNum >= 4 || drives[driveNum] == null) return null;
        Drive drive = drives[driveNum];
        if (!drive.isReady()) return null;
        DiscImage disc = getDiscImage(driveNum);
        if (disc == null) return null;

        byte[] result = new byte[count * 512];

        for (int i = 0; i < count; i++) {
            int[] chs = lbaToCHS(driveNum, logicalSector + i);
            if (chs == null) return null;

            // The high-level Disk-BIOS path addresses logical sectors and must
            // not depend on the WD2793's current mechanical head position.
            byte[] data = disc.readSector(chs[0], chs[1], chs[0], chs[1], chs[2], 2);
            if (data == null) return null;

            int len = Math.min(data.length, 512);
            System.arraycopy(data, 0, result, i * 512, len);
        }

        return result;
    }

    public boolean writeSectorsLBA(int driveNum, int logicalSector, int count, byte[] data) {
        if (driveNum < 0 || driveNum >= 4 || drives[driveNum] == null) return false;
        Drive drive = drives[driveNum];
        if (!drive.isReady()) return false;
        DiscImage disc = getDiscImage(driveNum);
        if (disc == null) return false;

        for (int i = 0; i < count; i++) {
            int[] chs = lbaToCHS(driveNum, logicalSector + i);
            if (chs == null) return false;

            byte[] sectorData = new byte[512];
            int srcOff = i * 512;
            int copyLen = Math.min(512, data.length - srcOff);
            if (copyLen > 0) System.arraycopy(data, srcOff, sectorData, 0, copyLen);

            disc.writeSector(chs[0], chs[1], chs[0], chs[1], chs[2], 2, sectorData);
        }
        return true;
    }
}
