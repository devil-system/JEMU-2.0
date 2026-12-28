/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Versioned, checked state container; no Java object deserialization.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.jaguar;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.Arrays;
import java.util.zip.*;

/** Versioned, checked state container; no Java object deserialization. */
final class JaguarStateFile {
    static final int MAGIC = 0x4a475331, VERSION = 1, MAX_PAYLOAD = 32 * 1024 * 1024;

    static final class State {
        final int mode;
        final byte[] payload;

        State(int m, byte[] p) {
            mode = m;
            payload = p;
        }
    }

    private static byte[] hash(byte[] b) throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256").digest(b);
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    static void write(Path file, byte[] rom, int mode, byte[] payload) throws IOException {
        if (rom == null
                || rom.length != 32
                || mode < 0
                || mode > 2
                || payload.length < 32
                || payload.length > MAX_PAYLOAD) throw new IOException("Invalid state data");
        file = file.toAbsolutePath();
        Files.createDirectories(file.getParent());
        Path tmp = Files.createTempFile(file.getParent(), "jaguar-state-", ".tmp");
        try {
            try (DataOutputStream out =
                    new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp)))) {
                out.writeInt(MAGIC);
                out.writeInt(VERSION);
                out.write(rom);
                out.writeInt(mode);
                out.writeInt(payload.length);
                out.write(hash(payload));
                out.write(payload);
            }
            try {
                Files.move(
                        tmp,
                        file,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    static State read(Path file, byte[] rom) throws IOException {
        if (Files.size(file) > MAX_PAYLOAD) throw new IOException("Jaguar state file is too large");
        try (DataInputStream in =
                new DataInputStream(new GZIPInputStream(Files.newInputStream(file)))) {
            if (in.readInt() != MAGIC || in.readInt() != VERSION)
                throw new IOException("Unsupported Jaguar state format");
            byte[] expectedROM = new byte[32];
            in.readFully(expectedROM);
            if (!Arrays.equals(rom, expectedROM))
                throw new IOException(
                        "This state belongs to a different cartridge. Load the matching game first.");
            int mode = in.readInt(), n = in.readInt();
            if (mode < 0 || mode > 2 || n < 32 || n > MAX_PAYLOAD)
                throw new IOException("Invalid Jaguar state header");
            byte[] expected = new byte[32];
            in.readFully(expected);
            byte[] payload = new byte[n];
            in.readFully(payload);
            if (in.read() != -1 || !Arrays.equals(expected, hash(payload)))
                throw new IOException("Jaguar state is damaged");
            return new State(mode, payload);
        }
    }
}
