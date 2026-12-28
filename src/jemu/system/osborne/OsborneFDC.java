/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MB8877/FD1793 board timing at master crystal / 16; SD and DD byte timing.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.osborne;

import jemu.core.device.storage.floppy.*;
/** MB8877/FD1793 board timing at master crystal / 16; SD and DD byte timing. */
final class OsborneFDC extends WD1770 {
    boolean fm = true, selected;
    private int rotation, trackTransfer;
    long reads, writes;

    OsborneFDC() {
        super(1);
    }

    void select(int b) {
        selected = (b & 192) != 0;
        selectDrive((b & 64) != 0 ? 0 : 1, 0);
        if (getSelectedDrive() != null) currentTrack = getSelectedDrive().getCylinder();
        for (int i = 0; i < 2; i++)
            if (drives[i] != null) drives[i].setActive(selected && i == selectedDrive);
    }

    public void reset() {
        super.reset();
        selected = false;
        fm = true;
        rotation = trackTransfer = 0;
    }

    public void cycle() {
        if (++rotation >= 199680) rotation = 0;
        int old = mode, oldCount = count;
        boolean pending = (status & 2) != 0;
        super.cycle();
        if (fm
                && oldCount == 1
                && (old == MODE_READ || old == MODE_WRITE)
                && !pending
                && (status & 2) != 0) count = 64;
    }

    protected int getStatus() {
        int s = super.getStatus() & 127;
        if ((command & 128) == 0) {
            s &= ~0x22;
            if (selected) s |= 32;
            if (selected && rotation < 1997) s |= 2;
        }
        return s;
    }

    public String state() {
        return "T="
                + trackReg
                + " R="
                + sectorReg
                + " mode="
                + mode
                + " byte="
                + bufferIndex
                + "/"
                + bufferSize;
    }

    protected void executeCommand(int v) {
        if (Boolean.getBoolean("osborne.trace"))
            System.out.println(
                    "FDC "
                            + Integer.toHexString(v)
                            + " "
                            + state()
                            + " fm="
                            + fm
                            + " selected="
                            + selected);
        super.executeCommand(v);
    }

    protected void executeTypeI(int v) {
        status |= STATUS_MOTOR_ON;
        super.executeTypeI(v);
    }

    protected void executeTypeII(int v) {
        status |= STATUS_MOTOR_ON;
        if (!selected || !densityMatches()) {
            status |= STATUS_NOT_FOUND;
            finishCommand();
            return;
        }
        super.executeTypeII(v);
    }

    protected void executeTypeIII(int v) {
        status |= STATUS_MOTOR_ON;
        if (!selected || !densityMatches()) {
            status |= STATUS_NOT_FOUND;
            finishCommand();
            return;
        }
        if ((v & 0xf0) >= 0xe0) {
            startSectorSearch();
            return;
        }
        super.executeTypeIII(v);
    }

    private boolean densityMatches() {
        Drive d = getSelectedDrive();
        return d != null
                && d.getDisc(Drive.BOTH_HEADS) instanceof OsborneDisk
                && ((OsborneDisk) d.getDisc(Drive.BOTH_HEADS)).isFM(d.getCylinder(), 0) == fm;
    }

    protected void startSectorTransfer() {
        if ((command & 0xf0) >= 0xe0) {
            Drive d = getSelectedDrive();
            OsborneDisk image = (OsborneDisk) d.getDisc(Drive.BOTH_HEADS);
            trackTransfer = command & 0xf0;
            writing = trackTransfer == 0xf0;
            if (writing && d.isWriteProtected()) {
                status |= STATUS_WRITE_PROTECT;
                finishCommand();
                return;
            }
            sectorBuffer =
                    writing ? new byte[fm ? 3120 : 6240] : image.readTrack(d.getCylinder(), 0);
            bufferIndex = 0;
            bufferSize = sectorBuffer.length;
            multiSector = false;
            mode = writing ? MODE_WRITE : MODE_READ;
            setDataRequest(true);
            count = (fm ? 64 : 32) * 10;
            return;
        }

        if ((command & 0x80) != 0 && (command & 0xf0) != 0xc0) {
            Drive d = getSelectedDrive();
            OsborneDisk image =
                    d != null && d.getDisc(Drive.BOTH_HEADS) instanceof OsborneDisk
                            ? (OsborneDisk) d.getDisc(Drive.BOTH_HEADS)
                            : null;
            OsborneDisk.Sector sector =
                    image == null ? null : image.sector(d.getCylinder(), 0, sectorReg);
            if (sector == null || sector.c != trackReg) {
                status |= STATUS_NOT_FOUND;
                finishCommand();
                return;
            }
        }
        super.startSectorTransfer();
        if (fm && (command & 0xf0) == 0xc0 && bufferSize == 6) {
            int crc = 0xffff;
            for (int v :
                    new int[] {
                        0xfe,
                        sectorBuffer[0] & 255,
                        sectorBuffer[1] & 255,
                        sectorBuffer[2] & 255,
                        sectorBuffer[3] & 255
                    }) {
                crc ^= v << 8;
                for (int bit = 0; bit < 8; bit++)
                    crc = ((crc << 1) ^ ((crc & 0x8000) != 0 ? 0x1021 : 0)) & 65535;
            }
            sectorBuffer[4] = (byte) (crc >> 8);
            sectorBuffer[5] = (byte) crc;
        }
        if (mode == MODE_READ || mode == MODE_WRITE) {
            if (mode == MODE_WRITE) bufferSize = sectorBuffer.length;
            count = (fm ? 64 : 32) * 10;
            if (bufferSize > 6) reads++;
        }
    }

    public int readPort(int p) {
        int v = super.readPort(p);
        if ((p & 3) == 3 && mode == MODE_READ && bufferIndex < bufferSize) count = fm ? 64 : 32;
        return v;
    }

    public void writePort(int p, int v) {
        boolean crc =
                (p & 3) == 3 && trackTransfer == 0xf0 && mode == MODE_WRITE && (v & 255) == 0xf7;
        if (crc) bufferSize--;
        super.writePort(p, v);
        if ((p & 3) == 3 && mode == MODE_WRITE && bufferIndex < bufferSize) count = fm ? 64 : 32;
    }

    protected void writeSectorToDisk() {
        if (trackTransfer == 0xf0) {
            Drive d = getSelectedDrive();
            if (!((OsborneDisk) d.getDisc(Drive.BOTH_HEADS))
                    .formatTrack(d.getCylinder(), 0, sectorBuffer)) status |= STATUS_CRC_ERROR;
        } else super.writeSectorToDisk();
        writes++;
    }

    protected void forceInterrupt(int cmd) {
        trackTransfer = 0;
        super.forceInterrupt(cmd);
    }

    protected void finishCommand() {
        trackTransfer = 0;
        super.finishCommand();
        if ((command & 128) == 0 && selected) status |= 32;
    }
}
