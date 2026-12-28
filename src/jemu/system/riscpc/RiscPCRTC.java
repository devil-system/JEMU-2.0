/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      PCF8583-style I2C byte addressing.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.riscpc;

/** PCF8583-style I2C byte addressing. CMOS survives machine reset in this instance. */
final class RiscPCRTC {
    private final byte[] bytes = new byte[256];
    private int clock = 1, data = 1, drive = 1, stage, bits, value, pointer, next;
    private boolean ack, ackClock, reading, masterAck;
    // Native CMOS choices: MODE 12 and the one-based Desktop module number.
    RiscPCRTC() {
        bytes[0x14] = 12;
        bytes[0xf9] = 10;
        bytes[0x3f] = 57;
        bytes[0xc4] = 0x20;
        bytes[0xca] = 1;
        bytes[0xc7] = 2;
        bytes[0xd4] = (byte) 0xf0;
    }

    void setDesktopAutoboot(boolean enabled) {
        int language = enabled ? 10 : 0;
        bytes[0x3f] = (byte) ((bytes[0x3f] & 255) - (bytes[0xf9] & 255) + language);
        bytes[0xf9] = (byte) language;
    }

    boolean isDesktopAutoboot() {
        return (bytes[0xf9] & 255) == 10;
    }

    void setIDEDiskPresent(boolean present) {
        int old = bytes[0xc7] & 255, value = (old & ~0xc0) | (present ? 0x40 : 0);
        bytes[0xc7] = (byte) value;
        bytes[0x3f] += (byte) (value - old);
    }

    void setFloppyCount(int count) {
        int old = bytes[0xc7] & 255, value = (old & ~7) | count;
        bytes[0xc7] = (byte) value;
        bytes[0x3f] += (byte) (value - old);
    }

    void setScreenProfile(int profile) {
        int monitor = profile == 0 ? 0 : profile == 1 ? 3 : 4,
                mode = profile == 0 ? 12 : profile == 1 ? 28 : 31;
        int old = bytes[0xc5] & 255, next = (old & 0x81) | (monitor << 2);
        bytes[0xc5] = (byte) next;
        bytes[0x3f] += (byte) (next - old);
        old = bytes[0x14] & 255;
        bytes[0x14] = (byte) mode;
        bytes[0x3f] += (byte) (mode - old);
    }
    /** PrintSound CMOS bits 5:6 describe the fitted sound hardware, not sample gain. */
    void setSound16Bit(boolean enabled) {
        int old = bytes[0xc4] & 255, value = (old & ~0x60) | (enabled ? 0x20 : 0);
        bytes[0xc4] = (byte) value;
        bytes[0x3f] += (byte) (value - old);
    }

    boolean isSound16Bit() {
        return (bytes[0xc4] & 0x60) != 0;
    }

    int lines() {
        return (clock << 1) | (data & drive);
    }

    void resetBus() {
        clock = data = drive = 1;
        stage = bits = value = 0;
        ack = ackClock = reading = false;
    }

    void write(int v) {
        int scl = (v >>> 1) & 1, sda = v & 1;
        if (clock == 1 && scl == 1 && data != sda) {
            if (sda == 0) {
                stage = 1;
                bits = value = 0;
                ack = ackClock = reading = false;
                drive = 1;
            } else {
                stage = 0;
                drive = 1;
            }
            clock = scl;
            data = sda;
            return;
        }
        if (clock == 0 && scl == 1 && stage != 0) {
            if (ack) {
                ackClock = true;
            } else if (reading) {
                if (bits < 8) bits++;
                else {
                    masterAck = sda == 0;
                    bits++;
                }
            } else {
                value = (value << 1) | sda;
                if (++bits == 8) {
                    int received = value & 255;
                    bits = value = 0;
                    ack = true;
                    ackClock = false;
                    next = stage;
                    if (stage == 1) {
                        if ((received & 0xfe) != 0xa0) {
                            next = 0;
                        } else next = (received & 1) != 0 ? 4 : 2;
                    } else if (stage == 2) {
                        pointer = received;
                        next = 3;
                    } else if (stage == 3) {
                        if (Boolean.getBoolean("jemu.archimedes.traceCMOS"))
                            System.out.printf("CMOS WRITE %02x=%02x%n", pointer, received);
                        bytes[pointer] = (byte) received;
                        pointer = (pointer + 1) & 255;
                    }
                }
            }
        }
        if (clock == 1 && scl == 0 && stage != 0) {
            if (ack) {
                if (!ackClock) drive = next == 0 ? 1 : 0;
                else {
                    ack = false;
                    stage = next;
                    drive = 1;
                    if (stage == 4) {
                        reading = true;
                        bits = 0;
                        value = bytes[pointer] & 255;
                        drive = value >>> 7;
                    }
                }
            } else if (reading) {
                if (bits < 8) drive = (value >>> (7 - bits)) & 1;
                else if (bits == 8) drive = 1;
                else if (masterAck) {
                    pointer = (pointer + 1) & 255;
                    value = bytes[pointer] & 255;
                    bits = 0;
                    drive = value >>> 7;
                } else {
                    stage = 0;
                    reading = false;
                    drive = 1;
                }
            }
        }
        clock = scl;
        data = sda;
    }
}
