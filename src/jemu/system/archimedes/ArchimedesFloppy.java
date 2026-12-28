/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      WD1772 register spacing, IOC FIQ wiring, and active-low A3000 drive/side
 *               latches.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.archimedes;

import jemu.core.device.Device;
import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.storage.floppy.WD1770;

/** WD1772 register spacing, IOC FIQ wiring, and active-low A3000 drive/side latches. */
final class ArchimedesFloppy {
    final Drive[] drives = {new Drive(2), new Drive(2)};
    private final Controller controller = new Controller();
    private final ArchimedesIOC ioc;
    private int latchA = 255, latchB = 8, selected = -1;
    int reads, writes;

    private static final class Controller extends WD1770 {
        Controller() {
            super(8);
        }

        protected void startSectorTransfer() {
            super.startSectorTransfer();
            if (writing && sectorBuffer != null && mode == MODE_WRITE)
                bufferSize = sectorBuffer.length;
        }
    }

    ArchimedesFloppy(ArchimedesIOC ioc) {
        this.ioc = ioc;
        for (int i = 0; i < drives.length; i++) controller.setDrive(i, drives[i]);
        Device signals =
                new Device("WD1772 FIQ") {
                    public void setInterrupt(int mask) {
                        ioc.floppySignal(mask, true);
                    }

                    public void clearInterrupt(int mask) {
                        ioc.floppySignal(mask, false);
                    }
                };
        controller.setInterruptDevice(signals, 2);
        controller.setDataRequestDevice(signals, 1);
        reset();
    }

    void reset() {
        controller.reset();
        latchA = 255;
        latchB = 8;
        selected = -1;
        reads = writes = 0;
        controller.selectDrive(3, 0);
        for (Drive d : drives) d.setActive(false);
    }

    void tick() {
        controller.cycle();
    }

    int read(int address) {
        reads++;
        return controller.readPort((address >>> 2) & 3);
    }

    void write(int address, int value) {
        writes++;
        if (Boolean.getBoolean("jemu.archimedes.traceFDC"))
            System.out.printf("FDC write %08x=%02x%n", address, value);
        controller.writePort((address >>> 2) & 3, value);
    }

    void latch(int address, int value) {
        if (Boolean.getBoolean("jemu.archimedes.traceFDC"))
            System.out.printf("FDC latch %08x=%02x%n", address, value);
        switch (address & 0xfffc) {
            case 0x40:
                latchA = value & 255;
                if ((latchA & 128) == 0) ioc.diskChanged(false);
                selected = -1;
                for (int i = 0; i < 4; i++)
                    if ((latchA & (1 << i)) == 0) {
                        selected = i;
                        break;
                    }
                int head = (latchA & 16) != 0 ? 0 : 1;
                controller.selectDrive(selected >= 0 ? selected : 3, head);
                if (selected >= 0 && selected < drives.length) drives[selected].setHead(head);
                break;
            case 0x18:
                if ((latchB & 8) != 0 && (value & 8) == 0) controller.reset();
                latchB = value & 255;
                break;
            default:
                break;
        }
    }

    boolean ready() {
        return selected >= 0 && selected < drives.length && drives[selected].isReady();
    }

    String diagnostic() {
        StringBuilder s = new StringBuilder();
        s.append("selected=")
                .append(selected)
                .append(" latch=")
                .append(Integer.toHexString(latchA))
                .append('/')
                .append(Integer.toHexString(latchB))
                .append(" track=")
                .append(controller.getTrack())
                .append(" sector=")
                .append(controller.getSector())
                .append(" busy=")
                .append(controller.isBusy())
                .append(" reads/writes=")
                .append(reads)
                .append('/')
                .append(writes);
        for (int i = 0; i < drives.length; i++)
            s.append(" D").append(i).append(' ').append(drives[i].getInfo());
        return s.toString();
    }

    void insert(int drive, ArchimedesDiscImage image) {
        if (drive < 0 || drive >= drives.length)
            throw new IllegalArgumentException("A3000 drive index");
        drives[drive].setDisc(Drive.BOTH_HEADS, image);
        ioc.diskChanged(true);
    }
}
