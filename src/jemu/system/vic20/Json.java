/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Minimal JSON parser — just enough for the VIC-20 snapshot format shared with
 *               JAMSI (objects, arrays, strings, numbers, booleans, null).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.vic20;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal JSON parser — just enough for the VIC-20 snapshot format shared with JAMSI (objects,
 * arrays, strings, numbers, booleans, null). JEMU has no JSON library, so this avoids any external
 * dependency.
 */
public class Json {

    private final String s;
    private int i;

    private Json(String s) {
        this.s = s;
    }

    /** Parses a complete JSON document. */
    public static Object parse(String s) {
        Json p = new Json(s);
        Object v = p.value();
        p.ws();
        if (p.i < p.s.length()) {
            throw new RuntimeException("JSON: trailing data at offset " + p.i);
        }
        return v;
    }

    private void ws() {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
    }

    private char peek() {
        ws();
        if (i >= s.length()) throw new RuntimeException("JSON: unexpected end of input");
        return s.charAt(i);
    }

    private Object value() {
        char c = peek();
        switch (c) {
            case '{':
                return object();
            case '[':
                return array();
            case '"':
                return string();
            case 't':
                expect("true");
                return Boolean.TRUE;
            case 'f':
                expect("false");
                return Boolean.FALSE;
            case 'n':
                expect("null");
                return null;
            default:
                return number();
        }
    }

    private Map<String, Object> object() {
        Map<String, Object> m = new LinkedHashMap<>();
        expectChar('{');
        ws();
        if (i < s.length() && s.charAt(i) == '}') {
            i++;
            return m;
        }
        while (true) {
            ws();
            String k = string();
            ws();
            expectChar(':');
            m.put(k, value());
            ws();
            if (i >= s.length()) throw new RuntimeException("JSON: unterminated object");
            char c = s.charAt(i++);
            if (c == '}') return m;
            if (c != ',') throw new RuntimeException("JSON: expected ',' or '}' at " + i);
        }
    }

    private List<Object> array() {
        List<Object> l = new ArrayList<>();
        expectChar('[');
        ws();
        if (i < s.length() && s.charAt(i) == ']') {
            i++;
            return l;
        }
        while (true) {
            l.add(value());
            ws();
            if (i >= s.length()) throw new RuntimeException("JSON: unterminated array");
            char c = s.charAt(i++);
            if (c == ']') return l;
            if (c != ',') throw new RuntimeException("JSON: expected ',' or ']' at " + i);
        }
    }

    private String string() {
        expectChar('"');
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (i >= s.length()) throw new RuntimeException("JSON: unterminated string");
            char c = s.charAt(i++);
            if (c == '"') return sb.toString();
            if (c == '\\') {
                if (i >= s.length()) throw new RuntimeException("JSON: bad escape");
                char e = s.charAt(i++);
                switch (e) {
                    case '"':
                        sb.append('"');
                        break;
                    case '\\':
                        sb.append('\\');
                        break;
                    case '/':
                        sb.append('/');
                        break;
                    case 'b':
                        sb.append('\b');
                        break;
                    case 'f':
                        sb.append('\f');
                        break;
                    case 'n':
                        sb.append('\n');
                        break;
                    case 'r':
                        sb.append('\r');
                        break;
                    case 't':
                        sb.append('\t');
                        break;
                    case 'u':
                        if (i + 4 > s.length()) throw new RuntimeException("JSON: bad \\u escape");
                        sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                        break;
                    default:
                        throw new RuntimeException("JSON: unknown escape \\" + e);
                }
            } else {
                sb.append(c);
            }
        }
    }

    private Number number() {
        int start = i;
        while (i < s.length() && "-+0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
        if (i == start)
            throw new RuntimeException("JSON: unexpected character '" + s.charAt(i) + "' at " + i);
        String t = s.substring(start, i);
        if (t.indexOf('.') >= 0 || t.indexOf('e') >= 0 || t.indexOf('E') >= 0) {
            return Double.parseDouble(t);
        }
        return Long.parseLong(t);
    }

    private void expect(String word) {
        if (!s.startsWith(word, i))
            throw new RuntimeException("JSON: expected '" + word + "' at " + i);
        i += word.length();
    }

    private void expectChar(char c) {
        if (i >= s.length() || s.charAt(i) != c) {
            throw new RuntimeException("JSON: expected '" + c + "' at " + i);
        }
        i++;
    }

    // ---- typed accessors -------------------------------------------------

    public static Map<String, Object> obj(Object o) {
        return (Map<String, Object>) o;
    }

    public static List<Object> arr(Object o) {
        return (List<Object>) o;
    }

    public static int num(Object o) {
        return ((Number) o).intValue();
    }

    public static long numLong(Object o) {
        return ((Number) o).longValue();
    }

    public static float numFloat(Object o) {
        return ((Number) o).floatValue();
    }

    public static boolean bool(Object o) {
        return o != null && ((Number) o).intValue() != 0;
    }

    public static String str(Object o) {
        return o == null ? null : (String) o;
    }
}
