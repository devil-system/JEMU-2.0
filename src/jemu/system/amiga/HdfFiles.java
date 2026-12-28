/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Offline 512-byte AmigaDOS filesystem editor.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Offline 512-byte AmigaDOS filesystem editor. All changes are in memory. DOS0..3 writable; DOS4/5
 * directory-cache variants readable only. No links, custom filesystems, formatting or
 * repartitioning.
 */
final class HdfFiles {
    final byte[] image;
    final List<Volume> volumes = new ArrayList<>();

    static final class Entry {
        final int block;
        final String name;
        final boolean directory;
        final int size;

        Entry(int b, String n, boolean d, int s) {
            block = b;
            name = n;
            directory = d;
            size = s;
        }

        public String toString() {
            return directory ? "[DIR] " + name : name + " (" + size + " B)";
        }
    }

    HdfFiles(byte[] bytes) throws IOException {
        image = bytes;
        if (bytes.length % 512 != 0) throw new IOException("Image is not sector aligned");
        int rdb = -1;
        for (int b = 0; b < Math.min(16, bytes.length / 512); b++)
            if (get(b * 512) == 0x5244534b) {
                rdb = b * 512;
                break;
            }
        if (rdb < 0) volumes.add(new Volume(0, bytes.length, "HD"));
        else {
            checkSum(rdb, get(rdb + 4));
            if (get(rdb + 16) != 512) throw new IOException("Only 512-byte RDB blocks supported");
            int part = get(rdb + 28);
            Set<Integer> seen = new HashSet<>();
            while (part != -1) {
                int p = physical(part);
                if (!seen.add(part)) throw new IOException("RDB partition cycle");
                if (get(p) != 0x50415254) throw new IOException("Invalid PART block");
                checkSum(p, get(p + 4));
                if (get(p + 132) != 128 || get(p + 144) != 1 || get(p + 152) != 2)
                    throw new IOException("Unsupported partition block size/reserved blocks");
                long cylinderBlocks = (long) get(p + 140) * get(p + 148);
                long first = cylinderBlocks * get(p + 164) * 512;
                long size = cylinderBlocks * ((long) get(p + 168) - get(p + 164) + 1) * 512;
                if (first < 0 || size < 5120 || first + size > image.length)
                    throw new IOException("Invalid partition bounds");
                volumes.add(new Volume((int) first, (int) size, name(p + 36)));
                part = get(p + 16);
            }
        }
        if (volumes.isEmpty())
            throw new IOException("No formatted partitions. Use HDToolBox and Format first.");
    }

    private int physical(int block) throws IOException {
        if (block < 0 || block >= image.length / 512)
            throw new IOException("Invalid block " + block);
        return block * 512;
    }

    int get(int p) throws IOException {
        if (p < 0 || p > image.length - 4) throw new IOException("Image offset out of bounds");
        return (image[p] & 255) << 24
                | (image[p + 1] & 255) << 16
                | (image[p + 2] & 255) << 8
                | image[p + 3] & 255;
    }

    void put(int p, int v) {
        image[p] = (byte) (v >>> 24);
        image[p + 1] = (byte) (v >>> 16);
        image[p + 2] = (byte) (v >>> 8);
        image[p + 3] = (byte) v;
    }

    String name(int p) throws IOException {
        int n = image[p] & 255;
        if (n > 30 || p + n >= image.length) throw new IOException("Invalid Amiga name");
        return new String(image, p + 1, n, StandardCharsets.ISO_8859_1);
    }

    void checkSum(int p, int words) throws IOException {
        if (words < 1 || words > 128) throw new IOException("Invalid checksum length");
        int sum = 0;
        for (int i = 0; i < words; i++) sum += get(p + i * 4);
        if (sum != 0) throw new IOException("Invalid block checksum at " + p);
    }

    void checksum(int p, int check) throws IOException {
        put(p + check, 0);
        int sum = 0;
        for (int i = 0; i < 512; i += 4) sum += get(p + i);
        put(p + check, -sum);
    }

    final class Volume {
        final int base, blocks, root, dos;
        final String label;
        final List<Integer> bitmaps = new ArrayList<>();
        final Set<Integer> metadata = new HashSet<>();
        boolean allocationValidated;

        Volume(int base, int size, String fallback) throws IOException {
            this.base = base;
            blocks = size / 512;
            root = blocks / 2;
            int signature = get(base);
            dos = signature & 255;
            if ((signature & 0xffffff00) != 0x444f5300 || dos > 5)
                throw new IOException(fallback + ": unsupported/unformatted filesystem");
            header(root);
            if (get(at(root) + 508) != 1) throw new IOException("Invalid filesystem root");
            label = name(at(root) + 432);
            for (int i = 0; i < 25; i++) {
                int b = get(at(root) + 316 + i * 4);
                if (b != 0) bitmaps.add(b);
            }
            int ext = get(at(root) + 416);
            Set<Integer> seen = new HashSet<>();
            while (ext != 0) {
                if (!seen.add(ext)) throw new IOException("Bitmap extension cycle");
                metadata.add(ext);
                int p = at(ext);
                for (int i = 0; i < 127; i++) {
                    int b = get(p + i * 4);
                    if (b != 0) bitmaps.add(b);
                }
                ext = get(p + 508);
            }
            if (bitmaps.size() != (blocks - 2 + 4063) / 4064)
                throw new IOException("Invalid bitmap count");
            seen.clear();
            for (int b : bitmaps) {
                if (!seen.add(b)) throw new IOException("Duplicate bitmap");
                checkSum(at(b), 128);
            }
            metadata.add(root);
            metadata.addAll(bitmaps);
        }

        public String toString() {
            return label + " (DOS" + dos + (writable() ? ", RW" : ", read only") + ")";
        }

        boolean writable() {
            try {
                return dos <= 3 && get(at(root) + 312) == -1;
            } catch (IOException ex) {
                return false;
            }
        }

        int at(int b) throws IOException {
            if (b < 2 || b >= blocks) throw new IOException("Invalid filesystem block " + b);
            return base + b * 512;
        }

        void header(int b) throws IOException {
            int p = at(b);
            if (get(p) != 2) throw new IOException("Invalid header " + b);
            checkSum(p, 128);
        }

        Entry entry(int b) throws IOException {
            header(b);
            int p = at(b), type = get(p + 508);
            if (type != 1 && type != 2 && type != -3)
                throw new IOException("Links/unknown entry types are not supported");
            int size = type == -3 ? get(p + 324) : 0;
            if (size < 0 || size > (long) blocks * 512) throw new IOException("File too large");
            return new Entry(b, name(p + 432), type != -3, size);
        }

        List<Entry> list(int dir) throws IOException {
            Entry parent = entry(dir);
            if (!parent.directory) throw new IOException("Not a directory");
            List<Entry> out = new ArrayList<>();
            Set<Integer> seen = new HashSet<>();
            int p = at(dir);
            for (int i = 0; i < 72; i++) {
                int b = get(p + 24 + i * 4);
                while (b != 0) {
                    if (!seen.add(b)) throw new IOException("Directory cycle");
                    Entry e = entry(b);
                    if (get(at(b) + 500) != dir) throw new IOException("Invalid directory parent");
                    out.add(e);
                    b = get(at(b) + 496);
                }
            }
            out.sort(
                    Comparator.comparing((Entry e) -> !e.directory)
                            .thenComparing(e -> e.name, String.CASE_INSENSITIVE_ORDER));
            return out;
        }

        byte[] read(Entry e) throws IOException {
            if (e.directory) throw new IOException("Not a file");
            byte[] result = new byte[e.size];
            int pos = 0, b = e.block;
            Set<Integer> seen = new HashSet<>();
            while (b != 0) {
                if (!seen.add(b)) throw new IOException("File extension cycle");
                int p = at(b);
                checkSum(p, 128);
                int count = get(p + 8);
                if (count < 0 || count > 72) throw new IOException("Invalid file pointer count");
                for (int i = 0; i < count; i++) {
                    int d = at(get(p + 308 - i * 4));
                    int n = Math.min((dos & 1) == 0 ? 488 : 512, result.length - pos);
                    if (n <= 0) throw new IOException("Excess file blocks");
                    if ((dos & 1) == 0) {
                        checkSum(d, 128);
                        if (get(d) != 8) throw new IOException("Invalid OFS data");
                        d += 24;
                    }
                    System.arraycopy(image, d, result, pos, n);
                    pos += n;
                }
                b = get(p + 504);
            }
            if (pos != result.length) throw new IOException("Truncated file");
            return result;
        }

        void validateName(int parent, String n) throws IOException {
            if (!writable())
                throw new IOException(
                        "Filesystem is read-only (directory cache or unvalidated bitmap)");
            if (!allocationValidated) {
                validateAllocation();
                allocationValidated = true;
            }
            if (n.isEmpty()
                    || n.length() > 30
                    || n.indexOf(':') >= 0
                    || n.indexOf('/') >= 0
                    || n.indexOf('\\') >= 0
                    || n.equals(".")
                    || n.equals("..")) throw new IOException("Invalid Amiga name: " + n);
            for (char c : n.toCharArray())
                if (c < 32 || c > 255) throw new IOException("Name must use Latin-1 characters");
            for (Entry e : list(parent))
                if (fold(e.name).equals(fold(n))) throw new IOException("Already exists: " + n);
        }

        String fold(String n) {
            StringBuilder out = new StringBuilder();
            for (char c : n.toCharArray()) {
                if (c >= 'a' && c <= 'z' || dos >= 2 && c >= 224 && c <= 254 && c != 247) c -= 32;
                out.append(c);
            }
            return out.toString();
        }

        int hash(String n) {
            int h = n.length();
            for (char c : fold(n).toCharArray()) h = (h * 13 + c) & 2047;
            return h % 72;
        }

        private void validateAllocation() throws IOException {
            Set<Integer> used = new HashSet<>(metadata);
            validateDirectory(root, used, 0);
            for (int b : used) {
                int bit = b - 2, p = at(bitmaps.get(bit / 4064)) + 4 + ((bit % 4064) / 32) * 4;
                if ((get(p) & (1 << (bit % 32))) != 0)
                    throw new IOException("Allocated block marked free: " + b);
            }
        }

        private void validateDirectory(int dir, Set<Integer> used, int depth) throws IOException {
            if (depth > 64) throw new IOException("Directory tree too deep");
            for (Entry e : list(dir)) {
                if (!used.add(e.block)) throw new IOException("Duplicate/cyclic block ownership");
                if (e.directory) {
                    validateDirectory(e.block, used, depth + 1);
                    continue;
                }
                int block = e.block, total = 0;
                do {
                    int p = at(block);
                    checkSum(p, 128);
                    int count = get(p + 8);
                    if (count < 0 || count > 72)
                        throw new IOException("Invalid file pointer count");
                    for (int i = 0; i < count; i++) {
                        int data = get(p + 308 - i * 4);
                        at(data);
                        if (!used.add(data)) throw new IOException("Shared file data blocks");
                        total++;
                    }
                    block = get(p + 504);
                    if (block != 0 && !used.add(block))
                        throw new IOException("File extension cycle");
                } while (block != 0);
                int payload = (dos & 1) == 0 ? 488 : 512;
                if (total != (e.size + payload - 1) / payload)
                    throw new IOException("File size/block count mismatch: " + e.name);
            }
        }

        int[] allocate(int count) throws IOException {
            int[] out = new int[count];
            int found = 0;
            for (int b = 2; b < blocks && found < count; b++) {
                int bit = b - 2;
                int p = at(bitmaps.get(bit / 4064)) + 4 + ((bit % 4064) / 32) * 4;
                if ((get(p) & (1 << (bit % 32))) != 0) {
                    if (metadata.contains(b)) throw new IOException("Metadata marked free");
                    out[found++] = b;
                }
            }
            if (found != count) throw new IOException("Not enough free space");
            for (int b : out) {
                int bit = b - 2, p = at(bitmaps.get(bit / 4064)) + 4 + ((bit % 4064) / 32) * 4;
                put(p, get(p) & ~(1 << (bit % 32)));
                Arrays.fill(image, at(b), at(b) + 512, (byte) 0);
            }
            return out;
        }

        void nameAndDate(int p, String n) {
            byte[] s = n.getBytes(StandardCharsets.ISO_8859_1);
            image[p + 432] = (byte) s.length;
            System.arraycopy(s, 0, image, p + 433, s.length);
            long secs = Math.max(0, System.currentTimeMillis() / 1000 - 252460800L);
            put(p + 420, (int) (secs / 86400));
            put(p + 424, (int) (secs % 86400 / 60));
            put(p + 428, (int) (secs % 60 * 50));
        }

        void finish(int parent, int block, String n) throws IOException {
            int p = at(parent), h = p + 24 + hash(n) * 4;
            put(at(block) + 496, get(h));
            put(h, block);
            checksum(at(block), 20);
            checksum(p, 20);
            for (int bitmap : bitmaps) checksum(at(bitmap), 0);
        }

        Entry mkdir(int parent, String n) throws IOException {
            validateName(parent, n);
            int b = allocate(1)[0], p = at(b);
            put(p, 2);
            put(p + 4, b);
            put(p + 500, parent);
            put(p + 508, 2);
            nameAndDate(p, n);
            finish(parent, b, n);
            return entry(b);
        }

        Entry write(int parent, String n, byte[] data) throws IOException {
            validateName(parent, n);
            int payload = (dos & 1) == 0 ? 488 : 512;
            int dataCount = (data.length + payload - 1) / payload,
                    headers = Math.max(1, (dataCount + 71) / 72);
            int[] allocated = allocate(headers + dataCount);
            int first = allocated[0];
            for (int h = 0; h < headers; h++) {
                int b = allocated[h], p = at(b), count = Math.min(72, dataCount - h * 72);
                put(p, h == 0 ? 2 : 16);
                put(p + 4, b);
                put(p + 8, count);
                for (int i = 0; i < count; i++)
                    put(p + 308 - i * 4, allocated[headers + h * 72 + i]);
                put(p + 500, h == 0 ? parent : first);
                put(p + 504, h + 1 < headers ? allocated[h + 1] : 0);
                put(p + 508, -3);
                if (h == 0) {
                    put(p + 16, dataCount == 0 ? 0 : allocated[headers]);
                    put(p + 324, data.length);
                    nameAndDate(p, n);
                }
                checksum(p, 20);
            }
            for (int i = 0; i < dataCount; i++) {
                int p = at(allocated[headers + i]),
                        len = Math.min(payload, data.length - i * payload),
                        offset = (dos & 1) == 0 ? 24 : 0;
                System.arraycopy(data, i * payload, image, p + offset, len);
                if (offset != 0) {
                    put(p, 8);
                    put(p + 4, first);
                    put(p + 8, i + 1);
                    put(p + 12, len);
                    put(p + 16, i + 1 < dataCount ? allocated[headers + i + 1] : 0);
                    checksum(p, 20);
                }
            }
            finish(parent, first, n);
            return entry(first);
        }
        /** Deletes a file or an entire directory tree from the staged image. */
        void delete(int parent, Entry entry) throws IOException {
            if (!writable())
                throw new IOException(
                        "Filesystem is read-only (directory cache or unvalidated bitmap)");
            if (!allocationValidated) {
                validateAllocation();
                allocationValidated = true;
            }
            if (entry.block == root) throw new IOException("Cannot delete the volume root");
            deleteEntry(parent, entry, new HashSet<>(), 0);
            for (int bitmap : bitmaps) checksum(at(bitmap), 0);
        }

        private void deleteEntry(int parent, Entry entry, Set<Integer> seen, int depth)
                throws IOException {
            if (depth > 64) throw new IOException("Directory tree too deep");
            if (entry.directory) {
                if (!seen.add(entry.block)) throw new IOException("Directory cycle/depth exceeded");
                // Copy first: each recursive deletion changes the hash chain.
                for (Entry child : new ArrayList<>(list(entry.block)))
                    deleteEntry(entry.block, child, seen, depth + 1);
                unlink(parent, entry);
                release(new int[] {entry.block});
                return;
            }
            List<Integer> blocks = new ArrayList<>();
            int header = entry.block;
            while (header != 0) {
                if (!seen.add(header)) throw new IOException("File extension cycle");
                int p = at(header);
                checkSum(p, 128);
                int count = get(p + 8);
                if (count < 0 || count > 72) throw new IOException("Invalid file pointer count");
                blocks.add(header);
                for (int i = 0; i < count; i++) blocks.add(get(p + 308 - i * 4));
                header = get(p + 504);
            }
            unlink(parent, entry);
            int[] released = new int[blocks.size()];
            for (int i = 0; i < released.length; i++) released[i] = blocks.get(i);
            release(released);
        }

        private void unlink(int parent, Entry entry) throws IOException {
            int parentAt = at(parent),
                    link = parentAt + 24 + hash(entry.name) * 4,
                    previous = 0,
                    current = get(link);
            while (current != 0 && current != entry.block) {
                previous = current;
                current = get(at(current) + 496);
            }
            if (current != entry.block)
                throw new IOException("Directory entry disappeared: " + entry.name);
            int next = get(at(current) + 496);
            if (previous == 0) {
                put(link, next);
                checksum(parentAt, 20);
            } else {
                int previousAt = at(previous);
                put(previousAt + 496, next);
                checksum(previousAt, 20);
            }
        }

        private void release(int[] blocks) throws IOException {
            for (int b : blocks) {
                if (b < 2 || b >= this.blocks || metadata.contains(b))
                    throw new IOException("Refusing to free invalid/metadata block " + b);
                int bit = b - 2, p = at(bitmaps.get(bit / 4064)) + 4 + ((bit % 4064) / 32) * 4;
                if ((get(p) & (1 << (bit % 32))) != 0)
                    throw new IOException("Block already free: " + b);
                put(p, get(p) | (1 << (bit % 32)));
                Arrays.fill(image, at(b), at(b) + 512, (byte) 0);
            }
        }
    }
}
