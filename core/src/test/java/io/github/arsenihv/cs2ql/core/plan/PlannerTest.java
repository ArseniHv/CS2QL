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

/** Milestone 4: every example plans, and only {@code control strength} still stops at E901. */
class PlannerTest {

    private static List<String> codes(List<Diagnostic> ds) {
        return ds.stream().map(Diagnostic::code).toList();
    }

    @Test
    void everyExamplePlansExceptControlStrength() {
        for (Map.Entry<String, String> e : ExamplesFile.queries().entrySet()) {
            Compiler.Compilation c = Compiler.compile(e.getValue(), TestCatalogs.full());
            if (e.getValue().contains("control strength")) {
                assertEquals(List.of("E901"), codes(c.errors()), e.getKey());
                assertTrue(c.errors().get(0).message().contains("control strength"), e.getKey());
            } else {
                assertTrue(c.ok(), () -> e.getKey() + " -> " + c.errors());
            }
        }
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
