/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Boot commands are paced in emulated time, so pause and warp remain meaningful.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.awt.event.KeyEvent;
import java.lang.reflect.*;
import java.util.Locale;
import jemu.core.device.*;

/** Boot commands are paced in emulated time, so pause and warp remain meaningful. */
final class StartupBoot {
    private StartupBoot() {}

    static void validateName(String name) {
        if (name.indexOf('"') >= 0 || name.indexOf('\n') >= 0 || name.indexOf('\r') >= 0)
            throw new IllegalArgumentException(
                    "--boot expects a filename; use --boot-command for literal commands");
    }

    static void validateModel(ComputerDescriptor d) {
        String c = d.className.toLowerCase(Locale.ROOT);
        for (String console :
                new String[] {
                    ".jaguar.",
                    ".ngp.",
                    ".genesis.",
                    ".sms.",
                    ".snes.",
                    ".nes.",
                    ".gba.",
                    ".gbc.",
                    ".gameboy.",
                    ".atari2600.",
                    ".atari7800.",
                    ".atarilynx.",
                    ".sega.",
                    ".sg1000.",
                    ".intellivision.",
                    ".coleco.",
                    ".vectrex.",
                    ".n64."
                })
            if (c.contains(console))
                throw new IllegalArgumentException(
                        "--boot needs a keyboard/BASIC system; "
                                + d.key
                                + " boots its cartridge automatically");
        if (d.key.startsWith("GX4000"))
            throw new IllegalArgumentException(
                    "GX4000 boots its cartridge automatically; choose 6128PLUS for BASIC");
    }

    static boolean cpc(Computer c) {
        return c instanceof jemu.system.cpc.CPC || c instanceof jemu.system.cpc.CPCPlus;
    }

    static boolean commodore(Computer c) {
        return c.getBrand().toLowerCase(Locale.ROOT).contains("commodore");
    }

    static String command(Computer c, String name) {
        if (c.getName().equalsIgnoreCase("OSBORNE1") && name.equalsIgnoreCase("CPM")) return "\n";
        if (cpc(c)) return name.equalsIgnoreCase("CPM") ? "|CPM\n" : "RUN\"" + name + "\"\n";
        if (commodore(c)) return "LOAD\"" + name + "\",8,1\n";
        if (c instanceof jemu.system.bbc.BBC) return "CHAIN\"" + name + "\"\n";
        String cls = c.getClass().getName();
        if (cls.contains(".msx")) return "RUN\"" + name + "\"\n";
        if (cls.contains(".spectrum")
                || cls.contains(".next.")
                || cls.contains(".hc85.")
                || cls.contains(".cobra2.")
                || cls.contains(".zx")) return "LOAD\"" + name + "\"\n";
        // Shell-based machines accept an executable/command name directly.
        return name + "\n";
    }

    static void schedule(Computer c, String boot, String literal, double seconds) {
        Thread t =
                new Thread(
                        () -> {
                            Clock clock = new Clock(c);
                            try {
                                // The Plus system cartridge presents a menu before BASIC.
                                if (c instanceof jemu.system.cpc.CPCPlus) {
                                    clock.waitSeconds(1);
                                    key(c, KeyEvent.VK_F1, true, false);
                                    clock.waitSeconds(.12);
                                    key(c, KeyEvent.VK_F1, false, false);
                                    clock.waitSeconds(Math.max(0, seconds - 1.12));
                                } else clock.waitSeconds(seconds);
                                if (cpc(c) || commodore(c)) {
                                    double waited = 0;
                                    while (!basicReady(c)) {
                                        clock.waitSeconds(.1);
                                        if ((waited += .1) > 120)
                                            throw new IllegalStateException(
                                                    "BASIC did not become ready; boot command was not sent");
                                    }
                                }
                                String text =
                                        literal == null
                                                ? command(c, boot)
                                                : literal.replace("\\r\\n", "\n")
                                                        .replace("\\n", "\n")
                                                        .replace("\\r", "\n");
                                if (!text.endsWith("\n")) text += "\n";
                                int readyBefore = readyPosition(c);
                                type(c, text, clock);
                                System.out.println("Boot command: " + text.trim());
                                if (literal == null && commodore(c)) {
                                    // Do not feed RUN into KERNAL's tiny keyboard buffer while LOAD
                                    // is still busy.
                                    double waited = 0;
                                    while (!basicReady(c) || readyPosition(c) == readyBefore) {
                                        clock.waitSeconds(.1);
                                        if ((waited += .1) > 180) {
                                            System.err.println(
                                                    "JEMU: LOAD has not returned to READY; RUN was not injected");
                                            return;
                                        }
                                    }
                                    clock.waitSeconds(.2);
                                    type(c, "RUN\n", clock);
                                    System.out.println("Boot command: RUN");
                                }
                            } catch (InterruptedException stopped) {
                                Thread.currentThread().interrupt();
                            } catch (Exception ex) {
                                System.err.println("JEMU boot: " + ex.getMessage());
                            }
                        },
                        "JEMU startup command");
        t.setDaemon(true);
        t.start();
    }

    static int readyPosition(Computer c) {
        if (!commodore(c)) return -1;
        String cls = c.getClass().getName();
        int base =
                cls.contains(".vic20.")
                        ? 0x1e00
                        : cls.contains(".pet.") ? 0x8000 : cls.contains(".plus4.") ? 0xc00 : 0x400;
        int size = cls.contains(".vic20.") ? 506 : 1000;
        int last = -1;
        int[] ready = {18, 5, 1, 4, 25, 46};
        for (int i = 0; i < size - 5; i++) {
            boolean found = true;
            for (int j = 0; j < ready.length; j++)
                if ((c.getMemory().readByte(base + i + j) & 0x7f) != ready[j]) {
                    found = false;
                    break;
                }
            if (found) last = i;
        }
        return last;
    }

    static boolean basicReady(Computer c) {
        if (c instanceof jemu.system.c64.C64) {
            jemu.system.c64.C64Memory m = (jemu.system.c64.C64Memory) c.getMemory();
            int cursor = m.readRAM(0xd6) * 40 + m.readRAM(0xd3), ready = readyPosition(c);
            return ready >= 0 && cursor > ready && cursor - ready < 81 && m.readRAM(0xc6) == 0;
        }
        if (commodore(c)) return readyPosition(c) >= 0;
        if (cpc(c)) {
            boolean old = c.getName().startsWith("CPC464");
            int a = old ? 0xae81 : 0xae64;
            int ptr = peek(c, a) | (peek(c, a + 1) << 8);
            return ptr == 0x16f;
        }
        return true;
    }

    private static int peek(Computer c, int a) {
        return c instanceof jemu.system.cpc.CPC
                ? ((jemu.system.cpc.CPCMemory) c.getMemory()).readBaseRAM(a)
                : ((jemu.system.cpc.CPCPlusMemory) c.getMemory()).readBaseRAM(a);
    }

    private static void type(Computer c, String text, Clock clock) throws Exception {
        String method =
                c instanceof jemu.system.c64.C64 || c instanceof jemu.system.c128.C128D
                        ? "typeString"
                        : c instanceof jemu.system.iie.AppleIIe ? "autoTypeText" : "autoType";
        // VIC-20's legacy autoType writes an unchecked 10-byte buffer: use paced keys instead.
        if (!(c instanceof jemu.system.vic20.VIC20))
            try {
                Method m = c.getClass().getMethod(method, String.class);
                boolean running = c.isRunning();
                c.stop();
                try {
                    m.invoke(c, text);
                } finally {
                    if (running) c.start();
                }
                return;
            } catch (NoSuchMethodException absent) {
            }
        for (char ch : text.toCharArray()) {
            boolean shift = false;
            int code;
            switch (ch) {
                case '\n':
                case '\r':
                    code = KeyEvent.VK_ENTER;
                    break;
                case '"':
                    code = KeyEvent.VK_2;
                    shift = true;
                    break;
                case '*':
                    code = KeyEvent.VK_8;
                    shift = true;
                    break;
                case ':':
                    code = KeyEvent.VK_SEMICOLON;
                    shift = true;
                    break;
                case '|':
                    code = KeyEvent.VK_BACK_SLASH;
                    shift = true;
                    break;
                default:
                    code = KeyEvent.getExtendedKeyCodeForChar(Character.toUpperCase(ch));
            }
            if (code == KeyEvent.VK_UNDEFINED)
                throw new IllegalArgumentException("Cannot type character: " + ch);
            if (shift) key(c, KeyEvent.VK_SHIFT, true, true);
            key(c, code, true, shift);
            clock.waitSeconds(.08);
            key(c, code, false, shift);
            if (shift) key(c, KeyEvent.VK_SHIFT, false, false);
            clock.waitSeconds(ch == '\n' ? .4 : .08);
        }
    }

    private static void key(Computer c, int code, boolean down, boolean shift) {
        KeyEvent e =
                new KeyEvent(
                        c.getDisplay(),
                        down ? KeyEvent.KEY_PRESSED : KeyEvent.KEY_RELEASED,
                        System.currentTimeMillis(),
                        shift ? KeyEvent.SHIFT_DOWN_MASK : 0,
                        code,
                        KeyEvent.CHAR_UNDEFINED);
        if (down) c.keyPressed(e);
        else c.keyReleased(e);
    }

    private static final class Clock {
        final Computer c;

        Clock(Computer c) {
            this.c = c;
        }

        void waitSeconds(double seconds) throws InterruptedException {
            double remaining = seconds;
            long previous = c.getProcessor().getCycles();
            while (remaining > 0) {
                if (c.getDisplay() == null) throw new InterruptedException();
                Thread.sleep(5);
                long now = c.getProcessor().getCycles(), delta = now - previous;
                previous = now;
                if (delta > 0) remaining -= delta / (double) c.getProcessor().getCyclesPerSecond();
            }
        }
    }
}
