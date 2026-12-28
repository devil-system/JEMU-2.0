/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Creates a data disk in the reference's 800K/780K A5105 SCPX format.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a5105;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Creates a data disk in the reference's 800K/780K A5105 SCPX format. */
public final class A5105DiskBuilder {
    private static final int DATA = 2 * 2 * 5 * 1024, BLOCK = 2048, DIRECTORY = 4096;

    private A5105DiskBuilder() {}

    public static byte[] fromZip(File source) throws IOException {
        byte[] raw = new byte[819200];
        Arrays.fill(raw, (byte) 0xe5);
        int nextBlock = 2, entry = 0;
        Set<String> names = new HashSet<String>();
        try (ZipFile zip = new ZipFile(source)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry file = entries.nextElement();
                if (file.isDirectory()) continue;
                String path = file.getName().replace('\\', '/');
                String name = path.substring(path.lastIndexOf('/') + 1).toUpperCase(Locale.ROOT);
                int dot = name.lastIndexOf('.');
                String stem = dot < 0 ? name : name.substring(0, dot),
                        ext = dot < 0 ? "" : name.substring(dot + 1);
                if (!stem.matches("[A-Z0-9_!#$%&'()@^`{}~-]{1,8}")
                        || !ext.matches("[A-Z0-9_!#$%&'()@^`{}~-]{0,3}"))
                    throw new IOException("Not an SCPX 8.3 filename: " + name);
                if (!names.add(name)) throw new IOException("Duplicate disk filename: " + name);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                try (InputStream in = zip.getInputStream(file)) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (out.size() + n > raw.length - DATA - DIRECTORY)
                            throw new IOException("File exceeds disk capacity: " + name);
                        out.write(buf, 0, n);
                    }
                }
                byte[] bytes = out.toByteArray();
                int pos = 0, extent = 0;
                do {
                    if (entry >= DIRECTORY / 32) throw new IOException("SCPX directory full");
                    int count = Math.min(16384, bytes.length - pos),
                            blocks = (count + BLOCK - 1) / BLOCK;
                    if (DATA + (nextBlock + blocks) * BLOCK > raw.length)
                        throw new IOException("SCPX disk full");
                    int at = DATA + entry++ * 32;
                    Arrays.fill(raw, at, at + 32, (byte) 0);
                    Arrays.fill(raw, at + 1, at + 12, (byte) ' ');
                    for (int i = 0; i < stem.length(); i++) raw[at + 1 + i] = (byte) stem.charAt(i);
                    for (int i = 0; i < ext.length(); i++) raw[at + 9 + i] = (byte) ext.charAt(i);
                    raw[at + 12] = (byte) (extent & 31);
                    raw[at + 14] = (byte) (extent >> 5);
                    raw[at + 15] = (byte) ((count + 127) / 128);
                    for (int i = 0; i < blocks; i++) {
                        raw[at + 16 + i * 2] = (byte) nextBlock;
                        raw[at + 17 + i * 2] = (byte) (nextBlock >> 8);
                        int n = Math.min(BLOCK, bytes.length - pos);
                        int dest = DATA + nextBlock++ * BLOCK;
                        Arrays.fill(raw, dest, dest + BLOCK, (byte) 0x1a);
                        System.arraycopy(bytes, pos, raw, dest, n);
                        pos += n;
                    }
                    extent++;
                } while (pos < bytes.length);
            }
        }
        if (names.isEmpty()) throw new IOException("ZIP contains no files");
        return A5105Disks.decode("SCPX.img", raw);
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2)
            throw new IllegalArgumentException("Usage: A5105DiskBuilder source.zip target.dsk");
        byte[] disk = fromZip(new File(args[0]));
        java.nio.file.Files.write(
                java.nio.file.Paths.get(args[1]),
                disk,
                java.nio.file.StandardOpenOption.CREATE_NEW);
        System.out.println("Created SCPX data disk: " + args[1] + " (" + disk.length + " bytes)");
    }
}
