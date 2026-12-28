/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      CPCDOS ROM bridge, implementing JAMSI's ED FF "PCF" host calls.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import jemu.core.device.Computer;
import jemu.core.cpu.Z80;

/** CPCDOS ROM bridge, implementing JAMSI's ED FF "PCF" host calls. */
public final class CPCDos {
    private Runnable activityListener = () -> {};
    private Runnable soundListener = () -> {};

    public void setSoundListener(Runnable listener) {
        soundListener = listener == null ? () -> {} : listener;
    }

    public void setActivityListener(Runnable listener) {
        activityListener = listener == null ? () -> {} : listener;
    }

    private final Computer machine;
    private Path root;
    private String cwd = "/", writeName = "";
    private boolean enabled, readOpen, writeOpen, eof, readAscii, writeAscii, writeStarted;
    private byte[] rom, stream = new byte[0];
    private byte[] sharedWorkspace;
    private static final int SHARED_WORKSPACE_SIZE = 154;
    private int readPos, writeStart, storeIY, where = 0x800;
    private ByteArrayOutputStream output = new ByteArrayOutputStream();
    private Runnable directoryChanged = () -> {};

    public String getCurrentDirectory() {
        return cwd;
    }

    public void setDirectoryChangeListener(Runnable listener) {
        directoryChanged = listener == null ? () -> {} : listener;
    }

    private void rememberDirectory() {
        directoryChanged.run();
    }

    public void restoreDirectory(String saved, String savedRoot) {
        if (root == null || savedRoot.isEmpty()) return;
        try {
            if (!root.equals(Paths.get(savedRoot).toRealPath())) return;
            Path dir = path(saved);
            if (Files.isDirectory(dir))
                cwd = "/" + root.relativize(dir).toString().replace('\\', '/');
        } catch (IOException | RuntimeException ignored) {
            cwd = "/";
        }
    }

    private String lastError = "";

    public CPCDos(Computer machine) {
        this.machine = machine;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Path getRoot() {
        return root;
    }

    public String getLastError() {
        return lastError;
    }

    public void mount(Path folder) throws IOException {
        Path resolved = folder.toRealPath();
        if (!Files.isDirectory(resolved)) throw new IOException("CPCDOS requires a directory");
        boolean changed = !resolved.equals(root);
        root = resolved;
        if (changed) cwd = "/";
        reset();
        if (changed) rememberDirectory();
    }

    public byte[] getROM() throws IOException {
        if (rom == null)
            try (InputStream in = jemu.util.RomFiles.open("/jemu/system/cpc/rom/CPCDOS.ROM")) {
                if (in == null) throw new IOException("CPCDOS.ROM is missing");
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] b = new byte[4096];
                int n;
                while ((n = in.read(b)) != -1) bytes.write(b, 0, n);
                byte[] code = bytes.toByteArray();
                if (code.length == 0 || code.length > 0x800)
                    throw new IOException("CPCDOS code must fit below its 0x800 work area");
                rom = Arrays.copyOf(code, 16384);
            }
        return rom.clone();
    }

    public void setEnabled(boolean value) throws IOException {
        if (value) {
            getROM();
            if (root == null) {
                Path folder = Paths.get("m4_storage").toAbsolutePath();
                Files.createDirectories(folder);
                mount(folder);
            }
        }
        enabled = value;
        reset();
    }

    public void reset() {
        sharedWorkspace = null;
        readOpen = writeOpen = eof = readAscii = writeAscii = writeStarted = false;
        readPos = writeStart = storeIY = 0;
        stream = new byte[0];
        output.reset();
        writeName = "";
        lastError = "";
        flush();
    }

    public int readMemory(int address, int selected) {
        return enabled && selected == 6 && address >= 0xc800 ? rom[address - 0xc000] & 255 : -1;
    }

    private int read(int a) {
        return machine.getMemory().readByte(a & 65535);
    }

    private void write(int a, int v) {
        machine.getMemory().writeByte(a & 65535, v);
    }

    private int readRam(int a) {
        a &= 65535;
        if (machine instanceof CPC) return ((CPC) machine).memory.readMappedRAM(a);
        return ((CPCPlus) machine).memory.readMappedRAM(a);
    }

    private String name(int address, int length, boolean spaces) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < length; i++) {
            int v = readRam(address + i);
            char ch = v == 163 ? '~' : (char) v;
            if (spaces || ch != ' ') s.append(ch);
        }
        return s.toString()
                .replace("\"", "")
                .replace("'", "")
                .replace("£", "~")
                .replace("\u00ef", "")
                .replace("\u00eb", "")
                .trim()
                .toUpperCase(Locale.ROOT);
    }

    private void flush() {
        where = 0x800;
        if (rom != null) Arrays.fill(rom, 0x800, rom.length, (byte) 0);
    }

    private void text(String s) {
        int n = Math.min(255, s.length());
        if (rom == null || where >= rom.length) return;
        rom[where++] = (byte) n;
        for (int i = 0; i < n && where < rom.length; i++) rom[where++] = (byte) s.charAt(i);
    }

    private void flags(Z80 c, int f) {
        c.setAF((c.getAF() & 0xff00) | (f & 255));
    }

    public boolean trap(int address, Z80 cpu) {
        if (!enabled
                || root == null
                || read(address) != 0xed
                || read(address + 1) != 255
                || read(address + 2) != 80
                || read(address + 3) != 67
                || read(address + 4) != 70) return false;
        execute(cpu);
        cpu.setPC((address + 5) & 65535);
        return true;
    }

    private Path path(String raw) throws IOException {
        String value = raw.replace('\\', '/').trim();
        if (value.matches("^[A-Za-z]:.*")) value = "/" + value.substring(2);
        Path candidate =
                (value.startsWith("/") ? root : root.resolve(cwd.substring(1)))
                        .resolve(value.startsWith("/") ? value.substring(1) : value)
                        .normalize();
        if (!candidate.startsWith(root)) throw new AccessDeniedException(raw);
        Path current = root;
        for (Path part : root.relativize(candidate)) {
            Path next = current.resolve(part);
            if (Files.isDirectory(current) && !Files.exists(next))
                try (DirectoryStream<Path> entries = Files.newDirectoryStream(current)) {
                    for (Path entry : entries)
                        if (entry.getFileName().toString().equalsIgnoreCase(part.toString())) {
                            next = entry;
                            break;
                        }
                }
            if (Files.exists(next) && !next.toRealPath().startsWith(root))
                throw new AccessDeniedException(raw);
            current = next;
        }
        return current;
    }

    private List<Path> rows() throws IOException {
        List<Path> list = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(path(cwd))) {
            for (Path p : entries) if (p.toRealPath().startsWith(root)) list.add(p);
        }
        list.sort(
                (a, b) ->
                        Files.isDirectory(a) != Files.isDirectory(b)
                                ? (Files.isDirectory(a) ? -1 : 1)
                                : M4FAT16.localeCompare(fileName(a), fileName(b)));
        return list;
    }

    private String fileName(Path p) {
        return p.getFileName().toString().toUpperCase(Locale.ROOT);
    }

    private static String compact(String s) {
        return s.replace("£", "~").replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    static String shorten(String value, List<String> previous, boolean cat) {
        value = value.replace("£", "~");
        if (cat) value = value.replace("~", "£");
        String marker = cat ? "£" : "~";
        int dot = value.indexOf('.');
        String base = dot < 0 ? value : value.substring(0, dot),
                ext = dot < 0 ? "" : value.substring(dot + 1).replace(".", "");
        if (base.length() > 8) {
            base = base.substring(0, 6);
            int index = 1;
            for (String p : previous)
                if (p.toUpperCase(Locale.ROOT).contains(base.toUpperCase(Locale.ROOT))) index++;
            if (index > 9) base = base.substring(0, 5);
            if (index > 99) base = base.substring(0, 4);
            base += marker + index;
        }
        if (dot >= 0)
            return String.format(
                    Locale.ROOT, "%-8s.%s", base, ext.substring(0, Math.min(3, ext.length())));
        return String.format(Locale.ROOT, "%-12s", base);
    }

    private Path find(String wanted) throws IOException {
        Path direct = path(wanted);
        if (Files.isRegularFile(direct)) return direct;
        List<String> previous = new ArrayList<>();
        for (Path p : rows())
            if (Files.isRegularFile(p)) {
                String real = compact(fileName(p)),
                        alias = compact(shorten(fileName(p), previous, false));
                previous.add(fileName(p));
                String w = compact(wanted);
                if (w.equals(real)
                        || w.equals(alias)
                        || (!w.contains(".")
                                && (real.equals(w + ".BAS") || real.equals(w + ".BIN")))) return p;
            }
        throw new FileNotFoundException(wanted);
    }

    private static Pattern wildcard(String s) {
        StringBuilder r = new StringBuilder("^");
        for (char c : compact(s).toCharArray())
            r.append(c == '*' ? ".*" : c == '?' ? "." : Pattern.quote(String.valueOf(c)));
        return Pattern.compile(r.append('$').toString(), Pattern.CASE_INSENSITIVE);
    }

    private List<Path> matches(String wanted) throws IOException {
        if (!wanted.contains("*") && !wanted.contains("?")) {
            try {
                return new ArrayList<>(Arrays.asList(find(wanted)));
            } catch (FileNotFoundException e) {
                return new ArrayList<>();
            }
        }
        List<Path> found = new ArrayList<>();
        List<String> previous = new ArrayList<>();
        Pattern pattern = wildcard(wanted);
        for (Path p : rows())
            if (Files.isRegularFile(p)) {
                String n = fileName(p), alias = shorten(n, previous, false);
                previous.add(n);
                if (pattern.matcher(compact(n)).matches()
                        || pattern.matcher(compact(alias)).matches()) found.add(p);
            }
        return found;
    }

    static boolean headerValid(byte[] b) {
        if (b.length < 128) return false;
        int sum = 0;
        for (int i = 0; i < 67; i++) sum = (sum + (b[i] & 255)) & 65535;
        return sum != 0 && sum == word(b, 67);
    }

    static boolean plainText(byte[] data) {
        for (byte value : data) {
            int ch = value & 255;
            if (ch < 32 && ch != 9 && ch != 10 && ch != 13 && ch != 26 || ch == 127) return false;
        }
        return true;
    }

    private static int word(byte[] b, int a) {
        return (b[a] & 255) | ((b[a + 1] & 255) << 8);
    }

    private static void word(byte[] b, int a, int v) {
        b[a] = (byte) v;
        b[a + 1] = (byte) (v >>> 8);
    }

    static byte[] withHeader(byte[] body, String name, int type, int load) {
        byte[] b = new byte[128 + body.length];
        String[] split = name.split("\\.", 2);
        String base = split[0].replaceAll("[^A-Z0-9_~$!#&-]", "");
        String ext = split.length > 1 ? split[1].replaceAll("[^A-Z0-9]", "") : "BIN";
        byte[] n =
                String.format(Locale.ROOT, "%-8.8s%-3.3s", base, ext)
                        .getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(n, 0, b, 1, 11);
        b[17] = (byte) 255;
        b[18] = (byte) type;
        word(b, 19, body.length);
        word(b, 21, load);
        b[23] = (byte) 255;
        word(b, 24, body.length);
        word(b, 26, load);
        word(b, 64, body.length);
        b[66] = (byte) (body.length >>> 16);
        int sum = 0;
        for (int i = 0; i < 67; i++) sum += b[i] & 255;
        word(b, 67, sum);
        System.arraycopy(body, 0, b, 128, body.length);
        return b;
    }

    private int sharedWorkspaceAddress() {
        int sector = readRam(0xbe62) | (readRam(0xbe63) << 8);
        if (sector != 0) return sector;
        return (readRam(0xbe7d) | (readRam(0xbe7e) << 8)) + 0x2b0;
    }

    public void execute(Z80 c) {
        int op = c.getAF() >>> 8;
        activityListener.run();
        if (op >= 0 && op <= 13 && op != 6 && op != 12) soundListener.run();
        try {
            switch (op) {
                case 0:
                    {
                        flush();
                        eof = readOpen = false;
                        readPos = 0;
                        storeIY = c.getIY();
                        String n = name(c.getHL(), c.getBC() >>> 8, false);
                        Path p = find(n);
                        byte[] data = Files.readAllBytes(p);
                        if (!headerValid(data))
                            data = withHeader(data, fileName(p), plainText(data) ? 0x16 : 2, 0);
                        readAscii = (data[18] & 255) == 0x16;
                        stream = Arrays.copyOfRange(data, 128, data.length);
                        readOpen = true;
                        for (int i = 0; i < 0x45; i++) write(c.getIX() + i, data[i] & 255);
                        c.setHL(c.getIX());
                        c.setDE(word(data, 21));
                        c.setBC(word(data, 24));
                        c.setAF((c.getAF() & 0xbe) | ((data[18] & 255) << 8) | 1);
                        break;
                    }
                case 1:
                    flush();
                    output.reset();
                    writeStart = 0;
                    writeName = name(c.getHL(), c.getBC() >>> 8, true);
                    writeOpen = true;
                    writeAscii = writeStarted = false;
                    eof = false;
                    flags(c, 1);
                    break;
                case 2:
                    readOpen = eof = false;
                    readPos = 0;
                    flags(c, 0);
                    break;
                case 3:
                    {
                        flush();
                        if (!writeOpen) {
                            flags(c, 0);
                            break;
                        }
                        if (!writeStarted) {
                            writeOpen = false;
                            output.reset();
                            flags(c, 1);
                            break;
                        }
                        String n = writeName;
                        if (!n.contains(".")) n += writeStart == 0x170 ? ".BAS" : ".BIN";
                        Path dest = path(n);
                        Files.createDirectories(dest.getParent());
                        Files.write(
                                dest,
                                writeAscii
                                        ? output.toByteArray()
                                        : withHeader(
                                                output.toByteArray(),
                                                n,
                                                writeStart == 0x170 ? 0 : 2,
                                                writeStart));
                        writeOpen = false;
                        output.reset();
                        flags(c, 1);
                        break;
                    }
                case 4:
                    if (!readOpen) {
                        flags(c, 0);
                        break;
                    }
                    flags(c, 1);
                    for (int i = 0; i < c.getBC(); i++) {
                        if (readPos >= stream.length) {
                            eof = true;
                            write(c.getHL() + i, 26);
                            readOpen = false;
                            flags(c, 4);
                            break;
                        }
                        int v = stream[readPos++] & 255;
                        if (readAscii && v == 26) eof = true;
                        write(c.getHL() + i, readAscii && eof ? 26 : v);
                    }
                    break;
                case 5:
                    if (!writeOpen) {
                        flags(c, 0);
                        break;
                    }
                    if (!writeStarted) {
                        writeAscii = c.getIX() == 0;
                        writeStart = writeAscii ? 0 : c.getHL();
                        writeStarted = true;
                    }
                    if (writeAscii) {
                        int ch = c.getBC() >>> 8;
                        if (ch != 26) output.write(ch);
                    } else for (int i = 0; i < c.getDE(); i++) output.write(readRam(c.getHL() + i));
                    flags(c, 1);
                    break;
                case 6:
                    flags(c, eof ? 0 : 1);
                    break;
                case 7:
                    {
                        flush();
                        String n = name(c.getHL(), c.getBC() >>> 8, false);
                        List<Path> found = matches(n);
                        for (Path p : found) Files.delete(p);
                        flags(c, found.isEmpty() ? 0 : 1);
                        text(
                                found.isEmpty()
                                        ? n + " not found"
                                        : n.contains("*") || n.contains("?")
                                                ? found.size() + " file(s) erased"
                                                : n + " erased");
                        break;
                    }
                case 8:
                    {
                        flush();
                        String n = name(c.getHL(), c.getBC() >>> 8, false),
                                old =
                                        name(
                                                c.getDE(),
                                                (c.getBC() & 255) == 0
                                                        ? c.getBC() >>> 8
                                                        : c.getBC() & 255,
                                                false);
                        List<Path> found = matches(old);
                        if (found.size() != 1) {
                            flags(c, 0);
                            text(old + " not found");
                            break;
                        }
                        Path source = found.get(0);
                        Path dest =
                                path(
                                        "/"
                                                + root.relativize(source.getParent())
                                                        .toString()
                                                        .replace('\\', '/')
                                                + "/"
                                                + n);
                        Files.move(source, dest, StandardCopyOption.REPLACE_EXISTING);
                        flags(c, 1);
                        break;
                    }
                case 9:
                    catalog(c, false);
                    break;
                case 10:
                    catalog(c, true);
                    break;
                case 11:
                    {
                        flush();
                        String n = name(c.getHL(), c.getBC() >>> 8, true);
                        Path dir = path(n.isEmpty() ? "/" : n);
                        Files.createDirectories(dir);
                        cwd = "/" + root.relativize(dir).toString().replace('\\', '/');
                        rememberDirectory();
                        flags(c, 1);
                        break;
                    }
                case 12:
                    c.setIY(storeIY);
                    break;
                case 13:
                    flush();
                    rows();
                    flags(c, 1);
                    break;
                case 14:
                    {
                        int base = sharedWorkspaceAddress();
                        if (base < 0x4000 || base + SHARED_WORKSPACE_SIZE > 0xc000)
                            throw new IOException("Invalid AMSDOS workspace");
                        sharedWorkspace = new byte[SHARED_WORKSPACE_SIZE];
                        for (int i = 0; i < sharedWorkspace.length; i++)
                            sharedWorkspace[i] = (byte) readRam(base + i);
                        flags(c, 1);
                        break;
                    }
                case 15:
                    {
                        int base = sharedWorkspaceAddress();
                        if (sharedWorkspace == null
                                || base < 0x4000
                                || base + SHARED_WORKSPACE_SIZE > 0xc000)
                            throw new IOException("AMSDOS workspace not initialized");
                        for (int i = 0; i < sharedWorkspace.length; i++)
                            write(base + i, sharedWorkspace[i] & 255);
                        flags(c, 1);
                        break;
                    }
                default:
                    flags(c, 0);
                    break;
            }
        } catch (IOException | RuntimeException e) {
            lastError = e.getMessage();
            flush();
            text(
                    op == 0
                            ? "\r\n" + name(c.getHL(), c.getBC() >>> 8, false) + " not found\r\n"
                            : "CPCDOS: " + lastError);
            flags(c, op == 0 ? 0x40 : 0);
        }
    }

    private String dirField(String n, boolean folder) {
        int dot = folder ? -1 : n.indexOf('.');
        String base = dot < 0 ? n : n.substring(0, dot);
        if (base.length() > 8) base = base.substring(0, 6) + "\u00a31";
        if (dot < 0) return String.format(Locale.ROOT, "%-12s", base);
        String ext = n.substring(dot + 1);
        return String.format(
                Locale.ROOT, "%-8s.%s", base, ext.substring(0, Math.min(3, ext.length())));
    }

    private int mode() {
        return machine instanceof CPC
                ? ((CPC) machine).gateArray.screenMode
                : ((CPCPlus) machine).asic.screenMode;
    }

    private void catalog(Z80 c, boolean dir) throws IOException {
        flush();
        String filter = dir ? name(c.getHL(), c.getBC() >>> 8, false) : "";
        text(
                "Drive: CPCDOS/\r\n Path: "
                        + (cwd.equals("/") ? "" : cwd.substring(1).toUpperCase(Locale.ROOT)));
        List<Path> list = rows();
        List<String> previous = new ArrayList<>();
        int count = 0, total = 0;
        for (int i = -2; i < list.size(); i++) {
            Path p = i < 0 ? null : list.get(i);
            String n = i == -2 ? "." : i == -1 ? ".." : fileName(p);
            boolean folder = p == null || Files.isDirectory(p);
            String field =
                    i < 0
                            ? String.format("%-12s", n)
                            : dir ? dirField(n, folder) : shorten(n, previous, true);
            previous.add(n);
            if (!filter.isEmpty()) {
                String wanted = compact(filter), actual = compact(field);
                boolean match = true;
                if (wanted.contains("*")) {
                    for (String part : wanted.split("\\*", -1))
                        if (!actual.contains(part)) {
                            match = false;
                            break;
                        }
                } else match = actual.equals(wanted);
                if (!match) continue;
            }
            if (where + field.length() > 0x3800 - 34) {
                text("*ERR* DIR too long\n");
                break;
            }
            int size = folder ? 0 : Math.max(1, (int) ((Files.size(p) + 1023) / 1024));
            total += size;
            if (dir) {
                String entry = field + "  ";
                int m = mode();
                if (m == 0 || m == 1 && count % 2 == 1 || m == 2 && count % 5 == 4)
                    entry += "\r\n\b";
                text(entry);
            } else {
                text(field + " ");
                String unit = "K";
                int amount = size;
                if (amount > 9999) {
                    amount /= 1024;
                    unit = "M";
                    if (amount > 9999) {
                        amount /= 1024;
                        unit = "G";
                    }
                }
                text(folder ? "[dir]" : String.format(Locale.ROOT, "%4d%s", amount, unit));
            }
            count++;
        }
        if (dir) {
            if (count % 2 == 1) text("                    ");
            text("");
            text(String.format(Locale.ROOT, "%6d file(s)      Total %dK", count, total));
        } else {
            if (count % 2 == 1 && mode() != 0) text("  \r\n");
            text("  \r\n");
            text(String.format(Locale.ROOT, "%6d file(s)  ", count));
            text("  Total " + total + "K");
        }
        flags(c, 1);
    }
}
