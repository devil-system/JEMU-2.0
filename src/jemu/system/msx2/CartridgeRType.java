/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Cartridge R Type hardware component for MSX2.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/**
 * R-Type Cartridge 384K ROM mit 24 * 16K Bänken Bank 1 (0x4000) fest auf Seite 0x0F Bank 2 (0x8000)
 * schaltbar durch Schreiben an 0x7000-0x7FFF
 */
public class CartridgeRType implements MSXCartridge {

    private final byte[] bytes;

    private int bank2Offset;

    public CartridgeRType(byte[] data) {
        this.bytes = new byte[data.length];
        System.arraycopy(data, 0, this.bytes, 0, data.length);
    }

    @Override
    public void reset() {
        bank2Offset = -0x8000;
    }

    @Override
    public int read(int address) {
        if (address >= 0x4000 && address < 0x8000) {
            // Bank 1 fest auf Seite 0x0F: 0x0F * 16384 = 0x3C000
            int idx = 0x3C000 + (address - 0x4000);
            if (idx < bytes.length) return bytes[idx] & 0xFF;
            return 0xFF;
        }
        if (address >= 0x8000 && address < 0xC000) return safeRead(bank2Offset + address);
        return 0xFF;
    }

    @Override
    public void write(int address, int value) {
        if (address >= 0x7000 && address < 0x8000) bank2Offset = ((value % 24) << 14) - 0x8000;
    }

    private int safeRead(int idx) {
        if (idx >= 0 && idx < bytes.length) return bytes[idx] & 0xFF;
        return 0xFF;
    }

    @Override
    public String getTypeName() {
        return "R-Type";
    }
}
