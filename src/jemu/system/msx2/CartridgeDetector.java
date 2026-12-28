/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MSX Cartridge Type Detector.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/**
 * MSX Cartridge Type Detector.
 *
 * <p>Two-stage detection: 1. SHA1 database lookup (most reliable) 2. Heuristic analysis of ROM
 * content (fallback)
 *
 * <p>The heuristic scans for LD (nn),A instructions (opcode 0x32) that write to known mapper
 * register addresses. Each mapper type has characteristic register addresses:
 *
 * <p>Konami4 (no SCC): 0x6000, 0x8000, 0xA000 Konami5 (SCC): 0x5000, 0x7000, 0x9000, 0xB000 ASCII8:
 * 0x6000, 0x6800, 0x7000, 0x7800 ASCII16: 0x6000, 0x7000 (and sometimes 0x77FF)
 *
 * <p>Problem: addresses 0x6000 and 0x7000 are shared between multiple mapper types. The heuristic
 * uses weighted scoring where exclusive addresses count more than shared ones.
 */
public class CartridgeDetector {

    private static final boolean DEBUG = false;

    /**
     * Detect the ROM mapper type for a cartridge.
     *
     * @param data ROM content
     * @return mapper type constant from MSX2Memory.MAP_*
     */
    public static int detect(byte[] data) {
        return detect(data, -1);
    }

    /**
     * Detect the ROM mapper type, with optional forced type override.
     *
     * @param data ROM content
     * @param forcedType if >= 0, use this type instead of detecting
     * @return mapper type constant from MSX2Memory.MAP_*
     */
    public static int detect(byte[] data, int forcedType) {
        if (data == null || data.length == 0) return MSX2Memory.MAP_NORMAL;

        // Forced type overrides everything
        if (forcedType >= 0) {
            System.out.println("CartridgeDetect: forced type " + mapperName(forcedType));
            return forcedType;
        }

        // Stage 1: Database lookup (most reliable)
        int dbType = detectFromDatabase(data);
        if (dbType >= 0) return dbType;

        // Stage 2: Heuristic analysis (fallback)
        int heuristicType = detectByHeuristic(data);

        System.out.println(
                "CartridgeDetect: heuristic -> "
                        + mapperName(heuristicType)
                        + " (size="
                        + data.length
                        + ")");

        return heuristicType;
    }

    // =========================================================================
    // Stage 1: Database Lookup
    // =========================================================================

    private static int detectFromDatabase(byte[] data) {
        try {
            CartridgeDatabase db = CartridgeDatabase.getInstance();
            CartridgeDatabase.CartridgeInfo info = db.lookup(data);

            if (info != null) {
                if (info.mapperType >= 0) {
                    System.out.println(
                            "CartridgeDetect: DB match \""
                                    + info.name
                                    + "\" -> "
                                    + info.format
                                    + " (type="
                                    + mapperName(info.mapperType)
                                    + ")");
                    return info.mapperType;
                } else {
                    System.out.println(
                            "CartridgeDetect: DB match \""
                                    + info.name
                                    + "\" but unknown format \""
                                    + info.format
                                    + "\", falling back to heuristic");
                }
            }
        } catch (Exception e) {
            System.err.println("CartridgeDetect: DB error: " + e.getMessage());
        }
        return -1;
    }

    // =========================================================================
    // Stage 2: Heuristic Detection
    // =========================================================================

    /**
     * Detect mapper type by analyzing ROM content for LD (nn),A patterns.
     *
     * <p>This scans the ROM for the Z80 instruction LD (nn),A (opcode 0x32) where nn is one of the
     * known mapper register addresses.
     *
     * <p>The scoring system: - Exclusive addresses get full weight (unique to one mapper) - Shared
     * addresses get partial weight (used by multiple mappers) - Additional heuristics break ties
     * (ROM size, page alignment)
     */
    public static int detectByHeuristic(byte[] buf) {
        int size = buf.length;

        // Small ROMs (<=64KB) don't need mappers
        if (size <= 0x10000) return MSX2Memory.MAP_NORMAL;

        // Count writes to each address category
        int konami5_exclusive = 0; // 0x5000, 0x9000, 0xB000
        int konami4_exclusive = 0; // 0x8000, 0xA000
        int ascii8_exclusive = 0; // 0x6800, 0x7800
        int shared_6000 = 0; // Used by: Konami4, ASCII8, ASCII16
        int shared_7000 = 0; // Used by: Konami5, ASCII8, ASCII16

        int scanLimit = Math.min(size, 0x10000);

        for (int j = 0; j < scanLimit - 2; j++) {
            if ((buf[j] & 0xFF) != 0x32) continue; // LD (nn),A

            int addr = (buf[j + 1] & 0xFF) | ((buf[j + 2] & 0xFF) << 8);

            switch (addr) {
                    // Konami5/SCC exclusive addresses
                case 0x5000:
                case 0x9000:
                case 0xB000:
                    konami5_exclusive++;
                    break;

                    // Konami4 exclusive addresses
                case 0x8000:
                case 0xA000:
                    konami4_exclusive++;
                    break;

                    // ASCII8 exclusive addresses
                case 0x6800:
                case 0x7800:
                    ascii8_exclusive++;
                    break;

                    // Shared: Konami4 + ASCII8 + ASCII16
                case 0x6000:
                    shared_6000++;
                    break;

                    // Shared: Konami5 + ASCII8 + ASCII16
                case 0x7000:
                    shared_7000++;
                    break;

                    // 0x77FF is sometimes used by ASCII16
                case 0x77FF:
                    shared_7000++;
                    break;

                default:
                    break;
            }
        }

        if (DEBUG) {
            System.out.printf(
                    "CartridgeDetect heuristic: K5_excl=%d K4_excl=%d A8_excl=%d "
                            + "sh_6000=%d sh_7000=%d%n",
                    konami5_exclusive,
                    konami4_exclusive,
                    ascii8_exclusive,
                    shared_6000,
                    shared_7000);
        }

        // =====================================================================
        // Decision logic - prioritize exclusive address matches
        // =====================================================================

        int totalExclusive = konami5_exclusive + konami4_exclusive + ascii8_exclusive;
        int totalShared = shared_6000 + shared_7000;
        int totalHits = totalExclusive + totalShared;

        // No mapper writes found at all -> normal ROM
        if (totalHits == 0) return MSX2Memory.MAP_NORMAL;

        // --- Case 1: Clear exclusive winner ---

        // If only one mapper type has exclusive hits, it wins
        int exclusiveTypes = 0;
        if (konami5_exclusive > 0) exclusiveTypes++;
        if (konami4_exclusive > 0) exclusiveTypes++;
        if (ascii8_exclusive > 0) exclusiveTypes++;

        if (exclusiveTypes == 1) {
            if (konami5_exclusive > 0) return MSX2Memory.MAP_KONAMI5;
            if (konami4_exclusive > 0) return MSX2Memory.MAP_KONAMI4;
            if (ascii8_exclusive > 0) return MSX2Memory.MAP_ASCII8;
        }

        // --- Case 2: Multiple exclusive types -> weighted scoring ---

        if (exclusiveTypes > 1) {
            // Score = exclusive * 3 + relevant shared * 1
            int scoreK5 = konami5_exclusive * 3 + shared_7000;
            int scoreK4 = konami4_exclusive * 3 + shared_6000;
            int scoreA8 = ascii8_exclusive * 3 + shared_6000 + shared_7000;

            if (scoreK5 >= scoreK4 && scoreK5 >= scoreA8) return MSX2Memory.MAP_KONAMI5;
            if (scoreK4 >= scoreA8) return MSX2Memory.MAP_KONAMI4;
            return MSX2Memory.MAP_ASCII8;
        }

        // --- Case 3: No exclusive hits, only shared addresses (0x6000/0x7000) ---

        // This is the hardest case. 0x6000 and 0x7000 are used by:
        //   ASCII16: 0x6000 (page1), 0x7000 (page2) - only 2 registers
        //   ASCII8:  0x6000, 0x6800, 0x7000, 0x7800 - 4 registers
        //   Konami4: 0x6000, 0x8000, 0xA000 - but 0x8000/0xA000 not seen
        //   Konami5: 0x5000, 0x7000, 0x9000, 0xB000 - but 0x5000/etc not seen

        // If we only see 0x6000 and 0x7000 writes (no exclusive addresses),
        // it's most likely ASCII16 since ASCII8 would also hit 0x6800/0x7800
        // and Konami types would hit their exclusive addresses.

        if (shared_6000 > 0 && shared_7000 > 0) {
            // Both registers used -> likely ASCII16
            // But check ROM size: ASCII16 requires 16K page alignment
            if ((size & 0x3FFF) == 0) {
                return MSX2Memory.MAP_ASCII16;
            }
            // 8K aligned but not 16K -> could be ASCII8
            if ((size & 0x1FFF) == 0) {
                return MSX2Memory.MAP_ASCII8;
            }
            // Default to ASCII16 for shared-only case
            return MSX2Memory.MAP_ASCII16;
        }

        // Only 0x6000 writes: could be ASCII16 (page1 only) or Konami4
        if (shared_6000 > 0 && shared_7000 == 0) {
            // Without 0x8000/0xA000 it's unlikely Konami4
            // ASCII16 only needs 0x6000 if ROM is small enough
            return MSX2Memory.MAP_ASCII16;
        }

        // Only 0x7000 writes: could be ASCII16 (page2 only) or Konami5
        if (shared_7000 > 0 && shared_6000 == 0) {
            // Without 0x5000/0x9000/0xB000 it's unlikely Konami5
            return MSX2Memory.MAP_ASCII16;
        }

        // Fallback
        return MSX2Memory.MAP_GEN8;
    }

    // =========================================================================
    // Extended heuristic checks
    // =========================================================================

    /**
     * Additional check: scan for page register patterns specific to ASCII8. ASCII8 uses four
     * consecutive 2KB-spaced registers: 0x6000-0x7800. If we find writes to 0x6800 or 0x7800, it's
     * almost certainly ASCII8.
     */
    public static boolean hasASCII8Pattern(byte[] buf) {
        int scanLimit = Math.min(buf.length, 0x10000);
        for (int j = 0; j < scanLimit - 2; j++) {
            if ((buf[j] & 0xFF) != 0x32) continue;
            int addr = (buf[j + 1] & 0xFF) | ((buf[j + 2] & 0xFF) << 8);
            if (addr == 0x6800 || addr == 0x7800) return true;
        }
        return false;
    }

    /**
     * Additional check: scan for SCC register access pattern. Konami5/SCC ROMs often access the SCC
     * sound registers at 0x9800-0x98FF.
     */
    public static boolean hasSCCPattern(byte[] buf) {
        int scanLimit = Math.min(buf.length, 0x10000);
        for (int j = 0; j < scanLimit - 2; j++) {
            if ((buf[j] & 0xFF) != 0x32) continue;
            int addr = (buf[j + 1] & 0xFF) | ((buf[j + 2] & 0xFF) << 8);
            if (addr >= 0x9800 && addr <= 0x98FF) return true;
        }
        return false;
    }

    // =========================================================================
    // Utility
    // =========================================================================

    private static String mapperName(int type) {
        switch (type) {
            case MSX2Memory.MAP_GEN8:
                return "Generic8";
            case MSX2Memory.MAP_GEN16:
                return "Generic16";
            case MSX2Memory.MAP_KONAMI5:
                return "Konami5/SCC";
            case MSX2Memory.MAP_KONAMI4:
                return "Konami4";
            case MSX2Memory.MAP_ASCII8:
                return "ASCII8";
            case MSX2Memory.MAP_ASCII16:
                return "ASCII16";
            case MSX2Memory.MAP_RTYPE:
                return "R-Type";
            case MSX2Memory.MAP_CROSSBLAIM:
                return "CrossBlaim";
            case MSX2Memory.MAP_HARRYFOX:
                return "HarryFox";
            case MSX2Memory.MAP_SUPERSWANGI:
                return "SuperSwangi";
            case MSX2Memory.MAP_ZEMINA80:
                return "Zemina80";
            case MSX2Memory.MAP_ZEMINA126:
                return "Zemina126";
            case MSX2Memory.MAP_DOOLY:
                return "Dooly";
            case MSX2Memory.MAP_NORMAL:
                return "Normal";
            default:
                return "Unknown(" + type + ")";
        }
    }
}
