package jemu.system.a500;

interface AmigaMemoryBank {
    int readByte(int address);

    void writeByte(int address, int value);
}
