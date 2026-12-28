/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Builds and reads standard 720 KiB FAT12/EXDOS disks.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.enterprise;

import com.github.junrar.Archive;
import com.github.junrar.exception.RarException;
import com.github.junrar.rarfile.FileHeader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Builds and reads standard 720 KiB FAT12/EXDOS disks. */
public final class EnterpriseVirtualDisk {
    private static final int SECTOR_SIZE = 512;
    private static final int TOTAL_SECTORS = 1440;
    private static final int SECTORS_PER_CLUSTER = 2;
    private static final int FAT_SECTORS = 3;
    private static final int ROOT_ENTRIES = 112;
    private static final int ROOT_SECTORS = 7;
    private static final int DATA_SECTOR = 1 + FAT_SECTORS * 2 + ROOT_SECTORS;

    /** A file that goes onto (or comes off) a virtual disk. */
    public static final class HostFile {
        final String name;
        final byte[] data;

        public HostFile(String name, byte[] data) {
            this.name = name;
            this.data = data;
        }

        public String name() {
            return name;
        }

        public byte[] data() {
            return data;
        }
    }

    /** Files contained in a ZIP archive; nested .dsk/.img entries are unpacked. */
    public static List<HostFile> filesFromZip(Path path) throws IOException {
        List<HostFile> files = new ArrayList<HostFile>();
        try (InputStream in = Files.newInputStream(path);
                ZipInputStream zip = new ZipInputStream(in)) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.isDirectory()) continue;
                byte[] content = readEntry(zip, entry.getName());
                addArchiveContent(files, entry.getName(), content);
            }
        }
        return files;
    }

    /** Files contained in a RAR archive; nested .dsk/.img entries are unpacked. */
    public static List<HostFile> filesFromRar(Path path) throws IOException {
        try (Archive archive = new Archive(path.toFile())) {
            List<HostFile> files = new ArrayList<HostFile>();
            for (FileHeader header : archive.getFileHeaders()) {
                if (header.isDirectory()) continue;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                archive.extractFile(header, out);
                addArchiveContent(files, header.getFileName(), out.toByteArray());
            }
            return files;
        } catch (RarException ex) {
            throw new IOException("Cannot extract RAR: " + ex.getMessage(), ex);
        }
    }

    private static byte[] readEntry(InputStream in, String name) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) >= 0; ) {
            out.write(buffer, 0, n);
            if (out.size() > 720 * 1024) {
                throw new IOException("Archive entry too large: " + name);
            }
        }
        return out.toByteArray();
    }

    /** A .dsk/.img inside an archive contributes its files, not itself. */
    private static void addArchiveContent(List<HostFile> files, String name, byte[] content)
            throws IOException {
        String lower = name.toLowerCase(Locale.ROOT);
        if ((lower.endsWith(".dsk") || lower.endsWith(".img"))
                && content.length >= DATA_SECTOR * SECTOR_SIZE) {
            files.addAll(read(content));
        } else {
            files.add(new HostFile(name, content));
        }
    }

    static byte[] fromZip(Path path) throws IOException {
        return build(filesFromZip(path));
    }

    static byte[] fromRar(Path path) throws IOException {
        return build(filesFromRar(path));
    }

    static byte[] fromSingleFile(String name, byte[] data) throws IOException {
        List<HostFile> files = new ArrayList<HostFile>();
        files.add(new HostFile(name, data));
        return build(files);
    }

    /** Reads all files from a FAT12 disk image of the layout {@link #build} writes. */
    public static List<HostFile> read(byte[] d) throws IOException {
        if (d.length < DATA_SECTOR * SECTOR_SIZE) {
            throw new IOException("Not a disk image (too small)");
        }
        int fatSectors = (d[22] & 0xff) | (d[23] & 0xff) << 8;
        int rootEntries = (d[17] & 0xff) | (d[18] & 0xff) << 8;
        int sectorsPerCluster = d[13] & 0xff;
        if (fatSectors <= 0 || rootEntries <= 0 || sectorsPerCluster <= 0) {
            throw new IOException("Not a FAT12 disk image");
        }
        int clusterBytes = sectorsPerCluster * SECTOR_SIZE;
        byte[] fat = new byte[fatSectors * SECTOR_SIZE];
        System.arraycopy(d, SECTOR_SIZE, fat, 0, fat.length);
        int rootOffset = (1 + fatSectors * 2) * SECTOR_SIZE;
        int rootSectors = (rootEntries * 32 + SECTOR_SIZE - 1) / SECTOR_SIZE;
        int dataOffset = (rootOffset / SECTOR_SIZE + rootSectors) * SECTOR_SIZE;

        List<HostFile> files = new ArrayList<HostFile>();
        for (int i = 0; i < rootEntries; i++) {
            int e = rootOffset + i * 32;
            int first = d[e];
            if (first == 0) {
                break;
            }
            if (first == 0xe5 || (d[e + 11] & 0x10) != 0) {
                continue; /* deleted or subdirectory */
            }
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < 8; k++) sb.append((char) d[e + k]);
            String base = sb.toString().trim();
            sb.setLength(0);
            for (int k = 8; k < 11; k++) sb.append((char) d[e + k]);
            String ext = sb.toString().trim();
            String name = ext.isEmpty() ? base : base + "." + ext;
            int size =
                    (d[e + 28] & 0xff)
                            | (d[e + 29] & 0xff) << 8
                            | (d[e + 30] & 0xff) << 16
                            | (d[e + 31] & 0xff) << 24;
            int cluster = (d[e + 26] & 0xff) | (d[e + 27] & 0xff) << 8;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            while (cluster >= 2 && cluster < 0xff0 && out.size() < size) {
                int at = dataOffset + (cluster - 2) * clusterBytes;
                if (at + clusterBytes > d.length) {
                    throw new IOException("Corrupt cluster chain in " + name);
                }
                out.write(d, at, Math.min(clusterBytes, size - out.size()));
                int p = cluster + (cluster >> 1);
                int v = (fat[p] & 0xff) | (fat[p + 1] & 0xff) << 8;
                cluster = ((cluster & 1) == 0) ? (v & 0xfff) : (v >> 4);
            }
            if (out.size() != size) {
                throw new IOException("Truncated file " + name);
            }
            files.add(new HostFile(name, out.toByteArray()));
        }
        return files;
    }

    public static byte[] build(List<HostFile> files) throws IOException {
        if (files.isEmpty()) throw new IOException("Archive contains no files");
        if (files.size() > ROOT_ENTRIES) throw new IOException("Too many archive files");
        byte[] disk = new byte[TOTAL_SECTORS * SECTOR_SIZE];
        writeBootSector(disk);

        byte[] fat = new byte[FAT_SECTORS * SECTOR_SIZE];
        fat[0] = (byte) 0xf9;
        fat[1] = (byte) 0xff;
        fat[2] = (byte) 0xff;
        int nextCluster = 2;
        int rootOffset = (1 + FAT_SECTORS * 2) * SECTOR_SIZE;
        int dataOffset = DATA_SECTOR * SECTOR_SIZE;
        Set<String> names = new HashSet<String>();

        for (int fileIndex = 0; fileIndex < files.size(); fileIndex++) {
            HostFile file = files.get(fileIndex);
            String dosName = uniqueDosName(file.name, names);
            int clusters = Math.max(1, (file.data.length + 1023) / 1024);
            int firstCluster = nextCluster;
            if (dataOffset + (nextCluster - 2 + clusters) * 1024 > disk.length) {
                throw new IOException("Archive contents exceed a 720 KiB disk");
            }
            for (int i = 0; i < clusters; i++) {
                int cluster = nextCluster++;
                setFat12(fat, cluster, i + 1 == clusters ? 0xfff : cluster + 1);
            }
            int target = dataOffset + (firstCluster - 2) * 1024;
            System.arraycopy(file.data, 0, disk, target, file.data.length);

            int entry = rootOffset + fileIndex * 32;
            byte[] nameBytes = dosName.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            System.arraycopy(nameBytes, 0, disk, entry, 11);
            disk[entry + 11] = 0x20;
            put16(disk, entry + 26, firstCluster);
            put32(disk, entry + 28, file.data.length);
        }
        System.arraycopy(fat, 0, disk, SECTOR_SIZE, fat.length);
        System.arraycopy(fat, 0, disk, (1 + FAT_SECTORS) * SECTOR_SIZE, fat.length);
        return disk;
    }

    private static String uniqueDosName(String source, Set<String> used) {
        source = source.replace('\\', '/');
        int slash = source.lastIndexOf('/');
        if (slash >= 0) source = source.substring(slash + 1);
        int dot = source.lastIndexOf('.');
        String base = dot > 0 ? source.substring(0, dot) : source;
        String ext = dot > 0 ? source.substring(dot + 1) : "";
        base = clean(base, 8);
        ext = clean(ext, 3);
        if (base.isEmpty()) base = "FILE";
        String candidate = pad(base, 8) + pad(ext, 3);
        for (int n = 1; used.contains(candidate); n++) {
            String suffix = "~" + n;
            candidate = pad(clean(base, 8 - suffix.length()) + suffix, 8) + pad(ext, 3);
        }
        used.add(candidate);
        return candidate;
    }

    private static String clean(String value, int max) {
        StringBuilder b = new StringBuilder();
        for (char c : value.toUpperCase(Locale.ROOT).toCharArray()) {
            if ((c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || "!#$%&'()-@^_`{}~".indexOf(c) >= 0) b.append(c);
            if (b.length() == max) break;
        }
        return b.toString();
    }

    private static String pad(String value, int length) {
        StringBuilder b = new StringBuilder(value);
        while (b.length() < length) b.append(' ');
        return b.toString();
    }

    private static void writeBootSector(byte[] d) {
        d[0] = (byte) 0xeb;
        d[1] = 0x3c;
        d[2] = (byte) 0x90;
        putAscii(d, 3, "JEMU EP ");
        put16(d, 11, SECTOR_SIZE);
        d[13] = SECTORS_PER_CLUSTER;
        put16(d, 14, 1);
        d[16] = 2;
        put16(d, 17, ROOT_ENTRIES);
        put16(d, 19, TOTAL_SECTORS);
        d[21] = (byte) 0xf9;
        put16(d, 22, FAT_SECTORS);
        put16(d, 24, 9);
        put16(d, 26, 2);
        d[510] = 0x55;
        d[511] = (byte) 0xaa;
    }

    private static void setFat12(byte[] fat, int cluster, int value) {
        int p = cluster + (cluster >> 1);
        if ((cluster & 1) == 0) {
            fat[p] = (byte) value;
            fat[p + 1] = (byte) ((fat[p + 1] & 0xf0) | ((value >> 8) & 0x0f));
        } else {
            fat[p] = (byte) ((fat[p] & 0x0f) | ((value << 4) & 0xf0));
            fat[p + 1] = (byte) (value >> 4);
        }
    }

    private static void putAscii(byte[] b, int p, String s) {
        byte[] a = s.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        System.arraycopy(a, 0, b, p, a.length);
    }

    private static void put16(byte[] b, int p, int n) {
        b[p] = (byte) n;
        b[p + 1] = (byte) (n >>> 8);
    }

    private static void put32(byte[] b, int p, int n) {
        put16(b, p, n);
        put16(b, p + 2, n >>> 16);
    }
}
