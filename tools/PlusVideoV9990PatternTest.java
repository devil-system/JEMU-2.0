/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks V9990 pattern-video encoding, decoding and pattern data.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import jemu.tools.plusvideo.*;
import java.nio.file.*;
import java.util.*;

public class PlusVideoV9990PatternTest {
    static void write(String name, List<PlusVideoCodec.Frame> frames) throws Exception {
        Path p = Paths.get(name);
        Files.createDirectories(p);
        try (V9990PatternVideo.Writer writer =
                new V9990PatternVideo.Writer(p.resolve("VIDEO.JMV"), 8, 0)) {
            for (PlusVideoCodec.Frame f : frames) writer.append(f);
        }
        V9990Video.installPlayer(p, true);
        PlusVideoCodec.Clip back = PlusVideoCodec.read(p.resolve("VIDEO.JMV"));
        for (int i = 0; i < frames.size(); i++)
            if (!Arrays.equals(frames.get(i).screen, back.frames.get(i).screen)
                    || !Arrays.equals(frames.get(i).palette, back.frames.get(i).palette))
                throw new AssertionError("Roundtrip " + i);
        System.out.println(
                "PASS "
                        + name
                        + " frames="
                        + frames.size()
                        + " bytes="
                        + Files.size(p.resolve("VIDEO.JMV")));
    }

    public static void main(String[] args) throws Exception {
        int[] palette = new int[16];
        for (int i = 0; i < 16; i++) palette[i] = i * 2 << 10 | i * 2 << 5 | i * 2;
        List<PlusVideoCodec.Frame> cases = new ArrayList<>();
        Random random = new Random(5151);
        for (int i = 0; i < 24; i++) {
            byte[] screen = new byte[256 * 212 / 2];
            if (i < 14) random.nextBytes(screen);
            else if (i == 15) Arrays.fill(screen, (byte) 255);
            else if (i < 21)
                for (int y = 0; y < 212; y++)
                    for (int x = 0; x < 128; x++)
                        screen[y * 128 + x] = (byte) ((x + i + y / 8) % 17);
            cases.add(new PlusVideoCodec.Frame(screen, palette, false, 256, 212, true));
        }
        write("stress", cases);
        if (args.length == 0) return;
        PlusVideoCodec.Clip original = PlusVideoCodec.read(Paths.get(args[0]));
        write("real", original.frames.subList(0, Math.min(24, original.frames.size())));
        List<PlusVideoCodec.Frame> still = Collections.nCopies(24, original.frames.get(0));
        write("still", still);
    }
}
