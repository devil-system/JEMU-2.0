/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks palette conversion and picture controls for Plus video output.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.nio.file.*;
import java.util.*;

public class PlusVideoColourTest {
    public static void main(String[] args) throws Exception {
        Path b = Paths.get(args[0]);
        byte[] rgb = {12, 45, (byte) 230};
        byte[] neutral = rgb.clone();
        PlusVideoConverter.adjust(neutral, 0, 100, 100);
        if (!Arrays.equals(rgb, neutral)) throw new AssertionError("Neutral changes pixels");
        byte[] grey = rgb.clone();
        PlusVideoConverter.adjust(grey, 0, 0, 100);
        if (grey[0] != grey[1] || grey[1] != grey[2]) throw new AssertionError("Saturation");
        byte[] white = rgb.clone();
        PlusVideoConverter.adjust(white, 100, 100, 100);
        for (byte c : white) if ((c & 255) != 255) throw new AssertionError("Brightness");
        byte[] flat = rgb.clone();
        PlusVideoConverter.adjust(flat, 0, 100, 0);
        for (byte c : flat) if ((c & 255) != 128) throw new AssertionError("Contrast");
        if (args.length > 4) {
            try (java.net.URLClassLoader loader =
                    new java.net.URLClassLoader(
                            new java.net.URL[] {Paths.get(args[4]).toUri().toURL()}, null)) {
                java.lang.reflect.Method encode =
                        loader.loadClass("jemu.tools.plusvideo.PlusVideoCodec")
                                .getMethod("encodeFrame", byte[].class, byte[].class, byte[].class);
                Random random = new Random(71);
                byte[][] old = {new byte[16384], new byte[16384]};
                for (int n = 0; n < 40; n++) {
                    byte[] current = new byte[16384];
                    if (n % 3 == 0) random.nextBytes(current);
                    else {
                        System.arraycopy(old[(n & 1) ^ 1], 0, current, 0, 16384);
                        for (int k = 0; k < 200; k++)
                            current[random.nextInt(14000)] = (byte) random.nextInt();
                    }
                    Arrays.fill(current, 14000, 16384, (byte) 0);
                    byte[]
                            previous =
                                    (byte[])
                                            encode.invoke(
                                                    null, current, old[n & 1], old[(n & 1) ^ 1]),
                            updated =
                                    PlusVideoCodec.encodeFrame(
                                            current, old[n & 1], old[(n & 1) ^ 1]);
                    if (updated.length > previous.length
                            || !Arrays.equals(
                                    Arrays.copyOf(updated, updated.length - 2),
                                    Arrays.copyOf(previous, updated.length - 2)))
                        throw new AssertionError("New decoder work or altered commands at " + n);
                    old[n & 1] = current;
                }
            }
        }
        PlusVideoCodec.Clip lee = PlusVideoCodec.read(Paths.get(args[1]));
        byte[] cpr = PlusVideoCodec.cartridge(lee.frames, 6, 50);
        PlusVideoCodec.Clip repack = PlusVideoCodec.decode(cpr);
        for (int i = 0; i < 72; i++)
            if (!Arrays.equals(lee.frames.get(i).screen, repack.frames.get(i).screen)
                    || !Arrays.equals(lee.frames.get(i).palette, repack.frames.get(i).palette))
                throw new AssertionError("Compression changed frame " + i);
        Files.write(b.resolve("lee-new.cpr"), cpr);
        if (PlusVideoCodec.encodeFrame(new byte[16384], new byte[16384], new byte[16384]).length
                != 2) throw new AssertionError("Unchanged frame should be terminator only");
        Path classicFolder = Files.createTempDirectory(b, "classic-m4-test-").resolve("clip");
        PlusVideoConverter cv = new PlusVideoConverter().settings(true, 10, 120, 110);
        cv.convertM4(
                args[2],
                Paths.get(args[3]),
                classicFolder,
                0,
                2,
                12,
                true,
                0,
                () -> false,
                n -> {});
        PlusVideoCodec.Clip classic = PlusVideoM4.read(classicFolder.resolve("VIDEO.JMV"));
        for (PlusVideoCodec.Frame f : classic.frames) {
            if (!f.classic) throw new AssertionError("Classic metadata");
            for (int c : f.palette) ClassicVideoPalette.hardware(c);
        }
        System.out.println(
                "PASS lossless Lee "
                        + repack.bankCount
                        + " banks / "
                        + cpr.length
                        + " bytes; unchanged frame 2 bytes; picture controls; classic M4 "
                        + classic.frames.size()
                        + " frames");
    }
}
