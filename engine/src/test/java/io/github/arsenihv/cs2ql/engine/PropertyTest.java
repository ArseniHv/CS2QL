package io.github.arsenihv.cs2ql.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.core.check.Patterns;
import io.github.arsenihv.cs2ql.ingest.load.DatasetLoader;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord.MapRecord;
import java.time.ZoneOffset;
import java.time.Instant;
import java.time.Clock;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterContainer;
import net.jqwik.api.lifecycle.BeforeContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Property-based differential test (docs/verification.md): jqwik generates small datasets and queries, the
 * datasets are loaded into PostgreSQL through the real loader, and every compiled query must give what an
 * independent in-memory evaluator ({@link World}) gives: rows, successes, means, groups, excluded rows, date range,
 * the coin-flip baseline (by enumerating map sequences here), the interval bounds and the data warnings.
 * <p>
 * The evaluator follows docs/language.md, not the compiler: history by date (every series has its own day),
 * patterns with java.util.regex instead of PostgreSQL's, three-valued {@code where} with Kleene logic.
 */
class PropertyTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-17T12:00:00Z"), ZoneOffset.UTC);

    static final List<String> TEAMS = List.of("Alpha", "Bravo", "Charlie", "Delta");
    static final List<String> MAPS = List.of("Ancient", "Anubis", "Dust2", "Inferno", "Mirage", "Nuke", "Train");
    static final String[] FORMATS = {"bo1", "bo3", "bo5"};
    static final LocalDate START = LocalDate.of(2025, 2, 1);

    private static PostgreSQLContainer postgres;

    @BeforeContainer
    static void start() {
        postgres = new PostgreSQLContainer("postgres:18");
        postgres.start();
    }

    @AfterContainer
    static void stop() {
        if (postgres != null) {
            postgres.stop();
        }
    }

    // ---- generated data -------------------------------------------------------------------------------------

    /** One generated series: format, teams, who wins each map (team A's view) until it ends, ratings. */
    record Spec(int format, int a, int bOffset, List<Boolean> aWinsMap, boolean listDecider, int ratingA, int ratingB) {
    }

    /** A series as the evaluator sees it. {@code seqA} is the W/L string of played maps from team A's side. */
    record S(String id, LocalDate day, String format, String a, String b, String seqA, String winner, int ratingA,
             int ratingB) {

        String seq(String team) {
            return team.equals(a) ? seqA : seqA.replace('W', 'x').replace('L', 'W').replace('x', 'L');
        }

        String map1Winner() {
            return seqA.charAt(0) == 'W' ? a : b;
        }

        boolean plays(String team) {
            return a.equals(team) || b.equals(team);
        }
    }

    record World(List<S> series) {

        static World of(List<Spec> specs) {
            List<S> out = new ArrayList<>();
            for (int i = 0; i < specs.size(); i++) {
                Spec sp = specs.get(i);
                String format = FORMATS[sp.format()];
                int need = sp.format() + 1;
                String a = TEAMS.get(sp.a());
                String b = TEAMS.get((sp.a() + sp.bOffset()) % TEAMS.size());
                StringBuilder seq = new StringBuilder();
                int wa = 0;
                int wb = 0;
                for (boolean w : sp.aWinsMap()) {
                    if (wa == need || wb == need) {
                        break;
                    }
                    seq.append(w ? 'W' : 'L');
                    wa += w ? 1 : 0;
                    wb += w ? 0 : 1;
                }
                out.add(new S("p" + i, START.plusDays(i), format, a, b, seq.toString(), wa == need ? a : b,
                        sp.ratingA(), sp.ratingB()));
            }
            return new World(out);
        }

        io.github.arsenihv.cs2ql.ingest.load.Dataset dataset(List<Spec> specs) {
            SortedMap<String, io.github.arsenihv.cs2ql.ingest.load.Dataset.EventInfo> events = new TreeMap<>();
            events.put("Cup", new io.github.arsenihv.cs2ql.ingest.load.Dataset.EventInfo("A", true));
            SortedMap<String, List<io.github.arsenihv.cs2ql.ingest.load.Dataset.Alias>> teams = new TreeMap<>();
            LocalDate end = START.plusDays(Math.max(0, series.size() - 1));
            for (String t : TEAMS) {
                teams.put(t, List.of(new io.github.arsenihv.cs2ql.ingest.load.Dataset.Alias(
                        t.toLowerCase(Locale.ROOT), START, end)));
            }
            List<SeriesRecord> records = new ArrayList<>();
            List<io.github.arsenihv.cs2ql.ingest.load.Dataset.Strength> strength = new ArrayList<>();
            for (int i = 0; i < series.size(); i++) {
                S s = series.get(i);
                int slots = 2 * (specs.get(i).format() + 1) - 1;
                List<MapRecord> maps = new ArrayList<>();
                for (int m = 0; m < s.seqA().length(); m++) {
                    maps.add(new MapRecord(m + 1, MAPS.get(m), true, m + 1 == slots,
                            s.seqA().charAt(m) == 'W' ? s.a() : s.b(), null, null));
                }
                if (s.seqA().length() < slots && specs.get(i).listDecider()) {
                    maps.add(new MapRecord(slots, MAPS.get(slots - 1), false, true, null, null, null));
                }
                int mapsA = (int) s.seqA().chars().filter(c -> c == 'W').count();
                records.add(new SeriesRecord(s.id(), "Cup", s.day(), null, s.format(), s.a(), s.b(), mapsA,
                        s.seqA().length() - mapsA, s.winner(), List.copyOf(maps), List.of()));
                strength.add(io.github.arsenihv.cs2ql.ingest.load.Dataset.Strength.of(s.id(), s.a(), 1500 + s.ratingA()));
                strength.add(io.github.arsenihv.cs2ql.ingest.load.Dataset.Strength.of(s.id(), s.b(), 1500 + s.ratingB()));
            }
            Map<String, Object> capabilities = new LinkedHashMap<>();
            capabilities.put("results", true);
            capabilities.put("map_order", true);
            capabilities.put("unplayed_maps", true);
            capabilities.put("strength", "elo");
            capabilities.put("elo", true);
            capabilities.put("events", true);
            capabilities.put("tier", true);
            capabilities.put("lan", true);
            Map<String, String> coverage = new LinkedHashMap<>();
            coverage.put("from", START.toString());
            coverage.put("to", end.toString());
            capabilities.put("coverage", coverage);
            Map<String, String> source = new LinkedHashMap<>();
            source.put("name", "jqwik generated data");
            source.put("licence", "test only");
            return new io.github.arsenihv.cs2ql.ingest.load.Dataset("property", events, teams, records, strength,
                    new TreeMap<>(), capabilities, List.of(source));
        }

        /** t's series results strictly before {@code s}, oldest first. */
        String history(S s, String team) {
            StringBuilder out = new StringBuilder();
            for (S x : series) {
                if (x.day().isBefore(s.day()) && x.plays(team)) {
                    out.append(x.winner().equals(team) ? 'W' : 'L');
                }
            }
            return out.toString();
        }

        int streak(S s, String team) {
            String h = history(s, team);
            if (h.isEmpty()) {
                return 0;
            }
            char last = h.charAt(h.length() - 1);
            int run = 0;
            for (int i = h.length() - 1; i >= 0 && h.charAt(i) == last; i--) {
                run++;
            }
            return last == 'W' ? run : -run;
        }
    }

    // ---- generated queries ----------------------------------------------------------------------------------

    enum Family { MAP1, MAPS_PLAYED, COUNT, AVG, MAPS_PATTERN, HISTORY, STREAK, MAP1_ROLE, STRONGER, TEAM }

    /** One generated query. Fields a family doesn't use are ignored; {@link #text()} renders it. */
    record Q(Family family, String format, boolean groupByFormat, LocalDate dateFrom, boolean score21, String pattern,
             int window, boolean atLeast, int threshold, int mapsPlayed, String team) {

        boolean pov() {
            return switch (family) {
                case MAP1, MAPS_PLAYED, COUNT, AVG -> false;
                default -> true;
            };
        }

        String text() {
            StringBuilder q = new StringBuilder("series");
            if (format != null) {
                q.append(' ').append(format);
            }
            switch (family) {
                case MAPS_PATTERN, HISTORY, STREAK -> q.append(" pov t = any");
                case MAP1_ROLE -> q.append(" pov t = map[1].winner");
                case STRONGER -> q.append(" pov t = stronger");
                case TEAM -> q.append(" pov t = ").append(team);
                default -> { }
            }
            List<String> where = new ArrayList<>();
            switch (family) {
                case MAPS_PATTERN -> where.add("maps(t) ~ \"" + pattern + "\"");
                case HISTORY -> where.add("series(t, " + window + ") ~ \"" + pattern + "\"");
                case STREAK -> where.add("streak(t) " + (atLeast ? ">=" : "<=") + " " + threshold);
                default -> { }
            }
            if (dateFrom != null) {
                where.add("date >= " + dateFrom);
            }
            if (score21) {
                where.add("score = 2-1");
            }
            if (!where.isEmpty()) {
                q.append(" where ").append(String.join(" and ", where));
            }
            q.append(" measure ").append(switch (family) {
                case MAP1 -> "winner = map[1].winner";
                case MAPS_PLAYED -> "maps_played = " + mapsPlayed;
                case COUNT -> "count";
                case AVG -> "avg maps_played";
                default -> "winner = t";
            });
            if (groupByFormat) {
                q.append(" group by format");
            }
            return q.toString();
        }

        @Override
        public String toString() {
            return text();
        }
    }

    /** What one group (or the totals) must show. {@code mean} is set for avg, {@code k} for rates. */
    static final class Tally {
        long n;
        long k;
        double sum;
        long excluded;
        double coinFlip;
        LocalDate first;
        LocalDate last;

        void add(S s, boolean success, double value, double coin) {
            n++;
            k += success ? 1 : 0;
            sum += value;
            coinFlip += coin;
            first = first == null || s.day().isBefore(first) ? s.day() : first;
            last = last == null || s.day().isAfter(last) ? s.day() : last;
        }
    }

    /** The evaluator: totals at key null, groups by format. */
    static Map<String, Tally> evaluate(World w, Q q) {
        Map<String, Tally> out = new TreeMap<>(java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder()));
        out.put(null, new Tally());
        for (S s : w.series()) {
            if (q.format() != null && !q.format().equals(s.format())) {
                continue;
            }
            String t = switch (q.family()) {
                case MAP1_ROLE -> s.map1Winner();
                case STRONGER -> s.ratingA() > s.ratingB() ? s.a() : s.ratingB() > s.ratingA() ? s.b() : "";
                case TEAM -> s.plays(q.team()) ? q.team() : null;
                default -> null;
            };
            if (q.family() == Family.TEAM && t == null) {
                continue;
            }
            List<String> povs = switch (q.family()) {
                case MAPS_PATTERN, HISTORY, STREAK -> List.of(s.a(), s.b());
                case MAP1, MAPS_PLAYED, COUNT, AVG -> java.util.Collections.singletonList((String) null);
                default -> List.of(t);
            };
            for (String team : povs) {
                Tally total = out.get(null);
                Tally group = q.groupByFormat() ? out.computeIfAbsent(s.format(), f -> new Tally()) : null;
                // Rows filtered out are never counted as excluded, even when their role is undefined (as Q10).
                Boolean where = where(w, q, s, team);
                if (where != null && where && "".equals(team)) {  // tied ratings: no stronger team
                    where = null;
                }
                if (where == null) {
                    total.excluded++;
                    if (group != null) {
                        group.excluded++;
                    }
                    continue;
                }
                if (!where) {
                    continue;
                }
                boolean success = switch (q.family()) {
                    case MAP1 -> s.winner().equals(s.map1Winner());
                    case MAPS_PLAYED -> s.seqA().length() == q.mapsPlayed();
                    case COUNT, AVG -> false;
                    default -> s.winner().equals(team);
                };
                double coin = coinFlip(q, s.format(), team == null ? null : team.equals(s.map1Winner()));
                total.add(s, success, s.seqA().length(), coin);
                if (group != null) {
                    group.add(s, success, s.seqA().length(), coin);
                }
            }
        }
        return out;
    }

    /** Kleene logic: false wins over unknown in an {@code and}. Unknown only from a history window too long. */
    static Boolean where(World w, Q q, S s, String team) {
        boolean known = true;
        if (q.dateFrom() != null && s.day().isBefore(q.dateFrom())) {
            return false;
        }
        if (q.score21() && s.seqA().length() != 3) {
            return false;
        }
        switch (q.family()) {
            case MAPS_PATTERN -> {
                if (!matches(q.pattern(), s.seq(team))) {
                    return false;
                }
            }
            case HISTORY -> {
                String h = w.history(s, team);
                if (h.length() < q.window()) {
                    known = false;
                } else if (!matches(q.pattern(), h.substring(h.length() - q.window()))) {
                    return false;
                }
            }
            case STREAK -> {
                int k = w.streak(s, team);
                if (q.atLeast() ? k < q.threshold() : k > q.threshold()) {
                    return false;
                }
            }
            default -> { }
        }
        return known ? Boolean.TRUE : null;
    }

    static boolean matches(String pattern, String seq) {
        return Pattern.compile("(" + pattern + ")").matcher(seq).matches();
    }

    /**
     * P(measure | the row's conditions on this series' maps) when every map is a coin flip, by enumerating every
     * complete map sequence. {@code map1Winner} says whether the row's team won map 1 (null without a team): a role
     * taken from results is held fixed. NaN for count and avg, which have no baseline.
     */
    static double coinFlip(Q q, String format, Boolean povWonMap1) {
        if (q.family() == Family.COUNT || q.family() == Family.AVG) {
            return Double.NaN;
        }
        int need = format.equals("bo1") ? 1 : format.equals("bo3") ? 2 : 3;
        double num = 0;
        double den = 0;
        for (String seq : sequences(need)) {  // from the row team's side, or team A's without a team
            double p = Math.pow(0.5, seq.length());
            boolean won = seq.chars().filter(c -> c == 'W').count() == need;
            if (q.score21() && seq.length() != 3) {
                continue;
            }
            if (q.family() == Family.MAPS_PATTERN && !matches(q.pattern(), seq)) {
                continue;
            }
            if (q.family() == Family.MAP1_ROLE && seq.charAt(0) != 'W') {
                continue;
            }
            boolean success = switch (q.family()) {
                case MAP1 -> won == (seq.charAt(0) == 'W');
                case MAPS_PLAYED -> seq.length() == q.mapsPlayed();
                default -> won;
            };
            den += p;
            num += success ? p : 0;
        }
        return num / den;
    }

    static List<String> sequences(int need) {
        List<String> out = new ArrayList<>();
        grow("", need, out);
        return out;
    }

    private static void grow(String prefix, int need, List<String> out) {
        long w = prefix.chars().filter(c -> c == 'W').count();
        long l = prefix.length() - w;
        if (w == need || l == need) {
            out.add(prefix);
            return;
        }
        grow(prefix + "W", need, out);
        grow(prefix + "L", need, out);
    }

    // ---- arbitraries ----------------------------------------------------------------------------------------

    @Provide
    Arbitrary<List<Spec>> datasets() {
        Arbitrary<Spec> spec = Combinators.combine(
                Arbitraries.integers().between(0, 2),
                Arbitraries.integers().between(0, TEAMS.size() - 1),
                Arbitraries.integers().between(1, TEAMS.size() - 1),
                Arbitraries.of(true, false).list().ofSize(5),
                Arbitraries.of(true, false),
                Arbitraries.integers().between(0, 3),
                Arbitraries.integers().between(0, 3)).as(Spec::new);
        return spec.list().ofMinSize(1).ofMaxSize(45);
    }

    @Provide
    Arbitrary<List<Q>> queries() {
        Arbitrary<Q> q = Combinators.combine(
                Arbitraries.of(Family.values()),
                Arbitraries.of("", "bo1", "bo3", "bo5", "", "bo3"),
                Arbitraries.of(true, false),
                Arbitraries.integers().between(-1, 30),
                Arbitraries.of(true, false, false),
                Arbitraries.longs().map(PropertyTest::pattern),
                Arbitraries.integers().between(1, 4),
                Arbitraries.longs()).as((family, format, group, from, score, pattern, window, extra) -> {
                    Random r = new Random(extra);
                    String f = format.isEmpty() ? null : format;
                    boolean byFormat = group && f == null;
                    boolean score21 = score && "bo3".equals(f);
                    int mapsPlayed = switch (format) {
                        case "bo1" -> 1;
                        case "bo5" -> 3 + r.nextInt(3);
                        default -> 2 + r.nextInt(2);
                    };
                    if (score21 && family == Family.MAPS_PLAYED) {
                        mapsPlayed = 3;
                    }
                    if (score21 && family == Family.MAPS_PATTERN) {
                        score21 = false;  // a pattern and a score together are often impossible (E305)
                    }
                    return new Q(family, f, byFormat, from < 0 ? null : START.plusDays(from), score21, pattern,
                            window, r.nextBoolean(), r.nextInt(7) - 3, mapsPlayed,
                            TEAMS.get(r.nextInt(TEAMS.size())));
                });
        return q.list().ofMinSize(1).ofMaxSize(4);
    }

    /** A random pattern from the docs/language.md grammar: W, L, ., groups, alternation and quantifiers. */
    static String pattern(long seed) {
        Random r = new Random(seed);
        String p = alternation(r, 0);
        return p;
    }

    private static String alternation(Random r, int depth) {
        String out = sequence(r, depth);
        while (depth < 2 && r.nextInt(4) == 0) {
            out += "|" + sequence(r, depth);
        }
        return out;
    }

    private static String sequence(Random r, int depth) {
        StringBuilder out = new StringBuilder();
        int pieces = 1 + r.nextInt(3);
        for (int i = 0; i < pieces; i++) {
            int kind = r.nextInt(depth < 1 ? 8 : 7);
            out.append(switch (kind) {
                case 0, 1 -> "W";
                case 2, 3 -> "L";
                case 4, 5, 6 -> ".";
                default -> "(" + alternation(r, depth + 1) + ")";
            });
            out.append(switch (r.nextInt(10)) {
                case 0 -> "*";
                case 1 -> "+";
                case 2 -> "?";
                case 3 -> "{" + (1 + r.nextInt(2)) + "}";
                case 4 -> "{" + r.nextInt(2) + ",}";
                case 5 -> "{1," + (1 + r.nextInt(3)) + "}";
                default -> "";
            });
        }
        return out.toString();
    }

    // ---- the property ---------------------------------------------------------------------------------------

    @Property(tries = 60, seed = "20261119")
    void compiledQueriesAgreeWithTheEvaluator(@ForAll("datasets") List<Spec> specs,
                                              @ForAll("queries") List<Q> queries) throws Exception {
        World world = World.of(specs);
        try (Connection c = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
                postgres.getPassword())) {
            String schema = new DatasetLoader(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .load(world.dataset(specs)).schema();
            Dataset dataset = Dataset.load(c, schema);
            for (Q q : queries) {
                if (q.pattern() != null) {
                    assertNull(Patterns.validate(q.pattern()), q.pattern());
                }
                Result result = new QueryRunner(CLOCK).run(c, dataset, q.text());
                assertTrue(result.ok(), () -> q + " -> " + result.errors());
                check(q, evaluate(world, q), result);
            }
        }
    }

    private static void check(Q q, Map<String, Tally> expected, Result r) {
        Tally total = expected.get(null);
        String label = q.text();
        assertEquals(total.n, r.totals().n(), label + ": n");
        boolean rate = q.family() != Family.COUNT && q.family() != Family.AVG;
        if (rate) {
            assertEquals(total.n == 0 ? null : total.k, r.totals().n() == 0 ? null : r.totals().k(), label + ": k");
        }
        if (q.family() == Family.AVG && total.n > 0) {
            assertEquals(total.sum / total.n, r.totals().mean().doubleValue(), 0.00005, label + ": mean");
        }
        long excluded = r.excluded().stream().mapToLong(Result.Excluded::rows).sum();
        assertEquals(total.excluded, excluded, label + ": excluded rows " + r.excluded());
        if (total.n > 0) {
            assertEquals(total.first, r.firstDate(), label + ": first date");
            assertEquals(total.last, r.lastDate(), label + ": last date");
        }
        // Groups with rows must match exactly; the null key never appears, since format is never missing.
        Map<String, long[]> ours = new TreeMap<>();
        for (Result.Group g : r.groups()) {
            assertNotNull(g.key(), label + ": no format is missing");
            if (g.counts().n() > 0) {
                ours.put(String.valueOf(g.key().values().iterator().next()),
                        new long[] {g.counts().n(), rate ? g.counts().k() : 0});
            }
        }
        Map<String, long[]> theirs = new TreeMap<>();
        expected.forEach((key, t) -> {
            if (key != null && t.n > 0) {
                theirs.put(key, new long[] {t.n, rate ? t.k : 0});
            }
        });
        assertEquals(render(theirs), render(ours), label + ": groups");
        // Statistics: the interval holds the rate, and the coin-flip baseline is the enumerated one.
        if (rate && total.n > 0) {
            double observed = (double) total.k / total.n;
            Result.Ci ci = r.stats().ci();
            assertNotNull(ci, label + ": interval");
            assertTrue(ci.low().doubleValue() <= observed + 0.00005 && observed <= ci.high().doubleValue() + 0.00005
                    && ci.low().signum() >= 0 && ci.high().doubleValue() <= 1, label + ": " + ci);
            assertEquals(q.pov() && q.family() != Family.TEAM && q.family() != Family.STRONGER
                    && q.family() != Family.MAP1_ROLE ? "cluster bootstrap" : "wilson",
                    ci.method().toLowerCase(Locale.ROOT).contains("bootstrap") ? "cluster bootstrap" : "wilson",
                    label + ": interval method");
            Result.Baseline baseline = r.stats().baseline();
            assertNotNull(baseline, label + ": baseline");
            assertNotNull(baseline.coinFlip(), label + ": coin flip " + baseline.verdict());
            assertEquals(total.coinFlip / total.n, baseline.coinFlip().doubleValue(), 0.00005, label + ": coin flip");
        }
        // Data warnings follow their documented thresholds.
        List<String> warnings = r.warnings().stream().map(d -> d.code()).toList();
        assertEquals(total.n < 30, warnings.contains("W102"), label + ": W102");
        boolean smallGroup = r.groups().stream().anyMatch(g -> g.counts().n() < 30);
        assertEquals(smallGroup, warnings.contains("W103"), label + ": W103");
        boolean shortRange = r.firstDate() != null && ChronoUnit.DAYS.between(r.firstDate(), r.lastDate()) < 90;
        assertEquals(shortRange, warnings.contains("W107"), label + ": W107");
    }

    private static String render(Map<String, long[]> m) {
        StringBuilder out = new StringBuilder();
        m.forEach((k, v) -> out.append(k).append('=').append(v[0]).append('/').append(v[1]).append(' '));
        return out.toString();
    }
}
