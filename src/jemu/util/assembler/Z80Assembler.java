/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Assembles Z80 source into machine code with labels and directives.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.assembler;

import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.function.*;
/**
 * Java 8 Z80 assembler: documented instruction set and compact source directives. RASM-style source
 * processor; image builders and crunchers are not included.
 */
public final class Z80Assembler {
    static final class Line {
        Path file;
        int number;
        String text;

        Line(Path f, int n, String t) {
            file = f;
            number = n;
            text = t;
        }
    }

    final List<Line> lines = new ArrayList<Line>();
    final Map<String, Integer> symbols = new LinkedHashMap<String, Integer>();
    ByteArrayOutputStream output;
    int pc, pass, origin = -1;
    String scope = "";
    Line current;
    final int[] charset = new int[256];
    final TreeMap<Integer, Integer> image = new TreeMap<Integer, Integer>(),
            logicalImage = new TreeMap<Integer, Integer>();
    int physical;
    boolean relocated;
    int entry = -1;
    String module = "";
    final SourceProcessor processor = new SourceProcessor(this);

    public static final class Segment {
        public final int origin;
        public final byte[] bytes;

        Segment(int origin, byte[] bytes) {
            this.origin = origin;
            this.bytes = bytes;
        }
    }

    public static final class Result {
        public final byte[] bytes;
        public final int origin, entry;
        public final Map<String, Integer> symbols;
        public final List<Segment> segments;

        Result(Z80Assembler a) {
            bytes = a.output.toByteArray();
            origin =
                    !a.relocated && !a.image.isEmpty()
                            ? a.image.firstKey()
                            : (a.origin < 0 ? 0 : a.origin);
            entry = a.entry < 0 ? origin : a.entry;
            symbols = Collections.unmodifiableMap(new LinkedHashMap<String, Integer>(a.symbols));
            List<Segment> regions = new ArrayList<Segment>();
            ByteArrayOutputStream region = new ByteArrayOutputStream();
            int start = -1, previous = -2;
            for (Map.Entry<Integer, Integer> item : a.logicalImage.entrySet()) {
                if (item.getKey() != previous + 1) {
                    if (start >= 0) regions.add(new Segment(start, region.toByteArray()));
                    start = item.getKey();
                    region.reset();
                }
                region.write(item.getValue());
                previous = item.getKey();
            }
            if (start >= 0) regions.add(new Segment(start, region.toByteArray()));
            if (!a.relocated && !a.image.isEmpty()) {
                regions.clear();
                regions.add(new Segment(origin, bytes));
            }
            segments = Collections.unmodifiableList(regions);
        }
    }

    public static Result assembleText(Path source, String text) throws IOException {
        Z80Assembler a = new Z80Assembler();
        a.loadText(
                source.toAbsolutePath().normalize(),
                Arrays.asList(text.split("\\r?\\n", -1)),
                new HashSet<Path>());
        a.run();
        return new Result(a);
    }

    void run() throws IOException {
        for (pass = 0; pass < 2; pass++) {
            pc = 0;
            origin = -1;
            entry = -1;
            scope = "";
            module = "";
            physical = 0;
            relocated = false;
            image.clear();
            logicalImage.clear();
            output = new ByteArrayOutputStream();
            for (int c = 0; c < 256; c++) charset[c] = c;
            processor.reset();
            processor.process(lines, 0);
            if (!relocated) {
                output.reset();
                if (!image.isEmpty())
                    for (int address = image.firstKey(); address <= image.lastKey(); address++)
                        output.write(image.containsKey(address) ? image.get(address) : 0);
            }
        }
    }

    void execute(Line l) throws IOException {
        current = l;
        try {
            line(l.text);
        } catch (Exception e) {
            throw new IOException(
                    l.file.getFileName()
                            + ":"
                            + l.number
                            + ": "
                            + e.getMessage()
                            + " ["
                            + l.text
                            + "]",
                    e);
        }
    }

    public static void assemble(Path dir, String source, String out, Consumer<String> log)
            throws IOException {
        Z80Assembler a = new Z80Assembler();
        a.load(dir.resolve(source), new HashSet<Path>());
        a.run();
        Files.write(dir.resolve(out), a.output.toByteArray());
        List<String> listing = new ArrayList<String>();
        for (Map.Entry<String, Integer> e : a.symbols.entrySet())
            listing.add(
                    e.getKey().toUpperCase(Locale.ROOT)
                            + " #"
                            + String.format(Locale.ROOT, "%04X", e.getValue() & 65535));
        Files.write(dir.resolve(out + ".sym"), listing, java.nio.charset.StandardCharsets.UTF_8);
        log.accept(
                "Java Z80 assembler: "
                        + source
                        + " -> "
                        + out
                        + " ("
                        + a.output.size()
                        + " bytes)");
    }

    void load(Path file, Set<Path> stack) throws IOException {
        file = file.toAbsolutePath().normalize();
        loadText(file, Files.readAllLines(file, java.nio.charset.StandardCharsets.UTF_8), stack);
    }

    void loadText(Path file, List<String> text, Set<Path> stack) throws IOException {
        lines.addAll(SourceProcessor.read(file, text));
    }

    static String strip(String s) {
        int at = outside(s, ';');
        return at < 0 ? s : s.substring(0, at);
    }

    static int outside(String s, char target) {
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
            } else if ((c == '\'' || c == '"')
                    && (i == 0 || !Character.isLetterOrDigit(s.charAt(i - 1)))) quote = c;
            else if (c == target) return i;
        }
        return -1;
    }

    static String unquote(String s) {
        if (s.length() < 2
                || s.charAt(0) != s.charAt(s.length() - 1)
                || (s.charAt(0) != '\'' && s.charAt(0) != '"'))
            throw new IllegalArgumentException("Expected quoted filename");
        return s.substring(1, s.length() - 1);
    }

    static List<String> args(String s) {
        List<String> a = new ArrayList<String>();
        char quote = 0;
        int depth = 0, start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
            } else if ((c == '\'' || c == '"')
                    && (i == 0 || !Character.isLetterOrDigit(s.charAt(i - 1)))) quote = c;
            else if (c == '(') depth++;
            else if (c == ')') depth--;
            else if (c == ',' && depth == 0) {
                a.add(s.substring(start, i).trim());
                start = i + 1;
            }
        }
        if (!s.isEmpty()) a.add(s.substring(start).trim());
        return a;
    }

    String qualify(String name) {
        name = name.toLowerCase(Locale.ROOT);
        return name.startsWith(".") ? scope + name : module + name;
    }

    Integer lookup(String name) {
        Integer value = symbols.get(qualify(name));
        return value == null ? symbols.get(name.toLowerCase(Locale.ROOT)) : value;
    }

    void label(String name) {
        if (!name.matches("[a-zA-Z_.@][a-zA-Z0-9_.@]*"))
            throw new IllegalArgumentException("Invalid label: " + name);
        String key = qualify(name);
        if (!name.startsWith(".")) scope = key;
        if (pass == 0) {
            if (symbols.put(key, pc) != null)
                throw new IllegalArgumentException("Duplicate label " + key);
        } else if (symbols.get(key) != pc)
            throw new IllegalArgumentException("Label layout changed: " + key);
    }

    void line(String s) throws IOException {
        int colon = outside(s, ':');
        if (colon >= 0) {
            label(s.substring(0, colon).trim());
            s = s.substring(colon + 1).trim();
            if (s.isEmpty()) return;
        }
        String[] parts = s.split("\\s+", 2);
        String op = parts[0].toLowerCase(Locale.ROOT), rest = parts.length > 1 ? parts[1] : "";
        if (rest.toLowerCase(Locale.ROOT).startsWith("equ ")) {
            symbols.put(qualify(op), eval(rest.substring(4)));
            return;
        }
        if (rest.startsWith("=")) {
            symbols.put(qualify(op), eval(rest.substring(1)));
            return;
        }
        List<String> raw = args(rest);
        String[] a = new String[raw.size()];
        for (int i = 0; i < a.length; i++) a[i] = operand(raw.get(i));
        op = alias(op);
        validateCount(op, a.length);
        switch (op) {
            case "org":
                int logicalPC = pc;
                pc = physical;
                int address = eval(raw.get(0));
                int outputAddress = raw.size() > 1 ? eval(raw.get(1)) : address;
                pc = logicalPC;
                physical = outputAddress;
                relocated |= physical != address;
                if (physical < 0 || physical > 65535)
                    throw new IllegalArgumentException("ORG output address out of range");
                if (address < 0 || address > 65535)
                    throw new IllegalArgumentException("ORG out of range");
                if (origin < 0) origin = address;
                pc = address;
                return;
            case "charset":
                if (raw.isEmpty()) {
                    for (int c = 0; c < 256; c++) charset[c] = c;
                    return;
                }
                String chars = raw.get(0);
                if (chars.startsWith("\"") || chars.startsWith("'")) {
                    String sourceChars = unquote(chars);
                    if (raw.size() != 2)
                        throw new IllegalArgumentException("CHARSET expects two arguments");
                    String destination = raw.get(1);
                    if (destination.startsWith("\"") || destination.startsWith("'")) {
                        String targetChars = unquote(destination);
                        if (targetChars.length() != sourceChars.length())
                            throw new IllegalArgumentException("CHARSET string lengths differ");
                        for (int c = 0; c < sourceChars.length(); c++)
                            charset[sourceChars.charAt(c) & 255] = targetChars.charAt(c) & 255;
                    } else {
                        int startChar = eval(destination);
                        for (int c = 0; c < sourceChars.length(); c++)
                            charset[sourceChars.charAt(c) & 255] = (startChar + c) & 255;
                    }
                    return;
                }
                int firstChar = eval(chars),
                        lastChar = raw.size() > 2 ? eval(raw.get(1)) : firstChar,
                        newChar = eval(raw.get(raw.size() - 1));
                if (firstChar < 0
                        || lastChar > 255
                        || lastChar < firstChar
                        || raw.size() < 2
                        || raw.size() > 3)
                    throw new IllegalArgumentException("Invalid CHARSET range");
                for (int c = firstChar; c <= lastChar; c++)
                    charset[c] = (newChar + c - firstChar) & 255;
                return;
            case "confine":
                int length = eval(rest);
                if (length < 0 || length > 256)
                    throw new IllegalArgumentException("CONFINE requires 0..256 bytes");
                if ((pc & 255) + length > 256) {
                    int skip = 256 - (pc & 255);
                    pc += skip;
                    physical += skip;
                }
                return;
            case "run":
                entry = eval(rest);
                if (entry < 0 || entry > 65535)
                    throw new IllegalArgumentException("RUN address out of range");
                return;
            case "align":
                int boundary = eval(raw.get(0));
                if (boundary <= 0) throw new IllegalArgumentException("ALIGN must be positive");
                if (raw.size() > 1) {
                    while (pc % boundary != 0) byteValue(eval(raw.get(1)));
                } else {
                    int skip = (boundary - pc % boundary) % boundary;
                    pc += skip;
                    physical += skip;
                }
                return;
            case "limit":
                if (pc > eval(rest)) throw new IllegalArgumentException("Address exceeds LIMIT");
                return;
            case "fail":
                throw new IllegalArgumentException("FAIL " + rest);
            case "print":
            case "list":
            case "nolist":
                return;
            case "assert":
                if (pass == 1 && eval(raw.get(0)) == 0)
                    throw new IllegalArgumentException("Assertion failed");
                return;
            case "incbin":
                byte[] binary =
                        Files.readAllBytes(current.file.getParent().resolve(unquote(raw.get(0))));
                int from = raw.size() > 1 ? eval(raw.get(1)) : 0;
                int count = raw.size() > 2 ? eval(raw.get(2)) : binary.length - from;
                if (from < 0 || count < 0 || from + count > binary.length)
                    throw new IllegalArgumentException("INCBIN range outside file");
                for (int i = from; i < from + count; i++) emit(binary[i] & 255);
                return;
            case "db":
            case "dw":
            case "defi":
                for (String v : raw) {
                    if (op.equals("db") && v.matches("(?s)(\"[^\"]*\"|'[^']*')")) {
                        String value = unquote(v);
                        for (char c : value.toCharArray()) {
                            if (c > 255) throw new IllegalArgumentException("Non-byte character");
                            emit(charset[c]);
                        }
                    } else if (op.equals("dw")) word(eval(v));
                    else if (op.equals("defi")) {
                        int v24 = eval(v);
                        emit(v24, v24 >>> 8, v24 >>> 16, v24 >>> 24);
                    } else byteValue(eval(v));
                }
                return;
            case "defs":
            case "ds":
                int n = eval(a[0]);
                if (n < 0 || n > 65536) throw new IllegalArgumentException("Invalid reserve size");
                for (int i = 0; i < n; i++) byteValue(a.length > 1 ? eval(a[1]) : 0);
                return;
            case "ld":
                ld(a[0], a[1]);
                return;
            case "halt":
                emit(0x76);
                return;
            case "exx":
                emit(0xd9);
                return;
            case "daa":
                emit(0x27);
                return;
            case "scf":
                emit(0x37);
                return;
            case "ccf":
                emit(0x3f);
                return;
            case "rla":
                emit(0x17);
                return;
            case "neg":
                emit(0xed, 0x44);
                return;
            case "retn":
                emit(0xed, 0x45);
                return;
            case "reti":
                emit(0xed, 0x4d);
                return;
            case "rld":
                emit(0xed, 0x6f);
                return;
            case "rrd":
                emit(0xed, 0x67);
                return;
            case "im":
                int mode = eval(a[0]);
                if (mode < 0 || mode > 2)
                    throw new IllegalArgumentException("IM must be 0, 1 or 2");
                emit(0xed, mode == 0 ? 0x46 : mode == 1 ? 0x56 : 0x5e);
                return;
            case "rst":
                int vector = eval(a[0]);
                if (vector < 0 || vector > 56 || vector % 8 != 0)
                    throw new IllegalArgumentException("RST requires 0,8,..56");
                emit(0xc7 + vector);
                return;
            case "ldi":
            case "ldd":
            case "lddr":
            case "cpi":
            case "cpir":
            case "cpd":
            case "cpdr":
            case "ini":
            case "inir":
            case "ind":
            case "indr":
            case "outi":
            case "otir":
            case "outd":
            case "otdr":
                String[] blocks = {
                    "ldi", "cpi", "ini", "outi", "ldd", "cpd", "ind", "outd", "ldir", "cpir",
                    "inir", "otir", "lddr", "cpdr", "indr", "otdr"
                };
                int block = Arrays.asList(blocks).indexOf(op);
                emit(0xed, 0xa0 + (block / 4) * 8 + block % 4);
                return;
            case "nop":
                int repeat = a.length == 0 ? 1 : eval(a[0]);
                if (repeat < 0 || repeat > 65536)
                    throw new IllegalArgumentException("Invalid NOP count");
                for (int nops = 0; nops < repeat; nops++) emit(0);
                return;
            case "di":
                emit(0xf3);
                return;
            case "ei":
                emit(0xfb);
                return;
            case "ldir":
                emit(0xed, 0xb0);
                return;
            case "cpl":
                emit(0x2f);
                return;
            case "rra":
                emit(0x1f);
                return;
            case "rrca":
                emit(0x0f);
                return;
            case "rlca":
                emit(0x07);
                return;
            case "ex":
                if (a.length == 2 && a[0].equals("de") && a[1].equals("hl")) {
                    emit(0xeb);
                    return;
                }
                if (a.length == 2 && a[0].equals("af") && a[1].equals("af'")) {
                    emit(8);
                    return;
                }
                if (a.length == 2
                        && a[0].equals("(sp)")
                        && (a[1].equals("hl") || index(a[1]) != 0)) {
                    if (index(a[1]) != 0) emit(index(a[1]));
                    emit(0xe3);
                    return;
                }
                break;
            case "push":
            case "pop":
                int prefix = index(a[0]), rp = pair(a[0]);
                if (prefix != 0) {
                    emit(prefix);
                    rp = 2;
                }
                if (a[0].equals("af")) rp = 3;
                if (rp >= 0 && !a[0].equals("sp")) {
                    emit((op.equals("push") ? 0xc5 : 0xc1) + rp * 16);
                    return;
                }
                break;
            case "inc":
            case "dec":
                if (halfPrefix(a[0]) != 0) {
                    emit(halfPrefix(a[0]), (op.equals("inc") ? 4 : 5) + halfReg(a[0]) * 8);
                    return;
                }
                int r = reg(a[0]), p = pair(a[0]), ix = index(a[0]);
                if (ix != 0) {
                    emit(ix, op.equals("inc") ? 0x23 : 0x2b);
                    return;
                }
                if (indexed(a[0]) != 0) {
                    emit(indexed(a[0]), op.equals("inc") ? 0x34 : 0x35, offset(a[0]));
                    return;
                }
                if (r >= 0) {
                    emit((op.equals("inc") ? 4 : 5) + r * 8);
                    return;
                }
                if (p >= 0) {
                    emit((op.equals("inc") ? 3 : 11) + p * 16);
                    return;
                }
                break;
            case "out":
                if (a[0].equals("(c)") && a[1].equals("0")) {
                    emit(0xed, 0x71);
                    return;
                }
                if (a[1].equals("a") && memory(a[0]) && !a[0].equals("(c)")) {
                    emit(0xd3);
                    byteValue(eval(inner(a[0])));
                    return;
                }
                if (a[0].equals("(c)") && reg(a[1]) >= 0 && reg(a[1]) != 6) {
                    emit(0xed, 0x41 + reg(a[1]) * 8);
                    return;
                }
                break;
            case "in":
                if (a[0].equals("f") && a[1].equals("(c)")) {
                    emit(0xed, 0x70);
                    return;
                }
                if (a[0].equals("a") && memory(a[1]) && !a[1].equals("(c)")) {
                    emit(0xdb);
                    byteValue(eval(inner(a[1])));
                    return;
                }
                if (a[1].equals("(c)") && reg(a[0]) >= 0 && reg(a[0]) != 6) {
                    emit(0xed, 0x40 + reg(a[0]) * 8);
                    return;
                }
                break;
            case "rlc":
            case "rrc":
            case "rl":
            case "rr":
            case "sla":
            case "sra":
            case "sll":
            case "srl":
                int rotate =
                        Arrays.asList("rlc", "rrc", "rl", "rr", "sla", "sra", "sll", "srl")
                                .indexOf(op);
                cb(a[0], rotate * 8, a.length > 1 ? a[1] : null);
                return;
            case "bit":
            case "res":
            case "set":
                int bit = eval(a[0]);
                if (pass == 1 && (bit < 0 || bit > 7))
                    throw new IllegalArgumentException("Bit out of range");
                cb(
                        a[1],
                        (op.equals("bit") ? 0x40 : op.equals("res") ? 0x80 : 0xc0) + bit * 8,
                        a.length > 2 ? a[2] : null);
                return;
            case "jr":
            case "djnz":
                int code = op.equals("djnz") ? 0x10 : 0x18;
                String target = a[a.length - 1];
                if (a.length == 2) {
                    int cc = condition(a[0]);
                    if (cc < 0 || cc > 3) break;
                    code = 0x20 + cc * 8;
                }
                int displacement = eval(target) - (pc + 2);
                if (pass == 1 && (displacement < -128 || displacement > 127))
                    throw new IllegalArgumentException("Relative branch out of range");
                emit(code, displacement);
                return;
            case "jp":
            case "call":
                if (op.equals("jp")
                        && a.length == 1
                        && (a[0].equals("(hl)") || a[0].equals("(ix)") || a[0].equals("(iy)"))) {
                    if (!a[0].equals("(hl)")) emit(index(inner(a[0])));
                    emit(0xe9);
                    return;
                }
                if (a.length == 1) {
                    emit(op.equals("jp") ? 0xc3 : 0xcd);
                    word(eval(a[0]));
                    return;
                }
                int cc = condition(a[0]);
                if (cc >= 0) {
                    emit((op.equals("jp") ? 0xc2 : 0xc4) + cc * 8);
                    word(eval(a[1]));
                    return;
                }
                break;
            case "ret":
                if (a.length == 0) {
                    emit(0xc9);
                    return;
                }
                int rc = condition(a[0]);
                if (rc >= 0) {
                    emit(0xc0 + rc * 8);
                    return;
                }
                break;
            case "add":
            case "adc":
            case "sub":
            case "sbc":
            case "and":
            case "xor":
            case "or":
            case "cp":
                if (a.length == 2 && index(a[0]) != 0 && op.equals("add")) {
                    int pr = pair(a[1]);
                    if (a[1].equals(a[0])) pr = 2;
                    if (pr < 0 || a[1].equals("hl")) break;
                    emit(index(a[0]), 9 + 16 * pr);
                    return;
                }
                if (a.length == 2 && a[0].equals("hl")) {
                    int pr = pair(a[1]);
                    if (pr >= 0) {
                        if (op.equals("add")) emit(9 + 16 * pr);
                        else if (op.equals("sbc") || op.equals("adc"))
                            emit(0xed, (op.equals("sbc") ? 0x42 : 0x4a) + pr * 16);
                        else break;
                        return;
                    }
                }
                if (a.length == 2 && !a[0].equals("a")) break;
                String operand = a[a.length - 1];
                if (halfPrefix(operand) != 0) {
                    int alu =
                            Arrays.asList("add", "adc", "sub", "sbc", "and", "xor", "or", "cp")
                                    .indexOf(op);
                    emit(halfPrefix(operand), 0x80 + 8 * alu + halfReg(operand));
                    return;
                }
                if (pair(operand) >= 0 || index(operand) != 0)
                    throw new IllegalArgumentException("Invalid ALU operand");
                int base =
                        Arrays.asList("add", "adc", "sub", "sbc", "and", "xor", "or", "cp")
                                .indexOf(op);
                int register = reg(operand);
                if (indexed(operand) != 0) {
                    emit(indexed(operand), 0x86 + 8 * base, offset(operand));
                    return;
                }
                if (register >= 0) emit(0x80 + 8 * base + register);
                else {
                    emit(0xc6 + 8 * base);
                    byteValue(eval(operand));
                }
                return;
        }
        throw new IllegalArgumentException("Unsupported instruction or directive: " + s);
    }

    static int reg(String s) {
        return Arrays.asList("b", "c", "d", "e", "h", "l", "(hl)", "a").indexOf(s);
    }

    static int pair(String s) {
        return Arrays.asList("bc", "de", "hl", "sp").indexOf(s);
    }

    static int condition(String s) {
        return Arrays.asList("nz", "z", "nc", "c", "po", "pe", "p", "m").indexOf(s);
    }

    static int index(String s) {
        return s.equals("ix") ? 0xdd : s.equals("iy") ? 0xfd : 0;
    }

    static boolean memory(String s) {
        return s.startsWith("(") && s.endsWith(")");
    }

    String inner(String s) {
        return s.substring(1, s.length() - 1);
    }

    int indexed(String s) {
        if (!memory(s)) return 0;
        String t = inner(s).trim();
        if (t.equals("ix") || t.matches("ix\\s*[+-].*")) return 0xdd;
        if (t.equals("iy") || t.matches("iy\\s*[+-].*")) return 0xfd;
        return 0;
    }

    int offset(String s) {
        String t = inner(s).trim().substring(2).trim();
        int n = t.isEmpty() ? 0 : eval(t);
        if (pass == 1 && (n < -128 || n > 127))
            throw new IllegalArgumentException("Index displacement out of range");
        return n;
    }

    void cb(String operand, int base, String destination) {
        int prefix = indexed(operand), register = reg(operand);
        if (prefix != 0) {
            int dest = destination == null ? 6 : reg(destination);
            if (dest < 0 || dest == 6 && destination != null)
                throw new IllegalArgumentException("Invalid indexed CB destination");
            emit(prefix, 0xcb, offset(operand), base + dest);
            return;
        }
        if (destination != null || register < 0)
            throw new IllegalArgumentException("Invalid bit/rotate operand: " + operand);
        emit(0xcb, base + register);
    }

    void ld(String dst, String src) {
        int hp = halfPrefix(dst) != 0 ? halfPrefix(dst) : halfPrefix(src);
        if (hp != 0) {
            int dr = halfPrefix(dst) != 0 ? halfReg(dst) : reg(dst),
                    sr = halfPrefix(src) != 0 ? halfReg(src) : reg(src);
            if (halfPrefix(dst) != 0 && halfPrefix(src) != 0 && halfPrefix(dst) != halfPrefix(src)
                    || dr == 6
                    || sr == 6
                    || halfPrefix(dst) == 0 && (dr == 4 || dr == 5)
                    || halfPrefix(src) == 0 && (sr == 4 || sr == 5))
                throw new IllegalArgumentException("Invalid mixed index-half LD");
            if (dr < 0) throw new IllegalArgumentException("Invalid index-half destination");
            emit(hp);
            if (sr >= 0) emit(0x40 + dr * 8 + sr);
            else {
                emit(6 + dr * 8);
                byteValue(eval(src));
            }
            return;
        }

        if (dst.equals("sp") && (src.equals("hl") || index(src) != 0)) {
            if (index(src) != 0) emit(index(src));
            emit(0xf9);
            return;
        }
        if (dst.equals("a") && (src.equals("i") || src.equals("r"))) {
            emit(0xed, src.equals("i") ? 0x57 : 0x5f);
            return;
        }
        if (src.equals("a") && (dst.equals("i") || dst.equals("r"))) {
            emit(0xed, dst.equals("i") ? 0x47 : 0x4f);
            return;
        }
        int d = reg(dst),
                s = reg(src),
                dp = pair(dst),
                sp = pair(src),
                di = index(dst),
                si = index(src),
                dm = indexed(dst),
                sm = indexed(src);
        if (dm != 0) {
            emit(dm);
            if (s >= 0 && s != 6) {
                emit(0x70 + s, offset(dst));
            } else {
                emit(0x36, offset(dst));
                byteValue(eval(src));
            }
            return;
        }
        if (sm != 0 && d >= 0 && d != 6) {
            emit(sm, 0x46 + d * 8, offset(src));
            return;
        }
        if (d >= 0 && s >= 0) {
            if (d == 6 && s == 6) throw new IllegalArgumentException("LD (HL),(HL) is HALT");
            emit(0x40 + d * 8 + s);
            return;
        }
        if (dst.equals("a") && (src.equals("(bc)") || src.equals("(de)"))) {
            emit(src.equals("(bc)") ? 0x0a : 0x1a);
            return;
        }
        if (src.equals("a") && (dst.equals("(bc)") || dst.equals("(de)"))) {
            emit(dst.equals("(bc)") ? 0x02 : 0x12);
            return;
        }
        if (memory(src)) {
            int addr = eval(inner(src));
            if (dst.equals("a")) {
                emit(0x3a);
                word(addr);
                return;
            }
            if (dp == 2 || di != 0) {
                if (di != 0) emit(di);
                emit(0x2a);
                word(addr);
                return;
            }
            if (dp >= 0) {
                emit(0xed, 0x4b + 16 * dp);
                word(addr);
                return;
            }
        }
        if (memory(dst) && !dst.equals("(hl)")) {
            int addr = eval(inner(dst));
            if (src.equals("a")) {
                emit(0x32);
                word(addr);
                return;
            }
            if (sp == 2 || si != 0) {
                if (si != 0) emit(si);
                emit(0x22);
                word(addr);
                return;
            }
            if (sp >= 0) {
                emit(0xed, 0x43 + 16 * sp);
                word(addr);
                return;
            }
        }
        if (d >= 0) {
            emit(6 + d * 8);
            byteValue(eval(src));
            return;
        }
        if (dp >= 0 || di != 0) {
            if (di != 0) {
                emit(di);
                dp = 2;
            }
            emit(1 + 16 * dp);
            word(eval(src));
            return;
        }
        throw new IllegalArgumentException("Unsupported LD operands: " + dst + "," + src);
    }

    void emit(int... bytes) {
        for (int b : bytes) {
            if (pc >= 65536 || physical >= 65536)
                throw new IllegalArgumentException("Address overflow");
            image.put(physical++, b & 255);
            logicalImage.put(pc, b & 255);
            output.write(b & 255);
            pc++;
            if (pc > 65536) throw new IllegalArgumentException("Address overflow");
        }
    }

    void byteValue(int n) {
        if (pass == 1 && (n < -128 || n > 255))
            throw new IllegalArgumentException("Byte out of range: " + n);
        emit(n);
    }

    void word(int n) {
        if (pass == 1 && (n < -32768 || n > 65535))
            throw new IllegalArgumentException("Word out of range: " + n);
        emit(n, n >>> 8);
    }

    int eval(String value) {
        java.util.regex.Matcher chars =
                java.util.regex.Pattern.compile("[\"'](.)[\"']").matcher(value);
        StringBuffer mapped = new StringBuffer();
        while (chars.find()) {
            int c = chars.group(1).charAt(0);
            if (c > 255) throw new IllegalArgumentException("Non-byte character");
            chars.appendReplacement(mapped, Integer.toString(charset[c]));
        }
        chars.appendTail(mapped);
        value = mapped.toString();
        return new AssemblerExpression(value, pc, pass == 0, name -> lookup(name)).value();
    }

    static int halfPrefix(String s) {
        return s.equals("ixh") || s.equals("ixl")
                ? 0xdd
                : s.equals("iyh") || s.equals("iyl") ? 0xfd : 0;
    }

    static int halfReg(String s) {
        return s.endsWith("h") ? 4 : 5;
    }

    static String operand(String s) {
        String[] from = {"mod", "and", "or", "xor", "shl", "shr"},
                to = {"%", "&", "|", "^", "<<", ">>"};
        for (int i = 0; i < from.length; i++) s = s.replaceAll("(?i)\\b" + from[i] + "\\b", to[i]);
        return s.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    static String alias(String s) {
        if (Arrays.asList("defb", "defm", "dm").contains(s)) return "db";
        if (s.equals("defw")) return "dw";
        if (s.equals("shl")) return "sla";
        if (s.equals("shr")) return "srl";
        if (s.equals("otd")) return "outd";
        if (s.equals("oti")) return "outi";
        return s;
    }

    static void validateCount(String op, int n) {
        int min = 0, max = 0;
        if (Arrays.asList("ld", "ex", "out", "in").contains(op)) {
            min = max = 2;
        } else if (Arrays.asList(
                        "inc", "dec", "push", "pop", "im", "rst", "djnz", "limit", "run", "confine")
                .contains(op)) {
            min = max = 1;
        } else if (Arrays.asList(
                        "jp", "call", "jr", "add", "adc", "sub", "sbc", "and", "xor", "or", "cp",
                        "rlc", "rrc", "rl", "rr", "sla", "sra", "sll", "srl")
                .contains(op)) {
            min = 1;
            max = 2;
        } else if (Arrays.asList("bit", "res", "set").contains(op)) {
            min = 2;
            max = op.equals("bit") ? 2 : 3;
        } else if (op.equals("charset")) {
            max = 3;
        } else if (op.equals("ret") || op.equals("nop")) {
            max = 1;
        } else if (Arrays.asList("org", "assert", "ds", "defs", "align").contains(op)) {
            min = 1;
            max = 2;
        } else if (op.equals("incbin")) {
            min = 1;
            max = 3;
        } else if (Arrays.asList("db", "dw", "defi", "print", "fail").contains(op)) {
            min = 1;
            max = Integer.MAX_VALUE;
        } else if (!Arrays.asList(
                        "nop", "halt", "exx", "daa", "scf", "ccf", "rla", "neg", "retn", "reti",
                        "rld", "rrd", "ldi", "ldd", "lddr", "cpi", "cpir", "cpd", "cpdr", "ini",
                        "inir", "ind", "indr", "outi", "otir", "outd", "otdr", "di", "ei", "ldir",
                        "cpl", "rra", "rrca", "rlca", "list", "nolist")
                .contains(op)) return;
        if (n < min || n > max) throw new IllegalArgumentException("Wrong operand count for " + op);
    }

    public static void main(String[] args) throws Exception {
        Path source = Paths.get(args[0]).toAbsolutePath();
        assemble(
                source.getParent(),
                source.getFileName().toString(),
                Paths.get(args[1]).toAbsolutePath().toString(),
                System.out::println);
    }
}
