/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Cartridge Cross Blaim hardware component for MSX2.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/**
 * CrossBlaim Cartridge 64K ROM mit 4 * 16K Bänken Bank 1 (0x4000) fest auf Position 0 Bank 2
 * (0x8000) schaltbar durch Schreiben an 0x4045
 */
public class CartridgeCrossBlaim implements MSXCartridge {

    private final byte[] bytes;

    private int bank2Offset;

    public CartridgeCrossBlaim(byte[] data) {
        this.bytes = new byte[data.length];
        System.arraycopy(data, 0, this.bytes, 0, data.length);
    }

    @Override
    public void reset() {
        bank2Offset = 0x4000 - 0x8000; // = -0x4000, also Seite 1
    }

    @Override
    public int read(int address) {
        if (address >= 0x4000 && address < 0x8000)
            return bytes[address - 0x4000] & 0xFF; // Bank 1 fest bei Position 0
        if (address >= 0x8000 && address < 0xC000) return safeRead(bank2Offset + address);
        return 0xFF;
    }

    @Override
    public void write(int address, int value) {
        if (address == 0x4045) bank2Offset = ((value & 0x03) << 14) - 0x8000;
    }

    private int safeRead(int idx) {
        if (idx >= 0 && idx < bytes.length) return bytes[idx] & 0xFF;
        return 0xFF;
    }

    @Override
    public String getTypeName() {
        return "CrossBlaim";
    }
}
