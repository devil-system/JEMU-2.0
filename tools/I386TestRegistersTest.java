/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks 386 TR6/TR7 TLB test-register operations and address translation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import jemu.core.device.memory.Memory;

public class I386TestRegistersTest {
    static class Ram extends Memory {
        byte[] b = new byte[1 << 20];

        Ram() {
            super("TR RAM", 1 << 20);
        }

        public int readByte(int a) {
            return b[a & (b.length - 1)] & 255;
        }

        public int writeByte(int a, int v) {
            b[a & (b.length - 1)] = (byte) v;
            return v;
        }
    }

    static class CPU extends I386 {
        Ram ram = new Ram();

        CPU() {
            super(33000000);
            setMemoryDevice(ram);
            cs = ds = es = ss = 0;
            csBase = dsBase = esBase = ssBase = 0;
            csLimit = dsLimit = esLimit = ssLimit = 65535;
            eflags = 2;
            cr0 = 16;
            inProtectedMode = pagingEnabled = false;
            defaultOperandSize32 = defaultAddressSize32 = stackSize32 = false;
            esp = 0x7000;
        }

        void insn(int... code) {
            int a = 0x1000;
            for (int b : code) ram.writeByte(a++, b);
            eip = 0x1000;
            executeInstruction();
        }

        void write(int r, int v) {
            eax = v;
            insn(15, 38, 0xc0 | (r << 3));
        }

        int read(int r) {
            insn(15, 36, 0xc0 | (r << 3));
            return eax;
        }

        int query(int linear, boolean dirty, boolean user, boolean writable) {
            write(
                    6,
                    linear
                            | 0x801
                            | (dirty ? 0x400 : 0x200)
                            | (user ? 0x100 : 0x80)
                            | (writable ? 0x40 : 0x20));
            return read(7);
        }
    }

    static void check(boolean b, String m) {
        if (!b) throw new AssertionError(m);
    }

    static void fault(CPU c, int vec, int... code) {
        try {
            c.insn(code);
            throw new AssertionError("missing fault");
        } catch (I486Base.CpuException e) {
            check(e.vector == vec, "vector " + e.vector);
        }
    }

    public static void main(String[] args) {
        CPU c = new CPU();
        c.write(7, -1);
        check(c.read(7) == 0xfffff01c, "TR7 reserved bits");
        c.write(7, 0);
        c.write(6, 0xabcde01f);
        check(c.read(6) == (0xabcde01f & 0xffffffe1), "TR6 reserved bits");
        long clocks = c.getCycles();
        c.write(7, 0);
        check(c.getCycles() - clocks == 12, "MOV TR timing");
        for (int way = 0; way < 4; way++)
            for (int row = 0; row < 8; row++) {
                int linear = ((way + 1) * 8 + row) << 12, physical = (way * 8 + row + 64) << 12;
                c.write(7, physical | 16 | (way << 2));
                c.write(6, linear | 0x800 | 0x200 | 0x100 | 0x40);
                check(
                        c.query(linear, false, true, true) == (physical | 16 | (way << 2)),
                        "four-way/eight-row write/lookup");
                check(
                        (c.query(linear, false, true, false) & 16) == 0,
                        "attribute mismatch is miss");
            }
        c.write(7, 0x90010);
        c.write(6, 0x8080 | 0x200 | 0x40);
        check(
                (c.query(0x8000, false, true, true) & 16) == 0,
                "explicit way replacement removes old tag");
        c.eax = 0x12345fff;
        c.insn(15, 34, 216);
        check(c.cr3 == 0x12345000, "386 CR3 reserved low bits");
        check(
                (c.query(0x9000, false, true, true) & 16) == 0,
                "MOV CR3 clears test-bank valid tags");
        c.write(7, 0x5010);
        c.write(6, 0x4000 | 0x800 | 0x200 | 0x100 | 0x40);
        c.setA20(false);
        c.setA20(true);
        check(
                (c.query(0x4000, false, true, true) & 16) != 0,
                "A20 gate preserves architectural tags");
        c.inProtectedMode = true;
        c.cr0 = 17;
        c.cpl = 1;
        fault(c, 13, 15, 36, 240);
        c.cpl = 3;
        c.eflags = 0x23002;
        fault(c, 13, 15, 38, 248);
        c.inProtectedMode = false;
        c.cpl = 0;
        c.eflags = 2;
        fault(c, 6, 15, 36, 192);
        fault(c, 6, 15, 38, 0x30);
        c.eax = 0;
        c.insn(15, 34, 192);
        c.insn(15, 1, 240);
        check((c.cr0 & 16) == 0, "LMSW preserves 386 ET selection");
        // Ordinary page walks populate the same bank; test writes affect live translation.
        c.flushTLB();
        c.ram.writeMemoryDword(0x8000, 0x9007);
        c.ram.writeMemoryDword(0x9004, 0x1007);
        c.ram.writeMemoryDword(0x9010, 0x3007);
        c.cr3 = 0x8000;
        c.cr0 = 0x80000011;
        c.inProtectedMode = c.pagingEnabled = true;
        c.cpl = 0;
        check(c.translateAddress(0x4000) == 0x3000, "ordinary translation");
        check(
                (c.query(0x4000, false, true, true) & 0xfffff010) == 0x3010,
                "page walk visible through TR");
        c.translateAddressWrite(0x4000);
        check((c.query(0x4000, true, true, true) & 16) != 0, "dirty update visible through TR");
        c.write(7, 0x5010);
        c.write(6, 0x4000 | 0x800 | 0x200 | 0x80 | 0x20);
        check(c.translateAddress(0x4123) == 0x5123, "injected TR translation replaces cached page");
        c.cpl = 3;
        try {
            c.translateAddress(0x4000);
            throw new AssertionError("supervisor injection readable by user");
        } catch (I486Base.CpuException e) {
            check(e.vector == 14 && (e.errorCode & 5) == 5, "test entry page rights");
        }
        c.cpl = 0;
        c.translateSystemAddress(0x4000, true);
        check(c.translateAddress(0x4000) == 0x5000, "system access shares injected mapping");
        c.pagingEnabled = false;
        c.inProtectedMode = false;
        c.flushTLB();
        check((c.query(0x4000, true, false, false) & 16) == 0, "flush invalidates injected entry");
        c.cr3 = 0x8000;
        c.cr0 = 0x80000011;
        c.inProtectedMode = c.pagingEnabled = true;
        c.cpl = 0;
        for (int page = 0; page <= 32; page += 8)
            c.ram.writeMemoryDword(0x9000 + page * 4, ((page + 128) << 12) | 7);
        for (int page = 0; page < 32; page += 8) c.translateAddress(page << 12);
        check((c.query(0, false, true, true) & 16) != 0, "four colliding pages fit");
        c.translateAddress(32 << 12);
        check((c.query(0, false, true, true) & 16) == 0, "fifth colliding page evicts a way");
        c.ram.writeMemoryDword(0x9000, 0x90007);
        check(c.translateAddress(0) == 0x90000, "eviction invalidates host fast-cache mapping too");
        I486 other = new I486(33000000);
        check(
                other.normalizeControlRegister3(-1) == 0xfffff018,
                "486 CR3 preserves only PWT/PCD below page base");
        other.setMemoryDevice(c.ram);
        other.csBase = 0;
        other.eip = 0x1000;
        other.cr0 = 16;
        other.inProtectedMode = false;
        other.defaultOperandSize32 = other.defaultAddressSize32 = false;
        c.ram.writeByte(0x1000, 15);
        c.ram.writeByte(0x1001, 36);
        c.ram.writeByte(0x1002, 240);
        try {
            other.executeInstruction();
            throw new AssertionError("386 test-register protocol exposed on 486");
        } catch (I486Base.CpuException e) {
            check(e.vector == 6, "486 test-model boundary");
        }
        System.out.println(
                "PASS TR6/TR7 ways/rows, attributes, privilege, CR3/A20/ET, normal walk, live injection and page rights");
    }
}
