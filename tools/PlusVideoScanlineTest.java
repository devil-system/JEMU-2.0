/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks alternate-line video conversion and scanline output.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.nio.file.*;

public class PlusVideoScanlineTest {
    public static void main(String[] args) throws Exception {
        Path b = Paths.get(args[0]), input = Paths.get(args[2]);
        for (boolean half : new boolean[] {false, true}) {
            Path folder = b.resolve(half ? "scanline-sample" : "full-sample");
            new PlusVideoConverter()
                    .frameRate(5)
                    .halfRows(half)
                    .convertM4(args[1], input, folder, 0, 4, 12, true, 0, () -> false, n -> {});
            PlusVideoCodec.Clip clip = PlusVideoM4.read(folder.resolve("VIDEO.JMV"));
            if (clip.frames.size() != 20) throw new AssertionError("Frame count");
            if (half)
                for (PlusVideoCodec.Frame f : clip.frames)
                    for (int y = 1; y < 200; y += 2)
                        for (int x = 0; x < 80; x++)
                            if (f.screen[(y & 7) * 2048 + (y >> 3) * 80 + x] != 0)
                                throw new AssertionError("Odd line not black");
            javax.imageio.ImageIO.write(
                    clip.frames.get(10).image(),
                    "png",
                    b.resolve(half ? "scanlines.png" : "full.png").toFile());
            System.out.println(
                    "PASS "
                            + folder.getFileName()
                            + " bytes="
                            + Files.size(folder.resolve("VIDEO.JMV")));
        }
    }
}
