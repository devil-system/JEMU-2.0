/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Apple Desktop Bus (ADB) Controller / SKI Emulation for Apple IIGS Based on XGS
 *               emulator implementation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iigs;

/**
 * Apple Desktop Bus (ADB) Controller / SKI Emulation for Apple IIGS Based on XGS emulator
 * implementation
 */
public class ADBController implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    private static final boolean DEBUG = Boolean.getBoolean("jemu.iigs.traceADB");

    private static final int ADB_VERSION = 0x06;

    // Command table: { command, read_bytes (params), write_bytes (response) }
    private static final int[][] COMMAND_TABLE = {
        {0x00, 0, 1}, // Abort current command (returns 0xA5)
        {0x01, 0, 0}, // Abort current command
        {0x02, 0, 0}, // Reset SKI
        {0x03, 0, 0}, // Flush type-ahead buffer
        {0x04, 1, 0}, // Set mode bits
        {0x05, 1, 0}, // Clear mode bits
        {0x06, 3, 0}, // Set configuration
        {0x07, 4, 0}, // Sync (clear modes + set configuration)
        {0x08, 2, 0}, // Write byte to address
        {0x09, 2, 1}, // Read byte from address
        {0x0A, 0, 1}, // Read mode byte
        {0x0B, 0, 3}, // Read configuration
        {0x0C, 0, 1}, // Read+clear error byte
        {0x0D, 0, 1}, // Return version number
        {0x0E, 0, 2}, // Read character sets available
        {0x0F, 0, 2}, // Read layouts available
        {0x10, 0, 0}, // Reset system
        {0x11, 0, 1}, // Send ADB keycode
        {0x40, 0, 0}, // Reset ADB
        {0x48, 1, 0}, // Send command
        {0x73, 0, 0}, // Disable SRQ on device 3 (mouse)
        {0xB3, 2, 0}, // Listen on device 3 (mouse), reg 3
    };

    private AppleIIGSKeyboard keyboard;

    // SKI State
    private int currentCommand = -1;
    private int readBytesExpected = -1;
    private int writeBytesExpected = -1;
    private int readCount = 0;
    private int writeCount = 0;

    // Data buffer
    private int[] skiData = new int[8];
    private int skiDataReg = 0;

    // Status
    private int skiStatusReg = 0;
    private int skiStatusIrq = 0;

    // Configuration
    private int skiModeByte = 0;
    private int[] skiConf = new int[3];
    private int skiError = 0;

    // SKI RAM
    private int[] skiRam = new int[0x60];

    // Keyboard buffer
    private static final int INPUT_BUFFER_SIZE = 16;
    private int[] skiInputBuffer = new int[INPUT_BUFFER_SIZE];
    private int skiInputIndex = 0;
    private int skiOutputIndex = 0;
    private int skiKbdReg = 0;
    private int skiModifierReg = 0;

    public ADBController() {
        reset();
    }

    public void setKeyboard(AppleIIGSKeyboard keyboard) {
        this.keyboard = keyboard;
    }

    public void reset() {
        skiInputIndex = 0;
        skiOutputIndex = 0;
        skiError = 0;

        currentCommand = -1;
        readBytesExpected = -1;
        writeBytesExpected = -1;
        readCount = 0;
        writeCount = 0;

        skiStatusReg &= ~0xC1;
        skiStatusIrq = 0;
        skiDataReg = 0;
        skiModeByte = 0;
        skiKbdReg = 0;
    }

    /** Read ADB Status Register ($C027) */
    public int readStatus() {
        boardRegisters.transfer(1);
        int status;
        if (skiStatusIrq != 0) {
            status = skiStatusReg | 0x20;
        } else {
            status = skiStatusReg;
        }

        if (DEBUG)
            System.out.println(
                    "ADB Status: "
                            + Integer.toHexString(status)
                            + " (cmd="
                            + currentCommand
                            + ", readExp="
                            + readBytesExpected
                            + ", writeExp="
                            + writeBytesExpected
                            + ")");

        return status;
    }

    /** Write ADB Status Register ($C027) */
    public void writeStatus(int val) {
        boardRegisters.transfer(-1);
        if (DEBUG) System.out.println("ADB Status write: " + Integer.toHexString(val));

        if ((val & 0x40) != 0) {
            skiStatusReg |= 0x40;
        } else {
            skiStatusReg &= ~0x40;
        }
    }

    /** Read ADB Data/Command Register ($C026) */
    public int readData() {
        boardRegisters.transfer(1);
        int val;

        if (skiStatusIrq != 0) {
            val = skiStatusIrq;
            skiStatusIrq = 0;
            // Lower interrupt if needed
            if (DEBUG) System.out.println("ADB Data read (IRQ): " + Integer.toHexString(val));
            return val;
        }

        val = skiDataReg;
        skiStatusReg &= ~0x20; // Clear data ready flag

        // If we have more data to write (response)
        if (writeBytesExpected > 0 && writeCount < writeBytesExpected) {
            skiDataReg = skiData[writeCount++];
            skiStatusReg |= 0x20; // More data ready

            if (writeCount >= writeBytesExpected) {
                // Response complete
                currentCommand = -1;
                readBytesExpected = -1;
                writeBytesExpected = -1;
            }
        }

        if (DEBUG)
            System.out.println(
                    "ADB Data read: "
                            + Integer.toHexString(val)
                            + " (next="
                            + Integer.toHexString(skiDataReg)
                            + ", writeCount="
                            + writeCount
                            + ")");

        return val;
    }

    /** Write ADB Data/Command Register ($C026) */
    public void writeData(int val) {
        boardRegisters.transfer(-1);
        val &= 0xFF;

        if (DEBUG)
            System.out.println(
                    "ADB Data write: "
                            + Integer.toHexString(val)
                            + " (cmd="
                            + currentCommand
                            + ", readCount="
                            + readCount
                            + "/"
                            + readBytesExpected
                            + ")");

        if (readBytesExpected < 0) {
            // New command - look it up in table
            int[] cmdInfo = findCommand(val);

            if (cmdInfo == null) {
                if (DEBUG) System.out.println("ADB Unknown command: " + Integer.toHexString(val));
                return;
            }

            currentCommand = cmdInfo[0];
            readBytesExpected = cmdInfo[1];
            writeBytesExpected = cmdInfo[2];
            readCount = 0;
            writeCount = 0;

            if (DEBUG)
                System.out.println(
                        "ADB New cmd: "
                                + Integer.toHexString(currentCommand)
                                + " read="
                                + readBytesExpected
                                + " write="
                                + writeBytesExpected);
        } else {
            // Parameter for current command
            skiData[readCount++] = val;
        }

        // Execute when all parameters received
        if (readCount >= readBytesExpected) {
            executeCommand();
        }
    }

    private int[] findCommand(int cmd) {
        for (int[] entry : COMMAND_TABLE) {
            if (entry[0] == cmd) {
                return entry;
            }
        }
        return null;
    }

    private void executeCommand() {
        if (DEBUG) System.out.println("ADB Execute: " + Integer.toHexString(currentCommand));

        switch (currentCommand) {
            case 0x00: // Abort (returns 0xA5)
                skiData[0] = 0xA5;
                break;

            case 0x01: // Abort
                currentCommand = -1;
                readBytesExpected = -1;
                writeBytesExpected = -1;
                skiStatusReg &= ~0x20;
                return;

            case 0x02: // Reset SKI
                reset();
                return;

            case 0x03: // Flush type-ahead buffer
                skiInputIndex = 0;
                skiOutputIndex = 0;
                break;

            case 0x04: // Set mode bits
                skiModeByte |= skiData[0];
                break;

            case 0x05: // Clear mode bits
                skiModeByte &= ~skiData[0];
                break;

            case 0x06: // Set configuration
                skiConf[0] = skiData[0];
                skiConf[1] = skiData[1];
                skiConf[2] = skiData[2];
                break;

            case 0x07: // Sync
                skiModeByte &= ~skiData[0];
                skiConf[0] = skiData[1];
                skiConf[1] = skiData[2];
                skiConf[2] = skiData[3];
                if (DEBUG)
                    System.out.println(
                            "ADB SYNC: mode="
                                    + Integer.toHexString(skiData[0])
                                    + " conf="
                                    + Integer.toHexString(skiData[1])
                                    + ","
                                    + Integer.toHexString(skiData[2])
                                    + ","
                                    + Integer.toHexString(skiData[3]));
                break;

            case 0x08: // Write SKI RAM
                int addr = skiData[0];
                if (addr > 0x5F) addr = 0x5F;
                skiRam[addr] = skiData[1];
                break;

            case 0x09: // Read SKI RAM
                addr = skiData[0] | (skiData[1] << 8);
                if (addr > 0x5F) addr = 0;
                skiData[0] = skiRam[addr];
                break;

            case 0x0A: // Read mode byte
                skiData[0] = skiModeByte;
                break;

            case 0x0B: // Read configuration
                skiData[0] = skiConf[0];
                skiData[1] = skiConf[1];
                skiData[2] = skiConf[2];
                break;

            case 0x0C: // Read+clear error byte
                skiData[0] = skiError;
                skiError = 0;
                break;

            case 0x0D: // Return version number
                skiData[0] = ADB_VERSION;
                if (DEBUG) System.out.println("ADB VERSION: " + ADB_VERSION);
                break;

            case 0x0E: // Read character sets
                skiData[0] = 1;
                skiData[1] = 0;
                break;

            case 0x0F: // Read layouts
                skiData[0] = 1;
                skiData[1] = 0;
                break;

            case 0x10: // Reset system
                break;

            case 0x11: // Send ADB keycode
                skiData[0] = 0;
                break;

            case 0x40: // Reset ADB
                reset();
                return;

            case 0x48: // Send command
                break;

            case 0x73: // Disable SRQ on device 3
                break;

            case 0xB3: // Listen device 3, reg 3
                break;

            default:
                if (DEBUG)
                    System.out.println("ADB Unhandled cmd: " + Integer.toHexString(currentCommand));
                break;
        }

        // Set up response if needed
        if (writeBytesExpected > 0) {
            skiStatusReg |= 0x20; // Data ready
            skiDataReg = skiData[0];
            writeCount = 1;

            if (writeCount >= writeBytesExpected) {
                currentCommand = -1;
                readBytesExpected = -1;
                writeBytesExpected = -1;
            }
        } else {
            currentCommand = -1;
            readBytesExpected = -1;
            writeBytesExpected = -1;
        }
    }

    public void update() {}

    public void keyPressed(int keyCode) {}

    public void keyReleased(int keyCode) {}
}
