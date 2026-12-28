/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks encrypted Amiga ROM loading and Cloanto key handling.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.security.MessageDigest;
import jemu.util.RomFiles;
import jemu.core.device.Computer;

/** Run against a private fixture JAR folder, never against a public ROM folder. */
public final class CloantoRomTest {
    static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    static void failure(String name, String message) throws Exception {
        try {
            RomFiles.read(name);
            throw new AssertionError("Expected " + message);
        } catch (IOException e) {
            check(e.getMessage().contains(message), e.toString());
        }
    }

    static String hex(byte[] data) throws Exception {
        StringBuilder text = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(data))
            text.append(String.format("%02x", b & 255));
        return text.toString();
    }

    public static void main(String[] args) throws Exception {
        Path root = RomFiles.applicationDirectory().toPath();
        check(
                root.resolve("PRIVATE_TEST_FIXTURE").toFile().isFile(),
                "Refusing to modify non-test folder");
        Path rom = root.resolve("system/amiga/rom"), keyPath = rom.resolve("rom.key");
        String[] names = {"kick13.rom", "kick205.rom", "kick30.rom"};
        List<String> hashes = Files.readAllLines(root.resolve("expected-hashes.txt"));
        for (int i = 0; i < names.length; i++) {
            check(RomFiles.exists("system/amiga/rom/" + names[i]), "Official alias not found");
            check(
                    hex(RomFiles.read("system/amiga/rom/" + names[i])).equals(hashes.get(i)),
                    "Decoded ROM differs from reference");
        }
        byte[] key = Files.readAllBytes(keyPath);
        try {
            Files.move(keyPath, root.resolve("rom.key"));
            failure("system/amiga/rom/kick13.rom", "requires rom.key in the same folder");
            Files.move(root.resolve("rom.key"), keyPath);
            Files.write(keyPath, new byte[0]);
            failure("system/amiga/rom/kick13.rom", "is empty");
            byte[] wrong = key.clone();
            wrong[0] ^= 1;
            Files.write(keyPath, wrong);
            failure("system/amiga/rom/kick13.rom", "checksum failed");
        } finally {
            Files.write(keyPath, key);
            Arrays.fill(key, (byte) 0);
        }
        Path official = rom.resolve("amiga-os-130.rom");
        byte[] original = Files.readAllBytes(official);
        try {
            byte[] damaged = original.clone();
            damaged[100] ^= 1;
            Files.write(official, damaged);
            failure("system/amiga/rom/kick13.rom", "checksum failed");
            Files.write(official, Arrays.copyOf(original, 100));
            failure("system/amiga/rom/kick13.rom", "payload size");
        } finally {
            Files.write(official, original);
        }
        Path canonical = rom.resolve("kick13.rom");
        try {
            byte[] raw = {1, 2, 3, 4};
            Files.write(canonical, raw);
            check(
                    Arrays.equals(raw, RomFiles.read("system/amiga/rom/kick13.rom")),
                    "Raw ROM / canonical precedence changed");
        } finally {
            Files.deleteIfExists(canonical);
        }
        for (String model : new String[] {"AMIGA500", "AMIGA600", "AMIGA1200"}) {
            Computer machine =
                    model.equals("AMIGA500")
                            ? new jemu.system.amiga.Amiga500(null, model)
                            : model.equals("AMIGA600")
                                    ? new jemu.system.amiga.Amiga600(null, model)
                                    : new jemu.system.amiga.Amiga1200(null, model);
            try {
                machine.initialise();
                machine.setTimer(null);
                for (int i = 0; i < 10000; i++) machine.getProcessor().step();
                System.out.println(
                        "PASS Cloanto Kickstart initialization and 10000 CPU steps: " + model);
            } finally {
                machine.dispose();
            }
        }
        check(Arrays.equals(original, Files.readAllBytes(official)), "ROM file changed");
        check(!Files.exists(canonical), "Decoded ROM persisted");
        System.out.println(
                "PASS aliases, reference hashes, raw precedence, missing/empty/wrong key, corrupt/truncated ROM, no decoded file");
        System.exit(0);
    }
}
