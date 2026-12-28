/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements NES mapper 71 cartridge mapping and bank selection.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESCartridge;
import jemu.system.nes.NESMapper;

/**
 * NES Mapper 71 - Camerica/Codemasters
 *
 * <p>Used by: Fire Hawk, Micro Machines, Big Nose games, Quattro series, etc.
 *
 * <p>PRG ROM: 64KB - 256KB (4-16 x 16KB banks) CHR: 8KB RAM (no CHR ROM)
 *
 * <p>Bank switching: $8000-$9FFF: Mirroring control (some variants, bit 4) $C000-$FFFF: 16KB PRG
 * bank select at $8000-$BFFF Last 16KB bank fixed at $C000-$FFFF
 */
public class NESMapperCamerica extends NESMapper {

    private int prgBank = 0;
    private int numPrgBanks;
    private boolean usesMirrorControl = false;

    public NESMapperCamerica(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        prgBank = 0;
        numPrgBanks = prgROMSize / 16384;

        // Fire Hawk und einige andere verwenden Mirroring-Control
        // Die meisten Camerica-Spiele haben fest verdrahtetes Mirroring
        usesMirrorControl = false;

        System.out.println("=== Mapper 71 (Camerica) Reset ===");
        System.out.println("PRG ROM: " + prgROMSize + " bytes (" + numPrgBanks + " x 16KB banks)");
        System.out.println("CHR RAM: " + (chrRAM != null ? chrRAM.length : 0) + " bytes");
        System.out.println("==================================");
    }

    @Override
    public int readCPU(int address) {
        // PRG RAM $6000-$7FFF (falls vorhanden)
        if (address >= 0x6000 && address < 0x8000) {
            if (prgRAM != null) {
                return prgRAM[address & 0x1FFF] & 0xFF;
            }
            return 0xFF; // Open bus
        }

        // PRG ROM $8000-$FFFF
        if (address >= 0x8000) {
            int bank;
            int offset;

            if (address < 0xC000) {
                // $8000-$BFFF: Switchable 16KB bank
                bank = prgBank % numPrgBanks;
                offset = (bank * 16384) + (address & 0x3FFF);
            } else {
                // $C000-$FFFF: Fixed to last 16KB bank
                bank = numPrgBanks - 1;
                offset = (bank * 16384) + (address & 0x3FFF);
            }

            return prgROM[offset] & 0xFF;
        }

        return 0xFF;
    }

    @Override
    public void writeCPU(int address, int value) {
        // PRG RAM $6000-$7FFF
        if (address >= 0x6000 && address < 0x8000) {
            if (prgRAM != null) {
                prgRAM[address & 0x1FFF] = (byte) value;
            }
            return;
        }

        // Register writes $8000-$FFFF
        if (address >= 0x8000) {
            if (address < 0xA000) {
                // $8000-$9FFF: Mirroring control (Fire Hawk variant)
                // Bit 4: 0 = Single-screen (lower), 1 = Single-screen (upper)
                if (usesMirrorControl) {
                    int mirror =
                            ((value >> 4) & 1) != 0
                                    ? NESCartridge.MIRROR_ONESCREEN_HI
                                    : // <-- KORRIGIERT
                                    NESCartridge.MIRROR_ONESCREEN_LO; // <-- KORRIGIERT
                    setMirroring(mirror);
                }
            } else if (address >= 0xC000) {
                // $C000-$FFFF: PRG bank select
                prgBank = value & 0x0F;
            }
        }
    }

    @Override
    public int readCHR(int address) {
        // Camerica uses CHR RAM
        if (chrRAM != null) {
            return chrRAM[address & 0x1FFF] & 0xFF;
        }
        return 0;
    }

    @Override
    public void writeCHR(int address, int value) {
        if (chrRAM != null) {
            chrRAM[address & 0x1FFF] = (byte) value;
        }
    }
}
