/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Assembles 6502/6510 source with expressions, macros and output formats.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.assembler;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/** NMOS MOS 6502/6510 assembler. CPU encoding is independent of the target machine. */
public final class MOS6502Assembler {
    // Each row is the 16 hardware opcodes at $x0..$xF, including NMOS undocumented forms.
    private static final String[] ROWS = {
        "BRK:i ORA:ix KIL:i SLO:ix NOP:z ORA:z ASL:z SLO:z PHP:i ORA:m ASL:a ANC:m NOP:w ORA:w ASL:w SLO:w",
        "BPL:r ORA:iy KIL:i SLO:iy NOP:zx ORA:zx ASL:zx SLO:zx CLC:i ORA:wy NOP:i SLO:wy NOP:wx ORA:wx ASL:wx SLO:wx",
        "JSR:w AND:ix KIL:i RLA:ix BIT:z AND:z ROL:z RLA:z PLP:i AND:m ROL:a ANC:m BIT:w AND:w ROL:w RLA:w",
        "BMI:r AND:iy KIL:i RLA:iy NOP:zx AND:zx ROL:zx RLA:zx SEC:i AND:wy NOP:i RLA:wy NOP:wx AND:wx ROL:wx RLA:wx",
        "RTI:i EOR:ix KIL:i SRE:ix NOP:z EOR:z LSR:z SRE:z PHA:i EOR:m LSR:a ALR:m JMP:w EOR:w LSR:w SRE:w",
        "BVC:r EOR:iy KIL:i SRE:iy NOP:zx EOR:zx LSR:zx SRE:zx CLI:i EOR:wy NOP:i SRE:wy NOP:wx EOR:wx LSR:wx SRE:wx",
        "RTS:i ADC:ix KIL:i RRA:ix NOP:z ADC:z ROR:z RRA:z PLA:i ADC:m ROR:a ARR:m JMP:in ADC:w ROR:w RRA:w",
        "BVS:r ADC:iy KIL:i RRA:iy NOP:zx ADC:zx ROR:zx RRA:zx SEI:i ADC:wy NOP:i RRA:wy NOP:wx ADC:wx ROR:wx RRA:wx",
        "NOP:m STA:ix NOP:m SAX:ix STY:z STA:z STX:z SAX:z DEY:i NOP:m TXA:i XAA:m STY:w STA:w STX:w SAX:w",
        "BCC:r STA:iy KIL:i AHX:iy STY:zx STA:zx STX:zy SAX:zy TYA:i STA:wy TXS:i TAS:wy SHY:wx STA:wx SHX:wy AHX:wy",
        "LDY:m LDA:ix LDX:m LAX:ix LDY:z LDA:z LDX:z LAX:z TAY:i LDA:m TAX:i LAX:m LDY:w LDA:w LDX:w LAX:w",
        "BCS:r LDA:iy KIL:i LAX:iy LDY:zx LDA:zx LDX:zy LAX:zy CLV:i LDA:wy TSX:i LAS:wy LDY:wx LDA:wx LDX:wy LAX:wy",
        "CPY:m CMP:ix NOP:m DCP:ix CPY:z CMP:z DEC:z DCP:z INY:i CMP:m DEX:i AXS:m CPY:w CMP:w DEC:w DCP:w",
        "BNE:r CMP:iy KIL:i DCP:iy NOP:zx CMP:zx DEC:zx DCP:zx CLD:i CMP:wy NOP:i DCP:wy NOP:wx CMP:wx DEC:wx DCP:wx",
        "CPX:m SBC:ix NOP:m ISC:ix CPX:z SBC:z INC:z ISC:z INX:i SBC:m NOP:i SBC:m CPX:w SBC:w INC:w ISC:w",
        "BEQ:r SBC:iy KIL:i ISC:iy NOP:zx SBC:zx INC:zx ISC:zx SED:i SBC:wy NOP:i ISC:wy NOP:wx SBC:wx INC:wx ISC:wx"
    };
    private static final Map<String, Integer> OPCODES = new LinkedHashMap<String, Integer>();

    static {
        for (int row = 0; row < 16; row++) {
            String[] cells = ROWS[row].split(" ");
            for (int col = 0; col < 16; col++)
                if (!OPCODES.containsKey(cells[col])) OPCODES.put(cells[col], row * 16 + col);
        }
        OPCODES.put("NOP:i", 0xea);
        OPCODES.put("SBC:m", 0xe9);
        String[] aliases = {
            "ASO:SLO", "ASR:ALR", "ANE:XAA", "DCM:DCP", "INS:ISC", "ISB:ISC", "JAM:KIL", "HLT:KIL",
            "LAR:LAS", "LSE:SRE", "SHA:AHX", "SHS:TAS", "SXA:SHX", "SYA:SHY", "SBX:AXS"
        };
        for (String pair : aliases) {
            String[] names = pair.split(":");
            for (Map.Entry<String, Integer> e :
                    new ArrayList<Map.Entry<String, Integer>>(OPCODES.entrySet()))
                if (e.getKey().startsWith(names[1] + ":"))
                    OPCODES.put(names[0] + e.getKey().substring(names[1].length()), e.getValue());
        }
        OPCODES.put("ANC2:m", 0x2b);
        OPCODES.put("USB:m", 0xeb);
    }

    private static boolean official(int code) {
        return Arrays.asList(
                        "00 01 05 06 08 09 0A 0D 0E 10 11 15 16 18 19 1D 1E 20 21 24 25 26 28 29 2A 2C 2D 2E 30 31 35 36 38 39 3D 3E 40 41 45 46 48 49 4A 4C 4D 4E 50 51 55 56 58 59 5D 5E 60 61 65 66 68 69 6A 6C 6D 6E 70 71 75 76 78 79 7D 7E 81 84 85 86 88 8A 8C 8D 8E 90 91 94 95 96 98 99 9A 9D A0 A1 A2 A4 A5 A6 A8 A9 AA AC AD AE B0 B1 B4 B5 B6 B8 B9 BA BC BD BE C0 C1 C4 C5 C6 C8 C9 CA CC CD CE D0 D1 D5 D6 D8 D9 DD DE E0 E1 E4 E5 E6 E8 E9 EA EC ED EE F0 F1 F5 F6 F8 F9 FD FE"
                                .split(" "))
                .contains(String.format(Locale.ROOT, "%02X", code));
    }

    public static Set<String> mnemonics() {
        Set<String> s = new TreeSet<String>();
        for (String k : OPCODES.keySet()) s.add(k.split(":")[0]);
        return Collections.unmodifiableSet(s);
    }

    public static final class Segment {
        public final int origin;
        public final byte[] bytes;

        Segment(int o, byte[] b) {
            origin = o;
            bytes = b;
        }
    }

    public static final class Result {
        public final int origin, entry;
        public final byte[] bytes;
        public final List<Segment> segments;
        public final Map<String, Integer> symbols;
        private final String listing;

        Result(MOS6502Assembler a) {
            listing = String.join("\n", a.sourceListing) + "\n";
            origin = a.image.isEmpty() ? 0 : a.image.firstKey();
            entry = a.entry < 0 ? origin : a.entry;
            symbols = Collections.unmodifiableMap(new LinkedHashMap<String, Integer>(a.symbols));
            List<Segment> s = new ArrayList<Segment>();
            ByteArrayOutputStream part = new ByteArrayOutputStream();
            int start = -1, previous = -2;
            for (Map.Entry<Integer, Integer> e : a.image.entrySet()) {
                if (e.getKey() != previous + 1) {
                    if (start >= 0) s.add(new Segment(start, part.toByteArray()));
                    start = e.getKey();
                    part.reset();
                }
                part.write(e.getValue());
                previous = e.getKey();
            }
            if (start >= 0) s.add(new Segment(start, part.toByteArray()));
            segments = Collections.unmodifiableList(s);
            bytes = a.image.isEmpty() ? new byte[0] : new byte[a.image.lastKey() - origin + 1];
            for (Map.Entry<Integer, Integer> e : a.image.entrySet())
                bytes[e.getKey() - origin] = (byte) (int) e.getValue();
        }

        public String symbolText() {
            StringBuilder b = new StringBuilder();
            for (Map.Entry<String, Integer> e : symbols.entrySet())
                b.append(
                        String.format(
                                Locale.ROOT, "al C:%04X .%s%n", e.getValue() & 65535, e.getKey()));
            return b.toString();
        }

        public String listingText() {
            return listing;
        }

        public byte[] prg() {
            byte[] p = new byte[bytes.length + 2];
            p[0] = (byte) origin;
            p[1] = (byte) (origin >> 8);
            System.arraycopy(bytes, 0, p, 2, bytes.length);
            return p;
        }
    }

    private static final class Line {
        final Path file;
        final int number;
        final String text;

        Line(Path f, int n, String t) {
            file = f;
            number = n;
            text = t;
        }
    }

    private static final class Macro {
        final List<String> params;
        final List<Line> body;

        Macro(List<String> p, List<Line> b) {
            params = p;
            body = b;
        }
    }

    private Map<String, Integer> previous = new LinkedHashMap<String, Integer>(), symbols;
    private final TreeMap<Integer, Integer> image = new TreeMap<Integer, Integer>();
    private final Map<String, Macro> macros = new HashMap<String, Macro>();
    private final List<String> sourceListing = new ArrayList<String>();
    private final Set<Path> includes = new HashSet<Path>();
    private int pc, entry, serial, operations, offset, anonPlus, anonMinus;
    private boolean illegal = true;
    private final Deque<Integer> relocations = new ArrayDeque<Integer>();
    private final TreeMap<Integer, Integer> logicalImage = new TreeMap<Integer, Integer>();
    private final Set<String> labels = new HashSet<String>();
    private final List<Path> includePaths = new ArrayList<Path>();
    private String scope = "";
    private boolean strict, unknown;
    private Line current;

    public static Result assembleText(Path file, String text) throws IOException {
        return assembleText(file, text, Collections.<Path>emptyList());
    }

    public static Result assembleText(Path file, String text, List<Path> searchPaths)
            throws IOException {
        MOS6502Assembler a = new MOS6502Assembler();
        for (Path p : searchPaths) a.includePaths.add(p.toAbsolutePath().normalize());
        List<Line> lines = read(file.toAbsolutePath().normalize(), text);
        Map<Integer, Integer> lastImage = null;
        for (int pass = 0; pass < 64; pass++) {
            a.sourceListing.clear();
            a.symbols = new LinkedHashMap<String, Integer>();
            a.image.clear();
            a.macros.clear();
            a.includes.clear();
            a.pc = 0;
            a.offset = 0;
            a.anonPlus = 0;
            a.anonMinus = 0;
            a.illegal = true;
            a.relocations.clear();
            a.logicalImage.clear();
            a.labels.clear();
            a.entry = -1;
            a.scope = "";
            a.serial = 0;
            a.operations = 0;
            a.process(lines, 0);
            if (!a.relocations.isEmpty()) throw new IOException("Missing !realpc");
            boolean stable = a.symbols.equals(a.previous) && a.image.equals(lastImage);
            if (a.strict) return new Result(a);
            a.previous = new LinkedHashMap<String, Integer>(a.symbols);
            lastImage = new TreeMap<Integer, Integer>(a.image);
            if (stable) a.strict = true;
        }
        throw new IOException("Assembly did not converge (cyclic symbols or changing layout)");
    }

    private static List<Line> read(Path f, String text) {
        List<Line> l = new ArrayList<Line>();
        String[] ss = text.split("\\r?\\n", -1);
        for (int i = 0; i < ss.length; i++) l.add(new Line(f, i + 1, ss[i]));
        return l;
    }

    private static String clean(String s) {
        return Z80Assembler.strip(s).trim();
    }

    private static String op(String s) {
        String p = s.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        return (p.startsWith(".") || p.startsWith("!")) ? p.substring(1) : p;
    }

    private static String rest(String s) {
        String[] p = s.split("\\s+", 2);
        return p.length == 1 ? "" : p[1].trim();
    }

    private String key(String s) {
        s = s.toLowerCase(Locale.ROOT);
        return s.startsWith(".") ? scope + s : s;
    }

    private int eval(String s) {
        unknown = false;
        return expression(s);
    }

    private int expression(String s) {
        s = s.trim();
        if (s.matches("[+]+")) return symbolValue("__plus" + (anonPlus + s.length() - 1));
        if (s.matches("[-]+")) return symbolValue("__minus" + (anonMinus - s.length()));
        // 6502 uses $hex and * for the location counter; don't alter quoted characters.
        StringBuilder b = new StringBuilder();
        char quote = 0;
        boolean expect = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                b.append(c);
                if (c == quote) quote = 0;
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                b.append(c);
                expect = false;
            } else if (c == '$') {
                b.append('#');
                expect = false;
            } else if (c == '*' && expect) {
                b.append(pc);
                expect = false;
            } else {
                b.append(c);
                if (!Character.isWhitespace(c)) expect = "(,+-*/%&|^~!<>=".indexOf(c) >= 0;
            }
        }
        return new MOS6502Expression(
                        b.toString(),
                        pc,
                        !strict,
                        name -> {
                            String k = key(name);
                            Integer v = symbols.get(k);
                            if (v == null) v = previous.get(k);
                            if (v == null) unknown = true;
                            return v;
                        })
                .value();
    }

    private int symbolValue(String k) {
        Integer v = symbols.get(k);
        if (v == null) v = previous.get(k);
        if (v == null) {
            unknown = true;
            if (strict) throw new IllegalArgumentException("Unknown anonymous label " + k);
            return 0;
        }
        return v;
    }

    private Path findFile(String name) throws IOException {
        Path p = current.file.getParent().resolve(name).normalize().toAbsolutePath();
        if (Files.isRegularFile(p)) return p;
        for (Path dir : includePaths) {
            Path q = dir.resolve(name).normalize();
            if (Files.isRegularFile(q)) return q;
        }
        throw new IOException("Include file not found: " + name);
    }

    private static boolean isIf(String o) {
        return o.equals("if") || o.equals("ifdef") || o.equals("ifndef");
    }

    private static boolean isDirective(String s) {
        return Arrays.asList(
                        "org entry run cpu byte db text word dw petscii screen pet scr null fill ds res skip align assert incbin binary include source macro endmacro repeat endrepeat if ifdef ifndef else endif for while end equ opcode pseudopc realpc zone zn"
                                .split(" "))
                .contains(s.toLowerCase(Locale.ROOT));
    }

    private static String substitute(String text, Map<String, String> values, String id) {
        StringBuilder b = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < text.length(); ) {
            char c = text.charAt(i);
            if (quote != 0) {
                b.append(c);
                i++;
                if (c == quote) quote = 0;
            } else if (c == '\'' || c == '"') {
                quote = c;
                b.append(c);
                i++;
            } else if (c == ';') {
                b.append(text.substring(i));
                break;
            } else if (Character.isLetter(c) || "_.@".indexOf(c) >= 0) {
                int end = i + 1;
                while (end < text.length()
                        && (Character.isLetterOrDigit(text.charAt(end))
                                || "_.@".indexOf(text.charAt(end)) >= 0)) end++;
                String t = text.substring(i, end),
                        replacement = values.get(t.toLowerCase(Locale.ROOT));
                b.append(
                        replacement != null
                                ? replacement
                                : t.startsWith(".") && !isDirective(t.substring(1))
                                        ? id + t.substring(1)
                                        : t);
                i = end;
            } else {
                b.append(c);
                i++;
            }
        }
        return b.toString();
    }

    private void define(String name, int value) {
        if (!name.matches("[A-Za-z_.@][A-Za-z0-9_.@]*"))
            throw new IllegalArgumentException("Invalid symbol " + name);
        String k = key(name);
        if (!labels.add(k) || symbols.containsKey(k))
            throw new IllegalArgumentException("Duplicate symbol " + name);
        symbols.put(k, value);
    }

    private void emit(int value) {
        if (pc < 0 || pc > 65535) throw new IllegalArgumentException("Address outside 64K");
        int physical = pc + offset;
        if (physical < 0 || physical > 65535)
            throw new IllegalArgumentException("Physical address outside 64K");
        logicalImage.put(pc++, value & 255);
        if (image.put(physical, value & 255) != null)
            throw new IllegalArgumentException("Overlapping output");
    }

    private int checked(int n, int min, int max) {
        if (strict && (n < min || n > max))
            throw new IllegalArgumentException("Value out of range: " + n);
        return n;
    }

    private void data(int value, int count) {
        checked(value, count == 1 ? -128 : -32768, count == 1 ? 255 : 65535);
        emit(value);
        if (count == 2) emit(value >> 8);
    }

    private int blockEnd(List<Line> lines, int begin, String start, String end) {
        int depth = 1;
        for (int n = begin + 1; n < lines.size(); n++) {
            String o = op(clean(lines.get(n).text));
            if (o.equals(start)
                    || (start.equals("if") && isIf(o) && !o.equals(start))
                    || (end.equals("end")
                            && (o.equals("for") || o.equals("while"))
                            && !o.equals(start))) depth++;
            if (o.equals(end) && --depth == 0) return n;
        }
        throw new IllegalArgumentException("Missing " + end);
    }

    private static String compact(String s) {
        StringBuilder b = new StringBuilder();
        char quote = 0;
        for (char c : s.toCharArray()) {
            if (quote != 0) {
                b.append(c);
                if (c == quote) quote = 0;
            } else if (c == '\'' || c == '"') {
                quote = c;
                b.append(c);
            } else if (!Character.isWhitespace(c)) b.append(c);
        }
        return b.toString();
    }

    private void process(List<Line> lines, int depth) throws IOException {
        if (depth > 64) throw new IOException("Macro/include nesting exceeds 64");
        for (int n = 0; n < lines.size(); n++) {
            current = lines.get(n);
            if (++operations > 1000000)
                throw new IOException("Source expansion exceeds one million lines");
            String s = clean(current.text);
            if (s.isEmpty()) continue;
            String command = op(s), r = rest(s);
            try {
                if (command.equals("include") || command.equals("source")) {
                    Path p = findFile(Z80Assembler.unquote(r));
                    if (!includes.add(p))
                        throw new IllegalArgumentException("Recursive include " + p);
                    try {
                        process(
                                read(p, new String(Files.readAllBytes(p), StandardCharsets.UTF_8)),
                                depth + 1);
                    } finally {
                        includes.remove(p);
                    }
                    continue;
                }
                if (command.equals("macro")) {
                    int end = blockEnd(lines, n, "macro", "endmacro");
                    String name = r.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
                    if (macros.put(
                                    name,
                                    new Macro(
                                            Z80Assembler.args(rest(r)),
                                            new ArrayList<Line>(lines.subList(n + 1, end))))
                            != null) throw new IllegalArgumentException("Duplicate macro " + name);
                    n = end;
                    continue;
                }
                if (command.equals("repeat")) {
                    int end = blockEnd(lines, n, "repeat", "endrepeat"), count = eval(r);
                    if (count < 0 || count > 65536)
                        throw new IllegalArgumentException("Invalid repeat count");
                    for (int j = 0; j < count; j++) process(lines.subList(n + 1, end), depth + 1);
                    n = end;
                    continue;
                }
                if (isIf(command)) {
                    int end = blockEnd(lines, n, "if", "endif"), otherwise = end, nest = 0;
                    for (int j = n + 1; j < end; j++) {
                        String o = op(clean(lines.get(j).text));
                        if (isIf(o)) nest++;
                        if (o.equals("endif")) nest--;
                        if (o.equals("else") && nest == 0) {
                            if (otherwise != end)
                                throw new IllegalArgumentException("Multiple ELSE");
                            otherwise = j;
                        }
                    }
                    boolean condition;
                    if (command.equals("if")) condition = eval(r) != 0;
                    else {
                        boolean exists =
                                symbols.containsKey(key(r)) || previous.containsKey(key(r));
                        condition = command.equals("ifdef") ? exists : !exists;
                    }
                    if (condition) process(lines.subList(n + 1, otherwise), depth + 1);
                    else if (otherwise < end) process(lines.subList(otherwise + 1, end), depth + 1);
                    n = end;
                    continue;
                }
                if (command.equals("for") || command.equals("while")) {
                    int end = blockEnd(lines, n, command, "end");
                    if (command.equals("for")) {
                        List<String> a = Z80Assembler.args(r);
                        if (a.size() < 3 || a.size() > 4)
                            throw new IllegalArgumentException(
                                    "FOR requires variable,start,end[,step]");
                        String variable = key(a.get(0));
                        int first = eval(a.get(1)),
                                last = eval(a.get(2)),
                                step = a.size() == 4 ? eval(a.get(3)) : first <= last ? 1 : -1;
                        if (step == 0) throw new IllegalArgumentException("Zero FOR step");
                        for (long v = first; step > 0 ? v <= last : v >= last; v += step) {
                            symbols.put(variable, (int) v);
                            process(lines.subList(n + 1, end), depth + 1);
                            if (++operations > 1000000)
                                throw new IllegalArgumentException("Loop limit exceeded");
                        }
                    } else {
                        while (eval(r) != 0) {
                            process(lines.subList(n + 1, end), depth + 1);
                            if (++operations > 1000000)
                                throw new IllegalArgumentException("Loop limit exceeded");
                        }
                    }
                    n = end;
                    continue;
                }

                Macro macro = macros.get(command.startsWith("+") ? command.substring(1) : command);
                if (macro != null) {
                    List<String> args = Z80Assembler.args(r);
                    if (args.size() != macro.params.size())
                        throw new IllegalArgumentException("Wrong macro argument count");
                    List<Line> expanded = new ArrayList<Line>();
                    String id = "__macro" + (serial++) + "_";
                    Map<String, String> substitutions = new HashMap<String, String>();
                    for (int j = 0; j < args.size(); j++)
                        substitutions.put(
                                macro.params.get(j).toLowerCase(Locale.ROOT), args.get(j));
                    for (Line l : macro.body) {
                        String t = l.text.replaceAll("@@([A-Za-z0-9_]+)", id + "$1");
                        for (int j = 0; j < args.size(); j++)
                            t = t.replace("{" + macro.params.get(j) + "}", args.get(j));
                        t = substitute(t, substitutions, id);
                        expanded.add(new Line(l.file, l.number, t));
                    }
                    String savedScope = scope;
                    try {
                        process(expanded, depth + 1);
                    } finally {
                        scope = savedScope;
                    }
                    continue;
                }
                int before = pc + offset;
                Line sourceLine = current;
                line(s);
                int after = pc + offset;
                if (after > before && after - before <= 65536 && image.containsKey(before))
                    for (int address = before; address < after; address += 8) {
                        StringBuilder row =
                                new StringBuilder(String.format(Locale.ROOT, "%04X  ", address));
                        for (int j = 0; j < 8; j++)
                            row.append(
                                    address + j < after && image.containsKey(address + j)
                                            ? String.format(
                                                    Locale.ROOT, "%02X ", image.get(address + j))
                                            : "   ");
                        if (address == before)
                            row.append(sourceLine.file.getFileName())
                                    .append(':')
                                    .append(sourceLine.number)
                                    .append("  ")
                                    .append(sourceLine.text);
                        sourceListing.add(row.toString());
                    }
            } catch (Exception e) {
                if (e instanceof IOException && e.getMessage().contains(" ["))
                    throw (IOException) e;
                throw new IOException(
                        current.file
                                + ":"
                                + current.number
                                + ": "
                                + e.getMessage()
                                + " ["
                                + current.text
                                + "]",
                        e);
            }
        }
    }

    private void line(String s) throws IOException {
        if (s.matches("^[+-]:?(?:\\s.*)?$")) {
            String name = s.startsWith("+") ? "__plus" + (anonPlus++) : "__minus" + (anonMinus++);
            define(name, pc);
            s = s.substring(1).trim();
            if (s.startsWith(":")) s = s.substring(1).trim();
            if (s.isEmpty()) return;
        }
        int colon = Z80Assembler.outside(s, ':');
        if (colon >= 0) {
            String label = s.substring(0, colon).trim();
            define(label, pc);
            if (!label.startsWith(".")) scope = key(label);
            s = s.substring(colon + 1).trim();
            if (s.isEmpty()) return;
        }
        Matcher assignment =
                Pattern.compile("^([A-Za-z_.@][A-Za-z0-9_.@]*)\\s*(?:=|(?i:\\s+equ\\s+))\\s*(.+)$")
                        .matcher(s);
        if (assignment.matches()) {
            String k = key(assignment.group(1));
            if (labels.contains(k)) throw new IllegalArgumentException("Cannot reassign label");
            symbols.put(k, eval(assignment.group(2)));
            return;
        }
        if (s.matches("^\\*\\s*=.*")) {
            if (!relocations.isEmpty()) throw new IllegalArgumentException("ORG inside PSEUDOPC");
            pc = checked(eval(s.substring(s.indexOf('=') + 1)), 0, 65535);
            return;
        }
        String command = op(s), r = rest(s);
        if (command.equals("pseudopc")) {
            int logical = checked(eval(r), 0, 65535);
            relocations.push(offset);
            offset = pc + offset - logical;
            pc = logical;
            return;
        }
        if (command.equals("realpc")) {
            if (relocations.isEmpty())
                throw new IllegalArgumentException("REALPC without PSEUDOPC");
            int old = relocations.pop();
            pc += offset - old;
            offset = old;
            return;
        }
        if (command.equals("zone") || command.equals("zn")) {
            scope = r.toLowerCase(Locale.ROOT);
            return;
        }
        if (command.equals("pet")) command = "petscii";
        if (command.equals("scr")) command = "screen";
        if (command.equals("skip")) command = "res";
        List<String> args = Z80Assembler.args(r);
        if (command.equals("org")) {
            if (!relocations.isEmpty()) throw new IllegalArgumentException("ORG inside PSEUDOPC");
            pc = checked(eval(r), 0, 65535);
            return;
        }
        if (command.equals("entry") || command.equals("run")) {
            entry = checked(eval(r), 0, 65535);
            return;
        }
        if (command.equals("cpu")) {
            if (r.startsWith("\"")) r = Z80Assembler.unquote(r);
            if (!Arrays.asList("6502", "6510", "6507", "7501", "8501", "8502", "2a03")
                    .contains(r.toLowerCase(Locale.ROOT)))
                throw new IllegalArgumentException("Expected NMOS 6502-family CPU");
            illegal = !r.equals("6502");
            return;
        }
        if (Arrays.asList("byte", "db", "text", "word", "dw", "petscii", "screen", "null")
                .contains(command)) {
            if (args.isEmpty()) throw new IllegalArgumentException("Missing data");
            boolean word = command.equals("word") || command.equals("dw");
            for (String v : args) {
                if (!word && v.startsWith("\"")) {
                    for (char c : Z80Assembler.unquote(v).toCharArray()) {
                        if (c > 255) throw new IllegalArgumentException("Not an 8-bit character");
                        int ch = c;
                        if (command.equals("petscii") || command.equals("screen")) {
                            if (ch >= 'a' && ch <= 'z') ch -= 32;
                            if (command.equals("screen"))
                                ch =
                                        ch >= 64 && ch <= 95
                                                ? ch - 64
                                                : ch >= 96 && ch <= 127
                                                        ? ch - 32
                                                        : ch >= 160 && ch <= 191
                                                                ? ch - 64
                                                                : ch >= 192 && ch <= 254
                                                                        ? ch - 128
                                                                        : ch == 255 ? 94 : ch;
                        }
                        emit(ch);
                    }
                } else data(eval(v), word ? 2 : 1);
            }
            if (command.equals("null")) emit(0);
            return;
        }
        if (command.equals("fill") || command.equals("ds") || command.equals("res")) {
            if (args.size() < 1 || args.size() > 2)
                throw new IllegalArgumentException("Expected count[, value]");
            int count = eval(args.get(0));
            if (count < 0 || count > 65536) throw new IllegalArgumentException("Invalid fill size");
            int v = args.size() == 2 ? checked(eval(args.get(1)), -128, 255) : 0;
            for (int j = 0; j < count; j++) emit(v);
            return;
        }
        if (command.equals("align")) {
            if (args.size() < 1 || args.size() > 2)
                throw new IllegalArgumentException("Expected boundary[, value]");
            int b = eval(args.get(0));
            if (b < 1 || b > 65536) throw new IllegalArgumentException("Invalid alignment");
            int count = (b - pc % b) % b;
            int value = args.size() == 2 ? checked(eval(args.get(1)), -128, 255) : 0;
            for (int j = 0; j < count; j++) emit(value);
            return;
        }
        if (command.equals("assert")) {
            if (strict && eval(r) == 0) throw new IllegalArgumentException("Assertion failed");
            return;
        }
        if (command.equals("incbin") || command.equals("binary")) {
            if (args.size() < 1 || args.size() > 3)
                throw new IllegalArgumentException("Expected file[,offset,length]");
            byte[] b = Files.readAllBytes(findFile(Z80Assembler.unquote(args.get(0))));
            int
                    offset =
                            command.equals("binary")
                                    ? (args.size() > 2 ? eval(args.get(2)) : 0)
                                    : (args.size() > 1 ? eval(args.get(1)) : 0),
                    count =
                            command.equals("binary")
                                    ? (args.size() > 1 ? eval(args.get(1)) : b.length - offset)
                                    : (args.size() > 2 ? eval(args.get(2)) : b.length - offset);
            if (offset < 0 || count < 0 || (long) offset + count > b.length)
                throw new IllegalArgumentException("INCBIN range outside file");
            for (int j = 0; j < count; j++) emit(b[offset + j]);
            return;
        }
        if (command.equals(
                "opcode")) { // Select an exact NMOS byte when several encodings share a mnemonic.
            if (args.isEmpty()) throw new IllegalArgumentException("Expected opcode byte");
            int code = checked(eval(args.get(0)), 0, 255);
            if (!illegal && !official(code))
                throw new IllegalArgumentException("Undocumented opcode requires CPU 6510 mode");
            String mode = ROWS[(code & 255) >> 4].split(" ")[code & 15].split(":")[1];
            int size =
                    mode.equals("i") || mode.equals("a")
                            ? 0
                            : mode.startsWith("w") || mode.equals("in") ? 2 : 1;
            if (args.size() != size + 1 && !(size == 2 && args.size() == 2))
                throw new IllegalArgumentException(
                        "OPCODE requires operand value (or low, high bytes)");
            emit(code);
            if (size > 0) {
                if (args.size() == 2) data(eval(args.get(1)), size);
                else {
                    data(eval(args.get(1)), 1);
                    data(eval(args.get(2)), 1);
                }
            }
            return;
        }
        String mnemonic = command.toUpperCase(Locale.ROOT);
        if (mnemonic.equals("ISB")) mnemonic = "ISC";
        if (mnemonic.equals("SBX")) mnemonic = "AXS";
        if (mnemonic.equals("JAM")) mnemonic = "KIL";
        if (mnemonic.equals("DOP") || mnemonic.equals("TOP")) mnemonic = "NOP";
        String operand = compact(r);
        String mode, value = "";
        boolean forceWord = false;
        if (operand.isEmpty()) mode = OPCODES.containsKey(mnemonic + ":i") ? "i" : "a";
        else if (operand.equalsIgnoreCase("A")) mode = "a";
        else if (operand.startsWith("#")) {
            mode = "m";
            value = operand.substring(1);
        } else if (OPCODES.containsKey(mnemonic + ":r")) {
            mode = "r";
            value = operand;
        } else if (operand.toUpperCase(Locale.ROOT).endsWith(",X)") && operand.startsWith("(")) {
            mode = "ix";
            value = operand.substring(1, operand.length() - 3);
        } else if (operand.toUpperCase(Locale.ROOT).endsWith("),Y") && operand.startsWith("(")) {
            mode = "iy";
            value = operand.substring(1, operand.length() - 3);
        } else if (operand.startsWith("(") && operand.endsWith(")")) {
            mode = "in";
            value = operand.substring(1, operand.length() - 1);
        } else {
            String suffix = "";
            value = operand;
            if (operand.toUpperCase(Locale.ROOT).endsWith(",X")
                    || operand.toUpperCase(Locale.ROOT).endsWith(",Y")) {
                suffix = operand.substring(operand.length() - 1).toLowerCase(Locale.ROOT);
                value = operand.substring(0, operand.length() - 2);
            }
            if (value.startsWith("!")) {
                forceWord = true;
                value = value.substring(1);
            }
            int v = eval(value);
            boolean zp =
                    !forceWord
                            && !unknown
                            && v >= 0
                            && v <= 255
                            && OPCODES.containsKey(mnemonic + ":z" + suffix);
            mode = (zp ? "z" : "w") + suffix;
            if (!forceWord
                    && !OPCODES.containsKey(mnemonic + ":" + mode)
                    && OPCODES.containsKey(mnemonic + ":z" + suffix)) mode = "z" + suffix;
        }
        Integer code = OPCODES.get(mnemonic + ":" + mode);
        if (code != null && !illegal && !official(code))
            throw new IllegalArgumentException("Undocumented opcode requires CPU 6510 mode");
        if (code == null)
            throw new IllegalArgumentException("Invalid 6502 instruction/addressing mode: " + s);
        int v = value.isEmpty() ? 0 : eval(value);
        if (mode.equals("r")) {
            checked(v, 0, 65535);
            int delta = (v - (pc + 2)) & 65535;
            if (delta >= 32768) delta -= 65536;
            checked(delta, -128, 127);
            v = delta;
        }
        if (!mode.equals("i") && !mode.equals("a") && !mode.equals("m") && !mode.equals("r"))
            checked(v, 0, mode.startsWith("w") || mode.equals("in") ? 65535 : 255);
        emit(code);
        if (!mode.equals("i") && !mode.equals("a"))
            data(v, mode.startsWith("w") || mode.equals("in") ? 2 : 1);
    }

    public static void main(String[] args) throws Exception {
        List<Path> paths = new ArrayList<Path>();
        List<String> files = new ArrayList<String>();
        Path listing = null, symbols = null;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("-I")
                    || a.equals("--include")
                    || a.equals("--listing")
                    || a.equals("--symbols")) {
                if (++i >= args.length)
                    throw new IllegalArgumentException("Missing value for " + a);
                if (a.equals("--listing")) listing = Paths.get(args[i]);
                else if (a.equals("--symbols")) symbols = Paths.get(args[i]);
                else paths.add(Paths.get(args[i]));
            } else files.add(a);
        }
        if (files.size() != 2)
            throw new IllegalArgumentException(
                    "Usage: MOS6502Assembler [-I directory] [--listing output.lst] [--symbols output.sym] source.asm output.bin|output.prg");
        Path p = Paths.get(files.get(0));
        Result r =
                assembleText(p, new String(Files.readAllBytes(p), StandardCharsets.UTF_8), paths);
        Files.write(
                Paths.get(files.get(1)),
                files.get(1).toLowerCase(Locale.ROOT).endsWith(".prg") ? r.prg() : r.bytes);
        if (listing != null) Files.write(listing, r.listingText().getBytes(StandardCharsets.UTF_8));
        if (symbols != null) Files.write(symbols, r.symbolText().getBytes(StandardCharsets.UTF_8));
        System.out.println(r.bytes.length + " bytes at $" + Integer.toHexString(r.origin));
    }
}
