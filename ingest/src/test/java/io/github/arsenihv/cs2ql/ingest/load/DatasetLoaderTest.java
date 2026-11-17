package io.github.arsenihv.cs2ql.ingest.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.ingest.load.Dataset.Alias;
import io.github.arsenihv.cs2ql.ingest.load.Dataset.EventInfo;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord.MapRecord;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

class DatasetLoaderTest {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");

    @BeforeAll
    static void start() {
        POSTGRES.start();
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    static Dataset sample(List<SeriesRecord> series) {
        TreeMap<String, EventInfo> events = new TreeMap<>(Map.of("Cup", new EventInfo("B", true)));
        TreeMap<String, List<Alias>> teams = new TreeMap<>();
        LocalDate d = LocalDate.of(2025, 3, 1);
        teams.put("Alpha", List.of(new Alias("Alpha", d, d), new Alias("alp", d, d)));
        teams.put("Bravo", List.of(new Alias("Bravo", d, d)));
        List<Dataset.Strength> strength = List.of(Dataset.Strength.of("X_R2M1", "Alpha", 1516.25),
                Dataset.Strength.of("X_R2M1", "Bravo", 1483.75));
        return new Dataset("liquipedia", events, teams, series, strength, new TreeMap<>(Map.of("forfeit", 3)),
                Map.of("results", true), List.of(Map.of("name", "test")));
    }

    static List<SeriesRecord> twoSeries() {
        SeriesRecord first = new SeriesRecord("X_R1M1", "Cup", LocalDate.of(2025, 3, 1), Instant.parse("2025-03-01T17:00:00Z"),
                "bo3", "Alpha", "Bravo", 2, 1, "Alpha", List.of(
                new MapRecord(1, "Mirage", true, false, "Alpha", 13, 7),
                new MapRecord(2, "Nuke", true, false, "Bravo", 9, 13),
                new MapRecord(3, "Inferno", true, true, "Alpha", 16, 14)));
        SeriesRecord second = new SeriesRecord("X_R2M1", "Cup", LocalDate.of(2025, 3, 2), null,
                "bo1", "Bravo", "Alpha", 1, 0, "Bravo", List.of(new MapRecord(1, "Ancient", true, true, "Bravo", 13, 4)));
        return List.of(first, second);
    }

    @Test
    void hashAndSchemaDoNotDependOnInputOrder() {
        List<SeriesRecord> reversed = new ArrayList<>(twoSeries());
        java.util.Collections.reverse(reversed);
        assertEquals(sample(twoSeries()).hash(), sample(reversed).hash());
        assertTrue(sample(twoSeries()).schemaName().matches("lp_[0-9a-f]{12}"));
    }

    @Test
    void loadsOnceThenRecognisesTheSameVersion() throws Exception {
        DatasetLoader loader = new DatasetLoader(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Dataset d = sample(twoSeries());
        DatasetLoader.Result first = loader.load(d);
        assertFalse(first.alreadyLoaded());
        assertTrue(loader.load(d).alreadyLoaded());

        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement()) {
            s.execute("SET search_path TO " + first.schema());
            try (ResultSet rs = s.executeQuery("""
                    SELECT t.name, ts.map_seq, ts.team_seq FROM team_series ts JOIN teams t ON t.id = ts.team_id
                    ORDER BY t.name, ts.team_seq""")) {
                List<String> rows = new ArrayList<>();
                while (rs.next()) {
                    rows.add(rs.getString(1) + " " + rs.getString(2) + " " + rs.getInt(3));
                }
                assertEquals(List.of("Alpha WLW 1", "Alpha L 2", "Bravo LWL 1", "Bravo W 2"), rows);
            }
            try (ResultSet rs = s.executeQuery("""
                    SELECT string_agg(t.name || '=' || ts.rating_before, ',' ORDER BY t.name)
                    FROM team_strength ts JOIN teams t ON t.id = ts.team_id JOIN series se ON se.id = ts.series_id
                    WHERE se.source = 'liquipedia:X_R2M1'""")) {
                assertTrue(rs.next());
                assertEquals("Alpha=1516.250,Bravo=1483.750", rs.getString(1));
            }
            try (ResultSet rs = s.executeQuery(
                    "SELECT row_counts->'rejected'->>'forfeit', capabilities->>'results' FROM dataset_versions")) {
                assertTrue(rs.next());
                assertEquals("3", rs.getString(1));
                assertEquals("true", rs.getString(2));
            }
        }
    }
}
