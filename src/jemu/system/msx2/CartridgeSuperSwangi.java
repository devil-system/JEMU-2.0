/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Super Swangi Cartridge n * 16K Bänke, Bank 1 (0x4000) fest, Bank 2 (0x8000)
 *               schaltbar Schreiben an 0x8000: value >> 1 als Banknummer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/**
 * Super Swangi Cartridge n * 16K Bänke, Bank 1 (0x4000) fest, Bank 2 (0x8000) schaltbar Schreiben
 * an 0x8000: value >> 1 als Banknummer
 */
public class CartridgeSuperSwangi implements MSXCartridge {

    private final byte[] bytes;
    private final int numBanks;

    private int bank2Offset;

    public CartridgeSuperSwangi(byte[] data) {
        this.bytes = new byte[data.length];
        System.arraycopy(data, 0, this.bytes, 0, data.length);
        this.numBanks = data.length / 16384;
    }

    @Override
    public void reset() {
        bank2Offset = -0x8000;
    }

    @Override
    public int read(int address) {
        if (address >= 0x4000 && address < 0x8000)
            return bytes[address - 0x4000] & 0xFF; // Bank 1 fest
        if (address >= 0x8000 && address < 0xC000) return safeRead(bank2Offset + address);
        return 0xFF;
    }

    @Override
    public void write(int address, int value) {
        if (address == 0x8000) bank2Offset = (((value >> 1) % numBanks) << 14) - 0x8000;
    }

    private int safeRead(int idx) {
        if (idx >= 0 && idx < bytes.length) return bytes[idx] & 0xFF;
        return 0xFF;
    }

    @Override
    public String getTypeName() {
        return "SuperSwangi";
    }
}
