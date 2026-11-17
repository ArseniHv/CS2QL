package io.github.arsenihv.cs2ql.core.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.core.TestCatalogs;
import org.junit.jupiter.api.Test;

class CanonicalTest {

    private static CheckedQuery check(String text) {
        Analyzer.Analysis a = AnalyzerTest.analyze(text, TestCatalogs.liquipedia());
        assertTrue(a.errors().isEmpty(), () -> a.errors().toString());
        return a.query();
    }

    @Test
    void layoutCaseCommentsAndAliasesDontChangeTheHash() {
        CheckedQuery a = check("series bo3 where score = 2-1 and date >= 2025-03-01\nmeasure winner = map[1].winner");
        CheckedQuery b = check("""
                # original example (a)
                SERIES   BO3
                WHERE (score = 2-1) AND Date >= 2025-03-01
                MEASURE Winner = MAP[1].Winner   # map 1 winner
                """);
        assertEquals("series bo3\nwhere score = 2-1 and date >= 2025-03-01\nmeasure winner = map[1].winner", a.canonical());
        assertEquals(a.canonical(), b.canonical());
        assertEquals(a.hash(), b.hash());
        assertTrue(a.hash().matches("sha256:[0-9a-f]{64}"), a.hash());
    }

    @Test
    void teamAliasesBecomeCanonicalNamesQuotedWhenNeeded() {
        CheckedQuery alias = check("series where teams = {navi, vit} measure winner = vit");
        CheckedQuery full = check("series where teams = {\"Natus Vincere\", \"Vitality\"} measure winner = Vitality");
        assertEquals("series\nwhere teams = {\"Natus Vincere\", Vitality}\nmeasure winner = Vitality", alias.canonical());
        assertEquals(alias.hash(), full.hash());
    }

    @Test
    void parenthesesStayOnlyWhereTheyMatter() {
        CheckedQuery q = check("series where (lan or tier = S) and not (year = 2025) measure count");
        assertEquals("series\nwhere (lan or tier = S) and not year = 2025\nmeasure count", q.canonical());
        assertNotEquals(q.hash(), check("series where lan or tier = S and not year = 2025 measure count").hash());
    }

    @Test
    void patternsAndTextStayAsWritten() {
        CheckedQuery q = check("series pov T = any where maps(T) ~ \"LWW\" and event contains \"Major\" measure count");
        assertEquals("series\npov t = any\nwhere maps(t) ~ \"LWW\" and event contains \"Major\"\nmeasure count", q.canonical());
    }

    @Test
    void groupKeysAreLabelledWithTheirCanonicalText() {
        CheckedQuery q = check("maps measure count group by Name, series.Winner = Winner");
        assertEquals("name", q.keys().get(0).label());
        assertEquals("series.winner = winner", q.keys().get(1).label());
    }
}
