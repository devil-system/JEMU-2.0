/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for MSX.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx;

import jemu.core.device.memory.*;
import jemu.core.device.storage.floppy.WD2793;

/**
 * MSX1 Memory System
 *
 * <p>Simple 4-slot architecture (no secondary slots in MSX1): Slot 0: BIOS ROM (32KB at pages 0-1)
 * Slot 1: Cartridge slot (with mapper support) Slot 2: Disk ROM (16KB at page 1) or second
 * cartridge Slot 3: RAM (64KB)
 *
 * <p>The PPI port A8 controls which slot is mapped to each 16KB page.
 *
 * <p>FDC I/O is handled via BIOS-level patching (ED FE hooks), NOT via memory-mapped I/O at
 * 0x7FF8-0x7FFF. Direct FDC register access at 0x7FF8-0x7FFF is also supported for software that
 * bypasses the BIOS.
 */
public class MSXMemory extends DynamicMemory {

    protected static final int NUM_SLOTS = 4;
    protected static final int NUM_PAGES = 4;
    protected static final int PAGE_SIZE = 0x4000; // 16KB

    // Slot memory: flat 64KB per slot
    protected byte[][] slots = new byte[NUM_SLOTS][65536];
    protected boolean[][] slotPresent = new boolean[NUM_SLOTS][NUM_PAGES];
    protected boolean[][] slotWritable = new boolean[NUM_SLOTS][NUM_PAGES];

    // Current slot assignment per page
    protected int[] pageSlot = new int[NUM_PAGES];
    protected int slotSelect = 0;

    // Active memory pointers
    protected byte[][] activeMem = new byte[NUM_PAGES][];
    protected boolean[] activeWritable = new boolean[NUM_PAGES];

    // Cartridge mapper
    protected MSXCartridgeMapper cartridgeMapper = null;
    protected int cartridgeSlot = -1;

    // FDC (for direct register access fallback)
    protected WD2793 fdc = null;
    protected boolean diskROMActive = false;
    protected int fdcSide = 0;
    protected int fdcDrive = 0;
    protected boolean fdcMotor = false;

    protected boolean debug = false;

    public MSXMemory() {
        super("MSX Memory", 0x10000, 1);
        initializeSlots();
    }

    protected void initializeSlots() {
        for (int slot = 0; slot < NUM_SLOTS; slot++) {
            slots[slot] = new byte[65536];
            if (slot != 3) java.util.Arrays.fill(slots[slot], (byte) 0xFF);
            for (int page = 0; page < NUM_PAGES; page++) {
                slotPresent[slot][page] = false;
                slotWritable[slot][page] = false;
            }
        }
        // Slot 3 is always RAM (64KB)
        for (int page = 0; page < NUM_PAGES; page++) {
            slotPresent[3][page] = true;
            slotWritable[3][page] = true;
        }
    }

    @Override
    public void reset() {
        fdcSide = 0;
        fdcDrive = 0;
        fdcMotor = false;

        if (cartridgeMapper != null) {
            cartridgeMapper.reset();
        }

        // The 8255 primary-slot register powers up as zero. The BIOS then
        // discovers ROM extensions and RAM and establishes the runtime map.
        setSlotSelect(0x00);
    }

    // ========================================================================
    // ROM loading
    // ========================================================================

    public void setBIOS(byte[] data) {
        if (data == null || data.length == 0) return;
        int copyLen = Math.min(data.length, 32768);
        System.arraycopy(data, 0, slots[0], 0, copyLen);
        slotPresent[0][0] = true;
        slotPresent[0][1] = true;
        slotWritable[0][0] = false;
        slotWritable[0][1] = false;
        System.out.println("BIOS loaded: " + copyLen + " bytes into Slot 0, Pages 0-1");
        setSlotSelect(0x00);
    }

    public void setDiskROM(byte[] data) {
        if (data == null || data.length == 0) return;
        int copyLen = Math.min(data.length, 16384);
        System.arraycopy(data, 0, slots[2], 0x4000, copyLen);
        slotPresent[2][1] = true;
        slotWritable[2][1] = false;
        diskROMActive = true;
        System.out.println(
                "DISK.ROM loaded: " + copyLen + " bytes into Slot 2, Page 1 (0x4000-0x7FFF)");
    }

    /**
     * Patch a disk ROM address with ED FE C9. Called by MSX.patchDiskROM() for each BIOS routine
     * target.
     */
    public void patchDiskROMAddress(int addr) {
        if (addr < 0x4000 || addr > 0x7FFD) return;
        // Disk ROM is in slot 2 at 0x4000-0x7FFF
        slots[2][addr] = (byte) 0xED;
        slots[2][addr + 1] = (byte) 0xFE;
        slots[2][addr + 2] = (byte) 0xC9;
    }

    public void setFDC(WD2793 fdc) {
        this.fdc = fdc;
    }

    // ========================================================================
    // Cartridge loading
    // ========================================================================

    public void setCartridge(int slot, byte[] data) {
        if (slot < 1 || slot > 2 || data == null || data.length == 0) return;

        // Avoid overwriting disk ROM in slot 2
        if (slot == 2 && diskROMActive) {
            System.out.println("Warning: Slot 2 Page 1 contains Disk ROM, using Slot 1");
            slot = 1;
        }
        cartridgeSlot = slot;

        // Clear slot (except disk ROM page if in slot 2)
        for (int page = 0; page < NUM_PAGES; page++) {
            if (!(slot == 2 && page == 1 && diskROMActive)) {
                slotPresent[slot][page] = false;
                slotWritable[slot][page] = false;
            }
        }

        cartridgeMapper = new MSXCartridgeMapper();
        cartridgeMapper.setDebug(debug);
        cartridgeMapper.loadCartridge(data, this, slot);

        // Determine which pages the cartridge occupies
        int startPage = 1, numPages = 2;
        if (!cartridgeMapper.hasMapper()) {
            if (data.length > 32768) {
                startPage = 0;
                numPages = 4;
            } else if (data.length > 16384) {
                startPage = 1;
                numPages = 2;
            } else {
                startPage = 1;
                numPages = 1;
            }
        }

        for (int page = startPage; page < startPage + numPages && page < NUM_PAGES; page++) {
            if (!(slot == 2 && page == 1 && diskROMActive)) {
                slotPresent[slot][page] = true;
                slotWritable[slot][page] = cartridgeMapper.hasMapper();
            }
        }

        // Update slot select to include cartridge slot
        if (slot == 1) {
            int newSlot = slotSelect;
            newSlot = (newSlot & 0xF3) | 0x04; // page 1 = slot 1
            newSlot = (newSlot & 0xCF) | 0x10; // page 2 = slot 1
            setSlotSelect(newSlot);
        }

        updateActiveMemory();
    }

    public void setMapperType(MSXCartridgeMapper.MapperType type) {
        if (cartridgeMapper != null) cartridgeMapper.setMapperType(type);
    }

    public MSXCartridgeMapper getCartridgeMapper() {
        return cartridgeMapper;
    }

    // ========================================================================
    // Slot management
    // ========================================================================

    public void setSlotSelect(int value) {
        slotSelect = value & 0xFF;
        pageSlot[0] = value & 0x03;
        pageSlot[1] = (value >> 2) & 0x03;
        pageSlot[2] = (value >> 4) & 0x03;
        pageSlot[3] = (value >> 6) & 0x03;
        updateActiveMemory();
    }

    public int getSlotSelect() {
        return slotSelect;
    }

    protected void updateActiveMemory() {
        for (int page = 0; page < NUM_PAGES; page++) {
            int slot = pageSlot[page];
            activeMem[page] = slots[slot];
            activeWritable[page] = slotWritable[slot][page];
        }
    }

    // ========================================================================
    // Memory read/write
    // ========================================================================

    protected boolean isCartridgeReadAddress(int address) {
        if (cartridgeMapper == null || cartridgeSlot < 0) return false;
        if (address < 0x4000 || address >= 0xC000) return false;
        int page = (address >> 14) & 0x03;
        return pageSlot[page] == cartridgeSlot;
    }

    protected boolean isCartridgeWriteAddress(int address) {
        if (cartridgeMapper == null || !cartridgeMapper.hasMapper()) return false;
        if (address < 0x4000 || address >= 0xC000) return false;
        int page = (address >> 14) & 0x03;
        return pageSlot[page] == cartridgeSlot;
    }

    /**
     * Check if address is in disk ROM space AND the current slot mapping actually maps slot 2 to
     * that page. Direct FDC register access is only available when slot 2 is active in page 1.
     */
    protected boolean isFDCAddress(int address) {
        if (!diskROMActive || fdc == null) return false;
        int register = address & 0x3FFF;
        boolean controllerRegister =
                (register >= 0x3FF8 && register <= 0x3FFF)
                        || (register >= 0x3FB8 && register <= 0x3FBC);
        if (!controllerRegister) return false;
        // The controller decode also exists in the otherwise empty $BFFx
        // window. Some boot sectors deliberately access that mirror.
        int page = (address >> 14) & 0x03;
        return (page == 1 || page == 2) && pageSlot[page] == 2;
    }

    @Override
    public int readByte(int address) {
        address &= 0xFFFF;

        // Direct FDC register access (fallback for software bypassing BIOS)
        if (isFDCAddress(address)) {
            return readFDC(address);
        }

        // Cartridge with mapper
        if (isCartridgeReadAddress(address)) {
            if (cartridgeMapper != null && cartridgeMapper.hasMapper()) {
                return cartridgeMapper.read(address);
            }
        }

        int page = (address >> 14) & 0x03;
        return activeMem[page][address] & 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        // Direct FDC register access
        if (isFDCAddress(address)) {
            writeFDC(address, value);
            return value;
        }

        // Cartridge mapper writes (bank switching)
        if (isCartridgeWriteAddress(address)) {
            if (cartridgeMapper.handleWrite(address, value)) {
                return value;
            }
        }

        // Regular memory write
        int page = (address >> 14) & 0x03;
        if (activeWritable[page]) {
            activeMem[page][address] = (byte) value;
        }
        return value;
    }

    @Override
    public int readByte(int address, Object config) {
        return readByte(address);
    }

    // ========================================================================
    // Direct FDC register access (for software that bypasses BIOS)
    // Memory-mapped at 0x7FF8-0x7FFF in disk ROM slot space
    // ========================================================================

    protected int readFDC(int address) {
        if (fdc == null) return 0xFF;
        switch (address & 0x3FFF) {
            case 0x3FB8:
            case 0x3FF8:
                return fdc.readPort(0); // Status
            case 0x3FB9:
            case 0x3FF9:
                return fdc.readPort(1); // Track
            case 0x3FBA:
            case 0x3FFA:
                return fdc.readPort(2); // Sector
            case 0x3FBB:
            case 0x3FFB:
                return fdc.readPort(3); // Data
            case 0x3FBC:
                if (fdc.isDataRequestActive()) return 0x00; // FEED / DRQ
                return fdc.isBusy() ? 0x40 : 0x80; // BUSY / STOP
            case 0x3FFC:
                return fdcSide & 0x01;
            case 0x3FFD:
                return (fdcMotor ? 0x80 : 0) | 0x44 | (fdcDrive & 0x01);
            case 0x3FFE:
                return 0xFF;
            case 0x3FFF:
                return getFDCHandshakeStatus();
            default:
                return 0xFF;
        }
    }

    protected void writeFDC(int address, int value) {
        if (fdc == null) return;
        switch (address & 0x3FFF) {
            case 0x3FB8:
            case 0x3FF8:
                fdc.writePort(0, value);
                break; // Command
            case 0x3FB9:
            case 0x3FF9:
                fdc.writePort(1, value);
                break; // Track
            case 0x3FBA:
            case 0x3FFA:
                fdc.writePort(2, value);
                break; // Sector
            case 0x3FBB:
            case 0x3FFB:
                fdc.writePort(3, value);
                break; // Data
            case 0x3FBC: // National/Panasonic combined control
                fdcSide = (value >> 2) & 0x01;
                int selected = (value & 0x03) - 1;
                fdcDrive = selected & 0x01;
                fdcMotor = selected >= 0 && selected < 2 && (value & 0x08) != 0;
                updateFDCControl();
                break;
            case 0x3FFC: // Side select
                fdcSide = value & 0x01;
                updateFDCControl();
                break;
            case 0x3FFD: // Drive select
                fdcDrive = value & 0x01;
                fdcMotor = (value & 0x80) != 0;
                updateFDCControl();
                break;
            case 0x3FFE:
                break;
            case 0x3FFF:
                break;
        }
    }

    protected void updateFDCControl() {
        int control = fdcDrive | (fdcSide == 0 ? 0x04 : 0) | (fdcMotor ? 0x08 : 0);
        fdc.setDriveControl(control);
    }

    protected int getFDCHandshakeStatus() {
        if (fdc.isDataRequestActive()) return 0x40; // FEED / DRQ
        if (fdc.isBusy()) return 0xC0;
        return 0x80; // STOP / command complete
    }

    // ========================================================================
    // Accessors
    // ========================================================================

    public byte[] getRAM() {
        return slots[3];
    }

    public byte[] getSlotMemory(int slot) {
        return slots[slot & 0x03];
    }

    public String getSlotInfo() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("Slot select: 0x%02X (", slotSelect));
        for (int i = 7; i >= 0; i--) {
            sb.append((slotSelect >> i) & 1);
            if (i == 6 || i == 4 || i == 2) sb.append(' ');
        }
        sb.append(")\n");

        for (int page = 0; page < NUM_PAGES; page++) {
            int slot = pageSlot[page];
            sb.append(
                    String.format(
                            "Page %d (0x%04X-0x%04X): Slot %d",
                            page, page * PAGE_SIZE, (page + 1) * PAGE_SIZE - 1, slot));
            if (slotPresent[slot][page]) {
                sb.append(slotWritable[slot][page] ? " [RAM/Mapper]" : " [ROM]");
            } else {
                sb.append(" [empty]");
            }
            // Show first few bytes
            int addr = page * PAGE_SIZE;
            sb.append(
                    String.format(
                            " [%02X %02X %02X %02X]",
                            slots[slot][addr] & 0xFF,
                            slots[slot][addr + 1] & 0xFF,
                            slots[slot][addr + 2] & 0xFF,
                            slots[slot][addr + 3] & 0xFF));
            sb.append("\n");
        }

        if (diskROMActive) {
            sb.append(
                    "Disk ROM: Slot 2 Page 1 (BIOS-patched, direct FDC at 0x7FF8 when slot 2 active)\n");
        }

        if (cartridgeMapper != null && cartridgeMapper.hasMapper()) {
            sb.append("Cartridge Mapper: ").append(cartridgeMapper.getMapperType()).append("\n");
            sb.append(cartridgeMapper.getInfo());
        }

        return sb.toString();
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
        if (cartridgeMapper != null) cartridgeMapper.setDebug(debug);
    }
}
