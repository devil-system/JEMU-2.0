/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks monochrome video conversion and palette output.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.nio.file.*;
import java.util.*;

public class PlusVideoMonochromeTest {
    static void check(PlusVideoCodec.Clip clip, boolean classic, boolean scan) {
        for (PlusVideoCodec.Frame f : clip.frames) {
            Set<Integer> colors = new HashSet<>();
            for (int c : f.palette) {
                if ((c & 15) != ((c >> 4) & 15) || (c & 15) != ((c >> 8) & 15))
                    throw new AssertionError("Non-grey palette");
                colors.add(c);
            }
            if (colors.size() != (classic ? 3 : 16))
                throw new AssertionError("Grey count " + colors.size());
            java.awt.image.BufferedImage image = f.image();
            for (int y = 0; y < 200; y++)
                for (int x = 0; x < 320; x++) {
                    int c = image.getRGB(x, y);
                    if ((c & 255) != (c >> 8 & 255) || (c & 255) != (c >> 16 & 255))
                        throw new AssertionError("Non-grey image");
                    if (scan && (y & 1) != 0 && (c & 0xffffff) != 0)
                        throw new AssertionError("Scanline not black");
                }
        }
    }

    public static void main(String[] args) throws Exception {
        Path b = Paths.get(args[0]), input = Paths.get(args[2]);
        PlusVideoConverter c = new PlusVideoConverter().monochrome(true);
        PlusVideoCodec.Clip preview =
                c.preview(args[1], input, 0, 2, 12, true, () -> false, n -> {});
        check(preview, false, false);
        byte[] bytes = c.convert(args[1], input, 0, 2, 0, 12, true, 0, () -> false, n -> {});
        PlusVideoCodec.Clip cpr = PlusVideoCodec.decode(bytes);
        check(cpr, false, false);
        for (int i = 0; i < preview.frames.size(); i++)
            if (!Arrays.equals(preview.frames.get(i).screen, cpr.frames.get(i).screen))
                throw new AssertionError("Preview differs from CPR");
        Files.write(b.resolve("monochrome.cpr"), bytes);
        for (boolean classic : new boolean[] {false, true}) {
            Path folder =
                    Files.createTempDirectory(b, classic ? "classic-grey-" : "plus-grey-")
                            .resolve("clip");
            new PlusVideoConverter()
                    .monochrome(true)
                    .halfRows(true)
                    .settings(classic, 10, 140, 120)
                    .convertM4(args[1], input, folder, 0, 2, 12, true, 0, () -> false, n -> {});
            check(PlusVideoM4.read(folder.resolve("VIDEO.JMV")), classic, true);
        }
        System.out.println(
                "PASS 16-level Plus grayscale, matching preview/CPR, Plus/classic M4, 3-level classic palette, picture controls and scanlines");
    }
}
