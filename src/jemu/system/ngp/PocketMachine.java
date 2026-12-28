/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Owns one native machine.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ngp;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.zip.*;

/** Owns one native machine. A monitor protects JNI pointers from UI/debugger access. */
final class PocketMachine implements AutoCloseable {
    final int[] pixels = new int[160 * 152];
    final short[] audio = new short[4096];
    final long[] info = new long[6];
    private long handle;
    private final byte[] bios;
    private final boolean monochrome;
    private final Path saveDirectory;
    private Path saveFile;
    private boolean loaded;

    PocketMachine(byte[] bios, boolean monochrome, Path saveDirectory) {
        this.bios = bios.clone();
        this.monochrome = monochrome;
        this.saveDirectory = saveDirectory;
        handle = NativePocket.create(bios, monochrome);
    }

    synchronized boolean isLoaded() {
        return loaded;
    }

    synchronized void load(byte[] rom) throws Exception {
        if (rom.length < 64 || rom.length > 0x400000)
            throw new IOException("Pocket ROM must be 64 bytes to 4 MB");
        int entry = (rom[0x1c] & 255) | ((rom[0x1d] & 255) << 8) | ((rom[0x1e] & 255) << 16);
        if (!((entry >= 0x200000 && entry < 0x400000) || (entry >= 0x800000 && entry < 0xa00000)))
            throw new IOException("Invalid Neo Geo Pocket cartridge entry point");
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(rom);
        StringBuilder id = new StringBuilder();
        for (byte b : hash) id.append(String.format("%02x", b & 255));
        Path nextFile = saveDirectory.resolve(id.toString() + ".flash.gz");
        long next = NativePocket.create(bios, monochrome);
        try {
            NativePocket.load(next, rom);
            NativePocket.reset(next);
            if (Files.isRegularFile(nextFile)) NativePocket.restoreFlash(next, readSave(nextFile));
            flushSave();
        } catch (Exception e) {
            NativePocket.destroy(next);
            throw e;
        }
        NativePocket.destroy(handle);
        handle = next;
        saveFile = nextFile;
        loaded = true;
        java.util.Arrays.fill(info, 0);
        java.util.Arrays.fill(pixels, 0xff000000);
    }

    private static byte[] readSave(Path file) throws IOException {
        byte[] bytes = new byte[0x400000];
        int pos = 0;
        try (InputStream in = new GZIPInputStream(Files.newInputStream(file))) {
            while (pos < bytes.length) {
                int n = in.read(bytes, pos, bytes.length - pos);
                if (n < 0) break;
                pos += n;
            }
            if (pos != bytes.length || in.read() != -1)
                throw new IOException("Invalid Pocket save: " + file);
        }
        return bytes;
    }

    synchronized void reset() {
        if (handle == 0) return;
        byte[] flash = loaded ? NativePocket.flash(handle) : null;
        boolean dirty = loaded && NativePocket.dirty(handle);
        // Persist before clearing the latch, so a failed disk write can be retried.
        if (dirty) writeSave(flash);
        // Reset reloads ROM cells: retain the inserted cartridge's actual flash contents.
        NativePocket.reset(handle);
        if (flash != null) NativePocket.restoreFlash(handle, flash);
        java.util.Arrays.fill(info, 0);
    }

    synchronized int advance(int buttons, boolean single) {
        if (handle == 0 || !loaded) {
            info[0] = single ? 1 : 102485;
            return 0;
        }
        return NativePocket.advance(handle, buttons, pixels, audio, info, single);
    }

    synchronized byte[] read(int address, int length) {
        return handle == 0 ? new byte[length] : NativePocket.read(handle, address, length);
    }

    synchronized void write(int address, int value) {
        if (handle != 0) NativePocket.write(handle, address, value);
    }

    synchronized int[] registers() {
        return handle == 0 ? new int[10] : NativePocket.registers(handle);
    }

    synchronized void flushSave() {
        if (handle != 0 && loaded && NativePocket.dirty(handle)) {
            writeSave(NativePocket.flash(handle));
            NativePocket.clearDirty(handle);
        }
    }

    private void writeSave(byte[] flash) {
        if (saveFile == null) return;
        Path tmp = null;
        try {
            Files.createDirectories(saveDirectory);
            tmp = Files.createTempFile(saveDirectory, "flash-", ".tmp");
            try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(tmp))) {
                out.write(flash);
            }
            try {
                Files.move(
                        tmp,
                        saveFile,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, saveFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot save Pocket cartridge: " + saveFile, e);
        } finally {
            if (tmp != null)
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                }
        }
    }

    public synchronized void close() {
        if (handle != 0)
            try {
                flushSave();
            } finally {
                NativePocket.destroy(handle);
                handle = 0;
                loaded = false;
            }
    }
}
