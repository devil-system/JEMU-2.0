/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Four independent 16K windows over ROM, onboard RAM or PCMCIA SRAM.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nc;

import jemu.core.device.memory.Memory;
/** Four independent 16K windows over ROM, onboard RAM or PCMCIA SRAM. */
public final class NCMemory extends Memory {
    final NC machine;
    final byte[] ram;
    byte[] rom;
    final int[] banks = new int[4];

    NCMemory(NC machine) {
        super("Amstrad NC banked memory", 16);
        this.machine = machine;
        ram = new byte[machine.enhanced ? 131072 : 65536];
    }

    public int readByte(int address) {
        address &= 65535;
        int reg = banks[address >>> 14], offset = ((reg & 63) << 14) | (address & 16383);
        switch (reg >>> 6) {
            case 1:
                return ram[offset & (ram.length - 1)] & 255;
            case 2:
                return machine.cardRead(offset);
            default:
                return rom == null ? 255 : rom[offset & (rom.length - 1)] & 255;
        }
    }

    public int writeByte(int address, int value) {
        address &= 65535;
        int reg = banks[address >>> 14], offset = ((reg & 63) << 14) | (address & 16383);
        if ((reg >>> 6) == 1) ram[offset & (ram.length - 1)] = (byte) value;
        else if ((reg >>> 6) == 2) machine.cardWrite(offset, value);
        return value & 255;
    }

    public byte[] getMemory() {
        return ram;
    }
}
