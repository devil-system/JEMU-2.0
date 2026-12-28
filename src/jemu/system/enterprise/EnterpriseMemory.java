/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Enterprise 64/128 memory: 256 segments of 16K (4 MB space), paged into four 16K
 *               pages by DAVE registers 0xB0-0xB3 (reference: ep128emu Memory_/Dave
 *               setMemoryPage).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.enterprise;

import jemu.core.device.memory.Memory;

/**
 * Enterprise 64/128 memory: 256 segments of 16K (4 MB space), paged into four 16K pages by DAVE
 * registers 0xB0-0xB3 (reference: ep128emu Memory_/Dave setMemoryPage). ROM sockets occupy the low
 * segments (EXOS at 0/1, cartridges above), RAM sits directly behind the ROMs starting at segment 4
 * as on the real machine (EXOS probes segment 4 with OUT (B0),4 right after reset).
 */
public class EnterpriseMemory extends Memory {

    public static final int SEGMENT_SIZE = 0x4000;

    private int ramSizeKB;

    public int getRAMSizeKB() {
        return ramSizeKB;
    }

    public void clearROM(int seg) {
        romSegment[seg] = false;
        segments[seg] = null;
    }

    public void configureRAM(int kb) {
        if (kb != 64
                && kb != 128
                && kb != 256
                && kb != 512
                && kb != 1024
                && kb != 2048
                && kb != 4096) throw new IllegalArgumentException("RAM size");
        ramSizeKB = kb;
        for (int seg = 0; seg < 252; seg++)
            if (!romSegment[seg])
                segments[seg] = seg >= 256 - kb / 16 ? new byte[SEGMENT_SIZE] : null;
    }

    private final byte[][] segments = new byte[256][];
    private final boolean[] romSegment = new boolean[256];
    final int[] page = new int[4];

    /* Segments 0xFC-0xFF form one contiguous 64K video RAM block that
     * NICK addresses with plain 16-bit offsets (ep128emu memory.cpp:
     * videoMemory, segmentTable[0xFC+i] = &videoMemory[i << 14]). */
    final byte[] videoRam = new byte[0x10000];

    private final boolean watchLPB = Boolean.getBoolean("enterprise.ramWatch");

    public EnterpriseMemory(int ramKilobytes) {
        super("Enterprise Memory", 0x400000);
        ramSizeKB = ramKilobytes;
        java.util.Arrays.fill(videoRam, (byte) 0xff);
        /* The 64K video RAM is always present (that is the EP64 base
         * memory); an EP128 adds 64K expansion RAM at 0xF8-0xFB, exactly
         * like the reference loads RAM below the video block.  Larger
         * configurations (external RAM expansions up to 4 MB) keep filling
         * segments downwards; ROM sockets loaded later take precedence. */
        for (int seg = 0xfb, left = ramKilobytes - 64; left > 0 && seg >= 0; seg--, left -= 16) {
            segments[seg] = new byte[SEGMENT_SIZE];
        }
    }

    public int videoRead(int addr) {
        return videoRam[addr & 0xffff] & 0xff;
    }

    public void videoWrite(int addr, int value) {
        videoRam[addr & 0xffff] = (byte) value;
    }

    /** Loads a 16K ROM image into the given segment. */
    public void loadROM(int segment, byte[] data) {
        segment &= 0xff;
        byte[] rom = new byte[SEGMENT_SIZE];
        java.util.Arrays.fill(rom, (byte) 0xff);
        if (data != null) {
            System.arraycopy(data, 0, rom, 0, Math.min(data.length, SEGMENT_SIZE));
        }
        segments[segment] = rom;
        romSegment[segment] = true;
    }

    public void setPage(int n, int segment) {
        page[n & 3] = segment & 0xff;
    }

    public int getPage(int n) {
        return page[n & 3];
    }

    private byte[] seg(int s) {
        return segments[s];
    }

    @Override
    public int readByte(int address) {
        int s = page[(address >> 14) & 3];
        if (s >= 0xfc) {
            return videoRam[((s - 0xfc) << 14) | (address & 0x3fff)] & 0xff;
        }
        byte[] m = seg(s);
        return m == null ? 0xff : m[address & 0x3fff] & 0xff;
    }

    @Override
    public int writeByte(int address, int value) {
        int s = page[(address >> 14) & 3];
        if (s >= 0xfc) {
            int voff = ((s - 0xfc) << 14) | (address & 0x3fff);
            videoRam[voff] = (byte) value;
            if (watchLPB && voff >= 0xcf90 && voff < 0xcfc0) {
                System.out.printf("RAMW videoRam[%04X]=%02X%n", voff, value & 0xff);
            }
            return value & 0xff;
        }
        byte[] m = seg(s);
        if (m != null && !romSegment[s]) {
            m[address & 0x3fff] = (byte) value;
        }
        return value & 0xff;
    }

    @Override
    public void reset() {
        /* DAVE reset clears the page registers (ep128emu Dave::reset
         * writes 0 to registers 0x10-0x13), so segment 0 (EXOS) becomes
         * visible in all four pages and the reset vector at 0x0000
         * fetches EXOS code. */
        page[0] = 0;
        page[1] = 0;
        page[2] = 0;
        page[3] = 0;
    }
}
