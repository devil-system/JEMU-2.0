/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Transactional cartridge loading and separate, atomic EEPROM persistence.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.jaguar;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

/** Transactional cartridge loading and separate, atomic EEPROM persistence. */
final class JaguarMachine implements AutoCloseable {
    private final Path root;
    private JaguarProcess core;
    private Path saveFile, cartridge;
    private int gameDriveMode = 1;
    private byte[] previousSave, cartridgeHash;
    private int pc, fps = 60054;
    private boolean crashSaved;

    JaguarMachine(Path root) {
        this.root = root;
    }

    synchronized void load(Path path) throws Exception {
        path = path.toAbsolutePath();
        long size = Files.size(path);
        if (size < 2 || size > 16 * 1024 * 1024)
            throw new IOException("Invalid Jaguar cartridge size");
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path));
        StringBuilder id = new StringBuilder();
        for (byte b : digest) id.append(String.format("%02x", b & 255));
        Path nextFile = root.resolve("save").resolve(id + ".sav");
        flushSave();
        JaguarProcess next = new JaguarProcess(root, gameDriveMode);
        try {
            JaguarProcess.Frame result =
                    next.call('L', 0, 0, path.toString().getBytes(StandardCharsets.UTF_8));
            if (Files.isRegularFile(nextFile)) next.call('T', 0, 0, Files.readAllBytes(nextFile));
            if (core != null) core.close();
            core = next;
            cartridge = path;
            cartridgeHash = digest;
            saveFile = nextFile;
            previousSave = null;
            pc = result.pc;
            fps = result.fps;
            crashSaved = false;
        } catch (Exception e) {
            next.close();
            throw e;
        }
    }

    synchronized int gameDriveMode() {
        return gameDriveMode;
    }

    synchronized void setGameDriveMode(int mode) throws Exception {
        if (mode < 0 || mode > 2) throw new IllegalArgumentException("GameDrive mode");
        if (mode == gameDriveMode) return;
        int old = gameDriveMode;
        gameDriveMode = mode;
        try {
            if (cartridge != null) load(cartridge);
        } catch (Exception e) {
            gameDriveMode = old;
            throw e;
        }
    }

    synchronized boolean loaded() {
        return core != null;
    }

    synchronized JaguarProcess.Frame frame(int buttons, int keypad) throws IOException {
        if (core == null) return null;
        try {
            JaguarProcess.Frame f = core.call('F', buttons, keypad, null);
            pc = f.pc;
            fps = f.fps;
            return f;
        } catch (IOException error) {
            if (!crashSaved) {
                crashSaved = true;
                Path target = defaultStatePath();
                target =
                        target.resolveSibling(
                                target.getFileName()
                                        .toString()
                                        .replaceFirst("\\.jgs$", ".crash.jgs"));
                try {
                    saveState(target);
                    System.err.println("[Jaguar] Diagnostic state saved: " + target);
                } catch (IOException saveError) {
                    error.addSuppressed(saveError);
                }
            }
            throw error;
        }
    }

    synchronized void reset() throws IOException {
        if (core != null) {
            flushSave();
            core.call('R', 0, 0, null);
            crashSaved = false;
        }
    }

    synchronized Path defaultStatePath() {
        String name =
                cartridge == null
                        ? "Jaguar"
                        : cartridge.getFileName().toString().replaceFirst("\\.[^.]*$", "");
        return root.resolve("state").resolve(name + ".jgs").toAbsolutePath();
    }

    synchronized void saveState(Path file) throws IOException {
        if (core == null) throw new IOException("Load a cartridge first");
        JaguarStateFile.write(file, cartridgeHash, gameDriveMode, core.call('S', 0, 0, null).data);
    }

    synchronized JaguarProcess.Frame loadState(Path file) throws Exception {
        if (core == null || cartridge == null)
            throw new IOException("Load the matching cartridge first");
        JaguarStateFile.State saved = JaguarStateFile.read(file, cartridgeHash);
        flushSave();
        JaguarProcess next = new JaguarProcess(root, saved.mode);
        try {
            next.call('L', 0, 0, cartridge.toString().getBytes(StandardCharsets.UTF_8));
            JaguarProcess.Frame result = next.call('W', 0, 0, saved.payload);
            core.close();
            core = next;
            gameDriveMode = saved.mode;
            previousSave = null;
            pc = result.pc;
            fps = result.fps;
            crashSaved = false;
            return result;
        } catch (Exception e) {
            next.close();
            throw e;
        }
    }

    synchronized int pc() {
        return pc;
    }

    synchronized int fps() {
        return fps;
    }

    synchronized byte[] read(int address, int length) throws IOException {
        if (core != null) return core.call('M', address, length, null).data;
        byte[] b = new byte[length];
        Arrays.fill(b, (byte) 255);
        return b;
    }

    synchronized void flushSave() throws IOException {
        if (core == null || saveFile == null) return;
        byte[] bytes = core.call('E', 0, 0, null).data;
        if (bytes.length == 0 || Arrays.equals(bytes, previousSave)) return;
        Files.createDirectories(saveFile.getParent());
        Path tmp = Files.createTempFile(saveFile.getParent(), "jaguar-", ".tmp");
        try {
            Files.write(tmp, bytes);
            try {
                Files.move(
                        tmp,
                        saveFile,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, saveFile, StandardCopyOption.REPLACE_EXISTING);
            }
            previousSave = bytes;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public synchronized void close() {
        if (core != null)
            try {
                flushSave();
            } catch (IOException e) {
                System.err.println("[Jaguar] Save failed: " + e.getMessage());
            } finally {
                core.close();
                core = null;
            }
    }
}
