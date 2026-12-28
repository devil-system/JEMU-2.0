/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the C8050 hardware component for Commodore CBM-II.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cbm2;

import java.io.*;
import java.util.*;
import jemu.core.cpu.MC6502;
import jemu.core.device.*;
import jemu.core.device.memory.Memory;
import jemu.core.device.io.VIA6522;
import jemu.core.device.storage.floppy.*;

/**
 * 8050/8250 DOS 6502 and controller 6504, RIOT/MIOT/VIA and GCR bit stream. Board/GCR wiring and
 * disk layout adapted from MAME, copyright Curt Coder, BSD-3-Clause; see C8050-MAME-BSD.txt.
 */
public final class C8050 {
    public final MC6502 dos = new MC6502(1000000), controller = new MC6502(1000000);
    private static final byte[] EMPTY_TRACK = new byte[10000];
    final IEEE488Bus bus;
    final boolean doubleSided;
    final MOS653x riot0 = new MOS653x(false), riot1 = new MOS653x(false), miot = new MOS653x(true);
    final byte[] shared = new byte[4096];
    byte[] dosRom, controllerRom, gcrRom;
    final VIA6522 via;
    final CBM2Disk[] images = new CBM2Disk[2];
    public final Drive[] drives = {new Drive(1), new Drive(1)};
    final int[] cylinder = {0, 0}, stepper = {0, 0};
    final boolean[] motor = {false, false}, protectedMedia = {true, true};
    final byte[][] tracks = new byte[2][];
    final int[] cachedCylinder = {-1, -1}, cachedSide = {-1, -1}, bitPosition = {0, 0};
    int selected,
            side,
            density,
            pi,
            mode,
            shift,
            writeShift,
            bits,
            phase,
            decoded,
            sync = 1,
            ready = 1,
            oldAtn = 1;
    boolean reading = true, dirty;
    long ticks, target, phaseHost;
    final int hostClock;

    public C8050(IEEE488Bus bus, boolean bothSides, int hostClock) {
        this.bus = bus;
        this.doubleSided = bothSides;
        this.hostClock = hostClock;
        dos.setMemoryDevice(
                new Memory("8050 DOS memory", 65536) {
                    public int readByte(int a) {
                        a &= 65535;
                        if (a < 0x1000) {
                            MOS653x r = (a & 128) == 0 ? riot0 : riot1;
                            return (a & 0x200) == 0 ? r.ram[a & 127] & 255 : r.read(a);
                        }
                        if (a >= 0x1000 && a < 0x5000)
                            return shared[((a >>> 12) - 1) * 1024 + (a & 1023)] & 255;
                        return a >= 0xc000 && dosRom != null ? dosRom[a & 16383] & 255 : 255;
                    }

                    public int writeByte(int a, int v) {
                        a &= 65535;
                        if (a < 0x1000) {
                            MOS653x r = (a & 128) == 0 ? riot0 : riot1;
                            if ((a & 0x200) == 0) r.ram[a & 127] = (byte) v;
                            else r.write(a, v);
                        } else if (a >= 0x1000 && a < 0x5000)
                            shared[((a >>> 12) - 1) * 1024 + (a & 1023)] = (byte) v;
                        return v;
                    }
                });
        dos.setCycleDevice(
                new Device("8050 DOS clock") {
                    public void cycle() {
                        riot0.cycle();
                        riot1.cycle();
                        updateBus();
                    }
                });
        controller.setMemoryDevice(
                new Memory("8050 controller memory", 8192) {
                    public int readByte(int a) {
                        a &= 8191;
                        if (a < 0x400) {
                            int decode = a & 0xc0;
                            if (decode == 0) return miot.ram[a & 63] & 255;
                            if (decode == 0x40) return via.readRegister(a & 15);
                            if (decode == 0x80) return miot.read(a);
                            return 255;
                        }
                        if (a < 0x1400) return shared[a - 0x400] & 255;
                        return a >= 0x1c00 && controllerRom != null
                                ? controllerRom[a & 1023] & 255
                                : 255;
                    }

                    public int writeByte(int a, int v) {
                        a &= 8191;
                        if (a < 0x400) {
                            int decode = a & 0xc0;
                            if (decode == 0) miot.ram[a & 63] = (byte) v;
                            else if (decode == 0x40) via.writeRegister(a & 15, v);
                            else if (decode == 0x80) miot.write(a, v);
                        } else if (a < 0x1400) shared[a - 0x400] = (byte) v;
                        return v;
                    }
                });
        controller.setCycleDevice(
                new Device("8050 FDC clock") {
                    public void cycle() {
                        miot.cycle();
                        via.cycle();
                        tickBits();
                    }
                });
        riot0.inputA = bus::data;
        riot0.outputB = v -> bus.data(1, v);
        riot1.inputA =
                () ->
                        (bus.line(IEEE488Bus.EOI) ? 32 : 0)
                                | (bus.line(IEEE488Bus.DAV) ? 64 : 0)
                                | (bus.line(IEEE488Bus.ATN) ? 0 : 128);
        riot1.inputB =
                () -> (bus.line(IEEE488Bus.NDAC) ? 64 : 0) | (bus.line(IEEE488Bus.NRFD) ? 128 : 0);
        riot1.outputA = v -> updateBus();
        riot1.outputB =
                v -> {
                    drives[0].setActive((v & 16) != 0);
                    drives[1].setActive((v & 8) != 0);
                };
        riot1.irqChanged =
                () -> {
                    if (riot1.irq()) dos.setIRQ(1);
                    else dos.clearIRQ(1);
                };
        miot.outputA = v -> pi = v;
        miot.outputB =
                v -> {
                    int nextSide = doubleSided ? 1 - ((v >>> 4) & 1) : 0;
                    if (selected != (v & 1) || side != nextSide) {
                        commit();
                        selected = v & 1;
                        side = nextSide;
                    }
                    density = (v >>> 1) & 3;
                };
        miot.inputB = () -> 255 & ~(doubleSided ? 64 : 0) & ~(isWriteProtected() ? 0 : 8);
        miot.irqChanged =
                () -> {
                    if (miot.irq()) controller.setIRQ(1);
                    else controller.clearIRQ(1);
                };
        via =
                new VIA6522("8050 controller VIA") {
                    protected int readPortA() {
                        return (getORA() & getDDRA()) | (decoded & ~getDDRA());
                    }

                    protected int readPortB() {
                        int input = sync != 0 ? 128 : 0;
                        return (getORB() & getDDRB()) | (input & ~getDDRB());
                    }

                    protected void writePortB() {
                        mechanics((getORB() | ~getDDRB()) & 255);
                    }
                };
        via.setCA2Handler(high -> mode = high ? 1 : 0);
        via.setCB2Handler(
                high -> {
                    boolean next = high;
                    if (reading != next) {
                        if (next) commit();
                        reading = next;
                    }
                });
    }

    public void loadROMs(byte[] dosBytes, byte[] fdcBytes, byte[] gcrBytes) {
        if (dosBytes.length != 16384 || fdcBytes.length != 1024 || gcrBytes.length != 2048)
            throw new IllegalArgumentException("8050 needs 16K DOS, 1K controller and 2K GCR ROMs");
        dosRom = dosBytes.clone();
        controllerRom = fdcBytes.clone();
        gcrRom = gcrBytes.clone();
        reset();
    }

    public void reset() {
        commit();
        bus.release(1);
        riot0.reset();
        riot1.reset();
        miot.reset();
        via.reset();
        Arrays.fill(motor, false);
        reading = true;
        selected = side = density = phase = bits = shift = writeShift = 0;
        ready = sync = 1;
        phaseHost = 0;
        dos.reset();
        controller.reset();
        target = Math.max(dos.getCycles(), controller.getCycles());
        dos.setOverflowFlag(true);
        updateBus();
    }

    public void mount(int unit, CBM2Disk image) {
        commit();
        images[unit] = image;
        protectedMedia[unit] = readOnly(image);
        tracks[unit] = null;
        cachedCylinder[unit] = -1;
    }

    public void eject(int unit) {
        commit();
        images[unit] = null;
        tracks[unit] = null;
    }

    public void executeCycle() {
        updateBus();
        phaseHost += 1000000;
        if (phaseHost < hostClock) return;
        long elapsed = phaseHost / hostClock;
        phaseHost %= hostClock;
        target += elapsed;
        while (dos.getCycles() < target || controller.getCycles() < target) {
            if (dos.getCycles() < target
                    && (dos.getCycles() <= controller.getCycles()
                            || controller.getCycles() >= target)) dos.step();
            else if (controller.getCycles() < target) controller.step();
        }
        ticks = target;
        updateBus();
    }

    void updateBus() {
        boolean atn = bus.line(IEEE488Bus.ATN);
        riot1.pa7(!atn);
        int a = riot1.pins(0);
        boolean atna = (a & 1) != 0, daco = (a & 2) != 0, rfdo = (a & 4) != 0;
        boolean nrfd = !((!(!(atn && atna) && rfdo)) || !(atn || atna));
        boolean ndac = !(daco || !(atn || atna));
        bus.line(1, IEEE488Bus.NRFD, nrfd);
        bus.line(1, IEEE488Bus.NDAC, ndac);
        bus.line(1, IEEE488Bus.EOI, (a & 8) != 0);
        bus.line(1, IEEE488Bus.DAV, (a & 16) != 0);
    }

    boolean isWriteProtected() {
        return images[selected] == null || protectedMedia[selected];
    }

    static boolean readOnly(CBM2Disk image) {
        if (image == null) return true;
        String name = image.getSourceFilename();
        if (name == null) return false;
        try {
            return java.nio.file.Files.readAttributes(
                            java.nio.file.Paths.get(name),
                            java.nio.file.attribute.DosFileAttributes.class)
                    .isReadOnly();
        } catch (Exception ex) {
            return !java.nio.file.Files.isWritable(java.nio.file.Paths.get(name));
        }
    }

    void mechanics(int value) {
        for (int n = 0; n < 2; n++) {
            boolean on = (value & (n == 0 ? 32 : 16)) == 0;
            int next = n == 0 ? (value >>> 2) & 3 : value & 3;
            if (on && next != stepper[n]) {
                int old = stepper[n],
                        delta =
                                old == 0
                                        ? (next == 1 ? 1 : next == 2 ? -1 : 0)
                                        : old == 1
                                                ? (next == 3 ? 1 : next == 0 ? -1 : 0)
                                                : old == 2
                                                        ? (next == 0 ? 1 : next == 3 ? -1 : 0)
                                                        : (next == 2 ? 1 : next == 1 ? -1 : 0);
                if (delta != 0) {
                    if (n == selected) commit();
                    cylinder[n] = Math.max(0, Math.min(76, cylinder[n] + delta));
                    tracks[n] = null;
                    drives[n].setCylinder(cylinder[n]);
                }
            }
            stepper[n] = next;
            motor[n] = on;
        }
        if ((value & 64) == 0) {
            shift = 0x3ff;
            bits = 0;
        }
    }

    void tickBits() {
        if (gcrRom == null || !motor[selected]) return;
        phase += 6;
        int divisor = 16 - density;
        while (phase >= divisor) {
            phase -= divisor;
            bit();
        }
    }

    void bit() {
        byte[] track = track();
        if (track == null) return;
        int n = selected,
                p = bitPosition[n] % (track.length * 8),
                incoming = reading ? ((track[p >>> 3] >>> (7 - (p & 7))) & 1) : 0;
        if (!reading && !isWriteProtected()) {
            int mask = 128 >> (p & 7);
            if ((writeShift & 512) != 0) track[p >>> 3] |= mask;
            else track[p >>> 3] &= ~mask;
            dirty = true;
        }
        bitPosition[n] = (p + 1) % (track.length * 8);
        shift = ((shift << 1) | incoming) & 1023;
        int nextSync = reading && shift == 1023 ? 0 : 1;
        if (nextSync == 0) bits = 0;
        else if (sync != 0) bits = (bits + 1) % 10;
        int i = reading ? 1024 | shift : ((pi & 240) << 1) | (mode << 4) | (pi & 15),
                e = gcrRom[i] & 255;
        decoded = ((e & 64) << 1) | (i & 128) >> 1 | (e & 51) | ((e & 4) << 1) | (i & 4);
        int nextReady = bits == 9 ? 0 : 1;
        if (nextReady == 0)
            writeShift = ((e & 192) << 2) | (i & 128) | ((e & 60) << 1) | (i & 4) | (e & 3);
        else writeShift = (writeShift << 1) & 1023;
        via.setCA1(nextReady != 0);
        via.setCB1(!(nextReady != 0 || (e & 8) != 0));
        if (ready != nextReady && nextReady == 0) controller.setOverflowFlag(true);
        sync = nextSync;
        ready = nextReady;
    }

    byte[] track() {
        int n = selected;
        if (images[n] == null) return EMPTY_TRACK;
        if (tracks[n] != null && cachedCylinder[n] == cylinder[n] && cachedSide[n] == side)
            return tracks[n];
        cachedCylinder[n] = cylinder[n];
        cachedSide[n] = side;
        tracks[n] = encodeTrack(images[n], cylinder[n] + 1 + side * 77);
        bitPosition[n] = 0;
        return tracks[n];
    }

    static final int[] GCR = C1541.GCR;

    static void pad(ByteArrayOutputStream o, int count, int value) {
        while (count-- > 0) o.write(value);
    }

    static final class TrackBits {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        int value, count;

        void bits(int v, int n) {
            for (int k = n - 1; k >= 0; k--) {
                value = (value << 1) | ((v >>> k) & 1);
                if (++count == 8) {
                    out.write(value);
                    value = count = 0;
                }
            }
        }

        void gcr(int v) {
            bits((GCR[(v >>> 4) & 15] << 5) | GCR[v & 15], 10);
        }

        void sync() {
            for (int j = 0; j < 5; j++) bits(255, 8);
        }

        byte[] finish(int length) {
            while (count != 0) bits(0, 1);
            pad(out, Math.max(0, length - out.size()), 85);
            return out.toByteArray();
        }
    }

    static byte[] encodeTrack(CBM2Disk disk, int t) {
        int physical = (t - 1) % 77 + 1,
                zone = physical <= 39 ? 3 : physical <= 53 ? 2 : physical <= 64 ? 1 : 0,
                sectors = physical <= 39 ? 29 : physical <= 53 ? 27 : physical <= 64 ? 25 : 23;
        int length = (6000000 / (16 - zone) / 5 + 7) / 8;
        TrackBits out = new TrackBits();
        byte[] header = disk.readSector(39, 0);
        int id1 = header == null ? 48 : header[24] & 255,
                id2 = header == null ? 48 : header[25] & 255;
        for (int s = 0; s < sectors; s++) {
            byte[] data = disk.readSector(t, s);
            if (data == null) data = new byte[256];
            out.sync();
            for (int v : new int[] {8, s ^ t ^ id1 ^ id2, s, t, id2, id1}) out.gcr(v);
            for (int j = 0; j < 21; j++) out.gcr(15);
            out.sync();
            out.gcr(7);
            int check = 0;
            for (byte v : data) {
                out.gcr(v & 255);
                check ^= v & 255;
            }
            out.gcr(check);
            for (int j = 0; j < 19; j++) out.gcr(15);
        }
        return out.finish(length);
    }

    static int decodeByte(byte[] track, int bit) {
        int[] reverse = C1541.GCR_REV;
        int value = 0;
        for (int group = 0; group < 2; group++) {
            int code = 0;
            for (int k = 0; k < 5; k++) {
                int p = (bit++) % (track.length * 8);
                code = (code << 1) | ((track[p >>> 3] >>> (7 - (p & 7))) & 1);
            }
            int nibble = reverse[code];
            if (nibble > 15) return -1;
            value = (value << 4) | nibble;
        }
        return value;
    }

    void commit() {
        if (!dirty || tracks[selected] == null || images[selected] == null) return;
        byte[] tr = tracks[selected];
        CBM2Disk disk = images[selected];
        int ones = 0, headerTrack = -1, headerSector = -1, total = tr.length * 8;
        for (int p = 0; p < total; p++) {
            int value = (tr[p >>> 3] >>> (7 - (p & 7))) & 1;
            if (value != 0) {
                ones++;
                continue;
            }
            if (ones >= 10) {
                int marker = decodeByte(tr, p);
                if (marker == 8) {
                    headerSector = decodeByte(tr, p + 20);
                    headerTrack = decodeByte(tr, p + 30);
                } else if (marker == 7 && headerTrack > 0 && headerSector >= 0) {
                    byte[] data = new byte[256];
                    int check = 0;
                    boolean valid = true;
                    for (int i = 0; i < 256; i++) {
                        int b = decodeByte(tr, p + 10 * (i + 1));
                        if (b < 0) {
                            valid = false;
                            break;
                        }
                        data[i] = (byte) b;
                        check ^= b;
                    }
                    if (valid && check == decodeByte(tr, p + 2570)) {
                        byte[] old = disk.readSector(headerTrack, headerSector);
                        if (!Arrays.equals(old, data))
                            disk.writeSector(headerTrack, headerSector, data);
                    }
                }
            }
            ones = 0;
        }
        dirty = false;
    }

    public String state() {
        return "DOS="
                + Integer.toHexString(dos.getPC())
                + " FDC="
                + Integer.toHexString(controller.getPC())
                + " cyl="
                + cylinder[0]
                + " ds="
                + density
                + " motors="
                + Arrays.toString(motor)
                + " RIOT="
                + Arrays.toString(riot1.out)
                + " MIOT="
                + Arrays.toString(miot.out)
                + " VIA="
                + Integer.toHexString(via.getORB())
                + "/"
                + Integer.toHexString(via.getDDRB())
                + " PCR="
                + Integer.toHexString(via.getPCR())
                + " read="
                + reading
                + " sync="
                + sync
                + " ready="
                + ready
                + " pos="
                + bitPosition[selected]
                + " SHARED="
                + Arrays.toString(Arrays.copyOfRange(shared, 0, 45))
                + " ZP="
                + Arrays.toString(Arrays.copyOfRange(miot.ram, 0, 64));
    }
}
