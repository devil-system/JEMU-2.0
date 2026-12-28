/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      M4 ROM packet protocol (FCxx acknowledgement, FExx/FFxx data).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import jemu.core.device.Device;

/**
 * M4 ROM packet protocol (FCxx acknowledgement, FExx/FFxx data). Storage is confined to the
 * explicitly mounted folder/card. Networking is opt-in.
 */
public final class M4Board extends Device implements Closeable {
    private Runnable activityListener = () -> {};
    private Runnable soundListener = () -> {};

    public void setSoundListener(Runnable listener) {
        soundListener = listener == null ? () -> {} : listener;
    }

    public void setActivityListener(Runnable listener) {
        activityListener = listener == null ? () -> {} : listener;
    }

    public static final int ROM_SLOT = 6, RESPONSE = 0xe800;
    private final ByteArrayOutputStream command = new ByteArrayOutputStream();
    private final byte[] response = new byte[0xc00],
            config = new byte[256],
            sockets = new byte[256];
    private byte[] rom;
    private boolean enabled, nmi, network;
    private Path root;
    private String cwd = "/", filter = "*";
    private List<Path> directory = Collections.emptyList();
    private int directoryIndex, lastError, offset, commandCount, lastCommand;

    public int getCommandCount() {
        return commandCount;
    }

    public int getLastCommand() {
        return lastCommand;
    }

    private final Map<Integer, Integer> commandCounts = new TreeMap<Integer, Integer>();

    public String getCommandSummary() {
        return commandCounts.toString();
    }

    private final Handle[] files = new Handle[8];
    private final M4Network net = new M4Network();
    private RandomAccessFile card;
    private jemu.core.cpu.Z80 cpu;

    public void setCPU(jemu.core.cpu.Z80 value) {
        cpu = value;
    }

    private M4FAT16 fat;
    private boolean sdDirty;

    private static final class Handle {
        RandomAccessFile file;
        boolean write;
    }

    public M4Board() {
        super("M4 Board");
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isNetworkEnabled() {
        return network;
    }

    public void setNetworkEnabled(boolean value) {
        network = value;
        if (!value) closeSockets();
    }

    public Path getRoot() {
        return root;
    }

    public void mount(Path folder) throws IOException {
        closeFiles();
        if (card != null) {
            card.close();
            card = null;
        }
        fat = null;
        sdDirty = false;
        root = folder.toRealPath();
        if (!Files.isDirectory(root)) throw new IOException("M4 requires a directory");
        cwd = "/";
    }

    public void mountCard(Path file) throws IOException {
        closeFiles();
        if (card != null) card.close();
        card = new RandomAccessFile(file.toFile(), "rw");
        if (card.length() < 512 || card.length() > 256L * 1024 * 1024)
            throw new IOException("M4 FAT16 image must be 512 bytes to 256 MB");
        byte[] data = new byte[(int) card.length()];
        card.readFully(data);
        root = Files.createTempDirectory("jemu-m4-card-");
        fat = new M4FAT16(root, data);
        cwd = "/";
        sdDirty = false;
    }

    public byte[] getROM() throws IOException {
        if (rom == null) {
            try (InputStream in = jemu.util.RomFiles.open("/jemu/system/cpc/rom/M4ROM.ROM")) {
                if (in == null) throw new IOException("M4ROM.ROM is missing");
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] chunk = new byte[4096];
                int n;
                while ((n = in.read(chunk)) > 0) b.write(chunk, 0, n);
                rom = b.toByteArray();
                if (rom.length != 16384) throw new IOException("M4 ROM must be 16 KiB");
            }
        }
        rom[0x2430] = 0;
        rom[0x2431] = (byte) 0xf3;
        rom[0x2432] = 16;
        rom[0x2433] = (byte) 0xf3;
        return rom.clone();
    }

    public void setEnabled(boolean value) throws IOException {
        if (value) {
            getROM();
            if (root == null) {
                Path p = Paths.get("m4_storage").toAbsolutePath();
                Files.createDirectories(p);
                mount(p);
            }
        }
        enabled = value;
        reset();
    }

    @Override
    public void reset() {
        closeFiles();
        closeSockets();
        command.reset();
        Arrays.fill(response, (byte) 0);
        Arrays.fill(config, (byte) 0);
        Arrays.fill(sockets, (byte) 0);
        if (rom != null) System.arraycopy(rom, 0x3400, config, 0, 256);
        nmi = false;
        lastError = 0;
        directoryIndex = 0;
        directory = Collections.emptyList();
        cwd = "/";
    }

    public int readMemory(int address) {
        if (!enabled) return -1;
        if (address >= RESPONSE && address < 0xf400) return response[address - RESPONSE] & 255;
        if (address >= 0xf400 && address < 0xf500) return config[address - 0xf400] & 255;
        if (address >= 0xfe00 && address < 0xff00) {
            updateSockets();
            return sockets[address - 0xfe00] & 255;
        }
        return -1;
    }

    public int readMemory(int address, int selected) {
        if (!enabled) return -1;
        if (cpu != null && (address == cpu.getSP() || address == ((cpu.getSP() + 1) & 65535)))
            return -1;
        if (address >= 0xf300 && address < 0xf305)
            return new int[] {1, 0x3e, 0xfd, 0xed, 0x79}[address - 0xf300];
        if (address >= 0xf310 && address < 0xf315)
            return new int[] {1, 0x3f, 0xfd, 0xed, 0x79}[address - 0xf310];
        return selected == 6 ? readMemory(address) : -1;
    }

    void writeHelperMemory(int address, int value) {
        if (address >= RESPONSE && address < 0xf400) response[address - RESPONSE] = (byte) value;
    }

    private void updateSockets() {
        if (network) net.poll(sockets, false);
    }

    @Override
    public int readPort(int port) {
        return enabled ? 0 : 255;
    }

    @Override
    public void writePort(int port, int value) {
        if (!enabled) return;
        if ((port >>> 8) == 0xfc) ack();
        else if (command.size() < 2304) command.write(value & 255);
    }

    public int getLastError() {
        return lastError;
    }

    private int u(byte[] p, int i) {
        return i < p.length ? p[i] & 255 : 0;
    }

    private int word(byte[] p, int i) {
        return u(p, i) | (u(p, i + 1) << 8);
    }

    private long dword(byte[] p, int i) {
        return (long) word(p, i) | ((long) word(p, i + 2) << 16);
    }

    private String text(byte[] p, int i) {
        int end = i;
        while (end < p.length && p[end] != 0) end++;
        return new String(p, i, Math.max(0, end - i), StandardCharsets.ISO_8859_1);
    }

    private void out(int value) {
        if (offset < response.length) response[offset] = (byte) value;
        offset++;
    }

    private void out16(int value) {
        out(value);
        out(value >>> 8);
    }

    private void out32(long value) {
        for (int i = 0; i < 4; i++) out((int) (value >>> (8 * i)));
    }

    private void outText(String value) {
        for (byte b : value.getBytes(StandardCharsets.ISO_8859_1)) out(b);
        out(0);
    }

    private Path path(String name) throws IOException {
        if (root == null) throw new IOException("No M4 storage mounted");
        name = name.replace('\\', '/');
        if (name.matches("^[A-Za-z]:.*")) name = name.substring(2);
        Path p =
                (name.startsWith("/") ? root : root.resolve(cwd.substring(1)))
                        .resolve(name.startsWith("/") ? name.substring(1) : name)
                        .normalize();
        if (!p.startsWith(root)) throw new AccessDeniedException(name);
        // Case-insensitive CPC names, with every existing component checked for symlinks.
        Path current = root;
        for (Path part : root.relativize(p)) {
            Path next = current.resolve(part);
            if (Files.isDirectory(current) && !Files.exists(next)) {
                try (DirectoryStream<Path> rows = Files.newDirectoryStream(current)) {
                    for (Path row : rows)
                        if (row.getFileName().toString().equalsIgnoreCase(part.toString())) {
                            next = row;
                            break;
                        }
                }
            }
            if (Files.exists(next) && !next.toRealPath().startsWith(root))
                throw new AccessDeniedException(name);
            current = next;
        }
        return current;
    }

    private Path find(String name) throws IOException {
        Path p = path(name);
        if (!Files.isRegularFile(p) && name.matches("[^/\\\\]{1,8} +\\.[^/\\\\]{1,3}"))
            p = path(name.replaceAll(" +(?=\\.)", ""));
        if (Files.isRegularFile(p)) return p;
        for (String ext : new String[] {".BAS", ".BIN"}) {
            p = path(name + ext);
            if (Files.isRegularFile(p)) return p;
        }
        throw new FileNotFoundException(name);
    }

    private Handle fd(int index) throws IOException {
        if (index < 1 || index > 8 || files[index - 1] == null) throw new IOException("Bad FD");
        return files[index - 1];
    }

    private void closeFd(int index) {
        if (index >= 1 && index <= 8) {
            Handle h = files[index - 1];
            if (h != null)
                try {
                    h.file.close();
                } catch (IOException e) {
                }
            files[index - 1] = null;
        }
    }

    private void closeFiles() {
        for (int i = 1; i <= 8; i++) closeFd(i);
    }

    private void closeSockets() {
        net.close();
        Arrays.fill(sockets, (byte) 0);
    }

    @Override
    public void close() {
        closeFiles();
        closeSockets();
        if (card != null)
            try {
                card.close();
            } catch (IOException e) {
            }
    }

    private String cpcName(Path p) {
        String n = p.getFileName().toString().toUpperCase(Locale.ROOT);
        if (Files.isDirectory(p)) return String.format("%-8.8s.   ", ">" + n);
        int d = n.lastIndexOf('.');
        return String.format(
                "%-8.8s.%-3.3s", d < 0 ? n : n.substring(0, d), d < 0 ? "" : n.substring(d + 1));
    }

    private void catalog() throws IOException {
        directory = new ArrayList<Path>();
        String regex =
                filter.toUpperCase(Locale.ROOT)
                        .replace(".", "\\.")
                        .replace("*", ".*")
                        .replace("?", ".");
        try (DirectoryStream<Path> rows = Files.newDirectoryStream(path(cwd))) {
            for (Path p : rows)
                if (p.toRealPath().startsWith(root)
                        && p.getFileName().toString().toUpperCase(Locale.ROOT).matches(regex))
                    directory.add(p);
        }
        Collections.sort(
                directory,
                (a, b) ->
                        Files.isDirectory(a) != Files.isDirectory(b)
                                ? (Files.isDirectory(a) ? -1 : 1)
                                : M4FAT16.localeCompare(
                                        a.getFileName().toString().toUpperCase(Locale.ROOT),
                                        b.getFileName().toString().toUpperCase(Locale.ROOT)));
        directoryIndex = 0;
    }

    private long folderBytes() throws IOException {
        try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
            return paths.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .mapToLong(
                            p -> {
                                try {
                                    return Files.size(p);
                                } catch (IOException e) {
                                    return 0;
                                }
                            })
                    .sum();
        }
    }

    private void ensureFat() throws IOException {
        if (fat == null) fat = new M4FAT16(root);
    }

    private void syncCard() throws IOException {
        if (sdDirty) {
            fat.syncToFolder();
            sdDirty = false;
        }
    }

    private void storageChanged() throws IOException {
        if (fat != null) {
            fat.rebuild();
            if (card != null) {
                card.seek(0);
                card.write(fat.image);
            }
        }
    }

    public boolean ack() {
        activityListener.run();
        byte[] packet = command.toByteArray();
        command.reset();
        if (packet.length < 3 || (packet[2] & 255) != 0x43) {
            int start = -1;
            for (int i = 0; i + 2 < packet.length; i++)
                if ((packet[i + 2] & 255) == 0x43) {
                    start = i;
                    break;
                }
            packet = start < 0 ? new byte[0] : Arrays.copyOfRange(packet, start, packet.length);
        }
        Arrays.fill(response, (byte) 0);
        offset = 3;
        int cmd = packet.length >= 3 ? word(packet, 1) : 0;
        byte[] p = packet.length >= 3 ? Arrays.copyOfRange(packet, 3, packet.length) : new byte[0];
        int err = 0;
        commandCount++;
        lastCommand = cmd;
        commandCounts.put(cmd, commandCounts.getOrDefault(cmd, 0) + 1);
        if ((cmd >= 0x4301 && cmd <= 0x4312)
                || cmd == 0x4314
                || cmd == 0x4315
                || cmd == 0x431b
                || cmd == 0x4325
                || cmd == 0x432a) soundListener.run();
        try {
            if (Boolean.getBoolean("jemu.m4.trace"))
                System.out.printf("M4 %04X %s%n", cmd, Arrays.toString(p));
            if (cmd != 0x4314 && cmd != 0x4315) syncCard();
            switch (cmd) {
                case 0x43fe:
                    for (int i = 1; i < p.length && u(p, 0) + i - 1 < 256; i++)
                        config[u(p, 0) + i - 1] = p[i];
                    break;
                case 0x4326:
                    outText("M4 JEMU Emulator");
                    break;
                case 0x4324:
                    outText(
                            LocalDateTime.now()
                                    .format(DateTimeFormatter.ofPattern("HH:mm:ss yyyy-MM-dd")));
                    break;
                case 0x4319:
                    nmi = p.length > 0 && p[0] == 0;
                    break;
                case 0x4318:
                case 0x431a:
                case 0x4322:
                case 0x433d:
                    break;
                case 0x4313:
                    outText(cwd);
                    break;
                case 0x4308:
                    {
                        Path dir = path(text(p, 0));
                        if (!Files.isDirectory(dir)) {
                            err = 4;
                            break;
                        }
                        cwd = "/" + root.relativize(dir).toString().replace('\\', '/');
                        break;
                    }
                case 0x4309:
                    outText(
                            "\r\n"
                                    + ((64L * 1024 * 1024 - folderBytes()) / 1024)
                                    + "K free\r\n\r\n");
                    break;
                case 0x4325:
                    filter = text(p, 0);
                    if (filter.isEmpty()) filter = "*";
                    catalog();
                    break;
                case 0x4306:
                    {
                        if (directoryIndex >= directory.size()) {
                            err = 2;
                            break;
                        }
                        Path row = directory.get(directoryIndex++);
                        long size = Files.isDirectory(row) ? 0 : Files.size(row);
                        outText(
                                cpcName(row)
                                        + (Files.isDirectory(row)
                                                ? "  DIR"
                                                : String.format("%5d", Math.min(99999, size))));
                        out16((int) size);
                        break;
                    }
                case 0x4301:
                    {
                        int mode = u(p, 0), slot = (mode & 2) != 0 ? 2 : 1;
                        if ((mode & 128) != 0) {
                            slot = -1;
                            for (int i = 3; i <= 8; i++)
                                if (files[i - 1] == null) {
                                    slot = i;
                                    break;
                                }
                        }
                        if (slot < 0) {
                            err = 18;
                            out(255);
                            out(err);
                            break;
                        }
                        closeFd(slot);
                        boolean write = (mode & 2) != 0;
                        Path file = write ? path(text(p, 1)) : find(text(p, 1));
                        Handle h = new Handle();
                        h.write = write;
                        h.file = new RandomAccessFile(file.toFile(), write ? "rw" : "r");
                        if (write && (mode & 8) != 0) h.file.setLength(0);
                        files[slot - 1] = h;
                        out(slot);
                        out(0);
                        break;
                    }
                case 0x4302:
                case 0x4312:
                    {
                        Handle h = fd(u(p, 0));
                        int count = p.length >= 3 ? word(p, 1) : 1;
                        count =
                                Math.min(
                                        count,
                                        cmd == 0x4312 ? response.length - 8 : response.length - 4);
                        if (cmd == 0x4312) offset = 8;
                        else out(0);
                        int actual = 0;
                        for (int i = 0; i < count; i++) {
                            int value = h.file.read();
                            if (value < 0) {
                                if (cmd == 0x4302) out(0);
                                else {
                                    response[3] = 20;
                                    break;
                                }
                            } else {
                                out(value);
                                actual++;
                            }
                        }
                        if (cmd == 0x4312) {
                            response[4] = (byte) actual;
                            response[5] = (byte) (actual >>> 8);
                        }
                        break;
                    }
                case 0x4303:
                case 0x431b:
                    {
                        Handle h = fd(u(p, 0));
                        if (!h.write) {
                            err = 7;
                            out(err);
                            break;
                        }
                        if (p.length > 1) h.file.write(p, 1, cmd == 0x431b ? 1 : p.length - 1);
                        out(0);
                        break;
                    }
                case 0x4304:
                    {
                        int index = u(p, 0);
                        if (index < 1 || index > 8 || files[index - 1] == null) {
                            err = 9;
                            out(255);
                            break;
                        }
                        boolean written = fd(index).write;
                        closeFd(u(p, 0));
                        if (written) storageChanged();
                        out(0);
                        break;
                    }
                case 0x4305:
                    fd(u(p, 0)).file.seek(dword(p, 1));
                    out(0);
                    break;
                case 0x4307:
                    {
                        RandomAccessFile f = fd(u(p, 0)).file;
                        out(f.getFilePointer() >= f.length() ? 1 : 0);
                        break;
                    }
                case 0x430a:
                    out32(fd(u(p, 0)).file.getFilePointer());
                    break;
                case 0x4311:
                    out32(fd(u(p, 0)).file.length());
                    break;
                case 0x430e:
                    Files.delete(find(text(p, 0)));
                    storageChanged();
                    out(0);
                    break;
                case 0x430f:
                    {
                        String a = text(p, 0);
                        Files.move(path(a), path(text(p, a.length() + 1)));
                        storageChanged();
                        break;
                    }
                case 0x4310:
                    Files.createDirectory(path(text(p, 0)));
                    storageChanged();
                    break;
                case 0x432a:
                    {
                        String a = text(p, 0);
                        Files.copy(find(a), path(text(p, a.length() + 1)));
                        storageChanged();
                        break;
                    }
                case 0x4314:
                    {
                        ensureFat();
                        long sector = dword(p, 0);
                        int count = u(p, 4);
                        if (p.length < 5) {
                            out(3);
                            break;
                        }
                        if (count == 0 || count > 4) {
                            out(4);
                            break;
                        }
                        out(0);
                        for (int i = 0; i < count * 512; i++) {
                            long pos = sector * 512 + i;
                            out(pos < fat.image.length ? fat.image[(int) pos] : 0);
                        }
                        break;
                    }
                case 0x4315:
                    {
                        ensureFat();
                        long position = dword(p, 0) * 512;
                        int count = u(p, 4), bytes = count * 512;
                        if (p.length < 5) {
                            out(3);
                            break;
                        }
                        if (count == 0 || count > 4 || p.length < 5 + bytes) {
                            out(4);
                            break;
                        }
                        if (position + bytes > fat.image.length) {
                            out(1);
                            break;
                        }
                        System.arraycopy(p, 5, fat.image, (int) position, bytes);
                        sdDirty = true;
                        if (card != null) {
                            card.seek(position);
                            card.write(p, 5, bytes);
                        }
                        out(0);
                        break;
                    }
                case 0x43fd:
                    {
                        int address = word(p, 0), count = u(p, 2);
                        for (int i = 0; i < count; i++) out(Math.max(0, readMemory(address + i)));
                        break;
                    }
                case 0x4323:
                    out(network ? 1 : 0);
                    out(0);
                    out(0);
                    out(0);
                    out(0);
                    break;
                case 0x4337:
                    out(184);
                    out(network ? 5 : 0);
                    break;
                case 0x433b:
                    outText("JEMU");
                    outText("");
                    for (int i = 0; i < 4; i++) out(0);
                    break;
                case 0x4321:
                case 0x433c:
                    break;
                case 0x4331:
                case 0x4332:
                case 0x4333:
                case 0x4334:
                case 0x4335:
                case 0x4338:
                case 0x4339:
                case 0x433a:
                    {
                        if (!network) {
                            out(255);
                            err = 255;
                            break;
                        }
                        byte[] reply = net.execute(cmd, p, sockets);
                        for (byte value : reply) out(value & 255);
                        if (reply.length == 1 && (reply[0] & 255) == 255) err = 1;
                        break;
                    }
                case 0x4336:
                    {
                        if (!network) {
                            out(255);
                            err = 255;
                            break;
                        }
                        // The same little-endian IPv4 value is consumed by CONNECT.
                        InetAddress host = null;
                        for (InetAddress candidate : InetAddress.getAllByName(text(p, 0)))
                            if (candidate instanceof Inet4Address) {
                                host = candidate;
                                break;
                            }
                        if (host == null) throw new UnknownHostException("No IPv4 address");
                        byte[] ip = host.getAddress();
                        sockets[0] = 0;
                        sockets[1] = 2;
                        for (int i = 0; i < 4; i++) sockets[4 + i] = ip[3 - i];
                        out(1);
                        break;
                    }
                default:
                    err = 255;
                    break;
            }
        } catch (FileNotFoundException | NoSuchFileException e) {
            err = 4;
            if (cmd == 0x4301) {
                offset = 3;
                out(255);
                out(err);
            }
        } catch (AccessDeniedException | SecurityException e) {
            err = 7;
        } catch (IOException | RuntimeException e) {
            err = 1;
            if (cmd == 0x4336) {
                sockets[0] = (byte) 240;
                sockets[1] = 2;
                offset = 3;
                out(255);
            }
        }

        lastError = err;
        response[0] = (byte) (Math.min(offset, response.length) - 1);
        response[1] = (byte) cmd;
        response[2] = (byte) (cmd >>> 8);
        return nmi;
    }
}
