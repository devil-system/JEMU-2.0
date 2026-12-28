/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Rewrites only the driver block; guest AmigaDOS performs all disk I/O.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
/** Rewrites only the driver block; guest AmigaDOS performs all disk I/O. */
final class AmigaHostInstaller {
    static final String BEGIN = "; BEGIN JEMUHOST", END = "; END JEMUHOST";

    static byte[] startup(byte[] original, boolean install) throws IOException {
        String text = new String(original, StandardCharsets.ISO_8859_1),
                newline = text.contains("\r\n") ? "\r\n" : "\n";
        StringBuilder clean = new StringBuilder();
        boolean inside = false;
        int offset = 0;
        while (offset < text.length()) {
            int finish = text.indexOf('\n', offset);
            finish = finish < 0 ? text.length() : finish + 1;
            String raw = text.substring(offset, finish), line = raw.trim();
            offset = finish;
            if (line.equals(BEGIN)) {
                if (inside) throw new IOException("Nested JEMUHOST startup marker");
                inside = true;
                continue;
            }
            if (line.equals(END)) {
                if (!inside) throw new IOException("Unmatched JEMUHOST startup marker");
                inside = false;
                continue;
            }
            if (!inside && !line.matches("(?i)(?:C:|SYS:C/)?JEMUHOST(?:\\s+>NIL:)?"))
                clean.append(raw);
        }
        if (inside)
            throw new IOException("Incomplete JEMUHOST startup block; startup was not changed");
        if (!install) return clean.toString().getBytes(StandardCharsets.ISO_8859_1);
        String block =
                BEGIN
                        + newline
                        + "IF EXISTS SYS:C/JEMUHOST"
                        + newline
                        + "  RUN >NIL: SYS:C/JEMUHOST"
                        + newline
                        + "ENDIF"
                        + newline
                        + END
                        + newline;
        byte[] result = (block + clean).getBytes(StandardCharsets.ISO_8859_1);
        if (result.length >= 32768)
            throw new IOException("Startup-Sequence too large for installer");
        return result;
    }
    /** Generates a native CLI installer/uninstaller, requiring only dos.library. */
    static byte[] executable(boolean install) {
        AmigaHostDriver.Code c = new AmigaHostDriver.Code();
        c.w(0x48e7, 0x7ffe, 0x2c78, 4);
        c.lea(1, "dos");
        c.w(0x7000);
        c.call(-552);
        c.w(0x4a80);
        c.branch(0x6700, "error");
        c.w(0x2a40);
        c.w(0x203c);
        c.l(131072);
        c.w(0x223c);
        c.l(0x10001);
        c.call(-198);
        c.w(0x4a80);
        c.branch(0x6700, "closedos");
        c.w(0x2440, 0x2c4d);
        // Refuse to overwrite leftovers from an interrupted transaction.
        for (String name : new String[] {"new", "rollback"}) {
            c.lea(0, name);
            c.w(0x2208, 0x243c);
            c.l(1005);
            c.call(-30);
            c.w(0x4a80);
            c.branch(0x6600, "closeexisting");
        }
        c.lea(0, "startup");
        c.w(0x2208, 0x243c);
        c.l(1005);
        c.call(-30);
        c.w(0x4a80);
        c.branch(0x6700, "free");
        c.w(0x2a00, 0x2205, 0x240a, 0x263c);
        c.l(32768);
        c.call(-42);
        c.w(0x2c00, 0x2205);
        c.call(-36);
        c.w(0x4a86);
        c.branch(0x6b00, "free");
        c.w(0x0c86);
        c.l(32768);
        c.branch(0x6c00, "free");
        c.trap(install ? 6 : 7);
        c.w(0x4a80);
        c.branch(0x6700, "free");
        // Keep the first pre-install/pre-uninstall backup, never replace it.
        c.lea(0, "backup");
        c.w(0x2208, 0x243c);
        c.l(1005);
        c.call(-30);
        c.w(0x4a80);
        c.branch(0x6700, "makebackup");
        c.w(0x2200);
        c.call(-36);
        c.branch(0x6000, "backedup");
        c.label("makebackup");
        c.lea(0, "backup");
        c.w(0x2208, 0x240a, 0x2606);
        c.branch(0x6100, "writefile");
        c.w(0x4a80);
        c.branch(0x6600, "backedup");
        c.lea(0, "backup");
        c.w(0x2208);
        c.call(-72);
        c.branch(0x6000, "free");
        c.label("backedup");
        if (install) {
            c.lea(0, "driver");
            c.w(0x2208, 0x240a, 0x0682);
            c.l(65536);
            c.w(0x2607);
            c.branch(0x6100, "writefile");
            c.w(0x4a80);
            c.branch(0x6700, "free");
        }
        c.lea(0, "new");
        c.w(0x2208, 0x240a, 0x0682);
        c.l(32768);
        c.w(0x2604);
        c.branch(0x6100, "writefile");
        c.w(0x4a80);
        c.branch(0x6700, "deletenew");
        // Atomic name changes after the replacement has been fully written/closed.
        c.lea(0, "startup");
        c.w(0x2208);
        c.lea(0, "rollback");
        c.w(0x2408);
        c.call(-78);
        c.w(0x4a80);
        c.branch(0x6700, "deletenew");
        c.lea(0, "new");
        c.w(0x2208);
        c.lea(0, "startup");
        c.w(0x2408);
        c.call(-78);
        c.w(0x4a80);
        c.branch(0x6700, "undo");
        c.lea(0, "rollback");
        c.w(0x2208);
        c.call(-72);
        if (!install) {
            c.lea(0, "driver");
            c.w(0x2208);
            c.call(-72);
            c.w(0x4a80);
            c.branch(0x6600, "removed");
            c.lea(0, "driver");
            c.w(0x2208, 0x243c);
            c.l(1005);
            c.call(-30);
            c.w(0x4a80);
            c.branch(0x6600, "closeexisting");
            c.label("removed");
        }
        c.w(0x7800);
        c.branch(0x6000, "release");
        c.label("undo");
        c.lea(0, "rollback");
        c.w(0x2208);
        c.lea(0, "startup");
        c.w(0x2408);
        c.call(-78);
        c.label("deletenew");
        c.lea(0, "new");
        c.w(0x2208);
        c.call(-72);
        c.branch(0x6000, "free");
        c.label("closeexisting");
        c.w(0x2200);
        c.call(-36);
        c.label("free");
        c.w(0x7814);
        c.label("release");
        c.w(0x2c78, 4, 0x224a, 0x203c);
        c.l(131072);
        c.call(-210);
        c.w(0x224d);
        c.call(-414);
        c.w(0x2004);
        c.branch(0x6000, "return");
        c.label("closedos");
        c.w(0x224d, 0x2c78, 4);
        c.call(-414);
        c.label("error");
        c.w(0x7014);
        c.label("return");
        c.w(0x4cdf, 0x7ffe, 0x4e75);
        // writefile(D1=name, D2=data, D3=length) returns D0=true only for a complete write.
        c.label("writefile");
        c.w(0x48e7, 0x7ffe, 0x2642, 0x2803, 0x243c);
        c.l(1006);
        c.call(-30);
        c.w(0x4a80);
        c.branch(0x6700, "writeerror");
        c.w(0x2a00, 0x2205, 0x240b, 0x2604);
        c.call(-48);
        c.w(0xb084, 0x57c4, 0x0284);
        c.l(255);
        c.w(0x2205);
        c.call(-36);
        c.w(0x2004);
        c.branch(0x6000, "writereturn");
        c.label("writeerror");
        c.w(0x7000);
        c.label("writereturn");
        c.w(0x4cdf, 0x7ffe, 0x4e75);
        c.label("dos");
        c.string("dos.library");
        c.label("startup");
        c.string("SYS:S/Startup-Sequence");
        c.label("backup");
        c.string("SYS:S/Startup-Sequence." + (install ? "JH-install" : "JH-remove"));
        c.label("new");
        c.string("SYS:S/Startup-Sequence.JH-new");
        c.label("rollback");
        c.string("SYS:S/Startup-Sequence.JH-rollback");
        c.label("driver");
        c.string("SYS:C/JEMUHOST");
        return AmigaHostDriver.hunk(c.bytes());
    }
}
