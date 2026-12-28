/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks replacement of previously generated video output.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.nio.file.*;
import java.io.*;
import java.util.*;

public class PlusVideoOverwriteTest {
    static final String[] N = {"PLAYER.BIN", "VIDEO.JMV", "README.txt"};

    static byte[][] snapshot(Path folder) throws Exception {
        byte[][] s = new byte[3][];
        for (int i = 0; i < 3; i++) s[i] = Files.readAllBytes(folder.resolve(N[i]));
        return s;
    }

    static void same(Path folder, byte[][] before) throws Exception {
        for (int i = 0; i < 3; i++)
            if (!Arrays.equals(before[i], Files.readAllBytes(folder.resolve(N[i]))))
                throw new AssertionError("Existing export changed on failure: " + N[i]);
    }

    public static void main(String[] args) throws Exception {
        Path b = Paths.get(args[0]), dir = b.resolve("existing-export"), input = Paths.get(args[2]);
        Files.createDirectories(dir);
        for (String n : N) Files.write(dir.resolve(n), ("old " + n).getBytes("UTF-8"));
        Files.write(dir.resolve("notes.txt"), new byte[] {11, 22, 33});
        Files.createDirectories(dir.resolve("other"));
        Files.write(dir.resolve("other/keep.dat"), new byte[] {44});
        new PlusVideoConverter()
                .convertM4(args[1], input, dir, 0, 2, 12, true, 0, () -> false, n -> {});
        if (PlusVideoM4.read(dir.resolve("VIDEO.JMV")).frames.size() != 16)
            throw new AssertionError("First replace");
        new PlusVideoConverter()
                .frameRate(5)
                .halfRows(true)
                .convertM4(args[1], input, dir, 0, 2, 12, true, 0, () -> false, n -> {});
        PlusVideoCodec.Clip clip = PlusVideoM4.read(dir.resolve("VIDEO.JMV"));
        if (clip.frames.size() != 10 || clip.fps() != 5) throw new AssertionError("Second replace");
        if (Files.size(dir.resolve("PLAYER.BIN")) != 16512
                || Files.size(dir.resolve("notes.txt")) != 3
                || Files.size(dir.resolve("other/keep.dat")) != 1)
            throw new AssertionError("Unrelated files changed");
        byte[][] before = snapshot(dir);
        try {
            new PlusVideoConverter()
                    .convertM4(
                            "no-such-ffmpeg-jemu",
                            input,
                            dir,
                            0,
                            2,
                            12,
                            true,
                            0,
                            () -> false,
                            n -> {});
            throw new AssertionError("Expected decoder failure");
        } catch (IOException expected) {
        }
        same(dir, before);
        try {
            new PlusVideoConverter()
                    .convertM4(args[1], input, dir, 0, 2, 12, true, 0, () -> true, n -> {});
            throw new AssertionError("Expected cancellation");
        } catch (java.util.concurrent.CancellationException expected) {
        }
        same(dir, before);
        if (System.getProperty("os.name").toLowerCase().contains("windows")) {
            try (RandomAccessFile locked =
                    new RandomAccessFile(dir.resolve("README.txt").toFile(), "r")) {
                try {
                    new PlusVideoConverter()
                            .frameRate(6)
                            .convertM4(
                                    args[1], input, dir, 0, 2, 12, true, 0, () -> false, n -> {});
                    throw new AssertionError("Expected locked-file failure");
                } catch (IOException expected) {
                }
            }
            same(dir, before);
        }
        try (java.util.stream.Stream<Path> files = Files.list(b)) {
            if (files.anyMatch(v -> v.getFileName().toString().startsWith("jemu-m4-video-")))
                throw new AssertionError("Stage leaked after handled failure");
        }
        System.out.println(
                "PASS repeated M4 overwrite, new metadata, unrelated files/subfolders kept, decoder failure/cancel preserve old set, partial-install locked-file rollback");
    }
}
