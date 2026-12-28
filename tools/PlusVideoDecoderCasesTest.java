/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks video-decoder packet cases and boundary conditions.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.nio.file.*;
import java.io.*;

public class PlusVideoDecoderCasesTest {
    static void cmd(ByteArrayOutputStream o, int type, int n, int seed) {
        PlusVideoCodec.command(o, type, n);
        if (type == 2) for (int k = 0; k < n; k++) o.write(seed + k * 17);
        if (type == 3) {
            if (seed == 1) o.write(1);
            else {
                o.write(0x81);
                o.write(0);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Path out = Paths.get(args[0]);
        Files.createDirectories(out);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        all.write(
                new byte[] {
                    'J', 'P', 'M', 'V', 1, 0, (byte) 160, (byte) 200, 2, 0, 3, 0, 0, 0, 0, 0
                });
        ByteArrayOutputStream first = new ByteArrayOutputStream();
        cmd(first, 2, 63, 29);
        int at = 63;
        while (at < 16384) {
            int n = Math.min(255, 16384 - at);
            cmd(first, 3, n, 1);
            at += n;
        }
        first.write(0);
        first.write(0);
        ByteArrayOutputStream second = new ByteArrayOutputStream();
        for (int type = 0; type < 4; type++)
            for (int n = 1; n < 64; n++) cmd(second, type, n, n * 3);
        for (int n = 1; n < 64; n++) cmd(second, 3, n, 256);
        for (int type = 0; type < 4; type++)
            for (int n : new int[] {64, 128, 192, 255}) cmd(second, type, n, type == 3 ? 256 : 11);
        second.write(0);
        second.write(0);
        for (byte[] record : new byte[][] {first.toByteArray(), second.toByteArray()}) {
            all.write(record.length);
            all.write(record.length >>> 8);
            for (int i = 0; i < 16; i++) {
                int c = i * 273;
                all.write(c);
                all.write(c >>> 8);
            }
            all.write(record);
        }
        Files.write(out.resolve("VIDEO.JMV"), all.toByteArray());
        PlusVideoM4.installPlayer(out);
        PlusVideoM4.read(out.resolve("VIDEO.JMV"));
        System.out.println(
                "PASS crafted stream: all short counts/types, extended lengths, LZ short/long offsets and overlap");
    }
}
