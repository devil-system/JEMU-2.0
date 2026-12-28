/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks LY, STAT interrupts and frame timing on Game Boy, GBC and SGB.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gbc;

import jemu.ui.Settings;

/**
 * Firmware-free regression for the LY=0 interval on physical scanline 153. Compile with JEMU.jar on
 * the classpath and run jemu.system.gbc.GbcVblankTimingTest.
 */
public final class GbcVblankTimingTest {
    private static int checks;

    private static final class Machine extends GBC {
        int frames;

        Machine(String model) {
            super(model);
            apu.getSoundPlayer().dispose();
        }

        public void run() {}

        public int event(int id) {
            if (id == FRAME_EVENT) frames++;
            return 0;
        }
    }

    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }

    private static void dots(GBCPPU ppu, int count) {
        for (int i = 0; i < count; i++) ppu.tick();
    }

    private static void test(String model) {
        Machine machine = new Machine(model);
        try {
            GBCPPU ppu = machine.ppu;
            ppu.reset();
            ppu.setCGBMode(machine.isGbc);
            ppu.setSGBMode(machine.isSgb, null);
            ppu.setSTAT(0x40); // LYC coincidence is the only enabled STAT source.
            ppu.setLYC(0);
            dots(ppu, 456 * 144);
            check(ppu.getLY() == 144 && ppu.getMode() == 1, model + " VBlank entry");
            check(machine.frames == 1, model + " one frame event at VBlank entry");
            dots(ppu, 456 * 9);
            check(ppu.getLY() == 153 && ppu.getModeClock() == 0, model + " last physical line");
            machine.memory.clearIF(GBCMemory.INT_LCD);
            dots(ppu, 3);
            check(ppu.getLY() == 153, model + " LY must still be 153 at dot 3");
            check((ppu.getSTAT() & 4) == 0, model + " no premature LYC=0 coincidence");
            check(
                    (machine.memory.getIF() & GBCMemory.INT_LCD) == 0,
                    model + " no premature STAT IRQ");
            ppu.tick();
            check(ppu.getLY() == 0 && ppu.getMode() == 1, model + " LY=0 at dot 4, still VBlank");
            check((ppu.getSTAT() & 4) != 0, model + " LYC=0 coincidence at dot 4");
            check(
                    (machine.memory.getIF() & GBCMemory.INT_LCD) != 0,
                    model + " coincidence IRQ at dot 4");
            machine.memory.clearIF(GBCMemory.INT_LCD);
            dots(ppu, 451);
            check(ppu.getLY() == 0 && ppu.getMode() == 1, model + " VBlank lasts through dot 455");
            check(machine.frames == 1, model + " no extra frame event on early LY reset");
            check(
                    (machine.memory.getIF() & GBCMemory.INT_LCD) == 0,
                    model + " no repeated coincidence edge");
            ppu.tick();
            check(
                    ppu.getModeClock() == 0 && ppu.getLY() == 0 && ppu.getMode() == 2,
                    model + " full 70224-dot frame before Mode 2");
            check(
                    (machine.memory.getIF() & GBCMemory.INT_LCD) == 0,
                    model + " no duplicate IRQ at frame boundary");
            dots(ppu, 456 * 144);
            check(machine.frames == 2 && ppu.getLY() == 144, model + " next frame unchanged");
            ppu.setLCDC(0);
            dots(ppu, 500);
            check(ppu.getLY() == 0 && ppu.getModeClock() == 0, model + " LCD-off reset");
        } finally {
            machine.dispose();
        }
    }

    public static void main(String[] args) {
        try {
            Settings.temporaryWrites(true);
            for (String model : new String[] {"GB", "GBC", "SGB"}) test(model);
            System.out.println("PASS " + checks + " LY/STAT/frame timing checks (GB, GBC, SGB)");
            System.exit(0);
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.exit(1);
        }
    }
}
