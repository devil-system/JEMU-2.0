/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      CPC Plus / GX4000 Memory Management Komplett eigenständige Implementierung ohne
 *               Vererbung von CPCMemory.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import jemu.core.device.memory.DynamicMemory;

/**
 * CPC Plus / GX4000 Memory Management
 *
 * <p>Komplett eigenständige Implementierung ohne Vererbung von CPCMemory.
 *
 * <p>Speicher-Layout: - RAM: 64K-512K in 64K Blöcken - Cartridge: bis zu 512K in 16K Bänken - ASIC
 * RAM: 16K (gemappt auf #4000-#7FFF wenn aktiviert) - Optional: Lower ROM, Upper ROMs (für
 * Disk-System)
 *
 * <p>Cartridge Standard-Mapping: - Bank 0 ? Lower ROM (OS) - Bank 1 ? Upper ROM 0 (BASIC) - Bank 3
 * ? Upper ROM 7 (AMSDOS) - Bank 2+ ? Spiel-Code (via RMR2 umschaltbar)
 */
public class CPCPlusMemory extends DynamicMemory {

    // ========================================================================
    // KONSTANTEN
    // ========================================================================

    protected static final int KB = 1024;
    protected static final int BANK_SIZE = 16 * KB;

    // RAM-Typen
    public static final int TYPE_64K = 0x00;
    public static final int TYPE_128K = 0x01;
    public static final int TYPE_256K = 0x0F;
    public static final int TYPE_512K = 0xFF;
    public static final long TYPE_4M = -1L;

    // Speicher-Bank Indizes
    protected static final int BASE_RAM = 0; // 64K Basis-RAM
    protected static final int BASE_RAM_EXT = 1; // Bis zu 7 weitere 64K Bänke
    protected static final int BASE_LOWROM = 65; // 16K Lower ROM (optional)
    protected static final int BASE_UPROM = 66; // 16x 16K Upper ROMs
    protected static final int BASE_CART = 82; // 32x 16K Cartridge Bänke
    protected static final int BASE_ASIC = 114; // 16K ASIC RAM
    protected static final int BASE_MULTIFACE = 115; // 16K Multiface
    protected static final int TOTAL_BANKS = 116;

    // ========================================================================
    // SPEICHER-MAPPING
    // ========================================================================

    // Read/Write Maps (8x 8K Blöcke für 64K Adressraum)
    protected int[] readMap = new int[8];
    protected int[] writeMap = new int[8];

    // RAM Bank Adressen (4x 16K = 64K)
    protected int[] ramBank = new int[4];

    // Cartridge Bank Adressen
    protected int[] cartBank = new int[32];

    // Upper ROM Adressen
    protected int[] upperROMAddr = new int[16];

    // ========================================================================
    // ZUSTANDSVARIABLEN
    // ========================================================================

    // RAM Konfiguration
    protected long ramType;
    protected int ramSegment;
    protected CPCDos cpcDos;

    public void setCPCDos(CPCDos dos) {
        cpcDos = dos;
    }

    public int readMappedRAM(int address) {
        address &= 65535;
        if (asicRAMEnabled && address >= 0x4000 && address < 0x8000 && asic != null)
            return asic.readASICRegister(address);
        return mem[writeMap[address >> 13] + (address & 0x1fff)] & 255;
    }

    protected M4Board m4;

    public void setM4(M4Board board) {
        m4 = board;
    }

    public int getRAMSegment() {
        return ramSegment;
    }
    /** Read base RAM without ROM/ASIC overlays, for host BASIC tools. */
    public int readBaseRAM(int address) {
        return mem[baseAddr[BASE_RAM] + (address & 65535)] & 255;
    }

    public int getRAMSizeKB() {
        return Long.bitCount(ramType) * 64 + 64;
    }
    /** Host transfer to physical RAM, unaffected by ROM, ASIC or expansion mappings. */
    public void writePhysicalRAM(int page64K, int offset, byte[] data) {
        if (page64K < 0
                || page64K > 64
                || offset < 0
                || offset > 65536 - data.length
                || baseAddr[BASE_RAM + page64K] < 0)
            throw new IllegalArgumentException("Invalid or absent physical RAM page");
        System.arraycopy(data, 0, mem, baseAddr[BASE_RAM + page64K] + offset, data.length);
    }

    byte[][] snapshotRAM() {
        byte[][] pages = new byte[65][];
        for (int i = 0; i < pages.length; i++)
            if (baseAddr[i] >= 0) {
                pages[i] = new byte[65536];
                System.arraycopy(mem, baseAddr[i], pages[i], 0, 65536);
            }
        return pages;
    }

    void restoreSnapshotRAM(byte[][] pages) {
        long mask = 0;
        for (int i = 1; i < pages.length; i++) if (pages[i] != null) mask |= 1L << (i - 1);
        setRAMType(mask);
        for (int i = 0; i < pages.length; i++)
            if (pages[i] != null) System.arraycopy(pages[i], 0, mem, baseAddr[i], 65536);
        remap();
    }

    protected int ramBankSelect = 0; // 0x00-0x3F (OUT 0x7Fxx mit Bit 7,6 = 11)

    // ROM Enable
    protected boolean lowerROMEnabled = true;
    protected boolean upperROMEnabled = true;
    protected int selectedUpperROM = 0;

    // Cartridge
    protected byte[] cartridgeData;
    protected int cartridgeSize;
    protected int cartridgeBankCount;
    protected boolean cartridgePresent = false;

    // Lower ROM Mapping
    protected int lowerROMBank = 0; // Cartridge Bank für Lower ROM (0-7)
    protected int lowerROMMode = 0; // 0x00=#0000, 0x08=#4000, 0x10=#8000
    protected int lowerROMBase = -1; // Aktuelle Basisadresse

    // Upper ROM Mapping
    protected int upperROMBase = -1; // Aktuelle Basisadresse

    // ASIC
    protected boolean asicUnlocked = false;
    protected boolean asicRAMEnabled = false;
    protected int asicRAMBase = -1;
    protected CPCPlusASIC asic;

    // Screen Mode (für Referenz)
    protected int screenMode = 1;

    // ========================================================================
    // KONSTRUKTOR
    // ========================================================================

    public CPCPlusMemory() {
        super("CPC Plus Memory", 0x10000, TOTAL_BANKS);

        // Standard 128K RAM
        setRAMType(TYPE_128K);

        // ASIC RAM allokieren
        asicRAMBase = getMem(BASE_ASIC, BANK_SIZE);

        // Arrays initialisieren
        for (int i = 0; i < 32; i++) {
            cartBank[i] = -1;
        }
        for (int i = 0; i < 16; i++) {
            upperROMAddr[i] = -1;
        }

        reset();
    }

    public void setASIC(CPCPlusASIC asic) {
        this.asic = asic;
        refreshASICMemoryReference();
    }

    /** DynamicMemory replaces its backing array whenever a bank is added or removed. */
    protected void refreshASICMemoryReference() {
        if (asic != null) {
            asic.setMemory(this);
        }
    }

    // ========================================================================
    // RESET
    // ========================================================================

    @Override
    public void reset() {
        // RAM Banking zurücksetzen
        ramSegment = 0;
        ramBankSelect = 0;
        remapRAM();

        // ROM Enable
        lowerROMEnabled = true;
        // The Plus/GX4000 powers up with only the lower cartridge page
        // enabled. Firmware explicitly enables the upper page when required.
        upperROMEnabled = false;
        selectedUpperROM = 0;

        // Lower ROM Mapping
        lowerROMBank = 0;
        lowerROMMode = 0x00;

        // ASIC State
        asicRAMEnabled = false;
        // The owning ASIC resets and re-locks the window immediately after us.

        // ASIC RAM löschen
        if (asicRAMBase != -1) {
            java.util.Arrays.fill(mem, asicRAMBase, asicRAMBase + BANK_SIZE, (byte) 0);
        }

        // Wenn Cartridge vorhanden, Mapping aktivieren
        if (cartridgePresent) {
            setupCartridgeMapping();
        }

        remap();
    }

    // ========================================================================
    // RAM KONFIGURATION
    // ========================================================================

    public void setRAMType(int type) {
        setRAMType((long) type);
    }

    public void setRAMType(long type) {
        ramType = type;

        // Basis 64K immer vorhanden
        getMem(BASE_RAM, 64 * KB);

        // Erweiterte RAM-Bänke
        long extMask = type;
        for (int i = 0; i < 64; i++) {
            if ((extMask & 0x01) != 0) {
                getMem(BASE_RAM_EXT + i, 64 * KB);
            } else {
                freeMem(BASE_RAM_EXT + i, 64 * KB);
            }
            extMask >>= 1;
        }

        asicRAMBase = baseAddr[BASE_ASIC];
        if (cartridgePresent)
            for (int i = 0; i < 32; i++)
                cartBank[i] = baseAddr[BASE_CART] + (i % cartridgeBankCount) * BANK_SIZE;
        for (int i = 0; i < 16; i++) upperROMAddr[i] = baseAddr[BASE_UPROM + i];
        if (cartridgePresent) {
            lowerROMBase = cartBank[lowerROMBank];
        } else {
            lowerROMBase = baseAddr[BASE_LOWROM];
        }
        int selected = selectedUpperROM;
        selectedUpperROM = -1;
        setUpperROM(selected);
        refreshASICMemoryReference();
        remapRAM();
        remap();
    }

    public int getRAMType() {
        return (int) ramType;
    }

    /** RAM Banking (OUT 0x7Fxx mit Bits 7,6 = 11) */
    public void setRAMBank(int value) {
        setRAMBank(value, 0x7f00);
    }

    public void setRAMBank(int value, int port) {
        int high = (port >>> 8) & 255;
        int segment =
                high >= 0x78 && high <= 0x7f ? (0x7f - high) & CPCMemory.segmentMask(ramType) : 0;
        if (ramSegment != segment) {
            ramSegment = segment;
            ramBankSelect = -1;
        }
        value &= 0x3F;
        if (ramBankSelect != value) {
            ramBankSelect = value;
            remapRAM();
            remap();
        }
    }

    public int getRAMBank() {
        return ramBankSelect | 0xC0;
    }

    /**
     * Read the unpaged base-64K RAM bus used by the Gate Array and ASIC DMA. CPU ROM, cartridge,
     * ASIC-window and expansion mappings are ignored.
     */
    public int readBaseByte(int address) {
        int base = baseAddr[BASE_RAM];
        return base == -1 ? 0xff : mem[base + (address & 0xffff)] & 0xff;
    }

    /** Test/debug counterpart to {@link #readBaseByte(int)}. */
    public void writeBaseByte(int address, int value) {
        int base = baseAddr[BASE_RAM];
        if (base != -1) {
            mem[base + (address & 0xffff)] = (byte) value;
        }
    }

    /** RAM Mapping berechnen (CPC Standard) */
    protected void remapRAM() {
        int baseRAM = baseAddr[BASE_RAM];

        // Erweiterte Bank bestimmen
        int extBankNum = ramSegment * 8 + ((ramBankSelect >> 3) & 0x07);
        int extBank = baseAddr[BASE_RAM_EXT + extBankNum];
        if (extBank == -1) {
            // An absent expansion page electrically falls back to C0. Merely
            // substituting base RAM while retaining config 1..7 mirrors base
            // blocks and corrupts work RAM during X-MEM detection.
            extBank = baseRAM;
            ramBankSelect = 0;
        }

        int config = ramBankSelect & 0x07;

        // Standard: Alle 4 Bänke aus Basis-RAM
        ramBank[0] = baseRAM;
        ramBank[1] = baseRAM + 0x4000;
        ramBank[2] = baseRAM + 0x8000;
        ramBank[3] = baseRAM + 0xC000;

        switch (config) {
            case 0: // C0: Standard
                break;

            case 1: // C1: Bank 3 aus erweitertem RAM
                ramBank[3] = extBank + 0xC000;
                break;

            case 2: // C2: Alle 4 Bänke aus erweitertem RAM
                ramBank[0] = extBank;
                ramBank[1] = extBank + 0x4000;
                ramBank[2] = extBank + 0x8000;
                ramBank[3] = extBank + 0xC000;
                break;

            case 3: // C3: Bank 3 erweitert, Bank 1 aus Basis Bank 3
                ramBank[3] = extBank + 0xC000;
                ramBank[1] = baseRAM + 0xC000;
                break;

            case 4: // C4: Bank 1 = erweitert Bank 0
            case 5: // C5: Bank 1 = erweitert Bank 1
            case 6: // C6: Bank 1 = erweitert Bank 2
            case 7: // C7: Bank 1 = erweitert Bank 3
                ramBank[1] = extBank + (config - 4) * 0x4000;
                break;
        }
    }

    // ========================================================================
    // ROM ENABLE/DISABLE
    // ========================================================================

    public void setLowerEnabled(boolean enabled) {
        if (lowerROMEnabled != enabled) {
            lowerROMEnabled = enabled;
            remap();
        }
    }

    public void setUpperEnabled(boolean enabled) {
        if (upperROMEnabled != enabled) {
            upperROMEnabled = enabled;
            remap();
        }
    }

    public boolean isLowerEnabled() {
        return lowerROMEnabled;
    }

    public boolean isUpperEnabled() {
        return upperROMEnabled;
    }

    // ========================================================================
    // UPPER ROM SELECTION
    // ========================================================================

    /**
     * Upper ROM Auswahl (OUT 0xDFxx)
     *
     * <p>0x00-0x0F: Standard ROMs (BASIC=0, AMSDOS=7) 0x80-0x9F: Direkte Cartridge-Bank Auswahl
     * (Plus-spezifisch)
     */
    @Override
    public void writePort(int port, int value) {
        setUpperROM(value);
    }

    public void setUpperROM(int value) {
        value &= 0xFF;

        if (selectedUpperROM == value) return;
        selectedUpperROM = value;

        if (upperROMAddr[value & 15] >= 0 && value < 16) {
            upperROMBase = upperROMAddr[value];
        } else if (cartridgePresent) {
            // Plus secondary-ROM decoding: ordinary ROM values select system
            // cartridge page 1 (ROM 7 selects page 3); 80..FF directly select
            // one of the 32 cartridge pages. Bits 3..6 of values such as 17
            // must not accidentally turn them into classic ROM slot 7.
            int bank = value > 0x7f ? value & 0x1f : value == 7 ? 3 : 1;
            upperROMBase = cartBank[bank];
        } else {
            // Standard ROM-Slot
            int slot = value & 0x0F;
            upperROMBase = upperROMAddr[slot];
        }

        remap();
    }

    public int getUpperROM() {
        return selectedUpperROM;
    }

    // ========================================================================
    // CARTRIDGE
    // ========================================================================

    public void setCartridge(byte[] data) {
        if (data == null || data.length == 0) {
            clearCartridge();
            return;
        }

        // CPR Format parsen
        byte[] romData;
        if (isCPRFormat(data)) {
            romData = parseCPR(data);
            if (romData == null) {
                System.err.println("CPR parsing failed");
                clearCartridge();
                return;
            }
        } else {
            romData = data;
        }

        cartridgeData = romData;
        cartridgeSize = romData.length;
        cartridgeBankCount = (cartridgeSize + BANK_SIZE - 1) / BANK_SIZE;

        if (cartridgeBankCount == 0) {
            clearCartridge();
            return;
        }

        System.out.println(
                "Cartridge loaded: " + cartridgeSize + " bytes, " + cartridgeBankCount + " banks");

        // Speicher allokieren
        int cartBase = getMem(BASE_CART, 512 * KB);
        refreshASICMemoryReference();

        // Mit 0xFF füllen
        java.util.Arrays.fill(mem, cartBase, cartBase + 512 * KB, (byte) 0xFF);

        // Daten kopieren
        System.arraycopy(romData, 0, mem, cartBase, Math.min(cartridgeSize, 512 * KB));

        // Bank-Adressen setzen (mit Spiegelung für kleine Cartridges)
        for (int i = 0; i < 32; i++) {
            int effectiveBank = i % cartridgeBankCount;
            cartBank[i] = cartBase + (effectiveBank * BANK_SIZE);
        }

        cartridgePresent = true;

        // Mapping einrichten
        setupCartridgeMapping();

        // Memory neu mappen
        remap();

        // Debug-Ausgabe
        debugFirstBytes();
    }

    protected void clearCartridge() {
        cartridgeData = null;
        cartridgeSize = 0;
        cartridgeBankCount = 0;
        cartridgePresent = false;

        for (int i = 0; i < 32; i++) {
            cartBank[i] = -1;
        }

        lowerROMBase = baseAddr[BASE_LOWROM];
        upperROMBase = upperROMAddr[0];

        freeMem(BASE_CART, 512 * KB);
        refreshASICMemoryReference();
        remap();
    }

    /**
     * Cartridge Standard-Mapping einrichten: - Bank 0 ? Lower ROM (OS) - Bank 1 ? Upper ROM 0
     * (BASIC) - Bank 3 ? Upper ROM 7 (AMSDOS)
     */
    protected void setupCartridgeMapping() {
        if (!cartridgePresent) return;

        System.out.println("Setting up cartridge mapping...");

        // Lower ROM = Bank 0
        lowerROMBank = 0;
        lowerROMMode = 0x00;
        lowerROMBase = cartBank[0];

        // Upper ROM 0 (BASIC) = Bank 1
        if (cartridgeBankCount > 1) {
            upperROMAddr[0] = cartBank[1];
        } else {
            upperROMAddr[0] = cartBank[0];
        }

        // Upper ROM 7 (AMSDOS) = Bank 3
        if (cartridgeBankCount > 3) {
            upperROMAddr[7] = cartBank[3];
        } else {
            upperROMAddr[7] = upperROMAddr[0];
        }

        // Andere Upper ROMs auf ROM 0 fallen lassen
        for (int i = 1; i < 16; i++) {
            if (i != 7 && upperROMAddr[i] == -1) {
                upperROMAddr[i] = upperROMAddr[0];
            }
        }

        // Aktuellen Upper ROM Base setzen
        if ((selectedUpperROM & 0x80) != 0) {
            upperROMBase = cartBank[selectedUpperROM & 0x1F];
        } else {
            upperROMBase = upperROMAddr[selectedUpperROM & 0x0F];
        }

        System.out.println(
                "  Lower ROM: Bank " + lowerROMBank + " at 0x" + Integer.toHexString(lowerROMBase));
        System.out.println("  Upper ROM 0: at 0x" + Integer.toHexString(upperROMAddr[0]));
        System.out.println("  Upper ROM 7: at 0x" + Integer.toHexString(upperROMAddr[7]));
    }

    public boolean hasCartridge() {
        return cartridgePresent && cartridgeBankCount > 0;
    }

    public void activateCartridge() {
        if (hasCartridge()) {
            lowerROMEnabled = true;
            upperROMEnabled = true;
            setupCartridgeMapping();
            remap();
        }
    }

    // ========================================================================
    // SECONDARY ROM MAPPING (RMR2) - Plus-spezifisch
    // ========================================================================

    /**
     * Secondary ROM Mapping (OUT 0x7Fxx mit Bits 7-5 = 101)
     *
     * <p>Bits 0-2: Cartridge-Bank für Lower ROM Bits 3-4: Mapping-Modus 00 (0x00) = ROM bei #0000
     * 01 (0x08) = ROM bei #4000 10 (0x10) = ROM bei #8000 11 (0x18) = ASIC RAM bei #4000, ROM bei
     * #0000
     */
    public void mapSecondaryROM(int value) {
        if (!asicUnlocked) return;

        int bank = value & 0x07;
        int mode = value & 0x18;

        //        System.out.println("RMR2: " + String.format("%02X", value) +
        //                           " bank=" + bank + " mode=" + String.format("%02X", mode));

        // Bank für Lower ROM
        lowerROMBank = bank;

        // Modus
        if (mode == 0x18) {
            // ASIC RAM bei #4000
            asicRAMEnabled = true;
            lowerROMMode = 0x00; // ROM bei #0000
        } else {
            asicRAMEnabled = false;
            lowerROMMode = mode;
        }

        // Lower ROM Base aktualisieren
        if (cartridgePresent) {
            lowerROMBase = cartBank[bank];
        }

        remap();
    }

    // ========================================================================
    // ASIC STATE
    // ========================================================================

    public void setASICUnlocked(boolean unlocked) {
        asicUnlocked = unlocked;
        // Locking prevents further RMR2 commands; it does not electrically
        // remove an ASIC page which was already mapped at #4000-#7FFF.
    }

    public boolean isASICUnlocked() {
        return asicUnlocked;
    }

    public boolean isASICRAMEnabled() {
        return asicRAMEnabled;
    }

    // ========================================================================
    // MEMORY MAPPING
    // ========================================================================

    /** Komplettes Memory-Mapping durchführen */
    protected void remap() {
        // === REGION #0000-#3FFF ===
        int region0Read, region0Write;
        int region1Read, region1Write;

        region0Write = ramBank[0];
        region1Write = ramBank[0] + 0x2000;

        if (lowerROMEnabled && lowerROMBase != -1 && lowerROMMode == 0x00) {
            region0Read = lowerROMBase;
            region1Read = lowerROMBase + 0x2000;
        } else {
            region0Read = ramBank[0];
            region1Read = ramBank[0] + 0x2000;
        }

        readMap[0] = region0Read;
        readMap[1] = region1Read;
        writeMap[0] = region0Write;
        writeMap[1] = region1Write;

        // === REGION #4000-#7FFF ===
        int region2Read, region2Write;
        int region3Read, region3Write;

        if (asicRAMEnabled && asicRAMBase != -1) {
            // ASIC RAM
            region2Read = asicRAMBase;
            region3Read = asicRAMBase + 0x2000;
            region2Write = asicRAMBase;
            region3Write = asicRAMBase + 0x2000;
        } else if (lowerROMEnabled && lowerROMBase != -1 && lowerROMMode == 0x08) {
            // ROM bei #4000
            region2Read = lowerROMBase;
            region3Read = lowerROMBase + 0x2000;
            region2Write = ramBank[1];
            region3Write = ramBank[1] + 0x2000;
        } else {
            // Normal RAM
            region2Read = ramBank[1];
            region3Read = ramBank[1] + 0x2000;
            region2Write = ramBank[1];
            region3Write = ramBank[1] + 0x2000;
        }

        readMap[2] = region2Read;
        readMap[3] = region3Read;
        writeMap[2] = region2Write;
        writeMap[3] = region3Write;

        // === REGION #8000-#BFFF ===
        int region4Read, region4Write;
        int region5Read, region5Write;

        if (lowerROMEnabled && lowerROMBase != -1 && lowerROMMode == 0x10) {
            // ROM bei #8000
            region4Read = lowerROMBase;
            region5Read = lowerROMBase + 0x2000;
            region4Write = ramBank[2];
            region5Write = ramBank[2] + 0x2000;
        } else {
            // Normal RAM
            region4Read = ramBank[2];
            region5Read = ramBank[2] + 0x2000;
            region4Write = ramBank[2];
            region5Write = ramBank[2] + 0x2000;
        }

        readMap[4] = region4Read;
        readMap[5] = region5Read;
        writeMap[4] = region4Write;
        writeMap[5] = region5Write;

        // === REGION #C000-#FFFF ===
        int region6Read, region6Write;
        int region7Read, region7Write;

        region6Write = ramBank[3];
        region7Write = ramBank[3] + 0x2000;

        if (upperROMEnabled && upperROMBase != -1) {
            region6Read = upperROMBase;
            region7Read = upperROMBase + 0x2000;
        } else {
            region6Read = ramBank[3];
            region7Read = ramBank[3] + 0x2000;
        }

        readMap[6] = region6Read;
        readMap[7] = region7Read;
        writeMap[6] = region6Write;
        writeMap[7] = region7Write;
    }

    // ========================================================================
    // MEMORY ACCESS
    // ========================================================================

    @Override
    public int readByte(int address) {
        address &= 0xFFFF;

        // ASIC Register Zugriff (#4000-#7FFF wenn ASIC RAM aktiv)
        if (asicRAMEnabled && address >= 0x4000 && address < 0x8000) {
            if (asic != null) {
                return asic.readASICRegister(address);
            }
        }

        if (cpcDos != null && upperROMEnabled && address >= 0xc800) {
            int value = cpcDos.readMemory(address, selectedUpperROM);
            if (value >= 0) return value;
        }
        if (m4 != null && upperROMEnabled && address >= 0xc000) {
            int result = m4.readMemory(address, selectedUpperROM);
            if (result >= 0) return result;
        }
        int bank = address >> 13;
        int offset = address & 0x1FFF;
        return mem[readMap[bank] + offset] & 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        // ASIC Register Zugriff (#4000-#7FFF wenn ASIC RAM aktiv)
        if (asicRAMEnabled && address >= 0x4000 && address < 0x8000) {
            if (asic != null) {
                asic.writeASICRegister(address, value);
            }
            return value;
        }

        int bank = address >> 13;
        int offset = address & 0x1FFF;
        mem[writeMap[bank] + offset] = (byte) value;
        return value;
    }

    @Override
    public int readByte(int address, Object config) {
        return readByte(address);
    }

    // ========================================================================
    // EXTERNAL ROM LOADING (für Disk-System etc.)
    // ========================================================================

    public void setLowerROM(byte[] data) {
        if (data == null || data.length == 0) {
            freeMem(BASE_LOWROM, BANK_SIZE);
            refreshASICMemoryReference();
            if (!cartridgePresent) {
                lowerROMBase = -1;
                remap();
            }
            return;
        }

        int base = getMem(BASE_LOWROM, BANK_SIZE);
        refreshASICMemoryReference();
        System.arraycopy(data, 0, mem, base, Math.min(data.length, BANK_SIZE));

        // Nur verwenden wenn kein Cartridge
        if (!cartridgePresent) {
            lowerROMBase = base;
            remap();
        }
    }

    public void setUpperROM(int slot, byte[] data) {
        slot &= 0x0F;

        if (data == null || data.length == 0) {
            freeMem(BASE_UPROM + slot, BANK_SIZE);
            refreshASICMemoryReference();
            upperROMAddr[slot] = -1;
            if (!cartridgePresent
                    && (selectedUpperROM & 0x0f) == slot
                    && (selectedUpperROM & 0x80) == 0) {
                upperROMBase = -1;
                remap();
            }
            return;
        }

        int base = getMem(BASE_UPROM + slot, BANK_SIZE);
        refreshASICMemoryReference();
        System.arraycopy(data, 0, mem, base, Math.min(data.length, BANK_SIZE));
        upperROMAddr[slot] = base;

        // Aktuellen Upper ROM aktualisieren falls nötig
        if ((selectedUpperROM & 0x0F) == slot && (selectedUpperROM & 0x80) == 0) {
            upperROMBase = base;
            remap();
        }
    }

    // ========================================================================
    // CPR FORMAT PARSING
    // ========================================================================

    protected boolean isCPRFormat(byte[] data) {
        return data.length >= 12
                && data[0] == 'R'
                && data[1] == 'I'
                && data[2] == 'F'
                && data[3] == 'F'
                && data[8] == 'A'
                && data[9] == 'M'
                && data[10] == 'S'
                && data[11] == '!';
    }

    protected byte[] parseCPR(byte[] data) {
        byte[][] banks = new byte[32][];
        int maxBank = -1;

        int pos = 12; // Nach "RIFF" + size + "AMS!"

        while (pos + 8 <= data.length) {
            // Chunk-ID lesen
            char c1 = (char) (data[pos] & 0xFF);
            char c2 = (char) (data[pos + 1] & 0xFF);
            char c3 = (char) (data[pos + 2] & 0xFF);
            char c4 = (char) (data[pos + 3] & 0xFF);
            pos += 4;

            // Chunk-Größe (Little Endian)
            int chunkSize =
                    (data[pos] & 0xFF)
                            | ((data[pos + 1] & 0xFF) << 8)
                            | ((data[pos + 2] & 0xFF) << 16)
                            | ((data[pos + 3] & 0xFF) << 24);
            pos += 4;

            // "cbXX" = Cartridge Block
            if (c1 == 'c' && c2 == 'b') {
                int bankNum = parseBankNumber("" + c3 + c4);

                if (bankNum >= 0 && bankNum < 32) {
                    banks[bankNum] = new byte[BANK_SIZE];
                    java.util.Arrays.fill(banks[bankNum], (byte) 0xFF);

                    int copyLen = Math.min(chunkSize, BANK_SIZE);
                    if (pos + copyLen <= data.length) {
                        System.arraycopy(data, pos, banks[bankNum], 0, copyLen);
                        System.out.println("  Bank " + bankNum + ": " + copyLen + " bytes");

                        if (bankNum > maxBank) {
                            maxBank = bankNum;
                        }
                    }
                }
            }

            // Nächster Chunk
            pos += chunkSize;
            if ((chunkSize & 1) != 0 && pos < data.length) {
                pos++; // Padding-Byte
            }
        }

        if (maxBank < 0) {
            return null;
        }

        // Flaches Array erstellen
        int totalSize = (maxBank + 1) * BANK_SIZE;
        byte[] result = new byte[totalSize];
        java.util.Arrays.fill(result, (byte) 0xFF);

        for (int i = 0; i <= maxBank; i++) {
            if (banks[i] != null) {
                System.arraycopy(banks[i], 0, result, i * BANK_SIZE, BANK_SIZE);
            }
        }

        return result;
    }

    protected int parseBankNumber(String str) {
        try {
            return Integer.parseInt(str.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ========================================================================
    // DEBUG
    // ========================================================================

    protected void debugFirstBytes() {
        if (lowerROMBase != -1) {
            System.out.print("Lower ROM first 16 bytes: ");
            for (int i = 0; i < 16; i++) {
                System.out.print(String.format("%02X ", mem[lowerROMBase + i] & 0xFF));
            }
            System.out.println();
        }

        if (upperROMAddr[0] != -1) {
            System.out.print("Upper ROM 0 first 16 bytes: ");
            for (int i = 0; i < 16; i++) {
                System.out.print(String.format("%02X ", mem[upperROMAddr[0] + i] & 0xFF));
            }
            System.out.println();
        }
    }

    public void debugMemoryState() {
        System.out.println("\n=== CPCPlusMemory State ===");
        System.out.println(
                "Cartridge: " + (cartridgePresent ? cartridgeBankCount + " banks" : "none"));
        System.out.println(
                "ASIC: "
                        + (asicUnlocked ? "unlocked" : "locked")
                        + ", RAM: "
                        + (asicRAMEnabled ? "enabled" : "disabled"));
        System.out.println(
                "Lower ROM: "
                        + (lowerROMEnabled ? "enabled" : "disabled")
                        + ", mode="
                        + String.format("%02X", lowerROMMode)
                        + ", bank="
                        + lowerROMBank);
        System.out.println(
                "Upper ROM: "
                        + (upperROMEnabled ? "enabled" : "disabled")
                        + ", selected="
                        + selectedUpperROM);
        System.out.println("RAM bank: " + String.format("%02X", ramBankSelect | 0xC0));

        System.out.println("\nMemory Map:");
        String[] regions = {"#0000", "#2000", "#4000", "#6000", "#8000", "#A000", "#C000", "#E000"};
        for (int i = 0; i < 8; i++) {
            System.out.println(
                    "  "
                            + regions[i]
                            + ": read="
                            + String.format("%05X", readMap[i])
                            + " write="
                            + String.format("%05X", writeMap[i]));
        }

        System.out.println("\nCart Banks:");
        for (int i = 0; i < Math.min(8, cartridgeBankCount); i++) {
            System.out.println("  [" + i + "] = " + String.format("%05X", cartBank[i]));
        }
    }

    // ========================================================================
    // COMPATIBILITY METHODS
    // ========================================================================

    public byte[] getASICRAMPage() {
        if (asicRAMBase == -1) return null;
        byte[] page = new byte[BANK_SIZE];
        System.arraycopy(mem, asicRAMBase, page, 0, BANK_SIZE);
        return page;
    }

    public int getCartridgeBanks() {
        return cartridgeBankCount;
    }

    public byte[] getCartridgeData() {
        return cartridgeData;
    }
}
