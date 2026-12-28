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

package jemu.system.nes;

import java.io.*;

/**
 * NES Cartridge (iNES/NES 2.0 format)
 *
 * <p>iNES Header: 0-3: "NES\x1A" 4: PRG-ROM size in 16KB units 5: CHR-ROM size in 8KB units 6:
 * Flags 6 (Mapper low, mirroring, battery, trainer) 7: Flags 7 (Mapper high, VS/PlayChoice, NES
 * 2.0) 8-15: Additional flags (NES 2.0 or padding)
 */
public class NESCartridge {

    // Mirroring types
    public static final int MIRROR_HORIZONTAL = 0;
    public static final int MIRROR_VERTICAL = 1;
    public static final int MIRROR_ONESCREEN_LO = 2;
    public static final int MIRROR_ONESCREEN_HI = 3;
    public static final int MIRROR_FOURSCREEN = 4;

    // ROM data
    protected byte[] prgROM;
    protected byte[] chrROM;
    protected byte[] chrRAM; // If no CHR-ROM
    protected byte[] prgRAM;
    protected byte[] trainer;

    // Cartridge info
    protected int mapperNumber;
    protected int mirroring;
    protected boolean hasBattery;
    protected boolean hasTrainer;
    protected boolean isNES20;
    protected int prgRAMSize;
    protected int chrRAMSize;

    public void load(InputStream in) throws Exception {
        byte[] header = new byte[16];
        int read = in.read(header);
        if (read != 16) {
            throw new Exception("Invalid NES ROM: Header too short");
        }

        // Check magic number
        if (header[0] != 'N' || header[1] != 'E' || header[2] != 'S' || header[3] != 0x1A) {
            throw new Exception("Invalid NES ROM: Bad magic number");
        }

        // Parse header
        int prgROMSize = (header[4] & 0xFF) * 16384;
        int chrROMSize = (header[5] & 0xFF) * 8192;

        int flags6 = header[6] & 0xFF;
        int flags7 = header[7] & 0xFF;

        mirroring = (flags6 & 0x01) != 0 ? MIRROR_VERTICAL : MIRROR_HORIZONTAL;
        if ((flags6 & 0x08) != 0) {
            mirroring = MIRROR_FOURSCREEN;
        }
        hasBattery = (flags6 & 0x02) != 0;
        hasTrainer = (flags6 & 0x04) != 0;

        // Mapper number
        mapperNumber = ((flags6 >> 4) & 0x0F) | (flags7 & 0xF0);

        // NES 2.0 check
        isNES20 = (flags7 & 0x0C) == 0x08;

        if (isNES20) {
            // NES 2.0 extended mapper number
            int flags8 = header[8] & 0xFF;
            mapperNumber |= (flags8 & 0x0F) << 8;

            // Extended ROM sizes
            int prgHi = (header[9] & 0x0F);
            int chrHi = (header[9] >> 4) & 0x0F;
            if (prgHi < 0x0F) {
                prgROMSize = (((prgHi << 8) | (header[4] & 0xFF))) * 16384;
            }
            if (chrHi < 0x0F) {
                chrROMSize = (((chrHi << 8) | (header[5] & 0xFF))) * 8192;
            }

            // RAM sizes
            int prgRAMShift = header[10] & 0x0F;
            int chrRAMShift = header[11] & 0x0F;
            prgRAMSize = prgRAMShift > 0 ? (64 << prgRAMShift) : 0;
            chrRAMSize = chrRAMShift > 0 ? (64 << chrRAMShift) : 0;
        } else {
            // iNES 1.0 defaults
            prgRAMSize = 8192;
            chrRAMSize = chrROMSize == 0 ? 8192 : 0;
        }

        // Load trainer if present
        if (hasTrainer) {
            trainer = new byte[512];
            read = in.read(trainer);
            if (read != 512) {
                throw new Exception("Invalid NES ROM: Trainer incomplete");
            }
        }

        // Load PRG-ROM
        prgROM = new byte[prgROMSize];
        read = 0;
        while (read < prgROMSize) {
            int r = in.read(prgROM, read, prgROMSize - read);
            if (r < 0) break;
            read += r;
        }
        if (read != prgROMSize) {
            throw new Exception(
                    "Invalid NES ROM: PRG-ROM incomplete (" + read + "/" + prgROMSize + ")");
        }

        // Load CHR-ROM
        if (chrROMSize > 0) {
            chrROM = new byte[chrROMSize];
            read = 0;
            while (read < chrROMSize) {
                int r = in.read(chrROM, read, chrROMSize - read);
                if (r < 0) break;
                read += r;
            }
            if (read != chrROMSize) {
                throw new Exception("Invalid NES ROM: CHR-ROM incomplete");
            }
        } else {
            // CHR-RAM
            chrRAM = new byte[chrRAMSize > 0 ? chrRAMSize : 8192];
        }

        // PRG-RAM
        prgRAM = new byte[prgRAMSize > 0 ? prgRAMSize : 8192];
    }

    public int getPRGROMSize() {
        return prgROM != null ? prgROM.length / 1024 : 0;
    }

    public int getCHRROMSize() {
        return chrROM != null ? chrROM.length / 1024 : 0;
    }

    public byte[] getPRGROM() {
        return prgROM;
    }

    public byte[] getCHRROM() {
        return chrROM;
    }

    public byte[] getCHRRAM() {
        return chrRAM;
    }

    public byte[] getPRGRAM() {
        return prgRAM;
    }

    public boolean hasCHRRAM() {
        return chrROM == null || chrROM.length == 0;
    }

    public int getMapperNumber() {
        return mapperNumber;
    }

    public String getMapperName() {
        return NESMapperFactory.getMapperName(mapperNumber);
    }

    public int getMirroring() {
        return mirroring;
    }

    public String getMirroringName() {
        switch (mirroring) {
            case MIRROR_HORIZONTAL:
                return "Horizontal";
            case MIRROR_VERTICAL:
                return "Vertical";
            case MIRROR_ONESCREEN_LO:
                return "One-Screen (Lower)";
            case MIRROR_ONESCREEN_HI:
                return "One-Screen (Upper)";
            case MIRROR_FOURSCREEN:
                return "Four-Screen";
            default:
                return "Unknown";
        }
    }

    public boolean hasBattery() {
        return hasBattery;
    }

    public boolean hasTrainer() {
        return hasTrainer;
    }

    public byte[] getTrainer() {
        return trainer;
    }
}
