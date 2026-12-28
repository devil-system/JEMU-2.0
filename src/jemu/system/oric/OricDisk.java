/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulation of the Oric Microdisc controller (WD1793 FDC + the Microdisc "systems
 *               register").
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.oric;

import jemu.core.cpu.MC6502;
import jemu.core.device.storage.floppy.DiscImage;
import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.storage.floppy.Samples;

/**
 * Emulation of the Oric Microdisc controller (WD1793 FDC + the Microdisc "systems register"). This
 * is a faithful port of the reference JOric disk model (which itself is based on Peter Gordon's
 * Oricutron disk emulation), adapted to JEMU's {@link Device} model and JEMU's {@link MC6502}.
 *
 * <p>Register map ($0310-$031B):
 *
 * <ul>
 *   <li>$0310-$0313 WD1793 command / track / sector / data registers
 *   <li>$0314-$0317 Microdisc status register (read returns INTRQ)
 *   <li>$0318-$031B DRQ value
 * </ul>
 *
 * <p>The disk image format is the standard Oric <code>MFM_DISK</code> image (IBM System 34 MFM
 * geometry: 40 tracks, 2 sides, 16/17 sectors, 256 bytes).
 */
public class OricDisk extends Drive implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    /** Keep the FDC independent from the VIA on MC6502's shared IRQ input. */
    static final int IRQ_SOURCE = 0x04;

    private static final int SR_IRQ_ENABLE = 0x01;
    private static final int SR_BASIC_ROM_DISABLE = 0x02;
    private static final int SR_DENSITY = 0x08;
    private static final int SR_SIDE = 0x10;
    private static final int SR_DRIVE = 0x60;
    private static final int SR_MD_ROM_SELECT = 0x80;

    private int status;
    private MC6502 cpu;
    private OricMemory memory;

    private boolean interruptRequest;
    private boolean dataRequest;

    private int side;
    private int drive;
    private int density;
    private int fddsClockDivisor;

    private MfmDiskImage diskImage;
    private WD1793 wd1793;

    // A 3-inch/5.25-inch double-density track rotates at 300 RPM. At the
    // Oric's 1 MHz bus clock this is 200,000 cycles per revolution; a 250
    // kbit/s MFM byte becomes available every 32 cycles.
    private static final int CYCLES_PER_REVOLUTION = 200_000;
    private static final int CYCLES_PER_MFM_BYTE = 32;
    private static final int MOTOR_IDLE_CYCLES = 2_000_000;
    private static final int HEAD_SETTLE_CYCLES = 15_000;
    private static final int[] STEP_RATE_CYCLES = {6_000, 12_000, 20_000, 30_000};
    private int rotationalCycle;
    private int motorIdleCycles;
    private boolean motorRunning;
    private int seekSoundDirection;
    private boolean longSeekSound;

    public OricDisk() {
        super(2);
        setName("Oric Microdisc WD1793 Drive");
        this.wd1793 = new WD1793();
    }

    public void setCpu(MC6502 cpu) {
        this.cpu = cpu;
    }

    public void setMemory(OricMemory memory) {
        this.memory = memory;
    }

    /** Inserts an Oric MFM disk image so it can be booted. */
    public void insertDisk(byte[] programData) {
        insertDisk("Oric disk", programData);
    }

    /** Inserts a named Oric MFM disk image and exposes it to the GUI drive API. */
    public void insertDisk(String imageName, byte[] programData) {
        this.diskImage = new MfmDiskImage(imageName, programData);
        setSides(Math.max(1, Math.min(2, diskImage.getNumOfSides())));
        setName("Oric Microdisc WD1793 Drive");
        setDisc(Drive.BOTH_HEADS, diskImage);
        Samples.INSERT.play();
        if (memory != null) {
            memory.setBasicRomDisabled(true);
            memory.setDiskRomEnabled(true);
        }
    }

    /** Ejects the mounted image and aborts any transfer currently in progress. */
    public void Eject() {
        diskImage = null;
        super.removeDisc();
        interruptRequest = false;
        dataRequest = false;
        lowerCpuIrq();
        wd1793 = new WD1793();
        stopMotor();
        setActive(false);
    }

    /** Java-style alias for callers that do not use the legacy capitalisation. */
    public void eject() {
        Eject();
    }

    @Override
    public void removeDisc() {
        Eject();
    }

    @Override
    public void reset() {
        lowerCpuIrq();
        status = 0;
        interruptRequest = false;
        dataRequest = false;
        wd1793 = new WD1793();
        rotationalCycle = 0;
        motorIdleCycles = 0;
        stopMotor();
        setCylinder(0);
        setHead(0);
        setActive(false);
    }

    // ------------------------------------------------------------------
    // Bus access ($0310-$031B)
    // ------------------------------------------------------------------
    public int readRegister(int address) {
        boardRegisters.transfer(1);
        switch (address) {
            case 0x0310:
            case 0x0311:
            case 0x0312:
            case 0x0313:
                return wd1793.read(address & 3);
            case 0x0314:
            case 0x0315:
            case 0x0316:
            case 0x0317:
                return interruptRequest ? 0x7F : 0xFF;
            case 0x0318:
            case 0x0319:
            case 0x031A:
            case 0x031B:
                return dataRequest ? 0x7F : 0xFF;
            default:
                return 0xFF;
        }
    }

    public void writeRegister(int address, int value) {
        boardRegisters.transfer(-1);
        value &= 0xFF;
        switch (address) {
            case 0x0310:
            case 0x0311:
            case 0x0312:
            case 0x0313:
                wd1793.write(address & 3, value);
                break;
            case 0x0314:
            case 0x0315:
            case 0x0316:
            case 0x0317:
                status = value;
                if (((value & SR_IRQ_ENABLE) != 0) && interruptRequest) {
                    raiseCpuIrq();
                } else {
                    lowerCpuIrq();
                }
                side = ((value & SR_SIDE) >> 4);
                drive = ((value & SR_DRIVE) >> 5);
                setHead(side);
                density = ((value & SR_DENSITY) >> 3);
                fddsClockDivisor = (1 << ((value & 0x0C) >> 2));
                if (memory != null) {
                    memory.setDiskRomEnabled((value & SR_MD_ROM_SELECT) == 0);
                    memory.setBasicRomDisabled((value & SR_BASIC_ROM_DISABLE) == 0);
                }
                break;
            case 0x0318:
            case 0x0319:
            case 0x031A:
            case 0x031B:
                dataRequest = true;
                break;
            default:
                break;
        }
    }

    // ------------------------------------------------------------------
    // IRQ / DRQ plumbing
    // ------------------------------------------------------------------
    private void raiseCpuIrq() {
        if (cpu != null) cpu.setIRQ(IRQ_SOURCE);
    }

    private void lowerCpuIrq() {
        if (cpu != null) cpu.clearIRQ(IRQ_SOURCE);
    }

    public void raisedIntrq() {
        interruptRequest = true;
        if ((status & SR_IRQ_ENABLE) != 0) raiseCpuIrq();
    }

    public void raisedDrq() {
        dataRequest = true;
    }

    public void loweredIntrq() {
        interruptRequest = false;
        lowerCpuIrq();
    }

    public void loweredDrq() {
        dataRequest = false;
    }

    /** Called once per machine cycle. */
    public void emulateCycle() {
        if (motorRunning) {
            if (++rotationalCycle >= CYCLES_PER_REVOLUTION) rotationalCycle = 0;
            if (motorIdleCycles > 0 && --motorIdleCycles == 0) stopMotor();
        }
        wd1793.emulateCycle();
    }

    private void startMotor() {
        motorIdleCycles = MOTOR_IDLE_CYCLES;
        if (!motorRunning) {
            motorRunning = true;
            Samples.MOTOR.loop();
        }
    }

    private void stopMotor() {
        motorRunning = false;
        motorIdleCycles = 0;
        Samples.MOTOR.stop();
        Samples.SEEK.stop();
        Samples.SEEKBACK.stop();
    }

    private void beginDriveActivity() {
        startMotor();
        setActive(diskImage != null && drive == 0);
    }

    private void finishDriveActivity() {
        setActive(false);
        motorIdleCycles = MOTOR_IDLE_CYCLES;
        Samples.SEEK.stop();
        Samples.SEEKBACK.stop();
        if (longSeekSound) {
            if (seekSoundDirection > 0) Samples.TRACK.play();
            else if (seekSoundDirection < 0) Samples.TRACKBACK.play();
        }
        seekSoundDirection = 0;
        longSeekSound = false;
    }

    private void startSeekSound(int oldTrack, int newTrack) {
        int distance = Math.abs(newTrack - oldTrack);
        seekSoundDirection = Integer.compare(newTrack, oldTrack);
        longSeekSound = distance > 1;
        if (distance == 1) {
            if (seekSoundDirection > 0) Samples.TRACK.play();
            else Samples.TRACKBACK.play();
        } else if (distance > 1) {
            if (seekSoundDirection > 0) Samples.SEEK.loop2();
            else Samples.SEEKBACK.loop2();
        }
    }

    private int cyclesUntilSector(MfmDiskImage.Sector sector, boolean idField, int settleCycles) {
        if (diskImage == null || sector == null) return Math.max(1, settleCycles);
        int byteOffset = diskImage.getTrackByteOffset(sector, idField);
        int targetCycle = Math.floorMod(byteOffset * CYCLES_PER_MFM_BYTE, CYCLES_PER_REVOLUTION);
        int projectedCycle = (rotationalCycle + settleCycles) % CYCLES_PER_REVOLUTION;
        int rotationalDelay = targetCycle - projectedCycle;
        if (rotationalDelay <= 0) rotationalDelay += CYCLES_PER_REVOLUTION;
        return settleCycles + rotationalDelay;
    }

    // ==================================================================
    // WD1793 FDC
    // ==================================================================
    class WD1793 {

        // status bits
        private static final int WSB_BUSY = 0, WSF_BUSY = (1 << WSB_BUSY);
        private static final int WSBI_PULSE = 1, WSFI_PULSE = (1 << WSBI_PULSE);
        private static final int WSB_DRQ = 1, WSF_DRQ = (1 << WSB_DRQ);
        private static final int WSBI_TRK0 = 2, WSFI_TRK0 = (1 << WSBI_TRK0);
        private static final int WSB_LOSTDAT = 2, WSF_LOSTDAT = (1 << WSB_LOSTDAT);
        private static final int WSB_CRCERR = 3, WSF_CRCERR = (1 << WSB_CRCERR);
        private static final int WSBI_SEEKERR = 4, WSFI_SEEKERR = (1 << WSBI_SEEKERR);
        private static final int WSB_RNF = 4, WSF_RNF = (1 << WSB_RNF);
        private static final int WSBI_HEADL = 5, WSFI_HEADL = (1 << WSBI_HEADL);
        private static final int WSBR_RECTYP = 5, WSFR_RECTYP = (1 << WSBR_RECTYP);
        private static final int WSB_NOTREADY = 7, WSF_NOTREADY = (1 << WSB_NOTREADY);

        private static final int COP_NUFFINK = 0;
        private static final int COP_READ_TRACK = 1;
        private static final int COP_READ_SECTOR = 2;
        private static final int COP_READ_SECTORS = 3;
        private static final int COP_WRITE_TRACK = 4;
        private static final int COP_WRITE_SECTOR = 5;
        private static final int COP_WRITE_SECTORS = 6;
        private static final int COP_READ_ADDRESS = 7;

        private int statusRegister, trackRegister, sectorRegister, dataRegister;
        private int commandRegister, currentTrack, currentSectorId, sectorType;
        private boolean lastStepIn;
        private int currentOperation;
        private MfmDiskImage.Sector currentSector;
        private int currentSectorLength, currentSectorOffset;
        private int delayedIrqCounter, delayedDrqCounter;
        private int delayedIrqStatus, delayedDrqStatus;
        private int crc;

        WD1793() {
            statusRegister = trackRegister = sectorRegister = dataRegister = 0;
            currentTrack = currentSectorId = 0;
            lastStepIn = false;
            currentOperation = COP_NUFFINK;
            delayedIrqCounter = delayedDrqCounter = 0;
            delayedIrqStatus = delayedDrqStatus = -1;
        }

        public void emulateCycle() {
            if (delayedIrqCounter > 0) {
                delayedIrqCounter--;
                if (delayedIrqCounter <= 0) {
                    delayedIrqCounter = 0;
                    if (delayedIrqStatus != -1) {
                        statusRegister = delayedIrqStatus;
                        delayedIrqStatus = -1;
                    }
                    raisedIntrq();
                    finishDriveActivity();
                }
            }
            if (delayedDrqCounter > 0) {
                delayedDrqCounter--;
                if (delayedDrqCounter <= 0) {
                    delayedDrqCounter = 0;
                    if (delayedDrqStatus != -1) {
                        statusRegister = delayedDrqStatus;
                        delayedDrqStatus = -1;
                    }
                    statusRegister |= WSF_DRQ;
                    raisedDrq();
                }
            }
        }

        public int calculateCRC(int crc, int value) {
            crc = ((crc >> 8) & 0xff) | (crc << 8);
            crc ^= value;
            crc ^= (crc & 0xff) >> 4;
            crc ^= (crc << 8) << 4;
            crc ^= ((crc & 0xff) << 4) << 1;
            return crc;
        }

        public int read(int address) {
            switch (address) {
                case 0:
                    loweredIntrq();
                    return statusRegister;
                case 1:
                    return trackRegister;
                case 2:
                    return sectorRegister;
                case 3:
                    switch (currentOperation) {
                        case COP_READ_SECTOR:
                        case COP_READ_SECTORS:
                            if (currentSector == null) {
                                statusRegister &= ~WSF_DRQ;
                                statusRegister |= WSF_RNF;
                                loweredDrq();
                                currentOperation = COP_NUFFINK;
                                finishDriveActivity();
                                break;
                            }
                            if (currentSectorOffset == 0) {
                                sectorType =
                                        (currentSector.read(currentSectorOffset++) == 0xf8)
                                                ? WSFR_RECTYP
                                                : 0x00;
                            }
                            dataRegister = currentSector.read(currentSectorOffset++);
                            crc = calculateCRC(crc, dataRegister);
                            statusRegister &= ~WSF_DRQ;
                            loweredDrq();

                            if (currentSectorOffset > currentSectorLength) {
                                if (currentOperation == COP_READ_SECTORS) {
                                    sectorRegister++;
                                    currentSectorOffset = 0;
                                    currentSector = findSector(sectorRegister);
                                    crc = 0xe295;
                                    if (currentSector == null) {
                                        delayedIrqCounter = 20;
                                        delayedIrqStatus = sectorType;
                                        currentOperation = COP_NUFFINK;
                                        statusRegister &= ~WSF_DRQ;
                                        loweredDrq();
                                        break;
                                    }
                                    delayedDrqCounter = cyclesUntilSector(currentSector, false, 0);
                                    break;
                                }
                                delayedIrqCounter = 32;
                                delayedIrqStatus = sectorType;
                                currentOperation = COP_NUFFINK;
                                statusRegister &= ~WSF_DRQ;
                                loweredDrq();
                            } else {
                                delayedDrqCounter = 32;
                            }
                            break;
                        case COP_READ_ADDRESS:
                            if (currentSector == null) {
                                statusRegister &= ~WSF_DRQ;
                                loweredDrq();
                                currentOperation = COP_NUFFINK;
                                finishDriveActivity();
                                break;
                            }
                            if (currentSectorOffset == 0) {
                                sectorRegister = currentSector.trackNum;
                            }
                            // A WD1793 READ ADDRESS returns the six bytes after
                            // the $FE ID address mark: C, H, R, N, CRC1, CRC2.
                            dataRegister = currentSector.idFieldByte(++currentSectorOffset);
                            statusRegister &= ~WSF_DRQ;
                            loweredDrq();
                            if (currentSectorOffset >= 6) {
                                delayedIrqCounter = 20;
                                delayedIrqStatus = 0;
                                currentOperation = COP_NUFFINK;
                            } else {
                                delayedDrqCounter = 32;
                            }
                            break;
                    }
                    return dataRegister;
            }
            return 0;
        }

        public void write(int address, int data) {
            switch (address) {
                case 0:
                    commandRegister = data;
                    loweredIntrq();
                    beginDriveActivity();
                    switch (data & 0xe0) {
                        case 0x00:
                            if ((data & 0x10) == 0) { // restore
                                statusRegister = WSF_BUSY;
                                if ((data & 8) != 0) statusRegister |= WSFI_HEADL;
                                seekTrack(0);
                                currentOperation = COP_NUFFINK;
                            } else { // seek
                                statusRegister = WSF_BUSY;
                                if ((data & 8) != 0) statusRegister |= WSFI_HEADL;
                                seekTrack(dataRegister);
                                currentOperation = COP_NUFFINK;
                            }
                            break;
                        case 0x20: // step
                            statusRegister = WSF_BUSY;
                            if ((data & 8) != 0) statusRegister |= WSFI_HEADL;
                            if (lastStepIn) seekTrack(currentTrack + 1);
                            else seekTrack(currentTrack > 0 ? currentTrack - 1 : 0);
                            currentOperation = COP_NUFFINK;
                            break;
                        case 0x40: // step in
                            statusRegister = WSF_BUSY;
                            if ((data & 8) != 0) statusRegister |= WSFI_HEADL;
                            seekTrack(currentTrack + 1);
                            lastStepIn = true;
                            currentOperation = COP_NUFFINK;
                            break;
                        case 0x60: // step out
                            statusRegister = WSF_BUSY;
                            if ((data & 8) != 0) statusRegister |= WSFI_HEADL;
                            if (currentTrack > 0) seekTrack(currentTrack - 1);
                            lastStepIn = false;
                            currentOperation = COP_NUFFINK;
                            break;
                        case 0x80: // read sector
                            currentSectorOffset = 0;
                            currentSector = findSector(sectorRegister);
                            if (currentSector == null) {
                                statusRegister = WSF_RNF;
                                loweredDrq();
                                raisedIntrq();
                                finishDriveActivity();
                                currentOperation = COP_NUFFINK;
                                break;
                            }
                            currentSectorLength = currentSector.sectorSize;
                            statusRegister = WSF_BUSY | WSF_NOTREADY;
                            delayedDrqCounter =
                                    cyclesUntilSector(
                                            currentSector,
                                            false,
                                            (data & 0x04) != 0 ? HEAD_SETTLE_CYCLES : 0);
                            currentOperation =
                                    ((data & 0x10) != 0) ? COP_READ_SECTORS : COP_READ_SECTOR;
                            crc = 0xe295;
                            break;
                        case 0xa0: // write sector
                            currentSectorOffset = 0;
                            currentSector = findSector(sectorRegister);
                            if (currentSector == null) {
                                statusRegister = WSF_RNF;
                                loweredDrq();
                                raisedIntrq();
                                finishDriveActivity();
                                currentOperation = COP_NUFFINK;
                                break;
                            }
                            currentSectorLength = currentSector.sectorSize;
                            statusRegister = WSF_BUSY | WSF_NOTREADY;
                            delayedDrqCounter =
                                    cyclesUntilSector(
                                            currentSector,
                                            false,
                                            (data & 0x04) != 0 ? HEAD_SETTLE_CYCLES : 0);
                            currentOperation =
                                    ((data & 0x10) != 0) ? COP_WRITE_SECTORS : COP_WRITE_SECTOR;
                            crc = 0xe295;
                            break;
                        case 0xc0:
                            if ((data & 0x10) == 0) { // read address
                                currentSectorOffset = 0;
                                currentSector =
                                        (currentSector == null) ? firstSector() : nextSector();
                                if (currentSector == null) {
                                    statusRegister = WSF_RNF;
                                    loweredDrq();
                                    currentOperation = COP_NUFFINK;
                                    raisedIntrq();
                                    finishDriveActivity();
                                    break;
                                }
                                statusRegister = WSF_NOTREADY | WSF_BUSY;
                                loweredDrq();
                                delayedDrqCounter =
                                        cyclesUntilSector(
                                                currentSector,
                                                true,
                                                (data & 0x04) != 0 ? HEAD_SETTLE_CYCLES : 0);
                                currentOperation = COP_READ_ADDRESS;
                            } else { // force interrupt
                                statusRegister = 0;
                                loweredDrq();
                                raisedIntrq();
                                delayedIrqCounter = delayedDrqCounter = 0;
                                currentOperation = COP_NUFFINK;
                                finishDriveActivity();
                            }
                            break;
                        case 0xe0: // read/write track
                            currentOperation =
                                    ((data & 0x10) != 0) ? COP_WRITE_TRACK : COP_READ_TRACK;
                            break;
                    }
                    break;
                case 1:
                    trackRegister = data;
                    break;
                case 2:
                    sectorRegister = data;
                    break;
                case 3:
                    dataRegister = data;
                    switch (currentOperation) {
                        case COP_WRITE_SECTOR:
                        case COP_WRITE_SECTORS:
                            if (currentSector == null) {
                                statusRegister &= ~WSF_DRQ;
                                statusRegister |= WSF_RNF;
                                loweredDrq();
                                currentOperation = COP_NUFFINK;
                                finishDriveActivity();
                                break;
                            }
                            if (currentSectorOffset == 0) {
                                currentSector.write(currentSectorOffset++, 0xFB);
                            }
                            currentSector.write(currentSectorOffset++, dataRegister);
                            crc = calculateCRC(crc, dataRegister);
                            statusRegister &= ~WSF_DRQ;
                            loweredDrq();
                            if (currentSectorOffset > currentSectorLength) {
                                currentSector.write(currentSectorOffset++, (crc >> 8) & 0xFF);
                                currentSector.write(currentSectorOffset++, crc & 0xFF);
                                if (currentOperation == COP_WRITE_SECTORS) {
                                    sectorRegister++;
                                    currentSectorOffset = 0;
                                    currentSector = findSector(sectorRegister);
                                    crc = 0xe295;
                                    if (currentSector == null) {
                                        delayedIrqCounter = 20;
                                        delayedIrqStatus = sectorType;
                                        currentOperation = COP_NUFFINK;
                                        statusRegister &= ~WSF_DRQ;
                                        loweredDrq();
                                        break;
                                    }
                                    delayedDrqCounter = cyclesUntilSector(currentSector, false, 0);
                                    break;
                                }
                                delayedIrqCounter = 32;
                                delayedIrqStatus = sectorType;
                                currentOperation = COP_NUFFINK;
                                statusRegister &= ~WSF_DRQ;
                                loweredDrq();
                            } else {
                                delayedDrqCounter = 32;
                            }
                            break;
                    }
                    break;
            }
        }

        private void seekTrack(int track) {
            if (diskImage != null) {
                int oldTrack = currentTrack;
                if (track >= diskImage.getNumOfTracks()) {
                    track = (diskImage.getNumOfTracks() > 0) ? diskImage.getNumOfTracks() - 1 : 0;
                    delayedIrqStatus = WSFI_HEADL | WSFI_SEEKERR;
                } else {
                    delayedIrqStatus = WSFI_HEADL | WSFI_PULSE;
                }
                currentTrack = track;
                currentSectorId = 0;
                trackRegister = track;
                setCylinder(track);
                startSeekSound(oldTrack, track);
                int steps = Math.max(1, Math.abs(track - oldTrack));
                delayedIrqCounter = steps * STEP_RATE_CYCLES[commandRegister & 0x03];
                if ((commandRegister & 0x08) != 0) delayedIrqCounter += HEAD_SETTLE_CYCLES;
                if (currentTrack == 0) delayedIrqStatus |= WSFI_TRK0;
                return;
            }
            raisedIntrq();
            trackRegister = 0;
            statusRegister = WSF_NOTREADY | WSFI_SEEKERR;
            finishDriveActivity();
        }

        private MfmDiskImage.Sector findSector(int sectorId) {
            if (diskImage == null) return null;
            MfmDiskImage.Sector[] sectors = diskImage.getAllTracks()[side][currentTrack];
            currentSectorId = sectorId;
            if (sectorId < 0 || sectorId >= sectors.length) return null;
            MfmDiskImage.Sector sector = sectors[sectorId];
            if (sector != null && sector.sectorNum == sectorId) return sector;
            return null;
        }

        private MfmDiskImage.Sector firstSector() {
            if (diskImage == null) return null;
            statusRegister = WSFI_PULSE;
            MfmDiskImage.Sector[] sectors = diskImage.getAllTracks()[side][currentTrack];
            for (int i = 0; i < sectors.length; i++) {
                if (sectors[i] != null) {
                    currentSectorId = i;
                    return sectors[i];
                }
            }
            return null;
        }

        private MfmDiskImage.Sector nextSector() {
            if (diskImage == null) return null;
            MfmDiskImage.Sector[] sectors = diskImage.getAllTracks()[side][currentTrack];
            for (int count = 0; count < sectors.length; count++) {
                currentSectorId++;
                if (currentSectorId >= sectors.length) {
                    currentSectorId = 0;
                    statusRegister |= WSFI_PULSE;
                }
                if (sectors[currentSectorId] != null) return sectors[currentSectorId];
            }
            return null;
        }
    }

    // ==================================================================
    // MFM disk image (Oric "MFM_DISK" .DSK format)
    // ==================================================================
    class MfmDiskImage extends DiscImage {

        private int numOfTracks;
        private int numOfSides;
        private int geometry;
        private int numOfSectors = 17;
        private final int[] rawImage;
        private Sector[][][] allTracks;

        MfmDiskImage(String imageName, byte[] raw) {
            super(imageName);
            rawImage = new int[raw.length];
            for (int i = 0; i < raw.length; i++) rawImage[i] = raw[i] & 0xFF;

            String signature = new String(raw, 0, 8);
            if (!signature.equals("MFM_DISK")) {
                System.err.println(
                        "Oric disk: MFM_DISK signature not found - not a valid .DSK image");
                allTracks = new Sector[2][40][32];
                numOfSides = 2;
                numOfTracks = 40;
                return;
            }
            numOfSides = getInt(8);
            numOfTracks = getInt(12);
            geometry = getInt(16);

            allTracks = new Sector[Math.max(1, numOfSides)][Math.max(1, numOfTracks)][32];
            for (int s = 0; s < numOfSides; s++)
                for (int t = 0; t < numOfTracks; t++) allTracks[s][t] = loadTrack(s, t);
        }

        private Sector[] loadTrack(int side, int track) {
            Sector[] sectors = new Sector[numOfSectors + 1];
            int trackIndex =
                    geometry == 2 ? (track * numOfSides + side) : (side * numOfTracks + track);
            int trackStart = trackIndex * 6400 + 256;
            int trackEnd = trackStart + 6400;
            int offset = trackStart;
            int startOfSector = 0;

            while (offset < trackEnd) {
                startOfSector = offset;
                while ((offset < trackEnd) && ((rawImage[offset] & 0xFF) != 0xFE)) offset++;
                if (offset >= trackEnd) break;

                Sector sector = new Sector();
                sector.idOffset = offset;
                sector.trackNum = rawImage[offset + 1];
                sector.side = rawImage[offset + 2];
                sector.sectorNum = rawImage[offset + 3];
                sector.sectorSize = (1 << (rawImage[offset + 4] + 7));
                sectors[sector.sectorNum] = sector;

                offset += 7;
                while ((offset < trackEnd)
                        && ((rawImage[offset] & 0xFF) != 0xFB)
                        && ((rawImage[offset] & 0xFF) != 0xF8)) offset++;
                if (offset >= trackEnd) break;
                sector.dataOffset = offset;
                offset += sector.sectorSize + 3;
            }

            if (sectors[16] == null) {
                Sector sector = new Sector();
                sector.idOffset = startOfSector + 55;
                sector.trackNum = track;
                sector.side = side;
                sector.sectorNum = 17;
                sector.sectorSize = 256;
                sector.dataOffset = startOfSector + 99;
                sectors[16] = sector;
            }
            return sectors;
        }

        private int getInt(int offset) {
            return (rawImage[offset + 3] << 24)
                    | (rawImage[offset + 2] << 16)
                    | (rawImage[offset + 1] << 8)
                    | rawImage[offset];
        }

        public int getNumOfTracks() {
            return numOfTracks;
        }

        public int getNumOfSides() {
            return numOfSides;
        }

        public int getNumOfSectors() {
            return numOfSectors;
        }

        public Sector[][][] getAllTracks() {
            return allTracks;
        }

        int getTrackByteOffset(Sector sector, boolean idField) {
            int trackStart;
            if (geometry == 2) {
                trackStart = (sector.trackNum * numOfSides + sector.side) * 6400 + 256;
            } else {
                trackStart = (sector.side * numOfTracks + sector.trackNum) * 6400 + 256;
            }
            // Transfer begins with C after the $FE mark, or the first data byte
            // after the $FB/$F8 data-address mark.
            return Math.max(0, (idField ? sector.idOffset : sector.dataOffset) - trackStart + 1);
        }

        @Override
        public int getSectorCount(int cylinder, int head) {
            Sector[] sectors = sectorsAt(cylinder, head);
            if (sectors == null) return 0;
            int count = 0;
            for (Sector sector : sectors) if (sector != null) count++;
            return count;
        }

        @Override
        public int[] getSectorID(int cylinder, int head, int index) {
            Sector sector = sectorAtIndex(cylinder, head, index);
            if (sector == null) return null;
            return new int[] {
                sector.trackNum, sector.side, sector.sectorNum, sizeCode(sector.sectorSize)
            };
        }

        @Override
        public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
            Sector sector = findImageSector(cylinder, head, c, h, r, n);
            if (sector == null) return null;
            byte[] data = new byte[sector.sectorSize];
            for (int i = 0; i < data.length; i++) data[i] = (byte) sector.read(i + 1);
            return data;
        }

        @Override
        public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] data) {
            Sector sector = findImageSector(cylinder, head, c, h, r, n);
            if (sector == null || data == null) return;
            int length = Math.min(data.length, sector.sectorSize);
            for (int i = 0; i < length; i++) sector.write(i + 1, data[i] & 0xFF);
        }

        private Sector[] sectorsAt(int cylinder, int head) {
            if (allTracks == null
                    || head < 0
                    || head >= numOfSides
                    || cylinder < 0
                    || cylinder >= numOfTracks) return null;
            return allTracks[head][cylinder];
        }

        private Sector sectorAtIndex(int cylinder, int head, int index) {
            Sector[] sectors = sectorsAt(cylinder, head);
            if (sectors == null || index < 0) return null;
            for (Sector sector : sectors) {
                if (sector != null && index-- == 0) return sector;
            }
            return null;
        }

        private Sector findImageSector(int cylinder, int head, int c, int h, int r, int n) {
            Sector[] sectors = sectorsAt(cylinder, head);
            if (sectors == null) return null;
            for (Sector sector : sectors) {
                if (sector != null
                        && sector.trackNum == c
                        && sector.side == h
                        && sector.sectorNum == r
                        && sizeCode(sector.sectorSize) == n) return sector;
            }
            return null;
        }

        private int sizeCode(int sectorSize) {
            int code = 0;
            int size = 128;
            while (size < sectorSize && code < 7) {
                size <<= 1;
                code++;
            }
            return code;
        }

        class Sector {
            int idOffset, trackNum, side, sectorNum, sectorSize, dataOffset;

            int read(int sectorPos) {
                int pos = dataOffset + sectorPos;
                return (pos >= 0 && pos < rawImage.length) ? rawImage[pos] : 0;
            }

            int idFieldByte(int pos) {
                int p = idOffset + pos;
                return (p >= 0 && p < rawImage.length) ? rawImage[p] : 0;
            }

            void write(int sectorPos, int data) {
                int pos = dataOffset + sectorPos;
                if (pos >= 0 && pos < rawImage.length) rawImage[pos] = data & 0xFF;
            }
        }
    }
}
