/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements NES mapper 180 cartridge mapping and bank selection.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESMapper;

/**
 * NES Mapper 180 - UNROM variant (Crazy Climber)
 *
 * <p>Like UNROM but with fixed first bank instead of last
 */
public class NESMapper180 extends NESMapper {

    private int prgBank = 0;

    public NESMapper180(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        prgBank = 0;

        System.out.println("=== Mapper 180 (UNROM reversed) Reset ===");
        System.out.println("PRG ROM: " + prgROMSize + " bytes");
        System.out.println("=========================================");
    }

    @Override
    public int readCPU(int address) {
        if (address >= 0x8000) {
            int numBanks = prgROMSize / 16384;
            int bank;

            if (address < 0xC000) {
                // $8000-$BFFF: Fixed to first bank
                bank = 0;
            } else {
                // $C000-$FFFF: Switchable
                bank = prgBank % numBanks;
            }

            int offset = (bank * 16384) + (address & 0x3FFF);
            return prgROM[offset] & 0xFF;
        }
        return 0xFF;
    }

    @Override
    public void writeCPU(int address, int value) {
        if (address >= 0x8000) {
            prgBank = value & 0x07;
        }
    }
}
