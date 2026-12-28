/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      ASCII 16K MegaROM n * 16K Bänke, 2 Bänke ab 0x4000 Bank-Switching durch
 *               Schreiben an: 0x6000-0x67FF -> Bank 1 (0x4000-0x7FFF) 0x7000-0x77FF -> Bank 2
 *               (0x8000-0xBFFF).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/**
 * ASCII 16K MegaROM n * 16K Bänke, 2 Bänke ab 0x4000 Bank-Switching durch Schreiben an:
 * 0x6000-0x67FF -> Bank 1 (0x4000-0x7FFF) 0x7000-0x77FF -> Bank 2 (0x8000-0xBFFF)
 */
public class CartridgeASCII16 implements MSXCartridge {

    private final byte[] bytes;
    private final int numBanks;

    private int bank1Offset; // für 0x4000-0x7FFF
    private int bank2Offset; // für 0x8000-0xBFFF

    public CartridgeASCII16(byte[] data) {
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
        if (address >= 0x6000 && address < 0x6800)
            bank1Offset = ((value % numBanks) << 14) - 0x4000;
        else if (address >= 0x7000 && address < 0x7800)
            bank2Offset = ((value % numBanks) << 14) - 0x8000;
    }

    private int safeRead(int idx) {
        if (idx >= 0 && idx < bytes.length) return bytes[idx] & 0xFF;
        return 0xFF;
    }

    @Override
    public String getTypeName() {
        return "ASCII16";
    }
}
