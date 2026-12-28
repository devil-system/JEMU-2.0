/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Loads cartridge media and handles cartridge mapping for Sega Mega Drive/Genesis.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.genesis;

public final class GenesisCartridge {

    private static final int HEADER_SYSTEM = 0x100;
    private static final int HEADER_DOMESTIC = 0x120;
    private static final int HEADER_OVERSEAS = 0x150;
    private static final int HEADER_SERIAL = 0x180;
    private static final int HEADER_CHECKSUM = 0x18E;
    private static final int HEADER_DEVICE = 0x190;
    private static final int HEADER_ROM_START = 0x1A0;
    private static final int HEADER_ROM_END = 0x1A4;
    private static final int HEADER_RAM_START = 0x1A8;
    private static final int HEADER_RAM_END = 0x1AC;
    private static final int HEADER_SRAM_INFO = 0x1B0;
    private static final int HEADER_SRAM_START = 0x1B4;
    private static final int HEADER_SRAM_END = 0x1B8;
    private static final int HEADER_REGION = 0x1F0;

    private static final long DEFAULT_SRAM_START = 0x200000L;
    private static final long DEFAULT_SRAM_END = 0x20FFFFL;
    private static final int DEFAULT_SRAM_SIZE = (int) (DEFAULT_SRAM_END - DEFAULT_SRAM_START) + 1;

    private static final int HEADER_SIZE = 0x200;

    private byte[] rom = new byte[0];
    private byte[] sram = null;
    private long sramStart;
    private long sramEnd;
    private boolean sramEnabled;
    private boolean sramWriteProtect;

    private String domesticName = "";
    private String overseasName = "";
    private String serial = "";
    private String systemType = "";
    private boolean pal;
    private boolean overseas = true;

    private int headerChecksum;

    /* ── Load ── */

    public void load(String fileName, byte[] data) {
        if (data == null || data.length == 0) {
            clear();
            return;
        }

        rom = normalize(fileName, data);
        parseHeader();

        String lowerName = fileName == null ? "" : fileName.toLowerCase();
        String regionField = readAscii(HEADER_REGION, 16).trim().toUpperCase();
        int detectedRegion = detectRegion(regionField);
        if (detectedRegion == 0) {
            detectedRegion = detectRegionFromFileName(lowerName);
        }
        pal = (detectedRegion == 3);
        overseas = (detectedRegion != 2);
    }

    private void clear() {
        rom = new byte[0];
        sram = null;
        sramStart = 0;
        sramEnd = 0;
        sramEnabled = false;
        sramWriteProtect = false;
        domesticName = "";
        overseasName = "";
        serial = "";
        systemType = "";
        pal = false;
        overseas = true;
        headerChecksum = 0;
    }

    private void parseHeader() {
        if (rom.length < HEADER_SIZE) {
            return;
        }
        systemType = readAscii(HEADER_SYSTEM, 16).trim();
        domesticName = readAscii(HEADER_DOMESTIC, 48).trim();
        overseasName = readAscii(HEADER_OVERSEAS, 48).trim();
        serial = readAscii(HEADER_SERIAL, 14).trim();
        headerChecksum = readWordFromRom(HEADER_CHECKSUM);
        parseSramInfo();
    }

    /**
     * SRAM detection based on the reference implementation (MdCartInfoProvider.detectSram).
     *
     * <p>Header bytes at 0x1B0..0x1B3: [0x1B0] 'R' [0x1B1] 'A' [0x1B2] flags byte 1 — bit 7: 1 =
     * backup (non-volatile), 0 = volatile [0x1B3] flags byte 2 — bit 5: 1 = SRAM type, 0 = EEPROM
     * type
     *
     * <p>SRAM start address: big-endian long at 0x1B4 SRAM end address: big-endian long at 0x1B8
     */
    private void parseSramInfo() {
        if (rom.length < HEADER_SRAM_END + 4) {
            sram = null;
            sramEnabled = false;
            return;
        }

        int flagR = rom[HEADER_SRAM_INFO] & 0xFF;
        int flagA = rom[HEADER_SRAM_INFO + 1] & 0xFF;

        if (flagR != 'R' || flagA != 'A') {
            // No external RAM flag — no SRAM
            sram = null;
            sramEnabled = false;
            return;
        }

        int byte1 = rom[HEADER_SRAM_INFO + 2] & 0xFF;
        int byte2 = rom[HEADER_SRAM_INFO + 3] & 0xFF;

        boolean isBackup = (byte1 & 0x80) != 0; // bit 7: backup (non-volatile)
        boolean isSramType = (byte2 & 0x20) != 0; // bit 5: SRAM (vs EEPROM)

        if (!isBackup) {
            // Volatile or no backup — skip (EEPROM handled separately)
            sram = null;
            sramEnabled = false;
            return;
        }

        // Read SRAM address range
        sramStart = readLongFromRom(HEADER_SRAM_START) & 0xFFFFFFFFL;
        sramEnd = readLongFromRom(HEADER_SRAM_END) & 0xFFFFFFFFL;

        if (sramEnd < sramStart) {
            // Broken header — fall back to defaults
            sramStart = DEFAULT_SRAM_START;
            sramEnd = DEFAULT_SRAM_END;
        }

        int sramSize = (int) (sramEnd - sramStart) + 1;

        // Clamp to reasonable max (64 KB)
        if (sramSize > 0x10000) {
            sramSize = 0x10000;
        }
        if (sramSize <= 0) {
            sramSize = DEFAULT_SRAM_SIZE;
        }

        // Round up to next power of 2 for masking
        sramSize = nextPowerOf2(sramSize);

        sram = new byte[sramSize];
        sramEnabled = true;
        sramWriteProtect = false;
    }

    /* ── Accessors ── */

    public byte[] getRom() {
        return rom;
    }

    public int getSize() {
        return rom.length;
    }

    public boolean isLoaded() {
        return rom.length > 0;
    }

    public boolean isPAL() {
        return pal;
    }

    public boolean isOverseas() {
        return overseas;
    }

    /**
     * Version register value read at 0xA10001.
     *
     * <p>Bit 7: 1 = overseas (non-Japanese), 0 = domestic (Japanese) Bit 6: 1 = PAL, 0 = NTSC Bit
     * 5: 1 = no expansion/disk unit connected Bits 0-3: hardware version (typically 0)
     */
    public int getVersionRegister() {
        int value = 0x00;
        if (overseas) value |= 0x80;
        if (pal) value |= 0x40;
        value |= 0x20; // no disk drive connected
        return value;
    }

    public String getDomesticName() {
        return domesticName;
    }

    public String getOverseasName() {
        return overseasName;
    }

    public String getSerial() {
        return serial;
    }

    public String getSystemType() {
        return systemType;
    }

    public String getDisplayName() {
        if (!overseasName.isEmpty()) {
            return overseasName;
        }
        if (!domesticName.isEmpty()) {
            return domesticName;
        }
        return !serial.isEmpty() ? serial : "Genesis Cartridge";
    }

    public int getHeaderChecksum() {
        return headerChecksum;
    }

    public boolean hasSRAM() {
        return sram != null && sramEnabled;
    }

    public int getSramSizeBytes() {
        if (sram == null) return 0;
        return (int) (sramEnd - sramStart) + 1;
    }

    public long getSramStart() {
        return sramStart;
    }

    public long getSramEnd() {
        return sramEnd;
    }

    public byte[] getSRAM() {
        return sram;
    }

    public void setSRAM(byte[] data) {
        if (sram != null && data != null) {
            int len = Math.min(data.length, sram.length);
            System.arraycopy(data, 0, sram, 0, len);
        }
    }

    public void setSRAMEnabled(boolean enabled) {
        sramEnabled = enabled;
    }

    public void setSRAMWriteProtect(boolean protect) {
        sramWriteProtect = protect;
    }

    /* ── ROM/SRAM read/write ── */

    public int readByte(int address) {
        long addr = address & 0x3FFFFFL;

        // Check SRAM region
        if (sram != null && sramEnabled && addr >= sramStart && addr <= sramEnd) {
            int sramAddr = (int) ((addr - sramStart) & (sram.length - 1));
            return sram[sramAddr] & 0xFF;
        }

        // ROM
        if (rom.length == 0) {
            return 0xFF;
        }
        int intAddr = (int) addr;
        if (intAddr < rom.length) {
            return rom[intAddr] & 0xFF;
        }

        // ROM mirror
        if (rom.length > 0) {
            int mirrored = intAddr % rom.length;
            return rom[mirrored] & 0xFF;
        }

        return 0xFF;
    }

    public void writeByte(int address, int value) {
        long addr = address & 0x3FFFFFL;

        // SRAM write
        if (sram != null
                && sramEnabled
                && !sramWriteProtect
                && addr >= sramStart
                && addr <= sramEnd) {
            int sramAddr = (int) ((addr - sramStart) & (sram.length - 1));
            sram[sramAddr] = (byte) (value & 0xFF);
        }
    }

    public int readWord(int address) {
        int hi = readByte(address);
        int lo = readByte(address + 1);
        return (hi << 8) | lo;
    }

    /**
     * Detects if a game uses SRAM at the default address range even though the header doesn't
     * declare it (broken header).
     */
    public boolean isSramUsedWithBrokenHeader(long address) {
        boolean noOverlap = DEFAULT_SRAM_START + 1 > rom.length;
        return noOverlap && address >= DEFAULT_SRAM_START && address <= DEFAULT_SRAM_END;
    }

    /** Dynamically adjust SRAM end limit upward (e.g. FIFA 96). */
    public boolean adjustSramLimits(long address) {
        boolean adjust = sramEnd < DEFAULT_SRAM_END;
        adjust &= address > sramEnd && address <= DEFAULT_SRAM_END;
        if (adjust) {
            sramEnd = DEFAULT_SRAM_END;
        }
        return adjust;
    }

    /* ── Checksum verification ── */

    public boolean verifyChecksum() {
        if (rom.length < HEADER_SIZE) {
            return false;
        }
        int sum = 0;
        // Checksum covers bytes from 0x200 to end of ROM, word-aligned
        int end = rom.length & ~1; // round down to even
        for (int i = HEADER_SIZE; i < end; i += 2) {
            int word = ((rom[i] & 0xFF) << 8) | (rom[i + 1] & 0xFF);
            sum = (sum + word) & 0xFFFF;
        }
        // Handle odd ROM size: last byte treated as high byte of a word
        if ((rom.length & 1) != 0) {
            sum = (sum + ((rom[rom.length - 1] & 0xFF) << 8)) & 0xFFFF;
        }
        return sum == headerChecksum;
    }

    /* ══════════════════════════════════════════════════════════════
    FORMAT DETECTION & CONVERSION
    ══════════════════════════════════════════════════════════════ */

    private static byte[] normalize(String fileName, byte[] data) {
        String lower = fileName == null ? "" : fileName.toLowerCase();

        // Explicit SMD extension
        if (lower.endsWith(".smd")) {
            return deinterleaveSmd(data);
        }

        // Auto-detect SMD: 512-byte header, ROM size ≡ 512 (mod 16384)
        if (data.length > 512 && (data.length % 16384) == 512) {
            boolean hasHeaderAt100 = checkSEGA(data, 0x100);
            if (!hasHeaderAt100) {
                byte[] trial = deinterleaveSmd(data);
                if (checkSEGA(trial, 0x100)) {
                    return trial;
                }
            }
        }

        // Standard binary ROM — copy
        byte[] copy = new byte[data.length];
        System.arraycopy(data, 0, copy, 0, data.length);
        return copy;
    }

    private static boolean checkSEGA(byte[] data, int offset) {
        if (data.length < offset + 4) return false;
        return data[offset] == 'S'
                && data[offset + 1] == 'E'
                && data[offset + 2] == 'G'
                && data[offset + 3] == 'A';
    }

    private static byte[] deinterleaveSmd(byte[] data) {
        int headerSize = 512;
        if (data.length <= headerSize) {
            byte[] copy = new byte[data.length];
            System.arraycopy(data, 0, copy, 0, data.length);
            return copy;
        }

        int bodySize = data.length - headerSize;
        bodySize &= ~0x3FFF; // round down to 16 KB blocks
        if (bodySize <= 0) {
            int remaining = data.length - headerSize;
            byte[] copy = new byte[remaining];
            System.arraycopy(data, headerSize, copy, 0, remaining);
            return copy;
        }

        byte[] out = new byte[bodySize];

        for (int block = 0; block < bodySize; block += 0x4000) {
            int base = headerSize + block;
            if (base + 0x4000 > data.length) break;

            for (int i = 0; i < 0x2000; i++) {
                // SMD interleaving: first 8 KB = odd bytes, next 8 KB = even bytes
                out[block + (i * 2) + 0] = data[base + 0x2000 + i]; // even bytes
                out[block + (i * 2) + 1] = data[base + i]; // odd bytes
            }
        }
        return out;
    }

    /* ══════════════════════════════════════════════════════════════
    REGION DETECTION
    ══════════════════════════════════════════════════════════════ */

    /**
     * Region codes from header field at 0x1F0 (up to 16 chars).
     *
     * <p>Old format: character codes 'J', 'U', 'E' New format: hex digit where bit 0 = Japan, bit 2
     * = Americas, bit 3 = Europe Text: "EUROPE", "PAL", etc.
     *
     * @return 0 = unknown, 1 = USA/NTSC, 2 = Japan/NTSC, 3 = Europe/PAL
     */
    private static int detectRegion(String region) {
        if (region == null || region.isEmpty()) {
            return 0;
        }

        // Text-based region
        if (region.contains("EUROPE") || region.contains("PAL")) {
            return 3;
        }

        boolean hasU = false, hasJ = false, hasE = false;

        for (int i = 0; i < region.length(); i++) {
            char c = region.charAt(i);
            switch (c) {
                case 'U':
                    hasU = true;
                    break;
                case 'J':
                    hasJ = true;
                    break;
                case 'E':
                    hasE = true;
                    break;
                case ' ':
                    break;
                default:
                    // New hex-based region code
                    int digit = Character.digit(c, 16);
                    if (digit >= 0) {
                        if ((digit & 0x01) != 0) hasJ = true; // bit 0: Japan
                        if ((digit & 0x04) != 0) hasU = true; // bit 2: Americas
                        if ((digit & 0x08) != 0) hasE = true; // bit 3: Europe
                    }
                    break;
            }
        }

        // Priority: USA > Europe > Japan
        if (hasU) return 1;
        if (hasE) return 3;
        if (hasJ) return 2;

        return 0;
    }

    private static int detectRegionFromFileName(String lowerName) {
        if (lowerName == null || lowerName.isEmpty()) {
            return 1; // default USA
        }

        if (containsAny(lowerName, "(usa", "(us)", "(u)", " usa ", "[u]", "(world", "[w]")) {
            return 1;
        }
        if (containsAny(lowerName, "(japan", "(j)", "(jp)", " japan ", "[j]")) {
            return 2;
        }
        if (containsAny(lowerName, "(europe", "(e)", "(eu)", " europe ", "[e]", "(pal)")) {
            return 3;
        }

        return 1; // default USA
    }

    private static boolean containsAny(String str, String... patterns) {
        for (String p : patterns) {
            if (str.contains(p)) return true;
        }
        return false;
    }

    /* ══════════════════════════════════════════════════════════════
    UTILITY
    ══════════════════════════════════════════════════════════════ */

    private String readAscii(int offset, int length) {
        if (rom.length < offset + length) {
            return "";
        }
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            int c = rom[offset + i] & 0xFF;
            if (c >= 32 && c < 127) {
                sb.append((char) c);
            } else {
                sb.append(' ');
            }
        }
        return sb.toString();
    }

    private int readLongFromRom(int offset) {
        if (rom.length < offset + 4) return 0;
        return ((rom[offset] & 0xFF) << 24)
                | ((rom[offset + 1] & 0xFF) << 16)
                | ((rom[offset + 2] & 0xFF) << 8)
                | (rom[offset + 3] & 0xFF);
    }

    private int readWordFromRom(int offset) {
        if (rom.length < offset + 2) return 0;
        return ((rom[offset] & 0xFF) << 8) | (rom[offset + 1] & 0xFF);
    }

    private static int nextPowerOf2(int value) {
        if (value <= 0) return 1;
        value--;
        value |= value >> 1;
        value |= value >> 2;
        value |= value >> 4;
        value |= value >> 8;
        value |= value >> 16;
        return value + 1;
    }
}
