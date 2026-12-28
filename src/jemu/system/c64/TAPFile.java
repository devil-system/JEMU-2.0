/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the TAP File hardware component for Commodore 64.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c64;

import java.io.*;

/** TAP file parser. */
public class TAPFile {

    public static final byte[] SIGNATURE = {
        'C', '6', '4', '-', 'T', 'A', 'P', 'E', '-', 'R', 'A', 'W'
    };

    public static final int CYCLES_PER_SECOND = 985248;

    protected int version;
    protected byte[] data;
    protected int dataSize;
    protected int dataPos;

    // Statistics
    protected int totalPulses;
    protected int minPulse = Integer.MAX_VALUE;
    protected int maxPulse = 0;
    protected long totalCycles = 0;

    public TAPFile() {
        reset();
    }

    public void clear() {
        data = null;
        dataPos = 0;
        totalPulses = 0;
        version = 0;
    }

    public void reset() {
        version = 0;
        data = null;
        dataSize = 0;
        dataPos = 0;
        totalPulses = 0;
        minPulse = Integer.MAX_VALUE;
        maxPulse = 0;
        totalCycles = 0;
    }

    public void load(String filename) throws Exception {
        try (FileInputStream fis = new FileInputStream(filename)) {
            load(fis);
        }
    }

    public void load(InputStream in) throws Exception {
        reset();

        byte[] header = new byte[20];
        int totalRead = 0;
        while (totalRead < 20) {
            int r = in.read(header, totalRead, 20 - totalRead);
            if (r < 0) {
                throw new Exception("Invalid TAP: header too short");
            }
            totalRead += r;
        }

        // Verify signature
        for (int i = 0; i < 12; i++) {
            if (header[i] != SIGNATURE[i]) {
                throw new Exception("Invalid TAP signature");
            }
        }

        version = header[12] & 0xff;

        // Data size (little-endian)
        dataSize =
                (header[16] & 0xff)
                        | ((header[17] & 0xff) << 8)
                        | ((header[18] & 0xff) << 16)
                        | ((header[19] & 0xff) << 24);

        System.out.println("TAP version: " + version);
        System.out.println("TAP data size: " + dataSize + " bytes");

        // Read data
        data = new byte[dataSize];
        totalRead = 0;
        while (totalRead < dataSize) {
            int r = in.read(data, totalRead, dataSize - totalRead);
            if (r < 0) {
                break;
            }
            totalRead += r;
        }

        if (totalRead < dataSize) {
            System.out.println("Warning: TAP truncated");
            dataSize = totalRead;
        }

        dataPos = 0;
        analyzePulses();

        System.out.println("TAP Analysis:");
        System.out.println("  Total pulses: " + totalPulses);
        System.out.println("  Pulse range: " + minPulse + " - " + maxPulse + " cycles");
        System.out.println(
                "  Duration: " + String.format("%.2f", getDurationSeconds()) + " seconds");
    }

    protected void analyzePulses() {
        int pos = 0;
        totalPulses = 0;
        totalCycles = 0;
        minPulse = Integer.MAX_VALUE;
        maxPulse = 0;

        while (pos < dataSize) {
            int b = data[pos++] & 0xff;
            int cycles;

            if (b > 0) {
                cycles = b * 8;
            } else if (version == 0) {
                cycles = 2048; // 256 * 8
            } else {
                if (pos + 3 <= dataSize) {
                    cycles =
                            (data[pos] & 0xff)
                                    | ((data[pos + 1] & 0xff) << 8)
                                    | ((data[pos + 2] & 0xff) << 16);
                    pos += 3;
                } else {
                    break;
                }
            }

            totalPulses++;
            totalCycles += cycles;

            if (cycles < minPulse) {
                minPulse = cycles;
            }
            if (cycles > maxPulse) {
                maxPulse = cycles;
            }
        }

        if (totalPulses == 0) {
            minPulse = 0;
        }
    }

    /** Get next pulse in CPU cycles. */
    public int getNextPulse() {
        if (data == null || dataPos >= dataSize) {
            return 0;
        }

        int b = data[dataPos++] & 0xff;

        if (b > 0) {
            return b * 8;
        }

        if (version == 0) {
            return 2048;
        }

        // Version 1+: 3-byte value
        if (dataPos + 3 <= dataSize) {
            int cycles =
                    (data[dataPos++] & 0xff)
                            | ((data[dataPos++] & 0xff) << 8)
                            | ((data[dataPos++] & 0xff) << 16);
            return cycles;
        }

        dataPos = dataSize;
        return 0;
    }

    public void rewind() {
        dataPos = 0;
    }

    /** Set position in data stream. */
    public void setPosition(int pos) {
        if (pos >= 0 && pos <= dataSize) {
            dataPos = pos;
        }
    }

    /** Get current position in data stream. */
    public int getPosition() {
        return dataPos;
    }

    public int getVersion() {
        return version;
    }

    public int getDataSize() {
        return dataSize;
    }

    public boolean isLoaded() {
        return data != null && dataSize > 0;
    }

    /** Raw TAP data region (after the 20-byte header) — for snapshots. */
    public byte[] getRawData() {
        return data;
    }

    /** Current byte position in the TAP data stream (next pulse to read). */
    public int getDataPos() {
        return dataPos;
    }

    /** Number of pulses that precede the current dataPos. */
    public int getPulsePosition() {
        int pos = 0;
        int count = 0;
        while (pos < dataPos && pos < dataSize) {
            int b = data[pos++] & 0xff;
            if (b > 0) {
                count++;
            } else if (version == 0) {
                count++;
            } else {
                if (pos + 3 <= dataSize) {
                    pos += 3;
                    count++;
                } else {
                    break;
                }
            }
        }
        return count;
    }

    public boolean isEndOfTape() {
        return dataPos >= dataSize;
    }

    public int getProgress() {
        return (!isLoaded() || dataSize == 0) ? 0 : (dataPos * 100) / dataSize;
    }

    public int getTotalPulses() {
        return totalPulses;
    }

    public int getMinPulse() {
        return minPulse;
    }

    public int getMaxPulse() {
        return maxPulse;
    }

    public double getDurationSeconds() {
        return (double) totalCycles / CYCLES_PER_SECOND;
    }
}
