package io.github.arsenihv.cs2ql.core.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.core.Diagnostic;
import io.github.arsenihv.cs2ql.core.ExamplesFile;
import io.github.arsenihv.cs2ql.core.TestCatalogs;
import io.github.arsenihv.cs2ql.core.parse.QueryParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * One query for each error site in semantic analysis that the other tests didn't reach (found with JaCoCo,
 * docs/verification.md). Each must give exactly one error, with the expected code, a message from that site, and
 * a position inside the query. A second test checks that every code in the docs/language.md table is tested
 * somewhere.
 */
class DiagnosticCoverageTest {

    /** Query, catalog, code, and a fragment of the message that identifies the error site. */
    record Case(String query, Catalog catalog, String code, String message) {
    }

    private static final Catalog LP = TestCatalogs.liquipedia();
    private static final Catalog FULL = TestCatalogs.full();

    static final List<Case> CASES = List.of(
            new Case("series pov t = picker measure winner = t", FULL, "E301", "`picker` as a role"),
            new Case("maps pov t = map[1].winner measure winner = t", LP, "E301", "`map[n]` roles"),
            new Case("series pov t = any where maps(t) = maps(t) measure count", LP, "E202", "compared with `~`"),
            new Case("series pov t = any where prev(t) = prev(t) measure count", LP, "E202", "isn't defined for"),
            new Case("series where winner in Vitality measure count", LP, "E201", "`in` needs a set"),
            new Case("series where format in {2, 3} measure count", LP, "E201", "can't be in a"),
            new Case("series where winner in {Vitality, {Spirit}} measure count", LP, "E205", "another set"),
            new Case("series where maps_played ~ \"WW\" measure count", LP, "E202", "`~` matches"),
            new Case("series where format contains \"bo\" measure count", LP, "E202", "`contains` works on text"),
            new Case("series where maps_played between 2 and 2025-01-01 measure count", LP, "E201",
                    "`between` needs both bounds"),
            new Case("series where winner between Vitality and Spirit measure count", LP, "E202",
                    "`between` isn't defined"),
            new Case("maps where series.foo = 1 measure count", LP, "E101", "Unknown series field"),
            new Case("series where series.format = bo3 measure count", LP, "E301", "only needed at maps grain"),
            new Case("series where foo.bar = 1 measure count", LP, "E101", "Unknown field `foo.bar`"),
            new Case("maps where score = 2-1 measure count", LP, "E301", "belongs to the series"),
            new Case("maps where map[1].winner = Vitality measure count", LP, "E301", "series-grain field"),
            new Case("series where map[1] = Vitality measure count", LP, "E101", "needs a field"),
            new Case("series measure map[1].foo = 1", LP, "E101", "Unknown map field"),
            new Case("series where veto[1].foo = ban measure count", FULL, "E101", "Unknown veto field"),
            new Case("series pov t = any measure avg rounds(t)", LP, "E301", "`rounds(t)` is a map field"),
            new Case("series pov t = any where foo(t) = 1 measure count", LP, "E101", "Unknown function"),
            new Case("series pov t = any where days_since(prev(t), prev(t)) <= 3 measure count", LP, "E201",
                    "takes one previous series"),
            new Case("series pov t = any where days_since(t) <= 3 measure count", LP, "E201",
                    "takes a previous series"),
            new Case("series pov t = any where streak(t, t) >= 1 measure count", LP, "E201", "takes one team"),
            new Case("series pov t = any where streak(t).foo = 1 measure count", LP, "E101", "has no fields"),
            new Case("series pov t = any where prev(t).foo measure count", LP, "E101", "of a previous series"),
            new Case("series where streak(3) >= 1 measure count", LP, "E201", "takes a team, not"),
            new Case("series where tier = Z measure count", LP, "E201", "isn't a tier"),
            new Case("series where format = bo7 measure count", LP, "E201", "isn't a format"),
            new Case("series where veto[1].action = foo measure count", FULL, "E201", "isn't a veto action"));

    /** W106 is documented, but no v1 dataset has a capability that covers only part of its range, so nothing gives it. */
    static final Set<String> NOT_GIVEN = Set.of("W106");

    @TestFactory
    Stream<DynamicTest> everyErrorSiteGivesItsCodeAtAPosition() {
        return CASES.stream().map(c -> DynamicTest.dynamicTest(c.code() + " " + c.message(), () -> {
            QueryParser.Result parsed = QueryParser.parse(c.query());
            assertTrue(parsed.errors().isEmpty(), () -> c.query() + " -> " + parsed.errors());
            List<Diagnostic> errors = Analyzer.analyze(parsed.query(), c.catalog()).errors();
            assertEquals(1, errors.size(), () -> c.query() + " -> " + errors);
            Diagnostic d = errors.get(0);
            assertEquals(c.code(), d.code(), () -> c.query() + " -> " + d);
            assertTrue(d.message().contains(c.message()), () -> c.query() + " -> " + d.message());
            assertTrue(d.span() != null && d.span().line() == 1 && d.span().column() >= 1
                    && d.span().column() <= c.query().length(), () -> c.query() + " -> " + d.span());
        }));
    }

    @Test
    void everyDocumentedCodeIsTested() throws IOException {
        Path root = Path.of(System.getProperty("cs2ql.root", "."));
        String language = Files.readString(root.resolve("docs/language.md"));
        Set<String> documented = new TreeSet<>();
        Matcher m = Pattern.compile("(?m)^\\| ([EW]\\d{3}) \\|").matcher(language);
        while (m.find()) {
            documented.add(m.group(1));
        }
        Set<String> tested = new TreeSet<>(NOT_GIVEN);
        CASES.forEach(c -> tested.add(c.code()));
        ExamplesFile.failing().forEach(f -> tested.addAll(f.codes()));
        // Codes the other tests check by name (W102, W103 and W107 in the engine property tests).
        for (String dir : List.of("core/src/test/java", "engine/src/test/java", "cli/src/test/java")) {
            try (Stream<Path> files = Files.walk(root.resolve(dir))) {
                for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                    if (file.getFileName().toString().equals("DiagnosticCoverageTest.java")) {
                        continue;
                    }
                    Matcher q = Pattern.compile("\"([EW]\\d{3})\"").matcher(Files.readString(file));
                    while (q.find()) {
                        tested.add(q.group(1));
                    }
                }
            }
        }
        List<String> missing = new ArrayList<>(documented);
        missing.removeAll(tested);
        assertTrue(documented.size() > 30, "the code table should parse");
        assertEquals(List.of(), missing, "documented codes no test checks");
    }
}
