/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks x86 descriptor and selector validation, limits and fault propagation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import jemu.core.device.memory.Memory;
/** Architectural selector-validation regression cases, Intel 386 PRM chapter 17. */
public class I486SelectorValidationTest {
    static class Ram extends Memory {
        byte[] data = new byte[1 << 20];

        Ram() {
            super("selector test", 1 << 20);
        }

        public int readByte(int a) {
            return data[a & (data.length - 1)] & 255;
        }

        public int writeByte(int a, int v) {
            data[a & (data.length - 1)] = (byte) v;
            return v;
        }
    }

    static class CPU extends I486 {
        final boolean model386;
        Ram ram = new Ram();
        boolean descriptorFault, operandFault;

        CPU(boolean m) {
            super(33000000);
            model386 = m;
            setMemoryDevice(ram);
            flat();
        }

        protected boolean supports486Extensions() {
            return !model386;
        }

        void flat() {
            cs = ds = es = ss = 0;
            csBase = dsBase = esBase = ssBase = 0;
            csLimit = dsLimit = esLimit = ssLimit = 0xffff;
            eflags = 2;
            cr0 = 17;
            inProtectedMode = true;
            pagingEnabled = false;
            cpl = 0;
            defaultOperandSize32 = defaultAddressSize32 = stackSize32 = false;
            esp = 0x9000;
            gdtBase = 0x2000;
            gdtLimit = 0xff;
            eax = 0x12345678;
            ecx = 8;
            descriptorFault = operandFault = false;
        }

        protected int readSystemDword(int a) {
            if (descriptorFault && a >= 0x2000 && a < 0x2100)
                throw new CpuException(EXC_PAGE_FAULT, 0);
            return super.readSystemDword(a);
        }

        protected int readRM16() {
            if (operandFault) throw new CpuException(EXC_GENERAL_PROTECTION, 0);
            return super.readRM16();
        }

        void descriptor(int type, boolean gran) {
            long d = 0x3456L | (2L << 48) | ((long) (0x80 | type) << 40) | (gran ? 1L << 55 : 0);
            ram.writeMemoryDword(0x2008, (int) d);
            ram.writeMemoryDword(0x200c, (int) (d >>> 32));
        }

        void op(int... code) {
            eip = 0x1000;
            for (int x : code) ram.writeByte(eip++, x);
            eip = 0x1000;
            executeInstruction();
        }
    }

    static void check(boolean b, String m) {
        if (!b) throw new AssertionError(m);
    }

    static void fault(CPU c, int vector, int... code) {
        try {
            c.op(code);
            throw new AssertionError("missing fault " + vector);
        } catch (I486Base.CpuException e) {
            check(e.vector == vector, "fault vector " + e.vector + " expected " + vector);
        }
    }

    public static void main(String[] args) {
        for (boolean m : new boolean[] {true, false}) {
            CPU c = new CPU(m);
            for (int[] code :
                    new int[][] {
                        {15, 2, 193},
                        {15, 3, 193},
                        {15, 0, 193},
                        {15, 0, 209},
                        {15, 0, 225},
                        {15, 0, 233}
                    }) {
                c.flat();
                c.inProtectedMode = false;
                fault(c, 6, code);
                c.flat();
                c.eflags |= I486Base.FLAG_VM;
                fault(c, 6, code);
            }
            for (int type = 0; type < 32; type++) {
                c.flat();
                c.descriptor(type, true);
                c.op(15, 3, 193);
                boolean valid =
                        type >= 16
                                || type == 1
                                || type == 2
                                || type == 3
                                || type == 9
                                || type == 11;
                check(((c.eflags & 64) != 0) == valid, "LSL descriptor type " + type);
                if (valid)
                    check(
                            (c.eax & 65535) == 0x6fff,
                            "LSL16 must expand granularity before truncation");
                else check(c.eax == 0x12345678, "rejected LSL destination unchanged");
            }
            for (int[] code :
                    new int[][] {{15, 2, 193}, {15, 3, 193}, {15, 0, 225}, {15, 0, 233}}) {
                c.flat();
                c.descriptor(18, false);
                c.descriptorFault = true;
                fault(c, 14, code);
                check(
                        c.eax == 0x12345678 && c.eflags == 2,
                        "descriptor PF must preserve destination and flags");
                c.flat();
                c.operandFault = true;
                fault(c, 13, code);
                c.flat();
                c.ecx = 0;
                c.eflags |= 64;
                c.op(code);
                check((c.eflags & 64) == 0, "null selector rejected");
                c.flat();
                c.ecx = 0x100;
                c.op(code);
                check((c.eflags & 64) == 0, "out-of-table selector returns ZF=0");
            }
            c.flat();
            c.descriptor(18, true);
            c.op(0x66, 15, 3, 193);
            check(c.eax == 0x23456fff, "LSL32 expanded limit");
            if (m)
                for (int op : new int[] {0x30, 0x31, 0x32}) {
                    c.flat();
                    fault(c, 6, 15, op);
                }
        }
        System.out.println(
                "PASS 386/486 selector modes, descriptor types, granular limits, fault propagation, null/bounds and 386 Pentium-opcode rejection");
    }
}
