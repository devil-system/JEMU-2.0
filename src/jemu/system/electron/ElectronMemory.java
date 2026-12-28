/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Acorn Electron.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.electron;

import java.util.Arrays;
import jemu.core.device.memory.Memory;

/**
 * Acorn Electron address space.
 *
 * <pre>
 * 0000-7FFF 32 KiB main RAM
 * 8000-BFFF selected sideways ROM/RAM window
 * C000-FBFF and FF00-FFFF OS ROM
 * FC00-FEFF I/O (handled by {@link Electron})
 * </pre>
 *
 * The Electron ULA supplies the ROM latch. Keeping that latch in this device, rather than using
 * BBCMemory, is important: slots 8 and 9 are the keyboard read window and slots 10 and 11 contain
 * BASIC on a stock Electron.
 */
public final class ElectronMemory extends Memory {

    public static final int RAM_SIZE = 0x8000;
    public static final int ROM_SIZE = 0x4000;
    public static final int SLOT_COUNT = 16;

    private final byte[] ram = new byte[RAM_SIZE];
    private final byte[] osRom = new byte[ROM_SIZE];
    private final byte[][] sideways = new byte[SLOT_COUNT][ROM_SIZE];
    private final boolean[] slotLoaded = new boolean[SLOT_COUNT];
    private final boolean[] slotEnabled = new boolean[SLOT_COUNT];
    private final boolean[] slotWritable = new boolean[SLOT_COUNT];

    // Plus 1 cartridge ROMs occupy the two cartridge ROM numbers (0 and 1).
    // Keep them as an overlay instead of replacing the resident sideways ROM
    // slots, so a later SSD load can restore the disk configuration.
    private final byte[][] cartridge = new byte[4][ROM_SIZE];
    private final boolean[] cartridgeLoaded = new boolean[4];
    private int cartridgeSize;
    private int romLatch;

    public ElectronMemory() {
        super("Acorn Electron Memory", 0x10000);
        Arrays.fill(osRom, (byte) 0xff);
        for (int slot = 0; slot < SLOT_COUNT; slot++) {
            Arrays.fill(sideways[slot], (byte) 0xff);
        }
        reset();
    }

    @Override
    public void reset() {
        // ROM images are persistent across a machine reset; only main RAM and
        // the currently selected latch return to their power-on state.
        Arrays.fill(ram, (byte) 0);
        romLatch = 0;
    }

    @Override
    public int readByte(int address) {
        address &= 0xffff;
        if (address < 0x8000) {
            return ram[address] & 0xff;
        }
        if (address < 0xc000) {
            int slot = romLatch & 0x0f;
            if (slot < cartridge.length && cartridgeLoaded[slot]) {
                return cartridge[slot][address & 0x3fff] & 0xff;
            }
            return slotEnabled[slot] ? sideways[slot][address & 0x3fff] & 0xff : 0xff;
        }
        // FC00-FEFF is intercepted by Electron.  Returning the OS value here
        // keeps this standalone memory device useful in focused unit tests.
        return osRom[address & 0x3fff] & 0xff;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xffff;
        value &= 0xff;
        if (address < 0x8000) {
            ram[address] = (byte) value;
        } else if (address < 0xc000
                && (romLatch & 0x0f) < cartridge.length
                && cartridgeLoaded[romLatch & 0x0f]) {
            // Cartridge ROM is read-only.
        } else if (address < 0xc000 && slotEnabled[romLatch] && slotWritable[romLatch]) {
            sideways[romLatch][address & 0x3fff] = (byte) value;
        }
        // A standard Electron has no writable sideways RAM fitted.  Expansion
        // ROM/RAM is deliberately modelled by loadSidewaysROM in this first
        // implementation, so ROM writes are ignored.
        return value;
    }

    /** Select the four-bit Electron ROM latch (0-15). */
    public void selectROM(int latch) {
        romLatch = latch & 0x0f;
    }

    public int getRomLatch() {
        return romLatch;
    }

    public int getRomSlot() {
        return romLatch & 0x0f;
    }

    public byte[] getRAM() {
        return ram;
    }

    public byte[] getOSROM() {
        return osRom;
    }

    public byte[] getSidewaysROM(int slot) {
        return sideways[slot & 0x0f];
    }

    public boolean isSidewaysLoaded(int slot) {
        return slotLoaded[slot & 0x0f];
    }

    public void setOSROM(byte[] image) {
        Arrays.fill(osRom, (byte) 0xff);
        if (image != null) {
            System.arraycopy(image, 0, osRom, 0, Math.min(image.length, ROM_SIZE));
        }
    }

    public void loadSidewaysROM(int slot, byte[] image) {
        slot &= 0x0f;
        Arrays.fill(sideways[slot], (byte) 0xff);
        if (image != null) {
            System.arraycopy(image, 0, sideways[slot], 0, Math.min(image.length, ROM_SIZE));
            slotLoaded[slot] = true;
            slotEnabled[slot] = true;
        } else {
            slotLoaded[slot] = false;
            slotEnabled[slot] = false;
        }
    }

    /** Enable or disable a fitted sideways ROM without changing its contents. */
    public void setSidewaysROMEnabled(int slot, boolean enabled) {
        slot &= 0x0f;
        slotEnabled[slot] = enabled && slotLoaded[slot];
    }

    public boolean isSidewaysROMEnabled(int slot) {
        return slotEnabled[slot & 0x0f];
    }

    /** Remove a previously inserted Plus 1 cartridge image. */
    public void clearCartridge() {
        for (int slot = 0; slot < cartridge.length; slot++) {
            Arrays.fill(cartridge[slot], (byte) 0xff);
            cartridgeLoaded[slot] = false;
        }
        cartridgeSize = 0;
    }

    /**
     * Load a raw Electron cartridge image. The standard Plus 1 cartridge exposes the first 16 KiB
     * at ROM number 0 and the next 16 KiB at ROM number 1 (the ROM latch selects the two halves).
     * Raw images must be 8 KiB aligned and are limited to the 32 KiB standard-cartridge space.
     */
    public void loadCartridge(byte[] image) {
        if (image == null || image.length == 0 || image.length > 0x8000) {
            throw new IllegalArgumentException("Electron cartridge must contain 1..32768 bytes");
        }
        clearCartridge();
        if ((image.length & 0x1fff) != 0) {
            throw new IllegalArgumentException(
                    "Electron cartridge size must be a multiple of 8192 bytes");
        }
        cartridgeSize = image.length;
        loadCartridgePart(0, image, 0, Math.min(image.length, ROM_SIZE));
        if (image.length > ROM_SIZE) {
            loadCartridgePart(1, image, ROM_SIZE, Math.min(image.length - ROM_SIZE, ROM_SIZE));
        }
    }

    private void loadCartridgePart(int slot, byte[] image, int offset, int length) {
        Arrays.fill(cartridge[slot], (byte) 0xff);
        System.arraycopy(image, offset, cartridge[slot], 0, length);
        cartridgeLoaded[slot] = true;
    }

    public boolean hasCartridge() {
        return cartridgeSize != 0;
    }

    public int getCartridgeSize() {
        return cartridgeSize;
    }

    /** Expansion workspace, independent of ordinary read-only ROM slots. */
    public void setSidewaysWritable(int slot, boolean writable) {
        slotWritable[slot & 0x0f] = writable;
    }

    /** Read the ordinary main RAM without applying the CPU I/O map. */
    public int readRAM(int address) {
        return ram[address & 0x7fff] & 0xff;
    }
}
