/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Selectable file-level IEEE service or actual drive processors on IEEE lines.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cbm2;

import jemu.core.device.Computer;
import jemu.core.device.storage.floppy.*;
import jemu.system.c64.D64DiscImage;
import jemu.system.pet.PETIEEE;
import jemu.ui.Settings;

/** Selectable file-level IEEE service or actual drive processors on IEEE lines. */
public final class IEEE488DriveService extends PETIEEE {
    private final Computer computer;
    private final int clock;
    private final IEEE488Bus bus = new IEEE488Bus();
    private int indicatorPhase;
    private C2031 single;
    private C8050 dual;
    private boolean lowLevel;
    private String selectedType = "2031";
    private final Drive[] indicators = {new Drive(1), new Drive(1)};
    private final D64DiscImage[] mounted = new D64DiscImage[2];

    public IEEE488DriveService(Computer computer, int clock) {
        this.computer = computer;
        this.clock = clock;
        lowLevel = Settings.get("COMMODORE_DRIVE_MODE", "LOW_LEVEL").equals("LOW_LEVEL");
    }

    private byte[] rom(String name) {
        return computer.getRom("system/cbm2/rom/" + name);
    }

    public void initialise() {
        if (lowLevel) ensureDrive();
    }

    public boolean isLowLevel() {
        return lowLevel;
    }

    public void setLowLevel(boolean value) {
        if (value == lowLevel) return;
        if (value) ensureDrive();
        lowLevel = value;
        Settings.set("COMMODORE_DRIVE_MODE", value ? "LOW_LEVEL" : "DIRECT");
        reset();
    }

    private void ensureDrive() {
        if (selectedType.equals("2031")) {
            if (single == null) {
                byte[] firmware = rom("dos2031-901484-03+05.bin");
                C2031 candidate = new C2031(bus, clock);
                candidate.loadROM(firmware);
                single = candidate;
            }
            dual = null;
        } else {
            boolean sides = selectedType.equals("8250");
            if (dual == null || dual.doubleSided != sides) {
                byte[] dos = rom("dos1001-901887+8-01.bin"),
                        fdc = rom("901869-01.bin"),
                        gcr = rom("901467-01.bin");
                C8050 candidate = new C8050(bus, sides, clock);
                candidate.loadROMs(dos, fdc, gcr);
                if (single != null) single.ejectDisk();
                single = null;
                dual = candidate;
            }
        }
    }

    public void mount(int unit, D64DiscImage image) {
        if (unit < 0 || unit > 1) throw new IllegalArgumentException("IEEE drive unit");
        if (unit == 1 && (!lowLevel || selectedType.equals("2031")))
            throw new IllegalArgumentException("Unit 1 requires a Low-Level 8050/8250 drive");
        if (unit == 1
                && (!(image instanceof CBM2Disk)
                        || !((CBM2Disk) image).is8050()
                        || (image.getNumTracks() > 77) != selectedType.equals("8250")))
            throw new IllegalArgumentException(
                    "The second mechanism needs the same disk format as unit 0");
        mounted[unit] = image;
        final D64DiscImage medium = image;
        indicators[unit].setDisc(
                Drive.BOTH_HEADS,
                new DiscImage(
                        image.getSourceFilename() == null
                                ? image.getDiskName()
                                : image.getSourceFilename()) {
                    public int getSectorCount(int c, int h) {
                        int n = 0;
                        if (h != 0) return 0;
                        while (n < 40 && medium.readSector(c + 1, n) != null) n++;
                        return n;
                    }

                    public int[] getSectorID(int c, int h, int i) {
                        return i >= 0 && i < getSectorCount(c, h) ? new int[] {c, h, i, 1} : null;
                    }

                    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
                        return head == 0 ? medium.readSector(cylinder + 1, r) : null;
                    }

                    public void writeSector(
                            int cylinder, int head, int c, int h, int r, int n, byte[] data) {
                        if (head == 0) medium.writeSector(cylinder + 1, r, data);
                    }
                });
        if (unit == 0) {
            super.insertDisk(image);
            String type =
                    image instanceof CBM2Disk && ((CBM2Disk) image).is8050()
                            ? (image.getNumTracks() > 77 ? "8250" : "8050")
                            : "2031";
            if (!type.equals(selectedType)) {
                selectedType = type;
                if (single != null) single.ejectDisk();
                single = null;
                dual = null;
                bus.release(1);
            }
        }
        if (lowLevel) {
            ensureDrive();
            if (single != null) {
                if (unit != 0) throw new IllegalArgumentException("2031 has one mechanism");
                single.insertDisk(image);
            } else if (image instanceof CBM2Disk) dual.mount(unit, (CBM2Disk) image);
        }
    }

    @Override
    public void insertDisk(D64DiscImage image) {
        mount(0, image);
    }

    public void eject(int unit) {
        if (unit < 0 || unit > 1) return;
        mounted[unit] = null;
        indicators[unit].removeDisc();
        if (unit == 0) super.ejectDisk();
        if (single != null && unit == 0) single.ejectDisk();
        if (dual != null) dual.eject(unit);
    }

    @Override
    public void ejectDisk() {
        eject(0);
    }

    @Override
    public void reset() {
        super.reset();
        bus.release(0);
        if (lowLevel) {
            ensureDrive();
            if (single != null) {
                single.reset();
                if (mounted[0] != null) single.insertDisk(mounted[0]);
            }
            if (dual != null) {
                dual.reset();
                for (int i = 0; i < 2; i++)
                    if (mounted[i] instanceof CBM2Disk) dual.mount(i, (CBM2Disk) mounted[i]);
            }
        }
    }

    @Override
    public void checkTimeout() {
        if (lowLevel && isEnabled()) {
            if (single != null) single.executeCycle();
            else if (dual != null) dual.executeCycle();
        } else super.checkTimeout();
        if ((++indicatorPhase & 1023) == 0) {
            Drive[] actual = getLowLevelDrives();
            for (int n = 0; n < indicators.length; n++) {
                boolean active = n < actual.length && actual[n].isActive();
                if (indicators[n].isActive() != active) indicators[n].setActive(active);
            }
        }
    }

    public Drive[] getDrives() {
        return !isEnabled()
                ? new Drive[0]
                : java.util.Arrays.copyOf(
                        indicators, !lowLevel || selectedType.equals("2031") ? 1 : 2);
    }

    @Override
    public void ieeeLoadData(int address, byte[] payload) {
        if (!lowLevel) {
            super.ieeeLoadData(address, payload);
            return;
        }
        D64DiscImage image = new D64DiscImage();
        image.formatDisk("JEMU PRG", "00");
        byte[] prg = new byte[payload.length + 2];
        prg[0] = (byte) address;
        prg[1] = (byte) (address >>> 8);
        System.arraycopy(payload, 0, prg, 2, payload.length);
        if (!image.saveFile("PROGRAM", prg, D64DiscImage.FILE_PRG))
            throw new IllegalArgumentException("Program does not fit on the temporary disk");
        mount(0, image);
    }

    @Override
    public void setEnabled(boolean value) {
        super.setEnabled(value);
        if (!value) bus.release(1);
    }

    @Override
    public int DIOin() {
        return lowLevel ? bus.DIOin() : isTalking() ? super.DIOin() : 255;
    }

    @Override
    public void DIOout(int v) {
        if (lowLevel) bus.DIOout(v);
        else super.DIOout(v);
    }

    @Override
    public boolean NDACin() {
        return lowLevel ? bus.NDACin() : super.NDACin();
    }

    @Override
    public void NDACout(boolean high) {
        if (lowLevel) bus.NDACout(high);
        else super.NDACout(high);
    }

    @Override
    public boolean NRFDin() {
        return lowLevel
                ? (single != null ? bus.provisional2031NRFDin() : bus.NRFDin())
                : super.NRFDin();
    }

    @Override
    public void NRFDout(boolean high) {
        if (lowLevel) bus.NRFDout(high);
        else super.NRFDout(high);
    }

    @Override
    public boolean EOIin() {
        return lowLevel ? bus.EOIin() : super.EOIin();
    }

    @Override
    public void EOIout(boolean high) {
        if (lowLevel) bus.EOIout(high);
        else super.EOIout(high);
    }

    @Override
    public boolean DAVin() {
        return lowLevel ? bus.DAVin() : super.DAVin();
    }

    @Override
    public void DAVout(boolean high) {
        if (lowLevel) bus.DAVout(high);
        else super.DAVout(high);
    }

    @Override
    public void ATNout(boolean high) {
        if (lowLevel) bus.ATNout(high);
        else super.ATNout(high);
    }

    @Override
    public boolean SRQin() {
        return lowLevel ? bus.line(IEEE488Bus.SRQ) : super.SRQin();
    }

    @Override
    protected int getBlocksFree() {
        return getDisk() == null ? 0 : getDisk().getBlocksFree();
    }

    @Override
    protected String getDiskHeader() {
        return getDisk() instanceof CBM2Disk && ((CBM2Disk) getDisk()).is8050()
                ? "\"" + getDisk().getDiskName() + "\" " + getDisk().getDiskID() + " 2C"
                : super.getDiskHeader();
    }

    public Drive[] getLowLevelDrives() {
        return !lowLevel
                ? new Drive[0]
                : single != null ? new Drive[] {single} : dual != null ? dual.drives : new Drive[0];
    }

    public String state() {
        return !lowLevel
                ? "Direct IEEE"
                : single != null
                        ? single.getStateInfo() + " " + single.getDebugState()
                        : dual != null ? dual.state() : "No drive";
    }

    public C8050 getDualDrive() {
        return dual;
    }
}
