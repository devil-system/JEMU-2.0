/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MOS 6509: NMOS 6502 instruction set with separate LDA/STA (zp),Y data bank.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

/**
 * MOS 6509: NMOS 6502 instruction set with separate LDA/STA (zp),Y data bank. The memory device
 * interprets bit 20 as an indirect-bank bus access.
 */
public class MC6509 extends MC6502 {
    public static final int INDIRECT_ACCESS = 0x100000;

    public MC6509(long clock) {
        super(clock);
        setName("MC6509");
    }

    @Override
    protected int loadAccumulatorIndirectY() {
        int zp = fetch(), lo = readByte(zp), hi = readByte((zp + 1) & 255);
        int base = lo | (hi << 8), address = (base + Y) & 65535;
        if ((base & 0xff00) != (address & 0xff00)) readByte((base & 0xff00) | (address & 255));
        return readByte(address | INDIRECT_ACCESS);
    }

    @Override
    protected void storeAccumulatorIndirectY() {
        writeByte(indywr() | INDIRECT_ACCESS, A);
    }
}
