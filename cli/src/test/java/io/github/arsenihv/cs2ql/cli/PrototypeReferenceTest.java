package io.github.arsenihv.cs2ql.cli;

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
 * Milestone 3's done-criterion on the real prototype data: original example (a), Q01, gives 198/394 and Q02 gives
 * 708/904 from the CLI, and every runnable example agrees with its hand-written SQL. Queries needing data the
 * prototype lacks fail with E501.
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

    @TestFactory
    Stream<DynamicTest> runnableExamplesMatchTheirHandWrittenSql() throws Exception {
        Map<String, String[]> examples = HandWrittenSql.examples();
        return Stream.of("Q01", "Q02", "Q06", "Q16", "Q20").map(id -> DynamicTest.dynamicTest(id, () -> {
            String[] ex = examples.get(id);
            try (Connection c = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
                    postgres.getPassword())) {
                List<Map<String, String>> expected = HandWrittenSql.run(c, schema, ex[1], ex[2]);
                Result actual = new QueryRunner(DifferentialTest.CLOCK).run(c, Dataset.load(c, schema), ex[0]);
                assertTrue(actual.ok(), () -> actual.errors().toString());
                long expectedN = expected.stream().mapToLong(r -> Long.parseLong(r.get("n"))).sum();
                assertEquals(expectedN, actual.totals().n(), id);
                if (actual.totals().k() != null) {
                    long expectedK = expected.stream().mapToLong(r -> Long.parseLong(r.get("k"))).sum();
                    assertEquals(expectedK, actual.totals().k(), id);
                }
                assertEquals(expected.size(), Math.max(1, actual.groups().size()), id + " groups");
            }
        }));
    }

    @Test
    void examplesNeedingDataThePrototypeLacksFailWithE501() throws Exception {
        Map<String, String[]> examples = HandWrittenSql.examples();
        for (String id : List.of("Q17", "Q19")) {
            JsonNode error = cli(1, examples.get(id)[0]).get("errors").get(0);
            assertEquals("E501", error.get("code").asString(), id);
        }
    }
}
