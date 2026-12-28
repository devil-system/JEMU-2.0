/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Reflection-backed PC486 save state.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import jemu.core.device.storage.floppy.Drive;

/**
 * Reflection-backed PC486 save state.
 *
 * <p>The PC has many interacting devices, so this intentionally snapshots the common primitive
 * runtime state instead of hand-picking a few visible fields. Host resources such as open image
 * files, Swing display objects and sound players are skipped and reconnected through the normal
 * PC486 object graph.
 */
final class PC486SaveState {

    private static final int MAGIC = 0x50345354; // 'P4ST'
    private static final int VERSION = 1;

    private final List<Section> sections = new ArrayList<Section>();
    private final Media media = new Media();

    void capture(PC486 pc) {
        invoke(get(pc, "soundBlaster"), "synchronizeAudio", new Class[] {}, new Object[] {});
        sections.clear();
        media.capture(pc);
        Section model = new Section("cpuFamily");
        model.values.add(new FieldValue("family", Integer.valueOf(pc.is386Model() ? 3 : 4)));
        sections.add(model);

        addSection(
                "pc486",
                pc,
                skip(
                        "applet",
                        "thread",
                        "display",
                        "timer",
                        "files",
                        "devices",
                        "listeners",
                        "cpu",
                        "vga",
                        "pic",
                        "pit",
                        "cmos",
                        "keyboard",
                        "mouse",
                        "pci",
                        "dma",
                        "floppy",
                        "primaryIde",
                        "secondaryIde",
                        "soundBlaster",
                        "memory",
                        "floppyDriveA",
                        "floppyDriveB",
                        "primaryIdeMasterDrive",
                        "primaryIdeSlaveDrive",
                        "secondaryIdeMasterDrive",
                        "secondaryIdeSlaveDrive",
                        "cdromDrive",
                        "storageDrives",
                        "initialNvram",
                        "disassembler",
                        "running",
                        "stopped",
                        "action",
                        "mode",
                        "runTo"));

        addSection(
                "cpu",
                get(pc, "cpu"),
                skip(
                        "memoryDevice",
                        "cycleDevice",
                        "interruptDevice",
                        "inputDevice",
                        "outputDevice",
                        "deviceTicker",
                        "mouse",
                        "tlbVirtual",
                        "tlbPhysical",
                        "tlbValid",
                        "tlbWritable",
                        "tlbUser",
                        "experimentalEnabled",
                        "blockDecoderEnabled",
                        "lazySnapshotActive",
                        "stepSnapshotValid"));
        if (get(pc, "cpu") instanceof PC486TimedCPU) {
            addSection("cpuCacheTiming", ((PC486TimedCPU) get(pc, "cpu")).cacheTiming(), skip());
        }

        addSection(
                "memory",
                get(pc, "memory"),
                skip(
                        "bios",
                        "videoBios",
                        "vga",
                        "pic",
                        "pit",
                        "cmos",
                        "keyboard",
                        "mouse",
                        "pci",
                        "dma",
                        "floppy",
                        "primaryIde",
                        "secondaryIde",
                        "soundBlaster",
                        "cpu"));

        addSection("vga", get(pc, "vga"), skip("display", "planes", "highColorFrame"));
        addSection("ega", get(get(pc, "vga"), "ega"), skip("rom"));
        addSection("cga", get(get(pc, "vga"), "cga"), skip("font"));
        addSection("s3Engine", get(get(pc, "vga"), "engine"), skip("vram"));
        addSection("pic", get(pc, "pic"), skip("cpu"));
        addSection("parallel", get(get(pc, "memory"), "parallel"), skip("pic"));
        addSection("pit", get(pc, "pit"), skip("pic", "port61IoWaitEnabled"));
        addSection("cmos", get(pc, "cmos"), skip());
        addSection("keyboard", get(pc, "keyboard"), skip("pic", "cpu", "memory", "mouse"));
        addSection(
                "mouse",
                get(pc, "mouse"),
                skip("pic", "controller", "cpu", "display", "robot", "invisibleCursor"));
        addSection("pci", get(pc, "pci"), skip());
        addSection("dma", get(pc, "dma"), skip("memory"));
        addSection("floppy", get(pc, "floppy"), skip("pic", "dma", "activityDrives"));
        addSection(
                "soundBlaster",
                get(pc, "soundBlaster"),
                skip(
                        "pic",
                        "dma",
                        "pit",
                        "player",
                        "midiSynth",
                        "midiChannels",
                        "midiReceiver",
                        "audioWorker",
                        "audioMixer",
                        "audioOplRegisters"));

        addIdeChannelSections("primaryIde", get(pc, "primaryIde"));
        addIdeChannelSections("secondaryIde", get(pc, "secondaryIde"));
    }

    void restore(PC486 pc) throws IOException {
        // Validate before mounting media or modifying any running-machine state.
        int family = 4; // States predating the 386 model describe a 486.
        for (Section section : sections)
            if ("cpuFamily".equals(section.name))
                for (FieldValue value : section.values)
                    if ("family".equals(value.key)) family = ((Number) value.value).intValue();
        if (family != (pc.is386Model() ? 3 : 4))
            throw new IOException(
                    "Save state CPU differs: select the matching 386 or 486 model first");
        media.restore(pc);

        Map<String, Section> byName = new HashMap<String, Section>();
        for (Section section : sections) {
            byName.put(section.name, section);
        }

        restoreSection(byName, "pc486", pc);
        restoreSection(byName, "cpu", get(pc, "cpu"));
        if (get(pc, "cpu") instanceof PC486TimedCPU) {
            restoreSection(
                    byName, "cpuCacheTiming", ((PC486TimedCPU) get(pc, "cpu")).cacheTiming());
        }
        restoreSection(byName, "memory", get(pc, "memory"));
        restoreSection(byName, "vga", get(pc, "vga"));
        if (!byName.containsKey("ega"))
            invoke(get(pc, "vga"), "disableEgaForLegacyState", new Class[] {}, new Object[] {});
        restoreSection(byName, "ega", get(get(pc, "vga"), "ega"));
        restoreSection(byName, "cga", get(get(pc, "vga"), "cga"));
        if (!byName.containsKey("cga"))
            invoke(get(pc, "vga"), "importLegacyCgaState", new Class[] {}, new Object[] {});
        restoreSection(byName, "s3Engine", get(get(pc, "vga"), "engine"));
        restoreSection(byName, "pic", get(pc, "pic"));
        restoreSection(byName, "parallel", get(get(pc, "memory"), "parallel"));
        restoreSection(byName, "pit", get(pc, "pit"));
        restoreSection(byName, "cmos", get(pc, "cmos"));
        restoreSection(byName, "keyboard", get(pc, "keyboard"));
        restoreSection(byName, "mouse", get(pc, "mouse"));
        restoreSection(byName, "pci", get(pc, "pci"));
        restoreSection(byName, "dma", get(pc, "dma"));
        restoreSection(byName, "floppy", get(pc, "floppy"));
        invoke(get(pc, "soundBlaster"), "synchronizeAudio", new Class[] {}, new Object[] {});
        restoreSection(byName, "soundBlaster", get(pc, "soundBlaster"));

        restoreIdeChannelSections(byName, "primaryIde", get(pc, "primaryIde"));
        restoreIdeChannelSections(byName, "secondaryIde", get(pc, "secondaryIde"));

        reconnect(pc);
    }

    void saveToFile(String path) throws IOException {
        File file = new File(path);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        ObjectOutputStream out =
                new ObjectOutputStream(
                        new GZIPOutputStream(new BufferedOutputStream(new FileOutputStream(file))));
        try {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeObject(media);
            out.writeObject(sections);
        } finally {
            out.close();
        }
    }

    @SuppressWarnings("unchecked")
    static PC486SaveState loadFromFile(String path) throws IOException {
        ObjectInputStream in =
                new ObjectInputStream(
                        new GZIPInputStream(new BufferedInputStream(new FileInputStream(path))));
        try {
            int magic = in.readInt();
            if (magic != MAGIC) {
                throw new IOException("Invalid PC486 save-state file");
            }
            int version = in.readInt();
            if (version != VERSION) {
                throw new IOException("Unsupported PC486 save-state version: " + version);
            }
            PC486SaveState state = new PC486SaveState();
            try {
                Media savedMedia = (Media) in.readObject();
                state.media.copyFrom(savedMedia);
                state.sections.addAll((List<Section>) in.readObject());
                return state;
            } catch (ClassNotFoundException ex) {
                throw new IOException("Could not read PC486 save-state", ex);
            }
        } finally {
            in.close();
        }
    }

    void printDebugSummary() {
        System.out.println(
                "media primary-master="
                        + media.primaryMasterPath
                        + " name="
                        + media.primaryMasterName);
        System.out.println(
                "media primary-slave="
                        + media.primarySlavePath
                        + " name="
                        + media.primarySlaveName);
        System.out.println(
                "media secondary-master="
                        + media.secondaryMasterPath
                        + " name="
                        + media.secondaryMasterName);
        System.out.println("media cdrom=" + media.cdromPath + " name=" + media.cdromName);
        for (Section section : sections) {
            System.out.println(section.name + " values=" + section.values.size());
            for (FieldValue value : section.values) {
                if (shouldPrintDebugValue(value.key)) {
                    System.out.println("  " + value.key + " = " + describeDebugValue(value.value));
                }
            }
        }
    }

    private static boolean shouldPrintDebugValue(String key) {
        String name = simpleFieldName(key).toLowerCase();
        return "ram".equals(name)
                || name.indexOf("a20") >= 0
                || name.indexOf("port92") >= 0
                || name.indexOf("controlleroutputport") >= 0
                || name.indexOf("multiple") >= 0
                || name.indexOf("ldt") >= 0
                || name.indexOf("gdt") >= 0
                || name.indexOf("idt") >= 0
                || name.indexOf("cr0") >= 0
                || name.indexOf("cr3") >= 0
                || name.indexOf("eip") >= 0
                || name.indexOf("flags") >= 0;
    }

    private static String describeDebugValue(Object value) {
        if (value == null) {
            return "null";
        }
        Class<?> type = value.getClass();
        if (!type.isArray()) {
            return String.valueOf(value);
        }
        if (value instanceof byte[]) {
            return "byte[" + ((byte[]) value).length + "]";
        }
        if (value instanceof int[]) {
            return "int[" + ((int[]) value).length + "]";
        }
        if (value instanceof long[]) {
            return "long[" + ((long[]) value).length + "]";
        }
        if (value instanceof boolean[]) {
            return "boolean[" + ((boolean[]) value).length + "]";
        }
        if (value instanceof double[]) {
            return "double[" + ((double[]) value).length + "]";
        }
        return type.getComponentType().getName() + "[]";
    }

    private void addIdeChannelSections(String prefix, Object channel) {
        if (channel == null) {
            return;
        }
        addSection(prefix, channel, skip("pic", "ideDevices", "cdromDevices"));
        Object[] ide = (Object[]) get(channel, "ideDevices");
        Object[] cd = (Object[]) get(channel, "cdromDevices");
        for (int i = 0; ide != null && i < ide.length; i++) {
            addSection(
                    prefix + ".ide." + i,
                    ide[i],
                    skip("irqSink", "activityDrive", "image", "cmos"));
        }
        for (int i = 0; cd != null && i < cd.length; i++) {
            addSection(
                    prefix + ".cdrom." + i,
                    cd[i],
                    skip(
                            "irqSink",
                            "activityDrive",
                            "imageFile",
                            "imageFilePath",
                            "tracks",
                            "cdAudio"));
            addSection(
                    prefix + ".cdrom." + i + ".audio",
                    cd[i] == null ? null : get(cd[i], "cdAudio"),
                    skip("cdrom", "audioLine"));
        }
    }

    private void restoreIdeChannelSections(
            Map<String, Section> byName, String prefix, Object channel) throws IOException {
        if (channel == null) {
            return;
        }
        restoreSection(byName, prefix, channel);
        Object[] ide = (Object[]) get(channel, "ideDevices");
        Object[] cd = (Object[]) get(channel, "cdromDevices");
        for (int i = 0; ide != null && i < ide.length; i++) {
            restoreSection(byName, prefix + ".ide." + i, ide[i]);
        }
        for (int i = 0; cd != null && i < cd.length; i++) {
            restoreSection(byName, prefix + ".cdrom." + i, cd[i]);
            restoreSection(
                    byName,
                    prefix + ".cdrom." + i + ".audio",
                    cd[i] == null ? null : get(cd[i], "cdAudio"));
        }
    }

    private void addSection(String name, Object object, Set<String> skipNames) {
        if (object == null) {
            return;
        }
        Section section = new Section(name);
        for (Field field : collectFields(object.getClass(), skipNames)) {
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
        Map<String, Field> fieldsByName = new HashMap<String, Field>();
        for (Field field : collectFields(target.getClass(), skip())) {
            fields.put(fieldKey(field), field);
            if (fieldsByName.containsKey(field.getName())) {
                fieldsByName.put(field.getName(), null);
            } else {
                fieldsByName.put(field.getName(), field);
            }
        }

        for (FieldValue value : section.values) {
            Field field = fields.get(value.key);
            if (field == null) {
                field = fieldsByName.get(simpleFieldName(value.key));
            }
            if (field != null) {
                restoreField(target, field, value.value);
            }
        }
    }

    private FieldValue captureField(Object object, Field field) {
        try {
            field.setAccessible(true);
            Object value;
            Class<?> type = field.getType();
            if (type == Integer.TYPE) {
                value = Integer.valueOf(field.getInt(object));
            } else if (type == Long.TYPE) {
                value = Long.valueOf(field.getLong(object));
            } else if (type == Boolean.TYPE) {
                value = Boolean.valueOf(field.getBoolean(object));
            } else if (type == Float.TYPE) {
                value = Float.valueOf(field.getFloat(object));
            } else if (type == Double.TYPE) {
                value = Double.valueOf(field.getDouble(object));
            } else {
                value = cloneSupported(field.get(object));
            }
            return new FieldValue(fieldKey(field), value);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void restoreField(Object target, Field field, Object value) throws IOException {
        try {
            field.setAccessible(true);
            Class<?> type = field.getType();
            if (type == Integer.TYPE && value instanceof Integer) {
                field.setInt(target, ((Integer) value).intValue());
            } else if (type == Long.TYPE && value instanceof Long) {
                field.setLong(target, ((Long) value).longValue());
            } else if (type == Boolean.TYPE && value instanceof Boolean) {
                field.setBoolean(target, ((Boolean) value).booleanValue());
            } else if (type == Float.TYPE && value instanceof Float) {
                field.setFloat(target, ((Float) value).floatValue());
            } else if (type == Double.TYPE && value instanceof Double) {
                field.setDouble(target, ((Double) value).doubleValue());
            } else if (type == String.class && (value == null || value instanceof String)) {
                field.set(target, value);
            } else if (type == String[].class && (value == null || value instanceof String[])) {
                restoreStringArray(field, target, (String[]) value);
            } else if (type == byte[].class && value instanceof byte[]) {
                restoreByteArray(field, target, (byte[]) value);
            } else if (type == int[].class && value instanceof int[]) {
                restoreIntArray(field, target, (int[]) value);
            } else if (type == long[].class && value instanceof long[]) {
                restoreLongArray(field, target, (long[]) value);
            } else if (type == double[].class && value instanceof double[]) {
                restoreDoubleArray(field, target, (double[]) value);
            } else if (type == boolean[].class && value instanceof boolean[]) {
                restoreBooleanArray(field, target, (boolean[]) value);
            } else if (type == byte[][].class && value instanceof byte[][]) {
                restoreByte2D(field, target, (byte[][]) value);
            } else if (type == int[][].class && value instanceof int[][]) {
                restoreInt2D(field, target, (int[][]) value);
            } else if (type == boolean[][].class && value instanceof boolean[][]) {
                restoreBoolean2D(field, target, (boolean[][]) value);
            }
        } catch (Exception ex) {
            throw new IOException("Could not restore field " + field.getName(), ex);
        }
    }

    private static List<Field> collectFields(Class<?> type, Set<String> skipNames) {
        List<Field> fields = new ArrayList<Field>();
        Class<?> current = type;
        while (current != null && current != Object.class) {
            for (Field field : current.getDeclaredFields()) {
                int mods = field.getModifiers();
                if (!Modifier.isStatic(mods)
                        && !skipNames.contains(field.getName())
                        && isSupported(field.getType())) {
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
                || type == Float.TYPE
                || type == Double.TYPE
                || type == String.class
                || type == String[].class
                || type == byte[].class
                || type == int[].class
                || type == long[].class
                || type == double[].class
                || type == boolean[].class
                || type == byte[][].class
                || type == int[][].class
                || type == boolean[][].class;
    }

    private static Object cloneSupported(Object value) {
        if (value == null || value instanceof String) {
            return value;
        }
        if (value instanceof byte[]) {
            return ((byte[]) value).clone();
        }
        if (value instanceof int[]) {
            return ((int[]) value).clone();
        }
        if (value instanceof long[]) {
            return ((long[]) value).clone();
        }
        if (value instanceof double[]) {
            return ((double[]) value).clone();
        }
        if (value instanceof boolean[]) {
            return ((boolean[]) value).clone();
        }
        if (value instanceof String[]) {
            return ((String[]) value).clone();
        }
        if (value instanceof byte[][]) {
            return clone2D((byte[][]) value);
        }
        if (value instanceof int[][]) {
            return clone2D((int[][]) value);
        }
        if (value instanceof boolean[][]) {
            return clone2D((boolean[][]) value);
        }
        return null;
    }

    private static void reconnect(PC486 pc) {
        Object cpu = get(pc, "cpu");
        Object memory = get(pc, "memory");
        Object mouse = get(pc, "mouse");
        invoke(memory, "setCPU", new Class[] {jemu.core.cpu.I486.class}, new Object[] {cpu});
        invoke(
                cpu,
                "setMemoryDevice",
                new Class[] {jemu.core.device.Device.class},
                new Object[] {memory});
        invoke(
                cpu,
                "setCycleDevice",
                new Class[] {jemu.core.device.Device.class},
                new Object[] {pc});
        invoke(
                cpu,
                "setInterruptDevice",
                new Class[] {jemu.core.device.Device.class},
                new Object[] {get(pc, "pic")});
        invoke(
                cpu,
                "setDeviceTicker",
                new Class[] {PC486CPU.DeviceTicker.class},
                new Object[] {pc});
        invoke(
                cpu,
                "setMouse",
                new Class[] {PC486Mouse.class},
                new Object[] {mouse != null && ((PC486Mouse) mouse).isPs2() ? mouse : null});
        invoke(cpu, "afterStateRestore", new Class[] {}, new Object[] {});
        if (mouse != null && ((PC486Mouse) mouse).isPs2()) {
            invoke(mouse, "setCpu", new Class[] {PC486CPU.class}, new Object[] {cpu});
            invoke(mouse, "setCpu", new Class[] {jemu.core.cpu.I486.class}, new Object[] {cpu});
            invoke(
                    get(pc, "keyboard"),
                    "setMouse",
                    new Class[] {PC486Mouse.class},
                    new Object[] {mouse});
        } else {
            invoke(
                    get(pc, "keyboard"),
                    "setMouse",
                    new Class[] {PC486Mouse.class},
                    new Object[] {null});
        }
        invoke(
                get(pc, "keyboard"),
                "setMemory",
                new Class[] {PC486Memory.class},
                new Object[] {memory});
        invoke(get(pc, "dma"), "setMemory", new Class[] {PC486Memory.class}, new Object[] {memory});
        invoke(
                get(pc, "floppy"),
                "setDMA",
                new Class[] {PC486DMA.class},
                new Object[] {get(pc, "dma")});
        invoke(
                get(pc, "floppy"),
                "setActivityDrive",
                new Class[] {Integer.TYPE, Drive.class},
                new Object[] {Integer.valueOf(0), get(pc, "floppyDriveA")});
        invoke(
                get(pc, "floppy"),
                "setActivityDrive",
                new Class[] {Integer.TYPE, Drive.class},
                new Object[] {Integer.valueOf(1), get(pc, "floppyDriveB")});
        invoke(
                get(pc, "primaryIde"),
                "afterStateRestore",
                new Class[] {Drive.class, Drive.class, PC486CMOS.class},
                new Object[] {
                    get(pc, "primaryIdeMasterDrive"),
                    get(pc, "primaryIdeSlaveDrive"),
                    get(pc, "cmos")
                });
        invoke(
                get(pc, "secondaryIde"),
                "afterStateRestore",
                new Class[] {Drive.class, Drive.class, PC486CMOS.class},
                new Object[] {
                    get(pc, "secondaryIdeMasterDrive"), get(pc, "cdromDrive"), get(pc, "cmos")
                });
        invoke(get(pc, "pic"), "afterStateRestore", new Class[] {}, new Object[] {});
        invoke(get(pc, "vga"), "afterStateRestore", new Class[] {}, new Object[] {});
        invoke(get(pc, "soundBlaster"), "afterStateRestore", new Class[] {}, new Object[] {});
        invoke(
                get(pc, "pit"),
                "setCpuClock",
                new Class[] {Integer.TYPE},
                new Object[] {Integer.valueOf(getInt(pc, "cpuClock"))});
        invoke(
                get(pc, "pit"),
                "setPort61IoWaitEnabled",
                new Class[] {Boolean.TYPE},
                new Object[] {Boolean.TRUE});
        invoke(
                get(pc, "soundBlaster"),
                "setCpuClock",
                new Class[] {Integer.TYPE},
                new Object[] {Integer.valueOf(getInt(pc, "cpuClock"))});
    }

    private static Object get(Object owner, String fieldName) {
        if (owner == null) {
            return null;
        }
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

    private static int getInt(Object owner, String fieldName) {
        if (owner == null) {
            return 0;
        }
        try {
            Field field = findField(owner.getClass(), fieldName);
            if (field == null) {
                return 0;
            }
            field.setAccessible(true);
            return field.getInt(owner);
        } catch (Exception ex) {
            return 0;
        }
    }

    private static void invoke(Object target, String name, Class[] types, Object[] args) {
        if (target == null) {
            return;
        }
        try {
            Method method = findMethod(target.getClass(), name, types);
            if (method != null) {
                method.setAccessible(true);
                method.invoke(target, args);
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

    private static Method findMethod(Class<?> type, String name, Class[] params) {
        Class<?> current = type;
        while (current != null && current != Object.class) {
            try {
                return current.getDeclaredMethod(name, params);
            } catch (NoSuchMethodException ex) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    private static String fieldKey(Field f) {
        return f.getDeclaringClass().getName() + "#" + f.getName();
    }

    private static String simpleFieldName(String key) {
        int hash = key.lastIndexOf('#');
        return hash >= 0 ? key.substring(hash + 1) : key;
    }

    private static Set<String> skip(String... names) {
        Set<String> set = new HashSet<String>();
        for (String name : names) {
            set.add(name);
        }
        return set;
    }

    private static void restoreByteArray(Field f, Object t, byte[] saved) throws Exception {
        byte[] cur = (byte[]) f.get(t);
        if (cur != null) {
            int len = Math.min(cur.length, saved.length);
            System.arraycopy(saved, 0, cur, 0, len);
            if (len < cur.length) {
                Arrays.fill(cur, len, cur.length, (byte) 0);
            }
        } else if (!Modifier.isFinal(f.getModifiers())) {
            f.set(t, saved.clone());
        }
    }

    private static void restoreIntArray(Field f, Object t, int[] saved) throws Exception {
        int[] cur = (int[]) f.get(t);
        if (cur != null) {
            int len = Math.min(cur.length, saved.length);
            System.arraycopy(saved, 0, cur, 0, len);
            if (len < cur.length) {
                Arrays.fill(cur, len, cur.length, 0);
            }
        } else if (!Modifier.isFinal(f.getModifiers())) {
            f.set(t, saved.clone());
        }
    }

    private static void restoreLongArray(Field f, Object t, long[] saved) throws Exception {
        long[] cur = (long[]) f.get(t);
        if (cur != null) {
            int len = Math.min(cur.length, saved.length);
            System.arraycopy(saved, 0, cur, 0, len);
            if (len < cur.length) {
                Arrays.fill(cur, len, cur.length, 0L);
            }
        } else if (!Modifier.isFinal(f.getModifiers())) {
            f.set(t, saved.clone());
        }
    }

    private static void restoreDoubleArray(Field f, Object t, double[] saved) throws Exception {
        double[] cur = (double[]) f.get(t);
        if (cur != null) {
            int len = Math.min(cur.length, saved.length);
            System.arraycopy(saved, 0, cur, 0, len);
            if (len < cur.length) {
                Arrays.fill(cur, len, cur.length, 0.0);
            }
        } else if (!Modifier.isFinal(f.getModifiers())) {
            f.set(t, saved.clone());
        }
    }

    private static void restoreBooleanArray(Field f, Object t, boolean[] saved) throws Exception {
        boolean[] cur = (boolean[]) f.get(t);
        if (cur != null) {
            int len = Math.min(cur.length, saved.length);
            System.arraycopy(saved, 0, cur, 0, len);
            if (len < cur.length) {
                Arrays.fill(cur, len, cur.length, false);
            }
        } else if (!Modifier.isFinal(f.getModifiers())) {
            f.set(t, saved.clone());
        }
    }

    private static void restoreStringArray(Field f, Object t, String[] saved) throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(f.getModifiers())) {
                f.set(t, null);
            }
            return;
        }
        String[] cur = (String[]) f.get(t);
        if (cur != null) {
            int len = Math.min(cur.length, saved.length);
            System.arraycopy(saved, 0, cur, 0, len);
            if (len < cur.length) {
                Arrays.fill(cur, len, cur.length, null);
            }
        } else if (!Modifier.isFinal(f.getModifiers())) {
            f.set(t, saved.clone());
        }
    }

    private static void restoreByte2D(Field f, Object t, byte[][] saved) throws Exception {
        byte[][] cur = (byte[][]) f.get(t);
        if (cur != null) {
            int len = Math.min(cur.length, saved.length);
            for (int i = 0; i < len; i++) {
                if (cur[i] != null && saved[i] != null) {
                    int rowLen = Math.min(cur[i].length, saved[i].length);
                    System.arraycopy(saved[i], 0, cur[i], 0, rowLen);
                    if (rowLen < cur[i].length) {
                        Arrays.fill(cur[i], rowLen, cur[i].length, (byte) 0);
                    }
                } else {
                    cur[i] = saved[i] == null ? null : saved[i].clone();
                }
            }
            for (int i = len; i < cur.length; i++) {
                if (cur[i] != null) {
                    Arrays.fill(cur[i], (byte) 0);
                }
            }
        } else if (!Modifier.isFinal(f.getModifiers())) {
            f.set(t, clone2D(saved));
        }
    }

    private static void restoreInt2D(Field f, Object t, int[][] saved) throws Exception {
        int[][] cur = (int[][]) f.get(t);
        if (cur != null) {
            int len = Math.min(cur.length, saved.length);
            for (int i = 0; i < len; i++) {
                if (cur[i] != null && saved[i] != null) {
                    int rowLen = Math.min(cur[i].length, saved[i].length);
                    System.arraycopy(saved[i], 0, cur[i], 0, rowLen);
                    if (rowLen < cur[i].length) {
                        Arrays.fill(cur[i], rowLen, cur[i].length, 0);
                    }
                } else {
                    cur[i] = saved[i] == null ? null : saved[i].clone();
                }
            }
            for (int i = len; i < cur.length; i++) {
                if (cur[i] != null) {
                    Arrays.fill(cur[i], 0);
                }
            }
        } else if (!Modifier.isFinal(f.getModifiers())) {
            f.set(t, clone2D(saved));
        }
    }

    private static void restoreBoolean2D(Field f, Object t, boolean[][] saved) throws Exception {
        boolean[][] cur = (boolean[][]) f.get(t);
        if (cur != null) {
            int len = Math.min(cur.length, saved.length);
            for (int i = 0; i < len; i++) {
                if (cur[i] != null && saved[i] != null) {
                    int rowLen = Math.min(cur[i].length, saved[i].length);
                    System.arraycopy(saved[i], 0, cur[i], 0, rowLen);
                    if (rowLen < cur[i].length) {
                        Arrays.fill(cur[i], rowLen, cur[i].length, false);
                    }
                } else {
                    cur[i] = saved[i] == null ? null : saved[i].clone();
                }
            }
            for (int i = len; i < cur.length; i++) {
                if (cur[i] != null) {
                    Arrays.fill(cur[i], false);
                }
            }
        } else if (!Modifier.isFinal(f.getModifiers())) {
            f.set(t, clone2D(saved));
        }
    }

    private static byte[][] clone2D(byte[][] d) {
        if (d == null) return null;
        byte[][] c = new byte[d.length][];
        for (int i = 0; i < d.length; i++) c[i] = d[i] == null ? null : d[i].clone();
        return c;
    }

    private static int[][] clone2D(int[][] d) {
        if (d == null) return null;
        int[][] c = new int[d.length][];
        for (int i = 0; i < d.length; i++) c[i] = d[i] == null ? null : d[i].clone();
        return c;
    }

    private static boolean[][] clone2D(boolean[][] d) {
        if (d == null) return null;
        boolean[][] c = new boolean[d.length][];
        for (int i = 0; i < d.length; i++) c[i] = d[i] == null ? null : d[i].clone();
        return c;
    }

    private static final class Section implements Serializable {
        private static final long serialVersionUID = 1L;
        final String name;
        final List<FieldValue> values = new ArrayList<FieldValue>();

        Section(String name) {
            this.name = name;
        }
    }

    private static final class FieldValue implements Serializable {
        private static final long serialVersionUID = 1L;
        final String key;
        final Object value;

        FieldValue(String key, Object value) {
            this.key = key;
            this.value = value;
        }
    }

    private static final class Media implements Serializable {
        private static final long serialVersionUID = 1L;

        String primaryMasterPath;
        String primaryMasterName;
        String primarySlavePath;
        String primarySlaveName;
        String secondaryMasterPath;
        String secondaryMasterName;
        String cdromPath;
        String cdromName;
        boolean cdromCue;

        void capture(PC486 pc) {
            Object primary = get(pc, "primaryIde");
            Object secondary = get(pc, "secondaryIde");
            Object pm = ideDevice(primary, 0);
            Object ps = ideDevice(primary, 1);
            Object sm = ideDevice(secondary, 0);
            primaryMasterPath = ideFilePath(pm);
            primaryMasterName = imageName(pm);
            primarySlavePath = ideFilePath(ps);
            primarySlaveName = imageName(ps);
            secondaryMasterPath = ideFilePath(sm);
            secondaryMasterName = imageName(sm);

            Object cd = cdromDevice(secondary, 1);
            cdromPath = filePath((File) get(cd, "imageFilePath"));
            cdromName = imageName(cd);
            Object cue = get(cd, "isCueBin");
            cdromCue = cue instanceof Boolean && ((Boolean) cue).booleanValue();
        }

        void copyFrom(Media other) {
            primaryMasterPath = other.primaryMasterPath;
            primaryMasterName = other.primaryMasterName;
            primarySlavePath = other.primarySlavePath;
            primarySlaveName = other.primarySlaveName;
            secondaryMasterPath = other.secondaryMasterPath;
            secondaryMasterName = other.secondaryMasterName;
            cdromPath = other.cdromPath;
            cdromName = other.cdromName;
            cdromCue = other.cdromCue;
        }

        void restore(PC486 pc) {
            Object primary = get(pc, "primaryIde");
            Object secondary = get(pc, "secondaryIde");
            loadIde(primary, 0, primaryMasterPath, primaryMasterName);
            loadIde(primary, 1, primarySlavePath, primarySlaveName);
            loadIde(secondary, 0, secondaryMasterPath, secondaryMasterName);
            loadCdrom(secondary, 1, cdromPath, cdromName, cdromCue);
        }

        private static Object ideDevice(Object channel, int slot) {
            Object[] devices = (Object[]) get(channel, "ideDevices");
            return devices != null && slot >= 0 && slot < devices.length ? devices[slot] : null;
        }

        private static Object cdromDevice(Object channel, int slot) {
            Object[] devices = (Object[]) get(channel, "cdromDevices");
            return devices != null && slot >= 0 && slot < devices.length ? devices[slot] : null;
        }

        private static String ideFilePath(Object ide) {
            Object image = get(ide, "image");
            return filePath((File) get(image, "file"));
        }

        private static String imageName(Object device) {
            Object name = get(device, "imageName");
            return name instanceof String ? (String) name : null;
        }

        private static String filePath(File file) {
            return file == null ? null : file.getAbsolutePath();
        }

        private static void loadIde(Object channel, int slot, String path, String name) {
            if (channel == null) {
                return;
            }
            if (path == null) {
                invoke(
                        channel,
                        "closeImage",
                        new Class[] {Integer.TYPE},
                        new Object[] {Integer.valueOf(slot)});
                return;
            }
            File file = resolvePortableMediaFile(path, name);
            if (file.isFile()) {
                invoke(
                        channel,
                        "loadImage",
                        new Class[] {Integer.TYPE, File.class, String.class},
                        new Object[] {Integer.valueOf(slot), file, name});
            }
        }

        private static void loadCdrom(
                Object channel, int slot, String path, String name, boolean cue) {
            if (channel == null) {
                return;
            }
            if (path == null) {
                invoke(
                        channel,
                        "closeImage",
                        new Class[] {Integer.TYPE},
                        new Object[] {Integer.valueOf(slot)});
                return;
            }
            File file = resolvePortableMediaFile(path, name);
            if (!file.isFile()) {
                return;
            }
            invoke(
                    channel,
                    cue ? "loadCdromCue" : "loadCdromIso",
                    new Class[] {Integer.TYPE, File.class, String.class},
                    new Object[] {Integer.valueOf(slot), file, name});
        }

        private static File resolvePortableMediaFile(String path, String name) {
            String fileName = new File(path).getName();
            File[] preferred =
                    new File[] {
                        name == null ? null : new File(name),
                        name == null ? null : new File("jemu", name),
                        new File("system/pc486/file", fileName),
                        new File("jemu/system/pc486/file", fileName),
                        new File(path)
                    };
            for (int i = 0; i < preferred.length; i++) {
                File file = preferred[i];
                if (file != null && file.isFile()) {
                    return file;
                }
            }
            return new File(path);
        }
    }
}
