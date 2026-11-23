package io.github.arsenihv.cs2ql.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.core.Compiler;
import io.github.arsenihv.cs2ql.core.Format;
import io.github.arsenihv.cs2ql.core.TestCatalogs;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The baseline model against the checks in docs/language.md ("Baselines"). Team 1 is A, team 2 is B. */
class ScenarioModelTest {

    private static ScenarioModel model(String query) {
        Compiler.Compilation c = Compiler.compile(query, TestCatalogs.full());
        assertTrue(c.ok(), () -> query + " -> " + c.errors());
        return c.model();
    }

    private static ScenarioModel.Row row(Format f, String seq, Object... inputs) {
        return row(f, seq, null, inputs);
    }

    private static ScenarioModel.Row row(Format f, String seq, Integer map, Object... inputs) {
        Map<String, Object> in = new HashMap<>();
        for (int i = 0; i < inputs.length; i++) {
            in.put("bx" + (i + 1), inputs[i]);
        }
        return new ScenarioModel.Row(1, 2, f, seq, map, null, null, in);
    }

    @Test
    void sequencesPerFormat() {
        assertEquals(List.of("A", "B"), ScenarioModel.sequences(Format.BO1));
        assertEquals(List.of("AA", "ABA", "ABB", "BAA", "BAB", "BB"), ScenarioModel.sequences(Format.BO3));
        assertEquals(20, ScenarioModel.sequences(Format.BO5).size());
        double total = ScenarioModel.sequences(Format.BO5).stream()
                .mapToDouble(s -> ScenarioModel.probability(s, 0.37)).sum();
        assertEquals(1, total, 1e-12);
    }

    @Test
    void mapOneWinnerWinsTheSeries() {
        ScenarioModel q02 = model("series bo3 measure winner = map[1].winner");
        assertEquals(0.75, q02.conditional(row(Format.BO3, "ABB"), 0.5), 1e-12);
        ScenarioModel q16 = model("series bo5 measure winner = map[1].winner");
        assertEquals(11.0 / 16, q16.conditional(row(Format.BO5, "AAA"), 0.5), 1e-12);
    }

    @Test
    void conditioningOnTheScoreInWhere() {
        ScenarioModel q01 = model("series bo3 where score = 2-1 and date >= 2025-03-01 measure winner = map[1].winner");
        assertEquals(1, q01.inputs().size(), q01.toString());  // the date test, fixed per row
        assertEquals(0.5, q01.conditional(row(Format.BO3, "ABA", true), 0.5), 1e-12);
        assertEquals(Boolean.FALSE, q01.actualMeasure(row(Format.BO3, "ABB", true)));
        assertNull(q01.actualMeasure(row(Format.BO3, "AA", true)));  // where fails on 2-0
    }

    @Test
    void deciderNeededHalfTheTime() {
        ScenarioModel m = model("series bo3 measure maps_played = 3");
        assertEquals(0.5, m.conditional(row(Format.BO3, "AA"), 0.5), 1e-12);
    }

    @Test
    void strataHoldTheMeasuredTeamWhenResultsChooseIt() {
        ScenarioModel m = model("series bo3 measure winner = map[1].winner control strength");
        double p = 0.3;  // team A is the underdog
        // Averaged over who wins map 1: p(1 − (1−p)²) + (1−p)(1 − p²).
        double overall = p * (1 - (1 - p) * (1 - p)) + (1 - p) * (1 - p * p);
        assertEquals(overall, m.conditional(row(Format.BO3, "ABB"), p), 1e-12);
        // A stratum by the map 1 winner's gap: A won map 1, so A's chance of one more map, 1 − (1−p)².
        assertEquals(1 - (1 - p) * (1 - p), m.conditionalOnMeasuredTeam(row(Format.BO3, "ABB"), p), 1e-12);
        assertEquals(1 - p * p, m.conditionalOnMeasuredTeam(row(Format.BO3, "BAB"), p), 1e-12);
        // With a fixed measured team, holding it changes nothing.
        ScenarioModel any = model("series bo3 pov t = any measure winner = t control strength");
        assertEquals(any.conditional(row(Format.BO3, "BB", 1L), p),
                any.conditionalOnMeasuredTeam(row(Format.BO3, "BB", 1L), p), 1e-12);
    }

    @Test
    void strengthGivesTheBo3Formula() {
        ScenarioModel m = model("series bo3 pov t = any measure winner = t control strength");
        double p = 0.6;
        // t is team A (input bx1 = 1): p²(3 − 2p).
        assertEquals(p * p * (3 - 2 * p), m.conditional(row(Format.BO3, "BB", 1L), p), 1e-12);
        // t is team B: the same formula with 1 − p.
        double q = 1 - p;
        assertEquals(q * q * (3 - 2 * q), m.conditional(row(Format.BO3, "BB", 2L), p), 1e-12);
    }

    @Test
    void mapTwoWinnerWinsTheDeciderWithProbabilityP() {
        // Q12: given 2-1, the decider is one more map.
        ScenarioModel m = model("series bo3 pov t = map[2].winner where score = 2-1 measure map[3].winner = t "
                + "control strength");
        assertTrue(m.inputs().isEmpty(), m.toString());
        assertEquals(0.7, m.conditional(row(Format.BO3, "ABA"), 0.3), 1e-12);  // t = B, who wins a map 70%
        assertEquals(0.3, m.conditional(row(Format.BO3, "BAB"), 0.3), 1e-12);  // t = A
        // Under the coin flip it's a half either way.
        assertEquals(0.5, m.conditional(row(Format.BO3, "BAB"), 0.5), 1e-12);
    }

    @Test
    void outcomeDependentGroupKeysAreConditionedOn() {
        ScenarioModel m = model("series bo3 measure winner = map[1].winner group by score");
        assertEquals(1, m.conditional(row(Format.BO3, "AA"), 0.5), 1e-12);
        assertEquals(0.5, m.conditional(row(Format.BO3, "ABA"), 0.5), 1e-12);
    }

    @Test
    void patternsOverMapResults() {
        ScenarioModel m = model("series bo3 pov t = any measure maps(t) ~ \"LWW\"");
        assertEquals(0.125, m.conditional(row(Format.BO3, "AA", 1L), 0.5), 1e-12);
    }

    @Test
    void mapsGrainConditionsOnTheMapBeingPlayed() {
        ScenarioModel m = model("maps bo3 pov t = any measure winner = t");
        assertEquals(0.5, m.conditional(row(Format.BO3, "ABA", 3, 1L), 0.5), 1e-12);
        ScenarioModel decider = model("maps bo3 where decider measure winner = series.winner");
        // A decider's winner always wins the series.
        assertEquals(1, decider.conditional(row(Format.BO3, "ABA", 3), 0.5), 1e-12);
    }

    @Test
    void mapFieldsAreUndefinedWhenTheMapIsNotPlayed() {
        ScenarioModel m = model("series bo3 where score = 2-1 and map[3].name = Nuke measure winner = map[1].winner");
        assertEquals(1, m.inputs().size(), m.toString());
        assertEquals(0.5, m.conditional(row(Format.BO3, "BAB", "Nuke"), 0.5), 1e-12);
    }

    @Test
    void noBaselineWhenTheMeasureIsFixedOrUnmodelled() {
        assertFalse(model("series pov t = any measure prev(t).won").hasBaseline());
        assertTrue(model("series pov t = any measure prev(t).won").noBaseline().contains("doesn't depend"));
        assertFalse(model("series measure count").hasBaseline());
        assertFalse(model("series measure avg maps_played").hasBaseline());
        ScenarioModel history = model("series pov t = winner measure streak(t) > 0");
        assertFalse(history.hasBaseline());
        assertTrue(history.noBaseline().contains("streak"), history.noBaseline());
    }

    @Test
    void measuredTeamForStrata() {
        ScenarioModel m = model("series bo3 pov t = any measure winner = t control strength");
        assertEquals(2L, m.measuredTeam(row(Format.BO3, "AA", 2L)));
        assertNull(model("series bo3 measure winner = Vitality control strength")
                .measuredTeam(new ScenarioModel.Row(3, 4, Format.BO3, "AA", null, null, null, Map.of())));
    }
}
