/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Selects 386DX behavior and BIOS compatibility services on the shared PC
 *               platform.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

/**
 * 386DX execution with the common PC BIOS services and an external 387. The AT platform is shared
 * with PC486; this is not a specific 386 motherboard.
 */
final class PC386CPU extends PC486CPU {
    PC386CPU(long clock) {
        super(clock);
        setName("Intel 80386DX + 80387");
    }

    @Override
    protected boolean interceptHardDiskRomChains() {
        return true;
    }

    @Override
    protected boolean supportsTlbTestRegisters() {
        return true;
    }

    @Override
    protected boolean supports486Extensions() {
        return false;
    }

    @Override
    protected boolean hasSupervisorWriteProtection() {
        return false;
    }

    @Override
    protected void opCPUID() {
        rejectUnsupportedInstruction();
    }

    @Override
    protected boolean use486ShortBranchTiming() {
        return false;
    }

    @Override
    protected boolean use486RegisterIncDecTiming() {
        return false;
    }
    /**
     * Intel 386 PRM DIV/IDIV clocks; byte and word divisions must not collapse to the same latency
     * (AMI measures their difference at POST).
     */
    @Override
    protected void opGroup3_8() {
        long before = getCycles();
        super.opGroup3_8();
        finishDivision(before, 14, 19);
    }

    @Override
    protected void opGroup3_16_32() {
        long before = getCycles();
        super.opGroup3_16_32();
        finishDivision(before, operandSize32 ? 38 : 22, operandSize32 ? 43 : 27);
    }

    private void finishDivision(long before, int unsigned, int signed) {
        if (modrmReg != 6 && modrmReg != 7) return;
        // The opcode fetch already consumed one CPU clock before this handler.
        int operandClocks = modrmMod == 3 ? 0 : 3;
        int remaining =
                (modrmReg == 6 ? unsigned : signed)
                        + operandClocks
                        - 1
                        - (int) (getCycles() - before);
        if (remaining > 0) cycle(remaining);
    }

    @Override
    public void reset() {
        super.reset();
        eax = 0;
        edx = 0x0308;
        // Reserved CR0 bits read as ones on the 386, not as 486 features.
        cr0 = 0x7FFFFFF0;
        cr4 = 0;
    }

    @Override
    public void step() {
        try {
            super.step();
        } finally {
            eflags &= 0x0003FFFF;
        }
    }
}
