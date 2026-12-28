/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Mattel Aquarius.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.aquarius;

import jemu.core.device.memory.Memory;

/**
 * Memory map for the Mattel Aquarius: 0x0000-0x1FFF : 8K BASIC/System ROM 0x2000-0x2FFF : 4K
 * unused/expansion ROM area (mirrors RAM writes? - open) 0x3000-0x33FF : Screen RAM (1K) - 40x25
 * characters 0x3400-0x37FF : Color RAM (1K) 0x3800-0x3FFF : BASIC RAM, system variables and stack
 * (2K) 0x4000-0xBFFF : Cartridge / expansion RAM area 0xC000-0xFFFF : Cartridge ROM (16K max)
 *
 * <p>The "software lock" / scrambler (port 0xFF) XORs data on the external bus (i.e. cartridge
 * port) but leaves on-board ROM/RAM and I/O alone. We emulate it by XORing cartridge reads/writes
 * only.
 */
public class AquariusMemory extends Memory {

    public static final int ROM_SIZE = 0x2000; // 8K
    public static final int RAM_SIZE = 0x1000; // 4K on-board RAM (0x3000-0x3FFF)
    public static final int SCREEN_BASE = 0x3000;
    public static final int COLOR_BASE = 0x3400;
    public static final int CART_BASE = 0xC000;
    public static final int CART_SIZE = 0x4000; // 16K cartridge
    public static final int EXTRAM_BASE = 0x4000;
    public static final int EXTRAM_SIZE = 0x8000; // up to 32K RAM pack at 0x4000-BFFF

    protected byte[] rom = new byte[ROM_SIZE];
    protected byte[] ram = new byte[RAM_SIZE];
    protected byte[] cart = null; // optional cartridge ROM
    protected byte[] extRam = null; // optional RAM expansion

    protected int lock = 0x00; // software-lock XOR pattern
    protected boolean cpmRemap;

    public AquariusMemory() {
        super("Aquarius Memory", 64 * KB);
    }

    public void setROM(byte[] data) {
        if (data != null) {
            System.arraycopy(data, 0, rom, 0, Math.min(data.length, rom.length));
        }
    }

    public void setLock(int value) {
        lock = value & 0xFF;
    }

    public int getLock() {
        return lock;
    }

    @Override
    public void reset() {
        // Wipe on-board RAM on reset so the ROM boots with a clean state.
        java.util.Arrays.fill(ram, (byte) 0);
        if (extRam != null) {
            java.util.Arrays.fill(extRam, (byte) 0);
        }
        lock = 0;
        cpmRemap = false;
    }

    public void setCartridge(byte[] data) {
        if (data == null) {
            cart = null;
            return;
        }
        cart = new byte[CART_SIZE];
        // ROMs smaller than 16K are mirrored within 0xC000-0xFFFF
        int len = Math.min(data.length, CART_SIZE);
        if (len == 0) {
            cart = null;
            return;
        }
        for (int i = 0; i < CART_SIZE; i++) {
            cart[i] = data[i % len];
        }
    }

    public void setRamExpansion(int size) {
        if (size <= 0) {
            extRam = null;
        } else {
            size = Math.min(size, EXTRAM_SIZE);
            extRam = new byte[size];
        }
    }

    public void setCpmRemap(boolean value) {
        cpmRemap = value;
    }

    public boolean isCpmRemapped() {
        return cpmRemap;
    }

    private int mappedAddress(int address) {
        address &= 0xffff;
        if (cpmRemap) {
            if (address < 0x4000) return address + 0xc000;
            if (address >= 0xc000) return address - 0xc000;
        }
        return address;
    }

    public byte[] getScreenMemory() {
        return ram; // screen is at offset 0x000 within ram[] (relative to 0x3000)
    }

    public byte[] getColorMemory() {
        return ram; // color at offset 0x800 within ram[] (relative to 0x3800)
    }

    @Override
    public int readByte(int address) {
        address = mappedAddress(address);

        if (address < ROM_SIZE) {
            // On-board ROM (0x0000-0x1FFF)
            return rom[address] & 0xFF;
        }
        if (address >= 0x3000 && address < 0x4000) {
            // On-board RAM (0x3000-0x3FFF)
            return ram[address - 0x3000] & 0xFF;
        }
        if (address >= EXTRAM_BASE && address < EXTRAM_BASE + EXTRAM_SIZE) {
            if (extRam != null && (address - EXTRAM_BASE) < extRam.length) {
                return extRam[address - EXTRAM_BASE] & 0xFF;
            }
            return 0xFF; // open bus
        }
        if (address >= CART_BASE) {
            if (cart != null) {
                // Cartridge is on external bus -> data XORed with lock
                return (cart[address - CART_BASE] ^ lock) & 0xFF;
            }
            return 0xFF;
        }
        // 0x2000-0x2FFF and any other holes
        return 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        address = mappedAddress(address);
        value &= 0xFF;

        if (address < ROM_SIZE) {
            // ROM read-only
            return value;
        }
        if (address >= 0x3000 && address < 0x4000) {
            ram[address - 0x3000] = (byte) value;
            return value;
        }
        if (address >= EXTRAM_BASE && address < EXTRAM_BASE + EXTRAM_SIZE) {
            if (extRam != null && (address - EXTRAM_BASE) < extRam.length) {
                extRam[address - EXTRAM_BASE] = (byte) value;
            }
            return value;
        }
        if (address >= CART_BASE) {
            // Writes to cartridge space (external bus) - ignore unless
            // there's RAM there. Apply XOR lock.
            return value;
        }
        return value;
    }

    /** Rendering helpers - offset into ram[] relative to screen base. */
    public int readScreen(int offset) {
        return ram[offset & 0x7FF] & 0xFF;
    }

    public int readColor(int offset) {
        return ram[(offset & 0x3FF) | 0x400] & 0xFF;
    }
}
