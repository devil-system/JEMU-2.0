/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      HCCS Ultimate CD-ROM podule with Mitsumi FX001D data command protocol.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.archimedes;

import java.io.*;
import java.util.*;
/** HCCS Ultimate CD-ROM podule with Mitsumi FX001D data command protocol. */
final class ArchimedesCDROM {
    private static final class Activity extends jemu.core.device.storage.floppy.Drive {
        Activity() {
            super(1);
            name = "CD-ROM";
        }

        public boolean isCDROM() {
            return true;
        }
    }

    final jemu.core.device.storage.floppy.Drive activity = new Activity();
    private boolean changed, available = true;
    private byte[] rom;
    private ArchimedesCDImage image;
    private int page,
            state,
            command,
            mode,
            driveMode,
            need,
            pp,
            timer,
            ledCycles,
            rp,
            wp,
            pos,
            len,
            lba,
            count,
            toc;
    private final int[] params = new int[6], reply = new int[32];
    private final byte[] data = new byte[2352];
    int sectorsRead, commands;

    void setROM(byte[] bytes) {
        if (bytes.length != 131072) throw new IllegalArgumentException("HCCS ROM size");
        rom = bytes.clone();
        reset();
    }

    void setAvailable(boolean value) {
        available = value;
    }

    boolean enabled() {
        return available && rom != null;
    }

    boolean handles(int a) {
        return enabled() && ((a >>> 16) & 7) == 4 && ((a >>> 14) & 3) == 0;
    }

    String getPath() {
        return image == null ? null : image.path;
    }

    void mount(String path) throws IOException {
        ArchimedesCDImage next = new ArchimedesCDImage(path);
        if (image != null) image.close();
        image = next;
        reset();
        changed = true;
    }

    void eject() {
        try {
            if (image != null) image.close();
        } catch (IOException e) {
        }
        image = null;
        reset();
        changed = true;
    }

    void reset() {
        page =
                state =
                        timer =
                                ledCycles =
                                        need =
                                                pp =
                                                        rp =
                                                                wp =
                                                                        pos =
                                                                                len =
                                                                                        count =
                                                                                                mode =
                                                                                                        driveMode =
                                                                                                                toc =
                                                                                                                        0;
        activity.setActive(false);
    }

    private void response(int... values) {
        rp = 0;
        wp = values.length;
        System.arraycopy(values, 0, reply, 0, wp);
        state = 3;
    }

    private static int bcd(int n) {
        return (n / 10) * 16 + n % 10;
    }

    private static int binary(int n) {
        return (n >>> 4) * 10 + (n & 15);
    }

    private void busy() {
        state = 2;
        timer = 16000;
    }

    void tick() {
        if (ledCycles > 0 && --ledCycles == 0) activity.setActive(false);
        if (timer > 0 && --timer == 0) run();
    }

    int read(int a) {
        int off = a & 0x3fff;
        if (off < 0x2000) return rom[(page * 2048 + ((off & 0x1fff) >>> 2)) & 0x1ffff] & 255;
        if ((off & 0xff00) != 0x3200) return 255;
        if ((off & 0xfc) == 0x20) return state == 3 ? 251 : state == 4 ? 253 : 255;
        if ((off & 0xfc) != 0) return 255;
        if (state == 3) {
            int v = reply[rp++];
            if (rp == wp) state = 0;
            return v;
        }
        if (state == 4) {
            int v = data[pos++] & 255;
            if (pos == len) busy();
            return v;
        }
        return 255;
    }

    void write(int a, int value) {
        value &= 255;
        int off = a & 0x3f00;
        if (off == 0x3000) {
            page = value;
            return;
        }
        if (off != 0x3200 || (a & 0xfc) != 0) return;
        if (state == 1) {
            params[pp++] = value;
            if (pp == need) busy();
            return;
        }
        if (state != 0) return;
        command = value;
        commands++;
        pp = 0;
        need =
                (value == 0x50 || value == 0xa0)
                        ? 1
                        : value == 0x90
                                ? 2
                                : (value == 0xc0 || value == 0xc1) ? 6 : value == 0xae ? 4 : 0;
        if (Boolean.getBoolean("jemu.archimedes.traceCD"))
            System.out.printf("MCD command %02x%n", value);
        count = 0;
        if (need > 0) state = 1;
        else busy();
    }

    private void run() {
        switch (command) {
            case 0xdc:
                response(0, 'D', 3);
                break;
            case 0x40:
                response(changed ? 160 : image == null ? 128 : 64);
                changed = false;
                break;
            case 0x60:
                response(0);
                break;
            case 0x11:
                response(0, 0, 0, 0, 0);
                break;
            case 0x10:
                if (image == null) {
                    response(128);
                    break;
                }
                int total = image.sectors + 150;
                response(
                        0,
                        1,
                        1,
                        bcd(total / 4500),
                        bcd(total % 4500 / 75),
                        bcd(total % 75),
                        0,
                        2,
                        0);
                break;
            case 0x20:
                if ((mode & 4) != 0) {
                    int point = toc++ % 4;
                    int index = point == 0 ? 0xa0 : point == 1 ? 0xa1 : point == 2 ? 0xa2 : 1;
                    int address = point == 2 && image != null ? image.sectors + 150 : 150;
                    response(
                            0,
                            0x14,
                            0,
                            index,
                            0,
                            0,
                            0,
                            0,
                            point < 2 ? 1 : bcd(address / 4500),
                            point < 2 ? 0 : bcd(address % 4500 / 75),
                            point < 2 ? 0 : bcd(address % 75));
                } else response(0, 0x14, 1, 1, 0, 0, 0, 0, 0, 2, 0);
                break;
            case 0x50:
                mode = params[0];
                toc = 0;
                response(0);
                break;
            case 0xa0:
                driveMode = params[0];
                response(0);
                break;
            case 0xc2:
                response(0, driveMode);
                break;
            case 0x90:
            case 0xae:
            case 0x70:
            case 0xf0:
                response(0);
                break;
            case 0xf6:
                eject();
                response(0);
                break;
            case 0xc0:
            case 0xc1:
                if (count == 0) {
                    lba =
                            (binary(params[0]) * 60 + binary(params[1])) * 75
                                    + binary(params[2])
                                    - 150;
                    count = (params[3] << 16) | (params[4] << 8) | params[5];
                }
                if (image == null) {
                    response(128);
                    break;
                }
                if (count <= 0) {
                    response(0);
                    break;
                }
                try {
                    boolean raw = (mode & 64) != 0;
                    image.read(lba++, data, raw);
                    sectorsRead++;
                    if (--count == 0) count = -1;
                    len = raw ? 2352 : 2048;
                    pos = 0;
                    state = 4;
                    activity.setActive(true);
                    ledCycles = 400000;
                } catch (IOException e) {
                    response(4);
                }
                break;
            default:
                response(1);
                break;
        }
    }
}
