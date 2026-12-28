/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Integer expressions used by the assembler and source control directives.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.util.assembler;

import java.util.Locale;
import java.util.function.Function;

/** Integer expressions used by the assembler and source control directives. */
final class AssemblerExpression {
    private final String text;
    private final int pc;
    private final boolean unresolved;
    private final Function<String, Integer> symbols;
    private int at;

    AssemblerExpression(
            String text, int pc, boolean unresolved, Function<String, Integer> symbols) {
        this.text = text.trim();
        this.pc = pc;
        this.unresolved = unresolved;
        this.symbols = symbols;
    }

    int value() {
        int n = expression(0);
        space();
        if (at != text.length()) throw error("Unexpected expression text");
        return n;
    }

    private IllegalArgumentException error(String message) {
        return new IllegalArgumentException(message + " at " + (at + 1) + ": " + text);
    }

    private void space() {
        while (at < text.length() && Character.isWhitespace(text.charAt(at))) at++;
    }

    private boolean take(String s) {
        space();
        if (text.regionMatches(true, at, s, 0, s.length())) {
            at += s.length();
            return true;
        }
        return false;
    }

    private int expression(int precedence) {
        int left = atom();
        while (true) {
            space();
            int begin = at;
            String op = operator();
            int rank = rank(op);
            if (rank < precedence) {
                at = begin;
                return left;
            }
            int right = expression(rank + 1);
            switch (op) {
                case "+":
                    left += right;
                    break;
                case "-":
                    left -= right;
                    break;
                case "*":
                    left *= right;
                    break;
                case "/":
                    left = right == 0 && unresolved ? 0 : left / right;
                    break;
                case "%":
                    left = right == 0 && unresolved ? 0 : left % right;
                    break;
                case "<<":
                    left <<= right;
                    break;
                case ">>":
                    left >>= right;
                    break;
                case "&":
                    left &= right;
                    break;
                case "|":
                    left |= right;
                    break;
                case "^":
                    left ^= right;
                    break;
                case "&&":
                    left = left != 0 && right != 0 ? 1 : 0;
                    break;
                case "||":
                    left = left != 0 || right != 0 ? 1 : 0;
                    break;
                case "==":
                case "=":
                    left = left == right ? 1 : 0;
                    break;
                case "!=":
                case "<>":
                    left = left != right ? 1 : 0;
                    break;
                case "<":
                    left = left < right ? 1 : 0;
                    break;
                case ">":
                    left = left > right ? 1 : 0;
                    break;
                case "<=":
                    left = left <= right ? 1 : 0;
                    break;
                case ">=":
                    left = left >= right ? 1 : 0;
                    break;
                default:
                    throw error("Unknown operator");
            }
        }
    }

    private String operator() {
        String[] ops = {
            "||", "&&", "<<", ">>", "==", "!=", "<=", ">=", "<>", "+", "-", "*", "/", "%", "&", "|",
            "^", "=", "<", ">"
        };
        for (String op : ops) if (take(op)) return op;
        String[] words = {"mod", "and", "xor", "or", "shl", "shr"};
        for (String word : words) {
            int n = at + word.length();
            if (text.regionMatches(true, at, word, 0, word.length())
                    && (n == text.length() || !Character.isJavaIdentifierPart(text.charAt(n)))) {
                at = n;
                return word.equals("mod")
                        ? "%"
                        : word.equals("and")
                                ? "&"
                                : word.equals("xor")
                                        ? "^"
                                        : word.equals("or")
                                                ? "|"
                                                : word.equals("shl") ? "<<" : ">>";
            }
        }
        return "";
    }

    private int rank(String op) {
        if (op.equals("||")) return 0;
        if (op.equals("&&")) return 1;
        if (op.equals("|")) return 2;
        if (op.equals("^")) return 3;
        if (op.equals("&")) return 4;
        if (op.equals("=") || op.equals("==") || op.equals("!=") || op.equals("<>")) return 5;
        if (op.equals("<") || op.equals(">") || op.equals("<=") || op.equals(">=")) return 6;
        if (op.equals("<<") || op.equals(">>")) return 7;
        if (op.equals("+") || op.equals("-")) return 8;
        if (op.equals("*") || op.equals("/") || op.equals("%")) return 9;
        return -1;
    }

    private int atom() {
        space();
        if (take("+")) return atom();
        if (take("-")) return -atom();
        if (take("~")) return ~atom();
        if (take("!")) return atom() == 0 ? 1 : 0;
        if (take("(")) {
            int n = expression(0);
            if (!take(")")) throw error("Missing )");
            return n;
        }
        if (take("$")) return pc;
        space();
        if (at >= text.length()) throw error("Expected value");
        char c = text.charAt(at);
        if (c == '\'' || c == '"') {
            at++;
            if (at >= text.length()) throw error("Unterminated character");
            int n = text.charAt(at++);
            if (!take(String.valueOf(c))) throw error("Expected one character");
            return n;
        }
        if (take("#") || take("&")) return number(16);
        if (take("%")) return number(2);
        if (take("0x")) return number(16);
        if (take("0b")) return number(2);
        if (Character.isDigit(c)) return number(10);
        int begin = at;
        while (at < text.length()
                && (Character.isLetterOrDigit(text.charAt(at))
                        || "_.@".indexOf(text.charAt(at)) >= 0)) at++;
        if (begin == at) throw error("Expected value");
        String name = text.substring(begin, at).toLowerCase(Locale.ROOT);
        if (take("(")) {
            if (name.equals("defined")) {
                space();
                int start = at;
                while (at < text.length()
                        && (Character.isLetterOrDigit(text.charAt(at))
                                || "_.@".indexOf(text.charAt(at)) >= 0)) at++;
                boolean exists = symbols.apply(text.substring(start, at)) != null;
                if (!take(")")) throw error("Missing )");
                return exists ? 1 : 0;
            }
            int n = expression(0);
            Integer second = null;
            if (take(",")) second = expression(0);
            if (!take(")")) throw error("Missing )");
            if (name.equals("low") || name.equals("lo")) return n & 255;
            if (name.equals("high") || name.equals("hi")) return n >>> 8 & 255;
            if (name.equals("abs")) return Math.abs(n);
            if (name.equals("min") && second != null) return Math.min(n, second);
            if (name.equals("max") && second != null) return Math.max(n, second);
            throw error("Unsupported expression function " + name);
        }
        if (name.equals("true")) return 1;
        if (name.equals("false")) return 0;
        Integer n = symbols.apply(name);
        if (n != null) return n;
        if (unresolved) return 0;
        throw error("Unknown symbol " + name);
    }

    private int number(int radix) {
        int begin = at;
        while (at < text.length() && Character.digit(text.charAt(at), radix) >= 0) at++;
        if (begin == at) throw error("Expected base-" + radix + " number");
        return (int) Long.parseLong(text.substring(begin, at), radix);
    }
}
