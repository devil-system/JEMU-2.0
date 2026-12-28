/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Sector-backed 8050/8250 images.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cbm2;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import jemu.system.c64.D64DiscImage;

/**
 * Sector-backed 8050/8250 images. D64 images use the existing 1541 format handler. This emulates
 * DOS file service, not a cycle-exact physical dual-drive CPU.
 */
public final class CBM2Disk extends D64DiscImage {
    private boolean large;
    private int[] offsets;

    public CBM2Disk(String name, byte[] bytes) throws Exception {
        int size = bytes.length;
        large = size == 533248 || size == 535331 || size == 1066496 || size == 1070662;
        if (!large) {
            load(new ByteArrayInputStream(bytes), name);
            return;
        }
        numTracks = size >= 1066496 ? 154 : 77;
        offsets = new int[numTracks + 2];
        for (int t = 1; t <= numTracks; t++) offsets[t + 1] = offsets[t] + sectors(t) * 256;
        data = bytes.clone();
        sourceFilename = Files.isRegularFile(Paths.get(name)) ? name : null;
        byte[] header = readSector(39, 0);
        diskName = readPETSCII(header, 6, 16);
        diskID = readPETSCII(header, 24, 2);
        readDirectory();
    }

    public boolean is8050() {
        return large;
    }

    private int sectors(int track) {
        int t = (track - 1) % 77 + 1;
        return t <= 39 ? 29 : t <= 53 ? 27 : t <= 64 ? 25 : 23;
    }

    @Override
    public int getSectorOffset(int t, int s) {
        if (!large) return super.getSectorOffset(t, s);
        return t < 1 || t > numTracks || s < 0 || s >= sectors(t) ? -1 : offsets[t] + s * 256;
    }

    private int bamEntry(int track) {
        for (int sector = 0; sector < (numTracks > 77 ? 12 : 6); sector += 3) {
            int base = getSectorOffset(38, sector);
            if (base < 0) continue;
            int first = data[base + 4] & 255, end = data[base + 5] & 255;
            if (track >= first && track < end) return base + 6 + 5 * (track - first);
        }
        return -1;
    }

    @Override
    public boolean isSectorFree(int t, int s) {
        if (!large) return super.isSectorFree(t, s);
        int b = bamEntry(t);
        return b >= 0 && s >= 0 && s < sectors(t) && (data[b + 1 + s / 8] & (1 << (s & 7))) != 0;
    }

    private void mark(int t, int s, boolean free) {
        int b = bamEntry(t);
        if (b < 0) throw new IllegalStateException("Invalid 8050 BAM");
        boolean old = isSectorFree(t, s);
        if (old == free) return;
        data[b] = (byte) ((data[b] & 255) + (free ? 1 : -1));
        if (free) data[b + 1 + s / 8] |= 1 << (s & 7);
        else data[b + 1 + s / 8] &= ~(1 << (s & 7));
    }

    @Override
    public int getBlocksFree() {
        if (!large) return super.getBlocksFree();
        int free = 0;
        for (int t = 1; t <= numTracks; t++)
            if (t != 38 && t != 39) {
                int b = bamEntry(t);
                if (b >= 0) free += data[b] & 255;
            }
        return free;
    }

    @Override
    protected void readDirectory() {
        if (!large) {
            super.readDirectory();
            return;
        }
        ArrayList<DirEntry> entries = new ArrayList<>();
        int t = 39, s = 1;
        Set<Integer> seen = new HashSet<>();
        while (t != 0 && seen.add(t * 256 + s)) {
            byte[] sec = readSector(t, s);
            if (sec == null) break;
            for (int i = 0; i < 8; i++) {
                int q = i * 32, flags = sec[q + 2] & 255;
                if (flags == 0) continue;
                DirEntry e = new DirEntry();
                e.fileType = flags & 7;
                e.closed = (flags & 128) != 0;
                e.locked = (flags & 64) != 0;
                e.startTrack = sec[q + 3] & 255;
                e.startSector = sec[q + 4] & 255;
                e.filenameRaw = Arrays.copyOfRange(sec, q + 5, q + 21);
                e.filename = readPETSCII(sec, q + 5, 16);
                e.sideTrack = sec[q + 21] & 255;
                e.sideSector = sec[q + 22] & 255;
                e.recordLength = sec[q + 23] & 255;
                e.sizeInBlocks = (sec[q + 30] & 255) | ((sec[q + 31] & 255) << 8);
                e.dirTrack = t;
                e.dirSector = s;
                e.dirIndex = i;
                entries.add(e);
            }
            t = sec[0] & 255;
            s = sec[1] & 255;
        }
        directory = entries.toArray(new DirEntry[entries.size()]);
    }

    @Override
    public byte[] readFile(DirEntry e) {
        if (!large) return super.readFile(e);
        if (e == null) return null;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        Set<Integer> seen = new HashSet<>();
        int t = e.startTrack, s = e.startSector;
        while (t != 0 && seen.add(t * 256 + s)) {
            byte[] sec = readSector(t, s);
            if (sec == null) return null;
            int next = sec[0] & 255, n = next == 0 ? Math.max(0, (sec[1] & 255) - 1) : 254;
            o.write(sec, 2, n);
            t = next;
            s = sec[1] & 255;
        }
        return t == 0 ? o.toByteArray() : null;
    }

    private boolean writable() {
        if (sourceFilename == null) return true;
        try {
            return !Files.readAttributes(
                            Paths.get(sourceFilename),
                            java.nio.file.attribute.DosFileAttributes.class)
                    .isReadOnly();
        } catch (Exception ex) {
            return Files.isWritable(Paths.get(sourceFilename));
        }
    }

    @Override
    public boolean saveFile(String name, byte[] payload, int type) {
        if (!large) return super.saveFile(name, payload, type);
        if (!writable() || payload == null || payload.length == 0) return false;
        byte[] before = data.clone();
        try {
            DirEntry old = findFile(name);
            if (old != null) {
                if (old.locked) return false;
                release(old);
            }
            int dt = 39, ds = 1, slot = -1;
            Set<Integer> seen = new HashSet<>();
            while (seen.add(dt * 256 + ds)) {
                int base = getSectorOffset(dt, ds);
                if (base < 0) throw new IOException("Directory chain");
                for (int i = 0; i < 8; i++)
                    if (data[base + i * 32 + 2] == 0) {
                        slot = base + i * 32;
                        break;
                    }
                if (slot >= 0) break;
                if (data[base] == 0) {
                    int next = -1;
                    for (int s = 2; s < sectors(39); s++)
                        if (isSectorFree(39, s)) {
                            next = s;
                            break;
                        }
                    if (next < 0) throw new IOException("Directory full");
                    mark(39, next, false);
                    data[base] = 39;
                    data[base + 1] = (byte) next;
                    dt = 39;
                    ds = next;
                    int n = getSectorOffset(dt, ds);
                    Arrays.fill(data, n, n + 256, (byte) 0);
                    data[n + 1] = (byte) 255;
                } else {
                    dt = data[base] & 255;
                    ds = data[base + 1] & 255;
                }
            }
            if (slot < 0) throw new IOException("Directory loop");
            int blocks = (payload.length + 253) / 254;
            ArrayList<int[]> allocated = new ArrayList<>();
            for (int t = 1; t <= numTracks && allocated.size() < blocks; t++)
                if (t != 38 && t != 39)
                    for (int sec = 0; sec < sectors(t) && allocated.size() < blocks; sec++)
                        if (isSectorFree(t, sec)) {
                            mark(t, sec, false);
                            allocated.add(new int[] {t, sec});
                        }
            if (allocated.size() != blocks) throw new IOException("Disk full");
            int pos = 0;
            for (int i = 0; i < blocks; i++) {
                int[] a = allocated.get(i);
                int q = getSectorOffset(a[0], a[1]), n = Math.min(254, payload.length - pos);
                Arrays.fill(data, q, q + 256, (byte) 0);
                if (i + 1 < blocks) {
                    data[q] = (byte) allocated.get(i + 1)[0];
                    data[q + 1] = (byte) allocated.get(i + 1)[1];
                } else data[q + 1] = (byte) (n + 1);
                System.arraycopy(payload, pos, data, q + 2, n);
                pos += n;
            }
            Arrays.fill(data, slot + 2, slot + 32, (byte) 0);
            data[slot + 2] = (byte) (128 | (type & 7));
            data[slot + 3] = (byte) allocated.get(0)[0];
            data[slot + 4] = (byte) allocated.get(0)[1];
            Arrays.fill(data, slot + 5, slot + 21, (byte) 160);
            byte[] text = name.toUpperCase(Locale.ROOT).getBytes("ISO-8859-1");
            System.arraycopy(text, 0, data, slot + 5, Math.min(16, text.length));
            data[slot + 30] = (byte) blocks;
            data[slot + 31] = (byte) (blocks >> 8);
            modified = true;
            if (sourceFilename != null) save();
            readDirectory();
            return true;
        } catch (Exception ex) {
            data = before;
            readDirectory();
            return false;
        }
    }

    private void release(DirEntry e) throws IOException {
        int t = e.startTrack, s = e.startSector;
        Set<Integer> seen = new HashSet<>();
        while (t != 0 && seen.add(t * 256 + s)) {
            byte[] sec = readSector(t, s);
            if (sec == null) throw new IOException("Bad chain");
            mark(t, s, true);
            t = sec[0] & 255;
            s = sec[1] & 255;
        }
        data[getSectorOffset(e.dirTrack, e.dirSector) + e.dirIndex * 32 + 2] = 0;
    }

    @Override
    public boolean deleteFile(DirEntry e) {
        if (!large) return super.deleteFile(e);
        if (e == null || e.locked || !writable()) return false;
        byte[] before = data.clone();
        try {
            release(e);
            modified = true;
            if (sourceFilename != null) save();
            readDirectory();
            return true;
        } catch (Exception ex) {
            data = before;
            return false;
        }
    }
}
