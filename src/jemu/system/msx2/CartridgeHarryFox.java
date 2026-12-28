/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Cartridge Harry Fox hardware component for MSX2.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/**
 * Harry Fox Cartridge 64K ROM mit 4 * 16K Bänken (Pages 0-3) Bank 1 (0x4000): Schreiben
 * 0x6000-0x6FFF, bit0: 0=Page0, 1=Page2 Bank 2 (0x8000): Schreiben 0x7000-0x7FFF, bit0: 0=Page1,
 * 1=Page3
 */
public class CartridgeHarryFox implements MSXCartridge {

    private final byte[] bytes;

    private int bank1Offset;
    private int bank2Offset;

    public CartridgeHarryFox(byte[] data) {
        this.bytes = new byte[data.length];
        System.arraycopy(data, 0, this.bytes, 0, data.length);
    }

    @Override
    public void reset() {
        bank1Offset = -0x4000;
        bank2Offset = -0x4000;
    }

    @Override
    public int read(int address) {
        if (address >= 0x4000 && address < 0x8000) return safeRead(bank1Offset + address);
        if (address >= 0x8000 && address < 0xC000) return safeRead(bank2Offset + address);
        return 0xFF;
    }

    @Override
    public void write(int address, int value) {
        if (address >= 0x6000 && address < 0x7000)
            bank1Offset = ((value & 1) != 0 ? 0x8000 : 0) - 0x4000; // Page 0 oder 2
        else if (address >= 0x7000 && address < 0x8000)
            bank2Offset = ((value & 1) != 0 ? 0xC000 : 0x4000) - 0x8000; // Page 1 oder 3
    }

    private int safeRead(int idx) {
        if (idx >= 0 && idx < bytes.length) return bytes[idx] & 0xFF;
        return 0xFF;
    }

    @Override
    public String getTypeName() {
        return "HarryFox";
    }
}
