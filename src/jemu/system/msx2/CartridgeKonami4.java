/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Cartridge Konami4 hardware component for MSX2.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/**
 * Konami MegaROM (ohne SCC) - MAP_KONAMI4 n * 8K Bänke, 4 Bänke ab 0x4000 Bank 1 (0x4000) ist FEST
 * auf Seite 0! Bank 2-4 schaltbar durch Schreiben an: 0x6000-0x7FFF -> Bank 2 0x8000-0x9FFF -> Bank
 * 3 0xA000-0xBFFF -> Bank 4
 */
public class CartridgeKonami4 implements MSXCartridge {

    private final byte[] bytes;
    private final int numBanks;

    // Offsets: bank + address = Index in bytes[]
    // Bank 1 fest: offset = -0x4000 (bytes[address - 0x4000])
    private int bank2Offset;
    private int bank3Offset;
    private int bank4Offset;

    public CartridgeKonami4(byte[] data) {
        int len = data.length;
        int banks = len / 8192;
        // Auf nächste 2er-Potenz aufrunden
        int po2 = 1;
        while (po2 < banks) po2 <<= 1;
        this.bytes = new byte[po2 * 8192];
        System.arraycopy(data, 0, this.bytes, 0, Math.min(data.length, this.bytes.length));
        this.numBanks = po2;
    }

    @Override
    public void reset() {
        // Alle Bänke starten bei Seite 0
        bank2Offset = -0x6000;
        bank3Offset = -0x8000;
        bank4Offset = -0xA000;
    }

    @Override
    public int read(int address) {
        switch (address & 0xE000) {
            case 0x4000:
                return bytes[address - 0x4000] & 0xFF; // Bank 1 FEST
            case 0x6000:
                return safeRead(bank2Offset + address);
            case 0x8000:
                return safeRead(bank3Offset + address);
            case 0xA000:
                return safeRead(bank4Offset + address);
            default:
                return 0xFF;
        }
    }

    @Override
    public void write(int address, int value) {
        if (address >= 0x6000 && address < 0x8000)
            bank2Offset = ((value % numBanks) << 13) - 0x6000;
        else if (address >= 0x8000 && address < 0xA000)
            bank3Offset = ((value % numBanks) << 13) - 0x8000;
        else if (address >= 0xA000 && address < 0xC000)
            bank4Offset = ((value % numBanks) << 13) - 0xA000;
    }

    private int safeRead(int idx) {
        if (idx >= 0 && idx < bytes.length) return bytes[idx] & 0xFF;
        return 0xFF;
    }

    @Override
    public String getTypeName() {
        return "Konami4";
    }
}
