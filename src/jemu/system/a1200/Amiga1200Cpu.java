/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Connects the 68020-family CPU core to the Amiga 1200 memory bus.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a1200;

import jemu.core.cpu.MC68020;

/**
 * The A1200's CPU bridge: a 68020-family core (the {@code MC68020} decoder) wired to the A1200
 * {@link Gary} memory bus - the A1200 counterpart of the A500's package-private {@code AmigaCpu}.
 *
 * <p>The real A1200 uses a 68EC020 (no coprocessor interface). We model a full 32-bit address view
 * through {@code MC68020}, so unlike the 68000 bridge there is no forced 24-bit masking and no
 * automatic Address Error on odd word/long accesses: an unaligned access is handled in byte parts
 * (as the 68020 would split it into bus cycles). Aligned word/long accesses are issued as single
 * bus transfers so the custom-chip registers see correct word writes (not the byte-mirrored halves
 * a 68000-style byte composition would produce).
 *
 * <p>Timing: this bridge is clocked at {@link Amiga1200#CPU_CLOCK} (14 MHz) and models the A1200
 * chip-bus wait states - Chip RAM, the custom-chip register space and the CIAs each add a few extra
 * CPU cycles to model contention with Agnus DMA on the shared (still OCS/ECS) chipset bus.
 *
 * @author JEMU
 */
public class Amiga1200Cpu extends MC68020 {

    private final Amiga1200 amiga;
    private final Gary bus;

    public Amiga1200Cpu(Amiga1200 amiga, Gary bus, long cyclesPerSecond) {
        super(cyclesPerSecond);
        this.amiga = amiga;
        this.bus = bus;
    }

    // ------------------------------------------------------------------
    // Memory bus bridge
    // ------------------------------------------------------------------
    @Override
    protected int read16(int address) {
        cl += chipBusWait(address);
        if ((address & 1) != 0) {
            return (readByte(address) << 8) | (readByte(address + 1) & 0xFF);
        }
        return bus.readWord(address) & 0xFFFF;
    }

    @Override
    protected int read32(int address) {
        cl += chipBusWait(address);
        if ((address & 1) != 0) {
            return (readByte(address) << 24)
                    | (readByte(address + 1) << 16)
                    | (readByte(address + 2) << 8)
                    | readByte(address + 3);
        }
        return bus.readLong(address);
    }

    @Override
    protected void write16(int address, int value) {
        cl += chipBusWait(address);
        if ((address & 1) != 0) {
            writeByte(address, (value >>> 8) & 0xFF);
            writeByte(address + 1, value & 0xFF);
            return;
        }
        bus.writeWord(address, value & 0xFFFF);
    }

    @Override
    protected void write32(int address, int value) {
        cl += chipBusWait(address);
        if ((address & 1) != 0) {
            writeByte(address, (value >>> 24) & 0xFF);
            writeByte(address + 1, (value >>> 16) & 0xFF);
            writeByte(address + 2, (value >>> 8) & 0xFF);
            writeByte(address + 3, value & 0xFF);
            return;
        }
        bus.writeWord(address, (value >>> 16) & 0xFFFF);
        bus.writeWord(address + 2, value & 0xFFFF);
    }

    // ------------------------------------------------------------------
    // Chip-bus wait states (extra CPU cycles for chip-space accesses).
    //
    // The 68020 core's nominal timings assume a full-speed (uncontended)
    // bus.  On the A1200 the CPU shares a slower chip bus with Agnus DMA, so
    // an access to Chip RAM, the custom-chip registers or the CIAs costs a
    // few extra cycles.  These are intentionally small, tunable placeholders;
    // they keep the boot path from out-running the (still OCS/ECS) chipset.
    // ------------------------------------------------------------------
    private static final int CHIP_RAM_WAIT = 2;
    private static final int CUSTOM_CHIP_WAIT = 2;
    private static final int CIA_WAIT = 3;

    private int chipRamSize = 0;

    void setChipRamSize(int size) {
        this.chipRamSize = size;
    }

    private int chipBusWait(int address) {
        int a = address & 0xFFFFF000;
        if (a == 0x00DFF000 || a == 0x00DDF000) {
            return CUSTOM_CHIP_WAIT; // $DFF000 custom registers
        }
        if ((address & 0xFFFF0000) == 0x00BF0000) {
            return CIA_WAIT; // $BFD000/$BFE000 CIAs
        }
        if (address >= 0 && chipRamSize > 0 && address < chipRamSize) {
            return CHIP_RAM_WAIT; // Chip RAM
        }
        return 0; // Fast RAM / ROM / unmapped
    }

    // ------------------------------------------------------------------
    // Register accessors used by the system/executable glue
    // ------------------------------------------------------------------
    int getDReg(int n) {
        return d[n & 7];
    }

    void setDReg(int n, int v) {
        d[n & 7] = v;
    }

    int getAReg(int n) {
        return a[n & 7];
    }

    void setAReg(int n, int v) {
        a[n & 7] = v;
    }
}
