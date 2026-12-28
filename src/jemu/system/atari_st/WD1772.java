/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the WD1772 hardware component for Atari ST.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atari_st;

import jemu.core.device.*;

public class WD1772 extends Device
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

    public static final int ST_BUSY = 0x01;
    public static final int ST_INDEX = 0x02;
    public static final int ST_DRQ = 0x02;
    public static final int ST_TRACK0 = 0x04;
    public static final int ST_LOST_DATA = 0x04;
    public static final int ST_CRC_ERROR = 0x08;
    public static final int ST_SEEK_ERROR = 0x10;
    public static final int ST_RNF = 0x10;
    public static final int ST_SPIN_UP = 0x20;
    public static final int ST_RECORD_TYPE = 0x20;
    public static final int ST_WRITE_PROT = 0x40;
    public static final int ST_MOTOR_ON = 0x80;

    protected AtariST computer;

    protected int commandReg = 0;
    protected int statusReg = 0;
    protected int trackReg = 0;
    protected int sectorReg = 1;
    protected int dataReg = 0;

    protected int currentTrack = 0;
    protected int currentSide = 0;
    protected int currentDrive = 0;
    protected int stepDirection = 1;
    protected boolean motorOn = false;

    protected STDiscImage[] disks = new STDiscImage[2];

    protected int commandCyclesLeft = 0;
    protected boolean interruptPending = false;

    public WD1772(AtariST computer) {
        super("WD1772");
        this.computer = computer;
        reset();
    }

    @Override
    public void reset() {
        commandReg = 0;
        // Nach Reset: Track0-Bit gesetzt (Kopf auf Spur 0),
        // kein BUSY, kein Motor
        statusReg = ST_TRACK0;
        trackReg = 0;
        sectorReg = 1;
        dataReg = 0;
        currentTrack = 0;
        currentSide = 0;
        currentDrive = 0;
        stepDirection = 1;
        motorOn = false;
        commandCyclesLeft = 0;
        interruptPending = false;

        // GPIP5 auf HIGH setzen = kein FDC-Interrupt (active low)
        setFDCGPIP(true);
    }

    public void insertDisk(int drive, STDiscImage disc) {
        if (drive >= 0 && drive < 2) {
            disks[drive] = disc;
        }
    }

    public void ejectDisk(int drive) {
        if (drive >= 0 && drive < 2) {
            disks[drive] = null;
        }
    }

    public void setDriveSelect(int portA) {
        // Bit 1: Drive A select (active low)
        // Bit 2: Drive B select (active low)
        // Bit 0: Side select (0=side 1, 1=side 0)
        if ((portA & 0x02) == 0) currentDrive = 0;
        else if ((portA & 0x04) == 0) currentDrive = 1;
        currentSide = ((portA & 0x01) == 0) ? 1 : 0;
    }

    public int readRegister(int reg) {
        boardRegisters.transfer(1);
        switch (reg & 0x03) {
            case 0:
                // Status lesen: FDC-Interrupt-Leitung zurücksetzen
                setFDCGPIP(true); // GPIP5 HIGH = kein Interrupt
                return statusReg;
            case 1:
                return trackReg;
            case 2:
                return sectorReg;
            case 3:
                return dataReg;
            default:
                return 0xFF;
        }
    }

    public void writeRegister(int reg, int value) {
        boardRegisters.transfer(-1);
        value &= 0xFF;
        switch (reg & 0x03) {
            case 0:
                executeCommand(value);
                break;
            case 1:
                trackReg = value;
                break;
            case 2:
                sectorReg = value;
                break;
            case 3:
                dataReg = value;
                break;
        }
    }

    protected void executeCommand(int cmd) {
        commandReg = cmd;

        // Interrupt-Leitung vor Befehlsausführung zurücksetzen
        setFDCGPIP(true);

        if ((cmd & 0xF0) == 0xD0) {
            // Type IV: Force Interrupt
            statusReg &= ~ST_BUSY;
            commandCyclesLeft = 0;
            updateTrack0Bit();
            if ((cmd & 0x08) != 0) {
                // Sofortiger Interrupt
                triggerFDCInterrupt();
            }
            return;
        }

        statusReg =
                (statusReg | ST_BUSY | ST_MOTOR_ON)
                        & ~(ST_RNF | ST_LOST_DATA | ST_CRC_ERROR | ST_WRITE_PROT);
        motorOn = true;

        if ((cmd & 0x80) == 0) {
            executeTypeI(cmd);
        } else if ((cmd & 0x40) == 0) {
            executeTypeII(cmd);
        } else {
            executeTypeIII(cmd);
        }
    }

    protected void executeTypeI(int cmd) {
        int type = (cmd >> 4) & 0x0F;

        switch (type) {
            case 0x00: // Restore - Kopf auf Track 0
                currentTrack = 0;
                trackReg = 0;
                break;

            case 0x01: // Seek
                currentTrack = dataReg;
                trackReg = dataReg;
                break;

            case 0x02: // Step (ohne Track-Register-Update)
            case 0x03: // Step (mit Track-Register-Update)
                currentTrack += stepDirection;
                if ((cmd & 0x10) != 0) trackReg = currentTrack;
                break;

            case 0x04: // Step In (ohne Update)
            case 0x05: // Step In (mit Update)
                stepDirection = 1;
                currentTrack++;
                if ((cmd & 0x10) != 0) trackReg = currentTrack;
                break;

            case 0x06: // Step Out (ohne Update)
            case 0x07: // Step Out (mit Update)
                stepDirection = -1;
                if (currentTrack > 0) currentTrack--;
                if ((cmd & 0x10) != 0) trackReg = currentTrack;
                break;
        }

        // Grenzen prüfen
        if (currentTrack < 0) currentTrack = 0;
        if (currentTrack > 84) currentTrack = 84;

        statusReg &= ~ST_BUSY;
        updateTrack0Bit();
        triggerFDCInterrupt();
    }

    protected void executeTypeII(int cmd) {
        boolean isWrite = (cmd & 0x20) != 0;
        boolean multiple = (cmd & 0x10) != 0;

        STDiscImage disc = disks[currentDrive];
        if (disc == null) {
            // Kein Disk: Record Not Found
            statusReg = (statusReg & ~ST_BUSY) | ST_RNF;
            triggerFDCInterrupt();
            return;
        }

        // Schreibschutz prüfen
        if (isWrite && disc.isProtected) {
            statusReg = (statusReg & ~ST_BUSY) | ST_WRITE_PROT;
            triggerFDCInterrupt();
            return;
        }

        if (isWrite) {
            writeSectors(disc, multiple);
        } else {
            readSectors(disc, multiple);
        }

        statusReg &= ~ST_BUSY;
        triggerFDCInterrupt();
    }

    protected int sectorTransferCount(boolean multiple) {
        STMemory mem = (STMemory) computer.getMemory();
        int count = mem.getDMASectorCount();
        if (!multiple) return 1;
        return count <= 0 ? 1 : count;
    }

    protected void readSectors(STDiscImage disc, boolean multiple) {
        STMemory mem = (STMemory) computer.getMemory();
        int count = sectorTransferCount(multiple);
        int transferred = 0;
        int sector = sectorReg;

        while (transferred < count) {
            byte[] sectorData = disc.readSector(currentTrack, currentSide, sector);
            if (sectorData == null) {
                statusReg |= ST_RNF;
                break;
            }

            boardMedia.transfer(sectorData.length);
            for (int i = 0; i < sectorData.length; i++) {
                mem.dmaTransferByte(sectorData[i] & 0xFF);
            }
            transferred++;
            sector++;
            if (!multiple) break;
        }

        sectorReg = sector & 0xFF;
        mem.setDMASectorCount(Math.max(0, mem.getDMASectorCount() - transferred));
        if (transferred > 0) {
            statusReg &= ~(ST_RNF | ST_LOST_DATA | ST_CRC_ERROR);
            mem.setDMAStatus(0x0001);
        }
    }

    protected void writeSectors(STDiscImage disc, boolean multiple) {
        STMemory mem = (STMemory) computer.getMemory();
        int count = sectorTransferCount(multiple);
        int sector = sectorReg;
        int transferred = 0;

        while (transferred < count) {
            byte[] sectorData = new byte[512];
            for (int i = 0; i < sectorData.length; i++) {
                sectorData[i] = (byte) mem.dmaReadByte();
            }
            disc.writeSector(currentTrack, currentSide, sector, sectorData);
            boardMedia.transfer(-sectorData.length);
            transferred++;
            sector++;
            if (!multiple) break;
        }

        sectorReg = sector & 0xFF;
        mem.setDMASectorCount(Math.max(0, mem.getDMASectorCount() - transferred));
        statusReg &= ~(ST_RNF | ST_LOST_DATA | ST_CRC_ERROR);
        mem.setDMAStatus(0x0001);
    }

    protected void executeTypeIII(int cmd) {
        int type = (cmd >> 4) & 0x0F;
        switch (type) {
            case 0x0C: // Read Address
                // Gibt ID-Feld des nächsten Sektors zurück
                // Vereinfacht: Nur Status setzen
                statusReg &= ~ST_BUSY;
                break;
            default:
                statusReg &= ~ST_BUSY;
                break;
        }
        triggerFDCInterrupt();
    }

    protected void updateTrack0Bit() {
        if (currentTrack == 0) statusReg |= ST_TRACK0;
        else statusReg &= ~ST_TRACK0;
    }

    /**
     * FDC-Interrupt über MFP GPIP5 signalisieren. GPIP5 ist active-low: LOW = Interrupt
     * angefordert.
     *
     * @param high true = kein Interrupt (Leitung HIGH) false = Interrupt (Leitung LOW)
     */
    protected void setFDCGPIP(boolean high) {
        try {
            MFP68901 mfp = ((STMemory) computer.getMemory()).mfp;
            if (mfp != null) {
                mfp.setGPIPLine(5, high);
            }
        } catch (Exception e) {
            // Ignore
        }
    }

    protected void triggerFDCInterrupt() {
        // Kurz LOW pulsieren dann wieder HIGH
        // (MFP erkennt die fallende Flanke)
        setFDCGPIP(false); // Fallende Flanke = Interrupt
    }

    @Override
    public void cycle() {
        if (commandCyclesLeft > 0) {
            commandCyclesLeft--;
        }
    }
}
