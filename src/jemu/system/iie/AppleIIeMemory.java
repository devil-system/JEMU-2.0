/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Apple IIe.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iie;

import jemu.core.device.memory.*;

/**
 * Apple IIe Memory - Redesigned with read/write maps like CPC
 *
 * <p>Memory Layout: - 64KB Main RAM - 64KB Auxiliary RAM - 16KB Language Card RAM (Bank 1 + Bank 2
 * for $D000-$DFFF, plus $E000-$FFFF) - 32KB ROM (includes $C000-$FFFF area) - 8KB Character ROM -
 * Slot ROMs (256 bytes each)
 *
 * @author Markus
 */
public class AppleIIeMemory extends DynamicMemory {

    // Size constant
    protected static final int KB = 1024;

    // Memory bank indices
    protected static final int BASE_MAIN_RAM = 0; // 64KB
    protected static final int BASE_AUX_RAM = 1; // 64KB
    protected static final int BASE_LC_BANK1 = 2; // 4KB ($D000-$DFFF bank 1)
    protected static final int BASE_LC_BANK2 = 3; // 4KB ($D000-$DFFF bank 2)
    protected static final int BASE_LC_UPPER = 4; // 8KB ($E000-$FFFF)
    protected static final int BASE_AUX_LC_B1 = 5; // 4KB Aux LC bank 1
    protected static final int BASE_AUX_LC_B2 = 6; // 4KB Aux LC bank 2
    protected static final int BASE_AUX_LC_UP = 7; // 8KB Aux LC upper
    protected static final int BASE_ROM = 8; // 32KB Main ROM
    protected static final int BASE_CHAR_ROM = 9; // 8KB Character ROM
    protected static final int BASE_SLOT_ROMS = 10; // 2KB for slot ROMs (8 x 256)
    protected static final int BASE_EXP_ROMS = 11; // 16KB expansion ROMs (8 x 2KB)
    protected static final int NUM_BANKS = 12;

    public static final int ROM_MAIN = 0;
    public static final int ROM_CHAR = 1;
    public static final int ROM_DISK2 = 2;

    // Memory maps - 16 x 4KB pages
    protected int[] readMap = new int[16];
    protected int[] writeMap = new int[16];

    // Base addresses for quick access
    protected int mainRAMBase;
    protected int auxRAMBase;
    protected int romBase;
    protected int charROMBase;
    protected int slotROMBase;
    protected int expROMBase;

    // LC RAM bases
    protected int lcBank1Base;
    protected int lcBank2Base;
    protected int lcUpperBase;
    protected int auxLcBank1Base;
    protected int auxLcBank2Base;
    protected int auxLcUpperBase;

    // ROM info
    protected int mainROMSize = 0;
    protected int charROMSize = 0;
    protected int romMapOffset = 0;

    // Slot ROM tracking
    protected boolean[] slotROMLoaded = new boolean[8];
    protected boolean[] expansionROMLoaded = new boolean[8];
    protected int activeExpansionSlot = -1;

    // === SOFT SWITCHES ===

    // Language Card
    protected boolean lcRAMRead = false;
    protected boolean lcRAMWrite = false;
    protected boolean lcBank2 = true;
    protected boolean lcPreWrite = false;

    // Auxiliary Memory
    protected boolean altZP = false; // $C008/$C009: Alt zero page & stack
    protected boolean auxRead = false; // $C002/$C003: Aux RAM read
    protected boolean auxWrite = false; // $C004/$C005: Aux RAM write
    protected boolean store80 = false; // $C000/$C001: 80STORE

    // Display
    protected boolean page2 = false; // $C054/$C055: Page 2 select
    protected boolean hires = false; // $C056/$C057: HiRes mode
    protected boolean col80 = false; // $C00C/$C00D: 80 column mode
    protected boolean dhires = false; // $C05E/$C05F: Double HiRes
    protected boolean altCharSet = false; // $C00E/$C00F: Alt character set
    protected boolean textMode = true; // $C050/$C051: TEXT mode
    protected boolean mixedMode = false; // $C052/$C053: MIXED mode

    // Slot ROM control
    protected boolean slotCXROM = false; // $C006/$C007: Slot vs Internal ROM
    protected boolean slotC3ROM = false; // $C00A/$C00B: Slot 3 ROM

    public AppleIIeMemory() {
        super("Apple IIe Memory", 0x10000, NUM_BANKS);

        // Allocate memory banks
        mainRAMBase = getMem(BASE_MAIN_RAM, 64 * KB);
        auxRAMBase = getMem(BASE_AUX_RAM, 64 * KB);

        lcBank1Base = getMem(BASE_LC_BANK1, 4 * KB);
        lcBank2Base = getMem(BASE_LC_BANK2, 4 * KB);
        lcUpperBase = getMem(BASE_LC_UPPER, 8 * KB);

        auxLcBank1Base = getMem(BASE_AUX_LC_B1, 4 * KB);
        auxLcBank2Base = getMem(BASE_AUX_LC_B2, 4 * KB);
        auxLcUpperBase = getMem(BASE_AUX_LC_UP, 8 * KB);

        romBase = getMem(BASE_ROM, 32 * KB);
        charROMBase = getMem(BASE_CHAR_ROM, 8 * KB);
        slotROMBase = getMem(BASE_SLOT_ROMS, 2 * KB);
        expROMBase = getMem(BASE_EXP_ROMS, 16 * KB);

        // Initialize slot tracking
        for (int i = 0; i < 8; i++) {
            slotROMLoaded[i] = false;
            expansionROMLoaded[i] = false;
        }

        System.out.println("AppleIIeMemory initialized");
        System.out.println("  Main RAM: 64KB at $" + String.format("%05X", mainRAMBase));
        System.out.println("  Aux RAM:  64KB at $" + String.format("%05X", auxRAMBase));
        System.out.println("  LC RAM:   16KB");
        System.out.println("  ROM:      32KB at $" + String.format("%05X", romBase));
    }

    /** Reset nur die Soft Switches, nicht das RAM! */
    public void resetSwitches() {
        // Language Card - starts with ROM enabled
        lcRAMRead = false;
        lcRAMWrite = false;
        lcBank2 = true;
        lcPreWrite = false;

        // Auxiliary memory - all off
        altZP = false;
        auxRead = false;
        auxWrite = false;
        store80 = false;

        // Display
        page2 = false;
        hires = false;
        col80 = false;
        dhires = false;
        altCharSet = false;
        textMode = true;
        mixedMode = false;

        // Slot ROMs - use internal by default
        slotCXROM = false;
        slotC3ROM = false;
        activeExpansionSlot = -1;

        // Remap memory
        remap();

        System.out.println("  Memory switches reset");
    }

    @Override
    public void reset() {
        // Soft switches zurücksetzen
        resetSwitches();

        System.out.println("AppleIIeMemory reset complete");
    }

    public void clearRAM() {
        // Nur RAM löschen, ROMs nicht
        for (int i = 0; i < 64 * KB; i++) {
            mem[mainRAMBase + i] = 0;
            mem[auxRAMBase + i] = 0;
        }

        // LC RAM löschen
        for (int i = 0; i < 4 * KB; i++) {
            mem[lcBank1Base + i] = 0;
            mem[lcBank2Base + i] = 0;
            mem[auxLcBank1Base + i] = 0;
            mem[auxLcBank2Base + i] = 0;
        }

        for (int i = 0; i < 8 * KB; i++) {
            mem[lcUpperBase + i] = 0;
            mem[auxLcUpperBase + i] = 0;
        }

        System.out.println("RAM cleared");
    }

    /** Remap all memory pages based on current switch states */
    protected void remap() {
        // Determine which RAM bank to use for main areas
        int readRAM = auxRead ? auxRAMBase : mainRAMBase;
        int writeRAM = auxWrite ? auxRAMBase : mainRAMBase;
        int zpRAM = altZP ? auxRAMBase : mainRAMBase;

        for (int page = 0; page < 16; page++) {
            int addr = page * 0x1000;

            if (page < 2) {
                // $0000-$1FFF: Zero page and stack follow ALTZP
                readMap[page] = zpRAM + addr;
                writeMap[page] = zpRAM + addr;
            } else if (page >= 2 && page < 4) {
                // $2000-$3FFF: HiRes Page 1
                if (store80 && hires) {
                    int hiresRAM = page2 ? auxRAMBase : mainRAMBase;
                    readMap[page] = hiresRAM + addr;
                    writeMap[page] = hiresRAM + addr;
                } else {
                    readMap[page] = readRAM + addr;
                    writeMap[page] = writeRAM + addr;
                }
            } else if (page >= 4 && page < 8) {
                // $4000-$7FFF: Normal RAM area
                readMap[page] = readRAM + addr;
                writeMap[page] = writeRAM + addr;
            } else if (page >= 8 && page < 12) {
                // $8000-$BFFF: HiRes page 2 or normal RAM
                readMap[page] = readRAM + addr;
                writeMap[page] = writeRAM + addr;
            } else if (page >= 12) {
                // $C000-$FFFF: I/O and ROM/LC RAM - handled specially
                writeMap[page] = mainRAMBase + addr; // Placeholder
                readMap[page] = romBase + romMapOffset + (addr - 0xC000);
            }
        }

        // Special handling for 80STORE text page
        if (store80) {
            // Text page is handled in readByte/writeByte for $0400-$07FF
        }

        // Language Card area ($D000-$FFFF)
        remapLanguageCard();
    }

    /** Remap Language Card area based on switches */
    protected void remapLanguageCard() {
        int lcBase;
        int lcDBase;

        if (altZP) {
            // Use auxiliary LC RAM
            lcDBase = lcBank2 ? auxLcBank2Base : auxLcBank1Base;
            lcBase = auxLcUpperBase;
        } else {
            // Use main LC RAM
            lcDBase = lcBank2 ? lcBank2Base : lcBank1Base;
            lcBase = lcUpperBase;
        }

        // $D000-$DFFF (page 13)
        if (lcRAMRead) {
            readMap[13] = lcDBase;
        } else {
            readMap[13] = romBase + romMapOffset + 0x1000; // ROM at $D000
        }

        // $E000-$FFFF (pages 14, 15)
        if (lcRAMRead) {
            readMap[14] = lcBase;
            readMap[15] = lcBase + 0x1000;
        } else {
            readMap[14] = romBase + romMapOffset + 0x2000; // ROM at $E000
            readMap[15] = romBase + romMapOffset + 0x3000; // ROM at $F000
        }

        // Write maps for LC area
        if (lcRAMWrite) {
            writeMap[13] = lcDBase;
            writeMap[14] = lcBase;
            writeMap[15] = lcBase + 0x1000;
        }
    }

    @Override
    public int readByte(int address) {
        address &= 0xFFFF;

        // I/O area needs special handling
        if (address >= 0xC000 && address < 0xD000) {
            return readIO(address);
        }

        // 80STORE special areas
        if (store80) {
            // Text page 1: $0400-$07FF
            if (address >= 0x0400 && address < 0x0800) {
                int ram = page2 ? auxRAMBase : mainRAMBase;
                return mem[ram + address] & 0xFF;
            }
            // HiRes page 1: $2000-$3FFF (only if HIRES is on)
            if (hires && address >= 0x2000 && address < 0x4000) {
                int ram = page2 ? auxRAMBase : mainRAMBase;
                return mem[ram + address] & 0xFF;
            }
        }

        // Use read map
        int page = address >> 12;
        int offset = address & 0x0FFF;
        return mem[readMap[page] + offset] & 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        // I/O area - no writes to ROM
        if (address >= 0xC000 && address < 0xD000) {
            return value; // I/O writes handled by AppleIIe
        }

        // Language Card area - check if writable
        if (address >= 0xD000) {
            if (!lcRAMWrite) {
                return value; // ROM area, ignore write
            }
        }

        // 80STORE special areas
        if (store80) {
            // Text page 1: $0400-$07FF
            if (address >= 0x0400 && address < 0x0800) {
                int ram = page2 ? auxRAMBase : mainRAMBase;
                mem[ram + address] = (byte) value;
                return value;
            }
            // HiRes page 1: $2000-$3FFF (only if HIRES is on)
            if (hires && address >= 0x2000 && address < 0x4000) {
                int ram = page2 ? auxRAMBase : mainRAMBase;
                mem[ram + address] = (byte) value;
                return value;
            }
        }

        // Use write map
        int page = address >> 12;
        int offset = address & 0x0FFF;
        mem[writeMap[page] + offset] = (byte) value;
        return value;
    }

    /** Read from I/O area $C000-$CFFF */
    protected int readIO(int address) {
        // $C100-$CFFF: Slot ROM area
        if (address >= 0xC100) {
            return readSlotROM(address);
        }

        // $C000-$C0FF: Soft switches - return 0, handled by AppleIIe
        return 0x00;
    }

    public int readSlotROM(int address) {
        // $C100-$C7FF: Individual slot ROMs
        if (address >= 0xC100 && address < 0xC800) {
            int slot = (address >> 8) & 0x07;
            int offset = address & 0xFF;

            // Access to slot ROM activates that slot's expansion ROM
            if (slot >= 1 && slot <= 7) {
                activeExpansionSlot = slot;
            }

            // Check if we should use internal ROM or peripheral ROM
            boolean useInternal = slotCXROM;

            // Slot 3: special handling for 80-column firmware
            if (slot == 3 && !slotC3ROM) {
                useInternal = true;
            }

            // If peripheral ROM exists for this slot, use it
            if (!useInternal && slotROMLoaded[slot]) {
                return mem[slotROMBase + slot * 256 + offset] & 0xFF;
            }

            // Fall back to internal ROM
            int romAddr = romMapOffset + (address - 0xC000);
            if (romAddr >= 0 && romAddr < mainROMSize) {
                return mem[romBase + romAddr] & 0xFF;
            }
            return 0x00;
        }

        // $C800-$CFFF: Expansion ROM (shared among all slots)
        if (address >= 0xC800 && address < 0xD000) {
            // $CFFF: Reset expansion ROM
            if (address == 0xCFFF) {
                activeExpansionSlot = -1;
                return 0x00;
            }

            // If expansion ROM is active and loaded, use it
            if (activeExpansionSlot >= 1 && activeExpansionSlot <= 7) {
                if (expansionROMLoaded[activeExpansionSlot]) {
                    int offset = address - 0xC800;
                    return mem[expROMBase + activeExpansionSlot * 2048 + offset] & 0xFF;
                }
            }

            // Fall back to internal ROM
            int romAddr = romMapOffset + (address - 0xC000);
            if (romAddr >= 0 && romAddr < mainROMSize) {
                return mem[romBase + romAddr] & 0xFF;
            }
            return 0x00;
        }

        return 0x00;
    }

    // === ROM LOADING ===

    public void loadROM(int type, byte[] data) {
        if (data == null) {
            System.err.println("Cannot load null ROM");
            return;
        }

        switch (type) {
            case ROM_MAIN:
                loadMainROM(data);
                break;
            case ROM_CHAR:
                loadCharROM(data);
                break;
            case ROM_DISK2:
                loadSlotROM(6, data);
                break;
        }
    }

    protected void loadMainROM(byte[] data) {
        mainROMSize = data.length;
        System.out.println("Loading Main ROM: " + mainROMSize + " bytes");

        // Copy ROM data
        int copyLen = Math.min(data.length, 32 * KB);
        System.arraycopy(data, 0, mem, romBase, copyLen);

        // Find ROM mapping offset by looking for valid reset vector
        int[] testOffsets = {0x4000, 0x0000};

        for (int offset : testOffsets) {
            if (offset + 0x3FFD < mainROMSize) {
                int resetLo = mem[romBase + offset + 0x3FFC] & 0xFF;
                int resetHi = mem[romBase + offset + 0x3FFD] & 0xFF;
                int resetVector = resetLo | (resetHi << 8);

                if (resetVector >= 0xC000 && resetVector <= 0xFFFF) {
                    int codeOffset = offset + (resetVector - 0xC000);
                    if (codeOffset >= 0 && codeOffset < mainROMSize) {
                        int firstByte = mem[romBase + codeOffset] & 0xFF;
                        if (firstByte != 0x00 && firstByte != 0xFF) {
                            romMapOffset = offset;
                            System.out.println("  ROM offset: $" + String.format("%04X", offset));
                            System.out.println(
                                    "  Reset vector: $" + String.format("%04X", resetVector));
                            remap();
                            return;
                        }
                    }
                }
            }
        }

        romMapOffset = 0;
        System.out.println("  Warning: Using default ROM offset 0");
        remap();
    }

    protected void loadCharROM(byte[] data) {
        charROMSize = Math.min(data.length, 8 * KB);
        System.arraycopy(data, 0, mem, charROMBase, charROMSize);
        System.out.println("Loaded Character ROM: " + charROMSize + " bytes");
    }

    public void clearSlotROM(int slot) {
        slotROMLoaded[slot] = false;
        expansionROMLoaded[slot] = false;
        if (activeExpansionSlot == slot) activeExpansionSlot = -1;
    }

    public void loadSlotROM(int slot, byte[] data) {
        if (slot < 0 || slot > 7 || data == null || data.length == 0) {
            return;
        }

        // Load main slot ROM (first 256 bytes)
        int mainLen = Math.min(data.length, 256);
        System.arraycopy(data, 0, mem, slotROMBase + slot * 256, mainLen);
        slotROMLoaded[slot] = true;

        System.out.println("Loaded Slot " + slot + " ROM: " + mainLen + " bytes");

        // Load expansion ROM if present
        if (data.length > 256) {
            int expLen = Math.min(data.length - 256, 2048);
            System.arraycopy(data, 256, mem, expROMBase + slot * 2048, expLen);
            expansionROMLoaded[slot] = true;
            System.out.println("  + Expansion ROM: " + expLen + " bytes");
        }

        // Debug
        System.out.print("  $C" + slot + "00: ");
        for (int i = 0; i < 16; i++) {
            System.out.print(String.format("%02X ", mem[slotROMBase + slot * 256 + i] & 0xFF));
        }
        System.out.println();
    }

    // === SOFT SWITCH HANDLERS ===

    public void handleBankSwitch(int address, boolean isRead) {
        int sw = address & 0x0F;
        lcBank2 = (sw & 0x08) == 0;

        switch (sw & 0x03) {
            case 0: // $C080, $C088: Read RAM, no write
                lcRAMRead = true;
                lcRAMWrite = false;
                lcPreWrite = false;
                break;
            case 1: // $C081, $C089: Read ROM, write RAM (double read)
                lcRAMRead = false;
                if (isRead && lcPreWrite) {
                    lcRAMWrite = true;
                }
                lcPreWrite = isRead;
                break;
            case 2: // $C082, $C08A: Read ROM, no write
                lcRAMRead = false;
                lcRAMWrite = false;
                lcPreWrite = false;
                break;
            case 3: // $C083, $C08B: Read RAM, write RAM (double read)
                lcRAMRead = true;
                if (isRead && lcPreWrite) {
                    lcRAMWrite = true;
                }
                lcPreWrite = isRead;
                break;
        }

        remapLanguageCard();
    }

    // === DIRECT ACCESS FOR VIDEO ===

    public int readRAM(int address) {
        return mem[mainRAMBase + (address & 0xFFFF)] & 0xFF;
    }

    public int readAuxRAM(int address) {
        return mem[auxRAMBase + (address & 0xFFFF)] & 0xFF;
    }

    public int readCharROM(int address) {
        if (charROMSize == 0) return 0xFF;
        return mem[charROMBase + (address % charROMSize)] & 0xFF;
    }

    public byte[] getCharROM() {
        byte[] result = new byte[charROMSize];
        System.arraycopy(mem, charROMBase, result, 0, charROMSize);
        return result;
    }

    public int getCharROMSize() {
        return charROMSize;
    }

    public int getRomMapOffset() {
        return romMapOffset;
    }

    public boolean isSlotROMLoaded(int slot) {
        return slot >= 0 && slot < 8 && slotROMLoaded[slot];
    }

    // === STATUS QUERIES ===

    public boolean isLCBank2() {
        return lcBank2;
    }

    public boolean isLCRead() {
        return lcRAMRead;
    }

    public boolean isLCWrite() {
        return lcRAMWrite;
    }

    public boolean isAuxRead() {
        return auxRead;
    }

    public boolean isAuxWrite() {
        return auxWrite;
    }

    public boolean isSlotCXROM() {
        return slotCXROM;
    }

    public boolean isAltZP() {
        return altZP;
    }

    public boolean isSlotC3ROM() {
        return slotC3ROM;
    }

    public boolean is80Store() {
        return store80;
    }

    public boolean isAltCharSet() {
        return altCharSet;
    }

    public boolean is80Col() {
        return col80;
    }

    public boolean isDHires() {
        return dhires;
    }

    public boolean isPage2() {
        return page2;
    }

    public boolean isHires() {
        return hires;
    }

    public boolean isTextMode() {
        return textMode;
    }

    public boolean isMixedMode() {
        return mixedMode;
    }

    // === SETTERS (called from AppleIIe soft switch handlers) ===

    public void setAltCharSet(boolean v) {
        altCharSet = v;
    }

    public void set80Col(boolean v) {
        col80 = v;
    }

    public void setAltZP(boolean v) {
        if (altZP != v) {
            altZP = v;
            remap();
        }
    }

    public void setAuxRead(boolean v) {
        if (auxRead != v) {
            auxRead = v;
            remap();
        }
    }

    public void setAuxWrite(boolean v) {
        if (auxWrite != v) {
            auxWrite = v;
            remap();
        }
    }

    public void set80Store(boolean v) {
        if (store80 != v) {
            store80 = v;
            remap();
        }
    }

    public void setSlotCXROM(boolean v) {
        slotCXROM = v;
    }

    public void setSlotC3ROM(boolean v) {
        slotC3ROM = v;
    }

    public void setDHires(boolean v) {
        dhires = v;
    }

    public void setPage2(boolean v) {
        if (page2 != v) {
            page2 = v;
            if (store80) {
                remap();
            }
        }
    }

    public void setHires(boolean v) {
        if (hires != v) {
            hires = v;
            if (store80) {
                remap();
            }
        }
    }

    public void setTextMode(boolean v) {
        textMode = v;
    }

    public void setMixedMode(boolean v) {
        mixedMode = v;
    }

    // === DEBUG ===

    public void debugMemoryMap() {
        System.out.println("=== Memory Map Status ===");
        System.out.println("Language Card:");
        System.out.println("  RAM Read:  " + lcRAMRead);
        System.out.println("  RAM Write: " + lcRAMWrite);
        System.out.println("  Bank 2:    " + lcBank2);
        System.out.println("Auxiliary Memory:");
        System.out.println("  Alt ZP:    " + altZP);
        System.out.println("  Aux Read:  " + auxRead);
        System.out.println("  Aux Write: " + auxWrite);
        System.out.println("  80 Store:  " + store80);
        System.out.println("Display:");
        System.out.println("  Text:      " + textMode);
        System.out.println("  Mixed:     " + mixedMode);
        System.out.println("  Page 2:    " + page2);
        System.out.println("  HiRes:     " + hires);
        System.out.println("  80 Col:    " + col80);
        System.out.println("  DHires:    " + dhires);
        System.out.println("Slot ROMs:");
        System.out.println("  SLOTCXROM: " + slotCXROM);
        System.out.println("  SLOTC3ROM: " + slotC3ROM);
        System.out.print("  Loaded:    ");
        for (int i = 1; i <= 7; i++) {
            if (slotROMLoaded[i]) System.out.print(i + " ");
        }
        System.out.println();

        System.out.println("Read Map:");
        for (int i = 0; i < 16; i++) {
            System.out.println(
                    "  $"
                            + String.format("%X", i)
                            + "000: -> $"
                            + String.format("%05X", readMap[i]));
        }
    }
}
