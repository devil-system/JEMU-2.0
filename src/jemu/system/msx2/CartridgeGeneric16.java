/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Generic 16K MegaROM (MAP_GEN16) Schreiben an beliebige Adresse im 0x4000-0x7FFF
 *               oder 0x8000-0xBFFF Bereich schaltet die entsprechende 16K-Bank.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/**
 * Generic 16K MegaROM (MAP_GEN16) Schreiben an beliebige Adresse im 0x4000-0x7FFF oder
 * 0x8000-0xBFFF Bereich schaltet die entsprechende 16K-Bank
 */
public class CartridgeGeneric16 implements MSXCartridge {

    private final byte[] bytes;
    private final int numBanks;

    private int bank1Offset;
    private int bank2Offset;

    public CartridgeGeneric16(byte[] data) {
        int banks = data.length / 16384;
        if (banks < 1) banks = 1;
        int po2 = 1;
        while (po2 < banks) po2 <<= 1;
        this.bytes = new byte[po2 * 16384];
        System.arraycopy(data, 0, this.bytes, 0, Math.min(data.length, this.bytes.length));
        this.numBanks = po2;
    }

    @Override
    public void reset() {
        bank1Offset = -0x4000;
        bank2Offset = -0x8000;
    }

    @Override
    public int read(int address) {
        if (address >= 0x4000 && address < 0x8000) return safeRead(bank1Offset + address);
        if (address >= 0x8000 && address < 0xC000) return safeRead(bank2Offset + address);
        return 0xFF;
    }

    @Override
    public void write(int address, int value) {
        if (address >= 0x4000 && address < 0x8000)
            bank1Offset = ((value % numBanks) << 14) - 0x4000;
        else if (address >= 0x8000 && address < 0xC000)
            bank2Offset = ((value % numBanks) << 14) - 0x8000;
    }

    private int safeRead(int idx) {
        if (idx >= 0 && idx < bytes.length) return bytes[idx] & 0xFF;
        return 0xFF;
    }

    @Override
    public String getTypeName() {
        return "Generic16";
    }
}
