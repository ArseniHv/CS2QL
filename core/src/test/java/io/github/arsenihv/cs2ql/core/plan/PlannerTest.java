package io.github.arsenihv.cs2ql.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.core.Compiler;
import io.github.arsenihv.cs2ql.core.Diagnostic;
import io.github.arsenihv.cs2ql.core.ExamplesFile;
import io.github.arsenihv.cs2ql.core.TestCatalogs;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Every example plans, {@code control strength} included (E901 is gone since Milestone 5). */
class PlannerTest {

    private static List<String> codes(List<Diagnostic> ds) {
        return ds.stream().map(Diagnostic::code).toList();
    }

    @Test
    void everyExamplePlans() {
        for (Map.Entry<String, String> e : ExamplesFile.queries().entrySet()) {
            Compiler.Compilation c = Compiler.compile(e.getValue(), TestCatalogs.full());
            assertTrue(c.ok(), () -> e.getKey() + " -> " + c.errors());
        }
    }

    @Test
    void controlStrengthExcludesRowsWithoutRatingsAndKeepsTheShownSqlFreeOfModelColumns() {
        Compiler.Compilation c = Compiler.compile("series bo3 pov t = any measure winner = t control strength",
                TestCatalogs.full());
        assertTrue(c.ok(), () -> c.errors().toString());
        assertTrue(c.sql().text().contains("ra.rating_before - rb.rating_before AS elo_gap"), c.sql().text());
        assertTrue(c.sql().text().contains("WHEN elo_gap IS NULL THEN 'no rating'"), c.sql().text());
        assertFalse(c.sql().text().contains("model_"), c.sql().text());
        assertTrue(c.sql().rows().text().contains("ra.rating_before AS model_elo_a"), c.sql().rows().text());
        assertTrue(c.sql().rows().text().endsWith("ORDER BY series_id, t"), c.sql().rows().text());
    }

    @Test
    void baselineInputsAreComputedOnlyInThePerRowQuery() {
        Compiler.Compilation c = Compiler.compile("series bo3 pov t = map[1].picker where score = 2-1 "
                + "measure winner = t", TestCatalogs.full());
        assertTrue(c.ok(), () -> c.errors().toString());
        assertTrue(c.model().hasBaseline(), c.model().toString());
        assertEquals(1, c.model().inputs().size());  // t, a fixed role
        assertTrue(c.sql().rows().text().contains("t AS bx1"), c.sql().rows().text());
        assertFalse(c.sql().text().contains("bx1"));
    }

    @Test
    void historyFunctionsWarnThatHistoryStartsWithTheDataset() {
        for (String q : List.of("series pov t = any where prev(t).won measure winner = t",
                "series pov t = any measure count group by streak(t) > 0",
                "series pov t = any where series(t, 3) ~ \"WWW\" measure winner = t")) {
            Compiler.Compilation c = Compiler.compile(q, TestCatalogs.full());
            assertTrue(c.ok(), () -> q + " -> " + c.errors());
            assertEquals(1, codes(c.warnings()).stream().filter("W110"::equals).count(), q);
        }
        Compiler.Compilation plain = Compiler.compile("series pov t = winner measure map[1].winner = t",
                TestCatalogs.full());
        assertFalse(codes(plain.warnings()).contains("W110"));
    }

    @Test
    void patternsAreBoundAnchoredNeverInlined() {
        Compiler.Compilation c = Compiler.compile("series bo3 pov t = any where maps(t) ~ \"L(W|L)W\" measure count",
                TestCatalogs.full());
        assertTrue(c.ok(), () -> c.errors().toString());
        assertTrue(c.sql().text().contains("maps_t ~ $1"), c.sql().text());
        assertFalse(c.sql().text().contains("LWW"));
        assertEquals("^(L(W|L)W)$", c.sql().params().get(0).value());
    }

    @Test
    void historyIsJoinedOncePerTeamAndWindowsAreShared() {
        Compiler.Compilation c = Compiler.compile("series pov t = any where series(t, 5) ~ \"L*W?L*\" and "
                + "series(opponent(t), 5) ~ \"W+\" and prev(t).won measure winner = t", TestCatalogs.full());
        assertTrue(c.ok(), () -> c.errors().toString());
        String sql = c.sql().text();
        assertTrue(sql.contains("LEFT JOIN history h1 ON h1.series_id = s.id AND h1.team_id = pov.t"), sql);
        assertTrue(sql.contains("LEFT JOIN history h2"), sql);
        assertFalse(sql.contains("history h3"), sql);
        assertEquals(1, sql.split("ROWS BETWEEN 5 PRECEDING", -1).length - 1, sql);
    }

    @Test
    void aPovVariableNamedLikeAnInternalColumnIsRenamed() {
        Compiler.Compilation c = Compiler.compile("series pov k = winner measure map[1].winner = k", TestCatalogs.full());
        assertTrue(c.ok(), () -> c.errors().toString());
        assertTrue(c.sql().text().contains("AS pov(pov_k)"), c.sql().text());
    }
}
