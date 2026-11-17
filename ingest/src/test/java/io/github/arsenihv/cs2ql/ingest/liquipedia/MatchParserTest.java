package io.github.arsenihv.cs2ql.ingest.liquipedia;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.ingest.liquipedia.RawMatch.MapSlot;
import io.github.arsenihv.cs2ql.ingest.liquipedia.RawMatch.Status;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Hand-written wikitext in the shape Liquipedia uses; not copied from any page. */
class MatchParserTest {

    static final String PAGE = """
            {{Matchlist|id=AbCdEf1234|title=Group A
            |M1header=Opening
            |{{Match
                |opponent1={{TeamOpponent|alpha}}|opponent2={{TeamOpponent|bravo<!-- renamed -->}}
                |date=March 1, 2025 - 18:00 {{Abbr/CET}} |finished=true
                |map1={{Map|map=Mirage|finished=true|t1firstside=t|t1t=8|t1ct=5|t2t=5|t2ct=4}}
                |map2={{Map|map=Dust II|finished=true|t1t=6|t1ct=6|t2t=6|t2ct=6
                    |o1t1t=2|o1t1ct=2|o1t2t=1|o1t2ct=1}}
                |map3={{Map|map=Nuke|finished=skip}}
            }}
            |{{Match
                |opponent1={{TeamOpponent|charlie|substitutes={{PlayerSubstitutions|{{Substitution|in=x|out=y}}}}}}
                |opponent2={{TeamOpponent|delta|score=FF}}
                |date=Sept 3, 2025 |finished=true
            }}
            }}
            {{Bracket|Bracket/4|id=XyZ9876543
            |R1M1={{Match|opponent1={{TeamOpponent|template=echo}}|opponent2={{SoloOpponent|player}}
                |date=2025-04-02|finished=true|map1={{Map|map=Ancient|finished=true|score1=13|score2=9}}}}
            }}
            {{Match|opponent1={{TeamOpponent|foxtrot}}|opponent2={{TeamOpponent|golf}}|date=TBD}}
            """;

    @Test
    void findsEveryMatchWithAStableId() {
        List<RawMatch> matches = MatchParser.parse("Some Cup/2025", PAGE);
        assertEquals(List.of("AbCdEf1234_M1", "AbCdEf1234_M2", "XyZ9876543_R1M1", "Some Cup/2025#loose1"),
                matches.stream().map(RawMatch::matchId).toList());
    }

    @Test
    void readsRoundsFromHalvesAndOvertimeAndKeepsSkippedMaps() {
        RawMatch m = MatchParser.parse("p", PAGE).get(0);
        assertEquals(List.of("alpha", "bravo"), m.opponents().stream().map(RawMatch.Opponent::code).toList());
        List<MapSlot> maps = m.maps();
        assertEquals(new MapSlot(1, "Mirage", Status.PLAYED, 13, 9), maps.get(0));
        assertEquals(new MapSlot(2, "Dust2", Status.PLAYED, 16, 14), maps.get(1));
        assertEquals(Status.SKIPPED, maps.get(2).status());
        assertNull(maps.get(2).roundsA());
    }

    @Test
    void keepsNestedSubstitutionsInsideTheOpponentAndReadsForfeits() {
        RawMatch m = MatchParser.parse("p", PAGE).get(1);
        assertEquals("charlie", m.opponents().get(0).code());
        assertEquals("FF", m.opponents().get(1).forfeit());
        assertTrue(m.maps().isEmpty());
    }

    @Test
    void flagsForfeitedMapsAndIgnoresTheirHalves() {
        MapSlot m = MatchParser.mapSlot(1, Wikitext.parse(
                "{{Map|map=Ancient|finished=true|score1=FF|score2=W|t1t=6|t1ct=7|t2t=5|t2ct=5}}"));
        assertTrue(m.forfeited());
        assertNull(m.roundsA());
    }

    @Test
    void readsFinishedLikeLiquipediaIncludingCommonTypos() {
        for (String yes : List.of("true", "t", "Y", "yes", "1", "ture", "trrue", "teue", "trur", "truue")) {
            assertTrue(MatchParser.truthy(yes), yes);
        }
        for (String no : List.of("", "false", "cancelled", "postponed", "skip", "tbd")) {
            assertTrue(!MatchParser.truthy(no), no);
        }
    }

    @Test
    void readsNamedTemplateCodesTotalScoresAndOpponentTypes() {
        RawMatch m = MatchParser.parse("p", PAGE).get(2);
        assertEquals("echo", m.opponents().get(0).code());
        assertEquals("SoloOpponent", m.opponents().get(1).template());
        assertEquals(new MapSlot(1, "Ancient", Status.PLAYED, 13, 9), m.maps().get(0));
    }
}
