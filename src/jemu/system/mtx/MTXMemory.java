/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MTX common 16K, paged RAM and ROM/CP-M memory models.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.mtx;

import java.util.Arrays;
import jemu.core.device.memory.Memory;
/** MTX common 16K, paged RAM and ROM/CP-M memory models. */
public final class MTXMemory extends Memory {
    private final byte[] ram = new byte[65536], os = new byte[8192], rom = new byte[65536];
    private int size = 65536, bank;

    public MTXMemory() {
        super("Memotech MTX banked memory", 65536);
        Arrays.fill(rom, (byte) 255);
    }

    public void setROM(byte[] o, byte[] b, byte[] a) {
        if (o.length != 8192 || b.length != 8192 || a.length != 8192)
            throw new IllegalArgumentException("MTX ROM sizes");
        System.arraycopy(o, 0, os, 0, 8192);
        System.arraycopy(b, 0, rom, 0, 8192);
        System.arraycopy(a, 0, rom, 8192, 8192);
    }

    public void reset() {
        bank = 0;
    }

    public void select(int v) {
        bank = v & 255;
    }

    public int getBank() {
        return bank;
    }

    public void setRamKB(int n) {
        if (n != 32 && n != 64) throw new IllegalArgumentException("MTX RAM");
        size = n * 1024;
    }

    public int getRamKB() {
        return size / 1024;
    }

    private int physical(int a) {
        if (a >= 0xc000) return a - 0xc000;
        int page = bank & 15;
        if ((bank & 128) == 0) {
            if (a < 0x4000) return -1;
            return a < 0x8000
                    ? (page == 0 ? 0x8000 : 0x10000 + (page - 1) * 0x8000) + (a & 16383)
                    : (page == 0 ? 0x4000 : 0xc000 + (page - 1) * 0x8000) + (a & 16383);
        }
        if (page == 0)
            return a < 0x4000
                    ? 0xc000 + a
                    : a < 0x8000 ? 0x8000 + (a & 16383) : 0x4000 + (a & 16383);
        return 0x10000 + (page - 1) * 0xc000 + a;
    }

    public int readByte(int a) {
        a &= 65535;
        if ((bank & 128) == 0 && a < 0x4000)
            return a < 8192 ? os[a] & 255 : rom[((bank >>> 4) & 7) * 8192 + (a & 8191)] & 255;
        int p = physical(a);
        return p >= 0 && p < size ? ram[p] & 255 : 255;
    }

    public int writeByte(int a, int v) {
        a &= 65535;
        int p = physical(a);
        if (p >= 0 && p < size) ram[p] = (byte) v;
        return v & 255;
    }
}
