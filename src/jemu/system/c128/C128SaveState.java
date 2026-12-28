/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Reflection-backed C128D quick save state.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c128;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jemu.core.device.storage.floppy.C1571;
import jemu.system.c64.D64DiscImage;

/**
 * Reflection-backed C128D quick save state.
 *
 * <p>Captures the two host CPUs, C128 memory, VIC/VDC state and the 1571 drive. Disk image contents
 * are stored with the state so a restored test case does not depend on a modified D64/D71 still
 * being on disk.
 */
final class C128SaveState {

    private static final int MAGIC = 0x43315354; // 'C1ST'
    private static final int VERSION = 1;

    private static final byte T_INT = 1;
    private static final byte T_LONG = 2;
    private static final byte T_BOOLEAN = 3;
    private static final byte T_STRING = 4;
    private static final byte T_BYTE_ARRAY = 5;
    private static final byte T_INT_ARRAY = 6;
    private static final byte T_BOOLEAN_ARRAY = 7;
    private static final byte T_BYTE_2D = 8;
    private static final byte T_INT_2D = 9;
    private static final byte T_BOOLEAN_2D = 10;
    private static final byte T_DOUBLE = 11;
    private static final byte T_FLOAT = 12;

    private final List<Section> sections = new ArrayList<Section>();
    private String[] diskPaths = new String[2];

    // ----------------------------------------------------------------
    // Capture
    // ----------------------------------------------------------------
    void capture(C128D c128) {
        sections.clear();
        diskPaths =
                new String[] {captureDiskPath(c128.realDrive8), captureDiskPath(c128.realDrive9)};

        addSection(
                "c128",
                c128,
                skip(
                        "applet",
                        "thread",
                        "display",
                        "timer",
                        "files",
                        "devices",
                        "listeners",
                        "cpu",
                        "c128Memory",
                        "pla",
                        "vic",
                        "sid",
                        "cia1",
                        "cia2",
                        "datasette",
                        "keyboard",
                        "joystick",
                        "z80",
                        "vdc",
                        "c128Processor",
                        "realDrive8",
                        "realDrive9",
                        "charGenRom",
                        "vicShadowDisplay",
                        "disassembler",
                        "disassemblerZ80",
                        "t64File",
                        "bootColumn80",
                        "running",
                        "stopped",
                        "action",
                        "mode",
                        "runTo"));

        addSection("memory", c128.c128Memory, skip("pla"));
        addSection("pla", c128.pla, skip());
        addSection("cpu8502", c128.cpu, processorSkip("kernalTrap"));
        addSection(
                "z80",
                c128.z80,
                processorSkip(
                        "standardFetcher", "interruptFetcher", "fetcher", "cpuExtensionHandler"));

        addSection(
                "vic",
                c128.vic,
                skip(
                        "mem",
                        "characterRom",
                        "display",
                        "pixels",
                        "interruptDevice",
                        "eventDevice",
                        "sprite"));
        addObjectArraySections("vic.sprite", c128.vic, "sprite", skip());

        addSection(
                "vdc", c128.vdc, skip("display", "pixels", "characterRom", "ramSize", "ramMask"));

        addSection("sid", c128.sid, skip("player", "datasette", "voice"));
        addObjectArraySections("sid.voice", c128.sid, "voice", skip("syncSource", "ringModSource"));

        addSection("cia1", c128.cia1, skip("interruptDevice", "keyboard", "ports"));
        addObjectArraySections(
                "cia1.port", c128.cia1, "ports", skip("inputDevice", "outputDevice"));

        addSection("cia2", c128.cia2, skip("interruptDevice", "ports"));
        addObjectArraySections(
                "cia2.port", c128.cia2, "ports", skip("inputDevice", "outputDevice"));

        addSection("datasette", c128.datasette, skip("tapFile", "cia1", "eventDevice"));
        addSection("keyboard", c128.keyboard, skip("joystick"));
        addSection("joystick", c128.joystick, skip());

        addDrive("drive8", c128.realDrive8);
        addDrive("drive9", c128.realDrive9);
    }

    private void addDrive(String name, C1571 drive) {
        if (drive == null) return;

        addSection(
                name,
                drive,
                skip(
                        "host",
                        "cpu",
                        "memory",
                        "via1",
                        "via2",
                        "cia1571",
                        "disk",
                        "gcrCache",
                        "deviceNumber"));
        addPrivateSection(name + ".cpu", drive, "cpu", processorSkip());
        addPrivateSection(
                name + ".via1",
                drive,
                "via1",
                skip(
                        "interruptDevice",
                        "portAHandler",
                        "portBHandler",
                        "ca2Handler",
                        "cb2Handler"));
        addPrivateSection(
                name + ".via2",
                drive,
                "via2",
                skip(
                        "interruptDevice",
                        "portAHandler",
                        "portBHandler",
                        "ca2Handler",
                        "cb2Handler"));

        Object cia = getPrivateObject(drive, "cia1571");
        addSection(name + ".cia", cia, skip("interruptDevice", "ports"));
        addObjectArraySections(
                name + ".cia.port", cia, "ports", skip("inputDevice", "outputDevice"));

        Object disk = getPrivateObject(drive, "disk");
        addSection(name + ".disk", disk, skip("directory"));
    }

    // ----------------------------------------------------------------
    // Restore
    // ----------------------------------------------------------------
    void restore(C128D c128) throws IOException {
        Map<String, Section> byName = new HashMap<String, Section>();
        for (Section section : sections) byName.put(section.name, section);

        restoreSection(byName, "c128", c128);
        restoreSection(byName, "memory", c128.c128Memory);
        restoreSection(byName, "pla", c128.pla);
        restoreSection(byName, "cpu8502", c128.cpu);
        restoreSection(byName, "z80", c128.z80);

        restoreSection(byName, "vic", c128.vic);
        restoreObjectArraySections(byName, "vic.sprite", c128.vic, "sprite");
        restoreSection(byName, "vdc", c128.vdc);

        restoreSection(byName, "sid", c128.sid);
        restoreObjectArraySections(byName, "sid.voice", c128.sid, "voice");

        restoreSection(byName, "cia1", c128.cia1);
        restoreObjectArraySections(byName, "cia1.port", c128.cia1, "ports");
        restoreSection(byName, "cia2", c128.cia2);
        restoreObjectArraySections(byName, "cia2.port", c128.cia2, "ports");

        restoreSection(byName, "datasette", c128.datasette);
        restoreSection(byName, "keyboard", c128.keyboard);
        restoreSection(byName, "joystick", c128.joystick);

        restoreDrive(byName, "drive8", c128.realDrive8, 0);
        restoreDrive(byName, "drive9", c128.realDrive9, 1);
    }

    private void restoreDrive(Map<String, Section> byName, String name, C1571 drive, int index)
            throws IOException {
        if (drive == null) return;

        restoreDisk(byName.get(name + ".disk"), drive, diskPath(index));

        restoreSection(byName, name, drive);
        restorePrivateSection(byName, name + ".cpu", drive, "cpu");
        restorePrivateSection(byName, name + ".via1", drive, "via1");
        restorePrivateSection(byName, name + ".via2", drive, "via2");
        restorePrivateSection(byName, name + ".cia", drive, "cia1571");

        Object cia = getPrivateObject(drive, "cia1571");
        restoreObjectArraySections(byName, name + ".cia.port", cia, "ports");

        invokePrivate(drive, "clearGcrCache");
        invokePrivate(drive, "loadGcrSector");
    }

    private void restoreDisk(Section diskSection, C1571 drive, String savedPath)
            throws IOException {
        if (diskSection == null) {
            if (drive.getDisk() != null) drive.ejectDisk();
            return;
        }

        byte[] raw = (byte[]) diskSection.valueEndingWith("#data");
        Integer tracks = (Integer) diskSection.valueEndingWith("#numTracks");
        boolean savedIsD71 = raw != null && looksLikeD71(raw, tracks);
        D64DiscImage disk = drive.getDisk();
        boolean wrongGeometry = disk != null && savedIsD71 != (disk instanceof D71DiscImage);
        if (disk == null || wrongGeometry) {
            disk = createDiskFromSection(diskSection, savedPath);
            if (disk != null) {
                drive.insertDisk(disk);
            }
        }
        if (disk != null) {
            restoreSection(singleSectionMap(diskSection), diskSection.name, disk);
            invokePrivate(disk, "readDirectory");
        }
    }

    private D64DiscImage createDiskFromSection(Section diskSection, String savedPath)
            throws IOException {
        File file = findDiskFile(savedPath);
        if (file != null) {
            try {
                if (file.getName().toLowerCase().endsWith(".d71")) {
                    D71DiscImage d71 = new D71DiscImage();
                    FileInputStream in = new FileInputStream(file);
                    try {
                        d71.load(in, file.getPath());
                    } finally {
                        in.close();
                    }
                    return d71;
                }
                D64DiscImage d64 = new D64DiscImage();
                d64.load(file.getPath());
                return d64;
            } catch (Exception ex) {
                throw new IOException("Could not reload disk image " + file, ex);
            }
        }

        byte[] raw = (byte[]) diskSection.valueEndingWith("#data");
        Integer tracks = (Integer) diskSection.valueEndingWith("#numTracks");
        if (raw == null) return null;

        D64DiscImage disk = looksLikeD71(raw, tracks) ? new D71DiscImage() : new D64DiscImage();
        disk.loadFromRawData(
                raw.clone(),
                tracks == null ? 35 : tracks.intValue(),
                savedPath == null ? "save-state.d64" : savedPath);
        return disk;
    }

    private boolean looksLikeD71(byte[] raw, Integer tracks) {
        return (tracks != null && tracks.intValue() > 40)
                || raw.length == D71DiscImage.FILE_SIZE
                || raw.length == D71DiscImage.FILE_SIZE_WITH_ERRORS;
    }

    private File findDiskFile(String path) {
        if (path == null || path.length() == 0) return null;
        File file = new File(path);
        if (file.exists()) return file;

        String name = file.getName();
        String[] candidates = {"system/c128/file/" + name, "jemu/system/c128/file/" + name};
        for (String c : candidates) {
            File f = new File(c);
            if (f.exists()) return f;
        }
        return null;
    }

    private String diskPath(int index) {
        return index >= 0 && index < diskPaths.length ? diskPaths[index] : "";
    }

    private String captureDiskPath(C1571 drive) {
        if (drive == null) return "";
        Object disk = getPrivateObject(drive, "disk");
        Object path = getPrivateObject(disk, "sourceFilename");
        return path instanceof String ? (String) path : "";
    }

    // ----------------------------------------------------------------
    // File I/O
    // ----------------------------------------------------------------
    void saveToFile(String path) throws IOException {
        File file = new File(path);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();

        DataOutputStream out =
                new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file)));
        try {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);

            out.writeInt(diskPaths.length);
            for (String pathValue : diskPaths) {
                out.writeUTF(pathValue == null ? "" : pathValue);
            }

            out.writeInt(sections.size());
            for (Section section : sections) section.write(out);
        } finally {
            out.close();
        }
    }

    static C128SaveState loadFromFile(String path) throws IOException {
        DataInputStream in =
                new DataInputStream(new BufferedInputStream(new FileInputStream(path)));
        try {
            int magic = in.readInt();
            if (magic != MAGIC) throw new IOException("Invalid C128 save-state file");

            int version = in.readInt();
            if (version < 1 || version > VERSION)
                throw new IOException("Unsupported C128 save-state version: " + version);

            C128SaveState state = new C128SaveState();
            int diskPathCount = in.readInt();
            state.diskPaths = new String[diskPathCount];
            for (int i = 0; i < diskPathCount; i++) {
                state.diskPaths[i] = in.readUTF();
            }

            int count = in.readInt();
            for (int i = 0; i < count; i++) state.sections.add(Section.read(in));
            return state;
        } finally {
            in.close();
        }
    }

    // ----------------------------------------------------------------
    // Section helpers
    // ----------------------------------------------------------------
    private void addPrivateSection(
            String name, Object owner, String fieldName, Set<String> skipNames) {
        Object child = getPrivateObject(owner, fieldName);
        if (child != null) addSection(name, child, skipNames);
    }

    private void restorePrivateSection(
            Map<String, Section> byName, String name, Object owner, String fieldName)
            throws IOException {
        Object child = getPrivateObject(owner, fieldName);
        if (child != null) restoreSection(byName, name, child);
    }

    private void addObjectArraySections(
            String prefix, Object owner, String fieldName, Set<String> skipNames) {
        Object array = getPrivateObject(owner, fieldName);
        if (!(array instanceof Object[])) return;
        Object[] objects = (Object[]) array;
        for (int i = 0; i < objects.length; i++) {
            addSection(prefix + "." + i, objects[i], skipNames);
        }
    }

    private void restoreObjectArraySections(
            Map<String, Section> byName, String prefix, Object owner, String fieldName)
            throws IOException {
        Object array = getPrivateObject(owner, fieldName);
        if (!(array instanceof Object[])) return;
        Object[] objects = (Object[]) array;
        for (int i = 0; i < objects.length; i++) {
            restoreSection(byName, prefix + "." + i, objects[i]);
        }
    }

    private void addSection(String name, Object object, Set<String> skipNames) {
        if (object == null) return;
        Section section = new Section(name);
        for (Field field : collectFields(object.getClass(), skipNames)) {
            FieldValue value = captureField(object, field);
            if (value != null) section.values.add(value);
        }
        sections.add(section);
    }

    private void restoreSection(Map<String, Section> byName, String name, Object target)
            throws IOException {
        Section section = byName.get(name);
        if (section == null || target == null) return;

        Map<String, Field> fields = new HashMap<String, Field>();
        for (Field field : collectFields(target.getClass(), skip()))
            fields.put(fieldKey(field), field);

        for (FieldValue value : section.values) {
            Field field = fields.get(value.key);
            if (field != null) restoreField(target, field, value);
        }
    }

    private Map<String, Section> singleSectionMap(Section section) {
        Map<String, Section> map = new HashMap<String, Section>();
        map.put(section.name, section);
        return map;
    }

    private Set<String> processorSkip(String... extra) {
        Set<String> skip =
                skip(
                        "memory",
                        "inputDevice",
                        "outputDevice",
                        "cycleDevice",
                        "interruptDevice",
                        "breakPoints",
                        "stopped");
        for (String name : extra) skip.add(name);
        return skip;
    }

    // ----------------------------------------------------------------
    // Field capture / restore
    // ----------------------------------------------------------------
    private FieldValue captureField(Object object, Field field) {
        try {
            field.setAccessible(true);
            Class<?> type = field.getType();
            String key = fieldKey(field);
            if (type == Integer.TYPE) return new FieldValue(key, T_INT, field.getInt(object));
            if (type == Long.TYPE) return new FieldValue(key, T_LONG, field.getLong(object));
            if (type == Boolean.TYPE)
                return new FieldValue(key, T_BOOLEAN, field.getBoolean(object));
            if (type == Double.TYPE) return new FieldValue(key, T_DOUBLE, field.getDouble(object));
            if (type == Float.TYPE) return new FieldValue(key, T_FLOAT, field.getFloat(object));
            if (type == String.class) return new FieldValue(key, T_STRING, field.get(object));
            if (type == byte[].class)
                return new FieldValue(
                        key, T_BYTE_ARRAY, cloneByteArray((byte[]) field.get(object)));
            if (type == int[].class)
                return new FieldValue(key, T_INT_ARRAY, cloneIntArray((int[]) field.get(object)));
            if (type == boolean[].class)
                return new FieldValue(
                        key, T_BOOLEAN_ARRAY, cloneBooleanArray((boolean[]) field.get(object)));
            if (type == byte[][].class)
                return new FieldValue(key, T_BYTE_2D, clone2D((byte[][]) field.get(object)));
            if (type == int[][].class)
                return new FieldValue(key, T_INT_2D, clone2D((int[][]) field.get(object)));
            if (type == boolean[][].class)
                return new FieldValue(key, T_BOOLEAN_2D, clone2D((boolean[][]) field.get(object)));
        } catch (Exception ignored) {
        }
        return null;
    }

    private void restoreField(Object target, Field field, FieldValue value) throws IOException {
        try {
            field.setAccessible(true);
            Class<?> type = field.getType();
            if (type == Integer.TYPE && value.tag == T_INT)
                field.setInt(target, ((Integer) value.value));
            else if (type == Long.TYPE && value.tag == T_LONG)
                field.setLong(target, ((Long) value.value));
            else if (type == Boolean.TYPE && value.tag == T_BOOLEAN)
                field.setBoolean(target, ((Boolean) value.value));
            else if (type == Double.TYPE && value.tag == T_DOUBLE)
                field.setDouble(target, ((Double) value.value));
            else if (type == Float.TYPE && value.tag == T_FLOAT)
                field.setFloat(target, ((Float) value.value));
            else if (type == String.class && value.tag == T_STRING) field.set(target, value.value);
            else if (type == byte[].class && value.tag == T_BYTE_ARRAY)
                restoreByteArray(field, target, (byte[]) value.value);
            else if (type == int[].class && value.tag == T_INT_ARRAY)
                restoreIntArray(field, target, (int[]) value.value);
            else if (type == boolean[].class && value.tag == T_BOOLEAN_ARRAY)
                restoreBooleanArray(field, target, (boolean[]) value.value);
            else if (type == byte[][].class && value.tag == T_BYTE_2D)
                restoreByte2D(field, target, (byte[][]) value.value);
            else if (type == int[][].class && value.tag == T_INT_2D)
                restoreInt2D(field, target, (int[][]) value.value);
            else if (type == boolean[][].class && value.tag == T_BOOLEAN_2D)
                restoreBoolean2D(field, target, (boolean[][]) value.value);
        } catch (Exception ex) {
            throw new IOException("Could not restore field " + field.getName(), ex);
        }
    }

    // ----------------------------------------------------------------
    // Reflection utilities
    // ----------------------------------------------------------------
    private static List<Field> collectFields(Class<?> type, Set<String> skipNames) {
        List<Field> fields = new ArrayList<Field>();
        Class<?> current = type;
        while (current != null && current != Object.class) {
            for (Field field : current.getDeclaredFields()) {
                int mods = field.getModifiers();
                Class<?> fieldType = field.getType();
                boolean finalPrimitive = Modifier.isFinal(mods) && !fieldType.isArray();
                if (!Modifier.isStatic(mods)
                        && !finalPrimitive
                        && !skipNames.contains(field.getName())
                        && isSupported(fieldType)) {
                    fields.add(field);
                }
            }
            current = current.getSuperclass();
        }
        Collections.sort(
                fields,
                new Comparator<Field>() {
                    public int compare(Field a, Field b) {
                        return fieldKey(a).compareTo(fieldKey(b));
                    }
                });
        return fields;
    }

    private static boolean isSupported(Class<?> type) {
        return type == Integer.TYPE
                || type == Long.TYPE
                || type == Boolean.TYPE
                || type == Double.TYPE
                || type == Float.TYPE
                || type == String.class
                || type == byte[].class
                || type == int[].class
                || type == boolean[].class
                || type == byte[][].class
                || type == int[][].class
                || type == boolean[][].class;
    }

    private static Object getPrivateObject(Object owner, String fieldName) {
        if (owner == null) return null;
        try {
            Field field = findField(owner.getClass(), fieldName);
            if (field == null) return null;
            field.setAccessible(true);
            return field.get(owner);
        } catch (Exception ex) {
            return null;
        }
    }

    private static void invokePrivate(Object target, String methodName) {
        if (target == null) return;
        try {
            Method method = findMethod(target.getClass(), methodName);
            if (method != null) {
                method.setAccessible(true);
                method.invoke(target);
            }
        } catch (Exception ignored) {
        }
    }

    private static Field findField(Class<?> type, String name) {
        Class<?> current = type;
        while (current != null && current != Object.class) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ex) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    private static Method findMethod(Class<?> type, String name) {
        Class<?> current = type;
        while (current != null && current != Object.class) {
            try {
                return current.getDeclaredMethod(name);
            } catch (NoSuchMethodException ex) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    private static String fieldKey(Field field) {
        return field.getDeclaringClass().getName() + "#" + field.getName();
    }

    private static Set<String> skip(String... names) {
        Set<String> set = new HashSet<String>();
        for (String name : names) set.add(name);
        return set;
    }

    // ----------------------------------------------------------------
    // Array clone helpers
    // ----------------------------------------------------------------
    private static byte[] cloneByteArray(byte[] data) {
        return data == null ? null : data.clone();
    }

    private static int[] cloneIntArray(int[] data) {
        return data == null ? null : data.clone();
    }

    private static boolean[] cloneBooleanArray(boolean[] data) {
        return data == null ? null : data.clone();
    }

    private static byte[][] clone2D(byte[][] data) {
        if (data == null) return null;
        byte[][] copy = new byte[data.length][];
        for (int i = 0; i < data.length; i++) copy[i] = cloneByteArray(data[i]);
        return copy;
    }

    private static int[][] clone2D(int[][] data) {
        if (data == null) return null;
        int[][] copy = new int[data.length][];
        for (int i = 0; i < data.length; i++) copy[i] = cloneIntArray(data[i]);
        return copy;
    }

    private static boolean[][] clone2D(boolean[][] data) {
        if (data == null) return null;
        boolean[][] copy = new boolean[data.length][];
        for (int i = 0; i < data.length; i++) copy[i] = cloneBooleanArray(data[i]);
        return copy;
    }

    // ----------------------------------------------------------------
    // Array restore helpers
    // ----------------------------------------------------------------
    private static void restoreByteArray(Field field, Object target, byte[] saved)
            throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(field.getModifiers())) field.set(target, null);
            return;
        }
        byte[] current = (byte[]) field.get(target);
        if (current != null && current.length == saved.length)
            System.arraycopy(saved, 0, current, 0, saved.length);
        else if (!Modifier.isFinal(field.getModifiers())) field.set(target, saved.clone());
        else if (current != null)
            System.arraycopy(saved, 0, current, 0, Math.min(saved.length, current.length));
    }

    private static void restoreIntArray(Field field, Object target, int[] saved) throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(field.getModifiers())) field.set(target, null);
            return;
        }
        int[] current = (int[]) field.get(target);
        if (current != null && current.length == saved.length)
            System.arraycopy(saved, 0, current, 0, saved.length);
        else if (!Modifier.isFinal(field.getModifiers())) field.set(target, saved.clone());
        else if (current != null)
            System.arraycopy(saved, 0, current, 0, Math.min(saved.length, current.length));
    }

    private static void restoreBooleanArray(Field field, Object target, boolean[] saved)
            throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(field.getModifiers())) field.set(target, null);
            return;
        }
        boolean[] current = (boolean[]) field.get(target);
        if (current != null && current.length == saved.length)
            System.arraycopy(saved, 0, current, 0, saved.length);
        else if (!Modifier.isFinal(field.getModifiers())) field.set(target, saved.clone());
        else if (current != null)
            System.arraycopy(saved, 0, current, 0, Math.min(saved.length, current.length));
    }

    private static void restoreByte2D(Field field, Object target, byte[][] saved) throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(field.getModifiers())) field.set(target, null);
            return;
        }
        byte[][] current = (byte[][]) field.get(target);
        if (sameOuter(current, saved)) {
            for (int i = 0; i < saved.length; i++) restoreRow(current, i, saved[i]);
        } else if (!Modifier.isFinal(field.getModifiers())) {
            field.set(target, clone2D(saved));
        }
    }

    private static void restoreInt2D(Field field, Object target, int[][] saved) throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(field.getModifiers())) field.set(target, null);
            return;
        }
        int[][] current = (int[][]) field.get(target);
        if (sameOuter(current, saved)) {
            for (int i = 0; i < saved.length; i++) restoreRow(current, i, saved[i]);
        } else if (!Modifier.isFinal(field.getModifiers())) {
            field.set(target, clone2D(saved));
        }
    }

    private static void restoreBoolean2D(Field field, Object target, boolean[][] saved)
            throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(field.getModifiers())) field.set(target, null);
            return;
        }
        boolean[][] current = (boolean[][]) field.get(target);
        if (sameOuter(current, saved)) {
            for (int i = 0; i < saved.length; i++) restoreRow(current, i, saved[i]);
        } else if (!Modifier.isFinal(field.getModifiers())) {
            field.set(target, clone2D(saved));
        }
    }

    private static boolean sameOuter(Object[] a, Object[] b) {
        return a != null && b != null && a.length == b.length;
    }

    private static void restoreRow(byte[][] current, int index, byte[] saved) {
        if (current[index] != null && saved != null && current[index].length == saved.length) {
            System.arraycopy(saved, 0, current[index], 0, saved.length);
        } else {
            current[index] = cloneByteArray(saved);
        }
    }

    private static void restoreRow(int[][] current, int index, int[] saved) {
        if (current[index] != null && saved != null && current[index].length == saved.length) {
            System.arraycopy(saved, 0, current[index], 0, saved.length);
        } else {
            current[index] = cloneIntArray(saved);
        }
    }

    private static void restoreRow(boolean[][] current, int index, boolean[] saved) {
        if (current[index] != null && saved != null && current[index].length == saved.length) {
            System.arraycopy(saved, 0, current[index], 0, saved.length);
        } else {
            current[index] = cloneBooleanArray(saved);
        }
    }

    // ================================================================
    // Section / FieldValue serialisation
    // ================================================================
    private static final class Section {
        final String name;
        final List<FieldValue> values = new ArrayList<FieldValue>();

        Section(String name) {
            this.name = name;
        }

        void write(DataOutputStream out) throws IOException {
            out.writeUTF(name);
            out.writeInt(values.size());
            for (FieldValue value : values) value.write(out);
        }

        Object valueEndingWith(String suffix) {
            for (FieldValue value : values) {
                if (value.key.endsWith(suffix)) return value.value;
            }
            return null;
        }

        static Section read(DataInputStream in) throws IOException {
            Section section = new Section(in.readUTF());
            int count = in.readInt();
            for (int i = 0; i < count; i++) section.values.add(FieldValue.read(in));
            return section;
        }
    }

    private static final class FieldValue {
        final String key;
        final byte tag;
        final Object value;

        FieldValue(String key, byte tag, Object value) {
            this.key = key;
            this.tag = tag;
            this.value = value;
        }

        void write(DataOutputStream out) throws IOException {
            out.writeUTF(key);
            out.writeByte(tag);
            switch (tag) {
                case T_INT:
                    out.writeInt((Integer) value);
                    break;
                case T_LONG:
                    out.writeLong((Long) value);
                    break;
                case T_BOOLEAN:
                    out.writeBoolean((Boolean) value);
                    break;
                case T_STRING:
                    writeNullableString(out, (String) value);
                    break;
                case T_BYTE_ARRAY:
                    writeByteArray(out, (byte[]) value);
                    break;
                case T_INT_ARRAY:
                    writeIntArray(out, (int[]) value);
                    break;
                case T_BOOLEAN_ARRAY:
                    writeBoolArray(out, (boolean[]) value);
                    break;
                case T_BYTE_2D:
                    writeByte2D(out, (byte[][]) value);
                    break;
                case T_INT_2D:
                    writeInt2D(out, (int[][]) value);
                    break;
                case T_BOOLEAN_2D:
                    writeBool2D(out, (boolean[][]) value);
                    break;
                case T_DOUBLE:
                    out.writeDouble((Double) value);
                    break;
                case T_FLOAT:
                    out.writeFloat((Float) value);
                    break;
                default:
                    throw new IOException("Unknown tag: " + tag);
            }
        }

        static FieldValue read(DataInputStream in) throws IOException {
            String key = in.readUTF();
            byte tag = in.readByte();
            Object value;
            switch (tag) {
                case T_INT:
                    value = in.readInt();
                    break;
                case T_LONG:
                    value = in.readLong();
                    break;
                case T_BOOLEAN:
                    value = in.readBoolean();
                    break;
                case T_STRING:
                    value = readNullableString(in);
                    break;
                case T_BYTE_ARRAY:
                    value = readByteArray(in);
                    break;
                case T_INT_ARRAY:
                    value = readIntArray(in);
                    break;
                case T_BOOLEAN_ARRAY:
                    value = readBoolArray(in);
                    break;
                case T_BYTE_2D:
                    value = readByte2D(in);
                    break;
                case T_INT_2D:
                    value = readInt2D(in);
                    break;
                case T_BOOLEAN_2D:
                    value = readBool2D(in);
                    break;
                case T_DOUBLE:
                    value = in.readDouble();
                    break;
                case T_FLOAT:
                    value = in.readFloat();
                    break;
                default:
                    throw new IOException("Unknown tag: " + tag);
            }
            return new FieldValue(key, tag, value);
        }
    }

    // ----------------------------------------------------------------
    // Primitive I/O helpers
    // ----------------------------------------------------------------
    private static void writeNullableString(DataOutputStream out, String value) throws IOException {
        out.writeBoolean(value != null);
        if (value != null) out.writeUTF(value);
    }

    private static String readNullableString(DataInputStream in) throws IOException {
        return in.readBoolean() ? in.readUTF() : null;
    }

    private static void writeByteArray(DataOutputStream out, byte[] data) throws IOException {
        if (data == null) {
            out.writeInt(-1);
            return;
        }
        out.writeInt(data.length);
        out.write(data);
    }

    private static byte[] readByteArray(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0) return null;
        byte[] data = new byte[length];
        in.readFully(data);
        return data;
    }

    private static void writeIntArray(DataOutputStream out, int[] data) throws IOException {
        if (data == null) {
            out.writeInt(-1);
            return;
        }
        out.writeInt(data.length);
        for (int value : data) out.writeInt(value);
    }

    private static int[] readIntArray(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0) return null;
        int[] data = new int[length];
        for (int i = 0; i < length; i++) data[i] = in.readInt();
        return data;
    }

    private static void writeBoolArray(DataOutputStream out, boolean[] data) throws IOException {
        if (data == null) {
            out.writeInt(-1);
            return;
        }
        out.writeInt(data.length);
        for (boolean value : data) out.writeBoolean(value);
    }

    private static boolean[] readBoolArray(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0) return null;
        boolean[] data = new boolean[length];
        for (int i = 0; i < length; i++) data[i] = in.readBoolean();
        return data;
    }

    private static void writeByte2D(DataOutputStream out, byte[][] data) throws IOException {
        if (data == null) {
            out.writeInt(-1);
            return;
        }
        out.writeInt(data.length);
        for (byte[] row : data) writeByteArray(out, row);
    }

    private static byte[][] readByte2D(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0) return null;
        byte[][] data = new byte[length][];
        for (int i = 0; i < length; i++) data[i] = readByteArray(in);
        return data;
    }

    private static void writeInt2D(DataOutputStream out, int[][] data) throws IOException {
        if (data == null) {
            out.writeInt(-1);
            return;
        }
        out.writeInt(data.length);
        for (int[] row : data) writeIntArray(out, row);
    }

    private static int[][] readInt2D(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0) return null;
        int[][] data = new int[length][];
        for (int i = 0; i < length; i++) data[i] = readIntArray(in);
        return data;
    }

    private static void writeBool2D(DataOutputStream out, boolean[][] data) throws IOException {
        if (data == null) {
            out.writeInt(-1);
            return;
        }
        out.writeInt(data.length);
        for (boolean[] row : data) writeBoolArray(out, row);
    }

    private static boolean[][] readBool2D(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0) return null;
        boolean[][] data = new boolean[length][];
        for (int i = 0; i < length; i++) data[i] = readBoolArray(in);
        return data;
    }
}
