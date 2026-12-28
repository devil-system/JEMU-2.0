/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for VZ200/VZ300.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.vz;

import jemu.core.device.memory.*;

/**
 * VZ Memory Map: 0x0000 - 0x3FFF: BASIC ROM (16KB) 0x4000 - 0x5FFF: VZDOS ROM (up to 8KB, optional)
 * 0x6000 - 0x67FF: Unmapped / mirrors 0x6800 - 0x6FFF: I/O area (handled by VZ class) 0x7000 -
 * 0x77FF: Video RAM (2KB) 0x7800 - 0xFFFF: User RAM
 */
public class VZMemory extends Memory {

    protected byte[] mem = new byte[64 * KB];

    protected byte[] vzdosRom = null;
    protected boolean vzdosEnabled = false;

    public VZMemory() {
        super("VZ Memory", 64 * KB);
    }

    public void setVZDOS(byte[] rom) {
        if (rom != null && rom.length > 0) {
            int maxSize = 0x2000; // 8KB max
            vzdosRom = new byte[maxSize];
            int copyLen = Math.min(rom.length, maxSize);
            System.arraycopy(rom, 0, vzdosRom, 0, copyLen);
            // Also write to main memory so disassembler/debugger can see it
            System.arraycopy(vzdosRom, 0, mem, 0x4000, copyLen);
            vzdosEnabled = true;
            System.out.println(
                    "VZMemory: VZDOS ROM mapped at 0x4000-0x"
                            + Integer.toHexString(0x3FFF + copyLen)
                            + " ("
                            + rom.length
                            + " bytes)");
        } else {
            if (vzdosRom != null)
                java.util.Arrays.fill(mem, 0x4000, 0x4000 + vzdosRom.length, (byte) 0);
            vzdosRom = null;
            vzdosEnabled = false;
        }
    }

    public boolean isVZDOSEnabled() {
        return vzdosEnabled;
    }

    public void setVZDOSEnabled(boolean enabled) {
        this.vzdosEnabled = enabled && vzdosRom != null;
    }

    @Override
    public int readByte(int address) {
        address &= 0xFFFF;

        // VZDOS ROM overlay at 0x4000
        if (vzdosEnabled
                && vzdosRom != null
                && address >= 0x4000
                && address < 0x4000 + vzdosRom.length) {
            return vzdosRom[address - 0x4000] & 0xFF;
        }

        return mem[address] & 0xff;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;

        // Protect VZDOS ROM from writes
        if (vzdosEnabled
                && vzdosRom != null
                && address >= 0x4000
                && address < 0x4000 + vzdosRom.length) {
            return value & 0xff;
        }

        mem[address] = (byte) value;
        return value & 0xff;
    }

    public void setMemory(int address, byte[] data) {
        System.arraycopy(data, 0, mem, address, data.length);
    }

    public byte[] getMemory() {
        return mem;
    }
}
