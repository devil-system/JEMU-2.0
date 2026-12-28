/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks Plus video editor controls and conversion settings.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.nio.file.*;
import java.util.*;

public class PlusVideoEditorTest {
    public static void main(String[] args) throws Exception {
        Path out = Paths.get(args[0]);
        Random random = new Random(551);
        List<PlusVideoCodec.Frame> frames = new ArrayList<>();
        int[] palette = new int[16];
        for (int i = 0; i < 16; i++) palette[i] = i * 273;
        PlusVideoCodec.CartridgeBuilder b = new PlusVideoCodec.CartridgeBuilder(0, 50);
        int count = 0;
        for (int n = 0; n < 40; n++) {
            byte[] screen = new byte[16384];
            random.nextBytes(screen);
            for (int y = 0; y < 8; y++)
                Arrays.fill(screen, y * 2048 + 2000, (y + 1) * 2048, (byte) 0);
            PlusVideoCodec.Frame f = new PlusVideoCodec.Frame(screen, palette);
            frames.add(f);
            if (!b.append(f)) break;
            count++;
        }
        if (count != 31) throw new AssertionError("Expected 31 full-frame banks, got " + count);
        byte[] bytes = b.finish();
        if (b.append(frames.get(count))) throw new AssertionError("Overflow accepted");
        if (!Arrays.equals(bytes, b.finish()))
            throw new AssertionError("Rejected frame changed cartridge");
        PlusVideoCodec.Clip clip = PlusVideoCodec.decode(bytes);
        if (clip.frames.size() != 31 || clip.bankCount != 32 || clip.hold != 50)
            throw new AssertionError("Bad final metadata");
        for (int i = 0; i < count; i++)
            if (!Arrays.equals(frames.get(i).screen, clip.frames.get(i).screen)
                    || !Arrays.equals(palette, clip.frames.get(i).palette))
                throw new AssertionError("Frame " + i);
        Files.write(out.resolve("auto-fit.cpr"), bytes);
        PlusVideoCodec.CartridgeBuilder small = new PlusVideoCodec.CartridgeBuilder(0, 0);
        PlusVideoCodec.Frame black = new PlusVideoCodec.Frame(new byte[16384], palette);
        for (int i = 0; i < 240; i++)
            if (!small.append(black)) throw new AssertionError("Premature stop");
        if (small.append(black) || PlusVideoCodec.decode(small.finish()).frames.size() != 240)
            throw new AssertionError("Frame limit");
        PlusVideoConverter c = new PlusVideoConverter();
        PlusVideoCodec.Clip preview =
                c.preview(args[1], Paths.get(args[2]), 0, 2, 12, true, () -> false, n -> {});
        if (preview.frames.size() != 16 || preview.fps() != 8)
            throw new AssertionError("Preview frame rate");
        byte[] converted =
                c.convert(args[1], Paths.get(args[3]), 0, 8, 0, 12, true, 0, () -> false, n -> {});
        PlusVideoCodec.Clip fitted = PlusVideoCodec.decode(converted);
        if (fitted.frames.size() >= 64 || fitted.frames.isEmpty())
            throw new AssertionError("Expected early capacity stop");
        Files.write(out.resolve("auto-fit-video.cpr"), converted);
        System.out.println(
                "PASS exact 31-frame fit, unchanged rejected frame, 240-frame cap, preview 8 fps, FFmpeg early stop at "
                        + fitted.frames.size()
                        + " / 64 frames");
    }
}
