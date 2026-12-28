/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Selects 80386DX instruction availability and architectural behavior in the
 *               shared x86 core.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

/**
 * 80386DX architectural front end over the shared 32-bit x86 interpreter. No internal FPU: the
 * shared x87 implementation represents an attached 80387. Instruction semantics are modelled;
 * bus/prefetch timing is not cycle-exact.
 */
public class I386 extends I486 {
    public I386(long clock) {
        super(clock);
        setName("Intel 80386DX");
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
    public void reset() {
        super.reset();
        eax = 0;
        edx = 0x0308;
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
