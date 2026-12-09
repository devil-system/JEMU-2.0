package jemu.system.vic20;

import jemu.core.device.memory.*;

/**
 * VIC-20 Memory with RAM Expansion support.
 * Uses DynamicMemory for proper bank management.
 * 
 * Memory Map:
 * $0000-$03FF: RAM (1KB) - always present (Zero Page + Stack)
 * $0400-$0FFF: RAM Expansion Block 0 (3KB) - optional
 * $1000-$1FFF: RAM (4KB) - always present (main RAM)
 * $2000-$3FFF: RAM Expansion Block 1 (8KB) - optional
 * $4000-$5FFF: RAM Expansion Block 2 (8KB) - optional
 * $6000-$7FFF: RAM Expansion Block 3 (8KB) - optional
 * $8000-$8FFF: Character ROM (4KB) - VIC chip only!
 * $9000-$93FF: VIC + VIA I/O (directly mapped in VIC20.java)
 * $9400-$97FF: Color RAM (1KB, only low nibbles used)
 * $9800-$9BFF: I/O Block 2 (optional expansion)
 * $9C00-$9FFF: I/O Block 3 (optional expansion)
 * $A000-$BFFF: Cartridge ROM / RAM Expansion Block 5 (8KB)
 * $C000-$DFFF: BASIC ROM (8KB)
 * $E000-$FFFF: KERNAL ROM (8KB) - includes reset vector!
 * 
 * @author Markus
 */
public class VIC20Memory extends DynamicMemory {

    // Memory bank indices
    protected static final int BANK_RAM      = 0;   // 64KB RAM space
    protected static final int BANK_KERNAL   = 1;   // 8KB KERNAL ROM
    protected static final int BANK_BASIC    = 2;   // 8KB BASIC ROM
    protected static final int BANK_CHAR     = 3;   // 4KB Character ROM
    protected static final int BANK_COLOR    = 4;   // 1KB Color RAM
    protected static final int NUM_BANKS     = 5;
    
    // ROM type constants
    public static final int ROM_KERNAL = 0;
    public static final int ROM_BASIC = 1;
    public static final int ROM_CHAR = 2;
    
    // RAM expansion configurations
    public static final int EXPANSION_NONE = 0;
    public static final int EXPANSION_3K = 3;
    public static final int EXPANSION_8K = 8;
    public static final int EXPANSION_16K = 16;
    public static final int EXPANSION_24K = 24;
    public static final int EXPANSION_32K = 32;
    public static final int EXPANSION_35K = 35;
    
    // Bank base addresses (set by getMem)
    protected int ramBase;
    protected int kernalBase;
    protected int basicBase;
    protected int charBase;
    protected int colorBase;
    
    // Expansion state
    protected int expansionKB = EXPANSION_NONE;
    protected boolean block0Enabled = false;  // $0400-$0FFF (3K)
    protected boolean block1Enabled = false;  // $2000-$3FFF (8K)
    protected boolean block2Enabled = false;  // $4000-$5FFF (8K)
    protected boolean block3Enabled = false;  // $6000-$7FFF (8K)
    protected boolean block5Enabled = false;  // $A000-$BFFF (8K)
    
    // Screen memory location
    protected int screenBase = 0x1E00;
    
    public VIC20Memory() {
        super("VIC-20 Memory", 0x10000, NUM_BANKS);
        
        // Allocate memory banks
        ramBase = getMem(BANK_RAM, 64 * KB);       // 64KB RAM
        kernalBase = getMem(BANK_KERNAL, 8 * KB);  // 8KB KERNAL
        basicBase = getMem(BANK_BASIC, 8 * KB);    // 8KB BASIC
        charBase = getMem(BANK_CHAR, 4 * KB);      // 4KB Character ROM
        colorBase = getMem(BANK_COLOR, 1 * KB);    // 1KB Color RAM
        
        System.out.println("VIC20Memory initialized:");
        System.out.println("  RAM base: $" + Integer.toHexString(ramBase));
        System.out.println("  KERNAL base: $" + Integer.toHexString(kernalBase));
        System.out.println("  BASIC base: $" + Integer.toHexString(basicBase));
        System.out.println("  CHAR base: $" + Integer.toHexString(charBase));
        System.out.println("  COLOR base: $" + Integer.toHexString(colorBase));
        
        // Set default expansion
        setExpansion(EXPANSION_NONE);
    }
    
    /**
     * Sets the RAM expansion configuration.
     */
    public void setExpansion(int kilobytes) {
        this.expansionKB = kilobytes;
        
        // Reset all blocks
        block0Enabled = false;
        block1Enabled = false;
        block2Enabled = false;
        block3Enabled = false;
        block5Enabled = false;
        
        switch (kilobytes) {
            case EXPANSION_35K:
                block0Enabled = true;
                block5Enabled = true;
                block3Enabled = true;
                block2Enabled = true;
                block1Enabled = true;
                break;
            case EXPANSION_32K:
                block5Enabled = true;
                block3Enabled = true;
                block2Enabled = true;
                block1Enabled = true;
                break;
            case EXPANSION_24K:
                block3Enabled = true;
                block2Enabled = true;
                block1Enabled = true;
                break;
            case EXPANSION_16K:
                block2Enabled = true;
                block1Enabled = true;
                break;
            case EXPANSION_8K:
                block1Enabled = true;
                break;
            case EXPANSION_3K:
                block0Enabled = true;
                break;
            default:
                break;
        }
        
        updateScreenBase();
        
        System.out.println("VIC-20 Memory: Expansion set to " + kilobytes + "KB");
        System.out.println("  Total RAM: " + getTotalRAM() + " bytes");
    }
    
    public int getExpansion() {
        return expansionKB;
    }
    
    public int getTotalRAM() {
        int total = 0x1000 + 0x0400;  // Base 4KB + 1KB
        if (block0Enabled) total += 0x0C00;
        if (block1Enabled) total += 0x2000;
        if (block2Enabled) total += 0x2000;
        if (block3Enabled) total += 0x2000;
        if (block5Enabled) total += 0x2000;
        return total;
    }
    
    protected void updateScreenBase() {
        screenBase = block0Enabled ? 0x1000 : 0x1E00;
    }
    
    public int getScreenBase() {
        return screenBase;
    }
    
    /**
     * Loads a ROM.
     */
    public void loadROM(int type, byte[] data) {
        if (data == null) {
            System.err.println("VIC20Memory: Cannot load null ROM");
            return;
        }
        
        int base;
        int maxLen;
        String name;
        
        switch (type) {
            case ROM_KERNAL:
                base = kernalBase;
                maxLen = 8 * KB;
                name = "KERNAL";
                break;
            case ROM_BASIC:
                base = basicBase;
                maxLen = 8 * KB;
                name = "BASIC";
                break;
            case ROM_CHAR:
                base = charBase;
                maxLen = 4 * KB;
                name = "CHAR";
                break;
            default:
                System.err.println("VIC20Memory: Unknown ROM type " + type);
                return;
        }
        
        int copyLen = Math.min(data.length, maxLen);
        System.arraycopy(data, 0, mem, base, copyLen);
        
        System.out.println("VIC-20: Loaded " + name + " ROM (" + copyLen + " bytes)");
        
        // Debug: Show vectors from KERNAL
        if (type == ROM_KERNAL && copyLen >= 0x2000) {
            int resetLo = mem[kernalBase + 0x1FFC] & 0xFF;
            int resetHi = mem[kernalBase + 0x1FFD] & 0xFF;
            int resetVector = resetLo | (resetHi << 8);
            System.out.println("  Reset vector: $" + String.format("%04X", resetVector));
            
            int nmiLo = mem[kernalBase + 0x1FFA] & 0xFF;
            int nmiHi = mem[kernalBase + 0x1FFB] & 0xFF;
            System.out.println("  NMI vector: $" + String.format("%04X", nmiLo | (nmiHi << 8)));
            
            int irqLo = mem[kernalBase + 0x1FFE] & 0xFF;
            int irqHi = mem[kernalBase + 0x1FFF] & 0xFF;
            System.out.println("  IRQ vector: $" + String.format("%04X", irqLo | (irqHi << 8)));
        }
    }
    
    /**
     * CPU read access.
     */
    @Override
    public int readByte(int address) {
        address &= 0xFFFF;
        
        // Zero page and Stack ($0000-$03FF)
        if (address < 0x0400) {
            return mem[ramBase + address] & 0xFF;
        }
        
        // Block 0: 3K expansion ($0400-$0FFF)
        if (address < 0x1000) {
            if (block0Enabled) {
                return mem[ramBase + address] & 0xFF;
            }
            return 0xFF;
        }
        
        // Main RAM ($1000-$1FFF)
        if (address < 0x2000) {
            return mem[ramBase + address] & 0xFF;
        }
        
        // Block 1: 8K expansion ($2000-$3FFF)
        if (address < 0x4000) {
            if (block1Enabled) {
                return mem[ramBase + address] & 0xFF;
            }
            return 0xFF;
        }
        
        // Block 2: 8K expansion ($4000-$5FFF)
        if (address < 0x6000) {
            if (block2Enabled) {
                return mem[ramBase + address] & 0xFF;
            }
            return 0xFF;
        }
        
        // Block 3: 8K expansion ($6000-$7FFF)
        if (address < 0x8000) {
            if (block3Enabled) {
                return mem[ramBase + address] & 0xFF;
            }
            return 0xFF;
        }
        
        // Character ROM area ($8000-$8FFF) - CPU sees RAM, not ROM!
        if (address < 0x9000) {
            return mem[ramBase + address] & 0xFF;
        }
        
        // I/O Area ($9000-$9FFF) - handled externally, except Color RAM
        if (address < 0xA000) {
            // Color RAM ($9400-$97FF)
            if (address >= 0x9400 && address < 0x9800) {
                return (mem[colorBase + (address - 0x9400)] & 0x0F) | 0xF0;
            }
            return 0xFF;
        }
        
        // Block 5: Cartridge/Expansion ($A000-$BFFF)
        if (address < 0xC000) {
            if (block5Enabled) {
                return mem[ramBase + address] & 0xFF;
            }
            return 0xFF;
        }
        
        // BASIC ROM ($C000-$DFFF)
        if (address < 0xE000) {
            return mem[basicBase + (address - 0xC000)] & 0xFF;
        }
        
        // KERNAL ROM ($E000-$FFFF)
        return mem[kernalBase + (address - 0xE000)] & 0xFF;
    }
    
    /**
     * CPU write access.
     */
    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;
        
        // Zero page and Stack ($0000-$03FF)
        if (address < 0x0400) {
            mem[ramBase + address] = (byte) value;
            return value;
        }
        
        // Block 0: 3K expansion ($0400-$0FFF)
        if (address < 0x1000) {
            if (block0Enabled) {
                mem[ramBase + address] = (byte) value;
            }
            return value;
        }
        
        // Main RAM ($1000-$1FFF)
        if (address < 0x2000) {
            mem[ramBase + address] = (byte) value;
            return value;
        }
        
        // Block 1 ($2000-$3FFF)
        if (address < 0x4000) {
            if (block1Enabled) {
                mem[ramBase + address] = (byte) value;
            }
            return value;
        }
        
        // Block 2 ($4000-$5FFF)
        if (address < 0x6000) {
            if (block2Enabled) {
                mem[ramBase + address] = (byte) value;
            }
            return value;
        }
        
        // Block 3 ($6000-$7FFF)
        if (address < 0x8000) {
            if (block3Enabled) {
                mem[ramBase + address] = (byte) value;
            }
            return value;
        }
        
        // RAM at $8000-$8FFF
        if (address < 0x9000) {
            mem[ramBase + address] = (byte) value;
            return value;
        }
        
        // I/O Area ($9000-$9FFF)
        if (address < 0xA000) {
            // Color RAM ($9400-$97FF)
            if (address >= 0x9400 && address < 0x9800) {
                mem[colorBase + (address - 0x9400)] = (byte) (value & 0x0F);
            }
            return value;
        }
        
        // Block 5 ($A000-$BFFF)
        if (address < 0xC000) {
            if (block5Enabled) {
                mem[ramBase + address] = (byte) value;
            }
            return value;
        }
        
        // ROM area writes go to RAM underneath
        mem[ramBase + address] = (byte) value;
        return value;
    }
    
    /**
     * Color RAM read.
     */
    public int readColorRAM(int address) {
        return mem[colorBase + (address & 0x3FF)] & 0x0F;
    }
    
    /**
     * Color RAM write.
     */
    public void writeColorRAM(int address, int value) {
        mem[colorBase + (address & 0x3FF)] = (byte) (value & 0x0F);
    }
    
    /**
     * Character ROM read (for VIC chip only).
     */
    public int readCharROM(int address) {
        return mem[charBase + (address & 0x0FFF)] & 0xFF;
    }
    
    /**
     * Direct RAM access (for VIC chip).
     */
    public int readRAM(int address) {
        return mem[ramBase + (address & 0xFFFF)] & 0xFF;
    }
    
    /**
     * Direct access to mem array (for VIC rendering).
     */
    public byte[] getMemArray() {
        return mem;
    }
    
    /**
     * Gets RAM base offset in mem array.
     */
    public int getRAMBase() {
        return ramBase;
    }
    
    /**
     * Gets Color RAM base offset.
     */
    public int getColorBase() {
        return colorBase;
    }
    
    /**
     * Gets Character ROM base offset.
     */
    public int getCharBase() {
        return charBase;
    }
    
    /**
     * Clear all RAM.
     */
    public void clearRAM() {
        for (int i = 0; i < 64 * KB; i++) {
            mem[ramBase + i] = 0;
        }
        for (int i = 0; i < 1 * KB; i++) {
            mem[colorBase + i] = 0;
        }
    }
    
    /**
     * BASIC start address.
     */
    public int getBasicStart() {
        if (block1Enabled) return 0x1201;
        if (block0Enabled) return 0x0401;
        return 0x1001;
    }
    
    /**
     * BASIC end address.
     */
    public int getBasicEnd() {
        if (block3Enabled) return 0x8000;
        if (block2Enabled) return 0x6000;
        if (block1Enabled) return 0x4000;
        if (block0Enabled) return 0x2000;
        return 0x1E00;
    }
    
    /**
     * Memory info for debugging.
     */
    public String getMemoryInfo() {
        StringBuilder sb = new StringBuilder();
        sb.append("VIC-20 Memory Configuration:\n");
        sb.append("  Expansion: ").append(expansionKB).append("KB\n");
        sb.append("  Total RAM: ").append(getTotalRAM()).append(" bytes\n");
        sb.append("  BASIC Start: $").append(String.format("%04X", getBasicStart())).append("\n");
        sb.append("  BASIC End: $").append(String.format("%04X", getBasicEnd())).append("\n");
        return sb.toString();
    }
    
    @Override
    public void reset() {
        // Clear color RAM on reset
        for (int i = 0; i < 1 * KB; i++) {
            mem[colorBase + i] = 0;
        }
    }
}