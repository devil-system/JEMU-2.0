/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks mixed V9990 video packet types and decoding results.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.nio.file.*;
import java.util.*;
import java.io.*;
/** Lossless mixed raw/RLE fixtures for native cache-boundary and VRAM-page tests. */
public class PlusVideoV9990MixedTest {
    public static void main(String[] args) throws Exception {
        Path base = Paths.get(args[0]);
        for (int width : new int[] {256, 512}) {
            Path folder = base.resolve("mixed-" + width);
            Files.createDirectories(folder);
            List<PlusVideoCodec.Frame> expected = new ArrayList<>();
            int[] palette = new int[16];
            for (int i = 0; i < 16; i++) palette[i] = i * 2 * (1 + 32 + 1024);
            Random random = new Random(width);
            try (V9990Video.Writer writer =
                    new V9990Video.Writer(folder.resolve("VIDEO.JMV"), width, 5, 0)) {
                for (int f = 0; f < 8; f++) {
                    byte[] data = new byte[width * 212 / 2];
                    if (f == 0 || f == 2 || f == 4 || f == 5) random.nextBytes(data);
                    if (f == 2)
                        for (int at = 8192; at < data.length; at += 16384)
                            Arrays.fill(data, at, Math.min(data.length, at + 8192), (byte) 0);
                    if (f == 3) Arrays.fill(data, (byte) 17);
                    if (f == 4)
                        for (int y = 1; y < 212; y += 2)
                            Arrays.fill(data, y * width / 2, (y + 1) * width / 2, (byte) 0);
                    if (f == 6) for (int i = 0; i < data.length; i++) data[i] = (byte) i;
                    PlusVideoCodec.Frame frame =
                            new PlusVideoCodec.Frame(data, palette, false, width, 212, true);
                    expected.add(frame);
                    writer.append(frame);
                }
            }
            PlusVideoCodec.Clip clip = PlusVideoM4.read(folder.resolve("VIDEO.JMV"));
            for (int f = 0; f < 8; f++)
                if (!Arrays.equals(expected.get(f).screen, clip.frames.get(f).screen)
                        || !Arrays.equals(expected.get(f).palette, clip.frames.get(f).palette))
                    throw new AssertionError("Mixed roundtrip " + f);
            byte[] bytes = Files.readAllBytes(folder.resolve("VIDEO.JMV"));
            int at = 16, raw = 0, rle = 0;
            for (int f = 0; f < 8; f++) {
                int strips = bytes[at + 48] & 255;
                at += 49;
                for (int j = 0; j < strips; j++) {
                    int n = PlusVideoCodec.u16(bytes, at);
                    if ((n & 32768) != 0) raw++;
                    else rle++;
                    at += 4 + (n & 32767);
                }
            }
            if (raw == 0 || rle == 0 || at != bytes.length)
                throw new AssertionError("Missing mixed strips");
            byte[] invalid = bytes.clone();
            invalid[4] = 1;
            Path bad = folder.resolve("invalid-version.jmv");
            Files.write(bad, invalid);
            try {
                PlusVideoM4.read(bad);
                throw new AssertionError("Raw accepted in version 1");
            } catch (IOException ok) {
            }
            invalid = bytes.clone();
            invalid[65] = 1;
            invalid[66] = (byte) 128;
            bad = folder.resolve("invalid-length.jmv");
            Files.write(bad, invalid);
            try {
                PlusVideoM4.read(bad);
                throw new AssertionError("Mismatched raw length accepted");
            } catch (IOException ok) {
            }
            V9990Video.installPlayer(folder);
            System.out.println(
                    "PASS "
                            + width
                            + " mixed raw/RLE exact frames, malformed headers, raw="
                            + raw
                            + ", rle="
                            + rle);
        }
    }
}
