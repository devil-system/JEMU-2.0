/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TI peripheral disk card at CRU >1100, with inverted FD1771 registers.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ti99;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import jemu.core.device.storage.floppy.Drive;

/**
 * TI peripheral disk card at CRU >1100, with inverted FD1771 registers. Sector transfers are paced
 * at 125 kbit/s; READY waits advance all devices.
 */
public final class TI99Floppy {
    private final Drive[] drives = {new Drive(2), new Drive(2), new Drive(2)};
    private final TI99DiskImage[] images = new TI99DiskImage[3];
    private final boolean[] latch = new boolean[8];
    private final Runnable clock;
    private byte[] rom, buffer;
    private int selected = -1,
            track,
            sector,
            data,
            command,
            status,
            position,
            delay,
            motor,
            direction = 1;
    private boolean irq, drq, writing, searching;

    public TI99Floppy(Runnable clock) {
        this.clock = clock;
    }

    public void loadROM(byte[] value) {
        if (value.length != 8192) throw new IllegalArgumentException("Disk DSR must be 8 KiB");
        rom = value.clone();
    }

    public Drive[] getDrives() {
        return drives.clone();
    }

    public String getDiskName(int drive) {
        return images[drive] == null
                ? "(leer)"
                : images[drive].getName() + (images[drive].readOnly ? " [Read Only]" : " [R/W]");
    }

    public boolean isSelected() {
        return latch[0] && rom != null;
    }

    public synchronized void mount(int drive, Path path, boolean readOnly) throws IOException {
        if (drive < 0 || drive >= 3) throw new IllegalArgumentException("DSK1..DSK3 only");
        TI99DiskImage next = new TI99DiskImage(path, readOnly);
        try {
            eject(drive);
        } catch (IOException ex) {
            next.close();
            throw ex;
        }
        images[drive] = next;
        drives[drive].setDisc(Drive.BOTH_HEADS, next);
        drives[drive].setWriteProtected(readOnly);
    }

    public void eject(int drive) throws IOException {
        if (selected == drive) finish(0x80);
        if (images[drive] != null) images[drive].close();
        images[drive] = null;
        drives[drive].removeDisc();
    }

    public void close() throws IOException {
        for (int i = 0; i < 3; i++) eject(i);
    }

    public void reset() {
        Arrays.fill(latch, false);
        selected = -1;
        track = sector = data = status = command = delay = motor = 0;
        irq = drq = writing = searching = false;
        buffer = null;
        direction = 1;
        for (Drive drive : drives) {
            drive.setActive(false);
            drive.setCylinder(0);
        }
    }

    public void writeCRU(int bit, int value) {
        bit &= 7;
        boolean on = value != 0;
        if (bit == 1 && on && !latch[1]) motor = 12690000;
        latch[bit] = on;
        if (bit >= 4 && bit <= 6) {
            selected = -1;
            for (int i = 0; i < 3; i++) if (latch[i + 4]) selected = i;
        }
    }

    public int readCRU(int bit) {
        switch (bit) {
            case 0:
                return (status & 1) != 0 ? 1 : 0;
            case 1:
            case 2:
            case 3:
                return latch[bit + 3] && motor > 0 ? 1 : 0;
            case 4:
                return motor == 0 ? 1 : 0;
            case 6:
                return 1;
            case 7:
                return latch[7] ? 1 : 0;
            default:
                return 0;
        }
    }

    private void awaitReady() {
        while (latch[2] && motor > 0 && !irq && !drq) clock.run();
    }

    public int read(int address) {
        if (!isSelected()) return 0;
        if ((address & 0x1ff1) != 0x1ff0) return rom[address & 8191] & 255;
        awaitReady();
        if ((address & 8) != 0) return rom[address & 8191] & 255;
        int value = 0;
        switch ((address >>> 1) & 3) {
            case 0:
                value = status;
                irq = false;
                if ((command & 0x80) == 0) {
                    value &= ~6;
                    if (selected >= 0 && drives[selected].getCylinder() == 0) value |= 4;
                    if (motor % 600000 < 6000) value |= 2;
                } else if (drq) value |= 2;
                if (selected < 0 || images[selected] == null || motor == 0) value |= 128;
                if (selected >= 0 && images[selected] != null && images[selected].readOnly)
                    value |= 64;
                break;
            case 1:
                value = track;
                break;
            case 2:
                value = sector;
                break;
            case 3:
                value = data;
                if (drq && !writing && buffer != null) {
                    value = data = buffer[position++] & 255;
                    consumed();
                }
                break;
        }
        return value ^ 255;
    }

    public void write(int address, int value) {
        if (!isSelected() || (address & 0x1ff9) != 0x1ff8) return;
        awaitReady();
        value ^= 255;
        switch ((address >>> 1) & 3) {
            case 0:
                execute(value);
                break;
            case 1:
                track = value;
                break;
            case 2:
                sector = value;
                break;
            case 3:
                data = value;
                if (drq && writing && buffer != null) {
                    buffer[position++] = (byte) value;
                    consumed();
                }
                break;
        }
    }

    private void finish(int error) {
        if (Boolean.getBoolean("ti99.diskTrace"))
            System.out.printf(
                    "FDC done cmd=%02X track=%d sector=%d pos=%d error=%02X%n",
                    command, track, sector, position, error);
        status = (status & ~1) | error;
        irq = true;
        drq = false;
        delay = 0;
        searching = false;
        buffer = null;
        for (Drive drive : drives) drive.setActive(false);
    }

    private void execute(int value) {
        if (Boolean.getBoolean("ti99.diskTrace"))
            System.out.printf(
                    "FDC cmd=%02X track=%d sector=%d drive=%d motor=%d%n",
                    value, track, sector, selected, motor);
        if ((value & 0xf0) == 0xd0) {
            command = value;
            finish(0);
            irq = (value & 15) != 0;
            return;
        }
        if ((status & 1) != 0) return;
        command = value;
        status = 1;
        irq = drq = false;
        buffer = null;
        writing = false;
        if (selected < 0 || images[selected] == null || motor == 0) {
            finish(128);
            return;
        }
        drives[selected].setActive(true);
        if (value < 128) {
            int cylinder = drives[selected].getCylinder(), target = cylinder;
            switch (value & 0xf0) {
                case 0:
                    target = 0;
                    break;
                case 0x10:
                    target = data;
                    break;
                case 0x40:
                case 0x50:
                    direction = 1;
                    target++;
                    break;
                case 0x60:
                case 0x70:
                    direction = -1;
                    target--;
                    break;
                default:
                    target += direction;
            }
            target = Math.max(0, Math.min(79, target));
            if (value < 32 || (value & 16) != 0) track = target;
            drives[selected].setCylinder(target);
            delay =
                    Math.max(1, Math.abs(target - cylinder))
                            * new int[] {18000, 36000, 60000, 90000}[value & 3];
            searching = false;
        } else if (value <= 0xcf) {
            writing = value < 0xc0 && (value & 32) != 0;
            searching = true;
            delay = 18000;
        } else {
            finish(16);
        } // Track-format/raw-track commands not supported by sector dumps yet.
    }

    private void transfer() {
        TI99DiskImage image = selected < 0 ? null : images[selected];
        if (image == null) {
            finish(128);
            return;
        }
        if (writing && image.readOnly) {
            finish(64);
            return;
        }
        try {
            if ((command & 0xf0) == 0xc0) {
                int cylinder = drives[selected].getCylinder(), head = latch[7] ? 1 : 0;
                if (image.getSectorCount(cylinder, head) == 0) {
                    finish(16);
                    return;
                }
                buffer = new byte[] {(byte) cylinder, (byte) head, 0, 1, 0, 0};
                int crc = 0xffff;
                for (int j = -1; j < 4; j++) {
                    crc ^= (j < 0 ? 0xfe : buffer[j] & 255) << 8;
                    for (int bit = 0; bit < 8; bit++)
                        crc = ((crc << 1) ^ ((crc & 0x8000) != 0 ? 0x1021 : 0)) & 0xffff;
                }
                buffer[4] = (byte) (crc >>> 8);
                buffer[5] = (byte) crc;
                sector = cylinder;
                position = 0;
                drq = true;
                delay = 192 * 8;
                searching = false;
                return;
            }
            buffer =
                    image.readSector(
                            drives[selected].getCylinder(), latch[7] ? 1 : 0, track, 0, sector, 1);
            if (buffer == null) {
                finish(16);
                return;
            }
            position = 0;
            drq = true;
            delay = 192 * 8;
            searching = false;
        } catch (RuntimeException ex) {
            finish(16);
        }
    }

    private void consumed() {
        drq = false;
        if (position == buffer.length) {
            if (writing)
                try {
                    images[selected].writeSector(
                            drives[selected].getCylinder(),
                            latch[7] ? 1 : 0,
                            track,
                            0,
                            sector,
                            1,
                            buffer);
                } catch (RuntimeException ex) {
                    finish(16);
                    return;
                }
            if ((command & 16) != 0) {
                sector = (sector + 1) & 255;
                buffer = null;
                searching = true;
                delay = 18000;
            } else finish(0);
        } else delay = 192;
    }

    public void tick() {
        if (motor > 0 && --motor == 0 && (status & 1) != 0) finish(128);
        if (delay == 0 || --delay > 0) return;
        if (searching) transfer();
        else if (buffer != null) {
            if (drq) finish(4);
            else {
                drq = true;
                delay = 192 * 8;
            }
        } else finish(0);
    }
}
