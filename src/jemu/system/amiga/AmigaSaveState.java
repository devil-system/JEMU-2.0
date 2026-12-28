/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Reflection-backed Amiga save state.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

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

/**
 * Reflection-backed Amiga save state.
 *
 * <p>Stores primitive runtime state, primitive arrays, and inserted floppy images. Older path-only
 * states remain supported.
 */
final class AmigaSaveState {

    private static final int MAGIC = 0x41355354; // 'A5ST'
    private static final int VERSION = 3; // embedded floppy images
    private static final int MAX_EMBEDDED_ADF_BYTES = 4 * 1024 * 1024;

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
    private static final byte T_SHORT_ARRAY = 11;

    private final List<Section> sections = new ArrayList<Section>();

    /** Floppy paths: index = drive number, value = absolute ADF path or "" if empty. */
    private String[] floppyPaths = new String[0];

    private String[] floppyNames = new String[0];
    private byte[][] floppyImages = new byte[0][];

    // ----------------------------------------------------------------
    //  Public API: floppy path access
    // ----------------------------------------------------------------

    /** Called by a model before saving to record which ADFs are inserted. */
    void setFloppyPaths(String[] paths) {
        this.floppyPaths = paths == null ? new String[0] : paths.clone();
    }

    /** Returns the recorded floppy paths (empty string = no disk). */
    String[] getFloppyPaths() {
        return floppyPaths.clone();
    }

    void restoreFloppyImages(AmigaMachine amiga) {
        AmigaFloppyDrive[] drives = amiga.getFloppies();
        if (floppyImages.length == 0) {
            amiga.restoreFloppyPaths(floppyPaths);
            return;
        }
        for (int i = 0; i < drives.length; i++) {
            byte[] image = i < floppyImages.length ? floppyImages[i] : null;
            if (image == null || image.length == 0) {
                drives[i].restoreEmbeddedDiskImage(null, "");
                continue;
            }
            String path = i < floppyPaths.length ? floppyPaths[i] : "";
            String name = i < floppyNames.length ? floppyNames[i] : "";
            String imageName =
                    name == null || name.isEmpty()
                            ? (path == null || path.isEmpty() ? "DF" + i + ".adf" : path)
                            : name;
            drives[i].restoreEmbeddedDiskImage(new ADFImage(imageName, image.clone()), path);
        }
    }

    // ----------------------------------------------------------------
    //  Capture
    // ----------------------------------------------------------------
    void capture(AmigaMachine amiga) {
        sections.clear();

        AmigaFloppyDrive[] mounted = amiga.getFloppies();
        floppyNames = new String[mounted.length];
        floppyImages = new byte[mounted.length][];
        for (int i = 0; i < mounted.length; i++) {
            mounted[i].flushTrack();
            ADFImage disk = mounted[i].getDisk();
            floppyNames[i] = disk == null ? "" : mounted[i].getDiskName();
            floppyImages[i] = disk == null ? new byte[0] : disk.getDataCopy();
        }

        Object cpu = getPrivateObject(amiga, "cpu");
        Object gary = getPrivateObject(amiga, "gary");
        Object chipset = getPrivateObject(amiga, "chipset");
        Object ciaA = getPrivateObject(amiga, "ciaA");
        Object ciaB = getPrivateObject(amiga, "ciaB");
        Object mouse = getPrivateObject(amiga, "mouse");
        Object joystick = getPrivateObject(amiga, "joystick");
        Object keyboard = getPrivateObject(amiga, "keyboard");
        Object floppies = getPrivateObject(amiga, "floppies");

        addSection(
                "amiga",
                amiga,
                skip(
                        "cpu",
                        "gary",
                        "chipset",
                        "ciaA",
                        "ciaB",
                        "floppies",
                        "floppyDrives",
                        "mouse",
                        "joystick",
                        "keyboard",
                        "renderer",
                        "disassembler",
                        // Computer/Device fields describe the Java host and its frame
                        // pacer, not Amiga hardware.  Restoring their old wall-clock
                        // values makes the scheduler see a huge timing deviation.
                        "applet",
                        "thread",
                        "stopped",
                        "action",
                        "running",
                        "startTime",
                        "startCycles",
                        "romPath",
                        "filePath",
                        "files",
                        "display",
                        "frameSkip",
                        "useFrameskip",
                        "runTo",
                        "mode",
                        "timer",
                        "maxResync",
                        "devices",
                        "listeners",
                        "type",
                        "name",
                        "isLoading",
                        "ctrlHeld",
                        "shiftHeld",
                        "inputReplay"));
        try {
            Section host = new Section("hostfs");
            host.values.add(
                    new FieldValue(
                            "state", T_BYTE_ARRAY, AmigaHostDirectory.get(amiga).saveState()));
            sections.add(host);
        } catch (IOException ex) {
            throw new IllegalStateException("Could not capture host-folder handles", ex);
        }
        addSection("cpu", cpu, skip("amiga", "bus", "memory", "cycleDevice", "interruptDevice"));
        addPrivateSection("cpu.fpu", cpu, "fpu", skip("cpu"));

        addSection(
                "gary", gary, skip("amiga", "mem", "rtc", "hardfiles", "ide", "hardDriveActivity"));
        addPrivateSection("gary.ide", gary, "ide", skip("gary"));
        addPrivateSection(
                "gary.mem",
                gary,
                "mem",
                skip("unmapped", "banks", "chipBank", "ovlBank", "kickBank", "bootBank"));
        addPrivateSection("gary.rtc", gary, "rtc", skip());

        addSection(
                "chipset",
                chipset,
                skip("amiga", "agnus", "denise", "paula", "floppies", "mouse", "joystick"));
        addPrivateSection(
                "chipset.agnus", chipset, "agnus", skip("amiga", "regs", "mouse", "joystick"));
        addPrivateSection(
                "chipset.denise", chipset, "denise", skip("amiga", "regs", "currentAgnus"));
        addPrivateSection(
                "chipset.paula",
                chipset,
                "paula",
                skip("amiga", "agnus", "floppies", "player", "serialOutput", "joystick"));

        addSection("ciaA", ciaA, skip("amiga", "mouse", "joystick", "keyboard", "floppyDrives"));
        addSection("ciaB", ciaB, skip("amiga", "mouse", "joystick", "keyboard", "floppyDrives"));
        addSection("mouse", mouse, skip("display", "robot", "invisibleCursor"));
        addSection("joystick", joystick, skip());
        addSection("keyboard", keyboard, skip("ciaA", "serialQueue"));
        sections.get(sections.size() - 1)
                .values
                .add(
                        new FieldValue(
                                "pendingSerialCodes",
                                T_INT_ARRAY,
                                ((AmigaKeyboard) keyboard).savePendingSerialCodes()));

        if (floppies instanceof Object[]) {
            Object[] drives = (Object[]) floppies;
            for (int i = 0; i < drives.length; i++) {
                addSection("floppy." + i, drives[i], skip("disk", "writeProtected"));
            }
        }
    }

    // ----------------------------------------------------------------
    //  Restore
    // ----------------------------------------------------------------
    private byte[] hostFolderState() {
        for (Section section : sections)
            if ("hostfs".equals(section.name))
                for (FieldValue value : section.values)
                    if ("state".equals(value.key) && value.value instanceof byte[])
                        return (byte[]) value.value;
        return null;
    }

    void validateModel(AmigaMachine amiga) throws IOException {
        AmigaHostDirectory.get(amiga).validateState(hostFolderState());
        AmigaModel model = savedModel();
        if (model != null
                && (model.hasAga() != amiga.getAmigaModel().hasAga()
                        || model.getCpuModel() != amiga.getAmigaModel().getCpuModel()))
            throw new IOException(
                    "Save state belongs to " + model + ", not " + amiga.getAmigaModel());
    }

    void restore(AmigaMachine amiga) throws IOException {
        validateModel(amiga);
        // Snapshots predating CPU acceleration describe the original 14 MHz machine.
        if (amiga instanceof Amiga1200) ((Amiga1200) amiga).setCpuClockMultiplier(1);
        Map<String, Section> byName = new HashMap<String, Section>();
        for (Section section : sections) byName.put(section.name, section);
        Object cpu = getPrivateObject(amiga, "cpu");
        Object gary = getPrivateObject(amiga, "gary");
        Object chipset = getPrivateObject(amiga, "chipset");
        Object ciaA = getPrivateObject(amiga, "ciaA");
        Object ciaB = getPrivateObject(amiga, "ciaB");
        Object mouse = getPrivateObject(amiga, "mouse");
        Object joystick = getPrivateObject(amiga, "joystick");
        Object keyboard = getPrivateObject(amiga, "keyboard");
        Object floppies = getPrivateObject(amiga, "floppies");

        restoreSection(byName, "amiga", amiga);
        if (cpu instanceof jemu.core.cpu.MC68040)
            ((jemu.core.cpu.MC68040) cpu).prepareFpuStateRestore();
        restoreSection(byName, "cpu", cpu);
        restorePrivateSection(byName, "cpu.fpu", cpu, "fpu");

        restoreSection(byName, "gary", gary);
        restorePrivateSection(byName, "gary.mem", gary, "mem");
        restorePrivateSection(byName, "gary.rtc", gary, "rtc");
        restorePrivateSection(byName, "gary.ide", gary, "ide");
        invokePrivate(getPrivateObject(gary, "mem"), "rebuildBanks");

        restoreSection(byName, "chipset", chipset);
        restorePrivateSection(byName, "chipset.agnus", chipset, "agnus");
        restorePrivateSection(byName, "chipset.denise", chipset, "denise");
        restorePrivateSection(byName, "chipset.paula", chipset, "paula");
        invokePrivate(getPrivateObject(chipset, "agnus"), "afterStateRestore");

        restoreSection(byName, "ciaA", ciaA);
        restoreSection(byName, "ciaB", ciaB);
        restoreSection(byName, "mouse", mouse);
        restoreSection(byName, "joystick", joystick);
        restoreSection(byName, "keyboard", keyboard);
        // Older files omit the deque. Never inherit the reset FD/FE stream
        // created by machine initialisation: guest programs see it as new input.
        int[] pendingCodes = null;
        Section keyboardSection = byName.get("keyboard");
        if (keyboardSection != null)
            for (FieldValue value : keyboardSection.values) {
                if ("pendingSerialCodes".equals(value.key) && value.value instanceof int[])
                    pendingCodes = (int[]) value.value;
            }
        ((AmigaKeyboard) keyboard).restorePendingSerialCodes(pendingCodes);

        if (floppies instanceof Object[]) {
            Object[] drives = (Object[]) floppies;
            for (int i = 0; i < drives.length; i++) {
                restoreSection(byName, "floppy." + i, drives[i]);
                // Media are always writable in this emulator profile.  Also
                // override the inherited flag found in older state files.
                ((AmigaFloppyDrive) drives[i]).setWriteProtected(false);
                invokePrivate(drives[i], "reloadTrack");
            }
        }

        AmigaHostDirectory.get(amiga).restoreState(hostFolderState());
        amiga.updateInterrupts();
        amiga.rebaseHostTimingAfterStateRestore();
    }

    // ----------------------------------------------------------------
    //  Save to file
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

            // Write floppy paths
            out.writeInt(floppyPaths.length);
            for (String p : floppyPaths) {
                out.writeUTF(p == null ? "" : p);
            }

            out.writeInt(floppyImages.length);
            for (int i = 0; i < floppyImages.length; i++) {
                String name = i < floppyNames.length ? floppyNames[i] : "";
                byte[] image = floppyImages[i] == null ? new byte[0] : floppyImages[i];
                out.writeUTF(name == null ? "" : name);
                out.writeInt(image.length);
                out.write(image);
            }

            // Write sections
            out.writeInt(sections.size());
            for (Section section : sections) section.write(out);
        } finally {
            out.close();
        }
    }

    // ----------------------------------------------------------------
    //  Load from file
    // ----------------------------------------------------------------
    static AmigaSaveState loadFromFile(String path) throws IOException {
        DataInputStream in =
                new DataInputStream(new BufferedInputStream(new FileInputStream(path)));
        try {
            int magic = in.readInt();
            if (magic != MAGIC) throw new IOException("Invalid Amiga save-state file");

            int version = in.readInt();
            if (version < 1 || version > VERSION)
                throw new IOException("Unsupported Amiga save-state version: " + version);

            AmigaSaveState state = new AmigaSaveState();

            // Read floppy paths (added in VERSION 2)
            if (version >= 2) {
                int count = in.readInt();
                state.floppyPaths = new String[count];
                for (int i = 0; i < count; i++) {
                    state.floppyPaths[i] = in.readUTF();
                }
            }

            if (version >= 3) {
                int count = in.readInt();
                if (count < 0 || count > 4) {
                    throw new IOException("Invalid embedded floppy count: " + count);
                }
                state.floppyNames = new String[count];
                state.floppyImages = new byte[count][];
                for (int i = 0; i < count; i++) {
                    state.floppyNames[i] = in.readUTF();
                    int length = in.readInt();
                    if (length < 0 || length > MAX_EMBEDDED_ADF_BYTES) {
                        throw new IOException("Invalid embedded ADF size: " + length);
                    }
                    state.floppyImages[i] = new byte[length];
                    in.readFully(state.floppyImages[i]);
                }
            }

            // Read sections
            int count = in.readInt();
            for (int i = 0; i < count; i++) state.sections.add(Section.read(in));

            return state;
        } finally {
            in.close();
        }
    }

    /** Existing state field keys already identify the concrete CPU/model family. */
    private AmigaModel savedModel() {
        for (Section section : sections)
            if ("amiga".equals(section.name)) {
                for (FieldValue value : section.values) {
                    if (value.key.endsWith("Amiga1200#cpuModel")
                            && Integer.valueOf(68030).equals(value.value))
                        return AmigaModel.A1200_030;
                    if ((value.key.endsWith("Amiga1200_040#cpuModel")
                                    || value.key.endsWith("Amiga1200#cpuModel"))
                            && Integer.valueOf(68040).equals(value.value))
                        return AmigaModel.A1200_040;
                }
            }
        for (Section section : sections)
            if ("cpu".equals(section.name)) {
                for (FieldValue value : section.values)
                    if (value.key.endsWith("MC68040#model68040")
                            && Boolean.TRUE.equals(value.value)) return AmigaModel.A1200_040;
            }
        for (Section section : sections)
            if ("amiga".equals(section.name)) {
                for (FieldValue value : section.values) {
                    if (value.key.contains(".Amiga1200#")) return AmigaModel.A1200;
                    if (value.key.contains(".Amiga500#")) return AmigaModel.A500;
                }
            }
        return null;
    }

    /** Read only the first (small) section, skipping embedded ADF payloads. */
    static AmigaModel peekSavedModel(String path) throws IOException {
        try (DataInputStream in =
                new DataInputStream(new BufferedInputStream(new FileInputStream(path)))) {
            if (in.readInt() != MAGIC) throw new IOException("Invalid Amiga save-state file");
            int version = in.readInt();
            if (version < 1 || version > VERSION)
                throw new IOException("Unsupported save-state version");
            if (version >= 2) {
                int n = in.readInt();
                if (n < 0 || n > 4) throw new IOException("Invalid floppy count");
                for (int i = 0; i < n; i++) in.readUTF();
            }
            if (version >= 3) {
                int n = in.readInt();
                if (n < 0 || n > 4) throw new IOException("Invalid embedded floppy count");
                for (int i = 0; i < n; i++) {
                    in.readUTF();
                    int remaining = in.readInt();
                    if (remaining < 0 || remaining > MAX_EMBEDDED_ADF_BYTES)
                        throw new IOException("Invalid embedded ADF size");
                    while (remaining > 0) {
                        int skipped = in.skipBytes(remaining);
                        if (skipped == 0) {
                            in.readByte();
                            skipped = 1;
                        }
                        remaining -= skipped;
                    }
                }
            }
            if (in.readInt() < 1) return null;
            AmigaSaveState state = new AmigaSaveState();
            state.sections.add(Section.read(in));
            return state.savedModel();
        }
    }

    // ----------------------------------------------------------------
    //  Section helpers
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
            if (field == null) {
                field =
                        fields.get(
                                migrateFieldKey(
                                        value.key, target.getClass().getPackage().getName()));
            }
            if (field != null && !isTransientHostField(target, field)) {
                restoreField(target, field, value);
            }
        }
    }

    /**
     * Existing .a5s files already contain inherited Computer fields. They must be ignored on
     * restore as well, otherwise the old host wall clock and run-loop state leak back into the
     * active emulation thread.
     */
    private static boolean isTransientHostField(Object target, Field field) {
        if (target instanceof AmigaFloppyDrive && "writeProtected".equals(field.getName())) {
            return true;
        }
        if (!(target instanceof AmigaMachine)) {
            return false;
        }
        String owner = field.getDeclaringClass().getName();
        if ("jemu.core.device.Computer".equals(owner) || "jemu.core.device.Device".equals(owner)) {
            return true;
        }
        String name = field.getName();
        return "isLoading".equals(name) || "ctrlHeld".equals(name) || "shiftHeld".equals(name);
    }

    // ----------------------------------------------------------------
    //  Field capture / restore
    // ----------------------------------------------------------------
    private FieldValue captureField(Object object, Field field) {
        try {
            field.setAccessible(true);
            Class<?> type = field.getType();
            String key = fieldKey(field);
            if (type == Integer.TYPE)
                return new FieldValue(key, T_INT, Integer.valueOf(field.getInt(object)));
            if (type == Long.TYPE)
                return new FieldValue(key, T_LONG, Long.valueOf(field.getLong(object)));
            if (type == Boolean.TYPE)
                return new FieldValue(key, T_BOOLEAN, Boolean.valueOf(field.getBoolean(object)));
            if (type == String.class) return new FieldValue(key, T_STRING, field.get(object));
            if (type == byte[].class)
                return new FieldValue(
                        key, T_BYTE_ARRAY, cloneByteArray((byte[]) field.get(object)));
            if (type == short[].class)
                return new FieldValue(
                        key, T_SHORT_ARRAY, cloneShortArray((short[]) field.get(object)));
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
            else if (type == String.class && value.tag == T_STRING) field.set(target, value.value);
            else if (type == byte[].class && value.tag == T_BYTE_ARRAY)
                restoreByteArray(field, target, (byte[]) value.value);
            else if (type == short[].class && value.tag == T_SHORT_ARRAY)
                restoreShortArray(field, target, (short[]) value.value);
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
    //  Reflection utilities
    // ----------------------------------------------------------------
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
                || type == String.class
                || type == byte[].class
                || type == short[].class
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

    private static String fieldKey(Field f) {
        return f.getDeclaringClass().getName() + "#" + f.getName();
    }

    /**
     * State files from the stable profile use the former package in their reflection keys. The
     * stored data format is otherwise structural, so translate only known predecessor names while
     * leaving unknown keys out.
     */
    private static String migrateFieldKey(String key, String targetPackage) {
        String[] predecessors = {
            "jemu.system.amiga.", "jemu.system.amiga500.", "jemu.system.a500.", "jemu.system.a1200."
        };
        for (String prefix : predecessors) {
            if (key.startsWith(prefix)) {
                return targetPackage + "." + key.substring(prefix.length());
            }
        }
        if (key.startsWith("jemu.core.cpu.MC68000#")) {
            return targetPackage
                    + ".Amiga500MC68000#"
                    + key.substring("jemu.core.cpu.MC68000#".length());
        }
        return key;
    }

    private static Set<String> skip(String... names) {
        Set<String> set = new HashSet<String>();
        for (String n : names) set.add(n);
        return set;
    }

    // ----------------------------------------------------------------
    //  Array clone helpers
    // ----------------------------------------------------------------
    private static byte[] cloneByteArray(byte[] d) {
        return d == null ? null : d.clone();
    }

    private static short[] cloneShortArray(short[] d) {
        return d == null ? null : d.clone();
    }

    private static int[] cloneIntArray(int[] d) {
        return d == null ? null : d.clone();
    }

    private static boolean[] cloneBooleanArray(boolean[] d) {
        return d == null ? null : d.clone();
    }

    private static byte[][] clone2D(byte[][] d) {
        if (d == null) return null;
        byte[][] c = new byte[d.length][];
        for (int i = 0; i < d.length; i++) c[i] = cloneByteArray(d[i]);
        return c;
    }

    private static int[][] clone2D(int[][] d) {
        if (d == null) return null;
        int[][] c = new int[d.length][];
        for (int i = 0; i < d.length; i++) c[i] = cloneIntArray(d[i]);
        return c;
    }

    private static boolean[][] clone2D(boolean[][] d) {
        if (d == null) return null;
        boolean[][] c = new boolean[d.length][];
        for (int i = 0; i < d.length; i++) c[i] = cloneBooleanArray(d[i]);
        return c;
    }

    // ----------------------------------------------------------------
    //  Array restore helpers
    // ----------------------------------------------------------------
    private static void restoreByteArray(Field f, Object t, byte[] saved) throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(f.getModifiers())) f.set(t, null);
            return;
        }
        byte[] cur = (byte[]) f.get(t);
        if (cur != null && cur.length == saved.length)
            System.arraycopy(saved, 0, cur, 0, saved.length);
        else if (!Modifier.isFinal(f.getModifiers())) f.set(t, saved.clone());
        else if (cur != null)
            System.arraycopy(saved, 0, cur, 0, Math.min(saved.length, cur.length));
    }

    private static void restoreShortArray(Field f, Object t, short[] saved) throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(f.getModifiers())) f.set(t, null);
            return;
        }
        short[] cur = (short[]) f.get(t);
        if (cur != null && cur.length == saved.length)
            System.arraycopy(saved, 0, cur, 0, saved.length);
        else if (!Modifier.isFinal(f.getModifiers())) f.set(t, saved.clone());
        else if (cur != null)
            System.arraycopy(saved, 0, cur, 0, Math.min(saved.length, cur.length));
    }

    private static void restoreIntArray(Field f, Object t, int[] saved) throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(f.getModifiers())) f.set(t, null);
            return;
        }
        int[] cur = (int[]) f.get(t);
        if (cur != null && cur.length == saved.length)
            System.arraycopy(saved, 0, cur, 0, saved.length);
        else if (!Modifier.isFinal(f.getModifiers())) f.set(t, saved.clone());
        else if (cur != null)
            System.arraycopy(saved, 0, cur, 0, Math.min(saved.length, cur.length));
    }

    private static void restoreBooleanArray(Field f, Object t, boolean[] saved) throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(f.getModifiers())) f.set(t, null);
            return;
        }
        boolean[] cur = (boolean[]) f.get(t);
        if (cur != null && cur.length == saved.length)
            System.arraycopy(saved, 0, cur, 0, saved.length);
        else if (!Modifier.isFinal(f.getModifiers())) f.set(t, saved.clone());
        else if (cur != null)
            System.arraycopy(saved, 0, cur, 0, Math.min(saved.length, cur.length));
    }

    private static void restoreByte2D(Field f, Object t, byte[][] saved) throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(f.getModifiers())) f.set(t, null);
            return;
        }
        byte[][] cur = (byte[][]) f.get(t);
        if (sameOuter(cur, saved)) {
            for (int i = 0; i < saved.length; i++) restoreRow(cur, i, saved[i]);
        } else if (!Modifier.isFinal(f.getModifiers())) f.set(t, clone2D(saved));
    }

    private static void restoreInt2D(Field f, Object t, int[][] saved) throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(f.getModifiers())) f.set(t, null);
            return;
        }
        int[][] cur = (int[][]) f.get(t);
        if (sameOuter(cur, saved)) {
            for (int i = 0; i < saved.length; i++) restoreRow(cur, i, saved[i]);
        } else if (!Modifier.isFinal(f.getModifiers())) f.set(t, clone2D(saved));
    }

    private static void restoreBoolean2D(Field f, Object t, boolean[][] saved) throws Exception {
        if (saved == null) {
            if (!Modifier.isFinal(f.getModifiers())) f.set(t, null);
            return;
        }
        boolean[][] cur = (boolean[][]) f.get(t);
        if (sameOuter(cur, saved)) {
            for (int i = 0; i < saved.length; i++) restoreRow(cur, i, saved[i]);
        } else if (!Modifier.isFinal(f.getModifiers())) f.set(t, clone2D(saved));
    }

    private static boolean sameOuter(Object[] a, Object[] b) {
        return a != null && b != null && a.length == b.length;
    }

    private static void restoreRow(byte[][] cur, int i, byte[] saved) {
        if (cur[i] != null && saved != null && cur[i].length == saved.length)
            System.arraycopy(saved, 0, cur[i], 0, saved.length);
        else cur[i] = cloneByteArray(saved);
    }

    private static void restoreRow(int[][] cur, int i, int[] saved) {
        if (cur[i] != null && saved != null && cur[i].length == saved.length)
            System.arraycopy(saved, 0, cur[i], 0, saved.length);
        else cur[i] = cloneIntArray(saved);
    }

    private static void restoreRow(boolean[][] cur, int i, boolean[] saved) {
        if (cur[i] != null && saved != null && cur[i].length == saved.length)
            System.arraycopy(saved, 0, cur[i], 0, saved.length);
        else cur[i] = cloneBooleanArray(saved);
    }

    // ================================================================
    //  Section / FieldValue serialisation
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
            for (FieldValue v : values) v.write(out);
        }

        static Section read(DataInputStream in) throws IOException {
            Section s = new Section(in.readUTF());
            int cnt = in.readInt();
            for (int i = 0; i < cnt; i++) s.values.add(FieldValue.read(in));
            return s;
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
                    out.writeInt(((Integer) value));
                    break;
                case T_LONG:
                    out.writeLong(((Long) value));
                    break;
                case T_BOOLEAN:
                    out.writeBoolean(((Boolean) value));
                    break;
                case T_STRING:
                    writeNullableString(out, (String) value);
                    break;
                case T_BYTE_ARRAY:
                    writeByteArray(out, (byte[]) value);
                    break;
                case T_SHORT_ARRAY:
                    writeShortArray(out, (short[]) value);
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
                default:
                    throw new IOException("Unknown tag: " + tag);
            }
        }

        static FieldValue read(DataInputStream in) throws IOException {
            String key = in.readUTF();
            byte tag = in.readByte();
            Object val;
            switch (tag) {
                case T_INT:
                    val = in.readInt();
                    break;
                case T_LONG:
                    val = in.readLong();
                    break;
                case T_BOOLEAN:
                    val = in.readBoolean();
                    break;
                case T_STRING:
                    val = readNullableString(in);
                    break;
                case T_BYTE_ARRAY:
                    val = readByteArray(in);
                    break;
                case T_SHORT_ARRAY:
                    val = readShortArray(in);
                    break;
                case T_INT_ARRAY:
                    val = readIntArray(in);
                    break;
                case T_BOOLEAN_ARRAY:
                    val = readBoolArray(in);
                    break;
                case T_BYTE_2D:
                    val = readByte2D(in);
                    break;
                case T_INT_2D:
                    val = readInt2D(in);
                    break;
                case T_BOOLEAN_2D:
                    val = readBool2D(in);
                    break;
                default:
                    throw new IOException("Unknown tag: " + tag);
            }
            return new FieldValue(key, tag, val);
        }
    }

    // ----------------------------------------------------------------
    //  Primitive I/O helpers
    // ----------------------------------------------------------------
    private static void writeNullableString(DataOutputStream o, String s) throws IOException {
        o.writeBoolean(s != null);
        if (s != null) o.writeUTF(s);
    }

    private static String readNullableString(DataInputStream i) throws IOException {
        return i.readBoolean() ? i.readUTF() : null;
    }

    private static void writeByteArray(DataOutputStream o, byte[] d) throws IOException {
        if (d == null) {
            o.writeInt(-1);
            return;
        }
        o.writeInt(d.length);
        o.write(d);
    }

    private static byte[] readByteArray(DataInputStream i) throws IOException {
        int n = i.readInt();
        if (n < 0) return null;
        byte[] d = new byte[n];
        i.readFully(d);
        return d;
    }

    private static void writeShortArray(DataOutputStream o, short[] d) throws IOException {
        if (d == null) {
            o.writeInt(-1);
            return;
        }
        o.writeInt(d.length);
        for (short v : d) o.writeShort(v);
    }

    private static short[] readShortArray(DataInputStream i) throws IOException {
        int n = i.readInt();
        if (n < 0) return null;
        short[] d = new short[n];
        for (int j = 0; j < n; j++) d[j] = i.readShort();
        return d;
    }

    private static void writeIntArray(DataOutputStream o, int[] d) throws IOException {
        if (d == null) {
            o.writeInt(-1);
            return;
        }
        o.writeInt(d.length);
        for (int v : d) o.writeInt(v);
    }

    private static int[] readIntArray(DataInputStream i) throws IOException {
        int n = i.readInt();
        if (n < 0) return null;
        int[] d = new int[n];
        for (int j = 0; j < n; j++) d[j] = i.readInt();
        return d;
    }

    private static void writeBoolArray(DataOutputStream o, boolean[] d) throws IOException {
        if (d == null) {
            o.writeInt(-1);
            return;
        }
        o.writeInt(d.length);
        for (boolean v : d) o.writeBoolean(v);
    }

    private static boolean[] readBoolArray(DataInputStream i) throws IOException {
        int n = i.readInt();
        if (n < 0) return null;
        boolean[] d = new boolean[n];
        for (int j = 0; j < n; j++) d[j] = i.readBoolean();
        return d;
    }

    private static void writeByte2D(DataOutputStream o, byte[][] d) throws IOException {
        if (d == null) {
            o.writeInt(-1);
            return;
        }
        o.writeInt(d.length);
        for (byte[] r : d) writeByteArray(o, r);
    }

    private static byte[][] readByte2D(DataInputStream i) throws IOException {
        int n = i.readInt();
        if (n < 0) return null;
        byte[][] d = new byte[n][];
        for (int j = 0; j < n; j++) d[j] = readByteArray(i);
        return d;
    }

    private static void writeInt2D(DataOutputStream o, int[][] d) throws IOException {
        if (d == null) {
            o.writeInt(-1);
            return;
        }
        o.writeInt(d.length);
        for (int[] r : d) writeIntArray(o, r);
    }

    private static int[][] readInt2D(DataInputStream i) throws IOException {
        int n = i.readInt();
        if (n < 0) return null;
        int[][] d = new int[n][];
        for (int j = 0; j < n; j++) d[j] = readIntArray(i);
        return d;
    }

    private static void writeBool2D(DataOutputStream o, boolean[][] d) throws IOException {
        if (d == null) {
            o.writeInt(-1);
            return;
        }
        o.writeInt(d.length);
        for (boolean[] r : d) writeBoolArray(o, r);
    }

    private static boolean[][] readBool2D(DataInputStream i) throws IOException {
        int n = i.readInt();
        if (n < 0) return null;
        boolean[][] d = new boolean[n][];
        for (int j = 0; j < n; j++) d[j] = readBoolArray(i);
        return d;
    }
}
