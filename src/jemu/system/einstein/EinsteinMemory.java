/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Tatung Einstein.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.einstein;

import java.util.Arrays;
import jemu.core.device.memory.Memory;
/** 64K RAM; ROM overlays reads in the lower 32K, writes always reach RAM. */
public final class EinsteinMemory extends Memory {
    private final byte[] ram = new byte[65536], rom = new byte[32768];
    private boolean romEnabled = true;

    public EinsteinMemory() {
        super("Einstein 64K RAM", 65536);
        Arrays.fill(rom, (byte) 255);
    }

    public void setROM(byte[] bytes) {
        if (bytes.length != 8192) throw new IllegalArgumentException("MOS must be 8K");
        System.arraycopy(bytes, 0, rom, 0, 8192);
        System.arraycopy(bytes, 0, rom, 8192, 8192);
    }

    public void setExpansionROM(byte[] bytes) {
        if (bytes.length != 8192 && bytes.length != 16384)
            throw new IllegalArgumentException("Expansion ROM must be 8K or 16K");
        Arrays.fill(rom, 16384, 32768, (byte) 255);
        System.arraycopy(bytes, 0, rom, 16384, bytes.length);
        if (bytes.length == 8192) System.arraycopy(bytes, 0, rom, 24576, 8192);
    }

    public void reset() {
        romEnabled = true;
    }

    public boolean isROMEnabled() {
        return romEnabled;
    }

    public void toggleROM() {
        romEnabled = !romEnabled;
    }

    public byte[] getRAM() {
        return ram;
    }

    public int readByte(int a) {
        a &= 65535;
        return (romEnabled && a < 32768 ? rom[a] : ram[a]) & 255;
    }

    public int writeByte(int a, int v) {
        ram[a & 65535] = (byte) v;
        return v & 255;
    }
}
