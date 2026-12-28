/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      UI-visible drive slot for block devices which do not use JEMU's floppy sector
 *               interface.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.io.File;
import jemu.core.device.storage.floppy.DiscImage;
import jemu.core.device.storage.floppy.Drive;

/**
 * UI-visible drive slot for block devices which do not use JEMU's floppy sector interface. The raw
 * image remains owned by the PC controller.
 */
final class PC486MediaDrive extends Drive {

    interface MediaHandler {
        void load(byte[] data, File file, String name);
    }

    private final MediaHandler handler;
    private final boolean hardDisk;
    private boolean updating;

    PC486MediaDrive(String name, MediaHandler handler) {
        this(name, handler, false);
    }

    PC486MediaDrive(String name, MediaHandler handler, boolean hardDisk) {
        super(1);
        this.handler = handler;
        this.hardDisk = hardDisk;
        setName(name);
        ready = true;
    }

    @Override
    public boolean isHardDisk() {
        return hardDisk;
    }

    void setRawMedia(byte[] data, String name) {
        updating = true;
        try {
            if (data == null) {
                super.removeDisc();
            } else {
                super.setDisc(HEAD_0, new RawMediaImage(name, data, null));
            }
        } finally {
            updating = false;
        }
        if (handler != null) {
            handler.load(data, null, name);
        }
    }

    void setRawMedia(File file, String name) {
        updating = true;
        try {
            if (file == null) {
                super.removeDisc();
            } else {
                super.setDisc(HEAD_0, new RawMediaImage(name, null, file));
            }
        } finally {
            updating = false;
        }
        if (handler != null) {
            handler.load(null, file, name);
        }
    }

    @Override
    public void removeDisc() {
        super.removeDisc();
        if (!updating && handler != null) {
            handler.load(null, null, null);
        }
    }

    @Override
    public void setDisc(int heads, DiscImage value) {
        super.setDisc(heads, value);
        if (!updating && handler != null && value instanceof RawMediaImage) {
            RawMediaImage raw = (RawMediaImage) value;
            handler.load(raw.data, raw.file, raw.getName());
        }
    }

    private static final class RawMediaImage extends DiscImage {

        private final byte[] data;
        private final File file;

        RawMediaImage(String name, byte[] data, File file) {
            super(name);
            this.data = data;
            this.file = file;
        }

        @Override
        public int getSectorCount(int cylinder, int head) {
            return 0;
        }

        @Override
        public int[] getSectorID(int cylinder, int head, int index) {
            return null;
        }

        @Override
        public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
            return null;
        }

        @Override
        public void writeSector(
                int cylinder, int head, int c, int h, int r, int n, byte[] sectorData) {}
    }
}
