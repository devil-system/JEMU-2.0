/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Amstrad PCW16.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw16;

import java.util.Arrays;
import jemu.core.device.memory.Memory;

/**
 * Amstrad PcW16 (Anne) memory: up to 2 MB DRAM, a 64 KB boot ROM and two 1 MB Intel E28F008SA flash
 * chips, paged into the Z80 address space as four 16 KB banks through the Anne ASIC registers at
 * ports F0-F3.
 *
 * <p>Bank register semantics (MAME pcw16 driver / Cliff Lawson ASIC notes): bit 7 set - DRAM, bits
 * 6-0 = 16 KB page (128 pages = 2 MB) type 0..3 - boot ROM sector (write protected, from
 * pcw045.sys[0..0xFFFF]) type 4..3F - flash0 16 KB page (type & 0x3F) type >= 40 - flash1 16 KB
 * page (type & 0x3F)
 *
 * <p>The lower four flash0 pages hold the write-protected boot ROM on real hardware, so writes to
 * type 0..3 are ignored.
 *
 * <p>The flash chips implement the Intel command protocol (read ID / status, byte program, 64 KB
 * block erase) exactly like ANNE's FlashChip model, so the PcW16 rescue-disc installer can program
 * them.
 */
public final class PCW16Memory extends Memory {
    public static final int PAGE_SIZE = 0x4000;
    public static final int DRAM_SIZE = 2 * 1024 * 1024;
    public static final int FLASH_SIZE = 1024 * 1024;
    /* Bootstrap + OS loader live in the first 32 KB of flash0. */
    public static final int BOOTSTRAP_SIZE = 0x8000;

    private final byte[] ram = new byte[DRAM_SIZE];
    private final byte[] flash0 = filledFlash();
    private final byte[] flash1 = filledFlash();
    private byte[] bootRom = new byte[4 * PAGE_SIZE];
    private final int[] banks = new int[4];

    /* Intel flash command state, per chip (ANNE FlashChip). */
    private static final int FM_NORMAL = 0,
            FM_READID = 1,
            FM_READSTAT = 2,
            FM_ERASE1 = 3,
            FM_ERASE2 = 4,
            FM_ERSUSP = 5,
            FM_ERSUSP2 = 6,
            FM_WRBYTE1 = 7,
            FM_WRBYTE2 = 8;
    private final int[] fmode = {FM_NORMAL, FM_NORMAL};
    private final int[] fstat = {0, 0};
    private final int[] fwraddr = {0, 0};
    private final int[] feraddr = {0, 0};

    private static byte[] filledFlash() {
        byte[] b = new byte[FLASH_SIZE];
        java.util.Arrays.fill(b, (byte) 0xff);
        return b;
    }

    public PCW16Memory() {
        super("PCW16 Memory", DRAM_SIZE);
        Arrays.fill(bootRom, (byte) 0xff);
        reset();
    }

    /**
     * Installs the pcw045.sys dump: first 64 KB form the write-protected boot ROM, the whole file
     * preloads flash0 like a machine fresh out of the box (factory-fitted Rosanne).
     */
    public void setRomDump(byte[] dump) {
        int romLength = Math.min(dump.length, bootRom.length);
        System.arraycopy(dump, 0, bootRom, 0, romLength);
        System.arraycopy(dump, 0, flash0, 0, Math.min(dump.length, FLASH_SIZE));
    }

    /**
     * "Flash lost" machine: only the bootstrap sectors survived, the OS area is erased. The boot
     * ROM then takes the rescue-disc reinstall path.
     */
    public void setBootstrapDump(byte[] dump) {
        int romLength = Math.min(dump.length, bootRom.length);
        System.arraycopy(dump, 0, bootRom, 0, romLength);
        Arrays.fill(flash0, (byte) 0xff);
        System.arraycopy(dump, 0, flash0, 0, Math.min(dump.length, BOOTSTRAP_SIZE));
    }

    /** Overlays an installer-produced flash image, keeping the write-protected boot sectors. */
    public void loadFlash0(byte[] data) {
        int n = Math.min(data.length, flash0.length);
        for (int i = PAGE_SIZE * 4; i < n; i++) {
            flash0[i] = data[i];
        }
    }

    public byte[] getFlash0() {
        return flash0;
    }

    public byte[] getFlash1() {
        return flash1;
    }

    public byte[] getRAM() {
        return ram;
    }

    @Override
    public void reset() {
        /* MAME machine_reset: only bank 0 is forced to ROM page 0; the
         * remaining registers power up cleared as well. */
        banks[0] = 0;
        banks[1] = 0;
        banks[2] = 0;
        banks[3] = 0;
        fmode[0] = FM_NORMAL;
        fmode[1] = FM_NORMAL;
        fstat[0] = 0;
        fstat[1] = 0;
    }

    /** Write to ports F0-F3. */
    public void writeBankRegister(int index, int value) {
        banks[index & 3] = value & 0xff;
    }

    public int readBankRegister(int index) {
        return banks[index & 3] & 0xff;
    }

    @Override
    public int readByte(int address) {
        int type = banks[(address >> 14) & 3];
        int offset = address & 0x3fff;
        if ((type & 0x80) != 0) {
            return ram[((type & 0x7f) * PAGE_SIZE) + offset] & 0xff;
        }
        if (type < 4) {
            return bootRom[(type * PAGE_SIZE) + offset] & 0xff;
        }
        if (type < 0x40) {
            return fetch(0, ((type & 0x3f) * PAGE_SIZE) + offset);
        }
        return fetch(1, ((type & 0x3f) * PAGE_SIZE) + offset);
    }

    @Override
    public int writeByte(int address, int value) {
        if (Boolean.getBoolean("pcw16.memTrace") && address >= 0xfc00 && address < 0x10000) {
            System.out.printf("MEMW %04X %02X%n", address, value & 0xff);
        }
        int type = banks[(address >> 14) & 3];
        int offset = address & 0x3fff;
        if (Boolean.getBoolean("pcw16.flashTrace") && type >= 4 && type < 0x80) {
            System.out.printf("FLW %02X %04X %02X%n", type, offset, value & 0xff);
        }
        if ((type & 0x80) != 0) {
            ram[((type & 0x7f) * PAGE_SIZE) + offset] = (byte) value;
            return value & 0xff;
        }
        if (type < 4) {
            return value & 0xff; // boot ROM sectors are write protected
        }
        if (type < 0x40) {
            store(0, ((type & 0x3f) * PAGE_SIZE) + offset, value & 0xff);
        } else {
            store(1, ((type & 0x3f) * PAGE_SIZE) + offset, value & 0xff);
        }
        return value & 0xff;
    }

    /* ------------------------------------------------------------------ *
     *  Intel E28F008SA command protocol (ANNE FlashChip, GPL)            *
     * ------------------------------------------------------------------ */

    private volatile boolean flashDirty;

    public boolean flashDirty() {
        return flashDirty;
    }

    public void clearFlashDirty() {
        flashDirty = false;
    }

    /**
     * Persists both flash chips (flash0 then flash1) like the real non-volatile chips; the next
     * power-on restores exactly this machine state (installed OS, user settings, system data).
     */
    public void saveFlash(java.nio.file.Path file) throws java.io.IOException {
        byte[] all = new byte[flash0.length + flash1.length];
        System.arraycopy(flash0, 0, all, 0, flash0.length);
        System.arraycopy(flash1, 0, all, flash0.length, flash1.length);
        java.nio.file.Files.write(file, all);
        flashDirty = false;
    }

    public boolean loadFlash(java.nio.file.Path file) {
        try {
            byte[] all = java.nio.file.Files.readAllBytes(file);
            if (all.length < flash0.length + flash1.length) {
                return false;
            }
            System.arraycopy(all, 0, flash0, 0, flash0.length);
            System.arraycopy(all, flash0.length, flash1, 0, flash1.length);
            flashDirty = false;
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    private int fetch(int chip, int addr) {
        byte[] m = chip == 0 ? flash0 : flash1;
        switch (fmode[chip]) {
            case FM_NORMAL:
            case FM_ERASE1:
                return m[addr] & 0xff;
            case FM_READID:
                return (addr & 1) != 0 ? 0xA2 : 0x89; // Intel, 28F008SA
            case FM_WRBYTE2:
            case FM_READSTAT:
            case FM_ERASE2:
            case FM_ERSUSP:
            case FM_ERSUSP2:
                return fstat[chip];
            default:
                return 0xff;
        }
    }

    private void store(int chip, int addr, int b) {
        byte[] m = chip == 0 ? flash0 : flash1;
        switch (fmode[chip]) {
            case FM_NORMAL:
                if (b == 0xFF) {
                    fmode[chip] = FM_NORMAL;
                    return;
                }
                if (b == 0x90) {
                    fmode[chip] = FM_READID;
                    return;
                }
                if (b == 0x70) {
                    fmode[chip] = FM_READSTAT;
                    return;
                }
                if (b == 0x50) {
                    fstat[chip] = 0;
                    return;
                }
                if (b == 0x20) {
                    feraddr[chip] = addr;
                    fmode[chip] = FM_ERASE1;
                    return;
                }
                if (b == 0x40 || b == 0x10) {
                    fwraddr[chip] = addr;
                    fmode[chip] = FM_WRBYTE1;
                    return;
                }
                return;
            case FM_WRBYTE2:
                if (b == 0x40 || b == 0x10) {
                    fwraddr[chip] = addr;
                    fmode[chip] = FM_WRBYTE1;
                    return;
                }
                /* fall through */
            case FM_READID:
            case FM_READSTAT:
            case FM_ERSUSP2:
                if (b == 0xFF) {
                    fmode[chip] = FM_NORMAL;
                }
                return;
            case FM_ERASE1:
                if (addr == feraddr[chip] && b == 0xD0) {
                    fmode[chip] = FM_ERASE2;
                    int base = addr & ~0xFFFF;
                    Arrays.fill(m, base, Math.min(base + 0x10000, m.length), (byte) 0xff);
                    fstat[chip] |= 0x80; // done
                    flashDirty = true;
                    return;
                }
                fmode[chip] = FM_NORMAL;
                break;
            case FM_ERASE2:
                if (b == 0xB0) {
                    fmode[chip] = FM_ERSUSP;
                } else if (b == 0xFF) {
                    fmode[chip] = FM_NORMAL;
                }
                break;
            case FM_ERSUSP:
                if (b == 0xD0) {
                    fmode[chip] = FM_ERASE2;
                } else if (b == 0xFF) {
                    fmode[chip] = FM_NORMAL;
                } else if (b == 0x70) {
                    fmode[chip] = FM_ERSUSP2;
                    fstat[chip] |= 0x80;
                    fstat[chip] &= ~0x40;
                }
                break;
            case FM_WRBYTE1:
                if (addr == fwraddr[chip]) {
                    m[addr] = (byte) b;
                    flashDirty = true;
                }
                fstat[chip] |= 0x80; // done
                fmode[chip] = FM_WRBYTE2;
                break;
            default:
                fmode[chip] = FM_NORMAL;
                break;
        }
    }
}
