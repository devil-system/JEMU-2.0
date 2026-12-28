/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Optional drive subboards.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui.board;

import java.awt.Color;
import java.lang.reflect.Field;
import java.util.*;
import java.util.function.ObjLongConsumer;
import jemu.core.cpu.Processor;
import jemu.core.device.Computer;
import jemu.core.device.Device;
import jemu.core.device.storage.floppy.C1541;
import jemu.core.device.storage.floppy.C1571;

/** Optional drive subboards. Observes CPU bus attempts, never reads drive memory. */
final class DriveBoardConnections {
    private final List<Runnable> attach = new ArrayList<Runnable>(),
            detach = new ArrayList<Runnable>();
    private final Map<String, Processor> processors = new HashMap<String, Processor>();
    private final Map<String, String> descriptions = new HashMap<String, String>();
    private volatile boolean active;
    private final Thread executionThread;

    DriveBoardConnections(
            Computer computer, List<BoardModel.Chip> chips, List<BoardModel.Link> links) {
        executionThread = executionThread(computer);
        double z = 0;
        for (BoardModel.Chip chip : chips) z = Math.max(z, chip.z + chip.depth / 2);
        if (computer instanceof jemu.system.c64.C64) {
            jemu.system.c64.C64 c = (jemu.system.c64.C64) computer;
            add(c.getRealDrive8(), 8, z + 1.5, chips, links);
            add(c.getRealDrive9(), 9, z + 5.3, chips, links);
        } else if (computer instanceof jemu.system.c128.C128D) {
            jemu.system.c128.C128D c = (jemu.system.c128.C128D) computer;
            add(c.getRealDrive8(), 8, z + 1.5, chips, links);
            add(c.getRealDrive9(), 9, z + 5.3, chips, links);
        }
    }

    private static Thread executionThread(Computer computer) {
        if (computer == null) return null;
        try {
            Field f = Computer.class.getDeclaredField("thread");
            f.setAccessible(true);
            return (Thread) f.get(computer);
        } catch (ReflectiveOperationException ex) {
            return null;
        }
    }

    private void add(
            Object drive,
            int unit,
            double z,
            List<BoardModel.Chip> chips,
            List<BoardModel.Link> links) {
        if (drive == null) return;
        boolean dual = drive instanceof C1571;
        Processor cpu =
                dual ? ((C1571) drive).getBoardProcessor() : ((C1541) drive).getBoardProcessor();
        String prefix = "drive" + unit, model = dual ? "1571" : "1541";
        String[] ids = {"cpu", "ram", "rom", "via1", "via2", "fdc", "cia"};
        String[] labels = {
            model + " CPU", "2K RAM", "ROM", "VIA 1 / IEC", "VIA 2", "WD1770", "CIA"
        };
        BoardModel.Link[] routes = new BoardModel.Link[7];
        for (int i = 0; i < (dual ? 7 : 5); i++) {
            String id = prefix + ids[i];
            chips.add(
                    new BoardModel.Chip(
                            id,
                            unit + ": " + labels[i],
                            -3.5 + (i % 4) * 2.3,
                            z + (i / 4) * 1.1,
                            1.9,
                            0.8,
                            new Color(43, 51, 64)));
            descriptions.put(
                    id,
                    "Drive "
                            + unit
                            + " / "
                            + model
                            + " / "
                            + labels[i]
                            + "\nDrive CPU byte accesses, including register mirrors. ROM writes are ignored by hardware. IEC line transitions and media transfers are not counted here.");
            if (i > 0) {
                routes[i] = new BoardModel.Link(prefix + "cpu", id);
                links.add(routes[i]);
            }
        }
        processors.put(prefix + "cpu", cpu);
        ObjLongConsumer<Device> listener =
                (target, event) -> {
                    if (!active || Thread.currentThread() != executionThread) return;
                    int address = (int) event & 65535;
                    boolean write = (event & (1L << 32)) != 0;
                    int index =
                            address < 0x1000
                                    ? 1
                                    : address >= 0x1800 && address < 0x1c00
                                            ? 3
                                            : address >= 0x1c00 && address < 0x2000
                                                    ? 4
                                                    : dual && address >= 0x2000 && address < 0x4000
                                                            ? 5
                                                            : dual
                                                                            && address >= 0x4000
                                                                            && address < 0x8000
                                                                    ? 6
                                                                    : address
                                                                                            >= (dual
                                                                                                    ? 0x8000
                                                                                                    : 0xc000)
                                                                                    && !write
                                                                            ? 2
                                                                            : -1;
                    if (index < 0) return;
                    if (write) routes[index].writes++;
                    else routes[index].reads++;
                };
        attach.add(() -> cpu.addBoardObserver(listener));
        detach.add(() -> cpu.removeBoardObserver(listener));
        jemu.core.device.storage.floppy.DriveBoardActivity activity =
                dual ? ((C1571) drive).getBoardActivity() : ((C1541) drive).getBoardActivity();
        for (int i = 0; i < 2; i++) {
            int slot = (dual ? 7 : 5) + i;
            String id = prefix + (i == 0 ? "iec" : "gcr");
            chips.add(
                    new BoardModel.Chip(
                            id,
                            unit + (i == 0 ? ": IEC SIGNALS" : ": GCR TRACK"),
                            -3.5 + (slot % 4) * 2.3,
                            z + (slot / 4) * 1.1,
                            1.9,
                            0.8,
                            new Color(43, 51, 64)));
        }
        descriptions.put(
                prefix + "iec",
                "IEC output transitions: host ATN / CLOCK / DATA and drive CLOCK / DATA.\nCounts individual output edges, not serial bytes or combined open-collector bus edges.\nFast serial SRQ is not included. First sample after opening establishes a baseline.");
        descriptions.put(
                prefix + "gcr",
                "Rotating GCR track stream.\nReads count consumed cells, including sync markers; writes count bytes actually placed in the track buffer.\nWrite-protected attempts are excluded. These are not decoded sector bytes or host-file writes.");
        BoardModel.Link serial = new BoardModel.Link(prefix + "via1", prefix + "iec");
        BoardModel.Link media = new BoardModel.Link(prefix + "via2", prefix + "gcr");
        links.add(serial);
        links.add(media);
        BoardModel.Link host = null;
        for (BoardModel.Chip chip : chips)
            if (chip.id.equals("cia2")) {
                host = new BoardModel.Link("cia2", prefix + "iec");
                links.add(host);
                break;
            }
        final BoardModel.Link hostLink = host;
        java.util.function.IntConsumer signals =
                event -> {
                    if (!active || Thread.currentThread() != executionThread) return;
                    int count = event >>> 8;
                    switch (event & 255) {
                        case 1:
                            serial.reads += count;
                            if (hostLink != null) hostLink.writes += count;
                            break;
                        case 2:
                            serial.writes += count;
                            if (hostLink != null) hostLink.reads += count;
                            break;
                        case 3:
                            media.reads += count;
                            break;
                        case 4:
                            media.writes += count;
                            break;
                        default:
                            break;
                    }
                };
        attach.add(() -> activity.add(signals));
        detach.add(() -> activity.remove(signals));
    }

    void start() {
        if (active) return;
        active = true;
        for (Runnable r : attach) r.run();
    }

    void stop() {
        if (!active) return;
        active = false;
        for (Runnable r : detach) r.run();
    }

    String state(String id) {
        String text = descriptions.get(id);
        Processor cpu = processors.get(id);
        return cpu == null
                ? text
                : text
                        + String.format(
                                "\nPC: $%04X  Cycles: %d",
                                cpu.getProgramCounter(), cpu.getCycles());
    }
}
