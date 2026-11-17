package io.github.arsenihv.cs2ql.ingest.strength;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord.MapRecord;
import io.github.arsenihv.cs2ql.ingest.strength.Elo.Params;
import io.github.arsenihv.cs2ql.ingest.strength.Elo.Rating;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EloTest {

    private static final Params PLAIN = new Params(32, 1, 0, 0, 2);
    private static final Map<String, String> TIERS = Map.of("Cup", "B", "Major", "S", "Open", "C");

    /** A BO3 that teamA wins 2-0 (aWins) or loses 0-2. */
    private static SeriesRecord bo3(String id, int day, String event, String a, String b, boolean aWins) {
        String w = aWins ? a : b;
        return new SeriesRecord(id, event, LocalDate.of(2025, 1, day), null, "bo3", a, b, aWins ? 2 : 0, aWins ? 0 : 2, w,
                List.of(new MapRecord(1, "Mirage", true, false, w, 13, 5),
                        new MapRecord(2, "Nuke", true, false, w, 13, 7),
                        new MapRecord(3, "Inferno", false, true, null, null, null)));
    }

    private static Rating rating(List<Rating> ratings, String id, String team) {
        return ratings.stream().filter(r -> r.sourceId().equals(id) && r.team().equals(team)).findFirst().orElseThrow();
    }

    @Test
    void equalTeamsAreFiftyFiftyAndTheWinnerGainsWhatTheLoserLoses() {
        List<SeriesRecord> s = List.of(bo3("1", 1, "Cup", "A", "B", true), bo3("2", 2, "Cup", "A", "B", true));
        List<Rating> r = Elo.compute(s, TIERS, PLAIN).ratings();
        assertEquals(0.5, Elo.mapWinProbability(1500, 1500), 1e-12);
        assertEquals(1500 + 2 * 32 * 0.5, rating(r, "2", "A").before(), 1e-9);  // two maps at p = 0.5
        assertEquals(1500 - 2 * 32 * 0.5, rating(r, "2", "B").before(), 1e-9);
        assertEquals(2, rating(r, "2", "A").mapsBefore());  // the unplayed decider doesn't count
    }

    @Test
    void aSeriesRatingNeverDependsOnItsOwnOrLaterResults() {
        List<SeriesRecord> base = new ArrayList<>(List.of(
                bo3("1", 1, "Cup", "A", "B", true), bo3("2", 2, "Cup", "A", "C", true), bo3("3", 3, "Cup", "B", "C", false)));
        List<SeriesRecord> flipped = new ArrayList<>(base);
        flipped.set(1, bo3("2", 2, "Cup", "A", "C", false));  // flip series 2's own result
        flipped.set(2, bo3("3", 3, "Cup", "B", "C", true));   // and a later one
        List<Rating> r1 = Elo.compute(base, TIERS, PLAIN).ratings();
        List<Rating> r2 = Elo.compute(flipped, TIERS, PLAIN).ratings();
        assertEquals(rating(r1, "2", "A").before(), rating(r2, "2", "A").before(), 0);
        assertEquals(rating(r1, "2", "C").before(), rating(r2, "2", "C").before(), 0);
    }

    @Test
    void startsByTheTierOfTheFirstEventAndMovesFasterWhenNew() {
        Params p = new Params(32, 2, 4, 100, 2);
        List<Rating> r = Elo.compute(List.of(bo3("1", 1, "Major", "S1", "S2", true), bo3("2", 1, "Open", "C1", "C2", true),
                bo3("3", 2, "Major", "S1", "S2", true)), TIERS, p).ratings();
        assertEquals(1650, rating(r, "1", "S1").before(), 1e-9);
        assertEquals(1350, rating(r, "2", "C1").before(), 1e-9);
        assertEquals(1650 + 2 * 64 * 0.5, rating(r, "3", "S1").before(), 1e-9);  // K doubled for a new team
    }

    @Test
    void predictionsAreEstablishedOnlyOnceBothTeamsHaveEnoughMaps() {
        List<Elo.Prediction> preds = Elo.compute(List.of(bo3("1", 1, "Cup", "A", "B", true), bo3("2", 2, "Cup", "A", "B", false)),
                TIERS, PLAIN).predictions();
        assertEquals(4, preds.size());
        assertFalse(preds.get(0).established());
        assertTrue(preds.get(2).established());  // both have 2 maps after series 1, and the threshold is 2
    }

    @Test
    void calibrationOfACoinFlipIsLnTwo() {
        List<Elo.Prediction> coin = List.of(new Elo.Prediction(null, null, 0.5, true, true),
                new Elo.Prediction(null, null, 0.5, false, true));
        Calibration.Summary s = Calibration.of(coin);
        assertEquals(Math.log(2), s.logLoss(), 1e-12);
        assertEquals(0.25, s.brier(), 1e-12);
        assertEquals(1, s.bins().size());
        assertEquals(0.5, s.bins().get(0).observed(), 1e-12);
    }
}
