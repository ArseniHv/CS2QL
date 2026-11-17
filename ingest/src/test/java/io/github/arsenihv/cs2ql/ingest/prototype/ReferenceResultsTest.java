package io.github.arsenihv.cs2ql.ingest.prototype;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.ingest.load.DatasetLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Milestone 2's done-criterion: the prototype loaded by the Java ingest, queried with the hand-written SQL from
 * docs/examples.md, gives exactly the numbers in docs/reference-results.md.
 *
 * <p>The prototype CSV can't be committed (bo3.gg data, research only), so this test is skipped where the file is
 * missing, such as in CI. Locally: see data/README.md for how to get it.
 */
class ReferenceResultsTest {

    private static final Path ROOT = Path.of(System.getProperty("cs2ql.root", ".."));
    private static final Path CSV = ROOT.resolve("data").resolve("map_picks_last6m_top50.csv");
    private static final Path EXAMPLES = ROOT.resolve("docs").resolve("examples.md");

    /** docs/reference-results.md, as rows the example SQL must return (derived values noted). */
    private static final Map<String, List<Map<String, String>>> REFERENCE = new LinkedHashMap<>();

    static {
        REFERENCE.put("Q01", List.of(row("k", "198", "n", "394")));
        REFERENCE.put("Q02", List.of(row("k", "708", "n", "904")));
        // picker lost map 1: 904 - 438 = 466; opponent converted 392, so the picker came back in 74
        REFERENCE.put("Q03", List.of(row("k", "74", "n", "466", "excluded_no_picker", "0")));
        REFERENCE.put("Q04", List.of(row("n", "196")));  // 2-1 series not won by the map 1 winner: 394 - 198
        REFERENCE.put("Q07", List.of(row("number", "1", "k", "438", "n", "904"), row("number", "2", "k", "521", "n", "903")));
        REFERENCE.put("Q08", List.of(row("map[1].picker = t", "t", "k", "316", "n", "438"),
                row("map[1].picker = t", "f", "k", "392", "n", "466")));
        REFERENCE.put("Q10", List.of(row("k", "227", "n", "394")));
        REFERENCE.put("Q11", List.of(row("map[1].winner = t", "t", "k", "123", "n", "215"),
                row("map[1].winner = t", "f", "k", "104", "n", "179")));
        REFERENCE.put("Q12", List.of(row("k", "196", "n", "394")));  // in a 2-1 the map 2 winner is the map 1 loser
    }

    private static PostgreSQLContainer postgres;
    private static String schema;

    private static Map<String, String> row(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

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

    private static Connection connect() throws SQLException {
        Connection c = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        try (Statement s = c.createStatement()) {
            s.execute("SET search_path TO " + schema);
        }
        return c;
    }

    @Test
    void formatsAndDecidersMatchTheReference() throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery("""
                SELECT count(*) FILTER (WHERE maps_a + maps_b = 2) AS two_nil,
                       count(*) FILTER (WHERE maps_a + maps_b = 3) AS deciders,
                       count(*) AS n
                FROM series WHERE format = 'bo3'""")) {
            assertTrue(rs.next());
            assertEquals(510, rs.getInt("two_nil"));
            assertEquals(394, rs.getInt("deciders"));  // 394 / 904 = 43.6% of BO3s needed a decider
            assertEquals(904, rs.getInt("n"));
        }
    }

    @TestFactory
    Stream<DynamicTest> exampleSqlReproducesTheReferenceNumbers() throws Exception {
        Map<String, String[]> examples = parseExamples(Files.readString(EXAMPLES, StandardCharsets.UTF_8));
        return REFERENCE.entrySet().stream().map(e -> DynamicTest.dynamicTest(e.getKey(), () -> {
            String[] ex = examples.get(e.getKey());
            List<Map<String, String>> rows = run(ex[0], ex[1]);
            List<Map<String, String>> expected = e.getValue();
            assertTrue(rows.size() >= expected.size(), e.getKey() + " returned " + rows);
            for (int i = 0; i < expected.size(); i++) {
                for (Map.Entry<String, String> col : expected.get(i).entrySet()) {
                    assertEquals(col.getValue(), rows.get(i).get(col.getKey()),
                            e.getKey() + " row " + i + " column " + col.getKey() + " in " + rows);
                }
            }
        }));
    }

    /** Example id to {sql, params}, read from docs/examples.md. */
    static Map<String, String[]> parseExamples(String markdown) {
        Map<String, String[]> out = new LinkedHashMap<>();
        Matcher m = Pattern.compile("(?ms)^### (Q\\d\\d): .*?$(.*?)(?=^### |^---|\\z)").matcher(markdown);
        while (m.find()) {
            Matcher sql = Pattern.compile("(?s)```sql\\n(.*?)```").matcher(m.group(2));
            Matcher params = Pattern.compile("(?m)^Params: (.*)$").matcher(m.group(2));
            if (sql.find() && params.find()) {
                out.put(m.group(1), new String[] {sql.group(1).strip().replaceAll(";$", ""), params.group(1).strip()});
            }
        }
        return out;
    }

    private static List<Map<String, String>> run(String sql, String params) throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            List<String> values = renderParams(c, params);
            s.execute("PREPARE q AS " + sql);
            List<Map<String, String>> rows = new ArrayList<>();
            try (ResultSet rs = s.executeQuery(values.isEmpty() ? "EXECUTE q" : "EXECUTE q(" + String.join(", ", values) + ")")) {
                ResultSetMetaData md = rs.getMetaData();
                while (rs.next()) {
                    Map<String, String> r = new LinkedHashMap<>();
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        r.put(md.getColumnLabel(i), rs.getString(i));
                    }
                    rows.add(r);
                }
            }
            s.execute("DEALLOCATE q");
            return rows;
        }
    }

    /** Same rules as the Python runner: team(Name) becomes its id, dates and strings are quoted, numbers stay. */
    private static List<String> renderParams(Connection c, String raw) throws SQLException {
        List<String> out = new ArrayList<>();
        String text = raw.replace("`", "");
        if (text.equals("none")) {
            return out;
        }
        Matcher t = Pattern.compile("team\\([^)]*\\)|'[^']*'|[^,\\s]+").matcher(text);
        while (t.find()) {
            String token = t.group();
            if (token.startsWith("team(")) {
                try (PreparedStatement ps = c.prepareStatement("SELECT id FROM teams WHERE name = ?")) {
                    ps.setString(1, token.substring(5, token.length() - 1));
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(rs.next(), "unknown team " + token);
                        out.add(String.valueOf(rs.getInt(1)));
                    }
                }
            } else if (token.matches("\\d{4}-\\d{2}-\\d{2}")) {
                out.add("'" + token + "'");
            } else {
                out.add(token);
            }
        }
        return out;
    }
}
