/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the IIGS Smart Port hardware component for Apple IIGS.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iigs;

import java.io.*;

/**
 * Apple IIGS SmartPort Controller für 3.5" Disks.
 *
 * <p>Der SmartPort arbeitet Block-basiert (512 Bytes pro Block). Dies ist eine vereinfachte
 * Implementierung die Block-I/O direkt macht.
 */
public class IIGSSmartPort implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public static final int MAX_UNITS = 2;
    public static final int BLOCK_SIZE = 512;

    protected static final boolean DEBUG = Boolean.getBoolean("jemu.iigs.traceDisk");

    // Disk Images
    protected IIGSDiscImage[] disks;
    protected boolean[] diskLoaded;
    protected String[] diskFilename;

    // Status
    protected int currentUnit;
    protected int lastError;

    // Für IWM-Kompatibilität
    protected boolean motorOn;
    protected int dataLatch;
    protected boolean writeMode;

    public IIGSSmartPort() {
        disks = new IIGSDiscImage[MAX_UNITS];
        diskLoaded = new boolean[MAX_UNITS];
        diskFilename = new String[MAX_UNITS];
        reset();
    }

    public void reset() {
        currentUnit = 0;
        lastError = 0;
        motorOn = false;
        dataLatch = 0;
        writeMode = false;

        if (DEBUG) System.out.println("SmartPort: Reset");
    }

    // ==================== I/O Register ====================

    /** Liest SmartPort I/O Register ($C0C0-$C0CF für Slot 5). */
    public int readRegister(int reg) {
        boardRegisters.transfer(1);
        reg &= 0x0F;

        if (DEBUG) {
            if (DEBUG) System.out.println("SmartPort: Read $C0C" + Integer.toHexString(reg));
        }

        switch (reg) {
            case 0x0: // Status / Data
                return getStatus();

            case 0x1: // Read data (low)
                return dataLatch & 0xFF;

            case 0x2: // Read data (high)
                return (dataLatch >> 8) & 0xFF;

            case 0x8: // Handshake
                // Bit 7: Data ready (immer bereit in Emulation)
                return 0x80;

            default:
                return 0x00;
        }
    }

    /** Schreibt SmartPort I/O Register. */
    public void writeRegister(int reg, int value) {
        boardRegisters.transfer(-1);
        reg &= 0x0F;
        value &= 0xFF;

        if (DEBUG) {
            if (DEBUG)
                System.out.println(
                        "SmartPort: Write $C0C"
                                + Integer.toHexString(reg)
                                + " = $"
                                + Integer.toHexString(value));
        }

        switch (reg) {
            case 0x0: // Command
                executeCommand(value);
                break;

            case 0x1: // Data low
                dataLatch = (dataLatch & 0xFF00) | value;
                break;

            case 0x2: // Data high
                dataLatch = (dataLatch & 0x00FF) | (value << 8);
                break;
        }
    }

    protected int getStatus() {
        int status = 0;

        if (diskLoaded[currentUnit]) {
            status |= 0x10; // Disk present
        }
        if (motorOn) {
            status |= 0x20; // Motor on
        }
        if (lastError != 0) {
            status |= 0x01; // Error
        }

        return status;
    }

    protected void executeCommand(int cmd) {
        if (DEBUG) {
            if (DEBUG) System.out.println("SmartPort: Command $" + Integer.toHexString(cmd));
        }

        switch (cmd) {
            case 0x00: // STATUS
                lastError = 0;
                break;

            case 0x01: // READ BLOCK
                // Block number in dataLatch
                // In echter Hardware würden Parameter von der CPU kommen
                lastError = 0;
                break;

            case 0x02: // WRITE BLOCK
                lastError = 0;
                break;

            case 0x03: // FORMAT
                lastError = 0;
                break;

            default:
                lastError = 0x01; // Bad command
                break;
        }
    }

    // ==================== Block I/O (für direkte Zugriffe) ====================

    /** Liest einen Block von der Disk. */
    public byte[] readBlock(int unit, int blockNum) {
        if (unit < 0 || unit >= MAX_UNITS || !diskLoaded[unit]) {
            if (DEBUG) {
                if (DEBUG)
                    System.out.println(
                            "SmartPort: readBlock(" + unit + ", " + blockNum + ") - no disk");
            }
            return null;
        }

        byte[] data = disks[unit].readBlock(blockNum);

        if (DEBUG && data != null) {
            if (DEBUG)
                System.out.println(
                        "SmartPort: readBlock("
                                + unit
                                + ", "
                                + blockNum
                                + ") - OK, first bytes: "
                                + String.format(
                                        "%02X %02X %02X %02X",
                                        data[0] & 0xFF,
                                        data[1] & 0xFF,
                                        data[2] & 0xFF,
                                        data[3] & 0xFF));
        }

        return data;
    }

    /** Schreibt einen Block auf die Disk. */
    public boolean writeBlock(int unit, int blockNum, byte[] data) {
        if (unit < 0 || unit >= MAX_UNITS || !diskLoaded[unit]) {
            return false;
        }

        boolean result = disks[unit].writeBlock(blockNum, data);

        if (DEBUG) {
            if (DEBUG)
                System.out.println(
                        "SmartPort: writeBlock("
                                + unit
                                + ", "
                                + blockNum
                                + ") - "
                                + (result ? "OK" : "FAILED"));
        }

        return result;
    }

    // ==================== Disk Management ====================

    public void loadDisk(int unit, String filename) throws Exception {
        if (unit < 0 || unit >= MAX_UNITS) {
            throw new IllegalArgumentException("Invalid unit: " + unit);
        }

        if (DEBUG) System.out.println("SmartPort: Loading " + filename + " as unit " + unit);

        IIGSDiscImage image = IIGSDiscImage.load(filename);

        if (!image.is35Disk()) {
            throw new Exception("SmartPort requires 3.5\" disk, got: " + image.getTypeString());
        }

        disks[unit] = image;
        diskLoaded[unit] = true;
        diskFilename[unit] = filename;

        if (DEBUG) System.out.println("SmartPort: Loaded " + filename + " as unit " + unit);
        if (DEBUG) System.out.println("  Size: " + image.getRawData().length + " bytes");
        if (DEBUG) System.out.println("  Blocks: " + image.getTotalBlocks());
    }

    public void ejectDisk(int unit) {
        if (unit >= 0 && unit < MAX_UNITS) {
            disks[unit] = null;
            diskLoaded[unit] = false;
            diskFilename[unit] = null;
            if (DEBUG) System.out.println("SmartPort: Ejected unit " + unit);
        }
    }

    public boolean isDiskLoaded(int unit) {
        return unit >= 0 && unit < MAX_UNITS && diskLoaded[unit];
    }

    public int getTotalBlocks(int unit) {
        if (!isDiskLoaded(unit)) return 0;
        return disks[unit].getTotalBlocks();
    }

    public String getDiskFilename(int unit) {
        return (unit >= 0 && unit < MAX_UNITS) ? diskFilename[unit] : null;
    }
}
