/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      HD63463/ST506 register interface.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.archimedes;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** HD63463/ST506 register interface. Image reads are streamed; original is read-only. */
final class ArchimedesHardDisk {
    private static final class Activity extends jemu.core.device.storage.floppy.Drive {
        Activity() {
            super(1);
            name = "HD0";
        }

        @Override
        public boolean isHardDisk() {
            return true;
        }
    }

    final jemu.core.device.storage.floppy.Drive activity = new Activity();
    private int activityCycles;

    private void pulse() {
        activityCycles = 400000;
        activity.setActive(true);
    }

    private final ArchimedesIOC ioc;
    private RandomAccessFile image;
    private String path;
    private final int[] params = new int[16], result = new int[16];
    private final byte[] buffer = new byte[256];
    private int pp,
            rp,
            status,
            mask,
            command,
            position,
            remaining,
            delay,
            heads = 16,
            sectors = 32,
            sectorSize = 256,
            track;
    private final Map<Long, byte[]> changes = new HashMap<>();
    private RandomAccessFile overlay;
    private long offset;
    private boolean request;
    int reads, commands;

    ArchimedesHardDisk(ArchimedesIOC ioc) {
        this.ioc = ioc;
    }

    void mount(String name) throws IOException {
        String nextPath = Paths.get(name).toAbsolutePath().toString();
        RandomAccessFile next = new RandomAccessFile(name, "r"), nextOverlay = null;
        Map<Long, byte[]> nextChanges = new HashMap<>();
        try {
            if (next.length() < 2097152) throw new IOException("Not a hard-disc image");
            byte[] record = new byte[64];
            next.seek(0xdc0);
            next.readFully(record);
            int shift = record[0] & 255, s = record[1] & 255, h = record[2] & 255;
            if (shift < 8 || shift > 12 || s == 0 || h == 0)
                throw new IOException("No supported ADFS disc record at 0xDC0");
            File cow = new File(nextPath + ".jemu-cow");
            if (cow.exists()) {
                nextOverlay = new RandomAccessFile(cow, "rw");
                if (nextOverlay.readInt() != 0x4a484431 || nextOverlay.readLong() != next.length())
                    throw new IOException("HDD overlay does not match image");
                while (nextOverlay.getFilePointer() < nextOverlay.length()) {
                    long sector = nextOverlay.readLong();
                    byte[] bytes = new byte[256];
                    nextOverlay.readFully(bytes);
                    if (sector < 0 || sector > (next.length() - 256) / 256)
                        throw new IOException("Invalid overlay sector");
                    nextChanges.put(sector, bytes);
                }
            }
            if (image != null) image.close();
            if (overlay != null) overlay.close();
            image = next;
            next = null;
            overlay = nextOverlay;
            nextOverlay = null;
            path = nextPath;
            changes.clear();
            changes.putAll(nextChanges);
            sectorSize = 1 << shift;
            sectors = s;
            heads = h;
            reset();
        } finally {
            if (next != null) next.close();
            if (nextOverlay != null) nextOverlay.close();
        }
    }

    private void saveSector(long sector) throws IOException {
        if (overlay == null) {
            overlay = new RandomAccessFile(path + ".jemu-cow", "rw");
            overlay.writeInt(0x4a484431);
            overlay.writeLong(image.length());
        }
        overlay.seek(overlay.length());
        overlay.writeLong(sector);
        overlay.write(buffer);
        overlay.getFD().sync();
        changes.put(sector, buffer.clone());
    }

    String getPath() {
        return path;
    }

    boolean present() {
        return image != null;
    }

    void close() {
        try {
            if (image != null) image.close();
            if (overlay != null) overlay.close();
        } catch (IOException e) {
        }
        image = null;
        overlay = null;
        changes.clear();
        path = null;
        reset();
    }

    void reset() {
        activityCycles = 0;
        activity.setActive(false);
        pp =
                rp =
                        status =
                                mask =
                                        command =
                                                position =
                                                        remaining =
                                                                delay =
                                                                        track =
                                                                                reads =
                                                                                        commands =
                                                                                                0;
        request = false;
        irq();
    }

    boolean handles(int a) {
        return ((a >>> 16) & 7) == 5 && ((a >>> 19) & 3) == 1;
    }

    private void irq() {
        ioc.hardDiskSignal(request || (status & (~mask) & 0x38) != 0);
    }

    private void reply(int... values) {
        Arrays.fill(result, 0);
        System.arraycopy(values, 0, result, 0, Math.min(16, values.length));
        rp = 0;
    }

    private void finish(int error) {
        status = 0x20 | (error != 0 ? 4 : 0);
        request = false;
        command = 0;
        remaining = 0;
        reply(0, error, params[0], params[1], params[2], params[3], params[4], params[5], 0, 0);
        irq();
    }

    void tick() {
        if (activityCycles > 0 && --activityCycles == 0) activity.setActive(false);
        if (delay > 0 && --delay == 0) {
            if (remaining == 0) {
                finish(0);
                return;
            }
            try {
                if (command == 0x40) {
                    byte[] changed = changes.get(offset / 256);
                    if (changed != null) System.arraycopy(changed, 0, buffer, 0, 256);
                    else {
                        image.seek(offset);
                        image.readFully(buffer);
                    }
                    offset += 256;
                    remaining -= 256;
                }
                position = 0;
                request = true;
                pulse();
                irq();
            } catch (IOException e) {
                finish(0x20);
            }
        }
    }

    int read(int a) {
        reads++;
        if (Boolean.getBoolean("jemu.archimedes.traceHDD") && reads < 80)
            System.out.printf("HDC read %08x status=%02x%n", a, status);
        if ((a & 8) != 0) {
            if (!request) return 0xffff;
            int v = (buffer[position] & 255) | ((buffer[position + 1] & 255) << 8);
            position += 2;
            if (position == 256) {
                request = false;
                delay = 40;
                irq();
            }
            return v;
        }
        if ((a & 32) == 0) return 255;
        if ((a & 4) == 0) return status << 8;
        int v = (result[rp & 15] << 8) | result[(rp + 1) & 15];
        rp = (rp + 2) & 15;
        return v;
    }

    void write(int a, int v) {
        v &= 65535;
        if ((a & 8) != 0) {
            if (command == 0x87 && request) {
                buffer[position++] = (byte) v;
                buffer[position++] = (byte) (v >>> 8);
                if (position == 256) {
                    try {
                        saveSector(offset / 256);
                        pulse();
                        offset += 256;
                        remaining -= 256;
                        request = false;
                        delay = 40;
                        irq();
                    } catch (IOException e) {
                        finish(0x40);
                    }
                }
            }
            return;
        }
        if ((a & 32) != 0) return;
        if ((a & 4) != 0) {
            if (pp < 16) {
                params[pp++] = (v >>> 8) & 255;
                params[pp++] = v & 255;
            }
            return;
        }
        pp = 0;
        commands++;
        if (Boolean.getBoolean("jemu.archimedes.traceHDD"))
            System.out.printf("HDC command %02x params=%s%n", v, Arrays.toString(params));
        if (v == 8) {
            status = pp = rp = command = remaining = delay = 0;
            request = false;
            irq();
            return;
        }
        if ((v & 0xf0) == 0xf0) {
            finish(0);
            reply(0, 4);
            return;
        }
        status = 0;
        request = false;
        irq();
        switch (v) {
            case 0x10:
            case 0x18:
                reply(0, 0);
                break;
            case 0xe8:
                mask = params[1] & 0x38;
                reply(0, 0);
                break;
            case 0x28:
                reply(
                        0,
                        0,
                        params[0],
                        0,
                        present() && (params[0] & 3) == 1 ? (track == 0 ? 0xe0 : 0xc0) : 0,
                        0);
                break;
            case 0xc0:
                if (present()) pulse();
                track = (params[2] << 8) | params[3];
                status = 0x30;
                reply(0, 0, params[0], present() ? 2 : 0);
                irq();
                break;
            case 0xc8:
                if (present()) pulse();
                track = 0;
                status = 0x30;
                reply(0, 0, params[0], present() ? 2 : 0);
                irq();
                break;
            case 0x40:
            case 0x48:
            case 0x87:
                if (!present() || (params[0] & 3) != 1) {
                    finish(0x20);
                    break;
                }
                offset =
                        (((long) ((params[2] << 8) | params[3]) * heads + params[4]) * sectors
                                        + params[5])
                                * 256;
                remaining = ((params[6] << 8) | params[7]) * 256;
                try {
                    if (offset < 0 || remaining < 0 || offset + remaining > image.length()) {
                        finish(0x24);
                        break;
                    }
                } catch (IOException e) {
                    finish(0x20);
                    break;
                }
                if (v == 0x48) {
                    finish(0);
                    break;
                }
                command = v;
                status = 0x80;
                delay = 40;
                break;
            default:
                finish(v == 0x87 || v == 0xa3 ? 0x40 : 8);
                break;
        }
    }
}
