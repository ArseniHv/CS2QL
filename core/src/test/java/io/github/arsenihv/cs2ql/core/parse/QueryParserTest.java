package io.github.arsenihv.cs2ql.core.parse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.core.Diagnostic;
import io.github.arsenihv.cs2ql.core.OutOfScope;
import io.github.arsenihv.cs2ql.core.ExamplesFile;
import io.github.arsenihv.cs2ql.core.Format;
import io.github.arsenihv.cs2ql.core.Span;
import io.github.arsenihv.cs2ql.core.ast.Expr;
import io.github.arsenihv.cs2ql.core.ast.Measure;
import io.github.arsenihv.cs2ql.core.ast.Query;
import io.github.arsenihv.cs2ql.core.ast.Role;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

class QueryParserTest {

    private static Query parse(String text) {
        QueryParser.Result r = QueryParser.parse(text);
        assertTrue(r.errors().isEmpty(), () -> text + " -> " + r.errors());
        return r.query();
    }

    private static Diagnostic firstError(String text) {
        QueryParser.Result r = QueryParser.parse(text);
        assertNull(r.query(), text);
        assertTrue(!r.errors().isEmpty(), text);
        return r.errors().get(0);
    }

    @TestFactory
    Stream<DynamicTest> parsesEveryExampleQuery() {
        Map<String, String> queries = ExamplesFile.queries();
        assertEquals(20, queries.size(), "docs/examples.md should have Q01 to Q20");
        return queries.entrySet().stream().map(e -> DynamicTest.dynamicTest(e.getKey(), () -> parse(e.getValue())));
    }

    @TestFactory
    Stream<DynamicTest> parsesEveryQueryThatMustFailLater() {
        List<ExamplesFile.Failing> failing = ExamplesFile.failing();
        assertEquals(13, failing.size(), "docs/examples.md should have G01 to G13");
        return failing.stream().map(f -> DynamicTest.dynamicTest(f.id(), () -> parse(f.query())));
    }

    @Test
    void buildsTheAstForOriginalExampleA() {
        Query q = parse("series bo3 where score = 2-1 and date >= 2025-03-01\nmeasure winner = map[1].winner");
        assertEquals(Query.Grain.Kind.SERIES, q.grain().kind());
        assertEquals(Format.BO3, q.grain().format());
        Expr.And where = assertInstanceOf(Expr.And.class, q.where());
        Expr.Compare score = assertInstanceOf(Expr.Compare.class, where.terms().get(0));
        assertEquals(new Expr.ScoreLit(2, 1, new Span(1, 26, 1, 29)), score.right());
        Expr.Compare date = assertInstanceOf(Expr.Compare.class, where.terms().get(1));
        assertEquals(Expr.CompareOp.GE, date.op());
        assertEquals(LocalDate.of(2025, 3, 1), assertInstanceOf(Expr.DateLit.class, date.right()).value());
        Expr.Compare measure = assertInstanceOf(Expr.Compare.class, assertInstanceOf(Measure.Rate.class, q.measure()).condition());
        Expr.MapPath map = assertInstanceOf(Expr.MapPath.class, measure.right());
        assertEquals(1, map.number());
        assertEquals(new Span(2, 18, 2, 24), map.indexSpan());
        assertEquals("winner", map.field().text());
    }

    @Test
    void keywordsAreCaseInsensitiveAndCommentsAreIgnored() {
        Query q = parse("SERIES Bo3  # all BO3s\nPOV t = Map[1].PICKER\nMEASURE Count");
        assertEquals(Format.BO3, q.grain().format());
        Role.MapRole role = assertInstanceOf(Role.MapRole.class, q.pov().role());
        assertEquals("picker", role.field());
        assertInstanceOf(Measure.Count.class, q.measure());
    }

    @Test
    void takesTheLongestTokenSoDatesScoresAndNamesDontClash() {
        Query q = parse("series where teams = {9z, 3DMAX, \"Natus Vincere\"} and date >= 2025-01-02 measure score = 2-0");
        Expr.And where = (Expr.And) q.where();
        Expr.SetLit set = (Expr.SetLit) ((Expr.Compare) where.terms().get(0)).right();
        assertEquals("9z", ((Expr.NamePath) set.items().get(0)).parts().get(0).text());
        assertEquals("3DMAX", ((Expr.NamePath) set.items().get(1)).parts().get(0).text());
        assertEquals("Natus Vincere", ((Expr.StringLit) set.items().get(2)).value());
    }

    @Test
    void keywordsStillWorkAsFieldAndFunctionNames() {
        Query q = parse("maps where series.winner = winner and format = bo3 measure maps(t) ~ \"W.L\"");
        Expr.And where = (Expr.And) q.where();
        Expr.NamePath left = (Expr.NamePath) ((Expr.Compare) where.terms().get(0)).left();
        assertEquals(List.of("series", "winner"), left.parts().stream().map(Query.Name::text).toList());
        Expr.Match m = (Expr.Match) ((Measure.Rate) q.measure()).condition();
        assertEquals("maps", ((Expr.Call) m.left()).function().text());
    }

    @Test
    void precedenceIsNotThenAndThenOr() {
        Query q = parse("series where not lan and tier = S or year = 2025 measure count");
        Expr.Or or = assertInstanceOf(Expr.Or.class, q.where());
        Expr.And and = assertInstanceOf(Expr.And.class, or.terms().get(0));
        assertInstanceOf(Expr.Not.class, and.terms().get(0));
    }

    @Test
    void betweenTakesItsOwnAnd() {
        Query q = parse("series where maps_played between 2 and 3 and lan measure count");
        Expr.And and = assertInstanceOf(Expr.And.class, q.where());
        assertInstanceOf(Expr.Between.class, and.terms().get(0));
        assertEquals(2, and.terms().size());
    }

    @Test
    void reportsSyntaxErrorsWithPositionAndWhatWasExpected() {
        Diagnostic d = firstError("series bo3 where score = 2 - 1 measure count");
        assertEquals("E001", d.code());
        assertEquals(new Span(1, 28, 1, 29), d.span());
        assertTrue(d.message().contains("`-`"), d.message());

        Diagnostic missing = firstError("series bo3\nmeasure");
        assertEquals("E001", missing.code());
        assertEquals(2, missing.span().line());
        assertTrue(missing.message().contains("end of the query"), missing.message());
        assertNotNull(missing.hint());
        assertTrue(missing.hint().contains("`count`"), missing.hint());
    }

    @Test
    void explainsWhatTheLanguageDoesntHave() {
        assertEquals(OutOfScope.ARITHMETIC, firstError("series bo3 where score = 2 - 1 measure count").hint());
        assertEquals(OutOfScope.ARITHMETIC,
                firstError("series pov t = any where elo(t) - elo(opponent(t)) > 200 measure winner = t").hint());
        assertEquals(OutOfScope.ARITHMETIC, firstError("series where maps_played * 2 > 3 measure count").hint());
        assertEquals(OutOfScope.TWO_MEASURES,
                firstError("series bo3 measure winner = map[1].winner, avg maps_played").hint());
        Diagnostic order = firstError("series pov t = any measure winner = t group by t order by rate");
        assertEquals("E001", order.code());
        assertTrue(order.hint().startsWith("Ordering"), order.hint());
        assertTrue(firstError("series bo3 top 10 measure count").hint().startsWith("Ordering"));
    }

    @Test
    void pointsVisitorsAtTheRightForm() {
        assertEquals(OutOfScope.POV_FIRST,
                firstError("maps where name = Mirage pov t = \"Spirit\" measure winner = t").hint());
        assertEquals(OutOfScope.TEAM_IN_TEAMS,
                firstError("series where teams contains Vitality measure winner = Vitality").hint());
    }

    @Test
    void otherSyntaxErrorsStillSayWhatWasExpected() {
        assertTrue(firstError("series where lan, tier = S measure count").hint().startsWith("Expected"));
        assertTrue(firstError("series bo3 where lan measure count banana").hint().startsWith("Expected"));
    }

    @Test
    void rejectsClausesOutOfOrderAndBadLiterals() {
        assertEquals("E001", firstError("series measure count where lan").code());
        assertEquals("E001", firstError("series where date >= 2025-13-40 measure count").code());
        assertEquals("E001", firstError("series where year = 99999999999 measure count").code());
        assertEquals("E001", firstError("series where event = \"unterminated measure count").code());
    }

    @Test
    void unescapesStrings() {
        Query q = parse("series where event = \"say \\\"hi\\\" \\\\ bye\" measure count");
        Expr.StringLit s = (Expr.StringLit) ((Expr.Compare) q.where()).right();
        assertEquals("say \"hi\" \\ bye", s.value());
    }
}
