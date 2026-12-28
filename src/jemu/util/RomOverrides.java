/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Applies user-selected firmware paths to system ROM lookups.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import jemu.ui.Settings;
import jemu.core.device.*;

/** Per-model firmware assignments. Contains paths only, never ROM payloads. */
public final class RomOverrides {
    private RomOverrides() {}

    public static final String LOWER = "@cpc/lower";

    public static String upper(int slot) {
        return "@cpc/upper/" + slot;
    }

    private static final Properties catalogue = new Properties();
    private static final Map<String, Set<String>> observed =
            new ConcurrentHashMap<String, Set<String>>();
    private static final Map<String, Map<String, String>> runtime =
            new ConcurrentHashMap<String, Map<String, String>>();
    private static final Map<String, Cached> cache = new ConcurrentHashMap<String, Cached>();

    static {
        try (InputStream in =
                RomOverrides.class.getResourceAsStream("/jemu/ui/rom-catalog.properties")) {
            if (in != null) catalogue.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static String key(String model) {
        return model == null ? "" : model.toUpperCase(Locale.ROOT);
    }

    private static final class Cached {
        final String encoded;
        final Map<String, String> values;

        Cached(String e, Map<String, String> v) {
            encoded = e;
            values = Collections.unmodifiableMap(v);
        }
    }

    static Map<String, String> decode(String value) {
        Map<String, String> map = new LinkedHashMap<String, String>();
        if (!value.isEmpty())
            try {
                Properties p = new Properties();
                p.load(
                        new StringReader(
                                new String(
                                        Base64.getDecoder().decode(value),
                                        StandardCharsets.UTF_8)));
                for (String name : p.stringPropertyNames())
                    if (!p.getProperty(name).isEmpty()) map.put(name, p.getProperty(name));
            } catch (IllegalArgumentException | IOException e) {
                System.err.println("Invalid saved ROM selection; using defaults");
            }
        return map;
    }

    public static Map<String, String> load(String model) {
        String id = key(model),
                profiles = RomProfiles.encoded(model),
                value =
                        profiles.isEmpty()
                                ? "legacy:" + Settings.get("ROM_SELECTION_" + id, "")
                                : "profiles:" + profiles;
        Cached old = cache.get(id);
        if (old != null && old.encoded.equals(value))
            return new LinkedHashMap<String, String>(old.values);
        Map<String, String> map =
                profiles.isEmpty()
                        ? decode(value.substring(7))
                        : new LinkedHashMap<String, String>(RomProfiles.load(model).active().paths);
        cache.put(id, new Cached(value, map));
        return new LinkedHashMap<String, String>(map);
    }

    public static void save(String model, Map<String, String> paths) throws IOException {
        if (!RomProfiles.encoded(model).isEmpty()) {
            RomProfiles.State state = RomProfiles.load(model);
            state.active().paths.clear();
            state.active().paths.putAll(paths);
            RomProfiles.save(model, state);
            return;
        }
        Map<String, String> clean = new TreeMap<String, String>();
        for (Map.Entry<String, String> e : paths.entrySet())
            if (e.getValue() != null && !e.getValue().isEmpty())
                clean.put(e.getKey(), new File(e.getValue()).getCanonicalPath());
        if (clean.isEmpty()) {
            Settings.set("ROM_SELECTION_" + key(model), "");
            return;
        }
        Properties p = new Properties();
        p.putAll(clean);
        StringWriter out = new StringWriter();
        p.store(out, "ROM paths");
        Settings.set(
                "ROM_SELECTION_" + key(model),
                Base64.getEncoder()
                        .encodeToString(out.toString().getBytes(StandardCharsets.UTF_8)));
    }

    public static void captureForMachine(String model) {
        runtime.put(
                key(model),
                Collections.unmodifiableMap(new LinkedHashMap<String, String>(load(model))));
    }

    public static Map<String, String> activeSelection(String model) {
        Map<String, String> saved = runtime.get(key(model));
        return saved == null ? load(model) : new LinkedHashMap<String, String>(saved);
    }

    public static boolean isCpc(String model) {
        String id = key(model);
        for (ComputerDescriptor d : Computer.COMPUTERS)
            if (d.key.equalsIgnoreCase(id))
                return d.className.startsWith("jemu.system.cpc.") && !id.startsWith("GX4000");
        return false;
    }

    public static boolean isPlus(String model) {
        return isCpc(model) && key(model).contains("PLUS");
    }

    public static void observe(String model, String path) {
        if (model == null
                || path == null
                || !path.contains("/rom/")
                || path.toLowerCase(Locale.ROOT).endsWith(".mem")) return;
        observed.computeIfAbsent(key(model), k -> new ConcurrentSkipListSet<String>()).add(path);
    }

    public static boolean requested(String model, String path) {
        Set<String> paths = observed.get(key(model));
        return paths != null && paths.contains(RomFiles.canonicalPath(path));
    }

    public static String replacement(String model, String path) {
        Map<String, String> map = activeSelection(model);
        String special = null;
        if (isCpc(model)) {
            String file = path.substring(path.lastIndexOf('/') + 1).toUpperCase(Locale.ROOT);
            if (!isPlus(model)
                    && (file.equals("CPCLOW.ROM")
                            || file.equals("OS464.ROM")
                            || file.equals("OS664.ROM"))) special = LOWER;
            else if (file.equals("CPCBASIC.ROM")
                    || file.equals("BASIC464.ROM")
                    || file.equals("BASIC664.ROM")) special = upper(0);
            else if (file.equals("AMSDOS.ROM")) special = upper(7);
            else if (file.equals("DKSPEECH.ROM")) special = upper(5);
            else if (file.equals("M4ROM.ROM") || file.equals("CPCDOS.ROM")) special = upper(6);
        }
        if (special != null && map.containsKey(special)) return map.get(special);
        return map.get(path);
    }

    public static final class Slot {
        public final String id, label, defaultPath;
        public final int exactSize;

        Slot(String id, String label, String path, int size) {
            this.id = id;
            this.label = label;
            defaultPath = path;
            exactSize = size;
        }

        public String selection(Map<String, String> map) {
            String s = map.get(id);
            return s == null ? "" : s;
        }
    }

    public static List<Slot> slots(String model) {
        return slots(model, Collections.<String>emptySet());
    }

    public static List<Slot> slots(String model, Collection<String> additional) {
        String id = key(model);
        if (id.equals("ATARI2600") || id.equals("SG1000") || id.startsWith("GX4000"))
            return Collections.emptyList();
        Set<String> paths = new TreeSet<String>();
        String list = catalogue.getProperty(id, "");
        if (!list.isEmpty()) paths.addAll(Arrays.asList(list.split(",")));
        paths.addAll(observed.getOrDefault(id, Collections.<String>emptySet()));
        for (String saved : additional) if (!saved.startsWith("@")) paths.add(saved);
        for (String saved : load(model).keySet()) if (!saved.startsWith("@")) paths.add(saved);
        List<Slot> rows = new ArrayList<Slot>();
        if (isCpc(model)) {
            String os =
                    id.contains("464")
                            ? "OS464.ROM"
                            : id.contains("664") ? "OS664.ROM" : "CPCLOW.ROM";
            String basic =
                    id.contains("464")
                            ? "BASIC464.ROM"
                            : id.contains("664") ? "BASIC664.ROM" : "CPCBASIC.ROM";
            rows.add(
                    new Slot(
                            LOWER,
                            "Lower ROM",
                            isPlus(model) ? "System cartridge page 0" : "system/cpc/rom/" + os,
                            16384));
            for (int n = 0; n < 16; n++) {
                String automatic =
                        n == 0
                                ? (isPlus(model)
                                        ? "System cartridge page 1"
                                        : "system/cpc/rom/" + basic)
                                : n == 7
                                        ? (isPlus(model)
                                                ? "System cartridge page 3"
                                                : "system/cpc/rom/AMSDOS.ROM")
                                        : n == 5
                                                ? "Automatic (DK'tronics speech if enabled)"
                                                : n == 6
                                                        ? "Automatic (M4 / CPCDOS if enabled)"
                                                        : "Automatic / empty";
                rows.add(new Slot(upper(n), "Upper ROM " + n, automatic, 16384));
            }
            paths.removeIf(
                    path -> {
                        String f =
                                path.substring(path.lastIndexOf('/') + 1).toUpperCase(Locale.ROOT);
                        return Arrays.asList(
                                        "CPCLOW.ROM",
                                        "OS464.ROM",
                                        "OS664.ROM",
                                        "CPCBASIC.ROM",
                                        "BASIC464.ROM",
                                        "BASIC664.ROM",
                                        "AMSDOS.ROM",
                                        "DKSPEECH.ROM",
                                        "M4ROM.ROM",
                                        "CPCDOS.ROM")
                                .contains(f);
                    });
        }
        for (String path : paths) {
            String low = path.toLowerCase(Locale.ROOT);
            if (low.endsWith(".sbt")
                    || low.endsWith(".dsk")
                    || low.endsWith(".mem")
                    || low.endsWith("rom.key")) continue;
            rows.add(new Slot(path, path.substring(path.lastIndexOf('/') + 1), path, 0));
        }
        return rows;
    }

    public static boolean available(String model) {
        return !slots(model).isEmpty();
    }

    public static byte[] readSlot(String path) throws IOException {
        byte[] data = RomFiles.readFile(new File(path));
        if (data.length != 16384)
            throw new IOException(
                    "CPC ROM banks must contain exactly 16384 bytes: "
                            + path
                            + " (got "
                            + data.length
                            + ")");
        return data;
    }

    public static void validate(Map<String, String> map) throws IOException {
        for (Map.Entry<String, String> e : map.entrySet()) {
            File f = new File(e.getValue());
            if (!f.isFile()) throw new FileNotFoundException("Selected ROM not found: " + f);
            if (f.length() == 0 || f.length() > 64L * 1024 * 1024)
                throw new IOException("Invalid ROM size: " + f);
            String lower = f.getName().toLowerCase(Locale.ROOT);
            if (lower.endsWith(".zip") || lower.endsWith(".7z") || lower.endsWith(".rar"))
                throw new IOException("Extract the ROM image from its archive first: " + f);
            byte[] data =
                    e.getKey().startsWith("@cpc/") ? readSlot(f.getPath()) : RomFiles.readFile(f);
            if (data.length == 0) throw new IOException("Empty ROM: " + f);
        }
    }
    /** Patch selected system-ROM pages in a private copy; never edit a user's CPR. */
    public static byte[] patchPlusSystem(String model, byte[] cartridge) throws IOException {
        Map<String, String> map = activeSelection(model);
        int[] banks = {0, 1, 3};
        String[] keys = {LOWER, upper(0), upper(7)};
        byte[] result = cartridge;
        for (int index = 0; index < keys.length; index++)
            if (map.containsKey(keys[index])) {
                if (result == cartridge) result = cartridge.clone();
                byte[] replacement = readSlot(map.get(keys[index]));
                int offset = -1;
                if (result.length >= 12
                        && result[0] == 'R'
                        && result[1] == 'I'
                        && result[2] == 'F'
                        && result[3] == 'F') {
                    for (int p = 12; p + 8 <= result.length; ) {
                        long len =
                                (result[p + 4] & 255L)
                                        | ((result[p + 5] & 255L) << 8)
                                        | ((result[p + 6] & 255L) << 16)
                                        | ((result[p + 7] & 255L) << 24);
                        if (len > result.length - p - 8)
                            throw new IOException("Invalid Plus system cartridge chunk");
                        String chunk = new String(result, p, 4, StandardCharsets.US_ASCII);
                        if (chunk.equals(String.format(Locale.ROOT, "cb%02d", banks[index]))
                                && len >= 16384) {
                            offset = p + 8;
                            break;
                        }
                        p += (int) (8 + len + (len & 1));
                    }
                } else if (result.length % 16384 == 0
                        && result.length >= (banks[index] + 1) * 16384)
                    offset = banks[index] * 16384;
                if (offset < 0)
                    throw new IOException("System cartridge has no 16K ROM page " + banks[index]);
                System.arraycopy(replacement, 0, result, offset, 16384);
            }
        return result;
    }
}
