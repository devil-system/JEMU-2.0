package jemu.system.msx2;

/**
 * Standard-ROM ohne Banking (8K, 16K, 32K, 48K, 64K)
 * Wird direkt in Slot-Memory geladen, kein dynamisches Banking
 */
public class CartridgeNormal implements MSXCartridge {
    
    private final byte[] bytes;
    private final int startAddress;
    private final int endAddress;
    
    /**
     * @param data ROM-Daten
     * @param startAddr Startadresse im 64K-Adressraum (z.B. 0x0000, 0x4000, 0x8000)
     */
    public CartridgeNormal(byte[] data, int startAddr) {
        this.bytes = new byte[data.length];
        System.arraycopy(data, 0, this.bytes, 0, data.length);
        this.startAddress = startAddr;
        this.endAddress = startAddr + data.length;
    }
    
    @Override
    public int read(int address) {
        if (address >= startAddress && address < endAddress)
            return bytes[address - startAddress] & 0xFF;
        return 0xFF;
    }
    
    @Override
    public void write(int address, int value) {
        // ROM - Schreibzugriffe ignoriert
    }
    
    @Override
    public void reset() {
        // Nichts zu tun
    }
    
    @Override
    public String getTypeName() {
        return "Normal";
    }
}