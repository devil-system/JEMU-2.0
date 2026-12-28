/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Standalone and embedded Swing GUI for SP0256-012 and SP0256-AL2 speech
 *               synthesis.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.intellivision;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;
import java.util.List;
import javax.sound.sampled.*;
import javax.swing.*;
import javax.swing.border.*;

/**
 * Standalone and embedded Swing GUI for SP0256-012 and SP0256-AL2 speech synthesis.
 *
 * <p>Compatible with Java 8+. GUI styling relies on standard Swing look-and-feel / theme settings
 * without hardcoding colors or fonts. The authentic Intellivoice resident-word ROM is kept separate
 * from optional AL2 allophone synthesis backed by CMUdict.
 */
public class IntellivoiceSynthesizer extends JFrame {
    private static final long serialVersionUID = 1L;

    /** Resident SP0256-012 vocabulary. This is not the SP0256-AL2 allophone ROM. */
    public static final String[] ALLOPHONE_NAMES = {
        "SPB640 FIFO",
        "PAUSE 4",
        "PAUSE 3",
        "PAUSE 2",
        "PAUSE 1",
        "PAUSE 0",
        "MATTEL ELECTRONICS PRESENTS",
        "ZERO",
        "ONE",
        "TWO",
        "THREE",
        "FOUR",
        "FIVE",
        "SIX",
        "SEVEN",
        "EIGHT",
        "NINE",
        "TEN",
        "ELEVEN",
        "TWELVE",
        "THIRTEEN",
        "FOURTEEN",
        "FIFTEEN",
        "SIXTEEN",
        "SEVENTEEN",
        "EIGHTEEN",
        "NINETEEN",
        "TWENTY",
        "THIRTY",
        "FORTY",
        "FIFTY",
        "SIXTY",
        "SEVENTY",
        "EIGHTY",
        "NINETY",
        "HUNDRED",
        "THOUSAND",
        "-TEEN",
        "-TY",
        "PRESS",
        "ENTER",
        "OR",
        "AND"
    };

    public static final String[] ALLOPHONE_EXAMPLES = {
        "external data",
        "longest pause",
        "long pause",
        "medium pause",
        "short pause",
        "shortest pause",
        "resident phrase",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "number",
        "suffix",
        "suffix",
        "prompt",
        "prompt",
        "conjunction",
        "conjunction"
    };

    private static final Map<String, Integer> RESIDENT_WORDS = new LinkedHashMap<String, Integer>();

    private static final Map<String, int[]> DICTIONARY = new LinkedHashMap<String, int[]>();

    static {
        for (int i = 7; i < ALLOPHONE_NAMES.length; i++) {
            RESIDENT_WORDS.put(ALLOPHONE_NAMES[i], Integer.valueOf(i));
        }
        // Accept the common spelling while retaining the ROM's numeric command.
        RESIDENT_WORDS.put("FOURTY", Integer.valueOf(0x1d));
        // Mattel & Intellivision Branding
        DICTIONARY.put("MATTEL", new int[] {0x0C, 0x24, 0x1F, 0x08, 0x0B});
        DICTIONARY.put(
                "ELECTRONICS",
                new int[] {0x22, 0x0B, 0x08, 0x0A, 0x1F, 0x17, 0x25, 0x0E, 0x22, 0x0A, 0x1A});
        DICTIONARY.put("PRESENTS", new int[] {0x30, 0x17, 0x08, 0x19, 0x08, 0x0E, 0x1F, 0x1A});
        DICTIONARY.put(
                "INTELLIVISION",
                new int[] {0x22, 0x0E, 0x1F, 0x08, 0x0B, 0x22, 0x1C, 0x22, 0x12, 0x21, 0x0D});
        DICTIONARY.put(
                "INTELLIVOICE", new int[] {0x22, 0x0E, 0x1F, 0x08, 0x0B, 0x22, 0x1C, 0x06, 0x1A});
        DICTIONARY.put(
                "INTELLIGENT",
                new int[] {0x22, 0x0E, 0x1F, 0x08, 0x0B, 0x22, 0x14, 0x08, 0x0E, 0x1F});
        DICTIONARY.put(
                "TELEVISION", new int[] {0x1F, 0x08, 0x0B, 0x08, 0x1C, 0x22, 0x12, 0x21, 0x0D});

        // B-17 Bomber
        DICTIONARY.put(
                "B-17",
                new int[] {0x31, 0x23, 0x03, 0x1A, 0x08, 0x1C, 0x21, 0x0E, 0x1F, 0x22, 0x0E});
        DICTIONARY.put(
                "B17",
                new int[] {0x31, 0x23, 0x03, 0x1A, 0x08, 0x1C, 0x21, 0x0E, 0x1F, 0x22, 0x0E});
        DICTIONARY.put("BOMBER", new int[] {0x31, 0x25, 0x0C, 0x32, 0x2B});
        DICTIONARY.put("BOMB", new int[] {0x31, 0x25, 0x0C});
        DICTIONARY.put("BOMBS", new int[] {0x31, 0x25, 0x0C, 0x19});
        DICTIONARY.put("AWAY", new int[] {0x21, 0x15, 0x23});
        DICTIONARY.put("BANDITS", new int[] {0x31, 0x24, 0x0E, 0x1D, 0x22, 0x20, 0x1A});
        DICTIONARY.put("BANDIT", new int[] {0x31, 0x24, 0x0E, 0x1D, 0x22, 0x20});
        DICTIONARY.put("TWELVE", new int[] {0x1F, 0x15, 0x08, 0x0B, 0x1C});
        DICTIONARY.put("OCLOCK", new int[] {0x21, 0x0A, 0x0B, 0x25, 0x0A});
        DICTIONARY.put("HIGH", new int[] {0x37, 0x07});
        DICTIONARY.put("LOW", new int[] {0x0B, 0x27});
        DICTIONARY.put("FLAK", new int[] {0x1B, 0x0B, 0x24, 0x0A});
        DICTIONARY.put("MAYDAY", new int[] {0x0C, 0x23, 0x1D, 0x23});
        DICTIONARY.put("TARGET", new int[] {0x1F, 0x25, 0x17, 0x33, 0x08, 0x20});
        DICTIONARY.put("DESTROYED", new int[] {0x1D, 0x22, 0x1A, 0x1F, 0x17, 0x06, 0x1E});
        DICTIONARY.put("DIRECT", new int[] {0x1D, 0x07, 0x17, 0x08, 0x0A, 0x20});
        DICTIONARY.put("HIT", new int[] {0x37, 0x22, 0x20});
        DICTIONARY.put("ENGINE", new int[] {0x08, 0x0E, 0x14, 0x22, 0x0D});
        DICTIONARY.put("NUMBER", new int[] {0x0D, 0x21, 0x0C, 0x31, 0x2B});
        DICTIONARY.put("FIRE", new int[] {0x1B, 0x07, 0x2B});
        DICTIONARY.put("RETURN", new int[] {0x17, 0x22, 0x1F, 0x2A, 0x0D});
        DICTIONARY.put("BASE", new int[] {0x31, 0x23, 0x1A});
        DICTIONARY.put("MISSION", new int[] {0x0C, 0x22, 0x11, 0x21, 0x0D});
        DICTIONARY.put(
                "ACCOMPLISHED", new int[] {0x21, 0x0A, 0x25, 0x0C, 0x30, 0x0B, 0x22, 0x11, 0x20});
        DICTIONARY.put("FIGHTERS", new int[] {0x1B, 0x07, 0x1F, 0x2B, 0x19});
        DICTIONARY.put("FUEL", new int[] {0x1B, 0x39, 0x29, 0x0B});
        DICTIONARY.put("LEFT", new int[] {0x0B, 0x08, 0x1B, 0x1F});
        DICTIONARY.put("RIGHT", new int[] {0x17, 0x07, 0x20});
        DICTIONARY.put("DROP", new int[] {0x1D, 0x17, 0x25, 0x30});
        DICTIONARY.put("SPEED", new int[] {0x1A, 0x30, 0x22, 0x1D});
        DICTIONARY.put("ALTITUDE", new int[] {0x24, 0x0B, 0x1F, 0x22, 0x1F, 0x29, 0x1D});
        DICTIONARY.put("RADAR", new int[] {0x17, 0x23, 0x1D, 0x25, 0x17});

        // Space Spartans
        DICTIONARY.put("SPACE", new int[] {0x1A, 0x30, 0x23, 0x1A});
        DICTIONARY.put("SPARTANS", new int[] {0x1A, 0x30, 0x25, 0x17, 0x1F, 0x21, 0x0E, 0x19});
        DICTIONARY.put("SHIELDS", new int[] {0x11, 0x23, 0x0B, 0x1E, 0x19});
        DICTIONARY.put("SHIELD", new int[] {0x11, 0x23, 0x0B, 0x1E});
        DICTIONARY.put("UP", new int[] {0x21, 0x30});
        DICTIONARY.put("DOWN", new int[] {0x1D, 0x25, 0x15, 0x0D});
        DICTIONARY.put("STARBASE", new int[] {0x1A, 0x1F, 0x25, 0x17, 0x31, 0x23, 0x1A});
        DICTIONARY.put("UNDER", new int[] {0x21, 0x0E, 0x1D, 0x2B});
        DICTIONARY.put("ATTACK", new int[] {0x21, 0x1F, 0x24, 0x0A});
        DICTIONARY.put("ALIEN", new int[] {0x23, 0x0B, 0x22, 0x21, 0x0D});
        DICTIONARY.put("FLEET", new int[] {0x1B, 0x0B, 0x22, 0x20});
        DICTIONARY.put("APPROACHING", new int[] {0x21, 0x30, 0x17, 0x27, 0x13, 0x22, 0x35});
        DICTIONARY.put("REACTOR", new int[] {0x17, 0x22, 0x24, 0x0A, 0x1F, 0x2B});
        DICTIONARY.put("ONLINE", new int[] {0x26, 0x0E, 0x0B, 0x07, 0x0D});
        DICTIONARY.put("OFFLINE", new int[] {0x26, 0x1B, 0x0B, 0x07, 0x0D});
        DICTIONARY.put("ENERGY", new int[] {0x08, 0x0E, 0x2B, 0x14, 0x22});
        DICTIONARY.put("CRITICAL", new int[] {0x0A, 0x17, 0x22, 0x1F, 0x22, 0x0A, 0x2C});
        DICTIONARY.put("DANGER", new int[] {0x1D, 0x23, 0x0E, 0x14, 0x2B});
        DICTIONARY.put("WARNING", new int[] {0x15, 0x26, 0x17, 0x0E, 0x22, 0x35});
        DICTIONARY.put("SECTOR", new int[] {0x1A, 0x08, 0x0A, 0x1F, 0x2B});
        DICTIONARY.put("CLEAR", new int[] {0x0A, 0x0B, 0x22, 0x17});
        DICTIONARY.put("HYPERDRIVE", new int[] {0x37, 0x07, 0x30, 0x2B, 0x1D, 0x17, 0x07, 0x1C});
        DICTIONARY.put("ENGAGED", new int[] {0x08, 0x0E, 0x33, 0x23, 0x14, 0x1D});
        DICTIONARY.put("LASERS", new int[] {0x0B, 0x23, 0x19, 0x2B, 0x19});
        DICTIONARY.put("BATTLE", new int[] {0x31, 0x24, 0x1F, 0x2C});
        DICTIONARY.put("STATIONS", new int[] {0x1A, 0x1F, 0x23, 0x11, 0x21, 0x0E, 0x19});

        // Bomb Squad
        DICTIONARY.put("SQUAD", new int[] {0x1A, 0x0A, 0x15, 0x25, 0x1E});
        DICTIONARY.put("CODE", new int[] {0x0A, 0x27, 0x1D});
        DICTIONARY.put("CORRECT", new int[] {0x0A, 0x26, 0x17, 0x08, 0x0A, 0x1F});
        DICTIONARY.put("ERROR", new int[] {0x08, 0x17, 0x2B});
        DICTIONARY.put("CUT", new int[] {0x0A, 0x21, 0x20});
        DICTIONARY.put("THE", new int[] {0x10, 0x21});
        DICTIONARY.put("RED", new int[] {0x17, 0x08, 0x1E});
        DICTIONARY.put("BLUE", new int[] {0x31, 0x0B, 0x29});
        DICTIONARY.put("GREEN", new int[] {0x33, 0x17, 0x22, 0x0D});
        DICTIONARY.put("YELLOW", new int[] {0x39, 0x08, 0x0B, 0x27});
        DICTIONARY.put("WHITE", new int[] {0x18, 0x07, 0x20});
        DICTIONARY.put("BLACK", new int[] {0x31, 0x0B, 0x24, 0x0A});
        DICTIONARY.put("WIRE", new int[] {0x15, 0x07, 0x2B});
        DICTIONARY.put("HURRY", new int[] {0x37, 0x2A, 0x22});
        DICTIONARY.put("TIME", new int[] {0x1F, 0x07, 0x0C});
        DICTIONARY.put("IS", new int[] {0x22, 0x19});
        DICTIONARY.put("RUNNING", new int[] {0x17, 0x21, 0x0E, 0x22, 0x35});
        DICTIONARY.put("OUT", new int[] {0x25, 0x15, 0x20});
        DICTIONARY.put("SECONDS", new int[] {0x1A, 0x08, 0x0A, 0x21, 0x0E, 0x1D, 0x19});
        DICTIONARY.put("REMAINING", new int[] {0x17, 0x22, 0x0C, 0x23, 0x0E, 0x22, 0x35});
        DICTIONARY.put("BOOM", new int[] {0x31, 0x29, 0x0C});
        DICTIONARY.put("DEFUSE", new int[] {0x1D, 0x22, 0x1B, 0x39, 0x29, 0x19});
        DICTIONARY.put("DEFUSED", new int[] {0x1D, 0x22, 0x1B, 0x39, 0x29, 0x19, 0x1D});

        // Tron Solar Sailer
        DICTIONARY.put("TRON", new int[] {0x1F, 0x17, 0x26, 0x0D});
        DICTIONARY.put("SOLAR", new int[] {0x1A, 0x27, 0x0B, 0x2B});
        DICTIONARY.put("SAILER", new int[] {0x1A, 0x23, 0x0B, 0x2B});
        DICTIONARY.put("BIT", new int[] {0x31, 0x22, 0x20});
        DICTIONARY.put("STREAM", new int[] {0x1A, 0x1F, 0x17, 0x22, 0x0C});
        DICTIONARY.put("INCOMING", new int[] {0x22, 0x0E, 0x0A, 0x21, 0x0C, 0x22, 0x35});
        DICTIONARY.put("GRID", new int[] {0x33, 0x17, 0x22, 0x1D});
        DICTIONARY.put("BUG", new int[] {0x31, 0x21, 0x33});
        DICTIONARY.put("DETECTED", new int[] {0x1D, 0x22, 0x1F, 0x08, 0x0A, 0x1F, 0x22, 0x1D});
        DICTIONARY.put("PHASE", new int[] {0x1B, 0x23, 0x19});
        DICTIONARY.put("INVERTER", new int[] {0x22, 0x0E, 0x1C, 0x2A, 0x1F, 0x2B});
        DICTIONARY.put("ACCESS", new int[] {0x24, 0x0A, 0x1A, 0x08, 0x1A});
        DICTIONARY.put("GRANTED", new int[] {0x33, 0x17, 0x24, 0x0E, 0x1F, 0x22, 0x1D});
        DICTIONARY.put("DENIED", new int[] {0x1D, 0x22, 0x0E, 0x07, 0x1E});
        DICTIONARY.put("USER", new int[] {0x39, 0x29, 0x19, 0x2B});
        DICTIONARY.put(
                "RECOGNIZED", new int[] {0x17, 0x08, 0x0A, 0x21, 0x33, 0x0E, 0x07, 0x19, 0x1D});

        // World Series Major League Baseball
        DICTIONARY.put("WORLD", new int[] {0x15, 0x2A, 0x0B, 0x1D});
        DICTIONARY.put("SERIES", new int[] {0x1A, 0x22, 0x17, 0x22, 0x19});
        DICTIONARY.put("MAJOR", new int[] {0x0C, 0x23, 0x14, 0x2B});
        DICTIONARY.put("LEAGUE", new int[] {0x0B, 0x22, 0x33});
        DICTIONARY.put("BASEBALL", new int[] {0x31, 0x23, 0x1A, 0x31, 0x26, 0x0B});
        DICTIONARY.put("PLAY", new int[] {0x30, 0x0B, 0x23});
        DICTIONARY.put("BALL", new int[] {0x31, 0x26, 0x0B});
        DICTIONARY.put("STRIKE", new int[] {0x1A, 0x1F, 0x17, 0x07, 0x0A});
        DICTIONARY.put("SAFE", new int[] {0x1A, 0x23, 0x1B});
        DICTIONARY.put("FOUL", new int[] {0x1B, 0x25, 0x15, 0x0B});
        DICTIONARY.put("HOME", new int[] {0x37, 0x27, 0x0C});
        DICTIONARY.put("RUN", new int[] {0x17, 0x21, 0x0D});
        DICTIONARY.put("DOUBLE", new int[] {0x1D, 0x21, 0x31, 0x2C});
        DICTIONARY.put("INNING", new int[] {0x22, 0x0E, 0x22, 0x35});
        DICTIONARY.put("PITCHER", new int[] {0x30, 0x22, 0x13, 0x2B});
        DICTIONARY.put("BATTER", new int[] {0x31, 0x24, 0x1F, 0x2B});
        DICTIONARY.put("CATCHER", new int[] {0x0A, 0x24, 0x13, 0x2B});
        DICTIONARY.put("WALK", new int[] {0x15, 0x26, 0x0A});

        // Numbers & Counting
        DICTIONARY.put("ZERO", new int[] {0x19, 0x22, 0x17, 0x27});
        DICTIONARY.put("ONE", new int[] {0x15, 0x21, 0x0D});
        DICTIONARY.put("TWO", new int[] {0x1F, 0x29});
        DICTIONARY.put("THREE", new int[] {0x0F, 0x17, 0x22});
        DICTIONARY.put("FOUR", new int[] {0x1B, 0x27, 0x2B});
        DICTIONARY.put("FIVE", new int[] {0x1B, 0x07, 0x1C});
        DICTIONARY.put("SIX", new int[] {0x1A, 0x22, 0x0A, 0x1A});
        DICTIONARY.put("SEVEN", new int[] {0x1A, 0x08, 0x1C, 0x21, 0x0E});
        DICTIONARY.put("EIGHT", new int[] {0x23, 0x20});
        DICTIONARY.put("NINE", new int[] {0x0D, 0x07, 0x0D});
        DICTIONARY.put("TEN", new int[] {0x1F, 0x08, 0x0D});
        DICTIONARY.put("ELEVEN", new int[] {0x22, 0x0B, 0x08, 0x1C, 0x21, 0x0E});
        DICTIONARY.put("THIRTEEN", new int[] {0x0F, 0x2A, 0x1F, 0x22, 0x0D});
        DICTIONARY.put("FOURTEEN", new int[] {0x1B, 0x27, 0x17, 0x1F, 0x22, 0x0D});
        DICTIONARY.put("FIFTEEN", new int[] {0x1B, 0x22, 0x1B, 0x1F, 0x22, 0x0D});
        DICTIONARY.put("SIXTEEN", new int[] {0x1A, 0x22, 0x0A, 0x1A, 0x1F, 0x22, 0x0D});
        DICTIONARY.put("SEVENTEEN", new int[] {0x1A, 0x08, 0x1C, 0x21, 0x0E, 0x1F, 0x22, 0x0D});
        DICTIONARY.put("EIGHTEEN", new int[] {0x23, 0x1F, 0x22, 0x0D});
        DICTIONARY.put("NINETEEN", new int[] {0x0D, 0x07, 0x0D, 0x1F, 0x22, 0x0D});
        DICTIONARY.put("TWENTY", new int[] {0x1F, 0x15, 0x08, 0x0E, 0x1F, 0x22});
        DICTIONARY.put("THIRTY", new int[] {0x0F, 0x2A, 0x1F, 0x22});
        DICTIONARY.put("FORTY", new int[] {0x1B, 0x27, 0x17, 0x1F, 0x22});
        DICTIONARY.put("FIFTY", new int[] {0x1B, 0x22, 0x1B, 0x1F, 0x22});
        DICTIONARY.put("SIXTY", new int[] {0x1A, 0x22, 0x0A, 0x1A, 0x1F, 0x22});
        DICTIONARY.put("SEVENTY", new int[] {0x1A, 0x08, 0x1C, 0x21, 0x0E, 0x1F, 0x22});
        DICTIONARY.put("EIGHTY", new int[] {0x23, 0x1F, 0x22});
        DICTIONARY.put("NINETY", new int[] {0x0D, 0x07, 0x0D, 0x1F, 0x22});
        DICTIONARY.put("HUNDRED", new int[] {0x37, 0x21, 0x0E, 0x1D, 0x17, 0x22, 0x1D});
        DICTIONARY.put("THOUSAND", new int[] {0x0F, 0x25, 0x15, 0x19, 0x21, 0x0E, 0x1D});
        DICTIONARY.put("MILLION", new int[] {0x0C, 0x22, 0x0B, 0x39, 0x21, 0x0D});
        DICTIONARY.put("FIRST", new int[] {0x1B, 0x2A, 0x1A, 0x1F});
        DICTIONARY.put("SECOND", new int[] {0x1A, 0x08, 0x0A, 0x21, 0x0E, 0x1D});
        DICTIONARY.put("THIRD", new int[] {0x0F, 0x2A, 0x1D});
        DICTIONARY.put("FOURTH", new int[] {0x1B, 0x27, 0x17, 0x0F});
        DICTIONARY.put("FIFTH", new int[] {0x1B, 0x22, 0x1B, 0x0F});

        // NATO Phonetic Alphabet
        DICTIONARY.put("ALPHA", new int[] {0x24, 0x0B, 0x1B, 0x21});
        DICTIONARY.put("BRAVO", new int[] {0x31, 0x17, 0x25, 0x1C, 0x27});
        DICTIONARY.put("CHARLIE", new int[] {0x13, 0x25, 0x17, 0x0B, 0x22});
        DICTIONARY.put("DELTA", new int[] {0x1D, 0x08, 0x0B, 0x1F, 0x21});
        DICTIONARY.put("ECHO", new int[] {0x08, 0x0A, 0x27});
        DICTIONARY.put("FOXTROT", new int[] {0x1B, 0x25, 0x0A, 0x1A, 0x1F, 0x17, 0x25, 0x20});
        DICTIONARY.put("GOLF", new int[] {0x33, 0x26, 0x0B, 0x1B});
        DICTIONARY.put("HOTEL", new int[] {0x38, 0x27, 0x1F, 0x08, 0x0B});
        DICTIONARY.put("INDIA", new int[] {0x22, 0x0E, 0x1D, 0x22, 0x21});
        DICTIONARY.put("JULIETT", new int[] {0x14, 0x29, 0x0B, 0x22, 0x08, 0x20});
        DICTIONARY.put("KILO", new int[] {0x0A, 0x22, 0x0B, 0x27});
        DICTIONARY.put("LIMA", new int[] {0x0B, 0x22, 0x0C, 0x21});
        DICTIONARY.put("MIKE", new int[] {0x0C, 0x07, 0x0A});
        DICTIONARY.put("NOVEMBER", new int[] {0x0D, 0x27, 0x1C, 0x08, 0x0C, 0x31, 0x2B});
        DICTIONARY.put("OSCAR", new int[] {0x25, 0x1A, 0x0A, 0x2B});
        DICTIONARY.put("PAPA", new int[] {0x30, 0x25, 0x30, 0x21});
        DICTIONARY.put("QUEBEC", new int[] {0x0A, 0x15, 0x22, 0x31, 0x08, 0x0A});
        DICTIONARY.put("ROMEO", new int[] {0x17, 0x27, 0x0C, 0x22, 0x27});
        DICTIONARY.put("SIERRA", new int[] {0x1A, 0x22, 0x08, 0x17, 0x21});
        DICTIONARY.put("TANGO", new int[] {0x1F, 0x24, 0x35, 0x33, 0x27});
        DICTIONARY.put("UNIFORM", new int[] {0x39, 0x29, 0x0E, 0x22, 0x1B, 0x26, 0x17, 0x0C});
        DICTIONARY.put("VICTOR", new int[] {0x1C, 0x22, 0x0A, 0x1F, 0x2B});
        DICTIONARY.put("WHISKEY", new int[] {0x18, 0x22, 0x1A, 0x0A, 0x22});
        DICTIONARY.put("XRAY", new int[] {0x08, 0x0A, 0x1A, 0x17, 0x23});
        DICTIONARY.put("YANKEE", new int[] {0x39, 0x24, 0x35, 0x0A, 0x22});
        DICTIONARY.put("ZULU", new int[] {0x19, 0x29, 0x0B, 0x29});

        // General System & Gaming Vocabulary
        DICTIONARY.put("START", new int[] {0x1A, 0x1F, 0x25, 0x17, 0x20});
        DICTIONARY.put("STOP", new int[] {0x1A, 0x1F, 0x25, 0x30});
        DICTIONARY.put("PAUSE", new int[] {0x30, 0x26, 0x19});
        DICTIONARY.put("READY", new int[] {0x17, 0x08, 0x1E, 0x22});
        DICTIONARY.put("PLAYER", new int[] {0x30, 0x0B, 0x23, 0x2B});
        DICTIONARY.put("WINNER", new int[] {0x15, 0x22, 0x0E, 0x2B});
        DICTIONARY.put("LOSER", new int[] {0x0B, 0x29, 0x19, 0x2B});
        DICTIONARY.put("GAME", new int[] {0x33, 0x23, 0x0C});
        DICTIONARY.put("OVER", new int[] {0x27, 0x1C, 0x2B});
        DICTIONARY.put("POINT", new int[] {0x30, 0x06, 0x0E, 0x20});
        DICTIONARY.put("POINTS", new int[] {0x30, 0x06, 0x0E, 0x20, 0x1A});
        DICTIONARY.put("SCORE", new int[] {0x1A, 0x0A, 0x27, 0x2B});
        DICTIONARY.put("HIGHSCORE", new int[] {0x37, 0x07, 0x1A, 0x0A, 0x27, 0x2B});
        DICTIONARY.put("BONUS", new int[] {0x31, 0x27, 0x0E, 0x21, 0x1A});
        DICTIONARY.put("EXTRA", new int[] {0x08, 0x0A, 0x1A, 0x1F, 0x17, 0x21});
        DICTIONARY.put("LIFE", new int[] {0x0B, 0x07, 0x1B});
        DICTIONARY.put("LIVES", new int[] {0x0B, 0x07, 0x1C, 0x19});
        DICTIONARY.put("LEVEL", new int[] {0x0B, 0x08, 0x1C, 0x2C});
        DICTIONARY.put("ROUND", new int[] {0x17, 0x25, 0x15, 0x0E, 0x1D});
        DICTIONARY.put("GOOD", new int[] {0x33, 0x28, 0x1E});
        DICTIONARY.put("YES", new int[] {0x39, 0x08, 0x1A});
        DICTIONARY.put("NO", new int[] {0x0D, 0x27});
        DICTIONARY.put("SELECT", new int[] {0x1A, 0x21, 0x0B, 0x08, 0x0A, 0x20});
        DICTIONARY.put("BUTTON", new int[] {0x31, 0x21, 0x1F, 0x21, 0x0D});
        DICTIONARY.put("PRESS", new int[] {0x30, 0x17, 0x08, 0x1A});
        DICTIONARY.put("RESET", new int[] {0x17, 0x22, 0x1A, 0x08, 0x20});
        DICTIONARY.put("TEST", new int[] {0x1F, 0x08, 0x1A, 0x20});
        DICTIONARY.put("VOICE", new int[] {0x1C, 0x06, 0x1A});
        DICTIONARY.put("SPEECH", new int[] {0x1A, 0x30, 0x22, 0x13});
        DICTIONARY.put(
                "SYNTHESIZER", new int[] {0x1A, 0x22, 0x0E, 0x0F, 0x21, 0x1A, 0x07, 0x19, 0x2B});
        DICTIONARY.put("HELLO", new int[] {0x37, 0x08, 0x0B, 0x27});
        DICTIONARY.put("YOU", new int[] {0x3A, 0x29});
        DICTIONARY.put("ARE", new int[] {0x25, 0x17});
        DICTIONARY.put("WIN", new int[] {0x15, 0x22, 0x0D});
    }

    private final Intellivoice voice;
    private final byte[] intellivoiceRom;
    private byte[] al2Rom;
    private volatile byte[] activeRom;
    private volatile boolean al2Mode;

    // UI Components (Standard Swing - no hardcoded theme styling)
    private final JTextField txtInput =
            new JTextField("MATTEL ELECTRONICS PRESENTS ONE TWO THREE", 32);
    private final JTextArea txtPhonemes = new JTextArea(3, 40);
    private final JTextArea txtHexCodes = new JTextArea(2, 40);
    private final WaveformPanel waveformPanel = new WaveformPanel();
    private final JLabel lblStatus = new JLabel("Status: READY");
    private final JLabel lblCurrentAllophone = new JLabel("Playing: None");
    private final JSlider sldSpeed = new JSlider(50, 200, 100);
    private final JSlider sldVolume = new JSlider(0, 100, 90);
    private final JSlider sldPause = new JSlider(0, 100, 20);
    private final JButton btnSpeak = new JButton("Speak Text");
    private final JButton btnStop = new JButton("Stop");
    private final JButton btnExportWav = new JButton("Save WAV...");
    private final JComboBox<String> cmbSpeechRom =
            new JComboBox<String>(new String[] {"Intellivoice SP0256-012", "Narrator SP0256-AL2"});
    private final JLabel lblPrompt = new JLabel();

    private volatile boolean isPlaying = false;
    private volatile long playbackGeneration;
    private volatile SourceDataLine activeAudioLine;

    public IntellivoiceSynthesizer(Intellivoice sharedVoice, byte[] rom) {
        if (!GraphicsEnvironment.isHeadless()) {
            setTitle("Mattel Intellivoice Speech Synthesizer (SP0256-012)");
        }
        byte[] sharedRom = sharedVoice == null ? null : sharedVoice.getRom();
        this.intellivoiceRom =
                rom != null ? rom : (sharedRom != null ? sharedRom : loadRomFromFile());
        this.al2Rom = loadAl2RomFromFile();
        this.al2Mode = this.al2Rom != null;
        this.activeRom = this.al2Mode ? this.al2Rom : this.intellivoiceRom;
        // Previewing must never clock or reset the chip instance currently used by
        // the emulated console.  The synthesizer owns an independent SP0256.
        this.voice = new Intellivoice();
        if (this.activeRom != null) {
            this.voice.setRom(this.activeRom);
        }
        this.voice.setEnabled(true);
        if (!GraphicsEnvironment.isHeadless()) {
            initUI();
        }
    }

    public IntellivoiceSynthesizer() {
        this(null, null);
    }

    private static byte[] readStreamFully(InputStream is) throws IOException {
        if (is == null) return null;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int bytesRead;
        while ((bytesRead = is.read(chunk)) != -1) {
            buffer.write(chunk, 0, bytesRead);
        }
        return buffer.toByteArray();
    }

    private static byte[] loadRomFromFile() {
        String[] paths = {
            "src/jemu/system/intellivision/rom/sp0256-012.bin",
            "jemu/system/intellivision/rom/sp0256-012.bin",
            "rom/sp0256-012.bin",
            "system/intellivision/file/IntelliVoice BIOS (1981) (Mattel).int"
        };
        for (String p : paths) {
            try {
                File f = new File(p);
                if (f.exists()) return Files.readAllBytes(f.toPath());
            } catch (Exception ignored) {
            }
        }
        try {
            InputStream is =
                    jemu.util.RomFiles.open("/jemu/system/intellivision/rom/sp0256-012.bin");
            if (is != null) {
                try {
                    return readStreamFully(is);
                } finally {
                    is.close();
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static byte[] loadAl2RomFromFile() {
        String[] paths = {
            "src/jemu/system/intellivision/rom/sp0256-al2.bin",
            "jemu/src/jemu/system/intellivision/rom/sp0256-al2.bin",
            "jemu/system/intellivision/rom/sp0256-al2.bin",
            "rom/sp0256-al2.bin"
        };
        for (String path : paths) {
            try {
                File file = new File(path);
                if (file.isFile()) {
                    byte[] data = Files.readAllBytes(file.toPath());
                    if (data.length == 2048) return data;
                }
            } catch (Exception ignored) {
            }
        }
        try {
            InputStream input =
                    jemu.util.RomFiles.open("/jemu/system/intellivision/rom/sp0256-al2.bin");
            if (input != null) {
                try {
                    byte[] data = readStreamFully(input);
                    return data != null && data.length == 2048 ? data : null;
                } finally {
                    input.close();
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private boolean setAl2Mode(boolean useAl2) {
        if (useAl2 && (al2Rom == null || al2Rom.length != 2048)) {
            al2Mode = false;
            activeRom = intellivoiceRom;
            if (cmbSpeechRom.getSelectedIndex() != 0) cmbSpeechRom.setSelectedIndex(0);
            lblStatus.setText("Status: SP0256-AL2 ROM required (2048 bytes)");
            updateModeLabels();
            updateTtsConversion();
            return false;
        }
        stopPlayback();
        al2Mode = useAl2;
        activeRom = useAl2 ? al2Rom : intellivoiceRom;
        if (activeRom != null) voice.setRom(activeRom);
        int expectedIndex = useAl2 ? 1 : 0;
        if (cmbSpeechRom.getSelectedIndex() != expectedIndex)
            cmbSpeechRom.setSelectedIndex(expectedIndex);
        updateModeLabels();
        updateTtsConversion();
        updateReadyStatus();
        return true;
    }

    private void chooseAl2Rom() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Select 2048-byte SP0256-AL2 ROM");
        chooser.setSelectedFile(new File("sp0256-al2.bin"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            byte[] data = Files.readAllBytes(chooser.getSelectedFile().toPath());
            if (data.length != 2048)
                throw new IOException("Expected exactly 2048 bytes, got " + data.length);
            al2Rom = data;
            setAl2Mode(true);
            lblStatus.setText(
                    "Status: AL2 ROM loaded; "
                            + SP0256AL2Lexicon.getDictionarySize()
                            + " dictionary entries");
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(
                    this,
                    "Cannot load AL2 ROM: " + ex.getMessage(),
                    "Invalid SP0256-AL2 ROM",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    private void updateModeLabels() {
        if (al2Mode) {
            setTitle("SP0256-AL2 English Speech Synthesizer");
            lblPrompt.setText("Enter English text (CMUdict plus phonetic fallback):");
            btnSpeak.setText("Speak Text (AL2)");
        } else {
            setTitle("Mattel Intellivoice Speech Synthesizer (SP0256-012)");
            lblPrompt.setText("Enter SP0256-012 resident words (unsupported words are skipped):");
            btnSpeak.setText("Speak Resident Words");
        }
    }

    private void updateReadyStatus() {
        if (!al2Mode) {
            lblStatus.setText("Status: READY");
            lblStatus.setToolTipText(null);
            return;
        }
        int entries = SP0256AL2Lexicon.getDictionarySize();
        if (entries != 0) lblStatus.setText("Status: AL2 READY (" + entries + " pronunciations)");
        else lblStatus.setText("Status: AL2 READY (phonetic fallback; CMUdict missing)");
        lblStatus.setToolTipText(SP0256AL2Lexicon.getDictionarySource());
    }

    private int[] convertCurrentText() {
        return al2Mode
                ? SP0256AL2Lexicon.convertText(txtInput.getText())
                : convertTextToAllophones(txtInput.getText());
    }

    private void initUI() {
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setSize(940, 700);
        setLocationRelativeTo(null);
        setLayout(new BorderLayout(8, 8));

        // Header Panel with standard Swing components
        JPanel headerPanel = new JPanel(new BorderLayout());
        headerPanel.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createEtchedBorder(),
                        BorderFactory.createEmptyBorder(8, 12, 8, 12)));

        JLabel lblTitle = new JLabel("Mattel Electronics Intellivoice Speech Synthesizer");
        lblTitle.setFont(lblTitle.getFont().deriveFont(Font.BOLD, 16.0f));

        JLabel lblSubtitle =
                new JLabel(
                        "GI SP0256 | authentic -012 words or AL2 allophone text synthesis | 12-pole LPC");

        JPanel romPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        cmbSpeechRom.setSelectedIndex(al2Mode ? 1 : 0);
        cmbSpeechRom.addActionListener(
                new ActionListener() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        setAl2Mode(cmbSpeechRom.getSelectedIndex() == 1);
                    }
                });
        JButton btnLoadAl2 = new JButton("Load AL2 ROM...");
        btnLoadAl2.addActionListener(
                new ActionListener() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        chooseAl2Rom();
                    }
                });
        romPanel.add(cmbSpeechRom);
        romPanel.add(btnLoadAl2);

        headerPanel.add(lblTitle, BorderLayout.NORTH);
        headerPanel.add(lblSubtitle, BorderLayout.SOUTH);
        headerPanel.add(romPanel, BorderLayout.EAST);
        add(headerPanel, BorderLayout.NORTH);

        // Center Tabbed Pane (Standard Look and Feel)
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Resident Words", createTtsPanel());
        tabs.addTab("Game Phrases", createGamePhrasesPanel());
        tabs.addTab("SP0256-012 Soundboard", createSoundboardPanel());
        tabs.addTab("SP0256-AL2 Allophones", createAl2SoundboardPanel());
        tabs.addTab("Hex Sequencer", createSequencerPanel());

        JPanel centerContainer = new JPanel(new BorderLayout(6, 6));
        centerContainer.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        centerContainer.add(tabs, BorderLayout.CENTER);
        centerContainer.add(waveformPanel, BorderLayout.SOUTH);

        add(centerContainer, BorderLayout.CENTER);

        // Bottom Controls & Status Bar (Standard Look and Feel)
        JPanel bottomBar = new JPanel(new BorderLayout(10, 10));
        bottomBar.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createEtchedBorder(),
                        BorderFactory.createEmptyBorder(6, 12, 6, 12)));

        JPanel sliderPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));

        JLabel lblSpd = new JLabel("Speed:");
        sldSpeed.setPreferredSize(new Dimension(100, 24));
        sldSpeed.setToolTipText("Speech rate multiplier (50% - 200%)");

        JLabel lblVol = new JLabel("Volume:");
        sldVolume.setPreferredSize(new Dimension(100, 24));

        JLabel lblPau = new JLabel("Pause:");
        sldPause.setPreferredSize(new Dimension(80, 24));
        sldPause.setToolTipText("Inter-word pause duration (0 - 100 ms)");

        sliderPanel.add(lblSpd);
        sliderPanel.add(sldSpeed);
        sliderPanel.add(lblVol);
        sliderPanel.add(sldVolume);
        sliderPanel.add(lblPau);
        sliderPanel.add(sldPause);

        JPanel statusPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 0));
        statusPanel.add(lblCurrentAllophone);
        statusPanel.add(lblStatus);

        bottomBar.add(sliderPanel, BorderLayout.WEST);
        bottomBar.add(statusPanel, BorderLayout.EAST);
        add(bottomBar, BorderLayout.SOUTH);

        updateModeLabels();
        updateTtsConversion();
        updateReadyStatus();
    }

    private JPanel createTtsPanel() {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JPanel topInput = new JPanel(new BorderLayout(6, 6));
        txtInput.setFont(new Font("Monospaced", Font.PLAIN, 14));
        txtInput.addKeyListener(
                new KeyAdapter() {
                    @Override
                    public void keyReleased(KeyEvent e) {
                        if (e.getKeyCode() == KeyEvent.VK_ENTER) {
                            speakCurrentText();
                        } else {
                            updateTtsConversion();
                        }
                    }
                });

        topInput.add(lblPrompt, BorderLayout.NORTH);
        topInput.add(txtInput, BorderLayout.CENTER);

        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));

        btnSpeak.addActionListener(
                new ActionListener() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        speakCurrentText();
                    }
                });

        btnStop.addActionListener(
                new ActionListener() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        stopPlayback();
                    }
                });

        btnExportWav.addActionListener(
                new ActionListener() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        exportCurrentToWav();
                    }
                });

        JButton btnClear = new JButton("Clear");
        btnClear.addActionListener(
                new ActionListener() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        txtInput.setText("");
                        updateTtsConversion();
                    }
                });

        btnRow.add(btnSpeak);
        btnRow.add(btnStop);
        btnRow.add(btnExportWav);
        btnRow.add(btnClear);
        topInput.add(btnRow, BorderLayout.SOUTH);

        panel.add(topInput, BorderLayout.NORTH);

        JPanel outPanel = new JPanel(new GridLayout(2, 1, 6, 6));

        JPanel p1 = new JPanel(new BorderLayout(4, 4));
        p1.setBorder(BorderFactory.createTitledBorder("Resolved word/allophone sequence"));
        txtPhonemes.setFont(new Font("Monospaced", Font.PLAIN, 12));
        txtPhonemes.setEditable(false);
        txtPhonemes.setLineWrap(true);
        p1.add(new JScrollPane(txtPhonemes), BorderLayout.CENTER);

        JPanel p2 = new JPanel(new BorderLayout(4, 4));
        p2.setBorder(BorderFactory.createTitledBorder("SP0256 Hex Command Bytes ($0080 Stream)"));
        txtHexCodes.setFont(new Font("Monospaced", Font.PLAIN, 12));
        txtHexCodes.setEditable(false);
        txtHexCodes.setLineWrap(true);
        p2.add(new JScrollPane(txtHexCodes), BorderLayout.CENTER);

        outPanel.add(p1);
        outPanel.add(p2);
        panel.add(outPanel, BorderLayout.CENTER);

        return panel;
    }

    private JPanel createAl2SoundboardPanel() {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        panel.add(
                new JLabel("All 64 SP0256-AL2 addresses; PA1..PA5 are pauses."),
                BorderLayout.NORTH);
        JPanel grid = new JPanel(new GridLayout(0, 4, 4, 4));
        for (int i = 0; i < SP0256AL2Lexicon.ALLOPHONE_NAMES.length; i++) {
            final int code = i;
            final String name = SP0256AL2Lexicon.ALLOPHONE_NAMES[i];
            JButton button = new JButton(String.format("$%02X  %s", code, name));
            button.addActionListener(
                    new ActionListener() {
                        @Override
                        public void actionPerformed(ActionEvent e) {
                            if (setAl2Mode(true)) playAllophoneSequence(new int[] {code}, name);
                        }
                    });
            grid.add(button);
        }
        panel.add(new JScrollPane(grid), BorderLayout.CENTER);
        return panel;
    }

    private JPanel createSoundboardPanel() {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        JLabel lblInfo =
                new JLabel("Resident -012 words. Command $00 needs an SPB640 speech-data stream:");
        panel.add(lblInfo, BorderLayout.NORTH);

        JPanel grid = new JPanel(new GridLayout(0, 4, 4, 4));

        for (int i = 0; i < ALLOPHONE_NAMES.length; i++) {
            final int index = i;
            final String name = ALLOPHONE_NAMES[i];
            String example = ALLOPHONE_EXAMPLES[i];
            JButton btn =
                    new JButton(
                            String.format(
                                    "<html><center><b>$%02X %s</b><br><font size=2>%s</font></center></html>",
                                    index, name, example));
            btn.setMargin(new Insets(2, 2, 2, 2));
            if (i == 0) {
                btn.setEnabled(false);
                btn.setToolTipText(
                        "Command $00 jumps to the external SPB640 FIFO and needs encoded speech data.");
            }
            btn.addActionListener(
                    new ActionListener() {
                        @Override
                        public void actionPerformed(ActionEvent e) {
                            if (setAl2Mode(false)) playAllophoneSequence(new int[] {index}, name);
                        }
                    });
            grid.add(btn);
        }

        panel.add(new JScrollPane(grid), BorderLayout.CENTER);
        return panel;
    }

    private JPanel createGamePhrasesPanel() {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        JPanel listPanel = new JPanel();
        listPanel.setLayout(new BoxLayout(listPanel, BoxLayout.Y_AXIS));

        addGameCategory(
                listPanel,
                "B-17 BOMBER (1981)",
                new String[][] {
                    new String[] {
                        "Mattel Electronics presents... B-17 Bomber!",
                        "MATTEL ELECTRONICS PRESENTS B-17 BOMBER"
                    },
                    new String[] {"Bandits, twelve o'clock high!", "BANDITS TWELVE OCLOCK HIGH"},
                    new String[] {"Bandits, six o'clock low!", "BANDITS SIX OCLOCK LOW"},
                    new String[] {"Flak! Flak! Mayday! Mayday!", "FLAK FLAK MAYDAY MAYDAY"},
                    new String[] {"Bombs away! Direct hit!", "BOMBS AWAY DIRECT HIT"},
                    new String[] {
                        "Target destroyed! Return to base!", "TARGET DESTROYED RETURN TO BASE"
                    },
                    new String[] {"Engine number one on fire!", "ENGINE NUMBER ONE ON FIRE"},
                    new String[] {"Mission accomplished!", "MISSION ACCOMPLISHED"}
                });

        addGameCategory(
                listPanel,
                "SPACE SPARTANS (1982)",
                new String[][] {
                    new String[] {"Space Spartans! Shields up!", "SPACE SPARTANS SHIELDS UP"},
                    new String[] {"Starbase under attack!", "STARBASE UNDER ATTACK"},
                    new String[] {"Alien fleet approaching!", "ALIEN FLEET APPROACHING"},
                    new String[] {
                        "Reactor online! Energy critical!", "REACTOR ONLINE ENERGY CRITICAL"
                    },
                    new String[] {"Warning! Hyperdrive engaged!", "WARNING HYPERDRIVE ENGAGED"},
                    new String[] {"Battle stations! Fire lasers!", "BATTLE STATIONS FIRE LASERS"},
                    new String[] {"Shields down! Danger!", "SHIELDS DOWN DANGER"},
                    new String[] {"Sector clear! Ready!", "SECTOR CLEAR READY"}
                });

        addGameCategory(
                listPanel,
                "BOMB SQUAD (1982)",
                new String[][] {
                    new String[] {"Bomb Squad! Code correct!", "BOMB SQUAD CODE CORRECT"},
                    new String[] {"Code error! Hurry!", "CODE ERROR HURRY"},
                    new String[] {"Cut the red wire!", "CUT THE RED WIRE"},
                    new String[] {"Cut the blue wire!", "CUT THE BLUE WIRE"},
                    new String[] {"Cut the green wire! Hurry!", "CUT THE GREEN WIRE HURRY"},
                    new String[] {"Cut the yellow wire!", "CUT THE YELLOW WIRE"},
                    new String[] {
                        "Time is running out! Ten seconds!", "TIME IS RUNNING OUT TEN SECONDS"
                    },
                    new String[] {"Bomb defused! Winner!", "BOMB DEFUSED WINNER"}
                });

        addGameCategory(
                listPanel,
                "TRON SOLAR SAILER (1982)",
                new String[][] {
                    new String[] {"Tron! Solar Sailer!", "TRON SOLAR SAILER"},
                    new String[] {"Bit stream incoming!", "BIT STREAM INCOMING"},
                    new String[] {"Grid bug detected!", "GRID BUG DETECTED"},
                    new String[] {"Phase inverter online!", "PHASE INVERTER ONLINE"},
                    new String[] {
                        "User recognized! Access granted!", "USER RECOGNIZED ACCESS GRANTED"
                    },
                    new String[] {"Warning! Access denied!", "WARNING ACCESS DENIED"}
                });

        addGameCategory(
                listPanel,
                "WORLD SERIES BASEBALL & MAGIC CAROUSEL",
                new String[][] {
                    new String[] {"Play ball! Strike one!", "PLAY BALL STRIKE ONE"},
                    new String[] {"Strike three, you're out!", "STRIKE THREE YOU ARE OUT"},
                    new String[] {"Safe at first base!", "SAFE AT FIRST BASE"},
                    new String[] {"Home run! Winner!", "HOME RUN WINNER"},
                    new String[] {"Double play! Inning over!", "DOUBLE PLAY INNING OVER"},
                    new String[] {"Welcome to the Magic Carousel!", "WELCOME TO THE MAGIC CAROUSEL"}
                });

        panel.add(new JScrollPane(listPanel), BorderLayout.CENTER);
        return panel;
    }

    private JPanel createTacticalPanel() {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        JPanel listPanel = new JPanel();
        listPanel.setLayout(new BoxLayout(listPanel, BoxLayout.Y_AXIS));

        addGameCategory(
                listPanel,
                "INTELLIVISION & SYSTEM PROMPTS",
                new String[][] {
                    new String[] {"Mattel Electronics Presents...", "MATTEL ELECTRONICS PRESENTS"},
                    new String[] {
                        "Intellivision... Intelligent Television!",
                        "INTELLIVISION INTELLIGENT TELEVISION"
                    },
                    new String[] {"Player One, Ready!", "PLAYER ONE READY"},
                    new String[] {"Player Two, Ready!", "PLAYER TWO READY"},
                    new String[] {
                        "Select game option. Press start button.",
                        "SELECT GAME OPTION PRESS START BUTTON"
                    },
                    new String[] {"Game Over! Highscore winner!", "GAME OVER HIGHSCORE WINNER"},
                    new String[] {"Extra life bonus awarded!", "EXTRA LIFE BONUS AWARDED"},
                    new String[] {
                        "Speech synthesizer test complete.", "SPEECH SYNTHESIZER TEST COMPLETE"
                    }
                });

        addGameCategory(
                listPanel,
                "TACTICAL & COCKPIT WARNINGS",
                new String[][] {
                    new String[] {
                        "Warning! Pull up! Altitude low!", "WARNING PULL UP ALTITUDE LOW"
                    },
                    new String[] {"Fuel critical! Return to base!", "FUEL CRITICAL RETURN TO BASE"},
                    new String[] {"Radar lock! Target acquired!", "RADAR LOCK TARGET ACQUIRED"},
                    new String[] {"Bandits approaching fast!", "BANDITS APPROACHING FAST"},
                    new String[] {
                        "Mayday! Mayday! System failure!", "MAYDAY MAYDAY SYSTEM FAILURE"
                    },
                    new String[] {
                        "Danger! Shields at twenty percent!", "DANGER SHIELDS AT TWENTY PERCENT"
                    }
                });

        addGameCategory(
                listPanel,
                "NUMBERS, COUNTDOWN & TIME",
                new String[][] {
                    new String[] {
                        "Countdown: 10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0!",
                        "TEN NINE EIGHT SEVEN SIX FIVE FOUR THREE TWO ONE ZERO"
                    },
                    new String[] {"Level One... Ready, Set, Go!", "LEVEL ONE READY SET GO"},
                    new String[] {
                        "Score: One Hundred Thousand Points!", "SCORE ONE HUNDRED THOUSAND POINTS"
                    },
                    new String[] {"Time: Twelve O'Clock!", "TIME TWELVE OCLOCK"},
                    new String[] {"One, Two, Three, Four, Five", "ONE TWO THREE FOUR FIVE"},
                    new String[] {"Six, Seven, Eight, Nine, Ten", "SIX SEVEN EIGHT NINE TEN"}
                });

        addGameCategory(
                listPanel,
                "NATO PHONETIC ALPHABET",
                new String[][] {
                    new String[] {
                        "Alpha, Bravo, Charlie, Delta, Echo", "ALPHA BRAVO CHARLIE DELTA ECHO"
                    },
                    new String[] {
                        "Foxtrot, Golf, Hotel, India, Juliett", "FOXTROT GOLF HOTEL INDIA JULIETT"
                    },
                    new String[] {
                        "Kilo, Lima, Mike, November, Oscar", "KILO LIMA MIKE NOVEMBER OSCAR"
                    },
                    new String[] {
                        "Papa, Quebec, Romeo, Sierra, Tango", "PAPA QUEBEC ROMEO SIERRA TANGO"
                    },
                    new String[] {
                        "Uniform, Victor, Whiskey, Xray, Yankee, Zulu",
                        "UNIFORM VICTOR WHISKEY XRAY YANKEE ZULU"
                    }
                });

        panel.add(new JScrollPane(listPanel), BorderLayout.CENTER);
        return panel;
    }

    private void addGameCategory(JPanel parent, String title, String[][] phrases) {
        JPanel cat = new JPanel(new BorderLayout(4, 4));
        cat.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createTitledBorder(title),
                        BorderFactory.createEmptyBorder(4, 6, 6, 6)));

        JPanel buttons = new JPanel(new GridLayout(0, 2, 6, 6));

        for (String[] p : phrases) {
            String label = p[0];
            final String text = p[1];
            JButton b = new JButton(label);
            b.setHorizontalAlignment(SwingConstants.LEFT);
            b.addActionListener(
                    new ActionListener() {
                        @Override
                        public void actionPerformed(ActionEvent e) {
                            txtInput.setText(text);
                            // These are synthesized phrases rather than resident -012
                            // ROM words, so always route them through the AL2 front-end.
                            if (!setAl2Mode(true)) {
                                updateTtsConversion();
                                return;
                            }
                            updateTtsConversion();
                            speakCurrentText();
                        }
                    });
            buttons.add(b);
        }
        cat.add(buttons, BorderLayout.CENTER);
        parent.add(cat);
        parent.add(Box.createVerticalStrut(6));
    }

    private JPanel createSequencerPanel() {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JLabel lbl =
                new JLabel("Enter comma or space separated commands (-012: 01..2A, AL2: 00..3F):");

        final JTextArea txtSeq = new JTextArea("06 03 08 09 0A", 4, 40);
        txtSeq.setFont(new Font("Monospaced", Font.PLAIN, 14));
        txtSeq.setBorder(BorderFactory.createEtchedBorder());

        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));

        JButton btnPlaySeq = new JButton("Play Hex Sequence");
        btnPlaySeq.addActionListener(
                new ActionListener() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        int[] seq = parseHexSequence(txtSeq.getText());
                        if (seq.length > 0) {
                            playAllophoneSequence(
                                    seq, "Custom Hex Sequence (" + seq.length + " commands)");
                        } else {
                            JOptionPane.showMessageDialog(
                                    IntellivoiceSynthesizer.this,
                                    "Please enter command bytes valid for the selected speech ROM.",
                                    "Invalid Input",
                                    JOptionPane.WARNING_MESSAGE);
                        }
                    }
                });

        JButton btnClearSeq = new JButton("Clear");
        btnClearSeq.addActionListener(
                new ActionListener() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        txtSeq.setText("");
                    }
                });

        btnRow.add(btnPlaySeq);
        btnRow.add(btnClearSeq);

        panel.add(lbl, BorderLayout.NORTH);
        panel.add(new JScrollPane(txtSeq), BorderLayout.CENTER);
        panel.add(btnRow, BorderLayout.SOUTH);
        return panel;
    }

    private int[] parseHexSequence(String text) {
        if (text == null) return new int[0];
        String[] parts = text.split("[,;\\s]+");
        List<Integer> list = new ArrayList<Integer>();
        for (String p : parts) {
            String s = p.trim().replace("$", "").replace("0x", "").replace("0X", "");
            if (s.isEmpty()) continue;
            try {
                int val = Integer.parseInt(s, 16);
                int minimum = al2Mode ? 0 : 1;
                int maximum = al2Mode ? 0x3f : 0x2a;
                if (val >= minimum && val <= maximum) list.add(val);
            } catch (Exception ignored) {
            }
        }
        int[] result = new int[list.size()];
        for (int i = 0; i < result.length; i++) result[i] = list.get(i);
        return result;
    }

    private void updateTtsConversion() {
        String text = txtInput.getText().trim();
        int[] allophones = convertCurrentText();

        StringBuilder sbNames = new StringBuilder();
        StringBuilder sbHex = new StringBuilder();

        for (int i = 0; i < allophones.length; i++) {
            int code = allophones[i];
            String[] names = al2Mode ? SP0256AL2Lexicon.ALLOPHONE_NAMES : ALLOPHONE_NAMES;
            String name =
                    (code >= 0 && code < names.length) ? names[code] : String.format("$%02X", code);
            sbNames.append("[").append(name).append("] ");
            sbHex.append(String.format("$%02X ", code));
        }

        txtPhonemes.setText(sbNames.toString().trim());
        txtHexCodes.setText(sbHex.toString().trim());
    }

    public static int[] convertTextToAllophones(String input) {
        if (input == null || input.trim().isEmpty()) return new int[0];
        String upper =
                input.toUpperCase(Locale.ROOT)
                        .replaceAll("[^A-Z0-9\\s\\-']", " ")
                        .replaceAll("\\s+", " ")
                        .trim();
        String[] words = upper.split(" ");
        List<Integer> result = new ArrayList<Integer>();

        for (int w = 0; w < words.length; ) {
            String word = words[w].replace("'", "").trim();
            if (w + 2 < words.length
                    && "MATTEL".equals(word)
                    && "ELECTRONICS".equals(words[w + 1])
                    && "PRESENTS".equals(words[w + 2])) {
                result.add(Integer.valueOf(0x06));
                w += 3;
                continue;
            }

            Integer code = RESIDENT_WORDS.get(word);
            if (code != null) {
                result.add(code);
            } else if (word.length() == 1 && Character.isDigit(word.charAt(0))) {
                result.add(Integer.valueOf(0x07 + (word.charAt(0) - '0')));
            }
            w++;
        }
        int[] out = new int[result.size()];
        for (int j = 0; j < out.length; j++) out[j] = result.get(j);
        return out;
    }

    private void speakCurrentText() {
        int[] seq = convertCurrentText();
        if (seq.length > 0) {
            playAllophoneSequence(seq, txtInput.getText());
        }
    }

    private synchronized void stopPlayback() {
        playbackGeneration++;
        isPlaying = false;
        if (activeAudioLine != null) {
            try {
                activeAudioLine.stop();
                activeAudioLine.flush();
                activeAudioLine.close();
            } catch (Exception ignored) {
            }
            activeAudioLine = null;
        }
        lblStatus.setText("Status: STOPPED");
        lblCurrentAllophone.setText("Playing: None");
        waveformPanel.clearWave();
    }

    private synchronized void playAllophoneSequence(final int[] sequence, final String labelText) {
        stopPlayback();
        if (sequence == null || sequence.length == 0) return;
        if (activeRom == null || activeRom.length != 2048) {
            lblStatus.setText("Status: selected SP0256 ROM missing or invalid");
            return;
        }

        final byte[] playbackRom = activeRom;
        final double speed = sldSpeed.getValue() / 100.0;
        final double volume = sldVolume.getValue() / 100.0;
        // In -012 mode each command is a complete word.  AL2 commands are
        // fragments of one word and must be concatenated without artificial
        // JavaSound gaps; its PA1..PA5 commands already encode the pauses.
        final int pauseMs = al2Mode ? 0 : sldPause.getValue();
        final long generation = ++playbackGeneration;

        Thread playThread =
                new Thread(
                        new Runnable() {
                            @Override
                            public void run() {
                                final Intellivoice previewVoice = new Intellivoice();
                                previewVoice.setRom(playbackRom);
                                previewVoice.setEnabled(true);
                                isPlaying = true;
                                SwingUtilities.invokeLater(
                                        new Runnable() {
                                            @Override
                                            public void run() {
                                                lblStatus.setText("Status: SPEAKING");
                                                lblCurrentAllophone.setText(
                                                        "Playing: " + labelText);
                                            }
                                        });

                                try {
                                    // JavaSound mixers are not required to expose a native 10 kHz
                                    // line.  Resample the chip's 10 kHz output to standard 44.1
                                    // kHz.
                                    AudioFormat format =
                                            new AudioFormat(44100.0f, 16, 1, true, false);
                                    DataLine.Info info =
                                            new DataLine.Info(SourceDataLine.class, format);
                                    SourceDataLine line =
                                            (SourceDataLine) AudioSystem.getLine(info);
                                    activeAudioLine = line;
                                    line.open(format, 4096);
                                    line.start();

                                    byte[] pcmBuf = new byte[256];
                                    int pcmIdx = 0;

                                    for (int sIdx = 0; sIdx < sequence.length; sIdx++) {
                                        if (!isPlaying || generation != playbackGeneration) break;
                                        int code = sequence[sIdx];
                                        int[] nativeSamples = new int[60000];
                                        int count =
                                                renderResidentCommand(
                                                        previewVoice, code, nativeSamples);
                                        double sourceStep = 10000.0 * speed / 44100.0;
                                        for (double sourcePos = 0.0;
                                                sourcePos < count
                                                        && isPlaying
                                                        && generation == playbackGeneration;
                                                sourcePos += sourceStep) {
                                            int raw = interpolate(nativeSamples, count, sourcePos);
                                            int sample = (int) (raw * volume);
                                            if (sample > 32767) sample = 32767;
                                            else if (sample < -32768) sample = -32768;

                                            waveformPanel.pushSample(sample);

                                            pcmBuf[pcmIdx++] = (byte) (sample & 0xff);
                                            pcmBuf[pcmIdx++] = (byte) ((sample >>> 8) & 0xff);

                                            if (pcmIdx >= pcmBuf.length) {
                                                line.write(pcmBuf, 0, pcmIdx);
                                                pcmIdx = 0;
                                            }
                                        }

                                        if (pauseMs > 0
                                                && isPlaying
                                                && generation == playbackGeneration) {
                                            int pauseSamples = (int) (44100 * (pauseMs / 1000.0));
                                            for (int p = 0; p < pauseSamples && isPlaying; p++) {
                                                pcmBuf[pcmIdx++] = 0;
                                                pcmBuf[pcmIdx++] = 0;
                                                if (pcmIdx >= pcmBuf.length) {
                                                    line.write(pcmBuf, 0, pcmIdx);
                                                    pcmIdx = 0;
                                                }
                                            }
                                        }
                                    }

                                    if (pcmIdx > 0 && isPlaying) {
                                        line.write(pcmBuf, 0, pcmIdx);
                                    }

                                    if (isPlaying) {
                                        line.drain();
                                    }
                                    line.stop();
                                    line.close();
                                } catch (Exception ex) {
                                    final String message =
                                            ex.getMessage() == null
                                                    ? ex.getClass().getSimpleName()
                                                    : ex.getMessage();
                                    if (generation == playbackGeneration)
                                        SwingUtilities.invokeLater(
                                                new Runnable() {
                                                    @Override
                                                    public void run() {
                                                        lblStatus.setText(
                                                                "Audio error: " + message);
                                                    }
                                                });
                                } finally {
                                    if (generation == playbackGeneration) {
                                        isPlaying = false;
                                        SwingUtilities.invokeLater(
                                                new Runnable() {
                                                    @Override
                                                    public void run() {
                                                        if (!lblStatus
                                                                .getText()
                                                                .startsWith("Audio error:"))
                                                            updateReadyStatus();
                                                        lblCurrentAllophone.setText(
                                                                "Playing: None");
                                                        waveformPanel.clearWave();
                                                    }
                                                });
                                    }
                                }
                            }
                        },
                        "Intellivoice-Player");
        playThread.setDaemon(true);
        playThread.start();
    }

    private void exportCurrentToWav() {
        int[] seq = convertCurrentText();
        if (seq.length == 0) {
            JOptionPane.showMessageDialog(
                    this, "No text to export.", "Empty Text", JOptionPane.WARNING_MESSAGE);
            return;
        }

        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File("intellivoice_speech.wav"));
        if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            File target = chooser.getSelectedFile();
            try {
                byte[] wav =
                        renderSequenceToWav(
                                activeRom,
                                seq,
                                sldSpeed.getValue() / 100.0,
                                sldVolume.getValue() / 100.0);
                FileOutputStream fos = new FileOutputStream(target);
                try {
                    fos.write(wav);
                } finally {
                    fos.close();
                }
                JOptionPane.showMessageDialog(
                        this,
                        "Exported successfully to "
                                + target.getName()
                                + " ("
                                + wav.length
                                + " bytes)",
                        "WAV Export",
                        JOptionPane.INFORMATION_MESSAGE);
            } catch (Exception e) {
                JOptionPane.showMessageDialog(
                        this,
                        "Error saving WAV: " + e.getMessage(),
                        "Export Error",
                        JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    public static byte[] renderSequenceToWav(
            Intellivoice voice, int[] sequence, double speed, double volume) throws Exception {
        if (voice == null || voice.getRom() == null)
            throw new IllegalStateException("SP0256 ROM is not loaded");
        return renderSequenceToWav(voice.getRom(), sequence, speed, volume);
    }

    public static byte[] renderSequenceToWav(
            byte[] rom, int[] sequence, double speed, double volume) throws Exception {
        if (rom == null || rom.length != 2048)
            throw new IllegalStateException("A valid 2048-byte SP0256 ROM is required");
        Intellivoice renderer = new Intellivoice();
        renderer.setRom(rom);
        renderer.setEnabled(true);
        renderer.reset();
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        double safeSpeed = Math.max(0.5, Math.min(2.0, speed));
        for (int sIdx = 0; sIdx < sequence.length; sIdx++) {
            int code = sequence[sIdx];
            int[] nativeSamples = new int[60000];
            int count = renderResidentCommand(renderer, code, nativeSamples);
            double sourceStep = 10000.0 * safeSpeed / 44100.0;
            for (double sourcePos = 0.0; sourcePos < count; sourcePos += sourceStep) {
                int raw = interpolate(nativeSamples, count, sourcePos);
                int s = (int) (raw * volume);
                if (s > 32767) s = 32767;
                else if (s < -32768) s = -32768;
                pcm.write(s & 0xff);
                pcm.write((s >>> 8) & 0xff);
            }
        }
        return buildWav(pcm.toByteArray(), 44100, 1, 16);
    }

    private static int renderResidentCommand(Intellivoice chip, int code, int[] samples) {
        if (code < 0 || code > 0x3f)
            throw new IllegalArgumentException(
                    String.format("SP0256 command $%02X is outside the 6-bit address range", code));
        chip.write(0, code);
        int count = 0;
        while (chip.isSpeaking() && count < samples.length) {
            int sample = chip.generateSample();
            // The call which executes the final HLT produces no audio and is
            // not part of the reference command waveform.
            if (!chip.isSpeaking() && sample == 0) break;
            samples[count++] = sample;
        }
        if (count >= samples.length)
            throw new IllegalStateException(
                    String.format("SP0256 command $%02X did not halt", code));
        return count;
    }

    private static int interpolate(int[] samples, int length, double position) {
        if (length <= 0) return 0;
        int index = (int) position;
        if (index >= length - 1) return samples[length - 1];
        double fraction = position - index;
        return (int) Math.round(samples[index] + (samples[index + 1] - samples[index]) * fraction);
    }

    public byte[] renderSequenceToWav(int[] sequence, double speed, double volume)
            throws Exception {
        return renderSequenceToWav(this.voice, sequence, speed, volume);
    }

    private static byte[] buildWav(byte[] pcmData, int sampleRate, int channels, int bitsPerSample)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int byteRate = sampleRate * channels * (bitsPerSample / 8);
        int blockAlign = channels * (bitsPerSample / 8);
        int dataSize = pcmData.length;
        int chunkSize = 36 + dataSize;

        out.write(new byte[] {'R', 'I', 'F', 'F'});
        out.write(intToBytes(chunkSize));
        out.write(new byte[] {'W', 'A', 'V', 'E'});
        out.write(new byte[] {'f', 'm', 't', ' '});
        out.write(intToBytes(16));
        out.write(shortToBytes((short) 1));
        out.write(shortToBytes((short) channels));
        out.write(intToBytes(sampleRate));
        out.write(intToBytes(byteRate));
        out.write(shortToBytes((short) blockAlign));
        out.write(shortToBytes((short) bitsPerSample));
        out.write(new byte[] {'d', 'a', 't', 'a'});
        out.write(intToBytes(dataSize));
        out.write(pcmData);
        return out.toByteArray();
    }

    private static byte[] intToBytes(int v) {
        return new byte[] {(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >> 24)};
    }

    private static byte[] shortToBytes(short v) {
        return new byte[] {(byte) v, (byte) (v >> 8)};
    }

    /** Real-time oscilloscope / waveform canvas. */
    private static class WaveformPanel extends JPanel {
        private static final long serialVersionUID = 1L;
        private final int[] waveData = new int[256];
        private int waveHead = 0;

        public WaveformPanel() {
            setPreferredSize(new Dimension(800, 60));
            setBorder(BorderFactory.createEtchedBorder());
        }

        public void pushSample(int sample) {
            waveData[waveHead] = sample;
            waveHead = (waveHead + 1) % waveData.length;
            if ((waveHead & 15) == 0) {
                repaint();
            }
        }

        public void clearWave() {
            Arrays.fill(waveData, 0);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int w = getWidth();
            int h = getHeight();
            int midY = h / 2;

            g2.setColor(getBackground());
            g2.fillRect(0, 0, w, h);

            // Center reference line
            g2.setColor(getForeground());
            g2.drawLine(0, midY, w, midY);

            // Waveform trace
            int len = waveData.length;
            int prevX = 0, prevY = midY;

            for (int i = 0; i < len; i++) {
                int idx = (waveHead + i) % len;
                int x = (int) ((i / (double) len) * w);
                int y = midY - (int) ((waveData[idx] / 32768.0) * (midY - 4));
                if (i > 0) {
                    g2.drawLine(prevX, prevY, x, y);
                }
                prevX = x;
                prevY = y;
            }

            g2.setFont(new Font("Monospaced", Font.PLAIN, 10));
            g2.drawString("LPC-12 Output Waveform (10 kHz)", 8, 12);
        }
    }

    /** Standalone execution entry point. */
    public static void main(String[] args) {
        SwingUtilities.invokeLater(
                new Runnable() {
                    @Override
                    public void run() {
                        IntellivoiceSynthesizer synth = new IntellivoiceSynthesizer();
                        synth.setVisible(true);
                    }
                });
    }
}
