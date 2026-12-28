/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Sega SG-1000.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.sg1000;

import java.util.Arrays;
import jemu.core.device.memory.Memory;

/**
 * Memory map of the Sega SG-1000.
 *
 * <pre>
 * 0000-BFFF  cartridge ROM (up to three 16 KiB banks)
 * C000-C3FF  1 KiB work RAM
 * C400-FFFF  mirrors of the 1 KiB work RAM
 * </pre>
 *
 * The original SG-1000 has no system ROM. A few later/third-party cartridges use the Sega 16 KiB
 * bank registers at FFFD-FFFF; those are implemented when the loaded image contains more than three
 * banks. For ordinary 8, 16, 32 and 48 KiB cartridges the mapping is linear.
 */
public class SG1000Memory extends Memory {

    private static final int RAM_SIZE = 0x0400;
    private static final int BANK_SIZE = 0x4000;
    private static final int MAX_BANKS = 256;

    private byte[] cartridge = new byte[0];
    private final byte[] ram = new byte[RAM_SIZE];
    private int bank0;
    private int bank1;
    private int bank2;

    public SG1000Memory() {
        super("SG-1000 Memory", 0x10000);
        reset();
    }

    @Override
    public void reset() {
        bank0 = 0;
        bank1 = cartridge.length > BANK_SIZE ? 1 : 0;
        bank2 = cartridge.length > BANK_SIZE * 2 ? 2 : 0;
        Arrays.fill(ram, (byte) 0);
    }

    /** Load a raw SG-1000 cartridge image. */
    public void loadCartridge(byte[] data) {
        if (data == null) {
            throw new IllegalArgumentException("Cartridge data must not be null");
        }
        cartridge = Arrays.copyOf(data, data.length);
        reset();
    }

    /** Remove the current cartridge and clear work RAM. */
    public void unloadCartridge() {
        cartridge = new byte[0];
        reset();
    }

    public boolean isCartridgeLoaded() {
        return cartridge.length != 0;
    }

    public int getCartridgeSize() {
        return cartridge.length;
    }

    /** Returns a defensive copy of the loaded cartridge. */
    public byte[] getCartridge() {
        return Arrays.copyOf(cartridge, cartridge.length);
    }

    /** Returns the 1 KiB work RAM used by the SG-1000. */
    public byte[] getRam() {
        return ram;
    }

    @Override
    public int readByte(int address) {
        address &= 0xFFFF;

        if (address < 0x8000) {
            // Small SG-1000 ROMs are mirrored throughout the 32 KiB ROM
            // window. This is important for 2/4/8/16 KiB cartridges.
            if (cartridge.length == 0) return 0xFF;
            if (cartridge.length <= 0x8000) {
                return cartridge[address % cartridge.length] & 0xFF;
            }
            return readCartridgeBank(address < 0x4000 ? bank0 : bank1, address & 0x3FFF);
        }

        if (address < 0xC000) {
            // The expansion window is empty for ordinary cartridges. ROMs
            // larger than 32 KiB may occupy it, as do cartridges with RAM.
            if (cartridge.length <= 0x8000) return 0xFF;
            return readCartridgeBank(bank2, address - 0x8000);
        }

        // The SG-1000 contains 1 KiB of RAM mirrored through the upper
        // 16 KiB of the Z80 address space.
        return ram[address & (RAM_SIZE - 1)] & 0xFF;
    }

    private int readCartridgeBank(int bank, int offset) {
        long physical = (long) bank * BANK_SIZE + offset;
        return physical < cartridge.length ? cartridge[(int) physical] & 0xFF : 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        // Sega's later 16 KiB mapper uses these addresses.  Do not steal
        // them from normal RAM on small SG-1000 images.
        if (cartridge.length > BANK_SIZE * 3) {
            switch (address) {
                case 0xFFFD:
                    bank0 = value % bankCount();
                    return value;
                case 0xFFFE:
                    bank1 = value % bankCount();
                    return value;
                case 0xFFFF:
                    bank2 = value % bankCount();
                    return value;
                default:
                    break;
            }
        }

        if (address >= 0xC000) {
            ram[address & (RAM_SIZE - 1)] = (byte) value;
        }
        return value;
    }

    private int bankCount() {
        return Math.max(1, Math.min(MAX_BANKS, (cartridge.length + BANK_SIZE - 1) / BANK_SIZE));
    }

    public int getBank(int slot) {
        switch (slot & 3) {
            case 0:
                return bank0;
            case 1:
                return bank1;
            case 2:
                return bank2;
            default:
                return 0;
        }
    }

    public int readWord(int address) {
        return readByte(address) | (readByte((address + 1) & 0xFFFF) << 8);
    }
}
