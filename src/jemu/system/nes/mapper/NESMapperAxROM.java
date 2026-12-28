/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Mapper 7: AxROM 32KB PRG bank switching with one-screen mirroring.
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
 * Mapper 7: AxROM
 *
 * <p>32KB PRG bank switching with one-screen mirroring.
 */
public class NESMapperAxROM extends NESMapper {

    protected int prgBank = 0;

    public NESMapperAxROM(NES nes) {
        super(nes);
    }

    @Override
    public void reset() {
        prgBank = 0;
        setMirroring(NESCartridge.MIRROR_ONESCREEN_LO);
    }

    @Override
    public int readCPU(int address) {
        if (address >= 0x8000) {
            int offset = (prgBank << 15) + (address & 0x7FFF);
            return prgROM[offset % prgROMSize] & 0xFF;
        }
        return 0xFF;
    }

    @Override
    public void writeCPU(int address, int value) {
        if (address >= 0x8000) {
            prgBank = value & 0x07;
            setMirroring(
                    (value & 0x10) != 0
                            ? NESCartridge.MIRROR_ONESCREEN_HI
                            : NESCartridge.MIRROR_ONESCREEN_LO);
        }
    }
}
