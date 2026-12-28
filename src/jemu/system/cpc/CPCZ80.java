/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Z80 with the CPC's 1 MHz bus-slot timing.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import jemu.core.cpu.Z80;

/**
 * Z80 with the CPC's 1 MHz bus-slot timing.
 *
 * <p>The generic core models ordinary Z80 T states and memory/I/O WAIT edges. A real CPC
 * additionally completes instructions in whole four-T-state ASIC slots. A few instructions
 * therefore take one complete slot longer than their data-sheet timing (PUSH and LD (nn),rr are
 * prominent examples). These values are the CPC timing table used by JavaGX4000/JEMU's original
 * CPC-specific Z80. The generic core still supplies all conditional and memory-access cycles; this
 * class only pads a shorter instruction to the CPC minimum. Dynamic instructions also have to be
 * rounded after their condition has been evaluated: for example a taken DJNZ is 13 Z80 T states but
 * occupies 16 T states on a CPC. A fixed opcode minimum cannot express that distinction.
 */
public class CPCZ80 extends Z80 {

    private boolean cpcInterruptAcknowledge;
    private boolean nmiRequested;
    private java.util.function.IntPredicate expansionTrap;

    public void setExpansionTrap(java.util.function.IntPredicate trap) {
        expansionTrap = trap;
    }

    public void requestNmi() {
        nmiRequested = true;
    }

    private static final byte[] CPC_MINIMUM_SLOTS = {
        1, 3, 2, 2, 1, 1, 2, 1, 1, 3, 2, 2, 1, 1, 2, 1, 3, 3, 2, 2, 1, 1, 2, 1, 3, 3, 2, 2, 1, 1, 2,
                1,
        2, 3, 5, 2, 1, 1, 2, 1, 2, 3, 5, 2, 1, 1, 2, 1, 2, 3, 4, 2, 3, 3, 3, 1, 2, 3, 4, 2, 1, 1, 2,
                1,
        1, 1, 1, 1, 1, 1, 2, 1, 1, 1, 1, 1, 1, 1, 2, 1, 1, 1, 1, 1, 1, 1, 2, 1, 1, 1, 1, 1, 1, 1, 2,
                1,
        1, 1, 1, 1, 1, 1, 2, 1, 1, 1, 1, 1, 1, 1, 2, 1, 2, 2, 2, 2, 2, 2, 1, 2, 1, 1, 1, 1, 1, 1, 2,
                1,
        1, 1, 1, 1, 1, 1, 2, 1, 1, 1, 1, 1, 1, 1, 2, 1, 1, 1, 1, 1, 1, 1, 2, 1, 1, 1, 1, 1, 1, 1, 2,
                1,
        1, 1, 1, 1, 1, 1, 2, 1, 1, 1, 1, 1, 1, 1, 2, 1, 1, 1, 1, 1, 1, 1, 2, 1, 1, 1, 1, 1, 1, 1, 2,
                1,
        2, 3, 3, 3, 3, 4, 2, 4, 2, 3, 3, 1, 3, 5, 2, 4, 2, 3, 3, 3, 3, 4, 2, 4, 2, 1, 3, 3, 3, 1, 2,
                4,
        2, 3, 3, 6, 3, 4, 2, 4, 2, 1, 3, 1, 3, 1, 2, 4, 2, 3, 3, 1, 3, 4, 2, 4, 2, 2, 3, 1, 3, 1, 2,
                4
    };

    private static final byte[] CPC_ED_MINIMUM_SLOTS = {
        3, 3, 3, 5, 1, 3, 1, 2, 3, 3, 3, 5, 1, 3, 1, 2,
        3, 3, 3, 5, 1, 3, 1, 2, 3, 3, 3, 5, 1, 3, 1, 2,
        3, 3, 3, 5, 1, 3, 1, 4, 3, 3, 3, 5, 1, 3, 1, 4,
        3, 3, 3, 5, 1, 3, 1, 1, 3, 3, 3, 5, 1, 3, 1, 1
    };

    public CPCZ80(long cyclesPerSecond) {
        super(cyclesPerSecond);
    }

    private int minimumCycles(int address) {
        int opcode = memory.readByte(address & 0xffff) & 0xff;
        int slots = CPC_MINIMUM_SLOTS[opcode] & 0xff;
        if (opcode == 0xed) {
            int extended = memory.readByte((address + 1) & 0xffff) & 0xff;
            if (extended >= 0x40 && extended <= 0x7f) {
                slots += CPC_ED_MINIMUM_SLOTS[extended - 0x40] & 0xff;
            }
        }
        return slots << 2;
    }

    private static int completeSlot(int cycles) {
        return (cycles + 3) & ~3;
    }

    /**
     * Apply the dynamic parts of JavaGX4000's CPC timing tables. The generic Z80 core supplies
     * ordinary Z80 timings; this converts the completed instruction to CPC character slots and
     * accounts for cases whose extra slot depends on the result of the instruction.
     */
    private int completedInstructionCycles(int address, int startSP, int actualCycles) {
        int first = memory.readByte(address & 0xffff) & 0xff;
        int opcode = first;
        int cursor = (address + 1) & 0xffff;
        while (opcode == 0xdd || opcode == 0xfd) {
            opcode = memory.readByte(cursor) & 0xff;
            cursor = (cursor + 1) & 0xffff;
        }

        int target = Math.max(minimumCycles(address), completeSlot(actualCycles));

        // A taken conditional RET has two full extra CPC memory slots.  Its
        // ordinary 11T Z80 timing would otherwise merely round to 12T.
        if (first == opcode && (opcode & 0xc7) == 0xc0 && SP == ((startSP + 2) & 0xffff)) {
            target = Math.max(target, 16);
        }

        if (opcode == 0x36 && first != opcode) {
            // LD (IX/IY+d),n: the indexed internal phase occupies a slot too.
            target = Math.max(target, 24);
        }

        if (opcode == 0xed) {
            int extended = memory.readByte(cursor) & 0xff;
            if ((extended & 0xcf) == 0x43 || (extended & 0xcf) == 0x4b) {
                target = Math.max(target, 24); // LD (nn),rr / LD rr,(nn)
            } else if (extended == 0xa0 || extended == 0xa8) {
                target = Math.max(target, 20); // LDI / LDD
            } else if (extended == 0xb0 || extended == 0xb8) {
                // Repeating LDIR/LDDR is 24T; the final iteration is 20T.
                target = Math.max(target, PC == address ? 24 : 20);
            }
        }
        return target;
    }

    @Override
    protected int interruptMode0Opcode(int acknowledgedVector) {
        // CPC interrupt acknowledge hardware drives the RST 38 opcode in IM0.
        // The Plus ASIC vector is still meaningful in IM2, but must never be
        // executed as an arbitrary opcode in IM0.
        return 0xff;
    }

    @Override
    protected boolean waitAsserted() {
        // The CPC GA/ASIC owns the complete interrupt-acknowledge character
        // slot.  Re-applying the ordinary memory WAIT waveform inside that
        // slot stretches IM1 from 16T to 20T; Arnold 5 detects the resulting
        // four-T error on every interrupt.
        return !cpcInterruptAcknowledge && super.waitAsserted();
    }

    @Override
    protected void doInterrupt() {
        cpcInterruptAcknowledge = true;
        try {
            super.doInterrupt();
        } finally {
            cpcInterruptAcknowledge = false;
        }
    }

    @Override
    public void step() {
        if (nmiRequested) {
            nmiRequested = false;
            nmi();
            return;
        }
        if (!interruptExecute && !inHalt && expansionTrap != null && expansionTrap.test(PC)) {
            for (int i = 0; i < 16; i++) cycle();
            return;
        }
        boolean interrupt = interruptExecute;
        boolean instruction = !interrupt && !inHalt;
        int address = PC;
        int startSP = SP;
        // Standard Z80 acknowledge times are 13T (IM0/1) and 19T (IM2).
        // On the CPC they finish on the next complete four-T ASIC bus slot.
        int minimum = interrupt ? (IM == 2 ? 20 : 16) : 0;
        long before = cycles;
        super.step();
        if (instruction) {
            minimum = completedInstructionCycles(address, startSP, (int) (cycles - before));
        } else if (interrupt) {
            // Acknowledge can itself meet an asserted WAIT edge.  Keep the
            // following opcode fetch on a character-slot boundary even in
            // that case; otherwise every later taken JR acquires a spurious
            // fifth slot (the Arnold interrupt-period test exposes this).
            minimum = Math.max(minimum, completeSlot((int) (cycles - before)));
        }
        while ((instruction || interrupt) && cycles - before < minimum) {
            cycle();
        }
    }
}
