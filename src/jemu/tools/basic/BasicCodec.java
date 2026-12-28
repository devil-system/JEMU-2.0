/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Native Java BASIC tokenizer and bounded detokenizer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.basic;

import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.regex.*;

/** Native Java BASIC tokenizer and bounded detokenizer. No host script engine. */
public final class BasicCodec {
    private final boolean cpc;
    private final String[] tokens;
    private final List<String> words = new ArrayList<String>();
    private final Map<String, Integer> codes = new HashMap<String, Integer>();
    private static final Pattern LINE = Pattern.compile("^\\s*(\\d+)\\s?(.*)$");
    private static final Pattern NUMBER =
            Pattern.compile(
                    "(?:&[Xx][01]+|&[Hh]?[0-9A-Fa-f]+|(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[Ee][+-]?[0-9]+)?)");

    public BasicCodec(boolean cpc) {
        this.cpc = cpc;
        tokens = cpc ? BasicTokens.CPC : BasicTokens.C64;
        for (int i = 0; i < tokens.length; i++)
            if (tokens[i] != null) codes.put(tokens[i], 128 + i);
        if (cpc)
            for (int i = 0; i < BasicTokens.FUNCTIONS.length; i++)
                if (BasicTokens.FUNCTIONS[i] != null) codes.put(BasicTokens.FUNCTIONS[i], 256 + i);
        words.addAll(codes.keySet());
        Collections.sort(words, (a, b) -> Integer.compare(b.length(), a.length()));
    }

    public Set<String> keywords() {
        return Collections.unmodifiableSet(codes.keySet());
    }

    static int word(byte[] b, int p) {
        if (p < 0 || p + 1 >= b.length) throw new IllegalArgumentException("Truncated BASIC data");
        return (b[p] & 255) | ((b[p + 1] & 255) << 8);
    }

    static void word(ByteArrayOutputStream out, int v) {
        out.write(v);
        out.write(v >> 8);
    }

    public byte[] encode(String text, int start) {
        TreeMap<Integer, String> lines = new TreeMap<Integer, String>();
        int physical = 0;
        for (String line : text.replace("\r", "").split("\n", -1)) {
            physical++;
            if (line.trim().isEmpty()) continue;
            Matcher m = LINE.matcher(line);
            if (!m.matches())
                throw new IllegalArgumentException(
                        "Missing BASIC line number at editor line " + physical);
            int n;
            try {
                n = Integer.parseInt(m.group(1));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(
                        "Invalid line number at editor line " + physical);
            }
            if (n > (cpc ? 65535 : 63999) || n < (cpc ? 1 : 0))
                throw new IllegalArgumentException("Invalid BASIC line number: " + n);
            if (lines.containsKey(n))
                throw new IllegalArgumentException("Duplicate BASIC line: " + n);
            if (!m.group(2).trim().isEmpty()) lines.put(n, m.group(2));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Map.Entry<Integer, String> line : lines.entrySet()) {
            byte[] body = encodeLine(line.getValue());
            int size = body.length + 5;
            if (size > 65535)
                throw new IllegalArgumentException("BASIC line too long: " + line.getKey());
            word(out, cpc ? size : start + out.size() + size);
            word(out, line.getKey());
            out.write(body, 0, body.length);
            out.write(0);
        }
        word(out, 0);
        return out.toByteArray();
    }

    private byte[] encodeLine(String s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        String upper = s.toUpperCase(Locale.ROOT);
        boolean quoted = false,
                rem = false,
                data = false,
                lineRef = false,
                on = false,
                multi = false;
        for (int i = 0; i < s.length(); ) {
            char ch = s.charAt(i);
            if (ch == '"') {
                quoted = !quoted;
                out.write(ch);
                i++;
                continue;
            }
            if (rem || quoted || (data && ch != ':')) {
                i = literal(s, i, out);
                continue;
            }
            if (ch == ':') {
                out.write(cpc ? 1 : ':');
                data = false;
                lineRef = false;
                multi = false;
                on = false;
                i++;
                continue;
            }
            if (ch == ' ' || ch == '\t') {
                out.write(' ');
                i++;
                continue;
            }
            if (ch == ',') {
                out.write(ch);
                i++;
                continue;
            }
            if (ch == '?') {
                out.write(cpc ? 0xBF : 0x99);
                i++;
                lineRef = false;
                continue;
            }
            if (cpc && ch == '|') {
                out.write('|');
                out.write(0);
                i++;
                while (i < s.length() && s.charAt(i) == ' ') i++;
                int j = i;
                while (j < s.length()
                        && (Character.isLetterOrDigit(s.charAt(j))
                                || s.charAt(j) == '_'
                                || s.charAt(j) == '.')) j++;
                if (j == i) throw new IllegalArgumentException("Missing RSX name");
                name(out, upper.substring(i, j));
                i = j;
                lineRef = false;
                continue;
            }
            if (cpc
                    && (Character.isDigit(ch)
                            || ch == '&'
                            || ch == '.'
                                    && i + 1 < s.length()
                                    && Character.isDigit(s.charAt(i + 1)))) {
                Matcher m = NUMBER.matcher(s);
                m.region(i, s.length());
                if (!m.lookingAt())
                    throw new IllegalArgumentException("Invalid number: " + s.substring(i));
                number(out, m.group(), lineRef);
                i = m.end();
                if (!multi) lineRef = false;
                continue;
            }
            String match = null;
            for (String w : words)
                if (upper.startsWith(w, i)) {
                    int end = i + w.length();
                    char last = w.charAt(w.length() - 1);
                    if (cpc
                            && Character.isLetter(last)
                            && !w.equals("FN")
                            && end < s.length()
                            && identifier(s.charAt(end))) continue;
                    match = w;
                    break;
                }
            if (match != null) {
                if (cpc && match.equals("ELSE")) out.write(1);
                int code = codes.get(match);
                if (code >= 256) {
                    out.write(255);
                    out.write(code - 256);
                } else out.write(code);
                i += match.length();
                rem = match.equals("REM") || match.equals("'");
                data = match.equals("DATA");
                multi = on && (match.equals("GOTO") || match.equals("GOSUB"));
                lineRef =
                        Arrays.asList(
                                        "GOTO", "GOSUB", "THEN", "ELSE", "RESTORE", "RESUME", "RUN",
                                        "LIST", "DELETE", "EDIT", "RENUM")
                                .contains(match);
                if (match.equals("ON")) on = true;
                continue;
            }
            if (cpc && Character.isLetter(ch)) {
                int j = i + 1;
                while (j < s.length()
                        && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_')) j++;
                int type = 13;
                if (j < s.length()) {
                    char suffix = s.charAt(j);
                    if (suffix == '$' || suffix == '%' || suffix == '!') {
                        type = suffix == '$' ? 3 : suffix == '%' ? 2 : 4;
                    }
                }
                out.write(type);
                word(out, 0);
                name(out, upper.substring(i, j));
                i = j + (type == 13 ? 0 : 1);
                lineRef = false;
                continue;
            }
            if (!cpc && ch == '\u03c0') {
                out.write(255);
                i++;
                continue;
            }
            if (ch < 32 || ch > 126)
                throw new IllegalArgumentException("Use {#XX} for non-ASCII machine characters");
            out.write(!cpc ? Character.toUpperCase(ch) : ch);
            i++;
            if (ch != '-') lineRef = false;
        }
        return out.toByteArray();
    }

    private int literal(String s, int i, ByteArrayOutputStream out) {
        char ch = s.charAt(i);
        if (!cpc && ch == '{') {
            int end = s.indexOf('}', i + 1);
            if (end < 0) throw new IllegalArgumentException("Unclosed PETSCII escape");
            int value = Petscii.escape(s.substring(i + 1, end));
            if (value < 0)
                throw new IllegalArgumentException(
                        "Unknown PETSCII code: " + s.substring(i, end + 1));
            if (value == 0)
                throw new IllegalArgumentException("PETSCII zero terminates a BASIC line");
            out.write(value);
            return end + 1;
        }
        if (!cpc) {
            int v = Petscii.unicode(ch);
            if (v < 0)
                throw new IllegalArgumentException(
                        "Unsupported PETSCII character; use the PETSCII picker or {#XX}");
            if (v == 0) throw new IllegalArgumentException("PETSCII zero terminates a BASIC line");
            out.write(v);
            return i + 1;
        }
        if (ch == '{' && i + 4 < s.length() && s.charAt(i + 1) == '#' && s.charAt(i + 4) == '}') {
            try {
                out.write(Integer.parseInt(s.substring(i + 2, i + 4), 16));
                return i + 5;
            } catch (NumberFormatException ignored) {
            }
        }
        if (ch < 32 || ch > 126)
            throw new IllegalArgumentException("Use {#XX} for non-ASCII machine characters");
        out.write(cpc ? ch : Character.toUpperCase(ch));
        return i + 1;
    }

    private static boolean identifier(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '%' || c == '!';
    }

    private static void name(ByteArrayOutputStream out, String n) {
        for (int i = 0; i < n.length(); i++)
            out.write(n.charAt(i) | (i == n.length() - 1 ? 128 : 0));
    }

    private static void number(ByteArrayOutputStream out, String s, boolean ref) {
        if (s.startsWith("&")) {
            boolean bin = s.length() > 1 && Character.toUpperCase(s.charAt(1)) == 'X';
            String v =
                    s.substring(
                            bin || s.length() > 1 && Character.toUpperCase(s.charAt(1)) == 'H'
                                    ? 2
                                    : 1);
            long n = Long.parseLong(v, bin ? 2 : 16);
            if (n > 65535) throw new IllegalArgumentException("Constant exceeds 16 bits");
            out.write(bin ? 27 : 28);
            word(out, (int) n);
            return;
        }
        double d = Double.parseDouble(s);
        if (!Double.isFinite(d)) throw new IllegalArgumentException("Number out of range");
        if (d == Math.floor(d) && d >= 0 && d <= 65535) {
            int n = (int) d;
            if (ref) {
                out.write(30);
                word(out, n);
            } else if (n < 10) out.write(14 + n);
            else if (n <= 255) {
                out.write(25);
                out.write(n);
            } else {
                out.write(26);
                word(out, n);
            }
            return;
        }
        out.write(31);
        if (d == 0) {
            for (int k = 0; k < 5; k++) out.write(0);
            return;
        }
        int exponent = Math.getExponent(d);
        int e = exponent + 129;
        if (e <= 0 || e > 255) throw new IllegalArgumentException("CPC real constant out of range");
        long mantissa = Math.round((Math.scalb(d, -exponent) - 1.0) * 2147483648.0);
        if (mantissa == 0x80000000L) {
            mantissa = 0;
            e++;
            if (e > 255) throw new IllegalArgumentException("CPC real constant out of range");
        }
        for (int k = 0; k < 4; k++) out.write((int) (mantissa >> (8 * k)));
        out.write(e);
    }

    public String decode(byte[] b, int start) {
        StringBuilder text = new StringBuilder();
        int p = 0, previous = -1;
        while (true) {
            int link = word(b, p);
            if (link == 0) return text.toString();
            int end = cpc ? p + link : link - start;
            if (end <= p + 4 || end > b.length || b[end - 1] != 0)
                throw new IllegalArgumentException(
                        "Invalid BASIC line link at $" + Integer.toHexString(start + p));
            int n = word(b, p + 2);
            if (n <= previous) throw new IllegalArgumentException("BASIC lines are not ordered");
            previous = n;
            text.append(n).append(' ');
            decodeLine(b, p + 4, end - 1, text, start);
            text.append('\n');
            p = end;
        }
    }

    private void decodeLine(byte[] b, int p, int end, StringBuilder out, int start) {
        boolean quoted = false, raw = false, data = false;
        while (p < end) {
            int v = b[p++] & 255;
            if (v == '"') {
                quoted = !quoted;
                out.append('"');
                continue;
            }
            if (raw || quoted || (data && v != (cpc ? 1 : ':'))) {
                character(out, v);
                continue;
            }
            if (v == (cpc ? 1 : ':')) {
                if (!(cpc && p < end && (b[p] & 255) == 0x97)) out.append(':');
                data = false;
                continue;
            }
            if (cpc && v == '|') {
                if (p >= end) throw new IllegalArgumentException("Truncated RSX");
                p++;
                out.append('|');
                p = decodeName(b, p, end, out);
                continue;
            }
            if (cpc && v >= 2 && v <= 13) {
                if (p + 2 > end) throw new IllegalArgumentException("Truncated variable");
                p += 2;
                p = decodeName(b, p, end, out);
                if (v == 2) out.append('%');
                if (v == 3) out.append('$');
                if (v == 4) out.append('!');
                continue;
            }
            if (cpc && v >= 14 && v <= 31) {
                int count = v <= 24 ? 0 : v == 25 ? 1 : v == 31 ? 5 : 2;
                if (p + count > end) throw new IllegalArgumentException("Truncated number");
                if (v <= 24) out.append(v - 14);
                else if (v == 25) out.append(b[p] & 255);
                else if (v == 31) out.append(real(b, p, false));
                else {
                    int n = word(b, p);
                    if (v == 27) out.append("&X").append(Integer.toBinaryString(n));
                    else if (v == 28)
                        out.append('&').append(Integer.toHexString(n).toUpperCase(Locale.ROOT));
                    else if (v == 29) {
                        int offset = n - start + 3;
                        out.append(word(b, offset));
                    } else out.append(n);
                }
                p += count;
                continue;
            }
            if (cpc && v == 255) {
                if (p >= end) throw new IllegalArgumentException("Truncated function");
                int f = b[p++] & 255;
                if (f >= BasicTokens.FUNCTIONS.length || BasicTokens.FUNCTIONS[f] == null)
                    throw new IllegalArgumentException("Unknown CPC function");
                out.append(BasicTokens.FUNCTIONS[f]);
                continue;
            }
            if (!cpc && v == 255) {
                out.append('\u03c0');
                continue;
            }
            if (v >= 128 && v - 128 < tokens.length && tokens[v - 128] != null) {
                String t = tokens[v - 128];
                out.append(t);
                raw = t.equals("REM") || t.equals("'");
                data = t.equals("DATA");
            } else character(out, v);
        }
    }

    private static int decodeName(byte[] b, int p, int end, StringBuilder out) {
        while (p < end) {
            int v = b[p++] & 255;
            out.append((char) (v & 127));
            if (v >= 128) return p;
        }
        throw new IllegalArgumentException("Unterminated name");
    }

    private void character(StringBuilder out, int v) {
        if (v >= 32 && v <= 126 && v != '{' && (cpc || v < 'a' || v > 'z')) out.append((char) v);
        else if (!cpc) out.append(Petscii.source(v));
        else out.append(String.format(Locale.ROOT, "{#%02X}", v));
    }

    static double real(byte[] b, int p, boolean commodore) {
        int e = b[p + (commodore ? 0 : 4)] & 255;
        if (e == 0) return 0;
        long m;
        boolean negative;
        if (commodore) {
            negative = (b[p + 1] & 128) != 0;
            m =
                    ((long) (b[p + 1] & 127) << 24)
                            | ((long) (b[p + 2] & 255) << 16)
                            | ((b[p + 3] & 255) << 8)
                            | (b[p + 4] & 255);
        } else {
            negative = (b[p + 3] & 128) != 0;
            m =
                    ((long) (b[p + 3] & 127) << 24)
                            | ((long) (b[p + 2] & 255) << 16)
                            | ((b[p + 1] & 255) << 8)
                            | (b[p] & 255);
        }
        return (negative ? -1 : 1) * Math.scalb(1.0 + m / 2147483648.0, e - 129);
    }
}
