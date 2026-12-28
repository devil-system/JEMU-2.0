/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Amstrad PCW.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw;

import jemu.core.device.memory.Memory;

/**
 * Amstrad PCW paged RAM. The machine is organised as 16 KiB banks; F0-F3 select the read and write
 * bank for each of the four Z80 pages.
 */
public final class PCWMemory extends Memory {
    public static final int PAGE_SIZE = 0x4000;
    private final byte[] ram;
    private final boolean[] written;
    private final int bankCount;
    private final int[] readBank = new int[4];
    private final int[] writeBank = new int[4];
    private final int[] bankRegisters = new int[4];
    private int bankForce;

    public PCWMemory(int kilobytes) {
        super("PCW Memory", kilobytes * 1024);
        bankCount = kilobytes / 16;
        ram = new byte[kilobytes * 1024];
        written = new boolean[ram.length];
        reset();
    }

    @Override
    public void reset() {
        java.util.Arrays.fill(written, false);
        // Power-on map is identity: block 0 at 0000h, block 1 at 4000h,
        // block 2 at 8000h and block 3 at C000h.  The firmware relies on
        // this map while it installs the disk bootstrap and before it
        // selects the CP/M common bank explicitly.
        bankForce = 0xf0;
        for (int i = 0; i < 4; i++) {
            readBank[i] = i % bankCount;
            writeBank[i] = i % bankCount;
            bankRegisters[i] = 0x80 | i;
        }
    }

    /** Apply the value written to one of F0-F3. */
    public void writeBankRegister(int page, int value) {
        page &= 3;
        value &= 0xff;
        bankRegisters[page] = value;
        if ((value & 0x80) != 0) {
            int bank = value & (bankCount - 1);
            readBank[page] = bank;
            writeBank[page] = bank;
        } else {
            writeBank[page] = value & 0x07;
            readBank[page] = (value >> 4) & 0x07;
            // F4 locks a slot's read bank to its write bank in CPC-style
            // paging mode.  The lock is remembered for later F0-F3 writes.
            int forceBit = page == 0 ? 0x40 : page == 1 ? 0x10 : page == 2 ? 0x20 : 0x80;
            if ((bankForce & forceBit) != 0) {
                readBank[page] = writeBank[page];
            }
            readBank[page] %= bankCount;
            writeBank[page] %= bankCount;
        }
    }

    /** F4 is the read/write bank-force register on real hardware. */
    public void writeBankForce(int value) {
        bankForce = value & 0xff;
        for (int page = 0; page < 4; page++) {
            writeBankRegister(page, bankRegisters[page]);
        }
    }

    public int getReadBank(int page) {
        return readBank[page & 3];
    }

    public int getWriteBank(int page) {
        return writeBank[page & 3];
    }

    public int getBankCount() {
        return bankCount;
    }

    public byte[] getRAM() {
        return ram;
    }

    public int readPhysical(int address) {
        return ram[(address % ram.length + ram.length) % ram.length] & 0xff;
    }

    public void writePhysical(int address, int value) {
        int physical = (address % ram.length + ram.length) % ram.length;
        ram[physical] = (byte) value;
        written[physical] = true;
    }

    public boolean wasWritten(int address) {
        int physical = (address % ram.length + ram.length) % ram.length;
        return written[physical];
    }

    @Override
    public int readByte(int address) {
        address &= 0xffff;
        int page = address >>> 14;
        return ram[(readBank[page] * PAGE_SIZE) + (address & (PAGE_SIZE - 1))] & 0xff;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xffff;
        int page = address >>> 14;
        int physical = (writeBank[page] * PAGE_SIZE) + (address & (PAGE_SIZE - 1));
        ram[physical] = (byte) value;
        written[physical] = true;
        return value & 0xff;
    }

    @Override
    public void writePort(int port, int value) {
        if ((port & 0xff) >= 0xf0 && (port & 0xff) <= 0xf3) {
            writeBankRegister((port & 0xff) - 0xf0, value);
        } else if ((port & 0xff) == 0xf4) {
            writeBankForce(value);
        }
    }
}
