/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Loads, stores and exposes emulator settings and temporary setting overrides.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.util.Arrays;
import java.util.Properties;

public class Settings {
    static int tried;

    public static void resetSettings() {
        while (file.exists()) {
            try {
                file.delete();
                Thread.sleep(100L);
                tried++;
                if (tried > 10) {
                    System.out.println("Clearing the config failed...");
                    return;
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    private static File file = new File(System.getProperty("jemu.config", "./jemu.ini"));

    private static final Settings instance = new Settings();

    private final Properties props = new Properties();
    private static final java.util.Map<String, String> overrides =
            new java.util.concurrent.ConcurrentHashMap<String, String>();
    private static volatile boolean temporaryWrites;

    public static void override(String key, String value) {
        overrides.put(key, value);
    }

    public static boolean temporaryWrites(boolean enabled) {
        boolean old = temporaryWrites;
        temporaryWrites = enabled;
        return old;
    }

    static final class Snapshot {
        final String key, saved, temporary;

        Snapshot(String key) {
            this.key = key;
            saved = instance.props.getProperty(key);
            temporary = overrides.get(key);
        }

        void restore() {
            if (saved == null) instance.props.remove(key);
            else instance.props.setProperty(key, saved);
            if (temporary == null) overrides.remove(key);
            else overrides.put(key, temporary);
            save();
        }
    }

    static Snapshot snapshot(String key) {
        return new Snapshot(key);
    }

    public static void setPersistent(String key, String value) {
        overrides.remove(key);
        set(key, value);
    }

    public static void persistOverrides() {
        instance.props.putAll(overrides);
        overrides.clear();
        save();
    }

    private Settings() {
        try {
            if (System.getSecurityManager() != null)
                System.getSecurityManager().checkRead(file.getAbsolutePath());
            try (FileInputStream input = new FileInputStream(file)) {
                this.props.load(input);
            }
            System.err.println("loaded " + this.props.size() + " user settings");
        } catch (Throwable t) {
            System.err.println("can't load user settings (" + t.getMessage() + ")");
        }
    }

    public static boolean getBoolean(String key, boolean defaultValue) {
        String value =
                overrides.containsKey(key) ? overrides.get(key) : instance.props.getProperty(key);
        if (value == null) return defaultValue;
        return value.equals("true");
    }

    public static int getInt(String key, int defaultValue) {
        String value =
                overrides.containsKey(key) ? overrides.get(key) : instance.props.getProperty(key);
        if (value == null) return defaultValue;
        return Integer.parseInt(value);
    }

    public static void setBoolean(String key, boolean value) {
        set(key, value ? "true" : "false");
    }

    public static String get(String key, String defaultValue) {
        String value =
                overrides.containsKey(key) ? overrides.get(key) : instance.props.getProperty(key);
        if (value == null) return defaultValue;
        return value;
    }

    public static void set(String key, String value) {
        if (value.equals(get(key, null))) return;
        if (temporaryWrites || overrides.containsKey(key)) {
            overrides.put(key, value);
            return;
        }
        instance.props.setProperty(key, value);
        save();
    }

    private static void save() {
        try {
            File f = new File("./");
            if (System.getSecurityManager() != null)
                System.getSecurityManager().checkWrite(file.getAbsolutePath());
            FileOutputStream fos = new FileOutputStream(file);
            instance.props.store(fos, "[Settings]");
            fos.close();
            StringBuilder contents = new StringBuilder();
            BufferedReader reader = null;
            FileReader fre = new FileReader(file);
            reader = new BufferedReader(fre);
            String text = null;
            while ((text = reader.readLine()) != null)
                contents.append(text).append(System.getProperty("line.separator"));
            reader.close();
            fre.close();
            String result = contents.toString();
            String[] res = result.split("\n");
            Arrays.sort((Object[]) res);
            BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(file));
            for (int i = 0; i < res.length; i++) bos.write((res[i] + '\n').getBytes("UTF-8"));
            bos.close();
        } catch (Throwable t) {
            System.out.println("can't save user settings (" + t.getMessage() + ")");
        }
    }
}
