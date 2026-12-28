/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Manages named machine-specific firmware profiles.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import jemu.ui.Settings;

/** Named, per-model ROM path sets. A single INI value stores the whole staged transaction. */
public final class RomProfiles {
    private RomProfiles() {}

    private static String key(String model) {
        return "ROM_PROFILES_" + (model == null ? "" : model.toUpperCase(Locale.ROOT));
    }

    static String encoded(String model) {
        return Settings.get(key(model), "");
    }

    public static final class Profile {
        public final String id;
        private String name;
        public final Map<String, String> paths = new LinkedHashMap<String, String>();

        private Profile(String id, String name, Map<String, String> paths) {
            this.id = id;
            this.name = name;
            this.paths.putAll(paths);
        }

        public String name() {
            return name;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    public static final class State {
        private final LinkedHashMap<String, Profile> profiles =
                new LinkedHashMap<String, Profile>();
        private String active;

        public List<Profile> profiles() {
            return Collections.unmodifiableList(new ArrayList<Profile>(profiles.values()));
        }

        public Profile active() {
            Profile p = profiles.get(active);
            if (p == null) throw new IllegalStateException("No active ROM profile");
            return p;
        }

        public void select(String id) {
            if (!profiles.containsKey(id))
                throw new IllegalArgumentException("Unknown ROM profile");
            active = id;
        }

        private String checkedName(String name, String except) {
            if (name == null) throw new IllegalArgumentException("Enter a profile name");
            name = name.trim();
            if (name.isEmpty() || name.length() > 120)
                throw new IllegalArgumentException(
                        "Profile names must contain 1 to 120 characters");
            for (char c : name.toCharArray())
                if (Character.isISOControl(c))
                    throw new IllegalArgumentException(
                            "Profile names cannot contain control characters");
            for (Profile p : profiles.values())
                if (!p.id.equals(except) && p.name.equalsIgnoreCase(name))
                    throw new IllegalArgumentException("A profile with this name already exists");
            return name;
        }

        public Profile create(String name, Map<String, String> paths) {
            String clean = checkedName(name, null);
            Profile p = new Profile(UUID.randomUUID().toString(), clean, paths);
            profiles.put(p.id, p);
            active = p.id;
            return p;
        }

        public void rename(String id, String name) {
            Profile p = profiles.get(id);
            if (p == null) throw new IllegalArgumentException("Unknown ROM profile");
            p.name = checkedName(name, id);
        }

        public void remove(String id) {
            if (!profiles.containsKey(id))
                throw new IllegalArgumentException("Unknown ROM profile");
            if (profiles.size() == 1)
                throw new IllegalArgumentException("Keep at least one ROM profile");
            profiles.remove(id);
            if (id.equals(active)) active = profiles.keySet().iterator().next();
        }
    }

    public static State load(String model) {
        String encoded = encoded(model);
        if (!encoded.isEmpty())
            try {
                Properties values = new Properties();
                values.load(
                        new StringReader(
                                new String(
                                        Base64.getDecoder().decode(encoded),
                                        StandardCharsets.UTF_8)));
                if (!"1".equals(values.getProperty("version")))
                    throw new IOException("Unsupported profile version");
                State state = new State();
                String order = values.getProperty("order", "");
                for (String id : order.split(",")) {
                    if (!id.matches("[A-Za-z0-9-]+") || state.profiles.containsKey(id))
                        throw new IOException("Invalid profile identifier");
                    String name = state.checkedName(values.getProperty(id + ".name"), null);
                    Map<String, String> paths = new LinkedHashMap<String, String>();
                    String prefix = id + ".rom.";
                    for (String property : values.stringPropertyNames())
                        if (property.startsWith(prefix)) {
                            String slot =
                                    new String(
                                            Base64.getUrlDecoder()
                                                    .decode(property.substring(prefix.length())),
                                            StandardCharsets.UTF_8);
                            String path = values.getProperty(property);
                            if (!path.isEmpty()) paths.put(slot, path);
                        }
                    state.profiles.put(id, new Profile(id, name, paths));
                }
                state.select(values.getProperty("active"));
                return state;
            } catch (IOException | IllegalArgumentException ex) {
                System.err.println(
                        "Invalid saved ROM profiles for "
                                + model
                                + "; using the previous ROM selection: "
                                + ex.getMessage());
            }
        // Reading an old installation never writes or migrates its INI until Save is clicked.
        Map<String, String> legacy =
                RomOverrides.decode(
                        Settings.get(
                                "ROM_SELECTION_"
                                        + (model == null ? "" : model.toUpperCase(Locale.ROOT)),
                                ""));
        State state = new State();
        state.profiles.put(
                "default", new Profile("default", legacy.isEmpty() ? "Default" : "Custom", legacy));
        state.active = "default";
        return state;
    }

    public static void save(String model, State state) throws IOException {
        if (state == null || state.profiles.isEmpty())
            throw new IllegalArgumentException("Keep at least one ROM profile");
        state.active();
        Properties values = new Properties();
        values.setProperty("version", "1");
        values.setProperty("active", state.active);
        values.setProperty("order", String.join(",", state.profiles.keySet()));
        for (Profile profile : state.profiles.values()) {
            state.checkedName(profile.name, profile.id);
            values.setProperty(profile.id + ".name", profile.name);
            for (Map.Entry<String, String> e : profile.paths.entrySet())
                if (e.getValue() != null && !e.getValue().isEmpty()) {
                    String slot =
                            Base64.getUrlEncoder()
                                    .withoutPadding()
                                    .encodeToString(e.getKey().getBytes(StandardCharsets.UTF_8));
                    values.setProperty(
                            profile.id + ".rom." + slot, new File(e.getValue()).getCanonicalPath());
                }
        }
        StringWriter writer = new StringWriter();
        values.store(writer, "Named ROM profiles; file paths only");
        Settings.set(
                key(model),
                Base64.getEncoder()
                        .encodeToString(writer.toString().getBytes(StandardCharsets.UTF_8)));
    }
}
