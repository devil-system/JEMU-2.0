/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Intel 8271 Floppy Controller Emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.storage.floppy;

import jemu.core.*;
import jemu.core.device.*;

/**
 * Intel 8271 Floppy Controller Emulation.
 *
 * @author Richard Wilson
 */
public class I8271 extends Device {

    public static final int NON_DMA_DRQ = 0x04;
    public static final int IRQ = 0x08;
    public static final int RESULT_FULL = 0x10;
    public static final int PARAM_FULL = 0x20;
    public static final int COMMAND_FULL = 0x40;
    public static final int COMMAND_BUSY = 0x80;

    protected static final int RESULT_MASK = ~(IRQ | RESULT_FULL);
    protected static final int DATA_MASK = ~(IRQ | NON_DMA_DRQ);
    protected static final int COMMAND_MASK = COMMAND_BUSY | COMMAND_FULL;

    protected static final int READ = 2;
    protected static final int WRITE = 1;
    protected static final int RESULT = 0;

    protected int status;
    protected int param;
    protected int result;
    protected int data;
    protected int reset;
    protected int mode = 0;

    protected int command; // Current command
    protected int action; // Current action
    protected int[] params = new int[7];
    protected int pcount = 0;
    protected int pindex = 0;
    protected boolean select0;
    protected boolean select1;
    protected Drive drive;
    protected int c, h, r, n; // Sector ID
    protected int sectors; // Number of sectors
    protected int offset; // Offset in sector
    protected int size; // Size of sector
    protected byte[] buffer; // Sector Buffer
    protected int count; // Cycle count for command processing
    protected boolean writeDataReady; // True when waiting for host to provide write byte

    protected Drive[] drives = new Drive[2];

    protected Device interruptDevice;
    protected int interruptMask;

    /** Creates a new instance of I8271 */
    public I8271() {
        super("Intel 8271 Floppy Controller");
    }

    public void setInterruptDevice(Device device, int mask) {
        interruptDevice = device;
        interruptMask = mask;
    }

    public void setDrive(int index, Drive drive) {
        drives[index] = drive;
    }

    public Drive getDrive(int index) {
        return drives[index];
    }

    protected final void setStatus(int value) {
        status = value;
        if (interruptDevice != null) {
            if ((status & IRQ) == 0) interruptDevice.clearInterrupt(interruptMask);
            else interruptDevice.setInterrupt(interruptMask);
        }
    }

    protected final void setResult(int value, int irq) {
        result = value;
        setStatus((status | RESULT_FULL | irq) & ~COMMAND_MASK);
    }

    public final int readPort(int port) {
        // CS on bit 2
        if ((port & 0x04) == 0) {
            switch (port) {
                case 0:
                    return status;
                case 1:
                    setStatus(status & RESULT_MASK);
                    int res = result;
                    result = 0;
                    return res;
                default:
                    return 0xff;
            }
        } else {
            setStatus(status & DATA_MASK);
            return data;
        }
    }

    public final void writePort(int port, int value) {
        if ((port & 0x04) == 0) {
            switch (port) {
                case 0:
                    if ((status & COMMAND_BUSY) == 0) setCommand(value);
                    break;
                case 1:
                    if (pindex < pcount) setParam(value);
                    break;
                case 2:
                    if (reset == 1 && value == 0) reset();
                    reset = value;
                    break;
            }
        } else {
            // Data register write - used for sector writes
            data = value & 0xff;
            if (writeDataReady && action == WRITE) {
                // Acknowledge: clear IRQ and DRQ first
                writeDataReady = false;
                setStatus(status & DATA_MASK);
                // Process the byte into the sector buffer
                writeSectorByte();
            } else {
                setStatus(status & DATA_MASK);
            }
        }
    }

    public final void reset() {
        count = pindex = pcount = mode = 0;
        writeDataReady = false;
        action = RESULT;
    }

    protected final void writeSpecial(int reg, int value) {
        switch (reg) {
            case 0x17:
                if ((value & 0xfc) == 0xc0) mode = value;
                break;
        }
    }

    protected final int readDriveStatus() {
        int result = 0x80;
        if (select0 && drives[0] != null) {
            if (drives[0].isReady()) result |= 0x04;
        }
        if (select1 && drives[1] != null) {
            if (drives[1].isReady()) result |= 0x40;
        }
        return result;
    }

    protected final void seek(int track) {
        if (select0 && drives[0] != null) drives[0].setCylinder(track);
        if (select1 && drives[1] != null) drives[1].setCylinder(track);
        count = 200;
    }

    protected final void readWriteVerify(int track, int sector, int length) {
        c = track;
        h = 0;
        r = sector;
        n = (length >> 5) & 0x07;
        sectors = length & 0x1f;
        drive = select1 ? drives[1] : drives[0];
        if (drive == null) error(0x10);
        else {
            drive.setCylinder(track);
            drive.setActive(true);
            if (sectors == 0) sectors = drive.getSectorCount();
            action = READ;
            count = 50;
        }
        status &= ~COMMAND_FULL;
    }

    /**
     * Start a write operation. Sets up sector parameters and schedules the first byte request via
     * cycle()/count rather than firing IRQ/DRQ immediately.
     */
    protected final void writeData(int track, int sector, int length) {
        c = track;
        h = 0;
        r = sector;
        n = (length >> 5) & 0x07;
        sectors = length & 0x1f;
        drive = select1 ? drives[1] : drives[0];
        if (drive == null) {
            error(0x10);
        } else if (drive.isWriteProtected()) {
            error(0x12);
        } else {
            drive.setCylinder(track);
            drive.setActive(true);
            if (sectors == 0) sectors = drive.getSectorCount();
            size = 128 << n;
            buffer = new byte[size];
            offset = 0;
            action = WRITE;
            writeDataReady = false;
            // First byte request will come through cycle() after count expires
            count = 50;
            status &= ~COMMAND_FULL;
        }
    }

    /**
     * Request the next write byte from the host by raising IRQ and DRQ. Called from cycle() when
     * count expires during a WRITE action.
     */
    protected final void requestWriteByte() {
        if (action != WRITE) return;
        writeDataReady = true;
        setStatus((status | IRQ | NON_DMA_DRQ) & ~COMMAND_FULL);
    }

    protected final void readSectorByte() {
        if (offset == 0) {
            buffer = drive.getSector(c, h, r++, n);
            if (buffer == null) {
                error(0x1e);
                return;
            }
            size = 128 << n;
            if (buffer.length < size) size = buffer.length;
        }
        data = buffer[offset++] & 0xff;
        status |= NON_DMA_DRQ;
        count = 50;
        if (offset >= size) {
            offset = 0;
            if (--sectors == 0) {
                action = RESULT;
                drive.setActive(false);
            }
        }
        setStatus(status | IRQ);
    }

    /**
     * Process one byte written by the host into the current sector buffer. Called when the host
     * writes to the data register during a write command. Does NOT immediately raise IRQ/DRQ -
     * instead sets count so that cycle() will call requestWriteByte() after a short delay,
     * producing a clean new NMI edge for each byte.
     */
    protected final void writeSectorByte() {
        buffer[offset++] = (byte) (data & 0xff);

        if (offset >= size) {
            // Sector complete - write it to disc
            byte[] sectorData = new byte[size];
            System.arraycopy(buffer, 0, sectorData, 0, size);
            drive.writeSector(c, h, r++, n, sectorData);
            offset = 0;

            if (--sectors == 0) {
                // All sectors written - complete command
                action = RESULT;
                count = 10;
                drive.setActive(false);
                return;
            }

            // Prepare buffer for next sector
            buffer = new byte[size];
        }

        // Schedule the next byte request through cycle()
        count = 50;
    }

    protected final void error(int error) {
        action = -error;
        count = 10;
        writeDataReady = false;
        if (drive != null) drive.setActive(false);
    }

    protected final void setCommand(int value) {
        command = value & 0x3f;
        System.out.println("FDC Command: " + Util.hex((byte) command));
        pindex = 0;
        writeDataReady = false;
        status |= COMMAND_MASK;
        if (value == 0x35) pcount = 4;
        else {
            select0 = (value & 0x40) != 0;
            select1 = (value & 0x80) != 0;
            switch (command) {
                case 0x0b:
                    pcount = 3;
                    break; // Write Data - Variable/Multi
                case 0x13:
                    pcount = 3;
                    break; // Read Data - Variable/Multi
                case 0x1f:
                    pcount = 3;
                    break; // Verify Data
                case 0x23:
                    pcount = 5;
                    break; // Format Track
                case 0x29:
                    pcount = 1;
                    break; // Seek

                case 0x2c:
                    setResult(readDriveStatus(), 0);
                    break; // Read Drive status

                case 0x3a:
                    pcount = 2;
                    break; // Write Special Register
                default:
                    status &= ~COMMAND_MASK; // Unknown command
            }
        }
    }

    protected final void setParam(int value) {
        params[pindex++] = value;
        if (pindex == pcount) {
            System.out.print("Command Params: ");
            for (int i = 0; i < pcount; i++) System.out.print(Util.hex((byte) params[i]) + " ");
            System.out.println();
            action = RESULT; // Only used when count set
            switch (command) {
                case 0x0b:
                    writeData(params[0], params[1], params[2]);
                    break; // Write Data
                case 0x13:
                    readWriteVerify(params[0], params[1], params[2]);
                    break; // Read Data
                case 0x1f:
                    readWriteVerify(params[0], params[1], params[2]);
                    break; // Verify
                case 0x23:
                    formatTrack(params[0], params[1], params[2], params[3], params[4]);
                    break; // Format
                case 0x29:
                    seek(params[0]);
                    status &= ~COMMAND_FULL;
                    break; // Seek
                case 0x35:
                    status &= ~COMMAND_MASK;
                    break; // Specify
                case 0x3a:
                    writeSpecial(params[0], params[1]);
                    status &= ~COMMAND_MASK;
                    break;
                default:
                    status &= ~COMMAND_MASK;
            }
            System.out.println("Status=" + Util.hex((byte) status) + ", count=" + count);
        }
    }

    /** Format a track with the given parameters. */
    protected final void formatTrack(int track, int gap3, int sizeAndSectors, int gap5, int gap1) {
        int sizeCode = (sizeAndSectors >> 5) & 0x07;
        int sectorCount = sizeAndSectors & 0x1f;
        drive = select1 ? drives[1] : drives[0];
        if (drive == null) {
            error(0x10);
            return;
        }
        if (drive.isWriteProtected()) {
            error(0x12);
            return;
        }
        drive.setCylinder(track);
        drive.setActive(true);
        int sectorSize = 128 << sizeCode;
        byte[] empty = new byte[sectorSize];
        for (int i = 0; i < sectorSize; i++) empty[i] = (byte) 0xE5;
        for (int s = 0; s < sectorCount; s++) {
            byte[] sectorData = new byte[sectorSize];
            System.arraycopy(empty, 0, sectorData, 0, sectorSize);
            drive.writeSector(track, 0, s, sizeCode, sectorData);
        }
        drive.setActive(false);
        action = RESULT;
        count = 200;
        status &= ~COMMAND_FULL;
        System.out.println(
                "Format track " + track + ": " + sectorCount + " sectors, size=" + sectorSize);
    }

    public final void cycle() {
        if (count > 0 && --count == 0) {
            switch (action) {
                case READ:
                    readSectorByte();
                    break;
                case WRITE:
                    requestWriteByte();
                    break;
                default:
                    setResult(action < 0 ? -action : 0, IRQ);
                    break;
            }
        }
    }
}
