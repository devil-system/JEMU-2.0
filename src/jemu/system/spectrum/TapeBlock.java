/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Handles ZX Spectrum TAP tape file format.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.spectrum;

/**
 * Handles ZX Spectrum TAP tape file format.
 *
 * <p>TAP Format: - Sequence of data blocks - Each block: 2 bytes length (LSB first) + data bytes -
 * First byte of data is flag: 0x00 = header, 0xFF = data - Last byte is XOR checksum of all data
 * bytes (including flag)
 *
 * <p>Header block (17 bytes after flag): - Byte 0: Type (0=Program, 1=Number array, 2=Character
 * array, 3=Code) - Bytes 1-10: Filename (padded with spaces) - Bytes 11-12: Length of data block -
 * Bytes 13-14: Parameter 1 (autostart line for Program, start address for Code) - Bytes 15-16:
 * Parameter 2 (program length for Program, 32768 for Code)
 *
 * @author Richard Wilson
 */
public class TapeBlock {

    public static final int FLAG_HEADER = 0x00;
    public static final int FLAG_DATA = 0xFF;

    public static final int TYPE_PROGRAM = 0;
    public static final int TYPE_NUMBER_ARRAY = 1;
    public static final int TYPE_CHAR_ARRAY = 2;
    public static final int TYPE_CODE = 3;

    protected int flag;
    protected byte[] data;
    protected int checksum;
    protected boolean checksumValid;

    // Header info (if this is a header block)
    protected int type;
    protected String filename;
    protected int dataLength;
    protected int param1;
    protected int param2;

    public TapeBlock(byte[] blockData) {
        if (blockData == null || blockData.length < 2) {
            this.data = new byte[0];
            this.flag = 0;
            return;
        }

        this.flag = blockData[0] & 0xFF;
        this.data = new byte[blockData.length - 2]; // Exclude flag and checksum
        System.arraycopy(blockData, 1, this.data, 0, this.data.length);
        this.checksum = blockData[blockData.length - 1] & 0xFF;

        // Verify checksum
        int calc = flag;
        for (byte b : data) {
            calc ^= (b & 0xFF);
        }
        this.checksumValid = (calc == checksum);

        // Parse header if this is a header block
        if (flag == FLAG_HEADER && data.length >= 17) {
            parseHeader();
        }
    }

    protected void parseHeader() {
        type = data[0] & 0xFF;

        // Extract filename (bytes 1-10)
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 10; i++) {
            char c = (char) (data[i] & 0xFF);
            if (c >= 32 && c < 127) {
                sb.append(c);
            }
        }
        filename = sb.toString().trim();

        dataLength = (data[11] & 0xFF) | ((data[12] & 0xFF) << 8);
        param1 = (data[13] & 0xFF) | ((data[14] & 0xFF) << 8);
        param2 = (data[15] & 0xFF) | ((data[16] & 0xFF) << 8);
    }

    public boolean isHeader() {
        return flag == FLAG_HEADER;
    }

    public boolean isData() {
        return flag == FLAG_DATA;
    }

    public int getFlag() {
        return flag;
    }

    public byte[] getData() {
        return data;
    }

    public int getChecksum() {
        return checksum;
    }

    public boolean isChecksumValid() {
        return checksumValid;
    }

    public int getType() {
        return type;
    }

    public String getFilename() {
        return filename;
    }

    public int getDataLength() {
        return dataLength;
    }

    public int getParam1() {
        return param1;
    }

    public int getParam2() {
        return param2;
    }

    public String getTypeString() {
        switch (type) {
            case TYPE_PROGRAM:
                return "Program";
            case TYPE_NUMBER_ARRAY:
                return "Number Array";
            case TYPE_CHAR_ARRAY:
                return "Character Array";
            case TYPE_CODE:
                return "Code";
            default:
                return "Unknown";
        }
    }

    @Override
    public String toString() {
        if (isHeader()) {
            return String.format(
                    "Header: %s \"%s\" len=%d param1=%d param2=%d",
                    getTypeString(), filename, dataLength, param1, param2);
        } else {
            return String.format("Data block: %d bytes", data.length);
        }
    }
}
