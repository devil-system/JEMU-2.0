/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks V9990 video-player playback and output behavior.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import jemu.tools.plusvideo.*;
import jemu.ui.*;
import jemu.core.device.sound.*;
import java.nio.file.*;
import java.lang.reflect.*;
import java.util.*;

public class PlusVideoV9990PlaybackTest {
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
        Machine(String name) {
            super(name);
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

    public static void main(String[] args) throws Exception {
        try {
            test(args);
        } catch (Throwable e) {
            e.printStackTrace();
            System.exit(1);
        }
    }

    public static void test(String[] args) throws Exception {
        Settings.temporaryWrites(true);
        Path path = Paths.get(args[0]);
        PlusVideoCodec.Clip clip = PlusVideoCodec.read(path);
        byte[] code = Files.readAllBytes(path);
        jemu.util.assembler.Z80Assembler.Result asm =
                jemu.util.assembler.Z80Assembler.assembleText(
                        Paths.get("v9.asm"),
                        (code.length > 4 && code[4] == 3
                                ? V9990VideoPlayer.patternSource()
                                : V9990VideoPlayer.source()));
        int remaining = asm.symbols.get("remaining"), back = asm.symbols.get("v9_page");
        for (String model :
                (path.toString().toLowerCase().endsWith(".jmv")
                        ? new String[] {"CPC6128PLUS"}
                        : new String[] {"GX4000", "CPC6128PLUS"})) {
            Machine c = new Machine(model);
            try {
                c.silent();
                Display d = new Display();
                d.setImageSize(c.getDisplaySize(true), c.getDisplayScale(true));
                c.setDisplay(d);
                c.initialise();
                if (path.toString().toLowerCase().endsWith(".jmv")) {
                    c.reset();
                    c.getExtensions().m4.mount(path.toAbsolutePath().getParent());
                    c.getExtensions().setM4Enabled(true);
                    c.getExtensions().v9990.setEnabled(true);
                    c.getExtensions().setDisplaySource(CPCExtensions.DisplaySource.V9990);
                    c.getExtensions().setV9990Stretched(true);
                    byte[] bin =
                            Files.readAllBytes(
                                    path.toAbsolutePath().getParent().resolve("PLAYER.BIN"));
                    if (args.length > 2) {
                        int chunk = Integer.parseInt(args[2]),
                                at = 128 + asm.symbols.get("m4_read_packet") + 4;
                        bin[at] = (byte) chunk;
                        bin[at + 1] = (byte) (chunk >>> 8);
                    }
                    ((CPCPlusMemory) c.memory)
                            .writePhysicalRAM(0, 0x5000, Arrays.copyOfRange(bin, 128, bin.length));
                    c.z80.setPC(0x5000);
                } else {
                    c.loadCartridge(code);
                    c.reset();
                }
                c.setAutoFrameskip(false);
                if (code.length > 4 && code[4] == 3) {
                    Field vf = jemu.system.msx2.V9990.class.getDeclaredField("vram");
                    vf.setAccessible(true);
                    Arrays.fill((byte[]) vf.get(c.getExtensions().v9990), (byte) 0xab);
                }
                long first = 0, last = 0;
                long[] profile = new long[5];
                int loops = args.length > 1 ? Integer.parseInt(args[1]) : 1;
                int total = clip.frames.size() * loops;
                for (int frame = 0; frame < total; frame++) {
                    int expected = clip.frames.size() - (frame % clip.frames.size()) - 1;
                    long end = c.z80.getCycles() + 20000000;
                    while (c.memory.readByte(remaining) != (expected & 255)
                            || c.memory.readByte(remaining + 1) != (expected >>> 8)) {
                        int pc = c.z80.getPC();
                        long before = c.z80.getCycles();
                        c.z80.step();
                        int bucket =
                                pc >= 0x1500 && pc < 0x1a01
                                        ? 0
                                        : pc >= 0x3000 && pc < 0x3181
                                                ? 1
                                                : pc >= 0x3300 && pc < 0x3401
                                                        ? 2
                                                        : pc >= asm.symbols.get("v9_vsync")
                                                                        && pc
                                                                                < asm.symbols.get(
                                                                                        "v9_show")
                                                                ? 3
                                                                : 4;
                        profile[bucket] += c.z80.getCycles() - before;
                        if (c.z80.getCycles() > end)
                            throw new AssertionError(
                                    model
                                            + " stalled frame "
                                            + frame
                                            + " "
                                            + (" PC="
                                                    + Integer.toHexString(c.z80.getPC())
                                                    + " header="
                                                    + c.memory.readByte(0x400)
                                                    + ","
                                                    + c.memory.readByte(0x401)
                                                    + ","
                                                    + c.memory.readByte(0x402)
                                                    + ","
                                                    + c.memory.readByte(0x403)
                                                    + " resp="
                                                    + (asm.symbols.containsKey("m4_response")
                                                            ? (c.memory.readByte(
                                                                            asm.symbols.get(
                                                                                    "m4_response"))
                                                                    | c.memory.readByte(
                                                                                    asm.symbols.get(
                                                                                                    "m4_response")
                                                                                            + 1)
                                                                            << 8)
                                                            : 0)
                                                    + " err="
                                                    + (asm.symbols.containsKey("m4_error")
                                                            ? c.memory.readByte(
                                                                    asm.symbols.get("m4_error"))
                                                            : 0)
                                                    + " "
                                                    + c.z80.getState()));
                    }
                    int page = (c.memory.readByte(back) ^ 1) * 256;
                    PlusVideoCodec.Frame expectedFrame =
                            clip.frames.get(frame % clip.frames.size());
                    if (code[4] != 3)
                        for (int y = 0; y < 212; y++)
                            for (int x = 0; x < expectedFrame.width; x++) {
                                int
                                        value =
                                                expectedFrame
                                                                .screen[
                                                                y * expectedFrame.width / 2 + x / 2]
                                                        & 255,
                                        pen = (value >>> (x % 2 == 0 ? 4 : 0)) & 15;
                                if (c.getExtensions().v9990.getPixel(x, y + page) != pen)
                                    throw new AssertionError(
                                            "VRAM mismatch frame="
                                                    + frame
                                                    + " x="
                                                    + x
                                                    + " y="
                                                    + y
                                                    + " actual="
                                                    + c.getExtensions().v9990.getPixel(x, y + page)
                                                    + " expected="
                                                    + pen);
                            }
                    for (int i = 0; i < 16; i++)
                        if ((c.getExtensions().v9990.paletteValues[i] & 0xffffff)
                                != V9990Video.color(expectedFrame.palette[i]))
                            throw new AssertionError("VDP palette " + i);
                    java.awt.image.BufferedImage
                            image = c.getExtensions().v9990.renderNativeImage(),
                            wanted = expectedFrame.image();
                    for (int y = 0; y < 212; y++)
                        for (int x = 0; x < expectedFrame.width; x++)
                            if (image.getRGB(x, y) != wanted.getRGB(x, y))
                                throw new AssertionError("Rendered image mismatch " + x + "," + y);
                    if (frame == 0) first = c.z80.getCycles();
                    last = c.z80.getCycles();
                }
                System.out.println(
                        "PASS genuine Z80 player "
                                + model
                                + " frames="
                                + total
                                + " guestCycles="
                                + last
                                + " meanCyclesPerFrame="
                                + ((last - first) / Math.max(1, total - 1))
                                + " fps="
                                + (4000000.0 * (total - 1) / (last - first))
                                + " cyclesByCopyLiteralRepeatVsyncOther="
                                + Arrays.toString(profile));
            } finally {
                c.dispose();
            }
        }
        System.exit(0);
    }
}
