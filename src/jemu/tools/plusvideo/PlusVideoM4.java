/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Sequential M4 file, two screen buffers and a 2K read-ahead cache on the CPC.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import jemu.util.assembler.Z80Assembler;
/** Sequential M4 file, two screen buffers and a 2K read-ahead cache on the CPC. */
public final class PlusVideoM4 {
    private PlusVideoM4() {}

    public static final class Writer implements Closeable {
        private final RandomAccessFile out;
        private final byte[][] history = {new byte[16384], new byte[16384]};
        private int count;
        private final boolean classic;

        public Writer(Path file, int hold) throws IOException {
            this(file, hold, false);
        }

        public Writer(Path file, int hold, boolean classic) throws IOException {
            this(file, hold, classic, 8);
        }

        public Writer(Path file, int hold, boolean classic, int fps) throws IOException {
            if (fps < 5 || fps > 8) throw new IOException("Frame rate must be 5 to 8 fps");
            this.classic = classic;
            out = new RandomAccessFile(file.toFile(), "rw");
            out.setLength(0);
            out.write(
                    new byte[] {
                        'J',
                        'P',
                        'M',
                        'V',
                        1,
                        0,
                        (byte) 160,
                        (byte) 200,
                        0,
                        0,
                        (byte) (8 - fps),
                        (byte) hold,
                        (byte) (classic ? 1 : 0),
                        0,
                        0,
                        0
                    });
        }

        public void append(PlusVideoCodec.Frame frame) throws IOException {
            if (count == 65535) throw new IOException("M4 stream exceeds 65535 frames");
            byte[] data =
                    PlusVideoCodec.encodeFrame(
                            frame.screen, history[count & 1], history[(count & 1) ^ 1]);
            if (data.length > 16350)
                throw new IOException("Compressed frame exceeds the native player's RAM buffer");
            out.write(data.length);
            out.write(data.length >>> 8);
            for (int c : frame.palette) {
                if (classic) c = ClassicVideoPalette.hardware(c);
                out.write(c);
                out.write(c >>> 8);
            }
            out.write(data);
            history[count & 1] = frame.screen;
            count++;
        }

        public int count() {
            return count;
        }

        public void close() throws IOException {
            try {
                out.seek(8);
                out.write(count);
                out.write(count >>> 8);
            } finally {
                out.close();
            }
        }
    }

    public static PlusVideoCodec.Clip read(Path path) throws IOException {
        try (InputStream head = Files.newInputStream(path)) {
            byte[] signature = new byte[4];
            if (head.read(signature) == 4 && new String(signature, "US-ASCII").equals("JPV9"))
                return V9990Video.read(path);
        }

        try (DataInputStream in =
                new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            byte[] h = new byte[16];
            in.readFully(h);
            if (!new String(h, 0, 4, "US-ASCII").equals("JPMV")
                    || h[4] != 1
                    || h[5] != 0
                    || (h[6] & 255) != 160
                    || (h[7] & 255) != 200
                    || h[10] < 0
                    || h[10] > 3
                    || h[12] < 0
                    || h[12] > 1) throw new IOException("Unsupported M4 video header");
            boolean classic = h[12] == 1;
            int count = PlusVideoCodec.u16(h, 8);
            if (count < 1 || count > 4800)
                throw new IOException("Preview supports 1 to 4800 frames (10 minutes)");
            List<PlusVideoCodec.Frame> frames = new ArrayList<>();
            byte[][] history = {new byte[16384], new byte[16384]};
            for (int i = 0; i < count; i++) {
                int n = in.readUnsignedByte() | in.readUnsignedByte() << 8;
                if (n < 2 || n > 16350) throw new IOException("Invalid packed frame size");
                int[] p = new int[16];
                for (int k = 0; k < 16; k++) {
                    int value = in.readUnsignedByte() | in.readUnsignedByte() << 8;
                    if (classic && value > 31) throw new IOException("Invalid CPC hardware colour");
                    p[k] = classic ? ClassicVideoPalette.HARDWARE[value] : value & 4095;
                }
                byte[] data = new byte[n];
                in.readFully(data);
                if (PlusVideoCodec.decodeFrame(data, 0, history[i & 1], history[(i & 1) ^ 1]) != n)
                    throw new IOException("Trailing frame data");
                frames.add(new PlusVideoCodec.Frame(history[i & 1], p, classic));
            }
            if (in.read() != -1) throw new IOException("Trailing stream data");
            return new PlusVideoCodec.Clip(
                    frames,
                    h[10],
                    h[11] & 255,
                    0,
                    classic ? "CPC M4 video v1" : "Plus M4 video v1");
        }
    }

    public static byte[] player() throws IOException {
        return player(false);
    }

    public static byte[] player(boolean classic) throws IOException {
        byte[] code =
                Z80Assembler.assembleText(
                                Paths.get("plus-video-m4.asm"), PlusVideoM4Player.source(classic))
                        .bytes;
        if (code.length > 0x4000) throw new IOException("M4 player exceeds RAM code area");
        byte[] file = new byte[128 + 16384];
        System.arraycopy(code, 0, file, 128, code.length);
        System.arraycopy("PLAYER  BIN".getBytes("US-ASCII"), 0, file, 1, 11);
        file[18] = 2;
        PlusVideoCodec.word(file, 21, 0x5000);
        PlusVideoCodec.word(file, 24, 0x4000);
        PlusVideoCodec.word(file, 26, 0x5000);
        PlusVideoCodec.word(file, 64, 0x4000);
        int sum = 0;
        for (int i = 0; i < 67; i++) sum += file[i] & 255;
        PlusVideoCodec.word(file, 67, sum);
        return file;
    }

    public static void installPlayer(Path folder) throws IOException {
        installPlayer(folder, false);
    }

    public static void installPlayer(Path folder, boolean classic) throws IOException {
        Files.write(folder.resolve("PLAYER.BIN"), player(classic));
        Files.write(
                folder.resolve("README.txt"),
                Arrays.asList(
                        classic
                                ? "JEMU CPC M4 video - normal 27-colour palette."
                                : "JEMU Plus M4 video - silent MODE 0, selected frame-rate source sampling.",
                        "Copy PLAYER.BIN and VIDEO.JMV into the same M4 folder.",
                        "On the selected CPC model with M4: select that directory, then RUN\"PLAYER.BIN\".",
                        "Keep VIDEO.JMV unchanged. Playback loops; reset to exit.",
                        "The native Z80 player uses standard M4 packet ports, not emulator-only shortcuts.",
                        "Actual playback speed depends on compression, Z80 decoding and SD latency.",
                        "M4 is a CPC expansion; use CPR export for a standalone GX4000."),
                java.nio.charset.StandardCharsets.UTF_8);
    }
}
