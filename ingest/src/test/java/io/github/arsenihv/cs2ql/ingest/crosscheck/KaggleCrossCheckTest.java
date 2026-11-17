package io.github.arsenihv.cs2ql.ingest.crosscheck;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.arsenihv.cs2ql.ingest.crosscheck.KaggleSeries.KaggleMap;
import io.github.arsenihv.cs2ql.ingest.load.Dataset;
import io.github.arsenihv.cs2ql.ingest.load.Dataset.Alias;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord.MapRecord;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class KaggleCrossCheckTest {

    private static final LocalDate D = LocalDate.of(2025, 5, 1);

    private static Dataset liquipedia(SeriesRecord... series) {
        TreeMap<String, List<Alias>> teams = new TreeMap<>();
        teams.put("Team Liquid", List.of(new Alias("Team Liquid", D, D), new Alias("tl", D, D)));
        teams.put("Natus Vincere", List.of(new Alias("NAVI", D, D)));
        teams.put("Astralis", List.of(new Alias("Astralis", D, D)));
        return new Dataset("liquipedia", new TreeMap<>(), teams, List.of(series), List.of(), new TreeMap<>(),
                Map.of(), List.of());
    }

    /** Liquipedia BO3 Team Liquid vs Natus Vincere: Mirage 13-7 (TL), Nuke 9-13 (NAVI), Inferno 13-11 (TL). */
    private static SeriesRecord lp(String id, LocalDate date) {
        return new SeriesRecord(id, "Cup", date, null, "bo3", "Team Liquid", "Natus Vincere", 2, 1, "Team Liquid", List.of(
                new MapRecord(1, "Mirage", true, false, "Team Liquid", 13, 7),
                new MapRecord(2, "Nuke", true, false, "Natus Vincere", 9, 13),
                new MapRecord(3, "Inferno", true, true, "Team Liquid", 13, 11)));
    }

    private static KaggleSeries kaggle(String team1, String team2, List<KaggleMap> maps, LocalDate date) {
        return new KaggleSeries("k1", date, "Cup", "bo3", team1, team2, maps, 1);
    }

    private static List<KaggleMap> maps(String first, int a, int b, String firstWinner, String second, int c, int d,
                                        String secondWinner, String third, int e, int f, String thirdWinner) {
        return List.of(new KaggleMap(first, a, b, firstWinner), new KaggleMap(second, c, d, secondWinner),
                new KaggleMap(third, e, f, thirdWinner));
    }

    @Test
    void normalisesTeamNames() {
        assertEquals("liquid", KaggleCrossCheck.norm("Team Liquid"));
        assertEquals("b8", KaggleCrossCheck.norm("B8 Esports"));
        assertEquals("natusvincere", KaggleCrossCheck.norm("Natus Vincere"));
        assertEquals("turowzgorzelec", KaggleCrossCheck.norm("Turów Zgorzelec Esport"));
    }

    @Test
    void joinsWithoutTeamNamesThenComparesTeamsOrderAndWinners() {
        // Same series, but Kaggle swapped maps 1 and 2, which leaves NAVI winning map 1 and TL winning 2 and 3.
        KaggleSeries k = kaggle("Team Liquid", "NAVI", maps("Nuke", 9, 13, "NAVI", "Mirage", 13, 7, "Team Liquid",
                "Inferno", 13, 11, "Team Liquid"), D.plusDays(1));
        KaggleCrossCheck.Result r = KaggleCrossCheck.run(liquipedia(lp("x", D)), List.of(k));
        assertEquals(1, r.count(KaggleCrossCheck.JOINED));
        assertEquals(1, r.count(KaggleCrossCheck.ORDER_DIFFERS));
        assertEquals(0, r.count(KaggleCrossCheck.TEAMS_DIFFER));
        assertEquals(0, r.count(KaggleCrossCheck.WINNER_DIFFERS));
    }

    @Test
    void flagsImpossibleKaggleOrdersThatLiquipediaGetsRight() {
        KaggleSeries k = kaggle("Team Liquid", "NAVI", maps("Mirage", 13, 7, "Team Liquid", "Inferno", 13, 11, "Team Liquid",
                "Nuke", 9, 13, "NAVI"), D);
        KaggleCrossCheck.Result r = KaggleCrossCheck.run(liquipedia(lp("x", D)), List.of(k));
        assertEquals(1, r.count(KaggleCrossCheck.KAGGLE_IMPOSSIBLE));
        assertEquals(1, r.count(KaggleCrossCheck.KAGGLE_IMPOSSIBLE_FIXED));
    }

    @Test
    void separatesScoreDisagreementsFromMissingSeries() {
        KaggleSeries scores = kaggle("Team Liquid", "NAVI", maps("Mirage", 13, 9, "Team Liquid", "Nuke", 9, 13, "NAVI",
                "Inferno", 13, 11, "Team Liquid"), D);
        KaggleSeries missing = kaggle("Astralis", "NAVI", maps("Ancient", 13, 2, "Astralis", "Anubis", 2, 13, "NAVI",
                "Train", 13, 2, "Astralis"), D);
        KaggleCrossCheck.Result r = KaggleCrossCheck.run(liquipedia(lp("x", D)), List.of(scores, missing));
        assertEquals(1, r.count(KaggleCrossCheck.SCORES_DIFFER));
        assertEquals(1, r.count(KaggleCrossCheck.NOT_FOUND));
        assertEquals(1, r.count(KaggleCrossCheck.LIQUIPEDIA_ONLY));
    }

    @Test
    void reportsTeamNameMismatchesOnAnExactScoreJoin() {
        KaggleSeries k = kaggle("Astralis", "NAVI", maps("Mirage", 13, 7, "Astralis", "Nuke", 9, 13, "NAVI",
                "Inferno", 13, 11, "Astralis"), D);
        KaggleCrossCheck.Result r = KaggleCrossCheck.run(liquipedia(lp("x", D)), List.of(k));
        assertEquals(1, r.count(KaggleCrossCheck.TEAMS_DIFFER));
    }
}
