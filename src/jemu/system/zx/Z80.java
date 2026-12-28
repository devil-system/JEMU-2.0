/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Executes Zilog Z80 instructions, flags, interrupts and bus cycles.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.zx;

/**
 * Title: JEMU Description: The Java Emulation Platform Copyright: Copyright (c) 2002 Company:
 *
 * @author
 * @version 1.0
 */
public class Z80 extends jemu.core.cpu.Z80 {

    protected Renderer renderer;
    protected boolean nmiPending = false;

    public Z80(long cyclesPerSecond) {
        super(cyclesPerSecond);
    }

    @Override
    protected int fetchOpCode() {
        interruptPending = (R & 0x40) == 0 ? 1 : 0;
        int result = super.fetchOpCode();
        if ((PC & 0x8000) != 0 && (result & 0x40) == 0) {
            if ((I & 0x40) == 0) renderer.charByte(I << 8, result);
            else renderer.hiResByte(I << 8 | (R & 0x7f) | R7);
            result = 0;
        }
        return result;
    }

    @Override
    protected void executeNormal(int opcode) {
        super.executeNormal(opcode);
        if (nmiPending) {
            nmiPending = false;
            renderer.nmi();
        }
    }

    /**
     * The shared Device word helpers perform raw accesses, without Z80 bus cycles. ZX display
     * software cycle-counts POP/RET and 16-bit transfers; keep their two three-T-state memory
     * cycles local to the ZX CPU.
     */
    @Override
    public int readMemoryWord(int address) {
        return readMemory(address & 0xffff) | (readMemory((address + 1) & 0xffff) << 8);
    }

    @Override
    public int writeMemoryWord(int address, int value) {
        writeMemory(address & 0xffff, value & 0xff);
        writeMemory((address + 1) & 0xffff, (value >>> 8) & 0xff);
        return value & 0xffff;
    }

    public void setRenderer(Renderer value) {
        renderer = value;
    }

    public void setNMIPending(boolean value) {
        nmiPending = value;
        //    if (value)
        //      System.out.println("NMI: " + cycles);
    }
}
