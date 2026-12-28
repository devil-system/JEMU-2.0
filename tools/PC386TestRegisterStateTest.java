/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks 386 test-register and TLB state preservation across save/load.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import jemu.ui.Settings;
import java.lang.reflect.*;
import java.nio.file.*;

public class PC386TestRegisterStateTest {
    static class PC extends PC486 {
        PC() {
            super("PC38633");
        }

        public void run() {}

        protected void syncProcessor(long a, long b) {}
    }

    public static void main(String[] args) throws Exception {
        Settings.temporaryWrites(true);
        PC p = new PC();
        try {
            p.initialise();
            p.setTimer(null);
            Object c = p.getProcessor();
            Class<?> base = Class.forName("jemu.core.cpu.I486Base");
            Method w = base.getDeclaredMethod("writeTestRegister", int.class, int.class),
                    r = base.getDeclaredMethod("readTestRegister", int.class);
            w.setAccessible(true);
            r.setAccessible(true);
            w.invoke(c, 7, 0x501c);
            w.invoke(c, 6, 0x4b40);
            PC486SaveState state = new PC486SaveState();
            state.capture(p);
            state.saveToFile("test-registers.p4s");
            p.getProcessor().reset();
            PC486SaveState.loadFromFile("test-registers.p4s").restore(p);
            w.invoke(c, 6, 0x4b41);
            if (((Integer) r.invoke(c, 7)) != 0x501c)
                throw new AssertionError("TR bank lost across saved state");
            System.out.println(
                    "PASS TR6/TR7 architectural TLB entries survive CPU reset and savestate restore");
        } finally {
            p.dispose();
        }
        System.exit(0);
    }
}
