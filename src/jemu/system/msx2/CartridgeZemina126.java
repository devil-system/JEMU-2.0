/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Zemina 126-in-1 Cartridge n * 16K Bänke, 2 Bänke ab 0x4000 Schreiben an 0x4000
 *               -> Bank 1, 0x4001 -> Bank 2.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/**
 * Zemina 126-in-1 Cartridge n * 16K Bänke, 2 Bänke ab 0x4000 Schreiben an 0x4000 -> Bank 1, 0x4001
 * -> Bank 2
 */
public class CartridgeZemina126 implements MSXCartridge {

    private final byte[] bytes;
    private final int numBanks;

    private int bank1Offset;
    private int bank2Offset;

    public CartridgeZemina126(byte[] data) {
        this.bytes = new byte[data.length];
        System.arraycopy(data, 0, this.bytes, 0, data.length);
        this.numBanks = data.length / 16384;
    }

    @Override
    public void reset() {
        bank1Offset = bank2Offset = -0x4000;
    }

    @Override
    public int read(int address) {
        if (address >= 0x4000 && address < 0x8000) return safeRead(bank1Offset + address);
        if (address >= 0x8000 && address < 0xC000) return safeRead(bank2Offset + address);
        return 0xFF;
    }

    @Override
    public void write(int address, int value) {
        if (address == 0x4000) bank1Offset = ((value % numBanks) << 14) - 0x4000;
        else if (address == 0x4001) bank2Offset = ((value % numBanks) << 14) - 0x8000;
    }

    private int safeRead(int idx) {
        if (idx >= 0 && idx < bytes.length) return bytes[idx] & 0xFF;
        return 0xFF;
    }

    @Override
    public String getTypeName() {
        return "Zemina126";
    }
}
