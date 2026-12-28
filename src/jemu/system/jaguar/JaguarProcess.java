/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      In-process Java core session.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.jaguar;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import jemu.system.jaguar.java.JavaJaguarCore;

/**
 * In-process Java core session. Historical name/API retained for frontend tests. No executable
 * extraction, JNI, subprocess, pipe protocol or OS dependency.
 */
final class JaguarProcess implements AutoCloseable {
    static final class Frame {
        int width, height, fps, pc;
        int[] pixels = new int[0];
        short[] audio = new short[0];
        byte[] data = new byte[0];
        String error;
    }

    private final JavaJaguarCore core = new JavaJaguarCore();
    private boolean closed, loaded;
    private int buttons, keypad;
    private final Path logFile;

    JaguarProcess(Path root) throws IOException {
        this(root, 1);
    }

    JaguarProcess(Path root, int mode) throws IOException {
        core.setGameDriveMode(mode);
        Files.createDirectories(root.resolve("save"));
        logFile = root.resolve("jaguar-java.log");
    }

    private Frame frame(JavaJaguarCore.Frame result) {
        Frame f = new Frame();
        f.fps = core.fps();
        f.pc = core.pc();
        if (result != null) {
            f.width = result.width;
            f.height = result.height;
            f.pixels = result.pixels;
            f.audio = result.audio;
        }
        return f;
    }

    synchronized Frame call(int command, int a, int b, byte[] blob) throws IOException {
        if (closed) throw new IOException("Jaguar Java core is closed");
        if (command != 'L' && !loaded) throw new IOException("Load a Jaguar cartridge first");
        Frame f;
        try {
            switch (command) {
                case 'L':
                    core.load(Paths.get(new String(blob, StandardCharsets.UTF_8)));
                    loaded = true;
                    return frame(null);
                case 'F':
                    buttons = a;
                    keypad = b;
                    return frame(core.frame(a, b));
                case 'R':
                    core.reset();
                    buttons = keypad = 0;
                    return frame(null);
                case 'E':
                    f = frame(null);
                    f.data = core.eeprom();
                    return f;
                case 'T':
                    core.eeprom(blob);
                    return frame(null);
                case 'S':
                    f = frame(null);
                    f.data = core.save();
                    return f;
                case 'W':
                    core.restore(blob);
                    buttons = keypad = 0;
                    return frame(core.preview());
                case 'M':
                    if (a < 0 || b < 0 || b > 65536 || (long) a + b > 0x200000)
                        throw new IOException("Jaguar debugger RAM range");
                    f = frame(null);
                    f.data = java.util.Arrays.copyOfRange(core.ram, a, a + b);
                    return f;
                case 'G':
                    f = frame(null);
                    f.data = new byte[18 * 4];
                    ByteBuffer.wrap(f.data)
                            .order(ByteOrder.LITTLE_ENDIAN)
                            .asIntBuffer()
                            .put(core.registers());
                    return f;
                case 'I':
                    f = frame(null);
                    f.data = new byte[21];
                    int[] masks = {16, 32, 64, 128};
                    for (int i = 0; i < 4; i++)
                        f.data[i] = (byte) ((buttons & masks[i]) != 0 ? 1 : 0);
                    int[] keys = {10, 7, 4, 1, 0, 8, 5, 2, 11, 9, 6, 3};
                    for (int i = 0; i < 12; i++)
                        f.data[4 + i] = (byte) ((keypad & (1 << keys[i])) != 0 ? 1 : 0);
                    int[] fire = {256, 1, 2, 8, 4};
                    for (int i = 0; i < 5; i++)
                        f.data[16 + i] = (byte) ((buttons & fire[i]) != 0 ? 1 : 0);
                    return f;
                case 'J':
                    f = frame(null);
                    f.data =
                            new byte[] {
                                (byte) core.gameDriveMode(), (byte) (core.gameDriveActive() ? 1 : 0)
                            };
                    return f;
                default:
                    throw new IOException(
                            "Unsupported Jaguar Java diagnostic command: " + (char) command);
            }
        } catch (RuntimeException | StackOverflowError e) {
            if (command == 'F') {
                try {
                    StringWriter text = new StringWriter();
                    e.printStackTrace(new PrintWriter(text));
                    text.append(core.diagnostics());
                    Files.write(
                            logFile,
                            text.toString().getBytes(StandardCharsets.UTF_8),
                            StandardOpenOption.CREATE,
                            StandardOpenOption.APPEND);
                } catch (IOException ignored) {
                }
            }
            throw new IOException(
                    "Jaguar Java: " + e.getClass().getSimpleName() + ": " + e.getMessage(), e);
        }
    }

    public synchronized void close() {
        closed = true;
    }
}
