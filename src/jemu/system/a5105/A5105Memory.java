/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      SVG primary slots: ROM=0, DSE ROM=1, onboard 64K=2, optional MSX mapper=3.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a5105;

import jemu.core.device.memory.Memory;
import java.util.Arrays;
/** SVG primary slots: ROM=0, DSE ROM=1, onboard 64K=2, optional MSX mapper=3. */
public final class A5105Memory extends Memory {
    final byte[] ram = new byte[65536];
    private byte[] rom = new byte[0], diskRom = new byte[0], mapper = new byte[0];
    private int slots;
    private final int[] banks = {3, 2, 1, 0};

    public A5105Memory() {
        super("A5105 SVG memory", 65536);
    }

    void setROMs(byte[] main, byte[] disk) {
        rom = main;
        diskRom = disk;
    }

    public void setMapperSizeKB(int kb) {
        if (kb != 0
                && kb != 128
                && kb != 256
                && kb != 512
                && kb != 1024
                && kb != 2048
                && kb != 4096) throw new IllegalArgumentException("Unsupported mapper size");
        mapper = new byte[kb * 1024];
        resetMapper();
    }

    public int getMapperSizeKB() {
        return mapper.length / 1024;
    }

    public void resetMapper() {
        for (int p = 0; p < 4; p++) banks[p] = 3 - p;
    }

    public void reset() {
        slots = 0;
        resetMapper();
    }

    public void setSlots(int v) {
        slots = v & 255;
    }

    public int getSlots() {
        return slots;
    }

    public int readMapper(int p) {
        return mapper.length == 0 ? 255 : (banks[p & 3] | (~(mapper.length / 16384 - 1) & 255));
    }

    public void writeMapper(int p, int v) {
        if (mapper.length != 0) banks[p & 3] = v & (mapper.length / 16384 - 1);
    }

    public int readByte(int a) {
        a &= 65535;
        int p = a >>> 14, s = (slots >>> (p * 2)) & 3;
        if (s == 0) return a < rom.length ? rom[a] & 255 : 255;
        if (s == 1) return p == 1 && diskRom.length > 0 ? diskRom[a & 16383] & 255 : 255;
        if (s == 2) return ram[a] & 255;
        return mapper.length == 0 ? 255 : mapper[banks[p] * 16384 + (a & 16383)] & 255;
    }

    public int writeByte(int a, int v) {
        a &= 65535;
        int p = a >>> 14, s = (slots >>> (p * 2)) & 3;
        if (s == 2) ram[a] = (byte) v;
        else if (s == 3 && mapper.length > 0) mapper[banks[p] * 16384 + (a & 16383)] = (byte) v;
        return v;
    }

    public byte[] getRAM() {
        return ram;
    }
}
