/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Cartridge Konami5 hardware component for MSX2.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/**
 * Konami MegaROM mit SCC - MAP_KONAMI5 n * 8K Bänke, 4 Bänke ab 0x4000 Bank-Switching durch
 * Schreiben an: 0x5000-0x57FF -> Bank 1 (0x4000) 0x7000-0x77FF -> Bank 2 (0x6000) 0x9000-0x97FF ->
 * Bank 3 (0x8000) 0xB000-0xB7FF -> Bank 4 (0xA000)
 */
public class CartridgeKonami5 implements MSXCartridge {

    private final byte[] bytes;
    private final int numBanks;

    private int bank1Offset;
    private int bank2Offset;
    private int bank3Offset;
    private int bank4Offset;

    public CartridgeKonami5(byte[] data) {
        int banks = data.length / 8192;
        int po2 = 1;
        while (po2 < banks) po2 <<= 1;
        this.bytes = new byte[po2 * 8192];
        System.arraycopy(data, 0, this.bytes, 0, Math.min(data.length, this.bytes.length));
        this.numBanks = po2;
    }

    @Override
    public void reset() {
        bank1Offset = -0x4000;
        bank2Offset = -0x6000;
        bank3Offset = -0x8000;
        bank4Offset = -0xA000;
    }

    @Override
    public int read(int address) {
        switch (address & 0xE000) {
            case 0x4000:
                return safeRead(bank1Offset + address);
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
        if (address >= 0x5000 && address < 0x5800)
            bank1Offset = ((value % numBanks) << 13) - 0x4000;
        else if (address >= 0x7000 && address < 0x7800)
            bank2Offset = ((value % numBanks) << 13) - 0x6000;
        else if (address >= 0x9000 && address < 0x9800)
            bank3Offset = ((value % numBanks) << 13) - 0x8000;
        else if (address >= 0xB000 && address < 0xB800)
            bank4Offset = ((value % numBanks) << 13) - 0xA000;
    }

    private int safeRead(int idx) {
        if (idx >= 0 && idx < bytes.length) return bytes[idx] & 0xFF;
        return 0xFF;
    }

    @Override
    public String getTypeName() {
        return "Konami5/SCC";
    }
}
