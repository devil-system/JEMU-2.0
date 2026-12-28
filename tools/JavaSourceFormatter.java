/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Formats project Java sources and verifies equivalent executable Java tokens.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

import com.google.googlejavaformat.java.Formatter;
import com.google.googlejavaformat.java.JavaFormatterOptions;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.Base64;
import org.openjdk.tools.javac.parser.Scanner;
import org.openjdk.tools.javac.parser.ScannerFactory;
import org.openjdk.tools.javac.parser.Tokens.Token;
import org.openjdk.tools.javac.parser.Tokens.TokenKind;
import org.openjdk.tools.javac.util.Context;

/** Requires google-java-format 1.7's all-deps JAR on the compile/run classpath. */
public final class JavaSourceFormatter {
    private static boolean modifier(Token token) {
        return java.util.Arrays.asList(
                        "ABSTRACT",
                        "DEFAULT",
                        "FINAL",
                        "NATIVE",
                        "PRIVATE",
                        "PROTECTED",
                        "PUBLIC",
                        "STATIC",
                        "STRICTFP",
                        "SYNCHRONIZED",
                        "TRANSIENT",
                        "VOLATILE")
                .contains(token.kind.name());
    }

    private static java.util.List<Token> scan(String source) {
        java.util.List<Token> result = new java.util.ArrayList<>();
        Scanner scanner = ScannerFactory.instance(new Context()).newScanner(source, true);
        scanner.nextToken();
        while (true) {
            Token token = scanner.token();
            if (token.kind == TokenKind.ERROR) {
                throw new IllegalStateException("Java lexical error at " + token.pos);
            }
            result.add(token);
            if (token.kind == TokenKind.EOF) return result;
            scanner.nextToken();
        }
    }

    private static String preserveEmptyDeclarations(String original, String formatted) {
        // The formatter drops redundant semicolons after type/method bodies.
        // Keep even these original tokens: this is a formatting-only operation.
        java.util.List<Token> before = scan(original);
        java.util.List<Token> after = scan(formatted);
        java.util.List<Integer> insertions = new java.util.ArrayList<>();
        int j = 0;
        for (int i = 0; i < before.size(); i++) {
            Token old = before.get(i);
            Token next = after.get(j);
            if (old.kind == next.kind
                    && original.substring(old.pos, old.endPos)
                            .equals(formatted.substring(next.pos, next.endPos))) {
                j++;
            } else if (modifier(old) && modifier(next)) {
                java.util.List<String> a = new java.util.ArrayList<>();
                java.util.List<String> b = new java.util.ArrayList<>();
                int k = i;
                while (k < before.size() && modifier(before.get(k)))
                    a.add(before.get(k++).kind.name());
                while (j < after.size() && modifier(after.get(j)))
                    b.add(after.get(j++).kind.name());
                java.util.Collections.sort(a);
                java.util.Collections.sort(b);
                if (!a.equals(b)) throw new IllegalStateException("Formatter changed modifiers");
                i = k - 1;
            } else if (old.kind == TokenKind.SEMI
                    && i > 0
                    && j > 0
                    && (before.get(i - 1).kind == TokenKind.RBRACE
                            || before.get(i - 1).kind == TokenKind.SEMI)) {
                insertions.add(after.get(j - 1).endPos);
            } else {
                throw new IllegalStateException(
                        "Formatter changed token at "
                                + old.pos
                                + ": "
                                + old.kind
                                + " -> "
                                + next.kind);
            }
        }
        if (j != after.size()) throw new IllegalStateException("Formatter added Java tokens");
        StringBuilder result = new StringBuilder(formatted);
        for (int i = insertions.size() - 1; i >= 0; i--)
            result.insert((int) insertions.get(i), ';');
        return result.toString();
    }

    private static byte[] tokens(String source) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        java.util.List<Token> values = scan(source);
        for (int i = 0; i < values.size(); i++) {
            Token token = values.get(i);
            if (modifier(token)) {
                java.util.List<String> group = new java.util.ArrayList<>();
                while (i < values.size() && modifier(values.get(i)))
                    group.add(values.get(i++).kind.name());
                java.util.Collections.sort(group);
                for (String value : group) {
                    hash.update(value.getBytes(StandardCharsets.UTF_8));
                    hash.update((byte) 0);
                }
                i--;
                continue;
            }
            hash.update(token.kind.name().getBytes(StandardCharsets.UTF_8));
            hash.update((byte) 0);
            hash.update(source.substring(token.pos, token.endPos).getBytes(StandardCharsets.UTF_8));
            hash.update((byte) 0);
        }
        return hash.digest();
    }

    public static void main(String[] args) throws Exception {
        boolean check = args.length > 1 && args[1].equals("--check");
        Formatter formatter =
                new Formatter(
                        JavaFormatterOptions.builder()
                                .style(JavaFormatterOptions.Style.AOSP)
                                .build());
        int changed = 0;
        int count = 0;
        // The manifest contains absolute file paths and base64-encoded headers.
        for (String line : Files.readAllLines(Paths.get(args[0]), StandardCharsets.UTF_8)) {
            String[] fields = line.split("\t", 2);
            Path file = Paths.get(fields[0]);
            String original = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            String body = original.startsWith("\ufeff") ? original.substring(1) : original;
            // Replace only our own canonical banner. Original notices stay intact.
            if (body.startsWith("/**\n * Title:        JEMU 2.0\n")) {
                body = body.substring(body.indexOf(" */") + 3).trim();
            }
            String header =
                    new String(Base64.getDecoder().decode(fields[1]), StandardCharsets.UTF_8);
            // formatSource deliberately does not reorder/remove imports.
            String formattedBody = formatter.formatSource(body).replace("\r\n", "\n");
            String formatted = header + "\n" + preserveEmptyDeclarations(body, formattedBody);
            if (!java.util.Arrays.equals(tokens(original), tokens(formatted))) {
                throw new IllegalStateException("Java tokens changed: " + file);
            }
            if (!original.equals(formatted)) {
                changed++;
                if (check) System.out.println("Needs formatting: " + file);
                if (!check) Files.write(file, formatted.getBytes(StandardCharsets.UTF_8));
            }
            count++;
            if (count % 50 == 0) System.out.println("Verified " + count + " files");
        }
        System.out.println(
                "Verified "
                        + count
                        + " token-equivalent files; "
                        + changed
                        + (check ? " need formatting" : " updated"));
        if (check && changed != 0) System.exit(1);
    }
}
