/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      FD1793 adapter: external drive/side/motor control, controller clock 1 MHz.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.lynx;

import jemu.core.device.storage.floppy.*;
/** FD1793 adapter: external drive/side/motor control, controller clock 1 MHz. */
final class LynxFDC extends WD1770 {
    private int traceCount;

    public int readPort(int port) {
        int value = super.readPort(port);
        if (Boolean.getBoolean("jemu.lynx.diskTrace") && traceCount++ < 180)
            System.out.printf(
                    "[LYNX FDC] IN %d=%02x cmd=%02x internal=%02x ready=%s wp=%s%n",
                    port & 3,
                    value,
                    command,
                    status,
                    getSelectedDrive() != null && getSelectedDrive().isReady(),
                    getSelectedDrive() != null && getSelectedDrive().isWriteProtected());
        return value;
    }

    public void writePort(int port, int value) {
        if (Boolean.getBoolean("jemu.lynx.diskTrace") && traceCount++ < 180)
            System.out.printf("[LYNX FDC] OUT %d=%02x%n", port & 3, value);
        boolean crc =
                (port & 3) == 3
                        && trackTransfer == 0xf0
                        && mode == MODE_WRITE
                        && (value & 255) == 0xf7;
        if (crc) bufferSize--;
        super.writePort(port, value);
        if (crc && mode == MODE_WRITE) count = BYTE_TIME * 2;
    }

    private boolean selected = true, motor = true;
    private int rotation, trackTransfer;

    LynxFDC() {
        super(2);
    }

    public void reset() {
        super.reset();
        rotation = trackTransfer = traceCount = 0;
    }

    void control(int bits) {
        selected = (bits & 3) < 2;
        motor = (bits & 8) == 0;
        selectDrive(selected ? bits & 3 : 0, (bits >>> 2) & 1);
        if (getSelectedDrive() != null) getSelectedDrive().setHead((bits >>> 2) & 1);
    }

    public void cycle() {
        if (++rotation == 200000) rotation = 0;
        super.cycle();
    }

    protected int getStatus() {
        int s = super.getStatus() & 127;
        Drive d = getSelectedDrive();
        if (!selected || !motor || d == null || !d.isReady()) s |= 128;
        if ((command & 128) == 0) {
            s &= ~0x22;
            if (motor) s |= 0x20;
            if (rotation < 2000) s |= 2;
        }
        return s;
    }

    protected void executeCommand(int v) {
        if ((!selected || !motor || getSelectedDrive() == null || !getSelectedDrive().isReady())
                && (v & 0xf0) != 0xd0) {
            command = v;
            status = 0;
            setInterrupt(true);
            return;
        }
        super.executeCommand(v);
    }

    protected void executeTypeI(int v) {
        status |= STATUS_MOTOR_ON;
        super.executeTypeI(v);
    }

    protected void executeTypeII(int v) {
        status |= STATUS_MOTOR_ON;
        super.executeTypeII(v);
    }

    protected void executeTypeIII(int v) {
        status |= STATUS_MOTOR_ON;
        if ((v & 0xf0) < 0xe0) {
            super.executeTypeIII(v);
            return;
        }
        mode = MODE_SEARCH;
        count = SECTOR_TIME;
    }

    protected void startSectorTransfer() {
        if ((command & 0xf0) >= 0xe0) {
            Drive d = getSelectedDrive();
            if (d == null || !(d.getDisc(Drive.BOTH_HEADS) instanceof LynxDisk)) {
                status |= STATUS_NOT_FOUND;
                finishCommand();
                return;
            }
            LynxDisk disk = (LynxDisk) d.getDisc(Drive.BOTH_HEADS);
            trackTransfer = command & 0xf0;
            writing = trackTransfer == 0xf0;
            d.setHead(selectedHead);
            if (writing && d.isWriteProtected()) {
                status |= STATUS_WRITE_PROTECT;
                finishCommand();
                return;
            }
            sectorBuffer = writing ? new byte[6250] : disk.readTrack(d.getCylinder(), selectedHead);
            bufferIndex = 0;
            bufferSize = sectorBuffer.length;
            multiSector = false;
            mode = writing ? MODE_WRITE : MODE_READ;
            setDataRequest(true);
            count = BYTE_TIME * 10;
            return;
        }
        super.startSectorTransfer();
        if (mode == MODE_WRITE && sectorBuffer != null) bufferSize = sectorBuffer.length;
    }

    protected void writeSectorToDisk() {
        if (trackTransfer == 0xf0) {
            Drive d = getSelectedDrive();
            if (!((LynxDisk) d.getDisc(Drive.BOTH_HEADS))
                    .formatTrack(d.getCylinder(), selectedHead, sectorBuffer))
                status |= STATUS_CRC_ERROR;
        } else super.writeSectorToDisk();
    }

    protected void finishCommand() {
        trackTransfer = 0;
        super.finishCommand();
    }

    protected void forceInterrupt(int v) {
        trackTransfer = 0;
        super.forceInterrupt(v);
    }
}
