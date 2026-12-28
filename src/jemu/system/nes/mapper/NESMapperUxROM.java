/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the NES Mapper Ux ROM hardware component for Nintendo Entertainment
 *               System.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESMapper;

/**
 * Mapper 2: UxROM
 *
 * <p>Simple PRG bank switching. - PRG-ROM: Up to 256KB (16 x 16KB banks) or more - CHR-RAM: 8KB -
 * No PRG-RAM
 *
 * <p>Variants: - UNROM (128KB): uses lower 3 bits - UOROM (256KB): uses lower 4 bits - Some boards
 * use more bits
 */
public class NESMapperUxROM extends NESMapper {

    protected int prgBank = 0;
    protected int prgBankMask = 0;
    protected int lastBankOffset = 0;

    public NESMapperUxROM(NES nes) {
        super(nes);
    }

    @Override
    protected void onCartridgeLoaded() {
        // Calculate bank mask based on actual ROM size
        int numBanks = prgROMSize / 0x4000; // Number of 16KB banks

        // Mask must cover all banks (round up to power of 2, minus 1)
        prgBankMask = 1;
        while (prgBankMask < numBanks) {
            prgBankMask <<= 1;
        }
        prgBankMask -= 1;

        // Pre-calculate last bank offset
        lastBankOffset = (numBanks - 1) * 0x4000;

        if (nes != null && nes.isDebug()) {
            System.out.println(
                    "UxROM: " + numBanks + " PRG banks, mask=$" + Integer.toHexString(prgBankMask));
        }

        reset();
    }

    @Override
    public void reset() {
        prgBank = 0;
    }

    @Override
    public int readCPU(int address) {
        if (address >= 0x8000 && address < 0xC000) {
            // Switchable bank at $8000-$BFFF
            int offset = (prgBank * 0x4000) + (address & 0x3FFF);
            return prgROM[offset % prgROMSize] & 0xFF;
        } else if (address >= 0xC000) {
            // Fixed last bank at $C000-$FFFF
            int offset = lastBankOffset + (address & 0x3FFF);
            return prgROM[offset] & 0xFF;
        }
        return 0xFF;
    }

    @Override
    public void writeCPU(int address, int value) {
        if (address >= 0x8000) {
            // Apply correct mask based on ROM size
            prgBank = value & prgBankMask;
        }
    }
}
