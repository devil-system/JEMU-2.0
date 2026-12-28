/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      A1200 (68EC020, full-32-bit view) CPU-visible memory bus.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import jemu.core.device.memory.Memory;

/**
 * A1200 (68EC020, full-32-bit view) CPU-visible memory bus.
 *
 * <p>This is the A1200 equivalent of the A500 {@code Gary}/{@code AmigaMemoryMap} but modelled for
 * the 32-bit address space of our {@code MC68020} core and the A1200 memory layout:
 *
 * <pre>
 *   $0000 0000 .. $001F FFFF   2 MB Chip RAM (AGA "Alice" window)
 *   $00DF F000 .. $00DF FFFE   custom chipset registers  (AGA "Lisa"/"Alice")
 *   $00BF E001 / $00BF D000    CIAA / CIAB   (not yet wired)
 *   $00FC 0000 .. $00FF FFFF   512 KB Kickstart 3.1 ROM
 * </pre>
 *
 * While the ROM overlay is active (the default after reset) the bottom 512 KB of the address space
 * aliases the Kickstart ROM, so the CPU reads its reset vectors from address 0 like real hardware.
 * Software clears the overlay by writing to the CIAA (a small part of the still-to-be-ported
 * chipset layer).
 *
 * <p>This is a first milestone: chipset / CIAA / PCMCIA register traffic returns an open-bus value
 * and is not yet dispatched to hardware. Chip RAM and ROM are fully functional so the CPU core can
 * be booted and regression-tested.
 *
 * @author JEMU
 */
public final class A1200Bus extends Memory {

    /** Kickstart size in bytes (A1200 Kickstart 3.1 = 512 KB). */
    public static final int KICKSTART_SIZE = 512 * 1024;

    /** Size of a standard A1200 Chip-RAM bank (2 MB). */
    public static final int CHIP_SIZE = 2 * 1024 * 1024;

    /** Base address of the top Kickstart ROM image. */
    public static final int KICK_BASE = 0x00FC0000;

    /** Custom-chip register window base (AGA keeps $DFF000). */
    public static final int CUSTOM_BASE = 0x00DFF000;

    private final byte[] chip = new byte[CHIP_SIZE];
    private final byte[] kick = new byte[KICKSTART_SIZE];

    /** ROM overlay to the bottom 512 KB (active after reset, like hardware). */
    private boolean overlay = true;

    public A1200Bus() {
        super("A1200 memory bus", 0x10000000);
    }

    /** Install a Kickstart ROM image (512 KB, copied into the top window). */
    public void setKickstart(byte[] rom) {
        System.arraycopy(rom, 0, kick, 0, Math.min(KICKSTART_SIZE, rom.length));
    }

    public boolean isOverlay() {
        return overlay;
    }

    /** Switch the low-memory ROM overlay on/off (cleared by the OS). */
    public void setOverlay(boolean value) {
        overlay = value;
    }

    public byte[] getChipRam() {
        return chip;
    }

    public byte[] getKickstart() {
        return kick;
    }

    public int getChipRamSize() {
        return CHIP_SIZE;
    }

    private static long mask(int a) {
        return a & 0xFFFFFFFFL;
    }

    @Override
    public int readByte(int address) {
        long a = mask(address);
        // Bottom 512 KB: ROM while the overlay is up, otherwise Chip RAM.
        if (a < KICKSTART_SIZE) {
            return overlay ? (kick[(int) a] & 0xFF) : (chip[(int) a] & 0xFF);
        }
        if (a < CHIP_SIZE) {
            return chip[(int) a] & 0xFF;
        }
        // Top Kickstart window.
        if (a >= KICK_BASE && a < KICK_BASE + KICKSTART_SIZE) {
            return kick[(int) (a - KICK_BASE)] & 0xFF;
        }
        // Chipset / CIAA / PCMCIA / autoconfig / unmapped: open bus for now.
        return 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        long a = mask(address);
        if (a < KICKSTART_SIZE) {
            if (!overlay) {
                chip[(int) a] = (byte) (value & 0xFF);
            }
            // ROM area under overlay: write ignored.
            return value & 0xFF;
        }
        if (a < CHIP_SIZE) {
            chip[(int) a] = (byte) (value & 0xFF);
        }
        // Everything else (ROM, chipset regs, ...) is not CPU-writable here.
        return value & 0xFF;
    }
}
