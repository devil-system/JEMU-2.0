/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Structured source expansion.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.assembler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/** Structured source expansion. Nothing in an inactive branch is loaded or executed. */
final class SourceProcessor {
    private final Z80Assembler a;
    private final Map<String, Macro> macros = new HashMap<String, Macro>();
    private final Set<Path> includes = new HashSet<Path>();
    private int serial, operations, repeatStart = 1, repeatStep = 1;
    private static final int MAX_OPERATIONS = 1000000, MAX_DEPTH = 64;
    private static final Set<String> WORDS =
            new HashSet<String>(
                    Arrays.asList(
                            ("nop ld inc dec add adc sub sbc and xor or cp ex exx push pop in out rlc rrc rl rr sla sra sll srl shl shr bit res set "
                                            + "jp jr call ret djnz rst di ei im neg retn reti rld rrd halt daa scf ccf cpl rla rra rlca rrca "
                                            + "ldi ldir ldd lddr cpi cpir cpd cpdr ini inir ind indr outi otir outd otdr oti otd "
                                            + "org equ db defb dm defm dw defw ds defs df deff df24 defi include incbin assert align limit print fail list nolist "
                                            + "if ifnot ifdef ifndef elseif elseifnot else endif macro endm mend repeat rend until while wend let undef module endmodule run deff defr dr df str bank bankset rombank buildcpr buildsna save confine charset struct endstruct switch case break default endswitch startingindex ifused ifnused elseifdef code nocode protect enum ticker stop breakpoint redefine_brk brk comz delayed_print rombank namebank namerom lzexo lzx7 lzx0 lzx0b lzapu lzsa1 lzsa2 lz4 lz48 lz49 lzclose snaset snapinit cprinit buildzx buildobj buildrom buildtape setcpc setcrtc amsdos noexport enoexport timestamp summem sum16 xormem ciphermem external procedure rebank localisation relocate endrelocate relocate_start relocate_end relocate_table edsk hfe endstruct ends label utf8remap")
                                    .split(" ")));
    private static final Pattern ASSIGN =
            Pattern.compile("^([a-zA-Z_.@][a-zA-Z0-9_.@]*)\\s*([+*/%&|^<>-]*=)\\s*(.+)$");

    SourceProcessor(Z80Assembler assembler) {
        a = assembler;
    }

    void reset() {
        macros.clear();
        includes.clear();
        serial = 0;
        operations = 0;
        repeatStart = 1;
        repeatStep = 1;
    }

    static List<Z80Assembler.Line> read(Path file, List<String> source) {
        List<Z80Assembler.Line> result = new ArrayList<Z80Assembler.Line>();
        for (int n = 0; n < source.size(); n++) {
            String s = Z80Assembler.strip(source.get(n)).trim();
            if (n == 0 && s.startsWith("\uFEFF")) s = s.substring(1).trim();
            while (!s.isEmpty()) {
                int colon = Z80Assembler.outside(s, ':');
                if (colon < 0) {
                    result.add(new Z80Assembler.Line(file, n + 1, s));
                    break;
                }
                String part = s.substring(0, colon).trim();
                if (part.matches("[a-zA-Z_.@][a-zA-Z0-9_.@]*")
                        && !WORDS.contains(part.toLowerCase(Locale.ROOT))) part += ":";
                if (!part.isEmpty()) result.add(new Z80Assembler.Line(file, n + 1, part));
                s = s.substring(colon + 1).trim();
            }
        }
        return result;
    }

    private static String op(String s) {
        return s.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
    }

    private static String rest(String s) {
        String[] p = s.split("\\s+", 2);
        return p.length == 1 ? "" : p[1].trim();
    }

    private boolean conditional(String op) {
        return Arrays.asList("if", "ifnot", "ifdef", "ifndef").contains(op);
    }

    private boolean test(String op, String expr) {
        if (op.equals("ifdef") || op.equals("ifndef")) {
            boolean present =
                    a.lookup(expr) != null || macros.containsKey(expr.toLowerCase(Locale.ROOT));
            return op.equals("ifdef") == present;
        }
        boolean result = a.eval(expr) != 0;
        return op.equals("ifnot") || op.equals("elseifnot") ? !result : result;
    }

    void process(List<Z80Assembler.Line> source, int depth) throws IOException {
        if (depth > MAX_DEPTH)
            throw new IOException("Source expansion nesting exceeds " + MAX_DEPTH);
        for (int i = 0; i < source.size(); i++) {
            Z80Assembler.Line l = source.get(i);
            a.current = l;
            if (Thread.currentThread().isInterrupted()) throw new IOException("Assembly cancelled");
            if (++operations > MAX_OPERATIONS)
                throw new IOException(
                        "Source expansion exceeds "
                                + MAX_OPERATIONS
                                + " statements (infinite loop?)");
            try {
                String s = l.text, op = op(s), r = rest(s);
                if (op.endsWith(":") && macros.containsKey(op.substring(0, op.length() - 1))) {
                    expand(
                            macros.get(op.substring(0, op.length() - 1)),
                            Collections.<String>emptyList(),
                            depth);
                    continue;
                }
                if (conditional(op)) {
                    int nesting = 0, end = -1, begin = i + 1;
                    boolean active = test(op, r), taken = active;
                    for (int j = i + 1; j < source.size(); j++) {
                        String command = op(source.get(j).text);
                        if (conditional(command)) nesting++;
                        else if (command.equals("endif")) {
                            if (nesting-- == 0) {
                                if (active) process(source.subList(begin, j), depth + 1);
                                end = j;
                                break;
                            }
                        } else if (nesting == 0
                                && (command.equals("else")
                                        || command.equals("elseif")
                                        || command.equals("elseifnot"))) {
                            if (active) process(source.subList(begin, j), depth + 1);
                            active =
                                    !taken
                                            && (command.equals("else")
                                                    || test(command, rest(source.get(j).text)));
                            taken |= active;
                            begin = j + 1;
                        }
                    }
                    if (end < 0) throw new IllegalArgumentException("Missing ENDIF");
                    i = end;
                    continue;
                }
                if (op.equals("switch")) {
                    int end = findEnd(source, i, "switch", Arrays.asList("endswitch"));
                    int value = a.eval(r);
                    boolean active = false, matched = false;
                    int begin = i + 1, nesting = 0;
                    for (int j = i + 1; j < end; j++) {
                        String command = op(source.get(j).text);
                        if (command.equals("switch")) nesting++;
                        else if (command.equals("endswitch")) nesting--;
                        else if (nesting == 0
                                && (command.equals("case")
                                        || command.equals("default")
                                        || command.equals("break"))) {
                            if (active) process(source.subList(begin, j), depth + 1);
                            if (command.equals("break")) {
                                active = false;
                                begin = j + 1;
                                continue;
                            }
                            if (command.equals("case")) {
                                boolean same = a.eval(rest(source.get(j).text)) == value;
                                active |= same;
                                matched |= same;
                            } else active |= !matched;
                            begin = j + 1;
                        }
                    }
                    if (active) process(source.subList(begin, end), depth + 1);
                    i = end;
                    continue;
                }
                if (op.equals("macro")) {
                    String[] declaration = r.split("[\\s,]+", 2);
                    String name = declaration[0].toLowerCase(Locale.ROOT);
                    int end = findEnd(source, i, "macro", Arrays.asList("endm", "mend"));
                    if (name.isEmpty()
                            || macros.containsKey(name)
                            || a.symbols.containsKey(a.qualify(name)))
                        throw new IllegalArgumentException("Duplicate/invalid macro " + name);
                    macros.put(
                            name,
                            new Macro(
                                    declaration.length > 1
                                            ? Z80Assembler.args(declaration[1])
                                            : Collections.<String>emptyList(),
                                    new ArrayList<Z80Assembler.Line>(source.subList(i + 1, end))));
                    i = end;
                    continue;
                }
                if (op.equals("startingindex")) {
                    List<String> parameters = Z80Assembler.args(r);
                    repeatStart = parameters.isEmpty() ? 1 : a.eval(parameters.get(0));
                    repeatStep = parameters.size() < 2 ? 1 : a.eval(parameters.get(1));
                    continue;
                }
                if (op.equals("repeat") || op.equals("while")) {
                    List<String> args = Z80Assembler.args(r);
                    int end =
                            findEnd(
                                    source,
                                    i,
                                    op,
                                    op.equals("repeat")
                                            ? Arrays.asList("rend", "until")
                                            : Arrays.asList("wend"));
                    boolean until = op(source.get(end).text).equals("until");
                    int count = op.equals("repeat") && !until ? a.eval(args.get(0)) : 0;
                    if (count < 0 || count > MAX_OPERATIONS)
                        throw new IllegalArgumentException("Invalid repeat count");
                    List<Z80Assembler.Line> body = source.subList(i + 1, end);
                    String counter = args.size() > 1 ? a.qualify(args.get(1)) : null;
                    int iteration = 0, indexStart = repeatStart, indexStep = repeatStep;
                    while (op.equals("while") ? a.eval(r) != 0 : until || iteration < count) {
                        if (counter != null)
                            a.symbols.put(counter, indexStart + iteration * indexStep);
                        process(body, depth + 1);
                        iteration++;
                        if (iteration > MAX_OPERATIONS)
                            throw new IllegalArgumentException("Loop limit exceeded");
                        if (until && a.eval(rest(source.get(end).text)) != 0) break;
                    }
                    if (counter != null) a.symbols.put(counter, indexStart + iteration * indexStep);
                    i = end;
                    continue;
                }
                if (op.equals("include")) {
                    Path path =
                            l.file.getParent()
                                    .resolve(Z80Assembler.unquote(r))
                                    .toAbsolutePath()
                                    .normalize();
                    if (!includes.add(path))
                        throw new IllegalArgumentException("Recursive include: " + path);
                    try {
                        process(
                                read(path, Files.readAllLines(path, StandardCharsets.UTF_8)),
                                depth + 1);
                    } finally {
                        includes.remove(path);
                    }
                    continue;
                }
                if (op.equals("module") || op.equals("endmodule")) {
                    a.module =
                            op.equals("endmodule") || r.isEmpty() || r.equalsIgnoreCase("off")
                                    ? ""
                                    : r.toLowerCase(Locale.ROOT) + "_";
                    continue;
                }
                if (op.equals("undef")) {
                    a.symbols.remove(a.qualify(r));
                    macros.remove(r.toLowerCase(Locale.ROOT));
                    continue;
                }
                if (op.equals("let")) s = r;
                Matcher assignment = ASSIGN.matcher(s);
                if (assignment.matches()) {
                    String key = a.qualify(assignment.group(1)), operator = assignment.group(2);
                    String expression = assignment.group(3);
                    if (!operator.equals("="))
                        expression =
                                key
                                        + " "
                                        + operator.substring(0, operator.length() - 1)
                                        + " ("
                                        + expression
                                        + ")";
                    a.symbols.put(key, a.eval(expression));
                    continue;
                }
                Macro macro = macros.get(op);
                if (macro != null) {
                    expand(macro, Z80Assembler.args(r), depth);
                    continue;
                }
                // RASM accepts a label preceding an instruction without a colon.
                if (!WORDS.contains(op)
                        && !s.contains(":")
                        && !rest(s).toLowerCase(Locale.ROOT).startsWith("equ ")) {
                    a.label(op);
                    if (!r.isEmpty())
                        process(
                                Collections.singletonList(
                                        new Z80Assembler.Line(l.file, l.number, r)),
                                depth + 1);
                    continue;
                }
                if (Arrays.asList(
                                "else",
                                "elseif",
                                "elseifnot",
                                "endif",
                                "endm",
                                "mend",
                                "rend",
                                "until",
                                "wend",
                                "case",
                                "break",
                                "default",
                                "endswitch")
                        .contains(op))
                    throw new IllegalArgumentException("Unmatched " + op.toUpperCase(Locale.ROOT));
                a.execute(new Z80Assembler.Line(l.file, l.number, s));
            } catch (IOException e) {
                throw e;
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
    }

    private int findEnd(
            List<Z80Assembler.Line> source, int start, String opening, List<String> ending) {
        int nesting = 0;
        for (int j = start + 1; j < source.size(); j++) {
            String command = op(source.get(j).text);
            if (command.equals(opening)) nesting++;
            else if (ending.contains(command)) {
                if (nesting-- == 0) return j;
            }
        }
        throw new IllegalArgumentException("Missing " + ending.get(0).toUpperCase(Locale.ROOT));
    }

    private void expand(Macro macro, List<String> values, int depth) throws IOException {
        if (values.size() != macro.parameters.size())
            throw new IllegalArgumentException(
                    "Macro expects "
                            + macro.parameters.size()
                            + " arguments, got "
                            + values.size());
        List<Z80Assembler.Line> expanded = new ArrayList<Z80Assembler.Line>();
        String prefix = "__macro" + (serial++) + "_";
        for (Z80Assembler.Line line : macro.body) {
            String text = line.text;
            for (int n = 0; n < values.size(); n++) {
                String param = macro.parameters.get(n);
                text =
                        text.replaceAll(
                                "(?i)\\{" + Pattern.quote(param) + "\\}",
                                Matcher.quoteReplacement(values.get(n)));
                text =
                        text.replaceAll(
                                "(?i)(?<![a-zA-Z0-9_.@])"
                                        + Pattern.quote(param)
                                        + "(?![a-zA-Z0-9_.@])",
                                Matcher.quoteReplacement(values.get(n)));
            }
            text = text.replace("{#}", Integer.toString(values.size()));
            text = text.replaceAll("@([a-zA-Z_][a-zA-Z0-9_]*)", prefix + "$1");
            expanded.add(new Z80Assembler.Line(line.file, line.number, text));
        }
        String previousScope = a.scope;
        try {
            process(expanded, depth + 1);
        } finally {
            a.scope = previousScope;
        }
    }

    private static final class Macro {
        final List<String> parameters;
        final List<Z80Assembler.Line> body;

        Macro(List<String> parameters, List<Z80Assembler.Line> body) {
            this.parameters = parameters;
            this.body = body;
        }
    }
}
