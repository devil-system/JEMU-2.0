/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks BIOS disk-service chaining through protected-mode and VM86 callers.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import jemu.ui.Settings;
import java.lang.reflect.*;
import java.nio.file.*;
/** BIOS far-call translation must follow VM86 paging and preserve guest hooks. */
public class PC386BiosChainTest {
    static class PC extends PC486 {
        PC() {
            super("PC38633");
        }

        public void run() {}

        protected void syncProcessor(long a, long b) {}
    }

    static Field f(Object o, String n) throws Exception {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass())
            try {
                Field f = c.getDeclaredField(n);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
            }
        throw new Exception(n);
    }

    static void set(Object o, String n, int v) throws Exception {
        f(o, n).setInt(o, v);
    }

    static void flag(Object o, String n, boolean v) throws Exception {
        f(o, n).setBoolean(o, v);
    }

    static void check(boolean b, String m) {
        if (!b) throw new AssertionError(m);
    }

    public static void main(String[] args) throws Exception {
        Settings.temporaryWrites(true);
        System.setProperty("jemu.pc486.configureHardware", "false");
        PC p = new PC();
        try {
            p.initialise();
            p.setTimer(null);
            PC486CPU c = (PC486CPU) p.getProcessor();
            PC486Memory m = (PC486Memory) p.getMemory();
            byte[] disk = new byte[4 * 1024 * 1024];
            disk[446] = (byte) 128;
            disk[450] = 6;
            disk[454] = 63;
            disk[510] = 85;
            disk[511] = (byte) 170;
            int boot = 63 * 512;
            disk[boot + 24] = 63;
            disk[boot + 26] = 32;
            disk[boot + 510] = 85;
            disk[boot + 511] = (byte) 170;
            disk[2016 * 512] = 125;
            ((PC486IDEChannel) f(p, "primaryIde").get(p)).loadImage(0, disk, "logical32.img");
            int entry = 0x961f;
            m.writeMemoryWord(0x4c, entry);
            m.writeMemoryWord(0x4e, 0xf000);
            Method learn = PC486CPU.class.getDeclaredMethod("learnHardDiskBiosEntry");
            learn.setAccessible(true);
            learn.invoke(c);
            int iret = f(c, "hardDiskBiosIret").getInt(c);
            check(iret >= 0, "ROM IRET return byte");
            // First MiB identity mapping, except stack and data pages remapped above 2 MiB.
            int pd = 0x100000, pt = 0x101000;
            m.writeMemoryDword(pd, pt | 7);
            for (int i = 0; i < 256; i++) m.writeMemoryDword(pt + i * 4, (i << 12) | 7);
            m.writeMemoryDword(pt + 5 * 4, 0x205007);
            m.writeMemoryDword(pt + 6 * 4, 0x206007);
            set(c, "cr3", pd);
            set(c, "cr0", 0xfffffff1);
            flag(c, "inProtectedMode", true);
            flag(c, "pagingEnabled", true);
            set(c, "cpl", 3);
            set(c, "eflags", 0x23002);
            for (String seg : new String[] {"ds", "es", "ss"}) {
                set(c, seg, 0);
                set(c, seg + "Base", 0);
                set(c, seg + "Limit", 65535);
            }
            set(c, "cs", 0xf000);
            set(c, "csBase", 0xf0000);
            set(c, "csLimit", 65535);
            set(c, "eip", entry);
            set(c, "esp", 0x5000);
            set(c, "eax", 0x0201);
            set(c, "ebx", 0x6000);
            set(c, "ecx", 0x0101);
            set(c, "edx", 0x80);
            flag(c, "defaultOperandSize32", false);
            flag(c, "defaultAddressSize32", false);
            flag(c, "stackSize32", false);
            m.writeMemoryWord(0x205000, 0x1234);
            m.writeMemoryWord(0x205002, 0x700);
            m.writeMemoryWord(0x205004, 0x3003);
            c.step();
            check(m.readByte(0x206000) == 125, "logical32 read reaches remapped VM86 buffer");
            check(m.readByte(0x6000) == 0, "does not overwrite unmapped physical address");
            check((m.readMemoryWord(0x205004) & 1) == 0, "saved carry cleared");
            check(f(c, "eip").getInt(c) == iret, "return through actual guest IRET");
            c.step();
            check(
                    f(c, "eip").getInt(c) == 0x1234 && f(c, "cs").getInt(c) == 0x700,
                    "VM86 IRET returns to caller");
            // A VMM-patched ROM copy belongs to the guest: execute its NOP, not the host service.
            int page = (entry >>> 12), physical = 0x3f0000;
            for (int i = 0; i < 4096; i++)
                m.writeByte(physical + i, m.readByte(0xf0000 + (page << 12) + i));
            m.writeByte(physical + (entry & 4095), 0x90);
            m.writeMemoryDword(pt + (0xf0 + page) * 4, physical | 7);
            Method flush = Class.forName("jemu.core.cpu.I486Base").getDeclaredMethod("flushTLB");
            flush.setAccessible(true);
            flush.invoke(c);
            set(c, "cs", 0xf000);
            set(c, "csBase", 0xf0000);
            set(c, "eip", entry);
            set(c, "eax", 0x0800);
            set(c, "edx", 0x80);
            c.step();
            check(
                    f(c, "eax").getInt(c) == 0x0800 && f(c, "eip").getInt(c) == entry + 1,
                    "preserve VMM ROM hook");
            System.out.println(
                    "PASS logical geometry, nonidentity VM86 buffer/stack paging, carry/IRET and preservation of patched guest ROM");
        } finally {
            p.dispose();
        }
        System.exit(0);
    }
}
