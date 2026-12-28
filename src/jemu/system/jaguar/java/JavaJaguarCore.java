/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      In-process Jaguar machine.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

/* SPDX-License-Identifier: GPL-3.0-or-later
 * Java hardware implementation. Derived register behavior and reset values:
 * Virtual Jaguar (David Raingeard, Niels Wagenaar, Caz, James Hammons et al.).
 */
package jemu.system.jaguar.java;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** In-process Jaguar machine. This bring-up core is not the release backend yet. */
public final class JavaJaguarCore implements JaguarRisc.Bus {
    public final byte[] ram = new byte[0x200000], tom = new byte[0x4000], jerry = new byte[0x10000];
    public final JaguarRisc gpu = new JaguarRisc(this, false), dsp = new JaguarRisc(this, true);
    final Jaguar68000 cpu = new Jaguar68000(this);
    final JaguarVideo video = new JaguarVideo(this);
    final JaguarBlitter blitter = new JaguarBlitter(this);
    final JaguarEeprom eeprom = new JaguarEeprom();
    private byte[] cartridge = new byte[0];
    private int cartridgeSize;
    private final byte[] bios = new byte[0x20000], waveRom = new byte[4096];
    private boolean firmwareLoaded;
    private int entry = 0x802000;
    private int buttons, keypad, pending, enabled, jerryPending;
    private long clocks, audioClock, serialClock;
    private int halfline, halflineClock, cpuDebt, gpuDebt, dspDebt;
    private final long[] pitNext = {Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE};
    private final int[] pages = {0, 1, 2, 3, 4, 5};
    private int gameDriveMode = 1, gameDriveProbe;
    private boolean gameDriveActive;
    private boolean gameDriveWritable;
    private int gameDrivePagesLatch;
    private short left, right;
    private final short[] audio = new short[4096];
    private int audioCount;

    public static final class Frame {
        public final int width, height = 240;
        public final int[] pixels;
        public final short[] audio;
        public final int pc;

        Frame(int width, int[] p, short[] a, int pc) {
            this.width = width;
            pixels = p;
            audio = a;
            this.pc = pc;
        }
    }

    public JavaJaguarCore() {
        reset();
    }

    public void load(Path path) throws IOException {
        if (!firmwareLoaded) {
            loadRom("jagboot.rom", bios);
            loadRom("jagwave.rom", waveRom);
            firmwareLoaded = true;
        }
        byte[] file = Files.readAllBytes(path);
        if (file.length < 8 || file.length > 16 * 1024 * 1024)
            throw new IOException("Invalid Jaguar image length");
        byte[] image = file;
        if (file.length >= 512 && (file.length & 0x1ffff) == 512)
            image = Arrays.copyOfRange(file, 512, file.length);
        if (image.length >= 0x2000 && image[0] == 0x60 && image[1] == 0x1b)
            throw new IOException(
                    "ABS executable loading is not implemented in the Java bring-up core");
        cartridge = Arrays.copyOf(image, 0x1000000);
        cartridgeSize = image.length;
        if (image.length >= 0x408) {
            int candidate = get(image, 0x404, 4) & 0xffffff;
            entry =
                    (candidate & 1) == 0 && candidate >= 0x400 && candidate < 0xe20000
                            ? candidate
                            : 0x802000;
        } else entry = 0x800000;
        if (image.length < 0x2000) entry = 0x800000;
        reset();
    }

    private static void loadRom(String name, byte[] target) throws IOException {
        try (InputStream in = jemu.util.RomFiles.open("/jemu/system/jaguar/roms/" + name)) {
            if (in == null) throw new IOException("Missing Jaguar firmware: " + name);
            DataInputStream d = new DataInputStream(in);
            d.readFully(target);
            if (d.read() != -1) throw new IOException("Invalid Jaguar firmware size: " + name);
        }
    }

    public void reset() {
        Arrays.fill(ram, (byte) 0);
        Arrays.fill(tom, (byte) 0);
        Arrays.fill(jerry, (byte) 0);
        gpu.reset();
        dsp.reset();
        blitter.reset();
        eeprom.reset();
        video.reset();
        pending = enabled = jerryPending = buttons = keypad = 0;
        clocks = audioClock = serialClock = 0;
        halfline = halflineClock = cpuDebt = gpuDebt = dspDebt = audioCount = 0;
        left = right = 0;
        Arrays.fill(pitNext, Long.MAX_VALUE);
        for (int i = 0; i < 6; i++) pages[i] = i;
        gameDriveProbe = gameDrivePagesLatch = 0;
        gameDriveWritable = false;
        gameDriveActive = gameDriveMode == 2 || (gameDriveMode == 1 && cartridgeSize > 0x600000);
        int[] reg = {
            0, 0x1861, 2, 0x35cc, 0x28, 0x6c1, 0x2e, 844, 0x30, 1713, 0x32, 125, 0x34, 1741, 0x36,
            651, 0x38, 203, 0x3a, 203, 0x3c, 1665, 0x3e, 523, 0x40, 500, 0x42, 24, 0x44, 517, 0x46,
            38, 0x48, 518, 0x4a, 511, 0x4c, 6
        };
        for (int i = 0; i < reg.length; i += 2) put(tom, reg[i], reg[i + 1], 2);
        if (firmwareLoaded) {
            // Native reset path: ROM vectors, parked uninitialized exceptions,
            // immutable JERRY tables; the ROM initializes the remaining hardware.
            System.arraycopy(bios, 0, ram, 0, 8);
            System.arraycopy(waveRom, 0, jerry, 0xd000, waveRom.length);
            for (int v = 2; v < 256; v++) put(ram, v * 4, 0xe005dc, 4);
            cpu.startAt(get(bios, 4, 4), get(bios, 0, 4));
            return;
        }
        // Firmware-free cartridge entry, as in the reference HLE path.
        put(ram, 0, 0x4000, 4);
        put(ram, 4, entry, 4);
        for (int v = 2; v < 256; v++) put(ram, v * 4, 0xe005dc, 4);

        put(ram, 0x804, 1, 4);
        gpu.write(gpu.base, 0x03d0dead, 4);
        gpu.dataOrganization = dsp.dataOrganization = 0x70007;
        put(tom, 0x4e, 519, 2);
        put(jerry, 0xa150, 8, 4);
        put(jerry, 0xa154, 0x15, 4);
        put(ram, 0x1000, 4, 4);
        put(ram, 0x1004, 4, 4);
        put(tom, 0x20, 0x10000000, 4); // OLP is word-swapped.
        cpu.startAt(entry, 0x4000);
    }

    static int get(byte[] b, int at, int size) {
        if (at >= 0 && at <= b.length - size) {
            if (size == 1) return b[at] & 255;
            if (size == 2) return ((b[at] & 255) << 8) | (b[at + 1] & 255);
            if (size == 4)
                return (b[at] << 24)
                        | ((b[at + 1] & 255) << 16)
                        | ((b[at + 2] & 255) << 8)
                        | (b[at + 3] & 255);
        }
        int v = 0;
        for (int i = 0; i < size; i++) v = (v << 8) | (b[(at + i) % b.length] & 255);
        return v;
    }

    static void put(byte[] b, int at, int value, int size) {
        if (at >= 0 && at <= b.length - size) {
            if (size == 1) {
                b[at] = (byte) value;
                return;
            }
            if (size == 2) {
                b[at] = (byte) (value >>> 8);
                b[at + 1] = (byte) value;
                return;
            }
            if (size == 4) {
                b[at] = (byte) (value >>> 24);
                b[at + 1] = (byte) (value >>> 16);
                b[at + 2] = (byte) (value >>> 8);
                b[at + 3] = (byte) value;
                return;
            }
        }
        for (int i = 0; i < size; i++)
            b[(at + i) % b.length] = (byte) (value >>> ((size - i - 1) * 8));
    }

    int tw(int offset) {
        return get(tom, offset, 2);
    }

    int tl(int offset) {
        return get(tom, offset, 4);
    }

    int jw(int offset) {
        return get(jerry, offset, 2);
    }

    public int pc() {
        return cpu.getPC();
    }

    public long clocks() {
        return clocks;
    }

    public byte[] directRam() {
        return ram;
    }

    public int pending() {
        return pending;
    }

    public String diagnostics() {
        return "68000 "
                + Arrays.toString(registers())
                + "\n"
                + gpu.diagnostics()
                + dsp.diagnostics();
    }

    public int fps() {
        return (int) (26590906000L / (((tw(0x2e) & 1023) + 1L) * ((tw(0x3e) & 2047) + 1L)));
    }

    public void setGameDriveMode(int value) {
        if (value < 0 || value > 2) throw new IllegalArgumentException("GameDrive mode");
        gameDriveMode = value;
    }

    public int gameDriveMode() {
        return gameDriveMode;
    }

    public boolean gameDriveActive() {
        return gameDriveActive;
    }

    public byte[] eeprom() {
        byte[] data = new byte[128];
        for (int i = 0; i < 64; i++) put(data, i * 2, eeprom.words[i], 2);
        return data;
    }

    public void eeprom(byte[] data) throws IOException {
        if (data.length != 128) throw new IOException("Jaguar EEPROM must contain 128 bytes");
        for (int i = 0; i < 64; i++) eeprom.words[i] = get(data, i * 2, 2);
    }

    public int[] registers() {
        int[] r = new int[18];
        for (int i = 0; i < 16; i++) r[i] = cpu.getRegisterValue(i);
        r[16] = cpu.getPC();
        r[17] = cpu.getSR();
        return r;
    }

    public Frame preview() {
        return new Frame(video.width(), video.snapshot(), new short[0], pc());
    }
    /** Explicit primitive format: no Java object deserialization or host pointers. */
    public byte[] save() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(0x4a474a31);
        out.writeInt(1);
        out.write(ram);
        out.write(tom);
        out.write(jerry);
        out.write(blitter.regs);
        gpu.save(out);
        dsp.save(out);
        cpu.save(out);
        eeprom.save(out);
        int[] values = {
            entry,
            buttons,
            keypad,
            pending,
            enabled,
            jerryPending,
            halfline,
            halflineClock,
            cpuDebt,
            gpuDebt,
            dspDebt,
            gameDriveMode,
            gameDriveProbe
        };
        for (int v : values) out.writeInt(v);
        out.writeLong(clocks);
        out.writeLong(audioClock);
        out.writeLong(serialClock);
        for (long t : pitNext) out.writeLong(t);
        out.writeShort(left);
        out.writeShort(right);
        for (int p : pages) out.writeInt(p);
        out.writeBoolean(gameDriveActive);
        if (gameDriveActive) out.write(cartridge);
        out.writeBoolean(gameDriveWritable);
        out.writeInt(gameDrivePagesLatch);
        for (int pixel : video.pixels) out.writeInt(pixel);
        out.flush();
        return bytes.toByteArray();
    }
    /** Caller restores into a fresh machine, committing it only after success. */
    public void restore(byte[] data) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        if (in.readInt() != 0x4a474a31)
            throw new IOException(
                    "This is a native Jaguar state. The Java core needs a new Java savestate.");
        if (in.readInt() != 1) throw new IOException("Unsupported Java Jaguar state version");
        in.readFully(ram);
        in.readFully(tom);
        in.readFully(jerry);
        in.readFully(blitter.regs);
        gpu.load(in);
        dsp.load(in);
        cpu.load(in);
        eeprom.load(in);
        entry = in.readInt();
        buttons = in.readInt();
        keypad = in.readInt();
        pending = in.readInt();
        enabled = in.readInt();
        jerryPending = in.readInt();
        halfline = in.readInt();
        halflineClock = in.readInt();
        cpuDebt = in.readInt();
        gpuDebt = in.readInt();
        dspDebt = in.readInt();
        gameDriveMode = in.readInt();
        gameDriveProbe = in.readInt();
        clocks = in.readLong();
        audioClock = in.readLong();
        serialClock = in.readLong();
        for (int i = 0; i < 3; i++) pitNext[i] = in.readLong();
        left = in.readShort();
        right = in.readShort();
        for (int i = 0; i < 6; i++) pages[i] = in.readInt();
        gameDriveActive = in.readBoolean();
        if (gameDriveActive) in.readFully(cartridge);
        gameDriveWritable = in.readBoolean();
        gameDrivePagesLatch = in.readInt();
        for (int i = 0; i < video.pixels.length; i++) video.pixels[i] = in.readInt();
        if (in.read() != -1) throw new IOException("Trailing Java Jaguar state data");
        if (gameDriveMode < 0
                || gameDriveMode > 2
                || halfline < 0
                || halfline > 2048
                || halflineClock < 0
                || halflineClock > 100000
                || audioClock < 0
                || audioClock >= 26590906)
            throw new IOException("Invalid Java Jaguar scheduler state");
        for (int p : pages) if (p < 0 || p > 15) throw new IOException("Invalid GameDrive bank");
        audioCount = 0;
        if ((pending & enabled) == 0) cpu.setIPL(0);
    }

    public int read(int address, int size) {
        int a = address & 0xffffff;
        if (a >= 0xf08000 && a <= 0xf0bfff) a &= ~0x8000;
        if (a < 0x800000) return get(ram, a & 0x1fffff, size);
        if (a < 0xe00000) {
            int off = a - 0x800000;
            if (gameDriveActive) off = (pages[off >>> 20] << 20) | (off & 0xfffff);
            return cartridge.length == 0 ? 0 : get(cartridge, off, size);
        }
        if (a < 0xf00000) return get(bios, (a - 0xe00000) & 0x1ffff, size);
        if (a >= gpu.base && a < gpu.base + gpu.ram.length) return gpu.read(a, size);
        if (a >= gpu.registers && a < gpu.registers + 0x20) return gpu.read(a, size);
        if (a >= dsp.base && a < dsp.base + dsp.ram.length) return dsp.read(a, size);
        if (a >= dsp.registers && a < dsp.registers + 0x24) return dsp.read(a, size);
        if (a >= 0xf02200 && a < 0xf022a0) return blitter.read(a - 0xf02200, size);
        if (a >= 0xf00000 && a < 0xf10000) {
            int off = a & 0x3fff;
            if (off == 4) return (int) (clocks % ((tw(0x2e) & 1023) + 1));
            if (off == 6) return halfline;
            if (off == 0xe0) return size == 1 ? 0 : pending;
            if (off == 0xe1) return pending;
            return get(tom, off, size);
        }
        if (a == 0xf14000 && size == 4) return (joystick(false) << 16) | joystick(true);
        if (a == 0xf14000 || a == 0xf14001) {
            int v = joystick(false);
            return size == 1 ? (a % 2 == 0 ? v >>> 8 : v & 255) : v;
        }
        if (a == 0xf14002 || a == 0xf14003) {
            int v = joystick(true);
            return size == 1 ? (a % 2 == 0 ? v >>> 8 : v & 255) : v;
        }
        if (a >= 0xf14800 && a <= 0xf15001) {
            if ((a & ~1) == 0xf15000) eeprom.select();
            else if (size > 1 || (a & 1) != 0) eeprom.clock();
            return 0;
        }
        if (a == 0xf10020 && size >= 2) return jerryPending;
        if (a >= 0xf1a148 && a < 0xf1a158) return 0;
        if (a >= 0xf1d000 && a < 0xf1e000 && firmwareLoaded)
            return get(waveRom, a - 0xf1d000, size);
        if (a >= 0xf10000 && a < 0xf20000) return get(jerry, a & 65535, size);
        return size == 1 ? 255 : size == 2 ? 65535 : -1;
    }

    public void write(int address, int value, int size) {
        int a = address & 0xffffff;
        if (a >= 0xf1d000 && a < 0xf1e000) return;
        if (a >= 0xf08000 && a <= 0xf0bfff) a &= ~0x8000;
        if (a < 0x800000) {
            put(ram, a & 0x1fffff, value, size);
            return;
        }
        if (a >= 0x800000 && a < 0xe00000) {
            if (gameDriveActive && gameDriveWritable) {
                int o = a - 0x800000;
                put(cartridge, (pages[o >>> 20] << 20) | (o & 0xfffff), value, size);
            }
            return;
        }
        if (a >= gpu.base && a < gpu.base + gpu.ram.length) {
            gpu.write(a, value, size);
            return;
        }
        if (a >= gpu.registers && a < gpu.registers + 0x20) {
            gpu.write(a, value, size);
            return;
        }
        if (a >= dsp.base && a < dsp.base + dsp.ram.length) {
            dsp.write(a, value, size);
            return;
        }
        if (a >= dsp.registers && a < dsp.registers + 0x24) {
            dsp.write(a, value, size);
            return;
        }
        if (a >= 0xf02200 && a < 0xf022a0) {
            blitter.write(a - 0xf02200, value, size);
            return;
        }
        if (a >= 0xf00000 && a < 0xf10000) {
            int off = a & 0x3fff;
            if (off == 0xe0 && size == 4) {
                write(a, value >>> 16, 2);
                write(a + 2, value, 2);
                return;
            }
            if (off == 0xe0 && size == 2) {
                int newly = (value & 31) & ~enabled;
                enabled = value & 31;
                pending &= ~((value >>> 8) & 31);
                updateInterruptEnable(newly);
                return;
            }
            if (off == 0xe1 && size == 1) {
                int newly = (value & 31) & ~enabled;
                enabled = value & 31;
                updateInterruptEnable(newly);
                return;
            }
            if (off == 0xe0 && size == 1) {
                pending &= ~(value & 31);
                updateInterruptEnable(0);
                return;
            }
            put(tom, off, value, size);
            if (off <= 0x27 && off + size > 0x26) video.releaseObjectProcessor();
            if (off >= 0x400 && off < 0x800) {
                put(tom, (off & 0x1ff) | 0x400, value, size);
                put(tom, (off & 0x1ff) | 0x600, value, size);
            }
            if (off >= 0x50 && off <= 0x52) pitNext[2] = clocks + pitPeriod(2);
            return;
        }
        if (a == 0xf14800 || a == 0xf14801) {
            eeprom.bit(value & 1);
            return;
        }
        if (a == 0xf15000 || a == 0xf15001) {
            eeprom.select();
            return;
        }
        if (a == 0xf16014 && size == 4) {
            write(a, value >>> 16, 2);
            write(a + 2, value, 2);
            return;
        }
        if (a == 0xf16014 && size == 2) {
            gameDriveProbe = value & 65535;
            if (gameDriveActive) {
                pages[4] = value & 15;
                pages[5] = (value >>> 4) & 15;
            }
        }
        if (a == 0xf16016 && size == 2) {
            if (!gameDriveActive
                    && gameDriveMode == 1
                    && gameDriveProbe == 1
                    && (value & 65535) == 0x2345) {
                gameDriveActive = true;
                pages[4] = 1;
                pages[5] = 0;
            }
            if (gameDriveActive) for (int i = 0; i < 4; i++) pages[i] = (value >>> (i * 4)) & 15;
        }
        if (a == 0xf16006 && size == 2 && gameDriveActive) {
            switch (value & 0xf000) {
                case 0x8000:
                    int page = (value >>> 4) & 7;
                    if (page < 6) pages[page] = value & 15;
                    break;
                case 0x9000:
                    gameDrivePagesLatch = value & 0xfff;
                    break;
                case 0xa000:
                    for (int i = 0; i < 3; i++) {
                        pages[i] = (gameDrivePagesLatch >>> (i * 4)) & 15;
                        pages[3 + i] = (value >>> (i * 4)) & 15;
                    }
                    break;
                case 0xb000:
                    gameDriveWritable = (value & 1) != 0;
                    break;
                default:
                    break;
            }
        }
        if (a >= 0xf10000 && a < 0xf20000) {
            int off = a & 65535;
            if (off == 0x20 && size == 2) {
                jerryPending &= ~((value >>> 8) & 63);
                put(jerry, off, value & 63, 2);
                jerryIrq();
                return;
            }
            put(jerry, off, value, size);
            if (off < 8) {
                int p = off / 4;
                pitNext[p] = clocks + pitPeriod(p);
            }
            if (off == 0xa148) left = (short) value;
            if (off == 0xa14c) right = (short) value;
        }
    }

    private int joystick(boolean buttonsOnly) {
        int nibble = jw(0x4000) & 15,
                row = nibble == 14 ? 0 : nibble == 13 ? 1 : nibble == 11 ? 2 : nibble == 7 ? 3 : -1;
        if (buttonsOnly) {
            int v = 0xff7f;
            if (row < 0) return v;
            int bit = row == 0 ? 8 : row == 1 ? 0 : row == 2 ? 1 : 3;
            if ((buttons & (1 << bit)) != 0) v &= ~2;
            if (row == 0 && (buttons & 4) != 0) v &= ~1;
            return v;
        }
        int v = 0xffff;
        if (row < 0) return v;
        int[] keys = {-1, 7, 4, 1, 0, 8, 5, 2, -2, 9, 6, 3};
        for (int i = 0; i < 4; i++) {
            boolean pressed =
                    row == 0
                            ? (buttons & (1 << (i + 4))) != 0
                            : keys[(row - 1) * 4 + i] >= 0
                                    ? (keypad & (1 << keys[(row - 1) * 4 + i])) != 0
                                    : (keypad & (1 << (row == 1 ? 10 : 11))) != 0;
            if (pressed) v &= ~(1 << (8 + i));
        }
        v &= ~new int[] {0, 2, 4, 8}[row];
        return (v & ~1) | eeprom.output();
    }

    public void cpuInterrupt(boolean fromDsp) {
        if (fromDsp) {
            jerryPending |= 2;
            jerryIrq();
        } else interrupt(1);
    }

    void interrupt(int source) {
        pending |= 1 << source;
        cpuIrq();
    }

    private void cpuIrq() {
        if ((pending & enabled) != 0) cpu.setIPL(2);
    }

    void acknowledgeCpuInterrupt() {
        cpu.setIPL(0);
    }

    private void updateInterruptEnable(int newlyEnabled) {
        if ((pending & enabled) == 0) cpu.setIPL(0);
        else if ((pending & newlyEnabled) != 0) cpu.setIPL(2);
    }

    private void jerryIrq() {
        if ((jerryPending & jw(0x20) & 63) != 0) interrupt(4);
    }

    private long pitPeriod(int i) {
        int p = i == 2 ? tw(0x50) : jw(i * 4), d = i == 2 ? tw(0x52) : jw(i * 4 + 2);
        return p == 0 ? Long.MAX_VALUE : ((long) p + 1) * (d + 1);
    }

    private void tick(int delta) {
        clocks += delta;
        halflineClock += delta;
        for (int i = 0; i < 3; i++)
            if (clocks >= pitNext[i]) {
                long period = pitPeriod(i);
                pitNext[i] = period == Long.MAX_VALUE ? period : pitNext[i] + period;
                if (i == 2) {
                    interrupt(3);
                    gpu.irq(2);
                } else {
                    jerryPending |= 1 << (i + 2);
                    jerryIrq();
                    dsp.irq(i + 2);
                }
            }
        int serialPeriod = 64 * ((get(jerry, 0xa150, 4) & 255) + 1);
        if (clocks - serialClock >= serialPeriod) {
            serialClock += serialPeriod;
            dsp.irq(1);
        }
        audioClock += delta * 48000L;
        while (audioClock >= 26590906L) {
            audioClock -= 26590906L;
            if (audioCount + 2 <= audio.length) {
                audio[audioCount++] = left;
                audio[audioCount++] = right;
            }
        }
        int linePeriod = (tw(0x2e) & 1023) + 1;
        while (halflineClock >= linePeriod) {
            halflineClock -= linePeriod;
            halfline++;
            put(tom, 6, halfline, 2);
            if (halfline == tw(0x4e)) interrupt(0);
            if ((halfline & 1) == 0) video.line(halfline);
        }
    }

    public Frame frame(int buttons, int keypad) {
        this.buttons = buttons;
        this.keypad = keypad;
        audioCount = 0;
        int total = (tw(0x3e) & 2047) + 1;
        if (total < 32 || total > 2048)
            throw new IllegalStateException("Invalid Jaguar vertical period: " + total);
        while (halfline < total) {
            long before = cpu.getCycles();
            cpu.step();
            int dt = (int) (cpu.getCycles() - before) * 2;
            if (dt <= 0) dt = 8;
            gpuDebt += dt;
            dspDebt += dt;
            if (gpu.running()) {
                gpuDebt -= gpu.run(Math.max(0, gpuDebt));
            } else gpuDebt = 0;
            if (dsp.running()) {
                dspDebt -= dsp.run(Math.max(0, dspDebt));
            } else dspDebt = 0;
            tick(dt);
        }
        halfline -= total;
        put(tom, 6, halfline, 2);
        return new Frame(
                video.width(), video.snapshot(), Arrays.copyOf(audio, audioCount), cpu.getPC());
    }
}
