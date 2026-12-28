/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for TRS-80.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.trs80;

import jemu.core.device.memory.*;

/**
 * TRS-80 Model I/III Memory
 *
 * <p>Model I: ROM 0x0000-0x2FFF (12K), optional DOS 0x3000-0x37FF Model III: ROM 0x0000-0x37FF
 * (14K) Both: Keyboard 0x3800-0x3BFF, VRAM 0x3C00-0x3FFF, RAM 0x4000-0xFFFF
 */
public class Memory extends DynamicMemory {

    public static final int MODEL1_ROM_END = 0x2FFF;
    public static final int MODEL3_ROM_END = 0x37FF;

    public static final int KEYBOARD_START = 0x3800;
    public static final int KEYBOARD_END = 0x3BFF;
    public static final int VIDEO_START = 0x3C00;
    public static final int VIDEO_END = 0x3FFF;
    public static final int RAM_START = 0x4000;

    protected byte[] rom = new byte[0x3800]; // 14K ROM max
    protected byte[] vram = new byte[0x400]; // 1K Video RAM
    protected byte[] ram = new byte[0xC000]; // 48K RAM

    protected Keyboard keyboard;

    protected int model = 1; // 1 = Model I, 3 = Model III
    protected boolean isModel3 = false;
    protected int romEnd = MODEL1_ROM_END;

    public Memory() {
        super("TRS-80 Memory", 0x10000, 1);
    }

    public void setKeyboard(Keyboard keyboard) {
        this.keyboard = keyboard;
    }

    /** Set the TRS-80 model (1 or 3) This affects ROM mapping and some memory behavior */
    public void setModel(int model) {
        this.model = model;
        this.isModel3 = (model >= 3);

        if (isModel3) {
            romEnd = MODEL3_ROM_END;
        } else {
            romEnd = MODEL1_ROM_END;
        }

        System.out.println("Memory configured for Model " + model);
    }

    /** Get the current model */
    public int getModel() {
        return model;
    }

    /**
     * Set ROM data - automatically detects Model I vs Model III based on size if setModel() hasn't
     * been called, otherwise uses the configured model
     */
    public void setROM(byte[] data) {
        int length = Math.min(data.length, rom.length);
        System.arraycopy(data, 0, rom, 0, length);

        // Auto-detect model from ROM size if not explicitly set
        if (data.length > 0x3000) {
            // 14K ROM = Model III
            if (model == 1) {
                // Only auto-set if not explicitly configured
                isModel3 = true;
                romEnd = MODEL3_ROM_END;
            }
            System.out.println("TRS-80 Model III ROM loaded: " + length + " bytes");
        } else if (data.length > 0x1000) {
            // 12K ROM = Model I Level II
            if (model != 3) {
                isModel3 = false;
                romEnd = MODEL1_ROM_END;
            }
            System.out.println("TRS-80 Model I Level II ROM loaded: " + length + " bytes");
        } else {
            // 4K ROM = Model I Level I
            if (model != 3) {
                isModel3 = false;
                romEnd = data.length - 1;
            }
            System.out.println("TRS-80 Model I Level I ROM loaded: " + length + " bytes");
        }
    }

    /**
     * Set DOS ROM data for Model I (0x3000-0x37FF) Not needed for Model III (already included in
     * ROM)
     */
    public void setDOSROM(byte[] data) {
        if (isModel3) {
            System.out.println("Model III - DOS ROM not needed (built-in)");
            return;
        }

        if (data != null) {
            int length = Math.min(data.length, 0x800);
            System.arraycopy(data, 0, rom, 0x3000, length);
            romEnd = MODEL3_ROM_END;
            System.out.println("DOS ROM loaded at 0x3000: " + length + " bytes");
        }
    }

    /** Returns true if Model III is configured */
    public boolean isModel3() {
        return isModel3;
    }

    public byte[] getVideoRAM() {
        return vram;
    }

    /** Get the full 64K memory map (for debugging/disassembly) */
    @Override
    public byte[] getMemory() {
        byte[] mem = new byte[0x10000];
        System.arraycopy(rom, 0, mem, 0, Math.min(rom.length, romEnd + 1));
        System.arraycopy(vram, 0, mem, VIDEO_START, vram.length);
        System.arraycopy(ram, 0, mem, RAM_START, ram.length);
        return mem;
    }

    @Override
    public int readByte(int addr) {
        addr &= 0xFFFF;

        if (addr <= romEnd) {
            if (addr < rom.length) {
                return rom[addr] & 0xFF;
            }
            return 0xFF;
        } else if (addr < KEYBOARD_START) {
            // Gap between ROM end and Keyboard (Model I without DOS ROM)
            return 0xFF;
        } else if (addr <= KEYBOARD_END) {
            if (keyboard != null) {
                return keyboard.readMemory(addr);
            }
            return 0xFF;
        } else if (addr <= VIDEO_END) {
            return vram[addr - VIDEO_START] & 0xFF;
        } else {
            return ram[addr - RAM_START] & 0xFF;
        }
    }

    @Override
    public int writeByte(int addr, int value) {
        addr &= 0xFFFF;

        if (addr <= romEnd) {
            // ROM - ignore writes
        } else if (addr <= KEYBOARD_END) {
            // Keyboard area - ignore writes
        } else if (addr <= VIDEO_END) {
            vram[addr - VIDEO_START] = (byte) value;
        } else {
            ram[addr - RAM_START] = (byte) value;
        }

        return value & 0xFF;
    }

    /** Direct write to RAM, bypassing ROM protection Used for loading programs */
    public void writeRAM(int addr, int value) {
        addr &= 0xFFFF;

        if (addr >= VIDEO_START && addr <= VIDEO_END) {
            vram[addr - VIDEO_START] = (byte) value;
        } else if (addr >= RAM_START) {
            ram[addr - RAM_START] = (byte) value;
        }
    }

    /** Clear video RAM to spaces */
    public void clearVideo() {
        for (int i = 0; i < vram.length; i++) {
            vram[i] = 0x20; // Space character
        }
    }

    /** Clear all RAM */
    public void clearRAM() {
        for (int i = 0; i < ram.length; i++) {
            ram[i] = 0;
        }
    }

    @Override
    public void reset() {
        clearVideo();
        // Note: Real TRS-80 doesn't clear RAM on reset
        // clearRAM() can be called separately if needed
    }
}
