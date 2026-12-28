/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      SuperIO 765 command FIFO and IOMD byte-DMA/FIQ handshake.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.riscpc;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import jemu.core.device.storage.floppy.Drive;
/** SuperIO 765 command FIFO and IOMD byte-DMA/FIQ handshake. */
final class RiscPCFloppy {
    final Drive[] drives = {new Drive(2), new Drive(2)};
    private final RiscPCIOMD io;
    private final RiscPCDiscImage[] disks = new RiscPCDiscImage[2];
    private final Path[] paths = new Path[2];
    private final boolean[] dirty = new boolean[2], changed = new boolean[2];
    private final ArrayDeque<Integer> reply = new ArrayDeque<>();
    private final int[] p = new int[10], cylinder = new int[2];
    private int rate,
            resetReplies,
            rotation,
            idIndex,
            command,
            need,
            pp,
            dor,
            st0 = 0xc0,
            delay,
            led,
            drive,
            head,
            sector,
            n,
            pos;
    private byte[] buffer;
    private boolean writing, tc;

    RiscPCFloppy(RiscPCIOMD io) {
        this.io = io;
        drives[0].setName("D0");
        drives[1].setName("D1");
    }

    String state() {
        return "FDC command="
                + command
                + " pos="
                + pos
                + " len="
                + (buffer == null ? 0 : buffer.length)
                + " delay="
                + delay
                + " sector="
                + sector
                + " TC="
                + tc
                + " IRQ="
                + io.b
                + " FIQ="
                + io.f;
    }

    void reset() {
        reply.clear();
        rate = resetReplies = rotation = idIndex = command = need = pp = dor = delay = led = 0;
        buffer = null;
        io.f &= ~1;
        io.b &= ~16;
        Arrays.fill(cylinder, 0);
        for (Drive d : drives) d.setActive(false);
    }

    void mount(int d, String name) throws IOException {
        Path source = Paths.get(name).toAbsolutePath().normalize();
        Path folder =
                Paths.get(
                        "system/riscpc/state/floppy",
                        Integer.toHexString(source.toString().hashCode()));
        Files.createDirectories(folder);
        Path copy = folder.resolve(source.getFileName());
        if (!Files.exists(copy)) Files.copy(source, copy);
        RiscPCDiscImage next = new RiscPCDiscImage(name, Files.readAllBytes(copy));
        eject(d);
        disks[d] = next;
        paths[d] = copy;
        changed[d] = true;
        drives[d].setDisc(Drive.BOTH_HEADS, next);
    }

    void eject(int d) throws IOException {
        if (dirty[d] && disks[d] != null) Files.write(paths[d], disks[d].export());
        dirty[d] = false;
        disks[d] = null;
        paths[d] = null;
        changed[d] = true;
        drives[d].setDisc(Drive.BOTH_HEADS, null);
    }

    void result(int... values) {
        if (Boolean.getBoolean("jemu.riscpc.traceFloppy"))
            System.out.println("FDC result " + Arrays.toString(values));
        reply.clear();
        for (int v : values) reply.add(v & 255);
        need = pp = delay = 0;
        buffer = null;
        io.f &= ~1;
        if (command != 4 && command != 8 && command != 16) io.b |= 16;
    }

    int read(int port) {
        if (port == 0x3f4) {
            io.b &= ~16;
            return buffer != null || delay > 0
                    ? 0x10
                    : need > 0 ? 0x90 : reply.isEmpty() ? 0x80 : 0xd0;
        }
        if (port == 0x3f5) return reply.isEmpty() ? 0 : reply.remove();
        if (port == 0x3f7) return disks[dor & 1] == null || changed[dor & 1] ? 128 : 0;
        return 0;
    }

    void write(int port, int value) {
        value &= 255;
        if (port == 0x3f7) {
            rate = value & 3;
            return;
        }
        if (port == 0x3f2) {
            if ((value & 4) != 0 && (dor & 4) == 0) {
                reset();
                delay = 1000;
                command = 0x100;
            }
            dor = value;
            return;
        }
        if (port != 0x3f5) return;
        if (need > 0) {
            p[pp++] = value;
            if (pp == need) {
                need = 0;
                if (command == 4) execute();
                else if (command == 10) {
                    int d = p[0] & 1,
                            h = (p[0] >>> 2) & 1,
                            count =
                                    disks[d] == null || disks[d].dataRate() != rate
                                            ? 0
                                            : disks[d].getSectorCount(cylinder[d], h);
                    if (count > 0) {
                        int slot = 400000 / count;
                        idIndex = Math.min(count - 1, rotation / slot);
                        delay = Math.max(1, slot - rotation % slot);
                    } else {
                        idIndex = 0;
                        delay = 32000;
                    }
                } else delay = 200;
            }
            return;
        }
        command = value & 31;
        pp = 0;
        reply.clear();
        switch (command) {
            case 3:
                need = 2;
                break;
            case 4:
            case 7:
            case 10:
                need = 1;
                break;
            case 15:
                need = 2;
                break;
            case 19:
                need = 3;
                break;
            case 5:
            case 6:
            case 22:
                need = 8;
                break;
            case 8:
            case 16:
                execute();
                break;
            default:
                result(0x80);
        }
    }

    void tick() {
        int selected = dor & 1;
        if ((dor & (0x10 << selected)) != 0 && disks[selected] != null) {
            if (++rotation >= 400000) {
                rotation = 0;
                io.a |= 4;
            }
        } else rotation = 0;
        if (led > 0 && --led == 0) for (Drive d : drives) d.setActive(false);
        if (delay > 0 && --delay == 0) {
            if (buffer != null) {
                io.f |= 1;
                return;
            }
            execute();
        }
    }

    private void execute() {
        if (Boolean.getBoolean("jemu.riscpc.traceFloppy"))
            System.out.printf(
                    "FDC cmd=%x p=%s dor=%x changed=%s%n",
                    command, Arrays.toString(p), dor, Arrays.toString(changed));
        drive = p[0] & 1;
        head = (p[0] >>> 2) & 1;
        switch (command) {
            case 0x100:
                st0 = 0xc0;
                resetReplies = 4;
                io.b |= 16;
                break;
            case 3:
            case 19:
                break;
            case 16:
                result(0x90);
                break;
            case 8:
                if (resetReplies > 0) result(0xc0 | (4 - resetReplies--), 0);
                else result(st0, cylinder[drive]);
                break;
            case 4:
                result(
                        (p[0] & 7)
                                | 8
                                | (disks[drive] != null ? 32 : 0)
                                | (cylinder[drive] == 0 ? 16 : 0));
                break;
            case 7:
            case 15:
                cylinder[drive] = command == 7 ? 0 : p[1];
                changed[drive] = false;
                st0 = 0x20 | (p[0] & 7);
                io.b |= 16;
                break;
            case 10:
                {
                    RiscPCDiscImage d = disks[drive];
                    int[] id =
                            d == null || d.dataRate() != rate
                                    ? null
                                    : d.getSectorID(cylinder[drive], head, idIndex);
                    if (id == null) result(0x40 | drive, 4, 0, cylinder[drive], head, 0, 0);
                    else result(p[0] & 7, 0, 0, id[0], id[1], id[2], id[3]);
                    break;
                }
            case 5:
            case 6:
            case 22:
                cylinder[drive] = p[1];
                head = p[2];
                sector = p[3];
                n = p[4];
                writing = command == 5;
                tc = false;
                startSector();
                break;
        }
    }

    private void startSector() {
        if (Boolean.getBoolean("jemu.riscpc.traceFloppy"))
            System.out.printf("FDC sector C=%d H=%d R=%d N=%d%n", cylinder[drive], head, sector, n);
        RiscPCDiscImage d = disks[drive];
        byte[] data =
                d == null || d.dataRate() != rate
                        ? null
                        : d.readSector(cylinder[drive], head, cylinder[drive], head, sector, n);
        if (data == null) {
            result(0x40 | (p[0] & 7), 4, 0, cylinder[drive], head, sector, n);
            return;
        }
        if (command == 22) {
            finish();
            return;
        }
        buffer = writing ? new byte[data.length] : data;
        pos = 0;
        led = 400000;
        drives[drive].setActive(true);
        delay = 64;
    }

    int dmaRead(int address) {
        if (buffer == null || writing) return 255;
        int value = buffer[pos++] & 255;
        transfer(address);
        return value;
    }

    void dmaWrite(int address, int value) {
        if (buffer == null || !writing) return;
        buffer[pos++] = (byte) value;
        transfer(address);
    }

    private void transfer(int address) {
        io.f &= ~1;
        if (address == 0x302a000) {
            tc = true;
            if (Boolean.getBoolean("jemu.riscpc.traceFloppy"))
                System.out.printf("FDC TC pos=%d R=%d%n", pos, sector);
        }
        if (pos == buffer.length) {
            if (writing) {
                disks[drive].writeSector(
                        cylinder[drive], head, cylinder[drive], head, sector, n, buffer);
                dirty[drive] = true;
            }
            buffer = null;
            int completed = sector++;
            if (tc || completed >= p[5]) finish();
            else startSector();
        } else if (tc) {
            sector++;
            finish();
        } else delay = 64;
    }

    private void finish() {
        result(p[0] & 7, 0, 0, cylinder[drive], head, sector, n);
    }
}
