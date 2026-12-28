/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Central C64 PLA/banking decoder following Denise's libc64/system/map.cpp.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c64;

/**
 * Central C64 PLA/banking decoder following Denise's libc64/system/map.cpp.
 *
 * <p>This class is intentionally small and side-effect free: C64.java and C64Memory.java ask it
 * what the visible CPU mapping is instead of duplicating banking rules in several places.
 */
public final class C64DenisePLA {

    public static final int REGION_RAM = 0;
    public static final int REGION_BASIC = 1;
    public static final int REGION_CHAR = 2;
    public static final int REGION_IO = 3;
    public static final int REGION_KERNAL = 4;
    public static final int REGION_ROML = 5;
    public static final int REGION_ROMH = 6;
    public static final int REGION_UNMAPPED = 7;

    private int cpuPortMode = 0x37;
    private boolean cartridgeAttached;
    private boolean cartridgeUltimax;
    private boolean cartridge8k;
    private boolean cartridge16k;

    public void setCpuPortMode(int value) {
        cpuPortMode = value & 0x07;
    }

    public int getCpuPortMode() {
        return cpuPortMode;
    }

    public void setCartridge(CRTFile cartridge) {
        cartridgeAttached = cartridge != null && cartridge.isLoaded();
        cartridgeUltimax = cartridgeAttached && cartridge.isUltimax();
        cartridge8k = cartridgeAttached && cartridge.is8KBMode();
        cartridge16k = cartridgeAttached && cartridge.is16KBMode();
    }

    public boolean isIOVisible() {
        return regionForCpuRead(0xd000) == REGION_IO;
    }

    public int regionForCpuRead(int address) {
        address &= 0xffff;
        int page = address >>> 12;

        if (!cartridgeAttached) {
            return noCartridgeRegion(page);
        }

        if (cartridgeUltimax) {
            return ultimaxRegion(address);
        }

        if (cartridge16k && address >= 0x8000 && address < 0xc000) {
            if (address < 0xa000) {
                return (cpuPortMode & 3) == 3 ? REGION_ROML : REGION_RAM;
            }
            return (cpuPortMode & 2) != 0 ? REGION_ROMH : REGION_RAM;
        }

        if (cartridge8k && address >= 0x8000 && address < 0xa000 && (cpuPortMode & 0x03) == 0x03) {
            return REGION_ROML;
        }

        if (cartridge16k && page == 0x0d && (cpuPortMode & 7) == 1) {
            return REGION_RAM;
        }

        return noCartridgeRegion(page);
    }

    private int noCartridgeRegion(int page) {
        boolean loram = (cpuPortMode & 0x01) != 0;
        boolean hiram = (cpuPortMode & 0x02) != 0;
        boolean charen = (cpuPortMode & 0x04) != 0;

        if (page >= 0x0a && page <= 0x0b) {
            return (loram && hiram) ? REGION_BASIC : REGION_RAM;
        }
        if (page == 0x0d) {
            if (!loram && !hiram) {
                return REGION_RAM;
            }
            return charen ? REGION_IO : REGION_CHAR;
        }
        if (page >= 0x0e) {
            return hiram ? REGION_KERNAL : REGION_RAM;
        }
        return REGION_RAM;
    }

    private int ultimaxRegion(int address) {
        if (address < 0x1000) {
            return REGION_RAM;
        }
        if (address < 0x8000) {
            return REGION_UNMAPPED;
        }
        if (address < 0xa000) {
            return REGION_ROML;
        }
        if (address < 0xc000) {
            return REGION_UNMAPPED;
        }
        if (address < 0xd000) {
            return REGION_RAM;
        }
        if (address < 0xe000) {
            return REGION_IO;
        }
        return REGION_ROMH;
    }
}
