/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for NDR Klein Computer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nkc;

import jemu.core.device.memory.Memory;

public final class NKCMemory extends Memory {
    final byte[] ram = new byte[65536], rom = new byte[32768];

    NKCMemory() {
        super("NKC ROA64", 16);
    }

    public int readByte(int addr) {
        addr &= 65535;
        return (addr < 32768 ? rom[addr] : ram[addr]) & 255;
    }

    public int writeByte(int addr, int value) {
        addr &= 65535;
        if (addr >= 32768) ram[addr] = (byte) value;
        return value & 255;
    }

    public byte[] getMemory() {
        return ram;
    }
}
