/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      The Genesis has a native 16-bit 68000 bus.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.genesis;

import jemu.core.cpu.MC68000;

/**
 * The Genesis has a native 16-bit 68000 bus. In particular a VDP word read must be one peripheral
 * transaction, not two advancing byte reads. This adapter leaves the shared 68000 and other
 * machines unchanged.
 */
final class Genesis68000 extends MC68000 {
    private final GenesisMemory bus;

    Genesis68000(long clock, GenesisMemory bus) {
        super(clock);
        this.bus = bus;
    }

    @Override
    protected int read16(int address) {
        address &= 0xFFFFFF;
        if ((address & 1) != 0) return super.read16(address);
        boardMemoryAccess(address, false);
        return bus.readWord(address) & 0xFFFF;
    }

    @Override
    protected int read32(int address) {
        return (read16(address) << 16) | read16((address + 2) & 0xFFFFFF);
    }

    @Override
    protected void write16(int address, int value) {
        address &= 0xFFFFFF;
        if ((address & 1) != 0) {
            super.write16(address, value);
            return;
        }
        boardMemoryAccess(address, true);
        bus.writeWord(address, value);
    }

    @Override
    protected void write32(int address, int value) {
        write16(address, value >>> 16);
        write16((address + 2) & 0xFFFFFF, value);
    }
}
