/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulates the ZX Spectrum 128K/+3 ROM and RAM Memory with bank switching.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.spectrum128k;

import jemu.core.device.memory.*;

/**
 * Emulates the ZX Spectrum 128K/+3 ROM and RAM Memory with bank switching.
 *
 * <p>Normal paging mode (128K/+2/+3): 0x0000-0x3FFF: ROM (switchable) 0x4000-0x7FFF: RAM Bank 5
 * (fixed, contains screen) 0x8000-0xBFFF: RAM Bank 2 (fixed) 0xC000-0xFFFF: RAM Bank 0-7
 * (switchable)
 *
 * <p>+3 Special paging modes: Mode 0: Banks 0,1,2,3 Mode 1: Banks 4,5,6,7 Mode 2: Banks 4,5,6,3
 * Mode 3: Banks 4,7,6,3
 *
 * @author Richard Wilson
 */
public class Memory128k extends DynamicMemory {

    // 8 RAM banks of 16K each = 128K
    protected byte[][] ramBanks = new byte[8][0x4000];

    // ROM banks (2 for 128K, 4 for +3)
    protected byte[][] romBanks = new byte[4][0x4000];

    // Current paging configuration
    protected int currentRomBank = 0;
    protected int currentRamBank = 0;

    // Port 0x7FFD value (for ROM bit low)
    protected int port7FFD = 0;

    // +3 specific
    protected boolean plus3Mode = false;
    protected boolean specialPagingMode = false;
    protected int specialPagingConfig = 0;

    // Port 0x1FFD value (for ROM bit high and special mode)
    protected int port1FFD = 0;

    // Special paging configurations for +3
    // [config][slot] = bank number
    protected static final int[][] SPECIAL_PAGING = {
        {0, 1, 2, 3}, // Mode 0
        {4, 5, 6, 7}, // Mode 1
        {4, 5, 6, 3}, // Mode 2
        {4, 7, 6, 3} // Mode 3
    };

    /** Creates a new instance of Memory128k */
    public Memory128k() {
        super("ZX Spectrum 128K Memory", 0x10000, 1);
    }

    /** Enable +3 mode (4 ROMs, special paging) */
    public void setPlus3Mode(boolean enabled) {
        this.plus3Mode = enabled;
    }

    /** Set ROM data for 128K/+2 */
    public void setROMs(byte[] rom128k, byte[] rom48k) {
        if (rom128k != null) {
            System.arraycopy(rom128k, 0, romBanks[0], 0, Math.min(rom128k.length, 0x4000));
        }
        if (rom48k != null) {
            System.arraycopy(rom48k, 0, romBanks[1], 0, Math.min(rom48k.length, 0x4000));
        }
    }

    /** Set ROM data for +3 (4 ROMs) */
    public void setPlus3ROMs(byte[] rom0, byte[] rom1, byte[] rom2, byte[] rom3) {
        if (rom0 != null) System.arraycopy(rom0, 0, romBanks[0], 0, Math.min(rom0.length, 0x4000));
        if (rom1 != null) System.arraycopy(rom1, 0, romBanks[1], 0, Math.min(rom1.length, 0x4000));
        if (rom2 != null) System.arraycopy(rom2, 0, romBanks[2], 0, Math.min(rom2.length, 0x4000));
        if (rom3 != null) System.arraycopy(rom3, 0, romBanks[3], 0, Math.min(rom3.length, 0x4000));
    }

    /**
     * Configure memory paging based on port 0x7FFD value Bit 0-2: RAM bank to page into
     * 0xC000-0xFFFF Bit 3: Screen select (0=Bank 5, 1=Bank 7) Bit 4: ROM select low bit Bit 5:
     * Disable paging (lock)
     */
    public void setPaging(int value) {
        port7FFD = value;
        currentRamBank = value & 0x07;
        updateRomBank();
    }

    /**
     * Configure +3 extended paging (port 0x1FFD) Bit 0: Special paging mode Bit 1-2: Special paging
     * configuration (when bit 0 = 1) Bit 2: ROM select high bit (when bit 0 = 0)
     */
    public void setPlus3Paging(int value) {
        if (!plus3Mode) return;

        port1FFD = value;
        specialPagingMode = (value & 0x01) != 0;

        if (specialPagingMode) {
            specialPagingConfig = (value >> 1) & 0x03;
        }

        updateRomBank();
    }

    /** Update ROM bank selection based on current port values */
    protected void updateRomBank() {
        if (plus3Mode) {
            // +3: ROM bank = bit 4 of 0x7FFD (low) + bit 2 of 0x1FFD (high)
            int romLow = (port7FFD & 0x10) >> 4; // bit 0 of rom bank
            int romHigh = (port1FFD & 0x04) >> 1; // bit 1 of rom bank
            currentRomBank = romHigh | romLow;
        } else {
            // 128K: Simple ROM select from bit 4
            currentRomBank = (port7FFD & 0x10) != 0 ? 1 : 0;
        }
    }

    /** Get a specific RAM bank */
    public byte[] getRamBank(int bank) {
        return ramBanks[bank & 0x07];
    }

    /** Get screen memory bank */
    public byte[] getScreenBank(int bank) {
        return ramBanks[bank & 0x07];
    }

    @Override
    public int readByte(int addr) {
        addr &= 0xFFFF; // Ensure 16-bit address

        if (specialPagingMode && plus3Mode) {
            // +3 Special paging mode - all RAM
            int slot = (addr >> 14) & 0x03;
            int bank = SPECIAL_PAGING[specialPagingConfig][slot];
            return ramBanks[bank][addr & 0x3FFF] & 0xff;
        }

        // Normal paging mode
        if (addr < 0x4000) {
            // ROM area
            return romBanks[currentRomBank & 0x03][addr] & 0xff;
        } else if (addr < 0x8000) {
            // Fixed RAM bank 5
            return ramBanks[5][addr & 0x3FFF] & 0xff;
        } else if (addr < 0xC000) {
            // Fixed RAM bank 2
            return ramBanks[2][addr & 0x3FFF] & 0xff;
        } else {
            // Switchable RAM bank
            return ramBanks[currentRamBank & 0x07][addr & 0x3FFF] & 0xff;
        }
    }

    @Override
    public int writeByte(int addr, int value) {
        addr &= 0xFFFF; // Ensure 16-bit address

        if (specialPagingMode && plus3Mode) {
            // +3 Special paging mode - all RAM (writable, including slot 0)
            int slot = (addr >> 14) & 0x03;
            int bank = SPECIAL_PAGING[specialPagingConfig][slot];
            ramBanks[bank][addr & 0x3FFF] = (byte) value;
            return value & 0xff;
        }

        // Normal paging mode - ROM is not writable
        if (addr < 0x4000) {
            // ROM - ignore writes
        } else if (addr < 0x8000) {
            ramBanks[5][addr & 0x3FFF] = (byte) value;
        } else if (addr < 0xC000) {
            ramBanks[2][addr & 0x3FFF] = (byte) value;
        } else {
            ramBanks[currentRamBank & 0x07][addr & 0x3FFF] = (byte) value;
        }
        return value & 0xff;
    }

    @Override
    public void reset() {
        currentRomBank = 0;
        currentRamBank = 0;
        specialPagingMode = false;
        specialPagingConfig = 0;
        port7FFD = 0;
        port1FFD = 0;
    }
}
