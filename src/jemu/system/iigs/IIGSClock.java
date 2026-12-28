/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Byte-wide interface to the IIgs clock and its 256 bytes of parameter RAM.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iigs;

/** Byte-wide interface to the IIgs clock and its 256 bytes of parameter RAM. */
final class IIGSClock {
    private final byte[] parameters = new byte[256];
    private int data, control, command = -1, address;
    private long secondsOffset;
    private boolean writeProtected;

    int readData() {
        return data;
    }

    void writeData(int value) {
        data = value & 255;
    }

    int readControl() {
        return control;
    }

    void resetInterface() {
        data = control = 0;
        command = -1;
    }

    void writeControl(int value) {
        control = value & 0x7f;
        if ((value & 0x80) == 0) return;
        boolean read = (value & 0x40) != 0;
        if (command < 0) {
            if (read) return;
            command = data;
            address = (data >>> 2) & 3;
            int operation = (data >>> 4) & 7;
            if (operation == 2) address += 0x10;
            else if (operation >= 4) address = (data >>> 2) & 15;
            else if (operation == 3 && (data & 8) != 0) {
                address = (data & 7) << 5;
                command |= 0x100; // A second command byte supplies the low address bits.
            } else if (operation != 0 && operation != 3) command = -1;
            return;
        }
        if ((command & 0x100) != 0) {
            if (!read && (data & 0x83) == 0) {
                address |= (data >>> 2) & 31;
                command = (command & 0x80) | 0x40;
            } else command = -1;
            return;
        }
        int operation = (command >>> 4) & 7;
        boolean readingCommand = (command & 0x80) != 0;
        if (read == readingCommand) {
            if (operation == 0) {
                long seconds = seconds();
                int shift = address * 8;
                if (read) data = (int) (seconds >>> shift) & 255;
                else if (!writeProtected) {
                    long mask = 255L << shift;
                    long replacement = (seconds & ~mask) | ((long) data << shift);
                    secondsOffset += replacement - seconds;
                }
            } else if (operation == 3) {
                if (read) data = address == 1 && writeProtected ? 0x80 : 0;
                else if (address == 1) writeProtected = (data & 0x80) != 0;
            } else if (read) data = parameters[address] & 255;
            else if (!writeProtected) parameters[address] = (byte) data;
        }
        command = -1;
    }

    private long seconds() {
        long now = System.currentTimeMillis();
        // The firmware clock counts local-time seconds since 1904-01-01.
        return ((now + java.util.TimeZone.getDefault().getOffset(now)) / 1000L
                        + 2082844800L
                        + secondsOffset)
                & 0xffffffffL;
    }
}
