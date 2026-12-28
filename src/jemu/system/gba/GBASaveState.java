/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Reflection-backed GBA save state.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gba;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reflection-backed GBA save state.
 *
 * <p>The GBA classes are deliberately plain emulator components rather than serializable data
 * models. This snapshotter stores only primitive state and primitive arrays, while skipping wiring
 * references such as Memory, Display, SoundPlayer and parent Computer links.
 */
public class GBASaveState {

    private static final int MAGIC = 0x47424153; // GBAS
    private static final int VERSION = 1;

    private static final byte T_INT = 1;
    private static final byte T_LONG = 2;
    private static final byte T_BOOLEAN = 3;
    private static final byte T_STRING = 4;
    private static final byte T_ENUM = 5;
    private static final byte T_BYTE_ARRAY = 6;
    private static final byte T_INT_ARRAY = 7;
    private static final byte T_BOOLEAN_ARRAY = 8;
    private static final byte T_BYTE_2D = 9;
    private static final byte T_INT_2D = 10;

    private final List<Section> sections = new ArrayList<Section>();

    public void capture(GBA gba) {
        sections.clear();
        addSection("gba", gba, skip("debugLog", "debugLogFile", "romData", "biosData"));
        addSection("cpu", gba.getProcessor(), skip("memory", "gbaMemory"));
        GBAMemory memory = (GBAMemory) gba.getMemory();
        addSection(
                "memory",
                memory,
                skip(
                        "bios", "rom", "cpu", "ppu", "apu", "timer", "joypad", "dma", "gba", "io",
                        "backup"));
        addSection("io", memory.getIO(), skip("memory"));
        addSection("backup", memory.getBackup(), skip());
        addSection("timer", gba.getTimer(), skip("memory"));
        addSection("dma", gba.getDMA(), skip("memory", "cpu"));
        addSection("joypad", gba.getJoypad(), skip("memory"));
        addSection("ppu", gba.getPPU(), skip("computer", "memory", "display"));
        addSection("apu", gba.getAPU(), skip("player", "ch1", "ch2", "ch3", "ch4"));
        addPrivateSection("apu.ch1", gba.getAPU(), "ch1");
        addPrivateSection("apu.ch2", gba.getAPU(), "ch2");
        addPrivateSection("apu.ch3", gba.getAPU(), "ch3");
        addPrivateSection("apu.ch4", gba.getAPU(), "ch4");
    }

    public void restore(GBA gba) throws IOException {
        Map<String, Section> byName = new HashMap<String, Section>();
        for (Section s : sections) {
            byName.put(s.name, s);
        }
        restoreSection(byName, "gba", gba);
        restoreSection(byName, "cpu", gba.getProcessor());
        GBAMemory memory = (GBAMemory) gba.getMemory();
        restoreSection(byName, "memory", memory);
        restoreSection(byName, "io", memory.getIO());
        restoreSection(byName, "backup", memory.getBackup());
        restoreSection(byName, "timer", gba.getTimer());
        restoreSection(byName, "dma", gba.getDMA());
        restoreSection(byName, "joypad", gba.getJoypad());
        restoreSection(byName, "ppu", gba.getPPU());
        restoreSection(byName, "apu", gba.getAPU());
        restorePrivateSection(byName, "apu.ch1", gba.getAPU(), "ch1");
        restorePrivateSection(byName, "apu.ch2", gba.getAPU(), "ch2");
        restorePrivateSection(byName, "apu.ch3", gba.getAPU(), "ch3");
        restorePrivateSection(byName, "apu.ch4", gba.getAPU(), "ch4");
    }

    public void saveToFile(String path) throws IOException {
        File file = new File(path);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        DataOutputStream out =
                new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file)));
        try {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(sections.size());
            for (Section section : sections) {
                section.write(out);
            }
        } finally {
            out.close();
        }
    }

    public static GBASaveState loadFromFile(String path) throws IOException {
        DataInputStream in =
                new DataInputStream(new BufferedInputStream(new FileInputStream(path)));
        try {
            int magic = in.readInt();
            if (magic != MAGIC) {
                throw new IOException("Invalid GBA save-state file");
            }
            int version = in.readInt();
            if (version != VERSION) {
                throw new IOException("Unsupported GBA save-state version: " + version);
            }
            GBASaveState state = new GBASaveState();
            int sectionCount = in.readInt();
            for (int i = 0; i < sectionCount; i++) {
                state.sections.add(Section.read(in));
            }
            return state;
        } finally {
            in.close();
        }
    }

    private void addPrivateSection(String name, Object owner, String fieldName) {
        Object child = getPrivateObject(owner, fieldName);
        if (child != null) {
            addSection(name, child, skip());
        }
    }

    private void restorePrivateSection(
            Map<String, Section> byName, String sectionName, Object owner, String fieldName)
            throws IOException {
        Object child = getPrivateObject(owner, fieldName);
        if (child != null) {
            restoreSection(byName, sectionName, child);
        }
    }

    private Object getPrivateObject(Object owner, String fieldName) {
        try {
            Field field = findField(owner.getClass(), fieldName);
            if (field == null) {
                return null;
            }
            field.setAccessible(true);
            return field.get(owner);
        } catch (Exception ex) {
            return null;
        }
    }

    private void addSection(String name, Object object, Set<String> skipNames) {
        if (object == null) {
            return;
        }
        Section section = new Section(name, object.getClass().getName());
        List<Field> fields = collectFields(object.getClass(), skipNames);
        for (Field field : fields) {
            FieldValue value = captureField(object, field);
            if (value != null) {
                section.values.add(value);
            }
        }
        sections.add(section);
    }

    private void restoreSection(Map<String, Section> byName, String name, Object target)
            throws IOException {
        Section section = byName.get(name);
        if (section == null || target == null) {
            return;
        }
        Map<String, Field> fields = new HashMap<String, Field>();
        for (Field field : collectFields(target.getClass(), skip())) {
            fields.put(fieldKey(field), field);
        }
        for (FieldValue value : section.values) {
            Field field = fields.get(value.key);
            if (field != null) {
                restoreField(target, field, value);
            }
        }
    }

    private FieldValue captureField(Object object, Field field) {
        try {
            field.setAccessible(true);
            Class<?> type = field.getType();
            String key = fieldKey(field);
            if (type == Integer.TYPE) {
                return new FieldValue(key, T_INT, Integer.valueOf(field.getInt(object)));
            }
            if (type == Long.TYPE) {
                return new FieldValue(key, T_LONG, Long.valueOf(field.getLong(object)));
            }
            if (type == Boolean.TYPE) {
                return new FieldValue(key, T_BOOLEAN, Boolean.valueOf(field.getBoolean(object)));
            }
            if (type == String.class) {
                return new FieldValue(key, T_STRING, field.get(object));
            }
            if (type.isEnum()) {
                Object enumValue = field.get(object);
                return new FieldValue(
                        key, T_ENUM, enumValue == null ? null : ((Enum<?>) enumValue).name());
            }
            if (type == byte[].class) {
                byte[] data = (byte[]) field.get(object);
                return new FieldValue(key, T_BYTE_ARRAY, data == null ? null : data.clone());
            }
            if (type == int[].class) {
                int[] data = (int[]) field.get(object);
                return new FieldValue(key, T_INT_ARRAY, data == null ? null : data.clone());
            }
            if (type == boolean[].class) {
                boolean[] data = (boolean[]) field.get(object);
                return new FieldValue(key, T_BOOLEAN_ARRAY, data == null ? null : data.clone());
            }
            if (type == byte[][].class) {
                return new FieldValue(key, T_BYTE_2D, clone2D((byte[][]) field.get(object)));
            }
            if (type == int[][].class) {
                return new FieldValue(key, T_INT_2D, clone2D((int[][]) field.get(object)));
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void restoreField(Object target, Field field, FieldValue value) throws IOException {
        try {
            field.setAccessible(true);
            Class<?> type = field.getType();
            if (type == Integer.TYPE && value.tag == T_INT) {
                field.setInt(target, ((Integer) value.value).intValue());
            } else if (type == Long.TYPE && value.tag == T_LONG) {
                field.setLong(target, ((Long) value.value).longValue());
            } else if (type == Boolean.TYPE && value.tag == T_BOOLEAN) {
                field.setBoolean(target, ((Boolean) value.value).booleanValue());
            } else if (type == String.class && value.tag == T_STRING) {
                field.set(target, value.value);
            } else if (type.isEnum() && value.tag == T_ENUM) {
                String enumName = (String) value.value;
                if (enumName != null) {
                    field.set(target, Enum.valueOf((Class<? extends Enum>) type, enumName));
                }
            } else if (type == byte[].class && value.tag == T_BYTE_ARRAY) {
                restoreByteArray(field, target, (byte[]) value.value);
            } else if (type == int[].class && value.tag == T_INT_ARRAY) {
                restoreIntArray(field, target, (int[]) value.value);
            } else if (type == boolean[].class && value.tag == T_BOOLEAN_ARRAY) {
                restoreBooleanArray(field, target, (boolean[]) value.value);
            } else if (type == byte[][].class && value.tag == T_BYTE_2D) {
                restoreByte2D(field, target, (byte[][]) value.value);
            } else if (type == int[][].class && value.tag == T_INT_2D) {
                restoreInt2D(field, target, (int[][]) value.value);
            }
        } catch (Exception ex) {
            throw new IOException("Could not restore field " + field.getName(), ex);
        }
    }

    private static void restoreByteArray(Field field, Object target, byte[] saved)
            throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(field.getModifiers())) field.set(target, null);
            return;
        }
        byte[] current = (byte[]) field.get(target);
        if (current != null) {
            System.arraycopy(saved, 0, current, 0, Math.min(saved.length, current.length));
        } else if (!Modifier.isFinal(field.getModifiers())) {
            field.set(target, saved.clone());
        }
    }

    private static void restoreIntArray(Field field, Object target, int[] saved) throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(field.getModifiers())) field.set(target, null);
            return;
        }
        int[] current = (int[]) field.get(target);
        if (current != null) {
            System.arraycopy(saved, 0, current, 0, Math.min(saved.length, current.length));
        } else if (!Modifier.isFinal(field.getModifiers())) {
            field.set(target, saved.clone());
        }
    }

    private static void restoreBooleanArray(Field field, Object target, boolean[] saved)
            throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(field.getModifiers())) field.set(target, null);
            return;
        }
        boolean[] current = (boolean[]) field.get(target);
        if (current != null) {
            System.arraycopy(saved, 0, current, 0, Math.min(saved.length, current.length));
        } else if (!Modifier.isFinal(field.getModifiers())) {
            field.set(target, saved.clone());
        }
    }

    private static void restoreByte2D(Field field, Object target, byte[][] saved) throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(field.getModifiers())) field.set(target, null);
            return;
        }
        byte[][] current = (byte[][]) field.get(target);
        if (current != null) {
            for (int i = 0; i < Math.min(saved.length, current.length); i++) {
                if (saved[i] != null && current[i] != null) {
                    System.arraycopy(
                            saved[i],
                            0,
                            current[i],
                            0,
                            Math.min(saved[i].length, current[i].length));
                }
            }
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
        if (current != null) {
            for (int i = 0; i < Math.min(saved.length, current.length); i++) {
                if (saved[i] != null && current[i] != null) {
                    System.arraycopy(
                            saved[i],
                            0,
                            current[i],
                            0,
                            Math.min(saved[i].length, current[i].length));
                }
            }
        } else if (!Modifier.isFinal(field.getModifiers())) {
            field.set(target, clone2D(saved));
        }
    }

    private static List<Field> collectFields(Class<?> type, Set<String> skipNames) {
        List<Field> fields = new ArrayList<Field>();
        Class<?> current = type;
        while (current != null && current != Object.class) {
            Field[] declared = current.getDeclaredFields();
            for (int i = 0; i < declared.length; i++) {
                Field field = declared[i];
                int mods = field.getModifiers();
                if (Modifier.isStatic(mods) || skipNames.contains(field.getName())) {
                    continue;
                }
                if (isSupported(field.getType())) {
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
                || type == String.class
                || type.isEnum()
                || type == byte[].class
                || type == int[].class
                || type == boolean[].class
                || type == byte[][].class
                || type == int[][].class;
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

    private static String fieldKey(Field field) {
        return field.getDeclaringClass().getName() + "#" + field.getName();
    }

    private static Set<String> skip(String... names) {
        Set<String> set = new HashSet<String>();
        for (int i = 0; i < names.length; i++) {
            set.add(names[i]);
        }
        return set;
    }

    private static byte[][] clone2D(byte[][] data) {
        if (data == null) return null;
        byte[][] copy = new byte[data.length][];
        for (int i = 0; i < data.length; i++) {
            copy[i] = data[i] == null ? null : data[i].clone();
        }
        return copy;
    }

    private static int[][] clone2D(int[][] data) {
        if (data == null) return null;
        int[][] copy = new int[data.length][];
        for (int i = 0; i < data.length; i++) {
            copy[i] = data[i] == null ? null : data[i].clone();
        }
        return copy;
    }

    private static class Section {
        final String name;
        final String className;
        final List<FieldValue> values = new ArrayList<FieldValue>();

        Section(String name, String className) {
            this.name = name;
            this.className = className;
        }

        void write(DataOutputStream out) throws IOException {
            out.writeUTF(name);
            out.writeUTF(className);
            out.writeInt(values.size());
            for (FieldValue value : values) {
                value.write(out);
            }
        }

        static Section read(DataInputStream in) throws IOException {
            Section section = new Section(in.readUTF(), in.readUTF());
            int count = in.readInt();
            for (int i = 0; i < count; i++) {
                section.values.add(FieldValue.read(in));
            }
            return section;
        }
    }

    private static class FieldValue {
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
                    out.writeInt(((Integer) value).intValue());
                    break;
                case T_LONG:
                    out.writeLong(((Long) value).longValue());
                    break;
                case T_BOOLEAN:
                    out.writeBoolean(((Boolean) value).booleanValue());
                    break;
                case T_STRING:
                case T_ENUM:
                    writeNullableString(out, (String) value);
                    break;
                case T_BYTE_ARRAY:
                    writeByteArray(out, (byte[]) value);
                    break;
                case T_INT_ARRAY:
                    writeIntArray(out, (int[]) value);
                    break;
                case T_BOOLEAN_ARRAY:
                    writeBooleanArray(out, (boolean[]) value);
                    break;
                case T_BYTE_2D:
                    writeByte2D(out, (byte[][]) value);
                    break;
                case T_INT_2D:
                    writeInt2D(out, (int[][]) value);
                    break;
                default:
                    throw new IOException("Unsupported save-state tag " + tag);
            }
        }

        static FieldValue read(DataInputStream in) throws IOException {
            String key = in.readUTF();
            byte tag = in.readByte();
            Object value;
            switch (tag) {
                case T_INT:
                    value = Integer.valueOf(in.readInt());
                    break;
                case T_LONG:
                    value = Long.valueOf(in.readLong());
                    break;
                case T_BOOLEAN:
                    value = Boolean.valueOf(in.readBoolean());
                    break;
                case T_STRING:
                case T_ENUM:
                    value = readNullableString(in);
                    break;
                case T_BYTE_ARRAY:
                    value = readByteArray(in);
                    break;
                case T_INT_ARRAY:
                    value = readIntArray(in);
                    break;
                case T_BOOLEAN_ARRAY:
                    value = readBooleanArray(in);
                    break;
                case T_BYTE_2D:
                    value = readByte2D(in);
                    break;
                case T_INT_2D:
                    value = readInt2D(in);
                    break;
                default:
                    throw new IOException("Unsupported save-state tag " + tag);
            }
            return new FieldValue(key, tag, value);
        }
    }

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
        for (int i = 0; i < data.length; i++) out.writeInt(data[i]);
    }

    private static int[] readIntArray(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0) return null;
        int[] data = new int[length];
        for (int i = 0; i < length; i++) data[i] = in.readInt();
        return data;
    }

    private static void writeBooleanArray(DataOutputStream out, boolean[] data) throws IOException {
        if (data == null) {
            out.writeInt(-1);
            return;
        }
        out.writeInt(data.length);
        for (int i = 0; i < data.length; i++) out.writeBoolean(data[i]);
    }

    private static boolean[] readBooleanArray(DataInputStream in) throws IOException {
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
        for (int i = 0; i < data.length; i++) writeByteArray(out, data[i]);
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
        for (int i = 0; i < data.length; i++) writeIntArray(out, data[i]);
    }

    private static int[][] readInt2D(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0) return null;
        int[][] data = new int[length][];
        for (int i = 0; i < length; i++) data[i] = readIntArray(in);
        return data;
    }
}
