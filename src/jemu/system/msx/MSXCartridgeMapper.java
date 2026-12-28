/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the MSX Cartridge Mapper hardware component for MSX.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx;

/**
 * MSX Cartridge Mapper - supports various mapper types
 *
 * <p>Supported mappers: - NONE: Plain ROM (?64KB, linear mapping) - KONAMI4: 8KB banks without SCC
 * - KONAMI5: 8KB banks with SCC (SCC sound not emulated) - ASCII8: 8KB banks - ASCII16: 16KB banks
 *
 * @author JEMU Team
 */
public class MSXCartridgeMapper {

    public enum MapperType {
        NONE, // Plain ROM (?64KB, linear mapping)
        KONAMI4, // 8KB banks, no SCC
        KONAMI5, // 8KB banks, with SCC
        ASCII8, // 8KB banks
        ASCII16 // 16KB banks
    }

    // Constants
    private static final int BANK_8K = 0x2000; // 8KB
    private static final int BANK_16K = 0x4000; // 16KB

    // ROM data
    private byte[] romData;
    private int romSize;
    private int numBanks;
    private int bankMask;

    // Mapper type and bank size
    private MapperType mapperType = MapperType.NONE;
    private int bankSize;

    // Current bank selection
    // For 8KB mappers: 4 banks (0x4000-0x5FFF, 0x6000-0x7FFF, 0x8000-0x9FFF, 0xA000-0xBFFF)
    // For 16KB mappers: 2 banks (0x4000-0x7FFF, 0x8000-0xBFFF)
    private int[] selectedBank = new int[4];

    // Reference to MSXMemory
    private MSXMemory memory;
    private int slot;

    // Linear ROM offset (for non-mapper ROMs) - calculated dynamically
    private int linearOffset = 0x4000;

    // Debug
    private boolean debug = false;

    public MSXCartridgeMapper() {
        reset();
    }

    /** Reset mapper to initial state */
    public void reset() {
        selectedBank[0] = 0;
        selectedBank[1] = 1;
        selectedBank[2] = 2;
        selectedBank[3] = 3;

        if (memory != null && romData != null) {
            updateAllBanks();
        }
    }

    /** Load cartridge and detect mapper type */
    public void loadCartridge(byte[] data, MSXMemory memory, int slot) {
        this.romData = data;
        this.romSize = data.length;
        this.memory = memory;
        this.slot = slot;

        // Detect mapper type
        this.mapperType = detectMapperType(data);

        // Calculate bank size and count
        if (mapperType == MapperType.ASCII16) {
            bankSize = BANK_16K;
        } else {
            bankSize = BANK_8K;
        }

        numBanks = romSize / bankSize;
        if (numBanks == 0) {
            numBanks = 1;
        }

        // Calculate bank mask for wrapping (must be power of 2)
        bankMask = 1;
        while (bankMask < numBanks) {
            bankMask <<= 1;
        }
        bankMask--;

        // Initialize banks
        selectedBank[0] = 0;
        selectedBank[1] = 1;
        selectedBank[2] = 2;
        selectedBank[3] = 3;

        System.out.println(
                "Cartridge loaded: "
                        + romSize
                        + " bytes, "
                        + numBanks
                        + " banks of "
                        + bankSize
                        + " bytes, mapper="
                        + mapperType);

        // Copy initial banks to slot memory
        updateAllBanks();
    }

    /** Detect mapper type based on ROM content analysis */
    private MapperType detectMapperType(byte[] data) {
        int size = data.length;

        // Small ROMs (?32KB) don't need a mapper
        if (size <= 32768) {
            return MapperType.NONE;
        }

        // ROMs between 32KB and 64KB might not need mapper
        // ROMs > 64KB definitely need a mapper

        // Score-based heuristic
        int konami4Score = 0;
        int konami5Score = 0;
        int ascii8Score = 0;
        int ascii16Score = 0;

        // Search ROM for typical bank-switch patterns
        for (int i = 0; i < Math.min(size, 0x8000); i++) {
            if (i + 2 >= size) {
                break;
            }

            int op = data[i] & 0xFF;

            // LD (nnnn), A = 0x32
            if (op == 0x32) {
                int addr = (data[i + 1] & 0xFF) | ((data[i + 2] & 0xFF) << 8);

                // Konami4: 0x4000, 0x6000, 0x8000, 0xA000
                if (addr == 0x4000 || addr == 0x6000 || addr == 0x8000 || addr == 0xA000) {
                    konami4Score++;
                }

                // Konami5/SCC: 0x5000, 0x7000, 0x9000, 0xB000
                if (addr == 0x5000 || addr == 0x7000 || addr == 0x9000 || addr == 0xB000) {
                    konami5Score++;
                }

                // ASCII8: 0x6000, 0x6800, 0x7000, 0x7800
                if (addr == 0x6000 || addr == 0x6800 || addr == 0x7000 || addr == 0x7800) {
                    ascii8Score++;
                }

                // ASCII16: 0x6000, 0x7000
                if (addr == 0x6000 || addr == 0x7000) {
                    ascii16Score++;
                }
            }
        }

        // Additional heuristics
        if (size >= 0x40000) { // ?256KB
            ascii16Score += 5;
        }

        if (hasKonamiSignature(data)) {
            if (hasSCCAccess(data)) {
                konami5Score += 10;
            } else {
                konami4Score += 10;
            }
        }

        if (debug) {
            System.out.println(
                    "Mapper scores: K4="
                            + konami4Score
                            + " K5="
                            + konami5Score
                            + " A8="
                            + ascii8Score
                            + " A16="
                            + ascii16Score);
        }

        // Decide based on scores
        int maxScore =
                Math.max(Math.max(konami4Score, konami5Score), Math.max(ascii8Score, ascii16Score));

        if (maxScore == 0) {
            return size > 65536 ? MapperType.ASCII8 : MapperType.NONE;
        }

        if (konami5Score == maxScore) {
            return MapperType.KONAMI5;
        }
        if (konami4Score == maxScore) {
            return MapperType.KONAMI4;
        }
        if (ascii8Score == maxScore) {
            return MapperType.ASCII8;
        }
        if (ascii16Score == maxScore) {
            return MapperType.ASCII16;
        }

        return MapperType.ASCII8;
    }

    private boolean hasKonamiSignature(byte[] data) {
        try {
            String romStart = new String(data, 0, Math.min(data.length, 0x100), "ISO-8859-1");
            return romStart.toUpperCase().contains("KONAMI");
        } catch (Exception e) {
            return false;
        }
    }

    private boolean hasSCCAccess(byte[] data) {
        for (int i = 0; i < Math.min(data.length, 0x8000) - 2; i++) {
            int op = data[i] & 0xFF;
            if (op == 0x32 || op == 0x3A) {
                int addr = (data[i + 1] & 0xFF) | ((data[i + 2] & 0xFF) << 8);
                if (addr >= 0x9800 && addr <= 0x9FFF) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Handle write to cartridge address space (bank switching)
     *
     * @return true if write was handled by mapper
     */
    public boolean handleWrite(int address, int value) {
        if (mapperType == MapperType.NONE) {
            return false;
        }

        switch (mapperType) {
            case KONAMI4:
                return handleKonami4Write(address, value);
            case KONAMI5:
                return handleKonami5Write(address, value);
            case ASCII8:
                return handleAscii8Write(address, value);
            case ASCII16:
                return handleAscii16Write(address, value);
            default:
                return false;
        }
    }

    /**
     * Konami4 mapper (without SCC) Bank 0: 0x4000-0x5FFF (switch via 0x4000-0x5FFF) Bank 1:
     * 0x6000-0x7FFF (switch via 0x6000-0x7FFF) Bank 2: 0x8000-0x9FFF (switch via 0x8000-0x9FFF)
     * Bank 3: 0xA000-0xBFFF (switch via 0xA000-0xBFFF)
     */
    private boolean handleKonami4Write(int address, int value) {
        int bankSlot = -1;

        if (address >= 0x4000 && address < 0x6000) {
            bankSlot = 0;
        } else if (address >= 0x6000 && address < 0x8000) {
            bankSlot = 1;
        } else if (address >= 0x8000 && address < 0xA000) {
            bankSlot = 2;
        } else if (address >= 0xA000 && address < 0xC000) {
            bankSlot = 3;
        }

        if (bankSlot >= 0) {
            value &= bankMask;
            if (selectedBank[bankSlot] != value) {
                selectedBank[bankSlot] = value;
                updateBank(bankSlot);
                if (debug) {
                    System.out.println("KONAMI4: Bank " + bankSlot + " = " + value);
                }
            }
            return true;
        }
        return false;
    }

    /**
     * Konami5/SCC mapper Bank 0: 0x4000-0x5FFF (switch via 0x5000-0x57FF) Bank 1: 0x6000-0x7FFF
     * (switch via 0x7000-0x77FF) Bank 2: 0x8000-0x9FFF (switch via 0x9000-0x97FF) Bank 3:
     * 0xA000-0xBFFF (switch via 0xB000-0xB7FF)
     */
    private boolean handleKonami5Write(int address, int value) {
        int bankSlot = -1;

        if (address >= 0x5000 && address < 0x5800) {
            bankSlot = 0;
        } else if (address >= 0x7000 && address < 0x7800) {
            bankSlot = 1;
        } else if (address >= 0x9000 && address < 0x9800) {
            bankSlot = 2;
        } else if (address >= 0xB000 && address < 0xB800) {
            bankSlot = 3;
        }

        if (bankSlot >= 0) {
            value &= bankMask;
            if (selectedBank[bankSlot] != value) {
                selectedBank[bankSlot] = value;
                updateBank(bankSlot);
                if (debug) {
                    System.out.println("KONAMI5: Bank " + bankSlot + " = " + value);
                }
            }
            return true;
        }
        return false;
    }

    /**
     * ASCII8 mapper Bank 0: 0x4000-0x5FFF (switch via 0x6000-0x67FF) Bank 1: 0x6000-0x7FFF (switch
     * via 0x6800-0x6FFF) Bank 2: 0x8000-0x9FFF (switch via 0x7000-0x77FF) Bank 3: 0xA000-0xBFFF
     * (switch via 0x7800-0x7FFF)
     */
    private boolean handleAscii8Write(int address, int value) {
        int bankSlot = -1;

        if (address >= 0x6000 && address < 0x6800) {
            bankSlot = 0;
        } else if (address >= 0x6800 && address < 0x7000) {
            bankSlot = 1;
        } else if (address >= 0x7000 && address < 0x7800) {
            bankSlot = 2;
        } else if (address >= 0x7800 && address < 0x8000) {
            bankSlot = 3;
        }

        if (bankSlot >= 0) {
            value &= bankMask;
            if (selectedBank[bankSlot] != value) {
                selectedBank[bankSlot] = value;
                updateBank(bankSlot);
                if (debug) {
                    System.out.println("ASCII8: Bank " + bankSlot + " = " + value);
                }
            }
            return true;
        }
        return false;
    }

    /**
     * ASCII16 mapper Bank 0: 0x4000-0x7FFF (switch via 0x6000-0x67FF) Bank 1: 0x8000-0xBFFF (switch
     * via 0x7000-0x77FF)
     */
    private boolean handleAscii16Write(int address, int value) {
        int bankSlot = -1;

        if (address >= 0x6000 && address < 0x6800) {
            bankSlot = 0;
        } else if (address >= 0x7000 && address < 0x7800) {
            bankSlot = 1;
        }

        if (bankSlot >= 0) {
            value &= bankMask;
            if (selectedBank[bankSlot] != value) {
                selectedBank[bankSlot] = value;
                updateBank16K(bankSlot);
                if (debug) {
                    System.out.println("ASCII16: Bank " + bankSlot + " = " + value);
                }
            }
            return true;
        }
        return false;
    }

    /** Update a single 8KB bank in slot memory */
    private void updateBank(int bankSlot) {
        if (memory == null || romData == null) {
            return;
        }

        int bankNum = selectedBank[bankSlot] & bankMask;
        int srcOffset = bankNum * BANK_8K;
        int destOffset = 0x4000 + (bankSlot * BANK_8K);

        byte[] slotMem = memory.getSlotMemory(slot);

        if (srcOffset + BANK_8K <= romData.length) {
            System.arraycopy(romData, srcOffset, slotMem, destOffset, BANK_8K);
        } else {
            // Bank doesn't exist in ROM, fill with 0xFF
            for (int i = 0; i < BANK_8K; i++) {
                slotMem[destOffset + i] = (byte) 0xFF;
            }
        }
    }

    /** Update a 16KB bank in slot memory (for ASCII16) */
    private void updateBank16K(int bankSlot) {
        if (memory == null || romData == null) {
            return;
        }

        int bankNum = selectedBank[bankSlot];
        int srcOffset = bankNum * BANK_16K;
        int destOffset = 0x4000 + (bankSlot * BANK_16K);

        byte[] slotMem = memory.getSlotMemory(slot);

        if (srcOffset + BANK_16K <= romData.length) {
            System.arraycopy(romData, srcOffset, slotMem, destOffset, BANK_16K);
        } else {
            for (int i = 0; i < BANK_16K; i++) {
                slotMem[destOffset + i] = (byte) 0xFF;
            }
        }
    }

    /** Update all banks (initial load or reset) */
    private void updateAllBanks() {
        if (mapperType == MapperType.NONE) {
            copyLinear();
        } else if (mapperType == MapperType.ASCII16) {
            updateBank16K(0);
            updateBank16K(1);
        } else {
            for (int i = 0; i < 4; i++) {
                updateBank(i);
            }
        }
    }

    /** Copy ROM linearly (for ROMs without mapper) */
    private void copyLinear() {
        if (memory == null || romData == null) {
            return;
        }

        byte[] slotMem = memory.getSlotMemory(slot);

        // Determine start offset based on ROM size and header
        int startOffset = 0x4000; // Default: Page 1

        if (romData.length > 32768) {
            startOffset = 0; // Large ROMs start at Page 0
        } else if (romData.length >= 4 && romData[0] == 'A' && romData[1] == 'B') {
            int initAddr = (romData[2] & 0xFF) | ((romData[3] & 0xFF) << 8);
            if (initAddr >= 0x8000 && romData.length <= 16384) {
                startOffset = 0x8000; // Page 2
            }
        }

        // Store the offset for readLinear()
        this.linearOffset = startOffset;

        int copyLen = Math.min(romData.length, 65536 - startOffset);
        System.arraycopy(romData, 0, slotMem, startOffset, copyLen);

        if (debug) {
            System.out.println(
                    "Linear copy: "
                            + copyLen
                            + " bytes to offset 0x"
                            + Integer.toHexString(startOffset));
        }
    }

    /**
     * Read byte from cartridge address This is the main read method that returns data from the
     * correct bank
     */
    public int read(int address) {
        if (romData == null) {
            return 0xFF;
        }

        address &= 0xFFFF;

        // Only handle cartridge address range (0x4000-0xBFFF)
        if (address < 0x4000 || address >= 0xC000) {
            return 0xFF;
        }

        if (mapperType == MapperType.NONE) {
            return readLinear(address);
        } else if (mapperType == MapperType.ASCII16) {
            return readAscii16(address);
        } else {
            return read8K(address);
        }
    }

    /** Read from linear (non-mapped) ROM */
    private int readLinear(int address) {
        // Convert address to ROM offset
        int romOffset = address - linearOffset;

        if (romOffset >= 0 && romOffset < romSize) {
            return romData[romOffset] & 0xFF;
        }
        return 0xFF;
    }

    /** Read from 8KB banked ROM (Konami4, Konami5, ASCII8) */
    private int read8K(int address) {
        // Determine which 8KB bank slot (0-3)
        int bankSlot = (address - 0x4000) / BANK_8K;
        int offsetInBank = address & (BANK_8K - 1);

        // Get the selected bank number
        int bankNum = selectedBank[bankSlot] & bankMask;

        // Calculate ROM offset
        int romOffset = bankNum * BANK_8K + offsetInBank;

        if (romOffset >= 0 && romOffset < romSize) {
            return romData[romOffset] & 0xFF;
        }
        return 0xFF;
    }

    /** Read from 16KB banked ROM (ASCII16) */
    private int readAscii16(int address) {
        // Determine which 16KB bank slot (0 or 1)
        int bankSlot = (address - 0x4000) / BANK_16K;
        int offsetInBank = address & (BANK_16K - 1);

        // Get the selected bank number
        int bankNum = selectedBank[bankSlot] & bankMask;

        // Calculate ROM offset
        int romOffset = bankNum * BANK_16K + offsetInBank;

        if (romOffset >= 0 && romOffset < romSize) {
            return romData[romOffset] & 0xFF;
        }
        return 0xFF;
    }

    // Getters

    public MapperType getMapperType() {
        return mapperType;
    }

    public boolean hasMapper() {
        return mapperType != MapperType.NONE;
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    /** Force a specific mapper type */
    public void setMapperType(MapperType type) {
        this.mapperType = type;

        if (type == MapperType.ASCII16) {
            bankSize = BANK_16K;
        } else {
            bankSize = BANK_8K;
        }

        if (romData != null) {
            numBanks = romSize / bankSize;
            if (numBanks == 0) {
                numBanks = 1;
            }

            bankMask = 1;
            while (bankMask < numBanks) {
                bankMask <<= 1;
            }
            bankMask--;

            reset();
        }

        System.out.println("Mapper forced to: " + type);
    }

    /** Get info string for debugging */
    public String getInfo() {
        StringBuilder sb = new StringBuilder();
        sb.append("  ROM size: ").append(romSize).append(" bytes\n");
        sb.append("  Banks: ").append(numBanks).append(" x ").append(bankSize).append(" bytes\n");
        sb.append("  Bank mask: 0x").append(Integer.toHexString(bankMask)).append("\n");
        sb.append("  Selected: ");
        int numDisplayBanks = (mapperType == MapperType.ASCII16) ? 2 : 4;
        for (int i = 0; i < numDisplayBanks; i++) {
            sb.append("B").append(i).append("=").append(selectedBank[i]).append(" ");
        }
        sb.append("\n");
        return sb.toString();
    }
}
