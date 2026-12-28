/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      A1200 Gayle ATA task file.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.io.IOException;
import java.util.Arrays;

/**
 * A1200 Gayle ATA task file. PIO only; timings are not cycle accurate. Register aliases and serial
 * Gayle ID follow WinUAE gayle.cpp. Raw HDF sector bytes retain Amiga big-endian ordering.
 */
final class GayleIde {
    private final Gary gary;
    private final byte[] buffer = new byte[512];
    private int count = 1, sector = 1, cylinder, head, error = 1;
    private int status = 0x50, control, irq, enable, idBit, offset, remaining;
    private long lba;
    private boolean writing, identify;

    GayleIde(Gary gary) {
        this.gary = gary;
    }

    static boolean mapped(int address) {
        return (address & 0xff0000) == 0xda0000 || (address & 0xff0000) == 0xde0000;
    }

    private HardfileImage disk() {
        return gary.getHardfiles()[(head >>> 4) & 1];
    }

    private int reg(int address) {
        return ((address & 0xffff) & ~0x2020) >>> 2;
    }

    void reset() {
        count = sector = error = 1;
        cylinder = head = control = irq = enable = idBit = offset = remaining = 0;
        status = 0x50;
        writing = identify = false;
    }

    void tick() {
        if ((irq & enable & 0x80) != 0 && (control & 2) == 0) gary.ideInterrupt();
    }

    private void interrupt() {
        irq |= 0x80;
        tick();
    }

    int readByte(int address) {
        if ((address & 0xff0000) == 0xde0000)
            return (address & 0xffff) == 0x1000 && idBit < 8 ? ((0xd1 << idBit++) & 0x80) : 0;
        int off = address & 0xffff;
        if (off == 0x9000) return irq;
        if (off == 0xa000) return enable;
        if (off >= 0x4000) return 0;
        int r = reg(address);
        if (disk() == null) return r == 7 || r == 0x406 ? 0x7f : 0xff;
        switch (r) {
            case 1:
                return error;
            case 2:
                return count;
            case 3:
                return sector;
            case 4:
                return cylinder & 255;
            case 5:
                return cylinder >>> 8;
            case 6:
                return head;
            case 7:
                irq &= ~0x80;
                return status;
            case 0x406:
                return status;
            default:
                return 0xff;
        }
    }

    int readWord(int address) {
        if ((address & 0xff0000) == 0xda0000 && reg(address) == 0) {
            if ((status & 8) == 0 || writing) return 0xffff;
            int value = (buffer[offset] & 255) << 8 | buffer[offset + 1] & 255;
            offset += 2;
            if (offset == 512) nextSector();
            return value;
        }
        return readByte(address) << 8 | readByte(address + 1);
    }

    void writeWord(int address, int value) {
        if ((address & 0xff0000) == 0xda0000 && reg(address) == 0) {
            if ((status & 8) == 0 || !writing) return;
            buffer[offset++] = (byte) (value >>> 8);
            buffer[offset++] = (byte) value;
            if (offset == 512) nextSector();
        } else {
            writeByte(address, value >>> 8);
            writeByte(address + 1, value);
        }
    }

    void writeByte(int address, int value) {
        value &= 255;
        if ((address & 0xff0000) == 0xde0000) {
            idBit = 0;
            return;
        }
        int off = address & 0xffff;
        if (off == 0x9000) {
            irq &= value;
            return;
        }
        if (off == 0xa000) {
            enable = value;
            tick();
            return;
        }
        if (off >= 0x4000) return;
        switch (reg(address)) {
            case 2:
                count = value;
                break;
            case 3:
                sector = value;
                break;
            case 4:
                cylinder = (cylinder & 0xff00) | value;
                break;
            case 5:
                cylinder = (cylinder & 255) | value << 8;
                break;
            case 6:
                head = value;
                break;
            case 7:
                command(value);
                break;
            case 0x406:
                if ((control & 4) != 0 && (value & 4) == 0) reset();
                control = value;
                break;
            default:
                break;
        }
    }

    private void fail(int reason) {
        error = reason;
        status = 0x51;
        remaining = 0;
        interrupt();
    }

    private void command(int command) {
        if (disk() == null) return;
        error = 0;
        irq &= ~0x80;
        status = 0x50;
        offset = 0;
        identify = false;
        writing = false;
        if (Boolean.getBoolean("jemu.ide.trace"))
            System.out.printf(
                    "[IDE] cmd=%02x count=%d cyl=%04x head=%02x sec=%02x%n",
                    command, count, cylinder, head, sector);
        switch (command) {
            case 0xec:
                Arrays.fill(buffer, (byte) 0);
                word(0, 0x40);
                word(1, disk().getCylinders());
                word(3, disk().getHeads());
                word(6, disk().getSectorsPerTrack());
                word(49, 0x200);
                word(53, 1);
                word(54, disk().getCylinders());
                word(55, disk().getHeads());
                word(56, disk().getSectorsPerTrack());
                long size = disk().getSectorCount();
                word(57, (int) size);
                word(58, (int) (size >>> 16));
                word(60, (int) size);
                word(61, (int) (size >>> 16));
                String model = "JEMU A1200 IDE HARDFILE                  ";
                for (int i = 0; i < 40; i++) buffer[54 + i] = (byte) model.charAt(i);
                identify = true;
                remaining = 1;
                status = 0x58;
                interrupt();
                break;
            case 0x20:
            case 0x21:
            case 0x30:
            case 0x31:
                writing = (command & 0x10) != 0;
                lba =
                        (head & 0x40) != 0
                                ? ((long) (head & 15) << 24 | (long) cylinder << 8 | sector)
                                : ((long) cylinder * disk().getHeads() + (head & 15))
                                                * disk().getSectorsPerTrack()
                                        + sector
                                        - 1;
                remaining = count == 0 ? 256 : count;
                if (lba < 0 || lba + remaining > disk().getSectorCount()) {
                    fail(0x10);
                    break;
                }
                status = 0x58;
                if (!writing) {
                    load();
                    interrupt();
                }
                break;
            case 0xe7:
                try {
                    disk().flush();
                    interrupt();
                } catch (IOException ex) {
                    fail(0x40);
                }
                break;
            case 0x10:
            case 0x90:
            case 0x91:
            case 0xef:
                if (command == 0x90) error = 1;
                interrupt();
                break;
            default:
                fail(4);
        }
    }
    // ATA IDENTIFY words are little endian on this bus (unlike raw Amiga sectors).
    private void word(int index, int value) {
        buffer[index * 2] = (byte) value;
        buffer[index * 2 + 1] = (byte) (value >>> 8);
    }

    private void load() {
        gary.hardDriveAccess((head >>> 4) & 1, lba, 1);
        try {
            disk().readSector(lba, buffer);
        } catch (IOException ex) {
            fail(0x40);
        }
    }

    private void nextSector() {
        try {
            if (writing) {
                gary.hardDriveAccess((head >>> 4) & 1, lba, 1);
                disk().writeSector(lba, buffer);
            }
        } catch (IOException ex) {
            fail(0x40);
            return;
        }
        offset = 0;
        if (!identify) {
            // On completion ATA reports the LAST transferred sector, not
            // the following one (WinUAE ide.cpp: last ? nsec - 1 : nsec).
            // Kickstart scsi.device reads this address when splitting large
            // requests into 256-sector commands and advances it itself.
            // Advancing here as well silently skipped a sector per split.
            if (remaining > 1) ++lba;
            count = (count - 1) & 255;
            if ((head & 0x40) != 0) {
                sector = (int) lba & 255;
                cylinder = (int) (lba >>> 8) & 65535;
                head = (head & 0xf0) | (int) (lba >>> 24) & 15;
            } else {
                sector = (int) (lba % disk().getSectorsPerTrack()) + 1;
                long track = lba / disk().getSectorsPerTrack();
                head = (head & 0xf0) | (int) (track % disk().getHeads());
                cylinder = (int) (track / disk().getHeads());
            }
        }
        if (--remaining == 0) status = 0x50;
        else if (!writing) load();
        if (writing || remaining > 0) interrupt();
    }
}
