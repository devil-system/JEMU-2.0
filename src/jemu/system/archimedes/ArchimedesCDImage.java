/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Read-only single data-track CD image, using sector offsets rather than loading
 *               the image.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.archimedes;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
/** Read-only single data-track CD image, using sector offsets rather than loading the image. */
final class ArchimedesCDImage implements AutoCloseable {
    final String path;
    final int sectorSize, dataOffset, sectors;
    private final RandomAccessFile file;
    private final long start;

    ArchimedesCDImage(String name) throws IOException {
        Path source = Paths.get(name).toAbsolutePath();
        path = source.toString();
        Path data = source;
        int size = 2048, offset = 0;
        long begin = 0;
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".cue")) {
            String text =
                    new String(Files.readAllBytes(source), java.nio.charset.StandardCharsets.UTF_8);
            Matcher f =
                    Pattern.compile("(?im)^\\s*FILE\\s+\"([^\"]+)\"\\s+BINARY\\s*$").matcher(text);
            if (!f.find()) throw new IOException("CUE needs one BINARY file");
            data = source.getParent().resolve(f.group(1));
            if (f.find()) throw new IOException("Multi-file CUE not supported yet");
            Matcher t = Pattern.compile("(?im)^\\s*TRACK\\s+\\d+\\s+(\\S+)").matcher(text);
            if (!t.find()) throw new IOException("CUE has no track");
            String mode = t.group(1);
            if (t.find()) throw new IOException("Multi-track CD not supported yet");
            if (mode.equalsIgnoreCase("MODE1/2352")) {
                size = 2352;
                offset = 16;
            } else if (!mode.equalsIgnoreCase("MODE1/2048"))
                throw new IOException("Unsupported CUE track: " + mode);
            Matcher index =
                    Pattern.compile("(?im)^\\s*INDEX\\s+01\\s+(\\d+):(\\d+):(\\d+)").matcher(text);
            if (!index.find()) throw new IOException("CUE needs INDEX 01");
            begin =
                    ((Integer.parseInt(index.group(1)) * 60L + Integer.parseInt(index.group(2)))
                                            * 75
                                    + Integer.parseInt(index.group(3)))
                            * size;
        } else if (lower.endsWith(".bin")) {
            size = 2352;
            offset = 16;
        } else if (!lower.endsWith(".iso"))
            throw new IOException("Use CUE, BIN or ISO for a data CD");
        RandomAccessFile opened = new RandomAccessFile(data.toFile(), "r");
        try {
            long length = opened.length() - begin;
            if (length <= 0 || length % size != 0 || length / size > Integer.MAX_VALUE)
                throw new IOException("Invalid CD sector length");
            sectors = (int) (length / size);
            sectorSize = size;
            dataOffset = offset;
            start = begin;
            file = opened;
            byte[] probe = new byte[2048];
            read(16, probe, false);
            if (probe[1] != 'C'
                    || probe[2] != 'D'
                    || probe[3] != '0'
                    || probe[4] != '0'
                    || probe[5] != '1')
                throw new IOException("No ISO9660 descriptor in data track");
        } catch (IOException e) {
            opened.close();
            throw e;
        }
    }

    void read(int lba, byte[] out, boolean raw) throws IOException {
        if (lba < 0 || lba >= sectors) throw new IOException("CD sector outside track");
        if (raw && sectorSize != 2352) throw new IOException("Raw CD read needs BIN/CUE");
        file.seek(start + (long) lba * sectorSize + (raw ? 0 : dataOffset));
        file.readFully(out, 0, raw ? 2352 : 2048);
    }

    public void close() throws IOException {
        file.close();
    }
}
