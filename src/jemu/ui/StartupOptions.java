/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Validated command line and one-shot startup work, shared by every UI.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.awt.Window;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import jemu.core.device.*;
import jemu.core.device.storage.floppy.*;

/** Validated command line and one-shot startup work, shared by every UI. */
public final class StartupOptions {
    private static StartupOptions active = new StartupOptions();
    final Map<String, String> values = new LinkedHashMap<String, String>();
    final List<Medium> media = new ArrayList<Medium>();
    boolean help, version, list, paused, fullscreen, noRestore, saveConfig;
    int scale;
    private String[] originalArgs = new String[0];
    private boolean prepared;

    static final class Medium {
        final String kind, path;

        Medium(String kind, String path) {
            this.kind = kind;
            this.path = path;
        }
    }

    private StartupOptions() {}

    static StartupOptions parse(String[] args) {
        args = normalizeBootWildcard(args);
        StartupOptions o = new StartupOptions();
        o.originalArgs = args.clone();
        Set<String> seen = new HashSet<String>();
        boolean positional = false;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (arg.equals("--")) {
                positional = true;
                continue;
            }
            if (!positional && arg.startsWith("-")) {
                String name = arg, value = null;
                int eq = arg.indexOf('=');
                if (eq >= 0) {
                    name = arg.substring(0, eq);
                    value = arg.substring(eq + 1);
                }
                if (name.equals("-h")) name = "--help";
                if (name.equals("--disk-a")) name = "--disk";
                if (!seen.add(name)) throw new IllegalArgumentException("Repeated option: " + name);
                switch (name) {
                    case "--help":
                        o.help = true;
                        break;
                    case "--version":
                        o.version = true;
                        break;
                    case "--list-systems":
                        o.list = true;
                        break;
                    case "--paused":
                        o.paused = true;
                        break;
                    case "--fullscreen":
                        o.fullscreen = true;
                        break;
                    case "--no-restore-media":
                        o.noRestore = true;
                        break;
                    case "--save-config":
                        o.saveConfig = true;
                        break;
                    case "--system":
                    case "--theme":
                    case "--config":
                    case "--scale":
                    case "--boot":
                    case "--boot-command":
                    case "--boot-delay":
                    case "--disk":
                    case "--disk-b":
                    case "--disk-c":
                    case "--disk-d":
                    case "--tape":
                    case "--cartridge":
                    case "--hdd":
                    case "--cdrom":
                    case "--state":
                        if (value == null) {
                            if (i + 1 >= args.length || args[i + 1].startsWith("--"))
                                throw new IllegalArgumentException("Missing value for " + name);
                            value = args[++i];
                        }
                        if (value.trim().isEmpty())
                            throw new IllegalArgumentException("Empty value for " + name);
                        if (name.equals("--scale")) {
                            try {
                                o.scale = Integer.parseInt(value);
                            } catch (NumberFormatException e) {
                                throw new IllegalArgumentException(
                                        "--scale requires an integer from 1 to 4");
                            }
                            if (o.scale < 1 || o.scale > 4)
                                throw new IllegalArgumentException("--scale must be from 1 to 4");
                        } else if (Arrays.asList(
                                        "--system",
                                        "--theme",
                                        "--config",
                                        "--boot",
                                        "--boot-command",
                                        "--boot-delay")
                                .contains(name)) o.values.put(name, value);
                        else o.media.add(new Medium(name.substring(2), value));
                        continue;
                    default:
                        throw new IllegalArgumentException(
                                "Unknown option: " + name + " (use --help)");
                }
                if (value != null)
                    throw new IllegalArgumentException(name + " does not take a value");
            } else {
                if (!seen.add("file"))
                    throw new IllegalArgumentException(
                            "Only one unnamed file is allowed; use named media options");
                o.media.add(new Medium("file", arg));
            }
        }
        if (o.values.containsKey("--boot") && o.values.containsKey("--boot-command"))
            throw new IllegalArgumentException("Choose --boot or --boot-command, not both");
        if (o.values.containsKey("--boot-delay")) {
            try {
                double d = Double.parseDouble(o.values.get("--boot-delay"));
                if (!Double.isFinite(d) || d < 0 || d > 300) throw new NumberFormatException();
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("--boot-delay must be 0..300 emulated seconds");
            }
        }
        if (o.values.containsKey("--boot")) StartupBoot.validateName(o.values.get("--boot"));
        if (o.values.containsKey("--theme")) theme(o.values.get("--theme"));
        if (o.values.containsKey("--system"))
            o.values.put("--system", system(o.values.get("--system")).key);
        if (o.media.size() > 1)
            for (Medium m : o.media)
                if (m.kind.equals("file"))
                    throw new IllegalArgumentException(
                            "Use named media options when loading multiple files");
        return o;
    }

    /**
     * Windows java.exe may expand a quoted '*' after PowerShell removes the quotes.
     * sun.java.command retains the pre-expansion form. Collapse only an exact current-directory
     * expansion, preserving any following options/media.
     */
    static String[] normalizeBootWildcard(String[] args) {
        if (!System.getProperty("os.name", "").startsWith("Windows")
                || !java.util.regex.Pattern.compile("(?:^|\\s)--boot\\s+\\*(?:$|\\s)")
                        .matcher(System.getProperty("sun.java.command", ""))
                        .find()) return args;
        String[] files = new File(".").list();
        if (files == null || files.length == 0) return args;
        for (int i = 0; i < args.length - 1; i++)
            if (args[i].equals("--boot") && !args[i + 1].equals("*")) {
                if (args.length < i + 1 + files.length) return args;
                boolean matches = true;
                for (int j = 0; j < files.length; j++)
                    if (!args[i + 1 + j].equals(files[j])) {
                        matches = false;
                        break;
                    }
                if (matches) {
                    List<String> result = new ArrayList<String>();
                    result.addAll(Arrays.asList(args).subList(0, i + 1));
                    result.add("*");
                    result.addAll(Arrays.asList(args).subList(i + 1 + files.length, args.length));
                    return result.toArray(new String[result.size()]);
                }
            }
        return args;
    }

    static LauncherDialog.Theme theme(String value) {
        try {
            return LauncherDialog.Theme.valueOf(value.toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                    "Unknown theme: "
                            + value
                            + "; choose classic, retro-dark, retro-bright or terminal");
        }
    }

    static ComputerDescriptor system(String id) {
        if (id.equalsIgnoreCase("cpc6128plus")) id = "6128PLUS";
        for (ComputerDescriptor d : Computer.COMPUTERS) if (d.key.equalsIgnoreCase(id)) return d;
        throw new IllegalArgumentException("Unknown system: " + id + " (use --list-systems)");
    }

    static void printHelp(PrintStream out) {
        out.println(
                "JEMU 2.0 - command-line options\nUsage: java -jar JEMU.jar [options] [file]\n");
        out.println("  --help, -h             Show this help without opening a window");
        out.println(
                "  --version              Show version\n  --list-systems         List system IDs (case insensitive)");
        out.println(
                "  --system ID            Select a computer or console\n  --config FILE          Use another INI (relative to current directory)");
        out.println("  --theme NAME           classic | retro-dark | retro-bright | terminal");
        out.println(
                "  --disk FILE            Insert disk in A / DF0\n  --disk-b FILE          Insert disk in B / DF1 (where supported)\n  --disk-c FILE          Insert disk in C / DF2 (where supported)\n  --disk-d FILE          Insert disk in D / DF3 (where supported)");
        out.println(
                "  --tape FILE            Insert a tape\n  --cartridge FILE       Load a cartridge\n  --state FILE           Load a snapshot explicitly");
        out.println(
                "  --hdd FILE             Mount first HDD (where supported)\n  --cdrom FILE           Mount a CD image (where supported)");
        out.println("  --boot NAME            Run a file using the system's BASIC/OS command");
        out.println("  --boot-command TEXT    Type a literal command (\\n separates lines)");
        out.println("  --boot-delay SECONDS   Minimum delay in emulated time (default 5)");
        out.println(
                "  --fullscreen           Start in fullscreen\n  --scale 1..4           Integer scale of source pixels (windowed)");
        out.println(
                "  --paused               Start paused\n  --no-restore-media     Do not restore the last medium");
        out.println(
                "  --save-config          Save explicit settings and startup media preferences");
        out.println(
                "\nOptions normally apply only to this session. Explicit media suppress last-medium restore.\nAn unnamed file uses the selected system; it does not guess the machine.\nUse -- before a filename beginning with '-'. Quote paths containing spaces.\nUnsupported media operations produce an error; they are not silently ignored.");
        out.println(
                "\nExamples:\n  java -jar JEMU.jar --system CPC6128 --theme retro-dark --disk \"Demo.dsk\"\n  java -jar JEMU.jar --system 6128PLUS --paused --scale 2");
    }

    /** Returns false for informational commands; no AWT toolkit is initialized. */
    static boolean configure(String[] args) throws Exception {
        StartupOptions o = parse(args);
        if (o.help) {
            printHelp(System.out);
            return false;
        }
        if (o.version) {
            System.out.println("JEMU 2.0");
            return false;
        }
        if (o.list) {
            for (ComputerDescriptor d : Computer.COMPUTERS)
                System.out.printf(
                        "%-20s %s - %s%s%n", d.key, d.brand, d.name, d.shown ? "" : " [variant]");
            return false;
        }
        String config = o.values.get("--config");
        if (config != null) {
            Path p = Paths.get(config).toAbsolutePath().normalize();
            if (Files.exists(p) && !Files.isRegularFile(p))
                throw new IllegalArgumentException("Configuration is not a file: " + p);
            if (!Files.exists(p) && !Files.isDirectory(p.getParent()))
                throw new IllegalArgumentException(
                        "Configuration directory does not exist: " + p.getParent());
            if (Files.exists(p))
                try (InputStream input = Files.newInputStream(p)) {
                    input.read();
                } catch (IOException ex) {
                    throw new IllegalArgumentException("Configuration is unreadable: " + p, ex);
                }
            System.setProperty("jemu.config", p.toString());
        }
        ComputerDescriptor model =
                system(
                        o.values.containsKey("--system")
                                ? o.values.get("--system")
                                : Settings.get("COMPUTER", Computer.DEFAULT_COMPUTER));
        Class<?> machine =
                Class.forName(model.className, false, StartupOptions.class.getClassLoader());
        Set<String> slots = new HashSet<String>();
        for (Medium m : o.media) {
            Path p = Paths.get(m.path);
            if (!Files.isRegularFile(p))
                throw new IllegalArgumentException("Media file is missing: " + p.toAbsolutePath());
            try (InputStream in = Files.newInputStream(p)) {
                in.read();
            } catch (IOException ex) {
                throw new IllegalArgumentException(
                        "Media file is unreadable: " + p.toAbsolutePath(), ex);
            }
            if (!slots.add(m.kind))
                throw new IllegalArgumentException("Repeated medium: " + m.kind);
            if (m.kind.equals("hdd") || m.kind.equals("cdrom")) {
                String method = m.kind.equals("hdd") ? "mountHardDisk" : "mountCDROM";
                if (!has(machine, method, String.class))
                    throw new IllegalArgumentException(
                            "--" + m.kind + " is not supported by " + model.key);
            }
            if (m.kind.startsWith("disk-") && !supportsDiskSlot(machine))
                throw new IllegalArgumentException(
                        "--" + m.kind + " is not supported by " + model.key);
        }
        if (slots.contains("disk") && slots.contains("cartridge"))
            throw new IllegalArgumentException(
                    "Choose either --disk or --cartridge for the primary loader");
        if (o.values.containsKey("--boot") || o.values.containsKey("--boot-command"))
            StartupBoot.validateModel(model);
        active = o;
        if (o.values.containsKey("--system")) Settings.override("COMPUTER", model.key);
        if (o.values.containsKey("--theme"))
            Settings.override(LauncherDialog.THEME_SETTING, theme(o.values.get("--theme")).name());
        // Freeze initial pause during loading; --paused is independent of the stored preference.
        if (o.paused) Settings.override("PAUSE", "true");
        if (o.saveConfig) Settings.persistOverrides();
        return true;
    }

    private static boolean has(Class<?> c, String name, Class<?>... args) {
        try {
            c.getMethod(name, args);
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    private static boolean supportsDiskSlot(Class<?> c) {
        return has(c, "mountFloppy", int.class, String.class)
                || has(c, "mountDisk", int.class, String.class)
                || c.getName().startsWith("jemu.system.cpc.");
    }

    public static boolean restoreMedia() {
        return !active.noRestore && (active.prepared || active.media.isEmpty());
    }

    public static int pixelScale() {
        return active.scale;
    }

    /** Runs while the newly initialized machine is stopped, before its first CPU instruction. */
    public static void prepareComputer(Computer c) {
        StartupOptions o = active;
        if (o.prepared) return;
        o.prepared = true;
        boolean old = Settings.temporaryWrites(!o.saveConfig);
        try {
            int required = 0;
            for (Medium m : o.media)
                if (m.kind.equals("disk")) required = Math.max(required, 1);
                else if (m.kind.startsWith("disk-"))
                    required = Math.max(required, m.kind.charAt(5) - 'a' + 1);
            Drive[] drives = FloppyMedia.drives(c);
            if (required > 0
                    && drives.length < required
                    && has(c.getClass(), "setDriveCount", int.class)) {
                c.getClass().getMethod("setDriveCount", int.class).invoke(c, required);
                Settings.set(
                        "EXTRAS_" + Computer.canonicalModelKey(c.getName()) + "_DRIVES",
                        Integer.toString(required));
            }
            // States are applied last so media are available when restoring CPU/device state.
            for (int pass = 0; pass < 2; pass++)
                for (Medium m : o.media) {
                    if (m.kind.equals("state") != (pass == 1)) continue;
                    String path = new File(m.path).getCanonicalPath();
                    switch (m.kind) {
                        case "hdd":
                            c.loadMountedMedia("mountHardDisk", 0, path);
                            break;
                        case "cdrom":
                            c.loadMountedMedia("mountCDROM", 0, path);
                            break;
                        case "disk":
                        case "disk-b":
                        case "disk-c":
                        case "disk-d":
                            FloppyMedia.mount(
                                    c, m.kind.equals("disk") ? 0 : m.kind.charAt(5) - 'a', path);
                            break;
                        case "state":
                            if (c instanceof jemu.system.jaguar.Jaguar)
                                ((jemu.system.jaguar.Jaguar) c).loadState(Paths.get(path));
                            else c.loadFile(Computer.TYPE_SNAPSHOT, path);
                            break;
                        case "tape":
                            c.loadFile(Computer.TYPE_TAPE_IMAGE, path);
                            break;
                        default:
                            c.loadFile(Computer.TYPE_UNKNOWN, path);
                    }
                    System.out.println("Loaded " + m.kind + ": " + path);
                }
            String boot = o.values.get("--boot"), command = o.values.get("--boot-command");
            if (boot != null || command != null)
                StartupBoot.schedule(
                        c,
                        boot,
                        command,
                        Double.parseDouble(o.values.getOrDefault("--boot-delay", "5")));
        } catch (Exception ex) {
            failure(ex);
        } finally {
            Settings.temporaryWrites(old);
        }
    }

    public static void windowReady(Display display, Window frame) {
        if (active.fullscreen) {
            active.fullscreen = false;
            display.toggleFullscreen();
        }
    }

    static List<String> restartArguments() {
        List<String> args = new ArrayList<String>();
        boolean positional = false;
        for (int i = 0; i < active.originalArgs.length; i++) {
            String a = active.originalArgs[i];
            if (!positional && a.equals("--theme")) {
                i++;
                continue;
            }
            if (!positional && (a.startsWith("--theme=") || a.equals("--save-config"))) continue;
            if (a.equals("--")) positional = true;
            args.add(a);
        }
        return args;
    }

    static void failure(Exception ex) {
        System.err.println("JEMU: " + (ex.getMessage() == null ? ex.toString() : ex.getMessage()));
        System.exit(2);
    }
}
