/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Machine-specific BASIC memory layouts.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.basic;

import java.awt.Component;
import java.awt.event.KeyEvent;
import java.util.Arrays;
import java.util.function.Supplier;
import jemu.core.device.Computer;
import jemu.system.c64.*;
import jemu.system.cpc.*;

/** Machine-specific BASIC memory layouts. Operations run with the CPU stopped. */
final class BasicMachine {
    final Computer computer;
    final boolean cpc;
    final BasicCodec codec;
    private final boolean old;

    BasicMachine(Computer computer) {
        if (!supports(computer)) throw new IllegalArgumentException("Select a CPC or C64 first");
        this.computer = computer;
        cpc = !(computer instanceof C64);
        codec = new BasicCodec(cpc);
        old = computer instanceof CPC && computer.getName().startsWith("CPC464");
    }

    static boolean supports(Computer c) {
        return c instanceof C64
                || c instanceof CPC
                || c instanceof CPCPlus && !c.getName().equals("GX4000");
    }

    <T> T paused(Supplier<T> operation) {
        synchronized (computer) {
            boolean resume = computer.isRunning();
            computer.stop();
            try {
                return operation.get();
            } finally {
                if (resume) computer.start();
            }
        }
    }

    int peek(int address) {
        if (computer instanceof C64) return ((C64Memory) computer.getMemory()).readRAM(address);
        if (computer instanceof CPC) return ((CPCMemory) computer.getMemory()).readBaseRAM(address);
        return ((CPCPlusMemory) computer.getMemory()).readBaseRAM(address);
    }

    int word(int address) {
        return peek(address) | (peek(address + 1) << 8);
    }

    void put(int address, byte[] data) {
        if (computer instanceof C64) {
            C64Memory m = (C64Memory) computer.getMemory();
            for (int i = 0; i < data.length; i++) m.writeRAM(address + i, data[i]);
        } else if (computer instanceof CPC)
            ((CPCMemory) computer.getMemory()).writePhysicalRAM(0, address, data);
        else ((CPCPlusMemory) computer.getMemory()).writePhysicalRAM(0, address, data);
    }

    void word(int address, int value) {
        put(address, new byte[] {(byte) value, (byte) (value >> 8)});
    }

    int start() {
        int s = word(cpc ? (old ? 0xAE81 : 0xAE64) : 0x2B) + (cpc ? 1 : 0);
        if (cpc ? s != 0x170 : s < 0x400 || s >= 0xA000)
            throw new IllegalStateException(
                    "BASIC is not initialized. Boot to the BASIC Ready prompt first.");
        return s;
    }

    byte[] bytes() {
        int start = start(), limit = cpc ? word(old ? 0xAE83 : 0xAE66) : word(0x2D);
        if (limit < start + 2 || limit > (cpc ? 0xC000 : 0xA000))
            throw new IllegalStateException("Invalid BASIC program pointers");
        byte[] b = new byte[limit - start];
        for (int i = 0; i < b.length; i++) b[i] = (byte) peek(start + i);
        codec.decode(b, start);
        return b;
    }

    String get() {
        return paused(() -> codec.decode(bytes(), start()));
    }

    byte[] send(String text) {
        return paused(
                () -> {
                    int s = start();
                    byte[] b = codec.encode(text, s);
                    int end = s + b.length;
                    int ceiling = cpc ? word(old ? 0xAE7B : 0xAE5E) : word(0x37);
                    if (ceiling < s || ceiling > (cpc ? 0xC000 : 0xA000))
                        throw new IllegalStateException("Invalid BASIC memory limit");
                    if (end >= ceiling)
                        throw new IllegalArgumentException("Program exceeds available BASIC RAM");
                    // Validate everything before changing the emulated RAM.
                    codec.decode(b, s);
                    put(s, b);
                    if (cpc) {
                        word(old ? 0xAE81 : 0xAE64, s - 1);
                        for (int a = old ? 0xAE83 : 0xAE66, i = 0; i < 4; i++, a += 2) word(a, end);
                    } else {
                        put(s - 1, new byte[] {0});
                        for (int a : new int[] {0x2D, 0x2F, 0x31, 0xAE}) word(a, end);
                        word(0x33, word(0x37));
                        put(0x16, new byte[] {0});
                    }
                    return b;
                });
    }

    void run() {
        paused(
                () -> {
                    if (computer instanceof C64) ((C64) computer).typeString("RUN\n");
                    else if (computer instanceof CPC) ((CPC) computer).autoType("RUN\n");
                    else ((CPCPlus) computer).autoType("RUN\n");
                    return null;
                });
        computer.start();
    }

    void key(Component source, boolean down) {
        KeyEvent e =
                new KeyEvent(
                        source,
                        down ? KeyEvent.KEY_PRESSED : KeyEvent.KEY_RELEASED,
                        System.currentTimeMillis(),
                        0,
                        KeyEvent.VK_ESCAPE,
                        KeyEvent.CHAR_UNDEFINED);
        if (down) computer.keyPressed(e);
        else computer.keyReleased(e);
    }

    String variables() {
        return paused(
                () -> {
                    byte[] ram = new byte[65536];
                    for (int i = 0; i < ram.length; i++) ram[i] = (byte) peek(i);
                    StringBuilder out = new StringBuilder();
                    int a = word(cpc ? (old ? 0xAE85 : 0xAE68) : 0x2D),
                            end = word(cpc ? (old ? 0xAE87 : 0xAE6A) : 0x2F);
                    if (a < start() || end < a || end > (cpc ? 0xC000 : 0xA000))
                        throw new IllegalStateException("Invalid variable pointers");
                    for (int count = 0; a < end && count < 1000; count++) {
                        String name;
                        int type;
                        if (cpc) {
                            a += 2;
                            StringBuilder n = new StringBuilder();
                            boolean done = false;
                            while (a < end) {
                                int v = ram[a++] & 255;
                                n.append((char) (v & 127));
                                if (v >= 128) {
                                    done = true;
                                    break;
                                }
                            }
                            if (!done || a >= end) break;
                            name = n.toString();
                            type = ram[a++] & 255;
                            if ((type & 64) != 0) {
                                a += 2;
                                continue;
                            }
                            type &= 15;
                        } else {
                            if (a + 7 > end) break;
                            int x = ram[a++] & 255, y = ram[a++] & 255;
                            name =
                                    ""
                                            + (char) (x & 127)
                                            + (y % 128 == 0
                                                    ? ""
                                                    : Character.toString((char) (y & 127)));
                            type = (x & 128) != 0 ? 1 : (y & 128) != 0 ? 2 : 4;
                        }
                        int size = type == 1 ? 2 : type == 2 ? 3 : type == 4 ? 5 : 0;
                        if (size == 0 || a + size > end) break;
                        out.append(name)
                                .append(type == 1 ? "%" : type == 2 ? "$" : "")
                                .append(" = ");
                        if (type == 1)
                            out.append(
                                    (short)
                                            (cpc
                                                    ? BasicCodec.word(ram, a)
                                                    : ((ram[a] & 255) << 8) | (ram[a + 1] & 255)));
                        else if (type == 2) {
                            int len = ram[a] & 255, ptr = BasicCodec.word(ram, a + 1);
                            out.append('"');
                            for (int j = 0; j < len && ptr + j < 65536; j++) {
                                int v = ram[ptr + j] & 255;
                                out.append(v >= 32 && v <= 126 ? (char) v : '?');
                            }
                            out.append('"');
                        } else out.append(BasicCodec.real(ram, a, !cpc));
                        out.append('\n');
                        a += cpc ? size : 5;
                    }
                    if (out.length() == 0) out.append("No scalar variables.\n");
                    return out.append("\nScalar variables only; arrays are not shown yet.")
                            .toString();
                });
    }
}
