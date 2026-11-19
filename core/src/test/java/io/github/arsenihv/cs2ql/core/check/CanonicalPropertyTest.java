package io.github.arsenihv.cs2ql.core.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.core.TestCatalogs;
import io.github.arsenihv.cs2ql.core.parse.QueryParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Determinism properties from docs/language.md ("Determinism") on generated valid queries: the canonical form is a
 * fixed point, and layout, comments, keyword case and team aliases never change the canonical form or the hash.
 */
class CanonicalPropertyTest {

    private static final Catalog CATALOG = TestCatalogs.full();

    /** Teams by canonical token, with the other ways to write them (all aliases in TestCatalogs). */
    private static final Map<String, List<String>> TEAM_SPELLINGS = Map.of(
            "Vitality", List.of("Vitality", "vit", "\"Team Vitality\"", "VITALITY"),
            "Spirit", List.of("Spirit", "\"Team Spirit\"", "spirit"),
            "\"Natus Vincere\"", List.of("\"Natus Vincere\"", "NaVi", "navi"),
            "G2", List.of("G2", "\"G2 Esports\""));

    private static final Set<String> KEYWORDS = Set.of("series", "maps", "pov", "where", "measure", "group", "by",
            "and", "or", "not", "any", "count", "avg", "contains", "in", "stronger", "weaker", "between");

    /** A query as tokens; a team token is written {@code @Name}, so a rendering can pick a spelling. */
    record Tokens(List<String> tokens) {

        String plain() {
            return render(new Random(0), false);
        }

        String render(Random r, boolean noisy) {
            StringBuilder out = new StringBuilder();
            for (String t : tokens) {
                if (!out.isEmpty()) {
                    out.append(noisy ? separator(r) : " ");
                }
                if (t.startsWith("@")) {
                    List<String> spellings = TEAM_SPELLINGS.get(t.substring(1));
                    out.append(noisy ? spellings.get(r.nextInt(spellings.size())) : t.substring(1));
                } else if (noisy && KEYWORDS.contains(t) && r.nextBoolean()) {
                    out.append(r.nextBoolean() ? t.toUpperCase(Locale.ROOT) : Character.toUpperCase(t.charAt(0)) + t.substring(1));
                } else {
                    out.append(t);
                }
            }
            return out.toString();
        }

        private static String separator(Random r) {
            return switch (r.nextInt(5)) {
                case 0 -> "  ";
                case 1 -> "\n";
                case 2 -> "\t ";
                case 3 -> "   # a comment\n";
                default -> " ";
            };
        }

        @Override
        public String toString() {
            return plain();
        }
    }

    @Provide
    Arbitrary<Tokens> queries() {
        Arbitrary<String> team = Arbitraries.of("@Vitality", "@Spirit", "@\"Natus Vincere\"", "@G2");
        Arbitrary<List<String>> header = Arbitraries.of(List.of("series"), List.of("series", "bo3"),
                List.of("series", "bo5"), List.of("series", "bo1"));
        Arbitrary<List<String>> pov = Arbitraries.oneOf(
                Arbitraries.just(List.<String>of()),
                Arbitraries.of(List.of("pov", "t", "=", "any"), List.of("pov", "t", "=", "stronger"),
                        List.of("pov", "t", "=", "map[1].winner")),
                team.map(x -> List.of("pov", "t", "=", x)));
        Arbitrary<List<String>> plainAtom = Arbitraries.oneOf(
                Arbitraries.of(List.of("date", ">=", "2025-01-01"), List.of("lan"), List.of("tier", "=", "S"),
                        List.of("event", "contains", "\"Major\""), List.of("maps_played", "=", "2"),
                        List.of("date", "between", "2025-01-01", "and", "2025-06-30")),
                team.map(x -> List.of("winner", "=", x)),
                team.map(x -> List.of(x, "in", "teams")));
        Arbitrary<List<String>> povAtom = Arbitraries.oneOf(
                Arbitraries.of("W", "LW*", "W{1,2}L?", "(W|L)L", ".W+", "L|WW").map(p -> List.of("maps(t)", "~", "\"" + p + "\"")),
                Arbitraries.integers().between(-3, 3).map(k -> List.of("streak(t)", ">=", String.valueOf(k))),
                Arbitraries.integers().between(1, 5).map(n -> List.of("series(t,", n + ")", "~", "\"W.*\"")),
                Arbitraries.just(List.of("prev(t).won")));
        Arbitrary<List<String>> groupBy = Arbitraries.of(List.of(), List.of("group", "by", "format"),
                List.of("group", "by", "lan"), List.of("group", "by", "tier"));
        Arbitrary<Integer> atoms = Arbitraries.integers().between(0, 3);
        Arbitrary<List<List<String>>> plainAtoms = plainAtom.list().ofMaxSize(3);
        Arbitrary<List<List<String>>> povAtoms = povAtom.list().ofMaxSize(2);
        Arbitrary<List<Boolean>> joins = Arbitraries.of(true, false).list().ofSize(6);
        return Combinators.combine(header, pov, plainAtoms, povAtoms, joins, groupBy, atoms).as(
                (h, p, pa, va, ors, g, measureKind) -> {
                    List<String> out = new ArrayList<>(h);
                    out.addAll(p);
                    List<List<String>> where = new ArrayList<>(pa);
                    if (!p.isEmpty()) {
                        where.addAll(va);
                    }
                    if (!where.isEmpty()) {
                        out.add("where");
                        for (int i = 0; i < where.size(); i++) {
                            if (i > 0) {
                                out.add(ors.get(i) ? "or" : "and");
                            }
                            if (ors.get(3 + i % 3)) {
                                out.add("not");
                            }
                            out.add("(");
                            out.addAll(where.get(i));
                            out.add(")");
                        }
                    }
                    out.add("measure");
                    switch (measureKind) {
                        case 0 -> out.add("count");
                        case 1 -> out.addAll(List.of("avg", "maps_played"));
                        case 2 -> out.addAll(List.of("winner", "=", "map[1].winner"));
                        default -> out.addAll(p.isEmpty() ? List.of("winner", "=", "@Vitality") : List.of("winner", "=", "t"));
                    }
                    out.addAll(g);
                    return new Tokens(out);
                });
    }

    private static CheckedQuery check(String text) {
        QueryParser.Result parsed = QueryParser.parse(text);
        assertTrue(parsed.errors().isEmpty(), () -> text + " -> " + parsed.errors());
        Analyzer.Analysis a = Analyzer.analyze(parsed.query(), CATALOG);
        assertTrue(a.errors().isEmpty(), () -> text + " -> " + a.errors());
        return a.query();
    }

    @Property(tries = 300)
    void canonicalFormIsAFixedPoint(@ForAll("queries") Tokens q) {
        CheckedQuery first = check(q.plain());
        CheckedQuery again = check(first.canonical());
        assertEquals(first.canonical(), again.canonical());
        assertEquals(first.hash(), again.hash());
        assertEquals(first.hash(), Canonical.hash(first.canonical()));
    }

    @Property(tries = 300)
    void layoutCaseCommentsAndAliasesDontChangeTheHash(@ForAll("queries") Tokens q, @ForAll long seed) {
        CheckedQuery plain = check(q.plain());
        String noisy = q.render(new Random(seed), true);
        CheckedQuery other = check(noisy);
        assertEquals(plain.canonical(), other.canonical(), noisy);
        assertEquals(plain.hash(), other.hash());
    }
}
