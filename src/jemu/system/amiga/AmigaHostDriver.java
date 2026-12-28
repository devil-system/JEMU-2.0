/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Small original 68000 bridge program and message loop, shared by KS 1.3 and 3.x.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.io.*;
import java.util.*;
/** Small original 68000 bridge program and message loop, shared by KS 1.3 and 3.x. */
final class AmigaHostDriver {
    static final class Code {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Map<String, Integer> labels = new HashMap<>();
        List<String> refs = new ArrayList<>();
        List<Integer> fixes = new ArrayList<>();

        void w(int... values) {
            for (int v : values) {
                out.write(v >>> 8 & 255);
                out.write(v & 255);
            }
        }

        void l(int v) {
            w(v >>> 16, v);
        }

        void label(String s) {
            labels.put(s, out.size());
        }

        void relative(String s) {
            refs.add(s);
            fixes.add(out.size());
            w(0);
        }

        void branch(int op, String s) {
            w(op);
            relative(s);
        }

        void lea(int reg, String s) {
            w(0x41fa | (reg << 9));
            relative(s);
        }

        void call(int lvo) {
            w(0x4eae, lvo);
        }

        void trap(int op) {
            w(0x23fc);
            l(0x30000 | op);
            l(0xf40000);
        }

        void string(String s) {
            try {
                out.write(s.getBytes("ISO-8859-1"));
                out.write(0);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            if ((out.size() & 1) != 0) out.write(0);
        }

        byte[] bytes() {
            byte[] b = out.toByteArray();
            for (int i = 0; i < refs.size(); i++) {
                int p = fixes.get(i), v = labels.get(refs.get(i)) - p;
                if (v < Short.MIN_VALUE || v > Short.MAX_VALUE)
                    throw new IllegalStateException("branch range");
                b[p] = (byte) (v >>> 8);
                b[p + 1] = (byte) v;
            }
            return b;
        }
    }

    static byte[] handler() {
        Code c = new Code();
        c.w(0x2c78, 4, 0x227c);
        c.l(0);
        c.call(-294); // FindTask(NULL)
        c.w(0x2040, 0x49e8, 92); // a4=process MsgPort
        // A DOS device alone is usable in a Shell but does not produce a Workbench
        // disk icon. Register a separate volume from the handler itself, so existing
        // HDD-installed versions of JEMUHOST also get this fix from the current JAR.
        c.lea(1, "dos");
        c.w(0x7000);
        c.call(-552);
        c.w(0x4a80);
        c.branch(0x6700, "loop");
        c.w(0x2640);
        c.trap(8);
        c.w(0x2a41, 0x2c4b, 0x0c6e, 37, 20);
        c.branch(0x6500, "legacyvolume");
        c.w(0x720e);
        c.call(-654); // LockDosList(WRITE|VOLUMES|DEVICES)
        c.w(0x220d);
        c.call(-678);
        c.w(0x2e00, 0x720e);
        c.call(-660);
        c.branch(0x6000, "volumeadded");
        c.label("legacyvolume");
        c.w(0x2c78, 4);
        c.call(-132);
        c.trap(9);
        c.w(0x2e00);
        c.call(-138); // KS 1.x Forbid/list insertion/Permit
        c.label("volumeadded");
        c.w(0x224b, 0x2c78, 4);
        c.call(-414);
        c.trap(12);
        c.w(0x4a87);
        c.branch(0x6700, "loop");
        // Tell input.device about the new disk, including when Workbench is already
        // running. Use a private signal/port and synchronously close the request.
        c.w(0x70ff);
        c.call(-330);
        c.w(0x4a80);
        c.branch(0x6b00, "loop");
        c.w(0x2c00);
        c.trap(10);
        c.call(-444);
        c.w(0x4a80);
        c.branch(0x6600, "freesignal");
        c.trap(11);
        c.call(-456);
        c.trap(11);
        c.call(-450);
        c.label("freesignal");
        c.w(0x2006);
        c.call(-336);
        c.label("loop");
        c.w(0x204c);
        c.call(-384);
        c.w(0x204c);
        c.call(-372);
        c.w(0x4a80);
        c.branch(0x6700, "loop");
        c.w(0x2640, 0x246b, 10); // a3=message a2=packet
        c.trap(3);
        c.w(0x206a, 4, 0x254c, 4, 0x224b);
        c.call(-366);
        c.branch(0x6000, "loop");
        c.label("dos");
        c.string("dos.library");
        byte[] result = c.bytes();
        if (result.length > 0x1f8)
            throw new IllegalStateException("Host handler overlaps its data");
        return result;
    }

    static byte[] executable() {
        Code c = new Code();
        c.w(0x48e7, 0x7ffe, 0x2c78, 4); // preserve d1-d7/a0-a6
        c.lea(1, "dos");
        c.w(0x7000);
        c.call(-552);
        c.w(0x4a80);
        c.branch(0x6700, "error");
        c.w(0x2a40); // a5=dosBase
        c.lea(1, "expansion");
        c.w(0x7000);
        c.call(-552);
        c.w(0x4a80);
        c.branch(0x6700, "closedos");
        c.w(0x2840); // a4=expansionBase
        c.w(0x203c);
        c.l(65536);
        c.w(0x223c);
        c.l(0x10001);
        c.call(-198);
        c.w(0x4a80);
        c.branch(0x6700, "closeexpansion");
        c.w(0x2440); // a2=public allocation
        c.trap(1);
        c.w(0x4a80);
        c.branch(0x6700, "free");
        c.w(0x2c4d);
        c.call(-138); // CreateProc(name,priority,seglist,stack)
        c.w(0x4a80);
        c.branch(0x6700, "free");
        c.trap(2); // native node task binding
        c.w(0x2c4c, 0x7080, 0x7200, 0x41ea, 0x280);
        c.call(-150);
        c.trap(4); // AddDosNode(-128,0,node)
        c.w(0x2600); // save result d3
        c.w(0x224c, 0x2c78, 4);
        c.call(-414);
        c.w(0x224d);
        c.call(-414);
        c.w(0x7000, 0x4a83);
        c.branch(0x6600, "return");
        c.w(0x7014);
        c.branch(0x6000, "return");
        c.label("free");
        c.w(0x2c78, 4, 0x224a, 0x203c);
        c.l(65536);
        c.call(-210);
        c.label("closeexpansion");
        c.w(0x224c, 0x2c78, 4);
        c.call(-414);
        c.label("closedos");
        c.w(0x224d, 0x2c78, 4);
        c.call(-414);
        c.label("error");
        c.w(0x7014);
        c.label("return");
        c.w(0x4cdf, 0x7ffe, 0x4e75);
        c.label("dos");
        c.string("dos.library");
        c.label("expansion");
        c.string("expansion.library");
        return hunk(c.bytes());
    }

    static byte[] hunk(byte[] code) {
        int words = (code.length + 3) / 4;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            DataOutputStream out = new DataOutputStream(bytes);
            for (int v : new int[] {0x3f3, 0, 1, 0, 0, words, 0x3e9, words}) out.writeInt(v);
            out.write(code);
            while (bytes.size() % 4 != 0) out.writeByte(0);
            out.writeInt(0x3f2);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        return bytes.toByteArray();
    }
    /** Minimal non-bootable OFS driver disk; no copyrighted system files. */
    static byte[] disk() throws IOException {
        byte[] image = new byte[901120];
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(image);
        b.putInt(0, 0x444f5300);
        b.putInt(8, 880);
        int r = 880 * 512, bitmap = 881;
        b.putInt(r, 2);
        b.putInt(r + 12, 72);
        b.putInt(r + 312, -1);
        b.putInt(r + 316, bitmap);
        b.putInt(r + 508, 1);
        byte[] name = "JEMUHost".getBytes("ISO-8859-1");
        image[r + 432] = (byte) name.length;
        System.arraycopy(name, 0, image, r + 433, name.length);
        for (int block = 2; block < 1760; block++) {
            if (block == 880 || block == 881) continue;
            int bit = block - 2, off = bitmap * 512 + 4 + (bit / 32) * 4;
            b.putInt(off, b.getInt(off) | (1 << (bit % 32)));
        }
        checksum(image, r, 20);
        checksum(image, bitmap * 512, 0);
        HdfFiles fs = new HdfFiles(image);
        fs.volumes.get(0).write(880, "JEMUHOST", executable());
        fs.volumes.get(0).write(880, "InstallHost", AmigaHostInstaller.executable(true));
        fs.volumes.get(0).write(880, "UninstallHost", AmigaHostInstaller.executable(false));
        fs.volumes.get(0).write(880, "Install", installScript(true));
        fs.volumes.get(0).write(880, "Uninstall", installScript(false));
        fs.volumes
                .get(0)
                .write(
                        880,
                        "ReadMe.txt",
                        ("Boot Workbench first, then insert this disk.\nIn an Amiga Shell run: DF0:JEMUHOST\nThen: DIR HOST:\nThe configured PC folder is read-only and accessed directly.\nRun JEMUHOST again after resetting the Amiga.\n\nFor HDD installation: Execute DF0:Install\nTo uninstall: Execute DF0:Uninstall\nInstall copies the driver to SYS:C and adds a guarded startup block.\nUninstall removes that block and driver, preserving other startup edits.\nBoth keep a backup in SYS:S/. Reboot after install or removal.\n")
                                .getBytes("ISO-8859-1"));
        return image;
    }

    static byte[] installScript(boolean install) throws IOException {
        String action = install ? "InstallHost" : "UninstallHost";
        return ("; JEMU host-folder "
                        + (install ? "installation" : "removal")
                        + " for the booted SYS: drive\n"
                        + "FailAt 21\nEcho \""
                        + (install
                                ? "Installing on SYS: (booted HDD)..."
                                : "Removing JEMUHOST from SYS:...")
                        + "\"\n"
                        + "JEMUHost:"
                        + action
                        + "\nIF WARN\n Echo \"Installation/removal failed. Check free space and write protection.\"\n"
                        + " Echo \"Startup-Sequence.JH-new/JH-rollback may need recovery if present.\"\n"
                        + " Quit 20\nENDIF\nEcho \"Done. Backup retained in SYS:S/. Please reboot the Amiga.\"\n")
                .getBytes("ISO-8859-1");
    }

    private static void checksum(byte[] bytes, int p, int check) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(bytes);
        b.putInt(p + check, 0);
        int sum = 0;
        for (int i = 0; i < 512; i += 4) sum += b.getInt(p + i);
        b.putInt(p + check, -sum);
    }
}
