package jemu.system.msx2;

/**
 * Interface für alle MSX Cartridge-Typen
 */
public interface MSXCartridge {
    
    int read(int address);
    
    void write(int address, int value);
    
    void reset();
    
    String getTypeName();
}