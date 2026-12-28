/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Raw sector image used by the Electron Plus 3/DFS/ADFS disk path.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.electron;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import jemu.core.device.storage.floppy.DiscImage;

/**
 * Raw sector image used by the Electron Plus 3/DFS/ADFS disk path.
 *
 * <p>The sector layout follows the formats handled by Elkulator: SSD/DSD use ten 256-byte sectors
 * per track; ADF/ADL use either sixteen 256-byte sectors or five 1024-byte sectors per track. The
 * number of tracks is derived from the actual image length rather than being forced to an 80-track
 * image.
 */
public final class ElectronDiscImage extends DiscImage {

    private byte[] data;
    private final String filePath;
    private final int heads;
    private final int sectorsPerTrack;
    private final int sectorSize;
    private int tracks;
    private boolean modified;

    public ElectronDiscImage(
            String name, byte[] data, int heads, int sectorsPerTrack, int sectorSize) {
        super(name);
        if (data == null) throw new IllegalArgumentException("null disc image");
        if (heads < 1 || heads > 2 || sectorsPerTrack < 1 || sectorSize < 1) {
            throw new IllegalArgumentException("invalid Electron disc geometry");
        }
        this.filePath = name;
        this.heads = heads;
        this.sectorsPerTrack = sectorsPerTrack;
        this.sectorSize = sectorSize;
        int trackSize = heads * sectorsPerTrack * sectorSize;
        // Raw Electron images do not have to be exactly 80 tracks.  Forty
        // track SSDs and shortened images are common.  Keep the actual file
        // length; only the final partial track is exposed as zero-filled
        // sectors, matching the behaviour of a controller read buffer.
        this.tracks = Math.max(1, (data.length + trackSize - 1) / trackSize);
        this.data = Arrays.copyOf(data, data.length);
    }

    public int getHeads() {
        return heads;
    }

    public int getTracks() {
        return tracks;
    }

    public int getSectorsPerTrack() {
        return sectorsPerTrack;
    }

    public int getSectorSize() {
        return sectorSize;
    }

    public boolean isModified() {
        return modified;
    }

    @Override
    public int[] getSectorID(int cylinder, int head, int index) {
        if (cylinder < 0
                || cylinder >= tracks
                || head < 0
                || head >= heads
                || index < 0
                || index >= sectorsPerTrack) {
            return null;
        }
        // Electron DFS/ADFS raw images use zero-based sector IDs.  In
        // particular, the catalogue starts at sector R=0; the WD1770
        // filing-system ROMs issue that value directly.
        return new int[] {
            cylinder,
            head,
            index,
            sectorSize == 128 ? 0 : sectorSize == 256 ? 1 : sectorSize == 512 ? 2 : 3
        };
    }

    @Override
    public int getSectorCount(int cylinder, int head) {
        return cylinder >= 0 && cylinder < tracks && head >= 0 && head < heads
                ? sectorsPerTrack
                : 0;
    }

    @Override
    public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
        int offset = offset(cylinder, head, r);
        if (offset < 0) return null;
        byte[] result = new byte[sectorSize];
        if (offset < data.length) {
            System.arraycopy(data, offset, result, 0, Math.min(sectorSize, data.length - offset));
        }
        return result;
    }

    @Override
    public void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] value) {
        int offset = offset(cylinder, head, r);
        if (offset < 0 || value == null) return;
        int count = Math.min(value.length, sectorSize);
        if (offset + sectorSize > data.length) {
            data = Arrays.copyOf(data, offset + sectorSize);
            int trackSize = heads * sectorsPerTrack * sectorSize;
            tracks = Math.max(tracks, (data.length + trackSize - 1) / trackSize);
        }
        System.arraycopy(value, 0, data, offset, count);
        if (count < sectorSize) {
            for (int i = count; i < sectorSize; i++) {
                data[offset + i] = 0;
            }
        }
        modified = true;
        save();
    }

    private int offset(int cylinder, int head, int sector) {
        if (cylinder < 0
                || cylinder >= tracks
                || head < 0
                || head >= heads
                || sector < 0
                || sector >= sectorsPerTrack) {
            return -1;
        }
        return ((cylinder * heads + head) * sectorsPerTrack + sector) * sectorSize;
    }

    private void save() {
        try {
            if (filePath != null && !filePath.isEmpty()) {
                Files.write(Paths.get(filePath), data);
                modified = false;
            }
        } catch (IOException | RuntimeException ex) {
            // Read-only images remain usable; the in-memory write is retained.
            System.err.println("Electron disc image save failed: " + ex.getMessage());
        }
    }
}
