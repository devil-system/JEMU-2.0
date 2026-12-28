/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      C64 Memory with Cartridge support.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c64;

import jemu.core.device.memory.*;

/** C64 Memory with Cartridge support. */
public class C64Memory extends Memory {

    public static final int ROM_CHAR = 0x10000;
    public static final int ROM_BASIC = 0x11000;
    public static final int ROM_KERNAL = 0x13000;

    protected int[] readMap = new int[16];
    protected byte[] mem = new byte[0x15000];
    protected int currentROMEnable = 0x37;
    protected C64DenisePLA pla;

    protected CRTFile cartridge = null;
    protected boolean cartAttached = false;
    protected boolean cartDisabledBySoftware = false;

    private static boolean debug = true;

    public C64Memory() {
        super("C64 Memory", 0x10000);
        for (int i = 0; i < 16; i++) {
            readMap[i] = 0;
        }
        setROMEnable(0x37);
    }

    public void setPLA(C64DenisePLA pla) {
        this.pla = pla;
        updatePlaCartridge();
        updateMemoryMap();
    }

    public static void setDebug(boolean enabled) {
        debug = enabled;
    }

    public void clearRAM() {
        // C64 Power-On RAM Pattern: abwechselnd $00 und $FF in 64-Byte-Blöcken
        for (int i = 0x0000; i < 0x10000; i++) {
            // Jeder 128-Byte-Block: erste 64 Bytes = $00, nächste 64 = $FF
            // Aber bei echtem Reset oft eher zufällig...
            // Für sauberen Reset: alles auf 0
            mem[i] = 0;
        }

        // Wichtige Zero-Page Werte die der KERNAL erwartet
        // werden vom KERNAL selbst gesetzt, aber einige Hardware-Register:
    }

    // Für Power-On (Cold Start):
    public void powerOnPattern() {
        for (int i = 0x0000; i < 0x10000; i++) {
            // C64 RAM pattern: $00/$FF blocks
            int block = (i >> 6) & 1;
            mem[i] = (byte) (block == 0 ? 0x00 : 0xFF);
        }
    }

    @Override
    public int readByte(int address) {
        // Cartridge handling
        if (cartAttached && !cartDisabledBySoftware && cartridge != null && cartridge.isLoaded()) {

            // Check current cartridge mode
            boolean isUltimax = cartridge.isUltimax();
            boolean is16KB = cartridge.is16KBMode();
            boolean is8KB = cartridge.is8KBMode();

            if (isUltimax) {
                // Ultimax mode memory map:
                // $0000-$0FFF: RAM (directly directly directly directly directly directly directly
                // directly directly directly)
                // $1000-$7FFF: Open bus (directly directly directly directly directly directly
                // directly directly directly directly directly)
                // $8000-$9FFF: ROML
                // $A000-$BFFF: Open bus
                // $C000-$CFFF: RAM
                // $D000-$DFFF: I/O (handled by C64.java)
                // $E000-$FFFF: ROMH

                if (address < 0x1000) {
                    // RAM
                    return mem[address] & 0xFF;
                } else if (address < 0x8000) {
                    // Open bus $1000-$7FFF - return $FF or last data bus value
                    return 0xFF;
                } else if (address < 0xA000) {
                    // ROML $8000-$9FFF
                    if (cartridge.hasROML()) {
                        return cartridge.readROML(address);
                    }
                    return 0xFF;
                } else if (address < 0xC000) {
                    // Open bus $A000-$BFFF
                    return 0xFF;
                } else if (address < 0xD000) {
                    // RAM $C000-$CFFF
                    return mem[address] & 0xFF;
                } else if (address < 0xE000) {
                    // I/O $D000-$DFFF - let C64.java handle this
                    return -1; // Signal to use normal handling
                } else {
                    // ROMH $E000-$FFFF
                    if (cartridge.hasROMH()) {
                        return cartridge.readROMH(address);
                    }
                    return 0xFF;
                }
            } else if (is16KB) {
                // ROML requires LORAM and HIRAM; ROMH only HIRAM.
                // Writes still reach the underlying RAM in this mode.
                if (address >= 0x8000 && address < 0xA000 && (currentROMEnable & 3) == 3) {
                    if (cartridge.hasROML()) {
                        return cartridge.readROML(address);
                    }
                } else if (address >= 0xA000 && address < 0xC000 && (currentROMEnable & 2) != 0) {
                    if (cartridge.hasROMH()) {
                        return cartridge.readROMH(address);
                    }
                }
                // Fall through for other addresses
            } else if (is8KB) {
                // 8KB mode
                boolean loram = (currentROMEnable & 0x01) != 0;
                boolean hiram = (currentROMEnable & 0x02) != 0;
                if (address >= 0x8000 && address < 0xA000) {
                    if (loram && hiram && cartridge.hasROML()) {
                        return cartridge.readROML(address);
                    }
                }
            }
            // Cartridge disabled - fall through to normal memory
        }

        // Normal memory access via read map
        return mem[readMap[address >> 12] + address] & 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        // Cartridge handling for writes
        if (cartAttached
                && !cartDisabledBySoftware
                && cartridge != null
                && cartridge.isLoaded()
                && cartridge.isUltimax()) {

            // Ultimax mode write restrictions
            if (address < 0x1000) {
                // RAM $0000-$0FFF
                return (mem[address] = (byte) value) & 0xFF;
            } else if (address < 0x8000) {
                // Open bus $1000-$7FFF - writes ignored
                return value & 0xFF;
            } else if (address < 0xA000) {
                // ROML $8000-$9FFF - writes ignored (ROM)
                return value & 0xFF;
            } else if (address < 0xC000) {
                // Open bus $A000-$BFFF - writes ignored
                return value & 0xFF;
            } else if (address < 0xD000) {
                // RAM $C000-$CFFF
                return (mem[address] = (byte) value) & 0xFF;
            } else if (address < 0xE000) {
                // I/O $D000-$DFFF - handled by C64.java
                return (mem[address] = (byte) value) & 0xFF;
            } else {
                // ROMH $E000-$FFFF - writes ignored (ROM)
                return value & 0xFF;
            }
        }

        // Normal write to RAM
        return (mem[address] = (byte) value) & 0xFF;
    }

    public void setROMEnable(int value) {
        currentROMEnable = value;
        if (pla != null) {
            updatePlaCartridge();
            pla.setCpuPortMode(value);
        }
        updateMemoryMap();
    }

    public void updateMemoryMap() {
        int value = currentROMEnable;
        updatePlaCartridge();

        boolean loram = (value & 0x01) != 0;
        boolean hiram = (value & 0x02) != 0;
        boolean charen = (value & 0x04) != 0;

        for (int i = 0; i < 16; i++) {
            readMap[i] = 0;
        }

        // In Ultimax mode, the read map is not used (handled directly in readByte)
        if (cartAttached
                && !cartDisabledBySoftware
                && cartridge != null
                && cartridge.isLoaded()
                && cartridge.isUltimax()) {
            return;
        }

        // 16KB cartridge mode
        if (cartAttached
                && !cartDisabledBySoftware
                && cartridge != null
                && cartridge.isLoaded()
                && cartridge.is16KBMode()) {
            readMap[0x08] = 0;
            readMap[0x09] = 0;
            readMap[0x0a] = 0;
            readMap[0x0b] = 0;
            readMap[0x0e] = hiram ? ROM_KERNAL - 0xe000 : 0;
            readMap[0x0f] = hiram ? ROM_KERNAL - 0xe000 : 0;
            readMap[0x0d] = !charen && hiram ? ROM_CHAR - 0xd000 : 0;
            return;
        }

        // Normal C64 banking, decoded centrally by the Denise-style PLA.
        readMap[0x0a] = plaRegionOffset(0xa000);
        readMap[0x0b] = plaRegionOffset(0xb000);
        readMap[0x0d] = plaRegionOffset(0xd000);
        readMap[0x0e] = plaRegionOffset(0xe000);
        readMap[0x0f] = plaRegionOffset(0xf000);
    }

    protected int plaRegionOffset(int address) {
        int region = pla != null ? pla.regionForCpuRead(address) : C64DenisePLA.REGION_RAM;
        switch (region) {
            case C64DenisePLA.REGION_BASIC:
                return ROM_BASIC - 0xa000;
            case C64DenisePLA.REGION_CHAR:
                return ROM_CHAR - 0xd000;
            case C64DenisePLA.REGION_KERNAL:
                return ROM_KERNAL - 0xe000;
            default:
                return 0;
        }
    }

    public void attachCartridge(CRTFile crt) {
        this.cartridge = crt;
        if (crt != null && crt.isLoaded()) {
            cartAttached = true;
            cartDisabledBySoftware = false;
            updatePlaCartridge();
            updateMemoryMap();
        } else {
            detachCartridge();
        }
    }

    public void detachCartridge() {
        if (cartridge != null) cartridge.detach();
        cartridge = null;
        cartAttached = false;
        cartDisabledBySoftware = false;
        updatePlaCartridge();
        updateMemoryMap();
    }

    public void disableCartridgeBySoftware() {
        cartDisabledBySoftware = true;
        updatePlaCartridge();
        updateMemoryMap();
    }

    public void enableCartridge() {
        cartDisabledBySoftware = false;
        updatePlaCartridge();
        updateMemoryMap();
    }

    public CRTFile getCartridge() {
        return cartridge;
    }

    public boolean isCartridgeAttached() {
        return cartAttached && !cartDisabledBySoftware;
    }

    public boolean hasCartridge() {
        return cartAttached;
    }

    protected void updatePlaCartridge() {
        if (pla != null) {
            pla.setCartridge(cartAttached && !cartDisabledBySoftware ? cartridge : null);
        }
    }

    public boolean isUltimaxMode() {
        return cartAttached
                && !cartDisabledBySoftware
                && cartridge != null
                && cartridge.isLoaded()
                && cartridge.isUltimax();
    }

    public String getCartModeString() {
        if (!cartAttached || cartridge == null) return "No cartridge";
        if (cartDisabledBySoftware) return "Disabled";
        return cartridge.getModeString();
    }

    public void loadROM(int rom, byte[] data) {
        if (data != null && data.length > 0) {
            System.arraycopy(data, 0, mem, rom, Math.min(data.length, mem.length - rom));
        }
    }

    public byte[] getMemory() {
        return mem;
    }

    public int readRAM(int address) {
        return mem[address & 0xFFFF] & 0xFF;
    }

    public void writeRAM(int address, int value) {
        mem[address & 0xFFFF] = (byte) value;
    }

    public int readCartridgeROMH(int address) {
        if (cartridge != null && cartridge.isLoaded()) {
            return cartridge.readROMH(address);
        }
        return 0xFF;
    }

    public void reset() {
        // RAM löschen (nicht die ROMs!)
        for (int i = 0x0000; i < 0x10000; i++) {
            mem[i] = 0;
        }

        // ReadMap zurücksetzen
        for (int i = 0; i < 16; i++) {
            readMap[i] = 0;
        }

        // Standard ROM-Konfiguration
        currentROMEnable = 0x37;

        // Cartridge-State zurücksetzen (aber nicht entfernen)
        if (cartAttached && cartridge != null) {
            cartDisabledBySoftware = false;
        }

        updateMemoryMap();
    }

    public String getMemoryConfigInfo() {
        StringBuilder sb = new StringBuilder();
        sb.append("Port $01: $").append(String.format("%02X", currentROMEnable)).append("\n");
        if (cartAttached && cartridge != null) {
            sb.append("Cart: ").append(cartridge.getSummary()).append("\n");
            sb.append("Mode: ").append(getCartModeString()).append("\n");
        }
        return sb.toString();
    }
}
