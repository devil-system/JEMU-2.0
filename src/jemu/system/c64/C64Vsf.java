/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Old x64 VSF 1.1, deliberately NOT the modern x64sc snapshot format.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c64;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Field;
import java.util.*;
import jemu.core.cpu.MC6502;
import jemu.core.device.io.M6526;
import jemu.core.device.io.VIA6522;
import jemu.core.device.storage.floppy.C1541;

/**
 * Old x64 VSF 1.1, deliberately NOT the modern x64sc snapshot format. Layout reference: VICE
 * svn-mirror ad3601e (2016), snapshot writers. The optional JEMU64 module retains
 * implementation-specific pipeline state.
 */
final class C64Vsf {
    static final int MAX_FILE = 16 * 1024 * 1024;

    static final class Module {
        final int major, minor;
        final byte[] data;

        Module(int a, int b, byte[] d) {
            major = a;
            minor = b;
            data = d;
        }
    }

    static int u(byte[] b, int p) {
        return b[p] & 255;
    }

    static int w(byte[] b, int p) {
        return u(b, p) | (u(b, p + 1) << 8);
    }

    static long d(byte[] b, int p) {
        return w(b, p) | ((long) w(b, p + 2) << 16);
    }

    static void put(byte[] b, int p, long v, int n) {
        for (int i = 0; i < n; i++) b[p + i] = (byte) (v >>> (8 * i));
    }

    static Field field(Object o, String name) throws Exception {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
            }
        }
        throw new IOException("Missing snapshot field: " + name);
    }

    static Object get(Object o, String n) throws Exception {
        return field(o, n).get(o);
    }

    static void set(Object o, String n, Object v) throws Exception {
        field(o, n).set(o, v);
    }

    static int number(Object o, String n) throws Exception {
        return ((Number) get(o, n)).intValue();
    }

    static boolean flag(Object o, String n) throws Exception {
        return (Boolean) get(o, n);
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            if (out.size() + n > MAX_FILE) throw new IOException("VSF too large");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    static Map<String, Module> parse(byte[] b) throws IOException {
        byte[] magic = C64.VSF_HEADER.getBytes(StandardCharsets.US_ASCII);
        if (b.length < 37 || !Arrays.equals(magic, Arrays.copyOf(b, magic.length)))
            throw new IOException("Not a VSF snapshot");
        if (u(b, 19) != 1
                || u(b, 20) != 1
                || !"C64".equals(new String(b, 21, 16, StandardCharsets.US_ASCII).trim()))
            throw new IOException("Only the old C64 VSF 1.1 format is supported");
        Map<String, Module> modules = new LinkedHashMap<String, Module>();
        for (int p = 37; p < b.length; ) {
            if (b.length - p < 22) throw new IOException("Truncated VSF module header");
            long size = d(b, p + 18);
            if (size < 22 || size > b.length - p) throw new IOException("Invalid VSF module size");
            String name = new String(b, p, 16, StandardCharsets.US_ASCII).trim();
            if (modules.containsKey(name)) throw new IOException("Duplicate VSF module: " + name);
            modules.put(
                    name,
                    new Module(
                            u(b, p + 16),
                            u(b, p + 17),
                            Arrays.copyOfRange(b, p + 22, p + (int) size)));
            p += (int) size;
        }
        require(modules, "MAINCPU", 1, 1, 47);
        require(modules, "C64MEM", 0, 1, 65540);
        require(modules, "CIA1", 2, 2, 43);
        require(modules, "CIA2", 2, 2, 43);
        require(modules, "VIC-II", 1, 1, 0x4cd);
        Module sid = require(modules, "SID", 1, 3, 34);
        if (sid.minor >= 2 && sid.data.length < 35) throw new IOException("Truncated SID state");
        if (modules.containsKey("DRIVE")) require(modules, "DRIVE", 1, 4, 246);
        for (int i = 0; i < 2; i++) {
            if (modules.containsKey("DRIVECPU" + i)) {
                Module drive = require(modules, "DRIVE", 1, 4, 246);
                long type = d(drive.data, 4 + i * 115 + 28);
                if (type != 1541 && type != 1542)
                    throw new IOException("Only 1541/1541-II drive snapshots are supported");
                require(modules, "DRIVECPU" + i, 1, 1, 2111);
                require(modules, "1541VIA1D" + i, 1, 1, 25);
                require(modules, "VIA2D" + i, 1, 1, 25);
            }
            Module image = modules.get("IMAGE" + i);
            if (image != null
                    && (image.major != 1
                            || image.minor != 0
                            || image.data.length < 174850
                            || w(image.data, 0) != 1541))
                throw new IOException("Unsupported embedded disk image");
        }
        Module exact = modules.get("JEMU64");
        if (exact != null && (exact.major != 1 || exact.minor != 0))
            throw new IOException("Unsupported JEMU snapshot extension");
        return modules;
    }

    static Module require(Map<String, Module> m, String n, int a, int b, int size)
            throws IOException {
        Module v = m.get(n);
        if (v == null || v.major != a || v.minor > b || v.data.length < size)
            throw new IOException("Unsupported or incomplete VSF module: " + n);
        return v;
    }

    static void module(OutputStream out, String name, int a, int b, byte[] data)
            throws IOException {
        byte[] h = new byte[22];
        byte[] n = name.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(n, 0, h, 0, n.length);
        h[16] = (byte) a;
        h[17] = (byte) b;
        put(h, 18, data.length + 22, 4);
        out.write(h);
        out.write(data);
    }

    static byte[] cpu(MC6502 cpu, byte[] ram) {
        byte[] b = new byte[ram == null ? 47 : 2111];
        put(b, 0, cpu.getCycles(), 4);
        b[4] = (byte) cpu.getA();
        b[5] = (byte) cpu.getX();
        b[6] = (byte) cpu.getY();
        b[7] = (byte) cpu.getS();
        put(b, 8, cpu.getPC(), 2);
        b[10] = (byte) cpu.getP();
        if (ram != null) System.arraycopy(ram, 0, b, 51, 2048);
        int irqOffset = ram == null ? 35 : 2099;
        int[] state = cpu.getSnapshotState();
        put(b, irqOffset, (state[6] & MC6502.INT_MASK) != 0 ? 1 : 0, 4);
        put(b, irqOffset + 4, (state[6] & MC6502.NMI_MASK) != 0 ? 1 : 0, 4);
        put(
                b,
                irqOffset + 8,
                ((state[6] & MC6502.INT_MASK) != 0 ? 1 : 0)
                        | ((state[7] != 0 || state[9] != 0) ? 2 : 0),
                4);
        return b;
    }

    static void restoreCPU(MC6502 cpu, byte[] b) {
        cpu.setSnapshotState(
                u(b, 4), u(b, 5), u(b, 6), u(b, 7), w(b, 8), u(b, 10), 0, false, 0, false, false,
                true, d(b, 0));
    }

    static byte[] cia(M6526 c) throws Exception {
        byte[] b = new byte[45];
        for (int i = 0; i < 2; i++) {
            b[i] = (byte) c.getPort(i).getOutput();
            b[2 + i] = (byte) c.getPort(i).getPortMode();
        }
        put(b, 4, c.getTimerA(), 2);
        put(b, 6, c.getTimerB(), 2);
        put(b, 8, c.getTOD(), 4);
        b[12] = (byte) c.getSDR();
        b[13] = (byte) c.getICRMask();
        b[14] = (byte) c.getCRA();
        b[15] = (byte) c.getCRB();
        put(b, 16, c.getLatchA(), 2);
        put(b, 18, c.getLatchB(), 2);
        b[20] = (byte) c.getICR();
        put(b, 23, c.getAlarm(), 4);
        b[28] = (byte) (c.isTODStopped() ? 2 : 0);
        put(b, 29, c.getTOD(), 4);
        // CIA 2.2 stores each timer's pipeline flags as a WORD.
        put(
                b,
                37,
                (c.getCRA() & 9)
                        | ((c.getCRA() & 32) == 0 ? 32 : 0)
                        | ((c.getCRA() & 1) != 0 ? 0x842 : 0),
                2);
        put(
                b,
                39,
                (c.getCRB() & 9)
                        | ((c.getCRB() & 96) == 0 ? 32 : 0)
                        | ((c.getCRB() & 1) != 0 ? 0x842 : 0),
                2);
        b[43] = (byte) ((c.getICR() & 128) != 0 ? 1 : 0);
        return b;
    }

    static byte[] via(VIA6522 v) {
        int[] s = v.getSnapshotState();
        byte[] b = new byte[25];
        b[0] = (byte) s[0];
        b[1] = (byte) s[2];
        b[2] = (byte) s[1];
        b[3] = (byte) s[3];
        put(b, 4, s[5], 2);
        put(b, 6, s[4], 2);
        put(b, 8, s[7], 2);
        put(b, 10, s[6], 2);
        put(b, 12, s[6], 2);
        b[14] = (byte) ((s[19] == 0 ? 128 : 0) | (s[21] == 0 ? 64 : 0));
        b[15] = (byte) s[8];
        b[16] = (byte) s[9];
        b[17] = (byte) s[10];
        b[18] = (byte) s[11];
        b[19] = (byte) s[12];
        b[20] = (byte) (s[1] & 128);
        b[22] = (byte) ((s[14] != 0 ? 128 : 0) | (s[16] != 0 ? 64 : 0));
        return b;
    }

    static void restoreVIA(VIA6522 v, byte[] b) {
        v.setSnapshotState(
                u(b, 0),
                u(b, 2),
                u(b, 1),
                u(b, 3),
                w(b, 6),
                w(b, 4),
                w(b, 12),
                w(b, 8),
                u(b, 15),
                u(b, 16),
                u(b, 17),
                u(b, 18),
                u(b, 19),
                false,
                (b[22] & 128) != 0,
                false,
                (b[22] & 64) != 0,
                true,
                false,
                (b[14] & 128) == 0,
                true,
                (b[14] & 64) == 0);
    }

    static byte[] vic(VICII v) {
        byte[] b = new byte[0x4cd];
        b[0] = (byte) (v.allowBadLines ? 1 : 0);
        b[1] = (byte) (v.badLine ? 1 : 0);
        b[2] = (byte) (v.vBorder ? 1 : 0);
        for (int i = 0; i < 40; i++) {
            b[3 + i] = (byte) v.pdata[i];
            b[0x42f + i] = (byte) (v.cdata[i] >>> 3);
        }
        for (int i = 0; i < 1024; i++) b[0x2b + i] = (byte) v.pmem[i];
        b[0x42b] = (byte) (v.idleState ? 1 : 0);
        b[0x457] = (byte) v.activeSprites;
        b[0x45c] = (byte) v.cycle;
        put(b, 0x45d, v.raster, 2);
        for (int i = 0; i < 64; i++) b[0x45f + i] = (byte) v.regs[i];
        b[0x49f] = (byte) v.regs[VICII.MDCOLL];
        b[0x4a0] = (byte) v.activeSprites;
        b[0x4a1] = (byte) v.regs[VICII.MMCOLL];
        put(b, 0x4a2, v.vicBank, 2);
        put(b, 0x4a4, v.vc, 2);
        b[0x4a6] = (byte) (v.displaying ? 40 : 0);
        put(b, 0x4a7, v.vcbase, 2);
        b[0x4a9] = (byte) v.regs[VICII.INT];
        for (int i = 0; i < 8; i++) {
            b[0x4aa + 3 * i] = (byte) v.sprite[i].mcBase;
            b[0x4ab + 3 * i] = 3;
            b[0x4ac + 3 * i] = (byte) (v.sprite[i].yExpandFF ? 1 : 0);
        }
        put(b, 0x4cb, v.vicBank, 2);
        return b;
    }

    static byte[] capture(C64 c) throws Exception {
        if (c.cartridge != null || c.datasette.isLoaded())
            throw new IOException(
                    "This VSF export supports disk snapshots; eject cartridge/tape first");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] h = new byte[37];
        System.arraycopy(C64.VSF_HEADER.getBytes(StandardCharsets.US_ASCII), 0, h, 0, 19);
        h[19] = 1;
        h[20] = 1;
        h[21] = 'C';
        h[22] = '6';
        h[23] = '4';
        out.write(h);
        module(out, "MAINCPU", 1, 1, cpu(c.cpu, null));
        byte[] mem = new byte[65555];
        mem[0] = (byte) c.romEnable;
        mem[1] = (byte) (c.ddrMask ^ 255);
        System.arraycopy(c.memory.getMemory(), 0, mem, 4, 65536);
        mem[65540] = (byte) c.romEnable;
        mem[65541] = (byte) c.readByte(1);
        mem[65542] = (byte) (c.ddrMask ^ 255);
        module(out, "C64MEM", 0, 1, mem);
        module(out, "C64CART", 0, 1, new byte[] {0});
        module(out, "CIA1", 2, 2, cia(c.cia1));
        module(out, "CIA2", 2, 2, cia(c.cia2));
        byte[] sid = new byte[35];
        sid[1] = 1;
        int[] regs = (int[]) get(c.sid, "regs");
        for (int i = 0; i < 32; i++) sid[i + 3] = (byte) regs[i];
        module(out, "SID", 1, 3, sid);
        module(out, "VIC-II", 1, 1, vic(c.vic));
        byte[] drive = new byte[246];
        C1541[] drives = {c.realDrive8, c.realDrive9};
        for (int i = 0; i < 2; i++)
            if (drives[i] != null) {
                C1541 f = drives[i];
                int p = 4 + i * 115;
                put(drive, p + 6, number(f, "stepperHalfTrack"), 2);
                drive[p + 5] = 1;
                put(drive, p + 15, f.getLegacyHeadOffset(), 4);
                drive[p + 19] = (byte) number(f, "diskDataIn");
                drive[p + 20] = (byte) number(f, "currentWriteByte");
                drive[p + 23] = (byte) (f.isWriteProtected() ? 1 : 0);
                put(drive, p + 28, f.isEnabled() ? 1541 : 0, 4);
                drive[243 + 2 * i] = 6;
            }
        module(out, "DRIVE", 1, 4, drive);
        for (int i = 0; i < 2; i++)
            if (drives[i] != null && drives[i].isEnabled()) {
                C1541 f = drives[i];
                module(
                        out,
                        "DRIVECPU" + i,
                        1,
                        1,
                        cpu((MC6502) get(f, "cpu"), (byte[]) get(f, "ram")));
                module(out, "1541VIA1D" + i, 1, 1, via((VIA6522) get(f, "via1")));
                module(out, "VIA2D" + i, 1, 1, via((VIA6522) get(f, "via2")));
                if (f.hasDisk()) {
                    byte[] raw = f.getDisk().getRawData();
                    byte[] image = new byte[raw.length + 2];
                    put(image, 0, 1541, 2);
                    System.arraycopy(raw, 0, image, 2, raw.length);
                    module(out, "IMAGE" + i, 1, 0, image);
                } else module(out, "NOIMAGE" + i, 1, 0, new byte[0]);
            }
        module(out, "JEMU64", 1, 0, C64VsfExact.capture(c));
        module(out, "GLUE", 1, 0, new byte[] {0, (byte) (c.vic.vicBank >>> 14), 0});
        module(out, "C64MEMHACKS", 0, 0, new byte[] {0});
        module(out, "TAPEPORT", 0, 0, new byte[] {1, 0});
        module(out, "USERPORT", 0, 0, new byte[] {1, 0, 0});
        // Host keys are deliberately released on restore (including Ctrl+F5).
        module(out, "KEYBOARD", 1, 0, new byte[96]);
        module(out, "JOYPORT0", 0, 0, new byte[] {1});
        module(out, "JOYSTICK0", 1, 1, new byte[] {0});
        module(out, "JOYPORT1", 0, 0, new byte[] {1});
        module(out, "JOYSTICK1", 1, 1, new byte[] {0});
        return out.toByteArray();
    }

    static void restore(C64 c, byte[] bytes) throws Exception {
        Map<String, Module> m = parse(bytes);
        if (m.containsKey("JEMU64")) C64VsfExact.validate(c, m.get("JEMU64").data);
        c.loadLegacyVSF(new ByteArrayInputStream(bytes));
        restoreCPU(c.cpu, m.get("MAINCPU").data);
        for (M6526 cia : new M6526[] {c.cia1, c.cia2}) {
            set(cia, "stateA", (cia.getCRA() & 1) != 0 ? 5 : 0);
            set(cia, "stateB", (cia.getCRB() & 1) != 0 ? 5 : 0);
            set(cia, "pendingCRA", -1);
            set(cia, "pendingCRB", -1);
            set(cia, "countCyclesA", (cia.getCRA() & 32) == 0);
            set(cia, "countCyclesB", (cia.getCRB() & 96) == 0);
            set(cia, "countUnderflowB", (cia.getCRB() & 64) != 0);
            set(cia, "irqNext", (cia.getICR() & 128) != 0);
        }
        c.cycles = c.cpu.getCycles();
        c.pendingSnapshotInputClear();
        c.keyboard.reset();
        VICII v = c.vic;
        byte[] b = m.get("VIC-II").data;
        v.allowBadLines = b[0] != 0;
        v.badLine = b[1] != 0;
        v.vBorder = b[2] != 0;
        v.idleState = b[0x42b] != 0;
        v.displaying = !v.idleState;
        v.vc = w(b, 0x4a4);
        v.vcbase = w(b, 0x4a7);
        v.rc = (v.raster - v.yscrl) & 7;
        v.vmli = Math.max(0, Math.min(40, v.cycle - 15));
        v.fetcher = v.badLine ? v.badLineFetch : v.displaying ? v.displayFetch : v.idleFetch;
        v.renderer =
                v.cycle < 11 || v.cycle >= 59
                        ? v.renderNull
                        : v.border ? v.renderBorder : v.renderNormal;
        v.offset =
                Math.max(0, v.raster - VICII.FIRST_DISP_LINE) * VICII.DISPLAY_SIZE.width
                        + Math.max(0, Math.min(48, v.cycle - 11)) * 8;
        for (int i = 0; i < 8; i++) {
            VICII.Sprite s = v.sprite[i];
            s.mcBase = u(b, 0x4aa + 3 * i);
            s.mc = s.mcBase;
            s.yExpandFF = b[0x4ac + 3 * i] != 0;
            s.dma = (b[0x4a0] & (1 << i)) != 0;
            s.displaying = s.dma;
        }
        C1541[] drives = {c.realDrive8, c.realDrive9};
        for (int i = 0; i < 2; i++)
            if (drives[i] != null && m.containsKey("DRIVECPU" + i)) {
                C1541 f = drives[i];
                Module image = m.get("IMAGE" + i);
                if (image != null) {
                    D64DiscImage disk = new D64DiscImage();
                    disk.loadFromRawData(
                            Arrays.copyOfRange(image.data, 2, image.data.length), "snapshot.d64");
                    set(f, "disk", disk);
                } else if (m.containsKey("NOIMAGE" + i)) set(f, "disk", null);
                byte[] cpu = m.get("DRIVECPU" + i).data;
                restoreCPU((MC6502) get(f, "cpu"), cpu);
                System.arraycopy(cpu, 51, (byte[]) get(f, "ram"), 0, 2048);
                restoreVIA((VIA6522) get(f, "via1"), m.get("1541VIA1D" + i).data);
                restoreVIA((VIA6522) get(f, "via2"), m.get("VIA2D" + i).data);
                Module dm = m.get("DRIVE");
                if (dm == null) throw new IOException("Missing DRIVE mechanics");
                int p = 4 + i * 115;
                if (d(dm.data, p + 28) != 1541 && d(dm.data, p + 28) != 1542)
                    throw new IOException("Only 1541/1541-II drive snapshots are supported");
                f.restoreLegacyMechanics(
                        w(dm.data, p + 6),
                        (int) d(dm.data, p + 15),
                        u(dm.data, p + 19),
                        dm.data[p + 23] != 0);
            }
        Module exact = m.get("JEMU64");
        if (exact != null) {
            if (exact.major != 1 || exact.minor != 0)
                throw new IOException("Unsupported JEMU snapshot extension");
            C64VsfExact.restore(c, exact.data);
        }
        if (c.sid.getSoundPlayer() != null) c.sid.getSoundPlayer().resync();
    }

    private C64Vsf() {}
}
