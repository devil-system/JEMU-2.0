/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks V9990 bitmap-video conversion and codec round trips.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.nio.file.*;
import java.util.*;

public class PlusVideoV9990Test {
    public static void main(String[] args) throws Exception {
        Path b = Paths.get(args[0]);
        System.out.println(
                "Native V9990 bytes="
                        + jemu.util.assembler.Z80Assembler.assembleText(
                                        Paths.get("v9.asm"), V9990VideoPlayer.source())
                                .bytes
                                .length);
        Random r = new Random(31);
        for (int n : new int[] {1, 2, 127, 128, 129, 8192}) {
            byte[] d = new byte[n];
            r.nextBytes(d);
            if (!Arrays.equals(d, V9990Video.unpack(V9990Video.pack(d, 0, n), n)))
                throw new AssertionError("RLE " + n);
            Arrays.fill(d, (byte) 0);
            if (!Arrays.equals(d, V9990Video.unpack(V9990Video.pack(d, 0, n), n)))
                throw new AssertionError("Zero RLE");
        }
        for (int width : new int[] {256, 512}) {
            byte[] rgb = new byte[width * 212 * 3];
            new Random(width).nextBytes(rgb);
            PlusVideoCodec.Frame gray =
                    V9990Video.frame(rgb, V9990Video.palette(rgb, null, true), width, true);
            for (int c : gray.palette) {
                int color = V9990Video.color(c);
                if ((color & 255) != (color >> 8 & 255) || (color & 255) != (color >> 16 & 255))
                    throw new AssertionError("Non-gray V9990 palette");
            }
            Path folder = b.resolve("v9-" + width);
            new PlusVideoConverter()
                    .v9990(width)
                    .frameRate(5)
                    .halfRows(true)
                    .convertM4(
                            args[1],
                            Paths.get(args[2]),
                            folder,
                            0,
                            .8,
                            12,
                            true,
                            0,
                            () -> false,
                            n -> {});
            PlusVideoCodec.Clip clip = PlusVideoM4.read(folder.resolve("VIDEO.JMV"));
            if (clip.frames.size() != 4
                    || !clip.frames.get(0).v9990
                    || clip.frames.get(0).width != width) throw new AssertionError("Metadata");
            for (PlusVideoCodec.Frame f : clip.frames)
                for (int y = 1; y < 212; y += 2)
                    for (int x = 0; x < width / 2; x++)
                        if (f.screen[y * width / 2 + x] != 0) throw new AssertionError("Scanlines");
            javax.imageio.ImageIO.write(
                    clip.frames.get(0).image(), "png", b.resolve("v9-" + width + ".png").toFile());
            System.out.println(
                    "PASS V9990 "
                            + width
                            + "x212 export, preview, scanlines, "
                            + Files.size(folder.resolve("VIDEO.JMV"))
                            + " bytes");
        }
    }
}
