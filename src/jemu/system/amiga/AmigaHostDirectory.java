/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Direct, read-only AmigaDOS packet bridge.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
/** Direct, read-only AmigaDOS packet bridge. Host files are never staged in an image. */
public final class AmigaHostDirectory {
    private static final Map<AmigaMachine, AmigaHostDirectory> INSTANCES = new WeakHashMap<>();

    static synchronized AmigaHostDirectory get(AmigaMachine m) {
        AmigaHostDirectory h = INSTANCES.get(m);
        if (h == null) {
            h = new AmigaHostDirectory(m);
            INSTANCES.put(m, h);
        }
        return h;
    }

    private final AmigaMachine machine;
    private final Gary ram;
    private Path root;
    private int base, port, nextFile = 1;
    private final Map<Integer, Path> locks = new HashMap<>();
    private final Map<Integer, RandomAccessFile> files = new HashMap<>();
    private final Map<Integer, List<Path>> scans = new HashMap<>();

    private AmigaHostDirectory(AmigaMachine m) {
        machine = m;
        ram = m.getGary();
    }

    public static void configure(Object m, String folder) throws IOException {
        get((AmigaMachine) m).mount(folder);
    }

    public static String folder(Object m) {
        Path p = get((AmigaMachine) m).root;
        return p == null ? "" : p.toString();
    }

    private void mount(String folder) throws IOException {
        Path path = folder == null || folder.isEmpty() ? null : Paths.get(folder).toRealPath();
        if (path != null && !Files.isDirectory(path))
            throw new IOException("Not a folder: " + path);
        reset();
        root = path;
    }

    void reset() {
        for (RandomAccessFile f : files.values())
            try {
                f.close();
            } catch (IOException ignored) {
            }
        files.clear();
        filePath.clear();
        locks.clear();
        scans.clear();
        base = port = 0;
        nextFile = 1;
    }

    static synchronized void dispose(AmigaMachine m) {
        AmigaHostDirectory h = INSTANCES.remove(m);
        if (h != null) h.reset();
    }

    private int d(int n) {
        return machine.getProcessor() instanceof jemu.core.cpu.MC68020
                ? ((jemu.core.cpu.MC68020) machine.getProcessor()).getD(n)
                : ((Amiga500MC68000) machine.getProcessor()).getD(n);
    }

    private int a(int n) {
        return machine.getProcessor() instanceof jemu.core.cpu.MC68020
                ? ((jemu.core.cpu.MC68020) machine.getProcessor()).getA(n)
                : ((Amiga500MC68000) machine.getProcessor()).getA(n);
    }

    private void d(int n, int v) {
        if (machine.getProcessor() instanceof jemu.core.cpu.MC68020)
            ((jemu.core.cpu.MC68020) machine.getProcessor()).setD(n, v);
        else ((Amiga500MC68000) machine.getProcessor()).setD(n, v);
    }

    private void a(int n, int v) {
        if (machine.getProcessor() instanceof jemu.core.cpu.MC68020)
            ((jemu.core.cpu.MC68020) machine.getProcessor()).setA(n, v);
        else ((Amiga500MC68000) machine.getProcessor()).setA(n, v);
    }

    private void bindPort(int value) {
        port = value;
        ram.writeLong(base + 0x288, port);
        ram.writeLong(base + 0x308, port);
    }

    private void registerLegacyVolume() throws IOException {
        int dos = a(3), rootNode = ram.readLong(dos + 34), info = ram.readLong(rootNode + 24) << 2;
        if (rootNode == 0 || info == 0) throw new IOException("DOS volume list is not ready");
        ram.writeLong(base + 0x300, ram.readLong(info + 4));
        ram.writeLong(info + 4, (base + 0x300) >>> 2);
        d(0, 1);
    }

    private void prepareDiskEvent() {
        int request = base + 0x400, reply = base + 0x480, event = base + 0x4c0;
        for (int i = 0x400; i < 0x500; i++) ram.writeByte(base + i, 0);
        ram.writeByte(reply + 8, 4);
        ram.writeByte(reply + 15, d(0));
        ram.writeLong(reply + 16, a(4) - 92);
        ram.writeLong(reply + 20, reply + 24);
        ram.writeLong(reply + 28, reply + 20);
        ram.writeLong(request + 14, reply);
        ram.writeWord(request + 18, 48);
        ram.writeWord(request + 28, 11);
        ram.writeByte(request + 30, 1);
        ram.writeLong(request + 36, 22);
        ram.writeLong(request + 40, event);
        ram.writeByte(event + 4, 16);
        ram.writeWord(event + 8, 0x800);
        cstring(base + 0x500, "input.device");
        a(0, base + 0x500);
        a(1, request);
        d(0, 0);
        d(1, 0);
    }

    static boolean trap(AmigaMachine m, int command) {
        if ((command >>> 16) != 3) return false;
        AmigaHostDirectory h = get(m);
        try {
            switch (command & 65535) {
                case 1:
                    h.prepare(h.a(2));
                    break;
                case 2:
                    h.bindPort(h.d(0));
                    break;
                case 3:
                    h.packet(h.a(2));
                    break;
                case 8:
                    h.bindPort(h.a(4));
                    h.d(1, h.base + 0x300);
                    break;
                case 9:
                    h.registerLegacyVolume();
                    break;
                case 10:
                    h.prepareDiskEvent();
                    break;
                case 11:
                    h.a(1, h.base + 0x400);
                    break;
                case 12:
                    System.out.println("[HOSTFS] HOST: Workbench volume registration=" + h.d(7));
                    break;
                case 6:
                case 7:
                    h.installer((command & 65535) == 6);
                    break;
                case 4:
                    System.out.println(
                            "[HOSTFS] AddDosNode result="
                                    + h.d(0)
                                    + " port="
                                    + Integer.toHexString(h.port));
                    break;
                default:
                    h.d(0, 0);
            }
        } catch (Exception e) {
            System.err.println("[HOSTFS] " + e);
            h.d(0, 0);
        }
        return true;
    }

    private void installer(boolean install) throws IOException {
        int memory = a(2), length = d(6);
        if (length < 0 || length >= 32768) throw new IOException("Invalid startup size");
        byte[] original = new byte[length];
        for (int i = 0; i < length; i++) original[i] = (byte) ram.readByte(memory + i);
        byte[] changed = AmigaHostInstaller.startup(original, install),
                driver = AmigaHostDriver.executable();
        for (int i = 0; i < changed.length; i++) ram.writeByte(memory + 32768 + i, changed[i]);
        for (int i = 0; i < driver.length; i++) ram.writeByte(memory + 65536 + i, driver[i]);
        d(4, changed.length);
        d(7, driver.length);
        d(0, 1);
    }

    private void prepare(int memory) throws IOException {
        if (root == null || port != 0) {
            d(0, 0);
            return;
        }
        base = memory;
        byte[] code = AmigaHostDriver.handler();
        ram.writeLong(base, 65536);
        ram.writeLong(base + 4, 0);
        for (int i = 0; i < code.length; i++) ram.writeByte(base + 8 + i, code[i]);
        cstring(base + 0x200, "JEMU host folder");
        bstring(base + 0x240, "HOST");
        ram.writeLong(base + 0x2a8, (base + 0x240) >>> 2);
        ram.writeLong(base + 0x294, 4096);
        ram.writeLong(base + 0x2a4, -1); // dn_StackSize, dn_GlobalVec, dn_Name
        ram.writeLong(base + 0x304, 2);
        ram.writeLong(base + 0x320, 0x444f5300);
        ram.writeLong(
                base + 0x310,
                (int) Math.max(1, (System.currentTimeMillis() / 1000 - 252460800L) / 86400));
        ram.writeLong(base + 0x328, (base + 0x240) >>> 2);
        d(1, base + 0x200);
        d(2, 0);
        d(3, (base + 4) >>> 2);
        d(4, 8192);
        d(0, 1);
    }

    private String bstring(int address) {
        int n = ram.readByte(address) & 255;
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) b[i] = (byte) ram.readByte(address + 1 + i);
        return new String(b, StandardCharsets.ISO_8859_1);
    }

    private void bstring(int address, String s) {
        byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
        int n = Math.min(107, b.length);
        ram.writeByte(address, n);
        for (int i = 0; i < n; i++) ram.writeByte(address + 1 + i, b[i]);
    }

    private void cstring(int address, String s) {
        for (int i = 0; i < s.length(); i++) ram.writeByte(address + i, s.charAt(i));
        ram.writeByte(address + s.length(), 0);
    }

    private Path lock(int bptr) throws IOException {
        if (bptr == 0) return root;
        Path p = locks.get(bptr);
        if (p == null) throw new IOException("Invalid lock");
        return secure(p);
    }

    private Path secure(Path p) throws IOException {
        Path real = p.toRealPath();
        if (!real.startsWith(root)) throw new AccessDeniedException(p.toString());
        return real;
    }

    private Path resolve(int parent, String name) throws IOException {
        Path p = lock(parent);
        int colon = name.indexOf(':');
        if (colon >= 0) {
            String device = name.substring(0, colon);
            if (!device.isEmpty() && !device.equalsIgnoreCase("HOST"))
                throw new NoSuchFileException(name);
            p = root;
            name = name.substring(colon + 1);
        }
        for (String part : name.split("/", -1)) {
            if (part.isEmpty()) {
                if (name.isEmpty()) continue;
                p = p.equals(root) ? root : p.getParent();
                continue;
            }
            if (part.equals(".")
                    || part.equals("..")
                    || part.indexOf('\\') >= 0
                    || part.indexOf(':') >= 0) throw new AccessDeniedException(name);
            Path exact = p.resolve(part);
            if (Files.exists(exact)) {
                p = secure(exact);
                continue;
            }
            Path match = null;
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(p)) {
                for (Path child : ds)
                    if (child.getFileName().toString().equalsIgnoreCase(part)) {
                        if (match != null) throw new IOException("Ambiguous case-insensitive name");
                        match = child;
                    }
            }
            if (match == null) throw new NoSuchFileException(name);
            p = secure(match);
        }
        return secure(p);
    }

    private int newLock(Path p, int mode) throws IOException {
        for (int offset = 0x1000; offset < 0xf000; offset += 24) {
            int ptr = (base + offset) >>> 2;
            if (!locks.containsKey(ptr)) {
                locks.put(ptr, p);
                int at = ptr << 2;
                ram.writeLong(at, 0);
                ram.writeLong(at + 4, ptr);
                ram.writeLong(at + 8, mode);
                ram.writeLong(at + 12, port);
                ram.writeLong(at + 16, (base + 0x300) >>> 2);
                return ptr;
            }
        }
        throw new IOException("Lock pool exhausted");
    }
    // KS 1.x callers may reserve only the original 224-byte FIB prefix.
    private void fib(Path p, int fib, int key) throws IOException {
        p = secure(p);
        for (int i = 0; i < 224; i++) ram.writeByte(fib + i, 0);
        boolean dir = Files.isDirectory(p);
        long size = dir ? 0 : Files.size(p);
        int type = dir ? 2 : -3;
        ram.writeLong(fib, key);
        ram.writeLong(fib + 4, type);
        bstring(fib + 8, p.equals(root) ? "HOST" : p.getFileName().toString());
        ram.writeLong(fib + 116, 0);
        ram.writeLong(fib + 120, type);
        ram.writeLong(fib + 124, (int) Math.min(Integer.MAX_VALUE, size));
        ram.writeLong(fib + 128, (int) ((size + 511) / 512));
        long seconds = Math.max(0, Files.getLastModifiedTime(p).toMillis() / 1000 - 252460800L);
        ram.writeLong(fib + 132, (int) (seconds / 86400));
        ram.writeLong(fib + 136, (int) (seconds / 60 % 1440));
        ram.writeLong(fib + 140, (int) (seconds % 60 * 50));
    }

    private List<Path> list(Path p) throws IOException {
        List<Path> entries = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(secure(p))) {
            for (Path child : ds) {
                try {
                    Path real = secure(child);
                    if (Files.isRegularFile(real) || Files.isDirectory(real)) entries.add(child);
                } catch (AccessDeniedException ignored) {
                }
            }
        }
        entries.sort(
                Comparator.comparing(
                        x -> x.getFileName().toString(), String.CASE_INSENSITIVE_ORDER));
        return entries;
    }

    private void info(int dest) throws IOException {
        for (int i = 0; i < 36; i++) ram.writeByte(dest + i, 0);
        ram.writeLong(dest + 8, 80);
        long bytes = Files.getFileStore(root).getTotalSpace();
        ram.writeLong(dest + 12, (int) Math.min(0x7fffffffL, bytes / 512));
        ram.writeLong(dest + 16, 0);
        ram.writeLong(dest + 20, 512);
        ram.writeLong(dest + 24, 0x444f5300);
        ram.writeLong(dest + 28, (base + 0x300) >>> 2);
    }

    void packet(int packet) {
        int action = ram.readLong(packet + 8),
                x = ram.readLong(packet + 20),
                y = ram.readLong(packet + 24),
                z = ram.readLong(packet + 28);
        int result = 0, error = 0;
        if (Boolean.getBoolean("jemu.amiga.hostTrace"))
            System.out.println(
                    "[HOSTFS] packet="
                            + action
                            + " args="
                            + Integer.toHexString(x)
                            + "/"
                            + Integer.toHexString(y)
                            + "/"
                            + Integer.toHexString(z));
        try {
            switch (action) {
                case 0:
                    result = -1;
                    break;
                case 7:
                    result = (base + 0x300) >>> 2;
                    break;
                case 8:
                    result = newLock(resolve(x, bstring(y << 2)), z);
                    break;
                case 15:
                    locks.remove(x);
                    scans.remove(x);
                    result = -1;
                    break;
                case 19:
                    result = newLock(lock(x), -2);
                    break;
                case 23:
                    Path p = lock(x);
                    fib(p, y << 2, 0);
                    if (Files.isDirectory(p)) scans.put(x, list(p));
                    result = -1;
                    break;
                case 24:
                    List<Path> entries = scans.get(x);
                    if (entries == null) {
                        entries = list(lock(x));
                        scans.put(x, entries);
                    }
                    int index = ram.readLong(y << 2);
                    if (index >= entries.size()) {
                        error = 232;
                        break;
                    }
                    fib(entries.get(index), y << 2, index + 1);
                    result = -1;
                    break;
                case 25:
                case 26:
                    info((action == 25 ? x : y) << 2);
                    result = -1;
                    break;
                case 29:
                    Path parent = lock(x);
                    result = parent.equals(root) ? 0 : newLock(parent.getParent(), -2);
                    break;
                case 40:
                    result = lock(x).equals(lock(y)) ? 0 : 1;
                    break;
                case 82:
                    RandomAccessFile file = files.get(x);
                    if (file == null) {
                        error = 211;
                        result = -1;
                        break;
                    }
                    if (z < 0 || z > 32 * 1024 * 1024) throw new IOException("Invalid read size");
                    secure(Paths.get(filePath.get(x)));
                    byte[] buffer = new byte[Math.min(65536, Math.max(1, z))];
                    while (result < z) {
                        int n = file.read(buffer, 0, Math.min(buffer.length, z - result));
                        if (n < 0) break;
                        for (int i = 0; i < n; i++) ram.writeByte(y + result + i, buffer[i]);
                        result += n;
                    }
                    break;
                case 1005:
                    Path path = resolve(y, bstring(z << 2));
                    if (!Files.isRegularFile(path)) {
                        error = 212;
                        break;
                    }
                    int id = nextFile++;
                    files.put(id, new RandomAccessFile(path.toFile(), "r"));
                    filePath.put(id, path.toString());
                    ram.writeLong((x << 2) + 36, id);
                    result = -1;
                    break;
                case 1007:
                    RandomAccessFile closing = files.remove(x);
                    filePath.remove(x);
                    if (closing != null) closing.close();
                    result = -1;
                    break;
                case 1008:
                    RandomAccessFile seeking = files.get(x);
                    if (seeking == null) {
                        error = 211;
                        result = -1;
                        break;
                    }
                    long old = seeking.getFilePointer(),
                            to = z < 0 ? y : z == 0 ? old + y : seeking.length() + y;
                    if (to < 0 || to > Integer.MAX_VALUE) {
                        error = 219;
                        result = -1;
                        break;
                    }
                    seeking.seek(to);
                    result = (int) old;
                    break;
                case 1030:
                case 1031:
                case 1034:
                    Path opened = secure(Paths.get(filePath.get(x)));
                    if (action == 1034) {
                        fib(opened, y << 2, 0);
                        result = -1;
                    } else if (action == 1030) result = newLock(opened, -2);
                    else result = opened.equals(root) ? 0 : newLock(opened.getParent(), -2);
                    break;
                case 1027:
                    result = -1;
                    break;
                case 34:
                    result = -1;
                    break;
                case 9:
                case 16:
                case 21:
                case 22:
                case 28:
                case 87:
                case 1004:
                case 1006:
                    error = 214;
                    break;
                default:
                    error = 209;
                    break;
            }
        } catch (NoSuchFileException e) {
            error = 205;
            result = 0;
        } catch (AccessDeniedException e) {
            error = 223;
            result = 0;
        } catch (Exception e) {
            error = action == 24 ? 232 : 202;
            result = action == 82 || action == 1008 ? -1 : 0;
            System.err.println("[HOSTFS] packet " + action + ": " + e.getMessage());
        }
        ram.writeLong(packet + 12, result);
        ram.writeLong(packet + 16, error);
        if (Boolean.getBoolean("jemu.amiga.hostTrace"))
            System.out.println(
                    "[HOSTFS] result="
                            + result
                            + " error="
                            + error
                            + " packet="
                            + Integer.toHexString(packet)
                            + " link="
                            + Integer.toHexString(ram.readLong(packet))
                            + " msg="
                            + Integer.toHexString(a(3))
                            + " reply="
                            + Integer.toHexString(ram.readLong(packet + 4))
                            + " sig="
                            + ram.readByte(ram.readLong(packet + 4) + 15));
    }

    byte[] saveState() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(0x48465331);
        out.writeUTF(root == null ? "" : root.toString());
        out.writeInt(base);
        out.writeInt(port);
        out.writeInt(nextFile);
        out.writeInt(locks.size());
        for (Map.Entry<Integer, Path> e : locks.entrySet()) {
            out.writeInt(e.getKey());
            out.writeUTF(root.relativize(e.getValue()).toString());
        }
        out.writeInt(files.size());
        for (Map.Entry<Integer, RandomAccessFile> e : files.entrySet()) {
            out.writeInt(e.getKey());
            out.writeUTF(root.relativize(Paths.get(filePath.get(e.getKey()))).toString());
            out.writeLong(e.getValue().getFilePointer());
        }
        out.writeInt(scans.size());
        for (Map.Entry<Integer, List<Path>> e : scans.entrySet()) {
            out.writeInt(e.getKey());
            out.writeInt(e.getValue().size());
            for (Path p : e.getValue()) out.writeUTF(root.relativize(p).toString());
        }
        return bytes.toByteArray();
    }

    void validateState(byte[] state) throws IOException {
        if (state == null) return;
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(state));
        if (in.readInt() != 0x48465331) throw new IOException("Invalid host-folder state");
        String folder = in.readUTF();
        int savedBase = in.readInt(), savedPort = in.readInt();
        if (savedBase == 0 && savedPort == 0) return;
        if (!folder.equals(root == null ? "" : root.toString()))
            throw new IOException(
                    "Save state uses a different host folder. Select that folder first: " + folder);
    }

    private int count(DataInputStream in, int max) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > max) throw new IOException("Invalid host-folder state count");
        return n;
    }

    private Path savedPath(DataInputStream in) throws IOException {
        Path relative = Paths.get(in.readUTF());
        if (root == null || relative.isAbsolute()) throw new IOException("Invalid saved host path");
        return secure(root.resolve(relative));
    }

    void restoreState(byte[] state) throws IOException {
        validateState(state);
        reset();
        if (state == null) return;
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(state));
            in.readInt();
            in.readUTF();
            base = in.readInt();
            port = in.readInt();
            nextFile = in.readInt();
            if (base == 0 && port == 0) return;
            int n = count(in, 4096);
            for (int i = 0; i < n; i++) {
                int key = in.readInt();
                locks.put(key, savedPath(in));
            }
            n = count(in, 4096);
            for (int i = 0; i < n; i++) {
                int id = in.readInt();
                Path path = savedPath(in);
                long pos = in.readLong();
                if (pos < 0) throw new IOException("Invalid saved file position");
                RandomAccessFile f = new RandomAccessFile(path.toFile(), "r");
                files.put(id, f);
                filePath.put(id, path.toString());
                f.seek(pos);
            }
            n = count(in, 4096);
            for (int i = 0; i < n; i++) {
                int key = in.readInt(), size = count(in, 100000);
                List<Path> entries = new ArrayList<>();
                for (int j = 0; j < size; j++) entries.add(savedPath(in));
                scans.put(key, entries);
            }
        } catch (IOException | RuntimeException e) {
            reset();
            throw e;
        }
    }

    private final Map<Integer, String> filePath = new HashMap<>();
}
