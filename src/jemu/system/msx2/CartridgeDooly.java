/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Cartridge Dooly hardware component for MSX2.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/**
 * Dooly Cartridge 32K ROM mit Encoding-Modi (0x4000-0xBFFF) Schreiben im ROM-Bereich ändert
 * Encoding-Modus
 */
public class CartridgeDooly implements MSXCartridge {

    private final byte[] bytes;
    private int encoding;

    public CartridgeDooly(byte[] data) {
        this.bytes = new byte[data.length];
        System.arraycopy(data, 0, this.bytes, 0, data.length);
    }

    @Override
    public void reset() {
        encoding = 0;
    }

    @Override
    public int read(int address) {
        if (address >= 0x4000 && address < 0xC000) {
            int res = bytes[address - 0x4000] & 0xFF;
            switch (encoding) {
                case 0:
                    return res;
                case 1:
                    return (res & 0xF8) | ((res << 2) & 0x04) | ((res >> 1) & 0x03);
                case 4:
                    return (res & 0xF8) | ((res >> 2) & 0x01) | ((res << 1) & 0x06);
                case 2:
                case 5:
                case 6:
                    {
                        int low3 = res & 0x07;
                        if (low3 == 1 || low3 == 2 || low3 == 4) return res & 0xF8;
                        if (low3 == 3 || low3 == 5 || low3 == 6) {
                            if (encoding == 2)
                                return (res & 0xF8)
                                        | ((((res << 2) & 0x04) | ((res >> 1) & 0x03)) ^ 0x07);
                            if (encoding == 5) return res ^ 0x07;
                            if (encoding == 6)
                                return (res & 0xF8)
                                        | ((((res >> 2) & 0x01) | ((res << 1) & 0x06)) ^ 0x07);
                        }
                        return res;
                    }
                default:
                    return res | 0x07;
            }
        }
        return 0xFF;
    }

    @Override
    public void write(int address, int value) {
        if (address >= 0x4000 && address < 0xC000) encoding = value & 0x07;
    }

    @Override
    public String getTypeName() {
        return "Dooly";
    }
}
