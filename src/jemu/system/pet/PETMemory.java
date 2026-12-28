/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Commodore PET.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pet;

import jemu.core.device.memory.*;

/**
 * PET 2001 Memory Management
 *
 * <p>Memory Map: $0000-$7FFF: RAM (4K, 8K, 16K or 32K) $8000-$8FFF: Video RAM (1KB mirrored to
 * $8400) $9000-$FFFF: ROM (BASIC + KERNAL) $E800-$EFFF: I/O area (PIA, VIA)
 */
public class PETMemory extends Memory {

    private static final int VIDRAM_ADDR = 0x8000;
    private static final int VIDRAM_SIZE = 0x0400;
    private static final int VIDRAM_TOP = 0x8FFF;
    private static final int IO_ADDR = 0xE800;
    private static final int IO_SIZE = 0x0800;
    private static final int IO_TOP = 0xEFFF;
    private static final int ROM_BASE_ADDR = 0x9000;
    private static final int MAX_RAM_SIZE = 0x8000;
    private static final int MAX_ROM_SIZE = 0x7000;

    // Memory arrays
    private final byte[] ram;
    private final byte[] rom;
    private final boolean[] romMap;

    // Video RAM (shared with PETVideo)
    private byte[] vidram;

    // Configuration
    private int ramSize;
    private int romAddr;
    private int romTop;
    private int videoMask;

    // I/O controller reference
    private PETIO io;

    public PETMemory(int ramSize) {
        super("PET Memory", 0x10000);
        this.ramSize = ramSize;
        this.ram = new byte[MAX_RAM_SIZE];
        this.rom = new byte[MAX_ROM_SIZE];
        this.romMap = new boolean[0x10000 / 0x800];
        this.vidram = new byte[VIDRAM_SIZE];
        this.videoMask = VIDRAM_SIZE - 1;
        this.romAddr = 0x10000;
        this.romTop = 0;

        clearRAM();
    }

    public void setIO(PETIO io) {
        this.io = io;
    }

    public void clearRAM() {
        // Initialize RAM pattern (like real hardware)
        for (int i = 0; i < MAX_RAM_SIZE; i++) {
            ram[i] = 0x44;
        }

        // Clear video RAM
        for (int i = 0; i < VIDRAM_SIZE; i++) {
            vidram[i] = 0x20; // Space character
        }
    }

    @Override
    public void reset() {
        clearRAM();
    }

    // ==================== ROM Management ====================

    public int writeRom(byte[] data, int addr) {
        int startAddr = (addr / 0x800) * 0x800;
        int size = ((data.length + 0x7FF) / 0x800) * 0x800;
        int endAddr = startAddr + size - 1;

        if (endAddr > 0xFFFF) {
            size -= endAddr - 0xFFFF;
            endAddr = 0xFFFF;
        }

        if (startAddr < endAddr && startAddr >= ROM_BASE_ADDR) {
            if (startAddr < romAddr) {
                romAddr = startAddr;
            }
            if (endAddr > romTop) {
                romTop = endAddr;
            }

            for (int i = 0; i < size; i++) {
                rom[startAddr - ROM_BASE_ADDR + i] = i < data.length ? data[i] : (byte) 0xAA;
            }

            for (int i = startAddr; i < endAddr; i += 0x800) {
                romMap[i / 0x800] = true;
            }

            return endAddr;
        }
        return 0;
    }

    public boolean isRom(int addr) {
        int idx = (addr & 0xFFFF) / 0x800;
        return idx < romMap.length && romMap[idx];
    }

    // ==================== Memory Access ====================

    @Override
    public int readByte(int address) {
        address &= 0xFFFF;

        // RAM
        if (address < ramSize) {
            return ram[address] & 0xFF;
        }

        // I/O area
        if (address >= IO_ADDR && address <= IO_TOP) {
            return io != null ? io.read(address) : 0xFF;
        }

        // ROM
        if (address >= romAddr && address <= romTop) {
            return rom[address - ROM_BASE_ADDR] & 0xFF;
        }

        // Video RAM
        if (address >= VIDRAM_ADDR && address <= VIDRAM_TOP) {
            return vidram[(address - VIDRAM_ADDR) & videoMask] & 0xFF;
        }

        // Open bus
        return (address >> 8) & 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        // RAM
        if (address < ramSize) {
            ram[address] = (byte) value;
        }
        // Video RAM
        else if (address >= VIDRAM_ADDR && address < VIDRAM_TOP) {
            vidram[(address - VIDRAM_ADDR) & videoMask] = (byte) value;
        }
        // I/O area
        else if (address >= IO_ADDR && address <= IO_TOP) {
            if (io != null) {
                io.write(address, value);
            }
        }

        return value;
    }

    // ==================== Direct Access (for debugging) ====================

    public int dump(int address) {
        address &= 0xFFFF;

        if (address < ramSize) {
            return ram[address] & 0xFF;
        }
        if (address >= IO_ADDR && address <= IO_TOP) {
            return io != null ? io.dump(address) : 0xFF;
        }
        if (address >= romAddr && address <= romTop) {
            return rom[address - ROM_BASE_ADDR] & 0xFF;
        }
        if (address >= VIDRAM_ADDR && address <= VIDRAM_TOP) {
            return vidram[(address - VIDRAM_ADDR) & videoMask] & 0xFF;
        }

        return (address >> 8) & 0xFF;
    }

    // ==================== Getters ====================

    public int getRamSize() {
        return ramSize;
    }

    public void setRamSize(int size) {
        this.ramSize = size;
        clearRAM();
    }

    public byte[] getVideoRAM() {
        return vidram;
    }

    public int getRomAddr() {
        return romAddr;
    }

    public int getRomTop() {
        return romTop;
    }

    public int getIOAddr() {
        return IO_ADDR;
    }

    public int getIOSize() {
        return IO_SIZE;
    }

    public int getVideoAddr() {
        return VIDRAM_ADDR;
    }
}
