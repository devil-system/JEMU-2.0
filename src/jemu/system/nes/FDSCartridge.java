/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Loads cartridge media and handles cartridge mapping for Nintendo Entertainment
 *               System.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// ===== FDSCartridge.java =====
package jemu.system.nes;

import java.io.*;

public class FDSCartridge {

    public static final byte[] FDS_MAGIC = {0x46, 0x44, 0x53, 0x1A};
    public static final String DISK_VERIFICATION = "*NINTENDO-HVC*";
    public static final int DISK_SIDE_SIZE = 65500;
    public static final int MAX_SIDES = 8;

    protected byte[][] diskSides;
    protected int sideCount;
    protected boolean hasHeader;
    protected String gameName = "";
    protected byte manufacturerCode;
    protected byte gameType;

    public FDSCartridge() {}

    public void load(InputStream in) throws Exception {
        byte[] data = readAll(in);
        int offset = 0;
        hasHeader = false;

        // --- Try 4-byte FDS magic header ("FDS\x1A") ---
        if (data.length >= 4
                && data[0] == FDS_MAGIC[0]
                && data[1] == FDS_MAGIC[1]
                && data[2] == FDS_MAGIC[2]
                && data[3] == FDS_MAGIC[3]) {

            hasHeader = true;
            sideCount = data[4] & 0xFF;
            offset = 16; // 16-byte header
            System.out.println("FDS Header gefunden: " + sideCount + " Seite(n)");

        } else {
            // --- No iNES-style header: detect raw disk image ---
            // Raw FDS images start at byte 0 with block type 0x01 ("*NINTENDO-HVC*"
            // starts at offset 1 within block 0x01).
            // Some tools strip the 16-byte header; others don't add it at all.
            // We try to verify by reading the disk-info block marker.
            offset = 0;
            sideCount = computeSideCount(data, offset);
            System.out.println("FDS ohne Header: " + sideCount + " Seite(n) (berechnet)");
        }

        if (sideCount > MAX_SIDES) {
            System.out.println("Warnung: " + sideCount + " Seiten - kürze auf " + MAX_SIDES);
            sideCount = MAX_SIDES;
        }
        if (sideCount == 0) sideCount = 1;

        diskSides = new byte[sideCount][];
        for (int i = 0; i < sideCount; i++) {
            diskSides[i] = new byte[DISK_SIDE_SIZE];
            int available = data.length - offset;
            int toCopy = Math.min(DISK_SIDE_SIZE, available);
            if (toCopy > 0) {
                System.arraycopy(data, offset, diskSides[i], 0, toCopy);
            }
            offset += DISK_SIDE_SIZE;
        }

        // Verify first side looks like a valid FDS disk
        verifyDiskImage();
        parseGameInfo();
    }

    /** Compute number of sides from raw file size. */
    protected int computeSideCount(byte[] data, int offset) {
        int remaining = data.length - offset;
        int sides = remaining / DISK_SIDE_SIZE;
        if (sides == 0) sides = 1;
        return sides;
    }

    /**
     * Sanity-check: side 0 should start with block-type 0x01 and contain "*NINTENDO-HVC*" at bytes
     * 1..14.
     */
    protected void verifyDiskImage() {
        if (diskSides == null || diskSides.length == 0) return;
        byte[] side = diskSides[0];
        if (side.length < 16) return;

        if ((side[0] & 0xFF) != 0x01) {
            System.out.println(
                    "Warnung: Disk-Block 0 hat keinen Typ 0x01 "
                            + "(gefunden: 0x"
                            + Integer.toHexString(side[0] & 0xFF)
                            + ")");
            return;
        }

        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 14 && i < side.length; i++) {
            sb.append((char) (side[i] & 0xFF));
        }
        String magic = sb.toString();
        if (!DISK_VERIFICATION.equals(magic)) {
            System.out.println("Warnung: FDS-Magic nicht gefunden ('" + magic + "')");
        } else {
            System.out.println("FDS: Disk-Verifikation OK ('" + magic + "')");
        }
    }

    protected void parseGameInfo() {
        if (diskSides == null || diskSides.length == 0) return;
        byte[] side = diskSides[0];

        // Block 0x01 layout (offsets from start of side):
        //  [0]     = 0x01  (block type)
        //  [1..14] = "*NINTENDO-HVC*"
        //  [15]    = manufacturer code
        //  [16..19]= game name (4 chars)
        //  [20]    = game type
        //  [21]    = game version
        //  [22..23]= disk side #
        //  etc.
        if (side.length > 21 && (side[0] & 0xFF) == 0x01) {
            manufacturerCode = side[15];
            StringBuilder sb = new StringBuilder();
            for (int i = 16; i < 20 && i < side.length; i++) {
                char c = (char) (side[i] & 0xFF);
                if (c >= 32 && c < 127) sb.append(c);
            }
            gameName = sb.toString().trim();
            gameType = side[20];
        }
    }

    protected byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) != -1) {
            baos.write(buf, 0, n);
        }
        return baos.toByteArray();
    }

    // ---- Accessors ----
    public int getSideCount() {
        return sideCount;
    }

    public byte[] getDiskSide(int side) {
        if (side < 0 || side >= sideCount) return null;
        return diskSides[side];
    }

    public String getGameName() {
        return gameName;
    }

    public byte getManufacturerCode() {
        return manufacturerCode;
    }

    public boolean hasHeader() {
        return hasHeader;
    }

    public String getManufacturerName() {
        switch (manufacturerCode & 0xFF) {
            case 0x00:
                return "Unlicensed";
            case 0x01:
                return "Nintendo";
            case 0xA2:
                return "Namco";
            case 0xD6:
                return "Epoch";
            case 0xEB:
                return "Tonkin House";
            default:
                return String.format("0x%02X", manufacturerCode & 0xFF);
        }
    }
}
