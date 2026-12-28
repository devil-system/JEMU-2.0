/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Loads RIFF-based CPC Plus cartridge images and their ROM banks.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

/**
 * CPR (Cartridge Plus ROM) Loader
 *
 * <p>CPR Format: - RIFF header with "AMS!" type identifier - Multiple "cbXX" chunks containing 16KB
 * ROM banks - Banks can be 00-31 (max 512KB total)
 */
public class CPRLoader {

    protected static final int KB = 1024;
    protected static final int BANK_SIZE = 16 * KB;
    protected static final int MAX_BANKS = 32;
    protected static final int MAX_SIZE = MAX_BANKS * BANK_SIZE;

    protected byte[][] banks = new byte[MAX_BANKS][];
    protected boolean[] loaded = new boolean[MAX_BANKS];
    protected int bankCount = 0;
    protected String cartridgeName = "";
    protected boolean isSystemCartridge = false;

    /** Load a CPR file and return the parsed banks */
    public byte[][] loadCPR(byte[] data) {
        // Reset state
        for (int i = 0; i < MAX_BANKS; i++) {
            banks[i] = null;
            loaded[i] = false;
        }
        bankCount = 0;
        cartridgeName = "";
        isSystemCartridge = false;

        if (data == null || data.length < 12) {
            System.err.println("CPR: Data too short");
            return null;
        }

        // Check for RIFF header
        if (data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F') {
            // Check for AMS! identifier
            if (data[8] == 'A' && data[9] == 'M' && data[10] == 'S' && data[11] == '!') {
                parseCPRFormat(data);
            } else {
                System.err.println("CPR: Invalid identifier (expected AMS!)");
                return null;
            }
        } else {
            // Raw binary - load as sequential banks
            parseRawFormat(data);
        }

        // Detect cartridge type
        detectCartridgeType();

        return banks;
    }

    /** Parse RIFF/AMS! CPR format */
    protected void parseCPRFormat(byte[] data) {
        int fileSize = getDWord(data, 4);
        System.out.println("CPR: RIFF file size = " + fileSize + " bytes");

        int pos = 12; // Skip RIFF header and AMS! identifier

        while (pos + 8 <= data.length) {
            // Read chunk ID (4 bytes)
            char c1 = (char) (data[pos] & 0xff);
            char c2 = (char) (data[pos + 1] & 0xff);
            char c3 = (char) (data[pos + 2] & 0xff);
            char c4 = (char) (data[pos + 3] & 0xff);
            pos += 4;

            // Read chunk length (little endian)
            int length = getDWord(data, pos);
            pos += 4;

            // Check for "cbXX" bank chunks
            if (c1 == 'c' && c2 == 'b') {
                String indexStr = "" + c3 + c4;
                int index = parseBlockNumber(indexStr);

                if (index >= 0 && index < MAX_BANKS) {
                    if (!loaded[index]) {
                        banks[index] = new byte[BANK_SIZE];
                        int copyLen = Math.min(length, BANK_SIZE);

                        if (pos + copyLen <= data.length) {
                            System.arraycopy(data, pos, banks[index], 0, copyLen);

                            // Pad with 0xFF if bank is smaller than 16KB
                            for (int i = copyLen; i < BANK_SIZE; i++) {
                                banks[index][i] = (byte) 0xFF;
                            }

                            loaded[index] = true;
                            bankCount++;
                            System.out.println(
                                    "CPR: Loaded bank "
                                            + index
                                            + " (cb"
                                            + indexStr
                                            + ") - "
                                            + copyLen
                                            + " bytes");
                        } else {
                            System.err.println("CPR: Bank " + index + " data truncated");
                        }
                    } else {
                        System.out.println("CPR: Warning - bank " + index + " already loaded");
                    }
                } else {
                    System.err.println("CPR: Invalid bank index: " + indexStr);
                }
            } else {
                // Unknown chunk - skip it
                System.out.println(
                        "CPR: Skipping chunk: " + c1 + c2 + c3 + c4 + " (" + length + " bytes)");
            }

            // Move to next chunk (RIFF chunks are word-aligned)
            pos += length;
            if ((length & 1) != 0 && pos < data.length) {
                pos++; // Padding byte for odd-length chunks
            }
        }

        System.out.println("CPR: Parsing complete - " + bankCount + " banks loaded");
    }

    /** Parse raw binary format (sequential 16KB banks) */
    protected void parseRawFormat(byte[] data) {
        System.out.println("CPR: Loading raw binary format");

        int pos = 0;
        int index = 0;

        while (pos < data.length && index < MAX_BANKS) {
            banks[index] = new byte[BANK_SIZE];

            int copyLen = Math.min(BANK_SIZE, data.length - pos);
            System.arraycopy(data, pos, banks[index], 0, copyLen);

            // Pad with 0xFF if partial bank
            for (int i = copyLen; i < BANK_SIZE; i++) {
                banks[index][i] = (byte) 0xFF;
            }

            loaded[index] = true;
            bankCount++;

            System.out.println("CPR: Loaded raw bank " + index + " - " + copyLen + " bytes");

            pos += BANK_SIZE;
            index++;
        }

        System.out.println("CPR: Loaded " + bankCount + " raw banks");
    }

    /** Parse bank number from chunk ID suffix */
    protected int parseBlockNumber(String numStr) {
        try {
            return Integer.parseInt(numStr.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Detect if this is a system cartridge or game cartridge */
    protected void detectCartridgeType() {
        isSystemCartridge = false;

        if (!loaded[0]) {
            return;
        }

        byte[] bank0 = banks[0];
        boolean hasOSSignature = false;

        // OS ROM typically starts with JP instruction (0xC3) or DI (0xF3)
        if (bank0[0] == (byte) 0xC3 || bank0[0] == (byte) 0xF3) {
            // Check for RST 38h handler at 0x0038
            if (bank0.length > 0x38 && (bank0[0x38] == (byte) 0xC3 || bank0[0x38] == (byte) 0xC9)) {
                hasOSSignature = true;
            }
        }

        // Check for BASIC in bank 1
        boolean hasBasic = false;
        if (loaded[1] && banks[1] != null) {
            if (banks[1][0] == 0x01 || banks[1][0] == (byte) 0xC3) {
                hasBasic = true;
            }
        }

        // Check for AMSDOS in bank 3
        boolean hasAmsdos = false;
        if (loaded[3] && banks[3] != null) {
            if (banks[3][0] == (byte) 0xC3 || banks[3][0] == 0x01) {
                hasAmsdos = true;
            }
        }

        isSystemCartridge = hasOSSignature && (hasBasic || hasAmsdos);

        System.out.println(
                "CPR: Detected as " + (isSystemCartridge ? "System" : "Game") + " cartridge");
    }

    /** Get a specific bank */
    public byte[] getBank(int index) {
        if (index >= 0 && index < MAX_BANKS && loaded[index]) {
            return banks[index];
        }
        return null;
    }

    /** Check if a bank is loaded */
    public boolean isBankLoaded(int index) {
        return index >= 0 && index < MAX_BANKS && loaded[index];
    }

    /** Get number of loaded banks */
    public int getBankCount() {
        return bankCount;
    }

    /** Check if this is a system cartridge */
    public boolean isSystemCartridge() {
        return isSystemCartridge;
    }

    /** Get highest loaded bank number */
    public int getHighestBank() {
        for (int i = MAX_BANKS - 1; i >= 0; i--) {
            if (loaded[i]) {
                return i;
            }
        }
        return -1;
    }

    /** Get all banks as flat array (for memory mapping) */
    public byte[] getFlatData() {
        int maxBank = getHighestBank();
        if (maxBank < 0) {
            return null;
        }

        int totalSize = (maxBank + 1) * BANK_SIZE;
        byte[] result = new byte[totalSize];

        // Fill with 0xFF initially
        for (int i = 0; i < totalSize; i++) {
            result[i] = (byte) 0xFF;
        }

        // Copy loaded banks
        for (int i = 0; i <= maxBank; i++) {
            if (banks[i] != null) {
                System.arraycopy(banks[i], 0, result, i * BANK_SIZE, BANK_SIZE);
            }
        }

        return result;
    }

    /** Read little-endian DWORD from byte array */
    protected int getDWord(byte[] data, int offset) {
        if (offset + 4 > data.length) return 0;
        return (data[offset] & 0xff)
                | ((data[offset + 1] & 0xff) << 8)
                | ((data[offset + 2] & 0xff) << 16)
                | ((data[offset + 3] & 0xff) << 24);
    }
}
