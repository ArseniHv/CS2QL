package io.github.arsenihv.cs2ql.core.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.core.Compiler;
import io.github.arsenihv.cs2ql.core.ExamplesFile;
import io.github.arsenihv.cs2ql.core.TestCatalogs;
import io.github.arsenihv.cs2ql.core.plan.Plan.Param;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * Golden SQL: the exact text "Show SQL" gives for each example Milestone 3 can run, plus a few queries that cover
 * exclusions and computed keys. A change to the generator shows up here as a diff to review. To accept new output,
 * run {@code gradlew.bat :core:test -PupdateGolden=true} and read the diff before committing.
 */
class GoldenSqlTest {

    /** Examples that need no roles, patterns, history or strength (PLAN.md, Milestone 3). */
    static final List<String> EXAMPLES = List.of("Q01", "Q02", "Q06", "Q16", "Q17", "Q19", "Q20");

    /** Extra cases: exclusions in where and measure, a computed group key, sets, text and ranges. */
    static final Map<String, String> EXTRA = Map.of(
            "X01_where_gap", "series bo3 where lan and tier in {S, A} measure winner = map[1].winner",
            "X02_computed_key", "series bo3 where score = 2-1 measure map[3].winner = winner group by map[1].winner = map[2].winner, lan",
            "X03_text_and_ranges", "maps bo3 where event contains \"Major\" and date between 2025-01-01 and 2025-12-31 and not decider measure avg margin",
            "X04_score_set", "series bo5 where score in {3-1, 3-2} and not Vitality in teams measure map[4].loser = loser");

    private static final Path DIR = ExamplesFile.ROOT.resolve("core/src/test/resources/golden");
    private static final boolean UPDATE = Boolean.parseBoolean(System.getProperty("cs2ql.updateGolden", "false"));

    static String render(String id, String query) {
        Compiler.Compilation c = Compiler.compile(query, TestCatalogs.liquipedia());
        assertTrue(c.ok(), () -> id + " -> " + c.errors());
        String params = c.sql().params().isEmpty() ? "none" : java.util.stream.IntStream.range(0, c.sql().params().size())
                .mapToObj(i -> {
                    Param p = c.sql().params().get(i);
                    return "$" + (i + 1) + " = " + p.value() + " (" + p.kind() + ")";
                }).collect(Collectors.joining(", "));
        List<String> header = new ArrayList<>();
        header.add("-- " + id);
        query.lines().forEach(l -> header.add("-- " + l));
        return String.join("\n", header) + "\n" + c.sql().text() + ";\n-- params: " + params + "\n";
    }

    @TestFactory
    Stream<DynamicTest> generatedSqlMatchesTheGoldenFiles() {
        Map<String, String> queries = ExamplesFile.queries();
        List<String[]> cases = new ArrayList<>();
        for (String id : EXAMPLES) {
            cases.add(new String[] {id, queries.get(id)});
        }
        EXTRA.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(e -> cases.add(new String[] {e.getKey(), e.getValue()}));
        return cases.stream().map(c -> DynamicTest.dynamicTest(c[0], () -> {
            String actual = render(c[0], c[1]);
            Path file = DIR.resolve(c[0] + ".sql");
            if (UPDATE) {
                Files.createDirectories(DIR);
                Files.writeString(file, actual, StandardCharsets.UTF_8);
            }
            assertTrue(Files.exists(file), () -> "No golden file " + file + "; run with -PupdateGolden=true");
            assertEquals(Files.readString(file, StandardCharsets.UTF_8), actual, c[0]);
        }));
    }

    @Test
    void executableSqlUsesQuestionMarksAndRepeatsSharedParameters() throws IOException {
        Compiler.Compilation c = Compiler.compile(ExamplesFile.queries().get("Q06"), TestCatalogs.liquipedia());
        assertTrue(c.ok());
        CompiledSql sql = c.sql();
        assertTrue(!sql.executable().contains("$"));
        // Vitality ($1) appears three times, Spirit ($2) twice, the date ($3) once.
        assertEquals(List.of(1, 2, 2, 1, "2025-01-01", 1),
                sql.executableParams().stream().map(v -> v instanceof java.time.LocalDate d ? (Object) d.toString() : v).toList());
    }
}
