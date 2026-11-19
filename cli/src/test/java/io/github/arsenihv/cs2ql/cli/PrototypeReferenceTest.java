package io.github.arsenihv.cs2ql.cli;

import io.github.arsenihv.cs2ql.engine.Dataset;
import io.github.arsenihv.cs2ql.engine.QueryRunner;
import io.github.arsenihv.cs2ql.engine.Result;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.ingest.load.DatasetLoader;
import io.github.arsenihv.cs2ql.ingest.prototype.PrototypeIngest;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Milestones 3 to 5 on the real prototype data: original example (a), Q01, gives 198/394, Q02 gives 708/904 and
 * original example (b), Q03, gives 74/466 from the CLI, with the reference intervals and baselines, and every
 * runnable example agrees with its hand-written SQL. Queries needing data the prototype lacks fail with E501.
 *
 * <p>The prototype CSV can't be committed (bo3.gg data, research only), so this is skipped where it's missing,
 * such as in CI.
 */
class PrototypeReferenceTest {

    private static final Path CSV = HandWrittenSql.ROOT.resolve("data").resolve("map_picks_last6m_top50.csv");

    private static PostgreSQLContainer postgres;
    private static String schema;

    @BeforeAll
    static void load() throws Exception {
        Assumptions.assumeTrue(Files.exists(CSV), "Prototype CSV not found at " + CSV + " (it can't be committed)");
        postgres = new PostgreSQLContainer("postgres:18");
        postgres.start();
        schema = new DatasetLoader(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load(PrototypeIngest.build(CSV).dataset()).schema();
    }

    @AfterAll
    static void stop() {
        if (postgres != null) {
            postgres.stop();
        }
    }

    private static JsonNode cli(int expectedExit, String query) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Map<String, String> env = Map.of("CS2QL_DB_URL", postgres.getJdbcUrl(), "CS2QL_DB_USER", postgres.getUsername(),
                "CS2QL_DB_PASSWORD", postgres.getPassword());
        int exit = Main.run(new String[] {"--json", "-d", schema, "-e", query},
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(new ByteArrayOutputStream()), env,
                DifferentialTest.CLOCK);
        String json = out.toString(StandardCharsets.UTF_8);
        assertEquals(expectedExit, exit, json);
        return JsonMapper.builder().build().readTree(json);
    }

    @Test
    void originalExampleAAndQ02ReproduceTheReferenceNumbers() throws Exception {
        Map<String, String[]> examples = HandWrittenSql.examples();
        JsonNode q01 = cli(0, examples.get("Q01")[0]).get("result");
        assertEquals(198, q01.get("k").asInt());
        assertEquals(394, q01.get("n").asInt());
        assertEquals("0.5025", q01.get("rate").asString());
        JsonNode q02 = cli(0, examples.get("Q02")[0]).get("result");
        assertEquals(708, q02.get("k").asInt());
        assertEquals(904, q02.get("n").asInt());
    }

    /** Milestone 5: the intervals and coin-flip baselines in docs/reference-results.md and docs/result-json.md. */
    @Test
    void referenceIntervalsAndBaselines() throws Exception {
        Map<String, String[]> examples = HandWrittenSql.examples();
        JsonNode q01 = cli(0, examples.get("Q01")[0]).get("result");
        assertEquals("wilson", q01.get("ci").get("method").asString());
        assertEquals("0.4534", q01.get("ci").get("low").asString());
        assertEquals("0.5516", q01.get("ci").get("high").asString());
        assertEquals("0.5", q01.get("baseline").get("coin_flip").asString());
        assertEquals("0.9598", q01.get("baseline").get("p_value").asString());
        assertEquals("consistent with the coin-flip baseline of 50.0%", q01.get("baseline").get("verdict").asString());
        JsonNode q02 = cli(0, examples.get("Q02")[0]).get("result");
        assertEquals(0.755, Math.round(q02.get("ci").get("low").asDouble() * 1000) / 1000.0);
        assertEquals(0.809, Math.round(q02.get("ci").get("high").asDouble() * 1000) / 1000.0);
        assertEquals("0.75", q02.get("baseline").get("coin_flip").asString());
        JsonNode q16 = cli(0, examples.get("Q16")[0]).get("result");
        assertEquals("0.6875", q16.get("baseline").get("coin_flip").asString());  // 11/16
        // Q08: conversion after winning map 1 on own vs opponent's pick, both against 75%.
        JsonNode q08 = cli(0, examples.get("Q08")[0]).get("groups");
        for (JsonNode g : q08) {
            assertEquals("0.75", g.get("baseline").get("coin_flip").asString(), g.toString());
        }
    }

    /** The prototype's ratings are ranks, so `control strength` is E501 there; these examples run without it. */
    private static String withoutControl(String id, String query) {
        if (!List.of("Q05", "Q12", "Q13", "Q14").contains(id)) {
            return query;
        }
        assertTrue(query.contains("control strength"), id);
        return query.replace("control strength", "").strip();
    }

    @Test
    void originalExampleBReproducesTheReferenceNumber() throws Exception {
        JsonNode q03 = cli(0, HandWrittenSql.examples().get("Q03")[0]).get("result");
        assertEquals(74, q03.get("k").asInt());
        assertEquals(466, q03.get("n").asInt());
    }

    @TestFactory
    Stream<DynamicTest> runnableExamplesMatchTheirHandWrittenSql() throws Exception {
        Map<String, String[]> examples = HandWrittenSql.examples();
        // Q05, Q12, Q13 and Q14 run without `control strength`: every prototype series has both ranks.
        return Stream.of("Q01", "Q02", "Q03", "Q04", "Q05", "Q06", "Q07", "Q08", "Q09", "Q10", "Q11", "Q12", "Q13",
                "Q14", "Q15", "Q16", "Q20").map(id -> DynamicTest.dynamicTest(id, () -> {
            String[] ex = examples.get(id);
            try (Connection c = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
                    postgres.getPassword())) {
                List<Map<String, String>> expected = HandWrittenSql.run(c, schema, ex[1], ex[2]);
                Result actual = new QueryRunner(DifferentialTest.CLOCK).run(c, Dataset.load(c, schema),
                        withoutControl(id, ex[0]));
                assertTrue(actual.ok(), () -> actual.errors().toString());
                long expectedN = expected.stream().mapToLong(r -> Long.parseLong(r.get("n"))).sum();
                assertEquals(expectedN, actual.totals().n(), id);
                if (actual.totals().k() != null) {
                    long expectedK = expected.stream().mapToLong(r -> Long.parseLong(r.get("k"))).sum();
                    assertEquals(expectedK, actual.totals().k(), id);
                }
                assertEquals(expected.size(), Math.max(1, actual.groups().size()), id + " groups");
                DifferentialTest.assertModelAgreesWithSql(id, actual);
            }
        }));
    }

    @Test
    void examplesNeedingDataThePrototypeLacksFailWithE501() throws Exception {
        Map<String, String[]> examples = HandWrittenSql.examples();
        for (String id : List.of("Q05", "Q17", "Q18", "Q19")) {
            JsonNode error = cli(1, examples.get(id)[0]).get("errors").get(0);
            assertEquals("E501", error.get("code").asString(), id);
        }
    }
}
