/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Open-drain DS1307 I2C slave on ports 103B/113B, including battery RAM.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.next;

import java.time.ZonedDateTime;
import java.nio.file.*;
import java.io.IOException;

/** Open-drain DS1307 I2C slave on ports 103B/113B, including battery RAM. */
final class NextRTC {
    private boolean scl = true, master = true, slave = true, started, reading, wrotePointer;
    private int phase, bits, shift, pointer, data;
    private final byte[] ram = new byte[64];
    private final Path path;

    NextRTC(Path path) {
        this.path = path;
        try {
            byte[] b = Files.readAllBytes(path);
            System.arraycopy(b, 0, ram, 0, Math.min(b.length, 64));
        } catch (IOException ignored) {
        }
    }

    int readSDA() {
        return master && slave ? 1 : 0;
    }

    int readSCL() {
        return scl ? 1 : 0;
    }

    void sda(int value) {
        boolean old = master && slave;
        master = (value & 1) != 0;
        boolean now = master && slave;
        if (!scl || old == now) return;
        if (!now) {
            started = true;
            phase = 0;
            bits = shift = 0;
            slave = true;
        } else {
            started = false;
            slave = true;
        }
    }

    void scl(int value) {
        boolean bit = (value & 1) != 0;
        if (bit == scl) return;
        scl = bit;
        if (!started) return;
        if (bit) {
            switch (phase) {
                case 0:
                case 2:
                    shift = ((shift << 1) | readSDA()) & 255;
                    bits++;
                    break;
                case 4:
                    bits++;
                    break;
                case 5:
                    if (readSDA() != 0) phase = 6;
                    else {
                        pointer = (pointer + 1) & 63;
                        phase = 4;
                        bits = -1;
                    }
                    break;
            }
        } else
            switch (phase) {
                case 0:
                    if (bits < 8) break;
                    if ((shift >>> 1) == 0x68) {
                        reading = (shift & 1) != 0;
                        slave = false;
                        phase = 1;
                    } else {
                        slave = true;
                        phase = 6;
                    }
                    break;
                case 1:
                    slave = true;
                    bits = shift = 0;
                    if (reading) {
                        data = read(pointer);
                        phase = 4;
                        drive();
                    } else {
                        phase = 2;
                        wrotePointer = false;
                    }
                    break;
                case 2:
                    if (bits < 8) break;
                    if (!wrotePointer) {
                        pointer = shift & 63;
                        wrotePointer = true;
                    } else {
                        if (pointer >= 8) ram[pointer] = (byte) shift;
                        pointer = (pointer + 1) & 63;
                    }
                    slave = false;
                    phase = 3;
                    break;
                case 3:
                    slave = true;
                    bits = shift = 0;
                    phase = 2;
                    break;
                case 4:
                    if (bits == -1) {
                        data = read(pointer);
                        bits = 0;
                        drive();
                    } else if (bits < 8) drive();
                    else {
                        slave = true;
                        phase = 5;
                    }
                    break;
                case 6:
                    slave = true;
                    break;
            }
    }

    private void drive() {
        slave = (data & 128) != 0;
        data = (data << 1) & 255;
    }

    private static int bcd(int n) {
        return (n / 10) * 16 + n % 10;
    }

    private int read(int r) {
        ZonedDateTime t = ZonedDateTime.now();
        switch (r) {
            case 0:
                return bcd(t.getSecond());
            case 1:
                return bcd(t.getMinute());
            case 2:
                return bcd(t.getHour());
            case 3:
                return t.getDayOfWeek().getValue() % 7 + 1;
            case 4:
                return bcd(t.getDayOfMonth());
            case 5:
                return bcd(t.getMonthValue());
            case 6:
                return bcd(t.getYear() % 100);
            case 7:
                return 0;
            default:
                return ram[r & 63] & 255;
        }
    }

    void save() {
        try {
            Files.createDirectories(path.toAbsolutePath().getParent());
            Files.write(path, ram);
        } catch (IOException e) {
            System.err.println("Next RTC: " + e.getMessage());
        }
    }
}
