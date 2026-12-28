/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      NEC uPD765AC-2 Floppy Controller Emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.storage.floppy;

import jemu.core.*;
import jemu.core.device.*;

/** NEC uPD765AC-2 Floppy Controller Emulation. */
public class UPD765A extends Device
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

    // Controller-clock periods at 4 MHz: DD MFM transfers one byte every
    // 32 us (250 kbit/s); FM transfers one byte every 64 us.
    protected static final int READ_TIME_FM = 64 * 4;
    protected static final int READ_TIME_MFM = 32 * 4;
    protected static final int POLL_TIME = 1024 * 8;
    protected static final int ROTATION_SPEED = 300;

    // ?? Action states ???????????????????????????????????????????????????
    protected static final int POLL = 0;
    protected static final int SEEK = 1;
    protected static final int READ_ID = 2;
    protected static final int RESULT = 3;
    protected static final int READ = 4;
    protected static final int WRITE = 5;

    // ?? Command parameter counts ????????????????????????????????????????
    protected static final int[] CMD_PARAMS = {
        0, 0, 8, 2, 1, 8, 8, 1, 0, 8, 1, 0, 8, 5, 0, 2,
        0, 8, 0, 0, 0, 0, 0, 0, 0, 8, 0, 0, 0, 8, 0, 0
    };

    // ?? Main Status Register bits ???????????????????????????????????????
    protected static final int COMMAND_BUSY = 0x10;
    protected static final int EXEC_MODE = 0x20;
    protected static final int DATA_IN_OUT = 0x40;
    protected static final int REQ_MASTER = 0x80;

    // ?? Status Register 0 bits ??????????????????????????????????????????
    protected static final int ST0_NORMAL = 0x00;
    protected static final int ST0_ABNORMAL = 0x40;
    protected static final int ST0_INVALID = 0x80;
    protected static final int ST0_READY_CHANGE = 0xc0;
    protected static final int ST0_NOT_READY = 0x08;
    protected static final int ST0_EQUIP_CHECK = 0x10;
    protected static final int ST0_SEEK_END = 0x20;

    // ?? Status Register 1 bits ??????????????????????????????????????????
    protected static final int ST1_MISSING_ADDR = 0x01;
    protected static final int ST1_NOT_WRITABLE = 0x02;
    protected static final int ST1_NO_DATA = 0x04;
    protected static final int ST1_OVERRUN = 0x10;
    protected static final int ST1_DATA_ERROR = 0x20;
    protected static final int ST1_END_CYL = 0x80;

    // ?? Status Register 3 bits ??????????????????????????????????????????
    protected static final int ST3_TWO_SIDE = 0x08;
    protected static final int ST3_TRACK_0 = 0x10;
    protected static final int ST3_READY = 0x20;
    protected static final int ST3_WRITE_PROT = 0x40;

    // ?? Instance fields ?????????????????????????????????????????????????
    protected int command;
    protected int action;
    protected int[] params = new int[8];
    protected int pcount = 0;
    protected int pindex = 0;
    protected int[] result = new int[7];
    protected int rindex = 0;
    protected int rcount = 0;
    protected Drive drive;
    protected int offset;
    protected byte[] buffer;
    protected int count;
    protected int next;
    /** Seek stepping runs independently of command/data execution. */
    protected int seekNext;

    protected int status;
    protected int data;

    protected int cycleRate;
    protected int countPoll, countStep, countFM, countMFM, countTrack;

    protected Drive[] drives = new Drive[4];
    protected int[] pcn = new int[4];
    protected int[] ncn = new int[4];
    protected int[] dir = new int[4];
    protected int[] max = new int[4];
    protected int[] st0 = new int[4];
    protected boolean[] ready = new boolean[4];

    protected Device interruptDevice;
    protected int interruptMask;
    /** FDC response latency in controller ticks; avoids zero-time IRQ races. */
    protected int interruptDelay;

    protected boolean interruptWaiting;
    protected static final int INTERRUPT_DELAY = 64;

    protected boolean overrun;
    /** Specify ND: the CPU services each execution-phase byte directly. */
    protected boolean nonDma;
    /** Real uPD765 non-DMA behaviour: INTRQ pulses for every transferred byte. */
    protected boolean perByteInterrupt;

    // ?? Motor timeout for sound ?????????????????????????????????????????
    protected int motorTimeout = 0;
    protected static final int MOTOR_TIMEOUT_CYCLES = 2000000; // ~2 seconds at 1MHz

    public UPD765A(int clocksPerCycle) {
        super("NEC uPD765AC-2 Floppy Controller");
        switch (clocksPerCycle) {
            case 1:
            case 2:
            case 4:
            case 8:
                cycleRate = clocksPerCycle;
                break;
            default:
                throw new RuntimeException("ClocksPerCycle should be 1, 2, 4 or 8");
        }
        countPoll = POLL_TIME / cycleRate;
        countFM = READ_TIME_FM / cycleRate;
        countMFM = READ_TIME_MFM / cycleRate;
        countTrack = 60000000 / cycleRate / ROTATION_SPEED;
        reset();
    }

    public void setInterruptDevice(Device device, int mask) {
        interruptDevice = device;
        interruptMask = mask;
    }

    protected void raiseInterrupt() {
        if (interruptDevice != null) {
            // A real uPD765 needs time between accepting a command/sector and
            // asserting INTRQ.  In particular the PCW arms a wait immediately
            // after the last command byte; a zero-time result would be
            // consumed by the 300 Hz handler before that waiter is visible.
            interruptWaiting = true;
            interruptDelay = INTERRUPT_DELAY;
        }
    }

    protected void clearInterrupt() {
        interruptWaiting = false;
        interruptDelay = 0;
        if (interruptDevice != null) {
            interruptDevice.clearInterrupt(interruptMask);
        }
    }

    public void setDrive(int index, Drive value) {
        Drive oldDrive = drives[index];
        drives[index] = value;

        if (oldDrive != value) {
            diskChanged(index);
        }
    }

    public Drive getDrive(int index) {
        return drives[index];
    }

    /** Call this when a disk is inserted, removed, or changed in a drive. */
    public void diskChanged(int driveIndex) {
        ready[driveIndex] = false;
        st0[driveIndex] = ST0_READY_CHANGE | ST0_NOT_READY | driveIndex;

        if (drive == drives[driveIndex] && action != POLL && action != SEEK) {
            abortCurrentOperation();
        }
    }

    protected void abortCurrentOperation() {
        if ((status & EXEC_MODE) != 0) {
            status = REQ_MASTER;
            action = POLL;
            next = count + countPoll;
            buffer = null;
            if (drive != null) {
                drive.setActive(false);
            }
            // Stop all sounds on abort
            stopAllSounds();
        }
        pcount = 0;
        pindex = 0;
        rcount = 0;
        rindex = 0;
    }

    /** Stop all FDC-related sounds. */
    protected void stopAllSounds() {
        Samples.MOTOR.stop();
        Samples.SEEK.stop();
        Samples.SEEKBACK.stop();
        Samples.TRACK.stop();
    }

    /** Start motor sound and reset timeout. */
    protected void startMotor() {
        // Commands renew the timeout; they must not rewind a running motor.
        Samples.MOTOR.loop();
        motorTimeout = MOTOR_TIMEOUT_CYCLES;
    }

    /** Keep motor running (reset timeout). */
    protected void keepMotorRunning() {
        motorTimeout = MOTOR_TIMEOUT_CYCLES;
    }

    /**
     * Sound hook for a completed data transfer. Kept as a separate overridable method because
     * Aleste and other machines may provide a different floppy-transfer sound while using the same
     * uPD765A core.
     */
    protected void playTransferSound() {
        // Reading/writing magnetic data does not move the head. Playing a
        // step sample here produces artificial rattling on every transfer.
    }

    // ????????????????????????????????????????????????????????????????????
    //  Reset
    // ????????????????????????????????????????????????????????????????????

    @Override
    public final void reset() {
        // Stop all sounds on reset
        stopAllSounds();
        clearInterrupt();

        command = 0;
        pindex = 0;
        pcount = 0;
        rindex = 0;
        rcount = 0;

        buffer = null;
        offset = 0;
        data = 0;
        overrun = false;
        nonDma = false;
        interruptDelay = 0;
        interruptWaiting = false;

        status = REQ_MASTER;

        count = 0;
        seekNext = 0;
        countStep = 16 * 8000 / cycleRate;
        action = POLL;
        next = countPoll;
        motorTimeout = 0;

        for (int i = 0; i < 4; i++) {
            ncn[i] = pcn[i];
            dir[i] = 0;
            max[i] = 0;
            st0[i] = ST0_INVALID;
            ready[i] = (drives[i] != null && drives[i].isReady());
        }

        if (drive != null) {
            drive.setActive(false);
            drive = null;
        }
    }

    /** Soft reset - for disk change. */
    public void softReset() {
        abortCurrentOperation();

        for (int i = 0; i < 4; i++) {
            if (drives[i] != null) {
                diskChanged(i);
            }
        }
    }

    // ????????????????????????????????????????????????????????????????????
    //  Port I/O
    // ????????????????????????????????????????????????????????????????????

    @Override
    public final int readPort(int port) {
        boardRegisters.transfer(1);
        if ((port & 0x01) == 0) {
            return status;
        } else {
            if ((status & (EXEC_MODE | REQ_MASTER)) == REQ_MASTER && rcount > 0) {
                if (rindex == 0) {
                    clearInterrupt();
                }
                data = result[rindex++];
                if (--rcount == 0) {
                    status &= ~(COMMAND_BUSY | DATA_IN_OUT);
                }
            } else if (action == READ && (status & REQ_MASTER) != 0) {
                // In non-DMA mode the uPD765 keeps INTRQ asserted throughout
                // execution.  The PCW NMI handler drains the sector after the
                // single execution-phase edge; the line drops with the first
                // result byte, not with every data byte.
                status &= ~REQ_MASTER;
                overrun = false;
                if (perByteInterrupt && interruptDevice != null) {
                    interruptDevice.clearInterrupt(interruptMask);
                }
            }
            return data & 0xFF;
        }
    }

    @Override
    public final void writePort(int port, int value) {
        boardRegisters.transfer(-1);
        if ((port & 0x01) != 0) {
            data = value;

            if ((status & (REQ_MASTER | DATA_IN_OUT)) == REQ_MASTER) {
                if ((status & EXEC_MODE) != 0) {
                    status &= ~REQ_MASTER;
                    overrun = false;
                    if (perByteInterrupt && interruptDevice != null) {
                        interruptDevice.clearInterrupt(interruptMask);
                    }
                } else if ((status & COMMAND_BUSY) == 0) {
                    command = value;
                    int cmd5 = value & 0x1f;
                    status |= COMMAND_BUSY;
                    pindex = 0;
                    pcount = CMD_PARAMS[cmd5];

                    if (pcount == 0) {
                        status |= DATA_IN_OUT;
                        result[rindex = 0] = ST0_INVALID;
                        rcount = 1;

                        if (cmd5 == 0x08) {
                            senseInterruptStatus();
                        }
                    }
                } else {
                    params[pindex++] = value;
                    if (--pcount == 0) {
                        executeCommand();
                    }
                }
            }
        }
    }

    // ????????????????????????????????????????????????????????????????????
    //  Command dispatch
    // ????????????????????????????????????????????????????????????????????

    protected final void executeCommand() {
        int cmd5 = command & 0x1f;
        switch (cmd5) {
            case 0x02:
                readTrack();
                break;
            case 0x03:
                specify();
                break;
            case 0x04:
                senseDrive();
                break;
            case 0x05:
                writeSector();
                break;
            case 0x06:
                readSector();
                break;
            case 0x07:
                seek(0, 77);
                break;
            case 0x09:
                writeSector();
                break;
            case 0x0a:
                readID();
                break;
            case 0x0c:
                readSector();
                break;
            case 0x0f:
                seek(params[1], -1);
                break;
            default:
                invalidCommand();
                break;
        }
    }

    protected final void invalidCommand() {
        status |= DATA_IN_OUT;
        status &= ~COMMAND_BUSY;
        result[rindex = 0] = ST0_INVALID;
        rcount = 1;
    }

    // ????????????????????????????????????????????????????????????????????
    //  Sense Interrupt Status (0x08)
    // ????????????????????????????????????????????????????????????????????

    protected final void senseInterruptStatus() {
        int seeking = -1;
        for (int drv = 0; drv < 4; drv++) {
            if (st0[drv] == ST0_INVALID) continue;
            // A new seek replaces the previous completion for that drive.
            // Its unit/head bits alone are not a completion notification.
            if ((st0[drv] & 0xf8) == 0) {
                seeking = drv;
                continue;
            }
            result[0] = st0[drv];
            st0[drv] = ST0_INVALID;
            result[1] = pcn[drv];
            status &= ~(1 << drv);
            rcount = 2;
            return;
        }
        // Match the reference's pending-seek response; do not consume it
        // or clear the drive-busy bit before the head arrives.
        if (seeking >= 0) {
            result[0] = 0;
            result[1] = pcn[seeking];
            rcount = 2;
        }
    }
    // ????????????????????????????????????????????????????????????????????
    //  Specify (0x03)
    // ????????????????????????????????????????????????????????????????????

    protected final void specify() {
        countStep = (16 - (params[0] >> 4)) * 8000 / cycleRate;
        // The low bit of HLT/ND selects non-DMA execution.  The PCW's BIOS
        // uses this mode: the gate array routes the resulting byte requests
        // to the Z80's FDC interrupt path rather than a DMA controller.
        nonDma = (params[1] & 0x01) != 0;
        status &= ~(COMMAND_BUSY | DATA_IN_OUT);
    }

    // ????????????????????????????????????????????????????????????????????
    //  Sense Drive Status (0x04)
    // ????????????????????????????????????????????????????????????????????

    protected final void senseDrive() {
        int select = params[0] & 0x07;
        int drv = select & 0x03;
        drive = drives[drv];
        if (drive != null) {
            if (drive.isReady()) {
                select |= ST3_READY;
                ready[drv] = true;
            }
            if (drive.getCylinder() == 0) select |= ST3_TRACK_0;
            if (drive.getSides() == 2) select |= ST3_TWO_SIDE;
            if (drive.isWriteProtected()) select |= ST3_WRITE_PROT;
        }
        result[rindex = 0] = select;
        rcount = 1;
        status |= DATA_IN_OUT;
    }

    // ????????????????????????????????????????????????????????????????????
    //  Seek / Recalibrate
    // ????????????????????????????????????????????????????????????????????

    protected final void seek(int cyl, int steps) {
        int drv = params[0] & 3;
        max[drv] = steps;
        ncn[drv] = cyl;
        st0[drv] = params[0] & 7;
        status &= ~COMMAND_BUSY;
        drive = drives[drv];
        if (drive == null) {
            seekEnd(drv, ST0_ABNORMAL | ST0_NOT_READY);
        } else if (pcn[drv] == cyl) {
            seekEnd(drv, ST0_NORMAL);
        } else {
            startMotor();
            status |= 1 << drv;
            dir[drv] = pcn[drv] < cyl ? 1 : -1;
            updateSeekSounds();
            if (seekNext == 0) seekNext = count + countStep;
            if (action == POLL) action = SEEK;
        }
    }

    protected final void seekStep() {
        for (int drv = 0; drv < 4; drv++) {
            if (dir[drv] == 0) continue;
            int step = dir[drv];
            pcn[drv] += step;
            if (drives[drv] != null && drives[drv].step(step)) pcn[drv] = 0;
            if (pcn[drv] == ncn[drv]) {
                seekEnd(drv, ST0_NORMAL);
            } else if (--max[drv] == 0) {
                ncn[drv] = pcn[drv];
                seekEnd(drv, ST0_ABNORMAL | ST0_EQUIP_CHECK);
            }
        }
        seekNext = (dir[0] | dir[1] | dir[2] | dir[3]) == 0 ? 0 : count + countStep;
    }

    protected void updateSeekSounds() {
        boolean forward = false, backward = false;
        for (int direction : dir) {
            forward |= direction > 0;
            backward |= direction < 0;
        }
        if (forward) Samples.SEEK.loop();
        else Samples.SEEK.stop();
        if (backward) Samples.SEEKBACK.loop();
        else Samples.SEEKBACK.stop();
    }

    protected final void seekEnd(int drv, int status0) {
        boolean moved = dir[drv] != 0;
        st0[drv] = (st0[drv] & 4) | status0 | ST0_SEEK_END | drv;
        dir[drv] = 0;
        updateSeekSounds();
        if (moved) Samples.TRACK.play();
        raiseInterrupt();
        if ((dir[0] | dir[1] | dir[2] | dir[3]) == 0) {
            seekNext = 0;
            // Finishing a seek must not replace an in-flight read/write event.
            if (action == SEEK) {
                action = POLL;
                next = count + countPoll;
            }
        }
    }
    // ????????????????????????????????????????????????????????????????????
    //  Poll
    // ????????????????????????????????????????????????????????????????????

    protected final void poll() {
        for (int drv = 0; drv < 4; drv++) {
            boolean rdy = drives[drv] != null && drives[drv].isReady();
            if (rdy != ready[drv]) {
                ready[drv] = rdy;
                st0[drv] = ST0_READY_CHANGE | (rdy ? 0 : ST0_NOT_READY) | drv;
            }
        }
        next = count + countPoll;
    }

    // ????????????????????????????????????????????????????????????????????
    //  Common setup
    // ????????????????????????????????????????????????????????????????????

    protected final boolean setupResult() {
        int select = params[0] & 0x07;
        int drv = select & 0x03;
        drive = drives[drv];
        result[rindex = 0] = select | ST0_ABNORMAL;
        result[1] = ST1_NO_DATA | ST1_MISSING_ADDR;
        result[2] = 0;
        rcount = 2;
        if (drive != null && drive.isReady()) {
            drive.setHead(select >> 2);
            drive.setActive(true);
            ready[drv] = true;

            // Start motor for read/write operations
            startMotor();

            return true;
        } else {
            result[0] |= ST0_NOT_READY;
            status |= DATA_IN_OUT;
            return false;
        }
    }

    // ????????????????????????????????????????????????????????????????????
    //  Read ID (0x0A)
    // ????????????????????????????????????????????????????????????????????

    protected final void readID() {
        if (setupResult()) {
            action = READ_ID;
            status ^= REQ_MASTER | DATA_IN_OUT;
            next = count + (1200 / cycleRate);
        }
    }

    protected final void getNextID() {
        int[] id = drive.getNextSectorID();
        if (id != null) {
            result[0] &= ~ST0_ABNORMAL;
            result[1] = 0;
            result[2] = 0;
            result[3] = id[0];
            result[4] = id[1];
            result[5] = id[2];
            result[6] = id[3];
            rcount = 7;
        } else {
            drive.setActive(false);
        }
        status |= REQ_MASTER;
        raiseInterrupt();
        action = POLL;
        next = count + countPoll;

        // Keep motor running during ID reads
        keepMotorRunning();
    }

    // ????????????????????????????????????????????????????????????????????
    //  Read Sector
    // ????????????????????????????????????????????????????????????????????

    protected final void readSector() {
        if (setupResult()) getNextSector(READ);
    }

    protected final void readTrack() {
        if (setupResult()) {
            drive.resetSector();
            getNextSector(READ);
        }
    }

    // ????????????????????????????????????????????????????????????????????
    //  Write Sector
    // ????????????????????????????????????????????????????????????????????

    protected final void writeSector() {
        if (setupResult()) {
            if (drive.isWriteProtected()) {
                result[0] = (params[0] & 0x07) | ST0_ABNORMAL;
                result[1] = ST1_NOT_WRITABLE;
                result[2] = 0;
                result[3] = params[1];
                result[4] = params[2];
                result[5] = params[3];
                result[6] = params[4];
                rcount = 7;
                status |= DATA_IN_OUT;
                raiseInterrupt();
                drive.setActive(false);
                return;
            }
            getNextSector(WRITE);
        }
    }

    // ????????????????????????????????????????????????????????????????????
    //  Sector handling
    // ????????????????????????????????????????????????????????????????????

    protected final void getNextSector(int direction) {
        buffer = drive.getSector(params[1], params[2], params[3], params[4]);

        if (buffer != null) {
            boardMedia.transfer(buffer.length);
            offset = 0;
            action = direction;
            overrun = false;

            // Keep motor running during data transfer
            keepMotorRunning();

            if (direction == READ) {
                status = (status & ~REQ_MASTER) | DATA_IN_OUT | EXEC_MODE;
            } else {
                buffer = buffer.clone();
                status = (status & ~DATA_IN_OUT) | REQ_MASTER | EXEC_MODE;
            }
            next = count + (800 / cycleRate);
            data = -1;
            if (nonDma && direction == WRITE) {
                // ND execution is serviced by the PCW's FDC interrupt/NMI
                // path rather than by a DMA controller.
                if (interruptDevice != null) interruptDevice.setInterrupt(interruptMask);
            }
        } else {
            status &= ~(REQ_MASTER | DATA_IN_OUT);
            action = RESULT;
            next = count + countTrack;
        }
    }

    /**
     * Assert terminal count for the sector currently in the execution phase. The PCW gates this
     * through port F8 after each sector even when the command's EOT field names a later sector.
     */
    public final void terminalCount() {
        if (action != READ && action != WRITE) {
            return;
        }
        // A non-DMA host can assert TC immediately after writing the last
        // byte, before its scheduled byte slot consumes the data register.
        if (action == WRITE
                && !overrun
                && data >= 0
                && buffer != null
                && offset == buffer.length - 1) {
            buffer[offset++] = (byte) data;
            data = -1;
            drive.writeSector(params[1], params[2], params[3], params[4], buffer);
            boardMedia.transfer(-buffer.length);
        }
        status = (status | REQ_MASTER | DATA_IN_OUT) & ~EXEC_MODE;
        result[0] = params[0] & 0x07;
        result[1] = 0;
        result[2] = 0;
        result[3] = params[1];
        result[4] = params[2];
        // The 765 reports the CHRN it would search for next.  The PCW
        // uses this result to advance its one-sector-at-a-time XBIOS loop.
        result[5] = (params[3] + 1) & 0xff;
        result[6] = params[4];
        rcount = 7;
        raiseInterrupt();
        if (drive != null) {
            drive.setActive(false);
        }
        action = POLL;
        next = count + countPoll;
    }

    protected final void resultReady() {
        status = (status | REQ_MASTER | DATA_IN_OUT) & ~EXEC_MODE;
        result[0] = (params[0] & 0x07) | ST0_ABNORMAL;
        result[1] = ST1_NO_DATA | ST1_MISSING_ADDR;
        result[2] = 0;
        result[3] = params[1];
        result[4] = params[2];
        result[5] = params[3];
        result[6] = params[4];
        rcount = 7;
        raiseInterrupt();
        if (drive != null) drive.setActive(false);
        action = POLL;
        next = count + countPoll;
    }

    // ????????????????????????????????????????????????????????????????????
    //  Read/Write byte execution
    // ????????????????????????????????????????????????????????????????????

    protected final void readSectorByte() {
        if (overrun) {
            endBuffer(READ, true);
        } else if (offset == buffer.length) {
            endBuffer(READ, false);
        } else {
            data = buffer[offset++] & 0xFF;
            overrun = true;
            next = count + ((command & 0x40) != 0 ? countMFM : countFM);
            status |= REQ_MASTER;
            // In ND mode the interrupt means the data register is ready,
            // not merely that sector search has started. PCW NMI handlers
            // consume the first byte without polling RQM again.
            if (nonDma && (perByteInterrupt || offset == 1) && interruptDevice != null) {
                interruptDevice.setInterrupt(interruptMask);
            }

            // Keep motor running
            keepMotorRunning();
        }
    }

    protected final void writeSectorByte() {
        if (overrun) {
            endBuffer(WRITE, true);
        } else if (offset == buffer.length) {
            drive.writeSector(params[1], params[2], params[3], params[4], buffer);
            boardMedia.transfer(-buffer.length);
            endBuffer(WRITE, false);
        } else {
            if (data == -1) {
                overrun = true;
            } else {
                buffer[offset++] = (byte) data;
                data = -1;
                // The final byte completes the sector. Requesting another byte
                // here falsely reports overrun at EOT on non-DMA writers.
                if (offset == buffer.length) {
                    drive.writeSector(params[1], params[2], params[3], params[4], buffer);
                    boardMedia.transfer(-buffer.length);
                    endBuffer(WRITE, false);
                    return;
                }
                overrun = true;
            }
            next = count + ((command & 0x40) != 0 ? countMFM : countFM);
            status |= REQ_MASTER;
            if (nonDma && perByteInterrupt && interruptDevice != null) {
                interruptDevice.setInterrupt(interruptMask);
            }

            // Keep motor running
            keepMotorRunning();
        }
    }

    // ????????????????????????????????????????????????????????????????????
    //  End of sector buffer
    // ????????????????????????????????????????????????????????????????????

    protected final void endBuffer(int direction, boolean hadOverrun) {
        if (hadOverrun) {
            status = (status | REQ_MASTER | DATA_IN_OUT) & ~EXEC_MODE;
            result[0] = (params[0] & 0x07) | ST0_ABNORMAL;
            result[1] = ST1_OVERRUN;
            result[2] = 0;
            result[3] = params[1];
            result[4] = params[2];
            result[5] = params[3];
            result[6] = params[4];
            rcount = 7;
            raiseInterrupt();
            action = POLL;
            next = count + countPoll;
            if (drive != null) drive.setActive(false);
            return;
        }

        if (params[3] == params[5]) {
            // Transfer complete
            status = (status | REQ_MASTER | DATA_IN_OUT) & ~EXEC_MODE;
            result[0] = (params[0] & 0x07);
            result[1] = 0;
            result[2] = 0;
            result[3] = params[1];
            result[4] = params[2];
            // The 765 returns the next CHRN after a completed transfer,
            // including the normal EOT path (not only an explicit TC).
            result[5] = (params[3] + 1) & 0xff;
            result[6] = params[4];
            rcount = 7;
            raiseInterrupt();
            action = POLL;
            next = count + countPoll;
            if (drive != null) drive.setActive(false);

            // Play the transfer sound through the overridable machine hook.
            playTransferSound();
        } else {
            // More sectors to transfer
            params[3] = (params[3] + 1) & 0xff;
            getNextSector(direction);
        }
    }

    // ????????????????????????????????????????????????????????????????????
    //  Cycle
    // ????????????????????????????????????????????????????????????????????

    @Override
    public final void cycle() {
        if (interruptWaiting && interruptDelay > 0 && --interruptDelay == 0) {
            interruptWaiting = false;
            if (interruptDevice != null) {
                interruptDevice.setInterrupt(interruptMask);
            }
        }
        // Handle motor timeout
        if (motorTimeout > 0) {
            motorTimeout--;
            if (motorTimeout == 0) {
                // Motor timeout - stop motor sound
                Samples.MOTOR.stop();
            }
        }

        ++count;
        if (seekNext != 0 && count == seekNext) seekStep();
        if (count == next) {
            switch (action) {
                case SEEK:
                    next = count + countPoll;
                    break;
                case POLL:
                    poll();
                    break;
                case READ_ID:
                    getNextID();
                    break;
                case READ:
                    readSectorByte();
                    break;
                case WRITE:
                    writeSectorByte();
                    break;
                case RESULT:
                    resultReady();
                    break;
            }
        }
    }
}
