/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coherent FAT16 sector view of an M4 folder.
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

/**
 * Coherent FAT16 sector view of an M4 folder. Images use a 64MiB card, DOS 8.3 entries and 2KiB
 * clusters. Long names have VFAT directory entries.
 */
final class M4FAT16 {
    private static final int SECTORS = 131072,
            PART = 2048,
            FAT = 2049,
            FAT_SECTORS = 128,
            ROOT = 2305,
            DATA = 2337,
            SPC = 4;

    private static final class Node {
        String name;
        Path path;
        boolean dir;
        byte[] data;
        int cluster, count;
        List<Node> children = new ArrayList<Node>();
    }

    private final Path root;
    byte[] image;
    private int fatStart = FAT,
            fatSectors = FAT_SECTORS,
            rootStart = ROOT,
            dataStart = DATA,
            spc = SPC,
            totalSectors = SECTORS,
            rootEntries = 512,
            fatCount = 2;
    private boolean mounted;
    private final Set<Path> previous = new HashSet<Path>();

    M4FAT16(Path root) throws IOException {
        this.root = root;
        rebuild();
    }

    private static void w16(byte[] b, int at, int value) {
        b[at] = (byte) value;
        b[at + 1] = (byte) (value >>> 8);
    }

    private static int r16(byte[] b, int at) {
        return (b[at] & 255) | (b[at + 1] & 255) << 8;
    }

    private static void w32(byte[] b, int at, long value) {
        for (int i = 0; i < 4; i++) b[at + i] = (byte) (value >>> (8 * i));
    }

    private static int r32(byte[] b, int at) {
        return r16(b, at) | (r16(b, at + 2) << 16);
    }

    M4FAT16(Path root, byte[] raw) throws IOException {
        this.root = root;
        image = raw;
        mounted = true;
        int part = (raw[450] & 255) != 0 ? r32(raw, 454) * 512 : 0;
        if (part < 0 || part + 512 > raw.length || r16(raw, part + 11) != 512)
            throw new IOException("Not a FAT16 SD image");
        spc = raw[part + 13] & 255;
        fatCount = raw[part + 16] & 255;
        fatSectors = r16(raw, part + 22);
        rootEntries = r16(raw, part + 17);
        fatStart = part / 512 + r16(raw, part + 14);
        rootStart = fatStart + fatCount * fatSectors;
        dataStart = rootStart + (rootEntries * 32 + 511) / 512;
        totalSectors = raw.length / 512;
        if (spc == 0 || fatSectors == 0 || dataStart >= totalSectors)
            throw new IOException("Invalid FAT16 image");
        syncToFolder();
    }

    static int localeCompare(String a, String b) {
        String rank =
                " _-,;:!?.'\"()[]{}@*/\\&#%`^+<=>|~$0123456789aAbBcCdDeEfFgGhHiIjJkKlLmMnNoOpPqQrRsStTuUvVwWxXyYzZ";
        for (int i = 0; i < Math.min(a.length(), b.length()); i++) {
            int x = rank.indexOf(a.charAt(i)), y = rank.indexOf(b.charAt(i));
            if (x < 0 || y < 0) return java.text.Collator.getInstance(Locale.US).compare(a, b);
            if (x != y) return Integer.compare(x, y);
        }
        return Integer.compare(a.length(), b.length());
    }

    private Node tree(Path path) throws IOException {
        Node n = new Node();
        n.path = path;
        n.name = path.getFileName().toString().trim().toUpperCase(Locale.ROOT);
        n.dir = Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS);
        if (Files.isSymbolicLink(path))
            throw new IOException("M4 card does not follow symbolic links");
        if (n.dir) {
            try (DirectoryStream<Path> rows = Files.newDirectoryStream(path)) {
                for (Path p : rows) if (!Files.isSymbolicLink(p)) n.children.add(tree(p));
            }
            Collections.sort(n.children, (a, b) -> localeCompare(a.name, b.name));
        } else {
            long size = Files.size(path);
            if (size > 64 * 1024 * 1024) throw new IOException("File exceeds M4 card capacity");
            n.data = Files.readAllBytes(path);
            previous.add(path);
        }
        return n;
    }

    void rebuild() throws IOException {
        previous.clear();
        Node top = tree(root);
        if (!mounted) {
            image = new byte[SECTORS * 512];
            image[446 + 4] = 6;
            w32(image, 446 + 8, PART);
            w32(image, 446 + 12, SECTORS - PART);
            image[510] = 85;
            image[511] = (byte) 170;
            int b = PART * 512;
            image[b] = (byte) 0xeb;
            image[b + 1] = 60;
            image[b + 2] = (byte) 0x90;
            System.arraycopy("JAMSI   ".getBytes(StandardCharsets.US_ASCII), 0, image, b + 3, 8);
            w16(image, b + 11, 512);
            image[b + 13] = SPC;
            w16(image, b + 14, 1);
            image[b + 16] = 2;
            w16(image, b + 17, 512);
            w16(image, b + 19, 0);
            w32(image, b + 32, SECTORS - PART);
            image[b + 21] = (byte) 248;
            w16(image, b + 22, FAT_SECTORS);
            w32(image, b + 28, PART);
            image[b + 36] = (byte) 128;
            image[b + 38] = 41;
            w32(image, b + 39, 0x19840001);
            w16(image, b + 24, 63);
            w16(image, b + 26, 255);
            System.arraycopy(
                    "JAMSI M4   FAT16   ".getBytes(StandardCharsets.US_ASCII),
                    0,
                    image,
                    b + 43,
                    19);
            image[b + 510] = 85;
            image[b + 511] = (byte) 170;
        }
        Arrays.fill(image, fatStart * 512, (dataStart) * 512, (byte) 0);
        fat(0, 0xfff8);
        fat(1, 0xffff);
        List<Node> nodes = new ArrayList<Node>();
        flatten(top, nodes);
        Collections.sort(nodes, (a, c) -> localeCompare(relative(a), relative(c)));
        int[] next = {2};
        for (Node n : nodes) if (n != top) allocateOne(n, next);
        writeDirectory(top, 0);
    }

    private int entries(Node n) {
        int count = 2;
        for (Node c : n.children) count += 1 + (c.name.length() + 12) / 13;
        return count + 1;
    }

    private void fat(int cluster, int value) {
        for (int f = 0; f < fatCount; f++)
            w16(image, (fatStart + f * fatSectors) * 512 + cluster * 2, value);
    }

    private int clusterAddress(int cluster) {
        return (dataStart + (cluster - 2) * spc) * 512;
    }

    private String relative(Node node) {
        return "/"
                + root.relativize(node.path)
                        .toString()
                        .replace('\\', '/')
                        .trim()
                        .toUpperCase(Locale.ROOT);
    }

    private void flatten(Node node, List<Node> out) {
        out.add(node);
        for (Node child : node.children) flatten(child, out);
    }

    private void allocateOne(Node c, int[] next) throws IOException {
        c.count =
                Math.max(
                        1,
                        ((c.dir ? entries(c) * 32 : c.data.length) + spc * 512 - 1) / (spc * 512));
        c.cluster = next[0];
        next[0] += c.count;
        if (dataStart + (next[0] - 2) * spc > totalSectors)
            throw new IOException("M4 FAT16 card capacity exceeded");
        for (int i = 0; i < c.count; i++)
            fat(c.cluster + i, i == c.count - 1 ? 65535 : c.cluster + i + 1);
        if (!c.dir) System.arraycopy(c.data, 0, image, clusterAddress(c.cluster), c.data.length);
    }

    private String sanitize(String value, String fallback) {
        String s = value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9$%'-_@~`!(){}^#&]", "_");
        if (s.isEmpty()) s = fallback;
        return s.replaceFirst("^\\.+", "").replaceFirst("\\.+$", "");
    }

    private byte[] shortName(String name, Set<String> used) {
        int dot = name.lastIndexOf('.');
        String base = sanitize(dot < 0 ? name : name.substring(0, dot), "FILE"),
                ext = sanitize(dot < 0 ? "" : name.substring(dot + 1), "");
        boolean simple =
                base.matches("[A-Z0-9$%'-_@~`!(){}^#&]{1,8}")
                        && (ext.isEmpty() || ext.matches("[A-Z0-9$%'-_@~`!(){}^#&]{1,3}"))
                        && name.equals(name.toUpperCase(Locale.ROOT));
        String candidate = String.format("%-8.8s%-3.3s", base, ext);
        int n = 1;
        while (!simple || used.contains(candidate)) {
            String suffix = "~" + n;
            candidate =
                    String.format(
                            "%-8.8s%-3.3s",
                            base.substring(
                                            0,
                                            Math.min(
                                                    base.length(),
                                                    Math.max(1, 8 - suffix.length())))
                                    + suffix,
                            ext);
            if (!used.contains(candidate)) break;
            n++;
        }
        used.add(candidate);
        return candidate.getBytes(StandardCharsets.ISO_8859_1);
    }

    private boolean needsLfn(String name) {
        int dot = name.lastIndexOf('.');
        return !name.equals(name.toUpperCase(Locale.ROOT))
                || (dot < 0 ? name.length() : dot) > 8
                || (dot >= 0 && name.length() - dot - 1 > 3)
                || name.matches(".*[^A-Za-z0-9$%'-_@~`!(){}^#&.].*");
    }

    private void entry(int at, byte[] name, int attr, int cluster, int size) {
        System.arraycopy(name, 0, image, at, 11);
        image[at + 11] = (byte) attr;
        java.time.ZonedDateTime now =
                java.time.Instant.ofEpochMilli(
                                Long.getLong("jemu.m4.imageEpochMs", System.currentTimeMillis()))
                        .atZone(java.time.ZoneId.systemDefault());
        int time = (now.getHour() << 11) | (now.getMinute() << 5) | (now.getSecond() / 2),
                date =
                        ((now.getYear() - 1980) << 9)
                                | (now.getMonthValue() << 5)
                                | now.getDayOfMonth();
        w16(image, at + 14, time);
        w16(image, at + 16, date);
        w16(image, at + 22, time);
        w16(image, at + 24, date);
        w16(image, at + 26, cluster);
        w32(image, at + 28, size);
    }

    private void writeDirectory(Node node, int parent) throws IOException {
        int at = node.cluster == 0 ? rootStart * 512 : clusterAddress(node.cluster),
                limit =
                        node.cluster == 0
                                ? rootStart * 512 + rootEntries * 32
                                : at + node.count * spc * 512;
        if (node.cluster != 0) {
            entry(at, ".          ".getBytes(StandardCharsets.US_ASCII), 16, node.cluster, 0);
            entry(at + 32, "..         ".getBytes(StandardCharsets.US_ASCII), 16, parent, 0);
            at += 64;
        }
        Collections.sort(
                node.children,
                (a, b) -> a.dir == b.dir ? localeCompare(a.name, b.name) : a.dir ? -1 : 1);
        Set<String> used = new HashSet<String>();
        for (Node c : node.children) {
            byte[] shortName = shortName(c.name, used);
            int checksum = 0;
            for (byte v : shortName)
                checksum = (((checksum & 1) << 7) + (checksum >>> 1) + (v & 255)) & 255;
            int parts = needsLfn(c.name) ? (c.name.length() + 12) / 13 : 0;
            for (int part = parts; part >= 1; part--) {
                if (at + 32 > limit) throw new IOException("M4 directory full");
                Arrays.fill(image, at, at + 32, (byte) 255);
                image[at] = (byte) (part | (part == parts ? 64 : 0));
                image[at + 11] = 15;
                image[at + 13] = (byte) checksum;
                int[] positions = {1, 3, 5, 7, 9, 14, 16, 18, 20, 22, 24, 28, 30};
                for (int i = 0; i < 13; i++) {
                    int pos = (part - 1) * 13 + i;
                    if (pos >= c.name.length()) {
                        w16(image, at + positions[i], 0);
                        break;
                    }
                    w16(image, at + positions[i], c.name.charAt(pos) & 255);
                }
                at += 32;
            }
            if (at + 32 > limit) throw new IOException("M4 directory full");
            entry(at, shortName, c.dir ? 16 : 32, c.cluster, c.dir ? 0 : c.data.length);
            at += 32;
            if (c.dir) writeDirectory(c, node.cluster);
        }
    }

    private byte[] chain(int cluster, int fatOffset, int dataOffset, int spc) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Set<Integer> seen = new HashSet<Integer>();
        while (cluster >= 2 && cluster < 0xfff8) {
            if (!seen.add(cluster)) throw new IOException("Cyclic FAT chain");
            int at = dataOffset + (cluster - 2) * spc * 512;
            if (at < 0
                    || at + spc * 512 > image.length
                    || fatOffset + cluster * 2 + 2 > image.length)
                throw new IOException("Invalid FAT cluster");
            out.write(image, at, spc * 512);
            cluster = r16(image, fatOffset + cluster * 2);
        }
        return out.toByteArray();
    }

    void syncToFolder() throws IOException {
        int part = (image[446 + 4] & 255) != 0 ? r32(image, 454) * 512 : 0;
        if (part < 0 || part + 512 > image.length || r16(image, part + 11) != 512)
            throw new IOException("Invalid M4 FAT16 boot sector");
        int spc = image[part + 13] & 255,
                fats = image[part + 16] & 255,
                reserved = r16(image, part + 14),
                fatSize = r16(image, part + 22),
                rootSize = r16(image, part + 17) * 32;
        if (spc == 0 || fatSize == 0 || fats == 0) throw new IOException("Invalid FAT16 geometry");
        int fat = part + reserved * 512,
                dir = fat + fats * fatSize * 512,
                data = dir + ((rootSize + 511) / 512) * 512;
        if (data > image.length) throw new IOException("Invalid FAT16 layout");
        Map<Path, byte[]> incoming = new LinkedHashMap<Path, byte[]>();
        Set<Integer> visited = new HashSet<Integer>();
        readDirectory(
                Arrays.copyOfRange(image, dir, dir + rootSize),
                root,
                fat,
                data,
                spc,
                incoming,
                visited,
                0);
        // Parse completely before changing files. Only previously exported files are deleted.
        for (Map.Entry<Path, byte[]> e : incoming.entrySet()) {
            Path path = e.getKey();
            if (e.getValue() == null) Files.createDirectories(path);
            else {
                Files.createDirectories(path.getParent());
                Files.write(path, e.getValue());
            }
        }
        for (Path old : previous)
            if (!incoming.containsKey(old) && Files.isRegularFile(old, LinkOption.NOFOLLOW_LINKS))
                Files.delete(old);
        previous.clear();
        for (Map.Entry<Path, byte[]> e : incoming.entrySet())
            if (e.getValue() != null) previous.add(e.getKey());
    }

    private void readDirectory(
            byte[] bytes,
            Path parent,
            int fat,
            int data,
            int spc,
            Map<Path, byte[]> files,
            Set<Integer> visited,
            int depth)
            throws IOException {
        if (depth > 32) throw new IOException("M4 directory nesting exceeded");
        String[] lfn = new String[21];
        for (int at = 0; at + 32 <= bytes.length; at += 32) {
            int first = bytes[at] & 255, attr = bytes[at + 11] & 255;
            if (first == 0) break;
            if (first == 229) {
                Arrays.fill(lfn, null);
                continue;
            }
            if (attr == 15) {
                int n = first & 31;
                if (n < 1 || n > 20) continue;
                int[] pos = {1, 3, 5, 7, 9, 14, 16, 18, 20, 22, 24, 28, 30};
                StringBuilder text = new StringBuilder();
                for (int p : pos) {
                    int c = r16(bytes, at + p);
                    if (c == 0 || c == 65535) break;
                    text.append((char) c);
                }
                lfn[n] = text.toString();
                continue;
            }
            StringBuilder name = new StringBuilder();
            for (int i = 1; i < lfn.length && lfn[i] != null; i++) name.append(lfn[i]);
            Arrays.fill(lfn, null);
            if (name.length() == 0) {
                String base = new String(bytes, at, 8, StandardCharsets.US_ASCII).trim(),
                        ext = new String(bytes, at + 8, 3, StandardCharsets.US_ASCII).trim();
                name.append(base).append(ext.isEmpty() ? "" : "." + ext);
            }
            if (name.toString().equals(".") || name.toString().equals("..") || (attr & 8) != 0)
                continue;
            Path path = parent.resolve(name.toString()).normalize();
            if (!path.startsWith(root)
                    || name.indexOf("/") >= 0
                    || name.indexOf("\\") >= 0
                    || Files.isSymbolicLink(path)) throw new IOException("Invalid FAT filename");
            int cluster = r16(bytes, at + 26);
            if ((attr & 16) != 0) {
                if (cluster < 2 || !visited.add(cluster))
                    throw new IOException("Invalid directory chain");
                files.put(path, null);
                readDirectory(
                        chain(cluster, fat, data, spc),
                        path,
                        fat,
                        data,
                        spc,
                        files,
                        visited,
                        depth + 1);
            } else {
                int size = r32(bytes, at + 28);
                byte[] content = size == 0 ? new byte[0] : chain(cluster, fat, data, spc);
                if (size < 0 || size > content.length)
                    throw new IOException("Invalid FAT file size");
                files.put(path, Arrays.copyOf(content, size));
            }
        }
    }
}
