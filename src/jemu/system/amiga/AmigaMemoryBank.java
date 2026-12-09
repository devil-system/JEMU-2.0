package jemu.system.amiga;

interface AmigaMemoryBank {
    int readByte(int address);

    void writeByte(int address, int value);
}
