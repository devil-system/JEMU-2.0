/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Commodore CBM-II.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cbm2;

import java.util.Arrays;
import jemu.core.device.memory.Memory;
import jemu.core.cpu.MC6509;

/** 6509 bank 15 system map plus physically fitted RAM banks. */
public final class CBM2Memory extends Memory {
    public final byte[] ram = new byte[1 << 20], system = new byte[65536];
    final CBM2 machine;
    final int banks;
    final boolean p500;
    int execution = 15, indirect = 15;

    CBM2Memory(CBM2 m, int kb, boolean p) {
        super("CBM-II banked memory", 1 << 20);
        machine = m;
        banks = kb / 64;
        p500 = p;
        Arrays.fill(system, (byte) 255);
    }

    public void reset() {
        execution = indirect = 15;
    }

    public int readByte(int address) {
        return readBank(
                (address & MC6509.INDIRECT_ACCESS) != 0 ? indirect : execution, address & 65535);
    }

    public int writeByte(int address, int value) {
        writeBank(
                (address & MC6509.INDIRECT_ACCESS) != 0 ? indirect : execution,
                address & 65535,
                value);
        return value & 255;
    }

    public int readBank(int bank, int a) {
        a &= 65535;
        bank &= 15;
        if (a == 0) return execution;
        if (a == 1) return indirect;
        if (bank != 15)
            return bank >= 1 && bank <= banks || p500 && bank == 0
                    ? ram[(bank << 16) | a] & 255
                    : 255;
        if (a < 0x800) return ram[0xf0000 | a] & 255;
        if (a >= 0xd800 && a < 0xe000) return machine.ioRead(a);
        return system[a] & 255;
    }

    public void writeBank(int bank, int a, int value) {
        a &= 65535;
        value &= 255;
        bank &= 15;
        if (a == 0) {
            execution = value & 15;
            return;
        }
        if (a == 1) {
            indirect = value & 15;
            return;
        }
        if (bank != 15) {
            if (bank >= 1 && bank <= banks || p500 && bank == 0)
                ram[(bank << 16) | a] = (byte) value;
            return;
        }
        if (a < 0x800) ram[0xf0000 | a] = (byte) value;
        else if (a >= 0xd000 && a < 0xd800) {
            system[a] = (byte) value;
            if (p500 && a >= 0xd400) machine.vic.writeByte(a, value);
        } else if (a >= 0xd800 && a < 0xe000) machine.ioWrite(a, value);
    }

    public byte[] getRAM() {
        return ram;
    }

    public int getExecutionBank() {
        return execution;
    }

    public int getIndirectBank() {
        return indirect;
    }
}
