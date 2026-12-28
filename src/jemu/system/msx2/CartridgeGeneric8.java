/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Cartridge Generic8 hardware component for MSX2.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/**
 * Generic 8K MegaROM (MAP_GEN8) Schreiben an beliebige Adresse im 0x4000-0xBFFF Bereich schaltet
 * die Bank für die entsprechende 8K-Seite
 */
public class CartridgeGeneric8 implements MSXCartridge {

    private final byte[] bytes;
    private final int numBanks;

    private int bank1Offset;
    private int bank2Offset;
    private int bank3Offset;
    private int bank4Offset;

    public CartridgeGeneric8(byte[] data) {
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
        if (address < 0x4000 || address >= 0xC000) return;
        int bank = (address - 0x4000) >> 13;
        int newOffset = ((value % numBanks) << 13);
        switch (bank) {
            case 0:
                bank1Offset = newOffset - 0x4000;
                break;
            case 1:
                bank2Offset = newOffset - 0x6000;
                break;
            case 2:
                bank3Offset = newOffset - 0x8000;
                break;
            case 3:
                bank4Offset = newOffset - 0xA000;
                break;
        }
    }

    private int safeRead(int idx) {
        if (idx >= 0 && idx < bytes.length) return bytes[idx] & 0xFF;
        return 0xFF;
    }

    @Override
    public String getTypeName() {
        return "Generic8";
    }
}
