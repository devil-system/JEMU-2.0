package jemu.system.intellivision;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Offline developer tool which feeds CMUdict headwords through the original
 * CTS256A-AL2 converter and writes a compact word-to-AL2 command lexicon.
 *
 * Usage: java GenerateCTS256Lexicon cmudict.dict CTS256A-AL2.exe output.dict
 */
public final class GenerateCTS256Lexicon {
    private static final String[] NAMES = {
        "PA1", "PA2", "PA3", "PA4", "PA5", "OY", "AY", "EH",
        "KK3", "PP", "JH", "NN1", "IH", "TT2", "RR1", "AX",
        "MM", "TT1", "DH1", "IY", "EY", "DD1", "UW1", "AO",
        "AA", "YY2", "AE", "HH1", "BB1", "TH", "UH", "UW2",
        "AW", "DD2", "GG3", "VV", "GG1", "SH", "ZH", "RR2",
        "FF", "KK2", "KK1", "ZZ", "NG", "LL", "WW", "XR",
        "WH", "YY1", "CH", "ER1", "ER2", "OW", "DH2", "SS",
        "NN2", "HH2", "OR", "AR", "YR", "GG2", "EL", "BB2"
    };

    private GenerateCTS256Lexicon() { }

    public static void main(String[] args) throws Exception {
        args = new String[]{
            "cmudict.dict", "CTS256A-AL2.exe", "output.dict"
        };
        if (args.length < 3 || args.length > 4) {
            System.err.println("Usage: GenerateCTS256Lexicon cmudict.dict CTS256A-AL2.exe output.dict [limit]");
            System.exit(2);
        }
        int limit = args.length == 4 ? Integer.parseInt(args[3]) : Integer.MAX_VALUE;
        List<String> words = readWords(new File(args[0]), limit);
        Path input = Files.createTempFile("cts256-words-", ".txt");
        Path converted = Files.createTempFile("cts256-output-", ".txt");
        try {
            try (BufferedWriter writer = Files.newBufferedWriter(input, StandardCharsets.US_ASCII)) {
                for (String word : words) {
                    writer.write(word.toUpperCase(Locale.ROOT));
                    writer.write('.');
                    writer.newLine();
                }
            }
            Process process = new ProcessBuilder(args[1], "-n", "-i" + input.toString())
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
                    .redirectOutput(converted.toFile()).start();
            int exit = process.waitFor();
            if (exit != 0) throw new IOException("CTS256A converter exited with " + exit);
            List<List<String>> sequences = parseSequences(converted);
            if (sequences.size() != words.size())
                throw new IOException("Expected " + words.size() + " sequences, got " + sequences.size());
            writeDictionary(words, sequences, new File(args[2]));
            System.out.println("Wrote " + words.size() + " CTS256A pronunciations to " + args[2]);
        } finally {
            Files.deleteIfExists(input);
            Files.deleteIfExists(converted);
        }
    }

    private static List<String> readWords(File dictionary, int limit) throws IOException {
        Set<String> words = new LinkedHashSet<String>();
        try (BufferedReader reader = new BufferedReader(new FileReader(dictionary))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int space = line.indexOf(' ');
                if (space <= 0) continue;
                String word = line.substring(0, space).replaceFirst("\\([0-9]+\\)$", "");
                if (word.matches("[a-z']+") && word.length() <= 40) {
                    words.add(word);
                    if (words.size() >= limit) break;
                }
            }
        }
        return new ArrayList<String>(words);
    }

    private static List<List<String>> parseSequences(Path converted) throws IOException {
        List<List<String>> result = new ArrayList<List<String>>();
        List<String> current = new ArrayList<String>();
        try (BufferedReader reader = Files.newBufferedReader(converted, StandardCharsets.US_ASCII)) {
            StringBuilder token = new StringBuilder();
            int value;
            while ((value = reader.read()) >= 0) {
                char c = (char) value;
                if (!Character.isWhitespace(c)) {
                    token.append(c);
                    continue;
                }
                if (token.length() != 0) {
                    acceptToken(token.toString(), current, result);
                    token.setLength(0);
                }
            }
            if (token.length() != 0) acceptToken(token.toString(), current, result);
        }
        if (!current.isEmpty()) throw new IOException("Unterminated final CTS256A sequence");
        return result;
    }

    private static void acceptToken(String token, List<String> current,
            List<List<String>> result) {
        int size = current.size();
        if ("PA3".equals(token) && size >= 2
                && "PA5".equals(current.get(size - 1))
                && "PA5".equals(current.get(size - 2))) {
            current.remove(size - 1);
            current.remove(size - 2);
            while (!current.isEmpty() && "PA2".equals(current.get(0))) current.remove(0);
            result.add(new ArrayList<String>(current));
            current.clear();
        } else {
            current.add(token);
        }
    }

    private static void writeDictionary(List<String> words, List<List<String>> sequences,
            File output) throws IOException {
        Map<String, Integer> codes = new HashMap<String, Integer>();
        for (int i = 0; i < NAMES.length; i++) codes.put(NAMES[i], Integer.valueOf(i));
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(output))) {
            writer.write("# Generated by the original CTS256A-AL2 text rules; one word per line.\n");
            for (int i = 0; i < words.size(); i++) {
                writer.write(words.get(i));
                for (String name : sequences.get(i)) {
                    Integer code = codes.get(name);
                    if (code == null) throw new IOException("Unknown allophone: " + name);
                    writer.write(String.format(Locale.ROOT, " %02X", code.intValue()));
                }
                writer.newLine();
            }
        }
    }
}
