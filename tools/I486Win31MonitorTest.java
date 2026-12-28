/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks VM86 interrupt returns and I/O trapping used by Windows 3.1 monitors.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import jemu.core.device.memory.Memory;

/**
 * Independent architectural regressions for Windows 3.1 VMM-style returns and port trapping. No
 * Windows code, firmware, or disk image is required.
 */
public final class I486Win31MonitorTest {
    private static int checks, failures;

    private static final class Ram extends Memory {
        final byte[] data = new byte[1 << 20];

        Ram() {
            super("VMM regression RAM", 1 << 20);
        }

        public int readByte(int a) {
            return data[a & (data.length - 1)] & 255;
        }

        public int writeByte(int a, int v) {
            data[a & (data.length - 1)] = (byte) v;
            return v;
        }
    }

    private static final class CPU extends I486 {
        final boolean model386;
        final Ram ram = new Ram();
        int faultAt = -1;

        CPU(boolean model386) {
            super(33000000);
            this.model386 = model386;
            setMemoryDevice(ram);
            inProtectedMode = true;
            cr0 = 1;
            pagingEnabled = false;
            eflags = 2;
            cpl = 0;
            cs = 8;
            ss = 16;
            csBase = ssBase = 0;
            csLimit = ssLimit = -1;
            csDesc = ssDesc = 0;
            defaultOperandSize32 = defaultAddressSize32 = stackSize32 = true;
            operandSize32 = true;
            esp = 0x8000;
            eip = 0x456;
        }

        protected boolean supports486Extensions() {
            return !model386;
        }

        protected boolean hasSupervisorWriteProtection() {
            return !model386;
        }

        protected int readMem32(int seg, int offset) {
            if (seg == SEG_SS && offset == faultAt) {
                cr2 = ssBase + offset;
                throw new CpuException(EXC_PAGE_FAULT, 0);
            }
            return super.readMem32(seg, offset);
        }

        void frame(int ip, int flags) {
            int[] words = {ip, 0x1234, flags, 0x76543210, 0x2000, 0x3000, 0x4000, 0x5000, 0x6000};
            for (int i = 0; i < words.length; i++) ram.writeMemoryDword(esp + i * 4, words[i]);
        }

        void iret() {
            opIRET();
        }

        void bitmap(int base, int limit) {
            trSelector = 24;
            trBase = base;
            trLimit = limit;
            trType = 11;
            ram.writeMemoryWord(base + 0x66, 0x68);
            eflags = FLAG_VM | 0x3000 | 2;
            cpl = 3;
        }

        void io(int port, int size) {
            checkIOPermission(port, size);
        }
    }

    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }

    private static void fault(int vector, Runnable action) {
        try {
            action.run();
            throw new AssertionError("Expected fault " + vector);
        } catch (I486Base.CpuException e) {
            check(e.vector == vector && e.errorCode == 0, "fault vector/error code");
        }
    }

    private static void run(String name, Runnable action) {
        try {
            action.run();
        } catch (AssertionError e) {
            failures++;
            System.err.println("FAIL " + name + ": " + e.getMessage());
        } catch (I486Base.CpuException e) {
            failures++;
            System.err.println("FAIL " + name + ": unexpected fault " + e.vector);
        }
    }

    public static void main(String[] args) {
        for (boolean old : new boolean[] {true, false}) {
            String model = old ? "386 " : "486 ";
            run(
                    model + "full VM86 frame",
                    () -> {
                        CPU c = new CPU(old);
                        c.frame(0x5678, I486Base.FLAG_VM | 0x3202);
                        c.iret();
                        check(
                                c.eip == 0x5678 && c.cs == 0x1234 && c.csBase == 0x12340,
                                "VM86 code segment");
                        check(
                                c.esp == 0x76543210 && c.ss == 0x2000 && c.ssBase == 0x20000,
                                "VM86 stack");
                        check(
                                c.es == 0x3000
                                        && c.ds == 0x4000
                                        && c.fs == 0x5000
                                        && c.gs == 0x6000,
                                "VM86 data segments");
                        check(
                                c.cpl == 3
                                        && !c.stackSize32
                                        && !c.defaultOperandSize32
                                        && !c.defaultAddressSize32,
                                "VM86 defaults");
                    });
            run(
                    model + "monitor frame page fault",
                    () -> {
                        CPU c = new CPU(old);
                        c.frame(0x5678, I486Base.FLAG_VM | 0x3202);
                        c.faultAt = c.esp + 32;
                        fault(14, c::iret);
                        check(
                                c.esp == 0x8000
                                        && c.eip == 0x456
                                        && c.cs == 8
                                        && c.ss == 16
                                        && c.eflags == 2
                                        && c.cpl == 0,
                                "a fault reading the last frame word must not partially enter VM86");
                        check(
                                c.es == 0 && c.ds == 0 && c.fs == 0 && c.gs == 0,
                                "data registers changed on frame fault");
                    });
            run(
                    model + "monitor target limit",
                    () -> {
                        CPU c = new CPU(old);
                        c.frame(0x10000, I486Base.FLAG_VM | 0x3202);
                        fault(13, c::iret);
                        check(
                                c.esp == 0x8000 && c.cpl == 0,
                                "invalid target changed monitor state");
                    });
            run(
                    model + "VM86 target limit",
                    () -> {
                        CPU c = new CPU(old);
                        c.bitmap(0x1000, 0x2068);
                        c.stackSize32 = false;
                        c.frame(-1, 0x202);
                        fault(13, c::iret);
                        check(
                                c.esp == 0x8000 && c.cs == 8 && c.eip == 0x456,
                                "invalid VM86 target must not truncate to FFFF");
                    });
            run(
                    model + "VM86 IRETD flags",
                    () -> {
                        CPU c = new CPU(old);
                        c.bitmap(0x1000, 0x2068);
                        c.stackSize32 = false;
                        c.frame(
                                0x5678,
                                I486Base.FLAG_RF | I486Base.FLAG_AC | I486Base.FLAG_ID | 0x202);
                        c.iret();
                        check(
                                (c.eflags & (I486Base.FLAG_VM | I486Base.FLAG_IOPL))
                                        == (I486Base.FLAG_VM | 0x3000),
                                "VM/IOPL changed");
                        check((c.eflags & I486Base.FLAG_RF) != 0, "IRETD lost RF");
                        check(
                                (c.eflags & (I486Base.FLAG_AC | I486Base.FLAG_ID))
                                        == (old ? 0 : I486Base.FLAG_AC | I486Base.FLAG_ID),
                                "model-specific high flags");
                    });
            run(
                    model + "TSS at linear zero",
                    () -> {
                        CPU c = new CPU(old);
                        c.bitmap(0, 0x2068);
                        c.io(0x3ce, 1);
                        c.ram.writeByte(0x68 + (0x3ce >>> 3), 1 << (0x3ce & 7));
                        fault(13, () -> c.io(0x3ce, 1));
                    });
            run(
                    model + "bitmap terminator",
                    () -> {
                        CPU c = new CPU(old);
                        c.bitmap(0x1000, 0x2068);
                        c.ram.writeByte(c.trBase + 0x2068, 255);
                        c.io(0xffff, 1);
                        fault(13, () -> c.io(0xffff, 2));
                        fault(13, () -> c.io(0xfffd, 4));
                        c.ram.writeByte(c.trBase + 0x2068, 0);
                        c.io(0xffff, 2);
                        c.trLimit = 0x2067;
                        fault(13, () -> c.io(0xffff, 2));
                    });
        }
        if (failures != 0)
            throw new AssertionError(failures + " failed groups (" + checks + " checks)");
        System.out.println(
                "PASS " + checks + " Windows VMM-style IRET/IO bitmap checks on 386 and 486");
    }
}
