/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Zemina 80-in-1 Cartridge n * 8K Bänke, 4 Bänke ab 0x4000 Schreiben an
 *               0x4000-0x4003 schaltet Bänke 1-4.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/**
 * Zemina 80-in-1 Cartridge n * 8K Bänke, 4 Bänke ab 0x4000 Schreiben an 0x4000-0x4003 schaltet
 * Bänke 1-4
 */
public class CartridgeZemina80 implements MSXCartridge {

    private final byte[] bytes;
    private final int numBanks;

    private int bank1Offset;
    private int bank2Offset;
    private int bank3Offset;
    private int bank4Offset;

    public CartridgeZemina80(byte[] data) {
        this.bytes = new byte[data.length];
        System.arraycopy(data, 0, this.bytes, 0, data.length);
        this.numBanks = data.length / 8192;
    }

    @Override
    public void reset() {
        bank1Offset = bank2Offset = bank3Offset = bank4Offset = -0x4000;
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
        switch (address) {
            case 0x4000:
                bank1Offset = ((value % numBanks) << 13) - 0x4000;
                break;
            case 0x4001:
                bank2Offset = ((value % numBanks) << 13) - 0x6000;
                break;
            case 0x4002:
                bank3Offset = ((value % numBanks) << 13) - 0x8000;
                break;
            case 0x4003:
                bank4Offset = ((value % numBanks) << 13) - 0xA000;
                break;
        }
    }

    private int safeRead(int idx) {
        if (idx >= 0 && idx < bytes.length) return bytes[idx] & 0xFF;
        return 0xFF;
    }

    @Override
    public String getTypeName() {
        return "Zemina80";
    }
}
