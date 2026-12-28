/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides SID File functionality for the sid2cpc emulation system c64 tool.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc.emulation.system.c64;

import java.io.*;

/**
 * Parser für PSID/RSID v1-v4 Dateien.
 *
 * <p>Header-Layout (v2): $00-$03: "PSID" oder "RSID" $04-$05: Version (0002, 0003, 0004) $06-$07:
 * Data Offset (wo die C64-Daten beginnen) $08-$09: Load Address (0 = aus Daten lesen) $0A-$0B: Init
 * Address $0C-$0D: Play Address (0 = IRQ-basiert) $0E-$0F: Anzahl Songs $10-$11: Start-Song
 * (1-basiert) $12-$15: Speed Flags (Bit pro Song: 0=VBI/50Hz, 1=CIA/60Hz) $16-$35: Songname (32
 * Bytes, nullterminiert) $36-$55: Author (32 Bytes) $56-$75: Copyright/Released (32 Bytes)
 *
 * <p>v2+ zusätzlich: $76-$77: Flags (bit0: MUS format, bit1: PSID specific, bit2-3: SID model,
 * bit4-5: 2nd SID model) $78: Start page (Relocation) $79: Page length $7A-$7B: 2nd SID address
 * (v3+) $7C-$7D: 3rd SID address (v4+)
 */
public class SIDFile {

    // Header-Felder
    private String magicId; // "PSID" oder "RSID"
    private int version; // 1-4
    private int dataOffset; // Offset zu C64-Daten
    private int loadAddress; // Ladeadresse ($0000 = aus Daten)
    private int initAddress; // Init-Routine
    private int playAddress; // Play-Routine (0 = IRQ)
    private int songs; // Anzahl Songs
    private int startSong; // Default Song (1-basiert)
    private long speedFlags; // Speed pro Song
    private String title; // Song-Titel
    private String author; // Autor
    private String released; // Copyright/Release-Info

    // v2+ Felder
    private int flags;
    private int startPage;
    private int pageLength;
    private int secondSidAddress;
    private int thirdSidAddress;

    // C64-Programmdaten
    private byte[] data;
    private int actualLoadAddress;

    private boolean loaded = false;
    private boolean isRSID = false;

    public SIDFile() {}

    /** Lädt und parst eine .sid-Datei. */
    public void load(InputStream in) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) != -1) {
            baos.write(buffer, 0, read);
        }
        byte[] raw = baos.toByteArray();
        parse(raw);
    }

    /** Lädt aus einer Datei. */
    public void load(String filename) throws Exception {
        FileInputStream fis = new FileInputStream(filename);
        try {
            load(fis);
        } finally {
            fis.close();
        }
    }

    /** Parst die rohen Bytes des SID-Files. */
    private void parse(byte[] raw) throws Exception {
        if (raw.length < 0x76) {
            throw new Exception("SID file too small: " + raw.length + " bytes");
        }

        // Magic ID prüfen
        magicId = new String(raw, 0, 4, "ISO-8859-1");
        if (!"PSID".equals(magicId) && !"RSID".equals(magicId)) {
            throw new Exception("Not a valid SID file (magic: " + magicId + ")");
        }
        isRSID = "RSID".equals(magicId);

        // Header parsen (Big-Endian!)
        version = readBE16(raw, 0x04);
        dataOffset = readBE16(raw, 0x06);
        loadAddress = readBE16(raw, 0x08);
        initAddress = readBE16(raw, 0x0A);
        playAddress = readBE16(raw, 0x0C);
        songs = readBE16(raw, 0x0E);
        startSong = readBE16(raw, 0x10);
        speedFlags = readBE32(raw, 0x12);

        // Strings lesen (nullterminiert, 32 Bytes)
        title = readString(raw, 0x16, 32);
        author = readString(raw, 0x36, 32);
        released = readString(raw, 0x56, 32);

        // v2+ Felder
        if (version >= 2 && raw.length >= 0x7C) {
            flags = readBE16(raw, 0x76);
            startPage = raw[0x78] & 0xFF;
            pageLength = raw[0x79] & 0xFF;
        }
        if (version >= 3 && raw.length >= 0x7E) {
            secondSidAddress = readBE16(raw, 0x7A);
        }
        if (version >= 4 && raw.length >= 0x80) {
            thirdSidAddress = readBE16(raw, 0x7C);
        }

        // C64-Daten extrahieren
        if (dataOffset >= raw.length) {
            throw new Exception("Invalid data offset: $" + String.format("%04X", dataOffset));
        }

        int dataLen = raw.length - dataOffset;

        // Load Address: wenn 0, dann aus den ersten 2 Bytes der Daten lesen
        if (loadAddress == 0) {
            if (dataLen < 2) {
                throw new Exception("No load address in data");
            }
            actualLoadAddress = (raw[dataOffset] & 0xFF) | ((raw[dataOffset + 1] & 0xFF) << 8);
            // Daten ohne die 2 Load-Address-Bytes
            data = new byte[dataLen - 2];
            System.arraycopy(raw, dataOffset + 2, data, 0, data.length);
        } else {
            actualLoadAddress = loadAddress;
            data = new byte[dataLen];
            System.arraycopy(raw, dataOffset, data, 0, data.length);
        }

        // Plausibilitätsprüfungen
        if (songs < 1) songs = 1;
        if (startSong < 1) startSong = 1;
        if (startSong > songs) startSong = songs;

        loaded = true;

        System.out.println("SID file loaded successfully:");
        printInfo();
    }

    /**
     * Gibt die Speed für einen bestimmten Song zurück. false = VBI (50Hz PAL / 60Hz NTSC) true =
     * CIA Timer (default ~60Hz)
     */
    public boolean isCIASpeed(int songNumber) {
        if (songNumber < 1) songNumber = 1;
        int bit = songNumber - 1;
        if (bit > 31) bit = 31; // Nur 32 Bits verfügbar
        return (speedFlags & (1L << bit)) != 0;
    }

    /** Gibt das SID-Modell zurück. 0 = Unknown, 1 = 6581, 2 = 8580, 3 = 6581+8580 */
    public int getSIDModel() {
        if (version < 2) return 0;
        return (flags >> 4) & 0x03;
    }

    /** Gibt den SID-Modell-String zurück. */
    public String getSIDModelString() {
        switch (getSIDModel()) {
            case 1:
                return "MOS 6581";
            case 2:
                return "MOS 8580";
            case 3:
                return "6581 / 8580";
            default:
                return "Unknown";
        }
    }

    /** Ist es ein MUS-Format-File? */
    public boolean isMUSFormat() {
        return version >= 2 && (flags & 0x01) != 0;
    }

    /** Ist der PlayAddress = 0 (IRQ-basierte Wiedergabe)? */
    public boolean isIRQPlayer() {
        return playAddress == 0;
    }

    // --- Big-Endian Leseroutinen ---

    private static int readBE16(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    private static long readBE32(byte[] data, int offset) {
        return ((long) (data[offset] & 0xFF) << 24)
                | ((long) (data[offset + 1] & 0xFF) << 16)
                | ((long) (data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }

    private static String readString(byte[] data, int offset, int maxLen) {
        int end = offset;
        int limit = Math.min(offset + maxLen, data.length);
        while (end < limit && data[end] != 0) {
            end++;
        }
        try {
            return new String(data, offset, end - offset, "ISO-8859-1").trim();
        } catch (Exception e) {
            return "";
        }
    }

    // --- Getter ---

    public boolean isLoaded() {
        return loaded;
    }

    public boolean isRSID() {
        return isRSID;
    }

    public boolean isPSID() {
        return !isRSID;
    }

    public String getMagicId() {
        return magicId;
    }

    public int getVersion() {
        return version;
    }

    public int getDataOffset() {
        return dataOffset;
    }

    public int getLoadAddress() {
        return actualLoadAddress;
    }

    public int getInitAddress() {
        return initAddress;
    }

    public int getPlayAddress() {
        return playAddress;
    }

    public int getSongs() {
        return songs;
    }

    public int getStartSong() {
        return startSong;
    }

    public long getSpeedFlags() {
        return speedFlags;
    }

    public String getTitle() {
        return title;
    }

    public String getAuthor() {
        return author;
    }

    public String getReleased() {
        return released;
    }

    public int getFlags() {
        return flags;
    }

    public int getStartPage() {
        return startPage;
    }

    public int getPageLength() {
        return pageLength;
    }

    public int getSecondSidAddress() {
        return secondSidAddress;
    }

    public int getThirdSidAddress() {
        return thirdSidAddress;
    }

    public byte[] getData() {
        return data;
    }

    public int getDataLength() {
        return data != null ? data.length : 0;
    }

    public int getEndAddress() {
        return actualLoadAddress + getDataLength();
    }

    /** Debug-Ausgabe aller Header-Informationen. */
    public void printInfo() {
        System.out.println("  Format:       " + magicId + " v" + version);
        System.out.println("  Title:        " + title);
        System.out.println("  Author:       " + author);
        System.out.println("  Released:     " + released);
        System.out.println("  Songs:        " + songs + " (default: " + startSong + ")");
        System.out.println("  Load Address: $" + String.format("%04X", actualLoadAddress));
        System.out.println("  Init Address: $" + String.format("%04X", initAddress));
        System.out.println(
                "  Play Address: $"
                        + String.format("%04X", playAddress)
                        + (playAddress == 0 ? " (IRQ)" : ""));
        System.out.println(
                "  Data Size:    "
                        + getDataLength()
                        + " bytes ($"
                        + String.format("%04X", actualLoadAddress)
                        + "-$"
                        + String.format("%04X", getEndAddress() - 1)
                        + ")");
        System.out.println("  Speed Flags:  $" + String.format("%08X", speedFlags));
        if (version >= 2) {
            System.out.println("  SID Model:    " + getSIDModelString());
            System.out.println("  Flags:        $" + String.format("%04X", flags));
        }
        if (secondSidAddress != 0) {
            System.out.println(
                    "  2nd SID:      $" + String.format("%04X", 0xD000 + secondSidAddress));
        }
    }
}
