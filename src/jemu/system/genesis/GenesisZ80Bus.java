/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Routes hardware bus reads and writes for Sega Mega Drive/Genesis.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.genesis;

import jemu.core.device.memory.Memory;

final class GenesisZ80Bus extends Memory {

    private final GenesisMemory memory;

    GenesisZ80Bus(GenesisMemory memory) {
        super("Genesis Z80 Bus", 0x10000);
        this.memory = memory;
    }

    @Override
    public int readByte(int address) {
        return memory.readZ80Memory(address);
    }

    @Override
    public int writeByte(int address, int value) {
        memory.writeZ80Memory(address, value);
        return value & 0xff;
    }
}
