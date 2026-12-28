/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Locates and reads external system firmware and associated ROM resources.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util;

import java.io.*;
import java.net.URISyntaxException;
import java.util.Arrays;

/** External firmware beside JEMU.jar; bundled firmware remains a development fallback. */
public final class RomFiles {
    private RomFiles() {}

    private static volatile String activeModel = "";
    private static final InheritableThreadLocal<String> modelContext =
            new InheritableThreadLocal<String>();

    public static void selectModel(String model) {
        activeModel = model == null ? "" : model;
    }

    public static String currentModel() {
        String model = modelContext.get();
        return model == null ? activeModel : model;
    }

    public static final class ModelScope implements AutoCloseable {
        private final String previous;

        private ModelScope(String model) {
            previous = modelContext.get();
            modelContext.set(model);
        }

        @Override
        public void close() {
            if (previous == null) modelContext.remove();
            else modelContext.set(previous);
        }
    }

    public static ModelScope forModel(String model) {
        return new ModelScope(model);
    }

    public static void beginStartup(String model) {
        beginStartup();
        selectModel(model);
        modelContext.set(model);
    }

    public static String canonicalPath(String name) {
        return externalPath(name);
    }

    private static void record(String name) {
        String path = externalPath(name);
        if (startup.get() != null) startup.get().add(path);
        RomOverrides.observe(currentModel(), path);
    }

    // Only the selecting thread records startup requests; optional probes never
    // become fatal by themselves (e.g. alternate ST ROMs or SAM speech ROMs).
    private static final ThreadLocal<java.util.LinkedHashSet<String>> startup = new ThreadLocal<>();

    public static void beginStartup() {
        startup.set(new java.util.LinkedHashSet<String>());
    }

    public static void endStartup() {
        startup.remove();
        modelContext.remove();
    }

    public static boolean isStarting() {
        return startup.get() != null;
    }

    public static boolean isRomFailure(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            String text = String.valueOf(cause.getMessage()).toLowerCase(java.util.Locale.ROOT);
            if (text.contains("rom") || text.contains("kickstart") || text.contains("bios"))
                return true;
        }
        return false;
    }

    public static String startupHelp(String model, String romPath, Throwable error) {
        java.util.List<String> requested =
                startup.get() == null
                        ? java.util.Collections.<String>emptyList()
                        : new java.util.ArrayList<>(startup.get());
        StringBuilder text = new StringBuilder("ROM files missing or could not be loaded\n\n");
        text.append("System: ").append(model).append("\n\n");
        text.append(
                "Open Settings > ROM selector to choose system/expansion ROMs, or copy defaults into:\n");
        java.util.Map<String, String> custom = RomOverrides.load(currentModel());
        if (!custom.isEmpty()) {
            text.append("Configured ROM files:\n");
            for (String file : custom.values()) text.append("  ").append(file).append('\n');
            text.append('\n');
        }
        java.util.LinkedHashSet<String> folders = new java.util.LinkedHashSet<>();
        if (romPath != null) folders.add(externalPath(romPath));
        for (String path : requested) folders.add(path.substring(0, path.lastIndexOf('/') + 1));
        for (String folder : folders)
            text.append(new File(applicationDirectory(), folder)).append('\n');
        java.util.LinkedHashSet<String> guides = new java.util.LinkedHashSet<>();
        for (String folder : folders) {
            int slash = folder.indexOf('/', 7);
            if (folder.startsWith("system/") && slash > 0)
                guides.add(folder.substring(0, slash) + "/ROM_SETUP_EN.md");
        }
        for (String guide : guides) {
            File file = new File(applicationDirectory(), guide);
            try {
                boolean installation = false;
                for (String line :
                        java.nio.file.Files.readAllLines(
                                file.toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
                    if (line.startsWith("## Installation")) installation = true;
                    else if (line.startsWith("## ") && installation) break;
                    else if (installation && line.startsWith("| ") && !line.startsWith("| Model")) {
                        text.append('\n')
                                .append(line.replace("`", "").replace("|", " ").trim())
                                .append('\n');
                    }
                }
            } catch (IOException ignored) {
                /* Exact failed path below remains available without the guide. */
            }
        }
        if (!requested.isEmpty()) {
            text.append("\nRequested ROM filenames (some may be alternatives):\n");
            for (String path : requested) text.append("  ").append(path).append('\n');
        }
        text.append(
                "\nWhen copying defaults, keep their exact filenames and subfolders. Selected custom ROMs may keep their own names. Extract ROMs from ZIP archives first.\n");
        text.append("For encrypted Cloanto ROMs, put your rom.key beside the ROM.\n\n");
        text.append("Installation instructions: ROM_LIST_EN.md and ROM_SETUP_EN.txt\n");
        for (String folder : folders) {
            int slash = folder.indexOf('/', 7);
            if (folder.startsWith("system/") && slash > 0) {
                text.append(folder.substring(0, slash)).append("/ROM_SETUP_EN.md\n");
            }
        }
        text.append(
                "\nAfter copying defaults, select this system again; after selecting a ROM profile, use Save & restart.\n");
        text.append("You can also select another system from the Computer menu.\n\n");
        Throwable detail = error;
        while (detail.getCause() != null) detail = detail.getCause();
        text.append("Details: ").append(detail.getMessage());
        return text.toString();
    }

    public static File applicationDirectory() {
        try {
            File source =
                    new File(
                            RomFiles.class
                                    .getProtectionDomain()
                                    .getCodeSource()
                                    .getLocation()
                                    .toURI());
            return source.isDirectory() ? source : source.getParentFile();
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Cannot locate JEMU directory", e);
        }
    }

    /** New releases use full Amiga names; existing development folders still work. */
    public static String systemName(String name) {
        String canonical = name.replaceFirst("^a(500|600|1200)(.*)$", "amiga$1$2");
        return new File(applicationDirectory(), "system/" + canonical).isDirectory()
                        || new File("system/" + canonical).isDirectory()
                ? canonical
                : name;
    }

    public static String systemDirectory(String name) {
        return "system/" + systemName(name);
    }

    private static String externalPath(String name) {
        String path = name.replace('\\', '/');
        while (path.startsWith("/")) path = path.substring(1);
        if (path.startsWith("jemu/")) path = path.substring(5);
        path = path.replace("/roms/", "/rom/");
        if (path.startsWith("system/")) {
            int slash = path.indexOf('/', 7);
            if (slash > 0)
                path = "system/" + systemName(path.substring(7, slash)) + path.substring(slash);
        }
        if (path.equals("system/ngp/bios_hle.bin")) path = "system/ngp/rom/bios_hle.bin";
        if (path.equals("system/cpc/M4ROM.ROM")) path = "system/cpc/rom/M4ROM.ROM";
        return path;
    }

    /** Official Amiga Forever filenames are accepted without renaming. */
    private static String officialAmigaPath(String path) {
        if (!path.startsWith("system/amiga/rom/")) return null;
        String file = path.substring(path.lastIndexOf('/') + 1);
        String alias = null;
        if (file.equals("kick13.rom")) alias = "amiga-os-130.rom";
        else if (file.equals("kick20.rom")) alias = "amiga-os-204.rom";
        else if (file.equals("kick205.rom")) alias = "amiga-os-205-a600.rom";
        else if (file.equals("kick30.rom")) alias = "amiga-os-300-a1200.rom";
        else if (file.equals("kick31.rom")) alias = "amiga-os-310-a1200.rom";
        return alias == null ? null : path.substring(0, path.lastIndexOf('/') + 1) + alias;
    }

    private static File externalFile(String name) {
        String custom = RomOverrides.replacement(currentModel(), externalPath(name));
        if (custom != null && !custom.isEmpty()) return new File(custom);
        return defaultFile(name);
    }

    public static File defaultFile(String name) {
        String path = externalPath(name), alias = officialAmigaPath(path);
        for (File base : new File[] {applicationDirectory(), new File(".")}) {
            File file = new File(base, path);
            if (file.isFile()) return file;
            if (alias != null) {
                file = new File(base, alias);
                if (file.isFile()) return file;
            }
        }
        String legacy = name.replace('\\', '/');
        while (legacy.startsWith("/")) legacy = legacy.substring(1);
        if (!legacy.startsWith("jemu/")) legacy = "jemu/" + legacy;
        File file = new File(applicationDirectory(), legacy);
        return file.isFile() ? file : null;
    }

    public static InputStream open(String name) throws IOException {
        record(name);
        File file = externalFile(name);
        if (file != null) return new FileInputStream(file);
        String resource = name.replace('\\', '/');
        while (resource.startsWith("/")) resource = resource.substring(1);
        if (!resource.startsWith("jemu/")) resource = "jemu/" + resource;
        return RomFiles.class.getResourceAsStream("/" + resource);
    }

    public static boolean exists(String name) {
        try (InputStream in = open(name)) {
            return in != null;
        } catch (IOException e) {
            if (RomOverrides.replacement(currentModel(), externalPath(name)) != null)
                throw new IllegalStateException(
                        "Selected ROM could not be opened: " + name + ": " + e.getMessage(), e);
            return false;
        }
    }

    public static byte[] read(String name) throws IOException {
        record(name);
        File file = externalFile(name);
        try (InputStream in = file == null ? open(name) : new FileInputStream(file)) {
            if (in == null)
                throw new FileNotFoundException(
                        "ROM not found: " + new File(applicationDirectory(), externalPath(name)));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] block = new byte[8192];
            int count;
            while ((count = in.read(block)) != -1) out.write(block, 0, count);
            byte[] data = out.toByteArray();
            byte[] header = "AMIROMTYPE1".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            if (data.length >= header.length
                    && Arrays.equals(header, Arrays.copyOf(data, header.length))) {
                if (file == null)
                    throw new IOException(
                            "Encoded Cloanto ROM must be external, with rom.key in the same folder: "
                                    + name);
                return decodeCloanto(data, file);
            }
            return data;
        }
    }

    /** Read a selected image directly, including official encrypted Cloanto images. */
    public static byte[] readFile(File file) throws IOException {
        if (!file.isFile()) throw new FileNotFoundException("Selected ROM not found: " + file);
        if (file.length() > 64L * 1024 * 1024)
            throw new IOException("ROM image is too large: " + file);
        byte[] data = java.nio.file.Files.readAllBytes(file.toPath());
        byte[] header = "AMIROMTYPE1".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        return data.length >= header.length
                        && Arrays.equals(header, Arrays.copyOf(data, header.length))
                ? decodeCloanto(data, file)
                : data;
    }

    /** Decode only in memory using the user's key. Never persist decoded firmware. */
    private static byte[] decodeCloanto(byte[] encoded, File rom) throws IOException {
        File keyFile = new File(rom.getParentFile(), "rom.key");
        if (!keyFile.isFile())
            throw new IOException("Cloanto ROM requires rom.key in the same folder: " + keyFile);
        byte[] key = java.nio.file.Files.readAllBytes(keyFile.toPath());
        if (key.length == 0) throw new IOException("Cloanto rom.key is empty: " + keyFile);
        int size = encoded.length - 11;
        if (size != 262144 && size != 524288) {
            Arrays.fill(key, (byte) 0);
            throw new IOException(
                    "Unsupported Cloanto Kickstart payload size: " + size + " bytes: " + rom);
        }
        byte[] decoded = new byte[size];
        try {
            for (int i = 0; i < size; i++)
                decoded[i] = (byte) (encoded[i + 11] ^ key[i % key.length]);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
        long sum = 0;
        for (int i = 0; i < size; i += 4) {
            long word =
                    ((decoded[i] & 255L) << 24)
                            | ((decoded[i + 1] & 255L) << 16)
                            | ((decoded[i + 2] & 255L) << 8)
                            | (decoded[i + 3] & 255L);
            sum += word;
            sum = (sum & 0xffffffffL) + (sum >>> 32);
        }
        if (sum != 0xffffffffL) {
            Arrays.fill(decoded, (byte) 0);
            throw new IOException(
                    "Cloanto Kickstart checksum failed; rom.key does not match or ROM is damaged: "
                            + rom);
        }
        return decoded;
    }

    public static byte[] read(String name, int size) throws IOException {
        byte[] data = read(name);
        if (data.length < size)
            throw new IOException(
                    "ROM size mismatch: "
                            + name
                            + ": expected "
                            + size
                            + " bytes, got "
                            + data.length);
        return data.length == size ? data : Arrays.copyOf(data, size);
    }
}
