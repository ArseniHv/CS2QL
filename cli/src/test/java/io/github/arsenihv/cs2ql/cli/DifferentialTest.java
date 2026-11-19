package io.github.arsenihv.cs2ql.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.ingest.load.DatasetLoader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Differential tests: each example Milestone 3 can run is compiled and executed, and must give exactly what its
 * hand-written SQL in docs/examples.md gives on the same data. The data is synthetic and seeded, so this runs in CI.
 */
class DifferentialTest {

    /** Every example in docs/examples.md. */
    static final List<String> EXAMPLES = List.of("Q01", "Q02", "Q03", "Q04", "Q05", "Q06", "Q07", "Q08", "Q09", "Q10",
            "Q11", "Q12", "Q13", "Q14", "Q15", "Q16", "Q17", "Q18", "Q19", "Q20");

    /**
     * Examples with {@code control strength}, which arrives in Milestone 5. They run without it here: every team in
     * the synthetic data has a rating, so the hand-written SQL's k and n don't depend on the ratings.
     */
    static final List<String> CONTROL_STRENGTH = List.of("Q05", "Q12", "Q13", "Q14");
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-17T12:00:00Z"), ZoneOffset.UTC);

    private static PostgreSQLContainer postgres;
    private static String schema;

    @BeforeAll
    static void load() throws Exception {
        postgres = new PostgreSQLContainer("postgres:18");
        postgres.start();
        schema = new DatasetLoader(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load(SyntheticData.build(20261117L, 900)).schema();
    }

    @AfterAll
    static void stop() {
        if (postgres != null) {
            postgres.stop();
        }
    }

    static Connection connect() throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    @TestFactory
    Stream<DynamicTest> compiledQueriesMatchTheHandWrittenSql() throws Exception {
        Map<String, String[]> examples = HandWrittenSql.examples();
        return EXAMPLES.stream().map(id -> DynamicTest.dynamicTest(id, () -> {
            String[] ex = examples.get(id);
            String query = withoutControl(id, ex[0]);
            try (Connection c = connect()) {
                List<Map<String, String>> expected = HandWrittenSql.run(c, schema, ex[1], ex[2]);
                Result actual = new QueryRunner(CLOCK).run(c, Dataset.load(c, schema), query);
                assertTrue(actual.ok(), () -> id + " -> " + actual.errors());
                assertEquals(byKey(expected), byKey(actual), id);
                assertTrue(actual.totals().n() > 0, id + " should have rows on the synthetic data");
                Map<String, Long> handExcluded = new TreeMap<>();
                for (Map<String, String> r : expected) {
                    r.forEach((col, v) -> {
                        if (col.startsWith("excluded_") && v != null) {
                            handExcluded.merge(col, Long.parseLong(v), Long::sum);
                        }
                    });
                }
                handExcluded.values().removeIf(v -> v == 0);
                Map<String, Long> ourExcluded = new TreeMap<>();
                for (Result.Excluded e : actual.excluded()) {
                    ourExcluded.merge("excluded_" + e.reason().replaceAll("[^a-z0-9]+", "_"), e.rows(), Long::sum);
                }
                ourExcluded.values().removeIf(v -> v == 0);
                assertEquals(handExcluded, ourExcluded, id + " excluded rows by reason");
                if (id.equals("Q17")) {
                    assertTrue(ourExcluded.getOrDefault("excluded_no_rounds", 0L) > 0,
                            "the synthetic data has maps without round scores");
                }
                if (List.of("Q03", "Q07", "Q09").contains(id)) {
                    assertTrue(ourExcluded.getOrDefault("excluded_no_picker", 0L) > 0, "some pickers are unknown");
                }
                if (id.equals("Q10")) {
                    assertTrue(ourExcluded.getOrDefault("excluded_no_stronger_team", 0L) > 0, "some ratings are tied");
                }
                if (id.equals("Q19")) {
                    assertTrue(actual.groups().stream().anyMatch(g -> g.key() == null), "some 2-0s list no decider");
                }
            }
        }));
    }

    static String withoutControl(String id, String query) {
        if (!CONTROL_STRENGTH.contains(id)) {
            return query;
        }
        assertTrue(query.contains("control strength"), id);
        return query.replace("control strength", "").strip();
    }

    /** Group key to "k n mean", from the hand-written SQL's rows. Booleans read "t" and "f" through JDBC. */
    private static Map<String, String> byKey(List<Map<String, String>> rows) {
        Map<String, String> out = new TreeMap<>();
        for (Map<String, String> r : rows) {
            String key = "";
            for (Map.Entry<String, String> e : r.entrySet()) {
                if (!List.of("k", "n", "mean", "expected").contains(e.getKey()) && !e.getKey().startsWith("excluded")) {
                    key = e.getValue() == null ? "(missing)" : e.getValue().equals("t") ? "true"
                            : e.getValue().equals("f") ? "false" : e.getValue();
                }
            }
            out.put(key, counts(r.get("k"), r.get("n"), r.get("mean") == null ? null : new BigDecimal(r.get("mean"))));
        }
        return out;
    }

    private static Map<String, String> byKey(Result r) {
        Map<String, String> out = new TreeMap<>();
        if (r.groups().isEmpty()) {
            out.put("", counts(r.totals()));
        }
        for (Result.Group g : r.groups()) {
            String key = g.key() == null ? "(missing)" : String.valueOf(g.key().values().iterator().next());
            out.put(key, counts(g.counts()));
        }
        return out;
    }

    private static String counts(Result.Counts c) {
        return counts(c.k() == null ? null : c.k().toString(), Long.toString(c.n()), c.mean());
    }

    private static String counts(String k, String n, BigDecimal mean) {
        return "k=" + k + " n=" + n + (mean == null ? "" : " mean=" + mean.setScale(4, java.math.RoundingMode.HALF_EVEN));
    }

    @Test
    void cliJsonFollowsTheContractAndIsDeterministic() {
        String query = "series bo3 where score = 2-1 and date >= 2025-03-01\nmeasure winner = map[1].winner";
        String first = cli(0, "--json", "-d", schema, "-e", query);
        String second = cli(0, "--json", "-d", schema, "-e", "SERIES bo3 WHERE score = 2-1 AND date >= 2025-03-01 "
                + "MEASURE winner = map[1].winner  # same query, other layout");
        JsonNode a = JsonMapper.builder().build().readTree(first);
        JsonNode b = JsonMapper.builder().build().readTree(second);
        List<String> fields = new ArrayList<>(a.propertyNames());
        assertEquals(List.of("cs2ql", "query", "dataset", "grain", "rows_independent", "measure", "result", "groups",
                "excluded", "warnings", "evidence", "permalink", "computed_at"), fields);
        assertEquals("1", a.get("cs2ql").asString());
        assertEquals(a.get("query").get("hash"), b.get("query").get("hash"));
        assertEquals(a.get("result"), b.get("result"));
        assertEquals(a.get("evidence"), b.get("evidence"));
        assertEquals(List.of("n", "k", "rate", "mean", "ci", "baseline"), new ArrayList<>(a.get("result").propertyNames()));
        assertTrue(a.get("result").get("mean").isNull());
        assertEquals("2026-11-17T12:00:00Z", a.get("computed_at").asString());
        assertTrue(a.get("permalink").asString().startsWith("/r/" + a.get("query").get("hash").asString().substring(7)));
        assertEquals("[2,1,\"2025-03-01\"]", a.get("evidence").get("params").toString());
    }

    @Test
    void cliReportsCompileErrorsAsJsonWithPositionsAndExitCodeOne() {
        String out = cli(1, "--json", "-d", schema, "-e", "series bo3 measure map[3].winner = winner");
        JsonNode root = JsonMapper.builder().build().readTree(out);
        JsonNode error = root.get("errors").get(0);
        assertEquals("E303", error.get("code").asString());
        assertEquals(1, error.get("line").asInt());
        assertEquals(20, error.get("column").asInt());
        assertEquals(26, error.get("end_column").asInt());
        assertTrue(root.get("query").get("canonical").isNull());
    }

    @Test
    void cliTextShowsMissingDataAndTheSql() {
        String out = cli(0, "--show-sql", "-d", schema, "-e", "maps measure overtime group by name");
        assertTrue(out.contains("rows: no rounds"), out);
        assertTrue(out.contains("W105"), out);
        assertTrue(out.contains("-- SQL\nWITH base AS ("), out);
        cli(2, "-d", "nope_000000000000", "-e", "series measure count");
    }

    @Test
    void groupsWithAMissingKeyAreReportedSeparately() throws Exception {
        try (Connection c = connect()) {
            Result r = new QueryRunner(CLOCK).run(c, Dataset.load(c, schema), "series measure count group by tier, lan");
            assertTrue(r.ok(), () -> r.errors().toString());
            long missing = r.groups().stream().filter(g -> g.key() == null).mapToLong(g -> g.counts().n()).sum();
            long all = r.groups().stream().mapToLong(g -> g.counts().n()).sum();
            assertEquals(r.totals().n(), all);
            assertTrue(missing > 0, "events without tier or LAN flag, and series without events, form the missing group");
        }
    }

    private static String cli(int expectedExit, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Map<String, String> env = Map.of("CS2QL_DB_URL", postgres.getJdbcUrl(), "CS2QL_DB_USER", postgres.getUsername(),
                "CS2QL_DB_PASSWORD", postgres.getPassword());
        int exit = Main.run(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), env, CLOCK);
        String stdout = out.toString(StandardCharsets.UTF_8);
        assertEquals(expectedExit, exit, () -> stdout + err.toString(StandardCharsets.UTF_8));
        return stdout;
    }
}
