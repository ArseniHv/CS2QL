package io.github.arsenihv.cs2ql.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The queries in docs/examples.md: Q01 to Q20, and G01 to G13 with the codes they must produce. */
public final class ExamplesFile {

    /** A query that must fail or warn, with every code its row names. */
    public record Failing(String id, String query, List<String> codes) {
    }

    public static final Path ROOT = Path.of(System.getProperty("cs2ql.root", ".."));

    private ExamplesFile() {
    }

    private static String markdown() {
        try {
            return Files.readString(ROOT.resolve("docs").resolve("examples.md"), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Q01 to Q20 by id, each the text of its cs2ql block. */
    public static Map<String, String> queries() {
        Map<String, String> out = new LinkedHashMap<>();
        Matcher m = Pattern.compile("(?ms)^### (Q\\d\\d): .*?$.*?```cs2ql\\n(.*?)```").matcher(markdown());
        while (m.find()) {
            out.put(m.group(1), m.group(2).strip());
        }
        return out;
    }

    public static List<Failing> failing() {
        List<Failing> out = new ArrayList<>();
        Matcher m = Pattern.compile("(?m)^\\| (G\\d\\d) \\| `([^`]*)`(.*)$").matcher(markdown());
        while (m.find()) {
            List<String> codes = new ArrayList<>();
            Matcher c = Pattern.compile("\\*\\*([EW]\\d{3})\\*\\*").matcher(m.group(3));
            while (c.find()) {
                codes.add(c.group(1));
            }
            out.add(new Failing(m.group(1), m.group(2), List.copyOf(codes)));
        }
        return out;
    }
}
