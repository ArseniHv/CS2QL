package io.github.arsenihv.cs2ql.core.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.core.Diagnostic;
import io.github.arsenihv.cs2ql.core.ExamplesFile;
import io.github.arsenihv.cs2ql.core.OutOfScope;
import io.github.arsenihv.cs2ql.core.Span;
import io.github.arsenihv.cs2ql.core.TestCatalogs;
import io.github.arsenihv.cs2ql.core.parse.QueryParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

class AnalyzerTest {

    /** The catalog each G query is meant for: G04 needs a dataset without picks, the picker ones one with picks. */
    private static final Map<String, Catalog> CATALOG_FOR = Map.of(
            "G03", TestCatalogs.prototype(),
            "G04", TestCatalogs.liquipedia(),
            "G12", TestCatalogs.prototype());

    static Analyzer.Analysis analyze(String text, Catalog catalog) {
        QueryParser.Result parsed = QueryParser.parse(text);
        assertTrue(parsed.errors().isEmpty(), () -> text + " -> " + parsed.errors());
        return Analyzer.analyze(parsed.query(), catalog);
    }

    private static List<String> codes(Analyzer.Analysis a) {
        List<String> out = new ArrayList<>();
        a.errors().forEach(d -> out.add(d.code()));
        a.warnings().forEach(d -> out.add(d.code()));
        return out;
    }

    private static Diagnostic only(String text, Catalog catalog, String code) {
        Analyzer.Analysis a = analyze(text, catalog);
        List<Diagnostic> all = new ArrayList<>(a.errors());
        all.addAll(a.warnings());
        List<Diagnostic> matching = all.stream().filter(d -> d.code().equals(code)).toList();
        assertEquals(1, matching.size(), () -> text + " -> " + all);
        return matching.get(0);
    }

    private static CheckedQuery ok(String text, Catalog catalog) {
        Analyzer.Analysis a = analyze(text, catalog);
        assertTrue(a.errors().isEmpty(), () -> text + " -> " + a.errors());
        return a.query();
    }

    @Test
    void unknownWordsTheLanguageDoesntHaveSayWhy() {
        Catalog c = TestCatalogs.liquipedia();
        Diagnostic stage = only("series where stage = \"Grand Final\" measure count", c, "E101");
        assertEquals("Unknown field `stage`.", stage.message());
        assertTrue(stage.hint().startsWith("Event stages"), stage.hint());
        assertTrue(only("series pov t = any where player = \"ZywOo\" measure winner = t", c, "E101").hint()
                .startsWith("Player statistics"));
        assertTrue(only("maps measure pistol_won", c, "E101").hint().startsWith("Round-level"));
        Diagnostic role = only("series pov t = \"Vitality\" where opponent(t) = stronger measure winner = t", c, "E102");
        assertEquals("`stronger` is a pov role, not a team.", role.message());
        assertEquals(OutOfScope.ROLE_AS_VALUE, role.hint());
        assertEquals(OutOfScope.TEAM_IN_TEAMS,
                only("series where teams contains \"Vitality\" measure count", c, "E202").hint());
        assertTrue(only("series pov t = any where last_meeting(t).won measure winner = t", c, "E101").hint()
                .startsWith("There's no last-meeting"));
        assertTrue(only("series pov t = any where streek(t) >= 2 measure count", c, "E101").hint()
                .contains("streak(t)"));
    }

    @Test
    void quotedUnknownNamesAreStillUnknownTeams() {
        Diagnostic d = only("series where winner = \"Stage\" measure count", TestCatalogs.liquipedia(), "E102");
        assertEquals("Unknown team `Stage`.", d.message());
    }

    @TestFactory
    Stream<DynamicTest> everyQueryThatMustFailGivesItsCodes() {
        return ExamplesFile.failing().stream().map(f -> DynamicTest.dynamicTest(f.id(), () -> {
            Analyzer.Analysis a = analyze(f.query(), CATALOG_FOR.getOrDefault(f.id(), TestCatalogs.liquipedia()));
            List<String> found = codes(a);
            for (String code : f.codes()) {
                assertTrue(found.contains(code), () -> f.id() + " should give " + code + " but gave " + a.errors() + a.warnings());
            }
            List<String> unexpectedErrors = a.errors().stream().map(Diagnostic::code).filter(c -> !f.codes().contains(c)).toList();
            assertTrue(unexpectedErrors.isEmpty(), () -> f.id() + " gave extra errors " + a.errors());
        }));
    }

    @Test
    void errorPositionsMatchTheResultJsonExample() {
        Diagnostic d = only("series bo3 measure map[3].winner = winner", TestCatalogs.liquipedia(), "E303");
        assertEquals(new Span(1, 20, 1, 26), d.span());
        assertEquals("Add `where score = 2-1`.", d.hint());
    }

    @Test
    void guardsMakeLaterMapsExist() {
        Catalog c = TestCatalogs.liquipedia();
        ok("series bo3 where score = 2-1 measure map[3].winner = winner", c);
        ok("series bo3 where maps_played = 3 measure map[3].winner = winner", c);
        ok("series bo5 where score in {3-1, 3-2} measure map[4].winner = winner", c);
        ok("series bo5 where maps_played >= 4 and lan measure map[4].winner = winner", c);
        ok("series bo3 measure map[2].winner = winner", c);
        only("series bo5 where score in {3-0, 3-2} measure map[4].winner = winner", c, "E303");
        only("series bo3 where score = 2-1 or lan measure map[3].winner = winner", c, "E303");
        ok("series where score = 2-0 measure map[2].winner = winner", c);
        only("series measure map[2].winner = winner", c, "E303");
        ok("series where score = 2-1 measure map[3].winner = winner", c);
        only("series bo3 where score = 2-1 measure map[4].winner = winner", c, "E302");
        only("series measure map[6].winner = winner", c, "E302");
    }

    @Test
    void pickersOfDecidersAreShapeErrors() {
        Catalog c = TestCatalogs.prototype();
        ok("series bo3 pov t = map[1].picker measure winner = t", c);
        only("series bo3 pov t = any where score = 2-1 measure map[3].picker = t", c, "E304");
        only("series pov t = map[1].picker measure winner = t", c, "E306");
        ok("maps bo3 where not decider measure winner = picker", c);
        ok("maps bo3 where number <= 2 measure winner = picker", c);
        ok("maps bo5 where number < 5 measure winner = picker", c);
        only("maps bo3 where number <= 3 measure winner = picker", c, "E304");
        only("maps where number <= 2 measure winner = picker", c, "E304");
        only("maps bo1 where not decider measure winner = picker", c, "E304");
        only("maps bo3 where not decider or lan measure winner = picker", c, "E304");
    }

    @Test
    void namesResolveByWhatTheOtherSideExpects() {
        CheckedQuery q = ok("maps where name in {Mirage, \"Dust II\"} and teams = {navi, \"Team Vitality\"} "
                + "and tier = s and format = bo3 measure winner = vit", TestCatalogs.liquipedia());
        assertEquals("maps\nwhere name in {Mirage, Dust2} and teams = {\"Natus Vincere\", Vitality} and tier = S "
                + "and format = bo3\nmeasure winner = Vitality", q.canonical());
        assertEquals("winner = Vitality", q.measureText());
    }

    @Test
    void unknownNamesGetSuggestionsOrAskForABinding() {
        Catalog c = TestCatalogs.liquipedia();
        Diagnostic spirt = only("series where Spirt in teams measure count", c, "E102");
        assertEquals("Did you mean Spirit?", spirt.hint());
        Diagnostic liquid = only("series where Liquid in teams measure count", c, "E102");
        assertTrue(liquid.message().contains("Liquid Academy") && liquid.message().contains("Team Liquid"), liquid.message());
        Analyzer.Analysis noCascade = analyze("series where name = Mirage measure count", c);
        assertEquals(List.of("E301"), codes(noCascade));
        assertTrue(only("series where map[1].name = Cobblestone measure count", c, "E103").hint().contains("Mirage"));
        only("series pov t = any where u in teams measure winner = t", c, "E104");
        ok("series where \"500\" in teams measure winner = \"500\"", c);
    }

    @Test
    void typesAndOperatorsAreChecked() {
        Catalog c = TestCatalogs.liquipedia();
        only("series where date = 2025 measure count", c, "E201");
        only("series where winner = Mirage measure count", c, "E102");
        only("series where score > 2-0 measure count", c, "E202");
        only("series where maps_played in {2, 3} measure count", c, "E202");
        only("series where teams = {Vitality, 2} measure count", c, "E205");
        only("series where year measure count", c, "E201");
        only("series measure avg lan", c, "E402");
        only("series measure count group by teams", c, "E403");
        only("series measure count group by lan, tier, format", c, "E404");
        only("series pov winner = any measure count", c, "E105");
        only("series where event contains \"Major\" and maps_played between 2 and Mirage measure count", c, "E101");
        only("series where streak > 2 measure count", c, "E101");
        only("series pov t = any where series(t, 21) ~ \"W\" measure count", c, "E307");
    }

    @Test
    void capabilitiesTheDatasetLacksAreE501() {
        Diagnostic picks = only("maps bo3 where not decider measure winner = picker", TestCatalogs.liquipedia(), "E501");
        assertTrue(picks.message().contains("map picks"), picks.message());
        only("maps measure overtime group by name", TestCatalogs.prototype(), "E501");
        only("series bo3 measure maps_played = 3 group by decider_map", TestCatalogs.prototype(), "E501");
        only("series where lan measure count", TestCatalogs.prototype(), "E501");
        only("series bo3 measure winner = map[2].winner control strength", TestCatalogs.prototype(), "E501");
        only("series pov t = stronger measure winner = t", new SimpleCatalog("none", List.of("map_order"), null,
                TestCatalogs.TEAMS, TestCatalogs.MAPS, List.of()), "E501");
    }

    @Test
    void controlStrengthNeedsAWinningMeasure() {
        Catalog c = TestCatalogs.liquipedia();
        ok("series bo3 where score = 2-1 measure map[3].winner = map[2].winner control strength", c);
        ok("maps pov t = any measure winner = t control strength", c);
        only("series bo3 measure lan control strength", c, "E401");
    }

    @Test
    void warnsAboutRatesThatAreTrueByConstructionOrMissTheirTeam() {
        Catalog c = TestCatalogs.liquipedia();
        only("series bo3 pov t = any measure t = winner", c, "W101");
        assertTrue(analyze("series bo3 pov t = any where maps(t) ~ \"LW.\" measure winner = t", c).warnings().isEmpty());
        Diagnostic w109 = only("maps measure winner = Vitality", c, "W109");
        assertEquals("Add `where Vitality in teams`.", w109.hint());
        assertTrue(analyze("maps where Vitality in teams measure winner = Vitality", c).warnings().isEmpty());
        assertTrue(analyze("series pov t = Vitality measure winner = Vitality", c).warnings().isEmpty());
    }

    @Test
    void reportsEveryErrorNotJustTheFirst() {
        Analyzer.Analysis a = analyze("series bo3 where score = 3-0 and Spirt in teams measure map[4].winner = t",
                TestCatalogs.liquipedia());
        assertEquals(List.of("E305", "E102", "E104", "E302"), a.errors().stream().map(Diagnostic::code).toList());
    }

    @Test
    void rowsAreIndependentOnlyAtSeriesGrainWithoutAny() {
        Catalog c = TestCatalogs.liquipedia();
        assertTrue(ok("series measure count", c).rowsIndependent());
        assertTrue(!ok("maps measure count", c).rowsIndependent());
        assertTrue(!ok("series pov t = any where maps(t) ~ \"LWW\" measure count", c).rowsIndependent());
        assertNotNull(ok("series pov t = winner measure count", c));
    }
}
