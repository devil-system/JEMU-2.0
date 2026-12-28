/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks V9990 video rendering and integration with the CPC display.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

import jemu.system.cpc.*;
import java.net.*;
import java.io.*;
import java.awt.image.*;
import java.lang.reflect.*;
import java.util.*;

public class CpcV9990RenderTest {
    public static void main(String[] args) throws Exception {
        URLClassLoader loader =
                new URLClassLoader(new URL[] {new File(args[0]).toURI().toURL()}, null);
        Class<?> type = loader.loadClass("jemu.system.cpc.CPCV9990");
        Object old = type.newInstance();
        CPCV9990 now = new CPCV9990();
        Method enabled = type.getMethod("setEnabled", boolean.class),
                reg = type.getMethod("setRegister", int.class, int.class),
                port = type.getMethod("writePort", int.class, int.class),
                image = type.getMethod("renderNativeImage"),
                monitor = type.getMethod("renderMonitor", int[].class, int.class, int.class);
        enabled.invoke(old, true);
        now.setEnabled(true);
        Random random = new Random(256);
        byte[] vram = new byte[524288];
        random.nextBytes(vram);
        System.arraycopy(vram, 0, now.vram, 0, vram.length);
        System.arraycopy(vram, 0, (byte[]) type.getField("vram").get(old), 0, vram.length);
        int[] palette = (int[]) type.getField("paletteValues").get(old);
        for (int i = 0; i < 64; i++)
            palette[i] = now.paletteValues[i] = 0xff000000 | random.nextInt(16777216);
        int cases = 0;
        for (int mode :
                new int[] {
                    0, 0x40, 0x80, 0x81, 0x82, 0x83, 0x94, 0x95, 0x96, 0x97, 0xa8, 0xa9, 0xac, 0xad
                })
            for (int mcs = 0; mcs < 2; mcs++)
                for (int variant = 0; variant < 3; variant++) {
                    port.invoke(old, 0xff67, mcs);
                    now.writePort(0xff67, mcs);
                    for (int r : new int[] {6, 7, 8, 13, 15, 17, 18, 19, 20, 23, 24, 25, 27, 28}) {
                        int n =
                                r == 6
                                        ? mode
                                        : r == 8
                                                ? (variant == 2 ? 0 : variant == 1 ? 0x80 : 0xc0)
                                                : random.nextInt(256);
                        reg.invoke(old, r, n);
                        now.setRegister(r, n);
                    }
                    BufferedImage expected = (BufferedImage) image.invoke(old),
                            actual = now.renderNativeImage();
                    int w = actual.getWidth(), h = actual.getHeight();
                    if (!Arrays.equals(
                            expected.getRGB(0, 0, w, h, null, 0, w),
                            actual.getRGB(0, 0, w, h, null, 0, w)))
                        throw new AssertionError(
                                "Native mismatch mode="
                                        + mode
                                        + " mcs="
                                        + mcs
                                        + " variant="
                                        + variant);
                    int[] a = new int[384 * 272], b = new int[a.length];
                    monitor.invoke(old, a, 384, 272);
                    now.renderMonitor(b, 384, 272);
                    if (!Arrays.equals(a, b))
                        throw new AssertionError("Monitor mismatch mode " + mode);
                    cases++;
                }
        System.out.println(
                "PASS exact native and monitor pixels: "
                        + cases
                        + " randomized bitmap/pattern/depth/scroll/palette/sprite/blank cases");
        for (int mode : new int[] {0x81, 0x95}) {
            for (int r : new int[] {6, 8, 13, 17, 18, 19, 20}) {
                int n = r == 6 ? mode : r == 8 ? 0xc0 : 0;
                reg.invoke(old, r, n);
                now.setRegister(r, n);
            }
            for (int i = 0; i < 50; i++) {
                image.invoke(old);
                now.renderNativeImage();
            }
            long start = System.nanoTime();
            for (int i = 0; i < 300; i++) image.invoke(old);
            long a = System.nanoTime() - start;
            start = System.nanoTime();
            for (int i = 0; i < 300; i++) now.renderNativeImage();
            long b = System.nanoTime() - start;
            System.out.println(
                    "MODE "
                            + mode
                            + " oldMillis="
                            + a / 1000000
                            + " newMillis="
                            + b / 1000000
                            + " speedup="
                            + (double) a / b);
        }
    }
}
