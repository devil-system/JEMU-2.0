/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Sam Fdc hardware component for SAM Coupe.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.samcoupe;

import jemu.core.device.storage.floppy.Drive;

/**
 * VL1772-02 floppy controller, 1:1 port of SimCoupe Base/Drive.cpp (Simon Owen, GPL): same
 * registers, status bits and lazy command execution (ExecuteNext on status read while BUSY without
 * DRQ), which is what the SAM ROM boot driver relies on. Backing store is a JEMU Drive/DiscImage
 * (raw MGT layout), so track caches and simulated read errors of the reference are not needed.
 */
final class SamFdc implements jemu.core.device.MediaBusActivity.Source {
    private final transient jemu.core.device.MediaBusActivity boardMedia =
            new jemu.core.device.MediaBusActivity();

    public jemu.core.device.MediaBusActivity getMediaBusActivity() {
        return boardMedia;
    }

    /* status bits (VL1772.h) */
    static final int BUSY = 0x01,
            DRQ = 0x02,
            TRACK00 = 0x04,
            LOST_DATA = 0x04,
            CRC_ERROR = 0x08,
            SEEK_ERROR = 0x10,
            RECORD_NOT_FOUND = 0x10,
            SPIN_UP = 0x20,
            DELETED_DATA = 0x20,
            WRITE_FAULT = 0x20,
            WRITE_PROTECT = 0x40,
            MOTOR_ON = 0x80;

    /* commands */
    private static final int RESTORE = 0x00,
            SEEK = 0x10,
            STEP_OUT_UPD = 0x70,
            READ_1SECTOR = 0x80,
            READ_MSECTOR = 0x90,
            WRITE_1SECTOR = 0xa0,
            WRITE_MSECTOR = 0xb0,
            READ_ADDRESS = 0xc0,
            READ_TRACK = 0xe0,
            WRITE_TRACK = 0xf0,
            FORCE_INTERRUPT = 0xd0,
            CMD_MASK = 0xf0;
    private static final int CMD_FLAG_SPINUP = 0x08,
            CMD_FLAG_MULTIPLE = 0x10,
            CMD_FLAG_DIR = 0x20,
            CMD_FLAG_STEPDIR = 0x40,
            CMD_FLAG_UPDATE = 0x10;

    /** motor stays on for ~2 s (10 revolutions at 300 rpm) after activity */
    private static final int MOTOR_TIMEOUT_FRAMES = 100;

    private Drive drive;

    private int command, status, cylReg = 0xff, sectorReg = 1, dataReg;
    private boolean dirOut;
    private int cyl, head, sectorIndex;
    private byte[] buffer = new byte[0];
    private int bufferPos;
    private int statusReadsWithData;
    private int dataStatus;
    private int state;
    private int motorOffFrames;
    private int statusReads;

    void setDrive(Drive d) {
        if (drive != null && drive != d) drive.setActive(false);
        this.drive = d;
        if (drive != null) drive.setActive(motorOn());
    }

    /** fresh seek state so the ROM's boot path re-steps from track 0 */
    void bootReset() {
        cyl = 0;
        cylReg = 0;
        command = 0;
        status &= MOTOR_ON;
        state = 0;
        bufferPos = 0;
    }

    void reset() {
        command = 0;
        status = 0;
        motorOffFrames = 0;
        if (drive != null) drive.setActive(false);
        cylReg = 0xff;
        sectorReg = 1;
        dataReg = 0;
        dirOut = false;
        bufferPos = 0;
        dataStatus = 0;
        sectorIndex = 0;
        head = 0;
        state = 0;
    }

    boolean motorOn() {
        return (status & MOTOR_ON) != 0;
    }

    /** Called once per video frame (motor timeout). */
    void frameEnd() {
        if (motorOffFrames != 0 && --motorOffFrames == 0) {
            status &= ~MOTOR_ON;
            if (drive != null) drive.setActive(false);
        }
    }

    private void modifyStatus(int set, int reset) {
        if ((set & MOTOR_ON) != 0) {
            motorOffFrames = MOTOR_TIMEOUT_FRAMES;
        }
        status |= set;
        status &= ~reset;
        // Use JEMU's shared DriveListener path for the UI activity LEDs.
        if (drive != null) drive.setActive(motorOn());
    }

    private void modifyReadStatus() {
        if ((dataStatus & ~CRC_ERROR) != 0) {
            modifyStatus(dataStatus, BUSY);
        } else {
            modifyStatus(DRQ, 0);
        }
    }

    /* ------------------------- sector access ------------------------- */

    private int[] getId(int index) {
        if (drive == null) {
            return null;
        }
        jemu.core.device.storage.floppy.DiscImage disc =
                drive.getDisc(head == 0 ? Drive.HEAD_0 : Drive.HEAD_1);
        if (disc == null || index >= disc.getSectorCount(cyl, head)) {
            return null;
        }
        return disc.getSectorID(cyl, head, index);
    }

    private byte[] readData(int index, int[] id) {
        jemu.core.device.storage.floppy.DiscImage disc =
                drive.getDisc(head == 0 ? Drive.HEAD_0 : Drive.HEAD_1);
        byte[] data = disc.readSector(cyl, head, id[0], id[1], id[2], id[3]);
        if (data != null) boardMedia.transfer(data.length);
        return data;
    }

    private void writeData(int index, int[] id, byte[] data) {
        jemu.core.device.storage.floppy.DiscImage disc =
                drive.getDisc(head == 0 ? Drive.HEAD_0 : Drive.HEAD_1);
        disc.writeSector(cyl, head, id[0], id[1], id[2], id[3], data);
        boardMedia.transfer(-data.length);
    }

    private boolean findSector() {
        sectorIndex = 0;
        for (int wrap = 0; wrap < 2; ) {
            int[] id = getId(sectorIndex);
            if (id == null) {
                wrap++;
                sectorIndex = 0;
                continue;
            }
            if (id[0] == cylReg && id[2] == sectorReg) {
                return true;
            }
            sectorIndex++;
        }
        return false;
    }

    private void executeNext() {
        jemu.core.device.storage.floppy.DiscImage disc =
                drive == null ? null : drive.getDisc(head == 0 ? Drive.HEAD_0 : Drive.HEAD_1);
        if (disc == null) {
            return; /* no media: command stays BUSY, like
                     * SimCoupe's Drive::ExecuteNext */
        }
        switch (command & CMD_MASK) {
            case READ_1SECTOR:
            case READ_MSECTOR:
                {
                    if (findSector()) {
                        int[] id = getId(sectorIndex);
                        byte[] data = readData(sectorIndex, id);
                        dataStatus = 0;
                        buffer = data != null ? data : new byte[0];
                        bufferPos = 0;
                        modifyReadStatus();
                    } else {
                        modifyStatus(RECORD_NOT_FOUND, BUSY);
                    }
                    break;
                }
            case WRITE_1SECTOR:
            case WRITE_MSECTOR:
                {
                    if (state == 0) {
                        if (findSector()) {
                            if (drive != null && drive.isWriteProtected()) {
                                modifyStatus(WRITE_PROTECT, BUSY);
                            } else {
                                int[] id = getId(sectorIndex);
                                buffer = new byte[128 << (id[3] & 3)];
                                bufferPos = 0;
                                modifyStatus(DRQ, 0);
                                state++;
                            }
                        } else {
                            modifyStatus(RECORD_NOT_FOUND, BUSY);
                        }
                    } else {
                        modifyStatus(0, BUSY);
                    }
                    break;
                }
            case READ_ADDRESS:
                {
                    int[] id = getId(sectorIndex++);
                    if (id == null && sectorIndex != 0) {
                        sectorIndex = 0;
                        id = getId(sectorIndex++);
                    }
                    if (id != null) {
                        sectorReg = id[0];
                        buffer =
                                new byte[] {
                                    (byte) id[0], (byte) id[1], (byte) id[2], (byte) id[3], 0, 0
                                };
                        bufferPos = 0;
                        modifyStatus(DRQ, 0);
                    } else {
                        modifyStatus(RECORD_NOT_FOUND, BUSY);
                        bufferPos = 0;
                    }
                    break;
                }
            case READ_TRACK:
                {
                    /* raw track dump: concatenated sector payloads; SAM tools
                     * that format via WRITE_TRACK only need the handshake */
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    for (int i = 0; ; i++) {
                        int[] id = getId(i);
                        if (id == null) {
                            break;
                        }
                        byte[] sd = readData(i, id);
                        if (sd != null) {
                            bos.write(sd, 0, sd.length);
                        }
                    }
                    buffer = bos.size() > 0 ? bos.toByteArray() : new byte[0];
                    bufferPos = 0;
                    modifyReadStatus();
                    break;
                }
            case WRITE_TRACK:
                {
                    /* accept a whole raw track and drop it (no formatter support
                     * needed, but the DRQ handshake must not wedge) */
                    buffer = new byte[6250];
                    bufferPos = 0;
                    modifyStatus(DRQ, 0);
                    state++;
                    break;
                }
            default:
                break;
        }
    }

    /* ---------------------------- registers -------------------------- */

    int in(int port) {
        if ((status & (BUSY | DRQ)) == BUSY) {
            executeNext();
        }
        switch (port & 3) {
            default:
            case 0:
                {
                    if ((command & CMD_MASK) <= STEP_OUT_UPD) {
                        int s = status;
                        if (cyl == 0) {
                            s |= TRACK00;
                            cylReg = 0;
                        }
                        if (drive != null && drive.getDisc(Drive.HEAD_0) != null) {
                            if (drive.isWriteProtected()) {
                                s |= WRITE_PROTECT;
                            }
                            if ((command & CMD_FLAG_SPINUP) == 0) {
                                s |= SPIN_UP;
                            }
                            if ((status & MOTOR_ON) != 0 && (++statusReads % 1024) == 0) {
                                s |= 0x02; /* INDEX_PULSE */
                            }
                        }
                        return s & 0xff;
                    }
                    if ((status & DRQ) != 0 && ++statusReadsWithData == 0x10) {
                        modifyStatus(LOST_DATA, BUSY | DRQ);
                        sectorIndex = 0;
                        statusReadsWithData = 0;
                    }
                    return status & 0xff;
                }
            case 1:
                return cylReg & 0xff;
            case 2:
                return sectorReg & 0xff;
            case 3:
                {
                    if ((status & DRQ) != 0 && bufferPos < buffer.length) {
                        dataReg = buffer[bufferPos++] & 0xff;
                        statusReadsWithData = 0;
                        if (bufferPos == buffer.length) {
                            modifyStatus(0, BUSY | DRQ);
                            switch (command & CMD_MASK) {
                                case READ_ADDRESS:
                                    break;
                                case READ_TRACK:
                                    modifyStatus(RECORD_NOT_FOUND, 0);
                                    break;
                                case READ_1SECTOR:
                                    modifyStatus(dataStatus, 0);
                                    break;
                                case READ_MSECTOR:
                                    modifyStatus(dataStatus, 0);
                                    if (dataStatus == 0) {
                                        sectorReg = (sectorReg + 1) & 0xff;
                                        if (findSector()) {
                                            int[] id = getId(sectorIndex);
                                            byte[] data = readData(sectorIndex, id);
                                            dataStatus = 0;
                                            buffer = data != null ? data : new byte[0];
                                            bufferPos = 0;
                                            modifyStatus(BUSY, 0);
                                            modifyReadStatus();
                                        }
                                    }
                                    break;
                                default:
                                    break;
                            }
                        }
                    }
                    return dataReg & 0xff;
                }
        }
    }

    void out(int port, int val) {
        head = (port >> 2) & 1;
        val &= 0xff;
        switch (port & 3) {
            case 0:
                {
                    int cmd = val & CMD_MASK;
                    if ((status & BUSY) != 0 && cmd != FORCE_INTERRUPT) {
                        return;
                    }
                    command = val;
                    statusReadsWithData = 0;
                    status &= MOTOR_ON;
                    modifyStatus(MOTOR_ON, 0);
                    state = 0;
                    switch (cmd) {
                        case RESTORE:
                            cylReg = cyl = 0;
                            break;
                        case SEEK:
                            dirOut = dataReg > cylReg;
                            cylReg = cyl = dataReg;
                            break;
                        case 0x20:
                        case 0x30:
                        case 0x40:
                        case 0x50:
                        case 0x60:
                        case 0x70:
                            if ((command & CMD_FLAG_STEPDIR) != 0) {
                                dirOut = (command & CMD_FLAG_DIR) != 0;
                            }
                            if (!dirOut) {
                                cyl++;
                            } else if (cyl > 0) {
                                cyl--;
                            }
                            if ((command & CMD_FLAG_UPDATE) != 0) {
                                cylReg = cyl;
                            }
                            break;
                        case READ_1SECTOR:
                        case READ_MSECTOR:
                        case WRITE_1SECTOR:
                        case WRITE_MSECTOR:
                        case READ_ADDRESS:
                        case READ_TRACK:
                            modifyStatus(BUSY, 0);
                            break;
                        case WRITE_TRACK:
                            modifyStatus(BUSY, 0);
                            break;
                        case FORCE_INTERRUPT:
                            status &= MOTOR_ON;
                            modifyStatus(MOTOR_ON, 0);
                            command = 0;
                            bufferPos = 0;
                            break;
                        default:
                            break;
                    }
                    break;
                }
            case 1:
                if ((status & BUSY) == 0) {
                    cylReg = val;
                }
                break;
            case 2:
                if ((status & BUSY) == 0) {
                    sectorReg = val;
                }
                break;
            case 3:
                {
                    dataReg = val;
                    if ((status & DRQ) != 0 && bufferPos < buffer.length) {
                        buffer[bufferPos++] = (byte) val;
                        statusReadsWithData = 0;
                        if (bufferPos == buffer.length) {
                            modifyStatus(0, BUSY | DRQ);
                            switch (command & CMD_MASK) {
                                case WRITE_TRACK:
                                    modifyStatus(0, 0);
                                    break;
                                case WRITE_1SECTOR:
                                case WRITE_MSECTOR:
                                    {
                                        writeData(sectorIndex, getId(sectorIndex), buffer);
                                        modifyStatus(
                                                drive != null && drive.isWriteProtected()
                                                        ? WRITE_PROTECT
                                                        : 0,
                                                0);
                                        if ((command & CMD_FLAG_MULTIPLE) != 0) {
                                            sectorReg = (sectorReg + 1) & 0xff;
                                            if (findSector()) {
                                                int[] id = getId(sectorIndex);
                                                buffer = new byte[128 << (id[3] & 3)];
                                                bufferPos = 0;
                                                modifyStatus(DRQ, 0);
                                            }
                                        }
                                        break;
                                    }
                                default:
                                    break;
                            }
                        }
                    }
                    break;
                }
            default:
                break;
        }
    }
}
