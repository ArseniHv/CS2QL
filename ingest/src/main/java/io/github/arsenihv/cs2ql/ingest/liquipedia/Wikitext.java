package io.github.arsenihv.cs2ql.ingest.liquipedia;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Just enough MediaWiki template parsing for match data: balanced {{...}} blocks and arguments split at the top
 * level, so nested templates (substitutions, abbreviations) stay inside their argument.
 */
public final class Wikitext {

    private static final Pattern COMMENT = Pattern.compile("<!--.*?(-->|$)", Pattern.DOTALL);

    private Wikitext() {
    }

    /** A balanced block and where it starts in the text. */
    public record Block(int start, int end, String text) {
    }

    /** A parsed template: its name, positional arguments in order, and named arguments in order. */
    public record Template(String name, List<String> positional, Map<String, String> named) {

        public String get(String key) {
            return named.get(key);
        }

        public String getOrEmpty(String key) {
            String v = named.get(key);
            return v == null ? "" : v;
        }
    }

    /** Removes wiki comments, including an unclosed one at the end. */
    public static String stripComments(String text) {
        return COMMENT.matcher(text).replaceAll("");
    }

    /**
     * Every balanced {{...}} block whose text starts with {@code opener}, at any depth. When {@code exactName} is
     * true, the opener must be followed by something that ends the template name ({@code |}, {@code }}} or
     * whitespace), so "{{Match" doesn't also match "{{Matchlist".
     */
    public static List<Block> blocks(String text, String opener, boolean exactName) {
        List<Block> out = new ArrayList<>();
        int i = 0;
        while ((i = text.indexOf(opener, i)) >= 0) {
            int after = i + opener.length();
            boolean nameEnds = after >= text.length() || !Character.isLetterOrDigit(text.charAt(after));
            if (!exactName || nameEnds) {
                int end = balancedEnd(text, i);
                if (end > i) {
                    out.add(new Block(i, end, text.substring(i, end)));
                }
            }
            i = after;
        }
        return out;
    }

    /** End index (exclusive) of the balanced {{...}} starting at {@code start}, or -1 if it never closes. */
    static int balancedEnd(String text, int start) {
        int depth = 0;
        int j = start;
        while (j < text.length() - 1) {
            if (text.startsWith("{{", j)) {
                depth++;
                j += 2;
            } else if (text.startsWith("}}", j)) {
                depth--;
                j += 2;
                if (depth == 0) {
                    return j;
                }
            } else {
                j++;
            }
        }
        return -1;
    }

    /** Splits on '|' outside nested {{...}} and [[...]], trimming each part. */
    public static List<String> splitTopLevel(String inner) {
        List<String> parts = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < inner.length(); i++) {
            if (inner.startsWith("{{", i) || inner.startsWith("[[", i)) {
                depth++;
                cur.append(inner, i, i + 2);
                i++;
            } else if (inner.startsWith("}}", i) || inner.startsWith("]]", i)) {
                depth--;
                cur.append(inner, i, i + 2);
                i++;
            } else if (inner.charAt(i) == '|' && depth == 0) {
                parts.add(cur.toString().trim());
                cur.setLength(0);
            } else {
                cur.append(inner.charAt(i));
            }
        }
        parts.add(cur.toString().trim());
        return parts;
    }

    /** Parses one balanced {{...}} block. Arguments with a top-level '=' are named. */
    public static Template parse(String block) {
        if (!block.startsWith("{{") || !block.endsWith("}}")) {
            throw new IllegalArgumentException("Not a template: " + block);
        }
        List<String> parts = splitTopLevel(block.substring(2, block.length() - 2));
        List<String> positional = new ArrayList<>();
        Map<String, String> named = new LinkedHashMap<>();
        for (String part : parts.subList(1, parts.size())) {
            int eq = topLevelEquals(part);
            if (eq >= 0) {
                named.put(part.substring(0, eq).trim(), part.substring(eq + 1).trim());
            } else {
                positional.add(part);
            }
        }
        return new Template(parts.get(0).trim(), positional, named);
    }

    private static int topLevelEquals(String part) {
        int depth = 0;
        for (int i = 0; i < part.length(); i++) {
            if (part.startsWith("{{", i) || part.startsWith("[[", i)) {
                depth++;
                i++;
            } else if (part.startsWith("}}", i) || part.startsWith("]]", i)) {
                depth--;
                i++;
            } else if (part.charAt(i) == '=' && depth == 0) {
                return i;
            }
        }
        return -1;
    }

    /** True if the value is itself a template named exactly {@code name}. */
    public static boolean isTemplate(String value, String name) {
        if (!value.startsWith("{{" + name)) {
            return false;
        }
        int after = 2 + name.length();
        return after < value.length() && !Character.isLetterOrDigit(value.charAt(after));
    }
}
