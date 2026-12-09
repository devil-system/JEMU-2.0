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
