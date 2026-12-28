/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks x86 debug exceptions, breakpoints, single stepping and resume behavior.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import jemu.core.device.memory.Memory;
/** Intel 386 PRM chapter12: debug faults versus traps, RF, TF and SS shadow. */
public class I486DebugTest {
    static class Ram extends Memory {
        byte[] data = new byte[1 << 20];

        Ram() {
            super("debug RAM", 1 << 20);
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
        Ram ram = new Ram();
        boolean model386, writeFault, nativeDelivery;
        int vector = -1, returnIP, status, returnFlags;

        CPU(boolean m) {
            super(33000000);
            model386 = m;
            setMemoryDevice(ram);
            flat();
        }

        protected boolean supports486Extensions() {
            return !model386;
        }

        protected void raiseInterrupt(int v, boolean hw) {
            if (nativeDelivery) {
                super.raiseInterrupt(v, hw);
                return;
            }
            vector = v;
            returnIP = eip;
            status = dr6;
            returnFlags = eflags;
            eflags &= ~FLAG_TF;
        }

        protected void writeMem8(int seg, int off, int val) {
            if (writeFault) throw new CpuException(EXC_PAGE_FAULT, 2);
            super.writeMem8(seg, off, val);
        }

        void flat() {
            cs = ds = es = ss = 0;
            csBase = dsBase = esBase = ssBase = 0;
            csLimit = dsLimit = esLimit = ssLimit = 65535;
            inProtectedMode = pagingEnabled = false;
            defaultOperandSize32 = defaultAddressSize32 = stackSize32 = false;
            eflags = 2;
            cr0 = 16;
            cr4 = 0;
            cpl = 0;
            esp = 0x9000;
            eip = 0x1000;
            dr0 = dr1 = dr2 = dr3 = 0;
            dr6 = 0xffff0ff0;
            dr7 = 0x400;
            vector = -1;
            inhibitInterrupt = false;
            debugSuppressNext = false;
            writeFault = false;
        }

        void code(int... bytes) {
            int at = 0x1000;
            for (int b : bytes) ram.writeByte(at++, b);
            eip = 0x1000;
            vector = -1;
        }

        void watch(int addr, int control) {
            dr0 = addr;
            dr7 = 0x501 | (control << 16);
        }
    }

    static void check(boolean b, String m) {
        if (!b) throw new AssertionError(m);
    }

    public static void main(String[] args) {
        for (boolean model : new boolean[] {true, false}) {
            CPU c = new CPU(model);
            c.code(0x66, 0x40);
            c.watch(0x1000, 0);
            c.eax = 9;
            c.step();
            check(
                    c.vector == 1
                            && c.returnIP == 0x1000
                            && c.eax == 9
                            && (c.status & 1) != 0
                            && (c.returnFlags & 0x10000) != 0,
                    "execution fault before prefix, RF in frame");
            c.vector = -1;
            c.step();
            check(
                    c.vector == -1 && c.eax == 10 && c.eip == 0x1002 && (c.eflags & 0x10000) == 0,
                    "RF suppresses one execution fault then clears");
            c.flat();
            c.code(0x90, 0x90);
            c.eflags |= 0x100;
            c.step();
            check(
                    c.vector == 1 && c.returnIP == 0x1001 && (c.status & 0x4000) != 0,
                    "TF trap after instruction");
            c.flat();
            c.code(0xf4);
            c.eflags |= 0x100;
            c.step();
            check(c.vector == 1 && !c.halted, "single-step HLT wakes for debug handler");
            c.flat();
            c.code(0x9d, 0x90);
            c.ram.writeMemoryWord(0x9000, 0x102);
            c.step();
            check(c.vector == -1, "POPF enabling TF is not immediately trapped");
            c.step();
            check(c.vector == 1 && c.returnIP == 0x1002, "first instruction after TF enable traps");
            c.flat();
            c.code(15, 0x21, 0xc0);
            c.eax = 123;
            c.dr0 = 99;
            c.dr7 |= 0x2000;
            c.step();
            check(
                    c.vector == 1
                            && c.eax == 123
                            && c.returnIP == 0x1000
                            && (c.status & 0x2000) != 0
                            && (c.dr7 & 0x2000) == 0,
                    "GD fault leaves destination unchanged and releases GD");
            c.flat();
            c.nativeDelivery = true;
            c.code(0xf1);
            c.ram.writeMemoryWord(4, 0x200);
            c.ram.writeMemoryWord(6, 0);
            c.dr7 |= 0x2000;
            c.step();
            check(c.eip == 0x200 && (c.dr7 & 0x2000) == 0, "ICEBP debug-handler entry releases GD");
            c.nativeDelivery = false;
            c.flat();
            c.code(15, 0x23, 0xf0);
            c.eax = 0;
            c.step();
            check(c.dr6 == 0xffff0ff0, "DR6 reserved readback");
            c.code(15, 0x23, 0xf8);
            c.eax = -1;
            c.step();
            check(c.dr7 == 0xffff27ff, "DR7 reserved bits");
            c.flat();
            c.code(0xc6, 6, 0, 0x20, 0x7f);
            c.watch(0x2000, 1);
            c.step();
            check(
                    c.vector == 1 && c.returnIP == 0x1005 && c.ram.readByte(0x2000) == 127,
                    "write commits before data trap");
            c.flat();
            c.code(0xa0, 0, 0x20);
            c.watch(0x2000, 1);
            c.step();
            check(c.vector == -1, "write-only breakpoint ignores reads");
            c.flat();
            c.code(0xa1, 1, 0x20);
            c.watch(0x2003, 15);
            c.step();
            check(c.vector == 1, "unaligned access overlaps aligned four-byte field");
            c.flat();
            c.code(0x90);
            c.watch(0x1000, 3);
            c.step();
            check(c.vector == -1, "instruction fetch is not a data read");
            c.flat();
            c.code(0xfe, 6, 0, 0x20);
            c.watch(0x2000, 3);
            c.writeFault = true;
            c.step();
            check(
                    c.vector == 14 && (c.dr6 & 1) == 0,
                    "write fault outranks pending read watchpoint");
            c.flat();
            c.code(0x8e, 0xd0, 0x90, 0x90);
            c.eax = 0;
            c.eflags |= 0x100;
            c.step();
            check(c.vector == -1, "MOV SS suppresses debug trap");
            c.dr0 = 0x1002;
            c.dr7 = 0x401;
            c.step();
            check(
                    c.vector == 1 && c.returnIP == 0x1003 && (c.status & 0x4000) != 0,
                    "following instruction executes under SS shadow then TF traps");
            c.flat();
            c.code(0xf3, 0xa4);
            c.ecx = 3;
            c.esi = 0x2000;
            c.edi = 0x3000;
            c.ram.writeByte(0x2000, 0x55);
            c.eflags |= 0x100;
            c.step();
            check(
                    c.vector == 1
                            && c.ecx == 2
                            && c.esi == 0x2001
                            && c.edi == 0x3001
                            && c.returnIP == 0x1000,
                    "REP single step commits one iteration and restarts prefix");
            c.flat();
            c.code(0xf3, 0xa4);
            c.ecx = 3;
            c.esi = 0x2000;
            c.edi = 0x3000;
            c.watch(0x3000, 1);
            c.step();
            check(
                    c.vector == 1 && c.ecx == 2 && c.returnIP == 0x1000,
                    "REP data trap after matching iteration");
            CPU paged = new CPU(model);
            paged.code(0xa0, 0, 0x20);
            paged.ram.writeMemoryDword(0x8000, 0x9007);
            paged.ram.writeMemoryDword(0x9004, 0x1007);
            paged.ram.writeMemoryDword(0x9008, 0x3007);
            paged.ram.writeByte(0x3000, 0x7d);
            paged.cr3 = 0x8000;
            paged.cr0 = 0x80000011;
            paged.inProtectedMode = paged.pagingEnabled = true;
            paged.cpl = 3;
            paged.eflags = 0x23002;
            paged.dr0 = 0x2000;
            paged.dr1 = 0x3000;
            paged.dr7 = 0x330505;
            paged.step();
            check(
                    paged.vector == 1 && (paged.status & 3) == 1 && (paged.eax & 255) == 0x7d,
                    "VM86 data breakpoint compares linear, not remapped physical address");
            for (int t = 0; t < 4; t++) {
                CPU task = new CPU(model);
                task.inProtectedMode = true;
                task.cr0 = 17;
                task.cs = 8;
                task.ss = 16;
                task.gdtBase = 0x200;
                task.gdtLimit = 31;
                task.ram.writeMemoryDword(0x218, 0x40000067);
                task.ram.writeMemoryDword(0x21c, 0x8900);
                task.ram.writeMemoryDword(0x4020, 0x2000);
                task.ram.writeMemoryDword(0x4024, 0x23102);
                task.ram.writeMemoryDword(0x4038, 0x8000);
                task.ram.writeMemoryWord(0x4064, t & 1);
                task.ram.writeByte(0x2000, 0x90);
                task.dr7 = t < 2 ? 0x7ff : 0x400;
                task.dr0 = task.dr1 = task.dr2 = task.dr3 = 0x5555;
                task.code(0xea, 0, 0, 0x18, 0);
                task.step();
                check(
                        (task.dr7 & 0x155) == 0 && (task.dr7 & 0x2aa) == (t < 2 ? 0x2aa : 0),
                        "task switch clears local enables/LE and retains global enables/GE");
                if ((t & 1) != 0)
                    check(
                            task.vector == 1
                                    && (task.status & 0x8000) != 0
                                    && task.returnIP == 0x2000,
                            "TSS T bit traps before first new-task instruction");
                else {
                    check(task.vector == -1, "new-task TF does not trap on task switch");
                    task.step();
                    check(
                            task.vector == 1
                                    && task.returnIP == 0x2001
                                    && (task.status & 0x4000) != 0,
                            "new-task TF traps after its first instruction");
                }
            }
            c.flat();
            c.nativeDelivery = true;
            c.code(0x40);
            c.watch(0x1000, 0);
            c.inProtectedMode = true;
            c.cr0 = 17;
            c.cs = 8;
            c.ss = 16;
            c.csDesc = 0x00cf9a000000ffffL;
            c.ssDesc = 0x00cf92000000ffffL;
            c.csLimit = c.ssLimit = -1;
            c.defaultOperandSize32 = c.defaultAddressSize32 = c.stackSize32 = true;
            c.gdtBase = 0x200;
            c.gdtLimit = 23;
            c.ram.writeMemoryDword(0x208, 0xffff);
            c.ram.writeMemoryDword(0x20c, 0xcf9a00);
            c.ram.writeMemoryDword(0x210, 0xffff);
            c.ram.writeMemoryDword(0x214, 0xcf9200);
            c.idtBase = 0x100;
            c.idtLimit = 0x10f;
            c.ram.writeMemoryDword(0x108, 0x00083000);
            c.ram.writeMemoryDword(0x10c, 0x00008e00);
            c.ram.writeByte(0x3000, 0xcf);
            c.step();
            check(
                    c.eip == 0x3000
                            && c.ram.readMemoryDword(0x8ff4) == 0x1000
                            && (c.ram.readMemoryDword(0x8ffc) & 0x10000) != 0,
                    "protected debug fault frame contains fault IP and RF");
            c.step();
            check(c.eip == 0x1000 && (c.eflags & 0x10000) != 0, "IRETD restores RF");
            c.eax = 4;
            c.step();
            check(
                    c.eax == 5 && c.eip == 0x1001 && (c.eflags & 0x10000) == 0,
                    "retry executes once after IRETD");
            c.dr7 = 0x400;
            c.eflags = 2;
            c.code(15, 11);
            c.idtLimit = 0x137;
            c.ram.writeMemoryDword(0x130, 0x00083000);
            c.ram.writeMemoryDword(0x134, 0x00008e00);
            c.esp = 0x9000;
            c.step();
            check(
                    c.eip == 0x3000 && (c.ram.readMemoryDword(0x8ffc) & 0x10000) != 0,
                    "ordinary UD fault frame also sets RF");
            c.nativeDelivery = false;
            c.flat();
            c.code(0xc6, 6, 0, 0x20, 1);
            c.watch(0x2000, 1);
            c.eflags |= 0x10100;
            c.step();
            check(
                    c.vector == 1 && (c.status & 0x4001) == 0x4001,
                    "RF does not suppress data or single-step traps");
        }
        System.out.println(
                "PASS 386/486 execution/data/GD faults, DR masks, TF/RF, SS shadow, REP and exception priority");
    }
}
