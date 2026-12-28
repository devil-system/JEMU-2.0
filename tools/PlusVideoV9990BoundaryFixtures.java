/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Generates boundary-case fixtures for V9990 video codec tests.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

import jemu.tools.plusvideo.*;
import java.nio.file.*;
import java.io.*;

public class PlusVideoV9990BoundaryFixtures {
    static void word(OutputStream o, int v) throws Exception {
        o.write(v);
        o.write(v >>> 8);
    }

    public static void main(String[] args) throws Exception {
        for (int width : new int[] {256, 512}) {
            Path folder = Paths.get(args[0]).resolve("cases-" + width);
            Files.createDirectories(folder);
            try (OutputStream o = Files.newOutputStream(folder.resolve("VIDEO.JMV"))) {
                o.write(
                        new byte[] {
                            74,
                            80,
                            86,
                            57,
                            1,
                            (byte) (width == 512 ? 1 : 0),
                            (byte) width,
                            (byte) (width >>> 8),
                            4,
                            0,
                            3,
                            0,
                            (byte) 212,
                            0,
                            4,
                            0
                        });
                for (int f = 0; f < 4; f++) {
                    for (int i = 0; i < 16; i++) {
                        int c = i * 2;
                        o.write(c);
                        o.write(c);
                        o.write(c);
                    }
                    int left = width * 212 / 2;
                    o.write((left + 8191) / 8192);
                    int seed = 0;
                    while (left > 0) {
                        int decoded = Math.min(left, 8192);
                        ByteArrayOutputStream packed = new ByteArrayOutputStream();
                        int n = decoded;
                        if (f == 1) {
                            packed.write(255);
                            packed.write(0);
                            n -= 128;
                        }
                        while (n > 0) {
                            int count = Math.min(n, (seed % 128) + 1);
                            if (f == 0) {
                                packed.write(128 | count - 1);
                                packed.write(seed % 3 == 0 ? 0 : seed & 255);
                            } else if (f == 1) {
                                packed.write(count - 1);
                                for (int i = 0; i < count; i++) packed.write((i + seed) * 17);
                            } else if (f == 2) {
                                count = Math.min(n, 128);
                                packed.write(128 | count - 1);
                                packed.write(0);
                            } else {
                                count = Math.min(n, 128);
                                packed.write(128 | count - 1);
                                packed.write(seed % 2 == 0 ? 0 : 255);
                            }
                            n -= count;
                            seed++;
                        }
                        byte[] data = packed.toByteArray();
                        word(o, data.length);
                        word(o, decoded);
                        o.write(data);
                        left -= decoded;
                    }
                }
            }
            PlusVideoM4.read(folder.resolve("VIDEO.JMV"));
            V9990Video.installPlayer(folder);
        }
    }
}
