/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Ricoh 2A03 – NES/Famicom CPU (6502 without decimal mode).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// ===== Ricoh2A03.java =====
package jemu.system.nes;

import jemu.core.cpu.MC6502;

/**
 * Ricoh 2A03 – NES/Famicom CPU (6502 without decimal mode).
 *
 * <p>Changes vs. the original version handed in: - Added {@link #irq()} method so external devices
 * (FDS, APU, mappers) can signal an IRQ request. - IRQ is level-sensitive: the flag is SET by
 * callers and CLEARED when the CPU acknowledges it (reads $4030 / $4031 on FDS, etc.). The CPU
 * checks the flag at the start of every {@link #step()}.
 */
public class Ricoh2A03 extends MC6502 {

    // NMI – edge detected
    protected boolean nmiLine = false;
    protected boolean nmiPending = false;

    // IRQ – level sensitive (callers set this; cleared after service)
    protected boolean irqPending = false;

    protected NES nes;
    protected int pendingCycles = 0;
    protected long totalCycles = 0;

    public Ricoh2A03(long cyclesPerSecond) {
        super(cyclesPerSecond);
    }

    public void setNES(NES nes) {
        this.nes = nes;
    }

    // -------------------------------------------------------------------------
    // Interrupt entry points called by hardware
    // -------------------------------------------------------------------------

    /** Edge-triggered NMI (called by PPU at VBlank). */
    public void nmi() {
        nmiPending = true;
    }

    /**
     * Level-triggered IRQ. Called by FDSDiskDrive, APU frame-counter, mapper, etc. The CPU will
     * service it on the next {@link #step()} if the I flag is clear.
     */
    public void irq() {
        irqPending = true;
    }

    /** Extra cycles injected by OAM DMA. */
    public void addCycles(int cycles) {
        pendingCycles += cycles;
    }

    public long getCycles() {
        return totalCycles;
    }

    // -------------------------------------------------------------------------
    // 6502 overrides – no decimal mode
    // -------------------------------------------------------------------------

    @Override
    protected void adc(int val) {
        int cy = P & FC;
        int result = A + val + cy;
        int signed = (byte) A + (byte) val + cy;
        P = result > 0xFF ? P | FC : P & ~FC;
        P = (signed < -128 || signed > 127) ? P | FV : P & ~FV;
        setNZ(A = result & 0xFF);
    }

    @Override
    protected void sbc(int val) {
        int cy = 1 - (P & FC);
        int result = A - val - cy;
        int signed = (byte) A - (byte) val - cy;
        P = result >= 0 ? P | FC : P & ~FC;
        P = (signed < -128 || signed > 127) ? P | FV : P & ~FV;
        setNZ(A = result & 0xFF);
    }

    // -------------------------------------------------------------------------
    // Reset
    // -------------------------------------------------------------------------

    @Override
    public void reset() {
        super.reset();
        P &= ~FD; // Decimal flag always 0 on 2A03
        nmiLine = false;
        nmiPending = false;
        irqPending = false;
        pendingCycles = 0;
        totalCycles = 0;
        if (interruptPending != 0) interruptPending = 0;
    }

    // -------------------------------------------------------------------------
    // Execution
    // -------------------------------------------------------------------------

    @Override
    public void cycle() {
        cycles++;
        totalCycles++;
        if (cycleDevice != null) {
            cycleDevice.cycle();
        }
    }

    @Override
    public void step() {
        // 1. Drain DMA stall cycles
        while (pendingCycles > 0) {
            pendingCycles--;
            cycle();
        }

        // 2. NMI has highest priority (edge-triggered)
        if (nmiPending) {
            nmiPending = false;
            doNMI();
            return;
        }

        // 3. IRQ (level-triggered, only if I flag is clear)
        //    We also re-poll live sources in case irqPending was set indirectly.
        if ((P & FI) == 0 && (irqPending || liveIRQ())) {
            irqPending = false;
            doIRQ();
            return;
        }

        // 4. Normal instruction
        irqPending = false; // clear stale flag if I was set
        executeOpcode(fetch());
    }

    /**
     * Poll all IRQ sources directly (complements the pushed {@link #irq()} mechanism for sources
     * that stay high continuously).
     */
    protected boolean liveIRQ() {
        if (nes == null) return false;
        if (nes.getAPU() != null && nes.getAPU().isIRQActive()) return true;
        if (nes.getMapper() != null && nes.getMapper().isIRQActive()) return true;
        return false;
    }

    // -------------------------------------------------------------------------
    // Interrupt sequences (7-cycle handlers)
    // -------------------------------------------------------------------------

    protected void doNMI() {
        readByte(PC); // dummy
        readByte(PC); // dummy
        push((PC >> 8) & 0xFF);
        push(PC & 0xFF);
        push((P | FU) & ~FB);
        P |= FI;
        PC = memory.readByte(0xFFFA) | (memory.readByte(0xFFFB) << 8);
        cycle();
        cycle();
    }

    protected void doIRQ() {
        readByte(PC); // dummy
        readByte(PC); // dummy
        push((PC >> 8) & 0xFF);
        push(PC & 0xFF);
        push((P | FU) & ~FB);
        P |= FI;
        PC = memory.readByte(0xFFFE) | (memory.readByte(0xFFFF) << 8);
        cycle();
        cycle();
    }

    @Override
    public String toString() {
        return "Ricoh 2A03 (NES/Famicom CPU)";
    }
}
