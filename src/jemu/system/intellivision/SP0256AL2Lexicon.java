/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      English text front-end for the General Instrument SP0256-AL2 speech chip.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.intellivision;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * English text front-end for the General Instrument SP0256-AL2 speech chip.
 *
 * <p>The AL2 ROM holds no words - it stores 59 speech allophones plus five pauses. A word must
 * therefore be turned into a sequence of allophone "excitation addresses" (00..3F) before it is
 * spoken. This class does that text-to-allophone conversion:
 *
 * <ol>
 *   <li>Words are looked up in <b>CMUdict</b> and translated from the ARPABET phonetic alphabet
 *       into the closest AL2 allophones.
 *   <li>Because a phoneme sounds different depending on where it occurs, the positional variants
 *       the AL2 provides (KK1/KK2/KK3, TT1/TT2, DD1/DD2, GG1/GG2/GG3, HH1/HH2, NN1/NN2, BB1/BB2,
 *       RR1/RR2, DH1/DH2) are chosen from the surrounding sounds, following the guidelines in the
 *       General Instrument SP0256A-AL2 data sheet (Radio Shack 276-1784).
 *   <li>Words that are not in CMUdict are converted with English grapheme-to-phoneme rules; they
 *       are never spelled out letter by letter, so an unknown word still sounds like speech.
 * </ol>
 *
 * <p>Punctuation becomes pauses, numbers are spoken, and a small set of product/diagnostic names
 * carry manually tuned pronunciations so the standalone synthesizer can be compared against the
 * reference CTS256/AL2 front-end.
 */
public final class SP0256AL2Lexicon {

    public static final String[] ALLOPHONE_NAMES = {
        "PA1", "PA2", "PA3", "PA4", "PA5", "OY", "AY", "EH",
        "KK3", "PP", "JH", "NN1", "IH", "TT2", "RR1", "AX",
        "MM", "TT1", "DH1", "IY", "EY", "DD1", "UW1", "AO",
        "AA", "YY2", "AE", "HH1", "BB1", "TH", "UH", "UW2",
        "AW", "DD2", "GG3", "VV", "GG1", "SH", "ZH", "RR2",
        "FF", "KK2", "KK1", "ZZ", "NG", "LL", "WW", "XR",
        "WH", "YY1", "CH", "ER1", "ER2", "OW", "DH2", "SS",
        "NN2", "HH2", "OR", "AR", "YR", "GG2", "EL", "BB2"
    };

    // Word / sentence pauses (also used as allophone addresses).
    private static final int WORD_PAUSE = 0x01;
    private static final int SENTENCE_PAUSE = 0x03;
    private static final int CLAUSE_PAUSE = 0x02;

    // Positional allophone variants (addresses derived from ALLOPHONE_NAMES).
    private static final int KK1 = 0x2a, KK2 = 0x29, KK3 = 0x08;
    private static final int GG1 = 0x24, GG2 = 0x3d, GG3 = 0x22;
    private static final int HH1 = 0x1b, HH2 = 0x39;
    private static final int NN1 = 0x0b, NN2 = 0x38;
    private static final int DD1 = 0x15, DD2 = 0x21;
    private static final int BB1 = 0x1c, BB2 = 0x3f;
    private static final int TT1 = 0x11, TT2 = 0x0d;
    private static final int RR1 = 0x0e, RR2 = 0x27;
    private static final int DH1 = 0x12, DH2 = 0x36;

    /** ARPABET (or AL2 alias) sound name -> base allophone address. */
    private static final Map<String, Integer> ARPABET = new HashMap<String, Integer>();
    /** Hand-tuned pronunciations for names that are absent from CMUdict. */
    private static final Map<String, int[]> SPECIAL_WORDS = new HashMap<String, int[]>();

    // Vowel classifications used by the positional allophone rules.
    private static final Set<String> VOWEL = new HashSet<String>();
    private static final Set<String> FRONT_VOWEL = new HashSet<String>();
    private static final Set<String> BACK_VOWEL = new HashSet<String>();
    private static final Set<String> HIGH_BACK_VOWEL = new HashSet<String>();
    private static final Set<String> LOW_VOWEL = new HashSet<String>();
    private static final Set<String> N_BACK_VOWEL = new HashSet<String>();

    /** word (lower case) -> ARPABET phone names of its primary pronunciation. */
    private static volatile Map<String, List<String>> pronunciations;

    private static volatile String dictionarySource = "not loaded";
    private static volatile String sourceDescription;

    static {
        putArpabet("AA", 0x18);
        putArpabet("AE", 0x1a);
        putArpabet("AH", 0x0f);
        putArpabet("AO", 0x17);
        putArpabet("AW", 0x20);
        putArpabet("AY", 0x06);
        putArpabet("EH", 0x07);
        putArpabet("ER", 0x33);
        putArpabet("EY", 0x14);
        putArpabet("IH", 0x0c);
        putArpabet("IY", 0x13);
        putArpabet("OW", 0x35);
        putArpabet("OY", 0x05);
        putArpabet("UH", 0x1e);
        putArpabet("UW", 0x16);

        putArpabet("B", 0x1c);
        putArpabet("CH", 0x32);
        putArpabet("D", 0x15);
        putArpabet("DH", 0x12);
        putArpabet("F", 0x28);
        putArpabet("G", 0x24);
        putArpabet("HH", 0x1b);
        putArpabet("JH", 0x0a);
        putArpabet("K", 0x2a);
        putArpabet("L", 0x2d);
        putArpabet("M", 0x10);
        putArpabet("N", 0x0b);
        putArpabet("NG", 0x2c);
        putArpabet("P", 0x09);
        putArpabet("R", 0x0e);
        putArpabet("S", 0x37);
        putArpabet("SH", 0x25);
        putArpabet("T", 0x11);
        putArpabet("TH", 0x1d);
        putArpabet("V", 0x23);
        putArpabet("W", 0x2e);
        putArpabet("Y", 0x31);
        putArpabet("Z", 0x2b);
        putArpabet("ZH", 0x26);

        // Neutral schwa is the AL2 "AX".
        putArpabet("AX", 0x0f);

        // AL2-specific vowel/liquid names used by the phonetic fallback.
        putArpabet("XR", 0x2f);
        putArpabet("WH", 0x30);
        putArpabet("OR", 0x3a);
        putArpabet("AR", 0x3b);
        putArpabet("YR", 0x3c);
        putArpabet("EL", 0x3e);
        putArpabet("PA1", 0x00);
        putArpabet("PA2", 0x01);
        putArpabet("PA3", 0x02);
        putArpabet("PA4", 0x03);
        putArpabet("PA5", 0x04);
        putArpabet("TT2", 0x0d);

        // Vowel classification (per SP0256A-AL2 data sheet, Table 5).
        //   front vowels : YR IY IH EY EH XR AE ER AX
        //   back  vowels : UW UH OW OY OR AR AO
        String[] vowels = {
            "AA", "AE", "AH", "AO", "AW", "AY", "EH", "ER", "EY", "IH", "IY", "OW", "OY", "UH",
            "UW", "AX", "XR", "YR", "OR", "AR"
        };
        VOWEL.addAll(Arrays.asList(vowels));
        FRONT_VOWEL.addAll(Arrays.asList("YR", "IY", "IH", "EY", "EH", "XR", "AE", "ER", "AX"));
        BACK_VOWEL.addAll(Arrays.asList("UW", "UH", "OW", "OY", "OR", "AR", "AO"));
        HIGH_BACK_VOWEL.addAll(Arrays.asList("UW", "UH", "OW", "OY", "AX"));
        LOW_VOWEL.addAll(Arrays.asList("AE", "AW", "AY", "AR", "AA", "AO", "OR", "ER"));
        N_BACK_VOWEL.addAll(Arrays.asList("UH", "OW", "OY", "OR", "AR", "AA"));

        // Product names do not occur in CMUdict.  These match the phrasing used
        // by the original CTS256/SP0256-AL2 text front-end; a few diagnostic
        // words are fixed as well so the standalone tool can be compared with
        // the reference implementation without CMUdict accent differences.
        putSpecial("HELLO", "HH", "EH", "L", "OW");
        putSpecial("WORLD", "W", "ER", "L", "PA2", "D");
        putSpecial("MATTEL", "M", "AE", "PA3", "TT2", "EL");
        putSpecial(
                "INTELLIVISION",
                "IH",
                "N",
                "PA3",
                "TT2",
                "EL",
                "L",
                "IH",
                "V",
                "IH",
                "ZH",
                "AH",
                "N");
        putSpecial("INTELLIVOICE", "IH", "N", "T", "EH", "L", "IH", "V", "OY", "S");
        putSpecial("SPEECH", "S", "S", "PA3", "P", "IY", "PA3", "CH");
        putSpecial("SYNTHESIZER", "S", "S", "IH", "N", "TH", "EH", "Z", "AY", "Z", "ER");
        putSpecial("JEMU", "JH", "EH", "M", "UW");
    }

    private SP0256AL2Lexicon() {}

    private static void putArpabet(String name, int code) {
        ARPABET.put(name, Integer.valueOf(code));
    }

    private static void putSpecial(String word, String... phonemes) {
        SPECIAL_WORDS.put(word, phonemeCodes(phonemes));
    }

    /** Converts arbitrary English text to AL2 command addresses (00..3F). */
    public static int[] convertText(String input) {
        if (input == null || input.trim().isEmpty()) return new int[0];
        Map<String, List<String>> dictionary = dictionary();
        List<Integer> result = new ArrayList<Integer>();
        String normalized =
                input.toUpperCase(Locale.ROOT).replace('\u2019', '\'').replace('\u2018', '\'');
        String[] tokens = normalized.split("(?=[.!?,;:])|(?<=[.!?,;:])|[^A-Z0-9']+");
        boolean previousWord = false;
        for (String raw : tokens) {
            String token = raw.trim();
            if (token.isEmpty()) continue;
            if (token.matches("[.!?]+")) {
                appendPause(result, SENTENCE_PAUSE);
                previousWord = false;
                continue;
            }
            if (token.matches("[,;:]+")) {
                appendPause(result, CLAUSE_PAUSE);
                previousWord = false;
                continue;
            }
            List<String> words = expandToken(token);
            for (String word : words) {
                if (previousWord) appendPause(result, WORD_PAUSE);
                appendWord(result, word, dictionary);
                previousWord = true;
            }
        }
        if (!result.isEmpty() && result.get(result.size() - 1).intValue() > 4)
            result.add(Integer.valueOf(WORD_PAUSE));
        return toArray(result);
    }

    /** Returns the number of loaded CMUdict headwords (first pronunciation per word). */
    public static int getDictionarySize() {
        return dictionary().size();
    }

    /** Describes where CMUdict was loaded from, or why only G2P is active. */
    public static String getDictionarySource() {
        dictionary();
        return dictionarySource;
    }

    /** Returns the printable AL2 names for a command sequence. */
    public static String describe(int[] sequence) {
        StringBuilder out = new StringBuilder();
        if (sequence != null)
            for (int code : sequence) {
                if (out.length() != 0) out.append(' ');
                out.append('[')
                        .append(
                                code >= 0 && code < ALLOPHONE_NAMES.length
                                        ? ALLOPHONE_NAMES[code]
                                        : String.format("$%02X", code))
                        .append(']');
            }
        return out.toString();
    }

    private static void appendWord(
            List<Integer> result, String word, Map<String, List<String>> dictionary) {
        int[] special = SPECIAL_WORDS.get(word);
        if (special != null) { // hand-tuned, used verbatim
            for (int code : special) result.add(Integer.valueOf(code));
            return;
        }
        List<String> phonemes = dictionary.get(word.toLowerCase(Locale.ROOT));
        if (phonemes == null) phonemes = pronounceUnknownWord(word);
        for (int code : resolve(phonemes)) result.add(Integer.valueOf(code));
    }

    private static void appendPause(List<Integer> result, int pause) {
        if (result.isEmpty() || result.get(result.size() - 1).intValue() > 4)
            result.add(Integer.valueOf(pause));
    }

    private static List<String> expandToken(String token) {
        List<String> words = new ArrayList<String>();
        if (token.matches("[0-9]+")) {
            try {
                long value = Long.parseLong(token);
                if (value >= 0 && value <= 999999999999L) {
                    String phrase = numberToWords(value);
                    for (String word : phrase.split(" ")) words.add(word);
                    return words;
                }
            } catch (NumberFormatException ignored) {
            }
            for (int i = 0; i < token.length(); i++) words.add(digitWord(token.charAt(i)));
            return words;
        }
        String clean = token.replaceAll("^'+|'+$", "");
        if (!clean.isEmpty()) words.add(clean);
        return words;
    }

    private static String digitWord(char digit) {
        String[] names = {
            "ZERO", "ONE", "TWO", "THREE", "FOUR", "FIVE", "SIX", "SEVEN", "EIGHT", "NINE"
        };
        return digit >= '0' && digit <= '9' ? names[digit - '0'] : "ZERO";
    }

    private static String numberToWords(long value) {
        if (value == 0) return "ZERO";
        StringBuilder out = new StringBuilder();
        long[] scales = {1000000000L, 1000000L, 1000L, 1L};
        String[] names = {"BILLION", "MILLION", "THOUSAND", ""};
        for (int i = 0; i < scales.length; i++) {
            long part = value / scales[i];
            if (part != 0) {
                if (out.length() != 0) out.append(' ');
                out.append(underThousand((int) part));
                if (!names[i].isEmpty()) out.append(' ').append(names[i]);
                value %= scales[i];
            }
        }
        return out.toString();
    }

    private static String underThousand(int value) {
        String[] small = {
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
            "NINETEEN"
        };
        String[] tens = {
            "", "", "TWENTY", "THIRTY", "FORTY", "FIFTY", "SIXTY", "SEVENTY", "EIGHTY", "NINETY"
        };
        StringBuilder out = new StringBuilder();
        if (value >= 100) {
            out.append(small[value / 100]).append(" HUNDRED");
            value %= 100;
            if (value != 0) out.append(' ');
        }
        if (value >= 20) {
            out.append(tens[value / 10]);
            if (value % 10 != 0) out.append(' ').append(small[value % 10]);
        } else if (value != 0) {
            out.append(small[value]);
        }
        return out.toString();
    }

    /**
     * Turns a list of sound names (ARPABET phonemes or AL2 aliases) into AL2 command addresses,
     * applying the positional allophone rules.
     */
    private static int[] resolve(List<String> phonemes) {
        int n = phonemes.size();
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            String name = phonemes.get(i);
            Integer code = ARPABET.get(name);
            if (code == null) {
                out[i] = ALLOPHONE_NAMES.length;
                continue;
            }
            out[i] = selectVariant(phonemes, i, code.intValue());
        }
        List<Integer> trimmed = new ArrayList<Integer>(n);
        for (int code : out) if (code < ALLOPHONE_NAMES.length) trimmed.add(Integer.valueOf(code));
        return toArray(trimmed);
    }

    /**
     * Chooses the correct positional allophone for the sound at {@code index}, following the
     * recommendations in the SP0256A-AL2 data sheet (Table 5). Non-variant sounds simply return
     * their base address.
     */
    private static int selectVariant(List<String> phonemes, int index, int base) {
        String current = phonemes.get(index);
        String prev = index > 0 ? phonemes.get(index - 1) : null;
        String next = index + 1 < phonemes.size() ? phonemes.get(index + 1) : null;
        boolean wordInitial = index == 0 || isPause(prev);
        boolean followedByVowel = next != null && VOWEL.contains(next);

        // Voiceless stops.
        if (current.equals("K"))
            return followedByVowel
                    ? (BACK_VOWEL.contains(next) ? KK3 : KK1)
                    : (wordInitial ? KK1 : KK2);
        if (current.equals("T")) return "S".equals(next) ? TT1 : TT2;
        if (current.equals("P")) return base; // single allophone

        // Voiced stops.
        if (current.equals("G")) {
            if (!followedByVowel) return wordInitial ? GG1 : GG3;
            if (FRONT_VOWEL.contains(next)) return GG1;
            if (HIGH_BACK_VOWEL.contains(next)) return GG2;
            return LOW_VOWEL.contains(next) ? GG3 : GG2;
        }
        if (current.equals("D")) return wordInitial ? DD2 : DD1;
        if (current.equals("B")) return wordInitial && followedByVowel ? BB2 : BB1;

        // Fricatives.
        if (current.equals("H") || current.equals("HH"))
            return BACK_VOWEL.contains(next) ? HH2 : HH1;
        if (current.equals("DH")) return wordInitial ? DH1 : DH2;

        // Nasals.
        if (current.equals("N")) {
            if (!followedByVowel) return NN1;
            return N_BACK_VOWEL.contains(next) ? NN2 : NN1;
        }
        if (current.equals("NG")) return base;
        if (current.equals("M")) return base;

        // Resonants.
        if (current.equals("R")) {
            if (!wordInitial) return RR1;
            return followedByVowel ? RR1 : RR2;
        }
        if (current.equals("W")
                || current.equals("WH")
                || current.equals("L")
                || current.equals("Y")) return base;

        return base;
    }

    private static boolean isPause(String name) {
        return name != null && name.startsWith("PA") && name.length() == 3;
    }

    /**
     * Small English G2P fallback for names and newly coined words which are not present in CMUdict.
     * It deliberately produces a continuous pronunciation: there are no PA1 separators between
     * letters as in the old spelling mode.
     */
    private static List<String> pronounceUnknownWord(String word) {
        List<String> out = new ArrayList<String>();
        String text = word.toUpperCase(Locale.ROOT).replace("'", "");
        for (int i = 0; i < text.length(); ) {
            String rest = text.substring(i);

            if (rest.startsWith("TION")) {
                addPh(out, "SH", "AH", "N");
                i += 4;
                continue;
            }
            if (rest.startsWith("SION")) {
                addPh(out, "ZH", "AH", "N");
                i += 4;
                continue;
            }
            if (rest.startsWith("TCH")) {
                addPh(out, "CH");
                i += 3;
                continue;
            }
            if (rest.startsWith("DGE")) {
                addPh(out, "JH");
                i += 3;
                continue;
            }
            if (rest.startsWith("CH")) {
                addPh(out, "CH");
                i += 2;
                continue;
            }
            if (rest.startsWith("SH")) {
                addPh(out, "SH");
                i += 2;
                continue;
            }
            if (rest.startsWith("TH")) {
                addPh(out, "TH");
                i += 2;
                continue;
            }
            if (rest.startsWith("PH")) {
                addPh(out, "F");
                i += 2;
                continue;
            }
            if (rest.startsWith("NG")) {
                addPh(out, "NG");
                i += 2;
                continue;
            }
            if (rest.startsWith("QU")) {
                addPh(out, "K", "W");
                i += 2;
                continue;
            }
            if (rest.startsWith("CK")) {
                addPh(out, "K");
                i += 2;
                continue;
            }
            if (rest.startsWith("WH")) {
                addPh(out, "WH");
                i += 2;
                continue;
            }
            if ((rest.startsWith("WR") || rest.startsWith("RH")) && i == 0) {
                addPh(out, "R");
                i += 2;
                continue;
            }
            if ((rest.startsWith("KN") || rest.startsWith("GN")) && i == 0) {
                addPh(out, "N");
                i += 2;
                continue;
            }
            if (rest.startsWith("OO")) {
                addPh(out, "UW");
                i += 2;
                continue;
            }
            if (rest.startsWith("EE") || rest.startsWith("EA")) {
                addPh(out, "IY");
                i += 2;
                continue;
            }
            if (rest.startsWith("AI") || rest.startsWith("AY")) {
                addPh(out, "EY");
                i += 2;
                continue;
            }
            if (rest.startsWith("OI") || rest.startsWith("OY")) {
                addPh(out, "OY");
                i += 2;
                continue;
            }
            if (rest.startsWith("OU") || rest.startsWith("OW")) {
                addPh(out, "AW");
                i += 2;
                continue;
            }
            if (rest.startsWith("ER") || rest.startsWith("IR") || rest.startsWith("UR")) {
                addPh(out, "ER");
                i += 2;
                continue;
            }
            if (rest.startsWith("AR")) {
                addPh(out, "AR");
                i += 2;
                continue;
            }
            if (rest.startsWith("OR")) {
                addPh(out, "OR");
                i += 2;
                continue;
            }

            char c = text.charAt(i);
            char next = i + 1 < text.length() ? text.charAt(i + 1) : '\0';
            char previous = i == 0 ? '\0' : text.charAt(i - 1);
            if (i > 0 && c == previous && !isVowel(c)) {
                i++;
                continue;
            }
            switch (c) {
                case 'A':
                    addPh(out, "AE");
                    break;
                case 'E':
                    // A final E normally changes the preceding vowel and is silent.
                    if (i != text.length() - 1 || text.length() <= 2) addPh(out, "EH");
                    break;
                case 'I':
                    addPh(out, "IH");
                    break;
                case 'O':
                    addPh(out, "AA");
                    break;
                case 'U':
                    addPh(out, "AH");
                    break;
                case 'B':
                    addPh(out, "B");
                    break;
                case 'C':
                    addPh(out, next == 'E' || next == 'I' || next == 'Y' ? "S" : "K");
                    break;
                case 'D':
                    addPh(out, "D");
                    break;
                case 'F':
                    addPh(out, "F");
                    break;
                case 'G':
                    addPh(out, next == 'E' || next == 'I' || next == 'Y' ? "JH" : "G");
                    break;
                case 'H':
                    if (!isVowel(previous)) addPh(out, "HH");
                    break;
                case 'J':
                    addPh(out, "JH");
                    break;
                case 'K':
                    addPh(out, "K");
                    break;
                case 'L':
                    addPh(out, "L");
                    break;
                case 'M':
                    addPh(out, "M");
                    break;
                case 'N':
                    addPh(out, "N");
                    break;
                case 'P':
                    addPh(out, "P");
                    break;
                case 'Q':
                    addPh(out, "K");
                    break;
                case 'R':
                    addPh(out, "R");
                    break;
                case 'S':
                    addPh(out, isVowel(previous) && isVowel(next) ? "Z" : "S");
                    break;
                case 'T':
                    addPh(out, "T");
                    break;
                case 'V':
                    addPh(out, "V");
                    break;
                case 'W':
                    addPh(out, "W");
                    break;
                case 'X':
                    addPh(out, "K", "S");
                    break;
                case 'Y':
                    addPh(out, i == 0 ? "Y" : "IY");
                    break;
                case 'Z':
                    addPh(out, "Z");
                    break;
                default:
                    break;
            }
            i++;
        }
        return out;
    }

    private static boolean isVowel(char value) {
        return value == 'A'
                || value == 'E'
                || value == 'I'
                || value == 'O'
                || value == 'U'
                || value == 'Y';
    }

    private static void addPh(List<String> target, String... phonemes) {
        for (String phoneme : phonemes) {
            if (ARPABET.containsKey(phoneme)) target.add(phoneme);
        }
    }

    private static void add(List<Integer> target, String... phonemes) {
        for (String phoneme : phonemes) {
            Integer code = ARPABET.get(phoneme);
            if (code != null) target.add(code);
        }
    }

    private static int[] phonemeCodes(String... phonemes) {
        List<Integer> result = new ArrayList<Integer>(phonemes.length);
        add(result, phonemes);
        return toArray(result);
    }

    private static Map<String, List<String>> dictionary() {
        Map<String, List<String>> current = pronunciations;
        if (current != null) return current;
        synchronized (SP0256AL2Lexicon.class) {
            if (pronunciations == null) pronunciations = loadDictionary();
            return pronunciations;
        }
    }

    private static Map<String, List<String>> loadDictionary() {
        Map<String, List<String>> result = new LinkedHashMap<String, List<String>>(140000);
        InputStream input = openDictionary();
        if (input == null) {
            dictionarySource = "CMUdict not found; phonetic fallback active";
            return result;
        }
        boolean any = false;
        try {
            BufferedReader reader =
                    new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
            try {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith(";;;")) continue;
                    int comment = line.indexOf(" #");
                    if (comment >= 0) line = line.substring(0, comment);
                    String[] fields = line.split("\\s+");
                    if (fields.length < 2) continue;
                    String word = fields[0].replaceFirst("\\([0-9]+\\)$", "");
                    if (result.containsKey(word)) continue;

                    // Keep the ARPABET phone names (stress stripped) so that the
                    // positional allophone selection can run on the real phones.
                    List<String> phones = new ArrayList<String>(fields.length - 1);
                    for (int i = 1; i < fields.length; i++) {
                        String phoneme = fields[i].replaceAll("[012]$", "");
                        if (ARPABET.containsKey(phoneme)) phones.add(phoneme);
                    }
                    if (!phones.isEmpty()) {
                        result.put(word, phones);
                        any = true;
                    }
                }
            } finally {
                reader.close();
            }
            if (any) dictionarySource = sourceDescription != null ? sourceDescription : "CMUdict";
        } catch (Exception ignored) {
            result.clear();
            dictionarySource = "CMUdict could not be read; phonetic fallback active";
        }
        return result;
    }

    private static InputStream openDictionary() {
        // Resource names - both with and without the historical rom/ prefix.
        final String[] resources = {
            "/jemu/system/intellivision/cmudict.dict",
            "/jemu/system/intellivision/rom/cmudict.dict",
            "/system/intellivision/cmudict.dict",
            "/system/intellivision/rom/cmudict.dict",
            "/cmudict.dict"
        };
        for (String resource : resources) {
            InputStream input = SP0256AL2Lexicon.class.getResourceAsStream(resource);
            if (input != null) {
                sourceDescription = "classpath:" + resource;
                return input;
            }
            ClassLoader context = Thread.currentThread().getContextClassLoader();
            if (context != null) {
                input = context.getResourceAsStream(resource.substring(1));
                if (input != null) {
                    sourceDescription = "context-classpath:" + resource;
                    return input;
                }
            }
        }

        // File-system candidates near the working directory, the class files and
        // every class-path entry.  Looking several levels up also covers checkouts
        // where the project is a sub-directory.
        Set<File> bases = new LinkedHashSet<File>();
        addBase(bases, new File(System.getProperty("user.dir", ".")));
        try {
            URI location =
                    SP0256AL2Lexicon.class
                            .getProtectionDomain()
                            .getCodeSource()
                            .getLocation()
                            .toURI();
            addBase(bases, new File(location));
        } catch (Exception ignored) {
        }
        String classPath = System.getProperty("java.class.path", "");
        for (String entry : classPath.split(File.pathSeparator))
            if (!entry.isEmpty()) addBase(bases, new File(entry));

        Set<File> candidates = new LinkedHashSet<File>();
        for (File base : bases) {
            File root = base.isFile() ? base.getParentFile() : base;
            for (int level = 0; root != null && level < 8; level++, root = root.getParentFile()) {
                addDictionaryCandidates(candidates, root);
            }
        }
        for (File candidate : candidates) {
            if (!candidate.isFile()) continue;
            try {
                InputStream input = new FileInputStream(candidate);
                sourceDescription = candidate.getCanonicalPath();
                return input;
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static void addBase(Set<File> bases, File entry) {
        if (entry == null) return;
        bases.add(entry);
        File parent = entry.getParentFile();
        if (parent != null) bases.add(parent);
    }

    private static void addDictionaryCandidates(Set<File> candidates, File root) {
        String[][] forms = {
            // [relative-to-root, is-directory]
            {"system/intellivision/cmudict.dict", null},
            {"system/intellivision/rom/cmudict.dict", null},
            {"jemu/system/intellivision/cmudict.dict", null},
            {"jemu/system/intellivision/rom/cmudict.dict", null},
            {"src/jemu/system/intellivision/cmudict.dict", null},
            {"src/jemu/system/intellivision/rom/cmudict.dict", null},
            {"cmudict.dict", null},
        };
        for (String[] form : forms) candidates.add(new File(root, form[0]));
        candidates.add(new File(root, "intellivision/rom/cmudict.dict"));
    }

    private static int[] toArray(List<Integer> values) {
        int[] result = new int[values.size()];
        for (int i = 0; i < result.length; i++) result[i] = values.get(i).intValue();
        return result;
    }
}
