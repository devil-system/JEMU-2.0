/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks frame-rate selection and timing in video conversion.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.nio.file.*;
import java.util.*;

public class PlusVideoFpsTest {
    public static void main(String[] args) throws Exception {
        Path b = Paths.get(args[0]);
        System.out.println(
                "Player length="
                        + jemu.util.assembler.Z80Assembler.assembleText(
                                        Paths.get("video.asm"), PlusVideoPlayer.source())
                                .bytes
                                .length);
        for (int fps = 5; fps <= 8; fps++) {
            PlusVideoConverter c = new PlusVideoConverter().frameRate(fps);
            PlusVideoCodec.Clip preview =
                    c.preview(args[1], Paths.get(args[2]), 0, 2, 12, true, () -> false, n -> {});
            if (preview.frames.size() != 2 * fps || preview.fps() != fps)
                throw new AssertionError("Preview " + fps);
            byte[] video =
                    c.convert(
                            args[1],
                            Paths.get(args[2]),
                            0,
                            2,
                            0,
                            12,
                            true,
                            0,
                            () -> false,
                            n -> {});
            PlusVideoCodec.Clip decoded = PlusVideoCodec.decode(video);
            if (decoded.frames.size() != 2 * fps || decoded.fps() != fps)
                throw new AssertionError("CPR " + fps);
            Files.write(b.resolve("video-" + fps + ".cpr"), video);
            List<PlusVideoCodec.Frame> still = new ArrayList<>();
            int[] palette = new int[16];
            for (int i = 0; i < 85; i++)
                still.add(new PlusVideoCodec.Frame(new byte[16384], palette));
            Files.write(
                    b.resolve("cadence-" + fps + ".cpr"),
                    PlusVideoCodec.cartridge(still, fps - 8, 0));
            for (boolean classic : new boolean[] {false, true}) {
                Path folder = b.resolve((classic ? "classic-" : "plus-") + fps);
                Files.createDirectories(folder);
                try (PlusVideoM4.Writer w =
                        new PlusVideoM4.Writer(folder.resolve("VIDEO.JMV"), 0, classic, fps)) {
                    for (PlusVideoCodec.Frame frame : still) w.append(frame);
                }
                PlusVideoM4.installPlayer(folder, classic);
                PlusVideoCodec.Clip stream = PlusVideoM4.read(folder.resolve("VIDEO.JMV"));
                if (stream.frames.size() != 85 || stream.fps() != fps)
                    throw new AssertionError("M4 rate " + fps);
            }
            System.out.println(
                    "PASS "
                            + fps
                            + " fps: two-second preview/CPR "
                            + (2 * fps)
                            + " frames, classic/Plus M4 metadata and unrestricted native-player fixtures");
        }
        try {
            new PlusVideoConverter().frameRate(4);
            throw new AssertionError("Invalid rate accepted");
        } catch (IllegalArgumentException expected) {
        }
    }
}
