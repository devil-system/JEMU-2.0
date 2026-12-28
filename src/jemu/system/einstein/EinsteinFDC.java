/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TC01 WD1770 at its 1MHz timing base (4 CPU clocks per controller tick).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.einstein;

import jemu.core.device.storage.floppy.WD1770;
/** TC01 WD1770 at its 1MHz timing base (4 CPU clocks per controller tick). */
public final class EinsteinFDC extends WD1770 {
    private boolean selected, motorWasOn;
    private long reads, writes;
    private int rotation, trackTransfer;

    public void cycle() {
        if (++rotation == 800000) rotation = 0;
        super.cycle();
        if ((status & STATUS_MOTOR_ON) == 0 && (command & 0x80) == 0) status &= ~STATUS_SPIN_UP;
    }

    public void reset() {
        super.reset();
        trackTransfer = rotation = 0;
        motorWasOn = false;
    }

    protected int getStatus() {
        int value = super.getStatus();
        if ((command & 0x80) == 0
                && selected
                && getSelectedDrive() != null
                && getSelectedDrive().isReady()
                && (status & STATUS_MOTOR_ON) != 0
                && rotation < 8000) value |= STATUS_INDEX;
        return value;
    }

    public EinsteinFDC() {
        super(4);
    }

    public void driveSelect(int bits) {
        selected = (bits & 15) != 0;
        int d = 0;
        for (int i = 0; i < 4; i++) if ((bits & (1 << i)) != 0) d = i;
        selectDrive(d, (bits >> 4) & 1);
        if (getSelectedDrive() != null) getSelectedDrive().setHead((bits >> 4) & 1);
    }

    protected void executeCommand(int value) {
        motorWasOn = (status & STATUS_MOTOR_ON) != 0;
        if (!selected && (value & 0xf0) != 0xd0) {
            command = value;
            status = STATUS_NOT_FOUND;
            setInterrupt(true);
            return;
        }
        super.executeCommand(value);
    }

    protected void executeTypeI(int cmd) {
        if (motorWasOn) status |= STATUS_MOTOR_ON;
        super.executeTypeI(cmd);
    }

    protected void executeTypeII(int cmd) {
        if (motorWasOn) status |= STATUS_MOTOR_ON;
        super.executeTypeII(cmd);
    }

    protected void executeTypeIII(int cmd) {
        if (motorWasOn) status |= STATUS_MOTOR_ON;
        if ((cmd & 0xf0) < 0xe0) {
            super.executeTypeIII(cmd);
            return;
        }
        if (getSelectedDrive() == null || !getSelectedDrive().isReady()) {
            status |= STATUS_NOT_FOUND;
            finishCommand();
            return;
        }
        getSelectedDrive().setHead(selectedHead);
        getSelectedDrive().setActive(true);
        if ((status & STATUS_MOTOR_ON) == 0 && (cmd & 8) == 0) {
            mode = MODE_SPIN_UP;
            count = MOTOR_ON_DELAY;
        } else {
            status |= STATUS_MOTOR_ON;
            startSectorSearch();
        }
    }

    protected void finishCommand() {
        trackTransfer = 0;
        super.finishCommand();
        if ((command & 0x80) == 0 && (status & STATUS_MOTOR_ON) != 0) status |= STATUS_SPIN_UP;
        if (Boolean.getBoolean("einstein.trace"))
            System.out.printf("FDC finish cmd=%02x status=%02x%n", command, status);
    }

    protected void startSectorTransfer() {
        if ((command & 0xf0) >= 0xe0) {
            if (getSelectedDrive() == null
                    || !(getSelectedDrive().getDisc(3) instanceof EinsteinDisk)) {
                status |= STATUS_NOT_FOUND;
                finishCommand();
                return;
            }
            trackTransfer = command & 0xf0;
            EinsteinDisk disk = (EinsteinDisk) getSelectedDrive().getDisc(3);
            writing = trackTransfer == 0xf0;
            if (writing && getSelectedDrive().isWriteProtected()) {
                status |= STATUS_WRITE_PROTECT;
                finishCommand();
                return;
            }
            sectorBuffer =
                    writing
                            ? new byte[6250]
                            : disk.readTrack(getSelectedDrive().getCylinder(), selectedHead);
            bufferIndex = 0;
            bufferSize = sectorBuffer.length;
            multiSector = false;
            mode = writing ? MODE_WRITE : MODE_READ;
            setDataRequest(true);
            count = BYTE_TIME * 10;
            return;
        }
        super.startSectorTransfer();
        if (mode == MODE_WRITE && sectorBuffer != null) bufferSize = sectorBuffer.length;
        if (mode == MODE_READ && sectorBuffer != null && bufferSize > 6) reads++;
    }

    protected void writeSectorToDisk() {
        if (trackTransfer == 0xf0) {
            EinsteinDisk disk = (EinsteinDisk) getSelectedDrive().getDisc(3);
            if (!disk.formatTrack(getSelectedDrive().getCylinder(), selectedHead, sectorBuffer))
                status |= STATUS_CRC_ERROR;
        } else super.writeSectorToDisk();
        writes++;
    }

    public void writePort(int port, int value) {
        boolean crc =
                (port & 3) == 3
                        && trackTransfer == 0xf0
                        && mode == MODE_WRITE
                        && (value & 255) == 0xf7;
        if (crc) bufferSize--;
        super.writePort(port, value);
        if (crc && mode == MODE_WRITE) count = BYTE_TIME * 2;
    }

    protected void forceInterrupt(int cmd) {
        trackTransfer = 0;
        super.forceInterrupt(cmd);
    }

    public long getReadCount() {
        return reads;
    }

    public long getWriteCount() {
        return writes;
    }
}
