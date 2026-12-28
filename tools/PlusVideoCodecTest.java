/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks Plus video encoding and decoding round trips.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.nio.file.*;
import java.util.*;
import java.io.*;

public class PlusVideoCodecTest {
    static void check(boolean b, String m) {
        if (!b) throw new AssertionError(m);
    }

    public static void main(String[] args) throws Exception {
        PlusVideoCodec.Clip lee = PlusVideoCodec.read(Paths.get(args[0]));
        check(
                lee.frames.size() == 72 && lee.bankCount == 28 && lee.ticks == 36 && lee.hold == 50,
                "Lee metadata");
        byte[] packed = PlusVideoCodec.cartridge(lee.frames, 6, 50);
        PlusVideoCodec.Clip again = PlusVideoCodec.decode(packed);
        for (int i = 0; i < 72; i++) {
            check(
                    Arrays.equals(lee.frames.get(i).screen, again.frames.get(i).screen),
                    "Lee screen " + i);
            check(
                    Arrays.equals(lee.frames.get(i).palette, again.frames.get(i).palette),
                    "Lee palette " + i);
        }
        Files.write(Paths.get(args[1]).resolve("lee-reencoded.cpr"), packed);
        Random random = new Random(22);
        byte[][] buffers = {new byte[16384], new byte[16384]};
        List<PlusVideoCodec.Frame> frames = new ArrayList<>();
        int[] palette = new int[16];
        for (int i = 0; i < 16; i++) palette[i] = i * 273;
        for (int n = 0; n < 40; n++) {
            byte[] target = new byte[16384];
            if (n % 4 == 0) {
                random.nextBytes(target);
            } else {
                System.arraycopy(buffers[(n & 1) ^ 1], 0, target, 0, 16384);
                for (int k = 0; k < 200; k++)
                    target[random.nextInt(16384)] = (byte) random.nextInt();
            }
            for (int y = 0; y < 8; y++)
                Arrays.fill(target, y * 2048 + 2000, (y + 1) * 2048, (byte) 0);
            byte[] stream =
                    PlusVideoCodec.encodeFrame(target, buffers[n & 1], buffers[(n & 1) ^ 1]);
            check(stream.length <= 16384, "Worst-case visible screen fits bank");
            int read = PlusVideoCodec.decodeFrame(stream, 0, buffers[n & 1], buffers[(n & 1) ^ 1]);
            check(
                    read == stream.length && Arrays.equals(target, buffers[n & 1]),
                    "Mixed delta/LZ roundtrip " + n);
            if (n < 8) frames.add(new PlusVideoCodec.Frame(target, palette));
        }
        byte[] test = PlusVideoCodec.cartridge(frames, 6, 0);
        Files.write(Paths.get(args[1]).resolve("test-player.cpr"), test);
        check(PlusVideoCodec.decode(test).frames.size() == 8, "Synthetic cartridge");
        check(
                PlusVideoCodec.decode(PlusVideoCodec.cartridge(frames, 0, 0)).fps() == 8.0,
                "Fixed 8 fps cadence metadata");
        Path m4 = Paths.get(args[1]).resolve("codec-test.jmv");
        try (PlusVideoM4.Writer w = new PlusVideoM4.Writer(m4, 0)) {
            for (PlusVideoCodec.Frame f : frames) w.append(f);
        }
        PlusVideoCodec.Clip stream = PlusVideoM4.read(m4);
        check(stream.frames.size() == frames.size() && stream.fps() == 8, "M4 metadata");
        for (int i = 0; i < frames.size(); i++)
            check(
                    Arrays.equals(frames.get(i).screen, stream.frames.get(i).screen)
                            && Arrays.equals(frames.get(i).palette, stream.frames.get(i).palette),
                    "M4 frame " + i);
        check(PlusVideoM4.player().length == 16512, "Native AMSDOS player size");
        for (int cut : new int[] {0, 11, 120, test.length - 1})
            try {
                PlusVideoCodec.decode(Arrays.copyOf(test, cut));
                throw new AssertionError("Truncated CPR accepted");
            } catch (IOException expected) {
            }
        try {
            PlusVideoCodec.decodeFrame(
                    new byte[] {(byte) 0xc1, 1, 0, 0}, 0, new byte[16384], new byte[16384]);
            throw new AssertionError("Bad LZ accepted");
        } catch (IOException expected) {
        }
        List<PlusVideoCodec.Frame> oversized = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            byte[] bytes = new byte[16384];
            random.nextBytes(bytes);
            for (int row = 0; row < 8; row++)
                Arrays.fill(bytes, row * 2048 + 2000, (row + 1) * 2048, (byte) 0);
            oversized.add(new PlusVideoCodec.Frame(bytes, palette));
        }
        try {
            PlusVideoCodec.cartridge(oversized, 6, 0);
            throw new AssertionError("Capacity limit ignored");
        } catch (IOException expected) {
        }
        byte[] rgb = new byte[96000];
        for (int i = 0; i < rgb.length; i++) rgb[i] = (byte) (i * 13);
        int[] p = PlusVideoConverter.palette(rgb, null);
        check(p[0] == 0, "black pen reserved");
        PlusVideoCodec.Frame quantized = PlusVideoConverter.frame(rgb, p, true);
        check(
                quantized.image().getWidth() == 320 && quantized.image().getHeight() == 200,
                "pixel-aspect preview");
        System.out.println(
                "PASS Lee 72-frame lossless re-encode, delta/LZ/overlap, worst-case screen, bank packing, palette, malformed data and capacity bounds");
    }
}
