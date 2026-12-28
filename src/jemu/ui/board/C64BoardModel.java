/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Logical C64 layout, deliberately not a particular PCB revision.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui.board;

import java.awt.Color;
import java.util.Arrays;
import java.util.List;
import java.util.ArrayList;
import java.util.function.IntConsumer;
import jemu.system.c64.C64;
import jemu.core.device.io.M6526;

/** Logical C64 layout, deliberately not a particular PCB revision. */
final class C64BoardModel implements BoardModel {
    private final C64 computer;
    private final List<Chip> chips =
            new ArrayList<Chip>(
                    Arrays.asList(
                            chip("cpu", "6510 CPU", -2.6, -0.7, 1.5, 2.0),
                            chip("vic", "VIC-II", 0, -1.5, 1.5, 2.0),
                            chip("sid", "SID", 2.6, -1.5, 1.4, 1.6),
                            chip("cia1", "CIA 1", -2.6, 2.0, 1.5, 1.2),
                            chip("cia2", "CIA 2", 0, 2.0, 1.5, 1.2),
                            chip("ram", "64K RAM", 2.6, 1.0, 1.5, 1.3),
                            chip("basic", "BASIC ROM", -3.0, -3.0, 1.4, 0.65),
                            chip("kernal", "KERNAL", -1.2, -3.0, 1.4, 0.65),
                            chip("chargen", "CHAR ROM", 2.6, 2.8, 1.4, 0.65),
                            chip("pla", "PLA", 0, 0.6, 1.3, 0.7),
                            chip("color", "COLOR", 4.0, 2.4, 0.65, 1.2),
                            chip("cart", "CART/I-O", 4.0, -1.5, 0.65, 1.8)));
    private final List<Link> links = new ArrayList<Link>();
    private final Link[] cpuLinks = new Link[10];
    private final Link vicRam = new Link("vic", "ram"), vicChar = new Link("vic", "chargen");
    private final IntConsumer cpuObserver = this::cpuAccess, vicObserver = this::vicAccess;
    private volatile boolean active;
    private final DriveBoardConnections drives;

    C64BoardModel(C64 computer) {
        this.computer = computer;
        String[] targets = {
            "ram", "basic", "chargen", "kernal", "vic", "sid", "cia1", "cia2", "color", "cart"
        };
        for (int i = 0; i < targets.length; i++) {
            cpuLinks[i] = new Link("cpu", targets[i]);
            links.add(cpuLinks[i]);
        }
        links.add(vicRam);
        links.add(vicChar);
        drives = new DriveBoardConnections(computer, chips, links);
    }

    public List<Link> links() {
        return links;
    }

    public void start() {
        if (!active && computer != null) {
            active = true;
            drives.start();
            computer.addBoardAccessObserver(cpuObserver);
            computer.getVIC().addBoardAccessObserver(vicObserver);
        }
    }

    public void stop() {
        if (!active) return;
        active = false;
        drives.stop();
        if (computer != null) {
            computer.removeBoardAccessObserver(cpuObserver);
            computer.getVIC().removeBoardAccessObserver(vicObserver);
        }
    }

    static int cpuTarget(int event) {
        int address = event & 0xffff, region = event >>> 17;
        if (address <= 1) return -1; // Internal 6510 port, not a board transfer.
        switch (region) {
            case 0:
                return 0;
            case 1:
                return 1;
            case 2:
                return 2;
            case 4:
                return 3;
            case 5:
            case 6:
                return 9;
            case 3:
                if (address < 0xd400) return 4;
                if (address < 0xd800) return 5;
                if (address < 0xdc00) return 8;
                if (address < 0xdd00) return 6;
                if (address < 0xde00) return 7;
                return 9;
            default:
                return -1;
        }
    }

    private void cpuAccess(int event) {
        if (!active) return;
        int target = cpuTarget(event);
        if (target < 0) return;
        Link link = cpuLinks[target];
        if ((event & 0x10000) != 0) link.writes++;
        else link.reads++;
    }

    private void vicAccess(int address) {
        if (!active) return;
        if ((address & 0x7000) == 0x1000) vicChar.reads++;
        else vicRam.reads++;
    }

    private static Chip chip(String id, String label, double x, double z, double w, double d) {
        return new Chip(id, label, x, z, w, d, new Color(43, 51, 64));
    }

    public String title() {
        return "Commodore 64 - logical board";
    }

    public List<Chip> chips() {
        return chips;
    }

    public String state(String id) {
        String driveState = drives.state(id);
        if (driveState != null) return driveState;
        if ("cpu".equals(id))
            return String.format(
                    "MOS 6510\nPC: $%04X   A: $%02X   X: $%02X   Y: $%02X\nSP: $%02X\nCycles: %d\n%s",
                    computer.getCPU().getProgramCounter(),
                    computer.getCPU().getA(),
                    computer.getCPU().getX(),
                    computer.getCPU().getY(),
                    computer.getCPU().getSP(),
                    computer.getCPU().getCycles(),
                    computer.isRunning() ? "Running" : "Paused");
        if ("vic".equals(id)) return "VIC-II - Video\n" + computer.getVIC().getStateString();
        if ("sid".equals(id))
            return "SID - Audio\n"
                    + computer.getSID().getVoiceState(0)
                    + "\n"
                    + computer.getSID().getVoiceState(1)
                    + "\n"
                    + computer.getSID().getVoiceState(2);
        if ("cia1".equals(id)) return cia("CIA 1 - keyboard / joysticks", computer.getCIA1());
        if ("cia2".equals(id)) return cia("CIA 2 - VIC bank / IEC", computer.getCIA2());
        if ("ram".equals(id))
            return "64 KiB RAM\nAddress space $0000-$FFFF\nBanked CPU transfers; VIC fetches counted separately.";
        if ("color".equals(id))
            return "Color RAM - 1 KiB x 4 bits\nCPU accesses $D800-$DBFF. Internal VIC color latches are not counted.";
        if ("cart".equals(id))
            return "Cartridge / expansion I/O\nROML/ROMH and $DE00-$DFFF. I/O attempts are counted even without a cartridge.";
        if ("basic".equals(id))
            return "BASIC ROM - 8 KiB\nMapped at $A000-$BFFF depending on banking.";
        if ("kernal".equals(id))
            return "KERNAL ROM - 8 KiB\nMapped at $E000-$FFFF depending on banking.";
        if ("chargen".equals(id))
            return "Character ROM - 4 KiB\nCPU window $D000-$DFFF depending on banking.";
        return "PLA - address decoding and banking\nLogical connections, not an electrical simulation.";
    }

    private String cia(String name, M6526 cia) {
        return String.format(
                "%s\nTimer A: $%04X   Latch: $%04X   CRA: $%02X\n"
                        + "Timer B: $%04X   Latch: $%04X   CRB: $%02X\nICR: $%02X   Mask: $%02X",
                name,
                cia.getTimerA(),
                cia.getLatchA(),
                cia.getCRA(),
                cia.getTimerB(),
                cia.getLatchB(),
                cia.getCRB(),
                cia.getICR(),
                cia.getICRMask());
    }
}
