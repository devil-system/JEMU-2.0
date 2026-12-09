package jemu.system.a1200;

interface AmigaMemoryBank {
    int readByte(int address);

    void writeByte(int address, int value);
}
