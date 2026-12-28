/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Aleste 520EX Memory system.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// a520ex/AlesteMemory.java
package jemu.system.a520ex;

import jemu.core.device.memory.*;

/**
 * Aleste 520EX Memory system.
 *
 * <p>Features: - 512KB RAM (32 x 16KB pages) - Standard CPC128 banking mode (when MAPMOD=0) -
 * Aleste flat mapper mode (when MAPMOD=1): 4 independent 16KB page registers - Lower ROM (16KB at
 * 0x0000) - Upper ROM slots (16KB at 0xC000)
 */
public class AlesteMemory extends DynamicMemory {

    public static final int MAPPER_MASK = 0x1F; // 5 bits = 32 pages = 512KB
    public static final int RAM_SIZE = 512 * 1024; // 512KB
    public static final int PAGE_SIZE = 16384; // 16KB pages

    // Memory banks
    protected static final int BASE_RAM = 0; // 512KB RAM
    protected static final int BASE_LOWROM = 1; // Lower ROM 16KB
    protected static final int BASE_UPROM = 2; // 16 Upper ROM slots (2..17)
    protected static final int TOTAL_BANKS = 18;

    // Read/Write maps (8 x 8KB blocks)
    protected int[] readMap = new int[8];
    protected int[] writeMap = new int[8];

    // State
    protected boolean lower = false; // Lower ROM enabled
    protected boolean upper = false; // Upper ROM enabled
    protected int upperROM = -1; // Selected upper ROM number
    protected int bankRAM = -1; // CPC RAM bank config (for non-MAPMOD)
    protected boolean mapMode = false; // MAPMOD: flat mapper mode

    // Aleste mapper pages (4 x 16KB)
    protected int[] mapperPages = new int[4];

    // CPC-compatible bank configurations
    protected int[] baseRAM = new int[4]; // 4 x 16KB block addresses
    protected int[] baseROM = new int[16]; // Upper ROM base addresses

    // ROM state
    protected boolean lowerROMInserted = false;
    protected int lowROMBase;
    protected int upROMBase = -1;

    public AlesteMemory() {
        super("Aleste 520EX Memory", 0x10000, TOTAL_BANKS);
        // Allocate 512KB RAM as a single block
        getMem(BASE_RAM, RAM_SIZE);
        java.util.Arrays.fill(baseROM, -1);
        reset();
    }

    @Override
    public void reset() {
        mapMode = false;
        mapperPages[0] = 0;
        mapperPages[1] = 0;
        mapperPages[2] = 0;
        mapperPages[3] = 0;
        bankRAM = -1;
        setRAMBank(0xC0);
        upper = false;
        lower = false;
        setLowerEnabled(true);
        upperROM = -1;
        setUpperROM(0);
        remap();
    }

    // === Aleste Mapper ===

    public void setMapMode(boolean value) {
        if (mapMode != value) {
            mapMode = value;
            remap();
        }
    }

    public boolean isMapMode() {
        return mapMode;
    }

    public void setMapperPage(int bank, int page) {
        mapperPages[bank & 3] = page & MAPPER_MASK;
        if (mapMode) remap();
    }

    public int getMapperPage(int bank) {
        return mapperPages[bank & 3];
    }

    // === ROM management ===

    public void setLowerROM(byte[] data) {
        lowerROMInserted = setROM(BASE_LOWROM, data);
        lowROMBase = baseAddr[BASE_LOWROM];
        remap();
    }

    public void setUpperROM(int rom, byte[] data) {
        rom &= 0x0F;
        setROM(BASE_UPROM + rom, data);
        mapUpperROM(rom);
        if (rom == 0) {
            for (int r = 1; r <= 15; r++) {
                mapUpperROM(r);
            }
        }
        remap();
    }

    protected void mapUpperROM(int rom) {
        int addr = baseAddr[BASE_UPROM + rom];
        if (addr != -1) {
            baseROM[rom] = addr;
        } else if (rom != 0) {
            baseROM[rom] = baseROM[0];
        } else {
            baseROM[0] = -1;
        }
    }

    protected boolean setROM(int base, byte[] data) {
        if (data == null || data.length == 0) {
            freeMem(base, PAGE_SIZE);
            return false;
        } else {
            int addr = getMem(base, PAGE_SIZE);
            System.arraycopy(data, 0, mem, addr, Math.min(PAGE_SIZE, data.length));
            return true;
        }
    }

    // === CPC-compatible banking ===

    public void setLowerEnabled(boolean value) {
        if (lower != value) {
            lower = value;
            remap();
        }
    }

    public void setUpperEnabled(boolean value) {
        if (upper != value) {
            upper = value;
            remap();
        }
    }

    public void setUpperROM(int value) {
        if (upperROM != value) {
            upperROM = value;
            upROMBase = baseROM[value & 0x0F];
            remap();
        }
    }

    public void setRAMBank(int value) {
        value &= 0x3F;
        if (bankRAM != value) {
            bankRAM = value;
            remapCPCRAM();
            remap();
        }
    }

    protected void remapCPCRAM() {
        int ramBase = baseAddr[BASE_RAM];
        // CPC 128K banking: bank selects which 64K block for the extra pages
        int bankBlock = ((bankRAM >> 3) & 0x07);
        int bankBase = ramBase + (bankBlock + 1) * 0x10000;
        // Ensure it's within our 512KB
        if (bankBase + 0x10000 > ramBase + RAM_SIZE) {
            bankBase = ramBase + 0x10000;
        }

        int config = bankRAM & 0x07;
        // Default: all 4 pages from base 64K
        for (int i = 0; i < 4; i++) {
            baseRAM[i] = ramBase + i * PAGE_SIZE;
        }

        switch (config) {
            case 0: // Standard
                break;
            case 1: // Bank at C000
                baseRAM[3] = bankBase + 0xC000;
                break;
            case 2: // All from bank
                for (int i = 0; i < 4; i++) {
                    baseRAM[i] = bankBase + i * PAGE_SIZE;
                }
                break;
            case 3: // Bank at C000, swap 4000 with C000 of base
                baseRAM[1] = ramBase + 0xC000;
                baseRAM[3] = bankBase + 0xC000;
                break;
            case 4: // Bank page 0 at 4000
                baseRAM[1] = bankBase;
                break;
            case 5: // Bank page 1 at 4000
                baseRAM[1] = bankBase + PAGE_SIZE;
                break;
            case 6: // Bank page 2 at 4000
                baseRAM[1] = bankBase + 2 * PAGE_SIZE;
                break;
            case 7: // Bank page 3 at 4000
                baseRAM[1] = bankBase + 3 * PAGE_SIZE;
                break;
        }
    }

    // === Memory access ===

    @Override
    public int readByte(int address) {
        address &= 0xFFFF; // Z80 word accesses wrap from FFFF to 0000.
        return mem[readMap[address >> 13] + (address & 0x1FFF)] & 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        mem[writeMap[address >> 13] + (address & 0x1FFF)] = (byte) value;
        return value & 0xFF;
    }

    @Override
    public int readByte(int address, Object config) {
        return readByte(address);
    }

    // === Remap ===

    protected void remap() {
        int ramBase = baseAddr[BASE_RAM];
        upROMBase = baseROM[upperROM & 15];

        if (mapMode) {
            // Aleste flat mapper: each 16KB page is independently mapped
            for (int n = 0; n < 4; n++) {
                int addr = ramBase + (mapperPages[n] * PAGE_SIZE);
                writeMap[n * 2 + 1] = (writeMap[n * 2] = addr) + 0x2000;
                readMap[n * 2 + 1] = (readMap[n * 2] = addr) + 0x2000;
            }
        } else {
            // CPC-compatible mode
            // 0000-3FFF
            int addr = baseRAM[0];
            writeMap[1] = (writeMap[0] = addr) + 0x2000;
            readMap[1] = (readMap[0] = addr) + 0x2000;

            // 4000-7FFF
            addr = baseRAM[1];
            writeMap[3] = (writeMap[2] = addr) + 0x2000;
            readMap[3] = (readMap[2] = addr) + 0x2000;

            // 8000-BFFF
            addr = baseRAM[2];
            writeMap[5] = (writeMap[4] = addr) + 0x2000;
            readMap[5] = (readMap[4] = addr) + 0x2000;

            // C000-FFFF
            addr = baseRAM[3];
            writeMap[7] = (writeMap[6] = addr) + 0x2000;
            readMap[7] = (readMap[6] = addr) + 0x2000;
        }

        // Overlay ROMs (regardless of map mode)
        if (lower && lowerROMInserted && lowROMBase != -1) {
            readMap[1] = (readMap[0] = lowROMBase) + 0x2000;
        }

        if (upper && upROMBase != -1) {
            readMap[7] = (readMap[6] = upROMBase) + 0x2000;
        }
    }

    @Override
    public void writePort(int port, int value) {
        // ROM select (active when bit 13 of port address is 0)
        setUpperROM(value & 0x0F);
    }
}
