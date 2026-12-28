/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Stores and restores execution state for Nintendo 64.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.n64;

import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import jemu.core.cpu.Processor;

/**
 * Fixed machine layout. No serialized Java objects or ROM bytes in state files. Only primitive
 * fields and fixed-size arrays belonging to the emulated devices are visited. The local class
 * layout determines names, types and lengths.
 */
final class N64State {
    private static final String MAGIC = "JEMU N64 1";
    private final DataOutputStream out;
    private final DataInputStream in;
    private final boolean apply;
    private final Set<Object> seen =
            Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());

    private N64State(DataOutputStream out, DataInputStream in, boolean apply) {
        this.out = out;
        this.in = in;
        this.apply = apply;
    }

    private void label(String name) throws IOException {
        if (out != null) out.writeUTF(name);
        else if (!in.readUTF().equals(name))
            throw new IOException("Wrong N64 cartridge or incompatible state layout");
    }

    private void array(Object values) throws IOException, ReflectiveOperationException {
        int length = Array.getLength(values);
        if (out != null) out.writeInt(length);
        else if (in.readInt() != length) throw new IOException("N64 state array size mismatch");
        if (values instanceof byte[]) {
            if (out != null) out.write((byte[]) values);
            else in.readFully(apply ? (byte[]) values : new byte[length]);
        } else
            for (int i = 0; i < length; i++) {
                if (values instanceof int[]) {
                    if (out != null) out.writeInt(((int[]) values)[i]);
                    else {
                        int v = in.readInt();
                        if (apply) ((int[]) values)[i] = v;
                    }
                } else if (values instanceof short[]) {
                    if (out != null) out.writeShort(((short[]) values)[i]);
                    else {
                        short v = in.readShort();
                        if (apply) ((short[]) values)[i] = v;
                    }
                } else if (values instanceof long[]) {
                    if (out != null) out.writeLong(((long[]) values)[i]);
                    else {
                        long v = in.readLong();
                        if (apply) ((long[]) values)[i] = v;
                    }
                } else {
                    Object element = Array.get(values, i);
                    if (element.getClass().isArray()) array(element);
                    else fields(element, element.getClass());
                }
            }
    }

    private void fields(Object device, Class<?> type)
            throws IOException, ReflectiveOperationException {
        Field[] list = type.getDeclaredFields();
        Arrays.sort(list, Comparator.comparing(Field::getName));
        for (Field f : list) {
            int flags = f.getModifiers();
            String key = f.getName();
            if (Modifier.isStatic(flags) || Modifier.isTransient(flags) || f.isSynthetic())
                continue;
            if (type == Processor.class && !key.equals("cycles") && !key.equals("interruptPending"))
                continue;
            if (key.equals("rom") || key.equals("pifRom") || key.equals("audioAdd")) continue;
            Class<?> t = f.getType();
            if (!t.isArray() && (!t.isPrimitive() || Modifier.isFinal(flags))) continue;
            f.setAccessible(true);
            if (t.isArray() && !seen.add(f.get(device))) continue;
            label(type.getSimpleName() + "." + key + "/" + t.getName());
            if (t.isArray()) array(f.get(device));
            else if (t == int.class) {
                if (out != null) out.writeInt(f.getInt(device));
                else {
                    int v = in.readInt();
                    if (apply) f.setInt(device, v);
                }
            } else if (t == long.class) {
                if (out != null) out.writeLong(f.getLong(device));
                else {
                    long v = in.readLong();
                    if (apply) f.setLong(device, v);
                }
            } else if (t == boolean.class) {
                if (out != null) out.writeBoolean(f.getBoolean(device));
                else {
                    boolean v = in.readBoolean();
                    if (apply)
                        f.setBoolean(
                                device,
                                v && !key.equals("saveDirty") && !key.equals("mempakDirty"));
                }
            } else throw new IOException("Unsupported state field " + key);
        }
    }

    private void transfer(N64 n, String cartridge) throws IOException {
        label(MAGIC);
        label(cartridge);
        try {
            fields(n, N64.class);
            fields(n.getMemory(), N64Memory.class);
            fields(n.getProcessor(), Processor.class);
            fields(n.getProcessor(), R4300i.class);
            fields(n.getRSP(), N64RSP.class);
            fields(n.getRDP(), N64RDP.class);
            fields(n.getController(), N64Controller.class);
            fields(n.getAudio(), N64Audio.class);
        } catch (ReflectiveOperationException e) {
            throw new IOException(e);
        }
        label("end");
        if (in != null && in.read() != -1) throw new IOException("Trailing N64 state data");
    }

    static void file(N64 n, Path path, boolean save) throws IOException {
        byte[] rom = ((N64Memory) n.getMemory()).getROM();
        if (rom.length == 0) throw new IOException("Load the matching N64 cartridge first");
        String hash;
        try {
            hash =
                    Base64.getEncoder()
                            .encodeToString(MessageDigest.getInstance("SHA-256").digest(rom));
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        if (save) {
            Path parent = path.toAbsolutePath().getParent();
            Files.createDirectories(parent);
            Path tmp = Files.createTempFile(parent, "n64-", ".tmp");
            try {
                try (DataOutputStream out =
                        new DataOutputStream(
                                new BufferedOutputStream(
                                        new GZIPOutputStream(Files.newOutputStream(tmp))))) {
                    new N64State(out, null, false).transfer(n, hash);
                }
                try {
                    Files.move(
                            tmp,
                            path,
                            StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(tmp);
            }
        } else {
            if (Files.size(path) > 24L * 1024 * 1024) throw new IOException("Oversized N64 state");
            byte[] data = Files.readAllBytes(path);
            // Verify layout, cartridge and gzip checksum before changing the machine.
            for (boolean commit : new boolean[] {false, true}) {
                try (DataInputStream in =
                        new DataInputStream(
                                new BufferedInputStream(
                                        new GZIPInputStream(new ByteArrayInputStream(data))))) {
                    new N64State(null, in, commit).transfer(n, hash);
                }
            }
        }
    }
}
