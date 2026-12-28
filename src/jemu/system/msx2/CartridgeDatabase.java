/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MSX Cartridge Database - identifies ROMs by SHA1 hash.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Map;

/**
 * MSX Cartridge Database - identifies ROMs by SHA1 hash.
 *
 * <p>Reads from "cartridges.db" embedded in the JAR.
 *
 * <p>Format per line: "SHA1HASH":{"n":"Game Name","f":"FormatName"},
 *
 * <p>Format names map to mapper type constants in MSX2Memory.
 */
public class CartridgeDatabase {

    private static CartridgeDatabase instance;

    private final Map<String, CartridgeInfo> database = new HashMap<>();
    private boolean loaded = false;

    // =========================================================================
    // CartridgeInfo - holds name and mapper format for a known ROM
    // =========================================================================

    public static class CartridgeInfo {
        public final String name;
        public final String format;
        public final int mapperType;

        public CartridgeInfo(String name, String format, int mapperType) {
            this.name = name;
            this.format = format;
            this.mapperType = mapperType;
        }

        @Override
        public String toString() {
            return name + " [" + format + "]";
        }
    }

    // =========================================================================
    // Singleton
    // =========================================================================

    public static synchronized CartridgeDatabase getInstance() {
        if (instance == null) {
            instance = new CartridgeDatabase();
            instance.load();
        }
        return instance;
    }

    private CartridgeDatabase() {}

    // =========================================================================
    // Format name -> mapper type mapping
    // =========================================================================

    private static final Map<String, Integer> FORMAT_MAP = new HashMap<>();

    static {
        // Normal / plain ROM types
        FORMAT_MAP.put("Normal", MSX2Memory.MAP_NORMAL);
        FORMAT_MAP.put("Mirrored", MSX2Memory.MAP_NORMAL);
        FORMAT_MAP.put("NotMirrored", MSX2Memory.MAP_NORMAL);
        FORMAT_MAP.put("PlainROM", MSX2Memory.MAP_NORMAL);

        // Konami mappers
        FORMAT_MAP.put("Konami", MSX2Memory.MAP_KONAMI4);
        FORMAT_MAP.put("KonamiSCC", MSX2Memory.MAP_KONAMI5);
        FORMAT_MAP.put("KonamiSCCI", MSX2Memory.MAP_KONAMI5);

        // ASCII mappers
        FORMAT_MAP.put("ASCII8", MSX2Memory.MAP_ASCII8);
        FORMAT_MAP.put("ASCII16", MSX2Memory.MAP_ASCII16);

        // ASCII with SRAM variants -> base mapper type
        FORMAT_MAP.put("ASCII8SRAM2", MSX2Memory.MAP_ASCII8);
        FORMAT_MAP.put("ASCII8SRAM8", MSX2Memory.MAP_ASCII8);
        FORMAT_MAP.put("ASCII16SRAM2", MSX2Memory.MAP_ASCII16);
        FORMAT_MAP.put("ASCII16SRAM8", MSX2Memory.MAP_ASCII16);

        // Koei SRAM variants -> ASCII8 base
        FORMAT_MAP.put("KoeiSRAM8", MSX2Memory.MAP_ASCII8);
        FORMAT_MAP.put("KoeiSRAM32", MSX2Memory.MAP_ASCII8);
        FORMAT_MAP.put("Wizardry", MSX2Memory.MAP_ASCII8);

        // Special mappers
        FORMAT_MAP.put("RType", MSX2Memory.MAP_RTYPE);
        FORMAT_MAP.put("CrossBlaim", MSX2Memory.MAP_CROSSBLAIM);
        FORMAT_MAP.put("HarryFox", MSX2Memory.MAP_HARRYFOX);
        FORMAT_MAP.put("SuperSwangi", MSX2Memory.MAP_SUPERSWANGI);
        FORMAT_MAP.put("Zemina80in1", MSX2Memory.MAP_ZEMINA80);
        FORMAT_MAP.put("Zemina126in1", MSX2Memory.MAP_ZEMINA126);
        FORMAT_MAP.put("Dooly", MSX2Memory.MAP_DOOLY);

        // Generic mappers
        FORMAT_MAP.put("GenericKonami", MSX2Memory.MAP_KONAMI4);
        FORMAT_MAP.put("Generic8", MSX2Memory.MAP_GEN8);
        FORMAT_MAP.put("Generic16", MSX2Memory.MAP_GEN16);

        // Additional special formats -> map to closest supported type
        FORMAT_MAP.put("Manbow2", MSX2Memory.MAP_KONAMI5);
        FORMAT_MAP.put("Manbow2_2", MSX2Memory.MAP_KONAMI5);
        FORMAT_MAP.put("HamarajaNight", MSX2Memory.MAP_KONAMI5);
        FORMAT_MAP.put("Majutsushi", MSX2Memory.MAP_KONAMI4);
        FORMAT_MAP.put("Synthesizer", MSX2Memory.MAP_NORMAL);
        FORMAT_MAP.put("GameMaster2", MSX2Memory.MAP_ASCII8);
        FORMAT_MAP.put("Halnote", MSX2Memory.MAP_ASCII8);
        FORMAT_MAP.put("FMPAC", MSX2Memory.MAP_ASCII8);
        FORMAT_MAP.put("FMPAK", MSX2Memory.MAP_ASCII8);
        FORMAT_MAP.put("MSXWrite", MSX2Memory.MAP_ASCII16);
        FORMAT_MAP.put("MSXDOS2", MSX2Memory.MAP_ASCII16);
        FORMAT_MAP.put("AlQuran", MSX2Memory.MAP_ASCII8);
        FORMAT_MAP.put("AlQuranDecoded", MSX2Memory.MAP_ASCII8);
        FORMAT_MAP.put("SuperLodeRunner", MSX2Memory.MAP_KONAMI4);
        FORMAT_MAP.put("Zemina90in1", MSX2Memory.MAP_ZEMINA80);
        FORMAT_MAP.put("Neo8", MSX2Memory.MAP_ASCII8);
        FORMAT_MAP.put("Neo16", MSX2Memory.MAP_ASCII16);
        FORMAT_MAP.put("ASCII16X", MSX2Memory.MAP_ASCII16);

        // Expansion / internal types -> not cartridge ROMs, map to normal
        FORMAT_MAP.put("BIOS", MSX2Memory.MAP_NORMAL);
        FORMAT_MAP.put("MSX2BIOSExt", MSX2Memory.MAP_NORMAL);
        FORMAT_MAP.put("DiskPatch", MSX2Memory.MAP_NORMAL);
        FORMAT_MAP.put("Nextor16Patch", MSX2Memory.MAP_ASCII16);
        FORMAT_MAP.put("SCCExpansion", MSX2Memory.MAP_KONAMI5);
        FORMAT_MAP.put("SCCIExpansion", MSX2Memory.MAP_KONAMI5);
        FORMAT_MAP.put("MSXMUSIC", MSX2Memory.MAP_NORMAL);
        FORMAT_MAP.put("Kanji1", MSX2Memory.MAP_NORMAL);
        FORMAT_MAP.put("Kanji12", MSX2Memory.MAP_NORMAL);
        FORMAT_MAP.put("KonamiUltimateCollection", MSX2Memory.MAP_KONAMI5);

        // Catch-all
        FORMAT_MAP.put("MegaRAM", MSX2Memory.MAP_GEN8);
    }

    /** Convert format string from database to mapper type constant. */
    public static int formatToMapperType(String format) {
        if (format == null) return -1;
        Integer type = FORMAT_MAP.get(format);
        return (type != null) ? type : -1;
    }

    // =========================================================================
    // Database Loading
    // =========================================================================

    /**
     * Load the cartridge database from the embedded resource. Tries multiple resource paths to
     * handle different classloader setups.
     */
    private void load() {
        if (loaded) return;

        String[] paths = {
            "cartridges.db",
            "/jemu/system/msx2/cartridges.db",
            "jemu/system/msx2/cartridges.db",
            "/cartridges.db"
        };

        InputStream is = null;
        String usedPath = null;

        for (String path : paths) {
            is = getClass().getResourceAsStream(path);
            if (is == null) {
                is = getClass().getClassLoader().getResourceAsStream(path);
            }
            if (is == null) {
                is = Thread.currentThread().getContextClassLoader().getResourceAsStream(path);
            }
            if (is != null) {
                usedPath = path;
                break;
            }
        }

        if (is == null) {
            System.err.println("CartridgeDB: cartridges.db not found in classpath");
            loaded = true;
            return;
        }

        try {
            loadFromStream(is);
            System.out.println(
                    "CartridgeDB: loaded " + database.size() + " entries from " + usedPath);
        } catch (Exception e) {
            System.err.println("CartridgeDB: error loading database: " + e.getMessage());
        } finally {
            try {
                is.close();
            } catch (IOException ignored) {
            }
        }

        loaded = true;
    }

    /**
     * Parse the database file line by line.
     *
     * <p>Expected format per line: "SHA1HASH":{"n":"Game Name","f":"FormatName"},
     *
     * <p>Also handles: - Blank lines - Lines without proper format - Trailing commas - Whitespace
     */
    private void loadFromStream(InputStream is) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(is, "UTF-8"));

        String line;
        int lineNum = 0;
        int parsed = 0;
        int errors = 0;

        while ((line = reader.readLine()) != null) {
            lineNum++;
            line = line.trim();

            // Skip empty lines and comments
            if (line.isEmpty() || line.startsWith("//") || line.startsWith("#")) {
                continue;
            }

            try {
                CartridgeInfo info = parseLine(line);
                if (info != null) {
                    parsed++;
                }
            } catch (Exception e) {
                errors++;
                if (errors <= 5) {
                    System.err.println(
                            "CartridgeDB: parse error line " + lineNum + ": " + e.getMessage());
                }
            }
        }

        if (errors > 5) {
            System.err.println("CartridgeDB: " + (errors - 5) + " more parse errors suppressed");
        }
    }

    /**
     * Parse a single database line.
     *
     * <p>Format: "SHA1HASH":{"n":"Game Name","f":"FormatName"},
     *
     * <p>The parser is lenient and handles variations in whitespace and quoting.
     */
    private CartridgeInfo parseLine(String line) {
        // Remove trailing comma if present
        if (line.endsWith(",")) {
            line = line.substring(0, line.length() - 1);
        }

        // Find the SHA1 hash (first quoted string)
        int hashStart = line.indexOf('"');
        if (hashStart < 0) return null;
        int hashEnd = line.indexOf('"', hashStart + 1);
        if (hashEnd < 0) return null;

        String sha1 = line.substring(hashStart + 1, hashEnd).toUpperCase();

        // Validate SHA1 format (40 hex chars)
        if (sha1.length() != 40) return null;

        // Find the JSON-like object
        int objStart = line.indexOf('{', hashEnd);
        int objEnd = line.lastIndexOf('}');
        if (objStart < 0 || objEnd < 0 || objEnd <= objStart) return null;

        String obj = line.substring(objStart + 1, objEnd);

        // Extract "n" (name) value
        String name = extractJsonValue(obj, "n");
        if (name == null) name = "Unknown";

        // Extract "f" (format) value
        String format = extractJsonValue(obj, "f");
        if (format == null) return null;

        // Map format to mapper type
        int mapperType = formatToMapperType(format);

        CartridgeInfo info = new CartridgeInfo(name, format, mapperType);
        database.put(sha1, info);

        return info;
    }

    /**
     * Extract a value from a simple JSON-like string. Handles: "key":"value" patterns with possible
     * whitespace.
     */
    private String extractJsonValue(String json, String key) {
        // Look for "key" pattern
        String pattern = "\"" + key + "\"";
        int keyPos = json.indexOf(pattern);
        if (keyPos < 0) return null;

        // Find the colon after the key
        int colonPos = json.indexOf(':', keyPos + pattern.length());
        if (colonPos < 0) return null;

        // Find the opening quote of the value
        int valStart = json.indexOf('"', colonPos + 1);
        if (valStart < 0) return null;

        // Find the closing quote, handling escaped quotes
        int valEnd = findClosingQuote(json, valStart + 1);
        if (valEnd < 0) return null;

        return json.substring(valStart + 1, valEnd);
    }

    /** Find closing quote, handling escaped quotes (\"). */
    private int findClosingQuote(String s, int from) {
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                i++; // skip escaped character
            } else if (c == '"') {
                return i;
            }
        }
        return -1;
    }

    // =========================================================================
    // Lookup
    // =========================================================================

    /**
     * Look up a ROM by its data. Computes SHA1 hash and searches the database.
     *
     * @param data ROM content bytes
     * @return CartridgeInfo if found, null if unknown
     */
    public CartridgeInfo lookup(byte[] data) {
        if (data == null || data.length == 0) return null;

        String sha1 = computeSHA1(data);
        if (sha1 == null) return null;

        CartridgeInfo info = database.get(sha1);

        if (info != null) {
            System.out.println(
                    "CartridgeDB: identified \""
                            + info.name
                            + "\" format="
                            + info.format
                            + " (SHA1="
                            + sha1.substring(0, 8)
                            + "...)");
        }

        return info;
    }

    /** Look up by pre-computed SHA1 hash. */
    public CartridgeInfo lookupByHash(String sha1) {
        if (sha1 == null) return null;
        return database.get(sha1.toUpperCase());
    }

    /** Check if database contains a specific hash. */
    public boolean contains(String sha1) {
        if (sha1 == null) return false;
        return database.containsKey(sha1.toUpperCase());
    }

    /** Get total number of entries in the database. */
    public int size() {
        return database.size();
    }

    /** Check if database was successfully loaded. */
    public boolean isLoaded() {
        return loaded && !database.isEmpty();
    }

    // =========================================================================
    // SHA1 Computation
    // =========================================================================

    /** Compute SHA1 hash of byte array, returned as uppercase hex string. */
    public static String computeSHA1(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] hash = md.digest(data);
            return bytesToHex(hash);
        } catch (NoSuchAlgorithmException e) {
            System.err.println("CartridgeDB: SHA-1 not available: " + e.getMessage());
            return null;
        }
    }

    /** Convert byte array to uppercase hex string. */
    private static String bytesToHex(byte[] bytes) {
        char[] hexChars = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            hexChars[i * 2] = HEX_ARRAY[v >>> 4];
            hexChars[i * 2 + 1] = HEX_ARRAY[v & 0x0F];
        }
        return new String(hexChars);
    }

    private static final char[] HEX_ARRAY = "0123456789ABCDEF".toCharArray();
}
