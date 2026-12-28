/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks Plus ASIC raster-interrupt edge timing and DMA interrupt preservation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import jemu.ui.*;
import jemu.core.device.sound.*;
import java.lang.reflect.Field;
/** Standalone Plus IRQ regression; no cartridge or system firmware required. */
public class PlusRasterTimingTest {
    static class Silent extends SoundPlayer {
        public int getSampleRate() {
            return 44100;
        }

        public void writeMono(int v) {}

        public void writeStereo(int a, int b) {}

        public void play() {}

        public void stop() {}

        public void resync() {}

        public void dispose() {}

        public long getRate() {
            return 1000;
        }

        public long getCount() {
            return 0;
        }

        public long getUpdates() {
            return 0;
        }

        public long getDeviation() {
            return 0;
        }
    }

    static class Machine extends CPCPlus {
        Machine() {
            super("GX4000");
        }

        public void run() {}

        protected void syncProcessor() {}

        public int getMode() {
            return RUN;
        }

        void silent() throws Exception {
            psg.getSoundPlayer().dispose();
            Field f = SoundDevice.class.getDeclaredField("player");
            f.setAccessible(true);
            f.set(psg, new Silent());
        }
    }

    static void check(boolean yes, String what) {
        if (!yes) throw new AssertionError(what);
    }

    public static void main(String[] args) throws Exception {
        try {
            run();
            System.exit(0);
        } catch (Throwable e) {
            e.printStackTrace();
            System.exit(1);
        }
    }

    static void run() throws Exception {
        Settings.temporaryWrites(true);
        Machine c = new Machine();
        c.silent();
        Display d = new Display();
        d.setImageSize(c.getDisplaySize(true), c.getDisplayScale(true));
        c.setDisplay(d);
        c.initialise();
        CPCPlusASIC a = c.asic;
        CRTC6845Plus r = c.crtc;
        a.setASICUnlocked(true);
        for (int width : new int[] {1, 6, 14, 16}) {
            a.reset();
            a.setASICUnlocked(true);
            r.LineCounter = 10;
            r.RasterCounter = 3;
            r.setRegister(3, 0x80 | (width & 15));
            a.priLine = 83;
            a.armRasterInterrupt();
            for (int i = 0; i < 1; i++) {
                a.tickRasterInterruptCharacter();
                check((a.activeInterrupts & 128) == 0, "PRI fired early with HSYNC width " + width);
            }
            a.tickRasterInterruptCharacter();
            check((a.activeInterrupts & 128) != 0, "PRI failed with width " + width);
        }
        a.reset();
        a.setASICUnlocked(true);
        r.LineCounter = 10;
        r.RasterCounter = 3;
        a.priLine = 83;
        a.refreshRasterInterrupt();
        check(a.activeInterrupts == 0, "rollover comparator must be clocked");
        a.tickRasterInterruptCharacter();
        check(a.activeInterrupts == 0, "rollover comparator asserted on the CRTC update clock");
        a.tickRasterInterruptCharacter();
        check((a.activeInterrupts & 128) != 0, "rollover comparator not sampled next clock");
        a.reset();
        a.setASICUnlocked(true);
        r.LineCounter = 10;
        r.RasterCounter = 3;
        r.inHSync = true;
        a.writeMiscRegister(0, 83);
        check((a.activeInterrupts & 128) != 0, "live PRI write during HSYNC must assert");
        a.setInterrupt(1);
        check(a.activeInterrupts == 0, "raster acknowledge");
        a.writeMiscRegister(0, 83);
        check(
                a.activeInterrupts == 0,
                "identical PRI write must not rearm acknowledged comparator");
        a.reset();
        a.setASICUnlocked(true);
        r.LineCounter = 10;
        r.RasterCounter = 3;
        r.inHSync = false;
        a.activeInterrupts = 0x40;
        a.interruptRequest = 0x41;
        a.updateInterruptState();
        a.priDelay = 3;
        a.writeMiscRegister(0, 84);
        check(
                c.z80.interruptPending != 0 && (a.activeInterrupts & 0x40) != 0,
                "PRI write swallowed pending DMA interrupt");
        check(a.priDelay == 0, "old PRI edge survived reprogramming");
        a.activeInterrupts |= 0x80;
        a.interruptRequest |= 0x80;
        a.r52 = 45;
        a.setModeAndROMEnable(c.memory, 0x9c);
        check(
                (a.activeInterrupts & 0x80) == 0 && a.r52 == 0,
                "RMR reset must still clear raster interrupt and divider");
        check(
                (a.activeInterrupts & 0x40) != 0 && c.z80.interruptPending != 0,
                "RMR reset must leave DMA interrupt pending");
        a.reset();
        a.setASICUnlocked(true);
        r.LineCounter = 10;
        r.RasterCounter = 3;
        a.priLine = 83;
        a.refreshRasterInterrupt();
        a.tickRasterInterruptCharacter();
        a.tickRasterInterruptCharacter();
        check((a.activeInterrupts & 128) != 0, "rollover request missing");
        a.setModeAndROMEnable(c.memory, 0x9c);
        check((a.activeInterrupts & 128) == 0, "early request reset failed");
        a.armRasterInterrupt();
        for (int i = 0; i < 2; i++) a.tickRasterInterruptCharacter();
        check(
                (a.activeInterrupts & 128) != 0,
                "later HSYNC on the same scanline must reassert PRI");
        a.setInterrupt(1);
        a.armRasterInterrupt();
        for (int i = 0; i < 2; i++) a.tickRasterInterruptCharacter();
        check((a.activeInterrupts & 128) != 0, "new HSYNC edge suppressed after acknowledge");
        a.reset();
        a.setASICUnlocked(false);
        r.inHSync = true;
        a.writeMiscRegister(0, 83);
        check(a.activeInterrupts == 0, "locked ASIC raised PRI");
        System.out.println(
                "PASS same-line HSYNC reassertion, fixed HSYNC latency, rollover phase, live PRI writes, repeated writes, DMA preservation, queued-edge cancellation, RMR reset, locked ASIC");
        c.dispose();
    }
}
