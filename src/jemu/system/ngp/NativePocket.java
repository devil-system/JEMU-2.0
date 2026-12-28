/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Small JNI surface; all access is serialized by PocketMachine.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ngp;

import java.io.*;
import java.nio.file.*;

/** Small JNI surface; all access is serialized by PocketMachine. */
final class NativePocket {
    static {
        String os = System.getProperty("os.name", "").toLowerCase();
        String arch = System.getProperty("os.arch", "");
        if (!os.contains("windows") || !(arch.equals("amd64") || arch.equals("x86_64")))
            throw new UnsupportedOperationException(
                    "Neo Geo Pocket currently requires 64-bit Windows Java");
        try (InputStream in =
                NativePocket.class.getResourceAsStream("native/windows-x86_64/jemu_ngp.dll")) {
            if (in == null) throw new IOException("Pocket native library is missing from JEMU.jar");
            Path dir = Files.createTempDirectory("jemu-ngp-");
            Path dll = dir.resolve("jemu_ngp.dll");
            Files.copy(in, dll);
            dir.toFile().deleteOnExit();
            dll.toFile().deleteOnExit();
            System.load(dll.toAbsolutePath().toString());
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    static native long create(byte[] bios, boolean mono);

    static native void destroy(long h);

    static native void load(long h, byte[] rom);

    static native void reset(long h);

    static native int advance(
            long h, int buttons, int[] video, short[] audio, long[] info, boolean single);

    static native byte[] read(long h, int address, int length);

    static native void write(long h, int address, int value);

    static native int[] registers(long h);

    static native boolean dirty(long h);

    static native byte[] flash(long h);

    static native void restoreFlash(long h, byte[] flash);

    static native void clearDirty(long h);
}
