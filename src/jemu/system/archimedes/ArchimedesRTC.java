/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      PCF8583-style I2C byte addressing.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.archimedes;

/** PCF8583-style I2C byte addressing. CMOS survives machine reset in this instance. */
final class ArchimedesRTC {
    private final byte[] bytes = new byte[256];
    private boolean riscos3;
    private int clock = 1, data = 1, drive = 1, stage, bits, value, pointer, next;
    private boolean ack, ackClock, reading, masterAck;

    ArchimedesRTC() {
        bytes[0x10] = 0;
        bytes[0x11] = 0;
        bytes[0xc7] = 1; /* RISC OS 2: one fitted floppy drive */
        bytes[0xd4] = (byte) 0xf0; /* Configure SoundDefault 1 7 1 */
        // FileLangCMOS (&05), mapped by RISC OS to physical &45. Leaving
        // this zero lets an expansion filing system become current at boot;
        // unqualified floppy paths such as :0 then no longer address ADFS.
        bytes[0x45] = 8;
        bytes[0x3f] = 8; // Configure FileSystem ADFS, including checksum.
    }

    void configureROM(boolean riscos3) {
        this.riscos3 = riscos3;
        int old = bytes[0x14] & 255, mode = riscos3 ? 12 : 0;
        bytes[0x14] = (byte) mode;
        bytes[0x3f] += (byte) (mode - old);
    }

    void setHardDiskPresent(boolean present) {
        int old = bytes[0xc7] & 255, value = (old & ~0x38) | (present ? 8 : 0);
        bytes[0xc7] = (byte) value;
        bytes[0x3f] += (byte) (value - old);
    }

    void setDesktopAutoboot(boolean enabled) {
        int language = enabled ? (riscos3 ? 10 : 3) : 0; // one-based ROM module number of Desktop
        bytes[0x3f] = (byte) ((bytes[0x3f] & 255) - (bytes[0xf9] & 255) + language);
        bytes[0xf9] = (byte) language;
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
