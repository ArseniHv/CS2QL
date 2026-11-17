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

    /** Examples without roles, patterns, history or strength (PLAN.md, Milestone 3). */
    static final List<String> EXAMPLES = List.of("Q01", "Q02", "Q06", "Q16", "Q17", "Q19", "Q20");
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
            try (Connection c = connect()) {
                List<Map<String, String>> expected = HandWrittenSql.run(c, schema, ex[1], ex[2]);
                Result actual = new QueryRunner(CLOCK).run(c, Dataset.load(c, schema), ex[0]);
                assertTrue(actual.ok(), () -> id + " -> " + actual.errors());
                assertEquals(byKey(expected), byKey(actual), id);
                assertTrue(actual.totals().n() > 0, id + " should have rows on the synthetic data");
                long handExcluded = expected.stream().map(r -> r.get("excluded_no_rounds"))
                        .mapToLong(v -> v == null ? 0 : Long.parseLong(v)).sum();
                long ourExcluded = actual.excluded().stream().filter(e -> e.reason().equals("no rounds"))
                        .mapToLong(Result.Excluded::rows).sum();
                assertEquals(handExcluded, ourExcluded, id + " rows excluded for missing rounds");
                if (id.equals("Q17")) {
                    assertTrue(ourExcluded > 0, "the synthetic data has maps without round scores");
                }
                if (id.equals("Q19")) {
                    assertTrue(actual.groups().stream().anyMatch(g -> g.key() == null), "some 2-0s list no decider");
                }
            }
        }));
    }

    /** Group key to "k n mean", from the hand-written SQL's rows. */
    private static Map<String, String> byKey(List<Map<String, String>> rows) {
        Map<String, String> out = new TreeMap<>();
        for (Map<String, String> r : rows) {
            String key = "";
            for (Map.Entry<String, String> e : r.entrySet()) {
                if (!List.of("k", "n", "mean").contains(e.getKey()) && !e.getKey().startsWith("excluded")) {
                    key = e.getValue() == null ? "(missing)" : e.getValue();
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
