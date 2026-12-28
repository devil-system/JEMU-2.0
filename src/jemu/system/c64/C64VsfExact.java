/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Optional, versioned VSF module for lossless JEMU-to-JEMU continuation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c64;

import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import jemu.core.device.storage.floppy.C1541;

/**
 * Optional, versioned VSF module for lossless JEMU-to-JEMU continuation. Only fields of
 * pre-existing emulation objects are accepted; no classes are constructed from input and no Java
 * object deserialization is used.
 */
final class C64VsfExact {
    private static final Set<String> OPTIONAL_ZERO_FIELDS =
            new HashSet<String>(
                    Arrays.asList(
                            "jemu.core.device.sound.SID/digiArea",
                            "jemu.core.device.sound.SID/digiAreaCycles",
                            "jemu.core.device.sound.SID/digiMixerArea",
                            "jemu.core.cpu.MC6502/sampledIrqMask",
                            "jemu.system.c64.VICII$Sprite/outputLine",
                            "jemu.system.c64.VICII$Sprite/outputX",
                            "jemu.system.c64.VICII$Sprite/outputActive",
                            "jemu.system.c64.VICII/idleColorPendingMask",
                            "jemu.system.c64.VICII/idleColorPendingStart",
                            "jemu.core.device.storage.floppy.C1541/iecOutputLatch",
                            "jemu.core.device.storage.floppy.C1541/iecPending1",
                            "jemu.core.device.storage.floppy.C1541/iecPending2",
                            "jemu.core.device.storage.floppy.C1541/iecPendingCycle1",
                            "jemu.core.device.storage.floppy.C1541/iecPendingCycle2",
                            "jemu.system.c64.VICII/lateBadlineIdleCycle"));
    private static final Set<String> SKIP =
            new HashSet<String>(
                    Arrays.asList(
                            "mem",
                            "rom",
                            "characterRom",
                            "pixels",
                            "modeMap",
                            "modeMapMC",
                            "pal",
                            "pixelMap",
                            "stopped",
                            "breakMap",
                            "lastBreakpointAddress",
                            "continuingFromBreakpoint",
                            "cyclesPerSecond",
                            "currentMillis",
                            "debug",
                            "DEBUG",
                            "autorun",
                            "altKey",
                            "snapshotKeyDown",
                            "snapshotDialogOpen",
                            "pendingTypeText",
                            "pendingTypeIndex",
                            "pendingTypeDelay"));

    private static Map<String, Object> objects(C64 c) throws Exception {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("host", c);
        m.put("cpu", c.cpu);
        m.put("vic", c.vic);
        m.put("sid", c.sid);
        m.put("cia1", c.cia1);
        m.put("cia2", c.cia2);
        m.put("pla", c.pla);
        for (int i = 0; i < 8; i++) m.put("sprite" + i, c.vic.sprite[i]);
        Object[] voices = (Object[]) C64Vsf.get(c.sid, "voice");
        for (int i = 0; i < voices.length; i++) m.put("voice" + i, voices[i]);
        for (int i = 0; i < 2; i++) {
            m.put("cia1port" + i, c.cia1.getPort(i));
            m.put("cia2port" + i, c.cia2.getPort(i));
        }
        C1541[] ds = {c.realDrive8, c.realDrive9};
        for (int i = 0; i < 2; i++)
            if (ds[i] != null) {
                m.put("drive" + i, ds[i]);
                for (String part : new String[] {"cpu", "via1", "via2"})
                    m.put("drive" + i + part, C64Vsf.get(ds[i], part));
            }
        return m;
    }

    private static boolean supported(Class<?> t) {
        if (t.isArray()) return supported(t.getComponentType());
        return t == int.class
                || t == long.class
                || t == boolean.class
                || t == byte.class
                || t == double.class
                || t == float.class;
    }

    private static Map<String, Field> fields(Object o) {
        Map<String, Field> r = new TreeMap<String, Field>();
        // Diagnostic/UI subclasses are not emulated hardware state.
        for (Class<?> t = o instanceof C64 ? C64.class : o.getClass();
                t != null
                        && t != jemu.core.device.Device.class
                        && t != jemu.core.device.Computer.class;
                t = t.getSuperclass()) {
            for (Field f : t.getDeclaredFields())
                if (!Modifier.isStatic(f.getModifiers())
                        && supported(f.getType())
                        && !SKIP.contains(f.getName())
                        && (!Modifier.isFinal(f.getModifiers()) || f.getType().isArray())) {
                    f.setAccessible(true);
                    r.put(t.getName() + "/" + f.getName(), f);
                }
        }
        return r;
    }

    private static void write(DataOutputStream out, Class<?> t, Object v) throws Exception {
        if (t.isArray()) {
            if (v == null) {
                out.writeInt(-1);
                return;
            }
            int n = Array.getLength(v);
            out.writeInt(n);
            for (int i = 0; i < n; i++) write(out, t.getComponentType(), Array.get(v, i));
        } else if (t == int.class) out.writeInt((Integer) v);
        else if (t == long.class) out.writeLong((Long) v);
        else if (t == boolean.class) out.writeBoolean((Boolean) v);
        else if (t == byte.class) out.writeByte((Byte) v);
        else if (t == double.class) out.writeDouble((Double) v);
        else if (t == float.class) out.writeFloat((Float) v);
    }

    private static Object read(DataInputStream in, Class<?> t, int[] budget) throws Exception {
        if (--budget[0] < 0) throw new IOException("Oversized snapshot state");
        if (t.isArray()) {
            int n = in.readInt();
            if (n == -1) return null;
            if (n < 0 || n > budget[0]) throw new IOException("Invalid snapshot array length");
            Object a = Array.newInstance(t.getComponentType(), n);
            for (int i = 0; i < n; i++) Array.set(a, i, read(in, t.getComponentType(), budget));
            return a;
        }
        if (t == int.class) return in.readInt();
        if (t == long.class) return in.readLong();
        if (t == boolean.class) return in.readBoolean();
        if (t == byte.class) return in.readByte();
        if (t == double.class) return in.readDouble();
        return in.readFloat();
    }

    static byte[] capture(C64 c) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(b);
        Map<String, Object> objects = objects(c);
        out.writeInt(objects.size());
        for (Map.Entry<String, Object> e : objects.entrySet()) {
            out.writeUTF(e.getKey());
            Map<String, Field> fs = fields(e.getValue());
            out.writeInt(fs.size());
            for (Map.Entry<String, Field> f : fs.entrySet()) {
                out.writeUTF(f.getKey());
                write(out, f.getValue().getType(), f.getValue().get(e.getValue()));
            }
        }
        VICII v = c.vic;
        out.writeInt(
                v.fetcher == v.nullFetch
                        ? 0
                        : v.fetcher == v.line0Fetch
                                ? 1
                                : v.fetcher == v.idleFetch
                                        ? 2
                                        : v.fetcher == v.displayFetch ? 3 : 4);
        out.writeInt(v.renderer == v.renderNull ? 0 : v.renderer == v.renderBorder ? 1 : 2);
        out.flush();
        return b.toByteArray();
    }

    static void restore(C64 c, byte[] bytes) throws Exception {
        readState(c, bytes, true);
    }

    static void validate(C64 c, byte[] bytes) throws Exception {
        readState(c, bytes, false);
    }

    private static void readState(C64 c, byte[] bytes, boolean apply) throws Exception {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        Map<String, Object> targets = objects(c);
        List<Object[]> changes = new ArrayList<Object[]>();
        int n = in.readInt();
        int[] budget = {2000000};
        // Older builds instantiated only drive 8. Their native snapshots have
        // no drive-9 objects; all other hardware state remains mandatory.
        boolean singleDrive = targets.containsKey("drive1") && n == targets.size() - 4;
        if (n != targets.size() && !singleDrive)
            throw new IOException("Incompatible JEMU snapshot object count");
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < n; i++) {
            String name = in.readUTF();
            Object target = targets.get(name);
            if (target == null || !seen.add(name))
                throw new IOException("Invalid snapshot object: " + name);
            Map<String, Field> fs = fields(target);
            int count = in.readInt();
            if (count < 0 || count > fs.size())
                throw new IOException("Incompatible JEMU state fields: " + name);
            for (int j = 0; j < count; j++) {
                Field f = fs.remove(in.readUTF());
                if (f == null) throw new IOException("Invalid snapshot field");
                Object value = read(in, f.getType(), budget);
                if (Modifier.isFinal(f.getModifiers())
                        && (value == null
                                || Array.getLength(value) != Array.getLength(f.get(target))))
                    throw new IOException("Invalid fixed snapshot array");
                changes.add(new Object[] {target, f, value});
            }
            for (Map.Entry<String, Field> missing : fs.entrySet()) {
                if (!OPTIONAL_ZERO_FIELDS.contains(missing.getKey()))
                    throw new IOException("Missing JEMU state field: " + missing.getKey());
                Field f = missing.getValue();
                Object zero =
                        f.getType() == boolean.class
                                ? (Object) Boolean.FALSE
                                : f.getType() == long.class
                                        ? (Object) Long.valueOf(0)
                                        : Integer.valueOf(0);
                changes.add(new Object[] {target, f, zero});
            }
        }
        for (String name : targets.keySet()) {
            if (!seen.contains(name)
                    && !(singleDrive
                            && (name.equals("drive1")
                                    || name.equals("drive1cpu")
                                    || name.equals("drive1via1")
                                    || name.equals("drive1via2"))))
                throw new IOException("Missing snapshot object: " + name);
        }
        int fetch = in.readInt(), render = in.readInt();
        if (fetch < 0 || fetch > 4 || render < 0 || render > 2 || in.available() != 0)
            throw new IOException("Invalid VIC pipeline state");
        if (!apply) return;
        for (Object[] change : changes) {
            Field f = (Field) change[1];
            if (Modifier.isFinal(f.getModifiers()))
                System.arraycopy(change[2], 0, f.get(change[0]), 0, Array.getLength(change[2]));
            else f.set(change[0], change[2]);
        }
        VICII v = c.vic;
        int mode = v.mode;
        v.mode = -1;
        v.setMode(mode);
        v.fetcher =
                fetch == 0
                        ? v.nullFetch
                        : fetch == 1
                                ? v.line0Fetch
                                : fetch == 2
                                        ? v.idleFetch
                                        : fetch == 3 ? v.displayFetch : v.badLineFetch;
        v.renderer = render == 0 ? v.renderNull : render == 1 ? v.renderBorder : v.renderNormal;
        v.pixelMap = v.modeMap[v.data & 255];
    }

    private C64VsfExact() {}
}
