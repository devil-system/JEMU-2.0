/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      CAS file loader for TRS-80 cassette images.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.trs80;

import java.io.*;
import java.util.*;

/**
 * CAS file loader for TRS-80 cassette images. Supports both SYSTEM (machine code) and BASIC tapes.
 */
public class CassetteLoader {

    // Sync bytes
    private static final int CAS_TRS80_SYNC = 0xA5;
    private static final int CAS_CGENIE_SYNC = 0x66;
    private static final int CAS_SILENCE = 0x00;

    // Block types
    private static final int CAS_SYSTEM_HEADER = 0x55;
    private static final int CAS_SYSTEM_DATA = 0x3C;
    private static final int CAS_SYSTEM_ENTRY = 0x78;

    // Additional block type for some CAS formats
    private static final int CAS_SYSTEM_FILENAME = 0x43; // 'C' - filename block in some formats

    // TRS-80 BASIC header marker
    private static final int CAS_TRS80_BASIC_HEADER = 0xD3;

    // Block type enumeration
    public static final int BT_SYSTEM = 1;
    public static final int BT_BASIC = 2;
    public static final int BT_ENTRY = 3;
    public static final int BT_RAW = 4;
    public static final int BT_FILENAME = 5;

    // Machine types
    public static final int MACH_INVALID = 0;
    public static final int MACH_TRS80 = 1;
    public static final int MACH_EG2000 = 2; // Colour Genie

    /** Represents a single block from the cassette */
    public static class CasBlock {
        public int type;
        public int addr;
        public int size;
        public int line; // For BASIC lines
        public int csum;
        public byte[] data;

        public CasBlock() {
            this.data = new byte[0];
        }
    }

    /** Result of loading a CAS file */
    public static class CasResult {
        public boolean success;
        public int machine;
        public String filename;
        public boolean isBasic;
        public int entryPoint;
        public List<CasBlock> blocks;
        public String errorMessage;

        public CasResult() {
            this.blocks = new ArrayList<>();
            this.machine = MACH_INVALID;
            this.entryPoint = -1;
        }
    }

    /** Load a CAS file from byte array */
    public static CasResult load(byte[] data) {
        CasResult result = new CasResult();

        if (data == null || data.length == 0) {
            result.errorMessage = "Empty or null data";
            return result;
        }

        int pos = 0;
        int sync = 0;

        // Find sync byte - skip leading silence (0x00 bytes)
        int trs80SyncPos = findByte(data, CAS_TRS80_SYNC);
        int cgenieSyncPos = findByte(data, CAS_CGENIE_SYNC);

        // Determine machine type and starting position
        if (trs80SyncPos >= 0 && (cgenieSyncPos < 0 || trs80SyncPos <= cgenieSyncPos)) {
            // Check if all bytes before sync are 0x00 (silence)
            boolean allSilence = true;
            for (int i = 0; i < trs80SyncPos; i++) {
                if ((data[i] & 0xFF) != 0x00) {
                    allSilence = false;
                    break;
                }
            }
            if (allSilence || trs80SyncPos == 0) {
                result.machine = MACH_TRS80;
                pos = trs80SyncPos;
                sync = CAS_TRS80_SYNC;
            } else {
                result.machine = MACH_EG2000;
                pos = 0;
            }
        } else if (cgenieSyncPos >= 0) {
            result.machine = MACH_EG2000;
            pos = cgenieSyncPos;
            sync = CAS_CGENIE_SYNC;
        } else {
            result.machine = MACH_EG2000;
            pos = 0;
        }

        // Skip to sync byte
        while (pos < data.length && (data[pos] & 0xFF) == 0x00) {
            pos++;
        }

        if (pos >= data.length) {
            result.errorMessage = "No data found after silence";
            return result;
        }

        // Read sync byte
        sync = data[pos++] & 0xFF;

        // Check for valid sync byte or alternative formats
        if (sync != CAS_TRS80_SYNC && sync != CAS_CGENIE_SYNC) {
            // Check if this might be a headerless/raw format starting with block type
            if (sync == CAS_SYSTEM_FILENAME
                    || sync == CAS_SYSTEM_HEADER
                    || sync == CAS_SYSTEM_DATA
                    || sync == CAS_SYSTEM_ENTRY) {
                // This is a block type, not a sync - back up and parse as raw
                pos--;
                result.machine = MACH_TRS80;
                return parseRawFormat(data, pos, result);
            }
            result.errorMessage = "Invalid sync byte: 0x" + Integer.toHexString(sync);
            return result;
        }

        if (pos + 8 > data.length) {
            result.errorMessage = "File too short for header";
            return result;
        }

        // Read header (8 bytes)
        int[] header = new int[8];
        for (int i = 0; i < 8; i++) {
            header[i] = data[pos++] & 0xFF;
        }

        // Determine tape type
        if (header[0] == CAS_SYSTEM_HEADER && header[7] == CAS_SYSTEM_DATA) {
            // SYSTEM tape (machine code)
            result.isBasic = false;
            result.filename = extractFilename(header, 1, 6);

            // Back up to process the 0x3C byte
            pos--;

            // Parse SYSTEM blocks
            if (!parseSystemBlocks(data, pos, result)) {
                return result;
            }
        } else if (header[0] == CAS_SYSTEM_FILENAME) {
            // Alternative SYSTEM format with 0x43 header
            result.isBasic = false;
            result.filename = extractFilename(header, 1, 6);

            // Back up and parse from the block after header
            pos--;
            if (header[7] == CAS_SYSTEM_DATA) {
                // Standard data block follows
            }

            // Parse SYSTEM blocks
            if (!parseSystemBlocks(data, pos, result)) {
                return result;
            }
        } else if (header[0] == CAS_TRS80_BASIC_HEADER
                && header[1] == CAS_TRS80_BASIC_HEADER
                && header[2] == CAS_TRS80_BASIC_HEADER) {
            // TRS-80 BASIC tape
            result.isBasic = true;
            result.filename = String.valueOf((char) header[3]);

            // Back up to read BASIC data (4 bytes back from current position)
            pos -= 4;

            if (!parseBasicBlocks(data, pos, result)) {
                return result;
            }
        } else {
            // Colour Genie BASIC tape or unknown format
            result.isBasic = true;
            result.filename = String.valueOf((char) header[0]);

            // Back up to read BASIC data
            pos -= 7;

            if (!parseBasicBlocks(data, pos, result)) {
                return result;
            }
        }

        result.success = true;
        return result;
    }

    /** Parse raw format CAS files (no sync byte, starts directly with block type) */
    private static CasResult parseRawFormat(byte[] data, int startPos, CasResult result) {
        int pos = startPos;

        // First byte should be block type
        int firstByte = data[pos] & 0xFF;

        if (firstByte == CAS_SYSTEM_FILENAME) {
            // 0x43 format: filename block
            pos++;

            // Read filename (typically 6 bytes)
            StringBuilder filename = new StringBuilder();
            int filenameLen = Math.min(6, data.length - pos);
            for (int i = 0; i < filenameLen; i++) {
                int c = data[pos++] & 0xFF;
                if (c >= 32 && c < 127) {
                    filename.append((char) c);
                } else if (c == 0x00 || c == CAS_SYSTEM_DATA) {
                    // End of filename or start of data block
                    if (c == CAS_SYSTEM_DATA) {
                        pos--; // Back up to process data block
                    }
                    break;
                }
            }
            result.filename = filename.toString().trim();
            result.isBasic = false;

            // Skip any padding until we find a data block
            while (pos < data.length) {
                int b = data[pos] & 0xFF;
                if (b == CAS_SYSTEM_DATA || b == CAS_SYSTEM_ENTRY) {
                    break;
                }
                pos++;
            }
        }

        // Now parse system blocks
        if (parseSystemBlocks(data, pos, result)) {
            result.success = true;
        }

        return result;
    }

    /** Parse SYSTEM (machine code) blocks */
    private static boolean parseSystemBlocks(byte[] data, int startPos, CasResult result) {
        int pos = startPos;

        while (pos < data.length) {
            int blockType = data[pos++] & 0xFF;

            switch (blockType) {
                case CAS_SYSTEM_DATA:
                    {
                        // 0x3C - Data block
                        if (pos + 3 > data.length) {
                            result.errorMessage = "Unexpected end of file in data block";
                            return false;
                        }

                        int count = data[pos++] & 0xFF;
                        if (count == 0) count = 256;

                        int addrLo = data[pos++] & 0xFF;
                        int addrHi = data[pos++] & 0xFF;
                        int addr = addrLo | (addrHi << 8);

                        if (pos + count + 1 > data.length) {
                            result.errorMessage = "Unexpected end of file reading data";
                            return false;
                        }

                        CasBlock block = new CasBlock();
                        block.type = BT_SYSTEM;
                        block.addr = addr;
                        block.size = count;
                        block.data = new byte[count];

                        int csum = addrLo + addrHi;
                        for (int i = 0; i < count; i++) {
                            block.data[i] = data[pos++];
                            csum += (block.data[i] & 0xFF);
                        }
                        csum &= 0xFF;

                        int fileCsum = data[pos++] & 0xFF;
                        block.csum = fileCsum;

                        if (fileCsum != csum) {
                            System.out.println(
                                    "Warning: Checksum mismatch at block "
                                            + result.blocks.size()
                                            + " (expected 0x"
                                            + Integer.toHexString(csum)
                                            + ", got 0x"
                                            + Integer.toHexString(fileCsum)
                                            + ")");
                        }

                        result.blocks.add(block);
                        break;
                    }

                case CAS_SYSTEM_ENTRY:
                    {
                        // 0x78 - Entry point block
                        if (pos + 2 > data.length) {
                            result.errorMessage = "Unexpected end of file in entry block";
                            return false;
                        }

                        int entryLo = data[pos++] & 0xFF;
                        int entryHi = data[pos++] & 0xFF;
                        result.entryPoint = entryLo | (entryHi << 8);

                        CasBlock block = new CasBlock();
                        block.type = BT_ENTRY;
                        block.addr = result.entryPoint;
                        block.size = 0;
                        result.blocks.add(block);

                        System.out.println(
                                "SYSTEM entry point: 0x" + Integer.toHexString(result.entryPoint));

                        // Usually this is the end, but some tapes have more blocks
                        break;
                    }

                case CAS_SYSTEM_FILENAME:
                    {
                        // 0x43 - Filename block (can appear mid-tape for multi-file tapes)
                        StringBuilder filename = new StringBuilder();
                        while (pos < data.length) {
                            int c = data[pos] & 0xFF;
                            if (c >= 32 && c < 127 && c != CAS_SYSTEM_DATA) {
                                filename.append((char) c);
                                pos++;
                            } else {
                                break;
                            }
                        }
                        if (result.filename == null || result.filename.isEmpty()) {
                            result.filename = filename.toString().trim();
                        }

                        CasBlock block = new CasBlock();
                        block.type = BT_FILENAME;
                        block.data = filename.toString().getBytes();
                        block.size = block.data.length;
                        result.blocks.add(block);
                        break;
                    }

                case CAS_SYSTEM_HEADER:
                    {
                        // 0x55 - Header block (skip filename portion)
                        int skipCount = 0;
                        while (pos < data.length && skipCount < 6) {
                            int c = data[pos] & 0xFF;
                            if (c == CAS_SYSTEM_DATA) {
                                break;
                            }
                            pos++;
                            skipCount++;
                        }
                        break;
                    }

                case 0x00:
                    // Silence/padding - skip
                    break;

                default:
                    // Unknown block type or end of tape
                    if (result.blocks.isEmpty()) {
                        result.errorMessage =
                                "Unknown block type: 0x" + Integer.toHexString(blockType);
                        return false;
                    }
                    // Probably just trailing garbage, we're done
                    return true;
            }
        }

        return true;
    }

    /** Parse BASIC blocks */
    private static boolean parseBasicBlocks(byte[] data, int startPos, CasResult result) {
        int pos = startPos;

        while (pos + 2 <= data.length) {
            // Read next line address
            int addrLo = data[pos++] & 0xFF;
            int addrHi = data[pos++] & 0xFF;
            int addr = addrLo | (addrHi << 8);

            // Address 0x0000 marks end of BASIC program
            if (addr == 0) {
                break;
            }

            if (pos + 2 > data.length) {
                result.errorMessage = "Unexpected end of file in BASIC line header";
                return false;
            }

            // Read line number
            int lineLo = data[pos++] & 0xFF;
            int lineHi = data[pos++] & 0xFF;
            int lineNum = lineLo | (lineHi << 8);

            // Read line data until 0x00 terminator
            ByteArrayOutputStream lineData = new ByteArrayOutputStream();
            while (pos < data.length) {
                int b = data[pos++] & 0xFF;
                if (b == 0x00) {
                    break;
                }
                lineData.write(b);
            }

            CasBlock block = new CasBlock();
            block.type = BT_BASIC;
            block.addr = addr;
            block.line = lineNum;
            block.data = lineData.toByteArray();
            block.size = block.data.length;
            result.blocks.add(block);
        }

        return true;
    }

    /** Find first occurrence of a byte value */
    private static int findByte(byte[] data, int value) {
        for (int i = 0; i < data.length; i++) {
            if ((data[i] & 0xFF) == value) {
                return i;
            }
        }
        return -1;
    }

    /** Extract filename from header bytes */
    private static String extractFilename(int[] header, int start, int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length && (start + i) < header.length; i++) {
            char c = (char) header[start + i];
            if (c >= 32 && c < 127) {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }
}
