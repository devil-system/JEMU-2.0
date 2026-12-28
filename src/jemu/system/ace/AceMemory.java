/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Three independent 1K RAM banks with the original Ace address mirrors.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ace;

import jemu.core.device.memory.Memory;

/** Three independent 1K RAM banks with the original Ace address mirrors. */
public final class AceMemory extends Memory {
    final byte[] video = new byte[1024], glyphs = new byte[1024], user = new byte[1024];
    private final byte[] rom = new byte[8192], expansion = new byte[49152];
    private int expansionKB = 16;

    public AceMemory() {
        super("Jupiter Ace memory", 65536);
    }

    public void setROM(byte[] b) {
        if (b.length != 8192) throw new IllegalArgumentException("Ace ROM must be 8K");
        System.arraycopy(b, 0, rom, 0, 8192);
    }

    public int getRamKB() {
        return expansionKB + 3;
    }

    public void setRamKB(int n) {
        if (n != 3 && n != 19 && n != 35 && n != 51)
            throw new IllegalArgumentException("Ace RAM size");
        expansionKB = n - 3;
    }

    public int readByte(int a) {
        a &= 65535;
        if (a < 8192) return rom[a] & 255;
        if (a < 10240) return video[a & 1023] & 255;
        if (a < 12288) return 255;
        if (a < 16384) return user[a & 1023] & 255;
        return a < 16384 + expansionKB * 1024 ? expansion[a - 16384] & 255 : 255;
    }

    public int writeByte(int a, int v) {
        a &= 65535;
        if (a >= 8192 && a < 10240) video[a & 1023] = (byte) v;
        else if (a >= 10240 && a < 12288) glyphs[a & 1023] = (byte) v;
        else if (a >= 12288 && a < 16384) user[a & 1023] = (byte) v;
        else if (a >= 16384 && a < 16384 + expansionKB * 1024) expansion[a - 16384] = (byte) v;
        return v & 255;
    }
}
