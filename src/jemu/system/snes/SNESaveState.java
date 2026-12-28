/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      A complete, in-process SNES save state.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.snes;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;
import java.util.Arrays;

/**
 * A complete, in-process SNES save state.
 *
 * <p>The emulator components deliberately are not serializable: they contain UI, audio and bus
 * wiring references. This class instead records their scalar state and primitive arrays, then
 * restores them into the already wired components. ROM data is never stored in the state; the
 * active cartridge filename/title is checked before a restore.
 */
final class SNESaveState implements Serializable {
    private static final long serialVersionUID = 1L;
    private static final int VERSION = 2;

    private final int version = VERSION;
    private String cartridgeFilename;
    private String cartridgeTitle;
    // Kept in the state deliberately: it makes the slot self-contained and
    // avoids treating an equivalent ROM loaded through another path as a
    // different cartridge.
    private byte[] romImage;
    private final Map<String, Map<String, Object>> sections =
            new HashMap<String, Map<String, Object>>();

    static SNESaveState capture(SNES snes) {
        SNESaveState state = new SNESaveState();
        SNESCartridge cartridge = snes.getCartridge();
        state.cartridgeFilename = cartridge == null ? null : cartridge.getFilename();
        state.cartridgeTitle = cartridge == null ? null : cartridge.getTitle();
        state.romImage = snes.memory.rom == null ? null : snes.memory.rom.clone();

        // The Computer base class contains the live Java thread/action state.
        // It must never be restored as emulation state.
        state.addOwn(
                "snes",
                snes,
                "cartridge",
                "cpu",
                "memory",
                "ppu",
                "apu",
                "controller",
                "disassembler",
                "BSXBios");
        state.add("cpu", snes.cpu, "memory");
        state.add(
                "memory",
                snes.memory,
                "snes",
                "rom",
                "superfx",
                "dsp1",
                "sdd1",
                "sa1",
                "sramFilePath");
        state.add("ppu", snes.ppu, "snes", "debugger", "colorCache", "lightTable", "pixels");
        state.add("apu", snes.apu, "snes", "player", "spc", "dsp");
        state.add("spc", snes.apu.spc, "apu");
        state.add("dsp", snes.apu.dsp, "apu", "voices");
        for (int i = 0; i < 8; i++) {
            state.addPrivate("dsp.voice." + i, snes.apu.dsp, "voices", i);
        }
        state.add("controller", snes.controller);

        if (snes.memory.superfx instanceof SuperFX) {
            state.add("superfx", snes.memory.superfx, "rom");
        }
        if (snes.memory.dsp1 != null) {
            state.add("dsp1", snes.memory.dsp1);
            if (snes.memory.dsp1.core != null) {
                state.add("dsp1.core", snes.memory.dsp1.core, "programRom", "dataRom");
            }
        }
        if (snes.memory.sdd1 != null) {
            state.add("sdd1", snes.memory.sdd1, "snes", "memory", "rom");
        }
        if (snes.memory.sa1 != null) {
            state.add("sa1", snes.memory.sa1, "memory", "cpu", "bus");
            state.add("sa1.cpu", snes.memory.sa1.getCPU(), "memory");
        }
        return state;
    }

    void restore(SNES snes) throws IOException {
        if (version != VERSION) {
            throw new IOException("Nicht unterstützte SNES-State-Version: " + version);
        }
        if (!matchesCartridge(snes.getCartridge())) {
            throw new IOException("State gehört zu einer anderen Cartridge");
        }

        restore("snes", snes);
        restore("cpu", snes.cpu);
        restore("memory", snes.memory);
        restore("ppu", snes.ppu);
        restore("apu", snes.apu);
        restore("spc", snes.apu.spc);
        restore("dsp", snes.apu.dsp);
        for (int i = 0; i < 8; i++) {
            restorePrivate("dsp.voice." + i, snes.apu.dsp, "voices", i);
        }
        restore("controller", snes.controller);
        if (snes.memory.superfx instanceof SuperFX) restore("superfx", snes.memory.superfx);
        if (snes.memory.dsp1 != null) {
            restore("dsp1", snes.memory.dsp1);
            if (snes.memory.dsp1.core != null) restore("dsp1.core", snes.memory.dsp1.core);
        }
        if (snes.memory.sdd1 != null) restore("sdd1", snes.memory.sdd1);
        if (snes.memory.sa1 != null) {
            restore("sa1", snes.memory.sa1);
            restore("sa1.cpu", snes.memory.sa1.getCPU());
        }
        // Existing version-2 states predate the frame-latched interlace
        // state; SETINI is the best reconstruction for those slots.
        if (snes.ppu.interlace && !snes.ppu.interlaceFrame) {
            snes.ppu.interlaceFrame = true;
        }
        // Renderer.pixels is a live display buffer, never emulated state.
        // Rebind it even for older states which still contain that field.
        snes.ppu.resyncDisplaySurface();
    }

    void write(File file) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("State-Verzeichnis kann nicht erstellt werden: " + parent);
        }
        ObjectOutputStream out =
                new ObjectOutputStream(new BufferedOutputStream(new FileOutputStream(file)));
        try {
            out.writeObject(this);
        } finally {
            out.close();
        }
    }

    static SNESaveState read(File file) throws IOException {
        ObjectInputStream in =
                new ObjectInputStream(new BufferedInputStream(new FileInputStream(file)));
        try {
            Object value = in.readObject();
            if (!(value instanceof SNESaveState))
                throw new IOException("Ungültige SNES-State-Datei");
            return (SNESaveState) value;
        } catch (ClassNotFoundException ex) {
            throw new IOException("State-Klasse nicht verfügbar", ex);
        } finally {
            in.close();
        }
    }

    private boolean matchesCartridge(SNESCartridge cartridge) {
        if (cartridge == null || romImage == null) return false;
        // A full ROM image is part of version 2 states; path spelling is no
        // longer relevant (for example slash direction in the file chooser).
        return Arrays.equals(romImage, cartridge.getROM());
    }

    private static boolean equal(Object a, Object b) {
        return a == null ? b == null : a.equals(b);
    }

    private void addPrivate(String name, Object owner, String fieldName, int index) {
        Object value = privateValue(owner, fieldName);
        if (value != null && value.getClass().isArray() && index < Array.getLength(value)) {
            add(name, Array.get(value, index));
        }
    }

    private void restorePrivate(String name, Object owner, String fieldName, int index)
            throws IOException {
        Object value = privateValue(owner, fieldName);
        if (value != null && value.getClass().isArray() && index < Array.getLength(value)) {
            restore(name, Array.get(value, index));
        }
    }

    private static Object privateValue(Object owner, String name) {
        try {
            Field field = findField(owner.getClass(), name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (Exception ex) {
            return null;
        }
    }

    private void add(String name, Object target, String... excluded) {
        if (target == null) return;
        Map<String, Object> values = new HashMap<String, Object>();
        for (Field field : target.getClass().getDeclaredFields()) {
            captureField(target, field, values, excluded);
        }
        for (Class<?> type = target.getClass().getSuperclass();
                type != null && type != Object.class;
                type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields())
                captureField(target, field, values, excluded);
        }
        sections.put(name, values);
    }

    private void addOwn(String name, Object target, String... excluded) {
        if (target == null) return;
        Map<String, Object> values = new HashMap<String, Object>();
        for (Field field : target.getClass().getDeclaredFields()) {
            captureField(target, field, values, excluded);
        }
        sections.put(name, values);
    }

    private void restore(String name, Object target) throws IOException {
        Map<String, Object> values = sections.get(name);
        if (values == null || target == null) return;
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            Field field = findField(target.getClass(), entry.getKey());
            if (field == null) continue;
            try {
                field.setAccessible(true);
                restoreValue(target, field, entry.getValue());
            } catch (Exception ex) {
                throw new IOException(
                        "State-Feld kann nicht geladen werden: " + entry.getKey(), ex);
            }
        }
    }

    private static void captureField(
            Object target, Field field, Map<String, Object> values, String... excluded) {
        int modifiers = field.getModifiers();
        if (Modifier.isStatic(modifiers) || excluded(field.getName(), excluded)) return;
        Class<?> type = field.getType();
        if (!supported(type) || (Modifier.isFinal(modifiers) && !type.isArray())) return;
        try {
            field.setAccessible(true);
            Object value = field.get(target);
            values.put(field.getName(), copyValue(value));
        } catch (Exception ignored) {
            // A state is still usable if a diagnostic/UI field cannot be read.
        }
    }

    private static boolean excluded(String name, String... names) {
        for (String excluded : names) if (name.equals(excluded)) return true;
        return false;
    }

    private static boolean supported(Class<?> type) {
        return type.isPrimitive()
                || type == String.class
                || type.isEnum()
                || type == byte[].class
                || type == short[].class
                || type == int[].class
                || type == long[].class
                || type == boolean[].class
                || type == float[].class
                || type == double[].class
                || type == byte[][].class
                || type == int[][].class
                || type == boolean[][].class;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void restoreValue(Object target, Field field, Object saved) throws Exception {
        Class<?> type = field.getType();
        if (type.isPrimitive() || type == String.class) {
            field.set(target, saved);
        } else if (type.isEnum()) {
            field.set(target, Enum.valueOf((Class<? extends Enum>) type, ((Enum) saved).name()));
        } else if (type.isArray()) {
            Object current = field.get(target);
            if (current == null && !Modifier.isFinal(field.getModifiers())) {
                field.set(target, copyValue(saved));
            } else if (current != null && saved != null) {
                copyArray(saved, current);
            }
        }
    }

    private static Object copyValue(Object value) {
        if (value == null || !value.getClass().isArray()) return value;
        int length = Array.getLength(value);
        Object copy = Array.newInstance(value.getClass().getComponentType(), length);
        if (value.getClass().getComponentType().isArray()) {
            for (int i = 0; i < length; i++) Array.set(copy, i, copyValue(Array.get(value, i)));
        } else {
            System.arraycopy(value, 0, copy, 0, length);
        }
        return copy;
    }

    private static void copyArray(Object source, Object target) {
        int count = Math.min(Array.getLength(source), Array.getLength(target));
        Class<?> component = source.getClass().getComponentType();
        if (component.isArray()) {
            for (int i = 0; i < count; i++) {
                Object sourceChild = Array.get(source, i);
                Object targetChild = Array.get(target, i);
                if (sourceChild != null && targetChild != null) copyArray(sourceChild, targetChild);
            }
        } else {
            System.arraycopy(source, 0, target, 0, count);
        }
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> current = type;
                current != null && current != Object.class;
                current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }
}
