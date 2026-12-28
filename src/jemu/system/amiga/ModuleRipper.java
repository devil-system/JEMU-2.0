/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Extracts conventional ProTracker compatible modules from the Amiga RAM.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Extracts conventional ProTracker compatible modules from the Amiga RAM.
 *
 * <p>The scanner intentionally works on the live Amiga address ranges instead of looking for files
 * on the mounted disks. Demos and games often unpack their music into Chip or Fast RAM and never
 * keep a MOD file around.
 */
final class ModuleRipper {

    static final String OUTPUT_DIR = jemu.util.RomFiles.systemDirectory("a500") + "/modules";

    private static final int HEADER_SIZE = 1084;
    private static final int SIGNATURE_OFFSET = 1080;
    private static final int MAX_PATTERNS = 128;
    private static final int MAX_MODULE_SIZE = 8 * 1024 * 1024;

    private ModuleRipper() {}

    static Result scan(AmigaMachine amiga) throws IOException {
        Gary gary = amiga.getGary();
        List<MemoryRange> ranges = new ArrayList<>();

        int chipSize = gary.getChipRamSize();
        if (chipSize > 0) {
            // DMA sees physical chip RAM even while the Kickstart overlay is
            // active, therefore a ripper must do the same.
            ranges.add(new MemoryRange("Chip RAM", 0, gary.getChipRam(), chipSize));
        }

        int slowSize = gary.getSlowRamSize();
        if (slowSize > 0) {
            ranges.add(
                    new MemoryRange(
                            "Slow RAM", 0xC00000, new GaryMemory(gary, 0xC00000), slowSize));
        }

        int fastSize = gary.getFastRamSize();
        int fastBase = gary.getFastRamBase();
        if (fastSize > 0 && fastBase != 0) {
            ranges.add(
                    new MemoryRange(
                            "Fast RAM", fastBase, new GaryMemory(gary, fastBase), fastSize));
        }

        File outputDir = new File(OUTPUT_DIR);
        if (!outputDir.exists() && !outputDir.mkdirs()) {
            throw new IOException("Cannot create module directory: " + outputDir.getPath());
        }

        List<File> files = new ArrayList<>();
        Set<Integer> seenStarts = new HashSet<>();
        int scannedBytes = 0;
        for (MemoryRange range : ranges) {
            scannedBytes += range.length;
            scanRange(range, outputDir, files, seenStarts);
        }
        return new Result(files, scannedBytes);
    }

    private static void scanRange(
            MemoryRange range, File outputDir, List<File> files, Set<Integer> seenStarts)
            throws IOException {
        for (int signature = SIGNATURE_OFFSET; signature <= range.length - 4; signature++) {
            int channels = channelsForSignature(range, signature);
            if (channels == 0) {
                continue;
            }

            int start = signature - SIGNATURE_OFFSET;
            int address = range.baseAddress + start;
            if (!seenStarts.add(address)) {
                continue;
            }

            ModuleInfo module = validate(range, start, channels);
            if (module == null) {
                continue;
            }
            files.add(writeModule(range, module, outputDir, files.size() + 1));
        }
    }

    private static int channelsForSignature(MemoryRange range, int offset) {
        int a = range.get(offset);
        int b = range.get(offset + 1);
        int c = range.get(offset + 2);
        int d = range.get(offset + 3);
        if ((a == 'M' && b == '.' && c == 'K' && d == '.')
                || (a == 'M' && b == '!' && c == 'K' && d == '!')
                || (a == 'M' && b == '&' && c == 'K' && d == '!')
                || (a == 'N' && b == '.' && c == 'T' && d == '.')
                || (a == 'F' && b == 'L' && c == 'T' && d == '4')) {
            return 4;
        }
        if (a == 'F' && b == 'L' && c == 'T' && d == '8') {
            return 8;
        }
        if (a >= '1' && a <= '9' && b == 'C' && c == 'H' && d == 'N') {
            return a - '0';
        }
        if (a >= '1' && a <= '3' && b >= '0' && b <= '2' && c == 'C' && d == 'H') {
            return (a - '0') * 10 + (b - '0');
        }
        return 0;
    }

    private static ModuleInfo validate(MemoryRange range, int start, int channels) {
        if (start < 0 || start + HEADER_SIZE > range.length || channels < 1 || channels > 32) {
            return null;
        }

        long sampleBytes = 0;
        for (int sample = 0; sample < 31; sample++) {
            int sampleHeader = start + 20 + sample * 30;
            int lengthWords = range.word(sampleHeader + 22);
            int fineTune = range.get(sampleHeader + 24);
            int volume = range.get(sampleHeader + 25);
            int loopStart = range.word(sampleHeader + 26);
            int loopLength = range.word(sampleHeader + 28);
            // A loop length of 0 or 1 means "no loop".  Empty sample slots
            // commonly carry a one-word dummy loop, so do not reject those.
            if (fineTune > 0x0F
                    || volume > 64
                    || (loopLength > 1 && loopStart + loopLength > lengthWords)) {
                return null;
            }
            sampleBytes += lengthWords * 2L;
        }

        int songLength = range.get(start + 950);
        if (songLength == 0 || songLength > 128) {
            return null;
        }
        int maxPattern = 0;
        for (int i = 0; i < songLength; i++) {
            maxPattern = Math.max(maxPattern, range.get(start + 952 + i));
        }
        if (maxPattern >= MAX_PATTERNS) {
            return null;
        }

        long patternBytes = (long) (maxPattern + 1) * 64 * 4 * channels;
        long size = HEADER_SIZE + patternBytes + sampleBytes;
        if (size > MAX_MODULE_SIZE || start + size > range.length) {
            return null;
        }

        // A valid sample number in a pattern is 0..31.  This inexpensive
        // check filters random RAM that happens to contain a four-byte tag.
        int patternStart = start + HEADER_SIZE;
        for (int pos = 0; pos < patternBytes; pos += 4) {
            int sample =
                    (range.get(patternStart + pos) & 0xF0)
                            | (range.get(patternStart + pos + 2) >>> 4);
            if (sample > 31) {
                return null;
            }
        }
        return new ModuleInfo(start, (int) size, title(range, start), channels);
    }

    private static File writeModule(
            MemoryRange range, ModuleInfo module, File outputDir, int ordinal) throws IOException {
        String name = sanitizeFileName(module.title);
        if (name.isEmpty()) {
            name = "module";
        }
        String prefix =
                String.format(Locale.ROOT, "%02d_%06X_", ordinal, range.baseAddress + module.start);
        File target = new File(outputDir, prefix + name + ".mod");
        int duplicate = 1;
        while (target.exists()) {
            target = new File(outputDir, prefix + name + "_" + duplicate++ + ".mod");
        }

        try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
            for (int i = 0; i < module.size; i++) {
                out.write(range.get(module.start + i));
            }
        }
        return target;
    }

    private static String title(MemoryRange range, int start) {
        StringBuilder value = new StringBuilder(20);
        for (int i = 0; i < 20; i++) {
            int c = range.get(start + i);
            if (c == 0) {
                break;
            }
            if (c < 32 || c > 126) {
                return "";
            }
            value.append((char) c);
        }
        return value.toString().trim();
    }

    private static String sanitizeFileName(String title) {
        return title.replaceAll("[^A-Za-z0-9._ -]", "_").trim().replace(' ', '_');
    }

    static final class Result {
        final List<File> files;
        final int scannedBytes;

        Result(List<File> files, int scannedBytes) {
            this.files = Collections.unmodifiableList(new ArrayList<>(files));
            this.scannedBytes = scannedBytes;
        }
    }

    private interface ByteSource {
        int get(int offset);
    }

    private static final class MemoryRange {
        final String name;
        final int baseAddress;
        final ByteSource source;
        final int length;

        MemoryRange(String name, int baseAddress, byte[] data, int length) {
            this(name, baseAddress, offset -> data[offset] & 0xFF, Math.min(data.length, length));
        }

        MemoryRange(String name, int baseAddress, ByteSource source, int length) {
            this.name = name;
            this.baseAddress = baseAddress;
            this.source = source;
            this.length = length;
        }

        int get(int offset) {
            return source.get(offset) & 0xFF;
        }

        int word(int offset) {
            return (get(offset) << 8) | get(offset + 1);
        }
    }

    private static final class GaryMemory implements ByteSource {
        private final Gary gary;
        private final int base;

        GaryMemory(Gary gary, int base) {
            this.gary = gary;
            this.base = base;
        }

        @Override
        public int get(int offset) {
            return gary.readByte(base + offset);
        }
    }

    private static final class ModuleInfo {
        final int start;
        final int size;
        final String title;
        final int channels;

        ModuleInfo(int start, int size, String title, int channels) {
            this.start = start;
            this.size = size;
            this.title = title;
            this.channels = channels;
        }
    }
}
