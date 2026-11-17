package io.github.arsenihv.cs2ql.ingest.liquipedia;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.ingest.liquipedia.RawMatch.MapSlot;
import io.github.arsenihv.cs2ql.ingest.liquipedia.RawMatch.Opponent;
import io.github.arsenihv.cs2ql.ingest.liquipedia.RawMatch.Status;
import io.github.arsenihv.cs2ql.ingest.liquipedia.SeriesBuilder.Accepted;
import io.github.arsenihv.cs2ql.ingest.liquipedia.SeriesBuilder.Rejected;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SeriesBuilderTest {

    private static final Map<String, String> PAGES = Map.of("a", "Alpha", "b", "Bravo", "a2", "Alpha");
    private final SeriesBuilder builder = new SeriesBuilder(MatchTimeTest.ZONES,
            (code, t) -> Optional.ofNullable(PAGES.get(code)).map(p -> new TeamResolver.Team(p, p)));

    private static MapSlot played(int n, String name, int a, int b) {
        return new MapSlot(n, name, Status.PLAYED, a, b);
    }

    private static MapSlot skipped(int n, String name) {
        return new MapSlot(n, name, Status.SKIPPED, null, null);
    }

    private static RawMatch match(List<MapSlot> maps, String codeA, String codeB) {
        return new RawMatch("p", "id", "March 1, 2025 - 18:00 {{Abbr/CET}}", true,
                List.of(new Opponent("TeamOpponent", codeA, null), new Opponent("TeamOpponent", codeB, null)), maps);
    }

    private SeriesBuilder.Outcome build(List<MapSlot> maps) {
        return builder.build(match(maps, "a", "b"), "Cup");
    }

    private String reason(SeriesBuilder.Outcome o) {
        return assertInstanceOf(Rejected.class, o).reason();
    }

    @Test
    void acceptsABo3TwoNilAndKeepsTheUnplayedDecider() {
        SeriesRecord s = assertInstanceOf(Accepted.class,
                build(List.of(played(1, "Mirage", 13, 7), played(2, "Nuke", 13, 11), skipped(3, "Inferno")))).series();
        assertEquals("bo3", s.format());
        assertEquals("Alpha", s.winner());
        assertEquals(2, s.mapsA());
        assertEquals(0, s.mapsB());
        assertEquals(3, s.maps().size());
        assertFalse(s.maps().get(2).played());
        assertTrue(s.maps().get(2).decider());
        assertEquals(java.time.LocalDate.of(2025, 3, 1), s.playedOn());
    }

    @Test
    void acceptsABo1AndABo5ThatWentTheDistance() {
        assertEquals("bo1", assertInstanceOf(Accepted.class, build(List.of(played(1, "Mirage", 9, 13)))).series().format());
        SeriesRecord bo5 = assertInstanceOf(Accepted.class, build(List.of(played(1, "Ancient", 13, 1), played(2, "Nuke", 1, 13),
                played(3, "Mirage", 13, 1), played(4, "Inferno", 1, 13), played(5, "Anubis", 16, 14)))).series();
        assertEquals("bo5", bo5.format());
        assertEquals(3, bo5.mapsA());
        assertTrue(bo5.maps().get(4).decider());
    }

    @Test
    void rejectsAmbiguousTwoSlotMatches() {
        assertEquals("format unclear (2 map slots)", reason(build(List.of(played(1, "Ancient", 13, 1), played(2, "Nuke", 13, 1)))));
    }

    @Test
    void rejectsImpossibleOrIncompleteSeries() {
        assertEquals("map played after the series was decided", reason(build(List.of(
                played(1, "Ancient", 13, 1), played(2, "Nuke", 13, 1), played(3, "Mirage", 13, 1)))));
        assertEquals("series not decided", reason(build(List.of(
                played(1, "Ancient", 13, 1), played(2, "Nuke", 1, 13), skipped(3, "Mirage")))));
        assertEquals("played map after an unplayed one", reason(build(List.of(
                played(1, "Ancient", 13, 1), skipped(2, "Nuke"), played(3, "Mirage", 13, 1)))));
        assertEquals("map without a winner", reason(build(List.of(played(1, "Ancient", 12, 12)))));
        assertEquals("map without name or rounds", reason(build(List.of(new MapSlot(1, "Ancient", Status.PLAYED, null, null)))));
    }

    @Test
    void rejectsForfeitsTeamProblemsAndOneVersusOne() {
        List<Opponent> forfeit = List.of(new Opponent("TeamOpponent", "a", null), new Opponent("TeamOpponent", "b", "FF"));
        assertEquals("forfeit", reason(builder.build(new RawMatch("p", "id", "2025-03-01", true, forfeit, List.of()), "Cup")));
        assertEquals("same team on both sides", reason(builder.build(match(List.of(played(1, "Ancient", 13, 1)), "a", "a2"), "Cup")));
        assertEquals("team code unresolved", reason(builder.build(match(List.of(played(1, "Ancient", 13, 1)), "a", "zz"), "Cup")));
        assertEquals("team missing or placeholder", reason(builder.build(match(List.of(played(1, "Ancient", 13, 1)), "a", "tbd"), "Cup")));
        List<Opponent> solo = new ArrayList<>(List.of(new Opponent("SoloOpponent", "x", null), new Opponent("SoloOpponent", "y", null)));
        assertEquals("not a team match (SoloOpponent)",
                reason(builder.build(new RawMatch("p", "id", "2025-03-01", true, solo, List.of(played(1, "Ancient", 13, 1))), "Cup")));
    }

    @Test
    void canonicalisesMapNamesAndRejectsDefaultAndNonPoolMaps() {
        SeriesRecord s = assertInstanceOf(Accepted.class, build(List.of(played(1, "Dust 2", 13, 5)))).series();
        assertEquals("Dust2", s.maps().get(0).name());
        assertEquals("default or advantage map", reason(build(List.of(
                new MapSlot(1, "Default", Status.PLAYED, null, null), played(2, "Mirage", 13, 2), skipped(3, "Nuke")))));
        assertEquals("map without name or rounds", reason(build(List.of(new MapSlot(1, "Unknown", Status.PLAYED, 13, 2)))));
        assertEquals("map outside the competitive pool", reason(build(List.of(played(1, "aim_map", 16, 3)))));
    }

    @Test
    void rejectsSeriesWithAForfeitedOrOverturnedMapEvenWhenHalvesSaySomethingElse() {
        // Shaped like an overturned map: the halves give 13-10, but the score says FF/W.
        MapSlot overturned = new MapSlot(1, "Ancient", Status.PLAYED, null, null, true);
        assertEquals("map forfeited or overturned (W/FF score)", reason(build(List.of(
                overturned, played(2, "Nuke", 13, 7), played(3, "Mirage", 6, 13)))));
    }

    @Test
    void rejectsMatchesWithoutAUsableDate() {
        RawMatch m = new RawMatch("p", "id", "TBD", true, match(List.of(), "a", "b").opponents(), List.of(played(1, "Ancient", 13, 1)));
        assertEquals("no usable date", reason(builder.build(m, "Cup")));
    }
}
