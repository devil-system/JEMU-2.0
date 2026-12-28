/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      WD1773/WD1793-style Floppy Disk Controller used by the TRS-80 Color Computer
 *               Disk Basic cartridge / CoCo 3 internal controller.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.coco;

import jemu.core.device.Device;
import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.storage.floppy.DiscImage;

/**
 * WD1773/WD1793-style Floppy Disk Controller used by the TRS-80 Color Computer Disk Basic cartridge
 * / CoCo 3 internal controller.
 *
 * <p>Registers (mapped to $FF4x on the CoCo):
 *
 * <pre>
 *   $FF40-$FF47  DSKREG (write-only control latch)
 *   $FF48        COMMAND (write) / STATUS (read)
 *   $FF49        TRACK
 *   $FF4A        SECTOR
 *   $FF4B        DATA
 * </pre>
 *
 * <p>Four possible drives are supported (0-3), single- or double-sided, with sector sizes
 * determined by the disc image (the CoCo mostly uses 256-byte sectors). Command timing is faked so
 * Disk Basic ROM routines complete almost immediately, which is sufficient for loading/booting .dsk
 * images via DLOADM, DIR, RUN, etc.
 */
public class CocoFDC extends Device {

    // Status bits
    public static final int S_BUSY = 0x01;
    public static final int S_DRQ = 0x02;
    public static final int S_INDEX = 0x02; // Type I reuse
    public static final int S_TRACK0 = 0x04;
    public static final int S_LOST_DATA = 0x04;
    public static final int S_CRC_ERROR = 0x08;
    public static final int S_RNF = 0x10; // record not found / seek error
    public static final int S_HEAD_LOADED = 0x20;
    public static final int S_WRITE_PROTECT = 0x40;
    public static final int S_NOT_READY = 0x80;

    // Type flags
    protected static final int STATE_IDLE = 0;
    protected static final int STATE_SEEKING = 1;
    protected static final int STATE_READING = 2;
    protected static final int STATE_WRITING = 3;

    protected int trackReg;
    protected int sectorReg;
    protected int dataReg;
    protected int statusReg;
    protected int commandReg;

    protected int state = STATE_IDLE;
    protected int currentTrack = 0;
    protected int stepDirection = 1;

    protected byte[] sectorBuffer;
    protected int bufferIndex;
    protected int bufferSize;
    protected boolean isWrite;
    protected boolean multiSector;
    protected boolean drqActive;

    protected Drive[] drives = new Drive[4];
    protected int selectedDrive = 0;
    protected boolean motorOn = false;
    protected boolean sideSelect = false; // false = side 0, true = side 1
    protected int dskreg = 0;

    protected boolean intrq;

    public CocoFDC() {
        super("CoCo WD1773 FDC");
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

    /**
     * Write to the DSKREG register ($FF48). bit 0-1: drive select bit 2: side select (1 = side 1, 0
     * = side 0) bit 3: motor enable (other bits control precomp / density; not emulated.)
     */
    public void writeDSKREG(int value) {
        dskreg = value & 0xFF;
        selectedDrive = 0;
        if ((value & 0x01) != 0) selectedDrive = 0;
        else if ((value & 0x02) != 0) selectedDrive = 1;
        else if ((value & 0x04) != 0) selectedDrive = 2;
        else if ((value & 0x40) != 0) selectedDrive = 3;
        sideSelect = (value & 0x40) != 0 && selectedDrive != 3;
        motorOn = (value & 0x08) != 0;
        Drive d = getSelectedDrive();
        if (d != null) d.setHead(sideSelect ? 1 : 0);
        if (debugTracer != null) debugTracer.trace(true, 8, value);
    }

    public int readDSKREG() {
        // $FF40 (the DSKREG / control latch) is a write-only 74LS273-style
        // register on the CoCo disk controller.  Reading $FF40-$FF47 returns
        // floating bus data (no FDC IC responds in that range).
        // Callers in CocoMemory already handle $FF40-$FF47 reads via
        // floatingRead() -- this method is only here for completeness and
        // should not be reached for read accesses.
        if (debugTracer != null) debugTracer.trace(false, 8, 0xFF);
        return 0xFF;
    }

    public boolean takeNmi() {
        if (intrq && (dskreg & 0x20) != 0) {
            intrq = false;
            return true;
        }
        return false;
    }

    /** Called every CPU cycle; commands complete instantaneously so no work needed. */
    public void cycle() {
        /* instant command completion keeps things simple */
    }

    public boolean isDiskInserted(int driveNum) {
        if (driveNum < 0 || driveNum >= 4 || drives[driveNum] == null) return false;
        return drives[driveNum].isReady();
    }

    public void insertDisc(int driveNum, DiscImage disc) {
        Drive d = getDrive(driveNum);
        if (d == null) return;
        if (disc instanceof CocoDiscImage) d.setSides(((CocoDiscImage) disc).getSides());
        d.setDisc(Drive.BOTH_HEADS, disc);
    }

    public boolean hasDisc() {
        Drive d = getSelectedDrive();
        return d != null && d.isReady();
    }

    // ====================================================================
    // Register access
    // ====================================================================

    public int readRegister(int addr) {
        int reg = addr & 0x0F;
        int result;
        switch (reg) {
            case 0x00:
                result = readStatus();
                break;
            case 0x01:
                result = trackReg & 0xFF;
                break;
            case 0x02:
                result = sectorReg & 0xFF;
                break;
            case 0x03:
                result = readData();
                break;
            default:
                result = 0xFF;
                break;
        }
        if (debugTracer != null) debugTracer.trace(false, reg, result);
        return result;
    }

    public void writeRegister(int addr, int value) {
        value &= 0xFF;
        int reg = addr & 0x0F;
        switch (reg) {
            case 0x00:
                writeCommand(value);
                break;
            case 0x01:
                trackReg = value;
                break; // allow writes any time
            case 0x02:
                sectorReg = value;
                break;
            case 0x03:
                writeData(value);
                break;
            default:
                break;
        }
        if (debugTracer != null) debugTracer.trace(true, reg, value);
    }

    /** Debug hook — called on every FDC register read/write. */
    public interface Tracer {
        void trace(boolean write, int reg, int value);
    }

    public Tracer debugTracer;

    protected int readStatus() {
        int s = statusReg & (S_LOST_DATA | S_CRC_ERROR | S_RNF | S_WRITE_PROTECT);
        int highNib = commandReg & 0xF0;
        boolean typeI = highNib <= 0x70 || highNib == 0xD0;
        Drive d = getSelectedDrive();
        boolean ready = d != null && d.isReady() && motorOn;
        if (!ready) s |= S_NOT_READY;
        if (state != STATE_IDLE) {
            // Command still in progress
            s |= S_BUSY;
            if (drqActive) s |= S_DRQ;
        } else if (typeI) {
            // After Type-I completion (restore/seek/step/step-in/step-out):
            //   S_BUSY = 0, S_HEAD_LOADED = 1 (head is loaded over disk),
            //   S_TRACK0 = 1 if cylinder == 0, S_INDEX pulses; S_NOT_READY
            //   clear when motor is on and drive present.  WD17xx always
            //   reports head-loaded after any seek-type command.
            if (d != null && d.getCylinder() == 0) s |= S_TRACK0;
            s |= S_HEAD_LOADED;
            // S_WRITE_PROTECT if the disc is write-protected (we don't emulate that).
        } else {
            // After Type II/III completion BUSY clears; DRQ also cleared.
            // Error bits remain set from the command.
        }
        intrq = false;
        return s & 0xFF;
    }

    protected void writeCommand(int cmd) {
        commandReg = cmd;
        if ((cmd & 0xF0) == 0xD0) {
            forceInterrupt(cmd);
            return;
        }
        if ((statusReg & S_BUSY) != 0) return;

        statusReg = S_BUSY;
        drqActive = false;
        intrq = false;

        int high = cmd & 0xF0;
        if (high <= 0x70) execTypeI(cmd);
        else if (high <= 0xB0) execTypeII(cmd);
        else execTypeIII(cmd);
    }

    protected void execTypeI(int cmd) {
        int target = currentTrack;
        switch (cmd & 0xF0) {
            case 0x00:
                target = 0;
                trackReg = 0;
                currentTrack = 0;
                break; // RESTORE
            case 0x10:
                target = dataReg;
                break; // SEEK
            case 0x20:
            case 0x30:
                target = currentTrack + stepDirection;
                break; // STEP
            case 0x40:
            case 0x50:
                stepDirection = +1;
                target = currentTrack + 1;
                break; // STEP-IN
            case 0x60:
            case 0x70:
                stepDirection = -1;
                target = currentTrack - 1;
                break; // STEP-OUT
        }
        if (target < 0) target = 0;
        if (target > 85) target = 85;
        currentTrack = target;
        if ((cmd & 0x10) != 0 || (cmd & 0xF0) == 0x00 || (cmd & 0xF0) == 0x10)
            trackReg = currentTrack;
        Drive d = getSelectedDrive();
        if (d != null) {
            d.setCylinder(currentTrack);
            d.setActive(true);
        }
        // Update track register to match actual cylinder (per WD spec)
        trackReg = currentTrack;
        finishCommand();
    }

    protected void execTypeII(int cmd) {
        isWrite = (cmd & 0x20) != 0;
        multiSector = (cmd & 0x10) != 0; // "spin multiple sectors" / E flag
        Drive d = getSelectedDrive();
        if (d == null || !d.isReady() || !motorOn) {
            statusReg = S_NOT_READY;
            finishCommand();
            return;
        }
        d.setActive(true);
        d.setCylinder(trackReg);
        d.setHead(sideSelect ? 1 : 0);
        startSectorTransfer();
    }

    protected void execTypeIII(int cmd) {
        // READ ADDRESS, READ TRACK, WRITE TRACK - not implemented
        finishCommand();
    }

    protected void forceInterrupt(int cmd) {
        state = STATE_IDLE;
        statusReg &= ~(S_BUSY | S_DRQ | S_RNF | S_CRC_ERROR);
        drqActive = false;
        intrq = (cmd & 0x0F) != 0;
    }

    protected void startSectorTransfer() {
        Drive d = getSelectedDrive();
        if (d == null) {
            statusReg |= S_RNF;
            finishCommand();
            return;
        }
        // Determine sector size: WD17xx uses N code 0=128,1=256,2=512,3=1024.
        // CoCo BASIC uses N=1 (256 bytes). If the disc image reports a
        // different size (e.g. 512) we use that instead.
        // Actually N is bit 4-3 in Type II/III: let's be practical - ask drive
        // for 256 bytes always (CoCo doesn't use other sizes).
        int ncode = 1; // 256 bytes
        if (!isWrite) {
            byte[] sec = d.getSector(trackReg, sideSelect ? 1 : 0, sectorReg, ncode);
            if (sec == null) {
                statusReg |= S_RNF;
                finishCommand();
                return;
            }
            sectorBuffer = sec;
            bufferSize = sec.length;
            bufferIndex = 0;
            state = STATE_READING;
            dataReg = sectorBuffer[bufferIndex++] & 0xFF;
            drqActive = true;
        } else {
            sectorBuffer = new byte[256];
            bufferIndex = 0;
            bufferSize = 256;
            state = STATE_WRITING;
            drqActive = true;
        }
    }

    protected int readData() {
        int v = dataReg;
        if (state == STATE_READING && drqActive) {
            drqActive = false;
            if (bufferIndex < bufferSize) {
                dataReg = sectorBuffer[bufferIndex++] & 0xFF;
                drqActive = true;
            } else {
                if (multiSector) {
                    sectorReg++;
                    startSectorTransfer();
                } else {
                    finishCommand();
                }
            }
        }
        return v & 0xFF;
    }

    protected void writeData(int value) {
        dataReg = value & 0xFF;
        if (state == STATE_WRITING && drqActive) {
            drqActive = false;
            if (bufferIndex < bufferSize) {
                sectorBuffer[bufferIndex++] = (byte) value;
                if (bufferIndex >= bufferSize) {
                    // commit sector
                    Drive d = getSelectedDrive();
                    if (d != null) {
                        d.writeSector(trackReg, sideSelect ? 1 : 0, sectorReg, 1, sectorBuffer);
                    }
                    if (multiSector) {
                        sectorReg++;
                        startSectorTransfer();
                    } else {
                        finishCommand();
                    }
                } else {
                    drqActive = true;
                }
            }
        }
    }

    protected void finishCommand() {
        statusReg &= ~S_BUSY;
        drqActive = false;
        state = STATE_IDLE;
        intrq = true;
    }

    public void reset() {
        statusReg = S_NOT_READY;
        commandReg = 0;
        trackReg = 0;
        sectorReg = 1;
        dataReg = 0;
        state = STATE_IDLE;
        currentTrack = 0;
        stepDirection = 1;
        sectorBuffer = null;
        bufferIndex = bufferSize = 0;
        isWrite = false;
        multiSector = false;
        drqActive = false;
        intrq = false;
        selectedDrive = 0;
        motorOn = false;
        sideSelect = false;
        dskreg = 0;
        for (int i = 0; i < 4; i++) {
            if (drives[i] != null) {
                drives[i].setActive(false);
                drives[i].setCylinder(0);
            }
        }
    }
}
