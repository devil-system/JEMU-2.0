/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      SNES Cartridge ROM loader and header parser.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.snes;

import java.io.*;

/**
 * SNES Cartridge ROM loader and header parser.
 *
 * <p>Supports mapping types: - LoROM (mode $20/$30) - HiROM (mode $21/$31) - ExHiROM (mode $25/$35)
 * - ExLoROM (mode $22/$32 without SDD-1) - SA-1 (mode $23/$33) - SDD-1 (mode $32 with SDD-1
 * chipset) - DSP-1 compatible cartridges (chipset types $03-$05)
 */
public class SNESCartridge {

    // Mapping types
    public static final int MAP_LOROM = 0;
    public static final int MAP_HIROM = 1;
    public static final int MAP_EXHIROM = 2;
    public static final int MAP_SA1 = 3;
    public static final int MAP_EXLOROM = 4;
    public static final int MAP_SDD1 = 5;

    // Header offsets (relative to header base at $xxC0)
    protected static final int HDR_TITLE = 0x00;
    protected static final int HDR_MAP_MODE = 0x15;
    protected static final int HDR_CHIPSET = 0x16;
    protected static final int HDR_ROM_SIZE = 0x17;
    protected static final int HDR_RAM_SIZE = 0x18;
    protected static final int HDR_REGION = 0x19;
    protected static final int HDR_DEV_ID = 0x1A;
    protected static final int HDR_VERSION = 0x1B;
    protected static final int HDR_CHECKSUM_C = 0x1C;
    protected static final int HDR_CHECKSUM = 0x1E;

    // Extended header offsets (relative to header base)
    // Der Extended Header liegt bei $FFB0 (HiROM) / $7FB0 (LoROM),
    // also 16 Bytes VOR dem normalen Header ($xxC0 - $10 = $xxB0).
    // Relevant: Byte $FFB4 = Coprocessor-RAM-Größe (für SuperFX etc.)
    protected static final int HDR_EXT_COPRO_RAM = -0x03; // $xxC0 - $03 = $xxBD

    // ROM data
    protected byte[] rom;
    protected int romSize;

    // Header info
    protected String title = "";
    protected int mappingType = MAP_LOROM;
    protected int mapMode = 0x20;
    protected int chipset = 0;
    protected int romSizeHeader = 0;
    protected int ramSize = 0;
    protected int coprocessorRamSize = 0; // SuperFX / SA-1 etc.
    protected int region = 0;
    protected int devId = 0;
    protected int version = 0;
    protected int checksum = 0;
    protected int checksumComplement = 0;

    protected boolean hasHeader = false;
    protected int headerOffset = 0;

    protected String filename = null;

    // ================================================================
    // Laden
    // ================================================================

    public void load(InputStream in, String filename) throws Exception {
        this.filename = filename;

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[65536];
        int read;
        while ((read = in.read(buffer)) > 0) baos.write(buffer, 0, read);
        byte[] data = baos.toByteArray();

        if (data.length < 0x8000) throw new Exception("ROM too small: " + data.length + " bytes");

        // 512-Byte-SMC-Header überspringen
        int headerSkip = 0;
        if ((data.length & 0x7FFF) == 512) {
            headerSkip = 512;
            System.out.println("SMC header detected, skipping 512 bytes");
        }

        romSize = data.length - headerSkip;
        rom = new byte[romSize];
        System.arraycopy(data, headerSkip, rom, 0, romSize);

        detectMapping();
        readHeader();

        System.out.println("=== ROM Information ===");
        System.out.println("Title:   " + title);
        System.out.println("File:    " + filename);
        System.out.printf("Size:    %d KB ($%X)%n", romSize / 1024, romSize);
        System.out.println(
                "Mapping: " + getMappingName() + " (mode $" + Integer.toHexString(mapMode) + ")");
        System.out.printf("Header at: $%X%n", headerOffset);
        System.out.println(
                "Chipset: " + getChipsetName() + " ($" + Integer.toHexString(chipset) + ")");
        System.out.printf("SRAM:    %d KB%n", ramSize / 1024);
        if (coprocessorRamSize > 0)
            System.out.printf("CoPro RAM: %d KB%n", coprocessorRamSize / 1024);
        System.out.println("Region:  " + getRegionName());
        System.out.printf("Checksum: $%04X (complement: $%04X)%n", checksum, checksumComplement);
        System.out.println("=======================");
    }

    // ================================================================
    // Header-Erkennung
    // ================================================================

    protected void detectMapping() {
        int loROMScore = scoreHeader(0x7FC0);
        int hiROMScore = scoreHeader(0xFFC0);
        int exLoROMScore = -1000;
        int exHiROMScore = -1000;

        if (romSize > 0x400000) {
            exHiROMScore = scoreHeader(0x40FFC0);
            exLoROMScore = scoreHeader(0x407FC0);
        }

        System.out.println("Header detection scores:");
        System.out.println("  LoROM   ($007FC0): " + loROMScore);
        System.out.println("  HiROM   ($00FFC0): " + hiROMScore);
        if (romSize > 0x400000) {
            System.out.println("  ExLoROM ($407FC0): " + exLoROMScore);
            System.out.println("  ExHiROM ($40FFC0): " + exHiROMScore);
        }

        int bestScore = loROMScore;
        mappingType = MAP_LOROM;
        headerOffset = 0x7FC0;

        if (hiROMScore > bestScore) {
            bestScore = hiROMScore;
            mappingType = MAP_HIROM;
            headerOffset = 0xFFC0;
        }
        if (exHiROMScore > bestScore) {
            bestScore = exHiROMScore;
            mappingType = MAP_EXHIROM;
            headerOffset = 0x40FFC0;
        }
        if (exLoROMScore > bestScore) {
            mappingType = MAP_EXLOROM;
            headerOffset = 0x407FC0;
        }
    }

    protected int scoreHeader(int offset) {
        if (offset + 0x30 > romSize) return -1000;

        int score = 0;

        // Titel: druckbare ASCII-Zeichen
        int printableCount = 0, spaceCount = 0;
        for (int i = 0; i < 21; i++) {
            int c = rom[offset + i] & 0xFF;
            if (c >= 0x20 && c <= 0x7E) {
                printableCount++;
                if (c == 0x20) spaceCount++;
            } else if (c != 0x00) score -= 2;
        }
        if (printableCount > 10 && spaceCount < 15) score += printableCount;

        // Map-Mode
        int mode = rom[offset + HDR_MAP_MODE] & 0xFF;
        int modeBase = mode & 0x0F;
        boolean validMode =
                (modeBase == 0x00
                        || modeBase == 0x01
                        || modeBase == 0x02
                        || modeBase == 0x03
                        || modeBase == 0x05
                        || modeBase == 0x0A);
        if (validMode) {
            score += 5;
            if ((modeBase == 0x00 && offset == 0x7FC0)
                    || (modeBase == 0x01 && offset == 0xFFC0)
                    || (modeBase == 0x05 && offset == 0x40FFC0)) score += 10;
            if (modeBase == 0x02 && offset == 0x7FC0) score += 10;
        } else {
            score -= 5;
        }

        // ROM-Größe
        int romSz = rom[offset + HDR_ROM_SIZE] & 0xFF;
        if (romSz >= 0x07 && romSz <= 0x0E) {
            score += 3;
            int expectedSize = 1024 << romSz;
            if (romSize >= expectedSize / 2 && romSize <= expectedSize * 2) score += 5;
        }

        // RAM-Größe
        if ((rom[offset + HDR_RAM_SIZE] & 0xFF) <= 0x09) score += 2;

        // Prüfsumme
        int chkC =
                (rom[offset + HDR_CHECKSUM_C] & 0xFF)
                        | ((rom[offset + HDR_CHECKSUM_C + 1] & 0xFF) << 8);
        int chk =
                (rom[offset + HDR_CHECKSUM] & 0xFF)
                        | ((rom[offset + HDR_CHECKSUM + 1] & 0xFF) << 8);
        if ((chk ^ chkC) == 0xFFFF) score += 20;

        // Region
        if ((rom[offset + HDR_REGION] & 0xFF) <= 0x14) score += 2;

        // Reset-Vektor
        int resetVector = (rom[offset + 0x3C] & 0xFF) | ((rom[offset + 0x3D] & 0xFF) << 8);
        if (resetVector >= 0x8000) score += 5;

        return score;
    }

    // ================================================================
    // Header-Felder lesen
    // ================================================================

    protected void readHeader() {
        int base = headerOffset;

        // Titel
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 21; i++) {
            int c = rom[base + i] & 0xFF;
            if (c >= 0x20 && c <= 0x7E) sb.append((char) c);
            else if (c != 0) sb.append('?');
        }
        title = sb.toString().trim();

        mapMode = rom[base + HDR_MAP_MODE] & 0xFF;
        chipset = rom[base + HDR_CHIPSET] & 0xFF;
        romSizeHeader = rom[base + HDR_ROM_SIZE] & 0xFF;

        int ramSizeField = rom[base + HDR_RAM_SIZE] & 0xFF;
        ramSize = (ramSizeField > 0 && ramSizeField <= 9) ? (1024 << ramSizeField) : 0;

        region = rom[base + HDR_REGION] & 0xFF;
        devId = rom[base + HDR_DEV_ID] & 0xFF;
        version = rom[base + HDR_VERSION] & 0xFF;

        checksumComplement =
                (rom[base + HDR_CHECKSUM_C] & 0xFF)
                        | ((rom[base + HDR_CHECKSUM_C + 1] & 0xFF) << 8);
        checksum = (rom[base + HDR_CHECKSUM] & 0xFF) | ((rom[base + HDR_CHECKSUM + 1] & 0xFF) << 8);

        // Mapping-Typ aus Map-Mode und Chipset bestimmen
        determineMappingType();

        // Koprocessor-RAM-Größe ermitteln
        determineCoprocessorRAMSize();

        // Plausibilitätsprüfungen
        if (ramSize > 0x80000) {
            System.out.println(
                    "Warning: RAM size $"
                            + Integer.toHexString(ramSize)
                            + " too large, capping to 32 KB");
            ramSize = 0x8000;
        }
        if (ramSize == 0 && (chipset & 0x0F) >= 0x02) {
            ramSize = 0x2000;
            System.out.println("Info: Chipset indicates SRAM, defaulting to 8 KB");
        }
    }

    /**
     * Koprocessor-RAM-Größe bestimmen.
     *
     * <p>Für SuperFX-Spiele gibt es zwei Quellen:
     *
     * <p>1. Extended Header ($xxB0-$xxBF): Byte $xxB4 (= headerOffset - 12) enthält bei manchen
     * Spielen die Koprocessor-RAM-Größe als 2^n KB (wie das normale RAM-Feld). Dieser Bereich ist
     * nur gültig wenn devId == $33.
     *
     * <p>2. Bekannte SuperFX-Spiele haben feste RAM-Größen: - Star Fox : 64 KB (kein SRAM) - Stunt
     * Race FX : 64 KB - Doom : 64 KB - Yoshi's Island : 64 KB - Winter Gold : 64 KB - Dirt Trax FX
     * : 64 KB - Vortex : 64 KB - Super Mario World 2: 128 KB (Yoshi's Island SNES)
     *
     * <p>Snes9x benutzt 64 KB als Standard und 128 KB wenn devId == $33 und der Extended-Header
     * einen gültigen Wert enthält.
     *
     * <p>3. Für andere Koprocessoren (SA-1 etc.) ist das Feld irrelevant, da der Koprocessor seinen
     * eigenen Speicher hat.
     */
    protected void determineCoprocessorRAMSize() {
        int coprocessor = (chipset >> 4) & 0x0F;

        if (coprocessor != 0x01) {
            // Kein SuperFX ? kein separater Koprocessor-RAM nötig
            coprocessorRamSize = 0;
            return;
        }

        // SuperFX: Extended Header prüfen
        // devId == $33 signalisiert einen Extended Header ($xxB0-$xxBF)
        if (devId == 0x33) {
            int extBase = headerOffset;
            // Byte $xxB4 = Koprocessor-RAM-Größe (gleiche Kodierung wie HDR_RAM_SIZE)
            int extRamOffset = extBase + HDR_EXT_COPRO_RAM; // $xxBD
            if (extRamOffset >= 0 && extRamOffset < romSize) {
                int extRamField = rom[extRamOffset] & 0xFF;
                if (extRamField > 0 && extRamField <= 9) {
                    coprocessorRamSize = 1024 << extRamField;
                    System.out.printf(
                            "SuperFX: Extended header CoPro RAM = %d KB%n",
                            coprocessorRamSize / 1024);
                    // Plausibilitätsprüfung: SuperFX kann max. 128 KB addressieren
                    if (coprocessorRamSize > 131072) {
                        System.out.println("Warning: CoPro RAM > 128 KB, capping to 128 KB");
                        coprocessorRamSize = 131072;
                    }
                    return;
                }
            }
        }

        // Fallback: Standard-SuperFX-RAM
        // Snes9x verwendet 64 KB als sicheren Standard
        // Yoshi's Island (Super Mario World 2) braucht 128 KB –
        // erkennbar an romSize > 2 MB UND SuperFX.
        coprocessorRamSize = 32768;
        System.out.println("SuperFX: No extended RAM size, using 32 KB default");
    }

    /**
     * Mapping-Typ aus Map-Mode-Byte und Chipset ableiten.
     *
     * <p>Map-Mode-Byte ($FFD5 / $7FD5): Bits 0-3: Basis-Mapping $0 = LoROM $1 = HiROM $2 =
     * LoROM-Variante (SDD-1 oder ExLoROM) $3 = SA-1 $5 = ExHiROM $A = HiROM (Sonderfall) Bit 4:
     * FastROM Bit 5: immer gesetzt ($20)
     */
    protected void determineMappingType() {
        int modeBase = mapMode & 0x0F;
        int coprocessor = (chipset >> 4) & 0x0F;

        switch (modeBase) {
            case 0x00:
                // BUG: War immer MAP_LOROM – aber wenn Header bei $FFC0 liegt
                // und mapMode=0 ist das ein BS-X oder korrupter Header!
                // Wenn headerOffset auf HiROM-Position zeigt, HiROM bevorzugen.
                if (romSize > 0x400000) {
                    mappingType = MAP_EXLOROM;
                    System.out.println("Info: Large LoROM (>4 MB) ? ExLoROM");
                } else if (headerOffset == 0xFFC0 || headerOffset == 0x40FFC0) {
                    // Header liegt an HiROM-Position aber Map-Mode sagt $00 –
                    // das ist typisch für BS-X oder Spiele mit ungewöhnlichem Header.
                    mappingType = MAP_HIROM;
                    System.out.println("Info: Map-Mode $00 but header at HiROM position ? HiROM");
                } else {
                    mappingType = MAP_LOROM;
                }
                break;

            case 0x01:
                if (romSize > 0x400000) {
                    mappingType = MAP_EXHIROM;
                    System.out.println("Info: Large HiROM (>4 MB) ? ExHiROM");
                } else {
                    mappingType = MAP_HIROM;
                }
                break;

            case 0x02:
                if (coprocessor == 0x04) {
                    // SDD-1 (Star Ocean, Street Fighter Alpha 2)
                    mappingType = MAP_SDD1;
                    System.out.println(
                            "Info: SDD-1 game detected (chipset $"
                                    + Integer.toHexString(chipset)
                                    + ")");
                } else {
                    // ExLoROM (Tales of Phantasia etc.)
                    mappingType = MAP_EXLOROM;
                }
                break;

            case 0x03:
                mappingType = MAP_SA1;
                break;

            case 0x05:
                mappingType = MAP_EXHIROM;
                break;

            case 0x0A:
                mappingType = MAP_HIROM;
                break;

            default:
                System.out.println(
                        "Warning: Unknown map mode $"
                                + Integer.toHexString(mapMode)
                                + ", guessing from header location");
                mappingType =
                        (headerOffset == 0xFFC0 || headerOffset == 0x40FFC0)
                                ? MAP_HIROM
                                : MAP_LOROM;
                break;
        }
    }

    // ================================================================
    // Getter
    // ================================================================

    public byte[] getROM() {
        return rom;
    }

    public int getROMSize() {
        return romSize;
    }

    public int getRAMSize() {
        return ramSize;
    }

    public String getTitle() {
        return title;
    }

    public int getMappingType() {
        return mappingType;
    }

    public int getMapMode() {
        return mapMode;
    }

    public int getChipset() {
        return chipset;
    }

    public int getRegion() {
        return region;
    }

    public String getFilename() {
        return filename;
    }

    /**
     * Liefert die Koprocessor-RAM-Größe in Bytes.
     *
     * <p>Für SuperFX-Spiele: 64 KB oder 128 KB. Für alle anderen Koprocessoren: 0 (kein separater
     * Koprocessor-RAM).
     *
     * <p>Wird von {@link SNESMemory#initCoprocessors(SNESCartridge)} verwendet, um die korrekte
     * RAM-Größe für den SuperFX-Chip zu setzen.
     */
    public int getCoprocessorRAMSize() {
        return coprocessorRamSize;
    }

    /**
     * The DSP family predates the high-nibble coprocessor encoding used by SuperFX, SA-1 and SDD-1.
     * Its presence is encoded by cartridge types $03, $04 and $05 themselves. Super Mario Kart is a
     * HiROM DSP-1B cartridge with type $05.
     */
    public boolean hasDSP1() {
        int cartridgeType = chipset & 0x0F;
        return cartridgeType >= 0x03 && cartridgeType <= 0x05 && mappingType == MAP_HIROM;
    }

    public String getMappingName() {
        switch (mappingType) {
            case MAP_LOROM:
                return "LoROM";
            case MAP_HIROM:
                return "HiROM";
            case MAP_EXHIROM:
                return "ExHiROM";
            case MAP_EXLOROM:
                return "ExLoROM";
            case MAP_SA1:
                return "SA-1";
            case MAP_SDD1:
                return "SDD-1 (LoROM)";
            default:
                return "Unknown ($" + Integer.toHexString(mapMode) + ")";
        }
    }

    public String getRegionName() {
        switch (region) {
            case 0x00:
                return "Japan";
            case 0x01:
                return "North America";
            case 0x02:
                return "Europe";
            case 0x03:
                return "Sweden/Scandinavia";
            case 0x04:
                return "Finland";
            case 0x05:
                return "Denmark";
            case 0x06:
                return "France";
            case 0x07:
                return "Netherlands";
            case 0x08:
                return "Spain";
            case 0x09:
                return "Germany";
            case 0x0A:
                return "Italy";
            case 0x0B:
                return "China";
            case 0x0C:
                return "Indonesia";
            case 0x0D:
                return "Korea";
            default:
                return "Unknown ($" + Integer.toHexString(region) + ")";
        }
    }

    public String getChipsetName() {
        int romType = chipset & 0x0F;
        int coprocessor = (chipset >> 4) & 0x0F;

        String base;
        switch (romType) {
            case 0x00:
                base = "ROM only";
                break;
            case 0x01:
                base = "ROM + RAM";
                break;
            case 0x02:
                base = "ROM + RAM + Battery";
                break;
            case 0x03:
                base = "ROM + Copro";
                break;
            case 0x04:
                base = "ROM + Copro + RAM";
                break;
            case 0x05:
                base = "ROM + Copro + RAM + Battery";
                break;
            case 0x06:
                base = "ROM + Copro + Battery";
                break;
            default:
                base = "Type $" + Integer.toHexString(romType);
                break;
        }

        if (hasDSP1()) {
            base += " (DSP-1 compatible)";
        } else if (coprocessor > 0) {
            String copro;
            switch (coprocessor) {
                case 0x00:
                    copro = "DSP";
                    break;
                case 0x01:
                    copro = "SuperFX";
                    break;
                case 0x02:
                    copro = "OBC1";
                    break;
                case 0x03:
                    copro = "SA-1";
                    break;
                case 0x04:
                    copro = "SDD-1";
                    break;
                case 0x05:
                    copro = "S-RTC";
                    break;
                default:
                    copro = "Copro $" + Integer.toHexString(coprocessor);
                    break;
            }
            base += " (" + copro + ")";
        }
        return base;
    }

    public boolean isFastROM() {
        return (mapMode & 0x10) != 0;
    }

    public int getResetVector() {
        return (rom[headerOffset + 0x3C] & 0xFF) | ((rom[headerOffset + 0x3D] & 0xFF) << 8);
    }

    public int getNMIVector() {
        return (rom[headerOffset + 0x3A] & 0xFF) | ((rom[headerOffset + 0x3B] & 0xFF) << 8);
    }
}
