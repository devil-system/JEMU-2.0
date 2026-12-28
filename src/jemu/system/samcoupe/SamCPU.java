/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      SAM's 6 MHz Z80B with machine-specific bus timing.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.samcoupe;

import jemu.core.cpu.Z80;

/**
 * SAM's 6 MHz Z80B with machine-specific bus timing. The B speed grade uses the Z80 instruction
 * set; the SAM ASIC supplies the memory and I/O wait states. Paging and raster state stay in
 * SamCoupe.
 */
final class SamCPU extends Z80 {
    private final SamCoupe machine;

    SamCPU(SamCoupe machine) {
        super(SamCoupe.CLOCK_HZ);
        this.machine = machine;
    }

    @Override
    protected int fetchOpCode() {
        cycle(machine.memoryWaitStates(getPC()));
        return super.fetchOpCode();
    }

    @Override
    protected int fetchByte() {
        cycle(machine.memoryWaitStates(getPC()));
        return super.fetchByte();
    }

    @Override
    protected int readMemory(int address) {
        cycle(machine.memoryWaitStates(address));
        return super.readMemory(address);
    }

    @Override
    protected int writeMemory(int address, int value) {
        cycle(machine.memoryWaitStates(address));
        return super.writeMemory(address, value);
    }

    // Device's generic word helpers use raw readByte/writeByte accesses.
    // CPU instructions (POP/RET, LD rr,(nn), IM2, etc.) need two real
    // memory bus cycles, including SAM contention, even across 0xffff.
    @Override
    public int readMemoryWord(int address) {
        return readMemory(address & 0xffff) | (readMemory((address + 1) & 0xffff) << 8);
    }

    @Override
    public int writeMemoryWord(int address, int value) {
        writeMemory(address & 0xffff, value & 255);
        writeMemory((address + 1) & 0xffff, (value >>> 8) & 255);
        return value & 0xffff;
    }

    @Override
    protected int inPort(int port) {
        cycle(3);
        cycle(machine.portWaitStates(port));
        int value = in(port);
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
        return value;
    }

    @Override
    protected void outPort(int port, int value) {
        cycle(3);
        cycle(machine.portWaitStates(port));
        out(port, value);
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
    }
}
