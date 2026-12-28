/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Models a floppy drive and mounted disk media for PC 386/486.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import jemu.core.device.storage.floppy.DiscImage;
import jemu.core.device.storage.floppy.Drive;

final class PC486FloppyDrive extends Drive {

    private final PC486Floppy controller;
    private boolean updatingFromController;

    PC486FloppyDrive(PC486Floppy controller) {
        this(controller, "Floppy A");
    }

    PC486FloppyDrive(PC486Floppy controller, String name) {
        super(2);
        this.controller = controller;
        setName(name);
    }

    void setRawDisk(byte[] data, String name) {
        updatingFromController = true;
        try {
            if (data == null) {
                super.removeDisc();
            } else {
                super.setDisc(BOTH_HEADS, new RawImage(name, data));
            }
        } finally {
            updatingFromController = false;
        }
        if (controller != null) {
            controller.loadDisk(data, name);
        }
    }

    @Override
    public void removeDisc() {
        super.removeDisc();
        if (!updatingFromController) {
            if (controller != null) {
                controller.ejectDisk();
            }
        }
    }

    @Override
    public void setDisc(int heads, DiscImage value) {
        super.setDisc(heads, value);
        if (updatingFromController) {
            return;
        }
        if (value instanceof RawImage) {
            RawImage raw = (RawImage) value;
            if (controller != null) {
                controller.loadDisk(raw.data, raw.getName());
            }
        }
    }

    private static final class RawImage extends DiscImage {

        private final byte[] data;
        private final int tracks;
        private final int heads;
        private final int sectors;

        RawImage(String name, byte[] data) {
            super(name);
            this.data = data;
            int[] geometry = geometryFor(data == null ? 0 : data.length);
            tracks = geometry[0];
            heads = geometry[1];
            sectors = geometry[2];
        }

        @Override
        public int getSectorCount(int cylinder, int head) {
            return cylinder >= 0 && cylinder < tracks && head >= 0 && head < heads ? sectors : 0;
        }

        @Override
        public int[] getSectorID(int cylinder, int head, int index) {
            if (getSectorCount(cylinder, head) == 0 || index < 0 || index >= sectors) {
                return null;
            }
            return new int[] {cylinder, head, index + 1, 2};
        }

        @Override
        public byte[] readSector(int cylinder, int head, int c, int h, int r, int n) {
            int offset = sectorOffset(cylinder, head, c, h, r, n);
            if (offset < 0) {
                return null;
            }
            byte[] result = new byte[512];
            System.arraycopy(data, offset, result, 0, result.length);
            return result;
        }

        @Override
        public void writeSector(
                int cylinder, int head, int c, int h, int r, int n, byte[] sectorData) {
            int offset = sectorOffset(cylinder, head, c, h, r, n);
            if (offset >= 0 && sectorData != null) {
                System.arraycopy(sectorData, 0, data, offset, Math.min(512, sectorData.length));
            }
        }

        private int sectorOffset(int cylinder, int head, int c, int h, int r, int n) {
            if (n != 2
                    || cylinder != c
                    || head != h
                    || r < 1
                    || r > sectors
                    || cylinder < 0
                    || cylinder >= tracks
                    || head < 0
                    || head >= heads) {
                return -1;
            }
            int offset = ((cylinder * heads + head) * sectors + (r - 1)) * 512;
            return offset + 512 <= data.length ? offset : -1;
        }

        private static int[] geometryFor(int length) {
            switch (length) {
                case 163840:
                    return new int[] {40, 1, 8};
                case 184320:
                    return new int[] {40, 1, 9};
                case 327680:
                    return new int[] {40, 2, 8};
                case 368640:
                    return new int[] {40, 2, 9};
                case 737280:
                    return new int[] {80, 2, 9};
                case 1228800:
                    return new int[] {80, 2, 15};
                case 1474560:
                    return new int[] {80, 2, 18};
                case 2949120:
                    return new int[] {80, 2, 36};
                default:
                    int sectors = Math.max(1, length / (80 * 2 * 512));
                    return new int[] {80, 2, sectors};
            }
        }
    }
}
