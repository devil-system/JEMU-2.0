/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Original Atom sockets, optional DOS workspace and 16K expansion.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atom;

import java.util.Arrays;
import jemu.core.device.memory.Memory;

/** Original Atom sockets, optional DOS workspace and 16K expansion. */
public final class AtomMemory extends Memory {
    final byte[] ram = new byte[0xa000];
    private final byte[] rom = new byte[0x10000];
    private final Atom machine;
    private int ramKB = 28;

    AtomMemory(Atom machine) {
        super("Atom memory", 65536);
        this.machine = machine;
        Arrays.fill(rom, (byte) 255);
    }

    public void setROM(int base, byte[] data) {
        System.arraycopy(data, 0, rom, base, Math.min(data.length, 65536 - base));
    }

    public int getRamKB() {
        return ramKB;
    }

    public void setRamKB(int value) {
        if (value != 2 && value != 12 && value != 28 && value != 38)
            throw new IllegalArgumentException("Atom RAM: 2, 12, 28 or 38 KB");
        ramKB = value;
    }

    public boolean isRAM(int a) {
        if (a < 0x400) return true;
        if (a >= 0x8000 && a < 0x9800) return ramKB != 2 || a < 0x8400;
        if (ramKB == 38 && a < 0x8000 && !(machine.isDiskEnabled() && a >= 0xa00 && a < 0xb00))
            return true;
        if (ramKB >= 12 && a >= 0x2800 && a < 0x3c00) return true;
        if (ramKB >= 28 && a >= 0x4000 && a < 0x8000) return true;
        if (machine.isDiskEnabled() && ramKB >= 12 && a >= 0x2000 && a < 0x4000) return true;
        return false;
    }

    public int readByte(int address) {
        int a = address & 65535;
        if (machine.isDiskEnabled() && (a & 0xff00) == 0xa00) return machine.readDisk(a);
        if (a >= 0xb000 && a < 0xb400) return machine.readPPI(a);
        if (a >= 0xb800 && a < 0xbc00) return machine.via.readRegister(a & 15);
        if (isRAM(a)) return ram[a] & 255;
        if (a >= 0xc000 || (a >= 0xa000 && a < 0xb000)) return rom[a] & 255;
        return a >>> 8;
    }

    public int writeByte(int address, int value) {
        int a = address & 65535;
        value &= 255;
        if (machine.isDiskEnabled() && (a & 0xff00) == 0xa00) machine.writeDisk(a, value);
        else if (a >= 0xb000 && a < 0xb400) machine.writePPI(a, value);
        else if (a >= 0xb800 && a < 0xbc00) machine.via.writeRegister(a & 15, value);
        else if (isRAM(a)) ram[a] = (byte) value;
        return value;
    }
}
