package io.github.arsenihv.cs2ql.core.check;

/**
 * The W/L pattern language from docs/language.md ("Patterns"): {@code W}, {@code L}, {@code .}, concatenation,
 * {@code |}, {@code ( )}, and the quantifiers {@code * + ? {m} {m,} {m,n}}. Anything else is rejected, so a valid
 * pattern is always safe to send to PostgreSQL's {@code ~} as {@code ^(pattern)$}.
 */
public final class Patterns {

    private static final int MAX_REPEAT = 99;

    private final String text;
    private int pos;

    private Patterns(String text) {
        this.text = text;
    }

    /** Null if the pattern is valid, otherwise what's wrong with it. */
    public static String validate(String pattern) {
        if (pattern.isEmpty()) {
            return "The pattern is empty.";
        }
        Patterns p = new Patterns(pattern);
        try {
            p.alternation();
            if (p.pos < pattern.length()) {
                throw p.error("unexpected `" + pattern.charAt(p.pos) + "`");
            }
            return null;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    private void alternation() {
        sequence();
        while (peek() == '|') {
            pos++;
            sequence();
        }
    }

    private void sequence() {
        int items = 0;
        while (pos < text.length() && peek() != '|' && peek() != ')') {
            atom();
            quantifier();
            items++;
        }
        if (items == 0) {
            throw error("an empty alternative");
        }
    }

    private void atom() {
        char c = peek();
        if (c == 'W' || c == 'L' || c == '.') {
            pos++;
        } else if (c == '(') {
            pos++;
            alternation();
            if (peek() != ')') {
                throw error("a `(` without its `)`");
            }
            pos++;
        } else {
            throw error("unexpected `" + c + "`");
        }
    }

    private void quantifier() {
        char c = peek();
        if (c == '*' || c == '+' || c == '?') {
            pos++;
        } else if (c == '{') {
            pos++;
            int m = number();
            if (peek() == ',') {
                pos++;
                if (peek() != '}') {
                    int n = number();
                    if (n < m) {
                        throw error("`{" + m + "," + n + "}` has its bounds the wrong way round");
                    }
                }
            }
            if (peek() != '}') {
                throw error("a `{` without its `}`");
            }
            pos++;
        }
    }

    private int number() {
        int start = pos;
        while (Character.isDigit(peek())) {
            pos++;
        }
        if (pos == start) {
            throw error("a repeat count that isn't a number");
        }
        int n = Integer.parseInt(text.substring(start, Math.min(pos, start + 3)));
        if (pos - start > 2 || n > MAX_REPEAT) {
            throw error("a repeat count above " + MAX_REPEAT);
        }
        return n;
    }

    private char peek() {
        return pos < text.length() ? text.charAt(pos) : '\0';
    }

    private IllegalArgumentException error(String what) {
        return new IllegalArgumentException("Invalid pattern: " + what + " at position " + (pos + 1) + ".");
    }
}
