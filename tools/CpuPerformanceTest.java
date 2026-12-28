/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Exercises CPU performance optimizations and their correctness checks.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import java.util.*;
import jemu.system.n64.*;
import java.lang.reflect.*;
/**
 * Compare deterministic CPU workload signatures with the reference build. Each signature includes
 * flags/register data, guest cycles and RAM.
 */
public class CpuPerformanceTest {
    static long hash;

    static void add(long v) {
        hash = hash * 1000003 + v;
    }

    static class Ram extends jemu.core.device.memory.Memory {
        byte[] data = new byte[65536];

        Ram() {
            super("RAM", 65536);
        }

        public int readByte(int a) {
            return data[a & 65535] & 255;
        }

        public int writeByte(int a, int v) {
            data[a & 65535] = (byte) v;
            return v;
        }
    }

    static class M68000 extends MC68000 {
        M68000() {
            super(14000000);
            setMemoryDevice(new Ram());
        }

        void runTest() {
            Random r = new Random(31);
            for (int i = 0; i < 1200000; i++) {
                int n = i & 63, size = i / 64 % 3, kind = i / 192 % 2, v = r.nextInt();
                sr = i & 31;
                add((i & 512) == 0 ? shiftLeft(kind, v, n, size) : shiftRight(kind, v, n, size));
                add(sr);
            }
            Ram ram = (Ram) memory;
            for (int i = 0; i < 65536; i += 2) {
                ram.data[i] = (byte) 0xe3;
                ram.data[i + 1] = (byte) 0xa8;
            }
            for (int i = 0; i < 300000; i++) {
                d[1] = i & 63;
                d[0] = r.nextInt();
                step();
                add(d[0]);
                add(sr);
            }
            add(pc);
            add(getCycles());
            add(Arrays.hashCode(ram.data));
        }
    }

    static class M68020 extends MC68020 {
        M68020() {
            super(14000000);
            setMemoryDevice(new Ram());
        }

        void runTest() {
            Random r = new Random(31);
            for (int i = 0; i < 1200000; i++) {
                int n = i & 63, size = i / 64 % 3, kind = i / 192 % 2, v = r.nextInt();
                sr = i & 31;
                add((i & 512) == 0 ? shiftLeft(kind, v, n, size) : shiftRight(kind, v, n, size));
                add(sr);
            }
            Ram ram = (Ram) memory;
            for (int i = 0; i < 65536; i += 2) {
                ram.data[i] = (byte) 0xe3;
                ram.data[i + 1] = (byte) 0xa8;
            }
            for (int i = 0; i < 300000; i++) {
                d[1] = i & 63;
                d[0] = r.nextInt();
                step();
                add(d[0]);
                add(sr);
            }
            add(pc);
            add(getCycles());
            add(Arrays.hashCode(ram.data));
        }
    }

    static class PC extends I486 {
        PC() {
            super(50000000);
            setMemoryDevice(new Ram());
        }

        void runTest() {
            Random r = new Random(87);
            for (int i = 0; i < 1200000; i++) {
                int a = r.nextInt(), b = r.nextInt();
                eflags = i & 0x8d7;
                add(shiftRotate32(2 + ((i >>> 5) & 1), a, i & 31));
                add(eflags);
                setFlagsAdd8(a, b, a + b);
                add(eflags);
                setFlagsSub8(a, b, a - b);
                add(eflags);
                setFlagsLogic8(a);
                add(eflags);
                setFlagsAdd16(a, b, a + b);
                add(eflags);
                setFlagsSub16(a, b, a - b);
                add(eflags);
                setFlagsLogic16(a);
                add(eflags);
                setFlagsAdd32(a, b, a + b);
                add(eflags);
                setFlagsSub32(a, b, a - b);
                add(eflags);
                setFlagsLogic32(a);
                add(eflags);
            }
            Ram ram = (Ram) memory;
            cs = csBase = eip = 0;
            csLimit = 65535;
            eflags = 2;
            defaultOperandSize32 = true;
            inProtectedMode = pagingEnabled = false;
            int[] code = {0x04, 73, 0x34, 19, 0xc1, 0xd0, 19, 0xc1, 0xd8, 11, 0xeb, 0xf4};
            for (int i = 0; i < code.length; i++) ram.data[i] = (byte) code[i];
            for (int i = 0; i < 300000; i++) {
                step();
                add(eax);
                add(eflags);
            }
            add(eip);
            add(getCycles());
            add(Arrays.hashCode(ram.data));
        }
    }

    static void set(R4300i c, String k, int v) throws Exception {
        Field f = R4300i.class.getDeclaredField(k);
        f.setAccessible(true);
        f.setInt(c, v);
    }

    static void mips() throws Exception {
        N64Memory m = new N64Memory();
        R4300i c = new R4300i();
        c.setMemory(m);
        c.reset();
        Field field = R4300i.class.getDeclaredField("cop0");
        field.setAccessible(true);
        int[] cp = (int[]) field.get(c);
        Method write = R4300i.class.getDeclaredMethod("tlbWrite", int.class);
        write.setAccessible(true);
        cp[10] = 0x10000003;
        cp[5] = 0;
        cp[2] = 6;
        cp[3] = 70;
        write.invoke(c, 31);
        int[] code = {0x24210001, 0xac410000, 0x8c430000, 0x1000fffc, 0};
        for (int i = 0; i < 5; i++) m.write32(i * 4, code[i]);
        set(c, "pc", 0x10000000);
        set(c, "nextPC", 0x10000004);
        c.setRegister(2, 0x10001000);
        for (int i = 0; i < 3000000; i++) c.step();
        if (c.getRegister(3) != 600000 || c.getExceptionCount() != 0)
            throw new AssertionError(c.getState());
        add(c.getCycles());
        add(c.getProgramCounter());
        add(Arrays.hashCode(m.getRDRAM()));
        add(Arrays.hashCode(cp));
        for (int i = 0; i < 32; i++) add(c.getRegister(i));
        cp[2] = 70;
        write.invoke(c, 31);
        if (c.getInstructionWord(0x10000000) != 600000) throw new AssertionError("remap");
        cp[10]++;
        if (c.getInstructionWord(0x10000000) != 0) throw new AssertionError("asid");
        cp[10] = 0x10000003;
        cp[2] = 2;
        write.invoke(c, 31);
        if (c.getInstructionWord(0x10000000) != code[0]) throw new AssertionError("read-only");
        Method store = R4300i.class.getDeclaredMethod("write32", int.class, int.class);
        store.setAccessible(true);
        try {
            store.invoke(c, 0x10000000, 7);
            throw new AssertionError("write accepted");
        } catch (InvocationTargetException fault) {
            if (c.getLastExceptionCode() != 1 || m.read32(0) != code[0])
                throw new AssertionError("modified");
        }
        cp[10] = 0x10000003;
        cp[2] = 7;
        cp[3] = 263;
        cp[5] = 0x6000;
        write.invoke(c, 31);
        cp[10]++;
        if (c.getInstructionWord(0x10001000) != 600000)
            throw new AssertionError("global large page");
        c.reset();
        if (c.getInstructionWord(0x10000000) != 0) throw new AssertionError("stale after reset");
    }

    public static void main(String[] args) throws Exception {
        for (int j = 0; j < 4; j++)
            for (int i = 0; i < 4; i++) {
                hash = 0;
                long t = System.nanoTime();
                switch (i) {
                    case 0:
                        new M68000().runTest();
                        break;
                    case 1:
                        new M68020().runTest();
                        break;
                    case 2:
                        new PC().runTest();
                        break;
                    default:
                        mips();
                }
                long[] expected = {
                    -1673542004918558602L,
                    -1673542004918558602L,
                    -3763648260715360042L,
                    746584266962604008L
                };
                if (hash != expected[i])
                    throw new AssertionError("CPU signature changed " + i + " " + hash);
                System.out.println(
                        new String[] {"68000", "68020", "x86", "R4300i"}[i]
                                + " "
                                + hash
                                + " "
                                + (System.nanoTime() - t) / 1000000);
            }
    }
}
